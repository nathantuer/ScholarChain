package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.Files

import scholarchain.core.ids.StableIds
import scholarchain.core.model.SourceType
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
    parsed(byKey(k)).flatMap(parser.toWorkRecord(_, "synthetic-phase4", runId)).toOption.get._1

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
    val w = parsed(stress).flatMap(parser.toWorkRecord(_, "s", runId)).toOption.get._1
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

  test("every case of the Phase 4 malformed fixture is rejected with its reason") {
    val rs = records(TestSupport.Malformed4)
    val codes =
      rs.map(r => parsed(r).flatMap(parser.toWorkRecord(_, "s", runId)).left.map(_.reasonCode))
    assertEquals(
      codes,
      Vector(
        RejectReasons.MissingKey,
        RejectReasons.UndefinedEntity,
        RejectReasons.MalformedYear,
        RejectReasons.InvalidOrcid,
        RejectReasons.EmptyAuthor,
        RejectReasons.XmlParseError,
        RejectReasons.XmlParseError,
        RejectReasons.MalformedKey,
        RejectReasons.UnsupportedRecordType,
        RejectReasons.MissingTitle,
        RejectReasons.UnclosedRecord
      ).map(Left(_))
    )
  }

  test("the Phase 3 malformed fixture: five rejects; the real samples parse without a reject") {
    val bad = records("dblp/malformed/dblp.synthetic.malformed.xml")
    assertEquals(bad.size, 5)
    assert(bad.forall(r => parsed(r).flatMap(parser.toWorkRecord(_, "s", runId)).isLeft))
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
    assertEquals(
      one("""<article key="a/b/C" mdate="2024-1-1"><title>T</title></article>""").left
        .map(_.reasonCode),
      Left(RejectReasons.MalformedMdate)
    )
  }
}
