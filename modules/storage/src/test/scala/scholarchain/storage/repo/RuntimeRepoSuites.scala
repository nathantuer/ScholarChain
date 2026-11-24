package scholarchain.storage.repo

import munit.FunSuite
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.ports.*
import scholarchain.storage.testkit.{FakeObjectStore, InjectedFailure}
import scholarchain.storage.uri.S3Location

/** `EvidenceBundle` (section 4.4, section 9 `EvidenceBundleStoreSuite`). */
class EvidenceBundleStoreSuite extends FunSuite {

  private val b = bundle(Some("a" * 2000))
  private val size = canonicalBytes(b)
  private val other = bundle(None, "s3://example-store-bucket/scholarchain/graph/works/v.json")

  private def repo(threshold: Long) = {
    val t = fakeTable()
    val s = new FakeObjectStore
    (t, s, new EvidenceBundles(ops(t), s, retrier, StoreRoot, threshold, 100))
  }

  test("a bundle of exactly the threshold is stored inline; read back equal") {
    val (t, s, r) = repo(size)
    assertEquals(
      r.put(b).map(x => (x._1, x._2.value)),
      Right((BundleStorage.Inline, IdempotentOutcome.Created))
    )
    assertEquals(s.locations, Vector.empty)
    assertEquals(t.snapshot.head.get("storage"), Some(AttrValue.S("INLINE")))
    assertEquals(t.snapshot.head.get("itemCount"), Some(AttrValue.N(1)))
    assertEquals(r.get(b.queryId, b.bundleId), Right(Some(b)))
  }

  test(
    "threshold + 1 byte: S3 object first, then a pointer item with bundleS3Uri and bundleSha256"
  ) {
    val (t, s, r) = repo(size - 1)
    assertEquals(r.put(b).map(_._1), Right(BundleStorage.S3))
    val hex = b.bundleId.stripPrefix("eb1:")
    val loc = S3Location("example-store-bucket", s"scholarchain/reports/evidence-bundles/$hex.json")
    assertEquals(s.locations, Vector(loc))
    val item = t.snapshot.head
    assertEquals(item.get("storage"), Some(AttrValue.S("S3")))
    assertEquals(item.get("bundleS3Uri"), Some(AttrValue.S(s"s3://${loc.bucket}/${loc.key}")))
    assertEquals(item.get(Attr.Record), None)
    assertEquals(r.get(b.queryId, b.bundleId), Right(Some(b)))
    assertEquals(r.put(b).map(_._2.value), Right(IdempotentOutcome.Unchanged))
  }

  test(
    "hash check on read: a changed S3 object is BUNDLE_HASH_MISMATCH; a missing one BUNDLE_OBJECT_MISSING"
  ) {
    val (t, s, r) = repo(size - 1)
    r.put(b)
    val loc = s.locations.head
    s.seed(loc, utf8("{}"), Map.empty)
    assertEquals(r.get(b.queryId, b.bundleId).left.map(_.code), Left("BUNDLE_HASH_MISMATCH"))
    val r2 = new EvidenceBundles(ops(t), new FakeObjectStore, retrier, StoreRoot, size - 1, 100)
    assertEquals(r2.get(b.queryId, b.bundleId).left.map(_.code), Left("BUNDLE_OBJECT_MISSING"))
  }

  test("hash check on read of an inline record: CONTENT_HASH_MISMATCH") {
    val (t, _, r) = repo(size)
    r.put(b)
    val item = t.snapshot.head
    t.put(item.updated(Attr.Record, AttrValue.S("{}")), None)
    assertEquals(r.get(b.queryId, b.bundleId).left.map(_.code), Left("CONTENT_HASH_MISMATCH"))
  }

  test("an invalid bundle is refused; other content at the object key is BUNDLE_OBJECT_CONFLICT") {
    val (_, s, r) = repo(size - 1)
    assertEquals(
      r.put(b.copy(bundleId = "eb1:" + "0" * 64)).left.map(_.code),
      Left("INVALID_RECORD")
    )
    val hex = b.bundleId.stripPrefix("eb1:")
    s.seed(
      S3Location("example-store-bucket", s"scholarchain/reports/evidence-bundles/$hex.json"),
      utf8("x"),
      Map("scholarchain-sha256" -> sha("x"))
    )
    assertEquals(r.put(b).left.map(_.code), Left("BUNDLE_OBJECT_CONFLICT"))
  }

  test("every bundle of a query, paged; a throttled object write is retried") {
    val (_, s, r) = repo(size - 1)
    s.injector.inject(FakeObjectStore.Ops.Put, InjectedFailure(StoreError.throttled()))
    r.put(b)
    r.put(other)
    assertEquals(
      r.forQuery(queryId).map(_.map(_.bundleId).toSet),
      Right(Set(b.bundleId, other.bundleId))
    )
  }
}

/** `QuerySession` (section 4.3, section 9 `QuerySessionSuite`). */
class QuerySessionSuite extends FunSuite {

