package scholarchain.hadoop

import java.nio.file.{Files, Path}
import java.time.Instant

import scala.concurrent.duration.Duration

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.mapreduce.Job
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import scholarchain.core.ids.{IdEncoding, RunIds}
import scholarchain.core.json.Json
import scholarchain.core.layout.{CuratedLayout, JsonLinesFiles, RecordKeys}
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validator, Validators}
import scholarchain.hadoop.common.{Counters, FieldDiagnostic, RejectReasons, RejectRecord}
import scholarchain.hadoop.dblp.DblpXmlInputFormat
import scholarchain.hadoop.jobs.{
  DblpExtractJob,
  MentionPairsJob,
  MentionTeamsJob,
  OversizeTeamReport
}
import scholarchain.hadoop.pipeline.{HadoopPipeline, PipelineInput, PipelineResult}
import upickle.default.ReadWriter

/**
 * Local-runner integration tests (`mapreduce.framework.name=local`): every job runs through
 * `Job.waitForCompletion` with the framework's shuffle and sort. Inputs are the committed DBLP
 * samples and the Phase 4 SYNTHETIC fixtures (synthetic coverage, not real-data validation, except
 * where a test names the real samples).
 */
class PipelineSuite extends munit.FunSuite {

  override val munitTimeout: Duration = Duration(15, "min")

  private val startedAt = Instant.parse("2026-11-07T00:00:00Z")
  private var dirs = Vector.empty[Path]

  override def afterAll(): Unit = dirs.foreach(TestSupport.deleteTree)

  private def input(rel: String, snapshot: String = TestSupport.SyntheticSnapshot) =
    PipelineInput(SourceType.Dblp, snapshot, TestSupport.sample(rel).toUri.toString)

  private def runPipeline(
      inputs: Vector[PipelineInput],
      runId: String,
      threshold: Int = 100,
      reduces: Int = 2,
      tweak: Configuration => Unit = _ => (),
      outDir: Option[Path] = None
  ): (PipelineResult, Path) = {
    val dir = TestSupport.tempDir("scholarchain-hadoop-it")
    dirs :+= dir
    val out = outDir.getOrElse(dir.resolve("out"))
    val conf = TestSupport.localConf(dir)
    tweak(conf)
    val hc = TestSupport.hadoopConfig(TestSupport.rootUri(out), threshold, reduces)
    val r = HadoopPipeline.run(conf, hc, runId, inputs, startedAt, "test-version")
    (r.fold(m => fail(s"pipeline failed: $m"), identity), out)
  }

  /** Checks the envelope of one curated directory and returns its records (CONTRACTS 6.1). */
  private def curated[A: ReadWriter: Validator](
      dirUri: String,
      key: A => String,
      runId: String,
      prov: A => Provenance
  ): Vector[A] = {
    val dir = TestSupport.localPath(dirUri)
    assert(Files.exists(dir.resolve(JsonLinesFiles.SuccessMarker)), s"no _SUCCESS in $dir")
    val names = TestSupport.allFiles(dir).filterNot(n => n.startsWith(".") || n.startsWith("_"))
    names.foreach(n =>
      assert(JsonLinesFiles.partitionOf(n).isDefined, s"unexpected file $n in $dir")
    )
    val perPart = TestSupport.partFiles(dir).map { p =>
      val lines = TestSupport.readGzLines(p)
      val recs = lines.map { l =>
        val a = Json.parse[A](l).fold(m => fail(s"$p: $m"), identity)
        assertEquals(Validation.errors(a), Vector.empty, l)
        assertEquals(Json.canonicalLine(a), l, "lines are canonical")
        assertEquals(prov(a).runId, runId)
        assert(prov(a).sourceRecordIds.nonEmpty)
        a
      }
      val keys = recs.map(key)
      keys.sliding(2).foreach {
        case Vector(x, y) => assert(IdEncoding.compareUtf8(x, y) < 0, s"$p not sorted: $x, $y")
        case _ => ()
      }
      recs
    }
    val all = perPart.flatten
    assertEquals(all.map(key).distinct.size, all.size, s"duplicate keys in $dir")
    all
  }

  private def rejects(r: PipelineResult, job: String): Vector[RejectRecord] = {
    val d = r.outputs(s"rejects/$job")
    assert(Files.exists(TestSupport.localPath(d).resolve("_SUCCESS")))
    TestSupport.linesOf(d).map(l => upickle.default.read[RejectRecord](l))
  }

