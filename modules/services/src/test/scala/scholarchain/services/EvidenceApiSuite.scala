package scholarchain.services

import munit.FunSuite
import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.services.TestSupport.*
import scholarchain.storage.ports.StoreError
import scholarchain.storage.testkit.{FakeKeyValueTable, InjectedFailure}

/**
 * The Evidence API (README "GET /v1/evidence/{evidenceId}", "Missing evidence"): stored items only,
 * always shown as the copy of a named bundle and query (S10-1 per-occurrence index, review NIT-D).
 */
class EvidenceApiSuite extends FunSuite {

  private val h = FunFixture[Harness](_ => new Harness(), _.close())

  /** A valid-shaped ID of the same kind that no record has: the last hex digit changed. */
  def otherId(kind: IdKind, id: String): String = {
    val last = id.last
    val swapped = id.dropRight(1) + (if (last == '0') '1' else '0')
    assert(StableIds.validate(kind, swapped).isRight, swapped)
    swapped
  }

  def cited(r: Res): Vector[String] =
    r.body("claims").arr.toVector.flatMap(_("evidenceIds").arr.map(_.str)).distinct

  h.test("every cited evidence ID resolves: the stored item of the answer's bundle and query") {
    s =>
      val r = s.query(q(RankingQuestion))
      assertEquals(r.status, 200, r.raw)
      val qid = r.body("queryId").str
      val bundleId = r.body("answer")("evidenceBundleId").str
      val bundle = s.backing.stores.bundles.get(qid, bundleId).toOption.flatten.get
      assert(cited(r).nonEmpty)
      cited(r).foreach { id =>
        val e = s.get(s"/v1/evidence/$id", Some(s.keys.read))
        assertEquals(e.status, 200, e.raw)
        val b = e.body
        val item = bundle.items.find(_.evidenceId == id).get
        assertEquals(b("evidenceId").str, id)
        assertEquals(b("queryId").str, qid)
        assertEquals(b("bundleId").str, bundleId)
        assertEquals(b("occurrence").str, "FIRST_BY_QUERY_ID")
        assertEquals(b("evidenceType").str, item.evidenceType.wire)
        assertEquals(b("sourceUri").str, item.sourceUri)
        assertEquals(b("sourceDataset").str, item.provenance.sourceType.wire)
        assertEquals(b("snapshot").str, item.provenance.snapshot)
        assertEquals(
          b("sourceRecordIds").arr.map(_.str).toVector,
          item.provenance.sourceRecordIds
        )
        assertEquals(b("score").num, item.score)
        assertEquals(b("provenance"), upickle.default.writeJs(item.provenance))
        assertEquals(b("text").strOpt, item.text.map(_.take(2000)))
        assertEquals(b("textTruncated").bool, item.text.exists(_.length > 2000))
        assertEquals(b("graphPath").arrOpt.map(_.map(_.str).toVector), item.graphPath)
        assertEquals(b("notStored").arr.map(_.str).toVector, Vector("textHash", "textS3Uri"))
        assertEquals(b("links")("queryEvidence").str, s"/v1/queries/$qid/evidence")
        assertEquals(e.header("Content-Type"), Some("application/json; charset=utf-8"))
      }
      // The answer links to the per-query evidence route.
      assertEquals(r.body("links")("evidence").str, s"/v1/queries/$qid/evidence")
  }

  h.test("the per-query route is exact: that query's own bundle, item for item") { s =>
    val r = s.query(q(RankingQuestion))
    val qid = r.body("queryId").str
    val bundleId = r.body("answer")("evidenceBundleId").str
    val bundle = s.backing.stores.bundles.get(qid, bundleId).toOption.flatten.get
    val e = s.get(s"/v1/queries/$qid/evidence", Some(s.keys.read))
    assertEquals(e.status, 200, e.raw)
    assertEquals(e.body("queryId").str, qid)
    assertEquals(e.body("bundleIds").arr.map(_.str).toVector, Vector(bundleId))
    val items = e.body("evidence").arr.toVector
    assertEquals(items.map(_("evidenceId").str), bundle.items.map(_.evidenceId))
    items.foreach { i =>
      assertEquals(i("queryId").str, qid)
      assertEquals(i("bundleId").str, bundleId)
      assertEquals(i("occurrence").str, "QUERY")
    }
    assert(cited(r).toSet.subsetOf(items.map(_("evidenceId").str).toSet))
  }

