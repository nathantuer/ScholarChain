package scholarchain.storage.graph

import java.nio.charset.StandardCharsets
import java.util.Base64

import munit.FunSuite
import scholarchain.core.ids.IdEncoding
import scholarchain.storage.fixtures.SwitchTable
import scholarchain.storage.ports.StoreError
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.runtime.{GraphExploration, NeighbourPage, NodeLookup}
import scholarchain.storage.testkit.{
  FakeCypher,
  FakeEdge,
  FakeGraph,
  FakeObjectStore,
  FakeVertex,
  InjectedFailure
}
import scholarchain.storage.testkit.RuntimeFixture.{
  institutionId,
  researcherId,
  topicId,
  venueId,
  workId
}

/** Graph node lookup and bounded, cursored neighbours (STORAGE.md section 18.6). */
class GraphExplorationSuite extends FunSuite {

  private val Run = "run1:5a1e3c00-0000-4000-8000-00000000e301"
  private val Other = "run1:00000000-0000-4000-8000-0000000000f2"
  private val All = ExplorationCypher.EdgeTypes

  private val (r1, r2, r3, r5) =
    (researcherId(1), researcherId(2), researcherId(3), researcherId(5))
  private val (w1, w2) = (workId(1), workId(2))
  private val (t1, v1, i1) = (topicId(1), venueId(1), institutionId(1))

  private def graph(): FakeGraph = {
    val g = new FakeGraph(new FakeObjectStore)
    FakeCypher.register(g)
    def v(id: String, label: String, run: String, props: (String, String)*): Unit =
      g.seedVertex(FakeVertex(id, label, Map("runId" -> run) ++ props))
    v(r1, "Researcher", Run, "displayName" -> "Josiah Carberry", "mentionCount" -> "3")
    v(r2, "Researcher", Run, "displayName" -> "Alex Sample")
    v(r3, "Researcher", Run)
    v(r5, "Researcher", Other)
    v(w1, "Work", Run, "title" -> "A work", "year" -> "2021", "teamSize" -> "2")
    v(w2, "Work", Run, "title" -> "Another work")
    v(t1, "Topic", Run, "name" -> "distributed systems")
    v(v1, "Venue", Run, "name" -> "A venue")
    v(i1, "Institution", Run, "name" -> "An institution")
    var n = 0
    def e(label: String, from: String, to: String, run: String = Run): Unit = {
      n += 1
      g.seedEdge(FakeEdge(s"ge-$n", label, from, to, Map("runId" -> run)))
    }
    e("AUTHORED", r1, w1)
    e("AUTHORED", r2, w1)
    e("AUTHORED", r2, w2)
    e("AUTHORED", r3, w2)
    e("AUTHORED", r5, w1, Other)
    e("HAS_TOPIC", w1, t1)
    e("PUBLISHED_IN", w2, v1)
    e("AFFILIATED_WITH", r1, i1)
    e("COAUTHORED_WITH", r1, r2)
    g
  }

  private def page(
      x: GraphExploration,
      node: String,
      dir: String,
      depth: Int,
      limit: Int,
      types: Vector[String] = All,
      cursor: Option[String] = None
  ): Either[StoreError, NeighbourPage] = x.neighbours(node, Run, dir, depth, limit, types, cursor)

  private def ids(p: Either[StoreError, NeighbourPage]): Vector[(String, Int)] =
    p.toOption.get.nodes.map(n => (n.nodeId, n.hops))

  private def sorted(xs: Vector[(String, Int)]) =
    xs.sortWith((a, b) => IdEncoding.compareUtf8(a._1, b._1) < 0)

