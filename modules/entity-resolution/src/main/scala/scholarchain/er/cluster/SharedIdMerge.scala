package scholarchain.er.cluster

import scala.collection.mutable

import scholarchain.core.ids.{IdEncoding, Namespace, StableIds}
import scholarchain.core.model.{ExternalId, MatchDecision, MatchOutcome}
import scholarchain.er.exact.{ConflictReport, EntityLevel, ExactNamespace, ExactPolicy}
import scholarchain.er.input.CuratedIndex

/** A shared identifier of a merge: its namespace (for example `r1:orcid`, `w1:doi`) and the ID. */
final case class SharedId(namespace: String, id: String)

/**
 * One DP-5 merge (H21, option b; ER.md section 12.7): clusters that share a verified identifier
 * were joined into one. This is not a pairwise decision; it is recorded here and in the cluster
 * report.
 *
 * @param rule
 *   [[SharedIdMerge.Rule]].
 * @param sharedIds
 *   the verified identifiers the clusters share, sorted by ID.
 * @param clusters
 *   the first member of each joined cluster, sorted (byte-wise UTF-8).
 * @param mergedCluster
 *   the first member of the merged cluster.
 * @param size
 *   the number of members of the merged cluster.
 */
final case class ClusterMerge(
    rule: String,
    sharedIds: Vector[SharedId],
    clusters: Vector[String],
    mergedCluster: String,
    size: Int
)

/**
 * A collision on a shared identifier that is **not** merged: the identifier is not verified
 * ([[SharedIdMerge.UnverifiedCode]]), or the merged cluster would break a cluster-conflict check
 * ([[SharedIdMerge.ConflictCode]] followed by the section 12.3 codes). The run then fails closed.
 */
final case class ClusterUnmergeable(
    sharedIds: Vector[SharedId],
    clusters: Vector[String],
    reasonCodes: Vector[String],
    causes: Vector[String]
)

/**
 * DP-5 option (b) (H21; definitions in ER.md section 12.7 approved (H24 B1-B5)): clusters of one
 * level that share a verified identifier are merged when the merged cluster passes every
 * cluster-conflict check of section 12.3 (one value per single-valued authoritative namespace, the
 * same-work rule, the K1 rule). Otherwise nothing is merged and the collision stays, so the run
 * fails closed. The stable-ID formulas are unchanged; merged clusters get their IDs from the merged
 * membership.
 */
object SharedIdMerge {

  /** Rule name of a merge, recorded in [[ClusterMerge.rule]]. */
  val Rule: String = s"${ClusterPolicy.Version}:merge-shared-verified-id"

  /** First reason code of an unmergeable collision whose shared ID is not verified. */
  val UnverifiedCode: String = "UNMERGEABLE_UNVERIFIED_SHARED_ID"

  /** First reason code of an unmergeable collision that a cluster-conflict check forbids. */
  val ConflictCode: String = "UNMERGEABLE_CLUSTER_CONFLICT"

  /**
   * Work namespaces whose `w1:` record work ID counts as verified, approved (H21/H24): the
   * authoritative exact-ID namespaces DOI, arXiv and OpenAlex W. `w1:dblp:` (a DBLP record key
   * names one source record, not a work; not compared in `er-exact-id-v1`) and `wf1:` (a hashed
   * fallback) are not.
   */
  val VerifiedWorkNamespaces: Vector[(ExactNamespace, Namespace)] = Vector(
    ExactNamespace.Doi -> Namespace.Doi,
    ExactNamespace.Arxiv -> Namespace.Arxiv,
    ExactNamespace.OpenAlexWork -> Namespace.OpenAlex
  )

  /** Namespace label of a work ID: `w1:<ns>` or `wf1`. */
  def workNamespace(workId: String): String =
    if (workId.startsWith("w1:")) workId.split(':').take(2).mkString(":")
    else workId.takeWhile(_ != ':')

  /**
   * Reason code that follows [[ConflictCode]] when a pairwise decision stored as CONFLICT (or an
   * edge the cluster check refused, which is stored as CONFLICT) connects members of two of the
   * clusters being joined (H21; review R-ER-F1 MAJOR-1 and Q5). A REJECTED decision blocks as well
   * since `er-cluster-v2` (G11-1), with [[RejectedDecisionCode]].
   */
  val ConflictDecisionCode: String = "CLUSTER_CONFLICT_DECISION"

  /**
   * G11-1 (cannot-link, fail closed; closes Q5): reason code that follows [[ConflictCode]] when a
   * pairwise decision stored as REJECTED connects members of two of the clusters being joined. The
   * same code as the union-find refusal ([[ClusterPolicy.RejectedDecisionCode]]).
   */
  val RejectedDecisionCode: String = ClusterPolicy.RejectedDecisionCode

