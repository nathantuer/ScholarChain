package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.Files

import scholarchain.core.ids.StableIds
import scholarchain.core.model.{SourceType, UnsupportedIdentifierReason}
import scholarchain.core.validation.{Validation, Validators}
import scholarchain.hadoop.common.RejectReasons
import scholarchain.hadoop.dblp.*

/** DBLP entity decoding, field extraction, rejects and the WorkRecord mapping. */
class DblpRecordParserSuite extends munit.FunSuite {

  private val runId = TestSupport.runId(1L)
  private val parser = new DblpRecordParser

  private def records(rel: String): Vector[ScannedRecord] = {
    val in = Files.newInputStream(TestSupport.sample(rel))
    try {
      val s = new DblpRecordScanner(in, 0L, Long.MaxValue, 1 << 20)
      Iterator.continually(s.next()).takeWhile(_.isDefined).map(_.get).toVector
    } finally in.close()
  }

  private def text(r: ScannedRecord) = new String(r.bytes, StandardCharsets.ISO_8859_1)

  private def parsed(r: ScannedRecord) = parser.parse(text(r), r.recordType, r.status)

  private lazy val fixture = records(TestSupport.Records)

  private def byKey(k: String): ScannedRecord =
    fixture.find(r => parser.keyGuess(text(r)).contains(k)).get

  private def work(k: String) =
    extraction(k).work

  private def extraction(k: String) =
    parsed(byKey(k)).flatMap(parser.toWorkRecord(_, "synthetic-phase4", runId)).toOption.get

  test("entity table: 252 HTML 4.01 names as in parsers.py; built-ins kept; undefined reported") {
    assertEquals(DblpEntities.Table.size, 252)
    assertEquals(DblpEntities.Table("uuml"), 252)
    assertEquals(DblpEntities.Table("szlig"), 223)
    assertEquals(DblpEntities.Table("Ccedil"), 199)
    assertEquals(DblpEntities.Table("eacute"), 233)
    val (out, undefined) =
      DblpEntities.resolve("J&uuml;rgen &amp; &lt;x&gt; &bogus; &uuml; &other;")
    assertEquals(out, "J&#252;rgen &amp; &lt;x&gt; &bogus; &#252; &other;")
    assertEquals(undefined, Vector("bogus", "other"))
  }

  test("extracts key, type, ordered authors, ORCID, title, year, venue, ee and url") {
    val p = parsed(byKey("books/synthp4/coll/Team04")).toOption.get
    assertEquals(p.recordType, "incollection")
    assertEquals(p.authors.map(_.name), (1 to 4).map(i => f"Quad Member-A$i%02d").toVector)
    assertEquals(p.booktitle, Some("Synthetic Handbook"))
    assertEquals(p.year, Some("2023"))
    assertEquals(p.ee.size, 5)
    val team02 = parsed(byKey("conf/synthp4/Team02")).toOption.get
    assertEquals(
      team02.authors.head,
      DblpAuthor("Synthetic Conflict-One", Some("0000-0000-0001-1018"))
    )
    val www = records(TestSupport.Records).find(_.recordType == "www").get
    assertEquals(parsed(www).left.map(_.reasonCode), Left(RejectReasons.UnsupportedRecordType))
    val proc = parsed(byKey("conf/synthp4/2024")).toOption.get
    assertEquals(proc.authors, Vector.empty)
    assertEquals(proc.editors, Vector("Editor Synthetic-One", "Editor Synthetic-Two"))
  }

  test("work ID precedence: first DOI ee, then arXiv, then the DBLP key; mentions recomputable") {
    val w = work("books/synthp4/coll/Team04")
    assertEquals(w.workId, "w1:doi:10.5555/scholarchain-synthetic-p4-0004")
    assertEquals(w.doi, Some("10.5555/scholarchain-synthetic-p4-0004"))
    assertEquals(w.arxivId, Some("2601.99004"))
    assertEquals(w.venueId, None)
    assertEquals(work("journals/synthp4/Team01").workId, "w1:dblp:journals/synthp4/Team01")
    assertEquals(work("conf/synthp4/DupDoiB24").doi, Some("10.5555/scholarchain-synthetic-p4-0019"))
    w.authors.zipWithIndex.foreach { (a, i) =>
      assertEquals(a.position, i + 1)
      assertEquals(
        Right(a.mentionId),
        StableIds.authorMention(SourceType.Dblp, w.sourceRecordId, i + 1)
      )
    }
    import Validators.given
    assertEquals(Validation.errors(w), Vector.empty)
    assertEquals(w.provenance.sourceRecordIds, Vector("books/synthp4/coll/Team04"))
    assertEquals(w.provenance.snapshot, "synthetic-phase4")
    assertEquals(w.provenance.runId, runId)
  }

