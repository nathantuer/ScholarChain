package scholarchain.rag.corpus

import munit.FunSuite
import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.rag.RagFixtures.*
import scholarchain.storage.embedding.Corpus
import scholarchain.storage.vectors.IndexSchemas

/** RAG.md section 10 `CorpusBuilderSuite` over the hand-built fixture graph. */
class CorpusBuilderSuite extends FunSuite {

  private lazy val built = new CorpusBuilder(tables(), CorpusRun).build()
  private def rag(st: SummarySubjectType) =
    built.units.filter(u =>
      u.summary.subjectType == st && u.summary.templateVersion == "rag-summary-v1"
    )

  test("counts: units per subject and template; exclusions are counted, never silent") {
    val counts = built.units
      .groupBy(u => (u.summary.subjectType.wire, u.summary.templateVersion))
      .view
      .mapValues(_.size)
      .toMap
    assertEquals(
      counts,
      Map(
        ("RESEARCHER", "p6-summary-v1") -> 1,
        ("WORK", "p6-summary-v1") -> 1,
        ("TOPIC", "p6-summary-v1") -> 1,
        ("RESEARCHER", "rag-summary-v1") -> 8, // w1985-2015: A, B; w2016-2020: A..F
        ("COMMUNITY", "rag-summary-v1") -> 1, // the community of 5 in w2016-2020
        ("WORK", "rag-summary-v1") -> 2, // W1, W3 (W2 has a Phase 6 summary; W4 undated)
        ("INSTITUTION", "rag-summary-v1") -> 1 // I1 (I2 has no AFFILIATED_WITH edge)
      )
    )
    assertEquals(built.exclusions("communitiesBelowMinSize.w1985-2015"), 1L)
    assertEquals(built.exclusions("communitiesBelowMinSize.w2016-2020"), 1L)
    assertEquals(built.exclusions("communitiesBelowMinSize.w1985-2026"), 0L)
    assertEquals(built.exclusions("institutionsWithoutFacts"), 1L)
    assertEquals(built.exclusions("institutionsEdgeFactsOnly"), 0L)
    assertEquals(built.exclusions("worksUndated"), 1L)
    assertEquals(built.exclusions("paperSourceOmitted"), 3L)
    assertEquals(built.exclusions("researcherYearCountMismatch.w2016-2020"), 0L)
    assertEquals(built.exclusions("sourceDatasetsRunLevelFallback"), built.units.size.toLong)
    assertEquals(built.rejected, Vector())
    assertEquals(built.chunkedDocuments, 0)
  }

  test("Phase 6 summaries pass through byte-identical") {
    p6Summaries.foreach { s =>
      val u = built.units.find(_.summary.summaryId == s.row.summaryId).get
      assertEquals(Json.canonical(u.summary), Json.canonical(s.row))
      assert(u.sourceRefs.contains(s.ref))
    }
  }

  test(
    "no duplicate (index, subject, window, document type); index and document type per subject"
  ) {
    val slots =
      built.units.map(u => (u.index, u.summary.subjectId, u.summary.windowLabel, u.documentType))
    assertEquals(slots.distinct.size, slots.size)
    val inst = rag(SummarySubjectType.Institution).head
    assertEquals(
      (inst.index, inst.documentType),
      (IndexSchemas.TopicInstitutionSummary, "institution-summary")
    )
    assertEquals(
      rag(SummarySubjectType.Work).map(_.index).distinct,
      Vector(IndexSchemas.PaperAbstract)
    )
  }

  test(
    "every rag record: ss1: recomputes, evidence sorted distinct and resolving to fixture rows, provenance cites both runs"
  ) {
    val known = (nodes.map(_.row.nodeId) ++ (authored ++ coauthoredEdges ++ otherEdges).flatMap(e =>
      Vector(e.row.edgeId) ++ e.row.sourceEvidenceIds ++ e.row.properties.get("authorshipId")
    )).toSet
    built.units.filter(_.summary.templateVersion == "rag-summary-v1").foreach { u =>
      val s = u.summary
      assertEquals(Corpus.summaryId(s), Right(s.summaryId))
      assertEquals(s.evidenceIds, IdEncoding.sortedDistinct(s.evidenceIds))
      s.evidenceIds.foreach(id => assert(known(id), s"$id in ${s.subjectId}"))
      assertEquals(s.provenance.runId, CorpusRun)
      assertEquals(s.provenance.snapshot, "run-00000000-0000-4000-8000-0000000000c9")
      assert(
        s.provenance.upstreamSnapshots
          .exists(_.snapshot == "run-00000000-0000-4000-8000-0000000000e9")
      )
      assertEquals(s.metricsUsed("graphRunId"), GraphRun)
      assert(u.sourceRefs.nonEmpty)
      assertEquals(u.extra.sourceDatasets, Vector("dblp", "openalex"))
    }
  }

