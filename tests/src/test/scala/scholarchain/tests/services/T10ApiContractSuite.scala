package scholarchain.tests.services

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import munit.FunSuite
import scholarchain.rag.runtime.RuntimeError
import scholarchain.services.app.Processed
import scholarchain.services.compose.{LocalFixture, ServiceRole}
import scholarchain.storage.testkit.RuntimeFixture
import scholarchain.tests.services.ApiHarness.*
import scholarchain.tests.services.ApiSupport.*

/**
 * Work order T10-2 item 3: every route and every documented status of the OpenAPI document is
 * exercised over HTTP, and every observed response validates against the documented schema (the
 * required fields, types, enumerations, closed objects), with a `run1:` trace ID on every error.
 *
 * Three documented statuses cannot be produced from outside the process without a production fault
 * and are listed in [[Unreachable]] with the reason (the generic `INTERNAL_ERROR` of the handlers
 * that call no store: `/healthz`, `/readyz`, `/metrics`).
 */
class T10ApiContractSuite extends FunSuite {

  override val munitTimeout = scala.concurrent.duration.Duration(240, "s")

  /** (operationId, status) pairs that no black-box request can produce (see the class comment). */
  private val Unreachable: Set[(String, Int)] =
    Set("healthz" -> 500, "readyz" -> 500, "metrics" -> 500)

  private val seen = mutable.LinkedHashSet.empty[(String, Int)]
  private val violations = mutable.ArrayBuffer.empty[String]

  private def record(h: ApiHarness): Unit = synchronized {
    h.observed.asScala.foreach { (m, p, r) =>
      OpenApiShapes
        .operationOf(m, p)
        .foreach((_, op) => seen += (OpenApiShapes.opId(op) -> r.status))
      violations ++= OpenApiShapes.violations(m, p, r)
    }
  }

  private def using(h: ApiHarness)(f: ApiHarness => Unit): Unit =
    try f(h)
    finally { record(h); h.close() }

  private val A = LocalFixture.A

  test("C0 documented operations are exactly the routes of the local role") {
    using(new ApiHarness()) { h =>
      val doc = OpenApiShapes.operations.map((m, t, _) => (m, t)).toSet
      val live = h.app.routes(ServiceRole.Local).map(r => (r.method, r.template)).toSet
      assertEquals(doc, live)
    }
  }

  test("C1 success statuses of every operation, with schema-valid bodies") {
    using(new ApiHarness()) { h =>
      assertEquals(h.get("/healthz", None).status, 200)
      assertEquals(h.get("/readyz", None).status, 200)
      val sync = h.query(q(Breadth))
      assertEquals(sync.status, 200, sync.raw)
      val noEv = h.query(q(Ranking, extra = ",\"output\":{\"includeEvidence\":false}"))
      assertEquals(noEv.status, 200, noEv.raw)
      assert(!noEv.body.obj.contains("evidence"), noEv.raw)
      val noScore = h.query(q(Breadth, extra = ",\"output\":{\"includeScores\":false}"))
      assertEquals(noScore.status, 200, noScore.raw)
      assert(noScore.body("evidence").arr.forall(!_.obj.contains("score")), noScore.raw)
      val abst = h.query(q("How many coauthors does Zed Zulu have?"))
      assertEquals(abst.status, 200, abst.raw)
      assert(abst.body("answer")("abstained").bool, abst.raw)
      val a = h.query(q(Breadth, "asynchronous"))
      assertEquals(a.status, 202, a.raw)
      val jobId = a.body("jobId").str
      assertEquals(h.get(s"/v1/jobs/$jobId").status, 200)
      assertEquals(h.app.worker("c1").step().map(_._2), Some(Processed.Succeeded))
      assertEquals(h.get(s"/v1/jobs/$jobId").status, 200)
      assertEquals(h.get(s"/v1/jobs/$jobId/result").status, 200)
      val ev = sync.body("evidence").arr.head("evidenceId").str
      assertEquals(h.get(s"/v1/evidence/$ev").status, 200)
      assertEquals(h.get(sync.body("links")("evidence").str).status, 200)
      assertEquals(h.get(sync.body("links")("explain").str).status, 200)
      assertEquals(h.get(abst.body("links")("explain").str).status, 200)
      assertEquals(h.get(s"/v1/graph/nodes/$A").status, 200)
      Vector(
        "",
        "?direction=out&depth=2&limit=3",
        "?direction=in&edgeTypes=AUTHORED,AFFILIATED_WITH",
        "?depth=3&limit=200",
        "?edgeTypes=HAS_TOPIC,PUBLISHED_IN"
      ).foreach(qs => assertEquals(h.get(s"/v1/graph/nodes/$A/neighbors$qs").status, 200, qs))
      // Another node kind: the institution of A (work IDs: see F1).
      val nb = h.get(s"/v1/graph/nodes/$A/neighbors?edgeTypes=AFFILIATED_WITH&direction=out")
      val inst = nb.body("neighbors").arr.head("nodeId").str
      val node = h.get(s"/v1/graph/nodes/$inst")
      assertEquals(node.body("label").str, "Institution", node.raw)
      assertEquals(h.get(s"/v1/graph/nodes/$inst/neighbors?direction=in").status, 200)
      assertEquals(h.get("/metrics", Some(h.keys.read)).status, 200)
    }
  }

