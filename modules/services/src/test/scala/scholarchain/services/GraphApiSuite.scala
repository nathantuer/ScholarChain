package scholarchain.services

import munit.FunSuite
import scholarchain.core.ids.IdEncoding
import scholarchain.services.TestSupport.*
import scholarchain.services.compose.LocalFixture
import scholarchain.storage.ports.{GraphQuery, StoreError}
import scholarchain.storage.runtime.GraphExploration
import scholarchain.storage.testkit.RuntimeFixture

/**
 * The Graph exploration API (README "GET /v1/graph/nodes/{nodeId}/neighbors"): bounded depth,
 * limit, edge types and direction, cursored pages, typed refusals, timeouts.
 */
class GraphApiSuite extends FunSuite {

  private val h = FunFixture[Harness](_ => new Harness(), _.close())

  private val A = LocalFixture.A
  private def nb(id: String, qs: String = ""): String =
    s"/v1/graph/nodes/$id/neighbors" + (if (qs.isEmpty) "" else s"?$qs")

  h.test("node lookup: the stored node of the active graph run") { s =>
    val r = s.get(s"/v1/graph/nodes/$A", Some(s.keys.read))
    assertEquals(r.status, 200, r.raw)
    assertEquals(r.body("nodeId").str, A)
    assertEquals(r.body("label").str, "Researcher")
    assertEquals(r.body("properties")("displayName").str, "Alice Archer")
    assertEquals(r.body("graphRunId").str, s.backing.graphRunId)
    assertEquals(r.body("links")("neighbors").str, s"/v1/graph/nodes/$A/neighbors")
  }

  h.test("neighbours: defaults (both, depth 1, limit 25, every edge type), nodes in byte order") {
    s =>
      val r = s.get(nb(A), Some(s.keys.read))
      assertEquals(r.status, 200, r.raw)
      val b = r.body
      assertEquals(b("direction").str, "both")
      assertEquals(b("depth").num.toInt, 1)
      assertEquals(b("limit").num.toInt, 25)
      assertEquals(
        b("edgeTypes").arr.map(_.str).toVector,
        Vector("AFFILIATED_WITH", "AUTHORED", "COAUTHORED_WITH", "HAS_TOPIC", "PUBLISHED_IN")
      )
      val ids = b("neighbors").arr.map(_("nodeId").str).toVector
      // Alice: coauthors B, C, D, E; works 1-3; one institution.
      assert(
        Set(LocalFixture.B, LocalFixture.C, LocalFixture.D, LocalFixture.E).subsetOf(ids.toSet)
      )
      assertEquals(ids.size, 8, ids)
      assertEquals(ids, ids.sortWith((x, y) => IdEncoding.compareUtf8(x, y) < 0))
      b("neighbors").arr.foreach(n => assertEquals(n("hops").num.toInt, 1))
      assertEquals(b("nextCursor"), ujson.Null)
      assertEquals(b("links")("next"), ujson.Null)
      // Coauthors only.
      val co = s.get(nb(A, "edgeTypes=COAUTHORED_WITH&direction=both"), Some(s.keys.read))
      assertEquals(
        co.body("neighbors").arr.map(_("nodeId").str).toSet,
        Set(LocalFixture.B, LocalFixture.C, LocalFixture.D, LocalFixture.E)
      )
      co.body("neighbors").arr.foreach(n => assertEquals(n("label").str, "Researcher"))
      // Depth 2 over coauthorship reaches nobody beyond Alice's component members at hop 2.
      val d2 = s.get(nb(A, "edgeTypes=COAUTHORED_WITH&depth=2"), Some(s.keys.read))
      assertEquals(d2.status, 200, d2.raw)
      assert(d2.body("neighbors").arr.forall(n => n("hops").num >= 1 && n("hops").num <= 2))
  }

