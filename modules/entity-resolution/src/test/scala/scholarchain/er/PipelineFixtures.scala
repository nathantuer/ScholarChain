package scholarchain.er

import scholarchain.core.ids.{Namespace, RunIds, StableIds}
import scholarchain.core.model.*
import scholarchain.er.exact.ConflictReport
import scholarchain.er.input.{Bibliography, CuratedIndex}

/** Synthetic papers and indexes for the decision-pipeline tests. No real person or work. */
object PipelineFixtures {

  /** One author of a synthetic paper. */
  final case class Au(
      name: String,
      orcid: Option[String] = None,
      openAlexA: Option[String] = None,
      institutions: Vector[String] = Vector.empty
  )

  final case class Paper(work: WorkRecord, team: MentionTeam) {
    def sw: String = team.sourceWorkId
    def mention(position: Int): String = work.authors(position - 1).mentionId
  }

  private def sourceProvenance(source: SourceType, key: String): Provenance =
    Provenance(
      sourceType = source,
      snapshot =
        if (source == SourceType.OpenAlex) Fixtures.OpenAlexSnapshot else Fixtures.DblpSnapshot,
      sourceRecordIds = Vector(key),
      runId = Fixtures.HadoopRun,
      schemaVersion = 1,
      upstreamSnapshots = Vector.empty,
      policyVersion = None
    )

  def derivedProvenance(source: SourceType, sw: String): Provenance =
    Provenance(
      sourceType = SourceType.ScholarChain,
      snapshot = Fixtures.right(RunIds.snapshotLabel(Fixtures.HadoopRun)),
      sourceRecordIds = Vector(sw),
      runId = Fixtures.HadoopRun,
      schemaVersion = 1,
      upstreamSnapshots = Vector(
        SnapshotRef(
          source,
          if (source == SourceType.OpenAlex) Fixtures.OpenAlexSnapshot else Fixtures.DblpSnapshot
        )
      ),
      policyVersion = None
    )

  def namespaceOf(source: SourceType): Namespace =
    if (source == SourceType.OpenAlex) Namespace.OpenAlex else Namespace.Dblp

  def workIdOf(source: SourceType, key: String): String =
    Fixtures.right(StableIds.work(namespaceOf(source), key))

  def paper(
      key: String,
      authors: Vector[Au],
      title: String = "A Synthetic Study of Graph Algorithms",
      year: Option[Int] = Some(2024),
      source: SourceType = SourceType.Dblp,
      doi: Option[String] = None,
      venueId: Option[String] = None
  ): Paper = {
    val workId = workIdOf(source, key)
    val sw = Fixtures.sourceWork(key, source)
    val mentions = authors.zipWithIndex.map { (a, i) =>
      AuthorMention(
        mentionId = Fixtures.mention(key, i + 1, source),
        schemaVersion = 1,
        workId = workId,
        position = i + 1,
        rawName = a.name,
        normalizedName = a.name.toLowerCase(java.util.Locale.ROOT),
        orcid = a.orcid,
        sourceAuthorIds = a.openAlexA.map(ExternalId("openalex", _)).toVector,
        institutionIds = a.institutions,
        provenance = sourceProvenance(source, key)
      )
    }
    val work = WorkRecord(
      workId = workId,
      schemaVersion = 1,
      source = source,
      sourceRecordId = key,
      title = title,
      normalizedTitle = title.toLowerCase(java.util.Locale.ROOT),
      year = year,
      venueId = venueId,
      doi = doi,
      arxivId = None,
      authors = mentions,
      abstractTextRef = None,
      provenance = sourceProvenance(source, key)
    )
    val team = MentionTeam(
      sourceWorkId = sw,
      schemaVersion = 1,
      source = source,
      sourceRecordId = key,
      workId = workId,
      year = year,
      mentionIds = mentions.map(_.mentionId),
      authorCount = mentions.size,
      provenance = derivedProvenance(source, sw)
    )
    Paper(work, team)
  }

  def index(
      papers: Seq[Paper],
      candidates: Seq[MatchCandidate],
      occurrences: Vector[ExactIdentifierOccurrence] = Vector.empty
  ): CuratedIndex = {
    val works = papers.map(_.work).toVector
    CuratedIndex.build(
      candidates.toVector,
      works.flatMap(_.authors),
      works,
      occurrences,
      Vector.empty,
      bibliography = Bibliography.build(
        Vector.empty,
        works,
        papers.map(_.team).toVector,
        Vector.empty,
        Vector.empty,
        Vector.empty,
        Vector.empty,
        Vector.empty
      )
    )
  }

  def mm(a: String, b: String): MatchCandidate =
    Fixtures.candidate(MatchCandidateKind.MentionMention, a, b)

  def ww(a: String, b: String): MatchCandidate =
    Fixtures.candidate(MatchCandidateKind.WorkWork, a, b)

  /** The same three-author team, so researcher features score high without any identifier. */
  def team(first: Au): Vector[Au] = Vector(first, Au("Ali Kaya"), Au("Mei Lin"))

  val Jane: Au = Au(
    "Jane Doe",
    institutions =
      Vector(Fixtures.right(StableIds.institutionFallback(SourceType.Dblp, "conf/x/Inst1")))
  )

  /** Two DBLP papers (different titles, so no work link) whose first authors score high. */
  def highScorePair(left: Au = Jane, right: Au = Jane): (Paper, Paper) = (
    paper("conf/x/HighA24", team(left), title = "Graphs Alpha", venueId = Some("ven-x")),
    paper("conf/x/HighB24", team(right), title = "Trees Beta", venueId = Some("ven-x"))
  )

  val NoConflicts: ConflictReport = ConflictReport.empty
}
