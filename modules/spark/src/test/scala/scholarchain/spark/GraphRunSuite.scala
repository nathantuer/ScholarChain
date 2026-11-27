package scholarchain.spark

import java.nio.file.{Files as JFiles, Path}

import org.apache.hadoop.conf.Configuration

import scholarchain.core.json.Json
import scholarchain.core.layout.{CuratedLayout, GraphLayout, ResolutionLayout, RunCompletion}
import scholarchain.core.model.{RunManifest, TimeWindow}
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given

/**
 * Work order S1 item 6: arguments and configuration, input validation (a missing `_SUCCESS`, a bad
 * marker, a mismatched Hadoop run ID, a missing folder: each fails with exit 1 and no output under
 * the graph root), and an end-to-end local run of `GraphRun` over the synthetic tree, producing the
 * layout, manifest, counters, stage report, plans and marker.
 */
class GraphRunSuite extends munit.FunSuite {

  import GraphFixtures.*

  // Full local Spark runs: MUnit's default 30 s per test is too close (S1R check failure).
  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(5, "min")

  private val Label = "run-00000000-0000-4000-8000-0000000000c3"

  private var tmp: Path = scala.compiletime.uninitialized

  override def beforeAll(): Unit = tmp = JFiles.createTempDirectory("scholarchain-spark-s1-run-")

  override def afterAll(): Unit = if (tmp != null) deleteRecursively(tmp)

  private def args(t: Tree, config: Path, hadoopRun: String = HadoopRun): Seq[String] = Seq(
    "--curated-root",
    t.curatedRoot,
    "--hadoop-run",
    hadoopRun,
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
    config.toString,
    "--master",
    "local[2]"
  )

  private def fresh(
      name: String,
      erParentRun: String = HadoopRun,
      hadoopPolicies: Option[Map[String, String]] = None,
      erPolicies: Option[Map[String, String]] = None
  ): (Tree, Path) = {
    val base = JFiles.createDirectories(tmp.resolve(name))
    val t = (hadoopPolicies, erPolicies) match {
      case (Some(h), _) => GraphFixtures.write(base, erParentRun, hadoopPolicies = h)
      case (_, Some(e)) => GraphFixtures.write(base, erParentRun, erPolicies = e)
      case _ => GraphFixtures.write(base, erParentRun)
    }
    val cfg = base.resolve("graph.conf")
    JFiles.writeString(cfg, ConfigText)
    (t, cfg)
  }

  /**
   * Runs GraphRun, expects exit 1 with a failure message containing `expected` (review R-S1-2
   * R2-5(b)), and no file under the graph root.
   */
  private def assertFailsWithoutOutput(
      t: Tree,
      cfg: Path,
      expected: String,
      hadoopRun: String = HadoopRun
  ): Unit = {
    GraphRun.execute(args(t, cfg, hadoopRun), new Configuration()) match {
      case Right(s) => fail(s"expected a failure, got: $s")
      case Left(f) =>
        assertEquals(f.code, 1)
        assert(f.messages.exists(_.contains(expected)), f.messages.mkString("\n"))
    }
    assertEquals(
      filesUnder(t.graphDir),
      Vector.empty,
      "nothing may be written under the graph root"
    )
  }

  test("arguments: a missing argument is a usage error (exit 2)") {
    assertEquals(GraphRun.run(Seq("--curated-root", "file:///x"), new Configuration()), 2)
    val e = GraphRunArgs.parse(Seq("--curated-root", "file:///x")).left.getOrElse(Vector.empty)
    assert(e.exists(_.contains("missing required argument --hadoop-run")), e.mkString("\n"))
  }

  test("configuration: HOCON and JSON parse; a window cut other than D6-4 is rejected") {
    val c = GraphRunConfig.parse(ConfigText).fold(es => fail(es.mkString), identity)
    assertEquals(c.shufflePartitions, 4)
    assertEquals(c.maxListedWorks, 20)
    assert(c.queryWindow)
    val json =
      """{"scholarchain":{"graph":{"windows":{"first-end":2015,"second-start":2016,"second-end":2020,
        |"third-start":2021,"query-window":false},"shuffle-partitions":8,"checkpoint-interval":3,
        |"paths":{"max-hops":5,"max-sources":10,"sampled-sources":4,"benchmark-pairs":"file:///p"},
        |"communities":{"label-propagation-iterations":7},"metrics":{"max-listed-works":20}}}}""".stripMargin
    val j = GraphRunConfig.parse(json).fold(es => fail(es.mkString), identity)
    assertEquals((j.shufflePartitions, j.queryWindow, j.maxHops), (8, false, 5))
    val bad = GraphRunConfig.parse(ConfigText.replace("first-end = 2015", "first-end = 2014"))
    assert(bad.left.exists(_.exists(_.contains("first cut must be 2015/2016"))), bad.toString)
  }