  h.test("cursor round trip across page boundaries: every node once, in order, same result") { s =>
    val full = s.get(nb(A, "limit=200"), Some(s.keys.read)).body("neighbors").arr.toVector
    var path = nb(A, "limit=3")
    val seen = Vector.newBuilder[ujson.Value]
    var pages = 0
    var done = false
    while (!done) {
      val r = s.get(path, Some(s.keys.read))
      assertEquals(r.status, 200, r.raw)
      val ns = r.body("neighbors").arr.toVector
      assert(ns.size <= 3)
      seen ++= ns
      pages += 1
      r.body("links")("next") match {
        case ujson.Str(next) =>
          assertEquals(r.body("nextCursor").str.nonEmpty, true)
          assert(next.contains(s"cursor=${r.body("nextCursor").str}"))
          path = next
        case _ =>
          assertEquals(r.body("nextCursor"), ujson.Null)
          done = true
      }
      assert(pages < 10)
    }
    assertEquals(pages, 3)
    assertEquals(seen.result(), full)
  }

  h.test("a cursor is bound to its request: another node, depth or edge types is 400") { s =>
    val first = s.get(nb(A, "limit=3"), Some(s.keys.read)).body
    val cursor = first("nextCursor").str
    val other =
      Vector(
        nb(LocalFixture.B, s"limit=3&cursor=$cursor"),
        nb(A, s"limit=3&depth=2&cursor=$cursor"),
        nb(A, s"limit=3&edgeTypes=AUTHORED&cursor=$cursor"),
        nb(A, s"limit=3&direction=out&cursor=$cursor"),
        nb(A, s"limit=3&cursor=${cursor.dropRight(1)}x"),
        nb(A, "cursor=zqxj-sentinel")
      )
    other.foreach { p =>
      val r = s.get(p, Some(s.keys.read))
      assertEquals(r.status, 400, p)
      assertEquals(r.code, "INVALID_CURSOR")
      assert(!r.raw.contains("zqxj") && !r.raw.contains(cursor), r.raw)
    }
    // The page size may change between pages.
    assertEquals(s.get(nb(A, s"limit=5&cursor=$cursor"), Some(s.keys.read)).status, 200)
  }

  h.test("unbounded or malformed exploration is refused with a typed 400, before any lookup") { s =>
    val unknown = RuntimeFixture.researcherId(99)
    val cases = Vector(
      "depth=0" -> "INVALID_DEPTH",
      "depth=4" -> "INVALID_DEPTH",
      "depth=two" -> "INVALID_DEPTH",
      "limit=0" -> "INVALID_LIMIT",
      "limit=201" -> "INVALID_LIMIT",
      "limit=-1" -> "INVALID_LIMIT",
      "direction=sideways" -> "INVALID_DIRECTION",
      "edgeTypes=CITES" -> "INVALID_EDGE_TYPE",
      "edgeTypes=" -> "INVALID_EDGE_TYPE",
      "edgeTypes=AUTHORED,,HAS_TOPIC" -> "INVALID_EDGE_TYPE",
      "zqxj=1" -> "INVALID_QUERY_PARAMETER",
      "depth=1&depth=2" -> "INVALID_QUERY_PARAMETER",
      "cursor=%C3%28" -> "INVALID_QUERY_PARAMETER" // percent-encoded bytes that are not UTF-8
    )
    Vector(A, unknown).foreach { id =>
      cases.foreach { (qs, code) =>
        val r = s.get(nb(id, qs), Some(s.keys.read))
        assertEquals(r.status, 400, s"$qs ${r.raw}")
        assertEquals(r.code, code, qs)
        assert(!r.raw.contains("zqxj") && !r.raw.contains("sideways"), r.raw)
        assert(r.body("traceId").str.startsWith("run1:"))
      }
    }
    val dup = s.get(nb(A, "depth=1&depth=2"), Some(s.keys.read))
    assertEquals(dup.body("fields")(0)("field").str, "depth")
    val unk = s.get(nb(A, "zqxj=1"), Some(s.keys.read))
    assertEquals(unk.body("fields")(0)("field").str, "query")
  }

