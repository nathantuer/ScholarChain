package scholarchain.rag.runtime

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.json.{Json, RankingEvidence}
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import upickle.default.ReadWriter

/*
 * Evidence records, facts and the bounded bundle (RAG.md section 13.5). Every deterministic
 * evidence item carries the stored record it was read from in its `text` (an `EvidencePayload`,
 * canonical line JSON), so the verifier re-derives the facts from the content itself; a RANKING
 * item carries the core `RankingRecord` (core `RankingEvidence`).
 */

/** A coauthor edge read from Neptune (Q1 or Q2): the pair in canonical order. */
final case class CoauthorEdgeRead(
    researcherA: String,
    researcherB: String,
    windowLabel: String,
    graphEdgeId: String,
    coauthorEdgeId: String,
    jointPublicationCount: Long,
    firstYear: Long,
    lastYear: Long,
    supportingWorkIds: Vector[String],
    supportingWorksRef: Option[String]
) derives ReadWriter

/**
 * A coauthor edge as the Q1 neighbour listing returns it: the pair in canonical order and the
 * edge's counts, without its supporting works (the listing does not read them). Review R-P11-1D
 * MINOR-2: it is its own record type with its own source URN
 * (`neptune:<run>:edge-listing:<graphEdgeId>`), so its evidence ID never collides with the Q2
 * [[CoauthorEdgeRead]] of the same edge, and it never states an empty supporting-work list.
 */
final case class CoauthorEdgeListingRead(
    researcherA: String,
    researcherB: String,
    windowLabel: String,
    graphEdgeId: String,
    coauthorEdgeId: String,
    jointPublicationCount: Long,
    firstYear: Long,
    lastYear: Long
) derives ReadWriter

/** A path read with the bounded Q3 template (no precomputed `PathEvidence` existed). */
final case class PathRead(
    windowLabel: String,
    sourceResearcherId: String,
    targetResearcherId: String,
    researcherIds: Vector[String],
    edgeIds: Vector[String],
    hops: Int,
    maxHops: Int
) derives ReadWriter

/** A work with its total author count (W2); `authorCount` is the author list size, not M_r. */
final case class WorkRead(
    workId: String,
    title: Option[String],
    year: Option[Long],
    authorCount: Option[Long]
) derives ReadWriter

/** An entity link that resolved a mention (EntityLinkCache `name:` key). */
final case class IdentityLinkRead(
    mention: String,
    lookupKey: String,
    researcherId: String,
    displayName: String,
    identityStatus: String,
    linkKind: String,
    linkEvidenceIds: Vector[String]
) derives ReadWriter

/** One `AFFILIATED_WITH` edge of a researcher (A1). */
final case class AffiliationRead(
    researcherId: String,
    institutionId: String,
    name: Option[String],
    graphEdgeId: String
) derives ReadWriter

/**
 * The `text` of a deterministic, non-RANKING evidence item: the stored record (core codec or one of
 * the read types above) with the graph run it was read from.
 */
final case class EvidencePayload(
    payload: String,
    graphRunId: String,
    recordType: String,
    record: ujson.Value
) derives ReadWriter

object EvidencePayload {
  val Version: String = "rag-evidence-v1"

  def of[A: ReadWriter](graphRunId: String, recordType: String, a: A): EvidencePayload =
    EvidencePayload(Version, graphRunId, recordType, ujson.read(Json.canonicalLine(a)))
}

/**
 * One relationship an evidence item states, keyed like a claim assertion: predicate, subject,
 * object, measure, window, and the canonical value (CONTRACTS.md section 5.17).
 */
final case class Fact(
    predicate: ClaimPredicate,
    subjectId: String,
    objectId: Option[String],
    measure: Option[String],
    windowLabel: Option[String],
    value: String
) {
  def key: (ClaimPredicate, String, Option[String], Option[String], Option[String]) =
    (predicate, subjectId, objectId, measure, windowLabel)
}

/**
 * Derives facts from an item's stored content (never from a caller's description), checking that
 * the content is of the expected graph run. The verifier and the synthesizers both use it; the
 * verifier calls it on the bundle item itself.
 */
object EvidenceFacts {

