package scholarchain.er.cluster

import scala.collection.mutable

import scholarchain.core.ids.IdEncoding
import scholarchain.core.model.{MatchDecision, MatchOutcome}
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.er.decision.{ExactDecisions, Pipeline}
import scholarchain.er.exact.{ConflictReport, EntityLevel, ExactNamespace}
import scholarchain.er.features.Views
import scholarchain.er.input.{CuratedIndex, Bibliography}

/**
 * The cluster policy `er-cluster-v2` (ER.md section 12): union-find over ACCEPTED pairwise
 * decisions, with a binding cluster-level conflict check (review R-ER-AR MINOR-R1) and, since v2,
 * the cannot-link rule (human decision G11-1, review R-P11-1C MAJOR-1): a REJECTED pairwise
 * decision between two clusters blocks their merge, on the union-find path and on the shared-ID
 * merge path.
 */
object ClusterPolicy {

  val Version: String = "er-cluster-v2"

  /** The previous label (no cannot-link rule); kept for the version history only. */
  val PreviousVersion: String = "er-cluster-v1"

  /**
   * G11-1 (cannot-link, fail closed): a REJECTED pairwise decision connects a member of one side
   * with a member of the other. Used by the union-find refusal (after `CLUSTER_CONFLICT`) and by
   * the shared-ID merge (after `UNMERGEABLE_CLUSTER_CONFLICT`); the causes list the REJECTED
   * decision IDs and both of their sides.
   */
  val RejectedDecisionCode: String = "CLUSTER_CONFLICT_REJECTED_DECISION"

  /**
   * The REJECTED decisions of `level` (each `decisionId` once, the smallest canonical copy), keyed
   * by both sides: side to (other side, decision ID).
   */
  def cannotLinks(
      level: EntityLevel,
      decisions: Vector[MatchDecision]
  ): Map[String, Vector[(String, String)]] =
    decisions
      .filter(d => d.decision == MatchOutcome.Rejected && levelOf(d).contains(level))
      .groupBy(_.decisionId)
      .values
      .map(cs => CuratedIndex.smallestCanonical(cs))
      .toVector
      .flatMap(d =>
        Vector(d.sourceId -> (d.targetId, d.decisionId), d.targetId -> (d.sourceId, d.decisionId))
      )
      .groupMap(_._1)(_._2)
      .map((k, vs) => k -> vs.sortWith((a, b) => IdEncoding.compareUtf8(a._2, b._2) < 0))

  /** Rule entry added to a pairwise decision whose edge the cluster check refused. */
  val ConflictRule: String = s"$Version:cluster-conflict"

  /** First reason code of every rewritten decision. */
  val ConflictCode: String = "CLUSTER_CONFLICT"

  /**
   * Two mentions of one work at different (or unknown) positions: co-authors. One work is the same
   * `sw1:`, the same `AuthorMention.workId`, or the same work cluster (O11 Q6, MAJOR-3).
   */
  val SameWorkCode: String = "CLUSTER_CONFLICT_SAME_WORK"

  /** Rule entry of a DB-M1 decision whose cited work link the cluster check refused (O11 Q5). */
  val LinkRefusedRule: String = s"$Version:link-refused"

  /** First reason code of a DB-M1 decision rewritten because its work link was refused. */
  val LinkRefusedCode: String = "CLUSTER_LINK_REFUSED"

  /**
   * Rule entry of a DB-M1 decision whose cited work link has a side outside the work universe, so
   * the link was never cluster-checked (O12, review R-ER-C1-2 N-MINOR-1).
   */
  val LinkUncheckedRule: String = s"$Version:link-unchecked"

  /** First reason code of a DB-M1 decision rewritten because its work link was unchecked (O12). */
  val LinkUncheckedCode: String = "CLUSTER_LINK_UNCHECKED"

  /** MINOR-3: the confidence of a decision before the cluster rewrite, kept as a reason code. */
  def originalScoreCode(confidence: Double): String = s"ORIGINAL_SCORE:$confidence"