  test("input validation: a missing _SUCCESS fails with no output") {
    val (t, cfg) = fresh("no-success")
    val dir = Path.of(
      new java.net.URI(
        CuratedLayout
          .derived(t.curatedRoot, CuratedLayout.RecordTypes.MentionTeams, HadoopRun)
          .toOption
          .get
      )
    )
    JFiles.delete(dir.resolve("_SUCCESS"))
    assertFailsWithoutOutput(t, cfg, "_SUCCESS")
    val d = InputDiscovery.discover(t.curatedRoot, HadoopRun, t.erRoot, ErRun, new Configuration())
    assert(d.left.exists(_.exists(_.contains("_SUCCESS"))), d.toString)
  }

  test("input validation: an entity-resolution folder that no longer matches its marker fails") {
    val (t, cfg) = fresh("bad-marker")
    val f = t.erRunDir.resolve("summary.json")
    JFiles.writeString(f, "{\"changed\":true}\n")
    assertFailsWithoutOutput(
      t,
      cfg,
      "input discovery: entity-resolution run folder does not verify against its marker"
    )
    val d = InputDiscovery.discover(t.curatedRoot, HadoopRun, t.erRoot, ErRun, new Configuration())
    assert(d.left.exists(_.exists(_.contains("does not verify against its marker"))), d.toString)
  }

  test("input validation: an invalid marker fails") {
    val (t, cfg) = fresh("invalid-marker")
    JFiles.writeString(t.erRunDir.resolve(RunCompletion.FileName), "{}\n")
    assertFailsWithoutOutput(t, cfg, "input discovery: entity-resolution run marker")
  }

  test("input validation: an entity-resolution run of another Hadoop run fails") {
    val other = "run1:00000000-0000-4000-8000-0000000000d4"
    val (t, cfg) = fresh("mismatched-run", erParentRun = other)
    assertFailsWithoutOutput(t, cfg, "does not record the Hadoop run")
    val d = InputDiscovery.discover(t.curatedRoot, HadoopRun, t.erRoot, ErRun, new Configuration())
    assert(d.left.exists(_.exists(_.contains("does not record the Hadoop run"))), d.toString)
  }

  test("input validation: a missing required folder fails") {
    val (t, cfg) = fresh("missing-folder")
    deleteRecursively(
      Path.of(new java.net.URI(ResolutionLayout.dir(t.erRoot, ErRun, "authorships").toOption.get))
    )
    writeErMarker(t.erRunDir)
    assertFailsWithoutOutput(t, cfg, "input discovery: required input folder is missing")
    val d = InputDiscovery.discover(t.curatedRoot, HadoopRun, t.erRoot, ErRun, new Configuration())
    assert(d.left.exists(_.exists(_.contains("required input folder is missing"))), d.toString)
  }

  test("input validation: an invalid input line stops the run with exit 1 and no output") {
    val (t, cfg) = fresh("invalid-line")
    val topicsDir = Path.of(
      new java.net.URI(
        CuratedLayout
          .sourceNormalized(
            t.curatedRoot,
            CuratedLayout.RecordTypes.Topics,
            scholarchain.core.model.SourceType.OpenAlex,
            OaSnap,
            HadoopRun
          )
          .toOption
          .get
      )
    )
    val bos = new java.io.ByteArrayOutputStream()
    val gz = new java.util.zip.GZIPOutputStream(bos)
    gz.write("{\"topicId\": 1}\n".getBytes("UTF-8"))
    gz.close()
    JFiles.write(topicsDir.resolve("part-r-00001.jsonl.gz"), bos.toByteArray)
    // Discovery passes (the folder is complete); the reader finds the invalid line.
    assert(
      InputDiscovery
        .discover(t.curatedRoot, HadoopRun, t.erRoot, ErRun, new Configuration())
        .isRight
    )
    assertFailsWithoutOutput(t, cfg, "input topics: 1 invalid record(s); first: ")
    // The run's work folder (checkpoint directory, staging) is removed on failure (F6).
    assert(!JFiles.exists(t.graphDir.resolve("_work").resolve(s"run=$Label")))
  }

  test("input validation: a wrong policy version in the Hadoop run manifest fails") {
    val (t, cfg) =
      fresh("hadoop-policy", hadoopPolicies = Some(Map("curated-layout" -> "curated-layout-v0")))
    assertFailsWithoutOutput(
      t,
      cfg,
      "input discovery: Hadoop run manifest policy version 'curated-layout' is 'curated-layout-v0'"
    )
    val d = InputDiscovery.discover(t.curatedRoot, HadoopRun, t.erRoot, ErRun, new Configuration())
    assertEquals(
      d.left.toOption.get,
      Vector(
        "Hadoop run manifest policy version 'curated-layout' is 'curated-layout-v0', " +
          "expected 'curated-layout-v1'"
      )
    )
  }

