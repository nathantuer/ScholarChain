package scholarchain.spark

import java.nio.file.{Files as JFiles, Path}

import scholarchain.core.ids.IdEncoding
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.Validation

/**
 * Work order S5, job 10 (semantic summaries, template `p6-summary-v1`): a fixture researcher's text
 * exactly as expected, a parse-back check that every number in the texts is a source value, stable
 * `ss1:` IDs, evidence IDs, and the text-file copy of a text over 2,000 characters.
 */
class SummariesSuite extends munit.FunSuite {

  import AnalyticsFixtures.*
  import GraphFixtures.{ErRun, GraphRunId, HadoopRun, WorkW2, deleteRecursively}
  import SummariesJob.*

  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(5, "min")

  private var tmp: Path = scala.compiletime.uninitialized

  override def beforeAll(): Unit = tmp = JFiles.createTempDirectory("scholarchain-spark-s5-sum-")

  override def afterAll(): Unit = if (tmp != null) deleteRecursively(tmp)

  private val ctx: RunContext =
    RunContext
      .of(GraphRunId, ErRun, HadoopRun)
      .fold(m => throw new IllegalStateException(m), identity)

  private val W = win(2019, 2021)
  private val Dir =
    "file:///graph/graph/semantic-summaries/type=summary-text/window=w2019-2021/run=run-x/"
  private val Ge12 = edgeId(W, n(1), n(2))
  private val Ge13 = edgeId(W, n(1), n(3))
  private val Ce12 = "ce1:" + "a" * 64
  private val Ce13 = "ce1:" + "b" * 64
  private val Au1 = "au1:" + "c" * 64
  private val Topic = "tp1:openalex:T10001"

  private val Ann = ResearcherFacts(
    id = n(1),
    name = "Ann Lee",
    window = W,
    publications = 3L,
    coauthors = 2L,
    occurrences = 4L,
    average = 4.0 / 3.0,
    maxTeam = 2L,
    weightedDegree = 3.0,
    identityStatus = "CLUSTERED",
    ambiguousLinks = 0L,
    componentId = n(1),
    componentSize = Some(3L),
    communityId = Some(n(1)),
    communitySize = Some(3L),
    participation = Some(0.375),
    communitiesConnected = Some(1.0),
    crossDegree = Some(1.0),
    coreness = Some(2),
    topCoauthors = Vector(
      Coauthor(n(2), "Bob Ray", 2L, Some(2019), Some(2020), Ge12, Some(Ce12)),
      Coauthor(n(3), "Cat Day", 1L, Some(2021), Some(2021), Ge13, Some(Ce13))
    ),
    works = Vector(WorkRef(WorkW2, Some("Graphs, \"quoted\" and more"), Some(2021), Vector(Au1))),
    topics = Vector(TopicRef(Topic, "Graph theory"))
  )

  test("a fixture researcher's summary text, exactly") {
    assertEquals(
      researcherText(Ann),
      s"Researcher Ann Lee (${n(1)}) in window w2019-2021: 3 publications, 2 distinct coauthors, " +
        "4 coauthor occurrences, on average 1.3333 coauthors per paper, at most 2 coauthors on " +
        "one paper, weighted degree 3. Identity status CLUSTERED; 0 ambiguous coauthor links. " +
        s"Component ${n(1)} with 3 researchers. Community ${n(1)} with 3 researchers. Bridge " +
        "measures: participation coefficient 0.375, 1 community connected, cross-community " +
        s"degree 1. Coreness 2. Top coauthors by joint publications: Bob Ray (${n(2)}), 2 joint " +
        s"publications, 2019 to 2020; Cat Day (${n(3)}), 1 joint publication, 2021 to 2021. " +
        "Representative works (attaining the maximum team size): \"Graphs, \"quoted\" and more\" " +
        s"($WorkW2, 2021). Topics: Graph theory ($Topic)."
    )
  }

  /** The numbers of a text, after removing stable IDs, window labels and quoted titles. */
  private def numbers(text: String): Vector[String] = {
    val noTitles = "\"[^\"]*(\"[^\"]*\"[^\"]*)*\"".r.replaceAllIn(text, " ")
    val noIds = "[a-z]+[0-9]*:[^\\s,;()]+".r.replaceAllIn(noTitles, " ")
    val noLabels = "w[0-9]{4}-[0-9]{4}".r.replaceAllIn(noIds, " ")
    "[0-9]+(\\.[0-9]+)?".r.findAllIn(noLabels).toVector
  }