  test("node lookup: found with its label's properties; another run or an unknown ID NotFound") {
    val x = new GraphExploration(graph())
    x.node(r1, Run) match {
      case Right(NodeLookup.Found(n)) =>
        assertEquals(n.label, NodeLabel.Researcher)
        assertEquals(n.properties, Map("displayName" -> "Josiah Carberry", "mentionCount" -> "3"))
      case other => fail(other.toString)
    }
    x.node(w1, Run) match {
      case Right(NodeLookup.Found(n)) =>
        assertEquals(n.properties, Map("title" -> "A work", "year" -> "2021", "teamSize" -> "2"))
      case other => fail(other.toString)
    }
    assertEquals(x.node(r5, Run), Right(NodeLookup.NotFound(r5)))
    assertEquals(x.node(researcherId(9), Run), Right(NodeLookup.NotFound(researcherId(9))))
    assertEquals(x.node("node-1", Run).left.map(_.code), Left("INVALID_NODE_ID"))
    assertEquals(x.node(r1, "run-1").left.map(_.code), Left("INVALID_RUN_ID"))
  }

  test("node lookup is a parameterized template: the node ID is a parameter, never query text") {
    val call = ExplorationCypher.node(t1, Run).toOption.get
    assertEquals(call.text, ExplorationCypher.NodeByLabel(NodeLabel.Topic))
    assert(!call.text.contains(t1))
    assertEquals(call.parametersJson, s"""{"nodeId":"$t1","runId":"$Run"}""")
  }

  test("neighbours: depth, direction and edge types; other-run elements never appear") {
    val x = new GraphExploration(graph())
    assertEquals(ids(page(x, r1, "out", 1, 10, Vector("AUTHORED"))), Vector(w1 -> 1))
    assertEquals(ids(page(x, r1, "in", 1, 10, Vector("AUTHORED"))), Vector.empty)
    assertEquals(
      ids(page(x, w1, "both", 1, 10, Vector("AUTHORED"))),
      sorted(Vector(r1 -> 1, r2 -> 1))
    )
    assertEquals(
      ids(page(x, r1, "both", 2, 10)),
      sorted(Vector(i1 -> 1, r2 -> 1, w1 -> 1, t1 -> 2, w2 -> 2))
    )
    assertEquals(
      ids(page(x, r1, "both", 3, 10, Vector("AUTHORED"))),
      sorted(Vector(w1 -> 1, r2 -> 2, w2 -> 3))
    )
    assert(!ids(page(x, w1, "both", 3, 200)).map(_._1).contains(r5))
  }

  test("neighbour bounds: depth 0 and 4, limit 0 and 201, unknown edge type, bad direction") {
    val g = graph()
    val x = new GraphExploration(g)
    val before = g.injector.calls(FakeGraph.Ops.Query)
    def code(p: Either[StoreError, NeighbourPage]) = p.left.map(_.code)
    assertEquals(code(page(x, r1, "both", 0, 10)), Left("INVALID_DEPTH"))
    assertEquals(code(page(x, r1, "both", 4, 10)), Left("INVALID_DEPTH"))
    assertEquals(code(page(x, r1, "both", 1, 0)), Left("INVALID_LIMIT"))
    assertEquals(code(page(x, r1, "both", 1, 201)), Left("INVALID_LIMIT"))
    assertEquals(code(page(x, r1, "both", 1, 10, Vector("KNOWS"))), Left("INVALID_EDGE_TYPE"))
    assertEquals(
      code(page(x, r1, "both", 1, 10, Vector("AUTHORED", "x"))),
      Left("INVALID_EDGE_TYPE")
    )
    assertEquals(code(page(x, r1, "both", 1, 10, Vector.empty)), Left("INVALID_EDGE_TYPE"))
    assertEquals(code(page(x, r1, "sideways", 1, 10)), Left("INVALID_DIRECTION"))
    assertEquals(code(page(x, "node-1", "both", 1, 10)), Left("INVALID_NODE_ID"))
    assertEquals(g.injector.calls(FakeGraph.Ops.Query), before)
    assert(page(x, r1, "both", 3, 200).isRight)
    assert(page(x, r1, "both", 1, 1).isRight)
  }