  test("input validation: a wrong policy version in the entity-resolution run manifest fails") {
    val (t, cfg) = fresh(
      "er-policy",
      erPolicies = Some(
        InputDiscovery.ExpectedErPolicyVersions ++ Map(
          "resolved-works" -> "er-resolved-works-v0",
          "scoring" -> "er-v1"
        )
      )
    )
    assertFailsWithoutOutput(t, cfg, "policy version 'resolved-works' is 'er-resolved-works-v0'")
    val d = InputDiscovery.discover(t.curatedRoot, HadoopRun, t.erRoot, ErRun, new Configuration())
    assert(
      d.left.exists(
        _.exists(
          _.contains(
            "policy version 'resolved-works' is 'er-resolved-works-v0', expected " +
              "'er-resolved-works-v1'"
          )
        )
      ),
      d.toString
    )
  }

  test("SP11-1 (G11-1): output under the superseded er-cluster-v1 is refused, fail closed") {
    assertEquals(InputDiscovery.ExpectedErPolicyVersions("cluster"), "er-cluster-v2")
    val (t, cfg) = fresh(
      "er-cluster-v1",
      erPolicies = Some(
        InputDiscovery.ExpectedErPolicyVersions ++ Map(
          "cluster" -> "er-cluster-v1",
          "scoring" -> "er-v1"
        )
      )
    )
    assertFailsWithoutOutput(t, cfg, "policy version 'cluster' is 'er-cluster-v1'")
    val d = InputDiscovery.discover(t.curatedRoot, HadoopRun, t.erRoot, ErRun, new Configuration())
    assertEquals(
      d.left.toOption.get,
      Vector("policy version 'cluster' is 'er-cluster-v1', expected 'er-cluster-v2'")
    )
  }

  test("SP11-1 (G11-2): a present adjudication-mapping must be er-adjudication-map-v2") {
    val v1 = fresh(
      "er-adjudication-map-v1",
      erPolicies = Some(
        InputDiscovery.ExpectedErPolicyVersions ++ Map(
          "adjudication-mapping" -> "er-adjudication-map-v1",
          "scoring" -> "er-v1"
        )
      )
    )
    assertFailsWithoutOutput(
      v1._1,
      v1._2,
      "policy version 'adjudication-mapping' is 'er-adjudication-map-v1'"
    )
    val d1 =
      InputDiscovery.discover(
        v1._1.curatedRoot,
        HadoopRun,
        v1._1.erRoot,
        ErRun,
        new Configuration()
      )
    assertEquals(
      d1.left.toOption.get,
      Vector(
        "policy version 'adjudication-mapping' is 'er-adjudication-map-v1', expected " +
          "'er-adjudication-map-v2'"
      )
    )
    // The current label is accepted; a run without adjudication (no key) is accepted too (the
    // default fixture, used by every end-to-end test).
    val (t2, _) = fresh(
      "er-adjudication-map-v2",
      erPolicies = Some(
        InputDiscovery.ExpectedErPolicyVersions ++ Map(
          "adjudication-mapping" -> "er-adjudication-map-v2",
          "scoring" -> "er-v1"
        )
      )
    )
    val d2 =
      InputDiscovery.discover(t2.curatedRoot, HadoopRun, t2.erRoot, ErRun, new Configuration())
    assert(d2.isRight, d2.toString)
    val (t3, _) = fresh("er-adjudication-absent")
    val d3 =
      InputDiscovery.discover(t3.curatedRoot, HadoopRun, t3.erRoot, ErRun, new Configuration())
    assert(d3.isRight, d3.toString)
  }

  test("SP11-1 F6: paths.max-hops is bounded by MaxMaxHops (50)") {
    assertEquals(GraphRunConfig.MaxMaxHops, 50)
    val ok = GraphRunConfig.parse(ConfigText.replace("max-hops = 4", "max-hops = 50"))
    assertEquals(ok.map(_.maxHops), Right(50))
    val bad = GraphRunConfig.parse(ConfigText.replace("max-hops = 4", "max-hops = 51"))
    assertEquals(bad.left.toOption.get, Vector("paths.max-hops must be at most 50, got 51"))
    val huge = GraphRunConfig.parse(ConfigText.replace("max-hops = 4", "max-hops = 500"))
    assert(
      huge.left.exists(_.contains("paths.max-hops must be at most 50, got 500")),
      huge.toString
    )
  }

