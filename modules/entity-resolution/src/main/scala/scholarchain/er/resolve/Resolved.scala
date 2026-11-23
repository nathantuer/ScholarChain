package scholarchain.er.resolve

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.model.{
  AuthorshipRecord,
  CanonicalResearcher,
  MatchDecision,
  MatchOutcome,
  Provenance,
  SchemaVersions,
  SnapshotRef,
  SourceType
}
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.core.validation.GraphValidators.given
import scholarchain.er.cluster.{ClusterPolicy, ClusterResult, ClusterRun, SharedId}
import scholarchain.er.decision.DecisionContext
import scholarchain.er.exact.EntityLevel
import scholarchain.er.features.Views
import scholarchain.er.input.CuratedIndex

/**
 * One source work (`sw1:`) and the representative work ID of its work cluster (ER.md section 13.2):
 * the core record `ResolvedWork` v1 (D4-6; CONTRACTS.md section 5.12), promoted from this module
 * with the same field set, wire format and meaning. The alias keeps the entity-resolution name;
 * `resolved-works` is written through the core codec and checked by the core validator as well as
 * [[ResolvedWorks.errors]] (work order E1, item 2).
 */
type ResolvedWork = scholarchain.core.model.ResolvedWork

/** The companion of [[ResolvedWork]] (the core `ResolvedWork` object, with its codec). */
val ResolvedWork: scholarchain.core.model.ResolvedWork.type = scholarchain.core.model.ResolvedWork

/** The resolved-work policy `er-resolved-works-v1` (ER.md section 13.2). */
object ResolvedWorks {

  val Version: String = scholarchain.core.model.ResolvedWork.PolicyVersion

  val SchemaVersion: Int = 1

  /** Namespace keys in `w1:` precedence (CONTRACTS.md:296, `StableIds.preferredWorkNamespaces`). */
  val Precedence: Vector[String] = StableIds.preferredWorkNamespaces.map(_.key)

  /**
   * Rank of a work ID: the precedence index of a `w1:<ns>:` ID (doi 0, arxiv 1, dblp 2, openalex
   * 3), then 4 for a `wf1:` fallback, 5 for anything else.
   */
  def rank(workId: String): Int =
    if (workId.startsWith("w1:")) {
      val ns = workId.stripPrefix("w1:").takeWhile(_ != ':')
      val i = Precedence.indexOf(ns)
      if (i >= 0) i else Precedence.size + 1
    } else if (workId.startsWith("wf1:")) Precedence.size
    else Precedence.size + 1

  /**
   * The representative of a cluster's record work IDs: the smallest rank, ties broken by the
   * smallest ID in byte-wise UTF-8 order. None for an empty input.
   */
  def representative(workIds: Vector[String]): Option[String] =
    IdEncoding.sortedDistinct(workIds).sortBy(rank).headOption

  /** Prefix of the interim O13 P3 failure: one resolvedWorkId issued to two or more clusters. */
  val CollisionPrefix: String = "RESOLVED_WORK_ID_COLLISION_UNMERGEABLE:"

