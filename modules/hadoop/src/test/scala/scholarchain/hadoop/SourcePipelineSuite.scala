package scholarchain.hadoop

import java.nio.file.{Files, Path}
import java.time.Instant

import scala.concurrent.duration.Duration

import scholarchain.core.ids.{AbstractRefs, IdEncoding, RunIds}
import scholarchain.core.json.Json
import scholarchain.core.layout.CuratedLayout.RecordTypes
import scholarchain.core.model.*
import scholarchain.core.validation.Validators
import scholarchain.hadoop.common.{Counters, FieldDiagnostic, RejectReasons, RejectRecord}
import scholarchain.hadoop.jobs.{SourceNormalizeJob, SourceRekeyJob}
import scholarchain.hadoop.pipeline.{HadoopPipeline, PipelineInput, PipelineResult}

/**
 * Local-runner integration tests of README Phase 4 job 2 (`source-normalize` + `source-rekey`) on
 * the SYNTHETIC Phase 4 OpenAlex and Crossref fixtures, valid and malformed: counters, rejects,
 * curated layout, provenance, line order and determinism.
 */
class SourcePipelineSuite extends munit.FunSuite {

  override val munitTimeout: Duration = Duration(10, "min")

  private val startedAt = Instant.parse("2026-11-11T00:00:00Z")
  private val snap = TestSupport.SyntheticSnapshot
  private var dirs = Vector.empty[Path]
  override def afterAll(): Unit = dirs.foreach(TestSupport.deleteTree)
  private def scratch(prefix: String): Path = {
    val d = TestSupport.tempDir(prefix); dirs :+= d; d
  }

  private val oa = "openalex/phase4/openalex-works-phase4.synthetic.jsonl"
  private val oaBad = "openalex/phase4/malformed/openalex-works-phase4.synthetic.malformed.jsonl"
  private val cr = "crossref/phase4/crossref-works-phase4.synthetic.jsonl"
  private val crBad = "crossref/phase4/malformed/crossref-works-phase4.synthetic.malformed.jsonl"

  private def in(s: SourceType, rel: String) =
    PipelineInput(s, snap, TestSupport.sample(rel).toUri.toString)

  private val inputs = Vector(
    in(SourceType.OpenAlex, oa),
    in(SourceType.OpenAlex, oaBad),
    in(SourceType.Crossref, cr),
    in(SourceType.Crossref, crBad)
  )

  private def run(
      ins: Vector[PipelineInput],
      runId: String,
      out: Path,
      base: Path
  ): PipelineResult =
    HadoopPipeline
      .run(
        TestSupport.localConf(base),
        TestSupport.hadoopConfig(TestSupport.rootUri(out)),
        runId,
        ins,
        startedAt,
        "t"
      )
      .fold(m => fail(s"pipeline failed: $m"), identity)

  private lazy val runA: (PipelineResult, Path) = {
    val base = scratch("scholarchain-hadoop-job2-a")
    val out = base.resolve("out")
    (run(inputs, TestSupport.runId(301L), out, base), out)
  }

  private def lines(r: PipelineResult, k: String): Vector[String] =
    TestSupport.linesOf(r.outputs(k))
  private def sorted(keys: Vector[String]): Boolean =
    keys.zip(keys.drop(1)).forall((a, b) => IdEncoding.compareUtf8(a, b) < 0)

  /** Inside every part file of an output, lines are sorted by the record key (section 6.1). */
  private def partsSorted(r: PipelineResult, k: String, key: ujson.Value => String): Unit = {
    val parts = TestSupport.partFiles(TestSupport.localPath(r.outputs(k)))
    assert(parts.nonEmpty, k)
    parts.foreach(p =>
      assert(sorted(TestSupport.readGzLines(p).map(l => key(ujson.read(l)))), s"$k: $p")
    )
  }

