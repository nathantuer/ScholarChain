package scholarchain.core.model

import upickle.default.{ReadWriter, readwriter}

/**
 * Builds a uPickle codec that writes an enum as its fixed wire string and rejects any other string
 * on read (CONTRACTS.md section 6: enums are strings; unknown values are rejected).
 */
private[core] object WireEnum {
  def codec[E](typeName: String, values: Seq[E], wire: E => String): ReadWriter[E] = {
    val byWire: Map[String, E] = values.map(v => wire(v) -> v).toMap
    readwriter[String].bimap[E](
      wire,
      s =>
        byWire.getOrElse(
          s,
          throw new IllegalArgumentException(
            s"unknown $typeName value '$s' (allowed: ${values.map(wire).mkString(", ")})"
          )
        )
    )
  }
}

/**
 * Data source of a record. Wire values follow shared contract S1; `SCHOLARCHAIN` marks records
 * derived by a ScholarChain pipeline run from other records.
 */
enum SourceType(val wire: String, val manifestKey: String) {
  case Dblp extends SourceType("DBLP", "dblp")
  case OpenAlex extends SourceType("OPENALEX", "openalex")
  case Orcid extends SourceType("ORCID", "orcid")
  case Crossref extends SourceType("CROSSREF", "crossref")
  case SemanticScholar extends SourceType("SEMANTIC_SCHOLAR", "semantic_scholar")
  case Arxiv extends SourceType("ARXIV", "arxiv")
  case OpenCitations extends SourceType("OPENCITATIONS", "opencitations")

  /** Derived by ScholarChain itself (core-only value; not a dataset-manifest key). */
  case ScholarChain extends SourceType("SCHOLARCHAIN", "scholarchain")
}

object SourceType {
  def fromWire(s: String): Option[SourceType] = values.find(_.wire == s)
  def fromManifestKey(s: String): Option[SourceType] = values.find(_.manifestKey == s)
  given ReadWriter[SourceType] = WireEnum.codec("SourceType", values.toSeq, _.wire)
}

/** Entity-resolution outcome, exactly the README "Entity linkage policy" values. */
enum MatchOutcome(val wire: String) {

  /** The source record is linked to the candidate target. */
  case Accepted extends MatchOutcome("ACCEPTED")

  /** The candidate target is ruled out. */
  case Rejected extends MatchOutcome("REJECTED")

  /** Evidence is insufficient; no link is made (includes LLM abstention). */
  case Unresolved extends MatchOutcome("UNRESOLVED")

  /** Strong evidence points to incompatible targets; held for review. */
  case Conflict extends MatchOutcome("CONFLICT")
}

object MatchOutcome {
  def fromWire(s: String): Option[MatchOutcome] = values.find(_.wire == s)
  given ReadWriter[MatchOutcome] = WireEnum.codec("MatchOutcome", values.toSeq, _.wire)
}

/** Kind of stored record that an EvidenceItem points to. */
enum EvidenceType(val wire: String) {

  /** A bibliographic work record (title, year, venue, identifiers). */
  case WorkMetadata extends EvidenceType("WORK_METADATA")

  /** An authorship link between a work and a resolved researcher. */
  case Authorship extends EvidenceType("AUTHORSHIP")

  /** An aggregated coauthor edge (joint publication counts and years). */
  case CoauthorEdge extends EvidenceType("COAUTHOR_EDGE")

  /** A path through the research graph (shortest paths, bridges). */
  case GraphPath extends EvidenceType("GRAPH_PATH")

  /** A retrieved text chunk or profile (S3 Vectors context). */
  case TextChunk extends EvidenceType("TEXT_CHUNK")

  /** A Spark-computed researcher metric record. */
  case Metric extends EvidenceType("METRIC")

  /** An entity-resolution match decision. */
  case MatchDecision extends EvidenceType("MATCH_DECISION")

  /** An affiliation of a researcher or author mention with an institution. */
  case Affiliation extends EvidenceType("AFFILIATION")

  /** A topic assignment of a work or researcher. */
  case TopicAssignment extends EvidenceType("TOPIC_ASSIGNMENT")

