package scholarchain.tests.services

import scala.jdk.CollectionConverters.*

import munit.FunSuite
import scholarchain.core.ids.StableIds
import scholarchain.rag.runtime.RuntimeError
import scholarchain.services.app.Processed
import scholarchain.services.compose.LocalFixture
import scholarchain.storage.graph.NodeLabel
import scholarchain.storage.testkit.RuntimeFixture
import scholarchain.tests.services.ApiHarness.*
import scholarchain.tests.services.ApiSupport.*

/**
 * Work order T10-2 item 1: the ten README Phase 10 required tests, over real HTTP on localhost,
 * written independently of the services module's own suites. Every observed response is also
 * checked against the OpenAPI document.
 */
class T10ApiRequiredSuite extends FunSuite {

  override val munitTimeout = scala.concurrent.duration.Duration(180, "s")

  private def withHarness[A](h: => ApiHarness)(f: ApiHarness => A): A = {
    val s = h
    try {
      val a = f(s)
      assertContract(s)
      a
    } finally s.close()
  }

  // 1. Successful synchronous query.
  test("R1 successful synchronous query: 200, VERIFIED, cited evidence in the body, run trace") {
    withHarness(new ApiHarness()) { h =>
      val r = h.query(q(Breadth), Some(h.keys.query))
      assertEquals(r.status, 200, r.raw)
      assertEquals(r.body("mode").str, "synchronous")
      assert(
        StableIds.validate(scholarchain.core.ids.IdKind.QueryPlan, r.body("queryId").str).isRight
      )
      assertEquals(r.body("answer")("verificationStatus").str, "VERIFIED", r.raw)
      assert(!r.body("answer")("abstained").bool)
      val claims = r.body("claims").arr.toVector
      assert(claims.nonEmpty)
      val cited = claims.flatMap(_("evidenceIds").arr.map(_.str)).toSet
      val items = r.body("evidence").arr.map(_("evidenceId").str).toSet
      assertEquals(items, cited, "the body carries exactly the cited evidence")
      // The trace ID is the request run ID the workflow ran under.
      val trace = r.header("X-Trace-Id").get
      assert(h.outcomes.containsKey(trace), s"$trace not a runner run ID")
      assert(h.outcomes.get(trace).isRight)
      assertEquals(
        h.outcomes.get(trace).toOption.get.result.answer.answerId,
        r.body("answer")("answerId").str
      )
      assertEquals(r.header("Cache-Control"), Some("no-store"))
      assertEquals(r.header("X-Content-Type-Options"), Some("nosniff"))
    }
  }

  // 2. Asynchronous query path.
  test("R2 asynchronous query: 202 -> QUEUED -> RUNNING (409 result) -> SUCCEEDED -> result") {
    val gate = new Gate("Alice Archer")
    withHarness(new ApiHarness(wrapRunner = gate.wrap)) { h =>
      val a = h.query(q(Breadth, "asynchronous"), Some(h.keys.query))
      assertEquals(a.status, 202, a.raw)
      val jobId = a.body("jobId").str
      assertEquals(a.body("status").str, "QUEUED")
      assertEquals(a.body("statusUrl").str, s"/v1/jobs/$jobId")
      assertEquals(a.header("Location"), Some(s"/v1/jobs/$jobId"))
      assertEquals(a.header("X-Trace-Id"), Some(jobId))
      val queued = h.get(s"/v1/jobs/$jobId", Some(h.keys.read))
      assertEquals(queued.status, 200, queued.raw)
      assertEquals(queued.body("state").str, "QUEUED")
      assertEquals(queued.body("resultUrl"), ujson.Null)
      assertEquals(queued.body("error"), ujson.Null)
      assertEquals(queued.body("attempts").num.toInt, 0)
      val early = h.get(s"/v1/jobs/$jobId/result", Some(h.keys.query))
      assertError(early, 409, "JOB_NOT_FINISHED")
      assertEquals(early.header("Location"), Some(s"/v1/jobs/$jobId"))
      assertEquals(early.header("Retry-After"), Some("1"))

      val worker = h.app.worker("t10-worker")
      val t = new Thread(() => { worker.step(); () })
      t.start()
      assert(gate.entered.await(15, java.util.concurrent.TimeUnit.SECONDS), "worker never ran")
      waitUntil("job RUNNING")(h.get(s"/v1/jobs/$jobId").body("state").str == "RUNNING")
      val running = h.get(s"/v1/jobs/$jobId", Some(h.keys.read))
      assertEquals(running.body("attempts").num.toInt, 1)
      assertError(h.get(s"/v1/jobs/$jobId/result"), 409, "JOB_NOT_FINISHED")
      gate.release.countDown()
      t.join(30000)
      val done = h.get(s"/v1/jobs/$jobId", Some(h.keys.read))
      assertEquals(done.body("state").str, "SUCCEEDED", done.raw)
      assertEquals(done.body("resultUrl").str, s"/v1/jobs/$jobId/result")
      val res = h.get(done.body("resultUrl").str, Some(h.keys.read))
      assertEquals(res.status, 200, res.raw)
      assertEquals(res.body("mode").str, "asynchronous")
      assertEquals(res.body("jobId").str, jobId)
      assertEquals(res.body("queryId").str, a.body("queryId").str)
      assertEquals(res.body("answer")("verificationStatus").str, "VERIFIED")
      assertEquals(
        h.outcomes.get(jobId).toOption.get.result.answer.answerId,
        res.body("answer")("answerId").str,
        "the job ran under its own job ID (D10-D3)"
      )
    }
  }

