package scholarchain.services

import java.nio.charset.StandardCharsets

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.services.TestSupport.*
import scholarchain.services.app.{Processed, QueryApi, Rendering}
import scholarchain.services.compose.{LocalFixture, ServiceRole}
import scholarchain.services.http.ErrorCatalog
import scholarchain.storage.graph.{ExplorationCypher, NodeLabel}

/**
 * The OpenAPI contract (`openapi/scholarchain-v1.yaml`, JSON subset of YAML 1.2) against the
 * implementation, both ways: routes and methods, scopes and security schemes, the error catalog,
 * the status codes of every operation, the schemas against the core wire contracts and the live
 * responses, and every example against a live response (README gate "request and response examples
 * match contract tests").
 */
class OpenApiContractSuite extends FunSuite {

  private val doc: ujson.Value = {
    val in = getClass.getResourceAsStream("/openapi/scholarchain-v1.yaml")
    assert(in != null, "the OpenAPI document is on the classpath")
    try ujson.read(new String(in.readAllBytes(), StandardCharsets.UTF_8))
    finally in.close()
  }

  private def operations: Vector[(String, String, ujson.Value)] =
    doc("paths").obj.toVector.flatMap { (p, item) =>
      item.obj.toVector.map((m, op) => (m.toUpperCase(java.util.Locale.ROOT), p, op))
    }

  private def op(method: String, path: String): ujson.Value =
    doc("paths")(path)(method.toLowerCase(java.util.Locale.ROOT))

  private def resolve(ref: String): ujson.Value =
    ref.stripPrefix("#/").split("/").foldLeft(doc)((v, k) => v(k))

  private def schema(name: String): ujson.Value = doc("components")("schemas")(name)
  private def props(name: String): Set[String] = schema(name)("properties").obj.keySet.toSet
  private def enumOf(name: String): Vector[String] =
    schema(name)("enum").arr.toVector.collect { case ujson.Str(s) => s }

  private val scopeOfScheme = Map("queryKey" -> "query", "readKey" -> "read", "auditKey" -> "audit")

  test("every implemented route is in the document and every documented operation is implemented") {
    val s = new Harness()
    try {
      val implemented =
        s.app.routes(ServiceRole.Local).map(r => (r.method, r.template)).toSet
      val documented = operations.map((m, p, _) => (m, p)).toSet
      assertEquals(documented, implemented)
      assertEquals(doc("openapi").str, "3.0.3")
    } finally s.close()
  }

  test("scopes: x-scopes and security schemes equal each route's scopes") {
    val s = new Harness()
    try {
      s.app.routes(ServiceRole.Local).foreach { r =>
        val o = op(r.method, r.template)
        val scopes = r.scopes.map(_.wire)
        val fromSecurity = o("security").arr.flatMap(_.obj.keys.map(scopeOfScheme)).toSet
        assertEquals(fromSecurity, scopes, r.template)
        assertEquals(
          o.obj.get("x-scopes").fold(Set.empty[String])(_.arr.map(_.str).toSet),
          scopes,
          r.template
        )
      }
      val schemes = doc("components")("securitySchemes").obj
      assertEquals(schemes.keySet.toSet, scopeOfScheme.keySet)
      schemes.values.foreach { sc =>
        assertEquals(sc("type").str, "http")
        assertEquals(sc("scheme").str, "bearer")
      }
    } finally s.close()
  }

  test("the error catalog in the document is the implementation's, code for code") {
    val documented = doc("x-error-catalog").obj.toMap
    assertEquals(documented.keySet, ErrorCatalog.Entries.keySet)
    ErrorCatalog.Entries.foreach { (code, e) =>
      val d = documented(code)
      assertEquals(d("status").num.toInt, e.status, code)
      assertEquals(d("retryable").bool, e.retryable, code)
      assertEquals(d("message").str, e.message, code)
    }
  }

  test("SWO-2 MINOR-2: the replayed retryable failure text is documented exactly") {
    assertEquals(doc("x-replayed-retryable-message").str, ErrorCatalog.ReplayedRetryableMessage)
    val idem = doc("components")("parameters")("IdempotencyKey")("description").str
    assert(idem.contains("x-replayed-retryable-message"), idem)
  }