  /**
   * Schema errors of one record (the core validator does not know this ER-owned record). NIT-2
   * (review R-ER-C2): also the record work ID, the `md1:` form, order and distinctness of
   * `matchDecisionIds`, and a non-empty cluster.
   */
  def errors(w: ResolvedWork): Vector[String] = {
    val e = Vector.newBuilder[String]
    if (!w.sourceWorkId.startsWith("sw1:")) e += s"${w.sourceWorkId}: sourceWorkId is not sw1:"
    if (w.schemaVersion != SchemaVersion) e += s"${w.sourceWorkId}: schemaVersion"
    if (rank(w.recordWorkId) > Precedence.size)
      e += s"${w.sourceWorkId}: recordWorkId is not w1: or wf1:"
    if (rank(w.resolvedWorkId) > Precedence.size)
      e += s"${w.sourceWorkId}: resolvedWorkId is not w1: or wf1:"
    if (rank(w.resolvedWorkId) > rank(w.recordWorkId))
      e += s"${w.sourceWorkId}: resolvedWorkId ranks below the record work ID"
    if (w.clusterSourceWorkIds.isEmpty) e += s"${w.sourceWorkId}: clusterSourceWorkIds is empty"
    if (!w.clusterSourceWorkIds.forall(_.startsWith("sw1:")))
      e += s"${w.sourceWorkId}: clusterSourceWorkIds holds a non-sw1: ID"
    if (!w.clusterSourceWorkIds.contains(w.sourceWorkId))
      e += s"${w.sourceWorkId}: clusterSourceWorkIds does not contain the source work"
    if (w.clusterSourceWorkIds != IdEncoding.sortedDistinct(w.clusterSourceWorkIds))
      e += s"${w.sourceWorkId}: clusterSourceWorkIds not sorted and distinct"
    if (!w.matchDecisionIds.forall(_.startsWith("md1:")))
      e += s"${w.sourceWorkId}: matchDecisionIds holds a non-md1: ID"
    if (w.matchDecisionIds != IdEncoding.sortedDistinct(w.matchDecisionIds))
      e += s"${w.sourceWorkId}: matchDecisionIds not sorted and distinct"
    if (w.matchDecisionIds.nonEmpty && w.clusterSourceWorkIds.size < 2)
      e += s"${w.sourceWorkId}: a singleton cites decisions"
    if (w.policyVersion != Version) e += s"${w.sourceWorkId}: policyVersion"
    if (!RunIds.isValid(w.runId)) e += s"${w.sourceWorkId}: runId"
    e.result()
  }

  /** Errors of the core `ResolvedWork` v1 validator (CONTRACTS.md section 7.2), as messages. */
  def coreErrors(w: ResolvedWork): Vector[String] =
    Validation.validate(w).left.toOption.toVector.flatten.map(e => s"${w.sourceWorkId}: core $e")

  /**
   * Interim O13 P3: every resolvedWorkId issued to two or more distinct work clusters, to the
   * records that carry it (sorted by `sourceWorkId`). Empty when every ID names one cluster.
   */
  def collisionsOf(ws: Vector[ResolvedWork]): Map[String, Vector[ResolvedWork]] =
    ws.groupBy(_.resolvedWorkId)
      .filter((_, xs) => xs.map(_.clusterSourceWorkIds).distinct.size > 1)
      .view
      .mapValues(_.sortWith((a, b) => IdEncoding.compareUtf8(a.sourceWorkId, b.sourceWorkId) < 0))
      .toMap

  /** Prefix of the interim O14 Q1 failure: one record work ID carried by two or more clusters. */
  val RecordCollisionPrefix: String = "RECORD_WORK_ID_COLLISION_UNMERGEABLE:"

  /**
   * Interim O14 Q1 (review R-ER-C2-2 Q1): every record work ID (`recordWorkId`) carried by members
   * of two or more distinct work clusters, whatever their representatives, to the records that
   * carry it (sorted by `sourceWorkId`). Empty when every record work ID lies in one cluster.
   */
  def recordCollisionsOf(ws: Vector[ResolvedWork]): Map[String, Vector[ResolvedWork]] =
    ws.groupBy(_.recordWorkId)
      .filter((_, xs) => xs.map(_.clusterSourceWorkIds).distinct.size > 1)
      .view
      .mapValues(_.sortWith((a, b) => IdEncoding.compareUtf8(a.sourceWorkId, b.sourceWorkId) < 0))
      .toMap

  /** ACCEPTED decisions of `level` with both sides in one cluster, by cluster index. */
  def insideEdges(
      run: ClusterRun,
      result: ClusterResult,
      level: EntityLevel
  ): Map[Int, Vector[String]] = {
    val idx = result.clusterIndex
    run.decisions
      .filter(d =>
        d.decision == MatchOutcome.Accepted && ClusterPolicy.levelOf(d).contains(level) &&
          idx.contains(d.sourceId) && idx.get(d.sourceId) == idx.get(d.targetId)
      )
      .groupMap(d => idx(d.sourceId))(_.decisionId)
      .view
      .mapValues(IdEncoding.sortedDistinct)
      .toMap
  }