  test("R2b asynchronous refused question: job FAILED with the typed 422, result replays it") {
    withHarness(new ApiHarness()) { h =>
      val a = h.query(q("Delete all researchers named Alice Archer", "asynchronous"))
      assertEquals(a.status, 202, a.raw)
      val jobId = a.body("jobId").str
      assertEquals(h.app.worker("t10-w").step(), Some(jobId -> Processed.Failed))
      val st = h.get(s"/v1/jobs/$jobId")
      assertEquals(st.body("state").str, "FAILED", st.raw)
      assertEquals(st.body("error")("code").str, "UNSUPPORTED_OPERATION")
      assertError(h.get(s"/v1/jobs/$jobId/result"), 422, "UNSUPPORTED_OPERATION")
    }
  }

  // 3. Invalid JSON.
  test("R3 invalid JSON and invalid requests are 400 with the typed code") {
    withHarness(new ApiHarness()) { h =>
      Vector("{", "not json", "{\"question\": }", "", "{} trailing", "{\"question\":\"x\",}")
        .foreach { b =>
          assertError(h.send("POST", "/v1/query", Some(b)), 400, "INVALID_JSON")
        }
      val badUtf8 =
        Array[Byte]('{'.toByte, '"'.toByte, 0xc3.toByte, 0x28.toByte, '"'.toByte, '}'.toByte)
      assertError(h.send("POST", "/v1/query", bytes = Some(badUtf8)), 400, "INVALID_JSON")
      Vector(
        "[]",
        "5",
        "null",
        "{}",
        "{\"question\": 5}",
        "{\"question\":\"x\",\"mode\":\"batch\"}"
      )
        .foreach(b => assertError(h.send("POST", "/v1/query", Some(b)), 400, "INVALID_REQUEST"))
      // Duplicate and unknown keys are refused, never silently merged or dropped.
      assertError(
        h.send("POST", "/v1/query", Some("{\"question\":\"a\",\"question\":\"b\"}")),
        400,
        "INVALID_REQUEST"
      )
      assertError(
        h.send("POST", "/v1/query", Some(q(Breadth, extra = ",\"unknown\":1"))),
        400,
        "INVALID_REQUEST"
      )
      // A blank or overlong question: refused by the core validator (field `question`) or by the
      // runtime's typed code; either way a 400 that names only the field.
      Vector("   " -> "EMPTY_QUESTION", "x" * 1001 -> "QUESTION_TOO_LONG").foreach { (text, code) =>
        val r = h.query(q(text))
        assertEquals(r.status, 400, r.raw)
        assert(Set("INVALID_REQUEST", code).contains(r.code), r.raw)
        if (r.code == "INVALID_REQUEST")
          assertEquals(r.body("fields"), ujson.Arr(ujson.Obj("field" -> "question")), r.raw)
      }
      assertError(
        h.send(
          "POST",
          "/v1/query",
          Some(q(Breadth)),
          headers = Vector("Content-Type" -> "text/plain")
        ),
        400,
        "INVALID_CONTENT_TYPE"
      )
      assertEquals(h.outcomes.size, 0, "no invalid request reached the runtime")
    }
  }

