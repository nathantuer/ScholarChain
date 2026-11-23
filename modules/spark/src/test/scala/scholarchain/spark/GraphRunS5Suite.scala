package scholarchain.spark

import java.nio.file.{Files as JFiles, Path}

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import org.apache.spark.sql.{Row, SparkSession}

import scholarchain.core.json.Json
import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.Validation

/**
 * Work order S5 through `GraphRun` over the synthetic tree: job 9's temporal rows (the window
 * boundary and absent researchers), job 10's summaries (stable `ss1:` IDs across two runs), job
 * 11's Neptune CSV and load manifests (every entry's hash, size and count match its file), the
 * Parquet schemas of the S5 tables against the core record fields, and the split-cap failure path
 * at run level (review R-S4-2 F1).
 */
class GraphRunS5Suite extends munit.FunSuite {

  import GraphFixtures.*

  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(8, "min")

  private var tmp: Path = scala.compiletime.uninitialized

  override def beforeAll(): Unit = tmp = JFiles.createTempDirectory("scholarchain-spark-s5-run-")

  override def afterAll(): Unit = if (tmp != null) deleteRecursively(tmp)

  private val SecondRun = "run1:00000000-0000-4000-8000-0000000000c4"

  private def args(t: Tree, config: Path, graphRun: String): Seq[String] = Seq(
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
    graphRun,
    "--started-at",
    "2026-11-21T00:00:00Z",
    "--config",
    config.toString,
    "--master",
    "local[2]"
  )

  private def fresh(name: String, partitions: Int = 4): (Tree, Path) = {
    val base = JFiles.createDirectories(tmp.resolve(name))
    val t = GraphFixtures.write(base, HadoopRun)
    val cfg = base.resolve("graph.conf")
    JFiles.writeString(
      cfg,
      ConfigText.replace("shuffle-partitions = 4", s"shuffle-partitions = $partitions")
    )
    (t, cfg)
  }

  /**
   * Test-only job 10 thresholds (review R-S5 finding 2, documented in SPARK.md §8j): the fixture's
   * headline community has 3 members (below the production minimum 5), and every fixture text is
   * longer than 50 code points (production threshold 2000), so the run reaches the community
   * summary and writes a text copy of every summary.
   */
  private val LowParams = SummariesJob.Params(minCommunitySize = 3L, textRefThreshold = 50)

  /** The numbers of a text, after removing stable IDs, window labels and quoted titles. */
  private def numbers(text: String): Vector[String] = {
    val noTitles = "\"[^\"]*(\"[^\"]*\"[^\"]*)*\"".r.replaceAllIn(text, " ")
    val noIds = "[a-z]+[0-9]*:[^\\s,;()]+".r.replaceAllIn(noTitles, " ")
    val noLabels = "w[0-9]{4}-[0-9]{4}".r.replaceAllIn(noIds, " ")
    "[0-9]+(\\.[0-9]+)?".r.findAllIn(noLabels).toVector
  }

  private def mapOf(r: Row, name: String): Map[String, String] =
    r.getAs[scala.collection.Map[String, String]](name).toMap

  private def strsOf(r: Row, name: String): Vector[String] =
    r.getAs[scala.collection.Seq[String]](name).toVector

  private def dir(t: Tree, fam: String, tpe: String, w: String, run: String): String =
    GraphLayout.dir(t.graphRoot, fam, tpe, w, run).fold(m => fail(m), identity)

  private def rowsOf(spark: SparkSession, uri: String): Vector[Row] =
    spark.read.parquet(uri).collectAsList().asScala.toVector

  private def sha(bytes: Array[Byte]): String =
    java.security.MessageDigest
      .getInstance("SHA-256")
      .digest(bytes)
      .map(b => f"${b & 0xff}%02x")
      .mkString

