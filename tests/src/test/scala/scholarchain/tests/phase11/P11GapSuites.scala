package scholarchain.tests.phase11

import java.nio.file.{Files as JFiles, Path}

import scala.jdk.CollectionConverters.*

import munit.FunSuite
import org.apache.spark.sql.types.{DataTypes, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import scholarchain.core.ids.{Pairs, StableIds}
import scholarchain.core.model.*
import scholarchain.rag.context.{ContextFilters, SemanticContext}
import scholarchain.rag.runtime.*
import scholarchain.spark.{CoauthorshipJob, ComponentsJob, KcoreJob, RunContext, SparkSessions}
import scholarchain.storage.testkit.RuntimeFixture
import scholarchain.tests.runtime.T9Data.*
import scholarchain.tests.runtime.T9Fixture

/**
 * Work order T11-1, category 7 (empty and disconnected graphs): Spark jobs 4 (connected components)
 * and 8 (k-core) on an empty window and on a window of isolated researchers only, through their
 * public `run` entry points on a local Spark session. The module's own suites cover non-empty
 * graphs with one isolated researcher; nothing covered a window with no edge at all.
 */
class P11EmptyGraphSuite extends FunSuite {

  override val munitTimeout = scala.concurrent.duration.Duration(5, "min")

  private var tmp: Path = scala.compiletime.uninitialized
  private var spark: SparkSession = scala.compiletime.uninitialized

  private val ctx: RunContext = P11.right(
    RunContext.of(
      "run1:00000000-0000-4000-8000-0000000011c3",
      "run1:00000000-0000-4000-8000-0000000011b2",
      "run1:00000000-0000-4000-8000-0000000011a1"
    )
  )
  private val W: TimeWindow = P11.right(TimeWindow.of(2016, 2020))

  override def beforeAll(): Unit = {
    tmp = JFiles.createTempDirectory("scholarchain-p11-empty-")
    spark = SparkSessions.local("local[2]", "scholarchain-p11-empty", 2, tmp.resolve("cp").toString)
    spark.sparkContext.setLogLevel("WARN")
  }

  override def afterAll(): Unit = {
    if (spark != null) spark.stop()
    if (tmp != null)
      JFiles.walk(tmp).iterator().asScala.toVector.reverse.foreach(p => JFiles.deleteIfExists(p))
  }

  /** An ORCID with a valid ISO 7064 11,2 check character for base number `i`. */
  private def orcid(i: Int): String = {
    val base = f"$i%015d"
    val total = base.foldLeft(0)((t, ch) => (t + (ch - '0')) * 2)
    val check = (12 - total % 11) % 11
    val d = base + (if (check == 10) "X" else check.toString)
    s"${d.substring(0, 4)}-${d.substring(4, 8)}-${d.substring(8, 12)}-${d.substring(12, 16)}"
  }
  private def n(i: Int): String = P11.right(StableIds.researcherFromOrcid(orcid(i)))

  private def noEdges: DataFrame =
    spark.createDataFrame(java.util.List.of[Row](), CoauthorshipJob.EdgeStatsSchema)

  private def vertices(ids: Seq[String]): DataFrame =
    spark.createDataFrame(
      ids.map(v => Row(W.label, v)).asJava,
      StructType(
        Array(
          StructField("windowLabel", DataTypes.StringType, false),
          StructField("researcherId", DataTypes.StringType, false)
        )
      )
    )

  private def rows(df: DataFrame): Vector[Row] = df.collectAsList().asScala.toVector

  test("empty window: components succeed with no member and an all-zero valid summary") {
    val out = ComponentsJob
      .run(spark, ctx, vertices(Nil), noEdges, Vector(W), 2, 20)
      .fold(m => fail(s"empty graph failed: $m"), identity)
    val members = out.tables.find(t => t.tpe == "components" && t.window == W.label).get
    assertEquals(rows(members.rows).size, 0)
    val summary =
      rows(out.tables.find(t => t.tpe == "component-summary" && t.window == W.label).get.rows)
    assertEquals(summary.size, 1, "one summary row per window, even when empty")
    val s = summary.head
    assertEquals(s.getAs[Long]("researchers"), 0L)
    assertEquals(s.getAs[Long]("components"), 0L)
    assertEquals(s.getAs[Long]("largestComponentSize"), 0L)
    assertEquals(s.getAs[Double]("largestComponentFraction"), 0.0)
    assertEquals(s.getAs[Long]("singletons"), 0L)
    assertEquals(out.counters("components.invalidRecords"), 0L)
    assertEquals(out.violations.count(), 0L)
    out.release()
  }

  test("isolated researchers only: every researcher is its own component; coreness 0") {
    val ids = Seq(n(1), n(2), n(3))
    val out = ComponentsJob
      .run(spark, ctx, vertices(ids), noEdges, Vector(W), 2, 20)
      .fold(m => fail(m), identity)
    val m = rows(out.tables.find(t => t.tpe == "components").get.rows)
      .map(r => r.getAs[String]("researcherId") -> r.getAs[Long]("componentSize"))
      .toMap
    assertEquals(m, ids.map(_ -> 1L).toMap)
    val s = rows(out.tables.find(_.tpe == "component-summary").get.rows).head
    assertEquals(s.getAs[Long]("components"), 3L)
    assertEquals(s.getAs[Long]("singletons"), 3L)
    assertEquals(s.getAs[Long]("largestComponentSize"), 1L)
    assertEquals(out.violations.count(), 0L)
    out.release()
    val k = KcoreJob
      .run(spark, ctx, vertices(ids), noEdges, Vector(W), 2, 20)
      .fold(m => fail(m), identity)
    val cores =
      rows(k.tables.head.rows).map(r => r.getAs[String]("researcherId") -> r.getAs[Int]("coreness"))
    assertEquals(cores.toMap, ids.map(_ -> 0).toMap)
    assertEquals(k.counters(s"kcore.${W.label}.maxCoreness"), 0L)
    assertEquals(k.violations.count(), 0L)
    k.release()
  }

  test("empty window: k-core succeeds with no row and max coreness 0") {
    val k = KcoreJob
      .run(spark, ctx, vertices(Nil), noEdges, Vector(W), 2, 20)
      .fold(m => fail(s"empty graph failed: $m"), identity)
    assertEquals(k.tables.map(t => rows(t.rows).size).sum, 0)
    assertEquals(k.counters(s"kcore.${W.label}.maxCoreness"), 0L)
    assertEquals(k.counters("kcore.invalidRecords"), 0L)
    k.release()
  }

  test("edge endpoints missing from the vertex list are still members (no edge is lost)") {
    val (x, y) = P11.right(Pairs.canonical(n(4), n(5)))
    val ce =
      P11.right(StableIds.coauthorEdge(x, y, W.startYear, W.endYear, RunContext.PolicyVersion))
    val ge = P11.right(
      StableIds.graphEdge(GraphEdgeType.CoauthoredWith, x, y, RunContext.PolicyVersion, Vector(ce))
    )
    val edges = spark.createDataFrame(
      java.util.List.of(Row(W.label, x, y, 1L, ge)),
      CoauthorshipJob.EdgeStatsSchema
    )
    val out = ComponentsJob
      .run(spark, ctx, vertices(Nil), edges, Vector(W), 2, 20)
      .fold(m => fail(m), identity)
    val m = rows(out.tables.find(_.tpe == "components").get.rows)
      .map(r => r.getAs[String]("researcherId") -> r.getAs[String]("componentId"))
      .toMap
    assertEquals(m, Map(x -> x, y -> x))
    out.release()
  }
}

/**
 * Work order T11-1, category 10 (missing topic, institution, abstract or researcher-profile
 * metadata) at the runtime: a work without a topic gives no topic eligibility, a researcher without
 * an institution is never placed at one, and an empty researcher-profile context is never presented
 * as a verified explanation. The expected sets are written out by hand from [[T9Data]].
 */
class P11MissingMetadataSuite extends FunSuite {

  private val Trace = "run1:00000000-0000-4000-8000-0000000011d4"

  /** The T9 data built with the topics of some works removed (no other change). */
  private def fixtureWithout(topicless: Set[String]): RuntimeFixture = {
    val b = RuntimeFixture.builder()
    Names.foreach((id, nm) => b.researcher(id, nm))
    Topics.foreach((id, nm) => b.topic(id, nm))
    Venues.foreach((id, nm) => b.venue(id, nm))
    Institutions.foreach((id, nm) => b.institution(id, nm))
    Affiliations.foreach((r, i) => b.affiliation(r, i))
    Works.foreach(w =>
      b.work(
        w.id,
        w.title,
        w.year,
        w.authors,
        if (topicless.contains(w.id)) Vector.empty else w.topics,
        w.venue
      )
    )
    Windows.foreach(b.window)
    b.communities(Whole, WholeCommunities)
    b.build()
  }

  private def ranked(r: WorkflowResult): Set[String] =
    r.answer.claims
      .flatMap(_.assertions)
      .filter(_.predicate == ClaimPredicate.RankPosition)
      .map(_.subjectId)
      .toSet

  private val streamQ = "Which researchers have the most distinct coauthors in stream processing?"

  test(
    "control: with every topic, the stream-processing population is Wendy, Quinn, Victor, Xavier"
  ) {
    val r = T9Fixture
      .workflow(fixtureWithout(Set.empty))
      .run(streamQ, Trace)
      .fold(e => fail(e.code), identity)
    assertEquals(ranked(r), Set(Wendy, Quinn, Victor, Xavier))
  }

  test("a work with no topic gives its authors no topic eligibility (Quinn drops out)") {
    // K(8) "Windowed stream joins" (Wendy, Quinn) is Quinn's only stream-processing work.
    val r = T9Fixture
      .workflow(fixtureWithout(Set(K(8))))
      .run(streamQ, Trace)
      .fold(e => fail(e.code), identity)
    assertEquals(ranked(r), Set(Wendy, Victor, Xavier))
    assert(!r.answer.answerText.contains("Quinn Quade"), r.answer.answerText)
  }

  test("a researcher with no institution is never placed at one (Zane Zito)") {
    val r = T9Fixture
      .workflow(T9Fixture.build())
      .run("Which researchers at Westbrook College have the most distinct coauthors?", Trace)
      .fold(e => fail(e.code), identity)
    assertEquals(ranked(r), Set(Uma, Yara13, Victor))
    assert(!r.answer.claims.flatMap(_.assertions).exists(a => a.subjectId == Zane))
  }

  test("an empty researcher-profile context is never a verified explanation") {
    val fx = T9Fixture.build()
    var asked = 0
    val empty = new SemanticContextStage(
      q => {
        asked += 1
        Right(
          SemanticContext(
            SemanticContext.SchemaVersion,
            "emb1;offline",
            None,
            q.filters.subjectId,
            q.indexes,
            ContextFilters(None, None, None, None, None, None, Vector(), Vector(), None, None),
            q.topK,
            q.charBudget,
            Vector(),
            Map(),
            Vector(fx.graphRunId)
          )
        )
      },
      Vector("researcher-profile-v1"),
      RuntimeBudgets()
    )
    T9Fixture
      .workflow(fx, semantic = Some(empty))
      .run("Explain the research of Nadia Novak", Trace) match {
      case Left(_) => () // a refusal never presents an explanation
      case Right(r) =>
        assertEquals(asked, 1, "the semantic stage was asked")
        assertNotEquals(
          r.answer.verificationStatus,
          VerificationStatus.Verified,
          r.answer.answerText
        )
        assert(
          r.answer.abstained || r.answer.reasonCodes.nonEmpty,
          s"the missing profile is disclosed: ${r.answer.answerText}"
        )
        assert(!r.bundle.items.exists(_.evidenceType == EvidenceType.TextChunk))
    }
  }
}
