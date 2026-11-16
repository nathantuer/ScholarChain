package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.time.Instant

import scala.concurrent.duration.Duration

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.io.{LongWritable, Text}
import org.apache.hadoop.mapreduce.TaskAttemptID
import org.apache.hadoop.mapreduce.lib.input.FileSplit
import org.apache.hadoop.mapreduce.lib.map.WrappedMapper
import org.apache.hadoop.mapreduce.task.{MapContextImpl, TaskAttemptContextImpl}
import scholarchain.core.ids.RunIds
import scholarchain.core.json.Json
import scholarchain.core.layout.CuratedLayout.RecordTypes
import scholarchain.core.model.*
import scholarchain.hadoop.common.*
import scholarchain.hadoop.jobs.{
  InputFile,
  JobKeys,
  JobSupport,
  KeyPolicy,
  SourceNormalizeJob,
  SourceNormalizeMapper,
  SourceRekeyJob,
  SourceRekeyMapper
}
import scholarchain.hadoop.pipeline.{HadoopPipeline, PipelineInput, PipelineResult}
import scholarchain.hadoop.source.{NotPreservedCounters, OpenAlexNormalizer}

/**
 * Review R4 corrections to README Phase 4 job 2 (work orders C3 and C3B) at job level:
 *
 *   - R4-MAJOR-2: the `KeyPolicy` identical-copy merge, `SNAPSHOT_CONFLICT` across two snapshots
 *     (per-copy provenance; unrelated keys unchanged), the rekey `RECORD_CONFLICT`, the
 *     unlisted-input fail-fast of both mappers, and the reject codes `MISSING_RECORD_TYPE`,
 *     `MALFORMED_YEAR` and `UNNORMALIZABLE_TITLE` through the job;
 *   - R4-MAJOR-1: the `ScholarChain.IdNotPreserved` counters;
 *   - R4-MAJOR-3: no abstract text in any reject excerpt the job writes;
 *   - R4-MINOR-3: job 2 retention (`_work`, no `_temporary`) and report line counts equal to their
 *     counters.
 *
 * One small local-runner pipeline run on crafted SYNTHETIC records (no Phase 3 data).
 */
class SourceJobPolicySuite extends munit.FunSuite {

  override val munitTimeout: Duration = Duration(10, "min")

  private val startedAt = Instant.parse("2026-11-11T00:00:00Z")
  private var dirs = Vector.empty[Path]
  override def afterAll(): Unit = dirs.foreach(TestSupport.deleteTree)
  private def scratch(prefix: String): Path = {
    val d = TestSupport.tempDir(prefix); dirs :+= d; d
  }

  // ---------------------------------------------------------------- KeyPolicy (pure)

  private def env(
      snapshot: String,
      offset: Long,
      digest: String,
      ok: Boolean = true,
      signature: String = "w1:openalex:W1\u00002020\u00001",
      code: String = ""
  ): Envelope =
    Envelope(
      ok = ok,
      inputUri = s"file:///in/$snapshot.jsonl",
      locator = s"line-offset=$offset",
      sortOffset = offset,
      source = "OPENALEX",
      snapshot = snapshot,
      recordId = Some("W1"),
      digest = digest,
      line = if (ok) s"{\"d\":\"$digest\"}" else "",
      reasonCode = code,
      reason = if (code.isEmpty) "" else "bad",
      excerpt = "",
      excerptTruncated = false,
      teamSignature = if (ok) signature else ""
    )

  private def decide(es: Vector[Envelope]) =
    KeyPolicy.decide(
      es,
      "W1",
      SourceNormalizeJob.DuplicatePolicy,
      SourceNormalizeJob.SnapshotConflictPolicy
    )

  test("R4-MAJOR-2 KeyPolicy: identical valid copies in one snapshot are one retained record") {
    val es = Vector(env("s1", 0L, "aa"), env("s1", 90L, "aa"), env("s1", 180L, "aa"))
    decide(es) match {
      case Vector(("s1", KeyPolicy.Outcome.Retained(cs))) => assertEquals(cs, es)
      case other => fail(other.toString)
    }
    // copies that differ, or a valid copy beside a rejected one, are all rejected
    decide(Vector(env("s1", 0L, "aa"), env("s1", 90L, "bb"))) match {
      case Vector(("s1", KeyPolicy.Outcome.Rejected(rs))) =>
        assertEquals(rs.map(_._2), Vector.fill(2)(RejectReasons.DuplicateKeyConflict))
      case other => fail(other.toString)
    }
    decide(
      Vector(
        env("s1", 0L, "aa"),
        env("s1", 90L, "cc", ok = false, code = RejectReasons.MalformedYear)
      )
    ) match {
      case Vector(("s1", KeyPolicy.Outcome.Rejected(rs))) =>
        assertEquals(
          rs.map(_._2),
          Vector(RejectReasons.DuplicateKeyConflict, RejectReasons.MalformedYear)
        )
      case other => fail(other.toString)
    }
  }