  import Validators.given

  test("(a) record boundaries: small input splits read every split-stress record exactly once") {
    val runId = TestSupport.runId(11L)
    val in = input(TestSupport.SplitStress)
    // 16 KiB splits: 14 map tasks over the 216 KB file, 13 records straddle a split boundary
    // (sidecar `split_straddling_records`); a small sort buffer keeps 14 local tasks cheap
    val tweak: Configuration => Unit = { c =>
      c.setLong(FileInputFormat.SPLIT_MAXSIZE, 16384L)
      c.setInt("mapreduce.task.io.sort.mb", 8)
    }
    // the split computation the job uses: many splits for one 216 KB file
    val probeDir = TestSupport.tempDir("probe")
    dirs :+= probeDir // NIT-2: deleted after the suite like every other scratch directory
    val probe = TestSupport.localConf(probeDir)
    tweak(probe)
    val job = Job.getInstance(probe)
    FileInputFormat.addInputPath(job, new org.apache.hadoop.fs.Path(in.uri))
    val splits = new DblpXmlInputFormat().getSplits(job)
    assertEquals(splits.size, 14)

    val (r, _) = runPipeline(Vector(in), runId, tweak = tweak)
    val j1 = r.job(DblpExtractJob.Name)
    val sidecar = ujson.read(
      Files.readString(TestSupport.sample(TestSupport.SplitStress + ".provenance.json"))
    )("expected")
    val expected = sidecar("records").arr.toVector.filter(_("type").str != "www").map(_("key").str)
    assertEquals(j1.counter(Counters.Input), 141L)
    assertEquals(j1.counter(Counters.Accepted), 140L)
    assertEquals(j1.counter(Counters.Rejected), 1L)
    assertEquals(j1.counter(Counters.Duplicate), 0L)
    val works = curated[WorkRecord](
      r.outputs(s"works/${TestSupport.SyntheticSnapshot}"),
      RecordKeys.work,
      runId,
      _.provenance
    )
    assertEquals(works.map(_.sourceRecordId).sorted, expected.sorted)
    assertEquals(works.map(_.authors.size).sum, 2659)
    assertEquals(r.job(MentionPairsJob.Name).counter(Counters.EmittedPairs), 43312L)
    assertEquals(r.largestTeam.map(_.maxTeamSize), Some(150))
    if (j1.launchedMaps > 0) assertEquals(j1.launchedMaps, splits.size.toLong)
  }