  // 4. Unsupported query constraint.
  test("R4 unsupported constraint: 422 UNSUPPORTED_CONSTRAINT naming the field path") {
    withHarness(new ApiHarness()) { h =>
      val r = h.query(q(Ranking, extra = ",\"retrieval\":{\"vectorLimit\":30}"))
      assertError(r, 422, "UNSUPPORTED_CONSTRAINT")
      val fields = r.body("fields").arr.map(_("field").str).toVector
      assert(fields.contains("retrieval.vectorLimit"), r.raw)
      assert(r.body("fields").arr.forall(_.obj.contains("reason")), r.raw)
      // The README request example: every rejected field is named, with a fixed reason.
      val readme =
        """{"question":"Which researchers have the most distinct coauthors in distributed systems since 2016?",
          |"constraints":{"yearFrom":2016,"yearTo":2026,"topics":["distributed systems"],"institutions":[],"venues":[]},
          |"analysis":{"rankingMetric":"DISTINCT_COAUTHOR_COUNT","includeTeamSize":true,"includeBridgeMetrics":true,"includeCommunities":true,"includePaths":true},
          |"retrieval":{"graphLimit":100,"vectorLimit":30,"maxPathDepth":6},
          |"output":{"includeEvidence":true,"includeScores":true,"includeUncertainty":true}}""".stripMargin
      val rr = h.query(readme)
      assertError(rr, 422, "UNSUPPORTED_CONSTRAINT")
      val fs = rr.body("fields").arr.map(_("field").str).toVector
      assert(fs.contains("retrieval.vectorLimit"), rr.raw)
      assert(
        fs.forall(f =>
          Set("constraints", "analysis", "retrieval", "output").exists(p => f.startsWith(p + "."))
        ),
        rr.raw
      )
      // A ranking metric that disagrees with the question is refused, never applied over it.
      val m = h.query(q(Ranking, extra = ",\"analysis\":{\"rankingMetric\":\"BRIDGE_SCORE\"}"))
      assertError(m, 422, "UNSUPPORTED_CONSTRAINT")
      assert(m.body("fields").arr.map(_("field").str).contains("analysis.rankingMetric"), m.raw)
    }
  }

  // 5. Missing evidence (and the other unknown IDs).
  test("R5 missing evidence, query, job and node: 404 with the typed code") {
    withHarness(new ApiHarness()) { h =>
      assertError(
        h.get(s"/v1/evidence/$UnknownEvidence", Some(h.keys.read)),
        404,
        "EVIDENCE_NOT_FOUND"
      )
      assertError(h.get(s"/v1/queries/$UnknownQuery/evidence"), 404, "QUERY_NOT_FOUND")
      assertError(h.get(s"/v1/explain/$UnknownQuery", Some(h.keys.audit)), 404, "QUERY_NOT_FOUND")
      assertError(h.get(s"/v1/jobs/$UnknownJob"), 404, "JOB_NOT_FOUND")
      assertError(h.get(s"/v1/jobs/$UnknownJob/result"), 404, "JOB_NOT_FOUND")
      assertError(
        h.get(s"/v1/graph/nodes/${RuntimeFixture.researcherId(77)}"),
        404,
        "NODE_NOT_FOUND"
      )
      assertError(
        h.get(s"/v1/graph/nodes/${RuntimeFixture.researcherId(77)}/neighbors?depth=1"),
        404,
        "NODE_NOT_FOUND"
      )
      assertError(h.get("/v1/nothing-here"), 404, "NOT_FOUND")
    }
  }

