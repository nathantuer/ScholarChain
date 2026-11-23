package scholarchain.spark

import java.nio.file.{Files as JFiles, Path}

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.types.StructType
import org.apache.spark.sql.{DataFrame, Row, SparkSession}

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.layout.{CuratedLayout, ResolutionLayout}
import scholarchain.core.model.*

/**
 * Work order S1 item 6: readers (a valid line, an invalid line counted), job 1 on the hand-built
 * fixture ([[GraphFixtures]]) with expected node and edge counts, IDs and statuses, partition-count
 * independence (2 and 8 shuffle partitions), and the endpoint integrity check (an injected dangling
 * endpoint is counted and excluded).
 */
class CanonicalGraphJobSuite extends munit.FunSuite {

  import GraphFixtures.*

  // Job 1 runs end to end in several tests: MUnit's default 30 s per test is too close.
  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(5, "min")

  private var tmp: Path = scala.compiletime.uninitialized
  private var spark: SparkSession = scala.compiletime.uninitialized
  private var tree: Tree = scala.compiletime.uninitialized

  private val ctx: RunContext =
    RunContext
      .of(GraphRunId, ErRun, HadoopRun)
      .fold(m => throw new IllegalStateException(m), identity)

  override def beforeAll(): Unit = {
    tmp = JFiles.createTempDirectory("scholarchain-spark-s1-job1-")
    spark = SparkSessions.local("local[2]", "scholarchain-s1-job1", 4, tmp.resolve("cp").toString)
    spark.sparkContext.setLogLevel("WARN")
    tree = GraphFixtures.write(tmp.resolve("tree"))
  }

  override def afterAll(): Unit = {
    if (spark != null) spark.stop()
    if (tmp != null) deleteRecursively(tmp)
  }

  private def rows(df: DataFrame): Vector[Row] = df.collectAsList().asScala.toVector

  private def inputs(): CanonicalInputs = {
    val d = InputDiscovery
      .discover(tree.curatedRoot, HadoopRun, tree.erRoot, ErRun, new Configuration())
      .fold(es => fail(es.mkString("\n")), identity)
    def h(r: RecordReader) = {
      val res = Readers.read(spark, r, d.curatedFolders(r.recordType).flatMap(_.dataFileUris))
      assertEquals(res.invalid, 0L, res.invalidSample.mkString)
      res.rows
    }
    def e(r: RecordReader) = {
      val res = Readers.read(spark, r, d.resolution(r.recordType).dataFileUris)
      assertEquals(res.invalid, 0L, res.invalidSample.mkString)
      res.rows
    }
    CanonicalInputs(
      works = h(Readers.Works),
      mentions = h(Readers.AuthorMentions),
      mentionAuthorships = h(Readers.MentionAuthorships),
      teams = h(Readers.MentionTeams),
      topics = h(Readers.Topics),
      workTopics = h(Readers.WorkTopics),
      venues = h(Readers.Venues),
      institutions = h(Readers.Institutions),
      researchers = e(Readers.CanonicalResearchers),
      authorships = e(Readers.Authorships),
      resolvedWorks = e(Readers.ResolvedWorks),
      decisions = e(Readers.ResolvedDecisions)
    )
  }

  private def table(out: CanonicalOutput, family: String, tpe: String): Vector[Row] =
    rows(
      out.tables
        .find(t => t.family == family && t.tpe == tpe)
        .getOrElse(fail(s"no $family/$tpe"))
        .rows
    )

  private def props(r: Row): Map[String, String] =
    r.getAs[scala.collection.Map[String, String]]("properties").toMap

  private def byId(rs: Vector[Row], key: String): Map[String, Row] =
    rs.map(r => r.getAs[String](key) -> r).toMap

  test("readers: a valid line becomes a row; an invalid line is counted, not read") {
    val dir = JFiles.createDirectories(tmp.resolve("reader-test"))
    val valid = new String(Files.gunzip(gzLines(topics)), "UTF-8")
    val bos = new java.io.ByteArrayOutputStream()
    val gz = new java.util.zip.GZIPOutputStream(bos)
    gz.write((valid + "{\"topicId\": 1}\n").getBytes("UTF-8"))
    gz.close()
    JFiles.write(dir.resolve("part-r-00000.jsonl.gz"), bos.toByteArray)
    val res =
      Readers.read(spark, Readers.Topics, Seq(dir.resolve("part-r-00000.jsonl.gz").toUri.toString))
    assertEquals(res.lines, 2L)
    assertEquals(res.invalid, 1L)
    assertEquals(res.invalidSample.size, 1)
    assert(res.invalidSample.head.contains("JSON error"), res.invalidSample.head)
    val got = rows(res.rows)
    assertEquals(got.size, 1)
    assertEquals(got.head.getAs[String]("topicId"), Topic1)
    assertEquals(got.head.getAs[String]("name"), "Graphs")
    assertEquals(got.head.getAs[Row]("origin"), Row("OPENALEX", OaSnap))
  }

