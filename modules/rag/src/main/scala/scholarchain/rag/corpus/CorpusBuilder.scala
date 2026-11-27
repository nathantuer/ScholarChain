package scholarchain.rag.corpus

import scala.collection.mutable

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.Validation
import scholarchain.rag.templates.RagTemplates
import scholarchain.rag.templates.RagTemplates.*
import scholarchain.storage.embedding.{CorpusUnit, SourceRef, UnitMetadata}
import scholarchain.storage.vectors.IndexSchemas

/**
 * A record the builder could not emit, or an existing source record it did not document, with one
 * reason (never silently dropped). `recordId` is the summary ID when a summary existed (a Phase 6
 * summary, or a rendered document rejected later).
 */
final case class CorpusRejection(
    subjectId: String,
    windowLabel: String,
    reason: String,
    detail: String,
    recordId: Option[String] = None
)

/**
 * The corpus of one build (RAG.md section 1): units sorted by (index, summary ID), counted
 * exclusions (`communitiesBelowMinSize.<window>`, `institutionsWithoutFacts`, `worksUndated`,
 * `paperSourceOmitted`, `researcherYearCountMismatch.<window>`, `textNotNfcNotChunked`,
 * `sourceDatasetsRunLevelFallback`), rejections, chunked documents and the longest text. `excluded`
 * (review R-P8-2 N-MINOR-5) lists, per subject, the exclusions that leave an existing source record
 * without a document (`COMMUNITY_BELOW_MIN_SIZE`, `RESEARCHER_YEAR_COUNT_MISMATCH`, `WORK_UNDATED`,
 * `INSTITUTION_WITHOUT_FACTS`); each matches one count of the corresponding exclusion key.
 * Exclusions that only omit a fact (`coauthorsWithoutJointCount`, `institutionsEdgeFactsOnly`,
 * `paperSourceOmitted`, `sourceDatasetsRunLevelFallback`) drop nothing and stay counts;
 * `textNotNfcNotChunked` is also a rejection.
 */
final case class CorpusBuild(
    units: Vector[CorpusUnit],
    exclusions: Map[String, Long],
    rejected: Vector[CorpusRejection],
    chunkedDocuments: Int,
    longestTextCodePoints: Int,
    excluded: Vector[CorpusRejection] = Vector()
)

/**
 * The corpus builder (RAG.md sections 1, 2, 3; rulings O7, O9, O10). Phase 6 summaries pass through
 * byte-identical; rag renders `rag-summary-v1` documents only for windowed researcher profiles,
 * non-headline communities of size >= 5, compact summaries of dated works without a Phase 6
 * summary, and institutions with at least one `AFFILIATED_WITH` edge. There is never more than one
 * document per (index, subject, window, document type). Pure and deterministic: equal tables (in
 * any row order) give equal units.
 */
