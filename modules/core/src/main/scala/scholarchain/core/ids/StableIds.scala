package scholarchain.core.ids

import scholarchain.core.ids.IdEncoding.Field
import scholarchain.core.model.{
  DocumentType,
  EvidenceType,
  GraphEdgeType,
  MatchCandidateKind,
  PathStatus,
  SourceType,
  SummarySubjectType
}

/**
 * Every kind of ScholarChain stable ID. An ID renders as `<code><version>:<body>`. A formula change
 * produces a new version number (and so a new prefix and a new hash domain tag); it never changes
 * existing IDs silently. CONTRACTS.md section 3 documents every formula. Status: every formula here
 * is signed off by the human (CONTRACTS.md status note and section 10: D1 and D1a 2026-11-07; G2-1
 * 2026-11-08 for `sw1:`, `mp1:`, `mc1:`; Phase 6 round 2 2026-11-21 for `pe1:`, `ss1:`).
 */
enum IdKind(val code: String, val shape: IdShape) {
  case Work
      extends IdKind(
        "w",
        IdShape.Namespaced(
          Vector(Namespace.Doi, Namespace.Arxiv, Namespace.Dblp, Namespace.OpenAlex)
        )
      )
  case WorkFallback extends IdKind("wf", IdShape.Hashed)
  case Venue extends IdKind("vn", IdShape.Namespaced(Vector(Namespace.Dblp, Namespace.OpenAlex)))
  case VenueFallback extends IdKind("vnf", IdShape.Hashed)
  case Institution extends IdKind("in", IdShape.Namespaced(Vector(Namespace.OpenAlex)))
  case InstitutionFallback extends IdKind("inf", IdShape.Hashed)
  case Topic extends IdKind("tp", IdShape.Namespaced(Vector(Namespace.OpenAlex)))
  case TopicFallback extends IdKind("tpf", IdShape.Hashed)
  case OrcidResearcher extends IdKind("r", IdShape.Namespaced(Vector(Namespace.Orcid)))
  case ScholarChainResearcher extends IdKind("sr", IdShape.Hashed)
  case AuthorMention extends IdKind("am", IdShape.Hashed)
  case Authorship extends IdKind("au", IdShape.Hashed)
  case CoauthorEdge extends IdKind("ce", IdShape.Hashed)
  case TextUnit extends IdKind("ch", IdShape.Hashed)
  case GraphEdge extends IdKind("ge", IdShape.Hashed)
  case Evidence extends IdKind("ev", IdShape.Hashed)
  case MatchDecision extends IdKind("md", IdShape.Hashed)
  case EvidenceBundle extends IdKind("eb", IdShape.Hashed)
  case QueryPlan extends IdKind("qp", IdShape.Hashed)
  case Claim extends IdKind("cl", IdShape.Hashed)
  case Answer extends IdKind("an", IdShape.Hashed)
  case DatasetSnapshot extends IdKind("ds", IdShape.DatasetSnapshot)
  case Run extends IdKind("run", IdShape.Uuid)

  /**
   * Reference to one source record by its normalized source record ID (CONTRACTS.md sections 2.1
   * and 3.5, review 03 R3-L1): `src1:dblp:<DBLP record key>`. Not hashed. It lets a SCHOLARCHAIN
   * record cite a source record in provenance. Only the `dblp` namespace is defined so far.
   */
  case SourceRecord extends IdKind("src", IdShape.Namespaced(Vector(Namespace.Dblp)))

  /**
   * Phase 4 kind (CONTRACTS.md sections 3.5 and 10.2; approved 2026-11-08, G2-1): one work record
   * as read from one source, `sw1:` + SHA-256(tag, sourceType wire, normalized source record ID).
   * Keys the mention-level team and names a source work in a work-to-work candidate.
   */
  case SourceWork extends IdKind("sw", IdShape.Hashed)

  /**
   * Phase 4 proposal: one unordered pair of author mentions on one source work record, `mp1:` +
   * SHA-256(tag, mention A, mention B) in canonical pair order.
   */
  case MentionPair extends IdKind("mp", IdShape.Hashed)

  /**
   * Phase 4 proposal: one pre-entity-resolution match candidate, `mc1:` + SHA-256(tag, candidate
   * kind wire, left ID, right ID, feature-set version); symmetric kinds use canonical pair order.
   */
  case MatchCandidate extends IdKind("mc", IdShape.Hashed)

  /**
   * Phase 6 (CONTRACTS.md section 3.5; approved by independent review R-C1C2-2 (2026-11-21) under
   * G6-0; signed off by the human on 2026-11-21 (Phase 6 decision register, round 2)): one bounded
   * path query answer, `pe1:` + SHA-256(tag, window start year, window end year, policy version,
   * max hops, source researcher, target researcher, path status wire, list(researcher IDs in path
   * order)). `maxHops` (the hop bound H, >= 1) follows the policy version (ruling O3 F2).
   */
  case PathEvidence extends IdKind("pe", IdShape.Hashed)

  /**
   * Phase 6 (CONTRACTS.md section 3.5; approved by independent review R-C1C2-2 (2026-11-21) under
   * G6-0; signed off by the human on 2026-11-21 (Phase 6 decision register, round 2)): one semantic
   * summary, `ss1:` + SHA-256(tag, subject type wire, subject ID, window start year, window end
   * year, template version, text hash of the full summary text, list(sorted distinct evidence
   * IDs)). The evidence IDs are the last input (rulings O3 F3, F9).
   */
  case SemanticSummary extends IdKind("ss", IdShape.Hashed)

