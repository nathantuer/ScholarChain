package scholarchain.er

import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.util.zip.GZIPOutputStream

import scala.util.Using

import scholarchain.core.ids.{Namespace, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.{
  AuthorMention,
  ExactIdentifierOccurrence,
  ExternalId,
  MatchCandidate,
  Provenance,
  SourceType,
  WorkRecord
}
import scholarchain.er.exact.ExactNamespace as NS
import scholarchain.er.input.{Coverage, CuratedIndex}
import upickle.default.ReadWriter

/** Local curated-root reader and deterministic indexes (ER.md section 7). */
class CuratedIndexSuite extends munit.FunSuite {

  private val tmp = FunFixture[Path](
    setup = _ => Files.createTempDirectory("er-index-"),
    teardown = dir =>
      Using.resource(Files.walk(dir))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(p => Files.deleteIfExists(p))
      )
  )

  private def writePart[A: ReadWriter](
      root: Path,
      rel: String,
      records: Seq[A],
      success: Boolean = true,
      extraLines: Seq[String] = Nil
  ): Unit = {
    val dir = root.resolve(rel)
    Files.createDirectories(dir)
    Using.resource(
      new OutputStreamWriter(
        new GZIPOutputStream(Files.newOutputStream(dir.resolve("part-r-00000.jsonl.gz"))),
        StandardCharsets.UTF_8
      )
    ) { w =>
      records.foreach(r => w.write(Json.canonicalLine(r) + "\n"))
      extraLines.foreach(l => w.write(l + "\n"))
    }
    if (success) Files.createFile(dir.resolve("_SUCCESS"))
  }

  private val run = Fixtures.right(RunIds.snapshotLabel(Fixtures.HadoopRun))
  private val otherRun = Fixtures.right(RunIds.snapshotLabel(Fixtures.ErRun))
  private def mcDirOf(label: String) =
    s"curated/match-candidates/source=scholarchain/snapshot=$label/run=$label"
  private val mcDir = mcDirOf(run)
  private val occDir =
    s"curated/exact-identifiers/source=dblp/snapshot=${Fixtures.DblpSnapshot}/run=$run"

  private def load(root: Path) = Fixtures.right(CuratedIndex.load(root, Fixtures.HadoopRun))

  private val occs: Vector[ExactIdentifierOccurrence] = Vector(
    Fixtures.authorOcc("conf/example/DoeA24", 1, "orcid", Fixtures.OrcidA),
    Fixtures.authorOcc("conf/example/DoeB25", 2, "orcid", Fixtures.OrcidA),
    Fixtures.workOcc("conf/example/DoeA24", "doi", "10.1000/a")
  )

  tmp.test("load indexes candidates, mention and work identifiers from complete directories") {
    root =>
      writePart[MatchCandidate](root, mcDir, Seq(Fixtures.WorkCandidate, Fixtures.MentionCandidate))
      writePart[ExactIdentifierOccurrence](root, occDir, occs.reverse)
      val idx = load(root)
      assertEquals(idx.errors, Vector.empty)
      assertEquals(idx.run, Some(run))
      assertEquals(
        idx.candidates.map(_.candidateId),
        Vector(Fixtures.WorkCandidate, Fixtures.MentionCandidate).map(_.candidateId).sorted
      )
      assertEquals(idx.identifiersOf(Fixtures.MentionA).get(NS.Orcid), Vector(Fixtures.OrcidA))
      assertEquals(idx.identifiersOf(Fixtures.MentionB).get(NS.Orcid), Vector(Fixtures.OrcidA))
      assertEquals(idx.identifiersOf(Fixtures.WorkA).get(NS.Doi), Vector("10.1000/a"))
      assertEquals(idx.occurrences.size, 3)
  }

  tmp.test("directories without _SUCCESS are skipped and reported") { root =>
    writePart[MatchCandidate](root, mcDir, Seq(Fixtures.MentionCandidate), success = false)
    val idx = load(root)
    assertEquals(idx.candidates, Vector.empty)
    assertEquals(idx.skippedDirectories.size, 1)
  }

  tmp.test("invalid lines are reported with file and line, not dropped silently") { root =>
    val broken = Fixtures.MentionCandidate.copy(candidateId = "mc1:" + "0" * 64)
    writePart[MatchCandidate](root, mcDir, Seq(broken), extraLines = Seq("{not json"))
    val idx = load(root)
    assertEquals(idx.candidates, Vector.empty)
    assertEquals(idx.errors.size, 2)
    assert(idx.errors.forall(_.contains("part-r-00000.jsonl.gz:")))
  }

  tmp.test("load is deterministic: two loads give equal indexes") { root =>
    writePart[MatchCandidate](root, mcDir, Seq(Fixtures.MentionCandidate))
    writePart[ExactIdentifierOccurrence](root, occDir, occs)
    assertEquals(load(root), load(root))
  }

  tmp.test("load reads only the selected Hadoop run and reports the other runs it found") { root =>
    writePart[MatchCandidate](root, mcDir, Seq(Fixtures.MentionCandidate))
    writePart[MatchCandidate](root, mcDirOf(otherRun), Seq(Fixtures.WorkCandidate))
    val idx = load(root)
    assertEquals(idx.candidates.map(_.candidateId), Vector(Fixtures.MentionCandidate.candidateId))
    assertEquals(idx.unreadRuns, Vector(otherRun))
    // The label form selects the same run; the other run is selected by its own ID.
    assertEquals(Fixtures.right(CuratedIndex.load(root, run)), idx)
    val other = Fixtures.right(CuratedIndex.load(root, Fixtures.ErRun))
    assertEquals(other.candidates.map(_.candidateId), Vector(Fixtures.WorkCandidate.candidateId))
    assertEquals(other.unreadRuns, Vector(run))
    assert(CuratedIndex.load(root, "run-x").isLeft)
  }

  tmp.test("duplicate candidate IDs are reported with counts, never dropped silently") { root =>
    val c = Fixtures.MentionCandidate
    val changed = c.copy(blockKeys = Vector("name-surname-initial-v1:doe x"))
    writePart[MatchCandidate](root, mcDir, Seq(c, c, Fixtures.WorkCandidate))
    val idx = load(root)
    assertEquals(idx.candidates.size, 2)
    assertEquals(idx.duplicateCandidates, Vector(c.candidateId -> 2))
    assertEquals(idx.errors, Vector.empty)
    val differing = CuratedIndex.build(
      Vector(c, changed, c),
      Vector.empty,
      Vector.empty,
      Vector.empty,
      Vector.empty
    )
    assertEquals(differing.duplicateCandidates, Vector(c.candidateId -> 3))
    assertEquals(differing.errors.size, 1)
    assert(differing.errors.head.contains("different content"))
  }

  tmp.test("blank lines are counted per part file") { root =>
    writePart[MatchCandidate](
      root,
      mcDir,
      Seq(Fixtures.MentionCandidate),
      extraLines = Seq("", "  ")
    )
    val idx = load(root)
    assertEquals(idx.errors, Vector.empty)
    assertEquals(idx.blankLineCount, 2)
    assertEquals(idx.blankLines.size, 1)
    assert(idx.blankLines.head._1.endsWith("part-r-00000.jsonl.gz"))
  }

  // --- index building from records (MINOR-7) -----------------------------------------------------

  private def mentionRecord(
      key: String,
      position: Int,
      orcid: Option[String],
      sourceIds: Vector[ExternalId]
  ): AuthorMention =
    AuthorMention(
      mentionId = Fixtures.mention(key, position),
      schemaVersion = 1,
      workId = s"w1:dblp:$key",
      position = position,
      rawName = "J. Doe",
      normalizedName = "j doe",
      orcid = orcid,
      sourceAuthorIds = sourceIds,
      institutionIds = Vector.empty,
      provenance = Provenance(
        sourceType = SourceType.Dblp,
        snapshot = Fixtures.DblpSnapshot,
        sourceRecordIds = Vector(key),
        runId = Fixtures.HadoopRun,
        schemaVersion = 1,
        upstreamSnapshots = Vector.empty,
        policyVersion = None
      )
    )

  private def workRecord(
      source: SourceType,
      key: String,
      doi: Option[String],
      arxiv: Option[String]
  ): WorkRecord =
    WorkRecord(
      workId = s"w1:dblp:$key",
      schemaVersion = 1,
      source = source,
      sourceRecordId = key,
      title = "A Synthetic Study",
      normalizedTitle = "a synthetic study",
      year = Some(2024),
      venueId = None,
      doi = doi,
      arxivId = arxiv,
      authors = Vector.empty,
      abstractTextRef = None,
      provenance = Provenance(
        sourceType = source,
        snapshot = Fixtures.OpenAlexSnapshot,
        sourceRecordIds = Vector(key),
        runId = Fixtures.HadoopRun,
        schemaVersion = 1,
        upstreamSnapshots = Vector.empty,
        policyVersion = None
      )
    )

  test("mention identifiers come from AuthorMention orcid and OpenAlex A source author IDs") {
    val key = "conf/example/DoeA24"
    val m = mentionRecord(
      key,
      1,
      Some(Fixtures.OrcidA),
      Vector(
        ExternalId("openalex", "A5023888391"),
        ExternalId("openalex", "I123"),
        ExternalId("dblp-pid", "00/0001")
      )
    )
    val idx = CuratedIndex.build(Vector.empty, Vector(m), Vector.empty, Vector.empty, Vector.empty)
    val ids = idx.identifiersOf(m.mentionId)
    assertEquals(ids.get(NS.Orcid), Vector(Fixtures.OrcidA))
    assertEquals(ids.get(NS.OpenAlexAuthor), Vector("A5023888391"))
    assertEquals(ids.values.keySet, Set(NS.Orcid, NS.OpenAlexAuthor))
    // Origins cite the mention and its DBLP source record.
    val src = Fixtures.right(StableIds.sourceRecord(Namespace.Dblp, key))
    assertEquals(ids.originsOf(NS.Orcid, Fixtures.OrcidA), Vector(m.mentionId, src).sorted)
  }

  test("work identifiers come from WorkRecord doi, arxivId and the OpenAlex W record ID") {
    val dblp =
      workRecord(SourceType.Dblp, "conf/example/DoeA24", Some("10.1000/a"), Some("2101.00001"))
    val oa = workRecord(SourceType.OpenAlex, "W2741809807", Some("10.1000/a"), None)
    val idx =
      CuratedIndex.build(Vector.empty, Vector.empty, Vector(dblp, oa), Vector.empty, Vector.empty)
    val swDblp = Fixtures.sourceWork("conf/example/DoeA24")
    val swOa = Fixtures.sourceWork("W2741809807", SourceType.OpenAlex)
    assertEquals(idx.identifiersOf(swDblp).get(NS.Doi), Vector("10.1000/a"))
    assertEquals(idx.identifiersOf(swDblp).get(NS.Arxiv), Vector("2101.00001"))
    assertEquals(idx.identifiersOf(swDblp).get(NS.OpenAlexWork), Vector.empty[String])
    assertEquals(idx.identifiersOf(swOa).get(NS.OpenAlexWork), Vector("W2741809807"))
    assertEquals(idx.identifiersOf(swOa).originsOf(NS.Doi, "10.1000/a"), Vector(swOa))
  }

  test("build is deterministic under permuted candidates, occurrences and records") {
    val cands = Vector(Fixtures.MentionCandidate, Fixtures.WorkCandidate, Fixtures.MentionCandidate)
    val more = occs ++ Vector(
      Fixtures.authorOcc("conf/example/DoeA24", 1, "openalex", "A1"),
      Fixtures.workOcc("conf/example/DoeA24", "arxiv", "2101.00001")
    )
    val a = CuratedIndex.build(cands, Vector.empty, Vector.empty, more, Vector.empty)
    val b =
      CuratedIndex.build(cands.reverse, Vector.empty, Vector.empty, more.reverse, Vector.empty)
    val shuffled = new scala.util.Random(5L)
    val c = CuratedIndex.build(
      shuffled.shuffle(cands),
      Vector.empty,
      Vector.empty,
      shuffled.shuffle(more),
      Vector.empty
    )
    assertEquals(a, b)
    assertEquals(a, c)
  }

  test("coverage reports Semantic Scholar and repository URL as coverage unavailable") {
    val idx = CuratedIndex.build(Vector.empty, Vector.empty, Vector.empty, occs, Vector.empty)
    val byNs = idx.coverage.map(e => e.namespace -> e).toMap
    assertEquals(byNs(NS.S2Paper).status, Coverage.Unavailable)
    assertEquals(byNs(NS.S2Corpus).status, Coverage.Unavailable)
    assertEquals(byNs(NS.S2Author).status, Coverage.Unavailable)
    assertEquals(byNs(NS.RepositoryUrl).status, Coverage.Unavailable)
    assertEquals(byNs(NS.Orcid).status, Coverage.Available)
    assertEquals(byNs(NS.Orcid).valueCount, 2)
    assertEquals(byNs(NS.Arxiv).status, Coverage.NoValues)
  }

  test("dblp-pid source author IDs are never indexed as exact identifiers") {
    val pidOcc = Fixtures.authorOcc("conf/example/DoeA24", 1, "dblp-pid", "00/0001")
    val idx =
      CuratedIndex.build(Vector.empty, Vector.empty, Vector.empty, Vector(pidOcc), Vector.empty)
    assert(idx.identifiersOf(Fixtures.MentionA).isEmpty)
  }
}
