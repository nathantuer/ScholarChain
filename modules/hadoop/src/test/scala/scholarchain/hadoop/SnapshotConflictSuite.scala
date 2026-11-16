package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.time.Instant

import scala.concurrent.duration.Duration

import scholarchain.core.layout.CuratedLayout.RecordTypes
import scholarchain.core.model.SourceType
import scholarchain.hadoop.common.{Counters, FieldDiagnostic, RejectReasons, RejectRecord}
import scholarchain.hadoop.jobs.{DblpExtractJob, MentionPairsJob, MentionTeamsJob}
import scholarchain.hadoop.pipeline.{HadoopPipeline, PipelineInput, PipelineResult}

/**
 * Work order B3, items 3 and 6: the snapshot-conflict condition (`dblp-snapshot-conflict-v1`, human
 * decision 4 of the R2 follow-up decisions) and every code of `field-diagnostic-v1` end to end
 * through the local runner. SYNTHETIC fixtures written into the suite's own scratch directory.
 */
class SnapshotConflictSuite extends munit.FunSuite {

  override val munitTimeout: Duration = Duration(10, "min")

  private val startedAt = Instant.parse("2026-11-11T00:00:00Z")
  private var dirs = Vector.empty[Path]

  override def afterAll(): Unit = dirs.foreach(TestSupport.deleteTree)

  private def scratch(prefix: String): Path = {
    val d = TestSupport.tempDir(prefix)
    dirs :+= d
    d
  }

  /** Writes an ISO-8859-1 DBLP document holding `records` (one per line) into `dir/name`. */
  private def xml(dir: Path, name: String, records: Vector[String]): Path = {
    val p = dir.resolve(name)
    Files.write(
      p,
      ("<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?>\n<dblp>\n" + records.mkString("\n") +
        "\n</dblp>\n").getBytes(StandardCharsets.ISO_8859_1)
    )
    p
  }

  private def byteOffset(p: Path, marker: String): Long = {
    val i = Files.readString(p, StandardCharsets.ISO_8859_1).indexOf(marker)
    assert(i >= 0, s"$marker not in $p")
    i.toLong
  }

  private def run(inputs: Vector[PipelineInput], runId: String, base: Path): PipelineResult =
    HadoopPipeline
      .run(
        TestSupport.localConf(base),
        TestSupport.hadoopConfig(TestSupport.rootUri(base.resolve("out"))),
        runId,
        inputs,
        startedAt,
        "t"
      )
      .fold(m => fail(s"pipeline failed: $m"), identity)

  private def rejectsOf(r: PipelineResult, job: String): Vector[RejectRecord] =
    TestSupport.linesOf(r.outputs(s"rejects/$job")).map(upickle.default.read[RejectRecord](_))

  private def balanced(r: PipelineResult, job: String): Unit = {
    val j = r.job(job)
    assertEquals(
      j.counter(Counters.Input),
      j.counter(Counters.Accepted) + j.counter(Counters.Rejected) + j.counter(Counters.Duplicate),
      job
    )
  }

  private val kStart = """<article mdate="2026-01-01" key="journals/synthb3/K">"""
  private def k(year: Int) =
    kStart + "<author>Kay One</author><author>Kay Two</author><title>Conflicting work.</title>" +
      s"<year>$year</year></article>"
  private val u =
    """<article mdate="2026-01-01" key="journals/synthb3/U"><author>Uma One</author>""" +
      "<author>Uma Two</author><author>Uma Three</author><title>Unrelated work.</title>" +
      "<year>2023</year></article>"

  /** Every curated output of a run, by output key, as its lines. */
  private def curatedLines(r: PipelineResult): Map[String, Vector[String]] =
    r.outputs.collect {
      case (key, dir) if !key.startsWith("rejects/") && !key.startsWith("reports/") =>
        key -> TestSupport.linesOf(dir)
    }