  test("parse-back: every number in the texts is a value of the source tables") {
    // The source values, rendered as the template renders them (SummariesJob.num).
    val annSource = Set(3.0, 2.0, 4.0, 4.0 / 3.0, 2.0, 3.0, 0.0, 3.0, 3.0, 0.375, 1.0, 1.0, 2.0)
      .map(num) ++ Set("2019", "2020", "2021", "1") ++ Set("2019", "2021")
    val got = numbers(researcherText(Ann))
    assertEquals(got.filterNot(annSource.contains), Vector.empty)
    // Window years appear in labels only; every numeric value of the metrics is in the text.
    Seq("3", "2", "4", "1.3333", "0", "0.375", "1").foreach(v => assert(got.contains(v), v))
    val path = PathFacts(
      "pe1:" + "d" * 64,
      W,
      n(1),
      "Ann Lee",
      n(3),
      "Cat Day",
      1,
      Some(1L),
      Vector(
        Step(n(1), "Ann Lee", n(3), "Cat Day", Ge13, Some(1L), Some(2021), Some(2021), Some(Ce13))
      )
    )
    assertEquals(
      pathText(path),
      s"Path pe1:${"d" * 64} in window w2019-2021: from Ann Lee (${n(1)}) to Cat Day (${n(3)}) in 1 " +
        s"hop (1 shortest path). Hop 1: Ann Lee (${n(1)}) and Cat Day (${n(3)}), 1 joint " +
        "publication, 2021 to 2021."
    )
    assertEquals(numbers(pathText(path)).toSet, Set("1", "2021"))
    val comm = CommunityFacts(n(1), W, 5L, Vector(Member(n(1), "Ann Lee", Some(3.0))), 2L, 7L)
    assertEquals(numbers(communityText(comm)).toSet, Set("5", "3", "2", "7"))
    val work =
      WorkFacts(WorkW2, W, Some("T"), Some(2021), Some(3), Some(2), Vector.empty, Vector.empty)
    assertEquals(numbers(workText(work)).toSet, Set("2021", "3", "2"))
    val topic = TopicFacts(Topic, "Graph theory", W, 4L, Vector(TopicWork(WorkW2, Some("T"), Ge13)))
    assertEquals(numbers(topicText(topic)), Vector("4"))
  }

  test("ss1: IDs are stable, evidence IDs sorted and distinct, and the record validates") {
    def make() =
      summary(
        ctx,
        SummarySubjectType.Researcher,
        n(1),
        W,
        researcherText(Ann),
        researcherEvidence(Ann),
        researcherMetrics(Ann),
        Dir
      ).fold(m => fail(m), identity)
    val a = make()
    val b = make()
    assertEquals(a, b)
    assert(a.summaryId.startsWith("ss1:"))
    assertEquals(
      a.evidenceIds,
      Vector(n(1), n(2), n(3), Ge12, Ge13, Ce12, Ce13, WorkW2, Au1, Topic).distinct.sorted
    )
    assertEquals(Validation.errors(a), Vector.empty)
    assertEquals(a.textRef, None)
    assertEquals(a.metricsUsed("averageCoauthorsPerPaper"), (4.0 / 3.0).toString)
    assertEquals(a.provenance.sourceRecordIds, a.evidenceIds)
    // A different text gives a different ID.
    val c =
      summary(ctx, SummarySubjectType.Researcher, n(1), W, "other", Vector(n(1)), Map.empty, Dir)
    assertNotEquals(c.toOption.get.summaryId, a.summaryId)
  }

  test("a text over 2,000 characters gets a text-file copy (textRef), written by writeTexts") {
    val long = Ann.copy(works = Vector(WorkRef(WorkW2, Some("é" * 2100), Some(2021), Vector(Au1))))
    val s = summary(
      ctx,
      SummarySubjectType.Researcher,
      n(1),
      W,
      researcherText(long),
      researcherEvidence(long),
      researcherMetrics(long),
      Dir
    ).fold(m => fail(m), identity)
    assertEquals(s.textRef, Some(s"$Dir${s.summaryId.stripPrefix("ss1:")}.txt"))
    assertEquals(Validation.errors(s), Vector.empty)
    // Exactly 2000 code points: no copy.
    val exact =
      summary(ctx, SummarySubjectType.Topic, Topic, W, "x" * 2000, Vector(Topic), Map.empty, Dir)
    assertEquals(exact.toOption.get.textRef, None)
    // writeTexts writes the copy to the staged location of the published URI.
    val spark =
      SparkSessions.local("local[2]", "scholarchain-s5-sum", 2, tmp.resolve("cp").toString)
    try {
      val published = "file:///graph/"
      val staged = tmp.toUri.toString
      val df = spark.createDataFrame(
        java.util.List.of(SummariesJob.summaryRow(s)),
        SummariesJob.SummarySchema
      )
      assertEquals(SummariesJob.writeTexts(df, published, staged, Map.empty), 1L)
      val file = tmp.resolve(s.textRef.get.stripPrefix(published))
      assertEquals(JFiles.readString(file), s.text)
      assertEquals(IdEncoding.textHash(JFiles.readString(file)), IdEncoding.textHash(s.text))
    } finally spark.stop()
  }

