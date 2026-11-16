package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

import scholarchain.core.layout.CuratedLayout.RecordTypes
import scholarchain.core.model.*
import scholarchain.hadoop.common.RejectReasons
import scholarchain.hadoop.jobs.{MentionTeamsJob, OrcidNormalizeJob, OversizeTeamReport}
import scholarchain.hadoop.pipeline.{PipelineSummary, RunReport}
import scholarchain.hadoop.source.{
  CrossrefNormalizer,
  OpenAlexNormalizer,
  SourceDiagnosticCodes,
  UnroutedIdentifiers
}

/**
 * Work order HP3 item 0: the R18 carry-overs that change behaviour or add a missing pin (review
 * `review-R18-sliced.md`): the label backstop (U1-MINOR-1, U1-MINOR-2), the OpenAlex display-name
 * shape (U1-NIT-2), the capped oversize-team list and the per-source summary lines (U2-MINOR-4,
 * U2-NIT-3), the DBLP team, authorship and pair digest (U2-MINOR-1) and `SchemaFailure` in the
 * ORCID id-keyed rejects (U3-NIT-2).
 */
class HP3CarryOverSuite extends munit.FunSuite {
  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(15, "min")

  private val runId = TestSupport.runId(3301L)
  private val Snap = TestSupport.SyntheticSnapshot

  private val Ror = "https://ror.org/05abcde12"
  private val DoiUrl = "https://doi.org/10.5555/scholarchain-synthetic-hp3-aff"

  test("HP3 item 0 (U1-MINOR-1/2): an identifier-shaped label is kept as text and still reported") {
    val oa = OpenAlexNormalizer
      .normalize(
        """{"id":"https://openalex.org/W99990000000095","title":"Crafted HP3 Title","type":"article",""" +
          s""""authorships":[{"raw_author_name":"Raw Name","raw_affiliation_strings":["$Ror",""" +
          s""""Dept. of Synthetic Studies, $DoiUrl"]}]}""",
        "file:/x",
        Snap,
        runId
      )
      .fold(r => fail(r.toString), identity)
    // kept in affiliationTexts, both of them
    assertEquals(
      oa.mentionAttributes.map(_.affiliationTexts),
      Vector(Vector(Ror, s"Dept. of Synthetic Studies, $DoiUrl"))
    )
    // the whole-value ROR URL is reported under the label rule's pattern (not the text that only
    // contains a DOI URL), with the "kept as text" wording, and counted
    val oaHits = oa.issues.filter(_.code == UnroutedIdentifiers.Code)
    assertEquals(oaHits.map(_.field), Vector("authorships[].raw_affiliation_strings[]"))
    assertEquals(oaHits.head.rawValue, s"""["$Ror"]""")
    assert(oaHits.head.message.contains("kept as text only"), oaHits.head.message)
    // HX5 (R21 M5-NIT-2): the label wording no longer says that no rule reads the field
    assertEquals(
      oaHits.head.message,
      "1 value(s) at authorships[].raw_affiliation_strings[] look like identifiers (ROR) but this " +
        "mapping reads this field only as text (label or affiliation text): kept as text only, " +
        "not as an identifier; rawValue lists them as a JSON array of strings"
    )
    assertEquals(oa.unrouted, Vector("ROR" -> 1L))

    val cr = CrossrefNormalizer
      .normalize(
        """{"DOI":"10.5555/scholarchain-synthetic-hp3-0095","title":["Crafted HP3 Title"],""" +
          """"type":"journal-article","subject":["https://doi.org/10.5555/subject-like","Plain"],""" +
          s""""author":[{"given":"G","family":"F","affiliation":[{"name":"$DoiUrl",""" +
          s""""id":[{"id":"$Ror","id-type":"ROR","asserted-by":"publisher"}]}]}]}""",
        "file:/x",
        Snap,
        runId
      )
      .fold(r => fail(r.toString), identity)
    assertEquals(cr.mentionAttributes.map(_.affiliationTexts), Vector(Vector(DoiUrl)))
    assertEquals(
      cr.workTopics.map(_.label),
      Vector("https://doi.org/10.5555/subject-like", "Plain")
    )
    val crHits = cr.issues.filter(_.code == UnroutedIdentifiers.Code)
    assertEquals(
      crHits.map(i => i.field -> i.rawValue).toSet,
      Set(
        "author[].affiliation[].name" -> s"""["$DoiUrl"]""",
        "subject[]" -> """["https://doi.org/10.5555/subject-like"]"""
      )
    )
    assert(crHits.forall(_.message.contains("kept as text only")), crHits.toString)
    assertEquals(cr.unrouted, Vector("DOI" -> 2L))
    // the sibling affiliation[0].id is still read and reported (ROR: unsupported namespace)
    assertEquals(
      cr.unsupported.filter(_.rawValue == Ror).map(u => (u.fieldPath, u.rawNamespace, u.reason)),
      Vector(
        (
          "author[0].affiliation[0].id[0].id",
          "ROR",
          UnsupportedIdentifierReason.UnsupportedNamespace
        )
      )
    )
    // the rules are exactly the documented ones
    assertEquals(
      UnroutedIdentifiers.LabelReads,
      Map(
        SourceType.OpenAlex -> Set("authorships[].raw_affiliation_strings[]"),
        SourceType.Crossref -> Set("subject[]", "author[].affiliation[].name")
      )
    )
  }