  test("C2 client error statuses: 400, 401, 403, 404, 405, 409, 422 on every operation") {
    using(new ApiHarness()) { h =>
      val sync = h.query(q(Breadth))
      val qid = sync.body("queryId").str
      val reads = Vector(
        s"/v1/jobs/{x}",
        s"/v1/jobs/{x}/result",
        s"/v1/evidence/{x}",
        s"/v1/queries/{x}/evidence",
        s"/v1/graph/nodes/{x}",
        s"/v1/graph/nodes/{x}/neighbors",
        s"/v1/explain/{x}"
      )
      val wrongKey = Map(
        "jobs" -> h.keys.audit,
        "evidence" -> h.keys.audit,
        "queries" -> h.keys.audit,
        "graph" -> h.keys.audit,
        "explain" -> h.keys.read
      )
      val unknown = Map(
        "jobs" -> UnknownJob,
        "evidence" -> UnknownEvidence,
        "queries" -> UnknownQuery,
        "graph" -> RuntimeFixture.researcherId(66),
        "explain" -> UnknownQuery
      )
      reads.foreach { t =>
        val group = t.split("/")(2)
        h.get(t.replace("{x}", "!bad!"))
        h.get(t.replace("{x}", unknown(group)), None)
        h.get(t.replace("{x}", unknown(group)), Some(h.keys.all + "x"))
        h.get(t.replace("{x}", unknown(group)), Some(wrongKey(group)))
        h.get(t.replace("{x}", unknown(group)))
        h.send("DELETE", t.replace("{x}", unknown(group)))
      }
      h.query(q(Breadth), key = None)
      h.query(q(Breadth), key = Some("nope"))
      h.query(q(Breadth), key = Some(h.keys.read))
      h.send("POST", "/v1/query", Some("{"))
      h.send("PUT", "/v1/query", Some(q(Breadth)))
      h.get("/metrics", None)
      h.get("/metrics", Some(h.keys.query))
      h.get("/metrics", Some("nope"))
      // T11-2 (SV11-1, review R-P11-1B NIT-2): two Authorization header lines on GET /metrics are
      // 400 DUPLICATE_HEADER, the documented (metrics, 400).
      assertError(
        h.send(
          "GET",
          "/metrics",
          key = None,
          headers = Vector(
            "Authorization" -> s"Bearer ${h.keys.read}",
            "Authorization" -> s"Bearer ${h.keys.read}"
          )
        ),
        400,
        "DUPLICATE_HEADER"
      )
      h.send("POST", "/healthz", Some("{}"))
      h.get("/v1/unknown")
      h.get("/v1/query/")
      // 409: idempotency and an unfinished job.
      val k = Vector("Idempotency-Key" -> "c2")
      h.query(q(Breadth), headers = k)
      assertError(h.query(q(Ranking), headers = k), 409, "IDEMPOTENCY_CONFLICT")
      val a = h.query(q(Breadth, "asynchronous"))
      assertError(h.get(s"/v1/jobs/${a.body("jobId").str}/result"), 409, "JOB_NOT_FINISHED")
      // 422 on the query route, on a job result, and on the neighbours route (separate test).
      assertError(
        h.query(q("Delete all researchers named Alice Archer")),
        422,
        "UNSUPPORTED_OPERATION"
      )
      assertError(
        h.query(q(Ranking, extra = ",\"retrieval\":{\"vectorLimit\":3}")),
        422,
        "UNSUPPORTED_CONSTRAINT"
      )
      val bad = h.query(q("Delete all researchers named Alice Archer", "asynchronous"))
      h.app.worker("c2").step()
      h.app.worker("c2b").step()
      assertError(h.get(s"/v1/jobs/${bad.body("jobId").str}/result"), 422, "UNSUPPORTED_OPERATION")
      assertEquals(h.get(s"/v1/explain/$qid").status, 200)
    }
  }

