package scholarchain.er.cluster

import scholarchain.core.ids.{IdEncoding, IdentityAnchor, RunIds, StableIds}
import scholarchain.core.model.{
  CanonicalResearcher,
  ExternalId,
  MatchDecision,
  MatchOutcome,
  Provenance,
  SchemaVersions,
  SnapshotRef
}
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.er.decision.{DecisionContext, ExactDecisions}
import scholarchain.er.exact.{ExactNamespace, ExactPolicy}
import scholarchain.er.input.CuratedIndex

/**
 * Canonical researchers (`CanonicalResearcher` v1) from researcher clusters (ER.md section 12.4).
 * Every author mention of the index belongs to exactly one canonical researcher.
 */
object CanonicalResearchers {

  /** Reason code of the ORCID that supports an `r1:` ID (`EXACT_SAME_ORCID:<iD>`). */
  def orcidSameCode(orcid: String): String =
    s"EXACT_SAME_${ExactNamespace.Orcid.reasonLabel}:$orcid"

  /**
   * An applied edge that verifies an ORCID for its cluster (X3): ACCEPTED, `path:exact-id`,
   * `state:verified`, with the reason code `EXACT_SAME_ORCID:<iD>`.
   */
  def verifiesOrcid(d: MatchDecision, orcid: String): Boolean =
    d.decision == MatchOutcome.Accepted &&
      d.rulesFired.headOption.contains(ExactPolicy.PathRule) &&
      d.rulesFired.contains(ExactDecisions.StateVerified) &&
      d.reasonCodes.contains(orcidSameCode(orcid))

  private def normalized(index: CuratedIndex, ids: Vector[String], ns: ExactNamespace) =
    IdEncoding.sortedDistinct(
      ids.flatMap(id => index.identifiersOf(id).get(ns).flatMap(r => ns.normalize(r).toOption))
    )

  private def snapshotOrder(a: SnapshotRef, b: SnapshotRef): Boolean = {
    val k = IdEncoding.compareUtf8(a.sourceType.wire, b.sourceType.wire)
    if (k != 0) k < 0 else IdEncoding.compareUtf8(a.snapshot, b.snapshot) < 0
  }

  /**
   * The display name: the most frequent raw name of the members (stripped), ties broken by the
   * smallest name in byte-wise UTF-8 order.
   */
  def displayName(names: Vector[String]): Option[String] =
    names
      .groupBy(identity)
      .toVector
      .sortWith { (a, b) =>
        if (a._2.size != b._2.size) a._2.size > b._2.size
        else IdEncoding.compareUtf8(a._1, b._1) < 0
      }
      .headOption
      .map(_._1)

  /** The verified ORCID of a cluster: exactly one normalized ORCID and an edge verifying it. */
  private def verifiedOrcidOf(
      index: CuratedIndex,
      mentionIds: Vector[String],
      appliedEdges: Vector[MatchDecision]
  ): Option[String] =
    normalized(index, mentionIds, ExactNamespace.Orcid) match {
      case Vector(o) if appliedEdges.exists(verifiesOrcid(_, o)) => Some(o)
      case _ => None
    }

  /**
   * The `researcherId` and identity anchor of a cluster (section 12.4, formula unchanged): `r1:` of
   * a verified ORCID, otherwise `sr1:` of `IdentityAnchor.select` over the members' OpenAlex author
   * IDs and `am1:` IDs. Shared by [[researcher]] and the DP-5 merge ([[SharedIdMerge]]), so both
   * apply one formula.
   */
  def idOf(
      index: CuratedIndex,
      members: Vector[String],
      appliedEdges: Vector[MatchDecision]
  ): Either[String, (String, ExternalId)] = {
    val mentionIds = IdEncoding.sortedDistinct(members)
    verifiedOrcidOf(index, mentionIds, appliedEdges) match {
      case Some(o) =>
        StableIds.researcherFromOrcid(o).map(id => (id, ExternalId("orcid", o)))
      case None =>
        val candidates =
          normalized(index, mentionIds, ExactNamespace.OpenAlexAuthor)
            .map(IdentityAnchor.OpenAlexAuthor(_)) ++
            mentionIds.map(IdentityAnchor.Mention(_))
        for {
          a <- IdentityAnchor.select(candidates).toRight("no identity anchor")
          id <- StableIds.scholarChainResearcher(a)
        } yield (id, ExternalId(a.kind, a.value))
    }
  }