  /** Disjoint values of a single-valued authoritative namespace, or a K1 disagreement in it. */
  def namespaceCode(ns: ExactNamespace): String = s"CLUSTER_CONFLICT_${ns.reasonLabel}"

  /** The K1 conflict group whose disagreeing members the edge would join. */
  def groupCode(groupKey: String): String = s"CLUSTER_CONFLICT_GROUP:$groupKey"

  /**
   * Authoritative namespaces in which a cluster may not hold disjoint values. DOI is **not**
   * listed: a preprint DOI and the published DOI of one work are both legitimate (DOI-versions
   * caveat, ER.md section 5.2), so two DOIs in one work cluster are allowed. A DOI disagreement
   * still blocks a merge through K1 (a member pair that disagrees inside a K1 conflict group).
   */
  val ResearcherNamespaces: Vector[ExactNamespace] =
    Vector(ExactNamespace.Orcid, ExactNamespace.OpenAlexAuthor, ExactNamespace.S2Author)

  val WorkNamespaces: Vector[ExactNamespace] = Vector(
    ExactNamespace.Arxiv,
    ExactNamespace.OpenAlexWork,
    ExactNamespace.S2Paper,
    ExactNamespace.S2Corpus
  )

  def namespaces(level: EntityLevel): Vector[ExactNamespace] = level match {
    case EntityLevel.Researcher => ResearcherNamespaces
    case EntityLevel.Work => WorkNamespaces
  }

  /** The X3 verified state of a decision (`state:verified` in `rulesFired`). */
  def isVerified(d: MatchDecision): Boolean = d.rulesFired.contains(ExactDecisions.StateVerified)

  /** The canonical unordered pair of a decision's two sides (byte-wise UTF-8 order). */
  def canonicalPair(d: MatchDecision): (String, String) =
    if (IdEncoding.compareUtf8(d.sourceId, d.targetId) <= 0) (d.sourceId, d.targetId)
    else (d.targetId, d.sourceId)

  /**
   * The documented total edge order: verified before candidate (X3), then descending confidence,
   * then the canonical (sourceId, targetId) pair (byte-wise UTF-8), which does not depend on the
   * run ID (O11 Q2, MAJOR-4); `decisionId` breaks the remaining tie of two decisions on one pair.
   * Such two decisions are adjacent in the order and see the same two clusters: if the first is
   * applied or redundant the second is redundant, and if the first is refused the second is refused
   * with the same check (review R-ER-C1-2 N-NIT-1), so membership does not depend on this key. Only
   * ACCEPTED decisions are edges; copies of one `decisionId` are reduced to one (the smallest
   * canonical JSON).
   */
  def edgeOrder(decisions: Vector[MatchDecision]): Vector[MatchDecision] =
    decisions
      .filter(_.decision == MatchOutcome.Accepted)
      .groupBy(_.decisionId)
      .values
      .map(cs => CuratedIndex.smallestCanonical(cs))
      .toVector
      .sortWith { (a, b) =>
        val va = isVerified(a)
        val vb = isVerified(b)
        lazy val (pa, pb) = (canonicalPair(a), canonicalPair(b))
        if (va != vb) va
        else if (a.confidence != b.confidence) a.confidence > b.confidence
        else if (pa._1 != pb._1) IdEncoding.compareUtf8(pa._1, pb._1) < 0
        else if (pa._2 != pb._2) IdEncoding.compareUtf8(pa._2, pb._2) < 0
        else IdEncoding.compareUtf8(a.decisionId, b.decisionId) < 0
      }

  /** The cluster level of a decision's two sides, or None (for example a person-record target). */
  def levelOf(d: MatchDecision): Option[EntityLevel] =
    if (d.sourceId.startsWith("am1:") && d.targetId.startsWith("am1:"))
      Some(EntityLevel.Researcher)
    else if (d.sourceId.startsWith("sw1:") && d.targetId.startsWith("sw1:")) Some(EntityLevel.Work)
    else None
}

/**
 * One work a mention appears on, under one key (`sw:<sw1:>`, `work:<workId>` or `wc:<smallest sw1:
 * of the work cluster>`), with the mention's position on it (None when unknown).
 */
