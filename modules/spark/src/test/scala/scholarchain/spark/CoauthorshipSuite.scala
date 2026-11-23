package scholarchain.spark

import java.nio.file.{Files as JFiles, Path}

import scala.jdk.CollectionConverters.*

import org.apache.spark.sql.functions.{col, lit, when}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}

import scholarchain.core.ids.{IdEncoding, IdentityAnchor, Pairs, StableIds}
import scholarchain.core.model.*

/**
 * Work order S2, jobs 2 and 3 (README :1343): hand-checkable fixtures with the expected values
 * written out. Inputs are hand-built reader rows (no curated tree); the end-to-end run over the
 * synthetic tree is in [[GraphRunSuite]].
 */
class CoauthorshipSuite extends munit.FunSuite {

  import GraphFixtures.{ErRun, GraphRunId, HadoopRun, deleteRecursively}

  // Full jobs 2 and 3 run in every test: MUnit's default 30 s per test is too close.
  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(5, "min")

  private var tmp: Path = scala.compiletime.uninitialized
  private var spark: SparkSession = scala.compiletime.uninitialized

  private val ctx: RunContext =
    RunContext
      .of(GraphRunId, ErRun, HadoopRun)
      .fold(m => throw new IllegalStateException(m), identity)

  override def beforeAll(): Unit = {
    tmp = JFiles.createTempDirectory("scholarchain-spark-s2-")
    spark = SparkSessions.local("local[2]", "scholarchain-s2", 4, tmp.resolve("cp").toString)
    spark.sparkContext.setLogLevel("WARN")
  }

  override def afterAll(): Unit = {
    if (spark != null) spark.stop()
    if (tmp != null) deleteRecursively(tmp)
  }

  private def r[A](e: Either[String, A]): A =
    e.fold(m => throw new IllegalStateException(m), identity)

  private def rows(df: DataFrame): Vector[Row] = df.collectAsList().asScala.toVector

  private val Snap = Row("DBLP", "rolling-2026-11-16")

  // Researchers by name; IDs are sr1: IDs of a dummy anchor mention per name.
  private val Names =
    Vector("A", "B", "C", "D", "E", "F", "P", "Q", "R", "S", "T", "U", "V", "X", "X2", "Y")
  private val ids: Map[String, String] = Names
    .map(n =>
      n -> r(
        StableIds.scholarChainResearcher(
          IdentityAnchor.Mention(r(StableIds.authorMention(SourceType.Dblp, s"person/$n", 1)))
        )
      )
    )
    .toMap
  private val nameOf: Map[String, String] = ids.map(_.swap)

  /** One source record: its authors by position ("-" = an unresolved position, no authorship). */
  final case class Rec(src: SourceType, key: String, authors: Vector[Option[String]])
  final case class Wk(id: String, year: Option[Int], recs: Vector[Rec])

  private def wk(n: String, year: Option[Int], recs: Rec*): Wk =
    Wk(s"w1:doi:10.1000/$n", year, recs.toVector)
  private def rec(src: SourceType, key: String, authors: Seq[String]): Rec =
    Rec(src, key, authors.toVector.map(a => Option.when(a != "-")(a)))
  private def dblp(key: String, authors: String*): Rec = rec(SourceType.Dblp, key, authors)
  private def oa(key: String, authors: String*): Rec = rec(SourceType.OpenAlex, key, authors)

  private def sw(rc: Rec): String = r(StableIds.sourceWork(rc.src, rc.key))
  private def mention(rc: Rec, pos: Int): String = r(StableIds.authorMention(rc.src, rc.key, pos))

  private def frame(schema: org.apache.spark.sql.types.StructType, rs: Seq[Row]): DataFrame =
    spark.createDataFrame(rs.asJava, schema)