  test("readers: every Hadoop and entity-resolution type reads the fixture with no invalid line") {
    val d = InputDiscovery
      .discover(tree.curatedRoot, HadoopRun, tree.erRoot, ErRun, new Configuration())
      .fold(es => fail(es.mkString("\n")), identity)
    val counts = (Readers.Hadoop.map(r =>
      r.recordType -> Readers.read(spark, r, d.curatedFolders(r.recordType).flatMap(_.dataFileUris))
    ) ++ Readers.Resolution.map(r =>
      r.recordType -> Readers.read(spark, r, d.resolution(r.recordType).dataFileUris)
    ))
      .map((k, res) => k -> (res.lines, res.invalid))
      .toMap
    import CuratedLayout.RecordTypes as RT
    import ResolutionLayout.Dirs
    assertEquals(
      counts,
      Map(
        RT.Works -> (3L, 0L),
        RT.AuthorMentions -> (5L, 0L),
        RT.MentionAuthorships -> (5L, 0L),
        RT.MentionPairCandidates -> (2L, 0L),
        RT.MentionTeams -> (3L, 0L),
        RT.Topics -> (1L, 0L),
        RT.WorkTopics -> (2L, 0L),
        RT.Venues -> (1L, 0L),
        RT.Institutions -> (1L, 0L),
        RT.SourceWorkAttributes -> (0L, 0L),
        Dirs.CanonicalResearchers -> (3L, 0L),
        Dirs.Authorships -> (5L, 0L),
        Dirs.ResolvedWorks -> (3L, 0L),
        Dirs.ResolvedDecisions -> (5L, 0L)
      )
    )
  }

  test("job 1: researcher nodes carry the D4-7 identity status") {
    val out = CanonicalGraphJob.run(spark, ctx, inputs())
    val rs = byId(table(out, "nodes", "researcher"), "nodeId")
    assertEquals(rs.keySet, Set(Ann, Bob, Cat))
    assertEquals(
      props(rs(Ann)),
      Map(
        "displayName" -> "Ann Lee",
        "identityStatus" -> "CLUSTERED",
        "mentionCount" -> "3",
        "orcid" -> Orcid
      )
    )
    assertEquals(props(rs(Bob))("identityStatus"), "SINGLETON")
    assertEquals(props(rs(Cat))("identityStatus"), "SINGLETON_UNDECIDED")
    assertEquals(rs(Cat).getAs[String]("nodeType"), "Researcher")
    // Provenance cites the researcher and, for an undecided singleton, its open decision.
    val catProv = rs(Cat).getAs[Row]("provenance")
    assertEquals(
      catProv.getAs[scala.collection.Seq[String]]("sourceRecordIds").toVector,
      IdEncoding.sortedDistinct(Seq(Cat, MdCatOpen))
    )
    assertEquals(catProv.getAs[String]("snapshot"), "run-00000000-0000-4000-8000-0000000000c3")
    assertEquals(out.counters("researchers.CLUSTERED"), 1L)
    assertEquals(out.counters("researchers.SINGLETON"), 1L)
    assertEquals(out.counters("researchers.SINGLETON_UNDECIDED"), 1L)
  }

  test(
    "job 1: work nodes use ResolvedWorkYear, the selected member's title, and count the disagreement"
  ) {
    val out = CanonicalGraphJob.run(spark, ctx, inputs())
    val ws = byId(table(out, "nodes", "work"), "nodeId")
    assertEquals(ws.keySet, Set(WorkA, WorkW2))
    // R2-1: literal. SwA = sw1:39a79086... sorts before SwW1 = sw1:59226820... (byte-wise), so the
    // DBLP member (recordWorkId = WorkA, has a WorkRecord) gives the title.
    assertEquals(SwA.take(12), "sw1:39a79086")
    assertEquals(SwW1.take(12), "sw1:59226820")
    val aTitle = "Paper A"
    assertEquals(
      props(ws(WorkA)),
      Map("title" -> aTitle, "year" -> "2019", "teamSize" -> "2", "sourceWorkCount" -> "2")
    )
    assertEquals(ws(WorkA).getAs[String]("label"), aTitle)
    assertEquals(
      props(ws(WorkW2)),
      Map("title" -> "Paper B", "year" -> "2021", "teamSize" -> "2", "sourceWorkCount" -> "1")
    )
    val vs = table(out, "integrity-violations", CanonicalGraphJob.IntegrityTableType)
    assertEquals(
      vs.map(_.getAs[String]("code")),
      Vector(IntegrityViolation.ResolvedWorkYearDisagreement)
    )
    assertEquals(
      vs.head.getAs[scala.collection.Seq[String]]("entityIds").toVector,
      IdEncoding.sortedDistinct(Seq(SwA, SwW1, WorkA))
    )
    assertEquals(vs.head.getAs[String]("windowLabel"), "all")
    assertEquals(out.counters("violations.RESOLVED_WORK_YEAR_DISAGREEMENT"), 1L)
    assertEquals(out.minYear, Some(2019))
    assertEquals(out.maxYear, Some(2021))
    assertEquals(out.counters("works.undated"), 0L)
  }