  // Phase 9 (work order D9-1): appended after the original nine, so existing wire values, ordinals
  // and `ev1:` IDs are unchanged (the `ev1:` formula hashes the wire value; only its input domain
  // grows).

  /**
   * A community record: membership, community size and cross-community edges of one window
   * (`CommunityMembership`, `CrossCommunityEdge`; CONTRACTS.md section 5.15).
   */
  case Community extends EvidenceType("COMMUNITY")

  /**
   * An exact ranking computation: the metric, window, eligibility filter, candidate-set size and
   * whether the ranking is complete (CONTRACTS.md section 5.17).
   */
  case Ranking extends EvidenceType("RANKING")

  /**
   * Whether evidence of this type is deterministic graph evidence or descriptive semantic context
   * (README Phase 9, EvidenceBuilderAgent). Only `TEXT_CHUNK` is descriptive: vector similarity is
   * never proof of an edge or a metric.
   */
  def evidenceClass: EvidenceClass =
    if (this == EvidenceType.TextChunk) EvidenceClass.Descriptive else EvidenceClass.Deterministic
}

object EvidenceType {
  def fromWire(s: String): Option[EvidenceType] = values.find(_.wire == s)
  given ReadWriter[EvidenceType] = WireEnum.codec("EvidenceType", values.toSeq, _.wire)
}

/**
 * Classification of [[EvidenceType]] (Phase 9, D9-1; CONTRACTS.md section 5.17): deterministic
 * graph evidence versus descriptive semantic context. Not written on the wire by any record.
 */
enum EvidenceClass(val wire: String) {

  /** Stored graph, metric, bibliographic or identity records; can verify a claim. */
  case Deterministic extends EvidenceClass("DETERMINISTIC")

  /** Retrieved text or profile context; describes, never proves a relationship or a number. */
  case Descriptive extends EvidenceClass("DESCRIPTIVE")
}

object EvidenceClass {
  def fromWire(s: String): Option[EvidenceClass] = values.find(_.wire == s)
  given ReadWriter[EvidenceClass] = WireEnum.codec("EvidenceClass", values.toSeq, _.wire)
}

/** Collaboration measures computed by the graph stage and asked about at runtime. */
enum CollaborationMetric(val wire: String) {

  /** Number of works by the researcher in the window. */
  case PublicationCount extends CollaborationMetric("PUBLICATION_COUNT")

  /** Coauthor breadth: number of distinct coauthors in the window. */
  case DistinctCoauthorCount extends CollaborationMetric("DISTINCT_COAUTHOR_COUNT")

  /** Sum over works of the number of coauthors on each work. */
  case TotalCoauthorOccurrences extends CollaborationMetric("TOTAL_COAUTHOR_OCCURRENCES")

  /** Mean number of coauthors per work. */
  case AverageCoauthorsPerPaper extends CollaborationMetric("AVERAGE_COAUTHORS_PER_PAPER")

  /** Maximum team size: most coauthors on one work. */
  case MaximumCoauthorsOnOnePaper extends CollaborationMetric("MAXIMUM_COAUTHORS_ON_ONE_PAPER")

  /** Sum of joint publication counts over incident coauthor edges. */
  case WeightedDegree extends CollaborationMetric("WEIGHTED_DEGREE")

  /** Joint publication count of one researcher pair (direct collaboration). */
  case JointPublicationCount extends CollaborationMetric("JOINT_PUBLICATION_COUNT")

  /** Hop count of a shortest coauthorship path between two researchers. */
  case ShortestPathLength extends CollaborationMetric("SHORTEST_PATH_LENGTH")

  /** Connected-component membership. */
  case ComponentId extends CollaborationMetric("COMPONENT_ID")

  /** Community membership. */
  case CommunityId extends CollaborationMetric("COMMUNITY_ID")

  /** Bridge-researcher score (algorithm fixed by configuration and policy version). */
  case BridgeScore extends CollaborationMetric("BRIDGE_SCORE")