  /** Reader-shaped input rows for the works (pairs, authorships, mention authorships, works). */
  private def inputs(ws: Seq[Wk]): (CoauthorshipInputs, DataFrame) = {
    val pairs = Vector.newBuilder[Row]
    val aus = Vector.newBuilder[Row]
    val mas = Vector.newBuilder[Row]
    val works = Vector.newBuilder[Row]
    ws.foreach { w =>
      val yr: Integer = w.year.map(Int.box).orNull
      w.recs.foreach { rc =>
        val n = rc.authors.size
        val ms = (1 to n).map(p => mention(rc, p))
        for (i <- 0 until n; j <- i + 1 until n) {
          val (a, b) = r(Pairs.canonical(ms(i), ms(j)))
          pairs += Row(
            r(StableIds.mentionPair(a, b)),
            a,
            b,
            ms.indexOf(a) + 1,
            ms.indexOf(b) + 1,
            n,
            sw(rc),
            w.id,
            yr
          )
        }
        rc.authors.zipWithIndex.foreach { (who, i) =>
          mas += Row(ms(i), sw(rc), rc.src.wire, w.id, i + 1, n, yr)
          who.foreach { name =>
            aus += Row(
              r(StableIds.authorship(w.id, ms(i), ids(name))),
              w.id,
              ms(i),
              ids(name),
              i + 1,
              null,
              1.0,
              Vector(Snap)
            )
          }
        }
      }
      works += Row(
        w.id,
        yr,
        w.recs.map(_.authors.size).max,
        IdEncoding.sortedDistinct(w.recs.map(sw)),
        Vector(Snap)
      )
    }
    val status = Names.map(n => Row(ids(n), "CLUSTERED"))
    (
      CoauthorshipInputs(
        pairs = frame(Readers.MentionPairCandidates.schema, pairs.result()),
        authorships = frame(Readers.Authorships.schema, aus.result()),
        mentionAuthorships = frame(Readers.MentionAuthorships.schema, mas.result()),
        works = frame(CoauthorshipJob.WorkSchema, works.result())
      ),
      spark.createDataFrame(
        status.asJava,
        org.apache.spark.sql.types.StructType(
          Array(
            org.apache.spark.sql.types
              .StructField("researcherId", org.apache.spark.sql.types.DataTypes.StringType, false),
            org.apache.spark.sql.types
              .StructField("identityStatus", org.apache.spark.sql.types.DataTypes.StringType, false)
          )
        )
      )
    )
  }

  private def win(s: Int, e: Int): TimeWindow = r(TimeWindow.of(s, e))
  private val W1620 = win(2016, 2020)

  private def supportingRef(label: String) =
    s"file:///graph/edges/type=coauthor-candidates/window=$label/run=x/"
  private def maxTeamRef(label: String) =
    s"file:///graph/run=x/intermediate/max-team-works/window=$label/"

  private def stage(
      ws: Seq[Wk],
      windows: Vector[TimeWindow],
      refs: String => String = supportingRef,
      edit: CoauthorshipInputs => CoauthorshipInputs = identity,
      editStatus: DataFrame => DataFrame = identity
  ): CollaborationOutput = {
    val (in, status) = inputs(ws)
    CollaborationStage.run(
      spark,
      ctx,
      edit(in),
      editStatus(status),
      windows,
      windows.map(w => w.label -> refs(w.label)).toMap,
      windows.map(w => w.label -> maxTeamRef(w.label)).toMap
    )
  }

  private def table(out: CollaborationOutput, tpe: String, window: String): Vector[Row] =
    rows(
      out.tables
        .find(t => t.tpe == tpe && t.window == window)
        .getOrElse(fail(s"no $tpe $window"))
        .rows
    )

  private def props(row: Row): Map[String, String] =
    row.getAs[scala.collection.Map[String, String]]("properties").toMap

  private def pairName(a: String, b: String): String =
    Seq(nameOf(a), nameOf(b)).sorted.mkString("-")

  /** COAUTHORED_WITH edges of a window by pair name ("A-B"), with their properties. */
  private def edges(out: CollaborationOutput, window: String): Map[String, Map[String, String]] =
    table(out, "coauthored-with", window)
      .map(e => pairName(e.getAs[String]("fromId"), e.getAs[String]("toId")) -> props(e))
      .toMap

  private def weights(out: CollaborationOutput, window: String): Map[String, String] =
    edges(out, window).map((k, p) => k -> p("jointPublicationCount"))

  private def metrics(out: CollaborationOutput, window: String): Map[String, Row] =
    rows(out.partial.find(_._1 == window).getOrElse(fail(s"no metrics $window"))._2)
      .map(m => nameOf(m.getAs[String]("researcherId")) -> m)
      .toMap

  private def violations(out: CollaborationOutput, code: String): Vector[Row] =
    out.tables
      .filter(_.family == "integrity-violations")
      .flatMap(t => rows(t.rows))
      .filter(_.getAs[String]("code") == code)

  private def strs(row: Row, name: String): Vector[String] =
    row.getAs[scala.collection.Seq[String]](name).toVector