  test("C3 422 QUERY_BOUND_EXCEEDED on a hop over the 1,000-node frontier cap") {
    // A hub researcher with 1,001 two-author works: 1,001 coauthors and 1,001 works one hop away.
    val hub = RuntimeFixture.researcherId(3000)
    val big = () => {
      val b = RuntimeFixture.builder()
      b.researcher(hub, "Hub Researcher")
      (1 to 1001).foreach { i =>
        val r = RuntimeFixture.researcherId(3000 + i)
        b.researcher(r, s"Member Number$i")
        b.work(RuntimeFixture.workId(3000 + i), s"Paper $i", 2020, Vector(hub, r), Vector.empty)
      }
      b.window("w2016-2026")
      b.build()
    }
    using(new ApiHarness(fixture = big)) { h =>
      // STORAGE.md 18.6: the cap applies to intermediate hops; the last hop is keyset-paged.
      val r = h.get(s"/v1/graph/nodes/$hub/neighbors?depth=2&edgeTypes=COAUTHORED_WITH&limit=5")
      assertError(r, 422, "QUERY_BOUND_EXCEEDED")
      val w = h.get(s"/v1/graph/nodes/$hub/neighbors?depth=2&edgeTypes=AUTHORED&limit=5")
      assertError(w, 422, "QUERY_BOUND_EXCEEDED")
      val m = RuntimeFixture.researcherId(3001)
      val three = h.get(s"/v1/graph/nodes/$m/neighbors?depth=3&edgeTypes=COAUTHORED_WITH&limit=5")
      // From a member, hop 2 reaches the hub's other 1,000 coauthors: exactly at the cap.
      assertEquals(three.status, 200, three.raw)
      // Depth 1 on the hub is a bounded, cursored page.
      val one = h.get(s"/v1/graph/nodes/$hub/neighbors?edgeTypes=COAUTHORED_WITH&limit=200")
      assertEquals(one.status, 200, one.raw)
      assertEquals(one.body("neighbors").arr.size, 200)
      assert(one.body("nextCursor").strOpt.isDefined)
    }
  }

  /**
   * Finding F1: work node IDs (`w1:doi:<DOI>`, and DBLP keys) contain `/`. The contract (OpenAPI
   * info.description and the NodeId parameter; SERVICES.md section 2) makes every ID one
   * percent-encoded path segment (RFC 3986): the encoded form reaches the node routes and every
   * returned link is followable; the unencoded form is another path (404 `NOT_FOUND`, fixed text,
   * nothing echoed); a double-encoded `%252F` never resolves to the decoded node.
   */
  test("F1 a Work node with a DOI ID is addressable on the node and neighbour routes") {
    using(new ApiHarness()) { h =>
      val nb = h.get(s"/v1/graph/nodes/$A/neighbors?edgeTypes=AUTHORED&direction=out&limit=1")
      val work = nb.body("neighbors").arr.head("nodeId").str
      assertEquals(nb.body("neighbors").arr.head("label").str, "Work")
      assert(work.contains("/"), work)
      val enc = java.net.URLEncoder.encode(work, "UTF-8")
      assert(enc.contains("%2F") && !enc.contains("/"), enc)
      // 1. The encoded form: 200 on both routes, and every returned link is followable.
      val node = h.get(s"/v1/graph/nodes/$enc")
      assertEquals(node.status, 200, s"work $work: ${node.raw}")
      assertEquals(node.body("nodeId").str, work, node.raw)
      val nbs = h.get(s"/v1/graph/nodes/$enc/neighbors")
      assertEquals(nbs.status, 200, s"work $work: ${nbs.raw}")
      val paged = h.get(s"/v1/graph/nodes/$enc/neighbors?limit=1")
      assertEquals(paged.status, 200, s"work $work: ${paged.raw}")
      assertEquals(paged.body("neighbors").arr.size, 1, paged.raw)
      val next = paged.body("links")("next").strOpt
      assert(
        next.isDefined,
        s"a one-item page of a multi-neighbour work has links.next: ${paged.raw}"
      )
      val links = Vector(
        node.body("links")("neighbors").str,
        nbs.body("links")("node").str,
        paged.body("links")("node").str,
        next.get
      ) ++ nbs.body("links")("next").strOpt
      links.foreach { l =>
        assert(l.startsWith("/v1/graph/nodes/") && !l.contains(work), l)
        val r = h.get(l)
        assertEquals(r.status, 200, s"link $l: ${r.raw}")
        if (r.body.obj.contains("nodeId")) assertEquals(r.body("nodeId").str, work, r.raw)
      }
      // 2. The unencoded form is a different path: 404 NOT_FOUND, fixed text, nothing echoed.
      val parts = work.split("/").toVector.filter(_.nonEmpty)
      Vector(s"/v1/graph/nodes/$work", s"/v1/graph/nodes/$work/neighbors").foreach { p =>
        val r = h.get(p)
        assertError(r, 404, "NOT_FOUND")
        assertEquals(r.body("message").str, "No resource exists at this path.", r.raw)
        assert(!r.body.obj.contains("nodeId") && !r.body.obj.contains("neighbors"), r.raw)
        val echoed = (r.raw +: r.headers.values.toVector).filter(t => parts.exists(t.contains))
        assert(echoed.isEmpty, s"$p echoes the ID: $echoed")
      }
      // 3. Double encoding never resolves to the decoded node.
      val dbl = enc.replace("%2F", "%252F")
      Vector(s"/v1/graph/nodes/$dbl", s"/v1/graph/nodes/$dbl/neighbors").foreach { p =>
        val r = h.get(p)
        assert(r.status == 400 || r.status == 404, s"$p: ${r.raw}")
        assert(r.body("traceId").str.startsWith("run1:"), r.raw)
        assert(!r.body.obj.contains("nodeId") && !r.body.obj.contains("neighbors"), r.raw)
        assert(!r.raw.contains(work), s"$p resolves or echoes $work: ${r.raw}")
      }
    }
  }