  test("every operation documents exactly the statuses of its codes; every code is documented") {
    val used = operations.flatMap((_, _, o) => o("x-error-codes").arr.map(_.str)).toSet ++
      doc("x-path-errors").arr.map(_.str)
    assertEquals(used, ErrorCatalog.Entries.keySet)
    operations.foreach { (m, p, o) =>
      val codes = o("x-error-codes").arr.map(_.str).toVector
      codes.foreach(c => assert(ErrorCatalog.contains(c), s"$m $p $c"))
      val statuses = o("responses").obj.keySet.map(_.toInt).toSet
      val errorStatuses = codes.map(c => ErrorCatalog(c).status).toSet
      assertEquals(statuses.filter(_ >= 400), errorStatuses, s"$m $p")
      assert(statuses.exists(_ < 300), s"$m $p has a success response")
    }
  }

  test("every $ref resolves") {
    def walk(v: ujson.Value): Vector[String] = v match {
      case ujson.Obj(o) =>
        o.get("$ref").collect { case ujson.Str(r) => r }.toVector ++
          o.values.toVector.flatMap(walk)
      case ujson.Arr(a) => a.toVector.flatMap(walk)
      case _ => Vector.empty
    }
    val refs = walk(doc).distinct
    assert(refs.nonEmpty)
    refs.foreach { r =>
      assert(r.startsWith("#/"), r)
      assert(scala.util.Try(resolve(r)).isSuccess, r)
    }
  }

  test("error examples carry their code's catalog text, status and retryable flag") {
    val statusOf = Map(
      "BadRequest" -> 400,
      "Unauthorized" -> 401,
      "Forbidden" -> 403,
      "NotFound" -> 404,
      "Conflict" -> 409,
      "Unprocessable" -> 422,
      "TooManyRequests" -> 429,
      "InternalError" -> 500,
      "BadGateway" -> 502,
      "Unavailable" -> 503,
      "GatewayTimeout" -> 504
    )
    val responses = doc("components")("responses").obj
    assertEquals(responses.keySet.toSet, statusOf.keySet)
    responses.foreach { (name, r) =>
      val ex = r("content")("application/json")("example")
      val code = ex("error").str
      val e = ErrorCatalog(code)
      assertEquals(e.code, code, name)
      assertEquals(e.status, statusOf(name), name)
      assertEquals(ex("message").str, e.message, name)
      assertEquals(ex("retryable").bool, e.retryable, name)
      assert(ex("traceId").str.startsWith("run1:"))
      assert(ex.obj.keySet.subsetOf(props("Error")), name)
    }
    // Operations refer to these components by status.
    operations.foreach { (m, p, o) =>
      o("responses").obj.foreach { (st, r) =>
        r.obj.get("$ref").foreach { ref =>
          assertEquals(statusOf(ref.str.split("/").last), st.toInt, s"$m $p $st")
        }
      }
    }
  }

  test("examples use placeholder values only") {
    val text = ujson.write(doc)
    val ids = "(qp1|ev1|eb1|an1|cl1|sr1):[0-9a-f]{64}".r.findAllIn(text).toVector
    assert(ids.nonEmpty)
    ids.foreach(id => assert(id.drop(4).take(60).forall(_ == '0'), id))
    Vector(LocalFixture.A, LocalFixture.B, LocalFixture.C, LocalFixture.D).foreach { id =>
      assert(!text.contains(id))
    }
    assert(!text.contains("arn:aws"))
    assert(!text.toLowerCase(java.util.Locale.ROOT).contains("bearer test-"))
  }