  test(
    "snapshot conflict (human decision 4): every copy of K is rejected with provenance; U is unchanged; counters balance"
  ) {
    val runId = TestSupport.runId(51L)
    val inDir = scratch("scholarchain-hadoop-b3-snapin")
    val (s1, s2) = ("synthetic-b3-first", "synthetic-b3-second")
    // K's year differs between the two snapshots (different teams: a conflict); U is identical
    val f1 = xml(inDir, "first.xml", Vector(k(2024), u))
    val f2 = xml(inDir, "second.xml", Vector(k(2025), u))
    val ins = Vector(
      PipelineInput(SourceType.Dblp, s1, f1.toUri.toString),
      PipelineInput(SourceType.Dblp, s2, f2.toUri.toString)
    )
    val r = run(ins, runId, scratch("scholarchain-hadoop-b3-snap"))

    // every copy of K: one SNAPSHOT_CONFLICT reject per snapshot, each naming where it was read
    val rej = rejectsOf(r, DblpExtractJob.Name)
    assertEquals(rej.size, 2)
    val bySnapshot = rej.map(x => x.snapshot -> x).toMap
    assertEquals(bySnapshot.keySet, Set(s1, s2))
    Vector(s1 -> f1, s2 -> f2).foreach { (s, f) =>
      val x = bySnapshot(s)
      assertEquals(x.format, RejectRecord.Format)
      assertEquals(x.job, DblpExtractJob.Name)
      assertEquals(x.reasonCode, RejectReasons.SnapshotConflict)
      assertEquals(x.recordId, Some("journals/synthb3/K"))
      assertEquals((x.source, x.runId), ("DBLP", runId))
      assert(x.inputUri.endsWith("/" + f.getFileName.toString), x.inputUri)
      assertEquals(x.locator, s"byte-offset=${byteOffset(f, kStart)}")
      assert(x.excerpt.startsWith(kStart), x.excerpt)
    }

    // counters balance: 4 records read, U kept twice, K rejected twice
    val j1 = r.job(DblpExtractJob.Name)
    assertEquals(
      (
        j1.counter(Counters.Input),
        j1.counter(Counters.Accepted),
        j1.counter(Counters.Rejected),
        j1.counter(Counters.Duplicate),
        j1.counter(Counters.Conflict),
        j1.counter(Counters.ReasonGroup, RejectReasons.SnapshotConflict)
      ),
      (4L, 2L, 2L, 0L, 2L, 2L)
    )
    balanced(r, DblpExtractJob.Name)
    val j2 = r.job(MentionTeamsJob.Name)
    assertEquals(j2.counter(Counters.Input), 4L) // two works lines, two attributes lines
    assertEquals(j2.counter(Counters.Rejected), 0L)
    assertEquals(j2.counter(Counters.OutputGroup, Counters.MentionTeams), 1L)
    val j3 = r.job(MentionPairsJob.Name)
    assertEquals((j3.counter(Counters.Rejected), j3.counter(Counters.EmittedPairs)), (0L, 3L))
    assertEquals(rejectsOf(r, MentionTeamsJob.Name), Vector.empty)
    assertEquals(rejectsOf(r, MentionPairsJob.Name), Vector.empty)

    // U and its works, mentions, attributes, team, authorships and pairs are exactly what a run
    // of the same snapshots without K writes (same run ID): nothing unrelated was discarded
    val refDir = scratch("scholarchain-hadoop-b3-snapin-ref")
    val ref = run(
      Vector(
        PipelineInput(SourceType.Dblp, s1, xml(refDir, "first.xml", Vector(u)).toUri.toString),
        PipelineInput(SourceType.Dblp, s2, xml(refDir, "second.xml", Vector(u)).toUri.toString)
      ),
      runId,
      scratch("scholarchain-hadoop-b3-snapref")
    )
    val got = curatedLines(r)
    val want = curatedLines(ref)
    assertEquals(got.keySet, want.keySet)
    got.keys.toVector.sorted.foreach(key => assertEquals(got(key), want(key), key))
    assert(got.values.flatten.forall(!_.contains("journals/synthb3/K")))
    Vector(s"works/$s1", s"works/$s2", s"${RecordTypes.SourceWorkAttributes}/$s1").foreach(key =>
      assertEquals(got(key).size, 1, key)
    )
    assertEquals(got(RecordTypes.MentionTeams).size, 1)
    assertEquals(got(RecordTypes.MentionPairCandidates).size, 3)
    assertEquals(got(RecordTypes.MentionTeams).head.contains("journals/synthb3/U"), true)
  }

