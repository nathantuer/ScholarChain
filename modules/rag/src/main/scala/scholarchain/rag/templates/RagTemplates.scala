package scholarchain.rag.templates

import scholarchain.core.model.TimeWindow
import scholarchain.rag.templates.TextFormat.*

/**
 * The `rag-summary-v1` templates (RAG.md sections 1.1-1.5, 2): pure functions from facts to text,
 * evidence IDs and `metricsUsed`. No clock, locale, randomness, map iteration order or LLM. Every
 * optional fact is an `Option` (or an empty vector): absent means the clause is not written and no
 * `metricsUsed` key is recorded. Every printed number is a `metricsUsed` value or a year of a
 * listed edge or work node. Researcher and community wording follows Phase 6 `researcherText` and
 * `communityText` sentence for sentence. Any change here is `rag-summary-v2`.
 */
object RagTemplates {

  val TemplateVersion: String = "rag-summary-v1"

  /** Most rows of an aggregate listed in `evidenceIds` (as Phase 6). */
  val AggregateEvidenceLimit: Int = 20

  val TopCoauthors: Int = 5
  val RepresentativeWorks: Int = 3
  val MaxTopics: Int = 5
  val TopMembers: Int = 5
  val MaxAuthors: Int = 20
  val InstitutionResearchers: Int = 10
  val InstitutionWorks: Int = 5
  val InstitutionTopics: Int = 5

  /** Smallest community that gets a document in every window (O7 O-1, Phase 6 value). */
  val MinCommunitySize: Long = 5L

  final case class Coauthor(
      id: String,
      name: String,
      joint: Long,
      first: Option[Int],
      last: Option[Int],
      edgeId: String,
      coauthorEdgeId: Option[String]
  )

  final case class WorkRef(
      id: String,
      title: Option[String],
      year: Option[Int],
      authorshipIds: Vector[String]
  )

  final case class TopicRef(id: String, name: String)

  /** One year of the works-by-year aggregate, with the authorships it counts. */
  final case class YearCount(year: Int, works: Long)

  final case class ResearcherWindowFacts(
      id: String,
      name: String,
      window: TimeWindow,
      publications: Long,
      coauthors: Long,
      occurrences: Long,
      average: Double,
      maxTeam: Long,
      weightedDegree: Double,
      identityStatus: String,
      ambiguousLinks: Long,
      componentId: String,
      componentSize: Option[Long],
      communityId: Option[String],
      communitySize: Option[Long],
      participation: Option[Double],
      communitiesConnected: Option[Double],
      crossDegree: Option[Double],
      coreness: Option[Int],
      topCoauthors: Vector[Coauthor],
      works: Vector[WorkRef],
      topics: Vector[TopicRef],
      topicEdgeIds: Vector[String],
      worksByYear: Vector[YearCount],
      worksByYearAuthorships: Vector[String]
  )

  final case class Member(id: String, name: String, weightedDegree: Option[Double])

  final case class CommunityFacts(
      id: String,
      window: TimeWindow,
      size: Long,
      members: Vector[Member],
      crossCommunities: Long,
      crossJoint: Long,
      partners: Vector[String]
  )

  final case class VenueRef(id: String, name: String, venueType: Option[String], edgeId: String)

  final case class Author(id: String, name: String, authorshipIds: Vector[String])

  final case class PaperFacts(
      id: String,
      window: TimeWindow,
      title: Option[String],
      year: Int,
      teamSize: Option[Int],
      sourceWorkCount: Option[Int],
      venue: Option[VenueRef],
      topics: Vector[TopicRef],
      topicEdgeIds: Vector[String],
      authors: Vector[Author],
      authorCount: Long
  )

  final case class AffiliatedResearcher(id: String, name: String, works: Long, edgeId: String)

  final case class TopicCount(id: String, name: String, works: Long)

