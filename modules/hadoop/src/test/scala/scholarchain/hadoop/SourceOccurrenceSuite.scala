package scholarchain.hadoop

import java.nio.file.Files

import scholarchain.core.layout.RecordKeys
import scholarchain.core.model.IdentifierRelation
import scholarchain.hadoop.common.RejectReasons
import scholarchain.hadoop.source.{
  CrossrefNormalizer,
  NormalizedWork,
  OpenAlexNormalizer,
  SourceOccurrences
}

/**
 * Review R16 (work order HX2): README job 3 occurrences of README job 2 records, unit level on
 * SYNTHETIC fixture lines: S3-MINOR-1 (Crossref `relation` IDs read as job 2 reads them), S3-NIT-1
 * (`ids.openalex`), S3-NIT-2 (the unreachable `ids.doi` fallback fails), and the S4-3 non-canonical
 * branches of job 2 (OpenAlex `doi` bare or `doi:`, Crossref `DOI` with `doi:`, surrounding
 * whitespace) with canonical negative controls.
 */
class SourceOccurrenceSuite extends munit.FunSuite {
  private val runId = TestSupport.runId(16041L)
  private val Snap = TestSupport.SyntheticSnapshot
  private val OaFile = "openalex/phase4/openalex-works-phase4.synthetic.jsonl"
  private val CrFile = "crossref/phase4/crossref-works-phase4.synthetic.jsonl"

  private def firstLine(rel: String): ujson.Obj =
    ujson
      .read(Files.readString(TestSupport.sample(rel)).linesIterator.next())
      .asInstanceOf[ujson.Obj]

  private def copyOf(o: ujson.Obj): ujson.Obj =
    ujson.read(ujson.write(o)).asInstanceOf[ujson.Obj]

  private def oa(o: ujson.Obj): NormalizedWork =
    OpenAlexNormalizer
      .normalize(ujson.write(o), TestSupport.sample(OaFile).toUri.toString, Snap, runId)
      .fold(r => fail(r.toString), identity)

  private def cr(o: ujson.Obj): NormalizedWork =
    CrossrefNormalizer
      .normalize(ujson.write(o), TestSupport.sample(CrFile).toUri.toString, Snap, runId)
      .fold(r => fail(r.toString), identity)

  private def ids(n: NormalizedWork, rel: IdentifierRelation) =
    n.occurrences.filter(_.relation == rel).map(o => (o.fieldPath, o.namespace, o.value))

  test("R16 S3-NIT-1: ids.openalex equal to the record ID is a second RECORD_ID occurrence") {
    val n = oa(firstLine(OaFile))
    assertEquals(
      ids(n, IdentifierRelation.RecordId),
      Vector(("id", "openalex", "W99990000000001"), ("ids.openalex", "openalex", "W99990000000001"))
    )
    val keys = n.occurrences.map(RecordKeys.exactIdentifier)
    assertEquals(keys.distinct.size, keys.size)
    // another W ID, or none, gives no ids.openalex occurrence
    val other = copyOf(firstLine(OaFile))
    other("ids").obj("openalex") = ujson.Str("https://openalex.org/W99990000000099")
    assertEquals(
      ids(oa(other), IdentifierRelation.RecordId),
      Vector(("id", "openalex", "W99990000000001"))
    )
    val none = copyOf(firstLine(OaFile))
    none("ids").obj.remove("openalex")
    assertEquals(
      ids(oa(none), IdentifierRelation.RecordId),
      Vector(("id", "openalex", "W99990000000001"))
    )
  }

  test("R16 S3-NIT-2: a work DOI held by neither doi nor ids.doi fails, never a wrong path") {
    val o = firstLine(OaFile)
    val n = oa(o)
    assert(n.work.doi.isDefined)
    val stripped = copyOf(o)
    stripped.value.remove("doi")
    stripped("ids").obj.remove("doi")
    val r = SourceOccurrences.openAlex(stripped, n)
    assertEquals(r.left.map(_.reasonCode), Left(RejectReasons.SchemaFailure))
    assert(r.left.exists(_.reason.contains("held by neither doi nor ids.doi")), r.toString)
    // with the fields present, the same call succeeds
    assert(SourceOccurrences.openAlex(o, n).isRight)
  }