  private def int(n: Long): String = n.toString
  private def dec(d: Double): Option[String] = ClaimValues.decimal(d).toOption
  private def whole(d: Double): Option[String] = ClaimValues.wholeNumber(d).toOption

  private def f(
      p: ClaimPredicate,
      s: String,
      v: String,
      w: Option[String],
      o: Option[String] = None,
      m: Option[String] = None
  ) = Fact(p, s, o, m, w, v)

  private def parse[A: ReadWriter](v: ujson.Value): Either[String, A] =
    Json.parse[A](v.render())

  private def sameRun(p: Provenance, run: String): Either[String, Unit] =
    if (p.runId == run) Right(()) else Left(s"record of graph run ${p.runId}, expected $run")

  /** Facts of one evidence item; `Left` when the content is unreadable or of another run. */
  def of(item: EvidenceItem, graphRunId: String): Either[String, Vector[Fact]] = {
    import ClaimPredicate as P
    item.evidenceType match {
      case EvidenceType.Ranking =>
        RankingEvidence.record(item).flatMap { r =>
          if (r.graphRunId != graphRunId) Left(s"ranking of graph run ${r.graphRunId}")
          else Right(Vector.empty) // RANK_POSITION is checked with core rankPositionSupport
        }
      case EvidenceType.TextChunk => Right(Vector.empty) // descriptive: never a fact
      case _ =>
        for {
          text <- item.text.toRight("deterministic evidence without content")
          pl <- Json.parse[EvidencePayload](text)
          _ <-
            if (pl.payload == EvidencePayload.Version && pl.graphRunId == graphRunId) Right(())
            else Left(s"payload of graph run ${pl.graphRunId} (${pl.payload})")
          facts <- pl.recordType match {
            case "ResearcherMetricsV2" =>
              parse[ResearcherMetricsV2](pl.record).flatMap { m =>
                sameRun(m.provenance, graphRunId).map { _ =>
                  val w = Some(m.windowLabel)
                  val r = m.researcherId
                  Vector(
                    Some(f(P.PublicationCount, r, int(m.publicationCount), w)),
                    Some(f(P.DistinctCoauthorCount, r, int(m.distinctCoauthorCount), w)),
                    Some(f(P.TotalCoauthorOccurrences, r, int(m.totalCoauthorOccurrences), w)),
                    dec(m.averageCoauthorsPerPaper).map(f(P.AverageCoauthorsPerPaper, r, _, w)),
                    Some(f(P.MaximumCoauthorsOnOnePaper, r, int(m.maximumCoauthorsOnOnePaper), w)),
                    whole(m.weightedDegree).map(f(P.WeightedDegree, r, _, w)),
                    Some(f(P.ComponentMembership, r, m.componentId, w)),
                    m.coreness.map(c => f(P.Coreness, r, int(c.toLong), w)),
                    for {
                      b <- m.bridgeScore
                      bm <- m.bridgeMeasure
                      v <- dec(b)
                    } yield f(P.BridgeScore, r, v, w, m = Some(bm.wire))
                  ).flatten ++ m.maxTeamWorkIds.map(id => f(P.MaximumTeamWork, r, id, w))
                }
              }
            case "ComponentMembership" =>
              parse[ComponentMembership](pl.record).flatMap(c =>
                sameRun(c.provenance, graphRunId).map(_ =>
                  Vector(
                    f(P.ComponentMembership, c.researcherId, c.componentId, Some(c.windowLabel)),
                    f(P.ComponentSize, c.componentId, int(c.componentSize), Some(c.windowLabel))
                  )
                )
              )
            case "CommunityMembership" =>
              parse[CommunityMembership](pl.record).flatMap(c =>
                sameRun(c.provenance, graphRunId).map(_ =>
                  Vector(
                    f(P.CommunityMembership, c.researcherId, c.communityId, Some(c.windowLabel)),
                    f(P.CommunitySize, c.communityId, int(c.communitySize), Some(c.windowLabel))
                  )
                )
              )
            case "CrossCommunityEdge" =>
              parse[CrossCommunityEdge](pl.record).flatMap(e =>
                sameRun(e.provenance, graphRunId).map(_ =>
                  Vector(
                    f(
                      P.CrossCommunityEdge,
                      e.communityA,
                      int(e.jointPublicationCount),
                      Some(e.windowLabel),
                      o = Some(e.communityB)
                    )
                  )
                )
              )
            case "BridgeMetric" =>
              parse[BridgeMetric](pl.record).flatMap(b =>
                sameRun(b.provenance, graphRunId).map(_ =>
                  dec(b.value).toVector.map(v =>
                    f(
                      P.BridgeScore,
                      b.researcherId,
                      v,
                      Some(b.windowLabel),
                      m = Some(b.measure.wire)
                    )
                  )
                )
              )
            case "Coreness" =>
              parse[Coreness](pl.record).flatMap(c =>
                sameRun(c.provenance, graphRunId).map(_ =>
                  Vector(f(P.Coreness, c.researcherId, int(c.coreness.toLong), Some(c.windowLabel)))
                )
              )
            case "PathEvidence" =>
              parse[PathEvidence](pl.record).flatMap(p =>
                sameRun(p.provenance, graphRunId).map(_ =>
                  if (p.status == PathStatus.Found) pathFacts(p.windowLabel, p.researcherIds)
                  else Vector.empty
                )
              )
            case "PathRead" =>
              parse[PathRead](pl.record).map(p => pathFacts(p.windowLabel, p.researcherIds))
            case "CoauthorEdgeRead" =>
              parse[CoauthorEdgeRead](pl.record).map { e =>
                val pair = Some(e.researcherB)
                f(
                  P.DirectCollaboration,
                  e.researcherA,
                  int(e.jointPublicationCount),
                  Some(e.windowLabel),
                  o = pair
                ) +: e.supportingWorkIds.map(w => f(P.SupportingWork, e.researcherA, w, None, pair))
              }
            case "CoauthorEdgeListingRead" =>
              parse[CoauthorEdgeListingRead](pl.record).map { e =>
                Vector(
                  f(
                    P.DirectCollaboration,
                    e.researcherA,
                    int(e.jointPublicationCount),
                    Some(e.windowLabel),
                    o = Some(e.researcherB)
                  )
                )
              }
            case "WorkRead" =>
              parse[WorkRead](pl.record).map(w =>
                Vector(
                  // R-P11-1D MINOR-1: a stored title that is not clean text (DisplayText.safe)
                  // states no WORK_TITLE fact, so it is never drafted, prompted or rendered.
                  w.title.filter(DisplayText.safe).map(t => f(P.WorkTitle, w.workId, t, None)),
                  w.year.map(y => f(P.WorkYear, w.workId, int(y), None)),
                  w.authorCount
                    .filter(_ >= 1)
                    .map(n => f(P.WorkAuthorCount, w.workId, int(n), None))
                ).flatten
              )
            case "IdentityLinkRead" =>
              parse[IdentityLinkRead](pl.record).map(l =>
                Vector(f(P.IdentityResolution, l.researcherId, l.mention, None))
              )
            case "AffiliationRead" =>
              parse[AffiliationRead](pl.record).map(a =>
                Vector(f(P.InstitutionOf, a.researcherId, a.institutionId, None))
              )
            case other => Left(s"unknown evidence record type '$other'")
          }
        } yield facts
    }
  }