  test("job 1: topic, venue, institution and author-mention nodes") {
    val out = CanonicalGraphJob.run(spark, ctx, inputs())
    assertEquals(table(out, "nodes", "topic").map(_.getAs[String]("nodeId")), Vector(Topic1))
    assertEquals(
      props(table(out, "nodes", "venue").head),
      Map("name" -> "Journal of Graphs", "venueType" -> "JOURNAL")
    )
    assertEquals(
      props(table(out, "nodes", "institution").head),
      Map("name" -> "Uni A", "countryCode" -> "US")
    )
    val ms = byId(table(out, "nodes", "author-mention"), "nodeId")
    assertEquals(ms.keySet, Set(M1, M2, M3, M4, M5))
    assertEquals(
      props(ms(M5)),
      Map(
        "rawName" -> "Cat Day",
        "position" -> "2",
        "sourceType" -> "OPENALEX",
        "sourceWorkId" -> SwW2,
        "identityStatus" -> "SINGLETON_UNDECIDED"
      )
    )
    assertEquals(props(ms(M1))("identityStatus"), "CLUSTERED")
  }

  test("job 1: edges with ge1: IDs, evidence and counts; no integrity violation on the fixture") {
    val out = CanonicalGraphJob.run(spark, ctx, inputs())
    val pv = RunContext.PolicyVersion
    def ge(t: GraphEdgeType, f: String, to: String, ev: Seq[String]) =
      StableIds.graphEdge(t, f, to, pv, ev).fold(m => fail(m), identity)

    val authored = byId(table(out, "edges", "authored"), "edgeId")
    assertEquals(authored.size, 5)
    val auM2 = au(WorkA, M2, Bob)
    val bobEdge = authored(ge(GraphEdgeType.Authored, Bob, WorkA, Seq(auM2)))
    assertEquals(
      bobEdge.getAs[scala.collection.Seq[String]]("sourceEvidenceIds").toVector,
      Vector(auM2)
    )
    assertEquals(
      props(bobEdge),
      Map("authorshipId" -> auM2, "mentionId" -> M2, "position" -> "2", "confidence" -> "1.0")
    )

    val resolves = byId(table(out, "edges", "resolves-to"), "edgeId")
    assertEquals(resolves.size, 5)
    assert(resolves.contains(ge(GraphEdgeType.ResolvesTo, M3, Ann, Seq(MdAnn13))))
    val catEdge = resolves(ge(GraphEdgeType.ResolvesTo, M5, Cat, Seq(au(WorkW2, M5, Cat))))
    assertEquals(
      props(catEdge),
      Map("confidence" -> "1.0", "identityStatus" -> "SINGLETON_UNDECIDED")
    )

    val topicsE = byId(table(out, "edges", "has-topic"), "edgeId")
    assertEquals(
      topicsE.keySet,
      Set(
        ge(GraphEdgeType.HasTopic, WorkA, Topic1, Seq(SwW1)),
        ge(GraphEdgeType.HasTopic, WorkW2, Topic1, Seq(SwW2))
      )
    )
    assertEquals(
      props(topicsE(ge(GraphEdgeType.HasTopic, WorkA, Topic1, Seq(SwW1)))),
      Map("score" -> "0.9")
    )

    val published = table(out, "edges", "published-in").map(_.getAs[String]("fromId")).toSet
    // R2-1: literal. WorkA's selected member is the DBLP record (SwA sorts first), which has no
    // venue, so only WorkW2 has a PUBLISHED_IN edge.
    assertEquals(published, Set(WorkW2))

    val aff = table(out, "edges", "affiliated-with")
    assertEquals(
      aff.map(_.getAs[String]("edgeId")),
      Vector(ge(GraphEdgeType.AffiliatedWith, Ann, Inst1, Seq(M3, M4)))
    )

    Seq("authored", "resolves-to", "has-topic", "published-in", "affiliated-with").foreach { t =>
      assertEquals(out.counters(s"edges.$t.endpointMissing"), 0L, t)
      assertEquals(out.counters(s"edges.$t.invalid"), 0L, t)
    }
    assertEquals(out.counters("violations.MENTION_WITHOUT_WORK"), 0L)
    assertEquals(out.counters("violations.EDGE_ENDPOINT_MISSING"), 0L)
    assertEquals(out.counters("violations.MENTION_WITHOUT_RESEARCHER"), 0L)
  }