final case class WorkSlot(key: String, position: Option[Int])

/**
 * One clustered entity: its normalized values per namespace and, for a mention, the works it
 * appears on ([[WorkSlot]]; empty for a work).
 */
final case class ClusterMember(
    id: String,
    values: Map[ExactNamespace, Set[String]],
    works: Vector[WorkSlot]
)

/** An edge the cluster check refused: the reason codes and the members that caused it. */
final case class ClusterRefusal(
    decisionId: String,
    reasonCodes: Vector[String],
    causes: Vector[String]
)

/**
 * The clusters of one level.
 *
 * @param clusters
 *   every cluster, members sorted (byte-wise UTF-8), clusters sorted by first member; every entity
 *   of the universe is in exactly one cluster (unmatched entities are singletons).
 * @param applied
 *   decision IDs of the edges that joined two clusters, in edge order.
 * @param redundant
 *   decision IDs of edges whose two sides were already in one cluster, in edge order.
 * @param refused
 *   refused edges, in edge order.
 * @param outsideUniverse
 *   decision IDs of edges with a side that is not in the universe; not applied, sorted.
 * @param linkRefused
 *   researcher level only: decision IDs of DB-M1 decisions rewritten to UNRESOLVED because a cited
 *   work link was refused (O11 Q5; review R-ER-C1-2 N-NIT-2), sorted.
 * @param linkUnchecked
 *   researcher level only: decision IDs of DB-M1 decisions rewritten to UNRESOLVED because a cited
 *   work link is in the work level's `outsideUniverse` (O12, N-MINOR-1), sorted.
 */
final case class ClusterResult(
    level: EntityLevel,
    clusters: Vector[Vector[String]],
    applied: Vector[String],
    redundant: Vector[String],
    refused: Vector[ClusterRefusal],
    outsideUniverse: Vector[String],
    linkRefused: Vector[String] = Vector.empty,
    linkUnchecked: Vector[String] = Vector.empty,
    merges: Vector[ClusterMerge] = Vector.empty,
    unmergeable: Vector[ClusterUnmergeable] = Vector.empty
) {

  /** Entity ID to the index of its cluster in [[clusters]]. */
  lazy val clusterIndex: Map[String, Int] =
    clusters.zipWithIndex.flatMap((c, i) => c.map(_ -> i)).toMap
}

/**
 * The cluster run: work clusters, researcher clusters, and every input decision with each refused
 * edge rewritten to CONFLICT, sorted by `decisionId`. `differingCopies` lists, sorted, every
 * `decisionId` whose input copies differ in content (one copy is kept by the smallest-canonical
 * rule; review R-ER-C1-2 N-NIT-5, reported in the cluster report).
 */
final case class ClusterRun(
    works: ClusterResult,
    researchers: ClusterResult,
    decisions: Vector[MatchDecision],
    differingCopies: Vector[String] = Vector.empty
)

object Clusters {

  /**
   * The members of a level, from the index: works by `sw1:`, mentions by `am1:`. A mention's work
   * slots (O11 Q6, MAJOR-3) are its `sw1:` (from `Views.mention`, which falls back to a work record
   * lookup that is unverified against the Hadoop contract, ER.md section 8.1), its
   * `AuthorMention.workId`, and, when `workClusters` is given, the work cluster of its `sw1:`.
   */
  def members(
      index: CuratedIndex,
      level: EntityLevel,
      workClusters: Option[ClusterResult] = None
  ): Vector[ClusterMember] = {
    val b: Bibliography = index.bibliography
    val ids = level match {
      case EntityLevel.Researcher => b.mentions.keys
      case EntityLevel.Work => b.works.keys
    }
    IdEncoding.sortedDistinct(ids).map { id =>
      val set = index.identifiersOf(id)
      val values = ClusterPolicy
        .namespaces(level)
        .map(ns => ns -> set.get(ns).flatMap(r => ns.normalize(r).toOption).toSet)
        .filter(_._2.nonEmpty)
        .toMap
      val slots = level match {
        case EntityLevel.Researcher =>
          val v = Views.mention(index, id)
          val record = b.mentions.get(id)
          val pos = v.position.orElse(record.map(_.position))
          val wc = for {
            sw <- v.sourceWorkId
            wr <- workClusters
            i <- wr.clusterIndex.get(sw)
          } yield WorkSlot(s"wc:${wr.clusters(i).head}", pos)
          v.sourceWorkId.map(sw => WorkSlot(s"sw:$sw", pos)).toVector ++
            record.map(m => WorkSlot(s"work:${m.workId}", Some(m.position))).toVector ++
            wc.toVector
        case EntityLevel.Work => Vector.empty
      }
      ClusterMember(id, values, slots)
    }
  }