  test("job 2 counters, rejects and reasons on the valid and malformed fixtures") {
    val (r, _) = runA
    val j = r.job(SourceNormalizeJob.Name)
    assert(!j.skipped)
    // 7 + 7 OpenAlex lines, 7 + 8 Crossref lines (DS1 added one kept invalid-ORCID-only work to
    // each malformed fixture, R4-MINOR-4)
    assertEquals(j.counter(Counters.Input), 29L)
    assertEquals(j.counter(Counters.SourceGroup, "OPENALEX"), 14L)
    assertEquals(j.counter(Counters.SourceGroup, "CROSSREF"), 15L)
    // the Crossref DOI on lines 5 and 6 (case variants, other titles) is a duplicate-key conflict;
    // the two DS1 invalid-ORCID-only works are accepted
    assertEquals(j.counter(Counters.Accepted), 14L)
    assertEquals(j.counter(Counters.Rejected), 15L)
    assertEquals(j.counter(Counters.Duplicate), 0L)
    assertEquals(j.counter(Counters.Conflict), 2L)
    assertEquals(j.counter(Counters.MissingKey), 2L)
    assertEquals(j.counter(Counters.SchemaFailure), 0L)
    assertEquals(
      j.counter(Counters.Input),
      j.counter(Counters.Accepted) + j.counter(Counters.Rejected) + j.counter(Counters.Duplicate)
    )
    val rejects =
      lines(r, s"rejects/${SourceNormalizeJob.Name}").map(upickle.default.read[RejectRecord](_))
    assertEquals(rejects.size.toLong, j.counter(Counters.Rejected))
    val reasons = rejects.groupMapReduce(_.reasonCode)(_ => 1)(_ + _)
    assertEquals(
      reasons,
      Map(
        RejectReasons.MalformedJson -> 2,
        RejectReasons.NotAnObject -> 1,
        RejectReasons.MissingKey -> 2,
        RejectReasons.MalformedDoi -> 1,
        RejectReasons.MalformedAuthors -> 2,
        RejectReasons.EmptyAuthor -> 2,
        RejectReasons.MalformedKey -> 1,
        RejectReasons.MissingTitle -> 1,
        RejectReasons.MalformedTitle -> 1,
        RejectReasons.DuplicateKeyConflict -> 2
      )
    )
    reasons.foreach((code, n) =>
      assertEquals(j.counter(Counters.ReasonGroup, code), n.toLong, code)
    )
    // reject provenance: source, snapshot, run, input file and the line's byte offset
    rejects.foreach { x =>
      assertEquals(
        (x.format, x.job, x.snapshot, x.runId),
        (RejectRecord.Format, SourceNormalizeJob.Name, snap, r.runId)
      )
      assert(x.locator.startsWith("line-offset="), x.locator)
      val f = TestSupport.localPath(x.inputUri)
      val bytes = Files.readAllBytes(f)
      val off = x.locator.stripPrefix("line-offset=").toInt
      assert(off == 0 || bytes(off - 1) == '\n'.toByte, s"$off is not a line start")
      assertEquals(x.source, if (x.inputUri.contains("/openalex/")) "OPENALEX" else "CROSSREF")
      assert(!x.excerpt.contains("SYNTHETIC ABSTRACT"))
    }
    val conflicts = rejects.filter(_.reasonCode == RejectReasons.DuplicateKeyConflict)
    assertEquals(
      conflicts.map(_.recordId).distinct,
      Vector(Some("10.5555/scholarchain-synthetic-p4-0022"))
    )
    // job 1 and the DBLP chain did not run
    assert(r.job("dblp-extract").skipped)
  }

