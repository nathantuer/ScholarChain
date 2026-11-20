package scholarchain.er

import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.util.zip.GZIPOutputStream

import scala.util.Using

import scholarchain.core.ids.{RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validator}
import scholarchain.core.validation.Validators.given
import scholarchain.er.PipelineFixtures.*
import scholarchain.er.decision.{DecisionContext, Pipeline}
import scholarchain.er.exact.{ConflictReport, ExactNamespace}
import scholarchain.er.features.{Features, Views}
import scholarchain.er.input.{Coverage, CuratedIndex}
import scholarchain.er.scoring.ScoringPolicy
import scholarchain.er.tools.InspectRun
import upickle.default.ReadWriter

/**
 * ER-B1R: a direct load test of the record types added to `CuratedIndex` in ER-B1 (ER.md section
 * 8.1), and the NIT-R3 counting used by `InspectRun` (ER.md section 10.6).
 */
class BibliographyLoadSuite extends munit.FunSuite {

  private val tmp = FunFixture[Path](
    setup = _ => Files.createTempDirectory("er-bib-"),
    teardown = dir =>
      Using.resource(Files.walk(dir))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(p => Files.deleteIfExists(p))
      )
  )

  private val run = Fixtures.right(RunIds.snapshotLabel(Fixtures.HadoopRun))

  private def write[A: ReadWriter: Validator](root: Path, recordType: String, rs: Seq[A]): Unit = {
    rs.foreach(r =>
      assert(
        Validation.validate(r).isRight,
        s"fixture $recordType is valid: ${Validation.validate(r)}"
      )
    )
    val dir =
      root.resolve(s"curated/$recordType/source=dblp/snapshot=${Fixtures.DblpSnapshot}/run=$run")
    Files.createDirectories(dir)
    Using.resource(
      new OutputStreamWriter(
        new GZIPOutputStream(Files.newOutputStream(dir.resolve("part-r-00000.jsonl.gz"))),
        StandardCharsets.UTF_8
      )
    )(w => rs.foreach(r => w.write(Json.canonicalLine(r) + "\n")))
    Files.createFile(dir.resolve("_SUCCESS"))
  }

  private val key = "conf/x/Load24"
  private val p = paper(key, team(Jane), venueId = None)
  private val sw = p.sw

  private def authorship(i: Int) = MentionAuthorship(
    mentionId = p.mention(i),
    schemaVersion = 1,
    sourceWorkId = sw,
    source = SourceType.Dblp,
    sourceRecordId = key,
    workId = p.work.workId,
    position = i,
    authorCount = 3,
    year = Some(2024),
    provenance = derivedProvenance(SourceType.Dblp, sw)
  )

  private val dblpProvenance = p.work.provenance

  private val mentionAttributes = SourceMentionAttributes(
    mentionId = p.mention(1),
    schemaVersion = 1,
    source = SourceType.Dblp,
    sourceRecordId = key,
    position = 1,
    workId = p.work.workId,
    givenName = None,
    familyName = None,
    sourceDisplayName = None,
    positionLabel = None,
    affiliationTexts = Vector("Synthetic Graph Group, Example City"),
    orcidAuthenticated = None,
    provenance = dblpProvenance
  )

  private val workAttributes = SourceWorkAttributes(
    sourceWorkId = sw,
    schemaVersion = 1,
    source = SourceType.Dblp,
    sourceRecordId = key,
    workId = p.work.workId,
    recordType = "inproceedings",
    links = Vector.empty,
    url = None,
    venueText = Some("Synthetic Conference"),
    crossrefKey = None,
    publtype = None,
    sourceModified = None,
    provenance = dblpProvenance
  )

  private val venue = Venue(
    venueId = Fixtures.right(StableIds.venueFallback(SourceType.Dblp, key)),
    schemaVersion = 1,
    name = "Synthetic Conference",
    venueType = VenueType.values.head,
    externalIds = Vector.empty,
    provenance = dblpProvenance
  )

  private val institution = Institution(
    institutionId = Fixtures.right(StableIds.institutionFallback(SourceType.Dblp, key)),
    schemaVersion = 1,
    name = "Synthetic Institute",
    countryCode = None,
    externalIds = Vector.empty,
    provenance = dblpProvenance
  )

  tmp.test("load reads teams, authorships, attributes, venues and institutions of the run") {
    root =>
      write[WorkRecord](root, "works", Seq(p.work))
      write[MentionTeam](root, "mention-teams", Seq(p.team))
      write[MentionAuthorship](root, "mention-authorships", (1 to 3).map(authorship))
      write[SourceMentionAttributes](root, "source-mention-attributes", Seq(mentionAttributes))
      write[SourceWorkAttributes](root, "source-work-attributes", Seq(workAttributes))
      write[Venue](root, "venues", Seq(venue))
      write[Institution](root, "institutions", Seq(institution))
      val idx = Fixtures.right(CuratedIndex.load(root, Fixtures.HadoopRun))
      assertEquals(idx.errors, Vector.empty)
      val b = idx.bibliography
      assertEquals(b.teams.get(sw), Some(p.team))
      assertEquals(b.authorships.keySet, (1 to 3).map(p.mention).toSet)
      assertEquals(b.mentionAttributes.get(p.mention(1)), Some(mentionAttributes))
      assertEquals(b.workAttributes.get(sw), Some(workAttributes))
      assertEquals(b.venues.get(venue.venueId), Some(venue))
      assertEquals(b.institutions.get(institution.institutionId), Some(institution))
      assertEquals(b.mentions.size, 3, "mentions come from WorkRecord.authors")
      assert(
        idx.recordCoverage
          .filter(_.recordType != "citations")
          .forall(_.status == Coverage.Available)
      )
      val v = Views.mention(idx, p.mention(1))
      assertEquals(v.sourceWorkId, Some(sw))
      assertEquals(v.authorCount, Some(3))
      assertEquals(v.affiliationTexts, mentionAttributes.affiliationTexts)
      assertEquals(v.venueName, Some("Synthetic Conference"))
      assertEquals(v.team.map(_.size), Some(3))
  }

  tmp.test("record types absent from the run are reported in coverage, not as errors") { root =>
    write[WorkRecord](root, "works", Seq(p.work))
    val idx = Fixtures.right(CuratedIndex.load(root, Fixtures.HadoopRun))
    assertEquals(idx.errors, Vector.empty)
    val status = idx.recordCoverage.map(c => c.recordType -> c.status).toMap
    assertEquals(status("works"), Coverage.Available)
    assertEquals(status("mention-teams"), Coverage.NoRecords)
    assertEquals(status("institutions"), Coverage.NoRecords)
    assertEquals(status("citations"), Coverage.CitationsUnavailable)
  }

  tmp.test("loaded team records feed the coauthor features of a pipeline decision") { root =>
    val q = paper("conf/x/Load25", team(Jane), title = "Another Synthetic Study")
    write[WorkRecord](root, "works", Seq(p.work, q.work))
    write[MentionTeam](root, "mention-teams", Seq(p.team, q.team))
    val c = mm(p.mention(1), q.mention(1))
    val idx0 = Fixtures.right(CuratedIndex.load(root, Fixtures.HadoopRun))
    val idx = CuratedIndex.build(
      Vector(c),
      idx0.bibliography.mentions.values.toVector,
      idx0.bibliography.works.values.toVector,
      Vector.empty,
      Vector.empty,
      bibliography = idx0.bibliography
    )
    val ctx = DecisionContext(Fixtures.ErRun, Fixtures.DecidedAt)
    val d =
      Fixtures.right(Pipeline.decideAll(idx, ConflictReport.empty, ScoringPolicy.V1, ctx)).head
    assertEquals(d.features.get(Features.R.CoauthorJaccard), Some(1.0))
    assertEquals(d.features.get(Features.R.CoauthorShared), Some(2.0))
  }

  test("NIT-R3 counting: a field value without a matching occurrence is not counted as matched") {
    val withDoi = paper(
      "conf/x/Nit24",
      Vector(Jane.copy(orcid = Some(Fixtures.OrcidA))),
      doi = Some("10.1000/N")
    )
    val idx = index(
      Seq(withDoi),
      Seq.empty,
      Vector(Fixtures.authorOcc("conf/x/Nit24", 1, "orcid", Fixtures.OrcidA))
    )
    val counts = InspectRun.nitR3(idx).map((ns, n, m) => ns -> (n, m)).toMap
    assertEquals(counts(ExactNamespace.Orcid), (1, 1))
    assertEquals(counts(ExactNamespace.Doi), (1, 0))
  }
}
