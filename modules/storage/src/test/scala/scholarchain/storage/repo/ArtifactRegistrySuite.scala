package scholarchain.storage.repo

import java.util.concurrent.{Callable, CountDownLatch, Executors, TimeUnit}

import munit.FunSuite
import scholarchain.core.model.LoadTarget
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.ports.*
import scholarchain.storage.testkit.FakeKeyValueTable

/** `ArtifactRegistry` (STORAGE.md section 4.5, section 9 `ArtifactRegistrySuite`). */
class ArtifactRegistrySuite extends FunSuite {

  private val neptune = StoreInstance(LoadTarget.Neptune, "cluster-example")
  private val vectors = StoreInstance(LoadTarget.S3Vectors, "example-vector-bucket")
  private val dynamo = StoreInstance(LoadTarget.DynamoDb, "scholarchain-example")
  private val G = OccupantSlot.Graph

  private def registry(t: FakeKeyValueTable = fakeTable()) =
    (t, new ArtifactRegistry(ops(t), () => "2026-11-23T10:00:00Z"))

  private def code[A](r: Either[Either[StoreError, Refusal], A]): String =
    r.fold(_.fold(e => s"STORE:${e.code}", _.code), _ => "OK")

  private def state(reg: ArtifactRegistry, store: StoreInstance = neptune, slot: OccupantSlot = G) =
    reg
      .occupant(store, slot)
      .toOption
      .flatten
      .map(o => (o.graphRunId, o.state, o.loadRunId, o.version))

  test("transition 1: claim on an absent occupant (PutItem attribute_not_exists(sk))") {
    val (_, reg) = registry()
    assertEquals(code(reg.claim(neptune, G, GraphRunId, LoadRunA)), "OK")
    assertEquals(state(reg), Some((GraphRunId, OccupantState.Loading, LoadRunA, 1L)))
  }

  test("transition 4: the holder moves LOADING to LOADED; transition 3: same-run reload") {
    val (_, reg) = registry()
    reg.claim(neptune, G, GraphRunId, LoadRunA)
    assertEquals(code(reg.markLoaded(neptune, G, LoadRunA)), "OK")
    assertEquals(state(reg), Some((GraphRunId, OccupantState.Loaded, LoadRunA, 2L)))
    assertEquals(code(reg.claim(neptune, G, GraphRunId, LoadRunB)), "OK")
    assertEquals(state(reg), Some((GraphRunId, OccupantState.Loading, LoadRunB, 3L)))
  }

  test("transition 5 then 2: the holder fails, then a same-run retry claims FAILED -> LOADING") {
    val (_, reg) = registry()
    reg.claim(neptune, G, GraphRunId, LoadRunA)
    assertEquals(code(reg.markFailed(neptune, G, LoadRunA)), "OK")
    assertEquals(state(reg).map(_._2), Some(OccupantState.Failed))
    assertEquals(code(reg.claim(neptune, G, GraphRunId, LoadRunB)), "OK")
    val o = reg.occupant(neptune, G).toOption.flatten.get
    assertEquals((o.state, o.loadRunId, o.version), (OccupantState.Loading, LoadRunB, 3L))
    assertEquals(o.history.size, 3)
  }

  test(
    "another graph run is refused in LOADING, LOADED and FAILED (GRAPH_HOLDS_OTHER_RUN); nothing written"
  ) {
    Vector[ArtifactRegistry => Unit](
      _ => (),
      r => r.markLoaded(neptune, G, LoadRunA),
      r => r.markFailed(neptune, G, LoadRunA)
    ).foreach { setup =>
      val (t, reg) = registry()
      reg.claim(neptune, G, GraphRunId, LoadRunA)
      setup(reg)
      val before = t.snapshot
      assertEquals(code(reg.claim(neptune, G, OtherGraphRunId, LoadRunB)), "GRAPH_HOLDS_OTHER_RUN")
      assertEquals(t.snapshot, before)
    }
  }

