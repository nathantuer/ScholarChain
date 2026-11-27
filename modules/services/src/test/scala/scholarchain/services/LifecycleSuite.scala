package scholarchain.services

import munit.FunSuite
import scholarchain.core.ids.StableIds
import scholarchain.services.TestSupport.*
import scholarchain.services.app.Processed
import scholarchain.storage.graph.NodeLabel

/**
 * README "Full query-to-evidence lifecycle with fakes" on the bounded local fixture: a query
 * (synchronous and asynchronous), the job result, the Evidence API for every cited evidence ID,
 * explain, and the graph neighbours of a cited researcher. Each key is used only for its scope.
 */
class LifecycleSuite extends FunSuite {

  private val Question = "How many coauthors does Alice Archer have?"

  /** Researcher node IDs that a cited evidence item names (source records or graph path). */
  private def researchersOf(item: ujson.Value): Vector[String] =
    (item("sourceRecordIds").arr.map(_.str).toVector ++
      item("graphPath").arrOpt.toVector.flatMap(_.map(_.str)))
      .filter(id => StableIds.validateAny(NodeLabel.Researcher.kinds, id).isRight)

  private def followAnswer(s: Harness, answer: ujson.Value): Unit = {
    val qid = answer("queryId").str
    assertEquals(answer("answer")("verificationStatus").str, "VERIFIED", answer)
    assert(!answer("answer")("abstained").bool)
    val cited = answer("claims").arr.toVector.flatMap(_("evidenceIds").arr.map(_.str)).distinct
    assert(cited.nonEmpty)

    // Evidence: every cited ID resolves on the per-query route (exact) and the bare route.
    val perQuery = s.get(answer("links")("evidence").str, Some(s.keys.read))
    assertEquals(perQuery.status, 200, perQuery.raw)
    val items = perQuery.body("evidence").arr.toVector.map(i => i("evidenceId").str -> i).toMap
    cited.foreach { id =>
      val item = items(id)
      assertEquals(item("queryId").str, qid)
      assert(item("provenance")("sourceRecordIds").arr.nonEmpty)
      val bare = s.get(s"/v1/evidence/$id", Some(s.keys.read))
      assertEquals(bare.status, 200, bare.raw)
      assertEquals(bare.body("evidenceId").str, id)
    }

    // Explain: the audit lists exactly the bundle's evidence and the claims are the answer's.
    val ex = s.get(answer("links")("explain").str, Some(s.keys.audit))
    assertEquals(ex.status, 200, ex.raw)
    assertEquals(ex.body("queryId").str, qid)
    assert(cited.toSet.subsetOf(ex.body("audit")("evidenceIds").arr.map(_.str).toSet))
    assertEquals(
      ex.body("claimVerification")("claims").arr.map(_("claimId").str).toVector,
      answer("claims").arr.map(_("claimId").str).toVector
    )
    assertEquals(ex.body("executionTraceStatus").str, "STORED")

    // Graph: a researcher named by the cited evidence and resolved by the audit has neighbours.
    val resolved = ex.body("audit")("resolvedResearcherIds").arr.map(_.str).toSet
    val named = cited.flatMap(id => researchersOf(items(id))).distinct.filter(resolved.contains)
    assert(named.nonEmpty, "a cited evidence item names a resolved researcher")
    named.foreach { r =>
      val node = s.get(s"/v1/graph/nodes/$r", Some(s.keys.read))
      assertEquals(node.status, 200, node.raw)
      val nb = s.get(
        s"/v1/graph/nodes/$r/neighbors?edgeTypes=COAUTHORED_WITH&depth=1&limit=10",
        Some(s.keys.read)
      )
      assertEquals(nb.status, 200, nb.raw)
      assert(nb.body("neighbors").arr.nonEmpty)
    }
  }

  test("synchronous: query, evidence for every cited ID, explain, graph neighbours") {
    val s = new Harness()
    try {
      val r = s.query(q(Question), key = Some(s.keys.query))
      assertEquals(r.status, 200, r.raw)
      followAnswer(s, r.body)
    } finally s.close()
  }

  test("asynchronous: 202, worker, job result, evidence, explain, graph neighbours") {
    val s = new Harness()
    try {
      val accepted = s.query(q(Question, "asynchronous"), key = Some(s.keys.query))
      assertEquals(accepted.status, 202, accepted.raw)
      val jobId = accepted.body("jobId").str
      assertEquals(s.app.worker("worker-e2e").step(), Some(jobId -> Processed.Succeeded))
      val status = s.get(accepted.body("statusUrl").str, Some(s.keys.read))
      assertEquals(status.body("state").str, "SUCCEEDED")
      val result = s.get(status.body("resultUrl").str, Some(s.keys.read))
      assertEquals(result.status, 200, result.raw)
      assertEquals(result.body("queryId").str, accepted.body("queryId").str)
      followAnswer(s, result.body)
    } finally s.close()
  }
}