  test(
    "job 1: the unresolved-mentions table lists the undecided singleton with its open decision"
  ) {
    val out = CanonicalGraphJob.run(spark, ctx, inputs())
    val u = rows(out.unresolvedMentions)
    assertEquals(u.size, 1)
    assertEquals(u.head.getAs[String]("mentionId"), M5)
    assertEquals(u.head.getAs[String]("researcherId"), Cat)
    assertEquals(
      u.head.getAs[scala.collection.Seq[String]]("openDecisionIds").toVector,
      Vector(MdCatOpen)
    )
    assertEquals(
      u.head.getAs[scala.collection.Seq[String]]("openOutcomes").toVector,
      Vector("UNRESOLVED")
    )
  }

  test("job 1: outputs are independent of the shuffle partition count (2 and 8)") {
    def snapshot(n: Int): Map[String, Vector[String]] = {
      spark.conf.set("spark.sql.shuffle.partitions", n.toString)
      val out = CanonicalGraphJob.run(spark, ctx, inputs())
      out.tables.map { t =>
        t.name -> rows(t.rows).map(r => r.toString).sorted
      }.toMap
    }
    try assertEquals(snapshot(2), snapshot(8))
    finally spark.conf.set("spark.sql.shuffle.partitions", "4")
  }

  test("integrity: an injected dangling endpoint is counted, recorded and excluded") {
    val pv = RunContext.PolicyVersion
    val prov = ctx.provenance(Seq(au(WorkA, M1, Ann)), Seq(ctx.erSnapshot))
    def authored(to: String): GraphEdge = {
      val ev = Vector(au(to, M1, Ann))
      GraphEdge(
        StableIds.graphEdge(GraphEdgeType.Authored, Ann, to, pv, ev).fold(m => fail(m), identity),
        1,
        Ann,
        GraphEdgeType.Authored,
        to,
        pv,
        ev,
        Map.empty,
        prov
      )
    }
    val good = authored(WorkA)
    val dangling = authored("w1:doi:10.1000/missing")
    val edges = spark.createDataFrame(
      Seq(OutputRows.edgeRow(good), OutputRows.edgeRow(dangling)).asJava,
      OutputRows.GraphEdgeSchema
    )
    val ids = spark.createDataFrame(
      Seq(Row(Ann), Row(WorkA)).asJava,
      org.apache.spark.sql.types.StructType(
        Array(
          org.apache.spark.sql.types
            .StructField("id", org.apache.spark.sql.types.DataTypes.StringType, false)
        )
      )
    )
    val check = Integrity.endpoints(ctx, edges, ids)
    assertEquals(check.missing, 1L)
    assertEquals(rows(check.kept).map(_.getAs[String]("edgeId")), Vector(good.edgeId))
    val vs = check.violations.collect().toVector
    assertEquals(vs.size, 1)
    assertEquals(vs.head.code, IntegrityViolation.EdgeEndpointMissing)
    assertEquals(
      vs.head.entityIds,
      IdEncoding.sortedDistinct(Seq(dangling.edgeId, Ann, "w1:doi:10.1000/missing"))
    )
    assert(vs.head.detail.contains("to w1:doi:10.1000/missing"), vs.head.detail)
    // F3: the provenance cites the dropped edge's evidence, not its unwritten ge1: ID.
    assertEquals(vs.head.provenance.sourceRecordIds, Vector(au("w1:doi:10.1000/missing", M1, Ann)))
    assertEquals(OutputRows.violationErrors(vs.head), Vector.empty)
  }

  // ---------------------------------------------------------------------------------------------
  // S1R (review R-S1 F1, F3, F8, F9): behaviours that must fire, with values written out.
  // ---------------------------------------------------------------------------------------------

  private val ErUp = Row("SCHOLARCHAIN", ErLabel)
  private val Snap = "run-00000000-0000-4000-8000-0000000000c3"

  private def strs(r: Row, name: String): Vector[String] =
    r.getAs[scala.collection.Seq[String]](name).toVector

  private def violationsOf(out: CanonicalOutput, code: String): Vector[Row] =
    table(out, "integrity-violations", CanonicalGraphJob.IntegrityTableType)
      .filter(_.getAs[String]("code") == code)