  test("cursor round trip over page boundaries: pages are disjoint, ordered and complete") {
    val x = new GraphExploration(graph())
    val whole = ids(page(x, r1, "both", 2, 200))
    assertEquals(whole.size, 5)
    Vector(1, 2, 4, 5).foreach { limit =>
      val pages = Iterator
        .iterate(page(x, r1, "both", 2, limit))(p =>
          p.toOption.get.nextCursor.fold(p)(c => page(x, r1, "both", 2, limit, cursor = Some(c)))
        )
        .take(10)
        .toVector
      val until = pages.indexWhere(_.toOption.get.nextCursor.isEmpty)
      val walked = pages.take(until + 1).flatMap(ids)
      assertEquals(walked, whole, s"limit $limit")
      pages.take(until + 1).foreach(p => assert(p.toOption.get.nodes.size <= limit))
      assertEquals(until, (whole.size + limit - 1) / limit - 1, s"limit $limit")
    }
  }

  test(
    "the cursor is deterministic and opaque; it binds the node, run, direction, depth and types"
  ) {
    val x = new GraphExploration(graph())
    val c1 = page(x, r1, "both", 2, 2).toOption.get.nextCursor.get
    assertEquals(page(x, r1, "both", 2, 2).toOption.get.nextCursor, Some(c1))
    assert(c1.startsWith("gnc1.") && !c1.contains(r1), c1)
    // The page size may change between pages (it is not bound).
    assert(page(x, r1, "both", 2, 3, cursor = Some(c1)).isRight)
    // Edge types are bound after sorting: the same set in another order is the same request.
    assert(page(x, r1, "both", 2, 3, All.reverse, Some(c1)).isRight)
  }

  test("invalid cursors are INVALID_CURSOR (typed), never an exception, and send no query") {
    val g = graph()
    val x = new GraphExploration(g)
    val c = page(x, r1, "both", 2, 2).toOption.get.nextCursor.get
    val Array(prefix, payload, check) = c.split("\\.")
    val json = new String(Base64.getUrlDecoder.decode(payload), StandardCharsets.UTF_8)
    def enc(s: String) =
      Base64.getUrlEncoder.withoutPadding.encodeToString(s.getBytes(StandardCharsets.UTF_8))
    val forgedAfter = enc(json.replace(json.split("\"after\":\"")(1).takeWhile(_ != '"'), w2))
    val before = g.injector.calls(FakeGraph.Ops.Query)
    val bad = Vector(
      "",
      "garbage",
      "gnc1..",
      s"gnc2.$payload.$check",
      s"$prefix.$payload.${"0" * 32}",
      s"$prefix.$forgedAfter.$check",
      s"$prefix.$payload=.$check",
      s"$prefix.$payload.$check.x",
      s"$prefix.%%%.$check",
      c + "x",
      "gnc1." + "A" * 5000 + "." + check
    )
    bad.foreach(b =>
      assertEquals(
        page(x, r1, "both", 2, 2, cursor = Some(b)).left.map(_.code),
        Left("INVALID_CURSOR"),
        b
      )
    )
    // A valid cursor of another request.
    Vector(
      page(x, r2, "both", 2, 2, cursor = Some(c)),
      page(x, r1, "out", 2, 2, cursor = Some(c)),
      page(x, r1, "both", 3, 2, cursor = Some(c)),
      page(x, r1, "both", 2, 2, Vector("AUTHORED"), Some(c)),
      x.neighbours(r1, Other, "both", 2, 2, All, Some(c))
    ).foreach(p => assertEquals(p.left.map(_.code), Left("INVALID_CURSOR")))
    assertEquals(g.injector.calls(FakeGraph.Ops.Query), before)
  }