  test("C4 429: per-key rate limit on every protected operation; saturation on the ops routes") {
    using(
      new ApiHarness(
        extraConfig =
          "scholarchain.services.rate-limit { requests-per-second = 0.001, burst = 1 }\n"
      )
    ) { h =>
      assertEquals(h.get("/metrics", Some(h.keys.read)).status, 200)
      assertError(h.get("/metrics", Some(h.keys.read)), 429, "RATE_LIMITED")
      assertEquals(h.query(q(Breadth), key = Some(h.keys.query)).status, 200)
      val limited = Vector(
        ("POST", "/v1/query"),
        ("GET", s"/v1/jobs/$UnknownJob"),
        ("GET", s"/v1/jobs/$UnknownJob/result"),
        ("GET", s"/v1/evidence/$UnknownEvidence"),
        ("GET", s"/v1/queries/$UnknownQuery/evidence"),
        ("GET", s"/v1/graph/nodes/$A"),
        ("GET", s"/v1/graph/nodes/$A/neighbors"),
        ("GET", s"/v1/explain/$UnknownQuery")
      )
      h.get("/metrics") // consumes the all-key token
      limited.foreach { (m, p) =>
        val r = h.send(m, p, if (m == "POST") Some(q(Breadth)) else None)
        assertError(r, 429, "RATE_LIMITED")
        assertEquals(r.header("Retry-After"), Some("1"))
      }
    }
    val gate = new Gate("Alice Archer")
    using(
      new ApiHarness(
        extraConfig = "scholarchain.services.http { handler-threads = 1, handler-queue = 0 }\n",
        wrapRunner = gate.wrap
      )
    ) { h =>
      val t = new Thread(() => { h.query(q(Breadth)); () })
      t.start()
      assert(gate.entered.await(15, java.util.concurrent.TimeUnit.SECONDS))
      Vector("/healthz", "/readyz").foreach { p =>
        val r = h.get(p, None)
        assertError(r, 429, "SERVICE_SATURATED")
        assertEquals(r.header("Retry-After"), Some("1"))
      }
      gate.release.countDown()
      t.join(30000)
      assertEquals(h.get("/healthz", None).status, 200)
    }
  }

