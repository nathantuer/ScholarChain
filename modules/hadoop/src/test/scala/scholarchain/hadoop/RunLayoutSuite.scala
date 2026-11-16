package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.time.Instant

import scala.concurrent.duration.Duration

import org.apache.hadoop.conf.Configuration
import scholarchain.core.ids.RunIds
import scholarchain.core.layout.CuratedLayout.RecordTypes
import scholarchain.core.model.SourceType
import scholarchain.hadoop.common.{Counters, RejectReasons, RejectRecord}
import scholarchain.hadoop.jobs.{
  BlockingJob,
  CandidateJobs,
  DblpExtractJob,
  ExactIdentifiersJob,
  JobSupport,
  MentionPairsJob,
  MentionTeamsJob
}
import scholarchain.hadoop.pipeline.{HadoopPipeline, PipelineInput, PipelineResult}

/**
 * Local-runner tests of review R2 follow-ups (work order B3): job 2's attribute-input detection
 * (R2-NIT-3), reject provenance of jobs 2 and 3 (R2-NIT-4) and the directory layout a finished run
 * leaves behind (retention, item 8). SYNTHETIC fixtures only.
 */
class RunLayoutSuite extends munit.FunSuite {

  override val munitTimeout: Duration = Duration(10, "min")

  private val startedAt = Instant.parse("2026-11-09T00:00:00Z")
  private var dirs = Vector.empty[Path]

  override def afterAll(): Unit = dirs.foreach(TestSupport.deleteTree)

  private def scratch(prefix: String): Path = {
    val d = TestSupport.tempDir(prefix)
    dirs :+= d
    d
  }

  private def input(rel: String) =
    PipelineInput(
      SourceType.Dblp,
      TestSupport.SyntheticSnapshot,
      TestSupport.sample(rel).toUri.toString
    )

  private def run(
      inputs: Vector[PipelineInput],
      runId: String,
      out: Path,
      conf: Configuration,
      threshold: Int = 100
  ): PipelineResult =
    HadoopPipeline
      .run(
        conf,
        TestSupport.hadoopConfig(TestSupport.rootUri(out), threshold),
        runId,
        inputs,
        startedAt,
        "t"
      )
      .fold(m => fail(s"pipeline failed: $m"), identity)

  private def rejectsIn(dir: Path): Vector[RejectRecord] =
    TestSupport
      .partFiles(dir)
      .flatMap(TestSupport.readGzLines)
      .map(upickle.default.read[RejectRecord](_))

  test("R2-NIT-3: an output root whose path contains source-work-attributes gives correct output") {
    val runId = TestSupport.runId(41L)
    val base = scratch("scholarchain-hadoop-nit3")
    val out = base.resolve(RecordTypes.SourceWorkAttributes).resolve("out")
    val r = run(Vector(input(TestSupport.Records)), runId, out, TestSupport.localConf(base))
    val j1 = r.job(DblpExtractJob.Name)
    val j2 = r.job(MentionTeamsJob.Name)
    val works = j1.counter(Counters.OutputGroup, Counters.WorkRecords)
    assert(works > 0)
    // every works line and every attributes line was read as what it is: nothing rejected
    assertEquals(j2.counter(Counters.Rejected), 0L)
    assertEquals(j2.counter(Counters.SchemaFailure), 0L)
    assertEquals(j2.counter(Counters.Input), 2 * works)
    assertEquals(j2.counter(Counters.OutputGroup, Counters.MentionTeams), works)
    assertEquals(j2.counter(Counters.OutputGroup, Counters.SourceWorkAttributes), works)
    assertEquals(
      TestSupport
        .linesOf(r.outputs(s"${RecordTypes.SourceWorkAttributes}/${TestSupport.SyntheticSnapshot}"))
        .size
        .toLong,
      works
    )
    assertEquals(TestSupport.linesOf(r.outputs(RecordTypes.MentionTeams)).size.toLong, works)
  }

