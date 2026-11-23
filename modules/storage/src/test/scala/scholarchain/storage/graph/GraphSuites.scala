package scholarchain.storage.graph

import munit.FunSuite
import scholarchain.core.model.LoadFile
import scholarchain.storage.fixtures.NeptuneFixtures.*
import scholarchain.storage.fixtures.StorageFixtures.{Bucket, GraphRunId, retrier, utf8}
import scholarchain.storage.ports.*
import scholarchain.storage.testkit.{FakeCypher, FakeGraph, FakeObjectStore}
import scholarchain.storage.uri.S3Location

/** `NeptuneLoadPlan` (STORAGE.md section 3.1). */
class NeptuneLoadPlanSuite extends FunSuite {

  private val manifest = neptuneManifest(defaultFiles())

  test(
    "one request per file, vertices before edges, s3a:// rendered as s3:// (same bucket and key)"
  ) {
    val plan = NeptuneLoadPlan.build(manifest).toOption.get
    assertEquals(plan.vertices.map(_.fileSet.name), Vector("vertices-researcher", "vertices-work"))
    assertEquals(
      plan.edges.map(p => s"${p.fileSet.name}/${p.index}"),
      Vector("edges-authored/0", "edges-coauthored-with/1", "edges-coauthored-with/2")
    )
    assertEquals(plan.all.size, manifest.files.size)
    plan.all.foreach { p =>
      assertEquals(p.source, p.file.path.replaceFirst("^s3a://", "s3://"))
      assert(p.source.startsWith(s"s3://$Bucket/output/graph/graph/exports/"))
    }
  }

  test("expected element counts sum the manifest records per label") {
    assertEquals(
      NeptuneLoadPlan.build(manifest).toOption.get.expectedCounts,
      Map("Researcher" -> 2L, "Work" -> 1L, "AUTHORED" -> 2L, "COAUTHORED_WITH" -> 1L)
    )
  }

  test("UNKNOWN_FILE_SET and TARGET_MISMATCH refuse the plan") {
    val bad = manifest.copy(files =
      manifest.files :+ LoadFile(s"s3a://$Bucket/x/part-00000.csv", "0" * 64, 1L, 0L)
    )
    assertEquals(
      NeptuneLoadPlan.build(bad).left.toOption.get.map(_.code),
      Vector("UNKNOWN_FILE_SET")
    )
    val s3 = manifest.copy(target = scholarchain.core.model.LoadTarget.S3)
    assertEquals(NeptuneLoadPlan.build(s3).left.toOption.get.map(_.code), Vector("TARGET_MISMATCH"))
  }

  test("SOURCE_PREFIX_NOT_UNIQUE: another object starts with a file's full key") {
    val f = defaultFiles().head
    val objects = store(extra = Vector(s"${f.key}.bak" -> "x"))
    val plan = NeptuneLoadPlan.build(manifest).toOption.get
    val problems = NeptuneLoadPlan.checkPrefixes(objects, retrier, plan).toOption.get
    assertEquals(problems.map(p => (p.code, p.path)), Vector(("SOURCE_PREFIX_NOT_UNIQUE", f.path)))
    assertEquals(NeptuneLoadPlan.checkPrefixes(store(), retrier, plan), Right(Vector.empty))
  }

  test("NeptuneFileSets: paths to file sets; AuthorMention and RESOLVES_TO are not file sets") {
    assertEquals(NeptuneFileSets.of(defaultFiles().head.path), Some(NeptuneFileSets.Researcher))
    assertEquals(
      NeptuneFileSets.of(
        s"s3a://$Bucket/exports/type=neptune-csv/vertices-author-mention/part-00000.csv"
      ),
      None
    )
    assertEquals(
      NeptuneFileSets.of(
        s"s3a://$Bucket/exports/type=neptune-csv/edges-resolves-to/part-00000.csv"
      ),
      None
    )
    assertEquals(
      NeptuneFileSets.of(s"s3a://$Bucket/exports/type=neptune-csv/vertices-work/_SUCCESS"),
      None
    )
    assertEquals(NeptuneFileSets.All.size, 10)
    assertEquals(
      NeptuneFileSets.HasTopic.header,
      Vector(
        "~id",
        "~from",
        "~to",
        "~label",
        "score:Double",
        "policyVersion:String",
        "runId:String"
      )
    )
    assertEquals(
      NeptuneFileSets.Venue.header,
      Vector(
        "~id",
        "~label",
        "name:String(single)",
        "venueType:String(single)",
        "policyVersion:String(single)",
        "runId:String(single)"
      )
    )
  }
}