  /** The only version produced by this code. */
  def currentVersion: Int = 1

  /** Versions the validator accepts. A future v2 keeps 1 here while v1 IDs remain in storage. */
  def supportedVersions: Set[Int] = Set(1)

  /** Rendered prefix of the current version, for example `ce1:`. */
  def prefix: String = s"$code$currentVersion:"

  /** SHA-256 domain-separation tag of the current version, for example `scholarchain/ce1`. */
  def tag: String = s"scholarchain/$code$currentVersion"
}

enum IdShape {

  /** `<prefix><64 lowercase hex SHA-256>`. */
  case Hashed

  /** `<prefix><namespace>:<normalized source ID>`. */
  case Namespaced(namespaces: Vector[Namespace])

  /** `ds1:<manifest key>:<snapshot>`. */
  case DatasetSnapshot

  /** `run1:<lowercase UUID v4>`. */
  case Uuid
}

/** Identity anchor of a ScholarChain researcher ID (CONTRACTS.md section 3.6). */
enum IdentityAnchor(val kind: String, val value: String) {

  /** A DBLP person PID of a member mention (preferred: DBLP is the mandatory seed). */
  case DblpPerson(pid: String) extends IdentityAnchor("dblp-pid", pid)

  /** An OpenAlex author ID (`A...`) of a member mention. */
  case OpenAlexAuthor(id: String) extends IdentityAnchor("openalex", id)

  /** The author-mention ID (`am1:`) of a member mention, when no external person ID exists. */
  case Mention(mentionId: String) extends IdentityAnchor("mention", mentionId)

  def rank: Int = this match {
    case _: DblpPerson => 0
    case _: OpenAlexAuthor => 1
    case _: Mention => 2
  }
}

object IdentityAnchor {

  /** Parses a stored (kind, value) pair, normalizing and validating the value. */
  def parse(kind: String, value: String): Either[String, IdentityAnchor] = kind match {
    case "dblp-pid" => ExternalIds.normalizeDblpPid(value).map(DblpPerson(_))
    case "openalex" => ExternalIds.normalizeOpenAlex(value, Some('A')).map(OpenAlexAuthor(_))
    case "mention" =>
      StableIds.validate(IdKind.AuthorMention, value).map(_ => Mention(value))
    case other =>
      Left(s"unknown identity anchor kind '$other' (allowed: dblp-pid, openalex, mention)")
  }

  /**
   * Deterministic anchor selection for a researcher cluster: lowest rank first (DBLP PID, then
   * OpenAlex author, then mention), and within a rank the smallest value by byte-wise UTF-8 order.
   */
  def select(candidates: Iterable[IdentityAnchor]): Option[IdentityAnchor] =
    candidates.toVector.sortWith { (x, y) =>
      if (x.rank != y.rank) x.rank < y.rank else IdEncoding.compareUtf8(x.value, y.value) < 0
    }.headOption
}

object StableIds {

  private def hashed(kind: IdKind, fields: Field*): String =
    kind.prefix + IdEncoding.digest(kind.tag, fields)

  private def namespaced(kind: IdKind, ns: Namespace, normalized: String): String =
    s"${kind.prefix}${ns.key}:$normalized"

  /** Rejects empty strings and strings with surrounding whitespace (CONTRACTS.md section 3.2). */
  private def token(name: String, s: String): Either[String, String] =
    if (s.isEmpty) Left(s"$name must not be empty")
    else if (s != s.strip()) Left(s"$name must not have leading or trailing whitespace")
    else Right(s)

  private def requireId(name: String, kinds: Set[IdKind], s: String): Either[String, String] =
    validateAny(kinds, s).left.map(e => s"$name: $e").map(_ => s)

  private def nonNegative(name: String, n: Int): Either[String, Int] =
    if (n < 0) Left(s"$name must not be negative") else Right(n)

  // ---------------------------------------------------------------------------------------------
  // Groups of kinds accepted where a role allows several.
  // ---------------------------------------------------------------------------------------------
  val WorkKinds: Set[IdKind] = Set(IdKind.Work, IdKind.WorkFallback)
  val ResearcherKinds: Set[IdKind] = Set(IdKind.OrcidResearcher, IdKind.ScholarChainResearcher)
  val VenueKinds: Set[IdKind] = Set(IdKind.Venue, IdKind.VenueFallback)
  val InstitutionKinds: Set[IdKind] = Set(IdKind.Institution, IdKind.InstitutionFallback)
  val TopicKinds: Set[IdKind] = Set(IdKind.Topic, IdKind.TopicFallback)

  // ---------------------------------------------------------------------------------------------
  // Namespaced entity IDs.
  // ---------------------------------------------------------------------------------------------