  test(
    "a re-checksummed cursor can only move the keyset position; a non-node position is refused"
  ) {
    val x = new GraphExploration(graph())
    val q = ExplorationCypher.neighbourQuery(r1, Run, "both", 2, 2, All).toOption.get
    def forged(after: String): String = {
      val json =
        s"""{"after":"$after","depth":2,"direction":"both","edgeTypes":${All
            .map(t => s"\"$t\"")
            .mkString("[", ",", "]")},"nodeId":"$r1","runId":"$Run","v":1}"""
      val p =
        Base64.getUrlEncoder.withoutPadding.encodeToString(json.getBytes(StandardCharsets.UTF_8))
      val check = IdEncoding
        .sha256Hex(s"${NeighbourCursor.Tag}\n$p".getBytes(StandardCharsets.UTF_8))
        .take(32)
      s"gnc1.$p.$check"
    }
    assertEquals(forged(w1), NeighbourCursor.encode(q, w1))
    val moved = page(x, r1, "both", 2, 200, cursor = Some(forged(w1))).toOption.get.nodes
    assert(moved.forall(n => IdEncoding.compareUtf8(n.nodeId, w1) > 0), moved.toString)
    assertEquals(
      page(x, r1, "both", 2, 2, cursor = Some(forged("zzz"))).left.map(_.code),
      Left("INVALID_CURSOR")
    )
  }

  test("templates: constants, runId on every element, literal LIMIT variant + 1, no SKIP") {
    // S10-1R (MIN-5): 5 + 3 * 5 last-hop texts + 3 frontier texts (was 5 + 3 * 3 * 5 path texts).
    assertEquals(ExplorationCypher.All.size, 5 + 3 * 5 + 3)
    assertEquals(ExplorationCypher.All.distinct.size, ExplorationCypher.All.size)
    ExplorationCypher.All.foreach { t =>
      assert(t.contains("$runId"), t)
      assert("LIMIT [0-9]+$".r.findFirstIn(t).isDefined, t)
      assert(!t.contains("SKIP") && !t.contains("LIMIT $"), t)
      // No variable-length pattern anywhere (MIN-5).
      assert(!t.contains("*"), t)
    }
    val hopFilters = Vector(
      "m.runId = $runId",
      "n.runId = $runId",
      "e.runId = $runId",
      "type(e) IN $edgeTypes",
      "id(m) IN $frontier",
      "NOT id(n) IN $seen",
      "id(n) > $after",
      "RETURN DISTINCT id(n) AS nodeId"
    )
    ExplorationCypher.Neighbours.foreach { case ((_, l), t) =>
      assert(t.endsWith(s"LIMIT ${l.value + 1}"), t)
      hopFilters.foreach(f => assert(t.contains(f), t))
    }
    ExplorationCypher.Frontier.foreach { (_, t) =>
      assert(t.endsWith(s"LIMIT ${ExplorationCypher.FrontierCap + 1}"), t)
      hopFilters.foreach(f => assert(t.contains(f), t))
    }
    val q = ExplorationCypher
      .neighbourQuery(r1, Run, "in", 2, 7, Vector("HAS_TOPIC", "AUTHORED"))
      .toOption
      .get
    val call = ExplorationCypher.lastHopCall(q, Vector(w2, w1), Vector(r1, w2, w1), None)
    assert(call.text.contains("(m)<-[e]-(n)") && call.text.endsWith("LIMIT 11"))
    val (lo, hi) = if (IdEncoding.compareUtf8(w1, w2) < 0) (w1, w2) else (w2, w1)
    val seenSorted = IdEncoding.sortedDistinct(Vector(r1, w1, w2)).map(s => s"\"$s\"")
    assertEquals(
      call.parametersJson,
      s"""{"after":"","edgeTypes":["AUTHORED","HAS_TOPIC"],"frontier":["$lo","$hi"],""" +
        s""""runId":"$Run","seen":${seenSorted.mkString("[", ",", "]")}}"""
    )
    assert(!call.text.contains(r1) && !call.text.contains(w1))
    assert(ExplorationCypher.frontierCall(q, Vector(r1), Vector(r1)).text.endsWith("LIMIT 1001"))
    // Every template runs on the fake (a registered handler, not UNSUPPORTED_QUERY).
    val g = graph()
    ExplorationCypher.All.foreach(t =>
      assert(
        g.query(
          t,
          ujson.Obj(
            "nodeId" -> r1,
            "runId" -> Run,
            "after" -> "",
            "edgeTypes" -> ujson.Arr("AUTHORED"),
            "frontier" -> ujson.Arr(r1),
            "seen" -> ujson.Arr(r1)
          )
        ).isRight,
        t
      )
    )
  }