  /**
   * Builds one canonical researcher for a cluster.
   *
   *   - `researcherId`: `r1:orcid:<iD>` only when the cluster holds exactly one ORCID and an
   *     ACCEPTED edge inside the cluster (applied or redundant) verifies it ([[verifiesOrcid]]);
   *     otherwise `sr1:` of the anchor chosen by `IdentityAnchor.select` over the members' OpenAlex
   *     author IDs and `am1:` IDs.
   *   - `orcid`: the verified ORCID of an `r1:` researcher, else None.
   *   - `externalIds`: every normalized ORCID and OpenAlex author ID the members carry (as asserted
   *     by the sources, verified or not), sorted by namespace and ID.
   *   - `nameVariants`: the distinct stripped raw names, sorted; `displayName`: [[displayName]].
   *   - `mentionIds`, `institutionIds`: sorted and distinct.
   *   - provenance: `SCHOLARCHAIN`, the run, the member mentions and the ACCEPTED decisions inside
   *     the cluster, applied or redundant (NIT-5).
   */
  def researcher(
      index: CuratedIndex,
      members: Vector[String],
      appliedEdges: Vector[MatchDecision],
      ctx: DecisionContext
  ): Either[String, CanonicalResearcher] = {
    val b = index.bibliography
    val mentionIds = IdEncoding.sortedDistinct(members)
    val records = mentionIds.flatMap(b.mentions.get)
    val orcids = normalized(index, mentionIds, ExactNamespace.Orcid)
    val openAlex = normalized(index, mentionIds, ExactNamespace.OpenAlexAuthor)
    val verifiedOrcid = verifiedOrcidOf(index, mentionIds, appliedEdges)
    val names = records.map(_.rawName.strip()).filter(_.nonEmpty)
    for {
      _ <- Either.cond(
        records.size == mentionIds.size,
        (),
        s"cluster ${mentionIds.head}: a member has no author-mention record"
      )
      name <- displayName(names).toRight(s"cluster ${mentionIds.head}: no member has a name")
      idAndAnchor <- idOf(index, mentionIds, appliedEdges)
      snapshot <- RunIds.snapshotLabel(ctx.runId)
      record = CanonicalResearcher(
        researcherId = idAndAnchor._1,
        schemaVersion = SchemaVersions.Current,
        displayName = name,
        nameVariants = IdEncoding.sortedDistinct(names),
        orcid = verifiedOrcid,
        identityAnchor = idAndAnchor._2,
        externalIds = openAlex.map(ExternalId("openalex", _)) ++ orcids.map(ExternalId("orcid", _)),
        mentionIds = mentionIds,
        institutionIds = IdEncoding.sortedDistinct(records.flatMap(_.institutionIds)),
        policyVersion = ClusterPolicy.Version,
        provenance = Provenance(
          sourceType = scholarchain.core.model.SourceType.ScholarChain,
          snapshot = snapshot,
          sourceRecordIds = IdEncoding.sortedDistinct(mentionIds ++ appliedEdges.map(_.decisionId)),
          runId = ctx.runId,
          schemaVersion = SchemaVersions.Current,
          upstreamSnapshots = records
            .flatMap(m =>
              SnapshotRef(m.provenance.sourceType, m.provenance.snapshot) +:
                m.provenance.upstreamSnapshots
            )
            .distinct
            .sortWith(snapshotOrder),
          policyVersion = Some(ClusterPolicy.Version)
        )
      )
      valid <- Validation
        .validate(record)
        .left
        .map(es =>
          s"cluster ${mentionIds.head}: " + es.map(e => s"${e.path}: ${e.message}").mkString("; ")
        )
    } yield valid
  }