  /**
   * Member pairs that disagree inside a K1 conflict group of `level`, keyed both ways: (other
   * member, namespace, group key).
   */
  def forbiddenPairs(
      conflicts: ConflictReport,
      level: EntityLevel
  ): Map[String, Vector[(String, ExactNamespace, String)]] = {
    val pairs = for {
      g <- conflicts.conflictGroups if g.level == level
      d <- g.disagreements
      pair <- d.members.combinations(2).toVector
      x = pair(0)
      y = pair(1)
      if x.values.toSet.intersect(y.values.toSet).isEmpty
      e <- Vector(
        (x.member, (y.member, d.namespace, g.groupKey)),
        (y.member, (x.member, d.namespace, g.groupKey))
      )
    } yield e
    pairs.groupMap(_._1)(_._2)
  }

  /**
   * Union-find over the ACCEPTED decisions of one level in [[ClusterPolicy.edgeOrder]]. An edge is
   * not applied when the merged cluster would hold two or more distinct values of a namespace of
   * [[ClusterPolicy.namespaces]], whatever their overlap (O11, BLOCKER-2), two mentions of one work
   * at different or unknown positions ([[WorkSlot]]; O11 Q6), two members that disagree in a K1
   * conflict group, or (G11-1, cannot-link) two members that a REJECTED decision of `decisions`
   * connects ([[ClusterPolicy.RejectedDecisionCode]]; causes: the REJECTED decision IDs and both of
   * their sides).
   *
   * NIT-2 (documented, not changed): member lists are concatenated on every merge, which is O(n^2)
   * in the size of the largest cluster.
   */
  def cluster(
      level: EntityLevel,
      universe: Vector[ClusterMember],
      decisions: Vector[MatchDecision],
      forbidden: Map[String, Vector[(String, ExactNamespace, String)]]
  ): ClusterResult = {
    val byId = universe.map(m => m.id -> m).toMap
    val parent = mutable.HashMap.empty[String, String]
    val clusterMembers = mutable.HashMap.empty[String, Vector[String]]
    val values = mutable.HashMap.empty[String, Map[ExactNamespace, Set[String]]]
    val works = mutable.HashMap.empty[String, Map[String, Vector[(String, Option[Int])]]]
    universe.foreach { m =>
      parent(m.id) = m.id
      clusterMembers(m.id) = Vector(m.id)
      values(m.id) = m.values
      works(m.id) = m.works.groupMap(_.key)(s => (m.id, s.position))
    }
    def find(x: String): String = {
      val p = parent(x)
      if (p == x) x
      else {
        val r = find(p)
        parent(x) = r
        r
      }
    }
    def carriers(root: String, ns: ExactNamespace): Vector[String] =
      clusterMembers(root).filter(m => byId(m).values.get(ns).exists(_.nonEmpty))
    val cannot = ClusterPolicy.cannotLinks(level, decisions)

    def check(ra: String, rb: String): Option[(Vector[String], Vector[String])] = {
      val nsHits = ClusterPolicy.namespaces(level).flatMap { ns =>
        val va = values(ra).getOrElse(ns, Set.empty)
        val vb = values(rb).getOrElse(ns, Set.empty)
        if ((va ++ vb).size >= 2) Some(ns -> (carriers(ra, ns) ++ carriers(rb, ns)))
        else None
      }
      val sharedWorks = works(ra).keySet.intersect(works(rb).keySet).toVector
      // Two distinct mentions on one work are co-authors unless both positions are known and equal.
      val sameWork = for {
        key <- sharedWorks
        (x, px) <- works(ra)(key)
        (y, py) <- works(rb)(key)
        if x != y && !(px.isDefined && px == py)
        id <- Vector(x, y)
      } yield id
      val k1 = clusterMembers(ra).flatMap { x =>
        forbidden.getOrElse(x, Vector.empty).collect {
          case (y, ns, key) if byId.contains(y) && find(y) == rb => (ns, key, Vector(x, y))
        }
      }
      // G11-1 (cannot-link): a REJECTED decision between a member of each side.
      val rejected = clusterMembers(ra).flatMap { x =>
        cannot.getOrElse(x, Vector.empty).collect {
          case (y, id) if byId.contains(y) && find(y) == rb => Vector(id, x, y)
        }
      }
      if (nsHits.isEmpty && sameWork.isEmpty && k1.isEmpty && rejected.isEmpty) None
      else {
        val nsSet = (nsHits.map(_._1) ++ k1.map(_._1)).toSet
        val nsCodes = ExactNamespace.values.toVector
          .filter(nsSet.contains)
          .map(ClusterPolicy.namespaceCode)
        val codes = (ClusterPolicy.ConflictCode +: nsCodes) ++
          (if (sameWork.nonEmpty) Vector(ClusterPolicy.SameWorkCode) else Vector.empty) ++
          IdEncoding.sortedDistinct(k1.map(h => ClusterPolicy.groupCode(h._2))) ++
          (if (rejected.nonEmpty) Vector(ClusterPolicy.RejectedDecisionCode) else Vector.empty)
        val causes = IdEncoding.sortedDistinct(
          nsHits.flatMap(_._2) ++ sameWork ++ k1.flatMap(_._3) ++ rejected.flatten
        )
        Some((codes, causes))
      }
    }

    val applied = Vector.newBuilder[String]
    val redundant = Vector.newBuilder[String]
    val refused = Vector.newBuilder[ClusterRefusal]
    val outside = Vector.newBuilder[String]
    ClusterPolicy
      .edgeOrder(decisions.filter(d => ClusterPolicy.levelOf(d).contains(level)))
      .foreach { d =>
        if (!byId.contains(d.sourceId) || !byId.contains(d.targetId)) outside += d.decisionId
        else {
          val ra = find(d.sourceId)
          val rb = find(d.targetId)
          if (ra == rb) redundant += d.decisionId
          else
            check(ra, rb) match {
              case Some((codes, causes)) =>
                // Cite the members that caused the refusal, except the edge's own two sides.
                val cited = causes.filterNot(c => c == d.sourceId || c == d.targetId)
                refused += ClusterRefusal(
                  d.decisionId,
                  codes,
                  if (cited.isEmpty) causes else cited
                )
              case None =>
                val (root, child) = if (IdEncoding.compareUtf8(ra, rb) <= 0) (ra, rb) else (rb, ra)
                parent(child) = root
                clusterMembers(root) = clusterMembers(root) ++ clusterMembers(child)
                values(root) = (values(root).keySet ++ values(child).keySet).map { ns =>
                  ns -> (values(root).getOrElse(ns, Set.empty) ++ values(child)
                    .getOrElse(ns, Set.empty))
                }.toMap
                works(root) = (works(root).keySet ++ works(child).keySet).map { sw =>
                  sw -> (works(root).getOrElse(sw, Vector.empty) ++ works(child)
                    .getOrElse(sw, Vector.empty))
                }.toMap
                clusterMembers.remove(child)
                values.remove(child)
                works.remove(child)
                applied += d.decisionId
            }
        }
      }
    val clusters = clusterMembers.values
      .map(IdEncoding.sortedDistinct)
      .toVector
      .sortWith((a, b) => IdEncoding.compareUtf8(a.head, b.head) < 0)
    ClusterResult(
      level,
      clusters,
      applied.result(),
      redundant.result(),
      refused.result(),
      IdEncoding.sortedDistinct(outside.result())
    )
  }

