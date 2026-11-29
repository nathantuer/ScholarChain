package scholarchain.storage.runtime

import java.nio.file.{Files, Path}

import munit.FunSuite
import scholarchain.core.model.LoadTarget
import scholarchain.storage.fixtures.ActivationFixture
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.ports.{AttrValue, ItemKey}
import scholarchain.storage.repo.*
import scholarchain.storage.uri.S3Location

/**
 * `GraphRunActivation.activate` (STORAGE.md section 4.5, "Activation", work order St14-2) over the
 * storage fakes: a fully loaded run is activated and `LiveGraphRun.open` then serves it; every
 * refusal leaves the registry table byte-identical (no write); a repeat call writes nothing;
 * another `ACTIVE` run is switched only when named.
 */
class GraphRunActivationSuite extends FunSuite {

  private val tmp = FunFixture[Path](
    _ => Files.createTempDirectory("graph-run-activation-"),
    d => LiveGraphRun.deleteTree(d)
  )

  private def activate(
      f: ActivationFixture,
      run: String = GraphRunId,
      consistentWith: Vector[StoreInstance] = Vector.empty,
      replace: Option[String] = None
  ) =
    GraphRunActivation.activate(
      f.registry,
      f.objects,
      retrier,
      GraphRoot,
      f.stores,
      run,
      RuntimeRunId,
      consistentWith,
      replace
    )

  /** Asserts a refusal with `code` and that the registry table did not change. */
  private def refused(
      f: ActivationFixture,
      code: String,
      consistentWith: Vector[StoreInstance] = Vector.empty,
      run: String = GraphRunId,
      replace: Option[String] = None
  ): Refusal = {
    val before = f.table.snapshot
    val r = activate(f, run, consistentWith, replace)
    assertEquals(r.left.map(_.map(_.code)), Left(Right(code)), r.toString)
    assertEquals(f.table.snapshot, before, s"$code wrote to the registry")
    r.left.toOption.get.toOption.get
  }

  private def open(
      f: ActivationFixture,
      d: Path,
      consistentWith: Vector[StoreInstance] = Vector()
  ) =
    LiveGraphRun.open(
      f.registry,
      f.objects,
      retrier,
      GraphRoot,
      f.stores,
      RuntimeRunId,
      downloadParent = d,
      consistentWith = consistentWith
    )

  tmp.test("a fully loaded run is activated; LiveGraphRun.open then serves it") { d =>
    val f = new ActivationFixture(d).standard()
    assertEquals(open(f, d).left.map(_.code), Left("NO_ACTIVE_RUN"))
    val a = activate(f).fold(e => fail(e.toString), identity)
    assertEquals(a.written, Vector(f.stores.activeStore -> None))
    assertEquals(a.unchanged, Vector())
    assertEquals(a.manifestUri, f.s3Uri)
    assertEquals(a.manifestSha256, sha(f.s3Line))
    assertEquals(a.policyVersion, GraphPolicy)
    assertEquals(a.windowLabels, Vector("w2016-2020", "w2021-2025"))
    assertEquals(f.registry.active(f.stores.activeStore), Right(Some(GraphRunId)))
    assertEquals(f.registry.active(f.stores.tablesStore), Right(None), "tables ACTIVE not written")
    val run = open(f, d).fold(e => fail(s"${e.code} ${e.message}"), identity)
    assertEquals(run.graphRunId, GraphRunId)
    assertEquals(run.windowLabels, Vector("w2016-2020", "w2021-2025"))
    run.close()
  }

  tmp.test("with Neptune in the set: Neptune ACTIVE first, both name the run, open succeeds") { d =>
    val f = new ActivationFixture(d).standard()
    f.loadNeptune()
    val a = activate(f, consistentWith = Vector(f.neptune)).fold(e => fail(e.toString), identity)
    assertEquals(a.written.map(_._1), Vector(f.neptune, f.stores.activeStore))
    assertEquals(f.registry.active(f.neptune), Right(Some(GraphRunId)))
    val run = open(f, d, Vector(f.neptune)).fold(e => fail(s"${e.code} ${e.message}"), identity)
    run.close()
  }

  tmp.test("a repeat call writes nothing and reports every store unchanged") { d =>
    val f = new ActivationFixture(d).standard()
    assert(activate(f).isRight)
    val before = f.table.snapshot
    val again = activate(f).fold(e => fail(e.toString), identity)
    assertEquals(again.written, Vector())
    assertEquals(again.unchanged, Vector(f.stores.activeStore))
    assertEquals(f.table.snapshot, before)
  }

  tmp.test("unknown run: UNKNOWN_RUN, no write") { d =>
    val f = new ActivationFixture(d).standard()
    refused(f, "UNKNOWN_RUN", run = OtherGraphRunId)
    refused(f, "INVALID_RUN_ID", run = "graph-1")
  }

  tmp.test("not loaded: VERIFIED or FAILED everywhere is NOT_LOADED, no write") { d =>
    val f = new ActivationFixture(d)
    f.registerDynamo(loaded = false)
    f.registerTables(loaded = false)
    refused(f, "NOT_LOADED")
    f.registry.recordRunOutcome(f.stores.activeStore, GraphRunId, RegistryRunState.Failed, 1L)
    val r = refused(f, "NOT_LOADED")
    assert(r.detail.contains("FAILED"), r.detail)
  }

