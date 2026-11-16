package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*

import scholarchain.core.normalize.TextNormalization
import scholarchain.hadoop.dblp.*

/**
 * Work order HX6 (defects D1 and D2 found by TE1b): the DBLP normalized title comes from the same
 * parsed text as the stored title. CDATA content is kept without its wrapper, comments and
 * processing instructions are dropped, and entities are decoded exactly once. The other text fields
 * (author names, editors, venue fields, `ee`, `url`, `crossref`) are checked for the same markup
 * kinds.
 */
class HX6TitleSuite extends munit.FunSuite {

  private val runId = TestSupport.runId(1L)
  private val parser = new DblpRecordParser

  private def parsed(xml: String) =
    parser.parse(xml, "article", RecordStatus.Complete).toOption.get

  private def one(xml: String) =
    parser
      .parse(xml, "article", RecordStatus.Complete)
      .flatMap(parser.toWorkRecord(_, "s", runId))
      .toOption
      .get

  private def article(title: String, rest: String = "") =
    s"""<article key="a/b/Hx6"><author>A Person</author><title>$title</title>$rest</article>"""

  test("D1: a CDATA title keeps its text, not the CDATA wrapper, in title and normalizedTitle") {
    val w = one(article("<![CDATA[Alpha & Beta]]> Gamma")).work
    assertEquals(w.title, "Alpha & Beta Gamma")
    assertEquals(w.normalizedTitle, "alpha beta gamma")
    // equal here only because this stored text has no entity or tag the rule would act on (a bare
    // `&` followed by a space); in general `normalizedTitle` reads the stored title as literal text
    // (DblpRecordParser.titleNormalizationInput, review R22 F3-NIT-1)
    assertEquals(w.normalizedTitle, TextNormalization.title(w.title).toOption.get)
  }

  test("D1: CDATA that looks like markup or an entity is text, decoded zero more times") {
    val w = one(article("Tag <![CDATA[<i>x</i> &amp;lt; </title>]]> End")).work
    assertEquals(w.title, "Tag <i>x</i> &amp;lt; </title> End")
    assertEquals(w.normalizedTitle, "tag i x i amp lt title end")
  }

  test("D2: comments and processing instructions stay out of title and normalizedTitle") {
    val w = one(
      article("Visible <!-- secret words --> Words <?hx6pi hidden?>Here")
    ).work
    assertEquals(w.title, "Visible  Words Here")
    assertEquals(w.normalizedTitle, "visible words here")
  }

  test("a comment containing a title end tag does not cut the title") {
    val w = one(article("Before <!-- </title> --> After")).work
    assertEquals(w.normalizedTitle, "before after")
  }

  test("entities are decoded exactly once; nested markup is removed without a space") {
    val w = one(article("On H<sub>2</sub>O &amp;lt;i&amp;gt; &lt;b&gt; J&uuml;rgen")).work
    assertEquals(w.title, "On H2O &lt;i&gt; <b> Jürgen")
    assertEquals(w.normalizedTitle, "on h2o lt i gt b jürgen")
  }

  test("titleNormalizationInput escapes only the three XML-significant characters") {
    assertEquals(
      DblpRecordParser.titleNormalizationInput("a & b < c > d \" ' &amp; é"),
      "a &amp; b &lt; c &gt; d \" ' &amp;amp; é"
    )
  }

  test("other text fields: CDATA kept as text, comments and PIs dropped (no D1/D2 defect)") {
    val p = parsed(
      """<article key="a/b/Fields">""" +
        """<author>Ann<!-- c --> <![CDATA[B&ker]]><?pi x?></author>""" +
        """<editor><![CDATA[Ed]]><!-- c --> Itor</editor>""" +
        """<title>T</title>""" +
        """<journal><![CDATA[J. & Co.]]><!-- c --><?pi y?></journal>""" +
        """<booktitle>Proc<!-- c -->. <![CDATA[S]]></booktitle>""" +
        """<ee><![CDATA[https://doi.org/10.5555/hx6]]><!-- c --></ee>""" +
        """<url>db/<?pi z?>journals/x.html<!-- c --></url>""" +
        """<crossref><![CDATA[conf/x/2020]]><!-- c --></crossref>""" +
        """</article>"""
    )
    assertEquals(p.authors.map(_.name), Vector("Ann B&ker"))
    assertEquals(p.editors, Vector("Ed Itor"))
    assertEquals(p.journal, Some("J. & Co."))
    assertEquals(p.booktitle, Some("Proc. S"))
    assertEquals(p.ee, Vector("https://doi.org/10.5555/hx6"))
    assertEquals(p.urls, Vector("db/journals/x.html"))
    assertEquals(p.crossref, Some("conf/x/2020"))
    val x = parser.toWorkRecord(p, "s", runId).toOption.get
    assertEquals(x.work.authors.map(_.normalizedName), Vector("ann b&ker"))
    assertEquals(x.work.doi, Some("10.5555/hx6"))
    assertEquals(x.attributes.venueText, Some("J. & Co."))
  }

  // ---------------------------------------------------------------------------------------------
  // Sample impact: every committed DBLP sample title normalizes as it did before HX6.
  // ---------------------------------------------------------------------------------------------

  /** The pre-HX6 input of the title rule: the raw inner XML of the first `title` (DTD resolved). */
  private val OldTitleXml = "(?s)<title(?:\\s[^>]*)?>(.*?)</title\\s*>".r

  private def dblpSamples: Vector[Path] = {
    val s = Files.walk(TestSupport.sample("dblp"))
    try s.iterator.asScala.filter(_.toString.endsWith(".xml")).toVector.sortBy(_.toString)
    finally s.close()
  }

  test("sample impact: no committed DBLP sample title changes its normalized title") {
    val files = dblpSamples
    assert(files.nonEmpty)
    var compared = 0
    files.foreach { f =>
      val in = Files.newInputStream(f)
      val recs =
        try {
          val s = new DblpRecordScanner(in, 0L, Long.MaxValue, 1 << 20)
          Iterator.continually(s.next()).takeWhile(_.isDefined).map(_.get).toVector
        } finally in.close()
      recs.foreach { r =>
        val chunk = new String(r.bytes, StandardCharsets.ISO_8859_1)
        parser.parse(chunk, r.recordType, r.status).toOption.flatMap(_.titleText).foreach { text =>
          val (resolved, _) = DblpEntities.resolve(chunk)
          val old = OldTitleXml.findFirstMatchIn(resolved).map(_.group(1)).get
          assertEquals(
            TextNormalization.title(DblpRecordParser.titleNormalizationInput(text)),
            TextNormalization.title(old),
            clue(s"$f ${parser.keyGuess(chunk)}")
          )
          compared += 1
        }
      }
    }
    assert(compared > 100, clue(compared))
  }
}