  test("(b) counters of the records fixture equal phase4-fixtures.md; (f) outputs validate") {
    val runId = TestSupport.runId(12L)
    val (r, _) = runPipeline(Vector(input(TestSupport.Records)), runId)
    val j1 = r.job(DblpExtractJob.Name)
    assertEquals(j1.counter(Counters.Input), 27L)
    assertEquals(j1.counter(Counters.Accepted), 18L)
    assertEquals(j1.counter(Counters.Rejected), 8L)
    assertEquals(j1.counter(Counters.Duplicate), 1L)
    assertEquals(j1.counter(Counters.Conflict), 2L)
    assertEquals(j1.counter(Counters.MissingKey), 0L)
    assertEquals(j1.counter(Counters.SchemaFailure), 0L)
    assertEquals(j1.counter(Counters.OversizeBlock), 0L)
    assertEquals(
      j1.counter(Counters.Input),
      j1.counter(Counters.Accepted) + j1.counter(Counters.Rejected) + j1.counter(Counters.Duplicate)
    )
    assertEquals(j1.counter(Counters.ReasonGroup, RejectReasons.UnsupportedRecordType), 6L)
    assertEquals(j1.counter(Counters.ReasonGroup, RejectReasons.DuplicateKeyConflict), 2L)
    assertEquals(j1.counter(Counters.RecordTypeGroup, "article"), 12L)
    assertEquals(j1.counter(Counters.RecordTypeGroup, "www"), 6L)
    assertEquals(j1.counter(Counters.LinkGroup, "DOI_LINKS"), 18L)
    val j2 = r.job(MentionTeamsJob.Name)
    assertEquals(j2.counter(Counters.Input), 36L) // 18 works + 18 source work attributes
    assertEquals(j2.counter(Counters.OutputGroup, Counters.MentionTeams), 18L)
    assertEquals(j2.counter(Counters.OutputGroup, Counters.SourceWorkAttributes), 18L)
    assertEquals(j2.counter(Counters.OutputGroup, Counters.AuthorMentions), 86L)
    assertEquals(j2.counter(Counters.OversizeAuthorTeam), 0L)
    assertEquals(j2.counter(Counters.TeamSizeGroup, "SIZE_0000"), 2L)
    assertEquals(j2.counter(Counters.TeamSizeGroup, "SIZE_0001"), 6L)
    assertEquals(j2.counter(Counters.TeamSizeGroup, "SIZE_0002"), 5L)
    assertEquals(j2.counter(Counters.TeamSizeGroup, "SIZE_0003"), 2L)
    val j3 = r.job(MentionPairsJob.Name)
    assertEquals(
      j3.counter(Counters.EmittedPairs),
      1287L
    ) // 1292 minus the duplicate (1) and conflict (1 + 3)
    assertEquals(j3.counter(Counters.OutputGroup, Counters.PairsExpanded), 1287L)
    assertEquals(j3.counter(Counters.OutputGroup, Counters.MentionAuthorships), 86L)

    // (f) every curated record validates, is canonical, sorted and unique, and carries provenance
    val works = curated[WorkRecord](
      r.outputs(s"works/${TestSupport.SyntheticSnapshot}"),
      RecordKeys.work,
      runId,
      _.provenance
    )
    val mentions = curated[AuthorMention](
      r.outputs(s"author-mentions/${TestSupport.SyntheticSnapshot}"),
      RecordKeys.authorMention,
      runId,
      _.provenance
    )
    val teams = curated[MentionTeam](
      r.outputs(CuratedLayout.RecordTypes.MentionTeams),
      RecordKeys.mentionTeam,
      runId,
      _.provenance
    )
    val authorships = curated[MentionAuthorship](
      r.outputs(CuratedLayout.RecordTypes.MentionAuthorships),
      RecordKeys.mentionAuthorship,
      runId,
      _.provenance
    )
    val pairs = curated[MentionPairCandidate](
      r.outputs(CuratedLayout.RecordTypes.MentionPairCandidates),
      RecordKeys.mentionPair,
      runId,
      _.provenance
    )
    val attributes = curated[SourceWorkAttributes](
      r.outputs(
        s"${CuratedLayout.RecordTypes.SourceWorkAttributes}/${TestSupport.SyntheticSnapshot}"
      ),
      RecordKeys.sourceWorkAttributes,
      runId,
      _.provenance
    )
    val unsupported = curated[UnsupportedIdentifier](
      r.outputs(
        s"${CuratedLayout.RecordTypes.UnsupportedIdentifiers}/${TestSupport.SyntheticSnapshot}"
      ),
      RecordKeys.unsupportedIdentifier,
      runId,
      _.provenance
    )
    assertEquals(
      (works.size, mentions.size, teams.size, authorships.size, pairs.size),
      (18, 86, 18, 86, 1287)
    )
    // MAJOR-2: one attributes record per retained work, same record ID, work ID and provenance
    assertEquals(attributes.size, works.size)
    assertEquals(
      attributes.map(a => (a.sourceRecordId, a.workId, a.provenance)).toSet,
      works.map(w => (w.sourceRecordId, w.workId, w.provenance)).toSet
    )
    assertEquals(attributes.map(_.sourceWorkId).toSet, teams.map(_.sourceWorkId).toSet)
    assertEquals(unsupported, Vector.empty)
    assertEquals(mentions.toSet, works.flatMap(_.authors).toSet)
    works.foreach { w =>
      assertEquals(w.provenance.sourceType, SourceType.Dblp)
      assertEquals(w.provenance.snapshot, TestSupport.SyntheticSnapshot)
      assertEquals(w.provenance.sourceRecordIds, Vector(w.sourceRecordId))
    }
    assert(!works.exists(_.sourceRecordId == "journals/synthp4/DupConflict24"))
    assertEquals(works.count(_.sourceRecordId == "journals/synthp4/DupExact24"), 1)
    val label = RunIds.snapshotLabel(runId).toOption.get
    (teams.map(_.provenance) ++ authorships.map(_.provenance) ++ pairs.map(_.provenance)).foreach {
      p =>
        assertEquals(p.sourceType, SourceType.ScholarChain)
        assertEquals(p.snapshot, label)
        assertEquals(
          p.upstreamSnapshots,
          Vector(SnapshotRef(SourceType.Dblp, TestSupport.SyntheticSnapshot))
        )
    }
    // per work, the pairs equal core's reference expansion
    teams.foreach { t =>
      val expected = MentionPairs.expand(t, t.provenance).toOption.get
      assertEquals(
        pairs.filter(_.sourceWorkId == t.sourceWorkId).sortBy(_.pairId),
        expected.sortBy(_.pairId)
      )
    }
    val rej = rejects(r, DblpExtractJob.Name)
    assertEquals(rej.size, 8)
    assertEquals(
      rej.filter(_.reasonCode == RejectReasons.DuplicateKeyConflict).map(_.recordId),
      Vector.fill(2)(Some("journals/synthp4/DupConflict24"))
    )
    // the run manifest
    val manifest = Json
      .parseValidated[RunManifest](
        Files.readString(TestSupport.localPath(r.manifestPath)).stripLineEnd
      )
      .fold(e => fail(e.mkString("; ")), identity)
    assertEquals(manifest.runId, runId)
    assertEquals(manifest.stage, HadoopPipeline.Stage)
    assertEquals(manifest.inputs.map(_.snapshot), Vector(TestSupport.SyntheticSnapshot))
    assertEquals(manifest.parameters("oversize-team-threshold"), "100")
    assertEquals(manifest.startedAt, "2026-11-07T00:00:00Z")
  }