  test("field-diagnostic-v1: every code end to end, with provenance and counters") {
    val runId = TestSupport.runId(52L)
    val inDir = scratch("scholarchain-hadoop-b3-diagin")
    val diagStart = """<article mdate="2026-01-01" key="journals/synthb3/Diag">"""
    val mdateStart = """<article mdate="2026-02-30" key="journals/synthb3/Mdate">"""
    val f = xml(
      inDir,
      "diag.xml",
      Vector(
        diagStart + """<author orcid=" ">Dee One</author><author>Dee Two</author>""" +
          "<title>Diagnostics.</title><year>2024</year><ee>https://e.org/a b</ee>" +
          "<url>db/journals/synthb3.html#Diag</url><url>db/second.html</url></article>",
        mdateStart + "<author>Em One</author><title>Bad date.</title><year>2024</year></article>"
      )
    )
    val snap = "synthetic-b3-diag"
    val r = run(
      Vector(PipelineInput(SourceType.Dblp, snap, f.toUri.toString)),
      runId,
      scratch("scholarchain-hadoop-b3-diag")
    )
    val j1 = r.job(DblpExtractJob.Name)
    // diagnostics never reject: both records are kept
    assertEquals(
      (j1.counter(Counters.Input), j1.counter(Counters.Accepted), j1.counter(Counters.Rejected)),
      (2L, 2L, 0L)
    )
    balanced(r, DblpExtractJob.Name)
    val diag = TestSupport
      .linesOf(r.outputs("reports/field-diagnostics"))
      .map(upickle.default.read[FieldDiagnostic](_))
    val diagOff = byteOffset(f, diagStart)
    val mdateOff = byteOffset(f, mdateStart)
    assertEquals(
      diag.map(d => (d.recordId, d.code, d.field, d.rawValue, d.locator)).toSet,
      Set(
        ("journals/synthb3/Diag", "BLANK_ORCID", "author[0].orcid", " ", s"byte-offset=$diagOff"),
        (
          "journals/synthb3/Diag",
          "INVALID_ATTRIBUTE",
          "ee[0]",
          "https://e.org/a b",
          s"byte-offset=$diagOff"
        ),
        ("journals/synthb3/Diag", "EXTRA_URL", "url[1]", "db/second.html", s"byte-offset=$diagOff"),
        (
          "journals/synthb3/Mdate",
          "MALFORMED_MDATE",
          "mdate",
          "2026-02-30",
          s"byte-offset=$mdateOff"
        )
      )
    )
    diag.foreach { d =>
      assertEquals(
        (d.format, d.job, d.source, d.snapshot, d.runId, d.rawValueTruncated),
        (FieldDiagnostic.Format, DblpExtractJob.Name, "DBLP", snap, runId, false)
      )
      assert(d.inputUri.endsWith("/diag.xml"), d.inputUri)
      assert(d.message.nonEmpty)
    }
    Vector("BLANK_ORCID", "INVALID_ATTRIBUTE", "EXTRA_URL", "MALFORMED_MDATE").foreach(c =>
      assertEquals(j1.counter(Counters.DiagnosticGroup, c), 1L, c)
    )
    assertEquals(j1.counter(Counters.OutputGroup, Counters.FieldDiagnostics), 4L)
  }
}