  /**
   * The section 12.3 checks over one candidate cluster `members` (used by the DP-5 merge,
   * [[SharedIdMerge]]): two or more distinct values in a namespace of [[ClusterPolicy.namespaces]],
   * two distinct mentions on one work slot unless both positions are known and equal, or two
   * members that disagree in a K1 conflict group. The same reason codes as an edge refusal, and the
   * causing members; None when the cluster passes. Each existing cluster passed these checks pair
   * by pair when it was built, so checking the union equals checking the pairs across clusters.
   */
  def violations(
      level: EntityLevel,
      members: Vector[ClusterMember],
      forbidden: Map[String, Vector[(String, ExactNamespace, String)]]
  ): Option[(Vector[String], Vector[String])] = {
    val ids = members.map(_.id).toSet
    val nsHits = ClusterPolicy.namespaces(level).flatMap { ns =>
      val vs = members.flatMap(_.values.getOrElse(ns, Set.empty)).toSet
      if (vs.size >= 2) Some(ns -> members.filter(_.values.get(ns).exists(_.nonEmpty)).map(_.id))
      else None
    }
    val sameWork = members
      .flatMap(m => m.works.map(s => (s.key, m.id, s.position)))
      .groupBy(_._1)
      .values
      .toVector
      .flatMap { xs =>
        for {
          (_, x, px) <- xs
          (_, y, py) <- xs
          if x != y && !(px.isDefined && px == py)
          id <- Vector(x, y)
        } yield id
      }
    val k1 = members.flatMap { m =>
      forbidden.getOrElse(m.id, Vector.empty).collect {
        case (y, ns, key) if ids.contains(y) => (ns, key, Vector(m.id, y))
      }
    }
    if (nsHits.isEmpty && sameWork.isEmpty && k1.isEmpty) None
    else {
      val nsSet = (nsHits.map(_._1) ++ k1.map(_._1)).toSet
      val nsCodes =
        ExactNamespace.values.toVector.filter(nsSet.contains).map(ClusterPolicy.namespaceCode)
      val codes = (ClusterPolicy.ConflictCode +: nsCodes) ++
        (if (sameWork.nonEmpty) Vector(ClusterPolicy.SameWorkCode) else Vector.empty) ++
        IdEncoding.sortedDistinct(k1.map(h => ClusterPolicy.groupCode(h._2)))
      Some((codes, IdEncoding.sortedDistinct(nsHits.flatMap(_._2) ++ sameWork ++ k1.flatMap(_._3))))
    }
  }