  test("R3-NIT-1: a root and an input path with a space and a percent sign work end to end") {
    val runId = TestSupport.runId(44L)
    val base = scratch("scholarchain-hadoop-nit1")
    val odd = base.resolve("dir with space%25and%percent")
    val inputFile = odd.resolve("in put%20").resolve("records.xml")
    Files.createDirectories(inputFile.getParent)
    Files.copy(TestSupport.sample(TestSupport.Records), inputFile)
    val out = odd.resolve("out root")
    // the root is a URI: the space and the percent sign are percent-encoded exactly once
    val root = out.toUri.toString.stripSuffix("/")
    assert(root.contains("%20") && root.contains("%25"), root)
    val r = HadoopPipeline
      .run(
        TestSupport.localConf(base),
        TestSupport.hadoopConfig(root),
        runId,
        Vector(
          PipelineInput(SourceType.Dblp, TestSupport.SyntheticSnapshot, inputFile.toUri.toString)
        ),
        startedAt,
        "t"
      )
      .fold(m => fail(s"pipeline failed: $m"), identity)
    val reference = run(
      Vector(input(TestSupport.Records)),
      runId,
      base.resolve("plain"),
      TestSupport.localConf(base)
    )
    val works = r.job(DblpExtractJob.Name).counter(Counters.OutputGroup, Counters.WorkRecords)
    assert(works > 0)
    assertEquals(
      works,
      reference.job(DblpExtractJob.Name).counter(Counters.OutputGroup, Counters.WorkRecords)
    )
    assertEquals(
      r.job(MentionPairsJob.Name).counter(Counters.EmittedPairs),
      reference.job(MentionPairsJob.Name).counter(Counters.EmittedPairs)
    )
    // the files are on disk under the literal directory names, not doubly encoded ones
    val label = RunIds.snapshotLabel(runId).toOption.get
    val worksDir = out.resolve(
      s"curated/${RecordTypes.Works}/source=dblp/snapshot=${TestSupport.SyntheticSnapshot}/run=$label"
    )
    assertEquals(
      TestSupport.partFiles(worksDir).flatMap(TestSupport.readGzLines).size.toLong,
      works
    )
    assert(Files.exists(worksDir.resolve("_SUCCESS")))
    assertEquals(TestSupport.allDirs(odd).filter(_.contains("%2520")), Vector.empty)
  }

  /**
   * Writes `lines` as one gzip JSON Lines file; returns the decompressed byte offset of each line.
   */
  private def writeGz(p: Path, lines: Vector[String]): Vector[Long] = {
    Files.createDirectories(p.getParent)
    val o = new java.util.zip.GZIPOutputStream(Files.newOutputStream(p))
    try lines.foreach(l => o.write((l + "\n").getBytes(StandardCharsets.UTF_8)))
    finally o.close()
    lines.scanLeft(0L)((acc, l) => acc + (l + "\n").getBytes(StandardCharsets.UTF_8).length).init
  }

