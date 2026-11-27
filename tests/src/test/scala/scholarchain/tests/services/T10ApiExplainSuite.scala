package scholarchain.tests.services

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.tests.runtime.T9Fixture
import scholarchain.tests.runtime.T9Data
import scholarchain.tests.services.ApiHarness.*

/**
 * Work order T10-2 item 4: `GET /v1/explain/{queryId}` returns the stored records exactly; every
 * trace item keeps its availability marker; no RECORDED value appears that the run did not produce;
 * no hidden chain-of-thought or prompt text field exists.
 */
class T10ApiExplainSuite extends FunSuite {

  override val munitTimeout = scala.concurrent.duration.Duration(180, "s")

  private val TraceItems = Vector(
    "retrievalModes",
    "queryTemplateIds",
    "indexesQueried",
    "metadataFilters",
    "scoreComponents",
    "retryCounters",
    "cacheCounters"
  )

  private val TopLevel = Set(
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

  private val Forbidden = Vector(
    "thought",
    "reasoning",
    "scratch",
    "rationale",
    "chain",
    "hidden",
    "systemprompt",
    "prompttext",
    "rawprompt",
    "completion",
    "modeloutput",
    "messages",
    "instructions",
    "secret",
    "credential",
    "apikey",
    "password"
  )

  private def keys(v: ujson.Value, at: String = ""): Vector[String] = v match {
    case o: ujson.Obj => o.value.toVector.flatMap((k, x) => (at + k) +: keys(x, at + k + "."))
    case a: ujson.Arr => a.value.toVector.flatMap(keys(_, at))
    case _ => Vector.empty
  }

  /** Explains the answered query `question` and checks the common invariants. */
  private def explained(h: ApiHarness, question: String): (ujson.Value, WorkflowResultView) = {
    val r = h.query(q(question))
    assertEquals(r.status, 200, r.raw)
    val run = h.outcomes.get(r.header("X-Trace-Id").get).toOption.get.result
    val qid = r.body("queryId").str
    val ex = h.get(s"/v1/explain/$qid", Some(h.keys.audit))
    assertEquals(ex.status, 200, ex.raw)
    val b = ex.body
    assertEquals(b.obj.keySet.toSet, TopLevel)
    // Stored records, exactly as stored.
    val storedTrace = h.backing.stores.traces.get(qid).toOption.flatten.getOrElse(fail("no trace"))
    val storedAudit = h.backing.stores.audits.get(qid).toOption.flatten.getOrElse(fail("no audit"))
    assertEquals(b("executionTraceStatus").str, "STORED")
    assertEquals(b("executionTrace"), upickle.default.writeJs(storedTrace))
    assertEquals(b("audit"), upickle.default.writeJs(storedAudit))
    assertEquals(b("plan"), upickle.default.writeJs(storedAudit.plan))
    assertEquals(b("runId").str, run.audit.provenance.runId)
    // The stored records are the run's own (not reconstructed).
    assertEquals(storedAudit.answerId, run.answer.answerId)
    assertEquals(b("claimVerification")("status").str, "STORED")
    assertEquals(
      b("claimVerification")("claims").arr
        .map(c => (c("claimId").str, c("verificationStatus").str))
        .toVector,
      run.answer.claims.sortBy(_.ordinal).map(c => (c.claimId, c.verificationStatus.wire))
    )
    // Markers: values exactly when RECORDED.
    TraceItems.foreach { k =>
      val t = b("executionTrace")(k)
      val av = t("availability").str
      assert(Set("RECORDED", "NOT_APPLICABLE", "NOT_INSTRUMENTED").contains(av), s"$k: $av")
      assertEquals(t("values").arr.nonEmpty, av == "RECORDED", s"$k: $t")
    }
    // Nothing the runtime cannot observe is reported as recorded.
    Vector("queryTemplateIds", "retryCounters", "cacheCounters").foreach(k =>
      assertEquals(b("executionTrace")(k)("availability").str, "NOT_INSTRUMENTED", k)
    )
    // No hidden reasoning or prompt text anywhere in the body.
    keys(b).foreach { k =>
      val lk = k.toLowerCase.replace("_", "")
      Forbidden.foreach(f => assert(!lk.split('.').last.contains(f), s"field '$k' in explain"))
    }
    storedAudit.promptVersions.foreach((k, v) =>
      assert(v.matches("^[A-Za-z0-9._-]{1,64}$"), s"prompt version $k is not a version: $v")
    )
    (b, WorkflowResultView(run.bundle.items.size, run.plan.ops.toSet))
  }

  final case class WorkflowResultView(items: Int, ops: Set[QueryOperation])

  test("X1 explain on graph-only runs: markers exactly as run, no semantic or score values") {
    val h = new ApiHarness()
    try {
      Vector(
        Breadth,
        Ranking,
        "How many coauthors does Zed Zulu have?",
        "What is the shortest path between Bob Baker and Dan Diaz?",
        "Have Alice Archer and Bob Baker collaborated?"
      ).foreach { question =>
        val (b, run) = explained(h, question)
        val t = b("executionTrace")
        assertEquals(t("indexesQueried")("availability").str, "NOT_APPLICABLE", question)
        assertEquals(t("scoreComponents")("availability").str, "NOT_APPLICABLE", question)
        val modes = t("retrievalModes")
        if (modes("availability").str == "RECORDED")
          assertEquals(
            modes("values").arr.map(_.str).toVector,
            Vector("deterministic-graph"),
            question
          )
        // A run that read evidence from the graph stores records the graph mode (and an
        // abstention may record it too: its entity-link lookup is a deterministic read).
        if (run.items > 0) assertEquals(modes("availability").str, "RECORDED", question)
        assertEquals(t("metadataFilters")("availability").str, "NOT_APPLICABLE", question)
      }
      ApiSupport.assertContract(h)
    } finally h.close()
  }

  test("X2 explain with an eligibility filter records exactly the applied filter") {
    val h = new ApiHarness(fixture = () => T9Fixture.build(), clock = T9Fixture.Clock)
    try {
      val (b, _) =
        explained(h, "Which researchers have the most distinct coauthors in stream processing?")
      val f = b("executionTrace")("metadataFilters")
      assertEquals(f("availability").str, "RECORDED", f.toString)
      val vs = f("values").arr.toVector
      assertEquals(vs.size, 1, f.toString)
      assertEquals(
        vs.head.obj.values.map(_.str).toSet.intersect(Set(T9Data.Stream)).size,
        1,
        f.toString
      )
      ApiSupport.assertContract(h)
    } finally h.close()
  }

  test("X3 explain with semantic context: indexes and filters only from the stage's own queries") {
    var stub: Option[T9Fixture.SemanticStub] = None
    val h = new ApiHarness(
      fixture = () => T9Fixture.build(),
      clock = T9Fixture.Clock,
      semantic = fx => {
        val s = new T9Fixture.SemanticStub(fx.graphRunId)
        stub = Some(s)
        Some(s.stage)
      }
    )
    try {
      val (b, _) = explained(h, "Explain the research of Nadia Novak")
      val t = b("executionTrace")
      val sent = stub.get.queries.toVector
      assertEquals(sent.size, 1)
      val modes = t("retrievalModes")("values").arr.map(_.str).toSet
      assert(modes.contains("semantic-vector"), t.toString)
      assertEquals(t("scoreComponents")("availability").str, "NOT_INSTRUMENTED")
      val idx = t("indexesQueried")
      if (idx("availability").str == "RECORDED")
        assert(
          idx("values").arr.map(_.str).toSet.subsetOf(sent.flatMap(_.indexes).toSet),
          s"recorded index not queried: $idx vs ${sent.map(_.indexes)}"
        )
      ApiSupport.assertContract(h)
    } finally h.close()
  }

  test("X4 explain of a refused question is 404 (nothing stored); explain needs the audit scope") {
    val h = new ApiHarness()
    try {
      val r = h.query(q("Delete all researchers named Alice Archer"))
      ApiSupport.assertError(r, 422, "UNSUPPORTED_OPERATION")
      val qid = scholarchain.core.ids.StableIds
        .queryPlan(r.header("X-Trace-Id").get, "Delete all researchers named Alice Archer")
        .toOption
        .get
      ApiSupport.assertError(h.get(s"/v1/explain/$qid", Some(h.keys.audit)), 404, "QUERY_NOT_FOUND")
      val ok = h.query(q(Breadth))
      val path = ok.body("links")("explain").str
      ApiSupport.assertError(h.get(path, Some(h.keys.read)), 403, "FORBIDDEN")
      ApiSupport.assertError(h.get(path, Some(h.keys.query)), 403, "FORBIDDEN")
      assertEquals(h.get(path, Some(h.keys.audit)).status, 200)
      ApiSupport.assertContract(h)
    } finally h.close()
  }
}