  private def repo() = {
    val t = fakeTable()
    (t, new QuerySessions(ops(t), 300L * 1024L))
  }

  test("plans and answers are saved under the request run and carry no expiresAt") {
    val (t, r) = repo()
    assertEquals(
      r.savePlan(queryPlan, "2026-11-23T10:00:00Z").map(_.value),
      Right(IdempotentOutcome.Created)
    )
    assertEquals(
      r.saveAnswer(answerResponse, "2026-11-23T10:00:01Z").map(_.value),
      Right(IdempotentOutcome.Created)
    )
    assertEquals(
      t.snapshot.flatMap(ItemKey.of).map(_.sk),
      Vector(s"ANSWER#${answerResponse.answerId}", s"PLAN#$queryId")
    )
    assert(t.snapshot.forall(_.get(QuerySessions.ExpiresAt).isEmpty))
    assert(t.snapshot.forall(_.get(ItemKey.Pk).contains(AttrValue.S(RuntimeRunId))))
    assertEquals(r.plan(RuntimeRunId, queryId), Right(Some(queryPlan)))
    assertEquals(r.answer(RuntimeRunId, answerResponse.answerId), Right(Some(answerResponse)))
    assertEquals(r.session(RuntimeRunId).map(_.size), Right(2))
    assertEquals(
      r.savePlan(queryPlan, "2026-11-23T10:00:00Z").map(_.value),
      Right(IdempotentOutcome.Unchanged)
    )
  }

  test("a write with expiresAt is refused TTL_ON_CITED_ITEM and writes nothing") {
    val (t, r) = repo()
    assertEquals(
      r.savePlan(queryPlan, "2026-11-23T10:00:00Z", Some(1800000000L)).left.map(_.code),
      Left("TTL_ON_CITED_ITEM")
    )
    assertEquals(
      r.saveAnswer(answerResponse, "2026-11-23T10:00:00Z", Some(1800000000L)).left.map(_.code),
      Left("TTL_ON_CITED_ITEM")
    )
    assertEquals(t.snapshot, Vector.empty)
  }

  test("an invalid plan is refused INVALID_RECORD") {
    val (_, r) = repo()
    assertEquals(
      r.savePlan(queryPlan.copy(question = "other"), "2026-11-23T10:00:00Z").left.map(_.code),
      Left("INVALID_RECORD")
    )
  }
}

/** `EntityLinkCache` (section 4.2, section 9 `EntityLinkLoaderSuite` repository part). */
class EntityLinkCacheSuite extends FunSuite {

  private def link(key: String, kind: LinkKind, researcher: String = researcherA) =
    EntityLink(
      key,
      GraphRunId,
      researcher,
      "CLUSTERED",
      "Josiah Carberry",
      kind,
      Vector(coauthorEdgeId)
    )

  test("an ORCID link is stored and found in its graph run only") {
    val t = fakeTable()
    val c = new EntityLinkCache(ops(t), 300L * 1024L, 20)
    val l = link(s"orcid:$Orcid", LinkKind.Orcid)
    assertEquals(c.put(l).map(_.value), Right(IdempotentOutcome.Created))
    assertEquals(c.put(l).map(_.value), Right(IdempotentOutcome.Unchanged))
    assertEquals(
      t.snapshot.flatMap(ItemKey.of),
      Vector(ItemKey(s"orcid:$Orcid", s"$GraphRunId#$researcherA"))
    )
    assertEquals(c.lookup(s"orcid:$Orcid", GraphRunId), Right(Vector(l)))
    assertEquals(c.lookup(s"orcid:$Orcid", OtherGraphRunId), Right(Vector.empty))
  }

  test("an ambiguous name lists every candidate; above the bound it is RESULT_BOUND_EXCEEDED") {
    val t = fakeTable()
    val key = get(EntityLink.nameKey("Josiah  Carberry"))
    val c1 = new EntityLinkCache(ops(t), 300L * 1024L, 1)
    val c2 = new EntityLinkCache(ops(t), 300L * 1024L, 2)
    c2.put(link(key, LinkKind.Name))
    c2.put(link(key, LinkKind.Name, researcherB))
    assertEquals(
      c2.lookup(key, GraphRunId).map(_.map(_.researcherId).toSet),
      Right(Set(researcherA, researcherB))
    )
    assertEquals(c1.lookup(key, GraphRunId).left.map(_.code), Left("RESULT_BOUND_EXCEEDED"))
  }

  test("invalid links are refused with every reason; a name key over 2,048 bytes is KEY_TOO_LONG") {
    val c = new EntityLinkCache(ops(fakeTable()), 300L * 1024L, 20)
    val bad = EntityLink("orcid:", "run-x", "w1:x", "MAYBE", " ", LinkKind.Name, Vector.empty)
    val msg = c.put(bad).left.map(e => (e.code, e.message.split("; ").length))
    assertEquals(msg, Left(("INVALID_ENTITY_LINK", 6)))
    assertEquals(
      c.put(link("name:" + "a" * 2050, LinkKind.Name)).left.map(_.code),
      Left("KEY_TOO_LONG")
    )
  }