  /**
   * The K1 conflict-group key (`<ns>:<value>`, [[scholarchain.er.exact.ExactPolicy.groupKeyOf]]) of
   * a normalized value, when it is in `conflictKeys` (`ConflictReport.groupKeys`). A shared
   * identifier with such a key is disputed, so it is **not** verified (ER.md sections 5.1, 12.7).
   */
  private def k1Hit(ns: ExactNamespace, value: String, conflictKeys: Set[String]): Option[String] =
    ExactPolicy.groupKeyOf(ns, value).filter(conflictKeys.contains)

  /**
   * A record work ID is verified for `sw` when it is `w1:` of a namespace of
   * [[VerifiedWorkNamespaces]] and equals `StableIds.work` of a value that the record itself
   * carries in that namespace, normalized by the exact-ID rule (ER.md section 4.1), and the K1
   * group key of that value is not in `conflictKeys` (`ConflictReport.groupKeys`; review R-ER-F1
   * MAJOR-1).
   */
  def verifiedWorkId(
      index: CuratedIndex,
      sw: String,
      workId: String,
      conflictKeys: Set[String]
  ): Boolean =
    VerifiedWorkNamespaces.exists { (ens, cns) =>
      workId.startsWith(s"w1:${cns.key}:") &&
      index
        .identifiersOf(sw)
        .get(ens)
        .exists(r =>
          ens.normalize(r).toOption.exists { v =>
            StableIds.work(cns, v).toOption.contains(workId) && k1Hit(ens, v, conflictKeys).isEmpty
          }
        )
    }

  /** The K1 group keys in `conflictKeys` of the values behind a record work ID carried by `sw`. */
  private def workK1Keys(
      index: CuratedIndex,
      sw: String,
      workId: String,
      conflictKeys: Set[String]
  ): Vector[String] =
    VerifiedWorkNamespaces.flatMap { (ens, cns) =>
      index
        .identifiersOf(sw)
        .get(ens)
        .toVector
        .flatMap(r => ens.normalize(r).toOption.toVector)
        .filter(v => StableIds.work(cns, v).toOption.contains(workId))
        .flatMap(v => k1Hit(ens, v, conflictKeys).toVector)
    }

  /** Researcher anchors that count as verified: a verified ORCID (`r1:`), an OpenAlex A ID. */
  val VerifiedAnchorKinds: Map[String, String] =
    Map("orcid" -> "r1:orcid", "openalex" -> "sr1:openalex")

  /** The exact namespace of a researcher anchor kind, for its K1 group key. */
  private val AnchorNamespaces: Map[String, ExactNamespace] =
    Map("orcid" -> ExactNamespace.Orcid, "openalex" -> ExactNamespace.OpenAlexAuthor)

  private def firsts(result: ClusterResult, group: Vector[Int]): Vector[String] =
    IdEncoding.sortedDistinct(group.map(i => result.clusters(i).head))

  /**
   * Pairwise decisions stored as CONFLICT, or ACCEPTED edges the cluster check refused (stored as
   * CONFLICT after the rewrite), whose two sides lie in two different clusters of `group`.
   */
  private def conflictDecisions(
      result: ClusterResult,
      group: Vector[Int],
      decisions: Vector[MatchDecision]
  ): Vector[MatchDecision] = {
    val refusedIds = result.refused.map(_.decisionId).toSet
    between(result, group, decisions) { d =>
      d.decision == MatchOutcome.Conflict ||
      (d.decision == MatchOutcome.Accepted && refusedIds.contains(d.decisionId))
    }
  }

  /**
   * G11-1 (cannot-link): pairwise decisions stored as REJECTED whose two sides lie in two different
   * clusters of `group`.
   */
  private def rejectedDecisions(
      result: ClusterResult,
      group: Vector[Int],
      decisions: Vector[MatchDecision]
  ): Vector[MatchDecision] =
    between(result, group, decisions)(_.decision == MatchOutcome.Rejected)

  /** Decisions that satisfy `p` and connect two different clusters of `group`. */
  private def between(
      result: ClusterResult,
      group: Vector[Int],
      decisions: Vector[MatchDecision]
  )(p: MatchDecision => Boolean): Vector[MatchDecision] = {
    val set = group.toSet
    decisions.filter { d =>
      p(d) && ((
        result.clusterIndex.get(d.sourceId),
        result.clusterIndex.get(d.targetId)
      ) match {
        case (Some(i), Some(j)) => i != j && set.contains(i) && set.contains(j)
        case _ => false
      })
    }
  }