  /**
   * An institution's facts. `works` are the affiliated works listed (year descending, ties ID); the
   * aggregates count every affiliated researcher and work. `allEdgeIds`/`allWorkEvidence` hold
   * every counted row when there are at most [[AggregateEvidenceLimit]] of them.
   */
  final case class InstitutionFacts(
      id: String,
      window: TimeWindow,
      name: String,
      countryCode: Option[String],
      researcherCount: Long,
      researchers: Vector[AffiliatedResearcher],
      allEdgeIds: Vector[String],
      workCount: Long,
      works: Vector[WorkRef],
      allWorkEvidence: Vector[String],
      topics: Vector[TopicCount],
      topicEdgeIds: Vector[String]
  )

  /** One rendered document: text, evidence IDs (unsorted) and `metricsUsed`. */
  final case class Rendered(text: String, evidence: Vector[String], metrics: Map[String, String])

  private def limitNote(n: Long, listed: String): String =
    if (n <= AggregateEvidenceLimit) listed
    else s"more than $AggregateEvidenceLimit rows; the source rule's table key"

  // ---- 1.1 Windowed researcher profile.

  def researcherWindowSource(f: ResearcherWindowFacts): String =
    s"edges/type=authored/window=all: the rows with fromId = ${f.id} joined with " +
      s"nodes/type=work/window=all on toId whose year lies in ${f.window.label}; per year the number " +
      "of distinct work IDs"

  def researcherText(f: ResearcherWindowFacts): String = {
    val b = new StringBuilder
    b ++= s"Researcher ${f.name} (${f.id}) in window ${f.window.label}: "
    b ++= s"${counted(f.publications, "publication", "publications")}, "
    b ++= s"${counted(f.coauthors, "distinct coauthor", "distinct coauthors")}, "
    b ++= s"${counted(f.occurrences, "coauthor occurrence", "coauthor occurrences")}, "
    b ++= s"on average ${countedNum(f.average, "coauthor", "coauthors")} per paper, "
    b ++= s"at most ${counted(f.maxTeam, "coauthor", "coauthors")} on one paper, "
    b ++= s"weighted degree ${num(f.weightedDegree)}. "
    b ++= s"Identity status ${f.identityStatus}; "
    b ++= s"${counted(f.ambiguousLinks, "ambiguous coauthor link", "ambiguous coauthor links")}. "
    b ++= s"Component ${f.componentId}"
    f.componentSize.foreach(s => b ++= s" with ${counted(s, "researcher", "researchers")}")
    b ++= ". "
    f.communityId.foreach { c =>
      b ++= s"Community $c"
      f.communitySize.foreach(s => b ++= s" with ${counted(s, "researcher", "researchers")}")
      b ++= ". "
    }
    val bridge = Vector(
      f.participation.map(v => s"participation coefficient ${num(v)}"),
      f.communitiesConnected.map(v =>
        s"${countedNum(v, "community connected", "communities connected")}"
      ),
      f.crossDegree.map(v => s"cross-community degree ${num(v)}")
    ).flatten
    if (bridge.nonEmpty) b ++= s"Bridge measures: ${bridge.mkString(", ")}. "
    f.coreness.foreach(k => b ++= s"Coreness $k. ")
    if (f.topCoauthors.nonEmpty)
      b ++= "Top coauthors by joint publications: " + f.topCoauthors
        .map(c =>
          s"${c.name} (${c.id}), ${counted(c.joint, "joint publication", "joint publications")}" +
            years(c.first, c.last)
        )
        .mkString("; ") + ". "
    if (f.works.nonEmpty)
      b ++= "Representative works (attaining the maximum team size): " +
        f.works.map(w => titled(w.id, w.title, w.year)).mkString("; ") + ". "
    if (f.topics.nonEmpty)
      b ++= "Topics: " + f.topics.map(t => s"${t.name} (${t.id})").mkString("; ") + ". "
    if (f.worksByYear.nonEmpty)
      b ++= "Publications by year: " +
        f.worksByYear.map(y => s"${y.year}: ${y.works}").mkString("; ") + ". "
    b.result().trim
  }

