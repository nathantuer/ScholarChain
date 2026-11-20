package scholarchain.er.exact

import scholarchain.core.ids.IdEncoding
import scholarchain.core.layout.RecordKeys
import scholarchain.core.model.{ExactIdentifierOccurrence, IdentifierRelation, MatchCandidateKind}

/** What the exact path concluded for one pair. */
enum ExactOutcomeKind {

  /**
   * At least one authoritative SAME in a single-valued namespace (or in DOI or arXiv), no
   * authoritative DIFFERENT, and no shared value in a K1 conflict group: ACCEPTED, path `exact-id`.
   */
  case Accept

  /**
   * An authoritative SAME and another authoritative DIFFERENT of the same level, or an
   * authoritative SAME whose shared value is the key of a K1 conflict group: CONFLICT.
   */
  case Conflict

  /** No exact decision; the pair goes on to scoring (ER-B). */
  case NoDecision
}

/**
 * The exact-path result of one pair. `same`, `different` and `invalid` list authoritative
 * namespaces of the pair's level; `supportingSame` lists supporting namespaces (repository URL)
 * that are SAME, which never decide. `multiValued` lists single-valued namespaces in which one side
 * carries two or more distinct valid values; `conflictGroupKeys` lists the K1 conflict-group keys
 * that a shared value of the pair falls in. `rulesFired` is empty for `NoDecision`.
 */
final case class ExactOutcome(
    kind: ExactOutcomeKind,
    level: EntityLevel,
    same: Vector[ExactNamespace],
    different: Vector[ExactNamespace],
    invalid: Vector[ExactNamespace],
    supportingSame: Vector[ExactNamespace],
    rulesFired: Vector[String],
    reasonCodes: Vector[String],
    multiValued: Vector[ExactNamespace] = Vector.empty,
    conflictGroupKeys: Vector[String] = Vector.empty
)

/** The exact-identifier decision policy `er-exact-policy-v1` (ER.md section 5). */
object ExactPolicy {

  val Version: String = "er-exact-policy-v1"

  /** The match-path rule entry of every exact decision (convention O1). */
  val PathRule: String = "path:exact-id"

  /** Rule ID: an authoritative SAME without an authoritative DIFFERENT. */
  val AcceptRule: String = s"$Version:authoritative-same"

  /** Rule ID: an authoritative SAME together with another authoritative DIFFERENT. */
  val ConflictRule: String = s"$Version:authoritative-conflict"

  /** Rule ID: an authoritative SAME whose shared value is a K1 conflict-group key. */
  val ConflictGroupRule: String = s"$Version:conflict-group"

  /**
   * Namespaces that name exactly one entity, so one entity must carry at most one value (ER.md
   * section 5.1). DOI and arXiv may be multi-valued (versions, related records); repository URLs
   * are supporting.
   */
  val SingleValued: Set[ExactNamespace] = Set(
    ExactNamespace.Orcid,
    ExactNamespace.OpenAlexAuthor,
    ExactNamespace.S2Author,
    ExactNamespace.OpenAlexWork
  )

  /**
   * Two namespaces that are forms of one identifier of one entity (Semantic Scholar paper and
   * corpus ID). A DIFFERENT in one never counts against a SAME in the other.
   */
  def siblings(a: ExactNamespace, b: ExactNamespace): Boolean =
    Set(a, b) == Set(ExactNamespace.S2Paper, ExactNamespace.S2Corpus)

  /** The entity level a candidate kind compares. */
  def levelOf(kind: MatchCandidateKind): EntityLevel = kind match {
    case MatchCandidateKind.WorkWork => EntityLevel.Work
    case MatchCandidateKind.MentionMention | MatchCandidateKind.MentionPersonRecord =>
      EntityLevel.Researcher
  }

  /**
   * The K1 partition key of a normalized value of `ns` (`RecordKeys.exactIdentifierPartition` over
   * the core namespace key), or None for namespaces without a core key (no K1 group can exist).
   */
  def groupKeyOf(ns: ExactNamespace, value: String): Option[String] =
    ns.coreKey.map(k => RecordKeys.exactIdentifierPartition(k, value))

