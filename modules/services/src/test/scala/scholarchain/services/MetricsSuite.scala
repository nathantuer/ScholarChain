package scholarchain.services

import munit.FunSuite
import scholarchain.services.TestSupport.*
import scholarchain.services.app.Processed
import scholarchain.services.compose.ServiceRole
import scholarchain.storage.ports.StoreError
import scholarchain.storage.testkit.{FakeKeyValueTable, InjectedFailure}

/**
 * `GET /metrics` (D10-D9): behind the `read` scope on every service, the Prometheus text format,
 * and only real in-process counters (each asserted against the activity the test caused).
 */
class MetricsSuite extends FunSuite {

  private val h = FunFixture[Harness](_ => new Harness(), _.close())

  private def scrape(s: Harness): String = {
    val r = s.get("/metrics", Some(s.keys.read))
    assertEquals(r.status, 200, r.raw)
    assertEquals(r.header("Content-Type"), Some("text/plain; version=0.0.4; charset=utf-8"))
    r.raw
  }

  /** The value of one sample line, by its exact name and label set. */
  private def sample(text: String, series: String): Option[Double] =
    text.linesIterator.collectFirst {
      case l if l.startsWith(series + " ") => l.substring(series.length + 1).toDouble
    }

  private val Sample =
    "^[a-z_]+(\\{[a-z_]+=\"[^\"]*\"(,[a-z_]+=\"[^\"]*\")*\\})? -?[0-9]+(\\.[0-9]+)?(E-?[0-9]+)?$".r

  h.test("authorization: read scope only; no key 401, query and audit keys 403") { s =>
    assertEquals(s.get("/metrics", None).code, "AUTH_REQUIRED")
    assertEquals(s.get("/metrics", Some(freshKey())).code, "AUTH_INVALID")
    assertEquals(s.get("/metrics", Some(s.keys.query)).code, "FORBIDDEN")
    assertEquals(s.get("/metrics", Some(s.keys.audit)).code, "FORBIDDEN")
    // A refused scrape is JSON with a trace ID, like every error.
    assert(s.get("/metrics", None).body("traceId").str.startsWith("run1:"))
    assertEquals(s.get("/metrics", Some(s.keys.read)).status, 200)
  }

  h.test("format: every family has HELP and TYPE, every sample line parses, no secret appears") {
    s =>
      s.get("/healthz", None)
      val text = scrape(s)
      val lines = text.linesIterator.toVector
      lines.filterNot(_.startsWith("#")).foreach(l => assert(Sample.matches(l), l))
      val families = lines.filter(_.startsWith("# TYPE ")).map(_.split(" ")(2))
      families.foreach(f => assert(lines.contains(lines.find(_.startsWith(s"# HELP $f ")).get)))
      Vector(s.keys.query, s.keys.read, s.keys.audit, s.keys.all).foreach { k =>
        assert(!text.contains(k))
      }
      assert(!text.contains("sha256"))
  }

  h.test("request counts and latency come from the requests actually served") { s =>
    (1 to 3).foreach(_ => assertEquals(s.get("/healthz", None).status, 200))
    assertEquals(s.get("/zqxj-nowhere", None).status, 404)
    val text = scrape(s)
    val route = "service=\"local\",route=\"GET /healthz\""
    assertEquals(
      sample(text, s"scholarchain_http_requests_total{$route,status_class=\"2xx\"}"),
      Some(3.0)
    )
    assertEquals(
      sample(
        text,
        "scholarchain_http_requests_total{service=\"local\",route=\"unmatched\",status_class=\"4xx\"}"
      ),
      Some(1.0)
    )
    assert(!text.contains("zqxj"), "a client path is never a label")
    assertEquals(
      sample(text, s"scholarchain_http_request_duration_seconds_count{$route}"),
      Some(3.0)
    )
    assertEquals(
      sample(text, s"scholarchain_http_request_duration_seconds_bucket{$route,le=\"+Inf\"}"),
      Some(3.0)
    )
    val buckets = text.linesIterator
      .filter(_.startsWith(s"scholarchain_http_request_duration_seconds_bucket{$route,"))
      .map(_.split(" ").last.toDouble)
      .toVector
    assertEquals(buckets.size, 14)
    assertEquals(buckets, buckets.sorted, "cumulative buckets")
    // The scrape itself is counted afterwards, so a second scrape shows the first.
    val again = scrape(s)
    assertEquals(
      sample(
        again,
        "scholarchain_http_requests_total{service=\"local\",route=\"GET /metrics\",status_class=\"2xx\"}"
      ),
      Some(1.0)
    )
  }