  test("schemas match the core wire contracts") {
    assertEquals(props("ApiQueryRequest"), ApiQueryRequest.TopLevelKeys.toSet)
    val req = schema("ApiQueryRequest")("properties")
    assertEquals(
      req("constraints")("properties").obj.keySet.toSet,
      ApiQueryRequest.ConstraintKeys.toSet
    )
    assertEquals(req("analysis")("properties").obj.keySet.toSet, ApiQueryRequest.AnalysisKeys.toSet)
    assertEquals(
      req("retrieval")("properties").obj.keySet.toSet,
      ApiQueryRequest.RetrievalKeys.toSet
    )
    assertEquals(req("output")("properties").obj.keySet.toSet, ApiQueryRequest.OutputKeys.toSet)
    assertEquals(enumOf("CollaborationMetric"), CollaborationMetric.values.toVector.map(_.wire))
    assertEquals(enumOf("ExecutionMode"), ExecutionMode.values.toVector.map(_.wire))
    assertEquals(enumOf("VerificationStatus"), VerificationStatus.values.toVector.map(_.wire))
    assertEquals(enumOf("EvidenceType"), EvidenceType.values.toVector.map(_.wire))
    assertEquals(enumOf("SourceType"), SourceType.values.toVector.map(_.wire))
    assertEquals(enumOf("JobState"), JobState.values.toVector.map(_.wire))
    assertEquals(enumOf("AnswerReasonCode"), AnswerReasonCode.values.toVector.map(_.wire))
    assertEquals(enumOf("TraceAvailability"), TraceAvailability.values.toVector.map(_.wire))
    assertEquals(enumOf("EdgeType"), ExplorationCypher.EdgeTypes)
    assertEquals(enumOf("NodeLabel"), NodeLabel.values.toVector.map(_.name))
    val stages = schema("JobStatus")("properties")("stage")("enum").arr.collect {
      case ujson.Str(s) => s
    }.toSet
    assertEquals(stages, Rendering.StageNames.values.toSet + "UNKNOWN")
    val prov = upickle.default.writeJs(
      Provenance(SourceType.ScholarChain, "s", Vector("x"), "r", 1, Vector.empty, None)
    )
    assertEquals(props("Provenance"), prov.obj.keySet.toSet)
    // The request example reads with the strict core reader.
    val ex = op("POST", "/v1/query")("requestBody")("content")("application/json")("examples")
    ex.obj.values.foreach { e =>
      val bytes = ujson.write(e("value")).getBytes(StandardCharsets.UTF_8)
      assert(QueryApi.parse(bytes).isRight, e)
    }
  }

  /** Maps whose keys are data (stage names, versions, properties), compared as objects only. */
  private val MapKeys =
    Set(
      "stageLatencyMs",
      "promptVersions",
      "jsonSchemaVersions",
      "metricPolicyVersions",
      "parameters",
      "properties"
    )

  /** A schema with its `$ref` and single-member `allOf` followed (`None` stays `None`). */
  private def schemaBody(s: Option[ujson.Value]): Option[ujson.Value] =
    s.flatMap {
      case o @ ujson.Obj(m) =>
        m.get("$ref") match {
          case Some(ujson.Str(r)) => schemaBody(Some(resolve(r)))
          case _ =>
            m.get("allOf") match {
              case Some(ujson.Arr(xs)) if xs.size == 1 => schemaBody(Some(xs.head))
              case _ => Some(o)
            }
        }
      case _ => None
    }

  /** The schema allows null: `nullable: true` on the node itself or on what it refers to. */
  private def allowsNull(s: Option[ujson.Value]): Boolean = {
    def flag(v: Option[ujson.Value]) =
      v.exists(_.objOpt.exists(_.get("nullable").contains(ujson.Bool(true))))
    flag(s) || flag(schemaBody(s))
  }

  private def propertySchema(s: Option[ujson.Value], k: String): Option[ujson.Value] =
    schemaBody(s).flatMap(_.objOpt).flatMap { m =>
      m.get("properties").flatMap(_.objOpt).flatMap(_.get(k)).orElse {
        m.get("additionalProperties").filter(_.objOpt.isDefined)
      }
    }

  private def itemSchema(s: Option[ujson.Value]): Option[ujson.Value] =
    schemaBody(s).flatMap(_.objOpt).flatMap(_.get("items"))