  test("SP11-1 F3: a benchmark file over the byte cap fails closed before it is read") {
    val dir = JFiles.createDirectories(tmp.resolve("f3-bytes"))
    val pairs = dir.resolve("pairs.txt")
    val text = s"$Ann $Bob\n"
    JFiles.writeString(pairs, text)
    val bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong
    val cfg = GraphRunConfig
      .parse(
        ConfigText.replace("benchmark-pairs = \"default\"", s"benchmark-pairs = \"${pairs.toUri}\"")
      )
      .fold(es => fail(es.mkString), identity)
    val conf = new Configuration()
    // Exactly at a configured cap: read and parsed.
    val at = GraphRun.benchmarkPairs(cfg, conf, maxBytes = bytes)
    assertEquals(at.map(_.pairs.map(_.size)), Right(Some(1)))
    // One byte over a small configured cap: refused with the typed paths.benchmark-pairs error.
    val over = GraphRun.benchmarkPairs(cfg, conf, maxBytes = bytes - 1)
    assertEquals(
      over.left.toOption.get,
      Vector(
        s"paths.benchmark-pairs: '${pairs.toUri}' is too large: $bytes bytes exceed the limit " +
          s"of ${bytes - 1} bytes"
      )
    )
    assertEquals(PathsJob.MaxBenchmarkBytes, 8L * 1024 * 1024)
  }

  test("SP11-1 F3: GraphRun refuses an oversize benchmark file (default cap) with no output") {
    val (t, _) = fresh("f3-oversize")
    val pairs = tmp.resolve("f3-oversize").resolve("pairs.txt")
    // A sparse file one byte over the default cap. Its bytes are zeros: if it were read, the
    // parser would report a malformed line instead of the size error.
    val raf = new java.io.RandomAccessFile(pairs.toFile, "rw")
    try raf.setLength(PathsJob.MaxBenchmarkBytes + 1)
    finally raf.close()
    val cfg = tmp.resolve("f3-oversize").resolve("bench.conf")
    JFiles.writeString(
      cfg,
      ConfigText.replace("benchmark-pairs = \"default\"", s"benchmark-pairs = \"${pairs.toUri}\"")
    )
    GraphRun.execute(args(t, cfg), new Configuration()) match {
      case Right(s) => fail(s"expected a failure, got: $s")
      case Left(f) =>
        assertEquals(f.code, 1)
        assertEquals(
          f.messages,
          Vector(
            s"paths.benchmark-pairs: '${pairs.toUri}' is too large: ${PathsJob.MaxBenchmarkBytes + 1} " +
              s"bytes exceed the limit of ${PathsJob.MaxBenchmarkBytes} bytes"
          )
        )
    }
    assertEquals(filesUnder(t.graphDir), Vector.empty)
  }

  test("session ownership: GraphRun refuses to use or stop a session it did not create") {
    val (t, cfg) = fresh("live-session")
    val spark =
      SparkSessions.local("local[1]", "s1r-caller", 2, tmp.resolve("cp-caller").toString)
    try {
      assertFailsWithoutOutput(t, cfg, "a SparkSession is already live in this JVM")
      assert(!spark.sparkContext.isStopped, "the caller's session must not be stopped")
      assertEquals(spark.range(3).count(), 3L)
    } finally spark.stop()
  }

  test("F8 call site (R2-5(a)): a rejected violation record fails the run; nothing is written") {
    val (t, cfg) = fresh("f8-call-site")
    val r = GraphRun.execute(
      args(t, cfg),
      new Configuration(),
      cs => cs.updated("coauthorship.violations.rejectedByValidator", 1L)
    )
    assertEquals(
      r,
      Left(
        RunFailure(
          1,
          Vector("1 integrity-violation record(s) failed the core validator; nothing is published")
        )
      )
    )
    assertEquals(filesUnder(t.graphDir), Vector.empty)
    assert(!JFiles.exists(t.graphDir.resolve("_work").resolve(s"run=$Label")))
  }