  /** The measures of a partial metrics row, in a fixed order, for literal comparison. */
  private def measures(m: Row): Vector[Any] = Vector(
    m.getAs[Long]("publicationCount"),
    m.getAs[Long]("distinctCoauthorCount"),
    m.getAs[Long]("totalCoauthorOccurrences"),
    m.getAs[Double]("averageCoauthorsPerPaper"),
    m.getAs[Long]("maximumCoauthorsOnOnePaper"),
    strs(m, "maxTeamWorkIds"),
    m.getAs[Double]("weightedDegree"),
    m.getAs[Long]("excludedUndatedWorkCount"),
    m.getAs[Long]("ambiguousCoauthorLinks")
  )

  private val K = "w1:doi:10.1000/"

  // The known graph of the work order: k1 2016 (A, B, C); k2 2017 (A, B); k3 2021 (A, D, E and an
  // unresolved fourth position, so authorCount 4); k4 undated (B, C).
  private val Known = Seq(
    wk("k1", Some(2016), dblp("conf/t/k1", "A", "B", "C")),
    wk("k2", Some(2017), dblp("conf/t/k2", "A", "B")),
    wk("k3", Some(2021), dblp("conf/t/k3", "A", "D", "E", "-")),
    wk("k4", None, dblp("conf/t/k4", "B", "C"))
  )
  private val KnownWindows: Vector[TimeWindow] =
    CollaborationStage.windowsOf(r(TimeWindow.defaults(2016, 2021)), queryWindow = true)

  test("known graph: windows, edge weights, undated exclusion and counters") {
    assertEquals(
      KnownWindows.map(_.label),
      Vector("w2016-2020", "w2021-2021", "w2016-2021", "w2015-2021")
    )
    val out = stage(Known, KnownWindows)
    assertEquals(weights(out, "w2016-2020"), Map("A-B" -> "2", "A-C" -> "1", "B-C" -> "1"))
    assertEquals(weights(out, "w2021-2021"), Map("A-D" -> "1", "A-E" -> "1", "D-E" -> "1"))
    val all =
      Map("A-B" -> "2", "A-C" -> "1", "B-C" -> "1", "A-D" -> "1", "A-E" -> "1", "D-E" -> "1")
    assertEquals(weights(out, "w2016-2021"), all)
    assertEquals(weights(out, "w2015-2021"), all)
    val ab = edges(out, "w2016-2020")("A-B")
    assertEquals(
      ab,
      Map(
        "jointPublicationCount" -> "2",
        "firstCollaborationYear" -> "2016",
        "lastCollaborationYear" -> "2017",
        "supportingWorkIds" -> s"${K}k1 ${K}k2",
        "windowLabel" -> "w2016-2020",
        "ambiguousWorkCount" -> "0",
        "excludedUndatedWorkCount" -> "0"
      )
    )
    // The undated work k4 is excluded from B-C and counted.
    assertEquals(edges(out, "w2016-2020")("B-C")("excludedUndatedWorkCount"), "1")
    assertEquals(edges(out, "w2016-2020")("B-C")("supportingWorkIds"), s"${K}k1")
    // The CoauthorEdge of A-B: ce1: ID from core, the evidence of the graph edge.
    val ce = table(out, "coauthor-edge", "w2016-2020")
      .find(e => pairName(e.getAs[String]("researcherA"), e.getAs[String]("researcherB")) == "A-B")
      .get
    val (a, b) = r(Pairs.canonical(ids("A"), ids("B")))
    assertEquals(
      ce.getAs[String]("edgeId"),
      r(StableIds.coauthorEdge(a, b, 2016, 2020, "spark-graph-v1"))
    )
    assertEquals(ce.getAs[Long]("jointPublicationCount"), 2L)
    assertEquals(ce.getAs[Boolean]("workIdsComplete"), true)
    val ge = table(out, "coauthored-with", "w2016-2020")
      .find(e => e.getAs[String]("fromId") == a && e.getAs[String]("toId") == b)
      .get
    assertEquals(strs(ge, "sourceEvidenceIds"), Vector(ce.getAs[String]("edgeId")))
    // Counters: k3 has 6 mention pairs, 3 of them with the unresolved position.
    assertEquals(out.counters("pairs.mapped"), 8L)
    assertEquals(out.counters("pairs.unmapped"), 3L)
    assertEquals(out.counters("pairs.selfPairs"), 0L)
    assertEquals(out.counters("pairs.workMismatch"), 0L)
    assertEquals(out.counters("coauthorship.violations.PAIR_MENTION_UNMAPPED"), 3L)
    assertEquals(out.counters("coauthorship.violations.UNDATED_WORK_EXCLUDED"), 1L)
    assertEquals(out.counters("coauthorship.w2016-2020.edges"), 3L)
    assertEquals(out.counters("coauthorship.w2016-2020.candidates"), 3L)
    assertEquals(out.counters("coauthorship.w2016-2020.undatedOnlyCandidates"), 0L)
    // In w2021-2021 the pair B-C has only its undated work: a candidate, no edge (§4.4 rule 4).
    assertEquals(out.counters("coauthorship.w2021-2021.candidates"), 4L)
    assertEquals(out.counters("coauthorship.w2021-2021.undatedOnlyCandidates"), 1L)
    assertEquals(out.counters("coauthorship.w2021-2021.edges"), 3L)
    assertEquals(out.counters("coauthorship.violations.rejectedByValidator"), 0L)
    assertEquals(out.counters("coauthorship.violations.OUTPUT_RECORD_INVALID"), 0L)
    val undated = violations(out, "UNDATED_WORK_EXCLUDED")
    assertEquals(
      undated.map(v => strs(v, "entityIds")),
      Vector(Vector(sw(Known(3).recs.head), s"${K}k4").sorted)
    )
  }