  /** Asserts every field of a violation row (provenance fields included). */
  private def assertViolation(
      v: Row,
      code: String,
      entityIds: Vector[String],
      detail: String,
      sources: Vector[String],
      upstream: Vector[Row]
  ): Unit = {
    assertEquals(v.getAs[String]("code"), code)
    assertEquals(v.getAs[Int]("schemaVersion"), 1)
    assertEquals(v.getAs[String]("windowLabel"), "all")
    assertEquals(strs(v, "entityIds"), entityIds)
    assertEquals(v.getAs[String]("detail"), detail)
    assertEquals(v.getAs[String]("policyVersion"), "spark-graph-v1")
    val p = v.getAs[Row]("provenance")
    assertEquals(p.getAs[String]("sourceType"), "SCHOLARCHAIN")
    assertEquals(p.getAs[String]("snapshot"), Snap)
    assertEquals(strs(p, "sourceRecordIds"), sources)
    assertEquals(p.getAs[String]("runId"), GraphRunId)
    assertEquals(p.getAs[Int]("schemaVersion"), 1)
    assertEquals(p.getAs[scala.collection.Seq[Row]]("upstreamSnapshots").toVector, upstream)
    assertEquals(p.getAs[String]("policyVersion"), "spark-graph-v1")
  }

  test("F1(a): a researcher mention with no authorship gives exactly one MENTION_WITHOUT_WORK") {
    val base = inputs()
    val out = CanonicalGraphJob.run(
      spark,
      ctx,
      base.copy(authorships = base.authorships.filter(col("mentionId") =!= M2))
    )
    val vs = violationsOf(out, "MENTION_WITHOUT_WORK")
    assertEquals(vs.size, 1)
    // am1: sorts before sr1: (byte-wise), so M2 comes first.
    assertViolation(
      vs.head,
      "MENTION_WITHOUT_WORK",
      Vector(M2, Bob),
      s"author mention $M2 of researcher $Bob has no authorship (no resolved work)",
      Vector(M2, Bob),
      Vector(ErUp)
    )
    assertEquals(out.counters("violations.MENTION_WITHOUT_WORK"), 1L)
    assertEquals(out.counters("violations.MENTION_WITHOUT_RESEARCHER"), 0L)
    assertEquals(out.counters("violations.EDGE_ENDPOINT_MISSING"), 0L)
    assertEquals(out.counters("edges.authored"), 4L)
  }

  test("F1(a): a mention held by no researcher gives exactly one MENTION_WITHOUT_RESEARCHER") {
    val base = inputs()
    val out = CanonicalGraphJob.run(
      spark,
      ctx,
      base.copy(
        researchers = base.researchers.filter(col("researcherId") =!= Bob),
        authorships = base.authorships.filter(col("mentionId") =!= M2)
      )
    )
    val vs = violationsOf(out, "MENTION_WITHOUT_RESEARCHER")
    assertEquals(vs.size, 1)
    assertViolation(
      vs.head,
      "MENTION_WITHOUT_RESEARCHER",
      Vector(M2),
      s"author mention $M2 is held by no canonical researcher of the entity-resolution run",
      Vector(M2),
      Vector(Row("DBLP", DblpSnap), ErUp)
    )
    assertEquals(out.counters("violations.MENTION_WITHOUT_RESEARCHER"), 1L)
    assertEquals(out.counters("violations.MENTION_WITHOUT_WORK"), 0L)
    assertEquals(out.counters("violations.EDGE_ENDPOINT_MISSING"), 0L)
    assertEquals(out.counters("nodes.researcher"), 2L)
    // The mention is still a node (D4-7), with no identity status.
    val m2 = byId(table(out, "nodes", "author-mention"), "nodeId")(M2)
    assertEquals(props(m2).get("identityStatus"), None)
  }

  test("F3: edges to a missing researcher are dropped; violations cite the authorship") {
    val base = inputs()
    val out = CanonicalGraphJob.run(
      spark,
      ctx,
      base.copy(researchers = base.researchers.filter(col("researcherId") =!= Bob))
    )
    val auM2 = au(WorkA, M2, Bob)
    val vs = violationsOf(out, "EDGE_ENDPOINT_MISSING")
    assertEquals(vs.size, 2)
    vs.foreach(v => assertEquals(strs(v.getAs[Row]("provenance"), "sourceRecordIds"), Vector(auM2)))
    assertEquals(out.counters("edges.authored.endpointMissing"), 1L)
    assertEquals(out.counters("edges.resolves-to.endpointMissing"), 1L)
    assertEquals(out.counters("edges.authored"), 4L)
    assertEquals(out.counters("edges.resolves-to"), 4L)
    assertEquals(out.counters("violations.MENTION_WITHOUT_RESEARCHER"), 1L)
  }