  test("titles: markup removed once, entities decoded once, escaped tags kept as words") {
    val m = work("journals/synthp4/Markup24")
    assertEquals(m.normalizedTitle, "on h2o synthetic x2 graphs")
    assertEquals(m.title, "On H2O, Synthetic x2 & Graphs.")
    val stress = records(TestSupport.SplitStress)
      .find(r => text(r).contains("Split Stress 10:"))
      .get
    val w = parsed(stress).flatMap(parser.toWorkRecord(_, "s", runId)).toOption.get.work
    assert(
      w.normalizedTitle.endsWith("article inproceedings key x and the words article www and data"),
      w.normalizedTitle
    )
  }

  test("names: entity, Latin-1 byte and NFD forms normalize to one name; suffixes kept") {
    val names = Vector("books/synthp4/Book24", "phd/synthp4/Thesis24", "ms/synthp4/Masters24")
      .map(k => work(k).authors.head)
    assertEquals(names.map(_.normalizedName).distinct, Vector("jürgen synthetic-umlaut"))
    assertEquals(names.head.orcid, Some("0000-0000-0001-1034"))
    val h = work("journals/synthp4/Homonym24").authors.map(_.normalizedName)
    assertEquals(
      h,
      Vector("synthetic homonym 0001", "synthetic homonym 0002", "straße synthetic-eszett")
    )
    assertEquals(
      work("data/synthp4/Dataset24").authors.map(_.rawName),
      Vector("Renée Synthetic-Çedilla", "Paweł Synthetic-Stroke")
    )
  }

  test("every case of the Phase 4 malformed fixture is rejected, except the invalid ORCID (kept)") {
    val rs = records(TestSupport.Malformed4)
    val codes =
      rs.map(r =>
        parsed(r)
          .flatMap(parser.toWorkRecord(_, "s", runId))
          .left
          .map(_.reasonCode)
          .map(_.work.sourceRecordId)
      )
    assertEquals(
      codes,
      Vector(
        Left(RejectReasons.MissingKey),
        Left(RejectReasons.UndefinedEntity),
        Left(RejectReasons.MalformedYear),
        Right("journals/synthp4bad/Orcid"),
        Left(RejectReasons.EmptyAuthor),
        Left(RejectReasons.XmlParseError),
        Left(RejectReasons.XmlParseError),
        Left(RejectReasons.MalformedKey),
        Left(RejectReasons.UnsupportedRecordType),
        Left(RejectReasons.MissingTitle),
        Left(RejectReasons.UnclosedRecord)
      )
    )
  }

  import Validators.given

  private def one(xml: String) =
    parser.parse(xml, "article", RecordStatus.Complete).flatMap(parser.toWorkRecord(_, "s", runId))

  test(
    "MINOR-4: an invalid ORCID keeps the work, nulls the mention ORCID, reports it as unsupported"
  ) {
    val x = one(
      """<article mdate="2026-11-01" key="a/b/Orc"><author orcid="0000-0002-1825-0097">Good One</author>""" +
        """<author orcid="0000-0000-0001-1010">Bad Two</author><title>T</title></article>"""
    ).toOption.get
    assertEquals(x.work.authors.map(_.orcid), Vector(Some("0000-0002-1825-0097"), None))
    assertEquals(x.unsupported.size, 1)
    val u = x.unsupported.head
    assertEquals(u.source, SourceType.Dblp)
    assertEquals(u.sourceRecordId, "a/b/Orc")
    assertEquals(u.fieldPath, "author[1].orcid")
    assertEquals(u.rawNamespace, "orcid")
    assertEquals(u.rawValue, "0000-0000-0001-1010")
    assertEquals(u.reason, UnsupportedIdentifierReason.InvalidForNamespace)
    assertEquals(u.coreNamespace, Some("orcid"))
    assertEquals(u.provenance, x.work.provenance)
    assertEquals(Validation.errors(u), Vector.empty)
    assertEquals(x.issues, Vector.empty)
  }