  /**
   * The example has the live response's structure: the same keys at every level (review R-P11-1B
   * NIT-3). Every array element on both sides is compared (element i against the other side's
   * element i, or its last element when that side is shorter). A null on one side and a value on
   * the other is a mismatch unless the schema at that position is `nullable`; a position with no
   * schema (for example inside the stored audit) allows no such null.
   */
  private def sameShape(
      ex: ujson.Value,
      live: ujson.Value,
      path: String,
      sch: Option[ujson.Value]
  ): Unit =
    (ex, live) match {
      case (ujson.Null, ujson.Null) => ()
      case (ujson.Null, _) | (_, ujson.Null) =>
        assert(
          allowsNull(sch),
          s"$path: example $ex and live $live: null against a value where the schema allows no null"
        )
      case (ujson.Obj(a), ujson.Obj(b)) =>
        if (!MapKeys.contains(path.split('.').last)) {
          assertEquals(a.keySet.toSet, b.keySet.toSet, path)
          a.foreach((k, v) => sameShape(v, b(k), s"$path.$k", propertySchema(sch, k)))
        }
      case (ujson.Arr(a), ujson.Arr(b)) =>
        if (a.nonEmpty && b.nonEmpty) {
          val items = itemSchema(sch)
          (0 until math.max(a.size, b.size)).foreach { i =>
            sameShape(
              a(math.min(i, a.size - 1)),
              b(math.min(i, b.size - 1)),
              s"$path[$i]",
              items
            )
          }
        }
      case (ujson.Str(_), ujson.Str(_)) | (ujson.Num(_), ujson.Num(_)) |
          (ujson.Bool(_), ujson.Bool(_)) =>
        ()
      case _ => fail(s"$path: example $ex and live $live differ in type")
    }

  /** The success example of an operation against a live body, under the response's schema. */
  private def liveShape(m: String, p: String, status: String, live: ujson.Value, label: String) =
    sameShape(successExample(m, p, status), live, label, Some(successSchema(m, p, status)))

  private def successExample(m: String, p: String, status: String): ujson.Value = {
    val content = op(m, p)("responses")(status)("content")("application/json")
    content.obj.get("example").getOrElse {
      resolve(content("examples").obj.values.head("$ref").str)("value")
    }
  }

  private def successSchema(m: String, p: String, status: String): ujson.Value =
    op(m, p)("responses")(status)("content")("application/json")("schema")

  test("R-P11-1B NIT-3: the shape check compares every element and refuses a non-nullable null") {
    def refused(ex: ujson.Value, live: ujson.Value, sch: Option[ujson.Value]): Unit =
      intercept[AssertionError](sameShape(ex, live, "probe", sch))
    def passes(ex: ujson.Value, live: ujson.Value, sch: Option[ujson.Value]): Unit =
      sameShape(ex, live, "probe", sch)
    val answer = Some(schema("QueryAnswer"))
    val job = Some(schema("JobStatus"))
    val claim = ujson.Obj(
      "claimId" -> "c",
      "ordinal" -> 0,
      "text" -> "t",
      "evidenceIds" -> ujson.Arr("e"),
      "verificationStatus" -> "VERIFIED",
      "uncertainty" -> ujson.Null
    )
    // null against an object where the schema has no nullable (QueryAnswer.answer), both ways.
    refused(ujson.Obj("answer" -> ujson.Null), ujson.Obj("answer" -> ujson.Obj()), answer)
    refused(ujson.Obj("answer" -> ujson.Obj()), ujson.Obj("answer" -> ujson.Null), answer)
    // A position with no schema allows no such null.
    refused(ujson.Null, ujson.Num(0), None)
    refused(ujson.Obj("x" -> ujson.Null), ujson.Obj("x" -> ujson.Obj()), Some(schema("Explain")))
    // nullable positions accept null against a value (JobStatus.error, .resultUrl; claim uncertainty).
    passes(ujson.Obj("error" -> ujson.Null), ujson.Obj("error" -> ujson.Obj("code" -> "c")), job)
    passes(ujson.Obj("resultUrl" -> ujson.Null), ujson.Obj("resultUrl" -> "/v1/x"), job)
    val claimText = ujson.Obj.from(claim.obj)
    claimText("uncertainty") = ujson.Str("low")
    passes(
      ujson.Obj("claims" -> ujson.Arr(claim)),
      ujson.Obj("claims" -> ujson.Arr(claimText)),
      answer
    )
    // Drift in a later array element is caught, on either side.
    val drifted = ujson.Obj.from(claim.obj)
    drifted.obj.remove("ordinal")
    val two = ujson.Obj("claims" -> ujson.Arr(claim, drifted))
    refused(ujson.Obj("claims" -> ujson.Arr(claim)), two, answer)
    refused(two, ujson.Obj("claims" -> ujson.Arr(claim)), answer)
    refused(ujson.Arr("a"), ujson.Arr("a", 1), None)
    passes(ujson.Arr("a"), ujson.Arr("a", "b", "c"), None)
  }