  h.test("NIT-D: one evidence ID in two queries; the bare route names its occurrence") { s =>
    val r1 = s.query(q(RankingQuestion))
    val r2 = s.query(q(RankingQuestion))
    val (q1, q2) = (r1.body("queryId").str, r2.body("queryId").str)
    assertNotEquals(q1, q2)
    val shared = cited(r1).toSet.intersect(cited(r2).toSet)
    assert(shared.nonEmpty)
    val lowest = Vector(q1, q2).min
    shared.foreach { id =>
      val bare = s.get(s"/v1/evidence/$id", Some(s.keys.read)).body
      assertEquals(bare("queryId").str, lowest)
      assertEquals(bare("occurrence").str, "FIRST_BY_QUERY_ID")
      Vector(q1, q2).foreach { qid =>
        val per = s.get(s"/v1/queries/$qid/evidence", Some(s.keys.read)).body
        val item = per("evidence").arr.find(_("evidenceId").str == id).get
        assertEquals(item("queryId").str, qid)
        assertEquals(item("occurrence").str, "QUERY")
      }
    }
  }

  h.test("missing evidence and unknown queries are 404; malformed IDs are 400, never echoed") { s =>
    val r = s.query(q(RankingQuestion))
    val ev = cited(r).head
    val qid = r.body("queryId").str
    val missing = s.get(s"/v1/evidence/${otherId(IdKind.Evidence, ev)}", Some(s.keys.read))
    assertEquals(missing.status, 404, missing.raw)
    assertEquals(missing.code, "EVIDENCE_NOT_FOUND")
    assert(missing.body("traceId").str.startsWith("run1:"))
    val noQuery =
      s.get(s"/v1/queries/${otherId(IdKind.QueryPlan, qid)}/evidence", Some(s.keys.read))
    assertEquals(noQuery.status, 404)
    assertEquals(noQuery.code, "QUERY_NOT_FOUND")
    Vector("ev1:", "zqxj-sentinel", "qp1:" + "a" * 8, qid).foreach { bad =>
      val e = s.get(s"/v1/evidence/$bad", Some(s.keys.read))
      assertEquals(e.status, 400, bad)
      assertEquals(e.code, "INVALID_EVIDENCE_ID")
      assert(!e.raw.contains("zqxj"), e.raw)
    }
    Vector("qp1:", "zqxj-sentinel", ev).foreach { bad =>
      val e = s.get(s"/v1/queries/$bad/evidence", Some(s.keys.read))
      assertEquals(e.status, 400, bad)
      assertEquals(e.code, "INVALID_QUERY_ID")
      assert(!e.raw.contains("zqxj"), e.raw)
    }
  }

  h.test("scopes: read only; query and audit keys are 403, no key 401, a wrong key 401") { s =>
    val r = s.query(q(RankingQuestion))
    val ev = cited(r).head
    val qid = r.body("queryId").str
    Vector(s"/v1/evidence/$ev", s"/v1/queries/$qid/evidence").foreach { p =>
      assertEquals(s.get(p, Some(s.keys.read)).status, 200)
      assertEquals(s.get(p, Some(s.keys.query)).code, "FORBIDDEN")
      assertEquals(s.get(p, Some(s.keys.audit)).code, "FORBIDDEN")
      assertEquals(s.get(p, None).code, "AUTH_REQUIRED")
      val wrong = s.get(p, Some(freshKey()))
      assertEquals(wrong.status, 401)
      assertEquals(wrong.code, "AUTH_INVALID")
    }
  }

  h.test("store failures: throttling 503, other failures 502, then the read breaker opens") { s =>
    val r = s.query(q(RankingQuestion))
    val ev = cited(r).head
    val inj = s.bundleTable.injector
    val op = FakeKeyValueTable.Ops.Query
    // Storage retries 5 attempts per call; the services retry once more (store.retries = 1).
    inj.inject(op, Vector.fill(10)(InjectedFailure(StoreError.throttled()))*)
    val t = s.get(s"/v1/evidence/$ev", Some(s.keys.read))
    assertEquals(t.status, 503, t.raw)
    assertEquals(t.code, "DOWNSTREAM_THROTTLED")
    inj.inject(op, InjectedFailure(StoreError.validation("BAD", "zqxj-store-text")))
    val f = s.get(s"/v1/evidence/$ev", Some(s.keys.read))
    assertEquals(f.status, 502)
    assertEquals(f.code, "DOWNSTREAM_FAILURE")
    assert(!f.raw.contains("zqxj"))
    // Five consecutive downstream failures open the read breaker (failure-threshold 5).
    inj.inject(op, Vector.fill(3)(InjectedFailure(StoreError.validation("BAD", "x")))*)
    (1 to 3).foreach(_ => assertEquals(s.get(s"/v1/evidence/$ev", Some(s.keys.read)).status, 502))
    val calls = inj.calls(op)
    val open = s.get(s"/v1/evidence/$ev", Some(s.keys.read))
    assertEquals(open.status, 503)
    assertEquals(open.code, "SERVICE_UNAVAILABLE")
    assertEquals(inj.calls(op), calls, "an open breaker sends nothing to the store")
    assertEquals(s.get("/readyz", None).code, "NOT_READY")
    assertEquals(s.get("/healthz", None).status, 200)
  }
}