  h.test("executor and handler-pool readings are the configured pools; breakers start closed") {
    s =>
      val text = scrape(s)
      assertEquals(
        sample(text, "scholarchain_executor_threads{service=\"local\",pool=\"store-call\"}"),
        Some(16.0)
      )
      assertEquals(
        sample(text, "scholarchain_executor_threads{service=\"local\",pool=\"workflow\"}"),
        Some(4.0)
      )
      assertEquals(sample(text, "scholarchain_http_handler_threads{service=\"local\"}"), Some(16.0))
      assertEquals(sample(text, "scholarchain_http_queue_capacity{service=\"local\"}"), Some(64.0))
      // The scrape itself runs on a handler thread.
      assert(sample(text, "scholarchain_http_handler_threads_active{service=\"local\"}").get >= 1.0)
      Vector("workflow", "read").foreach { b =>
        assertEquals(
          sample(text, s"scholarchain_circuit_breaker_open{service=\"local\",breaker=\"$b\"}"),
          Some(0.0)
        )
      }
  }

  h.test("the breaker reading follows the real breaker") { s =>
    val r = s.query(q(RankingQuestion))
    val ev = r.body("claims")(0)("evidenceIds")(0).str
    s.bundleTable.injector.inject(
      FakeKeyValueTable.Ops.Query,
      Vector.fill(5)(InjectedFailure(StoreError.validation("BAD", "x")))*
    )
    (1 to 5).foreach(_ => assertEquals(s.get(s"/v1/evidence/$ev", Some(s.keys.read)).status, 502))
    val text = scrape(s)
    assertEquals(
      sample(text, "scholarchain_circuit_breaker_open{service=\"local\",breaker=\"read\"}"),
      Some(1.0)
    )
    assertEquals(
      sample(text, "scholarchain_circuit_breaker_opened_total{service=\"local\",breaker=\"read\"}"),
      Some(1.0)
    )
    assertEquals(
      sample(text, "scholarchain_circuit_breaker_open{service=\"local\",breaker=\"workflow\"}"),
      Some(0.0)
    )
  }

  h.test("job and worker counters count the transitions this process made") { s =>
    val before = scrape(s)
    assertEquals(sample(before, "scholarchain_jobs_created_total{service=\"local\"}"), Some(0.0))
    assertEquals(sample(before, "scholarchain_worker_claims_total{service=\"local\"}"), Some(0.0))
    val id = s.query(q(RankingQuestion, "asynchronous")).body("jobId").str
    assertEquals(s.app.worker("worker-m").step(), Some(id -> Processed.Succeeded))
    assertEquals(s.app.worker("worker-m").step(), None)
    val text = scrape(s)
    assertEquals(sample(text, "scholarchain_jobs_created_total{service=\"local\"}"), Some(1.0))
    assertEquals(sample(text, "scholarchain_worker_claims_total{service=\"local\"}"), Some(1.0))
    assertEquals(
      sample(text, "scholarchain_worker_jobs_total{service=\"local\",outcome=\"succeeded\"}"),
      Some(1.0)
    )
    Vector("failed", "released", "lost", "unrecorded").foreach { o =>
      assertEquals(
        sample(text, s"scholarchain_worker_jobs_total{service=\"local\",outcome=\"$o\"}"),
        Some(0.0),
        o
      )
    }
    assertEquals(
      sample(text, "scholarchain_worker_recovered_total{service=\"local\",state=\"QUEUED\"}"),
      Some(0.0)
    )
    assertEquals(
      sample(text, "scholarchain_worker_step_errors_total{service=\"local\",step=\"claim\"}"),
      Some(0.0)
    )
  }

  test("every role serves /metrics, the worker included, and only its own routes") {
    ServiceRole.values.foreach { role =>
      val s = new Harness(role = role)
      try {
        val text = scrape(s)
        assert(text.contains(s"service=\"${role.wire}\""), role)
        assertEquals(s.get("/healthz", None).status, 200)
        if (role == ServiceRole.QueryWorker)
          assertEquals(s.query(q(RankingQuestion)).code, "NOT_FOUND")
      } finally s.close()
    }
  }
}