  /**
   * Rewrites a refused ACCEPTED decision to CONFLICT (ER.md section 12.3). `decisionId`,
   * `policyVersion`, `sourceId`, `targetId`, `features`, `runId` and `decidedAt` are kept, so the
   * `md1:` ID is unchanged and every citation of it still resolves. `rulesFired` keeps its path
   * entry and every pairwise rule, adds [[ClusterPolicy.ConflictRule]] and replaces the X3 state
   * entry with `state:candidate`; `reasonCodes` start with the cluster codes, then the original
   * codes, then `ORIGINAL_SCORE:<confidence before the rewrite>` (MINOR-3); `confidence` is 1.0
   * (the outcome follows deterministically from the cluster rule, R4); provenance adds the causing
   * members. The result is checked with the core validator.
   */
  def rewrite(d: MatchDecision, refusal: ClusterRefusal): Either[String, MatchDecision] =
    rewriteAs(
      d,
      MatchOutcome.Conflict,
      ClusterPolicy.ConflictRule,
      refusal.reasonCodes ++ d.reasonCodes :+ ClusterPolicy.originalScoreCode(d.confidence),
      refusal.causes
    )

  /**
   * Rewrites an ACCEPTED DB-M1 decision whose cited work link `links` (`md1:`) the work-level
   * cluster check refused (O11 Q5, MAJOR-1): UNRESOLVED, rule [[ClusterPolicy.LinkRefusedRule]],
   * first reason code [[ClusterPolicy.LinkRefusedCode]], `state:candidate`, the refused links cited
   * in provenance. It is not an edge. Kept fields as in [[rewrite]].
   */
  def rewriteLinkRefused(d: MatchDecision, links: Vector[String]): Either[String, MatchDecision] =
    rewriteAs(
      d,
      MatchOutcome.Unresolved,
      ClusterPolicy.LinkRefusedRule,
      ClusterPolicy.LinkRefusedCode +: d.reasonCodes,
      links
    )

