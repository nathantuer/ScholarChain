package scholarchain.services

import munit.FunSuite
import scholarchain.core.ids.RunIds
import scholarchain.rag.runtime.RequestConstraints
import scholarchain.services.TestSupport.*

/** `POST /v1/query`, synchronous (README "Required tests": successful query, constraints). */
class QueryApiSuite extends FunSuite {

  private val h = FunFixture[Harness](_ => new Harness(), _.close())

  h.test("a synchronous query reaches an evidence-backed answer (200)") { s =>
    val r = s.query(q(RankingQuestion))
    assertEquals(r.status, 200, r.raw)
    val b = r.body
    assertEquals(b("mode").str, "synchronous")
    assert(b("queryId").str.startsWith("qp1:"))
    assertEquals(b("answer")("verificationStatus").str, "VERIFIED")
    assert(!b("answer")("abstained").bool)
    val claims = b("claims").arr
    assert(claims.nonEmpty)
    claims.foreach(c => assert(c("evidenceIds").arr.nonEmpty, c))
    val cited = claims.flatMap(_("evidenceIds").arr.map(_.str)).toSet
    val evidence = b("evidence").arr
    assertEquals(evidence.map(_("evidenceId").str).toSet, cited)
    evidence.foreach { e =>
      assert(e("evidenceId").str.startsWith("ev1:"))
      assertEquals(e("href").str, s"/v1/evidence/${e("evidenceId").str}")
      assert(e.obj.contains("score"))
    }
    assertEquals(b("links")("explain").str, s"/v1/explain/${b("queryId").str}")
    // The trace ID is the request run ID of the workflow run.
    val trace = r.header("X-Trace-Id").get
    assert(RunIds.isValid(trace), trace)
  }

  h.test("the answer is stored: the answer ID resolves in the session store under the trace ID") {
    s =>
      val r = s.query(q(RankingQuestion))
      assertEquals(r.status, 200)
      val stored =
        s.backing.stores.sessions
          .answer(r.header("X-Trace-Id").get, r.body("answer")("answerId").str)
      assertEquals(stored.map(_.map(_.answerId)), Right(Some(r.body("answer")("answerId").str)))
      // Every cited evidence ID resolves to an item of the stored bundle (bounded fixture).
      val bundle = s.backing.stores.bundles
        .get(r.body("queryId").str, r.body("answer")("evidenceBundleId").str)
        .toOption
        .flatten
        .get
      val cited = r.body("claims").arr.flatMap(_("evidenceIds").arr.map(_.str)).toSet
      assert(cited.nonEmpty)
      assert(cited.subsetOf(bundle.items.map(_.evidenceId).toSet))
      bundle.items.filter(i => cited.contains(i.evidenceId)).foreach { i =>
        assert(i.provenance.sourceRecordIds.nonEmpty)
      }
  }

  h.test("output.includeEvidence and includeScores false leave evidence and scores out") { s =>
    val noEvidence =
      s.query(q(RankingQuestion, extraFields = ""","output":{"includeEvidence":false}"""))
    assertEquals(noEvidence.status, 200, noEvidence.raw)
    assert(!noEvidence.body.obj.contains("evidence"))
    assert(noEvidence.body("claims").arr.forall(_("evidenceIds").arr.nonEmpty))
    val noScores =
      s.query(q(RankingQuestion, extraFields = ""","output":{"includeScores":false}"""))
    assertEquals(noScores.status, 200)
    assert(noScores.body("evidence").arr.forall(e => !e.obj.contains("score")))
  }

  h.test("an unknown person is a 200 abstention, not an error (L9-3)") { s =>
    val r = s.query(q(UnknownPersonQuestion))
    assertEquals(r.status, 200, r.raw)
    assert(r.body("answer")("abstained").bool)
    assert(r.body("answer")("reasonCodes").arr.map(_.str).contains("IDENTITY_NOT_FOUND"))
  }

  h.test("an unsupported constraint is a typed 422 naming the field with a fixed reason") { s =>
    val r = s.query(q(RankingQuestion, extraFields = ""","retrieval":{"vectorLimit":30}"""))
    assertEquals(r.status, 422, r.raw)
    assertEquals(r.code, "UNSUPPORTED_CONSTRAINT")
    val f = r.body("fields").arr
    assertEquals(f.map(_("field").str).toVector, Vector("retrieval.vectorLimit"))
    assertEquals(f.head("reason").str, RequestConstraints.VectorLimitUnsupported)
    assertEquals(r.body("traceId").str, r.header("X-Trace-Id").get)
    assertEquals(r.body("retryable").bool, false)
  }

  h.test("includeUncertainty false is a 422 (uncertainty labels unverified claims)") { s =>
    val r = s.query(q(RankingQuestion, extraFields = ""","output":{"includeUncertainty":false}"""))
    assertEquals(r.status, 422)
    assertEquals(r.body("fields").arr.head("field").str, "output.includeUncertainty")
  }

  h.test("a refused question keeps its typed code, with fixed text that repeats nothing") { s =>
    val question = "Which researchers will have the most distinct coauthors zqxj7781?"
    val r = s.query(q(question))
    assertEquals(r.status, 422, r.raw)
    assert(Set("UNSUPPORTED_OPERATION", "PLAN_INVALID").contains(r.code), r.raw)
    assert(!r.raw.contains("zqxj7781"))
    assert(!r.raw.contains("will have"))
  }

  h.test("a matching constraint is honoured (topic equal to the question's own filter)") { s =>
    val r = s.query(
      q(
        "Which researchers have the most distinct coauthors in databases?",
        extraFields = ""","constraints":{"topics":["databases"]}"""
      )
    )
    assertEquals(r.status, 200, r.raw)
  }
}