  test("known graph: P, C, T, A, M with its works, and W, written out") {
    val out = stage(Known, KnownWindows)
    // A in w2016-2020: works k1 (team 3), k2 (team 2): P 2, C 2 (B, C), T 2+1 = 3, A 1.5, M 2
    // (k1), W 2+1 = 3; no undated work; no ambiguous link.
    val m20 = metrics(out, "w2016-2020")
    assertEquals(
      measures(m20("A")),
      Vector[Any](2L, 2L, 3L, 1.5, 2L, Vector(s"${K}k1"), 3.0, 0L, 0L)
    )
    // B in w2016-2020: k1, k2; partners A (2 works), C (1): W 3; its undated work k4 is counted.
    assertEquals(
      measures(m20("B")),
      Vector[Any](2L, 2L, 3L, 1.5, 2L, Vector(s"${K}k1"), 3.0, 1L, 0L)
    )
    // A in the headline window: k1, k2, k3 (team 4): P 3, C 4, T 2+1+3 = 6, A 2.0, M 3 (k3), W 5.
    val mh = metrics(out, "w2016-2021")
    assertEquals(
      measures(mh("A")),
      Vector[Any](3L, 4L, 6L, 2.0, 3L, Vector(s"${K}k3"), 5.0, 0L, 0L)
    )
    // D in w2021-2021: k3 only: P 1, C 2 (A, E), T 3, A 3.0, M 3, W 2.
    assertEquals(
      measures(metrics(out, "w2021-2021")("D")),
      Vector[Any](1L, 2L, 3L, 3.0, 3L, Vector(s"${K}k3"), 2.0, 0L, 0L)
    )
    // F holds no authorship: no metrics. C is not in w2021-2021.
    assertEquals(metrics(out, "w2016-2021").keySet, Set("A", "B", "C", "D", "E"))
    assertEquals(metrics(out, "w2021-2021").keySet, Set("A", "D", "E"))
    val a = m20("A")
    assertEquals(a.getAs[String]("identityStatus"), "CLUSTERED")
    assertEquals(a.getAs[Boolean]("maxTeamWorkIdsComplete"), true)
    assertEquals(a.getAs[String]("maxTeamWorksRef"), null)
    assertEquals(a.getAs[String]("windowLabel"), "w2016-2020")
    assertEquals(a.getAs[Row]("provenance").getAs[Int]("schemaVersion"), 2)
    assertEquals(out.counters("metrics.w2016-2020.researchers"), 3L)
    assertEquals(out.counters("metrics.w2016-2021.researchers"), 5L)
    assertEquals(out.counters("metrics.w2016-2020.invalid"), 0L)
    assertEquals(out.counters("metrics.w2016-2021.positionalBoundBreaches"), 0L)
  }