  test(
    "an S3 Vectors index held by another run is INDEX_HOLDS_OTHER_RUN; DYNAMODB has no occupant"
  ) {
    val (_, reg) = registry()
    val idx = OccupantSlot.Index("researcher-summaries")
    reg.claim(vectors, idx, GraphRunId, LoadRunA)
    reg.markFailed(vectors, idx, LoadRunA)
    assertEquals(code(reg.claim(vectors, idx, OtherGraphRunId, LoadRunB)), "INDEX_HOLDS_OTHER_RUN")
    assertEquals(code(reg.claim(dynamo, G, GraphRunId, LoadRunA)), "STORE:NO_OCCUPANT_SLOT")
    assertEquals(code(reg.claim(neptune, idx, GraphRunId, LoadRunA)), "STORE:NO_OCCUPANT_SLOT")
  }

  test(
    "same run LOADING under another load invocation is OCCUPANT_BUSY; the holder's re-claim is a no-op"
  ) {
    val (t, reg) = registry()
    reg.claim(neptune, G, GraphRunId, LoadRunA)
    assertEquals(code(reg.claim(neptune, G, GraphRunId, LoadRunB)), "OCCUPANT_BUSY")
    assertEquals(code(reg.claim(neptune, G, GraphRunId, LoadRunA)), "OK")
    assertEquals(state(reg).map(_._4), Some(1L))
    assertEquals(t.injector.calls(FakeKeyValueTable.Ops.Put), 1)
  }

  test("two concurrent claims: exactly one wins, the other is OCCUPANT_BUSY") {
    (1 to 20).foreach { _ =>
      val (_, reg) = registry()
      val pool = Executors.newFixedThreadPool(2)
      val start = new CountDownLatch(1)
      try {
        val fs = Vector(LoadRunA, LoadRunB).map(l =>
          pool.submit(new Callable[String] {
            def call(): String = { start.await(); code(reg.claim(neptune, G, GraphRunId, l)) }
          })
        )
        start.countDown()
        val codes = fs.map(_.get(10, TimeUnit.SECONDS)).sorted
        assertEquals(codes, Vector("OCCUPANT_BUSY", "OK"))
      } finally pool.shutdownNow()
    }
  }

  test("abandon-load moves only the named holder of the confirmed run to FAILED") {
    val (_, reg) = registry()
    reg.claim(neptune, G, GraphRunId, LoadRunA)
    assertEquals(code(reg.abandonLoad(neptune, G, LoadRunB, GraphRunId)), "NOT_HOLDER")
    assertEquals(
      code(reg.abandonLoad(neptune, G, LoadRunA, OtherGraphRunId)),
      "CONFIRM_RUN_MISMATCH"
    )
    assertEquals(state(reg).map(_._2), Some(OccupantState.Loading))
    assertEquals(code(reg.abandonLoad(neptune, G, LoadRunA, GraphRunId)), "OK")
    assertEquals(state(reg), Some((GraphRunId, OccupantState.Failed, LoadRunA, 2L)))
    assertEquals(code(reg.abandonLoad(neptune, G, LoadRunA, GraphRunId)), "NOT_HOLDER")
    assertEquals(
      code(reg.abandonLoad(vectors, OccupantSlot.Index("i"), LoadRunA, GraphRunId)),
      "NO_OCCUPANT"
    )
  }

  test(
    "MINOR-2: after abandon-load and a re-claim, the old holder's confirmHolder is OCCUPANT_LOST and its final transition fails"
  ) {
    val (_, reg) = registry()
    reg.claim(neptune, G, GraphRunId, LoadRunA)
    assertEquals(reg.confirmHolder(neptune, G, LoadRunA).map(_.loadRunId), Right(LoadRunA))
    reg.abandonLoad(neptune, G, LoadRunA, GraphRunId)
    reg.claim(neptune, G, GraphRunId, LoadRunB)
    assertEquals(code(reg.confirmHolder(neptune, G, LoadRunA)), "OCCUPANT_LOST")
    assertEquals(code(reg.markLoaded(neptune, G, LoadRunA)), "OCCUPANT_LOST")
    assertEquals(code(reg.markFailed(neptune, G, LoadRunA)), "OCCUPANT_LOST")
    assertEquals(state(reg), Some((GraphRunId, OccupantState.Loading, LoadRunB, 3L)))
  }