  /**
   * Rewrites an ACCEPTED DB-M1 decision whose cited work link `links` (`md1:`) has a side outside
   * the work universe, so the work-level check never saw it (O12, review R-ER-C1-2 N-MINOR-1):
   * UNRESOLVED, rule [[ClusterPolicy.LinkUncheckedRule]], first reason code
   * [[ClusterPolicy.LinkUncheckedCode]], `state:candidate`, the links cited in provenance. It is
   * not an edge. Kept fields as in [[rewrite]].
   */
  def rewriteLinkUnchecked(
      d: MatchDecision,
      links: Vector[String]
  ): Either[String, MatchDecision] =
    rewriteAs(
      d,
      MatchOutcome.Unresolved,
      ClusterPolicy.LinkUncheckedRule,
      ClusterPolicy.LinkUncheckedCode +: d.reasonCodes,
      links
    )

  private def rewriteAs(
      d: MatchDecision,
      outcome: MatchOutcome,
      rule: String,
      codes: Vector[String],
      cited: Vector[String]
  ): Either[String, MatchDecision] = {
    val states = Set(ExactDecisions.StateVerified, ExactDecisions.StateCandidate)
    val rules = d.rulesFired.filterNot(states.contains) ++
      Vector(rule, ExactDecisions.StateCandidate)
    val record = d.copy(
      decision = outcome,
      rulesFired = rules,
      reasonCodes = codes.distinct,
      confidence = ExactDecisions.ExactConfidence,
      provenance = d.provenance.copy(
        sourceRecordIds = IdEncoding.sortedDistinct(d.provenance.sourceRecordIds ++ cited)
      )
    )
    Validation
      .validate(record)
      .left
      .map(es => s"${d.decisionId}: " + es.map(e => s"${e.path}: ${e.message}").mkString("; "))
  }

  /** Every Left message, or every Right value. */
  private def all(
      xs: Vector[Either[String, MatchDecision]]
  ): Either[String, Vector[MatchDecision]] =
    val errors = xs.collect { case Left(m) => m }
    if (errors.nonEmpty) Left(errors.mkString("\n")) else Right(xs.collect { case Right(d) => d })