  // 6. Idempotent repeated request.
  test("R6 idempotency: replay runs once, a different body is 409, keys are scoped per API key") {
    withHarness(new ApiHarness()) { h =>
      val key = Vector("Idempotency-Key" -> "t10-idem-1")
      val first = h.query(q(Breadth), headers = key)
      assertEquals(first.status, 200, first.raw)
      assertEquals(first.header("Idempotent-Replayed"), None)
      val again = h.query(q(Breadth), headers = key)
      assertEquals(again.status, 200, again.raw)
      assertEquals(again.header("Idempotent-Replayed"), Some("true"))
      assertEquals(again.body("queryId"), first.body("queryId"))
      assertEquals(again.body("answer"), first.body("answer"))
      assertEquals(again.body("claims"), first.body("claims"))
      assertEquals(again.body("evidence"), first.body("evidence"))
      assertEquals(again.header("X-Trace-Id"), first.header("X-Trace-Id"))
      assertEquals(h.outcomes.size, 1, "the workflow ran once")
      val other = h.query(q(Ranking), headers = key)
      assertError(other, 409, "IDEMPOTENCY_CONFLICT")
      assertEquals(h.outcomes.size, 1)
      // The same key under another API key is another caller's key: a new run, no conflict.
      val scoped = h.query(q(Ranking), key = Some(h.keys.query), headers = key)
      assertEquals(scoped.status, 200, scoped.raw)
      assertEquals(h.outcomes.size, 2)
      // Asynchronous: the same job, once.
      val akey = Vector("Idempotency-Key" -> "t10-idem-async")
      val a1 = h.query(q(Breadth, "asynchronous"), headers = akey)
      val a2 = h.query(q(Breadth, "asynchronous"), headers = akey)
      assertEquals((a1.status, a2.status), (202, 202))
      assertEquals(a2.body("jobId"), a1.body("jobId"))
      assertEquals(a2.header("Idempotent-Replayed"), Some("true"))
      assertError(h.query(q(Breadth), headers = akey), 409, "IDEMPOTENCY_CONFLICT")
      // T11-1 (review R-P11-1B MINOR-1): strict. The JDK client cannot send every such value, so
      // the raw socket client sends the octets exactly; every one is a 400, never a 200, and the
      // workflow never runs. (Before: a Try-wrapped JDK send that accepted a 200 or an exception.)
      val ran = h.outcomes.size
      Vector("", " " * 3, "k" * 256, "café").foreach { bad =>
        val octets = new String(bad.getBytes("UTF-8"), "ISO-8859-1")
        val res = scholarchain.tests.phase11.RawHttp
          .query(h, q(Breadth), Vector(s"Idempotency-Key: $octets"))
        assertEquals(res.status, 400, s"'$bad': ${res.body}")
        assertEquals(res.code, "INVALID_IDEMPOTENCY_KEY", s"'$bad': ${res.body}")
      }
      assertEquals(h.outcomes.size, ran, "no invalid Idempotency-Key reached the runtime")
      val long = h.query(q(Breadth), headers = Vector("Idempotency-Key" -> "k" * 256))
      assertError(long, 400, "INVALID_IDEMPOTENCY_KEY")
    }
  }

  // 7. Timeout and downstream failure.
  test("R7a workflow timeout is 504 WORKFLOW_TIMEOUT; runtime downstream failure is 502") {
    val slow = scripted("Bob Baker" -> (() => Thread.sleep(3000)))
    val down = failing("Carol Chen", RuntimeError("STORE_UNAVAILABLE", "store down"))
    withHarness(
      new ApiHarness(
        extraConfig = "scholarchain.services.query { sync-timeout-ms = 300 }\n",
        wrapRunner = r => down(slow(r))
      )
    ) { h =>
      assertError(h.query(q("How many coauthors does Bob Baker have?")), 504, "WORKFLOW_TIMEOUT")
      assertError(h.query(q("How many coauthors does Carol Chen have?")), 502, "DOWNSTREAM_FAILURE")
    }
  }

  test("R7b circuit breaker: after the threshold the query route is 503 without running") {
    val down = failing("Carol Chen", RuntimeError("STORE_UNAVAILABLE", "store down"))
    withHarness(
      new ApiHarness(
        extraConfig = "scholarchain.services.breaker { failure-threshold = 2, open-ms = 600000 }\n",
        wrapRunner = down
      )
    ) { h =>
      val failing = q("How many coauthors does Carol Chen have?")
      assertError(h.query(failing), 502, "DOWNSTREAM_FAILURE")
      assertError(h.query(failing), 502, "DOWNSTREAM_FAILURE")
      val runs = h.outcomes.size
      val open = h.query(q(Breadth))
      assertError(open, 503, "SERVICE_UNAVAILABLE")
      assertEquals(open.header("Retry-After"), Some("1"))
      assertEquals(h.outcomes.size, runs, "an open breaker does not run the workflow")
    }
  }

