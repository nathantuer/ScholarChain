package scholarchain.tests

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Locale

import scholarchain.core.ids.SourceRecordIds
import scholarchain.core.model.SourceType

/**
 * NEW-L8 (2): the raw source record IDs carried by the committed real samples normalize, under
 * core's `SourceRecordIds.normalize` for their source, to the stored form documented in shared
 * contract S4 amendment A2 and CONTRACTS.md section 2.1. The expected stored form is computed by an
 * independent oracle in this suite, not by core.
 *
 * Inputs: the real-sample sidecars and the samples themselves under `datasets/samples/`, parsed
 * with the JDK (DBLP XML key attributes) and ujson (JSONL), read-only.
 */
class DatasetSourceRecordIdContractSuite extends munit.FunSuite {

  import DatasetArtefacts.*

  private val OpenAlexWork = "^W[1-9][0-9]*$".r
  private val DoiForm = """^10\.[0-9]{4,9}(\.[0-9]+)*/\S+$""".r

  // DBLP record elements (dblp.dtd); every record carries a key attribute.
  private val DblpRecordTag =
    "<(article|inproceedings|proceedings|book|incollection|phdthesis|mastersthesis|www|data)\\b([^>]*)>".r
  private val KeyAttr = """\bkey="([^"]*)"""".r

  /** Independent oracle for the documented stored form (CONTRACTS.md section 2.1 table). */
  private def documentedForm(source: SourceType, raw: String): String = source match {
    case SourceType.Dblp => raw
    case SourceType.OpenAlex =>
      val s = raw.stripPrefix("https://openalex.org/")
      s"${s.head.toUpper}${s.tail}"
    case SourceType.Crossref =>
      Seq(
        "https://doi.org/",
        "http://doi.org/",
        "https://dx.doi.org/",
        "http://dx.doi.org/",
        "doi:"
      )
        .foldLeft(raw)((acc, p) =>
          if (acc.toLowerCase(Locale.ROOT).startsWith(p)) acc.drop(p.length) else acc
        )
        .toLowerCase(Locale.ROOT)
    case SourceType.Orcid =>
      raw.stripPrefix("https://orcid.org/").stripPrefix("orcid.org/").toUpperCase(Locale.ROOT)
    case other => fail(s"no real samples are expected for $other")
  }

  private def shapeOk(source: SourceType, stored: String): Boolean = source match {
    case SourceType.OpenAlex => OpenAlexWork.matches(stored)
    case SourceType.Crossref => DoiForm.matches(stored)
    case _ => true
  }

  private def sourceOf(s: Sidecar): SourceType =
    SourceType.fromManifestKey(s.sourceKey).getOrElse(fail(s"${s.name}: unknown source_key"))

  /** Raw record IDs read from the sample file itself, in file order. */
  private def rawIdsFromSample(s: Sidecar): Vector[String] = sourceOf(s) match {
    case SourceType.Dblp =>
      // The samples declare ISO-8859-1; only key attributes (ASCII) are read.
      val text = new String(Files.readAllBytes(s.sampleFile), StandardCharsets.ISO_8859_1)
      DblpRecordTag
        .findAllMatchIn(text)
        .map { m =>
          KeyAttr
            .findFirstMatchIn(m.group(2))
            .map(_.group(1))
            .getOrElse(fail(s"${s.name}: DBLP record without key: ${m.matched}"))
        }
        .toVector
    case SourceType.OpenAlex => jsonLines(s).map(_("id").str)
    case SourceType.Crossref => jsonLines(s).map(_("DOI").str)
    case other => fail(s"${s.name}: no sample parser for $other")
  }

  private def jsonLines(s: Sidecar): Vector[ujson.Value] =
    readUtf8(s.sampleFile).split("\n").toVector.filter(_.nonEmpty).map(ujson.read(_))

  test("sample files carry exactly the raw record IDs their sidecars list") {
    for (s <- sidecars) {
      val fromSample = rawIdsFromSample(s)
      assertEquals(fromSample.sorted, s.recordIds.sorted, s"${s.name} vs ${rel(s.sampleFile)}")
      assertEquals(fromSample.size, s.json("record_count").num.toInt, s.name)
      assertEquals(fromSample.distinct.size, fromSample.size, s"${s.name}: duplicate record IDs")
    }
  }

  test("every raw record ID normalizes under core to the documented stored form (S4 A2)") {
    val failures = for {
      s <- sidecars
      source = sourceOf(s)
      raw <- (rawIdsFromSample(s) ++ s.recordIds).distinct
      expected = documentedForm(source, raw)
      got = SourceRecordIds.normalize(source, raw)
      if got != Right(expected) || !shapeOk(source, expected)
    } yield s"${s.name}: ${source.wire} '$raw' -> $got, documented '$expected'"
    assert(failures.isEmpty, failures.mkString("\n"))
  }

  test("normalized record IDs are accepted by core validation and are idempotent") {
    for {
      s <- sidecars
      source = sourceOf(s)
      raw <- s.recordIds
    } {
      val n = SourceRecordIds.normalize(source, raw).fold(m => fail(s"${s.name}: $m"), identity)
      assertEquals(SourceRecordIds.check(source, n), None, s"${s.name}: stored '$n'")
      assertEquals(SourceRecordIds.normalize(source, n), Right(n), s"${s.name}: idempotence '$n'")
    }
  }

  test("raw OpenAlex URL-form IDs, kept as published, are rejected as stored values") {
    val oa = sidecars.filter(_.sourceKey == "openalex")
    assert(oa.nonEmpty, "no OpenAlex real sample")
    for (s <- oa; raw <- s.recordIds if raw.startsWith("https://")) {
      val msg = SourceRecordIds.check(SourceType.OpenAlex, raw)
      assert(msg.exists(_.contains("not in normalized form")), s"${s.name}: '$raw' -> $msg")
    }
  }

  test("OpenAlex and Crossref real samples join on the core-normalized DOI") {
    val oa = sidecars.filter(_.sourceKey == "openalex").flatMap(jsonLines)
    val cr = sidecars.filter(_.sourceKey == "crossref").flatMap(jsonLines)
    def norm(raw: String): String =
      SourceRecordIds.normalize(SourceType.Crossref, raw).fold(m => fail(m), identity)
    val oaDois = oa.map(v => norm(v("doi").str)).toSet
    val crDois = cr.map(v => norm(v("DOI").str)).toSet
    assert(oaDois.nonEmpty && crDois.nonEmpty, "missing OpenAlex or Crossref sample lines")
    assertEquals(oaDois, crDois)
  }
}