  /**
   * Decides the exact path for a pair at `level`. Comparisons of another level are ignored (a
   * cross-level combination never makes a conflict); supporting namespaces never decide.
   * `conflictGroupKeys` are the keys of the K1 conflict groups (`ConflictReport.groupKeys`); it is
   * a required input so that no caller can accept a pair without consulting K1.
   */
  def decide(
      level: EntityLevel,
      comparisons: Vector[NamespaceComparison],
      conflictGroupKeys: Set[String]
  ): ExactOutcome = {
    val atLevel = comparisons.filter(_.namespace.level == level).sortBy(_.namespace.ordinal)
    val auth = atLevel.filter(_.namespace.isAuthoritative)
    def nss(s: ComparisonState) = auth.filter(_.state == s).map(_.namespace)
    val same = nss(ComparisonState.Same)
    val different = nss(ComparisonState.Different)
    val invalid = nss(ComparisonState.Invalid)
    val supportingSame = atLevel
      .filter(c => !c.namespace.isAuthoritative && c.state == ComparisonState.Same)
      .map(_.namespace)
    val multiValued = auth
      .filter(c =>
        SingleValued.contains(c.namespace) && (c.leftValues.size > 1 || c.rightValues.size > 1)
      )
      .map(_.namespace)
    val sameComparisons = auth.filter(_.state == ComparisonState.Same)
    val groupHits = IdEncoding.sortedDistinct(
      sameComparisons.flatMap(c =>
        c.sharedValues.flatMap(v => groupKeyOf(c.namespace, v)).filter(conflictGroupKeys.contains)
      )
    )
    val acceptable = same.filterNot(multiValued.contains)
    val detail =
      same.map(n => s"EXACT_SAME_${n.reasonLabel}") ++
        sameComparisons.flatMap(c =>
          c.sharedValues.map(v => s"EXACT_SAME_${c.namespace.reasonLabel}:$v")
        ) ++
        different.map(n => s"EXACT_DIFFERENT_${n.reasonLabel}") ++
        invalid.map(n => s"EXACT_INVALID_${n.reasonLabel}") ++
        multiValued.map(n => s"EXACT_MULTI_VALUED_${n.reasonLabel}") ++
        supportingSame.map(n => s"SUPPORTING_SAME_${n.reasonLabel}")
    // Semantic Scholar paper and corpus IDs name the same paper in two forms (NIT-8): a SAME in one
    // and a DIFFERENT in the other is a data inconsistency, not a conflict pair (ER.md section 5.1).
    val pairConflict =
      same.exists(s => different.exists(d => d != s && !siblings(s, d)))
    def outcome(kind: ExactOutcomeKind, rules: Vector[String], codes: Vector[String]) =
      ExactOutcome(
        kind,
        level,
        same,
        different,
        invalid,
        supportingSame,
        rules,
        codes ++ detail,
        multiValued,
        groupHits
      )
    if (pairConflict || groupHits.nonEmpty) {
      val rules = Vector(PathRule) ++
        (if (pairConflict) Vector(ConflictRule) else Vector.empty) ++
        (if (groupHits.nonEmpty) Vector(ConflictGroupRule) else Vector.empty)
      val codes = (if (pairConflict) Vector("EXACT_ID_CONFLICT") else Vector.empty) ++
        (if (groupHits.nonEmpty)
           "EXACT_ID_CONFLICT_GROUP" +: groupHits.map(k => s"EXACT_ID_CONFLICT_GROUP:$k")
         else Vector.empty)
      outcome(ExactOutcomeKind.Conflict, rules, codes)
    } else if (acceptable.nonEmpty && different.isEmpty)
      outcome(ExactOutcomeKind.Accept, Vector(PathRule, AcceptRule), Vector("EXACT_ID_SAME"))
    else if (same.nonEmpty && different.nonEmpty)
      outcome(
        ExactOutcomeKind.NoDecision,
        Vector.empty,
        Vector("EXACT_SAME_WITH_SIBLING_DIFFERENT")
      )
    else if (same.nonEmpty)
      outcome(ExactOutcomeKind.NoDecision, Vector.empty, Vector("EXACT_SAME_ONLY_MULTI_VALUED"))
    else
      outcome(ExactOutcomeKind.NoDecision, Vector.empty, Vector("EXACT_NO_AUTHORITATIVE_SAME"))
  }
}

/** The values of one conflict-group member in one namespace. */
final case class MemberValues(member: String, values: Vector[String])

/** A namespace in which members of one group disagree. */
final case class Disagreement(namespace: ExactNamespace, members: Vector[MemberValues])

/**
 * One K1 group whose members disagree. `groupKey` is the core partition key `<namespace>:<value>`
 * (`RecordKeys.exactIdentifierPartition`); `members` are the sorted entity IDs sharing it (`sw1:`
 * for work-level, `am1:` for researcher-level identifiers).
 */