  /** k-core number. */
  case Coreness extends CollaborationMetric("CORENESS")
}

object CollaborationMetric {
  def fromWire(s: String): Option[CollaborationMetric] = values.find(_.wire == s)
  given ReadWriter[CollaborationMetric] =
    WireEnum.codec("CollaborationMetric", values.toSeq, _.wire)
}

/** Operations a runtime query plan can contain (README research questions). */
enum QueryOperation(val wire: String) {

  /** Resolve a name or identifier to canonical researchers. */
  case ResearcherLookup extends QueryOperation("RESEARCHER_LOOKUP")

  /** Number of distinct coauthors of a researcher. */
  case CoauthorBreadth extends QueryOperation("COAUTHOR_BREADTH")

  /** Largest team a researcher worked in. */
  case MaximumTeamSize extends QueryOperation("MAXIMUM_TEAM_SIZE")

  /** Whether and how often two researchers published together. */
  case DirectCollaboration extends QueryOperation("DIRECT_COLLABORATION")

  /** Shortest coauthorship path between two researchers. */
  case ShortestPath extends QueryOperation("SHORTEST_PATH")

  /** Connected component of a researcher. */
  case ConnectedComponent extends QueryOperation("CONNECTED_COMPONENT")

  /** Community of a researcher. */
  case Community extends QueryOperation("COMMUNITY")

  /** Researchers that bridge communities or components. */
  case BridgeResearchers extends QueryOperation("BRIDGE_RESEARCHERS")

  /** Change of collaboration measures across time windows. */
  case TemporalChange extends QueryOperation("TEMPORAL_CHANGE")

  /** Topics of a researcher or a collaboration. */
  case TopicProfile extends QueryOperation("TOPIC_PROFILE")

  /** Institutions of a researcher or a collaboration. */
  case InstitutionProfile extends QueryOperation("INSTITUTION_PROFILE")

  /** Retrieve stored evidence for an earlier answer or claim. */
  case EvidenceLookup extends QueryOperation("EVIDENCE_LOOKUP")

  // Phase 9 (work order D9-1): README planner operations, appended last. Topic, venue and
  // institution are plan filters (`PlanParameters`), not operations.

  /** Rank researchers by one requested `CollaborationMetric` (or bridge measure). */
  case ResearcherRanking extends QueryOperation("RESEARCHER_RANKING")

  /** Descriptive semantic context only; never evidence for a relationship or a number. */
  case SemanticExplanation extends QueryOperation("SEMANTIC_EXPLANATION")
}

object QueryOperation {
  def fromWire(s: String): Option[QueryOperation] = values.find(_.wire == s)
  given ReadWriter[QueryOperation] = WireEnum.codec("QueryOperation", values.toSeq, _.wire)
}

/**
 * Verification result of a runtime claim or answer against its cited evidence: exactly the README
 * values (README Phase 9, ClaimVerificationAgent; human decision H9-2).
 */
enum VerificationStatus(val wire: String, val requiresEvidence: Boolean) {

  /** Every part of the claim is supported by the cited evidence. */
  case Verified extends VerificationStatus("VERIFIED", true)

  /** Some, not all, of the claim is supported by the cited evidence. */
  case PartiallySupported extends VerificationStatus("PARTIALLY_SUPPORTED", true)

  /** No cited evidence supports the claim (including no evidence at all); it must be labeled. */
  case Unsupported extends VerificationStatus("UNSUPPORTED", false)

  /** The cited evidence contradicts the claim, or cited evidence items disagree. */
  case Conflicting extends VerificationStatus("CONFLICTING", true)
}

object VerificationStatus {
  def fromWire(s: String): Option[VerificationStatus] = values.find(_.wire == s)
  given ReadWriter[VerificationStatus] =
    WireEnum.codec("VerificationStatus", values.toSeq, _.wire)
}