  /**
   * Work ID: `w1:<namespace>:<normalized source ID>` for namespace doi, arxiv, dblp or openalex
   * (OpenAlex `W` IDs only). Which namespace a merged work uses is entity-resolution policy; see
   * [[preferredWorkNamespaces]] for the documented default precedence.
   */
  def work(ns: Namespace, rawSourceId: String): Either[String, String] =
    ns match {
      case Namespace.OpenAlex =>
        ExternalIds.normalizeOpenAlex(rawSourceId, Some('W')).map(namespaced(IdKind.Work, ns, _))
      case Namespace.Doi | Namespace.Arxiv | Namespace.Dblp =>
        ExternalIds.normalize(ns, rawSourceId).map(namespaced(IdKind.Work, ns, _))
      case other => Left(s"namespace '${other.key}' cannot identify a work")
    }

  /** Default precedence when a work has several authoritative IDs: DOI, arXiv, DBLP, OpenAlex. */
  val preferredWorkNamespaces: Vector[Namespace] =
    Vector(Namespace.Doi, Namespace.Arxiv, Namespace.Dblp, Namespace.OpenAlex)

  /**
   * Hashed fallback inputs shared by works, venues, institutions and topics. The source record ID
   * is normalized first ([[SourceRecordIds.normalizeInput]]), so every accepted form of one record
   * ID gives one fallback ID.
   */
  private def fallback(
      kind: IdKind,
      source: SourceType,
      sourceRecordId: String
  ): Either[String, String] =
    SourceRecordIds
      .normalizeInput(source, sourceRecordId)
      .map(id => hashed(kind, Field.Str(source.wire), Field.Str(id)))

  /**
   * Fallback work ID when no authoritative namespaced ID exists: `wf1:` + SHA-256(tag, sourceType
   * wire value, normalized source record ID).
   */
  def workFallback(source: SourceType, sourceRecordId: String): Either[String, String] =
    fallback(IdKind.WorkFallback, source, sourceRecordId)

  /** Venue ID: `vn1:dblp:<venue key>` or `vn1:openalex:S<digits>`. */
  def venue(ns: Namespace, rawSourceId: String): Either[String, String] = ns match {
    case Namespace.Dblp =>
      ExternalIds.normalizeDblpKey(rawSourceId).map(namespaced(IdKind.Venue, ns, _))
    case Namespace.OpenAlex =>
      ExternalIds.normalizeOpenAlex(rawSourceId, Some('S')).map(namespaced(IdKind.Venue, ns, _))
    case other => Left(s"namespace '${other.key}' cannot identify a venue")
  }

  def venueFallback(source: SourceType, sourceRecordId: String): Either[String, String] =
    fallback(IdKind.VenueFallback, source, sourceRecordId)

  /** Institution ID: `in1:openalex:I<digits>`. */
  def institution(rawOpenAlexId: String): Either[String, String] =
    ExternalIds
      .normalizeOpenAlex(rawOpenAlexId, Some('I'))
      .map(namespaced(IdKind.Institution, Namespace.OpenAlex, _))

  def institutionFallback(source: SourceType, sourceRecordId: String): Either[String, String] =
    fallback(IdKind.InstitutionFallback, source, sourceRecordId)

  /** Topic ID: `tp1:openalex:T<digits>`. */
  def topic(rawOpenAlexId: String): Either[String, String] =
    ExternalIds
      .normalizeOpenAlex(rawOpenAlexId, Some('T'))
      .map(namespaced(IdKind.Topic, Namespace.OpenAlex, _))

  def topicFallback(source: SourceType, sourceRecordId: String): Either[String, String] =
    fallback(IdKind.TopicFallback, source, sourceRecordId)

  // ---------------------------------------------------------------------------------------------
  // Source record references (review 03 R3-L1).
  // ---------------------------------------------------------------------------------------------

  /**
   * Source record reference: `src1:<namespace>:<normalized source record ID>` (CONTRACTS.md section
   * 3.5). The body is exactly the section 2.1 normal form of the record ID in that source, so a
   * reference names one source record and nothing else. Only `dblp` (a DBLP record key, any record
   * type) is defined; other namespaces are rejected until a form is added (additive).
   */
  def sourceRecord(ns: Namespace, rawRecordId: String): Either[String, String] = ns match {
    case Namespace.Dblp =>
      SourceRecordIds
        .normalizeInput(SourceType.Dblp, rawRecordId)
        .map(namespaced(IdKind.SourceRecord, ns, _))
    case other => Left(s"namespace '${other.key}' cannot name a source record reference")
  }

  /** Key prefix of DBLP person records (`www` records): `homepages/<pid>`. */
  val DblpPersonKeyPrefix: String = "homepages/"

  /**
   * Reference to the DBLP person record of a PID: `src1:dblp:homepages/<pid>`. The PID must already
   * be in normalized form (section 2); it is never trimmed or rewritten.
   */
  def dblpPersonRecord(pid: String): Either[String, String] =
    for {
      p <- token("pid", pid)
      n <- ExternalIds.normalizeDblpPid(p)
      _ <- if (n == p) Right(()) else Left(s"DBLP PID '$pid' is not in normalized form")
      r <- sourceRecord(Namespace.Dblp, DblpPersonKeyPrefix + n)
    } yield r

