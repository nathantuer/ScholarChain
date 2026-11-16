package scholarchain.hadoop

import java.io.ByteArrayInputStream
import java.nio.file.Files

import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.Validators.given
import scholarchain.hadoop.common.{NonCanonicalIds, RejectReasons}
import scholarchain.hadoop.dblp.{
  DblpRecordParser,
  DblpRecordScanner,
  DblpRecordTypes,
  DblpXmlInputFormat,
  ProgressGuard,
  RecordStatus
}
import scholarchain.hadoop.orcid.{NormalizedPerson, OrcidNormalizer, OrcidReject}
import scholarchain.hadoop.source.{CrossrefNormalizer, OpenAlexNormalizer}

/**
 * Work order HP1, item 2: the ORCID normalizer `orcid-summary-v1` (unit, no Hadoop job) on the
 * SYNTHETIC ORCID samples and crafted records, and non-canonical counting in jobs 1, 2 and the
 * ORCID normalizer compared with the dataset validator (`datasets/scripts/parsers.py`) on every
 * committed sample.
 */
class OrcidNormalizerSuite extends munit.FunSuite {

  private val runId = TestSupport.runId(7001L)
  private val snap = TestSupport.SyntheticSnapshot

  /** The records of one XML sample, scanned like the input formats do (whole file, one split). */
  private def scan(
      rel: String,
      types: Vector[(String, Array[Byte])],
      root: Option[Array[Byte]]
  ): Vector[(String, RecordStatus)] = {
    val bytes = Files.readAllBytes(TestSupport.sample(rel))
    val cs = DblpXmlInputFormat.charsetOf(bytes.take(512))
    val s = new DblpRecordScanner(
      new ByteArrayInputStream(bytes),
      0L,
      Long.MaxValue,
      DblpXmlInputFormat.DefaultMaxRecordBytes,
      new ProgressGuard(DblpRecordScanner.MaxStalls),
      types,
      root
    )
    Iterator
      .continually(s.next())
      .takeWhile(_.isDefined)
      .flatten
      .map(r => (new String(r.bytes, cs), r.status))
      .toVector
  }

  private def orcid(rel: String): Vector[Either[OrcidReject, NormalizedPerson]] =
    scan(rel, OrcidNormalizer.RecordTypes, None).map((t, st) =>
      OrcidNormalizer.normalize(t, st, snap, runId)
    )

  private def ok(e: Either[OrcidReject, NormalizedPerson]): NormalizedPerson =
    e.fold(r => fail(r.toString), identity)

  private val P4 = "orcid/phase4"
  private val Path42 = s"$P4/synthetic/042/0000-0000-0001-1042-summary.synthetic.xml"
  private val Noncanonical = s"$P4/noncanonical/orcid-records-phase4.synthetic.noncanonical.xml"
  private def ext(k: Int, x: Int) =
    s"activities-summary.works.group[$k].external-ids.external-id[$x].external-id-value"

  test("ORCID malformed fixture (Phase 4): each of the six cases is rejected once, one reason") {
    val rs = orcid(s"$P4/malformed/orcid-records-phase4.synthetic.malformed.xml")
    assertEquals(
      rs.map(_.left.toOption.map(_.reasonCode)),
      Vector(
        Some(RejectReasons.MalformedKey), // bad check character
        Some(RejectReasons.MalformedKey), // lower-case x, still wrong after upper-casing
        Some(RejectReasons.MissingKey), // no common:path
        Some(RejectReasons.RecordPathMismatch), // path disagrees with the iD
        Some(RejectReasons.MalformedDoi), // doi:11.5555/... fails the DOI pattern
        Some(RejectReasons.XmlParseError) // broken XML
      )
    )
    assertEquals(
      rs.map(_.left.toOption.flatMap(_.recordId)),
      Vector(
        Some("0000-0000-0001-1010"),
        Some("0000-0000-0001-193x"),
        Some("0000-0000-0001-1915"),
        Some("0000-0000-0001-1923"),
        Some("0000-0000-0001-1915"),
        Some("0000-0000-0001-1915")
      )
    )
  }

  test("ORCID malformed fixture (Phase 3): each of the five cases is rejected once") {
    assertEquals(
      orcid("orcid/malformed/orcid-records.synthetic.malformed.xml").map(
        _.left.toOption.map(_.reasonCode)
      ),
      Vector(
        Some(RejectReasons.MalformedKey),
        Some(RejectReasons.MissingKey),
        Some(RejectReasons.RecordPathMismatch),
        Some(RejectReasons.MalformedDoi),
        Some(RejectReasons.XmlParseError)
      )
    )
  }