  /** `PATH_LENGTH` and every `PATH_HOP` of a path, in its stored (source to target) order. */
  def pathFacts(window: String, ids: Vector[String]): Vector[Fact] =
    if (ids.size < 2) Vector.empty
    else
      Fact(
        ClaimPredicate.PathLength,
        ids.head,
        Some(ids.last),
        None,
        Some(window),
        (ids.size - 1).toString
      ) +: ids
        .sliding(2)
        .zipWithIndex
        .collect { case (Vector(a, b), i) =>
          Fact(ClaimPredicate.PathHop, a, Some(b), None, Some(window), (i + 1).toString)
        }
        .toVector
}

/** A record to put in the bundle, before it becomes an `EvidenceItem`. */
final case class EvidenceDraft(
    evidenceType: EvidenceType,
    sourceUri: String,
    workId: Option[String],
    graphPath: Option[Vector[String]],
    text: String,
    sourceRecordIds: Vector[String],
    chunkId: Option[String] = None,
    score: Double = 1.0
)

object EvidenceDraft {

  /** `urn:scholarchain:<store>:<part>:…`, each part percent-encoded (an absolute URI). */
  def urn(store: String, parts: String*): String =
    (Vector("urn", "scholarchain", store) ++ parts.map(p =>
      URLEncoder.encode(p, StandardCharsets.UTF_8).replace("+", "%20")
    )).mkString(":")

