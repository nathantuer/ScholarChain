package scholarchain.rag.runtime

import scholarchain.core.model.*

/**
 * Fixed templates that render typed assertions as text (RAG.md section 13.8; human safeguard 2).
 * Every claim text of an answer is produced here (review R-P9 M1). Every name, number, year, ID and
 * metric term in the output comes from an assertion or from a fixed term below; nothing else is
 * written.
 */
object ClaimRenderer {

  import ClaimPredicate as P

  /** The fixed metric term of each predicate. */
  def term(a: ClaimAssertion): String = a.predicate match {
    case P.PublicationCount => "publications"
    case P.DistinctCoauthorCount => "distinct coauthors"
    case P.TotalCoauthorOccurrences => "total coauthor occurrences"
    case P.AverageCoauthorsPerPaper => "average coauthors per paper"
    case P.MaximumCoauthorsOnOnePaper => "maximum coauthors on one paper"
    case P.MaximumTeamWork => "maximum-team work"
    case P.WorkAuthorCount => "authors"
    case P.WeightedDegree => "weighted degree"
    case P.ComponentMembership => "connected component"
    case P.ComponentSize => "component size"
    case P.CommunityMembership => "community"
    case P.CommunitySize => "community size"
    case P.BridgeScore => s"bridge score (${measureName(a.measure)})"
    case P.Coreness => "coreness"
    case P.DirectCollaboration => "joint publications"
    case P.PathLength => "shortest path hops"
    case P.PathHop => "path hop"
    case P.RankPosition => s"rank by ${metricName(a.measure)}"
    case P.IdentityResolution => "resolved from the name"
    case P.WorkTitle => "title"
    case P.WorkYear => "year"
    case P.TopicOf => "topic"
    case P.InstitutionOf => "institution"
    case P.AuthoredWork => "authored work"
    case P.WorkVenue => "venue"
    case P.CrossCommunityEdge => "cross-community joint publications"
    case P.SupportingWork => "supporting work"
    case P.IdentityMatchConfidence => "identity match confidence"
  }

  def measureName(m: Option[String]): String = m.flatMap(BridgeMeasure.fromWire) match {
    case Some(BridgeMeasure.ParticipationCoefficient) => "participation coefficient"
    case Some(BridgeMeasure.CrossCommunityDegree) => "cross-community degree"
    case Some(BridgeMeasure.CommunitiesConnected) => "communities connected"
    case None => "unnamed measure"
  }

  def metricName(m: Option[String]): String = m.flatMap(CollaborationMetric.fromWire) match {
    case Some(CollaborationMetric.PublicationCount) => "publications"
    case Some(CollaborationMetric.DistinctCoauthorCount) => "distinct coauthors"
    case Some(CollaborationMetric.TotalCoauthorOccurrences) => "total coauthor occurrences"
    case Some(CollaborationMetric.AverageCoauthorsPerPaper) => "average coauthors per paper"
    case Some(CollaborationMetric.MaximumCoauthorsOnOnePaper) => "maximum coauthors on one paper"
    case Some(CollaborationMetric.WeightedDegree) => "weighted degree"
    case Some(CollaborationMetric.BridgeScore) => "bridge score"
    case Some(CollaborationMetric.Coreness) => "coreness"
    case _ => "an unnamed metric"
  }

  /**
   * `name (id)`; a stored name that fails [[DisplayText.safe]] is never shown (R-P11-1D MINOR-1).
   */
  def label(id: String, names: Map[String, String]): String =
    DisplayText.label(id, names.get(id))

  private def valueText(a: ClaimAssertion, names: Map[String, String]): String =
    a.predicate match {
      case P.WorkTitle => "\"" + a.value + "\""
      case P.IdentityResolution => "\"" + a.value + "\""
      case P.ComponentMembership | P.CommunityMembership => a.value
      case P.MaximumTeamWork | P.SupportingWork | P.AuthoredWork | P.InstitutionOf =>
        label(a.value, names)
      case _ => a.value
    }