  h.test("unknown nodes are 404; IDs of no node kind are 400 and never echoed") { s =>
    val unknown = RuntimeFixture.researcherId(99)
    Vector(s"/v1/graph/nodes/$unknown", nb(unknown)).foreach { p =>
      val r = s.get(p, Some(s.keys.read))
      assertEquals(r.status, 404, r.raw)
      assertEquals(r.code, "NODE_NOT_FOUND")
    }
    Vector("zqxj-sentinel", "ev1:abc").foreach { bad =>
      Vector(s"/v1/graph/nodes/$bad", nb(bad)).foreach { p =>
        val r = s.get(p, Some(s.keys.read))
        assertEquals(r.status, 400, r.raw)
        assertEquals(r.code, "INVALID_NODE_ID")
        assert(!r.raw.contains(bad), r.raw)
      }
    }
  }

  h.test("scopes: read only") { s =>
    Vector(s"/v1/graph/nodes/$A", nb(A)).foreach { p =>
      assertEquals(s.get(p, Some(s.keys.read)).status, 200)
      assertEquals(s.get(p, Some(s.keys.query)).code, "FORBIDDEN")
      assertEquals(s.get(p, Some(s.keys.audit)).code, "FORBIDDEN")
      assertEquals(s.get(p, None).code, "AUTH_REQUIRED")
    }
  }

  test("a hop over the frontier cap is 422 QUERY_BOUND_EXCEEDED, never retried") {
    // A researcher with 1,001 works: depth 2 over AUTHORED reaches 1,001 works at hop 1.
    val star = (1 to 1001)
      .foldLeft(
        RuntimeFixture.builder().researcher(A, "Alice Archer").window(LocalFixture.Whole)
      )((b, n) => b.work(RuntimeFixture.workId(n), s"Work $n", 2020, Vector(A), Vector.empty))
      .build()
    var queries = 0
    val counting: GraphQuery = (t, p) => { queries += 1; star.graph.query(t, p) }
    val s =
      new Harness(wrapStores = (st, _) => st.copy(exploration = new GraphExploration(counting)))
    try {
      val r = s.get(nb(A, "edgeTypes=AUTHORED&depth=2"), Some(s.keys.read))
      assertEquals(r.status, 422, r.raw)
      assertEquals(r.code, "QUERY_BOUND_EXCEEDED")
      assertEquals(r.body("retryable").bool, false)
      // One node lookup and one hop; nothing after the refused hop, no retry.
      assertEquals(queries, 2)
      // Depth 1 on the hub stays keyset-paged.
      val d1 = s.get(nb(A, "edgeTypes=AUTHORED&limit=200"), Some(s.keys.read))
      assertEquals(d1.status, 200, d1.raw)
      assertEquals(d1.body("neighbors").arr.size, 200)
      assert(d1.body("nextCursor").strOpt.isDefined)
    } finally s.close()
  }

  test("a graph read past the store deadline is 504 DOWNSTREAM_TIMEOUT") {
    val s = new Harness(
      extra = "scholarchain.services.store { timeout-ms = 50, retries = 0 }\n",
      wrapStores = (st, fx) =>
        st.copy(exploration = new GraphExploration((t, p) => {
          Thread.sleep(500)
          fx.graph.query(t, p)
        }))
    )
    try {
      val r = s.get(s"/v1/graph/nodes/$A", Some(s.keys.read))
      assertEquals(r.status, 504, r.raw)
      assertEquals(r.code, "DOWNSTREAM_TIMEOUT")
      assert(r.body("traceId").str.startsWith("run1:"))
    } finally s.close()
  }

  test("a failing graph store is 502; storage's typed error text is never returned") {
    val failing: GraphQuery =
      (_, _) => Left(StoreError.validation("UNEXPECTED_RESULT", "zqxj-store-text"))
    val s =
      new Harness(wrapStores = (st, _) => st.copy(exploration = new GraphExploration(failing)))
    try {
      val r = s.get(s"/v1/graph/nodes/$A", Some(s.keys.read))
      assertEquals(r.status, 502, r.raw)
      assertEquals(r.code, "DOWNSTREAM_FAILURE")
      assert(!r.raw.contains("zqxj"))
    } finally s.close()
  }
}