  test("ORCID non-canonical fixture (R12b MINOR-A): both records accepted, normalized, counted") {
    val ns = orcid(Noncanonical).map(ok)
    assertEquals(
      ns.map(_.person.sourceRecordId),
      Vector("0000-0000-0001-119X", "0000-0000-0001-1202")
    )
    assertEquals(ns(0).noncanonical, Vector("orcid" -> "orcid-identifier.path"))
    assertEquals(ns(1).noncanonical, Vector("doi" -> ext(0, 0)))
    assertEquals(
      ns(1).person.claimedWorks.map(_.externalIds),
      Vector(Vector(ExternalId("doi", "10.5555/scholarchain-synthetic-p4-0925")))
    )
    // the counter names the job writes
    assertEquals(
      ns.flatMap(_.noncanonical).map((n, _) => NonCanonicalIds.counterName(SourceType.Orcid, n)),
      Vector("ORCID:orcid", "ORCID:doi")
    )
    // the occurrences carry the normal forms
    assertEquals(
      ns.flatMap(_.occurrences).map(o => (o.relation, o.value)).toSet,
      Set(
        IdentifierRelation.RecordId -> "0000-0000-0001-119X",
        IdentifierRelation.ClaimedWorkId -> "10.5555/scholarchain-synthetic-p4-0026",
        IdentifierRelation.ClaimedWorkId -> "10.5555/scholarchain-synthetic-p4-0925",
        IdentifierRelation.RecordId -> "0000-0000-0001-1202"
      )
    )
  }

  test("ORCID valid summaries: golden PersonRecords, unsupported external-id types, occurrences") {
    val n = ok(orcid(Path42).head)
    val p = n.person
    val prov = Provenance(
      SourceType.Orcid,
      snap,
      Vector("0000-0000-0001-1042"),
      runId,
      1,
      Vector.empty,
      None
    )
    assertEquals(
      p,
      PersonRecord(
        schemaVersion = 1,
        source = SourceType.Orcid,
        sourceRecordId = "0000-0000-0001-1042",
        givenNames = Some("Linkage"),
        familyName = Some("Synthetic-First"),
        rawName = "Linkage Synthetic-First",
        normalizedName = "linkage synthetic-first",
        employmentOrganizations = Vector("Synthetic University of Example"),
        claimedWorks = Vector(
          ClaimedWork(
            Some("Synthetic Linkage Across Four Sources"),
            Some(2024),
            Vector(
              ExternalId("doi", "10.5555/scholarchain-synthetic-p4-0003"),
              ExternalId("arxiv", "2601.99003")
            ),
            Vector("self", "self")
          )
        ),
        provenance = prov
      )
    )
    assert(scholarchain.core.validation.Validation.validate(p).isRight)
    assertEquals(
      n.unsupported.map(u => (u.fieldPath, u.rawNamespace, u.rawValue, u.reason)),
      Vector(
        (
          ext(0, 2),
          "other-id",
          "CorpusId:999999999003",
          UnsupportedIdentifierReason.UnsupportedNamespace
        ),
        (ext(0, 3), "pmc", "PMC9999003", UnsupportedIdentifierReason.UnsupportedNamespace),
        (
          ext(0, 4),
          "scholarchain-unknown-type",
          "synthetic-unknown-0003",
          UnsupportedIdentifierReason.UnsupportedNamespace
        )
      )
    )
    assertEquals(
      n.occurrences.map(o => (o.namespace, o.value, o.relation, o.fieldPath, o.sourceWorkId)),
      Vector(
        ("arxiv", "2601.99003", IdentifierRelation.ClaimedWorkId, ext(0, 1), None),
        (
          "doi",
          "10.5555/scholarchain-synthetic-p4-0003",
          IdentifierRelation.ClaimedWorkId,
          ext(0, 0),
          None
        ),
        ("orcid", "0000-0000-0001-1042", IdentifierRelation.RecordId, "orcid-identifier.path", None)
      )
    )
    assertEquals(n.noncanonical, Vector.empty)
    // the other summaries: names (an NFD-free umlaut kept as given), employers, claimed works
    val others = Vector("018", "026", "034").map(d =>
      ok(
        orcid(
          s"$P4/synthetic/$d/" +
            Files
              .list(TestSupport.sample(s"$P4/synthetic/$d"))
              .toArray
              .map(_.toString.split('/').last)
              .head
        ).head
      ).person
    )
    assertEquals(
      others.map(p =>
        (p.sourceRecordId, p.rawName, p.claimedWorks.size, p.employmentOrganizations)
      ),
      Vector(
        (
          "0000-0000-0001-1018",
          "Synthetic Conflict-One",
          2,
          Vector("Synthetic University of Example")
        ),
        (
          "0000-0000-0001-1026",
          "Synthetic Homonym",
          2,
          Vector("Synthetic Institute of Placeholders")
        ),
        (
          // an education (not an employment) and no works: no employer, no claimed work
          "0000-0000-0001-1034",
          others(2).rawName,
          0,
          Vector.empty[String]
        )
      )
    )
    assert(others(2).rawName.endsWith(" Synthetic-Umlaut"), others(2).rawName)
    // personal data: no keyword text reaches any record
    assert(!Json.canonicalLine(others(0)).contains("keyword"), Json.canonicalLine(others(0)))
  }