  test("job 2 curated output: works, mentions, entities, attributes, unsupported IDs, sorted") {
    import Validators.given
    val (r, _) = runA
    def recs[A: upickle.default.ReadWriter: scholarchain.core.validation.Validator](
        rt: String,
        src: String
    ): Vector[A] =
      lines(r, s"$rt/$src/$snap").map(l =>
        Json.parseValidated[A](l).fold(e => fail(e.mkString("; ")), identity)
      )
    val oaWorks = recs[WorkRecord](RecordTypes.Works, "openalex")
    val crWorks = recs[WorkRecord](RecordTypes.Works, "crossref")
    // DS1 (R4-MINOR-4): one kept invalid-ORCID-only work from each malformed fixture
    assertEquals(oaWorks.size, 8)
    assertEquals(crWorks.size, 6)
    assert(oaWorks.exists(_.sourceRecordId == "W99990000000907"))
    assert(crWorks.exists(_.sourceRecordId == "10.5555/scholarchain-synthetic-p4-0918"))
    Vector("openalex", "crossref").foreach { s =>
      partsSorted(r, s"works/$s/$snap", _("sourceRecordId").str)
      partsSorted(r, s"${RecordTypes.AuthorMentions}/$s/$snap", _("mentionId").str)
      partsSorted(r, s"${RecordTypes.SourceWorkAttributes}/$s/$snap", _("sourceWorkId").str)
      partsSorted(
        r,
        s"${RecordTypes.UnsupportedIdentifiers}/$s/$snap",
        j => s"${j("sourceRecordId").str} ${j("fieldPath").str}"
      )
    }
    assert(!crWorks.exists(_.sourceRecordId == "10.5555/scholarchain-synthetic-p4-0022"))
    // provenance on every work: the source's own, this snapshot and run, the work's own record ID
    (oaWorks ++ crWorks).foreach { w =>
      assertEquals(w.provenance.sourceType, w.source)
      assertEquals(w.provenance.snapshot, snap)
      assertEquals(w.provenance.runId, r.runId)
      assertEquals(w.provenance.sourceRecordIds, Vector(w.sourceRecordId))
    }
    // abstract references name a file the run read (the manifest inputs) and the work's own record
    val manifest = upickle.default.read[RunManifest](
      Files.readString(TestSupport.localPath(r.manifestPath)).strip()
    )
    assertEquals(manifest.stage, HadoopPipeline.Stage)
    assertEquals(
      manifest.inputs.map(_.sourceType).toSet,
      Set(SourceType.OpenAlex, SourceType.Crossref)
    )
    val refs = (oaWorks ++ crWorks).flatMap(w => w.abstractTextRef.map(w -> _))
    assertEquals(refs.size, 6)
    refs.foreach { (w, ref) =>
      assertEquals(AbstractRefs.inputError(ref, manifest.inputs), None)
      assertEquals(AbstractRefs.recordError(ref, w.source, w.sourceRecordId), None)
    }
    assertEquals(
      r.job(SourceNormalizeJob.Name).counter(Counters.OutputGroup, Counters.AbstractRefs),
      6L
    )
    // re-keyed records
    val rk = r.job(SourceRekeyJob.Name)
    val oaMentions = recs[AuthorMention](RecordTypes.AuthorMentions, "openalex")
    val crMentions = recs[AuthorMention](RecordTypes.AuthorMentions, "crossref")
    assertEquals(
      oaMentions.map(_.mentionId).toSet,
      oaWorks.flatMap(_.authors.map(_.mentionId)).toSet
    )
    // DS1: one author mention and one attributes record per kept invalid-ORCID-only work
    assertEquals(oaMentions.size, 12)
    assertEquals(crMentions.size, 9)
    val oaAttrs = recs[SourceWorkAttributes](RecordTypes.SourceWorkAttributes, "openalex")
    assertEquals(oaAttrs.size, 8)
    assertEquals(recs[SourceWorkAttributes](RecordTypes.SourceWorkAttributes, "crossref").size, 6)
    // one institution and one topic, embedded in many works, merged into one record each
    val insts = recs[Institution](RecordTypes.Institutions, "openalex")
    assertEquals(insts.map(_.institutionId), Vector("in1:openalex:I99990000000001"))
    assertEquals(
      recs[Topic](RecordTypes.Topics, "openalex").map(_.topicId),
      Vector("tp1:openalex:T999900001")
    )
    assertEquals(recs[Venue](RecordTypes.Venues, "openalex"), Vector.empty)
    assertEquals(recs[Institution](RecordTypes.Institutions, "crossref"), Vector.empty)
    assertEquals(rk.counter(Counters.Conflict), 0L)
    assertEquals(rk.counter(Counters.Rejected), 0L)
    assertEquals(rk.counter(Counters.OutputGroup, Counters.AuthorMentions), 21L) // DS1: 19 + 2
    assertEquals(rk.counter(Counters.OutputGroup, Counters.Institutions), 1L)
    assertEquals(rk.counter(Counters.OutputGroup, Counters.Topics), 1L)
    // the institution is embedded in 9 authorships of 7 works (R12-NIT-1): 1 written, the identical
    // rest merged
    assert(rk.counter(Counters.Duplicate) > 0)
    assertEquals(
      rk.counter(Counters.Input),
      rk.counter(Counters.Accepted) + rk.counter(Counters.Duplicate)
    )
    // unsupported identifiers, sorted by `<sourceRecordId> <fieldPath>`
    val oaU = recs[UnsupportedIdentifier](RecordTypes.UnsupportedIdentifiers, "openalex")
    val crU = recs[UnsupportedIdentifier](RecordTypes.UnsupportedIdentifiers, "crossref")
    assertEquals(
      oaU.map(u => s"${u.sourceRecordId} ${u.fieldPath}").sorted,
      Vector(
        "W99990000000001 ids.mag",
        "W99990000000001 ids.pmid",
        "W99990000000005 ids.scholarchain_unknown_namespace",
        "W99990000000005 ids.semantic_scholar_style",
        "W99990000000007 ids.pmcid",
        "W99990000000907 authorships[0].author.orcid" // DS1: the invalid ORCID, reported
      )
    )
    assertEquals(
      crU.map(u => s"${u.sourceRecordId} ${u.fieldPath}").sorted,
      Vector(
        "10.5555/scholarchain-synthetic-p4-0021 alternative-id[0]",
        "10.5555/scholarchain-synthetic-p4-0021 alternative-id[1]",
        "10.5555/scholarchain-synthetic-p4-0021 relation.is-supplemented-by[0].id",
        "10.5555/scholarchain-synthetic-p4-0918 author[0].ORCID" // DS1: the invalid ORCID, reported
      )
    )
    assertEquals(
      (oaU ++ crU)
        .filter(_.reason == UnsupportedIdentifierReason.InvalidForNamespace)
        .map(u => (u.sourceRecordId, u.coreNamespace)),
      Vector(
        "W99990000000907" -> Some("orcid"),
        "10.5555/scholarchain-synthetic-p4-0918" -> Some("orcid")
      )
    )
    // the related arXiv ID is reported, not preserved, and never an arxivId
    val diags =
      lines(r, "reports/source-field-diagnostics").map(upickle.default.read[FieldDiagnostic](_))
    assertEquals(
      diags.map(d => (d.job, d.recordId, d.code, d.field)),
      Vector(
        (
          SourceNormalizeJob.Name,
          "10.5555/scholarchain-synthetic-p4-0021",
          "RELATED_WORK_ID_NOT_PRESERVED",
          // C3 (R4-MAJOR-1), changed by design: the field pattern, not the indexed path
          "relation.has-preprint[].id"
        )
      )
    )
    assert(crWorks.forall(_.arxivId.isEmpty))
    // every destination is complete
    r.outputs.values.foreach(d =>
      assert(Files.exists(TestSupport.localPath(d).resolve("_SUCCESS")), d)
    )
  }