  /**
   * One record per `sw1:` of the work universe, sorted by `sourceWorkId`. A cluster whose members
   * have no valid representative fails the call.
   */
  def build(
      index: CuratedIndex,
      run: ClusterRun,
      ctx: DecisionContext
  ): Either[String, Vector[ResolvedWork]] = {
    val works = index.bibliography.works
    val edges = insideEdges(run, run.works, EntityLevel.Work)
    val built = run.works.clusters.zipWithIndex.flatMap { (members, i) =>
      val recordIds = members.flatMap(works.get).map(_.workId)
      representative(recordIds) match {
        case None => Vector(Left(s"work cluster ${members.head}: no record work ID"))
        case Some(rep) =>
          members.map { sw =>
            val r = ResolvedWork(
              sourceWorkId = sw,
              schemaVersion = SchemaVersion,
              recordWorkId = works.get(sw).map(_.workId).getOrElse(""),
              resolvedWorkId = rep,
              clusterSourceWorkIds = members,
              matchDecisionIds = edges.getOrElse(i, Vector.empty),
              policyVersion = Version,
              runId = ctx.runId
            )
            // E1 item 2 (D4-6): the ER schema checks and the core ResolvedWork v1 validator.
            val es = errors(r) ++ coreErrors(r)
            if (es.isEmpty) Right(r) else Left(es.mkString("; "))
          }
      }
    }
    val errs = built.collect { case Left(m) => m }
    if (errs.nonEmpty) Left(errs.mkString("\n"))
    else
      Right(
        built
          .collect { case Right(r) => r }
          .sortWith((a, b) => IdEncoding.compareUtf8(a.sourceWorkId, b.sourceWorkId) < 0)
      )
  }
}

/** Authorships (`AuthorshipRecord` v1, `au1:`), policy `er-authorship-v1` (ER.md section 13.3). */
object Authorships {

  val Version: String = "er-authorship-v1"

  /** Confidence of an authorship whose mention is a singleton (it resolves to itself). */
  val SingletonConfidence: Double = 1.0

  /**
   * The decision that linked each clustered mention: the first applied researcher edge, in edge
   * order, with the mention as a side. Applied edges span each cluster, so every member of a
   * cluster of two or more has one; a singleton has none.
   */
  def linkingDecisions(run: ClusterRun): Map[String, MatchDecision] = {
    val byId = run.decisions.map(d => d.decisionId -> d).toMap
    val out = scala.collection.mutable.LinkedHashMap.empty[String, MatchDecision]
    run.researchers.applied.flatMap(byId.get).foreach { d =>
      if (!out.contains(d.sourceId)) out(d.sourceId) = d
      if (!out.contains(d.targetId)) out(d.targetId) = d
    }
    out.toMap
  }

  /** The `sw1:` of a mention: `Views.mention` source work, when it is in the work universe. */
  def sourceWorkOf(index: CuratedIndex, mentionId: String): Option[String] =
    Views.mention(index, mentionId).sourceWorkId.filter(index.bibliography.works.contains)

  /**
   * One authorship per (resolved work, mention, researcher), sorted by `authorshipId`, plus the
   * mentions that have no source work in the universe (no authorship; reported, sorted). Each
   * record is checked with the core validator.
   */
  def build(
      index: CuratedIndex,
      run: ClusterRun,
      researchers: Vector[CanonicalResearcher],
      works: Vector[ResolvedWork],
      ctx: DecisionContext
  ): Either[String, (Vector[AuthorshipRecord], Vector[String])] = {
    val b = index.bibliography
    val bySw = works.map(w => w.sourceWorkId -> w).toMap
    val links = linkingDecisions(run)
    val unplaced = Vector.newBuilder[String]
    val built = for {
      r <- researchers
      m <- r.mentionIds
      rec <- b.mentions.get(m).toVector
      sw <- {
        val s = sourceWorkOf(index, m).filter(bySw.contains)
        if (s.isEmpty) unplaced += m
        s.toVector
      }
    } yield {
      val work = bySw(sw).resolvedWorkId
      val link = links.get(m)
      for {
        snapshot <- RunIds.snapshotLabel(ctx.runId)
        id <- StableIds.authorship(work, m, r.researcherId)
        a = AuthorshipRecord(
          authorshipId = id,
          schemaVersion = SchemaVersions.Current,
          workId = work,
          mentionId = m,
          researcherId = r.researcherId,
          position = rec.position,
          matchDecisionId = link.map(_.decisionId),
          confidence = link.map(_.confidence).getOrElse(SingletonConfidence),
          provenance = Provenance(
            sourceType = SourceType.ScholarChain,
            snapshot = snapshot,
            sourceRecordIds = IdEncoding.sortedDistinct(Vector(m, sw) ++ link.map(_.decisionId)),
            runId = ctx.runId,
            schemaVersion = SchemaVersions.Current,
            // NIT-4 (review R-ER-C2): sorted by source type, then snapshot.
            upstreamSnapshots = (SnapshotRef(rec.provenance.sourceType, rec.provenance.snapshot) +:
              rec.provenance.upstreamSnapshots).distinct.sortWith(snapshotOrder),
            policyVersion = Some(Version)
          )
        )
        valid <- Validation
          .validate(a)
          .left
          .map(es => s"authorship of $m: " + es.map(e => s"${e.path}: ${e.message}").mkString("; "))
      } yield valid
    }
    val errs = built.collect { case Left(e) => e }
    if (errs.nonEmpty) Left(errs.mkString("\n"))
    else
      dedupe(built.collect { case Right(a) => a })
        .map(as => (as, IdEncoding.sortedDistinct(unplaced.result())))
  }