  /**
   * Merges each group (disjoint sets of cluster indices, each with its shared IDs) whose merged
   * cluster passes [[Clusters.violations]] and that no CONFLICT decision ([[ConflictDecisionCode]])
   * and no REJECTED decision ([[RejectedDecisionCode]], G11-1) connects; records the others as
   * unmergeable, each group as a whole.
   */
  private def mergeGroups(
      level: EntityLevel,
      result: ClusterResult,
      groups: Vector[(Vector[SharedId], Vector[Int])],
      universe: Vector[ClusterMember],
      forbidden: Map[String, Vector[(String, ExactNamespace, String)]],
      decisions: Vector[MatchDecision],
      unmergeable: Vector[ClusterUnmergeable]
  ): ClusterResult = {
    val byId = universe.map(m => m.id -> m).toMap
    val merges = Vector.newBuilder[ClusterMerge]
    val refused = Vector.newBuilder[ClusterUnmergeable]
    val joined = mutable.HashSet.empty[Int]
    val mergedClusters = Vector.newBuilder[Vector[String]]
    groups.foreach { (ids, group) =>
      val members = IdEncoding.sortedDistinct(group.flatMap(result.clusters))
      val blocking = conflictDecisions(result, group, decisions)
      val rejected = rejectedDecisions(result, group, decisions)
      def cited(ds: Vector[MatchDecision]) =
        ds.flatMap(d => Vector(d.decisionId, d.sourceId, d.targetId))
      val decisionPart =
        if (blocking.isEmpty && rejected.isEmpty) None
        else
          Some(
            (
              (if (blocking.nonEmpty) Vector(ConflictDecisionCode) else Vector.empty) ++
                (if (rejected.nonEmpty) Vector(RejectedDecisionCode) else Vector.empty),
              cited(blocking) ++ cited(rejected)
            )
          )
      (Clusters.violations(level, members.flatMap(byId.get), forbidden), decisionPart) match {
        case (None, None) =>
          joined ++= group
          mergedClusters += members
          merges += ClusterMerge(Rule, ids, firsts(result, group), members.head, members.size)
        case (v, dp) =>
          val codes = v.map(_._1).getOrElse(Vector.empty) ++ dp.map(_._1).getOrElse(Vector.empty)
          val causes = IdEncoding.sortedDistinct(
            v.map(_._2).getOrElse(Vector.empty) ++ dp.map(_._2).getOrElse(Vector.empty)
          )
          refused += ClusterUnmergeable(ids, firsts(result, group), ConflictCode +: codes, causes)
      }
    }
    val clusters = (result.clusters.zipWithIndex.collect {
      case (c, i) if !joined.contains(i) => c
    } ++ mergedClusters.result())
      .sortWith((a, b) => IdEncoding.compareUtf8(a.head, b.head) < 0)
    result.copy(
      clusters = clusters,
      merges = merges
        .result()
        .sortWith((a, b) => IdEncoding.compareUtf8(a.mergedCluster, b.mergedCluster) < 0),
      unmergeable = unmergeable ++ refused.result()
    )
  }

  private def sortGroups(
      gs: Vector[(Vector[SharedId], Vector[Int])]
  ): Vector[(Vector[SharedId], Vector[Int])] =
    gs.map((ids, g) => (ids.sortWith((a, b) => IdEncoding.compareUtf8(a.id, b.id) < 0), g.sorted))
      .sortBy(_._2.head)

  /**
   * Work level: clusters whose members carry the same **verified** record work ID (every carrier
   * verifies it, [[verifiedWorkId]]) are joined transitively into components; each component is
   * merged or refused as a whole. A record work ID shared by two clusters after the merge and not
   * verified is listed as unmergeable ([[UnverifiedCode]]); a record work ID whose value is a K1
   * conflict-group key (`conflicts.groupKeys`) is not verified, and its unmergeable entry adds the
   * `CLUSTER_CONFLICT_GROUP:<key>` codes (review R-ER-F1 MAJOR-1). A component that a CONFLICT
   * decision in `decisions`, or an edge refused by the cluster check, connects is refused
   * ([[ConflictDecisionCode]]); so is one that a REJECTED decision connects
   * ([[RejectedDecisionCode]], G11-1).
   */
  def works(
      index: CuratedIndex,
      result: ClusterResult,
      universe: Vector[ClusterMember],
      forbidden: Map[String, Vector[(String, ExactNamespace, String)]],
      conflicts: ConflictReport,
      decisions: Vector[MatchDecision]
  ): ClusterResult = {
    val keys = conflicts.groupKeys
    val shared = sharedRecordIds(index, result)
    val verified =
      shared.filter((rid, cs) => cs.forall((_, sw) => verifiedWorkId(index, sw, rid, keys)))
    val parent = mutable.HashMap.empty[Int, Int]
    def find(x: Int): Int = parent.get(x) match {
      case Some(p) if p != x => find(p)
      case _ => x
    }
    verified.toVector.sortWith((a, b) => IdEncoding.compareUtf8(a._1, b._1) < 0).foreach {
      (_, cs) =>
        val is = cs.map(_._1).distinct.sorted
        is.tail.foreach { i =>
          val (ra, rb) = (find(is.head), find(i))
          if (ra != rb) parent(math.max(ra, rb)) = math.min(ra, rb)
        }
    }
    val involved = verified.values.flatMap(_.map(_._1)).toVector.distinct
    val groups = involved
      .groupBy(find)
      .values
      .toVector
      .map { g =>
        val set = g.toSet
        val ids = verified.collect {
          case (rid, cs) if cs.exists(c => set.contains(c._1)) =>
            SharedId(workNamespace(rid), rid)
        }.toVector
        (ids, g)
      }
    val merged = mergeGroups(
      EntityLevel.Work,
      result,
      sortGroups(groups),
      universe,
      forbidden,
      decisions,
      Vector.empty
    )
    val unverified = sharedRecordIds(index, merged).toVector
      .filterNot((rid, cs) => cs.forall((_, sw) => verifiedWorkId(index, sw, rid, keys)))
      .sortWith((a, b) => IdEncoding.compareUtf8(a._1, b._1) < 0)
      .map { (rid, cs) =>
        val k1 = IdEncoding.sortedDistinct(cs.flatMap((_, sw) => workK1Keys(index, sw, rid, keys)))
        ClusterUnmergeable(
          Vector(SharedId(workNamespace(rid), rid)),
          firsts(merged, cs.map(_._1).distinct),
          UnverifiedCode +: k1.map(ClusterPolicy.groupCode),
          IdEncoding.sortedDistinct(cs.map(_._2))
        )
      }
    merged.copy(unmergeable = merged.unmergeable ++ unverified)
  }