  /** The fixed filter sentence of a windowed assertion selected by `f` (decision S3). */
  def filterSentence(f: EligibilityFilter, window: String): String = f.kind match {
    case FilterKind.Topic =>
      s"Among researchers with at least one paper on the topic \"${f.value}\" in $window; " +
        s"counts cover all their papers in $window."
    case FilterKind.Venue =>
      s"Among researchers with at least one paper in the venue \"${f.value}\" in $window; " +
        s"counts cover all their papers in $window."
    case FilterKind.Institution =>
      s"Among researchers affiliated with \"${f.value}\" with at least one paper in $window; " +
        s"counts cover all their papers in $window."
  }

  /**
   * The text of a claim: one sentence per (subject, window) for single-subject predicates, one
   * sentence per pair or path assertion, then the filter sentences and the given fixed notes.
   */
  def render(
      as: Vector[ClaimAssertion],
      names: Map[String, String],
      notes: Map[String, String]
  ): String = {
    val single = as.filter(a => a.objectId.isEmpty)
    val paired = as.filter(_.objectId.isDefined)
    val singles = single
      .groupBy(a => (a.subjectId, a.predicate.subject, a.windowLabel))
      .toVector
      .sortBy((_, xs) => as.indexOf(xs.head))
      .map { case ((s, role, w), xs) =>
        val who = role match {
          case AssertionRole.Community => s"community $s"
          case AssertionRole.Component => s"component $s"
          case _ => label(s, names)
        }
        val head = w.fold(who)(win => s"$who in $win")
        head + ": " + xs.map(a => s"${term(a)} ${valueText(a, names)}").mkString("; ") + "."
      }
    val paths = paired.filter(a => a.predicate == P.PathLength || a.predicate == P.PathHop)
    val pathText = paths.map { a =>
      val (s, o) = (label(a.subjectId, names), label(a.objectId.get, names))
      a.predicate match {
        case P.PathLength =>
          s"Shortest path from $s to $o in ${a.windowLabel.getOrElse("")}: ${a.value} hops."
        case _ => s"Path hop ${a.value} in ${a.windowLabel.getOrElse("")}: $s to $o."
      }
    }
    val pairs = paired
      .filterNot(paths.contains)
      .groupBy(a => (a.subjectId, a.objectId.get, a.windowLabel))
      .toVector
      .sortBy((_, xs) => as.indexOf(xs.head))
      .map { case ((s, o, w), xs) =>
        val pair =
          if (xs.head.predicate.subject == AssertionRole.Community) s"communities $s and $o"
          else s"${label(s, names)} and ${label(o, names)}"
        val head = pair + w.fold("")(x => s" in $x")
        head + ": " + xs.map(a => s"${term(a)} ${valueText(a, names)}").mkString("; ") + "."
      }
    ((singles ++ pathText ++ pairs) ++ mandatory(as, notes)).mkString(" ")
  }

  /**
   * Sentences every claim text must carry whatever its body: the filter sentences of its windowed
   * assertions (decision S3) and the given fixed notes (for example N2 and N6 of review R-C9-2).
   */
  def mandatory(as: Vector[ClaimAssertion], notes: Map[String, String]): Vector[String] =
    filterSentences(as) ++ notes.toVector.sortBy(_._1).map(_._2)

  private def filterSentences(as: Vector[ClaimAssertion]): Vector[String] =
    as.filter(_.predicate.windowed)
      .flatMap(a => a.eligibilityFilters.map(f => (f, a.windowLabel.getOrElse(""))))
      .distinct
      .map((f, w) => filterSentence(f, w))

  /**
   * A rendered body followed by the mandatory sentences it does not already hold: the filter
   * sentences of the assertions, the `extra` sentences (the filters the workflow applied, review
   * R-P9 M2) and the fixed notes.
   */
  def withMandatory(
      body: String,
      as: Vector[ClaimAssertion],
      notes: Map[String, String],
      extra: Vector[String] = Vector.empty
  ): String = {
    val (filters, fixed) = mandatory(as, notes).splitAt(filterSentences(as).size)
    (body +: (filters ++ extra ++ fixed).distinct.filterNot(body.contains)).mkString(" ")
  }
}