  test(
    "R16 S3-MINOR-1: a Crossref relation ID that is not a JSON string is read as job 2 reads it"
  ) {
    val o = copyOf(firstLine(CrFile))
    o("relation") = ujson.Obj(
      "has-preprint" -> ujson.Arr(
        ujson.Obj("id-type" -> "arxiv", "id" -> ujson.Num(2601.99088), "asserted-by" -> "subject")
      ),
      "is-version-of" -> ujson.Arr(
        ujson.Obj("id-type" -> "doi", "id" -> "10.5555/scholarchain-synthetic-hx2-0001"),
        ujson.Obj("id-type" -> " ", "id" -> "10.5555/scholarchain-synthetic-hx2-0002")
      )
    )
    assertEquals(
      ids(cr(o), IdentifierRelation.RelatedWorkId),
      Vector(
        ("relation.has-preprint[0].id", "arxiv", "2601.99088"),
        ("relation.is-version-of[0].id", "doi", "10.5555/scholarchain-synthetic-hx2-0001")
      )
    )
  }

  /** ISO 7064 MOD 11-2 check character of 15 digits (the ORCID rule). */
  private def check(d15: String): Char = {
    val t = d15.foldLeft(0)((acc, c) => (acc + (c - '0')) * 2)
    val r = (12 - t % 11) % 11
    if (r == 10) 'X' else ('0' + r).toChar
  }

  /** A 16-digit compact ORCID with no leading zero and a digit check character. */
  private val numericOrcid: String =
    Iterator
      .from(0)
      .map(i => f"1${i}%014d")
      .map(b => b + check(b))
      .find(_.last != 'X')
      .get

  test("R16 S4-7: a numeric JSON ORCID that job 2 keeps is located and counted as non-canonical") {
    val n = numericOrcid.toLong
    assert(n < (1L << 53), "exactly representable as a JSON number")
    val hyphenated = numericOrcid.grouped(4).mkString("-")
    val o = copyOf(firstLine(OaFile))
    o("authorships").arr(0)("author").obj("orcid") = ujson.Num(n.toDouble)
    val w = oa(o)
    assertEquals(w.work.authors.head.orcid, Some(hyphenated))
    assertEquals(
      ids(w, IdentifierRelation.AuthorId).filter(_._2 == "orcid"),
      Vector(("authorships[0].author.orcid", "orcid", hyphenated))
    )
    assertEquals(w.noncanonical, Vector("orcid" -> "authorships[0].author.orcid"))
    val c = copyOf(firstLine(CrFile))
    c("author").arr(0)("ORCID") = ujson.Num(n.toDouble)
    val cw = cr(c)
    assertEquals(cw.work.authors.head.orcid, Some(hyphenated))
    assertEquals(cw.noncanonical, Vector("orcid" -> "author[0].ORCID"))
  }

  test("R16 S4-3: job 2 non-canonical branches and canonical negative controls") {
    def oaDoi(v: String): Vector[(String, String)] = {
      val o = copyOf(firstLine(OaFile))
      o("doi") = ujson.Str(v)
      oa(o).noncanonical
    }
    val d = "10.5555/scholarchain-synthetic-p4-0003"
    assertEquals(oaDoi(s"https://doi.org/$d"), Vector.empty) // canonical control
    assertEquals(oaDoi(s"http://dx.doi.org/$d"), Vector.empty) // canonical control
    assertEquals(oaDoi(d), Vector("doi" -> "doi")) // bare
    assertEquals(oaDoi(s"doi:$d"), Vector("doi" -> "doi"))
    assertEquals(oaDoi(s"HTTPS://DOI.ORG/$d"), Vector("doi" -> "doi")) // upper-case carrier
    assertEquals(oaDoi(s" https://doi.org/$d "), Vector("doi" -> "doi")) // whitespace
    def crDoi(v: String): Vector[(String, String)] = {
      val o = copyOf(firstLine(CrFile))
      o("DOI") = ujson.Str(v)
      cr(o).noncanonical
    }
    assertEquals(crDoi(d), Vector.empty) // canonical control
    assertEquals(crDoi(s"doi:$d"), Vector("doi" -> "DOI"))
    assertEquals(crDoi(s" $d"), Vector("doi" -> "DOI"))
    // OpenAlex author ORCID: http://orcid.org/ is a canonical carrier; whitespace is not
    def oaOrcid(v: String): Vector[(String, String)] = {
      val o = copyOf(firstLine(OaFile))
      o("authorships").arr(0)("author").obj("orcid") = ujson.Str(v)
      oa(o).noncanonical
    }
    assertEquals(oaOrcid("http://orcid.org/0000-0000-0001-1042"), Vector.empty)
    assertEquals(
      oaOrcid(" https://orcid.org/0000-0000-0001-1042"),
      Vector("orcid" -> "authorships[0].author.orcid")
    )
  }
}