  test("NIT-6 (S8-1): items are written with schemaVersion 2; readers accept 1 and 2 only") {
    val t = fakeTable()
    val c = new EntityLinkCache(ops(t), 300L * 1024L, 20)
    val l = link(s"orcid:$Orcid", LinkKind.Orcid)
    assertEquals(c.item(l).map(_.get(Attr.SchemaVersion)), Right(Some(AttrValue.N(2))))
    c.put(l)
    val stored = t.snapshot.head
    Vector(1, 2, 3).foreach { v =>
      t.put(stored.updated(Attr.SchemaVersion, AttrValue.N(v)), None)
      val got = c.lookup(s"orcid:$Orcid", GraphRunId).left.map(_.code)
      assertEquals(got, if (v == 3) Left("CORRUPT_ITEM") else Right(Vector(l)), s"version $v")
    }
  }

  test("S7-5: evidenceIdsOmitted is absent at 0 and stored, read back and validated otherwise") {
    val t = fakeTable()
    val c = new EntityLinkCache(ops(t), 300L * 1024L, 20)
    val complete = link(s"orcid:$Orcid", LinkKind.Orcid)
    assert(!scholarchain.core.json.Json.canonical(complete).contains("evidenceIdsOmitted"))
    assertEquals(c.item(complete).map(_.get("evidenceIdsOmitted")), Right(None))
    val bounded = link("mention:am1:" + "0" * 64, LinkKind.Mention).copy(evidenceIdsOmitted = 4L)
    assertEquals(c.item(bounded).map(_.get("evidenceIdsOmitted")), Right(Some(ItemCodec.num(4))))
    c.put(bounded)
    assertEquals(c.lookup(bounded.lookupKey, GraphRunId), Right(Vector(bounded)))
    assertEquals(
      c.put(bounded.copy(evidenceIdsOmitted = -1L)).left.map(_.code),
      Left("INVALID_ENTITY_LINK")
    )
  }
}

/** `ResearcherMetricCache` (section 4.6). */
class ResearcherMetricCacheSuite extends FunSuite {

  test("one item per researcher and window under the graph run; GetItem and the all-window query") {
    val t = fakeTable()
    val c = new ResearcherMetricCache(ops(t), 300L * 1024L)
    val m1 = metrics("w2020-2025", 2020, 2025)
    val m2 = metrics("w2016-2020", 2016, 2020)
    assertEquals(c.put(m1).map(_.value), Right(IdempotentOutcome.Created))
    c.put(m2)
    assertEquals(
      t.snapshot.flatMap(ItemKey.of).map(_.sk),
      Vector(s"$GraphRunId#w2016-2020", s"$GraphRunId#w2020-2025")
    )
    assertEquals(
      t.snapshot.head.get(Attr.ProvenanceIds),
      Some(AttrValue.L(Vector(AttrValue.S(coauthorEdgeId))))
    )
    assertEquals(c.get(researcherA, GraphRunId, "w2020-2025"), Right(Some(m1)))
    assertEquals(c.allWindows(researcherA, GraphRunId), Right(Vector(m2, m1)))
    assertEquals(c.get(researcherA, OtherGraphRunId, "w2020-2025"), Right(None))
  }

  test("reload: created then unchanged, fake state equal; changed content is a Conflict") {
    val t = fakeTable()
    val c = new ResearcherMetricCache(ops(t), 300L * 1024L)
    val m = metrics("w2020-2025", 2020, 2025)
    c.put(m)
    val state = t.snapshot
    assertEquals(c.put(m).map(_.value), Right(IdempotentOutcome.Unchanged))
    assertEquals(t.snapshot, state)
    val stored = state.head.get(Attr.ContentSha256).collect { case AttrValue.S(h) => h }
    assertEquals(
      c.put(m.copy(bridgeScore = Some(0.75))).map(_.value),
      Right(IdempotentOutcome.Conflict("CONTENT_CONFLICT", stored))
    )
    assertEquals(t.snapshot, state)
  }

  test("an invalid record and an item over the threshold are refused") {
    val c = new ResearcherMetricCache(ops(fakeTable()), 300L * 1024L)
    assertEquals(c.put(metrics("w2020-2025", 2021, 2025)).left.map(_.code), Left("INVALID_RECORD"))
    val small = new ResearcherMetricCache(ops(fakeTable()), 100L)
    assertEquals(
      small.put(metrics("w2020-2025", 2020, 2025)).left.map(_.code),
      Left("ITEM_TOO_LARGE")
    )
    assertEquals(c.get(researcherA, "x", "w").left.map(_.code), Left("INVALID_RUN_ID"))
  }
}