  test("R7c read path: store failure 502, throttling 503, store timeout 504, crash 500") {
    withHarness(
      new ApiHarness(extraConfig = "scholarchain.services.store { timeout-ms = 200 }\n")
    ) { h =>
      val ok = h.query(q(Breadth))
      assertEquals(ok.status, 200, ok.raw)
      val ev = ok.body("evidence").arr.head("evidenceId").str
      val path = s"/v1/evidence/$ev"
      h.bundleSwitch.set(Faults.server())
      assertError(h.get(path), 502, "DOWNSTREAM_FAILURE")
      h.bundleSwitch.set(Faults.throttled())
      assertError(h.get(path), 503, "DOWNSTREAM_THROTTLED")
      h.bundleSwitch.set(Faults.timeout())
      assertError(h.get(path), 504, "DOWNSTREAM_TIMEOUT")
      h.bundleSwitch.set(Fault.Stall(1500))
      assertError(h.get(path), 504, "DOWNSTREAM_TIMEOUT")
      h.bundleSwitch.set(Fault.Throw)
      assertError(h.get(path), 500, "INTERNAL_ERROR")
      h.bundleSwitch.off()
      Thread.sleep(1600) // let the stalled call finish
      assertEquals(h.get(path).status, 200)
    }
  }

  // 8. Unauthorized request.
  private val protectedRoutes: Vector[(String, String, Option[String])] =
    Vector(
      ("POST", "/v1/query", Some(q(Breadth))),
      ("GET", s"/v1/jobs/$UnknownJob", None),
      ("GET", s"/v1/jobs/$UnknownJob/result", None),
      ("GET", s"/v1/evidence/$UnknownEvidence", None),
      ("GET", s"/v1/queries/$UnknownQuery/evidence", None),
      ("GET", s"/v1/graph/nodes/${LocalFixture.A}", None),
      ("GET", s"/v1/graph/nodes/${LocalFixture.A}/neighbors", None),
      ("GET", s"/v1/explain/$UnknownQuery", None),
      ("GET", "/metrics", None)
    )

  test("R8 unauthorized: 401 missing or invalid key (with WWW-Authenticate), 403 wrong scope") {
    withHarness(new ApiHarness()) { h =>
      val wrong: Map[String, String] = Map(
        "/v1/query" -> h.keys.read,
        "/v1/jobs" -> h.keys.audit,
        "/v1/evidence" -> h.keys.query,
        "/v1/queries" -> h.keys.audit,
        "/v1/graph" -> h.keys.query,
        "/v1/explain" -> h.keys.read,
        "/metrics" -> h.keys.audit
      )
      protectedRoutes.foreach { (m, p, b) =>
        val missing = h.send(m, p, b, key = None)
        assertError(missing, 401, "AUTH_REQUIRED")
        assertEquals(missing.header("WWW-Authenticate"), Some("Bearer realm=\"scholarchain\""))
        val invalid = h.send(m, p, b, key = Some(freshKey()))
        assertError(invalid, 401, "AUTH_INVALID")
        assert(invalid.header("WWW-Authenticate").isDefined)
        Vector("Basic dXNlcjpwYXNz", "Bearer", "Bearer ", "bearer" + h.keys.all, h.keys.all)
          .foreach { v =>
            val r = h.send(m, p, b, authHeader = Some(v))
            assert(r.status == 401, s"$m $p with '${v.take(8)}...': $r")
          }
        val prefix = wrong.keys.find(k => p.startsWith(k)).get
        assertError(h.send(m, p, b, key = Some(wrong(prefix))), 403, "FORBIDDEN")
      }
      assertEquals(h.outcomes.size, 0, "no unauthorized request reached the runtime")
    }
  }

  // 9. Health and readiness distinction.
  test("R9 health vs readiness: healthz 200 while readyz 503 NOT_READY (breaker open)") {
    val down = failing("Carol Chen", RuntimeError("STORE_UNAVAILABLE", "store down"))
    withHarness(
      new ApiHarness(
        extraConfig = "scholarchain.services.breaker { failure-threshold = 1, open-ms = 600000 }\n",
        wrapRunner = down
      )
    ) { h =>
      assertEquals(h.get("/healthz", None).body, ujson.Obj("status" -> "ok"))
      assertEquals(h.get("/readyz", None).body, ujson.Obj("status" -> "ready"))
      assertError(h.query(q("How many coauthors does Carol Chen have?")), 502, "DOWNSTREAM_FAILURE")
      val live = h.get("/healthz", None)
      assertEquals(live.status, 200)
      assertEquals(live.body, ujson.Obj("status" -> "ok"))
      assertError(h.get("/readyz", None), 503, "NOT_READY")
      // A bad key on a public route is ignored, never echoed and never required.
      assertEquals(h.get("/healthz", Some("not-a-key")).status, 200)
    }
  }