  /**
   * The PID that a DBLP person record reference yields: `src1:dblp:homepages/00/0001` gives
   * `00/0001`. Rejects any other ID, including references to DBLP publication records.
   */
  def dblpPidOfPersonRecord(ref: String): Either[String, String] = {
    val refPrefix = s"${IdKind.SourceRecord.prefix}${Namespace.Dblp.key}:$DblpPersonKeyPrefix"
    for {
      _ <- validate(IdKind.SourceRecord, ref)
      _ <-
        if (ref.startsWith(refPrefix)) Right(())
        else Left(s"'$ref' is not a reference to a DBLP person record ($refPrefix<pid>)")
      pid <- ExternalIds.normalizeDblpPid(ref.drop(refPrefix.length))
    } yield pid
  }

  // ---------------------------------------------------------------------------------------------
  // Researcher IDs.
  // ---------------------------------------------------------------------------------------------

  /** Validated ORCID researcher ID: `r1:orcid:<hyphenated ORCID with correct check character>`. */
  def researcherFromOrcid(rawOrcid: String): Either[String, String] =
    ExternalIds
      .normalizeOrcid(rawOrcid)
      .map(namespaced(IdKind.OrcidResearcher, Namespace.Orcid, _))

  /**
   * Versioned ScholarChain identity: `sr1:` + SHA-256(tag, anchor kind, anchor value). The anchor
   * is chosen by [[IdentityAnchor.select]].
   */
  def scholarChainResearcher(anchor: IdentityAnchor): Either[String, String] =
    IdentityAnchor
      .parse(anchor.kind, anchor.value)
      .map(a => hashed(IdKind.ScholarChainResearcher, Field.Str(a.kind), Field.Str(a.value)))

  // ---------------------------------------------------------------------------------------------
  // Mentions, authorships, edges.
  // ---------------------------------------------------------------------------------------------

  /**
   * Author mention: `am1:` + SHA-256(tag, sourceType wire, normalized source record ID of the work
   * in that source, 1-based author position). The work's source record ID is normalized first
   * ([[SourceRecordIds.normalizeInput]]).
   */
  def authorMention(
      source: SourceType,
      workSourceRecordId: String,
      position: Int
  ): Either[String, String] =
    for {
      id <- SourceRecordIds
        .normalizeInput(source, workSourceRecordId)
        .left
        .map(m => s"workSourceRecordId: $m")
      p <- if (position < 1) Left("position must be at least 1") else Right(position)
    } yield hashed(IdKind.AuthorMention, Field.Str(source.wire), Field.Str(id), Field.Num(p))

  /** Authorship: `au1:` + SHA-256(tag, work ID, mention ID, researcher ID). */
  def authorship(workId: String, mentionId: String, researcherId: String): Either[String, String] =
    for {
      w <- requireId("workId", WorkKinds, workId)
      m <- requireId("mentionId", Set(IdKind.AuthorMention), mentionId)
      r <- requireId("researcherId", ResearcherKinds, researcherId)
    } yield hashed(IdKind.Authorship, Field.Str(w), Field.Str(m), Field.Str(r))

  /**
   * Coauthor edge: `ce1:` + SHA-256(tag, researcher A, researcher B, window start year, window end
   * year, policy version), with (A, B) in canonical order ([[Pairs.canonical]]). Input order does
   * not matter; a self-pair or an inverted window is rejected.
   */
  def coauthorEdge(
      researcherX: String,
      researcherY: String,
      windowStartYear: Int,
      windowEndYear: Int,
      policyVersion: String
  ): Either[String, String] =
    for {
      x <- requireId("researcherA", ResearcherKinds, researcherX)
      y <- requireId("researcherB", ResearcherKinds, researcherY)
      pair <- Pairs.canonical(x, y)
      _ <-
        if (windowStartYear > windowEndYear)
          Left(s"window start year $windowStartYear exceeds end year $windowEndYear")
        else Right(())
      pv <- token("policyVersion", policyVersion)
    } yield hashed(
      IdKind.CoauthorEdge,
      Field.Str(pair._1),
      Field.Str(pair._2),
      Field.Num(windowStartYear),
      Field.Num(windowEndYear),
      Field.Str(pv)
    )

  /**
   * Chunk or profile: `ch1:` + SHA-256(tag, entity ID, source version, document type wire value,
   * optional ordinal, text hash), where text hash = [[IdEncoding.textHash]] of the text.
   */
  def textUnit(
      entityId: String,
      sourceVersion: String,
      documentType: DocumentType,
      ordinal: Option[Int],
      textHash: String
  ): Either[String, String] =
    for {
      e <- token("entityId", entityId)
      v <- token("sourceVersion", sourceVersion)
      o <- ordinal match {
        case Some(n) => nonNegative("ordinal", n).map(Some(_))
        case None => Right(None)
      }
      h <-
        if (IdEncoding.isSha256Hex(textHash)) Right(textHash)
        else Left("textHash must be 64 lowercase hex characters")
    } yield hashed(
      IdKind.TextUnit,
      Field.Str(e),
      Field.Str(v),
      Field.Str(documentType.wire),
      Field.Opt(o.map(Field.Num(_))),
      Field.Str(h)
    )

  /**
   * Why `id` is not acceptable source evidence for an edge of `edgeType`, or None. The single rule
   * used by both [[graphEdge]] and the GraphEdge validator: every entry is a ScholarChain stable
   * ID, and for `COAUTHORED_WITH` a coauthor edge (`ce1:`) ID.
   */
  def sourceEvidenceError(edgeType: GraphEdgeType, id: String): Option[String] =
    kindOf(id) match {
      case None => Some(s"'$id' is not a ScholarChain stable ID")
      case Some(k) if edgeType == GraphEdgeType.CoauthoredWith && k != IdKind.CoauthorEdge =>
        Some(s"COAUTHORED_WITH source evidence must be a CoauthorEdge (ce1:) ID, got '$id'")
      case Some(_) => None
    }