  /**
   * NIT-3 (review R-ER-C2): authorships sorted by `authorshipId`; a duplicate `authorshipId` fails
   * the call instead of being dropped.
   */
  def dedupe(as: Vector[AuthorshipRecord]): Either[String, Vector[AuthorshipRecord]] = {
    val dup = IdEncoding.sortedDistinct(
      as.groupBy(_.authorshipId).collect { case (id, xs) if xs.size > 1 => id }
    )
    if (dup.nonEmpty)
      Left(s"${dup.size} duplicate authorship IDs; first: ${dup.head}")
    else
      Right(as.sortWith((x, y) => IdEncoding.compareUtf8(x.authorshipId, y.authorshipId) < 0))
  }

  private def snapshotOrder(a: SnapshotRef, b: SnapshotRef): Boolean = {
    val k = IdEncoding.compareUtf8(a.sourceType.wire, b.sourceType.wire)
    if (k != 0) k < 0 else IdEncoding.compareUtf8(a.snapshot, b.snapshot) < 0
  }
}

/**
 * The F9 check (H11; human-gate F9, review 06 O8): a cited `md1:` must concern the record that
 * cites it, and an authorship's researcher and work must be produced in the same run.
 */
object ReferenceCheck {

  /** The decision concerns `ids` when its source or target is one of them. */
  def concerns(d: MatchDecision, ids: Set[String]): Boolean =
    ids.contains(d.sourceId) || ids.contains(d.targetId)

  private def cited(
      who: String,
      mds: Vector[String],
      ids: Set[String],
      decisions: Map[String, MatchDecision]
  ): Vector[String] =
    mds.filter(_.startsWith("md1:")).flatMap { md =>
      decisions.get(md) match {
        case None => Vector(s"$who: cites $md, which is not a decision of this run")
        case Some(d) if !concerns(d, ids) =>
          Vector(s"$who: cites $md (${d.sourceId} / ${d.targetId}), which does not concern it")
        case _ => Vector.empty
      }
    }