  /**
   * Clusters works, then researchers, over the decisions of `Pipeline.decideAll` and the index:
   *   1. copies of one `decisionId` are reduced to one (the smallest canonical JSON; NIT-1);
   *   2. work clustering; refused work edges are rewritten to CONFLICT;
   *   3. every ACCEPTED DB-M1 decision that cites a refused work link is rewritten to UNRESOLVED
   *      ([[rewriteLinkRefused]]) and so is not an edge (O11 Q5); otherwise one that cites a work
   *      link in the work level's `outsideUniverse` is rewritten to UNRESOLVED
   *      ([[rewriteLinkUnchecked]], O12); both are listed in the researcher `ClusterResult`;
   *   4. researcher clustering over those decisions, with work slots from the work clusters (O11
   *      Q6); refused researcher edges are rewritten to CONFLICT.
   *
   * At both levels, union-find and the shared-ID merge refuse to join clusters that a REJECTED
   * decision connects (G11-1, cannot-link). The REJECTED decision itself is not rewritten; the
   * refused ACCEPTED edge is rewritten to CONFLICT like any other refused edge.
   *
   * Returns every decision once, sorted by `decisionId`. A rewrite that fails validation makes the
   * whole call a Left listing every failure.
   */
  def run(
      index: CuratedIndex,
      conflicts: ConflictReport,
      decisions: Vector[MatchDecision]
  ): Either[String, ClusterRun] = {
    val groups = decisions.groupBy(_.decisionId)
    val differing = IdEncoding.sortedDistinct(
      groups.collect {
        case (id, cs) if cs.map(c => scholarchain.core.json.Json.canonical(c)).distinct.size > 1 =>
          id
      }
    )
    val distinct = groups.values
      .map(cs => CuratedIndex.smallestCanonical(cs))
      .toVector
      .sortWith((a, b) => IdEncoding.compareUtf8(a.decisionId, b.decisionId) < 0)
    def refusedMap(r: ClusterResult) = r.refused.map(x => x.decisionId -> x).toMap
    val workUniverse = members(index, EntityLevel.Work)
    val workForbidden = forbiddenPairs(conflicts, EntityLevel.Work)
    // DP-5 option (b) (H21): work clusters sharing a verified record work ID are merged when the
    // merged cluster passes the checks; before researcher clustering, so work slots see the merge.
    // The K1 report is the one passed in (not computed again): a shared ID that is a K1 group key is
    // not verified, and a CONFLICT decision between the clusters blocks the merge (R-ER-F1 MAJOR-1),
    // as does a REJECTED decision (G11-1, cannot-link).
    val w = SharedIdMerge.works(
      index,
      cluster(EntityLevel.Work, workUniverse, distinct, workForbidden),
      workUniverse,
      workForbidden,
      conflicts,
      distinct
    )
    val workRefusals = refusedMap(w)
    val workOutside = w.outsideUniverse.toSet
    def isDbM1(d: MatchDecision) =
      d.decision == MatchOutcome.Accepted && d.rulesFired.contains(Pipeline.Rules.MentionAccept)
    for {
      afterWork <- all(distinct.map { d =>
        lazy val refusedLinks =
          d.provenance.sourceRecordIds.filter(workRefusals.contains)
        lazy val uncheckedLinks = d.provenance.sourceRecordIds.filter(workOutside.contains)
        workRefusals.get(d.decisionId) match {
          case Some(x) if d.decision == MatchOutcome.Accepted => rewrite(d, x)
          case _ if isDbM1(d) && refusedLinks.nonEmpty => rewriteLinkRefused(d, refusedLinks)
          case _ if isDbM1(d) && uncheckedLinks.nonEmpty =>
            rewriteLinkUnchecked(d, uncheckedLinks)
          case _ => Right(d)
        }
      })
      linkRefused = afterWork.filter(_.rulesFired.contains(ClusterPolicy.LinkRefusedRule))
      linkUnchecked = afterWork.filter(_.rulesFired.contains(ClusterPolicy.LinkUncheckedRule))
      researcherUniverse = members(index, EntityLevel.Researcher, Some(w))
      researcherForbidden = forbiddenPairs(conflicts, EntityLevel.Researcher)
      r0 = cluster(
        EntityLevel.Researcher,
        researcherUniverse,
        afterWork,
        researcherForbidden
      )
      r = r0.copy(
        linkRefused = IdEncoding.sortedDistinct(linkRefused.map(_.decisionId)),
        linkUnchecked = IdEncoding.sortedDistinct(linkUnchecked.map(_.decisionId))
      )
      researcherRefusals = refusedMap(r)
      out <- all(afterWork.map { d =>
        researcherRefusals.get(d.decisionId) match {
          case Some(x) if d.decision == MatchOutcome.Accepted => rewrite(d, x)
          case _ => Right(d)
        }
      })
      // DP-5 option (b) (H21): researcher clusters issued one researcherId by the unchanged
      // formula are merged when the anchor is verified and the merged cluster passes the checks.
      // Pairwise decisions (`out`) are not changed by a merge.
      merged = SharedIdMerge.researchers(
        index,
        r,
        researcherUniverse,
        researcherForbidden,
        out,
        conflicts
      )
    } yield ClusterRun(w, merged, out, differing)
  }
}