  test("works by year and windowed profile text; metadata extras from tables") {
    val a2 = rag(SummarySubjectType.Researcher)
      .find(u => u.summary.subjectId == A && u.summary.windowLabel == "w2016-2020")
      .get
    assert(a2.summary.text.endsWith("Publications by year: 2018: 1; 2019: 1."), a2.summary.text)
    assert(a2.summary.text.contains("Researcher Alice Archer"))
    assertEquals(a2.extra.researcherId, Some(A))
    assertEquals(a2.extra.communityId, Some(Comm2))
    assertEquals(a2.extra.topicIds, Vector(T1))
    assertEquals(a2.extra.institutionIds, Vector(I1))
    assert(a2.sourceRefs.contains(ref("edges/type=authored")))
  }

  test("N-MINOR-5: every exclusion that drops a source record is listed with its ID and reason") {
    val comm1 = if (IdEncoding.compareUtf8(A, B) < 0) A else B
    assertEquals(
      built.excluded.map(e => (e.reason, e.subjectId, e.windowLabel, e.recordId)).toSet,
      Set(
        ("COMMUNITY_BELOW_MIN_SIZE", comm1, "w1985-2015", None),
        ("COMMUNITY_BELOW_MIN_SIZE", F, "w2016-2020", None),
        ("INSTITUTION_WITHOUT_FACTS", I2, "w1985-2026", None),
        ("WORK_UNDATED", Wk4, "w1985-2026", None)
      )
    )
    assertEquals(
      built.excluded.find(_.subjectId == F).map(_.detail),
      Some("community size 1 < 5")
    )
    // One listed record per count of the four dropping exclusion keys.
    val dropping = built.exclusions.collect {
      case (k, n)
          if k.startsWith("communitiesBelowMinSize.") || k == "institutionsWithoutFacts" ||
            k == "worksUndated" || k.startsWith("researcherYearCountMismatch.") =>
        n
    }.sum
    assertEquals(built.excluded.size.toLong, dropping)
  }

  test("works-by-year sum mismatch: no document, counted") {
    val bad = metrics.map(m =>
      if (m.row.researcherId == F && m.row.windowLabel == "w2016-2020")
        m.copy(row = m.row.copy(publicationCount = 2))
      else m
    )
    val b = new CorpusBuilder(tables(metricRows = bad), CorpusRun).build()
    assertEquals(b.exclusions("researcherYearCountMismatch.w2016-2020"), 1L)
    assertEquals(
      b.excluded.filter(_.reason == "RESEARCHER_YEAR_COUNT_MISMATCH"),
      Vector(
        CorpusRejection(
          F,
          "w2016-2020",
          "RESEARCHER_YEAR_COUNT_MISMATCH",
          "dated works 1 != publicationCount 2"
        )
      )
    )
    assert(!b.units.exists(u => u.summary.subjectId == F && u.summary.windowLabel == "w2016-2020"))
  }

  test("O7 O-3: mention evidence that joins no AUTHORED row keeps edge facts only, counted") {
    val unjoined = otherEdges.map(e =>
      if (e.row.edgeType == GraphEdgeType.AffiliatedWith)
        e.copy(row = e.row.copy(sourceEvidenceIds = Vector(am(s"unjoined ${e.row.fromId}"))))
      else e
    )
    val t = tables().copy(edges = authored ++ coauthoredEdges ++ unjoined)
    val b = new CorpusBuilder(t, CorpusRun).build()
    assertEquals(b.exclusions("institutionsEdgeFactsOnly"), 1L)
    val i = b.units.find(_.summary.subjectType == SummarySubjectType.Institution).get
    assert(
      i.summary.text.contains("recorded affiliation for 2 researchers. Researchers: "),
      i.summary.text
    )
    assert(!i.summary.text.contains("Works:"))
    assert(!i.summary.metricsUsed.contains("affiliatedWorks"))
  }

  test("institution: affiliated works through mention evidence; ranking; text") {
    val i = rag(SummarySubjectType.Institution).head
    val (first, second) = if (IdEncoding.compareUtf8(A, B) < 0) (A, B) else (B, A)
    assertEquals(
      i.summary.text,
      s"Institution Northfield University ($I1), country US: recorded affiliation for 2 researchers on 2 works. " +
        s"Researchers: ${Names(first)} ($first); ${Names(second)} ($second). " +
        s"Works: \"Temporal coauthorship networks\" ($Wk2, 2018); \"Graph mining at scale\" ($Wk1, 2010). " +
        s"Topics of these works: Network Science ($T1), 2 works."
    )
  }