  // -----------------------------------------------------------------------------------------------
  // S10-1R (review MIN-5): the neighbour work bound.
  // -----------------------------------------------------------------------------------------------

  /** A hub researcher `r1` with `n` works, each also authored by `r2`. */
  private def hubGraph(n: Int): FakeGraph = {
    val g = new FakeGraph(new FakeObjectStore)
    FakeCypher.register(g)
    g.seedVertex(FakeVertex(r1, "Researcher", Map("runId" -> Run)))
    g.seedVertex(FakeVertex(r2, "Researcher", Map("runId" -> Run)))
    (1 to n).foreach { k =>
      val w = workId(1000 + k)
      g.seedVertex(FakeVertex(w, "Work", Map("runId" -> Run)))
      g.seedEdge(FakeEdge(s"ha-$k", "AUTHORED", r1, w, Map("runId" -> Run)))
      g.seedEdge(FakeEdge(s"hb-$k", "AUTHORED", r2, w, Map("runId" -> Run)))
    }
    g
  }

  test("neighbour work bound: at most depth one-hop queries per page, never a path enumeration") {
    // A clique of 12 coauthors: a trail enumeration at depth 3 has 11 * 10 * 9 paths per start.
    val g = new FakeGraph(new FakeObjectStore)
    FakeCypher.register(g)
    val rs = (1 to 12).map(researcherId).toVector
    rs.foreach(r => g.seedVertex(FakeVertex(r, "Researcher", Map("runId" -> Run))))
    var n = 0
    for { a <- rs; b <- rs if IdEncoding.compareUtf8(a, b) < 0 } {
      n += 1
      g.seedEdge(FakeEdge(s"c-$n", "COAUTHORED_WITH", a, b, Map("runId" -> Run)))
    }
    val x = new GraphExploration(g)
    val before = g.injector.calls(FakeGraph.Ops.Query)
    val p = x.neighbours(rs(0), Run, "both", 3, 200, Vector("COAUTHORED_WITH"), None)
    assertEquals(ids(p), sorted(rs.drop(1).map(_ -> 1)))
    // Hop 1 reaches everyone; hop 2 finds nothing new, so hop 3 is never sent.
    assertEquals(g.injector.calls(FakeGraph.Ops.Query) - before, 2)
    val b2 = g.injector.calls(FakeGraph.Ops.Query)
    x.neighbours(r1, Run, "both", 3, 10, All, None)
    assert(g.injector.calls(FakeGraph.Ops.Query) - b2 <= 3)
  }