  // Hand-built rows (no fixture tree): readable sw1:-shaped IDs whose byte order is plain.
  private val Sw0 = "sw1:" + "0" * 64
  private val Sw1 = "sw1:" + "1" * 64
  private val Sw2 = "sw1:" + "2" * 64
  private val Sw3 = "sw1:" + "3" * 64
  private val Sw4 = "sw1:" + "4" * 64
  private val Sw5 = "sw1:" + "5" * 64
  private val RwZ = "w1:doi:10.1000/z"
  private val RwZ2 = "w1:doi:10.1000/z2"
  private val RwZ3 = "w1:doi:10.1000/z3"
  private val Oa = Row("OPENALEX", OaSnap)

  private def frame(schema: StructType, rs: Row*): DataFrame =
    spark.createDataFrame(rs.asJava, schema)

  private def handBuilt(
      resolvedWorks: Seq[Row] = Nil,
      teams: Seq[Row] = Nil,
      works: Seq[Row] = Nil,
      mentionAuthorships: Seq[Row] = Nil,
      researchers: Seq[Row] = Nil,
      decisions: Seq[Row] = Nil,
      mentions: Seq[Row] = Nil,
      authorships: Seq[Row] = Nil
  ): CanonicalInputs = CanonicalInputs(
    works = frame(Readers.Works.schema, works*),
    mentions = frame(Readers.AuthorMentions.schema, mentions*),
    mentionAuthorships = frame(Readers.MentionAuthorships.schema, mentionAuthorships*),
    teams = frame(Readers.MentionTeams.schema, teams*),
    topics = frame(Readers.Topics.schema),
    workTopics = frame(Readers.WorkTopics.schema),
    venues = frame(Readers.Venues.schema),
    institutions = frame(Readers.Institutions.schema),
    researchers = frame(Readers.CanonicalResearchers.schema, researchers*),
    authorships = frame(Readers.Authorships.schema, authorships*),
    resolvedWorks = frame(Readers.ResolvedWorks.schema, resolvedWorks*),
    decisions = frame(Readers.ResolvedDecisions.schema, decisions*)
  )

  private def rw(sw: String, record: String, resolved: String, cluster: Vector[String]): Row =
    Row(sw, record, resolved, cluster, Vector.empty[String])
  private def team(sw: String, year: Integer, authors: Int): Row =
    Row(sw, "OPENALEX", "w1:doi:10.1000/t", year, Vector.empty[String], authors)
  private def work(sw: String, title: String, venue: String): Row =
    Row(sw, "w1:doi:10.1000/t", "OPENALEX", "W1", title, null, venue, Oa)

  test("F1(d): title and venue fall back to the smallest member that has a work record") {
    val in = handBuilt(
      resolvedWorks = Seq(
        // No member's recordWorkId is RwZ; Sw0 is the smallest member but has no WorkRecord.
        rw(Sw0, "w1:doi:10.1000/x0", RwZ, Vector(Sw0, Sw1, Sw2)),
        rw(Sw1, "w1:doi:10.1000/x1", RwZ, Vector(Sw0, Sw1, Sw2)),
        rw(Sw2, "w1:doi:10.1000/x2", RwZ, Vector(Sw0, Sw1, Sw2)),
        rw(Sw3, "w1:doi:10.1000/x3", RwZ2, Vector(Sw3, Sw4)),
        rw(Sw4, "w1:doi:10.1000/x4", RwZ2, Vector(Sw3, Sw4))
      ),
      teams = Seq(
        team(Sw0, 2018, 3),
        team(Sw1, 2019, 2),
        team(Sw2, 2020, 2),
        team(Sw3, 2017, 1),
        team(Sw4, 2017, 1)
      ),
      works = Seq(
        work(Sw1, "Member One", null),
        work(Sw2, "Member Two", Venue1),
        work(Sw3, "Member Three", Venue1),
        work(Sw4, "Member Four", null)
      )
    )
    val w = byId(rows(CanonicalGraphJob.workInfo(spark, ctx, in)), "resolvedWorkId")
    assertEquals(w.keySet, Set(RwZ, RwZ2))
    val z = w(RwZ)
    assertEquals(z.getAs[String]("title"), "Member One")
    // Sw1 has no venue: no PUBLISHED_IN, although Sw2 has one.
    assertEquals(z.getAs[String]("venueId"), null)
    assertEquals(z.getAs[String]("venueSourceWorkId"), null)
    assertEquals(z.getAs[Integer]("year"), Integer.valueOf(2018))
    assertEquals(z.getAs[Boolean]("disagreement"), true)
    assertEquals(z.getAs[Int]("teamSize"), 3)
    assertEquals(z.getAs[Int]("sourceWorkCount"), 3)
    assertEquals(strs(z, "memberIds"), Vector(Sw0, Sw1, Sw2))
    assertEquals(strs(z, "memberYears"), Vector(s"$Sw0=2018", s"$Sw1=2019", s"$Sw2=2020"))
    val z2 = w(RwZ2)
    assertEquals(z2.getAs[String]("title"), "Member Three")
    assertEquals(z2.getAs[String]("venueId"), Venue1)
    assertEquals(z2.getAs[String]("venueSourceWorkId"), Sw3)
    assertEquals(z2.getAs[Boolean]("disagreement"), false)
  }