  test("duplicate pairs across sources: one work in DBLP and OpenAlex gives weight 1, not 2") {
    val ws = Seq(wk("d1", Some(2018), dblp("conf/t/d1", "A", "B"), oa("W50001", "A", "B")))
    val out = stage(ws, Vector(W1620))
    assertEquals(weights(out, "w2016-2020"), Map("A-B" -> "1"))
    val cand = table(out, "coauthor-candidates", "w2016-2020")
    assertEquals(cand.size, 1)
    assertEquals(strs(cand.head, "workIds"), Vector(s"${K}d1"))
    // Provenance: both mention pairs (one per source record) and the four authorships.
    val pairIds = ws.head.recs.map(rc => r(StableIds.mentionPair(mention(rc, 1), mention(rc, 2))))
    val sources = strs(cand.head.getAs[Row]("provenance"), "sourceRecordIds")
    assert(pairIds.forall(sources.contains), sources.toString)
    assertEquals(sources.size, 6)
    assertEquals(
      measures(metrics(out, "w2016-2020")("A")),
      Vector[Any](1L, 1L, 1L, 1.0, 1L, Vector(s"${K}d1"), 1.0, 0L, 0L)
    )
    assertEquals(out.counters("pairs.mapped"), 2L)
  }

  test("self-pair from identity resolution is dropped and counted; a work mismatch is counted") {
    val ws = Seq(
      wk("s1", Some(2018), dblp("conf/t/s1", "A", "A", "B")),
      wk("mm", Some(2018), dblp("conf/t/mm", "C", "D"))
    )
    val dMention = mention(ws(1).recs.head, 2)
    val out = stage(
      ws,
      Vector(W1620),
      edit = in =>
        in.copy(authorships =
          in.authorships.withColumn(
            "workId",
            when(col("mentionId") === dMention, lit(s"${K}other")).otherwise(col("workId"))
          )
        )
    )
    assertEquals(out.counters("pairs.selfPairs"), 1L)
    assertEquals(out.counters("pairs.mapped"), 2L)
    assertEquals(out.counters("pairs.workMismatch"), 1L)
    assertEquals(out.counters("coauthorship.violations.PAIR_WORK_MISMATCH"), 1L)
    assertEquals(weights(out, "w2016-2020"), Map("A-B" -> "1"))
    val mm = violations(out, "PAIR_WORK_MISMATCH")
    assertEquals(mm.size, 1)
    assertEquals(
      strs(mm.head, "entityIds"),
      IdEncoding.sortedDistinct(
        Seq(
          r(StableIds.mentionPair(mention(ws(1).recs.head, 1), dMention)),
          s"${K}mm",
          s"${K}other"
        )
      )
    )
  }

  test("duplicated slot: X split into X and X2; edges Y-X and Y-X2, no X-X2, one violation") {
    val ws = Seq(wk("ds", Some(2019), dblp("conf/t/ds", "Y", "X"), oa("W50002", "Y", "X2")))
    val out = stage(ws, Vector(W1620))
    assertEquals(weights(out, "w2016-2020"), Map("X-Y" -> "1", "X2-Y" -> "1"))
    // No researcher pair sharing a slot becomes an edge only through that slot.
    assert(!edges(out, "w2016-2020").contains("X-X2"))
    assertEquals(edges(out, "w2016-2020")("X-Y")("ambiguousWorkCount"), "1")
    assertEquals(edges(out, "w2016-2020")("X2-Y")("ambiguousWorkCount"), "1")
    val m = metrics(out, "w2016-2020")
    // Y: P 1, C 2, T = authorCount - 1 = 1, W 2, ambiguousCoauthorLinks 1; X and X2: 0.
    assertEquals(measures(m("Y")), Vector[Any](1L, 2L, 1L, 1.0, 1L, Vector(s"${K}ds"), 2.0, 0L, 1L))
    assertEquals(m("X").getAs[Long]("ambiguousCoauthorLinks"), 0L)
    assertEquals(m("X2").getAs[Long]("ambiguousCoauthorLinks"), 0L)
    val vs = violations(out, "DUPLICATE_SLOT_SPLIT_IDENTITY")
    assertEquals(vs.size, 1)
    val mx = mention(ws.head.recs(0), 2)
    val mx2 = mention(ws.head.recs(1), 2)
    val rs = IdEncoding.sortedDistinct(Seq(ids("X"), ids("X2")))
    val ms = IdEncoding.sortedDistinct(Seq(mx, mx2))
    assertEquals(strs(vs.head, "entityIds"), IdEncoding.sortedDistinct(rs ++ ms))
    val recs = ws.head.recs.map(sw).sorted.map(s => s"$s authorCount 2").mkString(", ")
    assertEquals(
      vs.head.getAs[String]("detail"),
      s"slot (work ${K}ds, position 2) is held by 2 researchers (${rs.mkString(", ")}) through " +
        s"mentions ${ms.mkString(", ")}; source records: $recs"
    )
    assertEquals(vs.head.getAs[String]("windowLabel"), "all")
    assertEquals(out.counters("slots.duplicated"), 1L)
    assertEquals(out.counters("coauthorship.violations.DUPLICATE_SLOT_SPLIT_IDENTITY"), 1L)
    assertEquals(out.counters("coauthorship.w2016-2020.ambiguousEdges"), 2L)
    assertEquals(out.counters("metrics.w2016-2020.ambiguousCoauthorLinks"), 1L)
    assertEquals(out.counters("metrics.w2016-2020.researchersWithAmbiguousLinks"), 1L)
    assertEquals(out.counters("metrics.w2016-2020.positionalBoundBreaches"), 0L)
  }