  test("C5 5xx: 500, 502, 503, 504 on every operation that calls a dependency") {
    val down = failing("Carol Chen", RuntimeError("STORE_UNAVAILABLE", "x"))
    val thr = failing("Dan Diaz", RuntimeError("THROTTLED", "x"))
    val crash = scripted("Eve Evans" -> (() => throw new IllegalStateException("crash")))
    val slow = scripted("Bob Baker" -> (() => Thread.sleep(2000)))
    using(
      new ApiHarness(
        extraConfig = "scholarchain.services.store { timeout-ms = 200 }\n" +
          "scholarchain.services.query { sync-timeout-ms = 400 }\n" +
          "scholarchain.services.breaker { failure-threshold = 1000 }\n",
        wrapRunner = r => slow(crash(thr(down(r))))
      )
    ) { h =>
      val sync = h.query(q(Breadth))
      assertEquals(sync.status, 200)
      val ev = sync.body("evidence").arr.head("evidenceId").str
      val qid = sync.body("queryId").str
      val a = h.query(q(Breadth, "asynchronous"))
      val job = a.body("jobId").str
      h.app.worker("c5").step()
      assertError(h.query(q("How many coauthors does Carol Chen have?")), 502, "DOWNSTREAM_FAILURE")
      assertError(h.query(q("How many coauthors does Dan Diaz have?")), 503, "DOWNSTREAM_THROTTLED")
      assertError(h.query(q("How many coauthors does Eve Evans have?")), 500, "INTERNAL_ERROR")
      assertError(h.query(q("How many coauthors does Bob Baker have?")), 504, "WORKFLOW_TIMEOUT")
      val bySwitch: Vector[(Switch, Vector[String])] = Vector(
        h.sessionSwitch -> Vector(s"/v1/jobs/$job", s"/v1/jobs/$job/result", s"/v1/explain/$qid"),
        h.bundleSwitch -> Vector(s"/v1/evidence/$ev", s"/v1/queries/$qid/evidence"),
        h.graphSwitch -> Vector(s"/v1/graph/nodes/$A", s"/v1/graph/nodes/$A/neighbors")
      )
      bySwitch.foreach { (sw, paths) =>
        paths.foreach { p =>
          sw.set(Faults.server()); assertError(h.get(p), 502, "DOWNSTREAM_FAILURE")
          sw.set(Faults.throttled()); assertError(h.get(p), 503, "DOWNSTREAM_THROTTLED")
          sw.set(Faults.timeout()); assertError(h.get(p), 504, "DOWNSTREAM_TIMEOUT")
          sw.set(Fault.Throw); assertError(h.get(p), 500, "INTERNAL_ERROR")
          sw.off()
          assertEquals(h.get(p).status, 200, p)
        }
      }
      // The query route's own store calls (idempotency record) fail typed as well.
      h.sessionSwitch.set(Faults.server())
      assertError(
        h.query(q(Breadth), headers = Vector("Idempotency-Key" -> "c5")),
        502,
        "DOWNSTREAM_FAILURE"
      )
      h.sessionSwitch.off()
    }
    // 503 SERVICE_UNAVAILABLE from an open read breaker, and readiness 503.
    using(
      new ApiHarness(
        extraConfig = "scholarchain.services.breaker { failure-threshold = 1, open-ms = 600000 }\n"
      )
    ) { h =>
      h.graphSwitch.set(Faults.server())
      assertError(h.get(s"/v1/graph/nodes/$A"), 502, "DOWNSTREAM_FAILURE")
      h.graphSwitch.off()
      Vector(
        s"/v1/graph/nodes/$A",
        s"/v1/graph/nodes/$A/neighbors",
        s"/v1/evidence/$UnknownEvidence",
        s"/v1/queries/$UnknownQuery/evidence",
        s"/v1/explain/$UnknownQuery"
      ).foreach(p => assertError(h.get(p), 503, "SERVICE_UNAVAILABLE"))
      assertError(h.get("/readyz", None), 503, "NOT_READY")
    }
  }

  test("C6 every documented (operation, status) was observed, and every response validates") {
    val documented = OpenApiShapes.operations
      .flatMap((_, _, op) => OpenApiShapes.statuses(op).map(s => OpenApiShapes.opId(op) -> s))
      .toSet
    val missing = (documented -- Unreachable -- seen).toVector.sorted
    assert(missing.isEmpty, s"documented but never observed: ${missing.mkString(", ")}")
    val undocumented = seen.filterNot { case (op, st) =>
      documented.contains(op -> st) || st == 405
    }
    assert(undocumented.isEmpty, s"observed but not documented: $undocumented")
    assert(violations.isEmpty, violations.distinct.mkString("\n"))
    assertEquals(seen.size, documented.size - Unreachable.size, seen.toString)
    println(
      s"T10-2 contract coverage: ${seen.size} of ${documented.size} documented (operation, status) " +
        s"pairs observed; unreachable from outside: ${Unreachable.toVector.sorted.mkString(", ")}"
    )
  }
}