  test("an ambiguous 500 on the claim is resolved by read-back") {
    val (t, reg) = registry()
    t.injector.inject(FakeKeyValueTable.Ops.Put, appliedServerError)
    val r = reg.claim(neptune, G, GraphRunId, LoadRunA)
    assertEquals(
      r.map(x => (x.value.loadRunId, x.value.version, x.ambiguous)),
      Right((LoadRunA, 1L, true))
    )
  }

  test("an ambiguous 500 on transition 4 is resolved by read-back") {
    val (t, reg) = registry()
    reg.claim(neptune, G, GraphRunId, LoadRunA)
    t.injector.inject(FakeKeyValueTable.Ops.Update, appliedServerError)
    assertEquals(
      reg.markLoaded(neptune, G, LoadRunA).map(x => (x.value.state, x.ambiguous)),
      Right((OccupantState.Loaded, true))
    )
  }

  test("history keeps the last 50 transitions") {
    val (_, reg) = registry()
    (0 until 30).foreach { i =>
      val l = f"run1:00000000-0000-4000-8000-0000000001$i%02d"
      reg.claim(neptune, G, GraphRunId, l)
      reg.markLoaded(neptune, G, l)
    }
    val o = reg.occupant(neptune, G).toOption.flatten.get
    assertEquals(o.history.size, 50)
    assertEquals(o.version, 60L)
  }

  test(
    "MINOR-1: register, then append the invocation before any request; append is idempotent and append-only"
  ) {
    val (_, reg) = registry()
    val r = RunRegistration(GraphRunId, ManifestUri, sha(manifestLine), 2L, 1L, GraphPolicy)
    assertEquals(code(reg.appendLoadRun(neptune, GraphRunId, LoadRunA)), "NOT_REGISTERED")
    assertEquals(reg.registerRun(neptune, r).map(_.value), Right(IdempotentOutcome.Created))
    assertEquals(reg.registerRun(neptune, r).map(_.value), Right(IdempotentOutcome.Unchanged))
    assertEquals(
      reg.appendLoadRun(neptune, GraphRunId, LoadRunA).map(_.value.loadRunIds),
      Right(Vector(LoadRunA))
    )
    assertEquals(
      reg.appendLoadRun(neptune, GraphRunId, LoadRunB).map(_.value.loadRunIds),
      Right(Vector(LoadRunA, LoadRunB))
    )
    assertEquals(reg.appendLoadRun(neptune, GraphRunId, LoadRunA).map(_.value.version), Right(3L))
    // The registration is unchanged by the appends (contentSha256 covers the immutable part only).
    assertEquals(reg.registerRun(neptune, r).map(_.value), Right(IdempotentOutcome.Unchanged))
  }

  test("MINOR-1: crash after submit: a crashed invocation stays recorded for the next one") {
    val (_, reg) = registry()
    reg.registerRun(
      neptune,
      RunRegistration(GraphRunId, ManifestUri, sha(manifestLine), 2L, 1L, GraphPolicy)
    )
    reg.claim(neptune, G, GraphRunId, LoadRunA)
    reg.appendLoadRun(neptune, GraphRunId, LoadRunA)
    // invocation A dies here; the human abandons it; invocation B claims and appends itself
    reg.abandonLoad(neptune, G, LoadRunA, GraphRunId)
    assertEquals(code(reg.claim(neptune, G, GraphRunId, LoadRunB)), "OK")
    reg.appendLoadRun(neptune, GraphRunId, LoadRunB)
    assertEquals(
      reg.registryRun(neptune, GraphRunId).map(_.map(_.loadRunIds)),
      Right(Some(Vector(LoadRunA, LoadRunB)))
    )
  }

  test("activation is refused unless the occupant is this run LOADED") {
    val (_, reg) = registry()
    assertEquals(code(reg.activate(neptune, GraphRunId)), "NOT_LOADED")
    reg.claim(neptune, G, GraphRunId, LoadRunA)
    assertEquals(code(reg.activate(neptune, GraphRunId)), "NOT_LOADED")
    reg.markLoaded(neptune, G, LoadRunA)
    assertEquals(
      code(reg.activate(neptune, OtherGraphRunId)),
      "NOT_LOADED"
    )
    assertEquals(code(reg.activate(neptune, GraphRunId)), "OK")
    assertEquals(reg.active(neptune), Right(Some(GraphRunId)))
    // a same-run reload leaves ACTIVE unchanged
    reg.claim(neptune, G, GraphRunId, LoadRunB)
    assertEquals(reg.active(neptune), Right(Some(GraphRunId)))
  }

