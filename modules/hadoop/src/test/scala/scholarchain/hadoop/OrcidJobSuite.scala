package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

import scholarchain.core.json.Json
import scholarchain.core.layout.CuratedLayout.RecordTypes
import scholarchain.core.model.*
import scholarchain.core.validation.Validators.given
import scholarchain.hadoop.common.{Counters, RejectReasons, RejectRecord}
import scholarchain.hadoop.dblp.RecordStatus
import scholarchain.hadoop.jobs.{InputFile, JobSupport, OrcidNormalizeJob}
import scholarchain.hadoop.orcid.OrcidNormalizer
import scholarchain.hadoop.pipeline.{HadoopPipeline, JobReport}

/**
 * Review R16 (work order HX2): `orcid-normalize` with the Hadoop local runner on crafted SYNTHETIC
 * records: S1-3 (a `RECORD_PATH_MISMATCH` reject is keyed by its file location and cannot knock out
 * the valid record of the iD in its `common:path`; the job writes the masked excerpt), S1-2 (fixed
 * reasons for XML parse and name errors), S1-4 (`SCHEMA_FAILURE` and `OVERSIZE_RECORD`).
 */
class OrcidJobSuite extends munit.FunSuite {
  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(10, "min")

  private val Snap = TestSupport.SyntheticSnapshot
  private val runId = TestSupport.runId(16031L)

  private lazy val scratch: Path = {
    val d = TestSupport.tempDir("scholarchain-orcid-job")
    Runtime.getRuntime.addShutdownHook(new Thread(() => TestSupport.deleteTree(d)))
    d
  }

  private def record(pathId: String, id: String, body: String): String =
    s"""<record:record path="/$pathId"><common:orcid-identifier><common:path>$id</common:path></common:orcid-identifier>$body</record:record>"""

  private def name(givenNames: String, family: String): String =
    "<person:person><person:name>" +
      s"<personal-details:given-names>$givenNames</personal-details:given-names>" +
      s"<personal-details:family-name>$family</personal-details:family-name>" +
      "</person:name></person:person>"

  private val Id42 = "0000-0000-0001-1042"
  private val Id18 = "0000-0000-0001-1018"
  private val Id26 = "0000-0000-0001-1026"
  private val Id34 = "0000-0000-0001-1034"

  /** The valid record of iD 1042. */
  private val valid = record(Id42, Id42, name("Crafted", "Synthetic"))

  /** `record:record/@path` names 1018 while `common:path` is 1042: RECORD_PATH_MISMATCH. */
  private val mismatch = record(Id18, Id42, name("Secretgiven", "Secretfamily"))

  /** A public name that normalizes to nothing (a no-break space): SCHEMA_FAILURE. */
  private val badName = record(Id26, Id26, name("&#160;", "&#160;"))

  /** Broken XML whose parser message would quote record text. */
  private val broken = record(
    Id34,
    Id34,
    "<person:person><person:name>Secretbroken</personal-details:family-name></person:person>"
  )

  private val records = Vector(valid, mismatch, badName, broken)

  private def offsets: Vector[Long] =
    records.scanLeft(0L)((o, r) => o + r.getBytes(StandardCharsets.UTF_8).length + 1).init

  private lazy val run: (JobReport, Path, String) = {
    val dir = scratch.resolve("in")
    Files.createDirectories(dir)
    val f = dir.resolve("orcid-crafted.synthetic.xml")
    Files.writeString(f, records.mkString("", "\n", "\n"))
    val conf = TestSupport.localConf(scratch.resolve("conf"))
    val uri = JobSupport.qualified(JobSupport.path(f.toUri.toString), conf)
    val staging = scratch.resolve("out")
    val hc = TestSupport.hadoopConfig(TestSupport.rootUri(scratch.resolve("root")))
    val rep = HadoopPipeline.orcidNormalize(
      conf,
      hc,
      runId,
      Vector(InputFile(uri, Snap)),
      JobSupport.path(staging.toUri.toString)
    )
    (rep, staging, uri)
  }