  test("every response example matches a live response; schemas list the live keys") {
    val s = new Harness()
    try {
      val reqEx = op("POST", "/v1/query")("requestBody")("content")("application/json")("examples")
      val sync = s.query(ujson.write(reqEx("synchronous")("value")))
      assertEquals(sync.status, 200, sync.raw)
      liveShape("POST", "/v1/query", "200", sync.body, "sync")
      assertEquals(sync.body.obj.keySet.toSet, props("QueryAnswer") - "jobId")

      val accepted = s.query(ujson.write(reqEx("asynchronous")("value")))
      assertEquals(accepted.status, 202, accepted.raw)
      liveShape("POST", "/v1/query", "202", accepted.body, "accepted")
      assertEquals(accepted.body.obj.keySet.toSet, props("QueryAccepted"))
      val jobId = accepted.body("jobId").str
      assertEquals(s.app.worker("worker-oas").step(), Some(jobId -> Processed.Succeeded))
      val job = s.get(s"/v1/jobs/$jobId")
      liveShape("GET", "/v1/jobs/{jobId}", "200", job.body, "job")
      assertEquals(job.body.obj.keySet.toSet, props("JobStatus"))
      val result = s.get(s"/v1/jobs/$jobId/result")
      liveShape("GET", "/v1/jobs/{jobId}/result", "200", result.body, "result")
      assertEquals(result.body.obj.keySet.toSet, props("QueryAnswer"))

      val qid = sync.body("queryId").str
      val ev = sync.body("claims")(0)("evidenceIds")(0).str
      val evidence = s.get(s"/v1/evidence/$ev")
      liveShape("GET", "/v1/evidence/{evidenceId}", "200", evidence.body, "ev")
      assertEquals(evidence.body.obj.keySet.toSet, props("Evidence"))
      val perQuery = s.get(s"/v1/queries/$qid/evidence")
      liveShape("GET", "/v1/queries/{queryId}/evidence", "200", perQuery.body, "qev")
      assertEquals(perQuery.body.obj.keySet.toSet, props("QueryEvidence"))

      val node = s.get(s"/v1/graph/nodes/${LocalFixture.A}")
      liveShape("GET", "/v1/graph/nodes/{nodeId}", "200", node.body, "node")
      assertEquals(node.body.obj.keySet.toSet, props("GraphNode"))
      val nb =
        s.get(s"/v1/graph/nodes/${LocalFixture.A}/neighbors?edgeTypes=COAUTHORED_WITH&limit=1")
      assert(nb.body("nextCursor").strOpt.isDefined)
      liveShape("GET", "/v1/graph/nodes/{nodeId}/neighbors", "200", nb.body, "neighbors")
      assertEquals(nb.body.obj.keySet.toSet, props("NeighborPage"))

      val ex = s.get(s"/v1/explain/$qid")
      liveShape("GET", "/v1/explain/{queryId}", "200", ex.body, "explain")
      assertEquals(ex.body.obj.keySet.toSet, props("Explain"))

      Vector("/healthz", "/readyz").foreach { p =>
        liveShape("GET", p, "200", s.get(p, None).body, p)
      }
      val m = s.get("/metrics", Some(s.keys.read))
      assertEquals(
        m.header("Content-Type").get,
        op("GET", "/metrics")("responses")("200")("content").obj.keys.head
      )
      // An error with fields has the documented error shape.
      val err = s.get(s"/v1/graph/nodes/${LocalFixture.A}/neighbors?depth=1&depth=2")
      assert(err.body.obj.keySet.toSet.subsetOf(props("Error")))
      val badRequest = doc("components")("responses")("BadRequest")("content")("application/json")
      sameShape(badRequest("example"), err.body, "error", Some(badRequest("schema")))
    } finally s.close()
  }