  test("(c) malformed records are written as reject-v1 lines and counted by reason") {
    val runId = TestSupport.runId(13L)
    val (r, _) = runPipeline(Vector(input(TestSupport.Malformed4)), runId)
    val j1 = r.job(DblpExtractJob.Name)
    assertEquals(j1.counter(Counters.Input), 11L)
    assertEquals(j1.counter(Counters.Accepted), 1L) // the invalid-ORCID record is kept (MINOR-4)
    assertEquals(j1.counter(Counters.Rejected), 10L)
    assertEquals(j1.counter(Counters.MissingKey), 1L)
    assertEquals(j1.counter(Counters.OutputGroup, Counters.UnsupportedIdentifiers), 1L)
    val rej = rejects(r, DblpExtractJob.Name)
    assertEquals(rej.size, 10)
    assertEquals(
      rej.map(_.reasonCode).groupBy(identity).view.mapValues(_.size).toMap,
      Map(
        RejectReasons.MissingKey -> 1,
        RejectReasons.UndefinedEntity -> 1,
        RejectReasons.MalformedYear -> 1,
        RejectReasons.EmptyAuthor -> 1,
        RejectReasons.XmlParseError -> 2,
        RejectReasons.MalformedKey -> 1,
        RejectReasons.UnsupportedRecordType -> 1,
        RejectReasons.MissingTitle -> 1,
        RejectReasons.UnclosedRecord -> 1
      )
    )
    rej.foreach { x =>
      assertEquals(x.format, RejectRecord.Format)
      assertEquals(x.job, DblpExtractJob.Name)
      assertEquals(x.source, "DBLP")
      assertEquals(x.snapshot, TestSupport.SyntheticSnapshot)
      assertEquals(x.runId, runId)
      assert(x.inputUri.endsWith("dblp-phase4.synthetic.malformed.xml"), x.inputUri)
      assert(x.locator.startsWith("byte-offset="))
      assert(x.excerpt.codePointCount(0, x.excerpt.length) <= RejectRecord.ExcerptChars)
      assert(x.excerpt.startsWith("<"))
      assertEquals(j1.counter(Counters.ReasonGroup, x.reasonCode) > 0, true)
    }
    assertEquals(
      rej.find(_.reasonCode == RejectReasons.UnclosedRecord).flatMap(_.recordId),
      Some("journals/synthp4bad/Truncated")
    )
    val works = curated[WorkRecord](
      r.outputs(s"works/${TestSupport.SyntheticSnapshot}"),
      RecordKeys.work,
      runId,
      _.provenance
    )
    assertEquals(works.map(_.sourceRecordId), Vector("journals/synthp4bad/Orcid"))
    assertEquals(works.head.authors.map(_.orcid), Vector(None))
    val unsupported = curated[UnsupportedIdentifier](
      r.outputs(
        s"${CuratedLayout.RecordTypes.UnsupportedIdentifiers}/${TestSupport.SyntheticSnapshot}"
      ),
      RecordKeys.unsupportedIdentifier,
      runId,
      _.provenance
    )
    assertEquals(
      unsupported.map(u => (u.sourceRecordId, u.fieldPath, u.rawValue, u.reason, u.coreNamespace)),
      Vector(
        (
          "journals/synthp4bad/Orcid",
          "author[0].orcid",
          "0000-0000-0001-1010",
          UnsupportedIdentifierReason.InvalidForNamespace,
          Some("orcid")
        )
      )
    )
    assertEquals(unsupported.head.provenance, works.head.provenance)
    assertEquals(
      TestSupport.linesOf(r.outputs(CuratedLayout.RecordTypes.MentionTeams)).size,
      1
    )
  }