  test("HX3 item 6 (V3-MINOR-1): each HP2 read rule is pinned; removing one fails this test") {
    // In `scan` a read rule of a label path is not observable through a hit: without it the same
    // identifier-shaped value is walked and reported, and the "kept as text" wording comes from
    // LabelReads. So the seven HP2 rules (UnroutedIdentifiers.scala, OpenAlex and Crossref
    // "work order HP2" blocks) are pinned directly: present once, scalar, unconditional.
    val oaRecord = ujson.read("""{"authorships":[],"topics":[],"primary_topic":{}}""").obj
    val crRecord = ujson.read("""{"subject":[],"author":[]}""").obj
    val pinned = Vector(
      (SourceType.OpenAlex, "topics[].score", oaRecord),
      (SourceType.OpenAlex, "primary_topic.score", oaRecord),
      (SourceType.OpenAlex, "authorships[].author_position", oaRecord),
      (SourceType.OpenAlex, "authorships[].raw_affiliation_strings[]", oaRecord),
      (SourceType.Crossref, "subject[]", crRecord),
      (SourceType.Crossref, "author[].sequence", crRecord),
      (SourceType.Crossref, "author[].affiliation[].name", crRecord)
    )
    pinned.foreach { (s, p, rec) =>
      val rules = UnroutedIdentifiers.Consumed(s).filter(_.pattern == p)
      assertEquals(rules.size, 1, s"$s $p: read rule missing or doubled")
      assert(rules.head.scalar && rules.head.when(rec), s"$s $p: not a plain scalar read")
    }
    // HX4 (W3-NIT-1): this scan is a behavior check only, not a pin of the read rules. A number at
    // subject[] or affiliation[].name gives no hit with or without its read rule: a number is not
    // text, and `idLikeKey` is false for "subject" and "name", so `leaf` reports nothing. The
    // rules themselves are pinned by the `Consumed` check above. What this scan shows is that the
    // text value next to the number is still reported and nothing is excluded.
    val cr = UnroutedIdentifiers.scan(
      SourceType.Crossref,
      ujson
        .read(
          """{"subject":[20240101,"https://doi.org/10.5555/subject-like"],""" +
            """"author":[{"sequence":"first","affiliation":[{"name":12345678}]}]}"""
        )
        .obj,
      _ => false
    )
    assertEquals(
      cr.hits.map(h => (h.pattern, h.value)),
      Vector("subject[]" -> "https://doi.org/10.5555/subject-like")
    )
    assertEquals(cr.excluded, Vector.empty)
  }

  test("HP3 item 0 (U1-NIT-2): a non-text OpenAlex author.display_name is UNEXPECTED_SHAPE") {
    val oa = OpenAlexNormalizer
      .normalize(
        """{"id":"https://openalex.org/W99990000000096","title":"Crafted HP3 Title","type":"article",""" +
          """"authorships":[{"raw_author_name":"Raw Name","author":{"display_name":7}}]}""",
        "file:/x",
        Snap,
        runId
      )
      .fold(r => fail(r.toString), identity)
    assertEquals(oa.mentionAttributes.map(_.sourceDisplayName), Vector(None))
    assertEquals(
      oa.issues.filter(_.code == SourceDiagnosticCodes.UnexpectedShape).map(_.field),
      Vector("authorships[0].author.display_name")
    )
  }

  test("HP3 item 0 (U3-NIT-2): SCHEMA_FAILURE is an id-keyed ORCID reject") {
    assert(OrcidNormalizeJob.IdKeyedRejects.contains(RejectReasons.SchemaFailure))
    assertEquals(
      OrcidNormalizeJob.IdKeyedRejects,
      Set(
        RejectReasons.MalformedDoi,
        scholarchain.hadoop.orcid.OrcidNormalizer.NameNotPublic,
        RejectReasons.SchemaFailure
      )
    )
  }

  private def oversize(id: Int, size: Int, source: String) =
    OversizeTeamReport(
      "oversize-team-v1",
      "r",
      f"sw1:$id%04d",
      "w",
      source,
      s"rec$id",
      size,
      0L,
      100
    )