  test("windows: boundary years 2015, 2016, 2020, 2021; a work outside every comparison window") {
    val ws = Seq(
      wk("b15", Some(2015), dblp("conf/t/b15", "P", "Q")),
      wk("b16", Some(2016), dblp("conf/t/b16", "P", "R")),
      wk("b20", Some(2020), dblp("conf/t/b20", "P", "S")),
      wk("b21", Some(2021), dblp("conf/t/b21", "P", "T")),
      wk("b90", Some(1990), dblp("conf/t/b90", "Q", "R")),
      wk("bu", None, dblp("conf/t/bu", "U", "V"))
    )
    val headline = win(1985, 2026)
    val out = stage(ws, Vector(win(2000, 2015), W1620, win(2021, 2026), headline))
    assertEquals(weights(out, "w2000-2015"), Map("P-Q" -> "1"))
    assertEquals(weights(out, "w2016-2020"), Map("P-R" -> "1", "P-S" -> "1"))
    assertEquals(weights(out, "w2021-2026"), Map("P-T" -> "1"))
    // 1990 lies in no comparison window: Q-R appears only in the headline window.
    assertEquals(
      weights(out, "w1985-2026"),
      Map("P-Q" -> "1", "P-R" -> "1", "P-S" -> "1", "P-T" -> "1", "Q-R" -> "1")
    )
    // The undated-only pair U-V: a candidate in every window, never an edge.
    Seq("w2000-2015", "w2016-2020", "w2021-2026", "w1985-2026").foreach(l =>
      assertEquals(out.counters(s"coauthorship.$l.undatedOnlyCandidates"), 1L, l)
    )
    assertEquals(metrics(out, "w2016-2020").keySet, Set("P", "R", "S"))
    assertEquals(metrics(out, "w1985-2026")("Q").getAs[Long]("publicationCount"), 2L)
  }

  private val Many =
    (1 to 21).map(i => wk(f"t$i%02d", Some(2018), dblp(f"conf/t/t$i%02d", "A", "B")))

  test("truncation: more than 20 works gives workIdsComplete false and a valid pointer") {
    val out = stage(Many, Vector(W1620))
    val ce = table(out, "coauthor-edge", "w2016-2020")
    assertEquals(ce.size, 1)
    assertEquals(ce.head.getAs[Long]("jointPublicationCount"), 21L)
    assertEquals(ce.head.getAs[Boolean]("workIdsComplete"), false)
    assertEquals(
      strs(ce.head, "representativeWorkIds"),
      (1 to 20).map(i => f"${K}t$i%02d").toVector
    )
    assertEquals(ce.head.getAs[String]("supportingWorksRef"), supportingRef("w2016-2020"))
    val e = edges(out, "w2016-2020")("A-B")
    assertEquals(e("supportingWorksRef"), supportingRef("w2016-2020"))
    assertEquals(e("supportingWorkIds").split(" ").length, 20)
    // The pointer's table holds the full list.
    assertEquals(strs(table(out, "coauthor-candidates", "w2016-2020").head, "workIds").size, 21)
    assertEquals(out.counters("coauthorship.w2016-2020.truncatedEdges"), 1L)
    // M_A: 21 works attain M = 1; 20 listed, the full list in the max-team-works table.
    val a = metrics(out, "w2016-2020")("A")
    assertEquals(strs(a, "maxTeamWorkIds").size, 20)
    assertEquals(a.getAs[Boolean]("maxTeamWorkIdsComplete"), false)
    assertEquals(a.getAs[String]("maxTeamWorksRef"), maxTeamRef("w2016-2020"))
    assertEquals(out.counters("metrics.w2016-2020.maxTeamTruncated"), 2L)
    val full = rows(out.maxTeamWorks.find(_._1 == "w2016-2020").get._2)
    assertEquals(full.count(_.getAs[String]("researcherId") == ids("A")), 21)
    assertEquals(full.size, 42)
  }