  test(
    "R2-NIT-4: rejects of jobs 2 and 3 carry the real input URI, line offset, source, snapshot"
  ) {
    val runId = TestSupport.runId(42L)
    val base = scratch("scholarchain-hadoop-nit4")
    val conf = TestSupport.localConf(base)
    val out = base.resolve("out")
    run(Vector(input(TestSupport.Records)), runId, out, conf)
    // crafted inputs: real output files copied to the same relative paths under a second root,
    // each with lines that are not valid records appended
    val crafted = base.resolve("crafted")
    def firstPart(rel: String): Path = {
      val ps =
        TestSupport.partFiles(out.resolve(rel)).filter(p => TestSupport.readGzLines(p).nonEmpty)
      assert(ps.nonEmpty, rel)
      ps.head
    }
    def snapDir(rt: String, s: String, src: String): String =
      s"curated/$rt/source=$src/snapshot=$s/run=${RunIds.snapshotLabel(runId).toOption.get}"
    val label = RunIds.snapshotLabel(runId).toOption.get
    val worksSrc = firstPart(snapDir(RecordTypes.Works, TestSupport.SyntheticSnapshot, "dblp"))
    val attrsSrc = firstPart(
      s"_work/hadoop/run=$label/${DblpExtractJob.Name}/" +
        DblpExtractJob.attributesBase(TestSupport.SyntheticSnapshot)
    )
    val teamsSrc = firstPart(snapDir(RecordTypes.MentionTeams, label, "scholarchain"))
    val worksLines = TestSupport.readGzLines(worksSrc)
    // a second copy of the first work with another year: a reduce-side RECORD_CONFLICT
    val changed = {
      val j = ujson.read(worksLines.head)
      j("year") = ujson.Num(j.obj.get("year").flatMap(_.numOpt).fold(1999.0)(_ + 1))
      ujson.write(j)
    }
    val worksFile = crafted.resolve(out.relativize(worksSrc).toString)
    val worksOff = writeGz(worksFile, worksLines ++ Vector("{\"not\":\"a work\"}", changed))
    val attrsLines = TestSupport.readGzLines(attrsSrc)
    val attrsFile = crafted.resolve(out.relativize(attrsSrc).toString)
    val attrsOff = writeGz(attrsFile, attrsLines :+ "not json")
    val teamsLines = TestSupport.readGzLines(teamsSrc)
    val teamsFile = crafted.resolve(out.relativize(teamsSrc).toString)
    val teamsOff = writeGz(teamsFile, teamsLines :+ "{\"bad\":true}")
    def q(p: Path): String = JobSupport.qualified(new org.apache.hadoop.fs.Path(p.toUri), conf)

    val hc = TestSupport.hadoopConfig(TestSupport.rootUri(crafted))
    val st2 = crafted.resolve("staging2")
    val r2 = HadoopPipeline.mentionTeams(
      conf,
      hc,
      runId,
      Vector(q(worksFile)),
      Vector(q(attrsFile)),
      new org.apache.hadoop.fs.Path(st2.toUri)
    )
    val rej2 = rejectsIn(st2.resolve("rejects"))
    assertEquals(r2.counter(Counters.Rejected), rej2.size.toLong)
    val expected2 = Set(
      // map side: the works line and the attributes line that are not records
      (q(worksFile), worksOff(worksLines.size), RejectReasons.SchemaFailure),
      (q(attrsFile), attrsOff(attrsLines.size), RejectReasons.SchemaFailure),
      // reduce side: both copies of the conflicting work, each where it was read
      (q(worksFile), worksOff(0), RejectReasons.RecordConflict),
      (q(worksFile), worksOff(worksLines.size + 1), RejectReasons.RecordConflict)
    )
    assertEquals(
      rej2.map(x => (x.inputUri, x.locator.stripPrefix("line-offset=").toLong, x.reasonCode)).toSet,
      expected2
    )
    rej2.foreach { x =>
      assertEquals(x.format, RejectRecord.Format)
      assertEquals(x.job, MentionTeamsJob.Name)
      assert(x.locator.startsWith("line-offset="), x.locator)
      assertEquals((x.source, x.snapshot, x.runId), ("DBLP", TestSupport.SyntheticSnapshot, runId))
    }
    // the line offset is a byte offset into the decompressed file: it points at the line itself
    val worksText = TestSupport.readGzLines(worksFile).mkString("", "\n", "\n")
    rej2.filter(_.inputUri == q(worksFile)).foreach { x =>
      val off = x.locator.stripPrefix("line-offset=").toInt
      val bytes = worksText.getBytes(StandardCharsets.UTF_8)
      val line =
        new String(bytes, off, bytes.indexOf('\n'.toByte, off) - off, StandardCharsets.UTF_8)
      assert(line.startsWith(x.excerpt.take(40)), s"$off: $line")
    }

    val st3 = crafted.resolve("staging3")
    val r3 = HadoopPipeline.mentionPairs(
      conf,
      hc,
      runId,
      Vector(q(teamsFile)),
      new org.apache.hadoop.fs.Path(st3.toUri)
    )
    val rej3 = rejectsIn(st3.resolve("rejects"))
    assertEquals(r3.counter(Counters.Rejected), 1L)
    assertEquals(
      rej3.map(x => (x.job, x.inputUri, x.locator, x.source, x.snapshot, x.runId, x.reasonCode)),
      Vector(
        (
          MentionPairsJob.Name,
          q(teamsFile),
          s"line-offset=${teamsOff(teamsLines.size)}",
          "SCHOLARCHAIN",
          label,
          runId,
          RejectReasons.SchemaFailure
        )
      )
    )
  }