  test("MINOR-4: a blank ORCID attribute is left out and reported as BLANK_ORCID") {
    val x = one(
      """<article key="a/b/Blank"><author orcid=" ">A</author><title>T</title></article>"""
    ).toOption.get
    assertEquals(x.work.authors.head.orcid, None)
    assertEquals(x.unsupported, Vector.empty)
    assertEquals(x.issues.map(i => (i.code, i.field)), Vector(("BLANK_ORCID", "author[0].orcid")))
  }

  test(
    "MINOR-4: a malformed or impossible mdate keeps the work, unsets sourceModified, reports it"
  ) {
    Vector("2024-1-1", "2026-02-30", "yesterday").foreach { d =>
      val x = one(s"""<article mdate="$d" key="a/b/Md"><title>T</title></article>""").toOption.get
      assertEquals(x.attributes.sourceModified, None, d)
      assertEquals(
        x.issues.map(i => (i.code, i.field, i.rawValue)),
        Vector(("MALFORMED_MDATE", "mdate", d))
      )
    }
    val ok = one("""<article mdate="2024-02-29" key="a/b/Md"><title>T</title></article>""")
    assertEquals(ok.map(_.attributes.sourceModified), Right(Some("2024-02-29")))
    assertEquals(ok.map(_.issues), Right(Vector.empty))
    assert(parser.isCalendarDate("2024-02-29") && !parser.isCalendarDate("2023-02-29"))
  }

  test("MAJOR-2: source work attributes of a fixture record (P4-l field rules)") {
    val x = extraction("books/synthp4/coll/Team04")
    val a = x.attributes
    assertEquals(Validation.errors(a), Vector.empty)
    assertEquals(Right(a.sourceWorkId), StableIds.sourceWork(SourceType.Dblp, a.sourceRecordId))
    assertEquals(a.sourceRecordId, "books/synthp4/coll/Team04")
    assertEquals(a.workId, x.work.workId)
    assertEquals(a.recordType, "incollection")
    assertEquals(
      a.links,
      Vector(
        "https://doi.org/10.5555/scholarchain-synthetic-p4-0004",
        "https://dx.doi.org/10.5555/scholarchain-synthetic-p4-0005",
        "https://example.org/synthetic/team04",
        "https://arxiv.org/abs/2601.99004",
        "https://hdl.handle.net/99999/synthetic-team04"
      )
    )
    assertEquals(a.venueText, Some("Synthetic Handbook"))
    assertEquals(a.sourceModified, Some("2026-11-01"))
    assertEquals(a.provenance, x.work.provenance)
  }

  test("MAJOR-2: journal before booktitle, duplicate links kept, refused values reported") {
    val x = one(
      """<article key="a/b/Attr" publtype="informal" mdate="2025-01-31"><title>T</title>""" +
        """<journal>J. Synth.</journal><booktitle>Ignored</booktitle>""" +
        """<ee>https://e.org/1</ee><ee>https://e.org/1</ee><ee>https://e.org/a b</ee>""" +
        """<url>db/a/b.html#Attr</url><url>db/second.html</url>""" +
        """<crossref> conf/x/2025 </crossref></article>"""
    ).toOption.get
    val a = x.attributes
    assertEquals(Validation.errors(a), Vector.empty)
    assertEquals(a.recordType, "article")
    assertEquals(a.venueText, Some("J. Synth."))
    assertEquals(a.links, Vector("https://e.org/1", "https://e.org/1"))
    assertEquals(a.url, Some("db/a/b.html#Attr"))
    assertEquals(a.crossrefKey, Some("conf/x/2025"))
    assertEquals(a.publtype, Some("informal"))
    assertEquals(a.sourceModified, Some("2025-01-31"))
    assertEquals(
      x.issues.map(i => (i.code, i.field, i.rawValue)),
      Vector(
        ("INVALID_ATTRIBUTE", "ee[2]", "https://e.org/a b"),
        ("EXTRA_URL", "url[1]", "db/second.html")
      )
    )
    val noVenue = one("""<article key="a/b/NoVenue"><title>T</title></article>""").toOption.get
    assertEquals(
      (noVenue.attributes.venueText, noVenue.attributes.url, noVenue.attributes.links),
      (None, None, Vector.empty)
    )
    val book =
      one("""<article key="a/b/Bk"><title>T</title><booktitle>Proc. S</booktitle></article>""")
    assertEquals(book.map(_.attributes.venueText), Right(Some("Proc. S")))
  }