/** Research graph node classes (README "Research graph model"). */
enum GraphNodeType(val wire: String) {
  case Researcher extends GraphNodeType("Researcher")
  case AuthorMention extends GraphNodeType("AuthorMention")
  case Work extends GraphNodeType("Work")
  case Venue extends GraphNodeType("Venue")
  case Institution extends GraphNodeType("Institution")
  case Topic extends GraphNodeType("Topic")
  case TextChunk extends GraphNodeType("TextChunk")
  case DatasetSnapshot extends GraphNodeType("DatasetSnapshot")
}

object GraphNodeType {
  def fromWire(s: String): Option[GraphNodeType] = values.find(_.wire == s)
  given ReadWriter[GraphNodeType] = WireEnum.codec("GraphNodeType", values.toSeq, _.wire)
}

/**
 * Research graph edge classes. `undirected` edges are stored with canonically ordered endpoints
 * (CONTRACTS.md section 4).
 */
enum GraphEdgeType(val wire: String, val undirected: Boolean) {
  case Authored extends GraphEdgeType("AUTHORED", false)
  case ResolvesTo extends GraphEdgeType("RESOLVES_TO", false)
  case CoauthoredWith extends GraphEdgeType("COAUTHORED_WITH", true)
  case PublishedIn extends GraphEdgeType("PUBLISHED_IN", false)
  case AffiliatedWith extends GraphEdgeType("AFFILIATED_WITH", false)
  case HasTopic extends GraphEdgeType("HAS_TOPIC", false)
  case DerivedFrom extends GraphEdgeType("DERIVED_FROM", false)
  case SupportedBy extends GraphEdgeType("SUPPORTED_BY", false)
}

object GraphEdgeType {
  def fromWire(s: String): Option[GraphEdgeType] = values.find(_.wire == s)
  given ReadWriter[GraphEdgeType] = WireEnum.codec("GraphEdgeType", values.toSeq, _.wire)
}

/** Document type of a text chunk or profile (an input of the chunk/profile ID). */
enum DocumentType(val wire: String) {

  /** Title and abstract text of a work. */
  case WorkAbstract extends DocumentType("WORK_ABSTRACT")

  /** Rendered bibliographic metadata of a work. */
  case WorkMetadata extends DocumentType("WORK_METADATA")

  /** Generated profile text of a canonical researcher. */
  case ResearcherProfile extends DocumentType("RESEARCHER_PROFILE")

  /** Generated summary text of one researcher pair's collaboration. */
  case CollaborationSummary extends DocumentType("COLLABORATION_SUMMARY")

  // Phase 8 (orchestrator ruling O3 under human decision H8-4): appended after the original four,
  // so existing wire values, ordinals and `ch1:` IDs are unchanged. Researcher profiles keep
  // RESEARCHER_PROFILE and compact paper summaries keep WORK_METADATA.

  /** Semantic summary text of a coauthorship community (`COMMUNITY` summary subject). */
  case CommunityProfile extends DocumentType("COMMUNITY_PROFILE")

  /** Semantic summary text of a collaboration path (`PATH` summary subject, `pe1:` subject). */
  case CollaborationPath extends DocumentType("COLLABORATION_PATH")

  /** Semantic summary text of a research topic (`TOPIC` summary subject). */
  case TopicSummary extends DocumentType("TOPIC_SUMMARY")

  /** Semantic summary text of an institution (`INSTITUTION` summary subject). */
  case InstitutionSummary extends DocumentType("INSTITUTION_SUMMARY")
}

object DocumentType {
  def fromWire(s: String): Option[DocumentType] = values.find(_.wire == s)
  given ReadWriter[DocumentType] = WireEnum.codec("DocumentType", values.toSeq, _.wire)
}

/** Kind of publication venue. */
enum VenueType(val wire: String) {
  case Conference extends VenueType("CONFERENCE")
  case Journal extends VenueType("JOURNAL")
  case Workshop extends VenueType("WORKSHOP")
  case Book extends VenueType("BOOK")
  case Repository extends VenueType("REPOSITORY")
  case Other extends VenueType("OTHER")
}

object VenueType {
  def fromWire(s: String): Option[VenueType] = values.find(_.wire == s)
  given ReadWriter[VenueType] = WireEnum.codec("VenueType", values.toSeq, _.wire)
}