  test("R-FINAL-06 finding 11: singular and plural nouns in the templates") {
    assertEquals(counted(1L, "publication", "publications"), "1 publication")
    assertEquals(counted(0L, "publication", "publications"), "0 publications")
    assertEquals(counted(2L, "joint publication", "joint publications"), "2 joint publications")
    assertEquals(
      countedNum(1.0, "community connected", "communities connected"),
      "1 community connected"
    )
    assertEquals(
      countedNum(1.5, "community connected", "communities connected"),
      "1.5 communities connected"
    )
    val one = Ann.copy(
      publications = 1L,
      coauthors = 1L,
      occurrences = 1L,
      maxTeam = 1L,
      ambiguousLinks = 1L,
      componentSize = Some(1L),
      communitySize = Some(1L)
    )
    val t = researcherText(one)
    assert(
      t.contains(
        "1 publication, 1 distinct coauthor, 1 coauthor occurrence, on average 1.3333 coauthors " +
          "per paper, at most 1 coauthor on one paper"
      ),
      t
    )
    // Review R-S5R NIT 5: an average of exactly 1 takes the singular noun.
    assert(
      researcherText(one.copy(average = 1.0)).contains(", on average 1 coauthor per paper, "),
      researcherText(one.copy(average = 1.0))
    )
    assert(t.contains("; 1 ambiguous coauthor link. "), t)
    assert(
      t.contains(s"Component ${n(1)} with 1 researcher. Community ${n(1)} with 1 researcher. "),
      t
    )
    assertEquals(
      communityText(CommunityFacts(n(1), W, 1L, Vector.empty, 1L, 1L)),
      s"Community ${n(1)} in window w2019-2021 has 1 researcher. Members with the highest " +
        "weighted degree: . It shares cross-community edges with 1 other community, carrying 1 " +
        "joint publication in all. Community IDs are not comparable across windows."
    )
    assertEquals(
      topicText(
        TopicFacts(Topic, "Graph theory", W, 1L, Vector(TopicWork(WorkW2, Some("T"), Ge13)))
      ),
      s"Topic Graph theory ($Topic) in window w2019-2021 is attached to 1 dated resolved work. " +
        s"Works: \"T\" ($WorkW2)."
    )
    val w1 =
      workText(
        WorkFacts(WorkW2, W, Some("T"), Some(2021), Some(1), Some(1), Vector.empty, Vector.empty)
      )
    assert(w1.contains("team size 1, 1 source record."), w1)
  }

  test("R-S5 finding 1: aggregates carry their rule; counted rows are evidence up to the limit") {
    val partners = Vector(n(2), n(3))
    val c =
      CommunityFacts(n(1), W, 5L, Vector(Member(n(1), "Ann Lee", Some(3.0))), 2L, 7L, partners)
    assertEquals(communityEvidence(c), Vector(n(1), n(1), n(2), n(3)))
    val cm = communityMetrics(c)
    assertEquals(cm("crossCommunities"), "2")
    assertEquals(cm("crossJointPublications"), "7")
    assertEquals(
      cm("crossCommunities.source"),
      "metrics/type=cross-community-edges/window=w2019-2021: the rows with communityA or " +
        s"communityB = ${n(1)}; crossCommunities = their number, crossJointPublications = the sum " +
        "of their jointPublicationCount"
    )
    assertEquals(cm("crossCommunities.evidence"), "partner community IDs listed")
    // Above the limit, the partners are not listed; the rule's table key is the evidence.
    val big = c.copy(crossCommunities = 21L)
    assertEquals(communityEvidence(big), Vector(n(1), n(1)))
    assertEquals(
      communityMetrics(big)("crossCommunities.evidence"),
      "more than 20 rows; the source rule's table key"
    )
    val works =
      Vector.tabulate(4)(i => TopicWork(s"w1:doi:10.1000/t$i", Some(s"T$i"), s"ge1:${"e" * 63}$i"))
    val t = TopicFacts(Topic, "Graph theory", W, 4L, works)
    assertEquals(topicEvidence(t), (Topic +: works.map(_.id)) ++ works.map(_.edgeId))
    assertEquals(topicMetrics(t)("workCount.evidence"), "every counted work ID listed")
    assertEquals(
      topicMetrics(t)("workCount.source"),
      s"edges/type=has-topic/window=all: the rows with toId = $Topic whose fromId is a node of " +
        "nodes/type=work/window=all with a year; workCount = their number"
    )
    // The text names only the first 3 works.
    assertEquals(numbers(topicText(t)), Vector("4"))
    assert(!topicText(t).contains("/t3"), topicText(t))
    val many = t.copy(workCount = 21L)
    assertEquals(
      topicEvidence(many),
      (Topic +: works.take(3).map(_.id)) ++ works.take(3).map(_.edgeId)
    )
    assertEquals(
      topicMetrics(many)("workCount.evidence"),
      "more than 20 rows; the source rule's table key"
    )
  }