  test("S3 Vectors activation needs every named index LOADED; DYNAMODB needs RUN# LOADED") {
    val (_, reg) = registry()
    val i1 = OccupantSlot.Index("a")
    val i2 = OccupantSlot.Index("b")
    Vector(i1, i2).foreach(i => reg.claim(vectors, i, GraphRunId, LoadRunA))
    reg.markLoaded(vectors, i1, LoadRunA)
    assertEquals(code(reg.activate(vectors, GraphRunId, Vector("a", "b"))), "NOT_LOADED")
    assertEquals(code(reg.activate(vectors, GraphRunId)), "NOT_LOADED")
    reg.markLoaded(vectors, i2, LoadRunA)
    assertEquals(code(reg.activate(vectors, GraphRunId, Vector("a", "b"))), "OK")
    reg.registerRun(
      dynamo,
      RunRegistration(GraphRunId, ManifestUri, sha(manifestLine), 40L, 5483L, GraphPolicy)
    )
    assertEquals(code(reg.activate(dynamo, GraphRunId)), "NOT_LOADED")
    assertEquals(code(reg.recordRunOutcome(dynamo, GraphRunId, RegistryRunState.Loaded, 1)), "OK")
    assertEquals(
      code(reg.recordRunOutcome(dynamo, GraphRunId, RegistryRunState.Loaded, 1)),
      "VERSION_CONFLICT"
    )
    assertEquals(code(reg.activate(dynamo, GraphRunId)), "OK")
    assertEquals(reg.runs(dynamo, 10).map(_.map(_.state)), Right(Vector("LOADED")))
  }

  test(
    "activation race: a concurrent ACTIVE write between the read and the update is ACTIVATION_RACE"
  ) {
    val t = fakeTable()
    var raced = false
    val racing = new KeyValueTable {
      def tableName: String = t.tableName
      def get(key: ItemKey, consistent: Boolean) = t.get(key, consistent)
      def put(item: Item, condition: Option[Condition]) = t.put(item, condition)
      def update(key: ItemKey, c: Condition, s: Map[String, AttrValue], r: Set[String]) = {
        if (key.sk == "ACTIVE" && !raced) {
          raced = true
          t.put(
            Map(
              ItemKey.Pk -> AttrValue.S(key.pk),
              ItemKey.Sk -> AttrValue.S("ACTIVE"),
              "graphRunId" -> AttrValue.S(OtherGraphRunId),
              "version" -> AttrValue.N(1)
            ),
            None
          )
        }
        t.update(key, c, s, r)
      }
      def query(pk: String, p: Option[String], l: Int, s: Option[ItemKey], c: Boolean) =
        t.query(pk, p, l, s, c)
      def batchPut(items: Vector[Item]) = t.batchPut(items)
    }
    val reg = new ArtifactRegistry(ops(racing), () => "2026-11-23T10:00:00Z")
    reg.claim(neptune, G, GraphRunId, LoadRunA)
    reg.markLoaded(neptune, G, LoadRunA)
    assertEquals(code(reg.activate(neptune, GraphRunId)), "ACTIVATION_RACE")
    assertEquals(reg.active(neptune), Right(Some(OtherGraphRunId)))
    assertEquals(code(reg.activate(neptune, GraphRunId)), "OK")
    assertEquals(reg.active(neptune), Right(Some(GraphRunId)))
  }

  test("invalid run IDs are refused before any write") {
    val (t, reg) = registry()
    assertEquals(code(reg.claim(neptune, G, "run-x", LoadRunA)), "STORE:INVALID_RUN_ID")
    assertEquals(code(reg.claim(neptune, G, GraphRunId, "x")), "STORE:INVALID_RUN_ID")
    assertEquals(t.injector.calls(FakeKeyValueTable.Ops.Put), 0)
  }
}