  /**
   * Graph edge: `ge1:` + SHA-256(tag, edge type wire value, from, to, policy version, source
   * evidence list). Undirected edge types use canonical endpoint order. Source evidence is the
   * sorted (byte-wise UTF-8), deduplicated, non-empty list of stable IDs of the records the edge is
   * derived from (for `COAUTHORED_WITH`: the `ce1:` coauthor edge ID); see [[sourceEvidenceError]].
   */
  def graphEdge(
      edgeType: GraphEdgeType,
      fromId: String,
      toId: String,
      policyVersion: String,
      sourceEvidenceIds: Iterable[String]
  ): Either[String, String] =
    for {
      f <- token("fromId", fromId)
      t <- token("toId", toId)
      ends <-
        if (edgeType.undirected) Pairs.canonical(f, t)
        else if (f == t) Left(s"self-loop is not allowed: '$f'")
        else Right((f, t))
      pv <- token("policyVersion", policyVersion)
      ev = IdEncoding.sortedDistinct(sourceEvidenceIds)
      _ <- if (ev.isEmpty) Left("sourceEvidenceIds must not be empty") else Right(())
      _ <- ev.view.flatMap(sourceEvidenceError(edgeType, _)).headOption.toLeft(())
    } yield hashed(
      IdKind.GraphEdge,
      Field.Str(edgeType.wire),
      Field.Str(ends._1),
      Field.Str(ends._2),
      Field.Str(pv),
      Field.Many(ev)
    )

  /**
   * The graph path that the evidence ID hashes. `COAUTHOR_EDGE` evidence names one undirected edge,
   * so its path must be exactly its two endpoints and is put in canonical pair order (direction
   * never changes the ID). Every other type keeps path order: a `GRAPH_PATH` is the ordered answer
   * from a query's start node to its end node (CONTRACTS.md section 3.5).
   */
  def evidenceGraphPath(
      evidenceType: EvidenceType,
      graphPath: Option[Vector[String]]
  ): Either[String, Option[Vector[String]]] =
    (evidenceType, graphPath) match {
      case (EvidenceType.CoauthorEdge, Some(Vector(x, y))) =>
        Pairs.canonical(x, y).map((a, b) => Some(Vector(a, b)))
      case (EvidenceType.CoauthorEdge, Some(other)) =>
        Left(s"COAUTHOR_EDGE graphPath must be exactly two endpoints, got ${other.size}")
      case (_, p) => Right(p)
    }

  /**
   * Evidence: `ev1:` + SHA-256(tag, evidence type wire value, source URI, optional work ID,
   * optional chunk ID, optional graph path from [[evidenceGraphPath]]). Score, text and provenance
   * are not inputs, so the same evidence retrieved by different runs has the same ID.
   */
  def evidence(
      evidenceType: EvidenceType,
      sourceUri: String,
      workId: Option[String],
      chunkId: Option[String],
      graphPath: Option[Vector[String]]
  ): Either[String, String] =
    for {
      uri <- token("sourceUri", sourceUri)
      path <- evidenceGraphPath(evidenceType, graphPath)
    } yield hashed(
      IdKind.Evidence,
      Field.Str(evidenceType.wire),
      Field.Str(uri),
      Field.Opt(workId.map(Field.Str(_))),
      Field.Opt(chunkId.map(Field.Str(_))),
      Field.Opt(path.map(Field.Many(_)))
    )

  /**
   * Match decision: `md1:` + SHA-256(tag, source ID, target ID, policy version, run ID). Source and
   * target are ScholarChain stable IDs (for example a mention and a researcher), never raw source
   * record IDs, so no unnormalized source form is hashed.
   */
  def matchDecision(
      sourceId: String,
      targetId: String,
      policyVersion: String,
      runId: String
  ): Either[String, String] =
    for {
      s <- token("sourceId", sourceId)
      _ <- kindOf(s).toRight(s"sourceId: '$s' is not a ScholarChain stable ID")
      t <- token("targetId", targetId)
      _ <- kindOf(t).toRight(s"targetId: '$t' is not a ScholarChain stable ID")
      pv <- token("policyVersion", policyVersion)
      r <- requireId("runId", Set(IdKind.Run), runId)
    } yield hashed(IdKind.MatchDecision, Field.Str(s), Field.Str(t), Field.Str(pv), Field.Str(r))

  /** Evidence bundle: `eb1:` + SHA-256(tag, query plan ID, sorted distinct evidence IDs). */
  def evidenceBundle(queryId: String, evidenceIds: Iterable[String]): Either[String, String] =
    requireId("queryId", Set(IdKind.QueryPlan), queryId).map(q =>
      hashed(
        IdKind.EvidenceBundle,
        Field.Str(q),
        Field.Many(IdEncoding.sortedDistinct(evidenceIds))
      )
    )