  /**
   * Errors of one authorship against the run's decisions, researchers and resolved works (keyed by
   * `sw1:`). Interim O13 P4 (review R-ER-C2 MINOR-1):
   *   - the researcher is produced in the run and has the mention as a member;
   *   - the authorship cites exactly one `sw1:`, which is produced in the run, and its `workId` is
   *     the resolvedWorkId of that `sw1:`;
   *   - a `matchDecisionId` is a decision of the run, ACCEPTED, with the mention itself as a side;
   *   - every cited `md1:` has the mention itself as a side;
   *   - the cited `sw1:` is the mention's own source work (`mentionWorks`, review R-ER-C2-2
   *     MINOR-B, O14), so a mention cannot be placed on another produced work.
   *
   * The work is produced in the run exactly when the cited `sw1:` is and the `workId` is its
   * resolvedWorkId (review R-ER-C2-2 NIT-D: no separate scan over every resolved work).
   */
  def authorshipErrors(
      a: AuthorshipRecord,
      decisions: Map[String, MatchDecision],
      researchers: Map[String, CanonicalResearcher],
      works: Map[String, ResolvedWork],
      mentionWorks: Map[String, String]
  ): Vector[String] = {
    val who = s"authorship ${a.authorshipId}"
    researchers.get(a.researcherId) match {
      case None => Vector(s"$who: researcher ${a.researcherId} is not produced in this run")
      case Some(r) =>
        val own =
          if (r.mentionIds.contains(a.mentionId)) Vector.empty
          else Vector(s"$who: mention ${a.mentionId} is not a member of ${a.researcherId}")
        val ownWork = a.provenance.sourceRecordIds.filter(_.startsWith("sw1:")) match {
          case Vector(sw) =>
            val mentionSw = mentionWorks.get(a.mentionId) match {
              case Some(m) if m == sw => Vector.empty
              case Some(m) =>
                Vector(s"$who: source work $sw is not the source work $m of mention ${a.mentionId}")
              case None =>
                Vector(s"$who: mention ${a.mentionId} has no source work in this run")
            }
            mentionSw ++ (works.get(sw) match {
              case None => Vector(s"$who: source work $sw is not produced in this run")
              case Some(w) if w.resolvedWorkId != a.workId =>
                Vector(
                  s"$who: work ${a.workId} is not the resolvedWorkId ${w.resolvedWorkId} of its " +
                    s"source work $sw"
                )
              case _ => Vector.empty
            })
          case other => Vector(s"$who: cites ${other.size} source works; exactly one is required")
        }
        val link = a.matchDecisionId.toVector.flatMap { md =>
          decisions.get(md) match {
            case Some(d) if d.decision != MatchOutcome.Accepted =>
              Vector(s"$who: matchDecisionId $md is ${d.decision.wire}, not ACCEPTED")
            case Some(d) if d.sourceId != a.mentionId && d.targetId != a.mentionId =>
              Vector(s"$who: matchDecisionId $md does not have ${a.mentionId} as a side")
            case _ => Vector.empty
          }
        }
        own ++ ownWork ++ link ++
          cited(
            who,
            IdEncoding.sortedDistinct(a.matchDecisionId.toVector ++ a.provenance.sourceRecordIds),
            Set(a.mentionId),
            decisions
          )
    }
  }

  /**
   * The source works a decision side stands for (O13 P4): a mention (`am1:`) stands for its `sw1:`
   * (`Views.mention`, in the universe or not) and every member of that work's cluster; any other
   * side stands for itself and every member of its work cluster.
   */
  def worksOfSide(index: CuratedIndex, works: ClusterResult, side: String): Set[String] = {
    val sws =
      if (side.startsWith("am1:")) Views.mention(index, side).sourceWorkId.toVector
      else Vector(side)
    val idx = works.clusterIndex
    sws.flatMap(sw => sw +: idx.get(sw).map(works.clusters(_)).getOrElse(Vector.empty)).toSet
  }

  /**
   * Decision-level F9 (review R-ER-C2 MAJOR-1, interim O13 P4) for one decision file: every `md1:`
   * a decision cites (other than its own ID) is a decision of `decisions`, and concerns it: one
   * side of the cited decision is among the works of the decision's source side and the other among
   * the works of its target side ([[worksOfSide]]).
   */
  def decisionErrors(
      file: String,
      decisions: Vector[MatchDecision],
      index: CuratedIndex,
      works: ClusterResult
  ): Vector[String] = {
    val byId = decisions.map(d => d.decisionId -> d).toMap
    decisions.flatMap { d =>
      val cites =
        d.provenance.sourceRecordIds.filter(x => x.startsWith("md1:") && x != d.decisionId)
      lazy val l = worksOfSide(index, works, d.sourceId)
      lazy val r = worksOfSide(index, works, d.targetId)
      cites.flatMap { md =>
        byId.get(md) match {
          case None =>
            Vector(s"$file ${d.decisionId}: cites $md, which is not a decision of this run")
          case Some(c) if !((l(c.sourceId) && r(c.targetId)) || (l(c.targetId) && r(c.sourceId))) =>
            Vector(
              s"$file ${d.decisionId}: cites $md (${c.sourceId} / ${c.targetId}), which does not " +
                "concern it"
            )
          case _ => Vector.empty
        }
      }
    }
  }