  test("R-FINAL-06 finding 8: executors get file-system settings only, never credentials") {
    val conf = new org.apache.hadoop.conf.Configuration(false)
    // Placeholder values only; never a real credential.
    conf.set("fs.s3a.secret.key", "placeholder-value-1")
    conf.set("fs.s3a.access.key", "placeholder-value-2")
    conf.set("fs.s3a.session.token", "placeholder-value-3")
    conf.set("fs.s3a.endpoint", "http://localhost:9000")
    conf.set("fs.s3a.path.style.access", "true")
    conf.set("fs.s3a.impl", "org.apache.hadoop.fs.s3a.S3AFileSystem")
    conf.set("fs.defaultFS", "file:///")
    conf.set("mapreduce.job.name", "unrelated")
    val sent = SummariesJob.executorConf(conf)
    assertEquals(
      sent,
      Map(
        "fs.s3a.endpoint" -> "http://localhost:9000",
        "fs.s3a.path.style.access" -> "true",
        "fs.s3a.impl" -> "org.apache.hadoop.fs.s3a.S3AFileSystem",
        "fs.defaultFS" -> "file:///"
      )
    )
    assert(!sent.contains("fs.s3a.secret.key"))
    assert(!sent.values.exists(_.startsWith("placeholder")))
  }

  test("R-S5R NIT 2: SummariesOutput.release takes the leftover-cache counter from 1+ to 0") {
    // Job level: job 10 over the tables of a GraphRun of the synthetic tree (read back from
    // Parquet), with the counter's own function (GraphRun.leftoverPersisted).
    import org.apache.hadoop.conf.Configuration
    import scholarchain.core.layout.GraphLayout
    val base = JFiles.createDirectories(tmp.resolve("release"))
    val t = GraphFixtures.write(base, HadoopRun)
    val cfg = base.resolve("graph.conf")
    JFiles.writeString(cfg, GraphFixtures.ConfigText)
    val args = Seq(
      "--curated-root",
      t.curatedRoot,
      "--hadoop-run",
      HadoopRun,
      "--er-root",
      t.erRoot,
      "--er-run",
      ErRun,
      "--graph-root",
      t.graphRoot,
      "--graph-run",
      GraphRunId,
      "--started-at",
      "2026-11-21T00:00:00Z",
      "--config",
      cfg.toString,
      "--master",
      "local[2]"
    )
    GraphRun.execute(args, new Configuration()) match {
      case Left(f) => fail(f.messages.mkString("; "))
      case Right(_) => ()
    }
    val spark = SparkSessions.local("local[2]", "s6-release", 2, tmp.resolve("cp-rel").toString)
    try {
      val windows = Vector(win(2016, 2020), win(2021, 2021), win(2019, 2021), win(2015, 2021))
      def frame(fam: String, tpe: String, ws: Seq[String]) =
        ws.map(w =>
          spark.read.parquet(
            GraphLayout.dir(t.graphRoot, fam, tpe, w, GraphRunId).fold(m => fail(m), identity)
          )
        ).reduce(_.unionByName(_))
      def win4(fam: String, tpe: String) = frame(fam, tpe, windows.map(_.label))
      def all(fam: String, tpe: String) = frame(fam, tpe, Seq("all"))
      val in = SummaryInputs(
        headline = win(2019, 2021),
        windows = windows,
        metrics = win4("metrics", "researcher-collaboration"),
        components = win4("metrics", "components"),
        communities = win4("metrics", "communities"),
        bridges = win4("metrics", "bridges"),
        crossEdges = win4("metrics", "cross-community-edges"),
        coauthored = win4("edges", "coauthored-with"),
        researcherNodes = all("nodes", "researcher"),
        workNodes = all("nodes", "work"),
        topicNodes = all("nodes", "topic"),
        authored = all("edges", "authored"),
        hasTopic = all("edges", "has-topic"),
        paths = win4("path-evidence", "path-evidence")
      )
      val before = spark.sparkContext.getPersistentRDDs.keySet.toSet
      val out = SummariesJob.run(spark, ctx, in, windows.map(w => w.label -> Dir).toMap)
      // Materialize the cached rows, as the table writes do.
      out.tables.foreach(_.rows.count())
      val leftBefore = GraphRun.leftoverPersisted(spark, before)
      assert(leftBefore > 0L, s"expected cached frames before release, got $leftBefore")
      out.release()
      assertEquals(GraphRun.leftoverPersisted(spark, before), 0L)
    } finally spark.stop()
  }
}