  /** Query plan: `qp1:` + SHA-256(tag, run ID of the runtime request, question text). */
  def queryPlan(runId: String, question: String): Either[String, String] =
    for {
      r <- requireId("runId", Set(IdKind.Run), runId)
      q <- if (question.isEmpty) Left("question must not be empty") else Right(question)
    } yield hashed(IdKind.QueryPlan, Field.Str(r), Field.Str(q))

  /** Claim: `cl1:` + SHA-256(tag, query plan ID, 0-based claim ordinal, claim text). */
  def claim(queryId: String, ordinal: Int, text: String): Either[String, String] =
    for {
      q <- requireId("queryId", Set(IdKind.QueryPlan), queryId)
      o <- nonNegative("ordinal", ordinal)
      t <- if (text.isEmpty) Left("claim text must not be empty") else Right(text)
    } yield hashed(IdKind.Claim, Field.Str(q), Field.Num(o), Field.Str(t))

  /** Answer: `an1:` + SHA-256(tag, query plan ID, evidence bundle ID, answer text). */
  def answer(
      queryId: String,
      evidenceBundleId: String,
      answerText: String
  ): Either[String, String] =
    for {
      q <- requireId("queryId", Set(IdKind.QueryPlan), queryId)
      b <- requireId("evidenceBundleId", Set(IdKind.EvidenceBundle), evidenceBundleId)
      t <- if (answerText.isEmpty) Left("answer text must not be empty") else Right(answerText)
    } yield hashed(IdKind.Answer, Field.Str(q), Field.Str(b), Field.Str(t))

  // ---------------------------------------------------------------------------------------------
  // Phase 4 pre-entity-resolution IDs (CONTRACTS.md section 10.2; approved 2026-11-08, G2-1).
  // Same hash-v1 encoding; new domain tags, so no existing ID can collide.
  // ---------------------------------------------------------------------------------------------

  /**
   * Source work record: `sw1:` + SHA-256(tag, sourceType wire value, normalized source record ID).
   * The inputs equal those of `wf1:`, but the domain tag differs, so the two never collide. It
   * names the record as read from one source (two sources that share a DOI give two `sw1:` IDs and
   * one `w1:doi:` work ID). `SCHOLARCHAIN` is rejected: a source work comes from a dataset.
   */
  def sourceWork(source: SourceType, sourceRecordId: String): Either[String, String] =
    if (source == SourceType.ScholarChain)
      Left("a source work record must come from a dataset source, not SCHOLARCHAIN")
    else
      SourceRecordIds
        .normalizeInput(source, sourceRecordId)
        .map(id => hashed(IdKind.SourceWork, Field.Str(source.wire), Field.Str(id)))

  /**
   * Mention pair: `mp1:` + SHA-256(tag, mention A, mention B), with (A, B) the canonical order
   * ([[Pairs.canonical]]) of two author-mention (`am1:`) IDs. Input order does not matter; a
   * self-pair is rejected. The work is not an input: an `am1:` ID already names its source work.
   */
  def mentionPair(mentionX: String, mentionY: String): Either[String, String] =
    for {
      x <- requireId("mentionA", Set(IdKind.AuthorMention), mentionX)
      y <- requireId("mentionB", Set(IdKind.AuthorMention), mentionY)
      pair <- Pairs.canonical(x, y)
    } yield hashed(IdKind.MentionPair, Field.Str(pair._1), Field.Str(pair._2))

  /** The ID kinds allowed on the (left, right) sides of a match candidate of each kind. */
  def matchCandidateSideKinds(kind: MatchCandidateKind): (Set[IdKind], Set[IdKind]) = kind match {
    case MatchCandidateKind.MentionMention =>
      (Set(IdKind.AuthorMention), Set(IdKind.AuthorMention))
    case MatchCandidateKind.WorkWork => (Set(IdKind.SourceWork), Set(IdKind.SourceWork))
    case MatchCandidateKind.MentionPersonRecord =>
      (Set(IdKind.AuthorMention), Set(IdKind.SourceRecord))
  }

  /**
   * Why `(left, right)` cannot be the compared pair of a candidate of `kind`, or None. Symmetric
   * kinds require canonical order (never swapped); `MENTION_PERSON_RECORD` requires a DBLP person
   * record reference (`src1:dblp:homepages/<pid>`) on the right.
   */
  def matchCandidateSidesError(
      kind: MatchCandidateKind,
      left: String,
      right: String
  ): Option[String] = {
    val (lk, rk) = matchCandidateSideKinds(kind)
    validateAny(lk, left).left
      .map(m => s"leftId: $m")
      .flatMap(_ => validateAny(rk, right).left.map(m => s"rightId: $m"))
      .flatMap(_ =>
        if (kind.symmetric) Pairs.check(left, right).toLeft(())
        else if (left == right) Left(s"self-pair is not allowed: '$left'")
        else Right(())
      )
      .flatMap(_ =>
        if (kind == MatchCandidateKind.MentionPersonRecord)
          dblpPidOfPersonRecord(right).left.map(m => s"rightId: $m").map(_ => ())
        else Right(())
      )
      .left
      .toOption
  }