  private def rejects: Vector[RejectRecord] =
    TestSupport
      .partFiles(run._2.resolve("rejects"))
      .flatMap(TestSupport.readGzLines)
      .map(upickle.default.read[RejectRecord](_))

  test("R16 S1-3b: a RECORD_PATH_MISMATCH reject never knocks out the valid record of its iD") {
    val (rep, staging, _) = run
    val persons = TestSupport
      .partFiles(staging.resolve(OrcidNormalizeJob.partBase(RecordTypes.PersonRecords, Snap)))
      .flatMap(TestSupport.readGzLines)
      .map(l => Json.parseValidated[PersonRecord](l).fold(e => fail(e.toString), identity))
    assertEquals(persons.map(_.sourceRecordId), Vector(Id42))
    assertEquals(persons.head.rawName, "Crafted Synthetic")
    assertEquals(rep.counter(Counters.Input), 4L)
    assertEquals(rep.counter(Counters.Accepted), 1L)
    assertEquals(rep.counter(Counters.Rejected), 3L)
    assertEquals(rep.counter(Counters.Duplicate), 0L)
    assertEquals(rep.counter(Counters.Conflict), 0L)
    assertEquals(rep.counter(Counters.ReasonGroup, RejectReasons.DuplicateKeyConflict), 0L)
    val m = rejects.filter(_.reasonCode == RejectReasons.RecordPathMismatch)
    assertEquals(m.size, 1)
    // the reject still names the iD it read; its shuffle key was its location
    assertEquals(m.head.recordId, Some(Id42))
    assertEquals(m.head.locator, s"byte-offset=${offsets(1)}")
    assert(!OrcidNormalizeJob.IdKeyedRejects.contains(RejectReasons.RecordPathMismatch))
    assert(OrcidNormalizeJob.IdKeyedRejects.contains(RejectReasons.MalformedDoi))
    assert(OrcidNormalizeJob.IdKeyedRejects.contains(RejectReasons.NameNotPublic))
  }

  test("R16 S1-3a, S1-2, S1-4: the job writes masked excerpts and fixed reasons; SCHEMA_FAILURE") {
    val (_, _, uri) = run
    val rs = rejects.sortBy(_.locator.stripPrefix("byte-offset=").toLong)
    assertEquals(
      rs.map(r => (r.reasonCode, r.locator)),
      Vector(
        RejectReasons.RecordPathMismatch -> s"byte-offset=${offsets(1)}",
        RejectReasons.SchemaFailure -> s"byte-offset=${offsets(2)}",
        RejectReasons.XmlParseError -> s"byte-offset=${offsets(3)}"
      )
    )
    rs.zip(Vector(mismatch, badName, broken)).foreach { (r, raw) =>
      assertEquals(r.format, RejectRecord.Format)
      assertEquals(
        (r.job, r.source, r.snapshot, r.runId, r.inputUri),
        (OrcidNormalizeJob.Name, "ORCID", Snap, runId, uri)
      )
      // exactly the masked excerpt of the raw record, never the raw text
      val (ex, cut) = OrcidNormalizer.maskedExcerpt(raw)
      assertEquals(r.excerpt, ex)
      assertEquals(r.excerptTruncated, cut)
      assert(!r.excerpt.contains("Secret"), r.excerpt)
      assert(!r.reason.contains("Secret"), r.reason)
    }
    assertEquals(rs(1).recordId, Some(Id26))
    assertEquals(
      rs(1).reason,
      "name: the public name does not normalize under name-norm (name withheld)"
    )
    assert(rs(2).reason.startsWith("XML parse error at line "), rs(2).reason)
    assert(rs(2).reason.endsWith("(parser message withheld: it can quote record text)"))
    assert(!rs(2).reason.contains("person"), rs(2).reason)
  }