  /** Writes an ISO-8859-1 DBLP document with the given records into a new scratch file. */
  private def xmlFile(name: String, records: String): Path = {
    val d = TestSupport.tempDir("scholarchain-hadoop-xml")
    dirs :+= d
    val p = d.resolve(name)
    Files.write(
      p,
      ("<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?>\n<dblp>\n" + records + "\n</dblp>\n")
        .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)
    )
    p
  }

  test("MINOR-4: a malformed mdate keeps the work, unsets sourceModified, writes a diagnostic") {
    val runId = TestSupport.runId(31L)
    val f = xmlFile(
      "mdate.xml",
      """<article mdate="2026-02-30" key="journals/synthb2/BadDate"><author>A One</author><title>Bad date.</title><year>2024</year></article>
        |<article mdate="2026-11-01" key="journals/synthb2/GoodDate"><author>B Two</author><title>Good date.</title><year>2024</year></article>""".stripMargin
    )
    val in = PipelineInput(SourceType.Dblp, "synthetic-b2", f.toUri.toString)
    val (r, _) = runPipeline(Vector(in), runId)
    val j1 = r.job(DblpExtractJob.Name)
    assertEquals(
      (j1.counter(Counters.Input), j1.counter(Counters.Accepted), j1.counter(Counters.Rejected)),
      (2L, 2L, 0L)
    )
    assertEquals(j1.counter(Counters.DiagnosticGroup, "MALFORMED_MDATE"), 1L)
    assertEquals(j1.counter(Counters.OutputGroup, Counters.FieldDiagnostics), 1L)
    val attrs = curated[SourceWorkAttributes](
      r.outputs(s"${CuratedLayout.RecordTypes.SourceWorkAttributes}/synthetic-b2"),
      RecordKeys.sourceWorkAttributes,
      runId,
      _.provenance
    )
    assertEquals(
      attrs.map(a => a.sourceRecordId -> a.sourceModified).toMap,
      Map(
        "journals/synthb2/BadDate" -> None,
        "journals/synthb2/GoodDate" -> Some("2026-11-01")
      )
    )
    val diag = TestSupport
      .linesOf(r.outputs("reports/field-diagnostics"))
      .map(upickle.default.read[FieldDiagnostic](_))
    assertEquals(diag.size, 1)
    val d = diag.head
    assertEquals(
      (d.format, d.job, d.source, d.snapshot, d.runId, d.recordId, d.code, d.field, d.rawValue),
      (
        FieldDiagnostic.Format,
        DblpExtractJob.Name,
        "DBLP",
        "synthetic-b2",
        runId,
        "journals/synthb2/BadDate",
        "MALFORMED_MDATE",
        "mdate",
        "2026-02-30"
      )
    )
    assert(d.inputUri.endsWith("/mdate.xml"), d.inputUri)
    assertEquals(
      d.locator,
      s"byte-offset=${Files.readString(f, java.nio.charset.StandardCharsets.ISO_8859_1).indexOf("<article")}"
    )
    assertEquals(rejects(r, DblpExtractJob.Name), Vector.empty)
    assert(
      Files.exists(
        TestSupport.localPath(r.outputs("reports/field-diagnostics")).resolve("_SUCCESS")
      )
    )
  }

  test("MINOR-5: gzip-compressed DBLP input gives the same output as the uncompressed file") {
    val runId = TestSupport.runId(32L)
    val src = TestSupport.tempDir("scholarchain-hadoop-gz")
    dirs :+= src
    val names = Vector(TestSupport.Records, TestSupport.CommonName, TestSupport.Malformed4)
    val plain = names.zipWithIndex.map { (rel, i) =>
      val p = src.resolve(s"in$i.xml")
      Files.copy(TestSupport.sample(rel), p)
      p
    }
    // the .gz files are produced here (no committed binary)
    val gz = plain.map { p =>
      val g = src.resolve(p.getFileName.toString + ".gz")
      val out = new java.util.zip.GZIPOutputStream(Files.newOutputStream(g))
      try out.write(Files.readAllBytes(p))
      finally out.close()
      g
    }
    def ins(ps: Vector[Path]) =
      ps.map(p => PipelineInput(SourceType.Dblp, TestSupport.SyntheticSnapshot, p.toUri.toString))
    val base = TestSupport.tempDir("scholarchain-hadoop-gzout")
    dirs :+= base
    val root = base.resolve("out")
    val (rPlain, _) = runPipeline(ins(plain), runId, outDir = Some(root))
    val outPlain = Files.move(root, base.resolve("plain"))
    val (rGz, _) = runPipeline(ins(gz), runId, outDir = Some(root))
    assertEquals(
      rGz.job(DblpExtractJob.Name).counters,
      rPlain.job(DblpExtractJob.Name).counters
    )
    // Rejects without a readable key are partitioned by their input URI, which differs (.gz), so
    // lines are compared per directory (all part files together), not per part file.
    def perDir(t: Map[String, Vector[String]]): Map[String, Vector[String]] =
      t.toVector
        .groupBy((k, _) => k.split('/').dropRight(1).mkString("/"))
        .map((d, fs) => d -> fs.flatMap(_._2).sorted)
    val a = perDir(normalizedTree(outPlain, runId))
    val b = perDir(
      normalizedTree(root, runId).map((k, v) => k -> v.map(_.replace(".xml.gz", ".xml")))
    )
    assertEquals(a.keySet, b.keySet)
    a.keys.toVector.sorted.foreach(k => assertEquals(b(k), a(k), k))
    assert(a.keys.exists(_.contains("source-work-attributes")))
    assert(rGz.job(DblpExtractJob.Name).counter(Counters.Accepted) > 0)
    // the common-name fixture (NIT-2) is read and kept
    val works = TestSupport
      .linesOf(rGz.outputs(s"works/${TestSupport.SyntheticSnapshot}"))
      .map(Json.parse[WorkRecord](_).toOption.get)
    assert(
      works.exists(_.sourceRecordId.startsWith("journals/synthp4cn/")),
      works.map(_.sourceRecordId).take(5)
    )
  }

  test("MINOR-3: a key whose snapshots disagree is rejected everywhere; every work has its team") {
    val runId = TestSupport.runId(33L)
    val text = Files.readString(
      TestSupport.sample(TestSupport.Records),
      java.nio.charset.StandardCharsets.ISO_8859_1
    )
    val team04Year = "<booktitle>Synthetic Handbook</booktitle>\n<year>2023</year>"
    assert(text.contains(team04Year))
    // the second snapshot is the fixture with one record changed (Team04's year)
    val dir = TestSupport.tempDir("scholarchain-hadoop-snap")
    dirs :+= dir
    val changed = dir.resolve("records-second.xml")
    Files.write(
      changed,
      text
        .replace(team04Year, "<booktitle>Synthetic Handbook</booktitle>\n<year>2022</year>")
        .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)
    )
    val ins = Vector(
      input(TestSupport.Records),
      PipelineInput(SourceType.Dblp, "synthetic-second", changed.toUri.toString)
    )
    val (r, _) = runPipeline(ins, runId)
    val j1 = r.job(DblpExtractJob.Name)
    val rej = rejects(r, DblpExtractJob.Name)
    val snapRej = rej.filter(_.reasonCode == RejectReasons.SnapshotConflict)
    assertEquals(
      snapRej.map(x => (x.recordId, x.snapshot)).toSet,
      Set(
        (Some("books/synthp4/coll/Team04"), TestSupport.SyntheticSnapshot),
        (Some("books/synthp4/coll/Team04"), "synthetic-second")
      )
    )
    assertEquals(j1.counter(Counters.ReasonGroup, RejectReasons.SnapshotConflict), 2L)
    assertEquals(j1.counter(Counters.Conflict), 2L + 2L + 2L) // DupConflict24 in each, Team04
    assertEquals(
      j1.counter(Counters.Input),
      j1.counter(Counters.Accepted) + j1.counter(Counters.Rejected) + j1.counter(Counters.Duplicate)
    )
    val works = Vector(TestSupport.SyntheticSnapshot, "synthetic-second").flatMap(s =>
      curated[WorkRecord](r.outputs(s"works/$s"), RecordKeys.work, runId, _.provenance)
    )
    assertEquals(works.size, 17 * 2)
    assert(!works.exists(_.sourceRecordId == "books/synthp4/coll/Team04"))
    val teams = curated[MentionTeam](
      r.outputs(CuratedLayout.RecordTypes.MentionTeams),
      RecordKeys.mentionTeam,
      runId,
      _.provenance
    )
    // no work without its team, no team without its works
    assertEquals(teams.map(_.sourceRecordId).toSet, works.map(_.sourceRecordId).toSet)
    assertEquals(teams.size, 17)
    assertEquals(r.job(MentionTeamsJob.Name).counter(Counters.Conflict), 0L)
    val attrs = Vector(TestSupport.SyntheticSnapshot, "synthetic-second").flatMap(s =>
      TestSupport.linesOf(r.outputs(s"${CuratedLayout.RecordTypes.SourceWorkAttributes}/$s"))
    )
    assertEquals(attrs.size, 17 * 2)
  }

  test("(d) the 1,000-author team gives exactly 499,500 pairs and is flagged as oversize") {
    val runId = TestSupport.runId(14L)
    val (r, _) = runPipeline(Vector(input(TestSupport.Giant)), runId, threshold = 100, reduces = 3)
    val j2 = r.job(MentionTeamsJob.Name)
    assertEquals(j2.counter(Counters.OversizeAuthorTeam), 1L)
    assertEquals(j2.counter(Counters.TeamSizeGroup, "SIZE_1000_PLUS"), 1L)
    val j3 = r.job(MentionPairsJob.Name)
    assertEquals(j3.counter(Counters.EmittedPairs), 499504L) // 1 + 499500 + 3
    assertEquals(j3.counter(Counters.OutputGroup, Counters.PairsExpanded), 499504L)
    assertEquals(
      r.largestTeam.map(t => (t.maxTeamSize, t.pairCount, t.sourceRecordId)),
      Some((1000, 499500L, "journals/synthp4giant/Giant24"))
    )
    assertEquals(
      r.oversizeTeams.map(o => (o.sourceRecordId, o.teamSize, o.pairCount, o.threshold)),
      Vector(("journals/synthp4giant/Giant24", 1000, 499500L, 100))
    )
    val pairs = curated[MentionPairCandidate](
      r.outputs(CuratedLayout.RecordTypes.MentionPairCandidates),
      RecordKeys.mentionPair,
      runId,
      _.provenance
    )
    assertEquals(pairs.size, 499504)
    val giant = pairs.filter(_.sourceRecordId == "journals/synthp4giant/Giant24")
    assertEquals(giant.size, 499500)
    assert(giant.forall(_.teamSize == 1000))
    assertEquals(
      giant
        .map(p => (math.min(p.positionA, p.positionB), math.max(p.positionA, p.positionB)))
        .toSet
        .size,
      499500
    )
    val report = TestSupport
      .linesOf(r.outputs("reports/oversize-teams"))
      .map(upickle.default.read[OversizeTeamReport](_))
    assertEquals(report, r.oversizeTeams)
  }

  private def normalizedTree(out: Path, runId: String): Map[String, Vector[String]] = {
    val uuid = runId.stripPrefix(RunIds.Prefix)
    TestSupport
      .allFiles(out)
      .filterNot(_.split('/').last.startsWith("."))
      .map { rel =>
        val p = out.resolve(rel)
        val lines =
          if (rel.endsWith(".gz")) TestSupport.readGzLines(p)
          else Files.readString(p).linesIterator.toVector
        rel.replace(uuid, "<run>") -> lines.map(_.replace(uuid, "<run>"))
      }
      .toMap
  }

  test("(e) determinism: logical equality across run IDs; byte equality for the same run ID") {
    val ins = Vector(
      input(TestSupport.Records),
      input(TestSupport.SplitStress),
      input(TestSupport.Malformed4)
    )
    val (idA, idB) = (TestSupport.runId(21L), TestSupport.runId(22L))
    // All three runs write to the same root path (the root is recorded in the manifest and the
    // report); each finished tree is moved aside before the next run, since a run never
    // overwrites.
    val base = TestSupport.tempDir("scholarchain-hadoop-det")
    dirs :+= base
    val root = base.resolve("out")
    runPipeline(ins, idA, reduces = 3, outDir = Some(root))
    val outA = Files.move(root, base.resolve("outA"))
    runPipeline(ins, idB, reduces = 3, outDir = Some(root))
    val outB = Files.move(root, base.resolve("outB"))
    runPipeline(ins, idA, reduces = 3, outDir = Some(root))
    val outC = root
    val a = normalizedTree(outA, idA)
    val b = normalizedTree(outB, idB)
    assertEquals(a.keySet, b.keySet)
    a.keys.toVector.sorted.foreach(k => assertEquals(a(k), b(k), k))
    assert(a.keys.exists(_.contains("mention-pair-candidates")))
    // same input, same run ID: identical file set and identical bytes (gzip included)
    val filesA = TestSupport.allFiles(outA)
    val filesC = TestSupport.allFiles(outC)
    assertEquals(filesA, filesC)
    filesA.foreach { f =>
      assert(
        java.util.Arrays
          .equals(Files.readAllBytes(outA.resolve(f)), Files.readAllBytes(outC.resolve(f))),
        s"bytes differ: $f"
      )
    }
  }

  test("REAL samples plus two snapshots of one fixture: duplicates merged, teams merged") {
    val runId = TestSupport.runId(15L)
    val real = "rolling-2026-11-05"
    val copyDir = TestSupport.tempDir("scholarchain-hadoop-copy")
    dirs :+= copyDir
    val copy = copyDir.resolve("records-copy.xml")
    Files.copy(TestSupport.sample(TestSupport.Records), copy)
    val ins = Vector(
      input("dblp/dblp-head.real.xml", real),
      input("dblp/dblp-head-multi-author-doi.real.xml", real),
      input(TestSupport.Records),
      PipelineInput(SourceType.Dblp, "synthetic-phase4-second", copy.toUri.toString)
    )
    val (r, _) = runPipeline(ins, runId)
    val j1 = r.job(DblpExtractJob.Name)
    assertEquals(j1.counter(Counters.Input), 40L + 25L + 27L + 27L)
    // 3 keys appear verbatim in both real samples; DupExact24 once per synthetic snapshot
    assertEquals(j1.counter(Counters.Duplicate), 3L + 1L + 1L)
    val realWorks =
      curated[WorkRecord](r.outputs(s"works/$real"), RecordKeys.work, runId, _.provenance)
    assertEquals(realWorks.size, 40 + 25 - 3)
    assert(realWorks.forall(_.provenance.snapshot == real))
    val secondMentions = curated[AuthorMention](
      r.outputs("author-mentions/synthetic-phase4-second"),
      RecordKeys.authorMention,
      runId,
      _.provenance
    )
    assertEquals(secondMentions.size, 86)
    val teams = curated[MentionTeam](
      r.outputs(CuratedLayout.RecordTypes.MentionTeams),
      RecordKeys.mentionTeam,
      runId,
      _.provenance
    )
    // one team per source work: the fixture's 18 works are read from two snapshots and merged
    assertEquals(teams.size, realWorks.size + 18)
    val merged =
      teams.filter(_.source == SourceType.Dblp).filter(_.sourceRecordId.contains("synthp4"))
    assertEquals(merged.size, 18)
    merged.foreach(t =>
      assertEquals(
        t.provenance.upstreamSnapshots.map(_.snapshot),
        Vector(TestSupport.SyntheticSnapshot, "synthetic-phase4-second")
      )
    )
    assertEquals(r.job(MentionTeamsJob.Name).counter(Counters.Conflict), 0L)
  }

  test("a second run with the same run ID and root is refused before any job") {
    val runId = TestSupport.runId(16L)
    val dir = TestSupport.tempDir("scholarchain-hadoop-once")
    dirs :+= dir
    val conf = TestSupport.localConf(dir)
    val hc = TestSupport.hadoopConfig(TestSupport.rootUri(dir.resolve("out")))
    val ins = Vector(input(TestSupport.Malformed4))
    assert(HadoopPipeline.run(conf, hc, runId, ins, startedAt, "v").isRight)
    val second = HadoopPipeline.run(conf, hc, runId, ins, startedAt, "v")
    assert(second.left.exists(_.contains("already exists")), second.toString)
    assert(HadoopPipeline.run(conf, hc, "run1:not-a-uuid", ins, startedAt, "v").isLeft)
    assert(
      HadoopPipeline
        .run(
          conf,
          hc,
          TestSupport.runId(17L),
          Vector(input(TestSupport.Records, "bad:label")),
          startedAt,
          "v"
        )
        .isLeft
    )
  }
}