  /**
   * Match candidate: `mc1:` + SHA-256(tag, candidate kind wire value, left ID, right ID,
   * feature-set version). Symmetric kinds put (left, right) in canonical order first, so input
   * order does not matter. Block keys, features, run and provenance are not inputs: the same
   * compared pair under the same feature-set version has one ID in every run and whichever blocks
   * produced it.
   */
  def matchCandidate(
      kind: MatchCandidateKind,
      leftId: String,
      rightId: String,
      featureSetVersion: String
  ): Either[String, String] =
    for {
      l <- token("leftId", leftId)
      r <- token("rightId", rightId)
      sides <-
        if (kind.symmetric) Pairs.canonical(l, r)
        else Right((l, r))
      _ <- matchCandidateSidesError(kind, sides._1, sides._2).toLeft(())
      fv <- token("featureSetVersion", featureSetVersion)
    } yield hashed(
      IdKind.MatchCandidate,
      Field.Str(kind.wire),
      Field.Str(sides._1),
      Field.Str(sides._2),
      Field.Str(fv)
    )

  // ---------------------------------------------------------------------------------------------
  // Phase 6 (CONTRACTS.md section 3.5; approved by independent review R-C1C2-2 (2026-11-21) under
  // G6-0; signed off by the human on 2026-11-21 (Phase 6 decision register, round 2)). Same hash-v1
  // encoding; new domain tags, so no existing ID can collide.
  // ---------------------------------------------------------------------------------------------

  private def windowYears(start: Int, end: Int): Either[String, Unit] =
    if (start < 1000 || start > 9999 || end < 1000 || end > 9999)
      Left(s"window years must be four-digit (1000..9999), got $start and $end")
    else if (start > end) Left(s"window start year $start exceeds end year $end")
    else Right(())

  /**
   * Path evidence: `pe1:` + SHA-256(tag, window start year, window end year, policy version, max
   * hops, source researcher ID, target researcher ID, status wire value, list(researcher IDs)).
   * `maxHops` (at least 1) is the hop bound H of the query, so `NOT_FOUND_WITHIN_H` for H = 3 and
   * for H = 6 are different evidence. Path order is kept: the path from s to t and the reversed
   * path from t to s are different evidence. Every researcher ID must be an `r1:` or `sr1:` ID; the
   * list may be empty (statuses without a path).
   */
  def pathEvidence(
      windowStartYear: Int,
      windowEndYear: Int,
      policyVersion: String,
      maxHops: Int,
      sourceResearcherId: String,
      targetResearcherId: String,
      status: PathStatus,
      researcherIds: Vector[String]
  ): Either[String, String] =
    for {
      _ <- windowYears(windowStartYear, windowEndYear)
      pv <- token("policyVersion", policyVersion)
      _ <- if (maxHops >= 1) Right(()) else Left(s"maxHops must be at least 1, got $maxHops")
      s <- requireId("sourceResearcherId", ResearcherKinds, sourceResearcherId)
      t <- requireId("targetResearcherId", ResearcherKinds, targetResearcherId)
      _ <- researcherIds.zipWithIndex
        .collectFirst(Function.unlift { (r, i) =>
          validateAny(ResearcherKinds, r).left.toOption.map(m => s"researcherIds[$i]: $m")
        })
        .toLeft(())
    } yield hashed(
      IdKind.PathEvidence,
      Field.Num(windowStartYear),
      Field.Num(windowEndYear),
      Field.Str(pv),
      Field.Num(maxHops),
      Field.Str(s),
      Field.Str(t),
      Field.Str(status.wire),
      Field.Many(researcherIds)
    )

  /** The ID kinds a semantic summary subject of each type may have. */
  def summarySubjectKinds(t: SummarySubjectType): Set[IdKind] = t match {
    case SummarySubjectType.Researcher => ResearcherKinds
    // A community is named by its smallest member researcher ID (ruling O12; CONTRACTS.md,
    // community ID definition).
    case SummarySubjectType.Community => ResearcherKinds
    case SummarySubjectType.Path => Set(IdKind.PathEvidence)
    case SummarySubjectType.Work => WorkKinds
    case SummarySubjectType.Topic => TopicKinds
    // Phase 8, human decision H8-4: the ss1: formula is unchanged; only its input domain grows.
    case SummarySubjectType.Institution => InstitutionKinds
  }

  /**
   * Semantic summary: `ss1:` + SHA-256(tag, subject type wire value, subject ID, window start year,
   * window end year, template version, text hash, list(sorted distinct evidence IDs)), where text
   * hash is [[IdEncoding.textHash]] of the full summary text (section 3.2, as for `ch1:`; the
   * record's `text` always holds the full text, and `textRef` is only a pointer to a copy). The
   * evidence IDs are sorted (byte-wise UTF-8) and made distinct here, so their order in the input
   * does not matter; there must be at least one, and each must be a ScholarChain stable ID.
   */
  def semanticSummary(
      subjectType: SummarySubjectType,
      subjectId: String,
      windowStartYear: Int,
      windowEndYear: Int,
      templateVersion: String,
      textHash: String,
      evidenceIds: Vector[String]
  ): Either[String, String] =
    for {
      s <- requireId("subjectId", summarySubjectKinds(subjectType), subjectId)
      _ <- windowYears(windowStartYear, windowEndYear)
      tv <- token("templateVersion", templateVersion)
      h <-
        if (IdEncoding.isSha256Hex(textHash)) Right(textHash)
        else Left("textHash must be 64 lowercase hex characters")
      _ <- if (evidenceIds.nonEmpty) Right(()) else Left("evidenceIds must not be empty")
      _ <- evidenceIds.zipWithIndex
        .collectFirst {
          case (x, i) if kindOf(x).isEmpty =>
            s"evidenceIds[$i]: '$x' is not a ScholarChain stable ID"
        }
        .toLeft(())
    } yield hashed(
      IdKind.SemanticSummary,
      Field.Str(subjectType.wire),
      Field.Str(s),
      Field.Num(windowStartYear),
      Field.Num(windowEndYear),
      Field.Str(tv),
      Field.Str(h),
      Field.Many(IdEncoding.sortedDistinct(evidenceIds))
    )