  test("an edge that cannot be built (invalid pointer) is OUTPUT_RECORD_INVALID, not written") {
    val out = stage(Many, Vector(W1620), refs = _ => "not a uri")
    assertEquals(table(out, "coauthored-with", "w2016-2020"), Vector.empty)
    assertEquals(out.counters("coauthorship.w2016-2020.invalidRecords"), 1L)
    assertEquals(out.counters("coauthorship.violations.OUTPUT_RECORD_INVALID"), 1L)
    val v = violations(out, "OUTPUT_RECORD_INVALID").head
    assertEquals(strs(v, "entityIds"), IdEncoding.sortedDistinct(Seq(ids("A"), ids("B"))))
    assert(
      v.getAs[String]("detail")
        .startsWith("coauthor edge of window w2016-2020 failed core validation"),
      v.getAs[String]("detail")
    )
  }

  test(
    "WEIGHTED_DEGREE_EXCEEDS_POSITIONAL: author order differs between sources (counted, not failed)"
  ) {
    // DBLP (A, B), OpenAlex (C, A): A's partners hold different slots, so no ambiguous link, but
    // W_A = 2 > T_A = 1. Both slots are held by two researchers (two violations).
    val ws = Seq(wk("pb", Some(2019), dblp("conf/t/pb", "A", "B"), oa("W50003", "C", "A")))
    val out = stage(ws, Vector(W1620))
    assertEquals(
      measures(metrics(out, "w2016-2020")("A")),
      Vector[Any](1L, 2L, 1L, 1.0, 1L, Vector(s"${K}pb"), 2.0, 0L, 0L)
    )
    assertEquals(out.counters("metrics.w2016-2020.positionalBoundBreaches"), 1L)
    assertEquals(out.counters("coauthorship.violations.WEIGHTED_DEGREE_EXCEEDS_POSITIONAL"), 1L)
    assertEquals(out.counters("coauthorship.violations.DUPLICATE_SLOT_SPLIT_IDENTITY"), 2L)
    val v = violations(out, "WEIGHTED_DEGREE_EXCEEDS_POSITIONAL").head
    assertEquals(v.getAs[String]("windowLabel"), "w2016-2020")
    assertEquals(strs(v, "entityIds"), Vector(ids("A")))
    assertEquals(
      v.getAs[String]("detail"),
      s"researcher ${ids("A")} in w2016-2020: W_r 2 - ambiguousCoauthorLinks 0 exceeds T_r 1"
    )
  }

  test("a metrics record that fails the v2 validator is counted and not written") {
    val ws = Seq(wk("mi", Some(2018), dblp("conf/t/mi", "A")))
    val out = stage(
      ws,
      Vector(W1620),
      edit = in => in.copy(works = in.works.withColumn("teamSize", lit(0)))
    )
    assertEquals(out.counters("metrics.w2016-2020.invalid"), 1L)
    assertEquals(out.counters("metrics.w2016-2020.researchers"), 0L)
    assertEquals(out.counters("coauthorship.violations.OUTPUT_RECORD_INVALID"), 1L)
    val v = violations(out, "OUTPUT_RECORD_INVALID").head
    assertEquals(strs(v, "entityIds"), Vector(ids("A")))
    assert(
      v.getAs[String]("detail").contains("totalCoauthorOccurrences"),
      v.getAs[String]("detail")
    )
  }

  test("R-S2 F1: a researcher without identity status is RESEARCHER_STATUS_MISSING, not an error") {
    val ws = Seq(wk("f1", Some(2018), dblp("conf/t/f1", "A", "B")))
    val out = stage(
      ws,
      Vector(W1620),
      editStatus = st => st.filter(col("researcherId") =!= ids("A"))
    )
    assertEquals(metrics(out, "w2016-2020").keySet, Set("B"))
    assertEquals(out.counters("metrics.w2016-2020.statusMissing"), 1L)
    assertEquals(out.counters("metrics.w2016-2020.researchers"), 1L)
    assertEquals(out.counters("coauthorship.violations.RESEARCHER_STATUS_MISSING"), 1L)
    assertEquals(out.counters("coauthorship.violations.rejectedByValidator"), 0L)
    val v = violations(out, "RESEARCHER_STATUS_MISSING")
    assertEquals(v.size, 1)
    assertEquals(v.head.getAs[String]("windowLabel"), "w2016-2020")
    assertEquals(strs(v.head, "entityIds"), Vector(ids("A")))
    val au = r(StableIds.authorship(s"${K}f1", mention(ws.head.recs.head, 1), ids("A")))
    assertEquals(
      strs(v.head.getAs[Row]("provenance"), "sourceRecordIds"),
      IdEncoding.sortedDistinct(Seq(ids("A"), au))
    )
    // The edge A-B is unaffected (job 2 does not need the status).
    assertEquals(weights(out, "w2016-2020"), Map("A-B" -> "1"))
  }