  test("R4-MAJOR-2 KeyPolicy: SNAPSHOT_CONFLICT only when retained copies' signatures differ") {
    val same = decide(Vector(env("s1", 0L, "aa"), env("s2", 0L, "bb")))
    assertEquals(same.map(_._1), Vector("s1", "s2"))
    assert(same.forall(_._2.isInstanceOf[KeyPolicy.Outcome.Retained]), same.toString)
    val differ = decide(
      Vector(
        env("s2", 0L, "bb", signature = "w1:openalex:W1\u00002021\u00001"),
        env("s1", 0L, "aa")
      )
    )
    assertEquals(differ.map(_._1), Vector("s1", "s2"))
    differ.foreach {
      case (s, KeyPolicy.Outcome.Rejected(Vector((e, code, reason)))) =>
        assertEquals((e.snapshot, code), (s, RejectReasons.SnapshotConflict))
        assert(reason.contains(SourceNormalizeJob.SnapshotConflictPolicy), reason)
      case other => fail(other.toString)
    }
  }

  // ---------------------------------------------------------------- mapper fail-fast

  private def context(
      conf: Configuration,
      file: Path
  ): org.apache.hadoop.mapreduce.Mapper[LongWritable, Text, Text, Text]#Context = {
    val split =
      new FileSplit(new org.apache.hadoop.fs.Path(file.toUri), 0L, 10L, Array.empty[String])
    val mc = new MapContextImpl[LongWritable, Text, Text, Text](
      conf,
      new TaskAttemptID(),
      null,
      null,
      null,
      new TaskAttemptContextImpl.DummyReporter(),
      split
    )
    new WrappedMapper[LongWritable, Text, Text, Text]().getMapContext(mc)
  }

  test("R4-MAJOR-2: both job 2 mappers fail fast on a file the driver did not list") {
    val dir = scratch("scholarchain-hadoop-c3-failfast")
    val conf = new Configuration()
    conf.set("fs.defaultFS", "file:///")
    conf.set(JobKeys.RunId, TestSupport.runId(2410L))
    def q(p: Path): String = JobSupport.qualified(new org.apache.hadoop.fs.Path(p.toUri), conf)
    val listed = dir.resolve("oa/works.jsonl")
    val noSource = dir.resolve("oa/no-source.jsonl")
    val dblp = dir.resolve("dblp/works.jsonl")
    val other = dir.resolve("other/works.jsonl")
    JobKeys.setInputs(
      conf,
      Vector(listed, noSource, dblp).map(p => InputFile(q(p), TestSupport.SyntheticSnapshot))
    )
    JobKeys.setInputSources(conf, Map(q(listed) -> "OPENALEX", q(dblp) -> "DBLP"))
    new SourceNormalizeMapper().setup(context(conf, listed))
    val e1 =
      intercept[IllegalStateException](new SourceNormalizeMapper().setup(context(conf, other)))
    assert(e1.getMessage.contains("was not listed by the driver"), e1.getMessage)
    assert(e1.getMessage.contains(q(other)), e1.getMessage)
    // listed as an input but with no job 2 source: also refused
    Vector(noSource, dblp).foreach { p =>
      val e = intercept[IllegalStateException](new SourceNormalizeMapper().setup(context(conf, p)))
      assert(e.getMessage.contains("no OpenAlex or Crossref source registered"), e.getMessage)
    }
    // source-rekey: the record type comes only from the driver's list
    val rk = dir.resolve("rekey/institutions/part-r-00000.jsonl.gz")
    JobKeys.setRekeyInputs(conf, Map(q(rk) -> RecordTypes.Institutions))
    new SourceRekeyMapper().setup(context(conf, rk))
    val e2 = intercept[IllegalStateException](new SourceRekeyMapper().setup(context(conf, other)))
    assert(e2.getMessage.contains("was not listed by the driver"), e2.getMessage)
  }

  // ---------------------------------------------------------------- one crafted pipeline run

  private val (s1, s2) = ("synthetic-c3-first", "synthetic-c3-second")
  private val Secret = "SECRET ABSTRACT TEXT"

  private def work(id: Int, year: Int, extra: (String, ujson.Value)*): String = {
    val o = ujson.Obj(
      "id" -> s"https://openalex.org/W$id",
      "title" -> s"Synthetic C3 Work $id",
      "type" -> "article",
      "publication_year" -> year,
      "authorships" -> ujson.Arr(ujson.Obj("raw_author_name" -> s"Author C3-$id"))
    )
    extra.foreach((k, v) => o(k) = v)
    ujson.write(o)
  }
  private def withInstitution(id: Int, name: String): String =
    work(
      id,
      2022,
      "authorships" -> ujson.Arr(
        ujson.Obj(
          "raw_author_name" -> s"Author C3-$id",
          "institutions" -> ujson.Arr(
            ujson.Obj("id" -> "https://openalex.org/I9", "display_name" -> name)
          )
        )
      )
    )

  private val conflictS1 = work(101, 2020)
  private val conflictS2 = work(101, 2021)
  private val unrelated = work(
    102,
    2023,
    "ids" -> ujson.Obj("pmid" -> " "),
    "referenced_works" -> ujson.Arr("https://openalex.org/W1", "https://openalex.org/W2"),
    "related_works" -> ujson.Arr("https://openalex.org/W3")
  )
  private val both = work(105, 2024)
  // R5-MINOR-4: 300 valid referenced works, far more than one diagnostic rawValue can hold
  private val LongRefs = 300
  private val longReferences = work(
    112,
    2021,
    "referenced_works" -> ujson.Arr.from(
      (1 to LongRefs).map(i => s"https://openalex.org/W${100000 + i}")
    )
  )
  private val s1Lines = Vector(
    conflictS1,
    unrelated,
    unrelated, // identical copy: merged (DUPLICATE_RECORDS)
    both,
    withInstitution(103, "Synthetic Institute One"),
    withInstitution(104, "Synthetic Institute Two"), // same I9, other name: RECORD_CONFLICT
    { val o = ujson.read(work(106, 2020)).obj; o.remove("type"); ujson.write(o) },
    work(107, 2020, "publication_year" -> "2020"),
    work(108, 2020, "title" -> "!?!"),
    longReferences,
    s"""{"message":{"id":"W110","abstract":"$Secret"}}""",
    s"""[{"id":"W111","abstract_inverted_index":{"SECRET":[0]}}]""",
    s"""{"id":"W109","abstract":"$Secret"""
  )
  private val s2Lines = Vector(conflictS2, both)
  private val crLine = ujson.write(
    ujson.Obj(
      "DOI" -> "10.5555/scholarchain-synthetic-c3-job",
      "type" -> "journal-article",
      "title" -> ujson.Arr("Synthetic C3 Crossref"),
      "reference" -> ujson.Arr(ujson.Obj("DOI" -> "10.5555/cited-1")),
      "update-to" -> ujson.Arr(ujson.Obj("DOI" -> "10.5555/updated-1")),
      "funder" -> ujson.Arr(ujson.Obj("DOI" -> "10.13039/100000001")),
      "relation" -> ujson.Obj(
        "is-preprint-of" -> ujson.Arr(
          ujson.Obj("id-type" -> "doi", "id" -> "10.5555/published-1"),
          ujson.Obj("id-type" -> "arxiv", "id" -> "2601.99021")
        ),
        "has-review" -> ujson.Arr(ujson.Obj("id-type" -> "doi", "id" -> "10.5555/review-1"))
      )
    )
  )

  private def file(dir: Path, rel: String, ls: Vector[String]): Path = {
    val p = dir.resolve(rel)
    Files.createDirectories(p.getParent)
    Files.write(p, (ls.mkString("\n") + "\n").getBytes(StandardCharsets.UTF_8))
    p
  }

  private lazy val runC: (PipelineResult, Path, Map[String, Path]) = {
    val base = scratch("scholarchain-hadoop-c3-job")
    val in = base.resolve("in")
    val files = Map(
      "s1" -> file(in, "s1/openalex.jsonl", s1Lines),
      "s2" -> file(in, "s2/openalex.jsonl", s2Lines),
      "cr" -> file(in, "s1/crossref.jsonl", Vector(crLine))
    )
    val ins = Vector(
      PipelineInput(SourceType.OpenAlex, s1, files("s1").toUri.toString),
      PipelineInput(SourceType.OpenAlex, s2, files("s2").toUri.toString),
      PipelineInput(SourceType.Crossref, s1, files("cr").toUri.toString)
    )
    val out = base.resolve("out")
    val r = HadoopPipeline
      .run(
        TestSupport.localConf(base),
        TestSupport.hadoopConfig(TestSupport.rootUri(out)),
        TestSupport.runId(2411L),
        ins,
        startedAt,
        "t"
      )
      .fold(m => fail(s"pipeline failed: $m"), identity)
    (r, out, files)
  }

  private def rejectsOf(r: PipelineResult, job: String): Vector[RejectRecord] =
    TestSupport.linesOf(r.outputs(s"rejects/$job")).map(upickle.default.read[RejectRecord](_))

  private def offsetOf(p: Path, line: String): Long = {
    val s = Files.readString(p)
    val i = s.indexOf(line)
    assert(i >= 0, s"line not in $p")
    s.substring(0, i).getBytes(StandardCharsets.UTF_8).length.toLong
  }

  test("R4-MAJOR-2 job 2: duplicate merge, reject codes and counters balance") {
    val (r, _, _) = runC
    val j = r.job(SourceNormalizeJob.Name)
    assertEquals(
      (
        j.counter(Counters.Input),
        j.counter(Counters.Accepted),
        j.counter(Counters.Rejected),
        j.counter(Counters.Duplicate),
        j.counter(Counters.Conflict)
      ),
      (16L, 7L, 8L, 1L, 2L)
    )
    val rej = rejectsOf(r, SourceNormalizeJob.Name)
    assertEquals(rej.size.toLong, j.counter(Counters.Rejected))
    val reasons = rej.groupMapReduce(_.reasonCode)(_ => 1L)(_ + _)
    assertEquals(
      reasons,
      Map(
        RejectReasons.SnapshotConflict -> 2L,
        RejectReasons.MissingRecordType -> 1L,
        RejectReasons.MalformedYear -> 1L,
        RejectReasons.UnnormalizableTitle -> 1L,
        RejectReasons.MissingKey -> 1L,
        RejectReasons.NotAnObject -> 1L,
        RejectReasons.MalformedJson -> 1L
      )
    )
    reasons.foreach((c, n) => assertEquals(j.counter(Counters.ReasonGroup, c), n, c))
    assertEquals(
      rej.filter(_.recordId.isDefined).map(x => x.reasonCode -> x.recordId.get).toSet,
      Set(
        RejectReasons.SnapshotConflict -> "W101",
        RejectReasons.MissingRecordType -> "W106",
        RejectReasons.MalformedYear -> "W107",
        RejectReasons.UnnormalizableTitle -> "W108"
      )
    )
    // the identical copy of W102 is one curated work in s1
    val s1Works = TestSupport.linesOf(r.outputs(s"works/openalex/$s1")).map(ujson.read(_))
    // (two reduce tasks: lines are sorted inside each part file, not across them)
    assertEquals(
      s1Works.map(_("sourceRecordId").str).sorted,
      Vector("W102", "W103", "W104", "W105", "W112")
    )
  }

  test(
    "HP3 item 0 (U2-MINOR-2/3): external-only run: team jobs run; W105 is one team, 2 snapshots"
  ) {
    val (r, _, _) = runC
    val rt = scholarchain.core.layout.CuratedLayout.RecordTypes
    val teamsJob = scholarchain.hadoop.jobs.MentionTeamsJob.Name
    val pairsJob = scholarchain.hadoop.jobs.MentionPairsJob.Name
    // not skipped (the retention test's filterNot(skipped) would hide a revert)
    assert(!r.job(teamsJob).skipped)
    assert(!r.job(pairsJob).skipped)
    val teams =
      TestSupport.linesOf(r.outputs(rt.MentionTeams)).map(upickle.default.read[MentionTeam](_))
    val ships =
      TestSupport
        .linesOf(r.outputs(rt.MentionAuthorships))
        .map(upickle.default.read[MentionAuthorship](_))
    val pairs = TestSupport
      .linesOf(r.outputs(rt.MentionPairCandidates))
      .map(upickle.default.read[MentionPairCandidate](_))
    // one team per kept work (W102 to W105, W112 and the Crossref work); every OpenAlex work has
    // one author and the Crossref work none, so no pair
    assertEquals(
      teams.map(_.sourceRecordId).sorted,
      Vector("10.5555/scholarchain-synthetic-c3-job", "W102", "W103", "W104", "W105", "W112").sorted
    )
    // (the Crossref work has no author: a team of 0 authors, no authorship)
    assertEquals(ships.size, teams.map(_.authorCount).sum)
    assertEquals(teams.filter(_.source == SourceType.OpenAlex).map(_.authorCount).toSet, Set(1))
    assertEquals(pairs.size, 0)
    assertEquals(r.job(pairsJob).counter(Counters.EmittedPairs), 0L)
    // W105, kept identically in s1 and s2, merges into one team with both upstream snapshots
    val w105 = teams.filter(_.sourceRecordId == "W105")
    assertEquals(w105.size, 1)
    val p = w105.head.provenance
    assertEquals(p.sourceType, SourceType.ScholarChain)
    assertEquals(p.sourceRecordIds, Vector(w105.head.sourceWorkId))
    assertEquals(
      p.upstreamSnapshots,
      Vector(SnapshotRef(SourceType.OpenAlex, s1), SnapshotRef(SourceType.OpenAlex, s2))
    )
    assertEquals(ships.filter(_.sourceRecordId == "W105").map(_.provenance), Vector(p))
    // 0 rejects in both team jobs
    assertEquals(r.job(teamsJob).counter(Counters.Rejected), 0L)
    assertEquals(r.job(pairsJob).counter(Counters.Rejected), 0L)
    // the Crossref team: SCHOLARCHAIN provenance with its own upstream snapshot
    val crTeam = teams.find(_.source == SourceType.Crossref).get
    assertEquals(crTeam.provenance.upstreamSnapshots, Vector(SnapshotRef(SourceType.Crossref, s1)))
    assertEquals(crTeam.provenance.sourceRecordIds, Vector(crTeam.sourceWorkId))
  }

  test("R4-MAJOR-2 job 2: SNAPSHOT_CONFLICT rejects every copy with its own provenance") {
    val (r, _, files) = runC
    val conflicts =
      rejectsOf(r, SourceNormalizeJob.Name).filter(_.reasonCode == RejectReasons.SnapshotConflict)
    assertEquals(conflicts.map(_.snapshot).sorted, Vector(s1, s2))
    Vector(s1 -> (files("s1"), conflictS1), s2 -> (files("s2"), conflictS2)).foreach {
      case (s, (f, line)) =>
        val x = conflicts.find(_.snapshot == s).get
        assertEquals(
          (x.format, x.job, x.source, x.runId, x.recordId),
          (RejectRecord.Format, SourceNormalizeJob.Name, "OPENALEX", r.runId, Some("W101"))
        )
        assert(
          x.inputUri.endsWith(s"/${f.getParent.getFileName}/openalex.jsonl"),
          x.inputUri
        )
        assertEquals(x.locator, s"line-offset=${offsetOf(f, line)}")
        assert(x.excerpt.startsWith("{\"id\":\"https://openalex.org/W101\""), x.excerpt)
    }
    // unrelated keys are unchanged: W102 (s1 only) and W105 (identical in both snapshots) are
    // exactly the work the normalizer gives for their line
    def expected(line: String, f: Path, s: String): String =
      Json.canonicalLine(
        OpenAlexNormalizer
          .normalize(
            line,
            JobSupport.qualified(new org.apache.hadoop.fs.Path(f.toUri), new Configuration()),
            s,
            r.runId
          )
          .fold(m => fail(m.toString), identity)
          .work
      )
    val s1Works = TestSupport.linesOf(r.outputs(s"works/openalex/$s1"))
    val s2Works = TestSupport.linesOf(r.outputs(s"works/openalex/$s2"))
    assert(s1Works.contains(expected(unrelated, files("s1"), s1)))
    assert(s1Works.contains(expected(both, files("s1"), s1)))
    assertEquals(s2Works, Vector(expected(both, files("s2"), s2)))
    assert(!(s1Works ++ s2Works).exists(_.contains("W101")))
  }

  test("R4-MAJOR-2 job 2: the rekey RECORD_CONFLICT rejects every differing entity copy") {
    val (r, _, files) = runC
    val rk = r.job(SourceRekeyJob.Name)
    val rej = rejectsOf(r, SourceRekeyJob.Name)
    assertEquals(rej.size.toLong, rk.counter(Counters.Rejected), "rekey reject lines")
    assertEquals(rej.map(_.reasonCode), Vector.fill(2)(RejectReasons.RecordConflict))
    assertEquals(rk.counter(Counters.Conflict), 2L)
    assertEquals(rej.map(_.recordId).distinct, Vector(Some("in1:openalex:I9")))
    assertEquals(rej.map(_.snapshot).distinct, Vector(s1))
    assert(rej.forall(_.excerpt.contains("Synthetic Institute")), rej.toString)
    // no institution record for I9 in s1; the mentions still name it (R4-MINOR-1, for the human)
    assertEquals(
      TestSupport.linesOf(r.outputs(s"${RecordTypes.Institutions}/openalex/$s1")),
      Vector.empty
    )
    assertEquals(
      rk.counter(Counters.Input),
      rk.counter(Counters.Accepted) + rk.counter(Counters.Rejected) + rk.counter(Counters.Duplicate)
    )
    assert(files.nonEmpty)
  }

  test("R4-MAJOR-1 job 2: IdNotPreserved counters per bounded name, per retained copy") {
    val (r, _, _) = runC
    val j = r.job(SourceNormalizeJob.Name)
    val group = j.counters.getOrElse(Counters.IdNotPreservedGroup, Map.empty)
    assertEquals(
      group,
      Map(
        // W102 was read twice (an identical copy): counted per copy, as its diagnostics
        "OPENALEX:referenced_works[]" -> (4L + LongRefs),
        "OPENALEX:related_works[]" -> 2L,
        "CROSSREF:reference[].DOI" -> 1L,
        "CROSSREF:update-to[].DOI" -> 1L,
        "CROSSREF:funder[].DOI" -> 1L,
        "CROSSREF:relation.*[].id" -> 3L
      )
    )
    assert(group.keySet.subsetOf(NotPreservedCounters.all.toSet))
  }

  test("R5-MINOR-4 job 2: a long not-preserved rawValue is cut at 1000, the counter is full") {
    val (r, _, _) = runC
    val j = r.job(SourceNormalizeJob.Name)
    val d = TestSupport
      .linesOf(r.outputs("reports/source-field-diagnostics"))
      .map(upickle.default.read[FieldDiagnostic](_))
      .filter(_.recordId == "W112")
    assertEquals(
      d.map(x => (x.code, x.field)),
      Vector(("RELATED_WORK_ID_NOT_PRESERVED", "referenced_works[]"))
    )
    val x = d.head
    val full = ujson.write(
      ujson.Arr.from((1 to LongRefs).map(i => ujson.Str(s"https://openalex.org/W${100000 + i}")))
    )
    assert(full.length > FieldDiagnostic.MaxValueChars, full.length.toString)
    assertEquals(x.rawValue.length, FieldDiagnostic.MaxValueChars)
    assertEquals(x.rawValue, full.take(FieldDiagnostic.MaxValueChars))
    assert(x.rawValueTruncated)
    assert(x.message.startsWith(s"$LongRefs valid identifier(s)"), x.message)
    // the counter holds every value: 300 for W112 plus W102's two (read twice)
    assertEquals(
      j.counter(Counters.IdNotPreservedGroup, "OPENALEX:referenced_works[]"),
      LongRefs.toLong + 4L
    )
    // a short value is not cut
    val short = TestSupport
      .linesOf(r.outputs("reports/source-field-diagnostics"))
      .map(upickle.default.read[FieldDiagnostic](_))
      .filter(_.recordId == "W102")
    assert(short.nonEmpty && short.forall(!_.rawValueTruncated), short.toString)
  }

  test("R4-MAJOR-3 job 2: no abstract text in any reject excerpt") {
    val (r, _, _) = runC
    val all = rejectsOf(r, SourceNormalizeJob.Name) ++ rejectsOf(r, SourceRekeyJob.Name)
    assert(all.nonEmpty)
    all.foreach(x => assert(!x.excerpt.contains("SECRET"), x.excerpt))
    val byCode = all.map(x => x.reasonCode -> x.excerpt).toMap
    assertEquals(byCode(RejectReasons.MissingKey), """{"message":{"id":"W110"}}""")
    assertEquals(byCode(RejectReasons.NotAnObject), """[{"id":"W111"}]""")
    assertEquals(byCode(RejectReasons.MalformedJson), """{"id":"W109","""")
  }

  test("R4-NIT-6 job 2: the REAL Phase 3 OpenAlex and Crossref samples, counts and provenance") {
    val snap = "api-2026-11-05" // the samples' provenance sidecars, snapshot.label
    val oaRel = "openalex/openalex-works.real.jsonl"
    val crRel = "crossref/crossref-works.real.jsonl"
    def keys(rel: String, k: String): Vector[String] =
      Files
        .readString(TestSupport.sample(rel))
        .split("\n")
        .toVector
        .filter(_.strip().nonEmpty)
        .map(l => ujson.read(l)(k).str)
    val oaIds = keys(oaRel, "id").map(_.stripPrefix("https://openalex.org/"))
    val crDois = keys(crRel, "DOI").map(_.toLowerCase(java.util.Locale.ROOT))
    assertEquals((oaIds.size, crDois.size), (5, 5))
    val base = scratch("scholarchain-hadoop-c3-real")
    val ins = Vector(
      PipelineInput(SourceType.OpenAlex, snap, TestSupport.sample(oaRel).toUri.toString),
      PipelineInput(SourceType.Crossref, snap, TestSupport.sample(crRel).toUri.toString)
    )
    val r = HadoopPipeline
      .run(
        TestSupport.localConf(base),
        TestSupport.hadoopConfig(TestSupport.rootUri(base.resolve("out"))),
        TestSupport.runId(2412L),
        ins,
        startedAt,
        "t"
      )
      .fold(m => fail(s"pipeline failed: $m"), identity)
    val j = r.job(SourceNormalizeJob.Name)
    assertEquals(
      (
        j.counter(Counters.Input),
        j.counter(Counters.Accepted),
        j.counter(Counters.Rejected),
        j.counter(Counters.SourceGroup, "OPENALEX"),
        j.counter(Counters.SourceGroup, "CROSSREF")
      ),
      (10L, 10L, 0L, 5L, 5L)
    )
    assertEquals(rejectsOf(r, SourceNormalizeJob.Name), Vector.empty)
    assertEquals(rejectsOf(r, SourceRekeyJob.Name), Vector.empty)
    // work order C5: the backstop finds no unrouted field in the real samples; only the documented
    // exclusions are counted (OpenAlex keywords[].id 21 and, since R7-MINOR-1, the conditional
    // primary_location.landing_page_url 5; Crossref member 5, prefix 5, isbn-type[].value 10),
    // and no UNROUTED_IDENTIFIER_FIELD diagnostic is written
    val unrouted = scholarchain.hadoop.source.UnroutedIdentifiers.counterNames
      .map(n => n -> j.counter(Counters.UnroutedIdentifierGroup, n))
      .filter(_._2 != 0L)
    assertEquals(unrouted, Vector("CROSSREF:EXCLUDED" -> 20L, "OPENALEX:EXCLUDED" -> 26L))
    assertEquals(j.counter(Counters.DiagnosticGroup, "UNROUTED_IDENTIFIER_FIELD"), 0L)
    assertEquals(j.counter(Counters.IdNotPreservedGroup, "OPENALEX:volume.id"), 5L)
    assertEquals(j.counter(Counters.IdNotPreservedGroup, "CROSSREF:update-policy"), 5L)
    Vector(
      ("openalex", SourceType.OpenAlex, oaIds, oaRel),
      ("crossref", SourceType.Crossref, crDois, crRel)
    ).foreach { (k, s, ids, rel) =>
      val works = TestSupport.linesOf(r.outputs(s"works/$k/$snap")).map(ujson.read(_))
      assertEquals(works.map(_("sourceRecordId").str).sorted, ids.sorted, k)
      val sampleUri = JobSupport.qualified(
        new org.apache.hadoop.fs.Path(TestSupport.sample(rel).toUri),
        new Configuration()
      )
      works.foreach { w =>
        val p = w("provenance")
        assertEquals(p("sourceType").str, s.wire)
        assertEquals(p("snapshot").str, snap)
        assertEquals(p("runId").str, r.runId)
        assertEquals(p("sourceRecordIds").arr.map(_.str).toVector, Vector(w("sourceRecordId").str))
        // abstracts were removed from the samples (sidecar transformations): no reference
        assert(w.obj.get("abstractTextRef").forall(_ == ujson.Null), w.toString)
        assert(w("workId").str.startsWith("w1:doi:"), w("workId").str)
      }
      // every mention cites the same snapshot and run; the attributes name the sample's own record
      val mentions = TestSupport.linesOf(r.outputs(s"${RecordTypes.AuthorMentions}/$k/$snap"))
      assert(mentions.nonEmpty, k)
      mentions.map(ujson.read(_)).foreach { m =>
        assertEquals(m("provenance")("snapshot").str, snap)
        assertEquals(m("provenance")("runId").str, r.runId)
      }
      val attrs = TestSupport
        .linesOf(r.outputs(s"${RecordTypes.SourceWorkAttributes}/$k/$snap"))
        .map(ujson.read(_))
      assertEquals(attrs.map(_("sourceRecordId").str).sorted, ids.sorted, k)
      assert(sampleUri.endsWith(rel), sampleUri)
    }
    assertEquals(
      r.job(SourceNormalizeJob.Name).counter(Counters.Input),
      j.counter(Counters.Accepted) + j.counter(Counters.Rejected) + j.counter(Counters.Duplicate)
    )
  }

  test("R4-MINOR-3 job 2: retention (_work kept, no _temporary) and report lines = counters") {
    val (r, out, _) = runC
    val label = RunIds.snapshotLabel(r.runId).toOption.get
    val all = TestSupport.allFiles(out)
    assertEquals(all.filter(_.split('/').contains("_temporary")), Vector.empty)
    assertEquals(TestSupport.allDirs(out).filter(_.split('/').contains("_temporary")), Vector.empty)
    val visible = all.filterNot(_.split('/').last.startsWith("."))
    val work = s"_work/hadoop/run=$label/"
    val workFiles = visible.filter(_.startsWith(work)).map(_.stripPrefix(work))
    val rekeyPrefix = s"${SourceNormalizeJob.Name}/rekey/"
    val (rekeyFiles, rest0) = workFiles.partition(_.startsWith(rekeyPrefix))
    // README job 4 (PD1): candidate-blocking's blocks are kept too (the input of PD2)
    val blocksPrefix = s"${scholarchain.hadoop.jobs.BlockingJob.Name}/blocks/"
    val (blockFiles, rest1) = rest0.partition(_.startsWith(blocksPrefix))
    assert(blockFiles.contains(s"${blocksPrefix}_SUCCESS"))
    blockFiles
      .filterNot(_ == s"${blocksPrefix}_SUCCESS")
      .foreach(f => assert(f.stripPrefix(blocksPrefix).matches("part-r-[0-9]{5}\\.jsonl\\.gz"), f))
    // README job 5 (PD2): joined members and pair occurrences are kept working output too
    val cj = scholarchain.hadoop.jobs.CandidateJobs
    val (job5Files, rest2) = rest1.partition(f =>
      f.startsWith(s"${cj.JoinName}/members/") || f.startsWith(s"${cj.PairsName}/pairs/")
    )
    // README job 3 (HP1): job 2's occurrence lines are kept as exact-identifiers' input, with a
    // _SUCCESS per (source, snapshot) directory
    val occPrefix = s"${SourceNormalizeJob.Name}/occurrences/source="
    val (occFiles, rest) = rest2.partition(_.startsWith(occPrefix))
    // every (source, snapshot) directory has its own _SUCCESS (review R16 S5-NIT-4)
    val occDirs = occFiles.map(f => f.substring(0, f.lastIndexOf('/'))).distinct
    assert(occDirs.nonEmpty, occFiles.toString)
    occDirs.foreach(d => assert(occFiles.contains(s"$d/_SUCCESS"), d))
    occFiles.foreach(f =>
      assert(f.split('/').last.matches("part-r-[0-9]{5}\\.jsonl\\.gz|_SUCCESS"), f)
    )
    job5Files.foreach(f =>
      assert(f.split('/').last.matches("part-r-[0-9]{5}\\.jsonl\\.gz|_SUCCESS"), f)
    )
    // per job Hadoop's _SUCCESS, plus job 2's rekey working files (source-rekey's input); since
    // work order HP2 the team jobs run on OpenAlex and Crossref works too (their _SUCCESS)
    assertEquals(
      rest.toSet,
      Set(
        SourceNormalizeJob.Name,
        SourceRekeyJob.Name,
        scholarchain.hadoop.jobs.MentionTeamsJob.Name,
        scholarchain.hadoop.jobs.MentionPairsJob.Name,
        scholarchain.hadoop.jobs.ExactIdentifiersJob.Name,
        scholarchain.hadoop.jobs.BlockingJob.Name,
        cj.JoinName,
        cj.PairsName,
        cj.CandidatesName
      ).filterNot(j => r.job(j).skipped).map(j => s"$j/_SUCCESS")
    )
    assert(!r.job(cj.CandidatesName).skipped)
    assert(rekeyFiles.nonEmpty)
    rekeyFiles.foreach { f =>
      val rel = f.stripPrefix(rekeyPrefix)
      assert(
        SourceNormalizeJob.RekeyTypes.exists(rt =>
          rel.startsWith(s"$rt/source=") && rel
            .split('/')
            .last
            .matches("part-r-[0-9]{5}\\.jsonl\\.gz")
        ),
        f
      )
    }
    // the kept working lines are exactly what source-rekey read
    val kept = rekeyFiles.flatMap(f => TestSupport.readGzLines(out.resolve(work + f)))
    assertEquals(kept.size.toLong, r.job(SourceRekeyJob.Name).counter(Counters.Input))
    // every destination is complete and holds only part files
    r.outputs.values.foreach { d =>
      val names = TestSupport.allFiles(TestSupport.localPath(d)).filterNot(_.startsWith("."))
      assert(names.contains("_SUCCESS"), d)
      names
        .filterNot(_ == "_SUCCESS")
        .foreach(n => assert(n.matches("part-r-[0-9]{5}\\.jsonl\\.gz"), n))
    }
    // report and reject line counts equal their counters
    val j = r.job(SourceNormalizeJob.Name)
    val diags =
      TestSupport
        .linesOf(r.outputs("reports/source-field-diagnostics"))
        .map(upickle.default.read[FieldDiagnostic](_))
    assertEquals(diags.size.toLong, j.counter(Counters.OutputGroup, Counters.FieldDiagnostics))
    // W102: BLANK_IDENTIFIER and two not-preserved diagnostics, per copy (2 x 3); the Crossref
    // record: five not-preserved diagnostics (two relation patterns, reference, update-to, funder);
    // W112: one not-preserved diagnostic for its 300 referenced works
    assertEquals(diags.size, 12)
    diags
      .groupMapReduce(_.code)(_ => 1L)(_ + _)
      .foreach((c, n) => assertEquals(j.counter(Counters.DiagnosticGroup, c), n, c))
    Vector(SourceNormalizeJob.Name, SourceRekeyJob.Name).foreach(name =>
      assertEquals(rejectsOf(r, name).size.toLong, r.job(name).counter(Counters.Rejected), name)
    )
    assertEquals(
      visible.map(_.split('/').head).toSet,
      Set("curated", "rejects", "reports", "_work")
    )
  }
}