/** `LoaderStatus.classify`: one case per section 3.2 status (section 9 `LoaderStatusSuite`). */
class LoaderStatusSuite extends FunSuite {

  private def state(s: LoaderJobStatus, parsing: Long = 0L, insert: Long = 0L) =
    LoaderJobState("load-1", s, None, 1L, 0L, parsing, 0L, insert, Vector.empty)

  private val expected: Vector[(LoaderJobStatus, StatusClass)] = Vector(
    LoaderJobStatus.NotStarted -> StatusClass.Continue,
    LoaderJobStatus.InQueue -> StatusClass.Continue,
    LoaderJobStatus.InProgress -> StatusClass.Continue,
    LoaderJobStatus.Completed -> StatusClass.Succeeded,
    LoaderJobStatus.CommittedWithWriteConflicts -> StatusClass.Retryable,
    LoaderJobStatus.DataDeadlock -> StatusClass.Retryable,
    LoaderJobStatus.S3ReadError -> StatusClass.Retryable,
    LoaderJobStatus.Failed -> StatusClass.Failed("LOAD_FAILED"),
    LoaderJobStatus.FailedInvalidRequest -> StatusClass.Failed("LOAD_FAILED_INVALID_REQUEST"),
    LoaderJobStatus.S3AccessDenied -> StatusClass.Failed("LOAD_S3_ACCESS_DENIED_ERROR"),
    LoaderJobStatus.FeedModifiedOrDeleted ->
      StatusClass.Failed("LOAD_DATA_FAILED_DUE_TO_FEED_MODIFIED_OR_DELETED"),
    LoaderJobStatus.DependencyNotSatisfied -> StatusClass.Failed("DEPENDENCY_INVARIANT_VIOLATED"),
    LoaderJobStatus.CancelledByUser -> StatusClass.Failed("LOAD_CANCELLED_BY_USER"),
    LoaderJobStatus.CancelledDueToErrors -> StatusClass.Failed("LOAD_CANCELLED_DUE_TO_ERRORS"),
    LoaderJobStatus.UnexpectedError -> StatusClass.Failed("LOAD_UNEXPECTED_ERROR")
  )

  test("every documented status has a class") {
    assertEquals(expected.map(_._1), LoaderJobStatus.Known)
    expected.foreach((s, c) => assertEquals(LoaderStatus.classify(state(s)), c, s.wire))
  }

  test(
    "LOAD_COMPLETED with parsing or insert errors fails; an unknown status fails with its code"
  ) {
    assertEquals(
      LoaderStatus.classify(state(LoaderJobStatus.Completed, parsing = 1L)),
      StatusClass.Failed("LOAD_COMPLETED_WITH_ERRORS")
    )
    assertEquals(
      LoaderStatus.classify(state(LoaderJobStatus.Completed, insert = 2L)),
      StatusClass.Failed("LOAD_COMPLETED_WITH_ERRORS")
    )
    assertEquals(
      LoaderStatus.classify(state(LoaderJobStatus.fromWire("LOAD_SOMETHING_NEW"))),
      StatusClass.Failed("UNKNOWN_LOAD_STATUS")
    )
  }
}

/** `CypherQueries` and the `FakeCypher` evaluation (section 9 `CypherQueriesSuite`). */
class CypherQueriesSuite extends FunSuite {

  test(
    "every query text is a constant with a literal bound; no LIMIT $, no SKIP; every query filters runId"
  ) {
    CypherQueries.All.foreach { t =>
      assert(t.contains("$runId"), t)
      assert(!t.contains("SKIP"), t)
      assert(!"LIMIT\\s+\\$".r.findFirstIn(t).isDefined, t)
      assert(
        "LIMIT [0-9]+$".r.findFirstIn(t).isDefined || t.endsWith("RETURN count(n) AS c") || t
          .endsWith("RETURN count(e) AS c"),
        t
      )
    }
    assertEquals(CypherQueries.All.size, 10 + 4 + 1 + 3 + 2)
    assertEquals(
      CypherQueries.Q1.values.map(_.linesIterator.toVector.last).toVector.sorted,
      Vector("LIMIT 10", "LIMIT 100", "LIMIT 25", "LIMIT 50")
    )
    assert(CypherQueries.Q2.endsWith("LIMIT 2"))
    assert(
      CypherQueries
        .Q3(HopBound.H2)
        .startsWith("MATCH p = (a:Researcher)-[es:COAUTHORED_WITH*1..2]-(b:Researcher)")
    )
    assert(
      CypherQueries
        .Q3(HopBound.H3)
        .contains("ORDER BY hops ASC, researcherIds ASC, edgeIds ASC\nLIMIT 1")
    )
    assert(CypherQueries.Q5.endsWith("ORDER BY workId\nLIMIT 20"))
  }