  /** Errors of one canonical researcher: every cited `md1:` must concern one of its mentions. */
  def researcherErrors(
      r: CanonicalResearcher,
      decisions: Map[String, MatchDecision]
  ): Vector[String] =
    cited(
      s"researcher ${r.researcherId}",
      r.provenance.sourceRecordIds,
      r.mentionIds.toSet,
      decisions
    )

  /** Errors of one resolved work: every cited `md1:` must concern a work of its cluster. */
  def workErrors(w: ResolvedWork, decisions: Map[String, MatchDecision]): Vector[String] =
    cited(
      s"resolved work ${w.sourceWorkId}",
      w.matchDecisionIds,
      w.clusterSourceWorkIds.toSet,
      decisions
    )

  /**
   * The own source work (`sw1:`, in the work universe) of every mention an authorship names, from
   * the index ([[Authorships.sourceWorkOf]]); a mention without one is absent.
   */
  def mentionWorks(
      index: CuratedIndex,
      authorships: Vector[AuthorshipRecord]
  ): Map[String, String] =
    authorships
      .map(_.mentionId)
      .distinct
      .flatMap(m => Authorships.sourceWorkOf(index, m).map(m -> _))
      .toMap

  /**
   * Every F9 error of a run's outputs, in record order. `mentionWorks` maps each mention to its own
   * source work ([[mentionWorks]]; review R-ER-C2-2 MINOR-B).
   */
  def all(
      decisions: Vector[MatchDecision],
      researchers: Vector[CanonicalResearcher],
      works: Vector[ResolvedWork],
      authorships: Vector[AuthorshipRecord],
      mentionWorks: Map[String, String]
  ): Vector[String] = {
    val ds = decisions.map(d => d.decisionId -> d).toMap
    val rs = researchers.map(r => r.researcherId -> r).toMap
    val ws = works.map(w => w.sourceWorkId -> w).toMap
    researchers.flatMap(researcherErrors(_, ds)) ++ works.flatMap(workErrors(_, ds)) ++
      authorships.flatMap(authorshipErrors(_, ds, rs, ws, mentionWorks))
  }
}

/** The cluster report and the DP-5 collision diagnostic (ER.md section 13.4). */
object ClusterReport {

  private def histogram(r: ClusterResult): ujson.Obj =
    ujson.Obj.from(
      r.clusters
        .groupBy(_.size)
        .toVector
        .sortBy(_._1)
        .map((k, v) => k.toString -> ujson.Num(v.size))
    )

  private def counted(xs: Iterable[String]): ujson.Obj =
    ujson.Obj.from(xs.groupBy(identity).toVector.sortBy(_._1).map((k, v) => k -> ujson.Num(v.size)))

  private def level(r: ClusterResult): ujson.Obj = ujson.Obj(
    "clusters" -> r.clusters.size,
    "entities" -> r.clusters.map(_.size).sum,
    "singletons" -> r.clusters.count(_.size == 1),
    "sizeHistogram" -> histogram(r),
    "largestCluster" -> r.clusters.map(_.size).maxOption.getOrElse(0),
    "applied" -> r.applied.size,
    "redundant" -> r.redundant.size,
    "refused" -> r.refused.size,
    "refusedByReason" -> counted(r.refused.flatMap(_.reasonCodes)),
    "outsideUniverse" -> ujson.Obj(
      "count" -> r.outsideUniverse.size,
      "decisionIds" -> ujson.Arr.from(r.outsideUniverse.map(ujson.Str(_)))
    ),
    "linkRefused" -> r.linkRefused.size,
    "linkUnchecked" -> r.linkUnchecked.size,
    // DP-5 option (b) (H21): every merge on a shared verified ID, with its provenance, and every
    // collision that was not merged (ER.md section 12.7).
    "merges" -> ujson.Arr.from(r.merges.map { m =>
      ujson.Obj(
        "rule" -> m.rule,
        "sharedIds" -> sharedIds(m.sharedIds),
        "clusters" -> ujson.Arr.from(m.clusters.map(ujson.Str(_))),
        "mergedCluster" -> m.mergedCluster,
        "size" -> m.size
      )
    }),
    "unmergeable" -> ujson.Arr.from(r.unmergeable.map { u =>
      ujson.Obj(
        "sharedIds" -> sharedIds(u.sharedIds),
        "clusters" -> ujson.Arr.from(u.clusters.map(ujson.Str(_))),
        "reasonCodes" -> ujson.Arr.from(u.reasonCodes.map(ujson.Str(_))),
        "causes" -> ujson.Arr.from(u.causes.map(ujson.Str(_)))
      )
    })
  )

