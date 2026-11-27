package scholarchain.services

import munit.FunSuite
import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.model.TraceAvailability
import scholarchain.services.TestSupport.*
import scholarchain.storage.ports.StoreError
import scholarchain.storage.repo.{ExecutionTraces, KeyValueOps}
import scholarchain.storage.testkit.{FakeKeyValueTable, InjectedFailure}

/**
 * The Explain and audit API (README "GET /v1/explain/{queryId}", decision D10-D5): stored records
 * only, every trace marker exactly as stored, `audit` scope.
 */
class ExplainApiSuite extends FunSuite {

  private val h = FunFixture[Harness](_ => new Harness(), _.close())

  private def explain(s: Harness, qid: String, key: Option[String]): Res =
    s.get(s"/v1/explain/$qid", key)

  h.test("explain returns the stored audit, plan, trace and claim outcomes exactly as stored") {
    s =>
      val r = s.query(q(RankingQuestion))
      assertEquals(r.status, 200, r.raw)
      val qid = r.body("queryId").str
      val e = explain(s, qid, Some(s.keys.audit))
      assertEquals(e.status, 200, e.raw)
      val b = e.body
      val audit = s.backing.stores.audits.get(qid).toOption.flatten.get
      val trace = s.backing.stores.traces.get(qid).toOption.flatten.get
      assertEquals(
        b.obj.keySet.toSet,
        Set(
          "queryId",
          "runId",
          "answerId",
          "verificationStatus",
          "plan",
          "audit",
          "executionTraceStatus",
          "executionTrace",
          "claimVerification",
          "links"
        )
      )
      assertEquals(b("queryId").str, qid)
      assertEquals(b("runId").str, r.header("X-Trace-Id").get)
      assertEquals(b("answerId").str, r.body("answer")("answerId").str)
      assertEquals(b("audit"), upickle.default.writeJs(audit))
      assertEquals(b("plan"), upickle.default.writeJs(audit.plan))
      assertEquals(b("executionTraceStatus").str, "STORED")
      assertEquals(b("executionTrace"), upickle.default.writeJs(trace))
      // Every marker is the stored one, including the items the runtime cannot observe.
      val items = Vector(
        "retrievalModes" -> trace.retrievalModes.availability,
        "queryTemplateIds" -> trace.queryTemplateIds.availability,
        "indexesQueried" -> trace.indexesQueried.availability,
        "metadataFilters" -> trace.metadataFilters.availability,
        "scoreComponents" -> trace.scoreComponents.availability,
        "retryCounters" -> trace.retryCounters.availability,
        "cacheCounters" -> trace.cacheCounters.availability
      )
      items.foreach { (k, a) =>
        assertEquals(b("executionTrace")(k)("availability").str, a.wire, k)
        if (a != TraceAvailability.Recorded)
          assertEquals(b("executionTrace")(k)("values").arr.size, 0)
      }
      // RAG.md 13.14: these three are never instrumented; nothing is filled in for them.
      Vector("queryTemplateIds", "retryCounters", "cacheCounters").foreach { k =>
        assertEquals(b("executionTrace")(k)("availability").str, "NOT_INSTRUMENTED", k)
      }
      assertEquals(b("executionTrace")("scoreComponents")("availability").str, "NOT_APPLICABLE")
      // Claim verification outcomes are the stored answer's.
      val cv = b("claimVerification")
      assertEquals(cv("status").str, "STORED")
      val claims = r.body("claims").arr.toVector
      assertEquals(cv("claims").arr.size, claims.size)
      cv("claims").arr.zip(claims).foreach { (x, c) =>
        assertEquals(x("claimId"), c("claimId"))
        assertEquals(x("verificationStatus"), c("verificationStatus"))
        assertEquals(x("evidenceIds"), c("evidenceIds"))
      }
      assertEquals(b("verificationStatus").str, audit.verificationStatus.wire)
      assertEquals(b("audit")("evidenceIds").arr.map(_.str).toVector, audit.evidenceIds)
      assert(b("audit")("promptVersions").obj.nonEmpty)
      assertEquals(b("links")("evidence").str, s"/v1/queries/$qid/evidence")
  }

  h.test("an abstention is explained too (its audit is stored, L9-3)") { s =>
    val r = s.query(q(UnknownPersonQuestion))
    assertEquals(r.status, 200, r.raw)
    assert(r.body("answer")("abstained").bool)
    val e = explain(s, r.body("queryId").str, Some(s.keys.audit))
    assertEquals(e.status, 200, e.raw)
    assertEquals(e.body("audit")("abstained").bool, true)
  }

  test("a trace that is not stored is reported NOT_STORED, never reconstructed") {
    val s = new Harness(wrapStores =
      (st, fx) =>
        st.copy(traces =
          new ExecutionTraces(KeyValueOps(new FakeKeyValueTable("empty"), fx.retrier), 300000L)
        )
    )
    try {
      val r = s.query(q(RankingQuestion))
      val e = explain(s, r.body("queryId").str, Some(s.keys.audit))
      assertEquals(e.status, 200, e.raw)
      assertEquals(e.body("executionTraceStatus").str, "NOT_STORED")
      assertEquals(e.body("executionTrace"), ujson.Null)
    } finally s.close()
  }

  h.test("scopes: audit only; read and query keys are 403, no key 401") { s =>
    val qid = s.query(q(RankingQuestion)).body("queryId").str
    assertEquals(explain(s, qid, Some(s.keys.audit)).status, 200)
    assertEquals(explain(s, qid, Some(s.keys.all)).status, 200)
    assertEquals(explain(s, qid, Some(s.keys.read)).code, "FORBIDDEN")
    assertEquals(explain(s, qid, Some(s.keys.query)).code, "FORBIDDEN")
    val none = explain(s, qid, None)
    assertEquals(none.status, 401)
    assertEquals(none.header("WWW-Authenticate").isDefined, true)
  }

  h.test("unknown queries are 404; malformed IDs are 400 and never echoed") { s =>
    val qid = s.query(q(RankingQuestion)).body("queryId").str
    val other = qid.dropRight(1) + (if (qid.last == '0') '1' else '0')
    assert(StableIds.validate(IdKind.QueryPlan, other).isRight)
    val r = explain(s, other, Some(s.keys.audit))
    assertEquals(r.status, 404)
    assertEquals(r.code, "QUERY_NOT_FOUND")
    Vector("qp1:", "zqxj-sentinel", "run1:00000000-0000-4000-8000-000000000001").foreach { bad =>
      val e = explain(s, bad, Some(s.keys.audit))
      assertEquals(e.status, 400, bad)
      assertEquals(e.code, "INVALID_QUERY_ID")
      assert(!e.raw.contains("zqxj"))
    }
  }

  h.test("a throttled audit store is 503 with a trace ID; the store text is never returned") { s =>
    val qid = s.query(q(RankingQuestion)).body("queryId").str
    s.fixture.sessionTable.injector.inject(
      FakeKeyValueTable.Ops.Get,
      Vector.fill(10)(InjectedFailure(StoreError.throttled("zqxj-store")))*
    )
    val e = explain(s, qid, Some(s.keys.audit))
    assertEquals(e.status, 503, e.raw)
    assertEquals(e.code, "DOWNSTREAM_THROTTLED")
    assert(e.body("traceId").str.startsWith("run1:"))
    assert(!e.raw.contains("zqxj"))
  }
}