final class CorpusBuilder(
    t: GraphTables,
    corpusRunId: String,
    policy: ChunkPolicy = ChunkPolicy(),
    shard: Option[(Int, Int)] = None
) {

  private val exclusions = mutable.TreeMap.empty[String, Long]
  Vector(
    "institutionsWithoutFacts",
    "institutionsEdgeFactsOnly",
    "worksUndated",
    "paperSourceOmitted",
    "coauthorsWithoutJointCount",
    "textNotNfcNotChunked",
    "sourceDatasetsRunLevelFallback",
    "phase6SummaryRepeats"
  ).foreach(k => exclusions(k) = 0L)
  t.windows.foreach { w =>
    exclusions(s"communitiesBelowMinSize.${w.label}") = 0L
    if (w != t.headline) exclusions(s"researcherYearCountMismatch.${w.label}") = 0L
  }
  private def count(k: String, n: Long = 1L): Unit = exclusions(k) = exclusions.getOrElse(k, 0L) + n
  private val rejected = Vector.newBuilder[CorpusRejection]
  private val excluded = Vector.newBuilder[CorpusRejection]
  private def exclude(subjectId: String, window: String, reason: String, detail: String): Unit =
    excluded += CorpusRejection(subjectId, window, reason, detail)

  private def sortedBy[A](xs: Iterable[Sourced[A]])(key: A => String): Vector[Sourced[A]] =
    xs.toVector.sortWith((a, b) =>
      val c = IdEncoding.compareUtf8(key(a.row), key(b.row))
      if (c != 0) c < 0 else IdEncoding.compareUtf8(a.ref.path, b.ref.path) < 0
    )

  // ---- Indexes over the tables (every collection sorted, so iteration order never matters).
  private val nodes: Map[String, Sourced[GraphNode]] =
    sortedBy(t.nodes)(_.nodeId).groupBy(_.row.nodeId).view.mapValues(_.head).toMap
  private val edges: Vector[Sourced[GraphEdge]] = sortedBy(t.edges)(_.edgeId)
  private def edgesOf(tp: GraphEdgeType) = edges.filter(_.row.edgeType == tp)
  private val authored = edgesOf(GraphEdgeType.Authored)
  private val authoredByResearcher = authored.groupBy(_.row.fromId)
  private val authoredByWork = authored.groupBy(_.row.toId)
  private val authoredByMention: Map[String, Vector[Sourced[GraphEdge]]] =
    authored.flatMap(e => e.row.properties.get("mentionId").map(_ -> e)).groupMap(_._1)(_._2)
  private val hasTopicByWork = edgesOf(GraphEdgeType.HasTopic).groupBy(_.row.fromId)
  private val publishedInByWork = edgesOf(GraphEdgeType.PublishedIn).groupBy(_.row.fromId)
  private val affiliated = edgesOf(GraphEdgeType.AffiliatedWith)
  private val affiliatedByInstitution = affiliated.groupBy(_.row.toId)
  private val affiliatedByResearcher = affiliated.groupBy(_.row.fromId)
  private val coauthoredByWindow = edgesOf(GraphEdgeType.CoauthoredWith)
    .groupBy(_.row.properties.getOrElse("windowLabel", ""))
  private def byWindowResearcher[A](xs: Vector[Sourced[A]])(w: A => String, r: A => String) =
    xs.groupBy(x => (w(x.row), r(x.row))).view.mapValues(_.minBy(_.ref.path)).toMap
  private val metrics =
    byWindowResearcher(t.metrics)(_.windowLabel, _.researcherId)
  private val components = byWindowResearcher(t.components)(_.windowLabel, _.researcherId)
  private val communities = byWindowResearcher(t.communities)(_.windowLabel, _.researcherId)
  // Review R-P8 NIT-4: bridge rows sorted (measure, source file) before grouping, so the row a
  // measure is read from never depends on input order.
  private val bridges = t.bridges.toVector
    .sortWith((a, b) =>
      val c = IdEncoding.compareUtf8(a.row.measure.toString, b.row.measure.toString)
      if (c != 0) c < 0 else IdEncoding.compareUtf8(a.ref.path, b.ref.path) < 0
    )
    .groupBy(b => (b.row.windowLabel, b.row.researcherId))
  private val crossByWindow = t.crossEdges.groupBy(_.row.windowLabel)
  private val pathsById = t.paths.groupBy(_.row.pathId).view.mapValues(_.minBy(_.ref.path)).toMap

  private def name(id: String, refs: Refs): String =
    nodes.get(id).fold(id) { n => refs += n.ref; n.row.label }
  private def prop(id: String, k: String): Option[String] =
    nodes.get(id).flatMap(_.row.properties.get(k))
  private def workYear(id: String): Option[Int] = prop(id, "year").flatMap(_.toIntOption)

  private type Refs = mutable.Set[SourceRef]
  private def newRefs: Refs = mutable.Set.empty[SourceRef]

  private def inShard(subjectId: String): Boolean = shard.forall { (i, n) =>
    val h = IdEncoding.sha256Hex(subjectId.getBytes("UTF-8")).take(8)
    java.lang.Long.parseLong(h, 16) % n == i
  }

  // ---- Shared facts.

  /** Topics of works (by topic ID, at most 5) and their `HAS_TOPIC` edge IDs. */
  private def topicsOfWorks(
      works: Vector[String],
      refs: Refs
  ): (Vector[TopicRef], Vector[String]) = {
    val es = works.flatMap(w => hasTopicByWork.getOrElse(w, Vector()))
    val ids = IdEncoding.sortedDistinct(es.map(_.row.toId)).take(MaxTopics)
    val used = es.filter(e => ids.contains(e.row.toId))
    used.foreach(e => refs += e.ref)
    (ids.map(id => TopicRef(id, name(id, refs))), used.map(_.row.edgeId))
  }

  /** At most 3 institutions of a researcher, by distinct `am1:` evidence count, ties ID. */
  private def institutionsOf(r: String, refs: Refs): Vector[String] = {
    val es = affiliatedByResearcher.getOrElse(r, Vector())
    val ranked = es
      .groupBy(_.row.toId)
      .toVector
      .map((i, xs) => (i, xs.flatMap(_.row.sourceEvidenceIds).distinct.size, xs))
      .sortWith((a, b) => if (a._2 != b._2) a._2 > b._2 else IdEncoding.compareUtf8(a._1, b._1) < 0)
      .take(IndexSchemas.MaxInstitutionIds)
    ranked.foreach(_._3.foreach(e => refs += e.ref))
    IdEncoding.sortedDistinct(ranked.map(_._1))
  }

  /**
   * Top coauthors of `r` in window `w`. An edge without a readable `jointPublicationCount` is
   * skipped and counted (`coauthorsWithoutJointCount`, once per researcher profile that would list
   * it), never printed as 0 (review R-P8 MINOR-3).
   */
  private def coauthorsOf(w: String, r: String, refs: Refs): Vector[Coauthor] =
    coauthoredByWindow
      .getOrElse(w, Vector())
      .filter(e => e.row.fromId == r || e.row.toId == r)
      .flatMap { e =>
        val x = if (e.row.fromId == r) e.row.toId else e.row.fromId
        e.row.properties.get("jointPublicationCount").flatMap(_.toLongOption) match {
          case Some(n) => Some((e, x, n))
          case None => count("coauthorsWithoutJointCount"); None
        }
      }
      .sortWith((a, b) => if (a._3 != b._3) a._3 > b._3 else IdEncoding.compareUtf8(a._2, b._2) < 0)
      .take(TopCoauthors)
      .map { (e, x, joint) =>
        refs += e.ref
        val p = e.row.properties
        Coauthor(
          x,
          name(x, refs),
          joint,
          p.get("firstCollaborationYear").flatMap(_.toIntOption),
          p.get("lastCollaborationYear").flatMap(_.toIntOption),
          e.row.edgeId,
          e.row.sourceEvidenceIds.headOption
        )
      }

  private def authorshipsOf(r: String, work: String, refs: Refs): Vector[String] = {
    val es = authoredByResearcher.getOrElse(r, Vector()).filter(_.row.toId == work)
    es.foreach(e => refs += e.ref)
    IdEncoding.sortedDistinct(es.flatMap(_.row.properties.get("authorshipId")))
  }

  private def repWorks(m: ResearcherMetricsV2, refs: Refs): Vector[WorkRef] =
    IdEncoding
      .sortedDistinct(m.maxTeamWorkIds.take(RepresentativeWorks))
      .map { w =>
        nodes.get(w).foreach(n => refs += n.ref)
        WorkRef(w, prop(w, "title"), workYear(w), authorshipsOf(m.researcherId, w, refs))
      }

  // ---- Summary records and units.

  private val graphSnapshot = RunIds.snapshotLabel(t.graphRunId).getOrElse(t.graphRunId)
  private val corpusSnapshot = RunIds.snapshotLabel(corpusRunId).getOrElse(corpusRunId)

  private def datasetsOf(ids: Vector[String]): Vector[String] =
    IdEncoding.sortedDistinct(ids.flatMap { id =>
      if (id.startsWith("ds1:"))
        id.split(':').lift(1).flatMap(SourceType.fromManifestKey).map(_.manifestKey)
      else None
    })

  private val runDatasets: Vector[String] = {
    val ds = datasetsOf(t.provenance.sourceRecordIds)
    if (ds.nonEmpty) ds else Vector(t.provenance.sourceType.manifestKey)
  }

  /** MINOR-4: the unit's own provenance datasets, else the run's (counted). */
  private def sourceDatasets(s: SemanticSummary): Vector[String] = {
    val own = datasetsOf(s.provenance.sourceRecordIds)
    if (own.nonEmpty) own
    else { count("sourceDatasetsRunLevelFallback"); runDatasets }
  }

  private def ragSummary(
      tpe: SummarySubjectType,
      subjectId: String,
      w: TimeWindow,
      r: Rendered
  ): Option[SemanticSummary] = {
    val ev = IdEncoding.sortedDistinct(r.evidence)
    StableIds.semanticSummary(
      tpe,
      subjectId,
      w.startYear,
      w.endYear,
      RagTemplates.TemplateVersion,
      IdEncoding.textHash(r.text),
      ev
    ) match {
      case Left(e) =>
        rejected += CorpusRejection(subjectId, w.label, "INVALID_RECORD", e.take(300)); None
      case Right(id) =>
        val s = SemanticSummary(
          summaryId = id,
          schemaVersion = SchemaVersions.Current,
          windowLabel = w.label,
          subjectType = tpe,
          subjectId = subjectId,
          text = r.text,
          textRef = None,
          evidenceIds = ev,
          metricsUsed = r.metrics ++ Map(
            "graphRunId" -> t.graphRunId,
            "templateVersion" -> RagTemplates.TemplateVersion
          ),
          templateVersion = RagTemplates.TemplateVersion,
          policyVersion = t.policyVersion,
          provenance = Provenance(
            sourceType = SourceType.ScholarChain,
            snapshot = corpusSnapshot,
            sourceRecordIds = ev,
            runId = corpusRunId,
            schemaVersion = SchemaVersions.Current,
            upstreamSnapshots = (SnapshotRef(SourceType.ScholarChain, graphSnapshot) +:
              t.provenance.upstreamSnapshots).distinct,
            policyVersion = Some(t.policyVersion)
          )
        )
        Validation.validate(s) match {
          case Left(es) =>
            rejected += CorpusRejection(
              subjectId,
              w.label,
              "INVALID_RECORD",
              es.map(_.toString).mkString("; ").take(300),
              Some(id)
            )
            None
          case Right(_) => Some(s)
        }
    }
  }

  private def indexOf(s: SummarySubjectType): (String, String) = s match {
    case SummarySubjectType.Researcher => IndexSchemas.ResearcherProfile -> "researcher-profile"
    case SummarySubjectType.Community =>
      IndexSchemas.CollaborationCommunity -> "collaboration-community"
    case SummarySubjectType.Path => IndexSchemas.CollaborationPath -> "collaboration-path"
    case SummarySubjectType.Work => IndexSchemas.PaperAbstract -> "paper-abstract"
    case SummarySubjectType.Topic => IndexSchemas.TopicInstitutionSummary -> "topic-summary"
    case SummarySubjectType.Institution =>
      IndexSchemas.TopicInstitutionSummary -> "institution-summary"
  }

  private val longest = mutable.ArrayBuffer(0)
  private var chunked = 0

  private def unitOf(s: SemanticSummary, extra: UnitMetadata, refs: Refs): Option[CorpusUnit] = {
    longest(0) = math.max(longest(0), Chunker.codePoints(s.text))
    Chunker.chunks(s, policy) match {
      case Left(code) =>
        count("textNotNfcNotChunked")
        rejected += CorpusRejection(
          s.subjectId,
          s.windowLabel,
          code,
          "text is not NFC",
          Some(s.summaryId)
        )
        None
      case Right(cs) =>
        if (cs.nonEmpty) chunked += 1
        val (ix, dt) = indexOf(s.subjectType)
        Some(
          CorpusUnit(
            s,
            ix,
            dt,
            extra,
            cs,
            refs.toVector.distinct.sortWith((a, b) => IdEncoding.compareUtf8(a.path, b.path) < 0)
          )
        )
    }
  }

  // ---- 1.1 Windowed researcher profiles.

  private def researcherUnits(w: TimeWindow): Vector[CorpusUnit] =
    metrics.toVector
      .collect { case ((wl, r), m) if wl == w.label && inShard(r) => m }
      .sortWith((a, b) => IdEncoding.compareUtf8(a.row.researcherId, b.row.researcherId) < 0)
      .flatMap { sm =>
        val m = sm.row
        val r = m.researcherId
        val refs = newRefs
        refs += sm.ref
        val works = repWorks(m, refs)
        val (topics, topicEdges) = topicsOfWorks(works.map(_.id), refs)
        val dated = authoredByResearcher
          .getOrElse(r, Vector())
          .flatMap(e => workYear(e.row.toId).filter(w.contains).map(y => (y, e)))
        val byYear = dated
          .groupBy(_._1)
          .toVector
          .sortBy(_._1)
          .map((y, xs) => YearCount(y, xs.map(_._2.row.toId).distinct.size.toLong))
        if (byYear.map(_.works).sum != m.publicationCount) {
          count(s"researcherYearCountMismatch.${w.label}")
          exclude(
            r,
            w.label,
            "RESEARCHER_YEAR_COUNT_MISMATCH",
            s"dated works ${byYear.map(_.works).sum} != publicationCount ${m.publicationCount}"
          )
          None
        } else {
          dated.foreach((_, e) => refs += e.ref)
          dated.foreach((_, e) => nodes.get(e.row.toId).foreach(n => refs += n.ref))
          val comp = components.get((w.label, r))
          comp.foreach(c => refs += c.ref)
          val comm = communities.get((w.label, r))
          comm.foreach(c => refs += c.ref)
          val bs = bridges.getOrElse((w.label, r), Vector())
          bs.foreach(b => refs += b.ref)
          def bridge(x: BridgeMeasure) = bs.find(_.row.measure == x).map(_.row.value)
          val f = ResearcherWindowFacts(
            id = r,
            name = name(r, refs),
            window = w,
            publications = m.publicationCount,
            coauthors = m.distinctCoauthorCount,
            occurrences = m.totalCoauthorOccurrences,
            average = m.averageCoauthorsPerPaper,
            maxTeam = m.maximumCoauthorsOnOnePaper,
            weightedDegree = m.weightedDegree,
            identityStatus = m.identityStatus.wire,
            ambiguousLinks = m.ambiguousCoauthorLinks,
            componentId = m.componentId,
            componentSize = comp.map(_.row.componentSize),
            communityId = m.communityId,
            communitySize =
              comm.filter(c => m.communityId.contains(c.row.communityId)).map(_.row.communitySize),
            participation = bridge(BridgeMeasure.ParticipationCoefficient),
            communitiesConnected = bridge(BridgeMeasure.CommunitiesConnected),
            crossDegree = bridge(BridgeMeasure.CrossCommunityDegree),
            coreness = m.coreness,
            topCoauthors = coauthorsOf(w.label, r, refs),
            works = works,
            topics = topics,
            topicEdgeIds = topicEdges,
            worksByYear = byYear,
            worksByYearAuthorships =
              IdEncoding.sortedDistinct(dated.flatMap(_._2.row.properties.get("authorshipId")))
          )
          ragSummary(SummarySubjectType.Researcher, r, w, RagTemplates.researcher(f)).flatMap { s =>
            unitOf(
              s,
              UnitMetadata(
                sourceDatasets(s),
                researcherId = Some(r),
                communityId = m.communityId,
                topicIds = IdEncoding.sortedDistinct(topics.map(_.id)),
                institutionIds = institutionsOf(r, refs)
              ),
              refs
            )
          }
        }
      }

  // ---- 1.2 Communities (every window counted; rag renders non-headline ones of size >= 5).

  private def communityUnits(w: TimeWindow): Vector[CorpusUnit] = {
    val groups = communities.toVector
      .collect { case ((wl, _), c) if wl == w.label => c }
      .groupBy(_.row.communityId)
      .toVector
      .sortWith((a, b) => IdEncoding.compareUtf8(a._1, b._1) < 0)
    val (big, small) = groups.partition(_._2.head.row.communitySize >= MinCommunitySize)
    count(s"communitiesBelowMinSize.${w.label}", small.size.toLong)
    small.foreach { (id, rows) =>
      exclude(
        id,
        w.label,
        "COMMUNITY_BELOW_MIN_SIZE",
        s"community size ${rows.head.row.communitySize} < $MinCommunitySize"
      )
    }
    if (w == t.headline) Vector()
    else
      big.filter(g => inShard(g._1)).flatMap { (id, rows) =>
        val refs = newRefs
        rows.foreach(r => refs += r.ref)
        val members = rows
          .map { c =>
            val wd = metrics.get((w.label, c.row.researcherId))
            wd.foreach(x => refs += x.ref)
            Member(c.row.researcherId, name(c.row.researcherId, refs), wd.map(_.row.weightedDegree))
          }
          .sortWith((a, b) =>
            (a.weightedDegree, b.weightedDegree) match {
              case (Some(x), Some(y)) if x != y => x > y
              case (Some(_), None) => true
              case (None, Some(_)) => false
              case _ => IdEncoding.compareUtf8(a.id, b.id) < 0
            }
          )
          .take(TopMembers)
        val cross = crossByWindow
          .getOrElse(w.label, Vector())
          .filter(x => x.row.communityA == id || x.row.communityB == id)
        cross.foreach(x => refs += x.ref)
        val partners = IdEncoding
          .sortedDistinct(
            cross.map(x => if (x.row.communityA == id) x.row.communityB else x.row.communityA)
          )
          .take(AggregateEvidenceLimit)
        val f = CommunityFacts(
          id,
          w,
          rows.head.row.communitySize,
          members,
          cross.size.toLong,
          cross.map(_.row.jointPublicationCount).sum,
          partners
        )
        ragSummary(SummarySubjectType.Community, id, w, RagTemplates.community(f))
          .flatMap(s => unitOf(s, UnitMetadata(sourceDatasets(s), communityId = Some(id)), refs))
      }
  }

  // ---- 1.4 Compact paper summaries.

  private def venueOf(work: String, refs: Refs): Option[VenueRef] =
    publishedInByWork.getOrElse(work, Vector()).headOption.map { e =>
      refs += e.ref
      val v = e.row.toId
      VenueRef(v, prop(v, "name").getOrElse(name(v, refs)), prop(v, "venueType"), e.row.edgeId)
    }

  private def paperTopics(work: String, refs: Refs): Vector[(String, String)] =
    hasTopicByWork
      .getOrElse(work, Vector())
      .map(e => (e.row.toId, e.row.properties.get("score").flatMap(_.toDoubleOption), e))
      .sortWith((a, b) =>
        (a._2, b._2) match {
          case (Some(x), Some(y)) if x != y => x > y
          case (Some(_), None) => true
          case (None, Some(_)) => false
          case _ => IdEncoding.compareUtf8(a._1, b._1) < 0
        }
      )
      .distinctBy(_._1)
      .take(MaxTopics)
      .map { (id, _, e) => refs += e.ref; id -> e.row.edgeId }

  private def paperUnits(p6Works: Set[String]): Vector[CorpusUnit] =
    nodes.values.toVector
      .filter(_.row.nodeType == GraphNodeType.Work)
      .sortWith((a, b) => IdEncoding.compareUtf8(a.row.nodeId, b.row.nodeId) < 0)
      .flatMap { n =>
        val id = n.row.nodeId
        workYear(id) match {
          case None =>
            count("worksUndated")
            exclude(id, t.headline.label, "WORK_UNDATED", "the work node has no year")
            None
          case Some(_) if p6Works(id) || !inShard(id) => None
          case Some(year) =>
            val refs = newRefs
            refs += n.ref
            val topics = paperTopics(id, refs)
            val authorRows = authoredByWork.getOrElse(id, Vector())
            authorRows.foreach(e => refs += e.ref)
            val byResearcher = authorRows
              .groupBy(_.row.fromId)
              .toVector
              .map((r, es) =>
                (
                  r,
                  es.flatMap(_.row.properties.get("position").flatMap(_.toIntOption)).minOption,
                  es
                )
              )
              .sortWith((a, b) =>
                (a._2, b._2) match {
                  case (Some(x), Some(y)) if x != y => x < y
                  case (Some(_), None) => true
                  case (None, Some(_)) => false
                  case _ => IdEncoding.compareUtf8(a._1, b._1) < 0
                }
              )
            val authors = byResearcher.take(MaxAuthors).map { (r, _, es) =>
              Author(
                r,
                name(r, refs),
                IdEncoding.sortedDistinct(es.flatMap(_.row.properties.get("authorshipId")))
              )
            }
            val f = PaperFacts(
              id = id,
              window = t.headline,
              title = n.row.properties.get("title"),
              year = year,
              teamSize = n.row.properties.get("teamSize").flatMap(_.toIntOption),
              sourceWorkCount = n.row.properties.get("sourceWorkCount").flatMap(_.toIntOption),
              venue = venueOf(id, refs),
              topics = topics.map((tid, _) => TopicRef(tid, name(tid, refs))),
              topicEdgeIds = topics.map(_._2),
              authors = authors,
              authorCount = byResearcher.size.toLong
            )
            // NIT-3: counted only for a paper unit that is accepted.
            ragSummary(SummarySubjectType.Work, id, t.headline, RagTemplates.paper(f))
              .flatMap(s =>
                unitOf(s, paperExtra(sourceDatasets(s), id, year, f.venue, topics.map(_._1)), refs)
              )
              .map { u => count("paperSourceOmitted"); u }
        }
      }

  private def paperExtra(
      ds: Vector[String],
      id: String,
      year: Int,
      venue: Option[VenueRef],
      topics: Vector[String]
  ): UnitMetadata =
    UnitMetadata(
      ds,
      workId = Some(id),
      year = Some(year),
      venueId = venue.map(_.id),
      venueEdgeId = venue.map(_.edgeId),
      topicIds = IdEncoding.sortedDistinct(topics)
    )

  // ---- 1.5 Institutions.

  private def institutionUnits(): Vector[CorpusUnit] =
    nodes.values.toVector
      .filter(_.row.nodeType == GraphNodeType.Institution)
      .sortWith((a, b) => IdEncoding.compareUtf8(a.row.nodeId, b.row.nodeId) < 0)
      .flatMap { n =>
        val id = n.row.nodeId
        val es = affiliatedByInstitution.getOrElse(id, Vector())
        if (es.isEmpty) {
          count("institutionsWithoutFacts")
          exclude(id, t.headline.label, "INSTITUTION_WITHOUT_FACTS", "no AFFILIATED_WITH edge")
          None
        } else if (!inShard(id)) None
        else {
          val refs = newRefs
          refs += n.ref
          es.foreach(e => refs += e.ref)
          // Affiliated works: AUTHORED rows whose mentionId is in an edge's sourceEvidenceIds.
          val perEdge = es.map { e =>
            val au = e.row.sourceEvidenceIds.flatMap(m => authoredByMention.getOrElse(m, Vector()))
            au.foreach(a => refs += a.ref)
            (e, au)
          }
          val allAu = perEdge.flatMap(_._2).distinctBy(_.row.edgeId)
          val workIds = IdEncoding.sortedDistinct(allAu.map(_.row.toId))
          // O7 O-3: an institution whose mention evidence joins no AUTHORED row keeps edge facts only.
          if (workIds.isEmpty) count("institutionsEdgeFactsOnly")
          val researchers = perEdge
            .groupBy(_._1.row.fromId)
            .toVector
            .map((r, xs) =>
              (r, xs.flatMap(_._2.map(_.row.toId)).distinct.size.toLong, xs.head._1.row.edgeId)
            )
            .sortWith((a, b) =>
              if (a._2 != b._2) a._2 > b._2 else IdEncoding.compareUtf8(a._1, b._1) < 0
            )
          val listedWorks = workIds
            .map(w => (w, workYear(w)))
            .sortWith((a, b) =>
              (a._2, b._2) match {
                case (Some(x), Some(y)) if x != y => x > y
                case (Some(_), None) => true
                case (None, Some(_)) => false
                case _ => IdEncoding.compareUtf8(a._1, b._1) < 0
              }
            )
            .take(InstitutionWorks)
            .map { (w, y) =>
              nodes.get(w).foreach(x => refs += x.ref)
              val aus = allAu.filter(_.row.toId == w).flatMap(_.row.properties.get("authorshipId"))
              WorkRef(w, prop(w, "title"), y, IdEncoding.sortedDistinct(aus))
            }
          val topicRows = workIds.flatMap(w => hasTopicByWork.getOrElse(w, Vector()))
          val topicCounts = topicRows
            .groupBy(_.row.toId)
            .toVector
            .map((tp, xs) => (tp, xs.map(_.row.fromId).distinct.size.toLong, xs))
            .sortWith((a, b) =>
              if (a._2 != b._2) a._2 > b._2 else IdEncoding.compareUtf8(a._1, b._1) < 0
            )
            .take(InstitutionTopics)
          topicCounts.foreach(_._3.foreach(e => refs += e.ref))
          val listedWorkIds = listedWorks.map(_.id).toSet
          val f = InstitutionFacts(
            id = id,
            window = t.headline,
            name = n.row.properties.getOrElse("name", n.row.label),
            countryCode = n.row.properties.get("countryCode").filter(_.nonEmpty),
            researcherCount = researchers.size.toLong,
            researchers = researchers
              .take(InstitutionResearchers)
              .map((r, k, e) => AffiliatedResearcher(r, name(r, refs), k, e)),
            allEdgeIds = es.map(_.row.edgeId) ++ researchers.map(_._1),
            workCount = workIds.size.toLong,
            works = listedWorks,
            allWorkEvidence = workIds ++ allAu.flatMap(_.row.properties.get("authorshipId")),
            topics = topicCounts.map((tp, k, _) => TopicCount(tp, name(tp, refs), k)),
            topicEdgeIds =
              topicCounts.flatMap(_._3.filter(e => listedWorkIds(e.row.fromId)).map(_.row.edgeId))
          )
          ragSummary(SummarySubjectType.Institution, id, t.headline, RagTemplates.institution(f))
            .flatMap(s => unitOf(s, UnitMetadata(sourceDatasets(s)), refs))
        }
      }

  // ---- 1.6 Phase 6 summaries, unchanged.

  /**
   * Phase 6 summaries, one per summary ID (review R-P11-1D NIT-5). Repeats with identical content
   * are kept once and counted (`phase6SummaryRepeats`); repeats whose content differs are a
   * conflict: every copy is rejected (`PHASE6_SUMMARY_CONFLICT`) and none becomes a unit.
   */
  private def phase6Summaries(): Vector[Sourced[SemanticSummary]] = {
    val sorted = sortedBy(t.summaries)(_.summaryId)
    val byId = sorted.groupBy(_.row.summaryId)
    sorted.map(_.row.summaryId).distinct.flatMap { id =>
      val copies = byId(id)
      val head = copies.head
      if (!inShard(head.row.subjectId)) None
      else if (copies.forall(_.row == head.row)) {
        if (copies.size > 1) count("phase6SummaryRepeats", (copies.size - 1).toLong)
        Some(head)
      } else {
        copies.foreach(c =>
          rejected += CorpusRejection(
            c.row.subjectId,
            c.row.windowLabel,
            "PHASE6_SUMMARY_CONFLICT",
            s"${copies.size} Phase 6 summaries share this summary ID with different content",
            Some(id)
          )
        )
        None
      }
    }
  }

  private def phase6Units(): Vector[CorpusUnit] =
    phase6Summaries()
      .flatMap { ss =>
        val s = ss.row
        val refs = newRefs
        refs += ss.ref
        val ds = sourceDatasets(s)
        val extra = s.subjectType match {
          case SummarySubjectType.Researcher =>
            val m = metrics.get((s.windowLabel, s.subjectId))
            m.foreach(x => refs += x.ref)
            val works = m.toVector.flatMap(x => repWorks(x.row, refs))
            val (topics, _) = topicsOfWorks(works.map(_.id), refs)
            UnitMetadata(
              ds,
              researcherId = Some(s.subjectId),
              communityId = m.flatMap(_.row.communityId),
              topicIds = IdEncoding.sortedDistinct(topics.map(_.id)),
              institutionIds = institutionsOf(s.subjectId, refs)
            )
          case SummarySubjectType.Community => UnitMetadata(ds, communityId = Some(s.subjectId))
          case SummarySubjectType.Path =>
            val p = pathsById.get(s.subjectId)
            p.foreach(x => refs += x.ref)
            UnitMetadata(
              ds,
              startResearcherId = p.map(_.row.sourceResearcherId),
              endResearcherId = p.map(_.row.targetResearcherId),
              pathLength = p.flatMap(_.row.hops)
            )
          case SummarySubjectType.Work =>
            nodes.get(s.subjectId).foreach(n => refs += n.ref)
            paperExtra(
              ds,
              s.subjectId,
              workYear(s.subjectId).getOrElse(0),
              venueOf(s.subjectId, refs),
              paperTopics(s.subjectId, refs).map(_._1)
            ).copy(year = workYear(s.subjectId))
          case _ => UnitMetadata(ds)
        }
        val u = unitOf(s, extra, refs)
        if (u.isDefined && s.subjectType == SummarySubjectType.Work) count("paperSourceOmitted")
        u
      }

  /** Builds the corpus. Call once per builder. */
  def build(): CorpusBuild = {
    val p6 = phase6Units()
    val p6Works = t.summaries.collect {
      case s if s.row.subjectType == SummarySubjectType.Work => s.row.subjectId
    }.toSet
    val rag = t.windows.filter(_ != t.headline).flatMap(researcherUnits) ++
      t.windows.flatMap(communityUnits) ++ paperUnits(p6Works) ++ institutionUnits()
    val all = p6 ++ rag
    // At most one document per (index, subject, window, document type).
    val bySlot =
      all.groupBy(u => (u.index, u.summary.subjectId, u.summary.windowLabel, u.documentType))
    val dupSlots = bySlot.filter(_._2.size > 1).keySet
    dupSlots.toVector.sortBy(_.toString).foreach { k =>
      bySlot(k).foreach(u =>
        rejected += CorpusRejection(
          u.summary.subjectId,
          u.summary.windowLabel,
          "CORPUS_DUPLICATE_SUBJECT",
          s"${bySlot(k).size} documents for one slot of ${u.index}",
          Some(u.summary.summaryId)
        )
      )
    }
    val units = all
      .filterNot(u =>
        dupSlots((u.index, u.summary.subjectId, u.summary.windowLabel, u.documentType))
      )
      .sortWith((a, b) =>
        val c = IdEncoding.compareUtf8(a.index, b.index)
        if (c != 0) c < 0 else IdEncoding.compareUtf8(a.summary.summaryId, b.summary.summaryId) < 0
      )
    CorpusBuild(
      units,
      exclusions.toMap,
      rejected.result(),
      chunked,
      longest(0),
      excluded.result()
    )
  }
}