  /**
   * Record work IDs carried by members of two or more clusters: (cluster index, `sw1:`) carriers.
   */
  private def sharedRecordIds(
      index: CuratedIndex,
      result: ClusterResult
  ): Map[String, Vector[(Int, String)]] = {
    val works = index.bibliography.works
    result.clusters.zipWithIndex
      .flatMap((c, i) => c.flatMap(sw => works.get(sw).map(r => r.workId -> (i, sw))))
      .groupMap(_._1)(_._2)
      .filter(_._2.map(_._1).distinct.size > 1)
  }

  /**
   * Researcher level: clusters issued one `researcherId` by the unchanged formula
   * ([[CanonicalResearchers.idOf]] over the ACCEPTED decisions inside each cluster) are merged when
   * the anchor is verified ([[VerifiedAnchorKinds]]), its K1 group key is not in
   * `conflicts.groupKeys` (review R-ER-F1 MAJOR-1; otherwise [[UnverifiedCode]] with the
   * `CLUSTER_CONFLICT_GROUP:<key>` code), no CONFLICT decision connects the clusters
   * ([[ConflictDecisionCode]]), no REJECTED decision connects them ([[RejectedDecisionCode]],
   * G11-1) and the merged cluster passes the checks.
   */
  def researchers(
      index: CuratedIndex,
      result: ClusterResult,
      universe: Vector[ClusterMember],
      forbidden: Map[String, Vector[(String, ExactNamespace, String)]],
      decisions: Vector[MatchDecision],
      conflicts: ConflictReport
  ): ClusterResult = {
    val keys = conflicts.groupKeys
    val edges = CanonicalResearchers.clusterEdges(result, decisions)
    val ids = result.clusters.zipWithIndex.flatMap { (c, i) =>
      CanonicalResearchers.idOf(index, c, edges.getOrElse(i, Vector.empty)).toOption.map(i -> _)
    }
    def k1Of(anchor: ExternalId): Option[String] =
      AnchorNamespaces.get(anchor.namespace).flatMap(ns => k1Hit(ns, anchor.id, keys))
    val colliding = ids.groupBy(_._2._1).filter(_._2.size > 1).toVector
    val (verified, unverified) =
      colliding.partition { (_, xs) =>
        val anchor = xs.head._2._2
        VerifiedAnchorKinds.contains(anchor.namespace) && k1Of(anchor).isEmpty
      }
    val groups = verified.map { (id, xs) =>
      (Vector(SharedId(VerifiedAnchorKinds(xs.head._2._2.namespace), id)), xs.map(_._1))
    }
    val notVerified = unverified
      .sortWith((a, b) => IdEncoding.compareUtf8(a._1, b._1) < 0)
      .map { (id, xs) =>
        val g = xs.map(_._1)
        val anchor = xs.head._2._2
        ClusterUnmergeable(
          Vector(SharedId(VerifiedAnchorKinds.getOrElse(anchor.namespace, anchor.namespace), id)),
          firsts(result, g),
          UnverifiedCode +: k1Of(anchor).map(ClusterPolicy.groupCode).toVector,
          Vector.empty
        )
      }
    mergeGroups(
      EntityLevel.Researcher,
      result,
      sortGroups(groups),
      universe,
      forbidden,
      decisions,
      notVerified
    )
  }
}