  /** An S3 table row: the manifest file path with a fragment naming the record key. */
  def tableRow(filePath: String, recordType: String, key: String): String =
    filePath + "#" + URLEncoder
      .encode(s"$recordType/$key", StandardCharsets.UTF_8)
      .replace("+", "%20")

  def payload[A: ReadWriter](
      t: EvidenceType,
      uri: String,
      graphRunId: String,
      recordType: String,
      a: A,
      ids: Vector[String],
      workId: Option[String] = None,
      graphPath: Option[Vector[String]] = None
  ): EvidenceDraft =
    EvidenceDraft(
      t,
      uri,
      workId,
      graphPath,
      Json.canonicalLine(EvidencePayload.of(graphRunId, recordType, a)),
      ids
    )
}

/** Runtime provenance of one request: the request run and the graph run it read. */
final case class RuntimeProvenance(runtimeRunId: String, graphRunId: String) {

  def of(sourceRecordIds: Vector[String]): Either[String, Provenance] =
    for {
      label <- RunIds.snapshotLabel(runtimeRunId)
      graph <- RunIds.snapshotLabel(graphRunId)
      ids = IdEncoding.sortedDistinct(sourceRecordIds)
      _ <- if (ids.isEmpty) Left("provenance needs at least one source record ID") else Right(())
    } yield Provenance(
      SourceType.ScholarChain,
      label,
      ids,
      runtimeRunId,
      1,
      Vector(SnapshotRef(SourceType.ScholarChain, graph)),
      Some(RuntimeProvenance.PolicyVersion)
    )
}

object RuntimeProvenance {
  val PolicyVersion: String = "rag-runtime-v1"
}

/**
 * The bounded bundle (RAG.md section 13.5): deduplicated by evidence ID, deterministic evidence
 * before descriptive context, at most `maxItems` items in the order collected (stage priority);
 * dropping any sets `budgetExceeded`.
 */
final case class BuiltBundle(bundle: EvidenceBundle, budgetExceeded: Boolean, dropped: Int)

object EvidenceBuilder {

  def item(d: EvidenceDraft, prov: RuntimeProvenance): Either[String, EvidenceItem] =
    for {
      id <- StableIds.evidence(d.evidenceType, d.sourceUri, d.workId, d.chunkId, d.graphPath)
      p <- prov.of(d.sourceRecordIds)
      gp <- StableIds.evidenceGraphPath(d.evidenceType, d.graphPath)
      it = EvidenceItem(
        id,
        1,
        d.evidenceType,
        d.workId,
        d.sourceUri,
        d.chunkId,
        gp,
        d.score,
        Some(d.text),
        p
      )
      _ <- Validation.validate(it).left.map(_.map(_.toString).mkString("; "))
    } yield it

  def build(
      queryId: String,
      deterministic: Vector[EvidenceItem],
      descriptive: Vector[EvidenceItem],
      maxItems: Int,
      prov: RuntimeProvenance
  ): Either[String, BuiltBundle] = {
    val all = (deterministic ++ descriptive).distinctBy(_.evidenceId)
    val ordered = all.filter(_.evidenceType.evidenceClass == EvidenceClass.Deterministic) ++
      all.filter(_.evidenceType.evidenceClass == EvidenceClass.Descriptive)
    val kept = ordered.take(maxItems)
    for {
      id <- StableIds.evidenceBundle(queryId, kept.map(_.evidenceId))
      p <- prov.of(Vector(queryId))
      b = EvidenceBundle(id, 1, queryId, kept, p)
      _ <- Validation.validate(b).left.map(_.map(_.toString).mkString("; "))
    } yield BuiltBundle(b, ordered.size > kept.size, ordered.size - kept.size)
  }
}