  test("R-S2 F2: a work without a work-info row is WORK_INFO_MISSING, not undated") {
    val ws = Seq(
      wk("f1", Some(2018), dblp("conf/t/f1", "A", "B")),
      wk("f2", Some(2018), dblp("conf/t/f2", "A", "C"))
    )
    val out = stage(
      ws,
      Vector(W1620),
      edit = in => in.copy(works = in.works.filter(col("resolvedWorkId") =!= s"${K}f2"))
    )
    // A: only f1 counts; f2 is not an undated work (excludedUndatedWorkCount 0). C has no row.
    assertEquals(
      measures(metrics(out, "w2016-2020")("A")),
      Vector[Any](1L, 1L, 1L, 1.0, 1L, Vector(s"${K}f1"), 1.0, 0L, 0L)
    )
    assertEquals(metrics(out, "w2016-2020").keySet, Set("A", "B"))
    // Job 2: the pair on f2 is counted apart, gives no edge and no undated contribution.
    assertEquals(weights(out, "w2016-2020"), Map("A-B" -> "1"))
    assertEquals(edges(out, "w2016-2020")("A-B")("excludedUndatedWorkCount"), "0")
    assertEquals(out.counters("pairs.workInfoMissing"), 1L)
    assertEquals(out.counters("pairs.mapped"), 1L)
    assertEquals(out.counters("coauthorship.w2016-2020.candidates"), 1L)
    assertEquals(out.counters("metrics.workInfoMissing"), 1L)
    assertEquals(out.counters("coauthorship.violations.WORK_INFO_MISSING"), 1L)
    assertEquals(out.counters("coauthorship.violations.UNDATED_WORK_EXCLUDED"), 0L)
    val v = violations(out, "WORK_INFO_MISSING")
    assertEquals(v.size, 1)
    assertEquals(v.head.getAs[String]("windowLabel"), "all")
    assertEquals(
      strs(v.head, "entityIds"),
      IdEncoding.sortedDistinct(Seq(s"${K}f2", ids("A"), ids("C")))
    )
  }

  test("R-S2 F7: a real rejected violation from the stage raises the counter and fails the run") {
    // The duplicated slot of X and X2, with the mention authorships missing: the violation's detail
    // then names no sw1: source record, so the core validator rejects it.
    val ws = Seq(wk("ds", Some(2019), dblp("conf/t/ds", "Y", "X"), oa("W50002", "Y", "X2")))
    val out = stage(
      ws,
      Vector(W1620),
      edit = in => in.copy(mentionAuthorships = in.mentionAuthorships.filter(lit(false)))
    )
    assertEquals(out.counters("slots.duplicated"), 1L)
    assertEquals(out.counters("coauthorship.violations.rejectedByValidator"), 1L)
    assertEquals(out.counters("coauthorship.violations.DUPLICATE_SLOT_SPLIT_IDENTITY"), 0L)
    assertEquals(violations(out, "DUPLICATE_SLOT_SPLIT_IDENTITY"), Vector.empty)
    assertEquals(
      GraphRun.validatorRejections(out.counters),
      Left(
        RunFailure(
          1,
          Vector("1 integrity-violation record(s) failed the core validator; nothing is published")
        )
      )
    )
  }

  test("partition independence: identical outputs with 2 and 8 shuffle partitions") {
    def snapshot(n: Int): Map[String, Vector[String]] = {
      spark.conf.set("spark.sql.shuffle.partitions", n.toString)
      val out = stage(Known, KnownWindows)
      (out.tables.map(t => t.name -> rows(t.rows).map(_.toString).sorted) ++
        out.partial.map((l, df) => s"partial-$l" -> rows(df).map(_.toString).sorted)).toMap
    }
    try assertEquals(snapshot(2), snapshot(8))
    finally spark.conf.set("spark.sql.shuffle.partitions", "4")
  }
}