  private def sharedIds(ids: Vector[SharedId]): ujson.Arr =
    ujson.Arr.from(ids.map(s => ujson.Obj("namespace" -> s.namespace, "id" -> s.id)))

  /**
   * `cluster-report.json`: per level the size histogram, singleton count, applied, redundant and
   * refused edge counts, refused edges by reason code, the `outsideUniverse` count and IDs (O12),
   * link-refused and link-unchecked rewrites; differing decision copies (N-NIT-5); outcome changes
   * of the cluster stage; output counts.
   */
  def json(
      run: ClusterRun,
      pairwise: Vector[MatchDecision],
      researchers: Int,
      works: Int,
      authorships: Int,
      unplaced: Vector[String]
  ): ujson.Value = {
    val before = pairwise.map(d => d.decisionId -> d.decision.wire).toMap
    val changes = run.decisions.collect {
      case d if before.get(d.decisionId).exists(_ != d.decision.wire) =>
        s"${before(d.decisionId)}->${d.decision.wire}"
    }
    ujson.Obj(
      "policyVersion" -> ClusterPolicy.Version,
      "works" -> level(run.works),
      "researchers" -> level(run.researchers),
      "differingDecisionCopies" -> ujson.Obj(
        "count" -> run.differingCopies.size,
        "decisionIds" -> ujson.Arr.from(run.differingCopies.map(ujson.Str(_)))
      ),
      "outcomeChanges" -> counted(changes),
      "canonicalResearchers" -> researchers,
      "resolvedWorks" -> works,
      "authorships" -> authorships,
      "mentionsWithoutWork" -> unplaced.size
    )
  }

  /**
   * The work part of the collision diagnostic (interim O13 P3): the count, and for each colliding
   * resolvedWorkId every work cluster that received it (first `sw1:`, size, up to 20 `sw1:` IDs,
   * the distinct record work IDs, and the `md1:` IDs inside the cluster).
   */
  def workCollisions(collided: Map[String, Vector[ResolvedWork]]): ujson.Value = {
    val ids = IdEncoding.sortedDistinct(collided.keys)
    val clustersOf = ids.map(id => id -> collided(id).groupBy(_.clusterSourceWorkIds)).toMap
    ujson.Obj(
      "collisionCount" -> ids.size,
      "clustersInvolved" -> ids.map(clustersOf(_).size).sum,
      "collisions" -> ujson.Arr.from(ids.map { id =>
        val cs = clustersOf(id).toVector
          .sortWith((a, b) => IdEncoding.compareUtf8(a._1.head, b._1.head) < 0)
        ujson.Obj(
          "resolvedWorkId" -> id,
          "clusters" -> ujson.Arr.from(cs.map { (members, ws) =>
            ujson.Obj(
              "firstSourceWork" -> members.head,
              "size" -> members.size,
              "sourceWorkIds" -> ujson.Arr.from(members.take(20).map(ujson.Str(_))),
              "recordWorkIds" -> ujson.Arr.from(
                IdEncoding.sortedDistinct(ws.map(_.recordWorkId)).map(ujson.Str(_))
              ),
              "matchDecisionIds" -> ujson.Arr.from(ws.head.matchDecisionIds.map(ujson.Str(_)))
            )
          })
        )
      })
    )
  }