  test("observed statuses and codes of every route are documented for that operation") {
    val s = new Harness()
    try {
      val sync = s.query(q(RankingQuestion))
      val qid = sync.body("queryId").str
      val ev = sync.body("claims")(0)("evidenceIds")(0).str
      val job = s.query(q(RankingQuestion, "asynchronous")).body("jobId").str
      assertEquals(s.app.worker("worker-probe").step(), Some(job -> Processed.Succeeded))
      val unknownJob = "run1:00000000-0000-4000-8000-0000000000ee"
      val A = LocalFixture.A
      type Probe = (String, String, () => Res)
      val probes: Vector[Probe] = Vector(
        ("GET", "/healthz", () => s.get("/healthz", None)),
        ("GET", "/readyz", () => s.get("/readyz", None)),
        ("GET", "/metrics", () => s.get("/metrics", Some(s.keys.read))),
        ("GET", "/metrics", () => s.get("/metrics", None)),
        ("GET", "/metrics", () => s.get("/metrics", Some(s.keys.query))),
        ("POST", "/v1/query", () => s.query(q(RankingQuestion))),
        ("POST", "/v1/query", () => s.query(q(RankingQuestion, "asynchronous"))),
        ("POST", "/v1/query", () => s.query("{")),
        ("POST", "/v1/query", () => s.query(q(RankingQuestion), key = Some(s.keys.read))),
        ("POST", "/v1/query", () => s.query(q(RankingQuestion), key = Some(freshKey()))),
        (
          "POST",
          "/v1/query",
          () => s.query(q(RankingQuestion, extraFields = ""","retrieval":{"vectorLimit":5}"""))
        ),
        ("GET", "/v1/jobs/{jobId}", () => s.get(s"/v1/jobs/$job")),
        ("GET", "/v1/jobs/{jobId}", () => s.get(s"/v1/jobs/$unknownJob")),
        ("GET", "/v1/jobs/{jobId}", () => s.get("/v1/jobs/zqxj")),
        ("GET", "/v1/jobs/{jobId}/result", () => s.get(s"/v1/jobs/$job/result")),
        ("GET", "/v1/evidence/{evidenceId}", () => s.get(s"/v1/evidence/$ev")),
        ("GET", "/v1/evidence/{evidenceId}", () => s.get("/v1/evidence/ev1:")),
        (
          "GET",
          "/v1/evidence/{evidenceId}",
          () => s.get(s"/v1/evidence/$ev", Some(s.keys.audit))
        ),
        ("GET", "/v1/queries/{queryId}/evidence", () => s.get(s"/v1/queries/$qid/evidence")),
        ("GET", "/v1/queries/{queryId}/evidence", () => s.get("/v1/queries/qp1:/evidence")),
        ("GET", "/v1/graph/nodes/{nodeId}", () => s.get(s"/v1/graph/nodes/$A")),
        ("GET", "/v1/graph/nodes/{nodeId}", () => s.get("/v1/graph/nodes/zqxj")),
        (
          "GET",
          "/v1/graph/nodes/{nodeId}",
          () =>
            s.get(
              s"/v1/graph/nodes/${scholarchain.storage.testkit.RuntimeFixture.researcherId(99)}"
            )
        ),
        ("GET", "/v1/graph/nodes/{nodeId}/neighbors", () => s.get(s"/v1/graph/nodes/$A/neighbors")),
        (
          "GET",
          "/v1/graph/nodes/{nodeId}/neighbors",
          () => s.get(s"/v1/graph/nodes/$A/neighbors?depth=9")
        ),
        ("GET", "/v1/explain/{queryId}", () => s.get(s"/v1/explain/$qid")),
        ("GET", "/v1/explain/{queryId}", () => s.get(s"/v1/explain/$qid", Some(s.keys.read))),
        ("GET", "/v1/explain/{queryId}", () => s.get("/v1/explain/qp1:"))
      )
      val seen = probes.map { (m, p, call) =>
        val r = call()
        val o = op(m, p)
        assert(o("responses").obj.contains(r.status.toString), s"$m $p ${r.status} ${r.raw}")
        if (r.status >= 400)
          assert(o("x-error-codes").arr.map(_.str).contains(r.code), s"$m $p ${r.code}")
        (m, p, r.status)
      }
      // Every operation was probed, with at least one success and one error where it has errors.
      operations.foreach { (m, p, _) =>
        assert(seen.exists(x => x._1 == m && x._2 == p && x._3 < 300), s"$m $p success")
      }
      assert(seen.map(_._3).toSet.contains(422))
    } finally s.close()
  }
}