  private def crafted(body: String, id: String = "0000-0000-0001-1042"): String =
    s"""<record:record path="/$id"><common:orcid-identifier><common:path>$id</common:path></common:orcid-identifier>$body</record:record>"""

  private val name =
    "<person:person><person:name><personal-details:given-names>Crafted</personal-details:given-names>" +
      "<personal-details:family-name>Synthetic</personal-details:family-name></person:name></person:person>"

  private def works(exts: String*): String =
    "<activities:activities-summary><activities:works><activities:group><common:external-ids>" +
      exts.mkString +
      "</common:external-ids><work:work-summary><work:title><common:title>T</common:title></work:title>" +
      "</work:work-summary></activities:group></activities:works></activities:activities-summary>"

  private def extId(t: String, v: String, rel: Option[String]): String =
    s"<common:external-id><common:external-id-type>$t</common:external-id-type>" +
      s"<common:external-id-value>$v</common:external-id-value>" +
      rel.fold("")(r => s"<common:external-id-relationship>$r</common:external-id-relationship>") +
      "</common:external-id>"

  test(
    "ORCID crafted: relationships, non-work namespaces, missing relationship, org IDs, no name"
  ) {
    val rec = crafted(
      name +
        "<activities:activities-summary><activities:employments><activities:affiliation-group>" +
        "<employment:employment-summary><common:organization><common:name>Synthetic Org</common:name>" +
        "<common:disambiguated-organization><common:disambiguated-organization-identifier>https://ror.org/000000000" +
        "</common:disambiguated-organization-identifier><common:disambiguation-source>ROR</common:disambiguation-source>" +
        "</common:disambiguated-organization></common:organization></employment:employment-summary>" +
        "</activities:affiliation-group></activities:employments></activities:activities-summary>"
    )
    val n = ok(OrcidNormalizer.normalize(rec, RecordStatus.Complete, snap, runId))
    assertEquals(n.person.employmentOrganizations, Vector("Synthetic Org"))
    assertEquals(
      n.unsupported.map(u => (u.rawNamespace, u.rawValue, u.reason)),
      Vector(("ROR", "https://ror.org/000000000", UnsupportedIdentifierReason.UnsupportedNamespace))
    )
    assert(
      n.unsupported.head.fieldPath
        .startsWith("activities-summary.employments.employment-summary[0]")
    )
    // a work with: a part-of DOI (RELATED_WORK_ID), a claimed ORCID iD and an OpenAlex author ID
    // (kept on the person record, never occurrences; CD2), a DOI without relationship (no occurrence),
    // an invalid arXiv ID (INVALID_FOR_NAMESPACE)
    val w = ok(
      OrcidNormalizer.normalize(
        crafted(
          name + works(
            extId("doi", "10.5555/scholarchain-synthetic-hp1-0001", Some("part-of")),
            extId("orcid", "0000-0000-0001-0015", Some("self")),
            extId("openalex", "A9999000000001", Some("self")),
            extId("doi", "10.5555/scholarchain-synthetic-hp1-0002", None),
            extId("arxiv", "not-an-arxiv-id", Some("self"))
          )
        ),
        RecordStatus.Complete,
        snap,
        runId
      )
    )
    assertEquals(
      w.person.claimedWorks.head.externalIds.map(_.namespace),
      Vector("doi", "orcid", "openalex", "doi")
    )
    assertEquals(
      w.person.claimedWorks.head.relationships,
      Vector("part-of", "self", "self", OrcidNormalizer.Unspecified)
    )
    assertEquals(
      w.occurrences.map(o => (o.relation, o.value)),
      Vector(
        IdentifierRelation.RelatedWorkId -> "10.5555/scholarchain-synthetic-hp1-0001",
        IdentifierRelation.RecordId -> "0000-0000-0001-1042"
      )
    )
    assertEquals(w.withoutRelationship, 1)
    assertEquals(
      w.unsupported.map(u => (u.fieldPath, u.reason, u.coreNamespace)),
      Vector((ext(0, 4), UnsupportedIdentifierReason.InvalidForNamespace, Some("arxiv")))
    )
    // no public name: NAME_NOT_PUBLIC
    assertEquals(
      OrcidNormalizer
        .normalize(crafted(""), RecordStatus.Complete, snap, runId)
        .left
        .map(_.reasonCode),
      Left(RejectReasons.NameNotPublic)
    )
    // unclosed and oversize records keep their own codes
    assertEquals(
      OrcidNormalizer.normalize(rec, RecordStatus.Unclosed, snap, runId).left.map(_.reasonCode),
      Left(RejectReasons.UnclosedRecord)
    )
    // every written record validates
    (w.unsupported ++ n.unsupported).foreach(u =>
      assert(scholarchain.core.validation.Validation.validate(u).isRight, u.toString)
    )
    w.occurrences.foreach(o => assert(scholarchain.core.validation.Validation.validate(o).isRight))
  }