  /**
   * The ACCEPTED researcher decisions of `run` whose two sides are in one cluster, applied or
   * redundant (MAJOR-2), grouped by cluster index; each `decisionId` once.
   */
  def clusterEdges(run: ClusterRun): Map[Int, Vector[MatchDecision]] =
    clusterEdges(run.researchers, run.decisions)

  /** [[clusterEdges]] over one researcher `result` and its `decisions`. */
  def clusterEdges(
      result: ClusterResult,
      decisions: Vector[MatchDecision]
  ): Map[Int, Vector[MatchDecision]] = {
    val idx = result.clusterIndex
    decisions
      .filter(d =>
        d.decision == MatchOutcome.Accepted &&
          ClusterPolicy.levelOf(d).contains(scholarchain.er.exact.EntityLevel.Researcher)
      )
      .groupBy(_.decisionId)
      .values
      .map(_.head)
      .toVector
      .collect {
        case d if idx.contains(d.sourceId) && idx.get(d.sourceId) == idx.get(d.targetId) =>
          idx(d.sourceId) -> d
      }
      .groupMap(_._1)(_._2)
      .view
      .mapValues(_.sortWith((a, b) => IdEncoding.compareUtf8(a.decisionId, b.decisionId) < 0))
      .toMap
  }

  /**
   * One canonical researcher per researcher cluster of `run`, sorted by `researcherId`. `r1:` is
   * decided on every ACCEPTED decision inside the cluster, applied or redundant ([[clusterEdges]];
   * MAJOR-2), and provenance cites them all (NIT-5). A `researcherId` issued to two or more
   * clusters fails the call (O11 Q3, BLOCKER-1; the permanent rule is DP-5): the Left lists each
   * colliding ID with every cluster (its first mention) and anchor. Every failure is listed in one
   * Left; nothing invalid is returned.
   */
  def build(
      index: CuratedIndex,
      run: ClusterRun,
      ctx: DecisionContext
  ): Either[String, Vector[CanonicalResearcher]] =
    buildAll(index, run, ctx).flatMap { rs =>
      val collisions = collisionsOf(rs)
      if (collisions.isEmpty) Right(rs)
      else
        Left(
          IdEncoding
            .sortedDistinct(collisions.keys)
            .map { id =>
              val clusters = collisions(id).map(r =>
                s"cluster ${r.mentionIds.head} (anchor ${r.identityAnchor.namespace}:" +
                  s"${r.identityAnchor.id})"
              )
              s"$CollisionPrefix $id issued to ${clusters.size} clusters: " +
                clusters.mkString(", ")
            }
            .mkString("\n")
        )
    }

  /**
   * One record per researcher cluster, sorted by `researcherId`, **without** the collision check
   * (so a collision diagnostic can be built, ER-C2 deliverable 5). Every per-cluster failure is
   * listed in one Left.
   */
  def buildAll(
      index: CuratedIndex,
      run: ClusterRun,
      ctx: DecisionContext
  ): Either[String, Vector[CanonicalResearcher]] = {
    val edgesByCluster = clusterEdges(run)
    val built = run.researchers.clusters.zipWithIndex.map { (members, i) =>
      researcher(index, members, edgesByCluster.getOrElse(i, Vector.empty), ctx)
    }
    val errors = built.collect { case Left(m) => m }
    if (errors.nonEmpty) Left(errors.mkString("\n"))
    else
      Right(
        built
          .collect { case Right(r) => r }
          .sortWith((a, b) => IdEncoding.compareUtf8(a.researcherId, b.researcherId) < 0)
      )
  }

  /** Every `researcherId` issued to two or more records, with those records (O11 Q3, DP-5). */
  def collisionsOf(rs: Vector[CanonicalResearcher]): Map[String, Vector[CanonicalResearcher]] =
    rs.groupBy(_.researcherId).filter(_._2.size > 1)

  /**
   * First words of every researcherId collision message. Under H21 (DP-5 option b) every collision
   * on a verified shared ID that the conflict checks allow is merged before this check
   * ([[SharedIdMerge]]); a collision that remains is unmergeable and fails the run.
   */
  val CollisionPrefix: String = "RESEARCHER_ID_COLLISION_UNMERGEABLE:"
}