  tmp.test("partially loaded: metric cache LOADED, entity links absent, LOADING or Neptune not") {
    d =>
      val f = new ActivationFixture(d)
      f.registerDynamo()
      val r = refused(f, "PARTIALLY_LOADED")
      assert(r.detail.contains(s"${f.stores.tablesStore.pk} absent"), r.detail)
      f.registerTables(loaded = false)
      f.registry.recordRunOutcome(f.stores.tablesStore, GraphRunId, RegistryRunState.Loading, 1L)
      refused(f, "PARTIALLY_LOADED")
      val g = new ActivationFixture(d).standard()
      g.loadNeptune(loaded = false)
      val n = refused(g, "PARTIALLY_LOADED", Vector(g.neptune))
      assert(n.detail.contains(s"${g.neptune.pk} LOADING"), n.detail)
  }

  tmp.test("abandoned: the Neptune occupant FAILED by abandon-load is RUN_ABANDONED") { d =>
    val f = new ActivationFixture(d).standard()
    f.loadNeptune(loaded = false)
    assert(f.registry.abandonLoad(f.neptune, OccupantSlot.Graph, LoadRunA, GraphRunId).isRight)
    refused(f, "RUN_ABANDONED", Vector(f.neptune))
  }

  tmp.test("inconsistent stores: Neptune holds another run, policy, hash, manifest, files") { d =>
    val f = new ActivationFixture(d).standard()
    f.loadNeptune(run = OtherGraphRunId)
    val r = refused(f, "STORE_INCONSISTENT", Vector(f.neptune))
    assert(r.detail.startsWith("GRAPH_HOLDS_OTHER_RUN"), r.detail)

    val p = new ActivationFixture(d)
    p.register(p.stores.activeStore, p.dynamoUri, p.dynamoLine, loaded = true, policy = "other-p")
    p.registerTables()
    val pr = refused(p, "STORE_INCONSISTENT")
    assert(pr.detail.startsWith("POLICY_VERSION_MISMATCH"), pr.detail)

    val h = new ActivationFixture(d).standard()
    val k = ItemKey(h.stores.tablesStore.pk, s"RUN#$GraphRunId")
    val item = h.table.get(k, consistent = true).toOption.flatten.get
    h.table.put(item + ("manifestUri" -> AttrValue.S(s"s3a://$Bucket/elsewhere.json")), None)
    val hr = refused(h, "STORE_INCONSISTENT")
    assert(hr.detail.startsWith("CONTENT_HASH_MISMATCH"), hr.detail)

    val m = new ActivationFixture(d).standard()
    m.objects.seed(S3Location(Bucket, m.dynamoKey), utf8(m.dynamoLine + " "), Map.empty)
    val mr = refused(m, "STORE_INCONSISTENT")
    assert(mr.detail.startsWith("MANIFEST_SHA_MISMATCH"), mr.detail)

    val v = new ActivationFixture(d).standard()
    v.objects.seed(S3Location(Bucket, MarkerKey), utf8("{}"), Map.empty)
    val vr = refused(v, "STORE_INCONSISTENT")
    assert(vr.detail.nonEmpty, vr.detail)
  }

  tmp.test("the metric cache registration must name a DYNAMODB manifest (target check)") { d =>
    val f = new ActivationFixture(d)
    f.register(f.stores.activeStore, f.s3Uri, f.s3Line, loaded = true)
    f.registerTables()
    val r = refused(f, "STORE_INCONSISTENT")
    assert(r.detail.startsWith("TARGET_MISMATCH"), r.detail)
  }

  tmp.test("another ACTIVE run: refused unless --replace-active names it; then switched") { d =>
    val f = new ActivationFixture(d).standard()
    f.table.put(
      Map(
        ItemKey.Pk -> AttrValue.S(f.stores.activeStore.pk),
        ItemKey.Sk -> AttrValue.S("ACTIVE"),
        "graphRunId" -> AttrValue.S(OtherGraphRunId),
        "version" -> AttrValue.N(BigDecimal(1))
      ),
      None
    )
    val r = refused(f, "OTHER_RUN_ACTIVE")
    assert(r.detail.contains(s"--replace-active $OtherGraphRunId"), r.detail)
    refused(f, "OTHER_RUN_ACTIVE", replace = Some(LoadRunA)) // names a run that is not ACTIVE
    val a = activate(f, replace = Some(OtherGraphRunId)).fold(e => fail(e.toString), identity)
    assertEquals(a.written, Vector(f.stores.activeStore -> Some(OtherGraphRunId)))
    assertEquals(f.registry.active(f.stores.activeStore), Right(Some(GraphRunId)))
    // Once switched, the stale --replace-active no longer names any ACTIVE run.
    refused(f, "REPLACE_ACTIVE_MISMATCH", replace = Some(OtherGraphRunId))
  }

  tmp.test("S3_VECTORS in the set is UNSUPPORTED_STORE") { d =>
    val f = new ActivationFixture(d).standard()
    refused(f, "UNSUPPORTED_STORE", Vector(StoreInstance(LoadTarget.S3Vectors, "b")))
  }
}