  test("R9b readiness also follows the read breaker") {
    withHarness(
      new ApiHarness(
        extraConfig = "scholarchain.services.breaker { failure-threshold = 1, open-ms = 600000 }\n"
      )
    ) { h =>
      h.bundleSwitch.set(Faults.server())
      assertError(h.get(s"/v1/evidence/$UnknownEvidence"), 502, "DOWNSTREAM_FAILURE")
      assertEquals(h.get("/healthz", None).status, 200)
      assertError(h.get("/readyz", None), 503, "NOT_READY")
      val calls = h.bundleSwitch.calls.get
      h.bundleSwitch.off()
      assertError(h.get(s"/v1/evidence/$UnknownEvidence"), 503, "SERVICE_UNAVAILABLE")
      assertEquals(h.bundleSwitch.calls.get, calls, "an open read breaker does not reach the store")
    }
  }

  // 10. Full query-to-evidence lifecycle with fakes.
  private def lifecycle(h: ApiHarness, answer: ApiHarness.Res): Unit = {
    val body = answer.body
    val qid = body("queryId").str
    assertEquals(body("answer")("verificationStatus").str, "VERIFIED", answer.raw)
    val cited = body("claims").arr.toVector.flatMap(_("evidenceIds").arr.map(_.str)).distinct
    assert(cited.nonEmpty)
    val perQuery = h.get(body("links")("evidence").str, Some(h.keys.read))
    assertEquals(perQuery.status, 200, perQuery.raw)
    val items = perQuery.body("evidence").arr.toVector.map(i => i("evidenceId").str -> i).toMap
    cited.foreach { id =>
      assert(items.contains(id), s"cited $id not in the query's evidence")
      val bare = h.get(s"/v1/evidence/$id", Some(h.keys.read))
      assertEquals(bare.status, 200, bare.raw)
      assertEquals(bare.body("evidenceId").str, id)
      assert(bare.body("provenance")("runId").str.startsWith("run1:"))
      assert(bare.body("sourceRecordIds").arr.nonEmpty)
    }
    val ex = h.get(body("links")("explain").str, Some(h.keys.audit))
    assertEquals(ex.status, 200, ex.raw)
    assertEquals(ex.body("queryId").str, qid)
    assertEquals(ex.body("answerId").str, body("answer")("answerId").str)
    assert(cited.toSet.subsetOf(ex.body("audit")("evidenceIds").arr.map(_.str).toSet))
    val resolved = ex.body("audit")("resolvedResearcherIds").arr.map(_.str).toSet
    val named = cited
      .flatMap(id =>
        items(id)("sourceRecordIds").arr.map(_.str).toVector ++
          items(id)("graphPath").arrOpt.toVector.flatMap(_.map(_.str))
      )
      .distinct
      .filter(id => StableIds.validateAny(NodeLabel.Researcher.kinds, id).isRight)
      .filter(resolved.contains)
    assert(named.nonEmpty, "a cited item names a resolved researcher")
    named.foreach { r =>
      val node = h.get(s"/v1/graph/nodes/$r", Some(h.keys.read))
      assertEquals(node.status, 200, node.raw)
      assertEquals(node.body("label").str, "Researcher")
      val nb = h.get(s"/v1/graph/nodes/$r/neighbors?edgeTypes=COAUTHORED_WITH", Some(h.keys.read))
      assertEquals(nb.status, 200, nb.raw)
      val ns = nb.body("neighbors").arr.map(_("nodeId").str).toSet
      assert(ns.nonEmpty)
      if (r == LocalFixture.A)
        assertEquals(ns, Set(LocalFixture.B, LocalFixture.C, LocalFixture.D, LocalFixture.E))
    }
  }

  for (comp <- Composition.values)
    test(s"R10 full lifecycle ($comp): query -> cited IDs -> evidence -> explain -> neighbours") {
      withHarness(new ApiHarness(composition = comp)) { h =>
        lifecycle(h, h.query(q(Breadth), Some(h.keys.query)))
        val a = h.query(q(Breadth, "asynchronous"), Some(h.keys.query))
        assertEquals(a.status, 202, a.raw)
        assertEquals(h.app.worker("t10-life").step().map(_._2), Some(Processed.Succeeded))
        val res = h.get(s"/v1/jobs/${a.body("jobId").str}/result", Some(h.keys.read))
        assertEquals(res.status, 200, res.raw)
        lifecycle(h, res)
        assertEquals(h.accessLines.asScala.size, h.observed.size, "one access line per request")
      }
    }
}