  test("R-S4-2 F1: the community split cap fails the run with exit 1; nothing is published") {
    val (t, cfg) = fresh("f1-split-cap")
    // Ann - Bob and Ann - Cat: label propagation gives every vertex Ann; the split over the two
    // same-label edges changes Bob's and Cat's labels in iteration 1, so a cap of 1 fails.
    GraphRun.execute(
      args(t, cfg, GraphRunId),
      new Configuration(),
      splitMaxIterations = Some(1)
    ) match {
      case Right(s) => fail(s"expected a failure, got: $s")
      case Left(f) =>
        assertEquals(f.code, 1)
        assertEquals(f.messages.size, 1)
        assert(
          f.messages.head.startsWith(
            "community split: connected components did not converge within 1 iterations " +
              "(components.max-iterations); "
          ),
          f.messages.head
        )
    }
    assertEquals(filesUnder(t.graphDir), Vector.empty)
  }

  test("jobs 9 to 11 end to end: temporal, summaries, Neptune CSV, load manifests") {
    // Run 1 with 2 shuffle partitions, run 2 with 8 (review R-FINAL-06 finding 3): the outputs of
    // jobs 9, 10 and 11 must be equal by content.
    val (t1, cfg1) = fresh("s5-run1", 2)
    val (t2, cfg2) = fresh("s5-run2", 8)
    def ok(t: Tree, cfg: Path, run: String) =
      GraphRun.execute(args(t, cfg, run), new Configuration(), summaryParams = LowParams) match {
        case Left(f) => fail(f.messages.mkString("; "))
        case Right(_) => ()
      }
    ok(t1, cfg1, GraphRunId)
    ok(t2, cfg2, SecondRun)
    val conf = new Configuration()
    val runDir = GraphLayout.runDir(t1.graphRoot, GraphRunId).toOption.get
    val cc = ujson.read(Files.readText(runDir + "reports/counters.json", conf))("counters")
    val m = Json
      .parse[RunManifest](Files.readText(runDir + "run-manifest.json", conf).stripSuffix("\n"))
      .fold(e => fail(e), identity)
    assertEquals(m.parameters("temporal.pairs"), "w2016-2020>w2021-2021")
    assertEquals(m.parameters("summaries.template-version"), "p6-summary-v1")
    assertEquals(m.parameters("export.dynamodb-key"), "researcherId,windowLabel")
    assertEquals(m.parameters("summaries.min-community-size"), "3")
    assertEquals(m.parameters("summaries.text-ref-threshold"), "50")
    assertEquals(m.parameters("config.shuffle-partitions"), "2")
    // Review R-S5R NIT 1 and work order S6 Part C: the split cap and the master's origin.
    assertEquals(m.parameters("components.split-max-iterations"), "default")
    assertEquals(m.parameters("arg.master"), "local[2]")
    assertEquals(m.parameters("spark.master"), "local[2]")
    assertEquals(m.parameters("spark.master.source"), "argument")
    assertEquals(
      m.parameters("temporal.membership-measures"),
      "COMPONENT_SIZE,COMMUNITY_SIZE,COMMUNITY_MEMBERSHIP_JACCARD,COMMUNITIES_CONNECTED"
    )
    // Job 9: Ann (both windows), Bob (w2016-2020 only), Cat (w2021-2021 only): 3 x 8 rows.
    assertEquals(cc("temporal.w2016-2020.w2021-2021.rows").num, 24.0)
    assertEquals(cc("temporal.invalidRecords").num, 0.0)
    // Work order S6 Part A: the same three researchers x 4 membership measures; Cat is absent
    // from w2016-2020, Bob from w2021-2021.
    Seq("COMPONENT_SIZE", "COMMUNITY_SIZE", "COMMUNITY_MEMBERSHIP_JACCARD", "COMMUNITIES_CONNECTED")
      .foreach(k => assertEquals(cc(s"temporalMembership.w2016-2020.w2021-2021.$k.rows").num, 3.0))
    assertEquals(cc("temporalMembership.w2016-2020.w2021-2021.absentFromWindow").num, 1.0)
    assertEquals(cc("temporalMembership.w2016-2020.w2021-2021.absentToWindow").num, 1.0)
    assertEquals(cc("temporalMembership.invalidRecords").num, 0.0)
    // Job 10 (headline w2019-2021): 3 researchers; one community of 3 (Ann, Bob, Cat; at the
    // test minimum 3); the works attaining M of the top researchers: WorkA and WorkW2; FOUND
    // paths: 1 + 1 + 3 + 3 over the four windows.
    assertEquals(cc("summaries.RESEARCHER").num, 3.0)
    assertEquals(cc("summaries.COMMUNITY").num, 1.0)
    assertEquals(cc("summaries.WORK").num, 2.0)
    assertEquals(cc("summaries.PATH").num, 8.0)
    // Topic T10001 (Graphs) is on WorkA and WorkW2: one topic summary.
    assertEquals(cc("summaries.TOPIC").num, 1.0)
    assertEquals(cc("summaries.invalidRecords").num, 0.0)
    assertEquals(cc("summaries.unbuilt").num, 0.0)
    // Every one of the 15 texts is over the test threshold of 50 code points: 15 copies.
    assertEquals(cc("summaries.withTextRef").num, 15.0)
    assertEquals(cc("summaries.textFiles").num, 15.0)
    assertEquals(cc("context.violations.rejectedByValidator").num, 0.0)
    // Review R-S5 finding 6: nothing jobs 9 and 10 persisted is left after their release.
    assertEquals(cc("context.cache.leftoverAfterRelease").num, 0.0)
    // Job 11: 3 researcher vertices, 5 AUTHORED, 6 COAUTHORED_WITH (every window: 1 in
    // w2016-2020, 1 in w2021-2021, 2 in w2019-2021, 2 in w2015-2021).
    assertEquals(cc("export.neptune.edges-coauthored-with.records").num, 6.0)
    assertEquals(cc("export.neptune.vertices-researcher.records").num, 3.0)
    assertEquals(cc("export.neptune.edges-authored.records").num, 5.0)

    val spark = SparkSessions.local("local[2]", "s5-readback", 2, tmp.resolve("cp-rb").toString)
    try {
      // ---- Job 9 rows: the window boundary (WorkA 2019 in w2016-2020, WorkW2 2021 in
      // w2021-2021) and absent researchers.
      val temporal = rowsOf(spark, dir(t1, "metrics", "temporal", "w2021-2021", GraphRunId))
      def tv(r: String, metric: String) = temporal
        .find(x => x.getAs[String]("researcherId") == r && x.getAs[String]("metric") == metric)
        .map(x =>
          (
            Option(x.getAs[java.lang.Double]("fromValue")).map(_.doubleValue),
            Option(x.getAs[java.lang.Double]("toValue")).map(_.doubleValue),
            Option(x.getAs[java.lang.Double]("delta")).map(_.doubleValue)
          )
        )
        .get
      assertEquals(tv(Ann, "PUBLICATION_COUNT"), (Some(1.0), Some(1.0), Some(0.0)))
      assertEquals(tv(Bob, "PUBLICATION_COUNT"), (Some(1.0), None, None))
      assertEquals(tv(Cat, "PUBLICATION_COUNT"), (None, Some(1.0), None))
      assertEquals(tv(Ann, "DISTINCT_COAUTHOR_COUNT"), (Some(1.0), Some(1.0), Some(0.0)))
      // ---- Job 9 membership rows (S6 Part A): Ann's Jaccard equals core's reference over the
      // written community member sets; the sizes are the row's values.
      val membership =
        rowsOf(spark, dir(t1, "metrics", "temporal-membership", "w2021-2021", GraphRunId))
      assertEquals(membership.size, 12)
      def commSet(w: String, r: String): Set[String] = {
        val cs = rowsOf(spark, dir(t1, "metrics", "communities", w, GraphRunId))
        val id = cs.find(_.getAs[String]("researcherId") == r).get.getAs[String]("communityId")
        cs.filter(_.getAs[String]("communityId") == id).map(_.getAs[String]("researcherId")).toSet
      }
      val (sa, sb) = (commSet("w2016-2020", Ann), commSet("w2021-2021", Ann))
      val annJ = membership
        .find(x =>
          x.getAs[String]("researcherId") == Ann &&
            x.getAs[String]("measure") == "COMMUNITY_MEMBERSHIP_JACCARD"
        )
        .get
      assertEquals(
        Option(annJ.getAs[java.lang.Double]("overlap")).map(_.doubleValue),
        TemporalMembership.jaccard(Ann, sa, sb).toOption
      )
      assertEquals(annJ.getAs[java.lang.Double]("fromValue").doubleValue, sa.size.toDouble)
      assertEquals(annJ.getAs[java.lang.Double]("toValue").doubleValue, sb.size.toDouble)
      val bobJ = membership
        .find(x =>
          x.getAs[String]("researcherId") == Bob &&
            x.getAs[String]("measure") == "COMMUNITY_MEMBERSHIP_JACCARD"
        )
        .get
      assertEquals(bobJ.getAs[java.lang.Double]("overlap"), null)
      assertEquals(bobJ.getAs[java.lang.Double]("toValue"), null)
      membership.foreach(x =>
        assert(x.getAs[String]("comparabilityNote").endsWith(TemporalJob.CommunityTail.trim))
      )
      assertEquals(
        spark.read
          .parquet(dir(t1, "metrics", "temporal-membership", "w2021-2021", GraphRunId))
          .schema
          .fields
          .map(f => f.name -> f.dataType.simpleString)
          .toVector,
        TemporalJob.MembershipSchema.fields.map(f => f.name -> f.dataType.simpleString).toVector
      )
      // ---- Parquet schemas equal the core mapping (§6.7): the record's JSON fields in order.
      def fieldsOf[A: upickle.default.Writer](a: A): Vector[String] =
        upickle.default.writeJs(a).obj.keys.toVector
      val tSchema =
        spark.read.parquet(dir(t1, "metrics", "temporal", "w2021-2021", GraphRunId)).schema
      val tc = TemporalChange(
        Ann,
        1,
        "w2016-2020",
        "w2021-2021",
        CollaborationMetric.Coreness,
        None,
        None,
        None,
        "n",
        "p",
        Provenance(SourceType.ScholarChain, "s", Vector.empty, GraphRunId, 1, Vector.empty, None)
      )
      assertEquals(tSchema.fieldNames.toVector, fieldsOf(tc))
      assertEquals(
        tSchema.fields.map(f => f.name -> f.dataType.simpleString).toVector,
        TemporalJob.TemporalSchema.fields.map(f => f.name -> f.dataType.simpleString).toVector
      )
      assertEquals(tSchema("metric").dataType.simpleString, "string")
      assertEquals(tSchema("fromValue").dataType.simpleString, "double")
      val sDir = dir(t1, "semantic-summaries", "researcher", "w2019-2021", GraphRunId)
      val sSchema = spark.read.parquet(sDir).schema
      val ss = SemanticSummary(
        "ss1:x",
        1,
        "w",
        SummarySubjectType.Researcher,
        Ann,
        "t",
        None,
        Vector.empty,
        Map.empty,
        "v",
        "p",
        tc.provenance
      )
      assertEquals(sSchema.fieldNames.toVector, fieldsOf(ss))
      assertEquals(sSchema("evidenceIds").dataType.simpleString, "array<string>")
      assertEquals(sSchema("metricsUsed").dataType.simpleString, "map<string,string>")
      // ---- Job 10: every summary validates; IDs are equal across the two runs.
      def summaries(t: Tree, run: String): Vector[Row] =
        Vector("researcher", "community", "work", "topic").flatMap(tp =>
          rowsOf(spark, dir(t, "semantic-summaries", tp, "w2019-2021", run))
        ) ++ Vector("w2016-2020", "w2021-2021", "w2019-2021", "w2015-2021").flatMap(w =>
          rowsOf(spark, dir(t, "semantic-summaries", "path", w, run))
        )
      val s1 = summaries(t1, GraphRunId)
      val s2 = summaries(t2, SecondRun)
      assertEquals(s1.size, 3 + 1 + 2 + 1 + 8)
      // Equal by content across the runs (and so across 2 and 8 shuffle partitions); textRef
      // differs only by the graph root and the run label.
      def content(rs: Vector[Row]) =
        rs.map(r =>
          (
            r.getAs[String]("summaryId"),
            r.getAs[String]("text"),
            strsOf(r, "evidenceIds").mkString(","),
            mapOf(r, "metricsUsed").toVector.sorted.mkString(",")
          )
        ).sorted
      assertEquals(content(s1), content(s2))
      val catText = s1
        .find(r => r.getAs[String]("subjectId") == Cat)
        .get
        .getAs[String]("text")
      assert(
        catText.startsWith(
          s"Researcher Cat Day ($Cat) in window w2019-2021: 1 publication, 1 distinct coauthor, " +
            "1 coauthor occurrence"
        ),
        catText
      )
      assert(catText.contains("Identity status SINGLETON_UNDECIDED"), catText)
      assert(
        catText.contains(
          s"Top coauthors by joint publications: Ann Lee ($Ann), 1 joint publication, 2021 to 2021."
        ),
        catText
      )

      // ---- Parse-back against the written tables (review R-S5 finding 2).
      val hw = "w2019-2021"
      val metricsRows =
        rowsOf(spark, dir(t1, "metrics", "researcher-collaboration", hw, GraphRunId))
      val commRows = rowsOf(spark, dir(t1, "metrics", "communities", hw, GraphRunId))
      val crossRows = rowsOf(spark, dir(t1, "metrics", "cross-community-edges", hw, GraphRunId))
      val edgeRows = rowsOf(spark, dir(t1, "edges", "coauthored-with", hw, GraphRunId))
      val workNodes = rowsOf(spark, dir(t1, "nodes", "work", "all", GraphRunId))
      val hasTopic = rowsOf(spark, dir(t1, "edges", "has-topic", "all", GraphRunId))
      val tableYears: Set[String] =
        (edgeRows.flatMap(e =>
          Seq("firstCollaborationYear", "lastCollaborationYear").flatMap(mapOf(e, "properties").get)
        ) ++ workNodes.flatMap(w => mapOf(w, "properties").get("year"))).toSet
      def numeric(mu: Map[String, String]): Set[String] =
        mu.values.flatMap(_.toDoubleOption).map(SummariesJob.num).toSet
      def ofType(tp: String) = s1.filter(_.getAs[String]("subjectType") == tp)
      // Researchers: metricsUsed equals the written row; every number of the text is a written
      // value (metricsUsed) or a year of a written edge or work node.
      assertEquals(ofType("RESEARCHER").size, 3)
      ofType("RESEARCHER").foreach { s =>
        val id = s.getAs[String]("subjectId")
        val mu = mapOf(s, "metricsUsed")
        val mr = metricsRows.find(_.getAs[String]("researcherId") == id).get
        Seq(
          "publicationCount",
          "distinctCoauthorCount",
          "totalCoauthorOccurrences",
          "maximumCoauthorsOnOnePaper",
          "ambiguousCoauthorLinks"
        ).foreach(k => assertEquals(mu(k), mr.getAs[Long](k).toString, s"$id $k"))
        Seq("averageCoauthorsPerPaper", "weightedDegree").foreach(k =>
          assertEquals(mu(k), mr.getAs[Double](k).toString, s"$id $k")
        )
        assertEquals(mu("identityStatus"), mr.getAs[String]("identityStatus"))
        assertEquals(mu("componentId"), mr.getAs[String]("componentId"))
        val cr = commRows.find(_.getAs[String]("researcherId") == id).get
        assertEquals(mu("communityId"), cr.getAs[String]("communityId"))
        assertEquals(mu("communitySize"), cr.getAs[Long]("communitySize").toString)
        val text = s.getAs[String]("text")
        val allowed = numeric(mu) ++ tableYears
        assertEquals(numbers(text).filterNot(allowed.contains), Vector.empty, text)
      }
      // The community: its aggregates recomputed from the written cross-community-edges table.
      val comm = ofType("COMMUNITY").head
      val cid = comm.getAs[String]("subjectId")
      val cmu = mapOf(comm, "metricsUsed")
      val crossOf = crossRows.filter(r =>
        r.getAs[String]("communityA") == cid || r.getAs[String]("communityB") == cid
      )
      assertEquals(cmu("crossCommunities"), crossOf.size.toString)
      assertEquals(
        cmu("crossJointPublications"),
        crossOf.map(_.getAs[Long]("jointPublicationCount")).sum.toString
      )
      assertEquals(
        cmu("communitySize"),
        commRows.count(_.getAs[String]("communityId") == cid).toString
      )
      assertEquals(cmu("communitySize"), "3")
      assert(cmu("crossCommunities.source").startsWith(s"metrics/type=cross-community-edges/"))
      assertEquals(
        strsOf(comm, "evidenceIds").toSet,
        Set(cid, Ann, Bob, Cat) ++ crossOf.flatMap(r =>
          Seq(r.getAs[String]("communityA"), r.getAs[String]("communityB"))
        )
      )
      assertEquals(
        numbers(comm.getAs[String]("text")).filterNot(numeric(cmu).contains),
        Vector.empty
      )
      // The topic: its work count recomputed from the written has-topic edges and work nodes.
      val topic = ofType("TOPIC").head
      val dated =
        workNodes
          .filter(w => mapOf(w, "properties").contains("year"))
          .map(_.getAs[String]("nodeId"))
      val counted = hasTopic.filter(e =>
        e.getAs[String]("toId") == topic.getAs[String]("subjectId") &&
          dated.contains(e.getAs[String]("fromId"))
      )
      assertEquals(counted.size, 2)
      assertEquals(mapOf(topic, "metricsUsed")("workCount"), counted.size.toString)
      assertEquals(
        strsOf(topic, "evidenceIds").toSet,
        Set(topic.getAs[String]("subjectId")) ++ counted.map(_.getAs[String]("fromId")) ++
          counted.map(_.getAs[String]("edgeId"))
      )

      // ---- Long texts through GraphRun: every textRef resolves to a copy holding the text.
      s1.foreach { s =>
        val ref = Option(s.getAs[String]("textRef")).getOrElse(fail("no textRef"))
        assert(ref.startsWith(t1.graphRoot), ref)
        assert(ref.contains("/semantic-summaries/type=summary-text/window="), ref)
        assertEquals(JFiles.readString(Path.of(new java.net.URI(ref))), s.getAs[String]("text"))
      }

      // ---- Job 11: every manifest validates and every entry matches its file.
      def manifestOf(t: Tree, run: String, tp: String): LoadManifest =
        Json
          .parse[LoadManifest](
            Files
              .readText(dir(t, "load-manifests", tp, "all", run) + "load-manifest.json", conf)
              .stripSuffix("\n")
          )
          .fold(e => fail(e), identity)
      val targets = Vector("neptune", "dynamodb", "s3-vectors", "s3")
      targets.foreach { tp =>
        val lm = manifestOf(t1, GraphRunId, tp)
        assertEquals(Validation.errors(lm), Vector.empty, tp)
        assertEquals(lm.runId, GraphRunId)
        assert(lm.files.nonEmpty, tp)
        lm.files.foreach { f =>
          val p = Path.of(new java.net.URI(f.path))
          val bytes = JFiles.readAllBytes(p)
          assertEquals(f.bytes, bytes.length.toLong, f.path)
          assertEquals(f.sha256, sha(bytes), f.path)
          val records =
            if (f.path.endsWith(".parquet")) spark.read.parquet(f.path).count()
            else if (f.path.endsWith(".csv"))
              ExportJob.csvRecords(new java.io.ByteArrayInputStream(bytes))
            else 1L
          assertEquals(f.records, records, f.path)
        }
        tp match {
          case "neptune" =>
            assertEquals(lm.format, "neptune-gremlin-csv")
            assert(lm.files.forall(_.path.endsWith(".csv")))
            assertEquals(
              lm.files.filter(_.path.contains("/vertices-researcher/")).map(_.records).sum,
              3L
            )
          case "dynamodb" =>
            assertEquals(lm.schemaVersions, Map("ResearcherMetricsV2" -> 2))
            assert(lm.files.forall(_.path.contains("/type=researcher-collaboration/")))
          case "s3-vectors" =>
            assertEquals(lm.schemaVersions, Map("SemanticSummary" -> 1))
            // The 15 text copies are listed, each with its summary's textRef as path.
            val txt = lm.files.filter(_.path.endsWith(".txt"))
            assertEquals(txt.size, 15)
            assertEquals(txt.map(_.path).toSet, s1.map(_.getAs[String]("textRef")).toSet)
          case _ =>
            assertEquals(lm.schemaVersions("TemporalChange"), 1)
            assertEquals(lm.schemaVersions("TemporalMembershipChange"), 1)
            assert(lm.files.exists(_.path.contains("/metrics/type=temporal-membership/")))
            assertEquals(lm.schemaVersions("ResearcherMetricsV2"), 2)
            // Review R-S5 finding 4: the max-team-works table (target of maxTeamWorksRef) is
            // listed, one folder per window of the run.
            assertEquals(lm.schemaVersions("spark:MaxTeamWorks"), 1)
            val mtw = lm.files.filter(_.path.contains("/intermediate/max-team-works/window="))
            assertEquals(
              mtw.map(f => f.path.split("/window=")(1).takeWhile(_ != '/')).toSet,
              Set("w2016-2020", "w2021-2021", "w2019-2021", "w2015-2021")
            )
            assert(mtw.forall(_.path.endsWith(".parquet")))
            // No researcher of the fixture has more than 20 works attaining M: no rows.
            assertEquals(mtw.map(_.records).sum, 0L)
        }
      }
      // The Neptune researcher file: header and Ann's row.
      val csvDir = dir(t1, "exports", "neptune-csv", "all", GraphRunId) + "vertices-researcher/"
      val csv = Files
        .fileNames(csvDir, conf)
        .filter(_.endsWith(".csv"))
        .map(n => Files.readText(csvDir + n, conf))
      assert(csv.forall(_.startsWith(NeptuneCsv.ResearcherVertexHeader.mkString(",") + "\r\n")))
      assert(csv.exists(_.contains(s"$Ann,Researcher,Ann Lee,CLUSTERED,3,")), csv.mkString)

      // ---- Partition independence (review R-FINAL-06 finding 3): 2 against 8 partitions.
      def temporalOf(t: Tree, run: String) =
        rowsOf(spark, dir(t, "metrics", "temporal", "w2021-2021", run))
          .map(r =>
            Seq("researcherId", "fromWindow", "toWindow", "metric", "fromValue", "toValue", "delta")
              .map(k => String.valueOf(r.getAs[Any](k)))
              .mkString("|") + "|" + r.getAs[String]("comparabilityNote")
          )
          .sorted
      assertEquals(temporalOf(t1, GraphRunId).size, 24)
      assertEquals(temporalOf(t1, GraphRunId), temporalOf(t2, SecondRun))
      def membershipOf(t: Tree, run: String) =
        rowsOf(spark, dir(t, "metrics", "temporal-membership", "w2021-2021", run))
          .map(r =>
            Seq("researcherId", "measure", "fromValue", "toValue", "delta", "overlap")
              .map(k => String.valueOf(r.getAs[Any](k)))
              .mkString("|") + "|" + r.getAs[String]("comparabilityNote")
          )
          .sorted
      assertEquals(membershipOf(t1, GraphRunId).size, 12)
      assertEquals(membershipOf(t1, GraphRunId), membershipOf(t2, SecondRun))
      def csvRows(t: Tree, run: String): Map[String, Vector[String]] =
        ExportJob.Specs.map { s =>
          val d = dir(t, "exports", "neptune-csv", "all", run) + s.name + "/"
          s.name -> Files
            .fileNames(d, conf)
            .filter(_.endsWith(".csv"))
            .flatMap(n => Files.readText(d + n, conf).split("\r\n").toVector.drop(1))
            .map(
              _.replace(t.graphRoot, "ROOT")
                .replace(run, "RUN")
                .replace("run-" + run.stripPrefix("run1:"), "RUN-LABEL")
            )
            .sorted
        }.toMap
      val c1 = csvRows(t1, GraphRunId)
      assertEquals(c1("edges-coauthored-with").size, 6)
      assertEquals(c1, csvRows(t2, SecondRun))
      targets.foreach { tp =>
        val a = manifestOf(t1, GraphRunId, tp)
        val b = manifestOf(t2, SecondRun, tp)
        assertEquals(a.files.map(_.records).sum, b.files.map(_.records).sum, tp)
        assertEquals(a.schemaVersions, b.schemaVersions, tp)
      }
      // The number of Neptune files follows the partition count: 10 file sets x 2 and x 8.
      assertEquals(manifestOf(t1, GraphRunId, "neptune").files.size, 20)
      assertEquals(manifestOf(t2, SecondRun, "neptune").files.size, 80)
    } finally spark.stop()
  }
}