  test("end to end: GraphRun writes the layout, manifest, reports and a verifying marker") {
    val (t, cfg) = fresh("e2e")
    assertEquals(GraphRun.run(args(t, cfg), new Configuration()), 0)
    val conf = new Configuration()
    val label = "run-00000000-0000-4000-8000-0000000000c3"
    val expected = Vector(
      "nodes" -> "researcher",
      "nodes" -> "work",
      "nodes" -> "topic",
      "nodes" -> "venue",
      "nodes" -> "institution",
      "nodes" -> "author-mention",
      "edges" -> "authored",
      "edges" -> "resolves-to",
      "edges" -> "has-topic",
      "edges" -> "published-in",
      "edges" -> "affiliated-with",
      "integrity-violations" -> CanonicalGraphJob.IntegrityTableType
    )
    expected.foreach { (fam, tpe) =>
      val dir = GraphLayout.dir(t.graphRoot, fam, tpe, TimeWindow.AllLabel, GraphRunId).toOption.get
      assert(Files.exists(dir + "_SUCCESS", conf), s"missing $dir")
      assert(Files.fileNames(dir, conf).exists(_.endsWith(".parquet")), s"no parquet in $dir")
    }
    val runDir = GraphLayout.runDir(t.graphRoot, GraphRunId).toOption.get
    // Manifest: a valid core RunManifest with the data-derived window bounds.
    val m = Json
      .parse[RunManifest](Files.readText(runDir + "run-manifest.json", conf).stripSuffix("\n"))
      .fold(e => fail(e), identity)
    assertEquals(Validation.errors(m), Vector.empty)
    assertEquals(m.stage, "spark-graph")
    assertEquals(m.parentRunIds, Vector(HadoopRun, ErRun).sorted)
    assertEquals(m.parameters("windows.min-year"), "2019")
    assertEquals(m.parameters("windows.max-year"), "2021")
    assertEquals(m.parameters("windows.comparison"), "w2016-2020,w2021-2021")
    assertEquals(m.parameters("windows.headline"), "w2019-2021")
    assertEquals(m.parameters("windows.query"), "w2015-2021")
    assertEquals(m.parameters("windows.computed"), "w2016-2020,w2021-2021,w2019-2021,w2015-2021")
    assertEquals(m.codeVersion, "scholarchain-spark/s6")
    assertEquals(m.parameters("paths.benchmark-pairs.mode"), "default")
    assertEquals(m.parameters("paths.benchmark-pairs.sha256"), "none")
    // O10: per-window default; 3 + 3 + 5 + 5 queries over 5 distinct pairs (see below).
    assertEquals(m.parameters("paths.benchmark-pairs.count"), "5")
    assertEquals(m.parameters("paths.benchmark-queries.count"), "16")
    assertEquals(m.parameters("paths.benchmark-skipped-windows"), "none")
    assertEquals(m.parameters("config.components.max-iterations"), "100")
    assertEquals(m.parameters("config.kcore.max-iterations"), "100")
    assertEquals(m.parameters("communities.algorithm"), "lpa-weighted-sync-selfvote-v1")
    assertEquals(m.parameters("kcore.algorithm"), "kcore-hindex-v1")
    assertEquals(m.parameters("metrics.bridge-score-measure"), "PARTICIPATION_COEFFICIENT")
    // The star Ann - Bob, Ann - Cat (Ann's r1: ID is the smallest): iteration 1 gives every vertex
    // Ann (Ann's self-vote ties each leaf; each leaf's self-vote ties Ann); iteration 2 changes
    // nothing. The single edges of w2016-2020 and w2021-2021 converge the same way.
    Seq("w2016-2020", "w2021-2021", "w2019-2021", "w2015-2021").foreach { w =>
      assertEquals(m.parameters(s"communities.$w.iterations"), "1")
      assertEquals(m.parameters(s"communities.$w.converged"), "true")
      assertEquals(m.parameters(s"communities.$w.split-label-groups"), "0")
    }
    // Ann's value drops from 2 to 1 in iteration 1; iteration 2 changes nothing.
    assertEquals(m.parameters("kcore.iterations"), "2")
    // Jobs 2 and 3 (work order S2): one folder per window for each table.
    Seq("w2016-2020", "w2021-2021", "w2019-2021", "w2015-2021").foreach { w =>
      Seq("coauthored-with", "coauthor-edge", "coauthor-candidates").foreach { tpe =>
        val dir = GraphLayout.dir(t.graphRoot, "edges", tpe, w, GraphRunId).toOption.get
        assert(Files.exists(dir + "_SUCCESS", conf), s"missing $dir")
      }
      val v = GraphLayout.dir(t.graphRoot, "integrity-violations", "coauthorship", w, GraphRunId)
      assert(Files.exists(v.toOption.get + "_SUCCESS", conf))
      Seq("researcher-collaboration-partial", "max-team-works").foreach { d =>
        assert(Files.exists(s"${runDir}intermediate/$d/window=$w/_SUCCESS", conf), s"$d $w")
      }
      // Jobs 4 and 5 (work order S3).
      Seq(
        "metrics" -> "components",
        "metrics" -> "component-summary",
        "metrics" -> "path-length",
        "path-evidence" -> "path-evidence",
        "integrity-violations" -> "graph-analytics",
        // Jobs 6 to 8 and the final metrics (work order S4).
        "metrics" -> "communities",
        "metrics" -> "cross-community-edges",
        "metrics" -> "bridges",
        "metrics" -> "kcore",
        "metrics" -> "researcher-collaboration"
      ).foreach { (fam, tpe) =>
        val dir = GraphLayout.dir(t.graphRoot, fam, tpe, w, GraphRunId).toOption.get
        assert(Files.exists(dir + "_SUCCESS", conf), s"missing $dir")
      }
    }
    // Reports.
    val counters = ujson.read(Files.readText(runDir + "reports/counters.json", conf))
    assertEquals(counters("counters")("nodes.researcher").num, 3.0)
    assertEquals(counters("counters")("edges.authored").num, 5.0)
    assertEquals(counters("counters")("violations.EDGE_ENDPOINT_MISSING").num, 0.0)
    assertEquals(counters("counters")("input.works.lines").num, 3.0)
    val stages = ujson.read(Files.readText(runDir + "reports/stages.json", conf))
    assert(stages("stages").arr.nonEmpty)
    assert(
      stages("stages").arr.exists(_("shuffleWriteBytes").num > 0),
      "expected at least one shuffle"
    )
    val plan = Files.readText(runDir + "reports/plans/nodes-researcher.txt", conf)
    assert(plan.contains("== Physical Plan =="), plan.take(200))
    assert(Files.isDirectory(runDir + "reports/unresolved-mentions", conf))
    assertEquals(counters("counters")("violations.TEAM_SIZE_SOURCE_DISAGREEMENT").num, 0.0)
    assertEquals(counters("counters")("violations.rejectedByValidator").num, 0.0)
    // Fixture: Ann-Bob on WorkA (2019), Ann-Cat on WorkW2 (2021).
    val cc = counters("counters")
    assertEquals(cc("pairs.mapped").num, 2.0)
    assertEquals(cc("pairs.selfPairs").num, 0.0)
    assertEquals(cc("coauthorship.w2016-2020.edges").num, 1.0)
    assertEquals(cc("coauthorship.w2021-2021.edges").num, 1.0)
    assertEquals(cc("coauthorship.w2019-2021.edges").num, 2.0)
    assertEquals(cc("metrics.w2019-2021.researchers").num, 3.0)
    assertEquals(cc("slots.duplicated").num, 0.0)
    assertEquals(cc("coauthorship.violations.rejectedByValidator").num, 0.0)
    // Jobs 4 and 5: one component of 3 in the headline window. O10 default benchmark per window
    // (Ann's r1: ID sorts before the sr1: IDs of Bob and Cat): w2016-2020 Ann-Bob, self, unknown;
    // w2021-2021 Ann-Cat, self, unknown; w2019-2021 and w2015-2021 Ann, Bob, Cat (all pairs),
    // self, unknown. Cat has no work in w2016-2020, Bob none in w2021-2021.
    assertEquals(cc("components.w2019-2021.components").num, 1.0)
    assertEquals(cc("components.w2019-2021.largest").num, 3.0)
    assertEquals(cc("components.w2016-2020.researchers").num, 2.0)
    assertEquals(cc("paths.benchmarkPairs").num, 5.0)
    assertEquals(cc("paths.benchmarkQueries").num, 16.0)
    assertEquals(cc("paths.w2019-2021.FOUND").num, 3.0)
    assertEquals(cc("paths.w2019-2021.SAME_RESEARCHER").num, 1.0)
    assertEquals(cc("paths.w2019-2021.UNKNOWN_RESEARCHER").num, 1.0)
    assertEquals(cc("paths.w2016-2020.FOUND").num, 1.0)
    assertEquals(cc("paths.w2016-2020.SAME_RESEARCHER").num, 1.0)
    assertEquals(cc("paths.w2016-2020.UNKNOWN_RESEARCHER").num, 1.0)
    assertEquals(cc("paths.w2021-2021.FOUND").num, 1.0)
    // Jobs 6 to 8 and the final metrics.
    assertEquals(cc("communities.w2019-2021.converged").num, 1.0)
    assertEquals(cc("communities.w2019-2021.communities").num, 1.0)
    assertEquals(cc("communities.w2019-2021.crossCommunityEdges").num, 0.0)
    assertEquals(cc("communities.w2019-2021.splitLabelGroups").num, 0.0)
    assertEquals(cc("crossCommunityEdges.invalidRecords").num, 0.0)
    assertEquals(cc("communities.invalidRecords").num, 0.0)
    assertEquals(cc("bridges.invalidRecords").num, 0.0)
    assertEquals(cc("kcore.w2019-2021.maxCoreness").num, 1.0)
    assertEquals(cc("kcore.invalidRecords").num, 0.0)
    assertEquals(cc("metrics.final.w2019-2021.researchers").num, 3.0)
    assertEquals(cc("metrics.final.w2016-2020.researchers").num, 2.0)
    assertEquals(cc("metrics.final.invalidRecords").num, 0.0)
    assertEquals(cc("paths.invalidRecords").num, 0.0)
    assertEquals(cc("analytics.violations.rejectedByValidator").num, 0.0)
    // Marker last, verifying against every file of the run (listed through the Hadoop FileSystem).
    val base = GraphLayout.markerBase(t.graphRoot).toOption.get
    val markerRel = GraphLayout.markerRelativePath(GraphRunId).toOption.get
    val marker = RunCompletion
      .parse(Files.readText(base + markerRel, conf))
      .fold(es => fail(es.mkString), identity)
    val listing = Files
      .listRecursive(base, conf)
      .filter(_.split("/").contains(s"run=$label"))
      .map(p => Files.measure(base, p, conf))
    assertEquals(RunCompletion.verify(marker, listing, markerRel), Vector.empty)
    assert(marker.files.exists(_.path == s"run=$label/run-manifest.json"))
    // The unresolved-mentions report: canonical JSON lines in part-NNNNN.jsonl.gz files (one per
    // shuffle partition, 4), with record counts in the marker; one line in all (F5).
    val report = marker.files.filter(_.path.startsWith(s"run=$label/reports/unresolved-mentions/"))
    assertEquals(
      report.map(_.path).filter(_.endsWith(".jsonl.gz")),
      Vector(0, 1, 2, 3).map(i => f"run=$label/reports/unresolved-mentions/part-$i%05d.jsonl.gz")
    )
    assertEquals(report.flatMap(_.records).sum, 1L)
    val line = report.find(_.records.contains(1L)).get
    assertEquals(
      new String(
        Files.gunzip(JFiles.readAllBytes(Path.of(new java.net.URI(base + line.path)))),
        "UTF-8"
      ),
      Json.canonicalLine(
        UnresolvedMentionLine(
          M5,
          Cat,
          "SINGLETON_UNDECIDED",
          Vector(MdCatOpen),
          Vector("UNRESOLVED"),
          GraphRunId,
          "spark-graph-v1"
        )
      ) + "\n"
    )
    // stages.json is written after the session stops (F7) and is listed by the marker.
    assert(marker.files.exists(_.path == s"run=$label/reports/stages.json"))
    assertEquals(marker.stage, "spark-graph")
    // The run's work folder (staging and checkpoints) is removed after success.
    assert(!Files.exists(s"${t.graphRoot}/_work/run=$label", conf))
    // Parquet read-back through the Hadoop listing: the researcher table holds 3 rows.
    val spark =
      SparkSessions.local("local[2]", "s1-readback", 2, tmp.resolve("cp-readback").toString)
    try {
      assertEquals(
        spark.read
          .parquet(
            GraphLayout.dir(t.graphRoot, "nodes", "researcher", "all", GraphRunId).toOption.get
          )
          .count(),
        3L
      )
      // The final ResearcherMetricsV2 table (S4, S4R): the headline window. Ann, Bob and Cat form one
      // community, named Ann, connected through Ann's two edges (review R-S4 finding 1: S4 put Bob
      // and Cat, who share only Ann, into a community without her).
      val fin = spark.read
        .parquet(
          GraphLayout
            .dir(t.graphRoot, "metrics", "researcher-collaboration", "w2019-2021", GraphRunId)
            .toOption
            .get
        )
        .collectAsList()
      assertEquals(fin.size, 3)
      val ann = fin.toArray
        .map(_.asInstanceOf[org.apache.spark.sql.Row])
        .find(
          _.getAs[String]("researcherId") == Ann
        )
        .get
      assertEquals(ann.getAs[Int]("schemaVersion"), 2)
      assertEquals(ann.getAs[String]("componentId"), Ann)
      assertEquals(ann.getAs[String]("communityId"), Ann)
      assertEquals(
        fin.toArray
          .map(_.asInstanceOf[org.apache.spark.sql.Row])
          .map(r => r.getAs[String]("researcherId") -> r.getAs[String]("communityId"))
          .toMap,
        Map(Ann -> Ann, Bob -> Ann, Cat -> Ann)
      )
      assertEquals(ann.getAs[Int]("coreness"), 1)
      // Both neighbours are in Ann's own community: k = 2, one community, 1 - (2/2)^2 = 0.
      assertEquals(ann.getAs[Double]("bridgeScore"), 0.0)
      assertEquals(ann.getAs[String]("bridgeMeasure"), "PARTICIPATION_COEFFICIENT")
      assertEquals(ann.getAs[Long]("distinctCoauthorCount"), 2L)
    } finally spark.stop()
    // A second run with the same run ID is refused and changes nothing.
    val before = filesUnder(t.graphDir).size
    assertEquals(GraphRun.run(args(t, cfg), new Configuration()), 1)
    assertEquals(filesUnder(t.graphDir).size, before)
  }