  /**
   * The record-work-ID part of the collision diagnostic (interim O14 Q1): the count, and for each
   * record work ID carried by two or more work clusters every such cluster (first `sw1:`, size, up
   * to 20 `sw1:` IDs, its resolvedWorkId, the `sw1:` IDs that carry the record work ID, and the
   * `md1:` IDs inside the cluster).
   */
  def recordWorkCollisions(collided: Map[String, Vector[ResolvedWork]]): ujson.Value = {
    val ids = IdEncoding.sortedDistinct(collided.keys)
    val clustersOf = ids.map(id => id -> collided(id).groupBy(_.clusterSourceWorkIds)).toMap
    ujson.Obj(
      "collisionCount" -> ids.size,
      "clustersInvolved" -> ids.map(clustersOf(_).size).sum,
      "collisions" -> ujson.Arr.from(ids.map { id =>
        val cs = clustersOf(id).toVector
          .sortWith((a, b) => IdEncoding.compareUtf8(a._1.head, b._1.head) < 0)
        ujson.Obj(
          "recordWorkId" -> id,
          "clusters" -> ujson.Arr.from(cs.map { (members, ws) =>
            ujson.Obj(
              "firstSourceWork" -> members.head,
              "size" -> members.size,
              "sourceWorkIds" -> ujson.Arr.from(members.take(20).map(ujson.Str(_))),
              "resolvedWorkId" -> ws.head.resolvedWorkId,
              "carriedBy" -> ujson.Arr.from(
                IdEncoding.sortedDistinct(ws.map(_.sourceWorkId)).map(ujson.Str(_))
              ),
              "matchDecisionIds" -> ujson.Arr.from(ws.head.matchDecisionIds.map(ujson.Str(_)))
            )
          })
        )
      })
    )
  }

  /**
   * The DP-5 collision diagnostic: the count, and for each colliding `researcherId` its anchor,
   * every cluster (first mention, size, up to 20 mention IDs) and, for every pair of those
   * clusters, the decisions between them (outcome, rules, reason codes) or
   * `NO_DECISION_BETWEEN_CLUSTERS`.
   */
  def collisions(
      collided: Map[String, Vector[CanonicalResearcher]],
      decisions: Vector[MatchDecision]
  ): ujson.Value = {
    val bySide = decisions
      .flatMap(d => Vector(d.sourceId -> d, d.targetId -> d))
      .groupMap(_._1)(_._2)
    val ids = IdEncoding.sortedDistinct(collided.keys)
    ujson.Obj(
      "collisionCount" -> ids.size,
      "clustersInvolved" -> ids.map(collided(_).size).sum,
      "collisions" -> ujson.Arr.from(ids.map { id =>
        val rs = collided(id).sortWith((a, b) =>
          IdEncoding.compareUtf8(a.mentionIds.head, b.mentionIds.head) < 0
        )
        val pairs = rs.combinations(2).toVector.map { p =>
          val (x, y) = (p(0), p(1))
          val ys = y.mentionIds.toSet
          val between = x.mentionIds
            .flatMap(m => bySide.getOrElse(m, Vector.empty))
            .filter(d => ys.contains(d.sourceId) || ys.contains(d.targetId))
            .distinctBy(_.decisionId)
            .sortWith((a, b) => IdEncoding.compareUtf8(a.decisionId, b.decisionId) < 0)
          ujson.Obj(
            "a" -> x.mentionIds.head,
            "b" -> y.mentionIds.head,
            "cause" -> (if (between.isEmpty) "NO_DECISION_BETWEEN_CLUSTERS"
                        else IdEncoding.sortedDistinct(between.map(_.decision.wire)).mkString(",")),
            "decisions" -> ujson.Arr.from(between.map { d =>
              ujson.Obj(
                "decisionId" -> d.decisionId,
                "decision" -> d.decision.wire,
                "rulesFired" -> ujson.Arr.from(d.rulesFired.map(ujson.Str(_))),
                "reasonCodes" -> ujson.Arr.from(d.reasonCodes.map(ujson.Str(_)))
              )
            })
          )
        }
        ujson.Obj(
          "researcherId" -> id,
          "anchor" -> s"${rs.head.identityAnchor.namespace}:${rs.head.identityAnchor.id}",
          "clusters" -> ujson.Arr.from(rs.map { r =>
            ujson.Obj(
              "firstMention" -> r.mentionIds.head,
              "size" -> r.mentionIds.size,
              "mentionIds" -> ujson.Arr.from(r.mentionIds.take(20).map(ujson.Str(_))),
              "externalIds" -> ujson.Arr.from(
                r.externalIds.map(e => ujson.Str(s"${e.namespace}:${e.id}"))
              )
            )
          }),
          "pairs" -> ujson.Arr.from(pairs)
        )
      })
    )
  }
}