  test(
    "R17-T4-2: a blank, whitespace-only or missing external-id value is skipped; non-canonical " +
      "values are flagged in every core namespace, not only doi"
  ) {
    def norm(body: String): NormalizedPerson =
      ok(OrcidNormalizer.normalize(crafted(name + body), RecordStatus.Complete, snap, runId))
    val missing = "<common:external-id><common:external-id-type>doi</common:external-id-type>" +
      "<common:external-id-relationship>self</common:external-id-relationship></common:external-id>"
    // blank, whitespace-only (a tab and spaces) and missing values under a doi and an arxiv type
    val skipped = norm(
      works(
        extId("doi", "", Some("self")),
        extId("doi", " \t ", Some("self")),
        missing,
        extId("arxiv", "   ", Some("part-of"))
      )
    )
    assertEquals(skipped.person.claimedWorks.map(_.externalIds), Vector(Vector.empty[ExternalId]))
    assertEquals(skipped.person.claimedWorks.map(_.relationships), Vector(Vector.empty[String]))
    assertEquals(skipped.unsupported, Vector.empty)
    assertEquals(skipped.noncanonical, Vector.empty)
    assertEquals(skipped.withoutRelationship, 0)
    assertEquals(
      skipped.occurrences.map(_.relation),
      Vector(IdentifierRelation.RecordId),
      "only the record's own iD"
    )
    // non-canonical in a non-doi namespace: an arXiv: prefix, an OpenAlex URL, a lower-case x
    val nc = norm(
      works(
        extId("arxiv", "arXiv:2601.99931", Some("self")),
        extId("openalex", "https://openalex.org/W99990000000031", Some("self")),
        extId("orcid", "0000-0000-0001-004x", Some("self")),
        extId("arxiv", "2601.99932", Some("self"))
      )
    )
    assertEquals(
      nc.person.claimedWorks.head.externalIds.map(e => e.namespace -> e.id),
      Vector(
        "arxiv" -> "2601.99931",
        "openalex" -> "W99990000000031",
        "orcid" -> "0000-0000-0001-004X",
        "arxiv" -> "2601.99932"
      )
    )
    assertEquals(
      nc.noncanonical,
      Vector("arxiv" -> ext(0, 0), "openalex" -> ext(0, 1), "orcid" -> ext(0, 2)),
      "the canonical arXiv ID (index 3) is not flagged"
    )
    assertEquals(
      nc.noncanonical.map((n, _) => NonCanonicalIds.counterName(SourceType.Orcid, n)),
      Vector("ORCID:arxiv", "ORCID:openalex", "ORCID:orcid")
    )
  }