  test("F1(e): a member year outside 1000..9999 is ignored and gives one violation") {
    val in = handBuilt(
      resolvedWorks = Seq(rw(Sw5, RwZ3, RwZ3, Vector(Sw5))),
      teams = Seq(team(Sw5, 999, 2))
    )
    val wInfo = CanonicalGraphJob.workInfo(spark, ctx, in)
    val z3 = rows(wInfo).head
    assertEquals(z3.getAs[Integer]("year"), null)
    assertEquals(z3.getAs[Boolean]("invalidYearIgnored"), true)
    assertEquals(z3.getAs[Boolean]("disagreement"), false)
    val vs = CanonicalGraphJob.workYearViolations(ctx, wInfo).collect().toVector
    assertEquals(
      vs,
      Vector(
        IntegrityViolation(
          code = "RESOLVED_WORK_YEAR_INVALID_IGNORED",
          schemaVersion = 1,
          windowLabel = "all",
          entityIds = Vector(Sw5, RwZ3),
          detail =
            s"a member year of resolved work $RwZ3 lies outside 1000..9999 and was ignored " +
              s"($Sw5=999)",
          policyVersion = "spark-graph-v1",
          provenance = Provenance(
            SourceType.ScholarChain,
            Snap,
            Vector(Sw5, RwZ3),
            GraphRunId,
            1,
            Vector(
              SnapshotRef(SourceType.ScholarChain, HadoopLabel),
              SnapshotRef(SourceType.ScholarChain, ErLabel)
            ),
            Some("spark-graph-v1")
          )
        )
      )
    )
    assertEquals(OutputRows.violationErrors(vs.head), Vector.empty)
  }

  test("F1(e): a singleton whose only open decision is CONFLICT is SINGLETON_UNDECIDED") {
    val in = handBuilt(
      researchers = Seq(Row(Cat, "Cat Day", null, Vector(M5), Vector.empty[Row])),
      decisions = Seq(
        Row(MdCatOpen, M1, M5, "CONFLICT"),
        Row(MdBobCat, M2, M5, "REJECTED")
      )
    )
    val (info, singleOpen) = CanonicalGraphJob.researcherInfo(spark, in)
    val r = rows(info)
    assertEquals(r.size, 1)
    assertEquals(r.head.getAs[String]("identityStatus"), "SINGLETON_UNDECIDED")
    assertEquals(strs(r.head, "openDecisionIds"), Vector(MdCatOpen))
    val o = rows(singleOpen)
    assertEquals(o.size, 1)
    assertEquals(strs(o.head, "openOutcomes"), Vector("CONFLICT"))
  }

  test("F9: a team size that disagrees with the authorships gives one violation; max is used") {
    def ma(m: String, sw: String, authors: Int): Row =
      Row(m, sw, "OPENALEX", "w1:doi:10.1000/t", 1, authors, null)
    val in = handBuilt(
      resolvedWorks = Seq(rw(Sw1, RwZ, RwZ, Vector(Sw1)), rw(Sw2, RwZ2, RwZ2, Vector(Sw2))),
      teams = Seq(team(Sw1, 2019, 2), team(Sw2, 2019, 2)),
      mentionAuthorships = Seq(ma(M3, Sw1, 3), ma(M4, Sw1, 3), ma(M5, Sw2, 2))
    )
    val vs = CanonicalGraphJob.teamSizeDisagreements(ctx, in).collect().toVector
    assertEquals(
      vs,
      Vector(
        IntegrityViolation(
          code = "TEAM_SIZE_SOURCE_DISAGREEMENT",
          schemaVersion = 1,
          windowLabel = "all",
          entityIds = Vector(Sw1),
          detail = s"source work $Sw1: MentionTeam.authorCount 2, MentionAuthorship.authorCount " +
            "3..3; teamSize uses the maximum MentionAuthorship.authorCount, 3",
          policyVersion = "spark-graph-v1",
          provenance = Provenance(
            SourceType.ScholarChain,
            Snap,
            Vector(Sw1),
            GraphRunId,
            1,
            Vector(SnapshotRef(SourceType.ScholarChain, HadoopLabel)),
            Some("spark-graph-v1")
          )
        )
      )
    )
    assertEquals(OutputRows.violationErrors(vs.head), Vector.empty)
    val w = byId(rows(CanonicalGraphJob.workInfo(spark, ctx, in)), "resolvedWorkId")
    assertEquals(w(RwZ).getAs[Int]("teamSize"), 3)
    assertEquals(w(RwZ2).getAs[Int]("teamSize"), 2)
  }