  private val SnapshotPattern = "^[A-Za-z0-9][A-Za-z0-9._-]*$".r

  /**
   * True when `s` is an acceptable snapshot label (shared contract S3a, amendment A1; CONTRACTS.md
   * section 5.1): `^[A-Za-z0-9][A-Za-z0-9._-]*$` (no `:`, space or `/`, so it is safe as an S3 key
   * segment and a Hadoop or Spark partition value), and not `unresolved` in any case.
   */
  def isSnapshotLabel(s: String): Boolean =
    SnapshotPattern.matches(s) && !s.equalsIgnoreCase("unresolved")

  /** Dataset snapshot node: `ds1:<manifest key>:<snapshot>` (not hashed). */
  def datasetSnapshot(source: SourceType, snapshot: String): Either[String, String] =
    if (isSnapshotLabel(snapshot))
      Right(s"${IdKind.DatasetSnapshot.prefix}${source.manifestKey}:$snapshot")
    else Left(s"malformed snapshot label '$snapshot'")

  // ---------------------------------------------------------------------------------------------
  // Validators.
  // ---------------------------------------------------------------------------------------------

  private val Envelope = "^([a-z]+)([0-9]+):(.*)$".r

  /** Validates `s` as an ID of exactly `kind`, with a clear message when it is not. */
  def validate(kind: IdKind, s: String): Either[String, Unit] = s match {
    case Envelope(code, version, body) if code == kind.code =>
      val v = version.toIntOption.getOrElse(-1)
      if (!kind.supportedVersions.contains(v) || version.startsWith("0"))
        Left(
          s"unsupported ${kind.toString} ID version $version in '$s' " +
            s"(supported: ${kind.supportedVersions.toVector.sorted.mkString(", ")})"
        )
      else validateBody(kind, body).left.map(e => s"malformed ${kind.toString} ID '$s': $e")
    case _ => Left(s"malformed ${kind.toString} ID '$s': expected prefix '${kind.prefix}'")
  }

  private def validateBody(kind: IdKind, body: String): Either[String, Unit] = kind.shape match {
    case IdShape.Hashed =>
      if (IdEncoding.isSha256Hex(body)) Right(()) else Left("expected 64 lowercase hex characters")
    case IdShape.Uuid =>
      if (RunIds.isValid(IdKind.Run.prefix + body)) Right(())
      else Left("expected a lowercase version-4 UUID")
    case IdShape.DatasetSnapshot =>
      body.split(":", 2) match {
        case Array(key, snap)
            if SourceType.fromManifestKey(key).isDefined && isSnapshotLabel(snap) =>
          Right(())
        case _ => Left("expected <manifest key>:<snapshot>")
      }
    case IdShape.Namespaced(allowed) =>
      body.split(":", 2) match {
        case Array(nsKey, id) =>
          Namespace.fromKey(nsKey).filter(allowed.contains) match {
            case None =>
              Left(
                s"namespace '$nsKey' is not allowed (allowed: ${allowed.map(_.key).mkString(", ")})"
              )
            case Some(ns) =>
              val renormalized: Either[String, String] = kind match {
                case IdKind.Work => work(ns, id)
                case IdKind.Venue => venue(ns, id)
                case IdKind.Institution => institution(id)
                case IdKind.Topic => topic(id)
                case IdKind.OrcidResearcher => researcherFromOrcid(id)
                case IdKind.SourceRecord => sourceRecord(ns, id)
                case _ => Left("unsupported namespaced kind")
              }
              renormalized.flatMap(expected =>
                if (expected == s"${kind.prefix}$body") Right(())
                else Left(s"source ID is not in normalized form (expected '$expected')")
              )
          }
        case _ => Left("expected <namespace>:<source ID>")
      }
  }

  /** Validates `s` as an ID of any of `kinds`. */
  def validateAny(kinds: Set[IdKind], s: String): Either[String, Unit] = {
    val results = kinds.toVector.sortBy(_.code).map(k => validate(k, s))
    if (results.exists(_.isRight)) Right(())
    else {
      // Prefer the message of the kind whose code matches the ID's prefix.
      val matching = kinds.toVector.sortBy(_.code).zip(results).collectFirst {
        case (k, Left(msg))
            if s.startsWith(k.code) && s.drop(k.code.length).headOption.exists(_.isDigit) =>
          msg
      }
      Left(
        matching.getOrElse(
          s"'$s' is not a valid ${kinds.map(_.toString).toVector.sorted.mkString(" or ")} ID"
        )
      )
    }
  }

  /** Returns the kind of a syntactically valid ID, if any. */
  def kindOf(s: String): Option[IdKind] = IdKind.values.find(k => validate(k, s).isRight)
}