  private def runOn(name: String, files: Vector[Path]): (JobReport, Path) = {
    val conf = TestSupport.localConf(scratch.resolve(s"$name-conf"))
    val ins =
      files.map(f => InputFile(JobSupport.qualified(JobSupport.path(f.toUri.toString), conf), Snap))
    val staging = scratch.resolve(s"$name-out")
    val hc = TestSupport.hadoopConfig(TestSupport.rootUri(scratch.resolve(s"$name-root")))
    (
      HadoopPipeline.orcidNormalize(conf, hc, runId, ins, JobSupport.path(staging.toUri.toString)),
      staging
    )
  }

  test("R16 S1-4, S6-NIT-6: the DS4 external-id-rule fixture through orcid-normalize") {
    val f = TestSupport.sample(
      "orcid/phase4/external-id-rule/orcid-records-phase4.synthetic.external-id-rule.xml"
    )
    val (rep, staging) = runOn("ds4", Vector(f))
    assertEquals(rep.counter(Counters.Input), 2L)
    assertEquals(rep.counter(Counters.Accepted), 2L)
    assertEquals(rep.counter(Counters.Rejected), 0L)
    val persons = TestSupport
      .partFiles(staging.resolve(OrcidNormalizeJob.partBase(RecordTypes.PersonRecords, Snap)))
      .flatMap(TestSupport.readGzLines)
      .map(l => Json.parseValidated[PersonRecord](l).fold(e => fail(e.toString), identity))
      .sortBy(_.sourceRecordId)
    assertEquals(
      persons.map(_.sourceRecordId),
      Vector("0000-0000-0001-1210", "0000-0000-0001-1229")
    )
    // the summary-level doi: value inside work:work-summary is not read (group-level rule)
    assertEquals(
      persons(0).claimedWorks.map(_.externalIds.map(e => e.namespace -> e.id)),
      Vector(Vector("arxiv" -> "2601.99927"))
    )
    // DOI and Doi types are read as doi (case-insensitive type)
    assertEquals(
      persons(1).claimedWorks.map(_.externalIds.map(e => e.namespace -> e.id)),
      Vector(
        Vector("doi" -> "10.5555/scholarchain-synthetic-p4-0928"),
        Vector("doi" -> "10.5555/scholarchain-synthetic-p4-0929")
      )
    )
    val occ = TestSupport
      .partFiles(staging.resolve(JobSupport.occurrencesBase(SourceType.Orcid, Snap)))
      .flatMap(TestSupport.readGzLines)
      .map(l =>
        Json.parseValidated[ExactIdentifierOccurrence](l).fold(e => fail(e.toString), identity)
      )
    assertEquals(
      occ
        .filter(_.relation == IdentifierRelation.ClaimedWorkId)
        .map(o => (o.sourceRecordId, o.namespace, o.value))
        .toSet,
      Set(
        ("0000-0000-0001-1210", "arxiv", "2601.99927"),
        ("0000-0000-0001-1229", "doi", "10.5555/scholarchain-synthetic-p4-0928"),
        ("0000-0000-0001-1229", "doi", "10.5555/scholarchain-synthetic-p4-0929")
      )
    )
    assertEquals(rep.counter(OrcidNormalizeJob.Group, OrcidNormalizeJob.FilesWithoutRecords), 0L)
  }

  test("R16 S1-1: a file whose records use a default namespace is counted, never silent") {
    val dir = scratch.resolve("zero")
    Files.createDirectories(dir)
    val f = dir.resolve("orcid-default-namespace.synthetic.xml")
    Files.writeString(
      f,
      s"""<record xmlns="http://www.orcid.org/ns/record" path="/$Id42"><orcid-identifier><path>$Id42</path></orcid-identifier></record>\n"""
    )
    val ok = dir.resolve("orcid-valid.synthetic.xml")
    Files.writeString(ok, valid + "\n")
    val (rep, _) = runOn("zero", Vector(f, ok))
    assertEquals(rep.counter(Counters.Input), 1L)
    assertEquals(rep.counter(Counters.Accepted), 1L)
    assertEquals(rep.counter(OrcidNormalizeJob.Group, OrcidNormalizeJob.FilesWithoutRecords), 1L)
    assertEquals(rep.counter(OrcidNormalizeJob.Group, OrcidNormalizeJob.SplitsWithoutRecords), 1L)
  }