  /** Every data line under a root, with run-specific strings replaced. */
  private def normalized(out: Path, r: PipelineResult): Vector[String] = {
    val label = RunIds.snapshotLabel(r.runId).toOption.get
    val root = TestSupport.rootUri(out)
    TestSupport
      .allFiles(out)
      .filterNot(f =>
        f.startsWith("_work/") || f.split('/').last.startsWith(".") || f.endsWith("_SUCCESS")
      )
      .filterNot(_.contains("run-manifests"))
      .flatMap { f =>
        val p = out.resolve(f)
        val ls = if (f.endsWith(".gz")) TestSupport.readGzLines(p) else Vector(Files.readString(p))
        ls.map(l =>
          s"${f.replace(label, "RUN")}: $l"
            .replace(r.runId, "RUNID")
            .replace(label, "RUN")
            .replace(root, "ROOT")
        )
      }
  }

  test("determinism: two runs give equal logical output; gzip input gives the same works") {
    val (a, outA) = runA
    val base = scratch("scholarchain-hadoop-job2-b")
    val outB = base.resolve("out")
    val b = run(inputs.reverse, TestSupport.runId(302L), outB, base)
    assertEquals(normalized(outB, b), normalized(outA, a))
    // gzip: the same OpenAlex records from a .jsonl.gz copy (abstract references name that file)
    val gz = base.resolve("gz/openalex-works-phase4.synthetic.jsonl.gz")
    Files.createDirectories(gz.getParent)
    val o = new java.util.zip.GZIPOutputStream(Files.newOutputStream(gz))
    try o.write(Files.readAllBytes(TestSupport.sample(oa)))
    finally o.close()
    val outC = base.resolve("out-gz")
    val c = run(
      Vector(PipelineInput(SourceType.OpenAlex, snap, gz.toUri.toString)),
      TestSupport.runId(303L),
      outC,
      base
    )
    def works(r: PipelineResult, file: String) =
      lines(r, s"works/openalex/$snap").map(_.replace(r.runId, "RUNID").replace(file, "FILE"))
    def q(p: Path) = scholarchain.hadoop.jobs.JobSupport
      .qualified(new org.apache.hadoop.fs.Path(p.toUri), TestSupport.localConf(base))
    val gzWorks = works(c, q(gz))
    // run A also read the malformed fixture, whose DS1 line 7 is a kept work (R4-MINOR-4):
    // compare only the works whose record IDs come from the valid input file
    val validIds = Files
      .readString(TestSupport.sample(oa))
      .split("\n")
      .toVector
      .filter(_.nonEmpty)
      .map(l => ujson.read(l)("id").str.stripPrefix("https://openalex.org/"))
      .toSet
    assertEquals(validIds.size, 7)
    val aValid = works(a, q(TestSupport.sample(oa)))
      .filter(l => validIds.contains(ujson.read(l)("sourceRecordId").str))
    assertEquals(aValid.size, 7)
    assertEquals(gzWorks, aValid)
    assertEquals(gzWorks.count(_.contains("FILE#abstract-ref-v1")), 3)
    assertEquals(c.job(SourceNormalizeJob.Name).counter(Counters.Input), 7L)
  }