  def researcher(f: ResearcherWindowFacts): Rendered = {
    val total = f.worksByYear.map(_.works).sum
    val ev = Vector(f.id, f.componentId) ++ f.communityId.toVector ++
      f.topCoauthors.flatMap(c => Vector(c.id, c.edgeId) ++ c.coauthorEdgeId) ++
      f.works.flatMap(w => w.id +: w.authorshipIds) ++ f.topics.map(_.id) ++ f.topicEdgeIds ++
      (if (f.worksByYearAuthorships.size <= AggregateEvidenceLimit) f.worksByYearAuthorships
       else Vector.empty)
    val m = Map(
      "publicationCount" -> f.publications.toString,
      "distinctCoauthorCount" -> f.coauthors.toString,
      "totalCoauthorOccurrences" -> f.occurrences.toString,
      "averageCoauthorsPerPaper" -> f.average.toString,
      "maximumCoauthorsOnOnePaper" -> f.maxTeam.toString,
      "weightedDegree" -> f.weightedDegree.toString,
      "ambiguousCoauthorLinks" -> f.ambiguousLinks.toString,
      "identityStatus" -> f.identityStatus,
      "componentId" -> f.componentId
    ) ++ f.componentSize.map("componentSize" -> _.toString) ++
      f.communityId.map("communityId" -> _) ++
      f.communitySize.map("communitySize" -> _.toString) ++
      f.participation.map("participationCoefficient" -> _.toString) ++
      f.communitiesConnected.map("communitiesConnected" -> _.toString) ++
      f.crossDegree.map("crossCommunityDegree" -> _.toString) ++
      f.coreness.map("coreness" -> _.toString) ++
      f.topCoauthors.map(c => s"jointPublicationCount.${c.id}" -> c.joint.toString) ++
      f.worksByYear.map(y => s"worksByYear.${y.year}" -> y.works.toString) ++
      (if (f.worksByYear.isEmpty) Map.empty
       else
         Map(
           "worksByYear.total" -> total.toString,
           "worksByYear.source" -> researcherWindowSource(f),
           "worksByYear.evidence" -> limitNote(
             f.worksByYearAuthorships.size.toLong,
             "every counted authorship ID listed"
           )
         ))
    Rendered(researcherText(f), ev, m)
  }

  // ---- 1.2 Community of a non-headline window (Phase 6 wording).

  def crossSource(f: CommunityFacts): String =
    s"metrics/type=cross-community-edges/window=${f.window.label}: the rows with communityA or " +
      s"communityB = ${f.id}; crossCommunities = their number, crossJointPublications = the sum " +
      "of their jointPublicationCount"

  def communityText(f: CommunityFacts): String = {
    val members = f.members
      .map(m =>
        s"${m.name} (${m.id})${m.weightedDegree.fold("")(w => s", weighted degree ${num(w)}")}"
      )
      .mkString("; ")
    s"Community ${f.id} in window ${f.window.label} has " +
      s"${counted(f.size, "researcher", "researchers")}. " +
      s"Members with the highest weighted degree: $members. " +
      s"It shares cross-community edges with " +
      s"${counted(f.crossCommunities, "other community", "other communities")}, carrying " +
      s"${counted(f.crossJoint, "joint publication", "joint publications")} in all. " +
      "Community IDs are not comparable across windows."
  }

  def community(f: CommunityFacts): Rendered =
    Rendered(
      communityText(f),
      (f.id +: f.members.map(_.id)) ++
        (if (f.crossCommunities <= AggregateEvidenceLimit) f.partners else Vector.empty),
      Map(
        "communitySize" -> f.size.toString,
        "crossCommunities" -> f.crossCommunities.toString,
        "crossJointPublications" -> f.crossJoint.toString,
        "crossCommunities.source" -> crossSource(f),
        "crossCommunities.evidence" -> limitNote(f.crossCommunities, "partner community IDs listed")
      ) ++ f.members.flatMap(x =>
        x.weightedDegree.map(w => s"weightedDegree.${x.id}" -> w.toString)
      )
    )

  // ---- 1.4 Compact paper summary.