  test("R16 S1-5, S1-7: tag-like text with an unknown prefix is masked; keyGuess is anchored") {
    val (m, all) = OrcidNormalizer.mask(
      "<record:record path=\"/x\"><x:secretname>t</x:secretname><common:path>0000</common:path>" +
        "<:odd>u</:odd><person:>v</person:></record:record>"
    )
    assert(all)
    assertEquals(
      m,
      "<record:record path=\"/x\"><[masked]>[masked]</[masked]><common:path>0000</common:path>" +
        // `<:odd>u</:odd>` is not tag-like (no name start), so it is one masked text run
        "[masked]<[masked]>[masked]</[masked]></record:record>"
    )
    // only the record's own start tag is read
    assertEquals(
      OrcidNormalizer.keyGuess(s"""<record:record xmlns:a="u" xpath="/no" path="/$Id42">"""),
      Some(Id42)
    )
    assertEquals(
      OrcidNormalizer.keyGuess(
        s"""<record:record><person:person path="/$Id42/person"></person:person></record:record>"""
      ),
      None
    )
    assertEquals(OrcidNormalizer.keyGuess(s"""<x:record path="/$Id42">"""), None)
  }

  private def works(exts: (String, String, String)*): String =
    "<activities:activities-summary><activities:works><activities:group><common:external-ids>" +
      exts.map { (t, v, rel) =>
        s"<common:external-id><common:external-id-type>$t</common:external-id-type>" +
          s"<common:external-id-value>$v</common:external-id-value>" +
          s"<common:external-id-relationship>$rel</common:external-id-relationship></common:external-id>"
      }.mkString +
      "</common:external-ids><work:work-summary><work:title><common:title>T</common:title>" +
      "</work:title></work:work-summary></activities:group></activities:works>" +
      "</activities:activities-summary>"