  test(
    "retention (item 8): a finished run leaves promoted parts, _SUCCESS, and the documented _work"
  ) {
    val runId = TestSupport.runId(43L)
    val base = scratch("scholarchain-hadoop-layout")
    val out = base.resolve("out")
    // threshold 10: the 50-author team of the records fixture is an oversize team, so the
    // oversize-teams report is not empty (R3-MINOR-1(b))
    val r = run(
      Vector(input(TestSupport.Records), input(TestSupport.Malformed4)),
      runId,
      out,
      TestSupport.localConf(base),
      threshold = 10
    )
    val label = RunIds.snapshotLabel(runId).toOption.get
    val all = TestSupport.allFiles(out)
    // Hadoop's own scratch is gone, also as an empty directory (R3-MINOR-1(a)); nothing else under
    // the root is named like it
    assertEquals(all.filter(_.split('/').contains("_temporary")), Vector.empty)
    assertEquals(
      TestSupport.allDirs(out).filter(_.split('/').contains("_temporary")),
      Vector.empty
    )
    val visible = all.filterNot(_.split('/').last.startsWith("."))
    // every destination holds _SUCCESS and only part files (README job 4's kept working output
    // of blocks under _work/ too)
    r.outputs.values.foreach { d =>
      val dir = TestSupport.localPath(d)
      val names = TestSupport.allFiles(dir).filterNot(_.split('/').last.startsWith("."))
      assert(names.contains("_SUCCESS"), s"no _SUCCESS in $d")
      names
        .filterNot(_ == "_SUCCESS")
        .foreach(n => assert(n.matches("part-r-[0-9]{5}\\.jsonl\\.gz"), s"$d: $n"))
    }
    // _work after the run: per job Hadoop's _SUCCESS, plus job 1's attribute working files
    // (job 2's input), and nothing else (the other part files were moved into the destinations)
    val work = s"_work/hadoop/run=$label/"
    val workFiles = visible.filter(_.startsWith(work)).map(_.stripPrefix(work))
    val attrPrefix =
      s"${DblpExtractJob.Name}/${DblpExtractJob.attributesBase(TestSupport.SyntheticSnapshot)}/"
    val (attrFiles, rest00) = workFiles.partition(_.startsWith(attrPrefix))
    // README job 3 (HP1): job 1's occurrence lines are kept in _work/ as the input of
    // exact-identifiers, with _SUCCESS
    val occPrefix = s"${DblpExtractJob.Name}/occurrences/"
    val (occFiles, rest0) = rest00.partition(_.startsWith(occPrefix))
    val occDir =
      s"$occPrefix${JobSupport.occurrencesBase(SourceType.Dblp, TestSupport.SyntheticSnapshot).stripPrefix("occurrences/")}/"
    assert(occFiles.contains(s"${occDir}_SUCCESS"), occFiles.toString)
    assert(occFiles.exists(_.matches(".*/part-r-[0-9]{5}\\.jsonl\\.gz")), occFiles.toString)
    occFiles.foreach(f => assert(f.startsWith(occDir), f))
    // README job 4 (PD1): candidate-blocking's blocks are kept in _work/ as the input of PD2
    val blocksPrefix = s"${BlockingJob.Name}/blocks/"
    val (blockFiles, rest1) = rest0.partition(_.startsWith(blocksPrefix))
    // README job 5 (PD2): the joined members and pair occurrences are kept working output too
    val membersPrefix = s"${CandidateJobs.JoinName}/members/"
    val pairsPrefix = s"${CandidateJobs.PairsName}/pairs/"
    val (job5Files, rest) =
      rest1.partition(f => f.startsWith(membersPrefix) || f.startsWith(pairsPrefix))
    assert(job5Files.exists(_.startsWith(membersPrefix)))
    assert(job5Files.exists(_.startsWith(pairsPrefix)))
    assert(job5Files.contains(s"${membersPrefix}_SUCCESS"))
    assert(job5Files.contains(s"${pairsPrefix}_SUCCESS"))
    job5Files.foreach(f =>
      assert(f.split('/').last.matches("part-r-[0-9]{5}\\.jsonl\\.gz|_SUCCESS"), f)
    )
    assertEquals(
      rest.toSet,
      Set(
        DblpExtractJob.Name,
        MentionTeamsJob.Name,
        MentionPairsJob.Name,
        ExactIdentifiersJob.Name,
        BlockingJob.Name,
        CandidateJobs.JoinName,
        CandidateJobs.PairsName,
        CandidateJobs.CandidatesName
      ).map(j => s"$j/_SUCCESS")
    )
    assert(blockFiles.contains(s"${blocksPrefix}_SUCCESS"))
    val blockParts = blockFiles.filterNot(_ == s"${blocksPrefix}_SUCCESS")
    assert(blockParts.nonEmpty)
    blockParts.foreach(f =>
      assert(f.stripPrefix(blocksPrefix).matches("part-r-[0-9]{5}\\.jsonl\\.gz"), f)
    )
    assertEquals(
      blockParts.flatMap(f => TestSupport.readGzLines(out.resolve(work + f))).size.toLong,
      r.job(BlockingJob.Name).counter(BlockingJob.Group, BlockingJob.BlocksWritten)
    )
    assert(attrFiles.nonEmpty)
    attrFiles.foreach(f =>
      assert(f.stripPrefix(attrPrefix).matches("part-r-[0-9]{5}\\.jsonl\\.gz"), f)
    )
    // job 1's attribute working files are kept (not removed after job 2 read them)
    // compared with each job's own count, so a job 1 / mention-teams mismatch fails
    // (R3-MINOR-1(c))
    val kept = attrFiles.flatMap(f => TestSupport.readGzLines(out.resolve(work + f)))
    val j1Attrs =
      r.job(DblpExtractJob.Name).counter(Counters.OutputGroup, Counters.SourceWorkAttributes)
    val j2Attrs =
      r.job(MentionTeamsJob.Name).counter(Counters.OutputGroup, Counters.SourceWorkAttributes)
    assert(j1Attrs > 0)
    assertEquals(kept.size.toLong, j1Attrs, "job 1 attribute working lines")
    assertEquals(kept.size.toLong, j2Attrs, "mention-teams curated attribute lines")
    assertEquals(
      TestSupport
        .linesOf(r.outputs(s"${RecordTypes.SourceWorkAttributes}/${TestSupport.SyntheticSnapshot}"))
        .size
        .toLong,
      j2Attrs
    )
    // nothing under rejects/ or reports/ was removed: every counted reject and report line is there
    Vector(
      DblpExtractJob.Name,
      MentionTeamsJob.Name,
      MentionPairsJob.Name,
      BlockingJob.Name,
      CandidateJobs.JoinName,
      CandidateJobs.PairsName,
      CandidateJobs.CandidatesName
    )
      .foreach { j =>
        val lines = TestSupport.linesOf(r.outputs(s"rejects/$j"))
        assertEquals(lines.size.toLong, r.job(j).counter(Counters.Rejected), j)
      }
    assert(
      r.job(DblpExtractJob.Name).counter(Counters.Rejected) > 0,
      "the malformed fixture rejects"
    )
    val reports = s"reports/hadoop/run=$label/"
    assert(visible.contains(s"${reports}counters.json"))
    Vector(
      "field-diagnostics",
      "oversize-teams",
      "team-stats",
      "oversize-blocks",
      "largest-blocks"
    ).foreach(d => assert(visible.contains(s"$reports$d/_SUCCESS"), d))
    assertEquals(
      TestSupport.linesOf(TestSupport.rootUri(out.resolve(s"${reports}team-stats"))).size,
      TestSupport.partFiles(out.resolve(s"${reports}team-stats")).size
    )
    // report line counts equal their counters (R3-MINOR-1(b)); neither report is empty here
    val diagLines =
      TestSupport.linesOf(TestSupport.rootUri(out.resolve(s"${reports}field-diagnostics"))).size
    assertEquals(
      diagLines.toLong,
      r.job(DblpExtractJob.Name).counter(Counters.OutputGroup, Counters.FieldDiagnostics)
    )
    val oversizeLines =
      TestSupport.linesOf(TestSupport.rootUri(out.resolve(s"${reports}oversize-teams"))).size
    assert(oversizeLines > 0, "the 50-author team exceeds threshold 10")
    assertEquals(
      oversizeLines.toLong,
      r.job(MentionTeamsJob.Name).counter(Counters.OutputGroup, Counters.OversizeTeamReports)
    )
    assertEquals(
      oversizeLines.toLong,
      r.job(MentionTeamsJob.Name).counter(Counters.OversizeAuthorTeam)
    )
    // top level: only curated/, rejects/, reports/ and _work/
    assertEquals(
      visible.map(_.split('/').head).toSet,
      Set("curated", "rejects", "reports", "_work")
    )
  }
}