  test("R2-2: invalid node and edge records, duplicate mention IDs and an undated work all fire") {
    val dblp = Row("DBLP", DblpSnap)
    val auBob = au(WorkA, M2, Bob)
    val in = handBuilt(
      resolvedWorks = Seq(rw(Sw5, RwZ3, RwZ3, Vector(Sw5))),
      teams = Seq(team(Sw5, null, 2)),
      // A blank display name: the researcher node fails the core validator.
      researchers = Seq(Row(Bob, "", null, Vector(M2), Vector(dblp))),
      // The same mention ID read twice (two origins).
      mentions = Seq(
        Row(M2, WorkA, 2, "Bob Ray", Vector.empty[String], dblp),
        Row(M2, WorkA, 2, "Bob Ray", Vector.empty[String], Oa)
      ),
      // A work ID that is not a stable ID: the AUTHORED edge fails the core validator.
      authorships = Seq(Row(auBob, "not-a-work", M2, Bob, 2, null, 1.0, Vector(dblp)))
    )
    val out = CanonicalGraphJob.run(spark, ctx, in)
    assertEquals(out.counters("nodes.researcher.invalid"), 1L)
    assertEquals(out.counters("nodes.researcher"), 0L)
    assertEquals(out.counters("edges.authored.invalid"), 1L)
    assertEquals(out.counters("edges.authored"), 0L)
    assertEquals(out.counters("violations.OUTPUT_RECORD_INVALID"), 2L)
    assertEquals(out.counters("authorMentions.duplicateIds"), 1L)
    assertEquals(out.counters("nodes.author-mention"), 1L)
    assertEquals(out.counters("works.undated"), 1L)
    assertEquals(out.minYear, None)
    val vs = violationsOf(out, "OUTPUT_RECORD_INVALID")
      .sortBy(_.getAs[String]("detail"))
    assertEquals(
      vs.map(_.getAs[String]("detail").takeWhile(_ != ':')),
      Vector("AUTHORED edge failed core validation", "Researcher node failed core validation")
    )
    // The AUTHORED edge ID is computable (ge1: hashes its inputs); its endpoint "not-a-work" is
    // not a stable ID, so only the ID and the researcher are named.
    val badEdge = StableIds
      .graphEdge(GraphEdgeType.Authored, Bob, "not-a-work", "spark-graph-v1", Seq(auBob))
      .fold(m => fail(m), identity)
    assertEquals(
      vs.map(v => strs(v, "entityIds")),
      Vector(IdEncoding.sortedDistinct(Seq(badEdge, Bob)), Vector(Bob))
    )
    assertEquals(
      vs.map(v => strs(v.getAs[Row]("provenance"), "sourceRecordIds")),
      Vector(Vector(auBob), Vector(Bob))
    )
  }

  test("F8: a violation that fails the core validator is rejected and fails the run") {
    val good = IntegrityViolation(
      "MENTION_WITHOUT_WORK",
      1,
      "all",
      Vector(M2, Bob),
      "fixture",
      "spark-graph-v1",
      ctx.provenance(Seq(M2), Seq(ctx.erSnapshot))
    )
    val bad = good.copy(code = "not a code")
    val (ok, rejects) =
      OutputRows.violationsFrame(spark, spark.sparkContext.parallelize(Seq(good, bad), 2))
    assertEquals(rows(ok).map(_.getAs[String]("code")), Vector("MENTION_WITHOUT_WORK"))
    assertEquals(rejects.count(), 1L)
    assertEquals(
      GraphRun.validatorRejections(Map("violations.rejectedByValidator" -> 0L)),
      Right(())
    )
    val f = GraphRun.validatorRejections(Map("violations.rejectedByValidator" -> 1L))
    assertEquals(
      f,
      Left(
        RunFailure(
          1,
          Vector("1 integrity-violation record(s) failed the core validator; nothing is published")
        )
      )
    )
  }
}