  test("parameters are one canonical JSON line with literal expected bytes") {
    val c = CypherQueries.pairEdge(ResearcherA, ResearcherB, Window, GraphRunId).toOption.get
    assertEquals(
      c.parametersJson,
      s"""{"researcherA":"$ResearcherA","researcherB":"$ResearcherB","runId":"$GraphRunId","windowLabel":"w2020-2025"}"""
    )
    val w =
      CypherQueries.supportingWorks(ResearcherA, ResearcherB, Vector(Work), GraphRunId).toOption.get
    assertEquals(
      w.parametersJson,
      s"""{"researcherA":"$ResearcherA","researcherB":"$ResearcherB","runId":"$GraphRunId","workIds":["$Work"]}"""
    )
    assertEquals(
      CypherQueries.count("Work", GraphRunId).toOption.get.parametersJson,
      s"""{"runId":"$GraphRunId"}"""
    )
  }

  test(
    "inputs are validated: researcher IDs, window labels, run IDs, work lists, limits, hops, labels"
  ) {
    def code[A](e: Either[StoreError, A]) = e.left.toOption.map(_.code)
    assertEquals(
      code(CypherQueries.neighbours(Work, Window, GraphRunId, ResultLimit.L10)),
      Some("INVALID_RESEARCHER_ID")
    )
    assertEquals(
      code(CypherQueries.pairEdge(ResearcherA, ResearcherB, "all", GraphRunId)),
      Some("INVALID_WINDOW_LABEL")
    )
    assertEquals(code(CypherQueries.researcherVertex(ResearcherA, "run-x")), Some("INVALID_RUN_ID"))
    assertEquals(
      code(CypherQueries.supportingWorks(ResearcherA, ResearcherB, Vector.empty, GraphRunId)),
      Some("INVALID_WORK_IDS")
    )
    assertEquals(
      code(
        CypherQueries.supportingWorks(ResearcherA, ResearcherB, Vector.fill(21)(Work), GraphRunId)
      ),
      Some("INVALID_WORK_IDS")
    )
    assertEquals(
      code(CypherQueries.supportingWorks(ResearcherA, ResearcherB, Vector("x"), GraphRunId)),
      Some("INVALID_WORK_IDS")
    )
    assertEquals(code(CypherQueries.count("AuthorMention", GraphRunId)), Some("UNKNOWN_LABEL"))
    assertEquals(ResultLimit.forRequest(11), Right(ResultLimit.L25))
    assertEquals(ResultLimit.forRequest(100), Right(ResultLimit.L100))
    assertEquals(code(ResultLimit.forRequest(101)), Some("INVALID_LIMIT"))
    assertEquals(code(HopBound.of(4)), Some("INVALID_HOPS"))
  }

  test(
    "decoders: count, Q2 duplicate is DUPLICATE_PAIR_EDGE, Q3 list consistency, unexpected types"
  ) {
    assertEquals(CypherQueries.decodeCount(Vector(Map("c" -> ujson.Num(3)))), Right(3L))
    assertEquals(
      CypherQueries.decodeCount(Vector.empty).left.toOption.map(_.code),
      Some("UNEXPECTED_RESULT")
    )
    val row = Map[String, ujson.Value](
      "edgeId" -> ujson.Str(Coauthored),
      "coauthorEdgeId" -> ujson.Str("ce1:x"),
      "jointPublicationCount" -> ujson.Num(1),
      "firstYear" -> ujson.Num(2021),
      "lastYear" -> ujson.Str("2021"),
      "supportingWorkIds" -> ujson.Str(Work),
      "supportingWorksRef" -> ujson.Null
    )
    assertEquals(
      CypherQueries
        .decodePairEdge(Vector(row))
        .map(_.map(r => (r.supportingWorkIds, r.supportingWorksRef, r.lastYear))),
      Right(Some((Vector(Work), None, 2021L)))
    )
    assertEquals(
      CypherQueries.decodePairEdge(Vector(row, row)).left.toOption.map(_.code),
      Some("DUPLICATE_PAIR_EDGE")
    )
    val bad = Map[String, ujson.Value](
      "researcherIds" -> ujson.Arr("a"),
      "edgeIds" -> ujson.Arr("e"),
      "hops" -> ujson.Num(1)
    )
    assertEquals(
      CypherQueries.decodePath(Vector(bad)).left.toOption.map(_.code),
      Some("UNEXPECTED_RESULT")
    )
    assertEquals(
      CypherQueries.decodeWorks(Vector(Map("workId" -> ujson.Num(1)))).left.toOption.map(_.code),
      Some("UNEXPECTED_RESULT")
    )
  }