  test("R-S4 F6: the k-core iteration cap fails the run with exit 1; nothing is published") {
    val (t, _) = fresh("f6-kcore-cap")
    val cfg = tmp.resolve("f6-kcore-cap").resolve("kcore.conf")
    // Ann's value drops from 2 to 1 in iteration 1, so one iteration cannot show convergence.
    JFiles.writeString(
      cfg,
      ConfigText.replace(
        "metrics { max-listed-works = 20 }",
        "metrics { max-listed-works = 20 }\n  kcore { max-iterations = 1 }"
      )
    )
    GraphRun.execute(args(t, cfg), new Configuration()) match {
      case Right(s) => fail(s"expected a failure, got: $s")
      case Left(f) =>
        assertEquals(f.code, 1)
        assertEquals(f.messages.size, 1)
        assert(
          f.messages.head.startsWith(
            "k-core did not converge within 1 iterations (kcore.max-iterations); "
          ),
          f.messages.head
        )
    }
    assertEquals(GraphRun.run(args(t, cfg), new Configuration()), 1)
    assertEquals(filesUnder(t.graphDir), Vector.empty)
    assert(!JFiles.exists(t.graphDir.resolve("_work").resolve(s"run=$Label")))
  }

  test("R-S3 F8: the benchmark file is validated before input discovery and Spark") {
    val (t, _) = fresh("f8-benchmark")
    val pairs = tmp.resolve("f8-benchmark").resolve("pairs.txt")
    JFiles.writeString(pairs, "not-an-id r1:x\n")
    val cfg = tmp.resolve("f8-benchmark").resolve("bench.conf")
    JFiles.writeString(
      cfg,
      ConfigText.replace("benchmark-pairs = \"default\"", s"benchmark-pairs = \"${pairs.toUri}\"")
    )
    // The curated root does not exist: input discovery would fail, but the benchmark fails first.
    val a = args(t, cfg).updated(1, "file:///nonexistent-s4-root/curated")
    GraphRun.execute(a, new Configuration()) match {
      case Right(s) => fail(s"expected a failure, got: $s")
      case Left(f) =>
        assertEquals(f.code, 1)
        assertEquals(
          f.messages,
          Vector(
            "benchmark pairs line 1: not a researcher ID: not-an-id, r1:x"
          )
        )
    }
    assertEquals(filesUnder(t.graphDir), Vector.empty)
  }