final case class ConflictGroup(
    groupKey: String,
    namespace: ExactNamespace,
    level: EntityLevel,
    members: Vector[String],
    disagreements: Vector[Disagreement]
)

/** Deterministic K1 conflict report: groups sorted by `groupKey` (byte-wise UTF-8). */
final case class ConflictReport(
    policyVersion: String,
    groupsExamined: Int,
    multiMemberGroups: Int,
    conflictGroups: Vector[ConflictGroup]
) {

  /** The group keys that block exact acceptance (ER.md section 5.1). */
  def groupKeys: Set[String] = conflictGroups.map(_.groupKey).toSet
}

object ConflictReport {

  /** A report over no occurrences: no group blocks anything. */
  val empty: ConflictReport = ConflictReport(ExactPolicy.Version, 0, 0, Vector.empty)
}

/**
 * K1 grouping over `ExactIdentifierOccurrence` (CONTRACTS.md section 5.8; ER.md section 5.3).
 * Entity resolution groups occurrences by `<namespace>:<value>`; a group is a conflict group when
 * two of its members both carry values in another authoritative namespace of the same level and
 * those value sets are disjoint.
 */
object ConflictGroups {

  /**
   * The entity-resolution namespace and entity of an occurrence, or None when the occurrence is not
   * used for exact identity:
   *   - `RECORD_ID` / `WORK_ID` in `doi`, `arxiv`, `openalex` (`W`): work level, entity `sw1:`;
   *   - `AUTHOR_ID` in `orcid`, `openalex` (`A`): researcher level, entity `am1:`;
   *   - everything else (`dblp`, `dblp-pid`, `RELATED_WORK_ID`, `CLAIMED_WORK_ID`): None.
   */
  def classify(o: ExactIdentifierOccurrence): Option[(ExactNamespace, String)] =
    (o.relation, o.namespace) match {
      case (IdentifierRelation.RecordId | IdentifierRelation.WorkId, ns) =>
        val en = ns match {
          case "doi" => Some(ExactNamespace.Doi)
          case "arxiv" => Some(ExactNamespace.Arxiv)
          case "openalex" if o.value.startsWith("W") => Some(ExactNamespace.OpenAlexWork)
          case _ => None
        }
        for { n <- en; sw <- o.sourceWorkId } yield (n, sw)
      case (IdentifierRelation.AuthorId, ns) =>
        val en = ns match {
          case "orcid" => Some(ExactNamespace.Orcid)
          case "openalex" if o.value.startsWith("A") => Some(ExactNamespace.OpenAlexAuthor)
          case _ => None
        }
        for { n <- en; m <- o.mentionId } yield (n, m)
      case _ => None
    }

  def detect(occurrences: Iterable[ExactIdentifierOccurrence]): ConflictReport = {
    val classified = occurrences.toVector.flatMap(o => classify(o).map(c => (o, c._1, c._2)))
    val byEntity: Map[String, Map[ExactNamespace, Vector[String]]] =
      classified
        .groupBy(_._3)
        .view
        .mapValues(xs =>
          xs.groupBy(_._2).view.mapValues(ys => IdEncoding.sortedDistinct(ys.map(_._1.value))).toMap
        )
        .toMap
    val groups = classified
      .groupBy(x => RecordKeys.exactIdentifierPartition(x._1.namespace, x._1.value))
      .toVector
      .sortWith((a, b) => IdEncoding.compareUtf8(a._1, b._1) < 0)
    val examined = groups.map { case (key, xs) =>
      val ns = xs.head._2
      val members = IdEncoding.sortedDistinct(xs.map(_._3))
      val others = ExactNamespace
        .ofLevel(ns.level)
        .filter(o => o.isAuthoritative && o != ns)
      val disagreements = others.flatMap { other =>
        val withValues = members.flatMap(m =>
          byEntity.getOrElse(m, Map.empty).get(other).filter(_.nonEmpty).map(MemberValues(m, _))
        )
        val disjointPair = withValues.combinations(2).exists {
          case Vector(a, b) => a.values.toSet.intersect(b.values.toSet).isEmpty
          case _ => false
        }
        if (disjointPair) Some(Disagreement(other, withValues)) else None
      }
      (key, ns, members, disagreements)
    }
    ConflictReport(
      ExactPolicy.Version,
      examined.size,
      examined.count(_._3.size > 1),
      examined.collect {
        case (key, ns, members, ds) if members.size > 1 && ds.nonEmpty =>
          ConflictGroup(key, ns, ns.level, members, ds)
      }
    )
  }
}