  def paperText(f: PaperFacts): String = {
    val b = new StringBuilder
    b ++= s"Work ${titled(f.id, f.title, Some(f.year))} in window ${f.window.label}"
    f.teamSize.foreach(t => b ++= s": team size $t")
    f.sourceWorkCount.foreach(n =>
      b ++= s"${if (f.teamSize.isEmpty) ":" else ","} ${counted(n.toLong, "source record", "source records")}"
    )
    b ++= ". "
    f.venue.foreach(v => b ++= s"Venue: ${v.name} (${v.id}${v.venueType.fold("")(t => s", $t")}). ")
    if (f.authors.nonEmpty) {
      val note =
        if (f.authorCount > f.authors.size)
          s" (${f.authors.size} of ${f.authorCount} authors listed)"
        else ""
      b ++= "Authors: " + f.authors.map(a => s"${a.name} (${a.id})").mkString("; ") + note + ". "
    }
    if (f.topics.nonEmpty)
      b ++= "Topics: " + f.topics.map(t => s"${t.name} (${t.id})").mkString("; ") + ". "
    b.result().trim
  }

  def paper(f: PaperFacts): Rendered =
    Rendered(
      paperText(f),
      Vector(f.id) ++ f.venue.toVector.flatMap(v => Vector(v.id, v.edgeId)) ++
        f.topics.map(_.id) ++ f.topicEdgeIds ++ f.authors.flatMap(a => a.id +: a.authorshipIds),
      Map("year" -> f.year.toString) ++
        f.teamSize.map("teamSize" -> _.toString) ++
        f.sourceWorkCount.map("sourceWorkCount" -> _.toString) ++
        Option.when(f.authors.nonEmpty)("authorCount" -> f.authorCount.toString) ++
        Option.when(f.authors.nonEmpty)("authorsListed" -> f.authors.size.toString)
    )

  // ---- 1.5 Institution summary (no window wording, no year clause).

  def institutionSource(f: InstitutionFacts): String =
    s"edges/type=affiliated-with/window=all: the rows with toId = ${f.id}; researchers = their " +
      "distinct fromId; works = the distinct toId of edges/type=authored/window=all rows whose " +
      "mentionId is in those rows' sourceEvidenceIds"

  def institutionText(f: InstitutionFacts): String = {
    val b = new StringBuilder
    b ++= s"Institution ${f.name} (${f.id})"
    f.countryCode.foreach(c => b ++= s", country $c")
    b ++= s": recorded affiliation for ${counted(f.researcherCount, "researcher", "researchers")}"
    if (f.workCount > 0) b ++= s" on ${counted(f.workCount, "work", "works")}"
    b ++= ". "
    if (f.researchers.nonEmpty)
      b ++= "Researchers: " + f.researchers.map(r => s"${r.name} (${r.id})").mkString("; ") + ". "
    if (f.works.nonEmpty)
      b ++= "Works: " + f.works.map(w => titled(w.id, w.title, w.year)).mkString("; ") + ". "
    if (f.topics.nonEmpty)
      b ++= "Topics of these works: " + f.topics
        .map(t => s"${t.name} (${t.id}), ${counted(t.works, "work", "works")}")
        .mkString("; ") + ". "
    b.result().trim
  }

  def institution(f: InstitutionFacts): Rendered =
    Rendered(
      institutionText(f),
      Vector(f.id) ++ f.researchers.flatMap(r => Vector(r.id, r.edgeId)) ++
        (if (f.researcherCount <= AggregateEvidenceLimit) f.allEdgeIds else Vector.empty) ++
        f.works.flatMap(w => w.id +: w.authorshipIds) ++
        (if (f.workCount <= AggregateEvidenceLimit) f.allWorkEvidence else Vector.empty) ++
        f.topics.map(_.id) ++ f.topicEdgeIds,
      Map(
        "affiliatedResearchers" -> f.researcherCount.toString,
        "affiliatedResearchers.source" -> institutionSource(f),
        "affiliatedResearchers.evidence" -> limitNote(
          f.researcherCount,
          "every AFFILIATED_WITH edge ID listed"
        )
      ) ++ (if (f.workCount > 0)
              Map(
                "affiliatedWorks" -> f.workCount.toString,
                "affiliatedWorks.evidence" -> limitNote(
                  f.workCount,
                  "every counted work and authorship ID listed"
                )
              )
            else Map.empty) ++
        f.topics.map(t => s"topicWorks.${t.id}" -> t.works.toString)
    )
}