  test("paper: venue, authors in position order, topics; source omitted and counted") {
    val w3 = rag(SummarySubjectType.Work).find(_.summary.subjectId == Wk3).get
    assertEquals(
      w3.summary.text,
      s"Work \"Entity resolution for scholars\" ($Wk3, 2019) in window w1985-2026: team size 2, 1 source record. " +
        s"Authors: Frank Fox ($F); Alice Archer ($A). Topics: Data Integration ($T2)."
    )
    assertEquals(w3.extra.source, None)
    assertEquals(w3.extra.year, Some(2019))
    val p6w = built.units.find(_.summary.subjectId == Wk2).get
    assertEquals(p6w.extra.venueId, Some(V1))
  }

  test("determinism: reversed row order and two shards give identical units") {
    val again = new CorpusBuilder(tables(shuffle = true), CorpusRun).build()
    assertEquals(again.units, built.units)
    val shards = (0 until 2).flatMap(i =>
      new CorpusBuilder(tables(), CorpusRun, shard = Some(i -> 2)).build().units
    )
    assertEquals(
      shards.sortBy(u => (u.index, u.summary.summaryId)).map(_.summary.summaryId),
      built.units.sortBy(u => (u.index, u.summary.summaryId)).map(_.summary.summaryId)
    )
  }

  test(
    "MINOR-3: a coauthor edge without jointPublicationCount is skipped and counted, never 0"
  ) {
    assertEquals(built.exclusions("coauthorsWithoutJointCount"), 0L)
    val stripped = coauthoredEdges.map(e =>
      if (Set(e.row.fromId, e.row.toId) == Set(A, F))
        e.copy(row = e.row.copy(properties = e.row.properties - "jointPublicationCount"))
      else e
    )
    val b =
      new CorpusBuilder(tables().copy(edges = authored ++ stripped ++ otherEdges), CorpusRun)
        .build()
    // The A-F edge in w2016-2020 is skipped once for A's profile and once for F's.
    assertEquals(b.exclusions("coauthorsWithoutJointCount"), 2L)
    val a2 = b.units
      .find(u =>
        u.summary.subjectId == A && u.summary.windowLabel == "w2016-2020" &&
          u.summary.templateVersion == "rag-summary-v1"
      )
      .get
    assert(!a2.summary.text.contains(s"Frank Fox ($F)"), a2.summary.text)
    assert(!a2.summary.text.contains("0 joint publications"), a2.summary.text)
    assert(a2.summary.text.contains(s"Bob Baker ($B), 1 joint publication"), a2.summary.text)
  }

  test("NIT-3: paperSourceOmitted counts accepted paper units only") {
    val nfd = nodes.map(n =>
      if (n.row.nodeId == Wk3)
        n.copy(row = n.row.copy(properties = n.row.properties + ("title" -> "Entity résolution")))
      else n
    )
    // A text that needs chunking must be NFC (Chunker.TextNotNfc), so chunk at 120 code points.
    val b = new CorpusBuilder(tables().copy(nodes = nfd), CorpusRun, ChunkPolicy(120, 30)).build()
    // W3's paper summary and one other document that prints W3's title (observed: 2).
    assertEquals(b.exclusions("textNotNfcNotChunked"), 2L)
    assert(!b.units.exists(_.summary.subjectId == Wk3))
    assertEquals(b.exclusions("paperSourceOmitted"), 2L) // W1 (rag) and W2 (Phase 6) only
  }

  test("NIT-4: bridge rows are read in a fixed order whatever the input order") {
    def bm(v: Double, part: String) = Sourced(
      BridgeMetric(
        A,
        1,
        "w2016-2020",
        BridgeMeasure.ParticipationCoefficient,
        v,
        Map(),
        "def",
        Policy,
        prov
      ),
      scholarchain.storage.embedding.SourceRef(s"$Root/graph/bridges/$part.parquet", hex(part))
    )
    val rows = Vector(bm(0.25, "part-00000"), bm(0.5, "part-00001"))
    val fwd = new CorpusBuilder(tables().copy(bridges = rows), CorpusRun).build()
    val rev = new CorpusBuilder(tables().copy(bridges = rows.reverse), CorpusRun).build()
    assertEquals(rev.units, fwd.units)
    val a2 = fwd.units
      .find(u => u.summary.subjectId == A && u.summary.windowLabel == "w2016-2020")
      .get
    assert(a2.summary.text.contains("participation coefficient 0.25"), a2.summary.text)
  }

  test("long texts are chunked; chunks are exact parent substrings") {
    val b = new CorpusBuilder(tables(), CorpusRun, ChunkPolicy(120, 30)).build()
    assert(b.chunkedDocuments > 0)
    b.units.flatMap(u => u.chunks.map(u.summary -> _)).foreach { (s, c) =>
      assertEquals(Corpus.codePointSlice(s.text, c.startChar, c.endChar), Some(c.text))
    }
  }
}