  /** A loaded fake graph of `rows` researchers r0..rn and edges (from, to, id, joint). */
  private def graph(edges: Vector[(String, String, String, String)]): FakeGraph = {
    val objects = new FakeObjectStore
    val g = new FakeGraph(objects)
    FakeCypher.register(g)
    val ids = edges.flatMap(e => Vector(e._1, e._2)).distinct.sorted
    val v = csv(
      scholarchain.core.model.NeptuneCsv.ResearcherVertexHeader,
      ids.map(id => Vector(id, "Researcher", s"name $id", "CLUSTERED", "1", "", "p", GraphRunId))
    )
    val e = csv(
      scholarchain.core.model.NeptuneCsv.CoauthoredWithEdgeHeader,
      edges.map((a, b, id, j) =>
        Vector(
          id,
          a,
          b,
          "COAUTHORED_WITH",
          Window,
          j,
          "2021",
          "2021",
          "",
          "",
          "0",
          "0",
          "ce1:x",
          "p",
          GraphRunId
        )
      )
    )
    objects.seed(S3Location(Bucket, "g/v.csv"), utf8(v), Map.empty)
    objects.seed(S3Location(Bucket, "g/e.csv"), utf8(e), Map.empty)
    g.startLoad(
      LoaderRequest.forFile(
        s"s3://$Bucket/g/",
        "arn:aws:iam::000000000000:role/x",
        "us-east-2",
        "LOW"
      )
    )
    g
  }

  private def rid(n: Int) = s"sr1:${n.toString * 64}"

  test(
    "FakeCypher Q3 returns the byte-wise smaller of two equal-length paths and honours the hop bound"
  ) {
    // a=1 to d=4 via b=2 or c=3 (both two hops); edge IDs chosen so the node list decides.
    val g = graph(
      Vector(
        (rid(1), rid(3), ge("e13"), "1"),
        (rid(3), rid(4), ge("e34"), "1"),
        (rid(1), rid(2), ge("e12"), "1"),
        (rid(2), rid(4), ge("e24"), "1")
      )
    )
    val call = CypherQueries.path(rid(1), rid(4), Window, GraphRunId, HopBound.H3).toOption.get
    val path = CypherQueries.run(g, call).flatMap(CypherQueries.decodePath).toOption.flatten.get
    assertEquals(path.researcherIds, Vector(rid(1), rid(2), rid(4)))
    assertEquals(path.edgeIds, Vector(ge("e12"), ge("e24")))
    val h1 = CypherQueries.path(rid(1), rid(4), Window, GraphRunId, HopBound.H1).toOption.get
    assertEquals(CypherQueries.run(g, h1).flatMap(CypherQueries.decodePath), Right(None))
  }

  test(
    "FakeCypher Q1 orders by joint count descending, then coauthor ID; the result is cut to the request"
  ) {
    val g = graph(
      Vector(
        (rid(1), rid(2), ge("a"), "1"),
        (rid(1), rid(3), ge("b"), "5"),
        (rid(1), rid(4), ge("c"), "1")
      )
    )
    val call = CypherQueries.neighbours(rid(1), Window, GraphRunId, ResultLimit.L10).toOption.get
    val rows = CypherQueries.run(g, call).flatMap(CypherQueries.decodeNeighbours(_, 2)).toOption.get
    assertEquals(
      rows.map(r => (r.coauthorId, r.jointPublicationCount)),
      Vector((rid(3), 5L), (rid(2), 1L))
    )
  }
}