  test("every real and synthetic DBLP sample record kept gives valid attributes") {
    Vector(
      "dblp/dblp-head.real.xml",
      "dblp/dblp-head-multi-author-doi.real.xml",
      TestSupport.Records,
      TestSupport.CommonName
    ).foreach { f =>
      records(f).map(r => parsed(r).flatMap(parser.toWorkRecord(_, "s", runId))).foreach {
        case Right(x) =>
          assertEquals(Validation.errors(x.attributes), Vector.empty, f)
          assertEquals(x.attributes.workId, x.work.workId)
        case Left(_) => ()
      }
    }
  }

  test("the Phase 3 malformed fixture: five rejects; the real samples parse without a reject") {
    val bad = records("dblp/malformed/dblp.synthetic.malformed.xml")
    assertEquals(bad.size, 5)
    // four rejects; the bad-check-digit ORCID record is kept since MINOR-4, its ORCID preserved
    val results = bad.map(r => parsed(r).flatMap(parser.toWorkRecord(_, "s", runId)))
    assertEquals(results.count(_.isLeft), 4)
    val kept = results.collect { case Right(x) => x }
    assertEquals(kept.map(_.work.sourceRecordId), Vector("journals/synthetic/Orcid21"))
    assertEquals(kept.head.unsupported.map(_.rawValue), Vector("0000-0000-0001-0011"))
    Vector("dblp/dblp-head.real.xml", "dblp/dblp-head-multi-author-doi.real.xml").foreach { f =>
      val rs = records(f)
      val results =
        rs.map(r => parsed(r).flatMap(parser.toWorkRecord(_, "rolling-2026-11-05", runId)))
      assertEquals(results.collect { case Left(r) => r }, Vector.empty, f)
    }
  }

  test("a title that normalizes to nothing and a non-four-digit year are rejected") {
    def one(xml: String) =
      parser
        .parse(xml, "article", RecordStatus.Complete)
        .flatMap(parser.toWorkRecord(_, "s", runId))
    assertEquals(
      one("""<article key="a/b/C"><author>A</author><title>...</title></article>""").left
        .map(_.reasonCode),
      Left(RejectReasons.UnnormalizableTitle)
    )
    assertEquals(
      one("""<article key="a/b/C"><title>T</title><year>0999</year></article>""").left
        .map(_.reasonCode),
      Left(RejectReasons.MalformedYear)
    )
  }

  private def extract(xml: String): DblpExtraction =
    parser
      .parse(xml, "article", RecordStatus.Complete)
      .flatMap(parser.toWorkRecord(_, "s", runId))
      .fold(r => fail(s"rejected: $r"), identity)

  private def workIds(x: DblpExtraction): Vector[(String, String, String)] =
    x.occurrences
      .filter(_.relation == scholarchain.core.model.IdentifierRelation.WorkId)
      .map(o => (o.fieldPath, o.namespace, o.value))
      .sortBy(_._1)

  test("R16 S2-MINOR-2: an occurrence build failure rejects the publication (fail closed)") {
    val p = parser
      .parse(
        "<article key=\"a/b/Fc\"><author>A</author><title>T</title>" +
          "<ee>https://doi.org/10.5555/hx2-fc</ee></article>",
        "article",
        RecordStatus.Complete
      )
      .fold(r => fail(r.toString), identity)
    assertEquals(p.eeRaw, Vector("https://doi.org/10.5555/hx2-fc"))
    assert(parser.toWorkRecord(p, "s", runId).isRight)
    // without the text as read the strip rule cannot be applied: SCHEMA_FAILURE, never a silent
    // canonical value
    val r = parser.toWorkRecord(p.copy(eeRaw = Vector.empty), "s", runId)
    assertEquals(r.left.map(_.reasonCode), Left(RejectReasons.SchemaFailure))
    assert(r.left.exists(_.reason.contains("ee text as read is missing")), r.toString)
    assertEquals(r.left.map(_.recordId), Left(Some("a/b/Fc")))
  }