/**
 * Kind of a pre-entity-resolution match candidate (Phase 4 proposal; CONTRACTS.md section 5.3). A
 * candidate names two compared records; it carries no decision, score or threshold, which belong to
 * entity resolution (Phase 5).
 */
enum MatchCandidateKind(val wire: String, val symmetric: Boolean) {

  /** Two author mentions (`am1:`) that may name one researcher. Symmetric: canonical order. */
  case MentionMention extends MatchCandidateKind("MENTION_MENTION", true)

  /** Two source work records (`sw1:`) that may be one work. Symmetric: canonical order. */
  case WorkWork extends MatchCandidateKind("WORK_WORK", true)

  /**
   * An author mention (`am1:`, left) and a DBLP person record (`src1:dblp:homepages/<pid>`, right)
   * that may name the same person (CONTRACTS.md section 3.6: the only way a PID enters a cluster).
   * Directed: left is always the mention.
   */
  case MentionPersonRecord extends MatchCandidateKind("MENTION_PERSON_RECORD", false)
}

object MatchCandidateKind {
  def fromWire(s: String): Option[MatchCandidateKind] = values.find(_.wire == s)
  given ReadWriter[MatchCandidateKind] =
    WireEnum.codec("MatchCandidateKind", values.toSeq, _.wire)
}

/**
 * Why an external identifier read from a source record is preserved and reported as an
 * [[UnsupportedIdentifier]] instead of becoming an `ExternalId` (Phase 4 proposal, P4-3;
 * CONTRACTS.md section 5.6). Neither value is a reject of the carrying record.
 */
enum UnsupportedIdentifierReason(val wire: String) {

  /**
   * The source labels the identifier with a namespace that maps to no core namespace (section 2),
   * for example OpenAlex `ids.mag`, ORCID `other-id`, a Semantic Scholar `CorpusId:` value, or a
   * key core does not know. `coreNamespace` is null.
   */
  case UnsupportedNamespace extends UnsupportedIdentifierReason("UNSUPPORTED_NAMESPACE")

  /**
   * The label maps to a core namespace, but the value fails that namespace's section 2 rule (for
   * example a malformed DOI). `coreNamespace` names the namespace.
   */
  case InvalidForNamespace extends UnsupportedIdentifierReason("INVALID_FOR_NAMESPACE")
}

object UnsupportedIdentifierReason {
  def fromWire(s: String): Option[UnsupportedIdentifierReason] = values.find(_.wire == s)
  given ReadWriter[UnsupportedIdentifierReason] =
    WireEnum.codec("UnsupportedIdentifierReason", values.toSeq, _.wire)
}

/**
 * How an exact identifier occurrence relates to the record that carries it (D1 item (a), approved
 * 2026-11-12; CONTRACTS.md section 5.8). A label of where the value was read, never a match
 * decision.
 */
enum IdentifierRelation(val wire: String) {

  /** The record's own ID: the value equals the record's `sourceRecordId`. */
  case RecordId extends IdentifierRelation("RECORD_ID")

  /** Another ID of the same work (for example a DBLP `ee` DOI, an OpenAlex `ids.doi`). */
  case WorkId extends IdentifierRelation("WORK_ID")

  /**
   * The ID of a different, related work (Crossref `relation`, ORCID non-`self` relationships).
   * Never a work ID of the carrying record.
   */
  case RelatedWorkId extends IdentifierRelation("RELATED_WORK_ID")

  /** An author ID at one author position of the carrying work (`position` and `mentionId` set). */
  case AuthorId extends IdentifierRelation("AUTHOR_ID")

  /** A work ID that a person record claims (ORCID works); person-record sources only. */
  case ClaimedWorkId extends IdentifierRelation("CLAIMED_WORK_ID")
}

object IdentifierRelation {
  def fromWire(s: String): Option[IdentifierRelation] = values.find(_.wire == s)
  given ReadWriter[IdentifierRelation] =
    WireEnum.codec("IdentifierRelation", values.toSeq, _.wire)
}