  test(
    "HP2 item 0 (R17 T2-MINOR-1, T2-NIT-2, 0b): an iD-keyed reject meets the valid record of its " +
      "iD; a blank group-level value is skipped; OVERSIZE and UNCLOSED through the job"
  ) {
    val dir = scratch.resolve("hp2")
    Files.createDirectories(dir)
    // iD 1018: a valid record and a MALFORMED_DOI record (iD-keyed): they meet, both are rejected
    val valid18 = record(Id18, Id18, name("Validcopy", "Synthetic"))
    val badDoi18 =
      record(Id18, Id18, name("Baddoi", "Synthetic") + works(("doi", "not-a-doi", "self")))
    // iD 1026: a blank and a whitespace-only group-level doi value are skipped, the arXiv ID kept
    val blank26 = record(
      Id26,
      Id26,
      name("Blankvalue", "Synthetic") +
        works(("doi", "", "self"), ("doi", "   ", "self"), ("arxiv", "2601.99941", "self"))
    )
    // iD 1042: larger than the byte limit set below (OVERSIZE_RECORD, keyed by its location)
    val oversize42 =
      record(Id42, Id42, name("Oversize", "Synthetic") + s"<common:pad>${"p" * 3000}</common:pad>")
    val a = dir.resolve("orcid-hp2-a.synthetic.xml")
    val recs = Vector(valid18, badDoi18, blank26, oversize42)
    Files.writeString(a, recs.mkString("", "\n", "\n"))
    // iD 1034: a record with no end tag at the end of its file (UNCLOSED_RECORD)
    val b = dir.resolve("orcid-hp2-b.synthetic.xml")
    val unclosed34 =
      s"""<record:record path="/$Id34"><common:orcid-identifier><common:path>$Id34</common:path>""" +
        "</common:orcid-identifier>" + name("Unclosed", "Synthetic")
    Files.writeString(b, unclosed34 + "\n")
    val conf = TestSupport.localConf(scratch.resolve("hp2-conf"))
    // every other record is under 1400 bytes
    assert(recs.init.forall(_.getBytes(StandardCharsets.UTF_8).length < 1400))
    conf.setInt(scholarchain.hadoop.dblp.DblpXmlInputFormat.MaxRecordBytesKey, 2000)
    val ins =
      Vector(a, b).map(f =>
        InputFile(JobSupport.qualified(JobSupport.path(f.toUri.toString), conf), Snap)
      )
    val staging = scratch.resolve("hp2-out")
    val hc = TestSupport.hadoopConfig(TestSupport.rootUri(scratch.resolve("hp2-root")))
    val rep =
      HadoopPipeline.orcidNormalize(conf, hc, runId, ins, JobSupport.path(staging.toUri.toString))
    val persons = TestSupport
      .partFiles(staging.resolve(OrcidNormalizeJob.partBase(RecordTypes.PersonRecords, Snap)))
      .flatMap(TestSupport.readGzLines)
      .map(l => Json.parseValidated[PersonRecord](l).fold(e => fail(e.toString), identity))
    // only 1026 is written; its blank values are skipped (0b: Hadoop is the reference)
    assertEquals(
      persons.map(_.sourceRecordId),
      Vector(Id26),
      s"${rep.counters} ${TestSupport.partFiles(staging.resolve("rejects")).flatMap(TestSupport.readGzLines)}"
    )
    assertEquals(
      persons.head.claimedWorks.map(_.externalIds.map(e => e.namespace -> e.id)),
      Vector(Vector("arxiv" -> "2601.99941"))
    )
    val rs = TestSupport
      .partFiles(staging.resolve("rejects"))
      .flatMap(TestSupport.readGzLines)
      .map(upickle.default.read[RejectRecord](_))
      .sortBy(r => (r.inputUri, r.locator.stripPrefix("byte-offset=").toLong))
    val offs = recs.scanLeft(0L)((o, r) => o + r.getBytes(StandardCharsets.UTF_8).length + 1).init
    assertEquals(
      rs.map(r => (r.inputUri, r.locator, r.reasonCode, r.recordId)),
      Vector(
        (ins(0).uri, s"byte-offset=${offs(0)}", RejectReasons.DuplicateKeyConflict, Some(Id18)),
        (ins(0).uri, s"byte-offset=${offs(1)}", RejectReasons.MalformedDoi, Some(Id18)),
        (ins(0).uri, s"byte-offset=${offs(3)}", RejectReasons.OversizeRecord, Some(Id42)),
        (ins(1).uri, "byte-offset=0", RejectReasons.UnclosedRecord, Some(Id34))
      )
    )
    assertEquals(rep.counter(Counters.Input), 5L)
    assertEquals(rep.counter(Counters.Accepted), 1L)
    assertEquals(rep.counter(Counters.Rejected), 4L)
    assertEquals(rep.counter(Counters.Conflict), 1L)
    assertEquals(rep.counter(Counters.ReasonGroup, RejectReasons.DuplicateKeyConflict), 1L)
    assertEquals(rep.counter(Counters.ReasonGroup, RejectReasons.OversizeRecord), 1L)
    assertEquals(rep.counter(Counters.ReasonGroup, RejectReasons.UnclosedRecord), 1L)
    // no name text in any excerpt or reason
    rs.foreach { r =>
      Vector("Validcopy", "Baddoi", "Oversize", "Unclosed").foreach { s =>
        assert(!r.excerpt.contains(s) && !r.reason.contains(s), r.toString)
      }
    }
  }

  test("R16 S1-4: ORCID OVERSIZE_RECORD and UNCLOSED_RECORD keep their codes and the raw iD") {
    val o = OrcidNormalizer.normalize(valid, RecordStatus.Oversize, Snap, runId)
    assertEquals(
      o.left.map(r => (r.reasonCode, r.recordId)),
      Left((RejectReasons.OversizeRecord, Some(Id42)))
    )
    val u = OrcidNormalizer.normalize(valid, RecordStatus.Unclosed, Snap, runId)
    assertEquals(
      u.left.map(r => (r.reasonCode, r.recordId)),
      Left((RejectReasons.UnclosedRecord, Some(Id42)))
    )
  }
}