  test("R-S2 F5: the production supportingWorksRef is the published candidates folder") {
    // Ann and Bob share 22 works in w2016-2020 (WorkA and 21 joint works): the edge is truncated.
    val base = JFiles.createDirectories(tmp.resolve("f5"))
    val t = GraphFixtures.write(base, joint = 21)
    val cfg = base.resolve("graph.conf")
    JFiles.writeString(cfg, ConfigText)
    assertEquals(GraphRun.run(args(t, cfg), new Configuration()), 0)
    val conf = new Configuration()
    val candidates =
      GraphLayout
        .dir(t.graphRoot, "edges", "coauthor-candidates", "w2016-2020", GraphRunId)
        .toOption
        .get
    assert(Files.exists(candidates + "_SUCCESS", conf))
    val spark = SparkSessions.local("local[2]", "s3-f5", 2, tmp.resolve("cp-f5").toString)
    try {
      val edge = spark.read
        .parquet(
          GraphLayout
            .dir(t.graphRoot, "edges", "coauthored-with", "w2016-2020", GraphRunId)
            .toOption
            .get
        )
        .filter(s"fromId = '$Ann' and toId = '$Bob'")
        .collectAsList()
      assertEquals(edge.size, 1)
      val props = edge.get(0).getAs[scala.collection.Map[String, String]]("properties")
      assertEquals(props("jointPublicationCount"), "22")
      assertEquals(props("supportingWorksRef"), candidates)
      val ce = spark.read
        .parquet(
          GraphLayout
            .dir(t.graphRoot, "edges", "coauthor-edge", "w2016-2020", GraphRunId)
            .toOption
            .get
        )
        .collectAsList()
      assertEquals(ce.get(0).getAs[String]("supportingWorksRef"), candidates)
      // The pointer resolves: the published table holds the pair's full list of 22 works.
      val row = spark.read
        .parquet(props("supportingWorksRef"))
        .filter(s"researcherA = '$Ann' and researcherB = '$Bob'")
        .collectAsList()
      assertEquals(row.get(0).getAs[scala.collection.Seq[String]]("workIds").size, 22)
    } finally spark.stop()
  }
}