  test(
    "neighbour fan-out cap: a hop past 1000 nodes is QUERY_BOUND_EXCEEDED; depth 1 still pages"
  ) {
    val g = hubGraph(ExplorationCypher.FrontierCap + 1)
    val x = new GraphExploration(g)
    // Depth 1: the last hop is keyset-paged with LIMIT L + 1, whatever the hub's degree.
    val first = x.neighbours(r1, Run, "out", 1, 200, Vector("AUTHORED"), None).toOption.get
    assertEquals(first.nodes.size, 200)
    assert(first.nextCursor.isDefined)
    val second =
      x.neighbours(r1, Run, "out", 1, 200, Vector("AUTHORED"), first.nextCursor).toOption.get
    assert(IdEncoding.compareUtf8(second.nodes.head.nodeId, first.nodes.last.nodeId) > 0)
    // Depth 2: the first hop reaches 1001 nodes: refused after one query, typed, never retried.
    val before = g.injector.calls(FakeGraph.Ops.Query)
    assertEquals(
      x.neighbours(r1, Run, "both", 2, 10, Vector("AUTHORED"), None)
        .left
        .map(e => (e.errorClass, e.code)),
      Left((ErrorClass.QueryBound, "QUERY_BOUND_EXCEEDED"))
    )
    assertEquals(g.injector.calls(FakeGraph.Ops.Query) - before, 1)
    // At exactly the cap the expansion runs.
    val ok = new GraphExploration(hubGraph(ExplorationCypher.FrontierCap))
    val two = ok.neighbours(r1, Run, "both", 2, 10, Vector("AUTHORED"), None).toOption.get
    assertEquals(two.nodes.size, 10)
    val all = Iterator
      .iterate(ok.neighbours(r1, Run, "both", 2, 200, Vector("AUTHORED"), None))(p =>
        ok.neighbours(r1, Run, "both", 2, 200, Vector("AUTHORED"), p.toOption.get.nextCursor)
      )
      .take(10)
      .toVector
    val until = all.indexWhere(_.toOption.get.nextCursor.isEmpty)
    val walked = all.take(until + 1).flatMap(ids)
    assertEquals(walked.size, ExplorationCypher.FrontierCap + 1)
    assertEquals(walked.find(_._1 == r2), Some(r2 -> 2))
    assertEquals(walked, sorted(walked))
  }

  test("an intermediate node of another run is not crossed; hop rows are checked") {
    val g = graph()
    // r1 -> w9 (other run) -> t1: t1 must not be reached through w9.
    val w9 = workId(9)
    g.seedVertex(FakeVertex(w9, "Work", Map("runId" -> Other)))
    g.seedEdge(FakeEdge("x-1", "AUTHORED", r1, w9, Map("runId" -> Run)))
    g.seedEdge(FakeEdge("x-2", "HAS_TOPIC", w9, v1, Map("runId" -> Run)))
    val x = new GraphExploration(g)
    assert(!ids(page(x, r1, "out", 2, 200)).map(_._1).contains(v1))
    def row(id: String) = Map("nodeId" -> ujson.Str(id))
    val (a, b) = if (IdEncoding.compareUtf8(w1, w2) < 0) (w1, w2) else (w2, w1)
    assert(ExplorationCypher.decodeHop(Vector(row(a), row(b)), 2, Set(r1), None).isRight)
    Vector(
      ExplorationCypher.decodeHop(Vector(row(b), row(a)), 2, Set(r1), None),
      ExplorationCypher.decodeHop(Vector(row(a), row(b)), 1, Set(r1), None),
      ExplorationCypher.decodeHop(Vector(row(r1)), 2, Set(r1), None),
      ExplorationCypher.decodeHop(Vector(row(a)), 2, Set.empty, Some(b)),
      ExplorationCypher.decodeHop(Vector(row("x")), 2, Set.empty, None)
    ).foreach(r => assertEquals(r.left.map(_.code), Left("UNEXPECTED_RESULT")))
  }

  test("failure injection: store errors and query bounds come back typed, never thrown") {
    val g = graph()
    val x = new GraphExploration(g)
    g.injector.inject(FakeGraph.Ops.Query, InjectedFailure(SwitchTable.Denied))
    assertEquals(x.node(r1, Run).left.map(_.code), Left("ACCESS_DENIED"))
    g.injector.inject(
      FakeGraph.Ops.Query,
      InjectedFailure(FakeGraph.queryBound("QUERY_BOUND_EXCEEDED"))
    )
    assertEquals(
      page(x, r1, "both", 3, 200).left.map(e => (e.errorClass, e.code)),
      Left((ErrorClass.QueryBound, "QUERY_BOUND_EXCEEDED"))
    )
  }