  test("HP3 item 0 (U2-MINOR-2/3): external-only run gives teams, authorships, pairs; provenance") {
    val (r, _) = runA
    val teamsJob = scholarchain.hadoop.jobs.MentionTeamsJob.Name
    val pairsJob = scholarchain.hadoop.jobs.MentionPairsJob.Name
    assert(!r.job(teamsJob).skipped)
    assert(!r.job(pairsJob).skipped)
    val teams = lines(r, RecordTypes.MentionTeams).map(upickle.default.read[MentionTeam](_))
    val ships =
      lines(r, RecordTypes.MentionAuthorships).map(upickle.default.read[MentionAuthorship](_))
    val pairs =
      lines(r, RecordTypes.MentionPairCandidates).map(upickle.default.read[MentionPairCandidate](_))
    // both sources, every kept work one team; pairs n(n-1)/2 per team
    assertEquals(teams.map(_.source).toSet, Set(SourceType.OpenAlex, SourceType.Crossref))
    val works = r.outputs.toVector
      .filter(_._1.startsWith(s"${RecordTypes.Works}/"))
      .flatMap(kv => lines(r, kv._1))
    assertEquals(teams.size, works.size)
    assertEquals(ships.size, teams.map(_.authorCount).sum)
    assert(pairs.nonEmpty)
    assertEquals(
      pairs.size.toLong,
      teams.map(t => t.authorCount.toLong * (t.authorCount - 1) / 2).sum
    )
    assertEquals(r.job(pairsJob).counter(Counters.EmittedPairs), pairs.size.toLong)
    Vector(teamsJob, pairsJob).foreach(j =>
      assertEquals(r.job(j).counter(Counters.Rejected), 0L, j)
    )
    // non-DBLP provenance: SCHOLARCHAIN, the source work ID, the upstream (source, snapshot)
    val byWork = teams.map(t => t.sourceWorkId -> t).toMap
    teams.foreach { t =>
      assertEquals(t.provenance.sourceType, SourceType.ScholarChain)
      assertEquals(t.provenance.sourceRecordIds, Vector(t.sourceWorkId))
      assertEquals(t.provenance.upstreamSnapshots, Vector(SnapshotRef(t.source, snap)))
    }
    ships.foreach(a => assertEquals(a.provenance, byWork(a.sourceWorkId).provenance))
    pairs.foreach(p => assertEquals(p.provenance, byWork(p.sourceWorkId).provenance))
  }
}