  test("ORCID reader: every split size of the non-canonical fixture yields each record once") {
    val bytes = Files.readAllBytes(TestSupport.sample(Noncanonical))
    val whole = scan(Noncanonical, OrcidNormalizer.RecordTypes, None).map(_._1)
    assertEquals(whole.size, 2)
    (1 to bytes.length by 97).foreach { size =>
      val got = (0 until bytes.length by size).flatMap { start =>
        val end = math.min(bytes.length.toLong, start.toLong + size)
        val in = new ByteArrayInputStream(bytes, start, bytes.length - start)
        val s = new DblpRecordScanner(
          in,
          start.toLong,
          end,
          DblpXmlInputFormat.DefaultMaxRecordBytes,
          new ProgressGuard(DblpRecordScanner.MaxStalls),
          OrcidNormalizer.RecordTypes,
          None
        )
        Iterator
          .continually(s.next())
          .takeWhile(_.isDefined)
          .flatten
          .map(r => new String(r.bytes, "UTF-8"))
      }
      assertEquals(got.toVector, whole, s"split size $size")
    }
  }

  // --------------------------------------------- non-canonical counting vs the dataset validator

  /**
   * Every committed sample of the four sources, normalized by Hadoop: (source, record ID,
   * namespace) of each non-canonical value. The expected set is what `datasets/scripts/parsers.py`
   * reports in the `noncanonical` field of the same files (observed on 2026-11-13 by running the
   * parsers over `datasets/samples`): DBLP `DupDoiB24` (doi), Crossref `p4-0022` (doi), OpenAlex
   * `W…0004` (doi), ORCID `…119X` (orcid) and `…1202` (doi).
   */
  test(
    "non-canonical: Hadoop flags exactly the values the dataset validator flags on every sample"
  ) {
    val root = TestSupport.repoRoot.resolve("datasets/samples")
    def files(src: String, ext: String): Vector[String] = {
      val s = Files.walk(root.resolve(src))
      try
        s.toArray.toVector
          .map(_.asInstanceOf[java.nio.file.Path])
          .filter(p => Files.isRegularFile(p) && p.toString.endsWith(ext))
          .map(p => root.relativize(p).toString)
          .sorted
      finally s.close()
    }
    val parser = new DblpRecordParser
    val dblp = files("dblp", ".xml").flatMap { f =>
      scan(f, DblpRecordTypes.Ascii, Some("dblp".getBytes("US-ASCII"))).flatMap { (t, st) =>
        val rt = t.drop(1).takeWhile(c => c.isLetter)
        parser
          .parse(t, rt, st)
          .flatMap(parser.toWorkRecord(_, snap, runId))
          .toOption
          .toVector
          .flatMap { x =>
            x.noncanonical.map((ns, _) => ("DBLP", x.work.sourceRecordId, ns))
          }
      }
    }
    def lines(f: String) =
      Files.readString(root.resolve(f)).split("\n").toVector.filter(_.strip().nonEmpty)
    val oa = files("openalex", ".jsonl").flatMap(f =>
      lines(f).flatMap(l =>
        OpenAlexNormalizer
          .normalize(l, f, snap, runId)
          .toOption
          .toVector
          .flatMap(n => n.noncanonical.map((ns, _) => ("OPENALEX", n.work.sourceRecordId, ns)))
      )
    )
    val cr = files("crossref", ".jsonl").flatMap(f =>
      lines(f).flatMap(l =>
        CrossrefNormalizer
          .normalize(l, f, snap, runId)
          .toOption
          .toVector
          .flatMap(n => n.noncanonical.map((ns, _) => ("CROSSREF", n.work.sourceRecordId, ns)))
      )
    )
    val or = files("orcid", ".xml").flatMap(f =>
      orcid(f)
        .flatMap(_.toOption.toVector)
        .flatMap(n => n.noncanonical.map((ns, _) => ("ORCID", n.person.sourceRecordId, ns)))
    )
    assertEquals(
      (dblp ++ oa ++ cr ++ or).toSet,
      Set(
        ("DBLP", "conf/synthp4/DupDoiB24", "doi"),
        ("CROSSREF", "10.5555/scholarchain-synthetic-p4-0022", "doi"),
        ("OPENALEX", "W99990000000004", "doi"),
        ("ORCID", "0000-0000-0001-119X", "orcid"),
        ("ORCID", "0000-0000-0001-1202", "doi")
      )
    )
    // one value each (the validator flags one record per line above)
    assertEquals((dblp ++ oa ++ cr ++ or).size, 5)
  }
}