  test(
    "R16 S4-1: an ee carrier matches like Java regionMatches(true, ...): httpſ:// is a DOI link"
  ) {
    // U+017F (long s) upper-cases to S, so core and the dataset validator read this as a DOI URL
    assert(DblpLinks.hasPrefix("httpſ://doi.org/10.5555/x", DblpLinks.DoiPrefixes))
    assert(DblpLinks.hasPrefix("HTTPS://DOI.ORG/10.5555/x", DblpLinks.DoiPrefixes))
    assert(DblpLinks.hasPrefix("httpſ://arxiv.org/abs/2601.99004", DblpLinks.ArxivPrefixes))
    assert(!DblpLinks.hasPrefix("https://doi.org", DblpLinks.DoiPrefixes))
    assert(!DblpLinks.hasPrefix("ftp://doi.org/10.5555/x", DblpLinks.DoiPrefixes))
    val x = extract(
      "<article key=\"a/b/LongS\"><author>A</author><title>T</title>" +
        "<ee>httpſ://doi.org/10.5555/HX2-LongS</ee></article>"
    )
    assertEquals(x.work.doi, Some("10.5555/hx2-longs"))
    assertEquals(x.work.workId, "w1:doi:10.5555/hx2-longs")
    assertEquals(workIds(x), Vector(("ee[0]", "doi", "10.5555/hx2-longs")))
    // the carrier is not one lower-case DOI URL prefix: non-canonical
    assertEquals(x.noncanonical, Vector("doi" -> "ee[0]"))
  }

  test(
    "R16 S2-MINOR-3, S4-3: WORK_ID for non-first ee, the strip branch, an invalid DOI ee, " +
      "upper-case carriers, canonical negative controls, a non-canonical @orcid"
  ) {
    val x = extract(
      "<article key=\"a/b/Links\">" +
        "<author orcid=\"https://orcid.org/0000-0000-0001-1018\">A One</author>" +
        "<author orcid=\"0000-0000-0001-1026\">B Two</author>" +
        "<title>T</title>" +
        "<ee>https://doi.org/notadoi</ee>" +
        "<ee>  https://doi.org/10.5555/hx2-strip  </ee>" +
        "<ee>https://arxiv.org/abs/2601.99099</ee>" +
        "<ee>https://doi.org/10.5555/hx2-canonical</ee>" +
        "<ee>http://dx.doi.org/10.5555/hx2-dx</ee>" +
        "<ee>HTTPS://DOI.ORG/10.5555/hx2-upper</ee>" +
        "<ee>https://doi.org/10.5555/HX2-Case</ee>" +
        "</article>"
    )
    // the invalid DOI ee[0] gives no occurrence; every later valid link is a WORK_ID at its path
    assertEquals(
      workIds(x),
      Vector(
        ("ee[1]", "doi", "10.5555/hx2-strip"),
        ("ee[2]", "arxiv", "2601.99099"),
        ("ee[3]", "doi", "10.5555/hx2-canonical"),
        ("ee[4]", "doi", "10.5555/hx2-dx"),
        ("ee[5]", "doi", "10.5555/hx2-upper"),
        ("ee[6]", "doi", "10.5555/hx2-case")
      )
    )
    // the work DOI is the first valid DOI link (ee[1]), not the invalid ee[0]
    assertEquals(x.work.doi, Some("10.5555/hx2-strip"))
    // non-canonical: stripped ee[1], upper-case carrier ee[5], upper-case DOI ee[6], URL @orcid;
    // canonical controls ee[3] (https://doi.org/) and ee[4] (http://dx.doi.org/) and the plain iD
    assertEquals(
      x.noncanonical.sortBy(_._2),
      Vector(
        "orcid" -> "author[0].orcid",
        "doi" -> "ee[1]",
        "doi" -> "ee[5]",
        "doi" -> "ee[6]"
      ).sortBy(_._2)
    )
    assertEquals(
      x.occurrences
        .filter(_.relation == scholarchain.core.model.IdentifierRelation.AuthorId)
        .map(o => (o.fieldPath, o.value, o.position)),
      Vector(
        ("author[0].orcid", "0000-0000-0001-1018", Some(1)),
        ("author[1].orcid", "0000-0000-0001-1026", Some(2))
      )
    )
  }
}