  test("HP3 item 0 (U2-MINOR-4): the oversize-team list is a count plus the largest few") {
    val xs =
      (1 to 57).map(i => oversize(i, 100 + (i * 37) % 23, if (i % 2 == 0) "OPENALEX" else "DBLP"))
    val (n, top) = OversizeTeamReport.countAndTop(xs.iterator, MentionTeamsJob.ListedOversizeTeams)
    assertEquals(n, 57L)
    assertEquals(top, xs.sorted(using OversizeTeamReport.ordering).take(10).toVector)
    assertEquals(top.size, 10)
    assert(top.zip(top.drop(1)).forall((a, b) => a.teamSize >= b.teamSize))
    // the summary line names the source, and the count line names the report directory
    val r = scholarchain.hadoop.pipeline.PipelineResult(
      "run1:x",
      "m",
      Vector.empty,
      Map("reports/oversize-teams" -> "file:/r/oversize-teams/"),
      None,
      top,
      oversizeTeamCount = n
    )
    val s = PipelineSummary.render(r)
    assert(
      s.contains("oversize teams 57 (the 10 largest listed; all in file:/r/oversize-teams/)"),
      s
    )
    assertEquals(s.linesIterator.count(_.startsWith("oversize team ")), 10)
    assert(s.contains(s"oversize team ${top.head.source} ${top.head.sourceRecordId} size "), s)
  }

  private lazy val shared = SharedRuns.phase4

  test("HP3 item 0 (U2-MINOR-4, U2-NIT-3): counters.json and the summary: teams per source") {
    val (r, _, _) = shared
    val report = upickle.default.read[RunReport](
      java.nio.file.Files.readString(
        TestSupport
          .localPath(r.outputs("reports/oversize-teams"))
          .getParent
          .resolve("counters.json")
      )
    )
    assertEquals(report.oversizeTeamCount, r.oversizeTeamCount)
    assert(report.oversizeTeamCount >= 1L)
    assertEquals(report.oversizeTeams, r.oversizeTeams)
    assert(report.oversizeTeams.size <= MentionTeamsJob.ListedOversizeTeams)
    assertEquals(report.oversizeTeamsReport, r.outputs("reports/oversize-teams"))
    assertEquals(report.largestTeamBySource, r.largestTeamBySource)
    assertEquals(report.largestTeamBySource.map(_.source), Vector("CROSSREF", "DBLP", "OPENALEX"))
    val s = PipelineSummary.render(r)
    r.largestTeamBySource.foreach { t =>
      assert(
        s.contains(
          s"largest team ${t.source} ${t.maxTeamSize} (${t.sourceRecordId}, ${t.sourceWorkId}), " +
            s"pair expansion ${t.pairCount}, teams ${t.teams}"
        ),
        t.source
      )
    }
    assert(s.contains("oversize team DBLP journals/synthp4giant/Giant24 size 1000"), s)
  }

  private def sha256(lines: Iterator[String]): String = {
    val md = MessageDigest.getInstance("SHA-256")
    lines.foreach { l =>
      md.update(l.getBytes(StandardCharsets.UTF_8))
      md.update('\n'.toByte)
    }
    md.digest().map(b => f"${b & 0xff}%02x").mkString
  }

  /**
   * U2-MINOR-1: the DBLP lines of the team, authorship and pair files (the giant team's 499 500
   * pairs included), in part-file order, pinned by SHA-256 and line count. The digests were taken
   * from the current code's shared Phase 4 run (run ID seed 4401). A pre-HP2 tree cannot be rebuilt
   * from the repository (HP1 and HP2 are both uncommitted on top of b58a0e9, which predates HP1),
   * so the golden pins today's output, which HP2's sample-run comparison showed equal to the
   * pre-HP2 output (66 of 66 checks), against any later change.
   */
  test("HP3 item 0 (U2-MINOR-1): DBLP team, authorship and pair lines match the pinned digests") {
    val (r, _, _) = shared
    def dblp(rt: String): Vector[String] =
      TestSupport.linesOf(r.outputs(rt)).filter(_.contains("\"source\":\"DBLP\""))
    val got = Vector(
      RecordTypes.MentionTeams,
      RecordTypes.MentionAuthorships,
      RecordTypes.MentionPairCandidates
    ).map { rt =>
      val ls = dblp(rt)
      rt -> (ls.size, sha256(ls.iterator))
    }.toMap
    assertEquals(got, HP3CarryOverSuite.DblpGolden)
  }
}

object HP3CarryOverSuite {

  /** (line count, SHA-256 of the lines, each followed by a newline), see the test above. */
  val DblpGolden: Map[String, (Int, String)] = Map(
    RecordTypes.MentionTeams ->
      (81, "fbfde304d95e4d8afea5c14b16e84e3f2070a04288efddd73d615b01e9cb8e76"),
    RecordTypes.MentionAuthorships ->
      (1211, "f646a6892ba52010dd9612e3203ec35a4dc9e0ff0d3efcee240f5d72b4619bf0"),
    RecordTypes.MentionPairCandidates ->
      (500851, "54606264984930eccad6e61935631e77fdfdcf23cf5d57d8828cba1812214f2e")
  )
}