  test("decoders reject rows that break the keyset order or the depth") {
    val q = ExplorationCypher.neighbourQuery(r1, Run, "both", 1, 10, All).toOption.get
    def row(id: String, h: Int) = Map("nodeId" -> ujson.Str(id), "hops" -> ujson.Num(h))
    val (a, b) = if (IdEncoding.compareUtf8(w1, w2) < 0) (w1, w2) else (w2, w1)
    assert(ExplorationCypher.decodeNeighbours(Vector(row(a, 1), row(b, 1)), q, None).isRight)
    Vector(
      ExplorationCypher.decodeNeighbours(Vector(row(b, 1), row(a, 1)), q, None),
      ExplorationCypher.decodeNeighbours(Vector(row(a, 2)), q, None),
      ExplorationCypher.decodeNeighbours(Vector(row(a, 1)), q, Some(b)),
      ExplorationCypher.decodeNeighbours(Vector(row(r1, 1)), q, None),
      ExplorationCypher.decodeNeighbours(Vector(row("x", 1)), q, None)
    ).foreach(r => assertEquals(r.left.map(_.code), Left("UNEXPECTED_RESULT")))
    assertEquals(
      ExplorationCypher.decodeNode(Vector(Map("nodeId" -> ujson.Str(w2))), w1).left.map(_.code),
      Left("UNEXPECTED_RESULT")
    )
  }
}

/** The Phase 10 storage wired offline through `testkit.RuntimeFixture` (section 18.7). */
class Phase10FixtureSuite extends FunSuite {
  import scholarchain.storage.testkit.RuntimeFixture
  import scholarchain.storage.repo.{ClaimNext, IdempotentOutcome, JobQueueCursor, JobSettings}
  import scholarchain.storage.fixtures.Phase10Fixtures

  private val (a, b) = (researcherId(1), researcherId(2))

  private val fx = RuntimeFixture
    .builder()
    .researcher(a, "Fixture Researcher 1")
    .researcher(b, "Fixture Researcher 2")
    .topic(topicId(1), "Graph Databases")
    .work(workId(1), "Topic work", 2022, Vector(a, b), topics = Vector(topicId(1)))
    .window("w2020-2025")
    .build()

  test("exploration on the fixture graph: node, then the work and coauthor of a researcher") {
    val x = fx.exploration
    assert(x.node(a, fx.graphRunId).toOption.exists(_.isInstanceOf[NodeLookup.Found]))
    val p = x.neighbours(a, fx.graphRunId, "both", 1, 10, Vector("AUTHORED"), None).toOption.get
    assertEquals(p.nodes.map(_.nodeId), Vector(workId(1)))
    val two = x.neighbours(a, fx.graphRunId, "both", 2, 10, Vector("AUTHORED"), None).toOption.get
    assertEquals(two.nodes.map(n => (n.nodeId, n.hops)).toSet, Set(workId(1) -> 1, b -> 2))
  }

  test("jobs, idempotency and traces share the fixture's QuerySession table") {
    val jobs = fx.jobs(JobSettings.Default.copy(buckets = 1))
    val j = Phase10Fixtures.queuedJob()
    assertEquals(jobs.create(j).map(_.value), Right(IdempotentOutcome.Created))
    val claimed = jobs.claimNext(JobQueueCursor(0, None), 10, "worker-a", Phase10Fixtures.T0)
    assert(claimed.toOption.exists(_.isInstanceOf[ClaimNext.Claimed]), claimed.toString)
    assertEquals(
      fx.traces.put(Phase10Fixtures.trace).map(_.value),
      Right(IdempotentOutcome.Created)
    )
    assert(fx.idempotency.put(Phase10Fixtures.syncInProgress(), Phase10Fixtures.T0).isRight)
  }
}
