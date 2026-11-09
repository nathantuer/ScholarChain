package scholarchain.core.validation

import java.net.URI
import java.time.Instant
import scala.util.Try

import scholarchain.core.ids.{
  ExternalIds,
  IdEncoding,
  IdKind,
  IdentityAnchor,
  Namespace,
  Pairs,
  RunIds,
  SourceRecordIds,
  StableIds
}
import scholarchain.core.model.*
import scholarchain.core.normalize.BlockingKeys

/** One validation failure. `path` is a JSON-path-like location such as `$.provenance.runId`. */
final case class ValidationError(path: String, message: String) {
  override def toString: String = s"$path: $message"
}

/** Pure validation of a value: returns every error found, never throws for invalid input. */
trait Validator[A] {
  def errors(a: A, path: String): Vector[ValidationError]
}

object Validation {

  /** All errors of `a`, rooted at `$`. */
  def errors[A](a: A)(using v: Validator[A]): Vector[ValidationError] = v.errors(a, "$")

  /** Right(a) when `a` has no errors, otherwise every error. */
  def validate[A](a: A)(using v: Validator[A]): Either[Vector[ValidationError], A] = {
    val es = errors(a)
    if (es.isEmpty) Right(a) else Left(es)
  }
}

/**
 * The validation rules for every record (CONTRACTS.md section 7 lists each rule). Errors
 * accumulate; a rule that depends on a field already reported invalid may be skipped.
 */
object Validators {

  type Errors = Vector[ValidationError]
  private val ok: Errors = Vector.empty

  private def err(path: String, msg: String): Errors = Vector(ValidationError(path, msg))
  private def check(cond: Boolean, path: String, msg: => String): Errors =
    if (cond) ok else err(path, msg)

  private def fromEither(path: String, e: Either[String, ?]): Errors =
    e.fold(m => err(path, m), _ => ok)

  // ---------------------------------------------------------------------------------------------
  // Field rules.
  // ---------------------------------------------------------------------------------------------

  /** Non-empty and not only whitespace. */
  def nonBlank(path: String, s: String): Errors =
    check(s.strip().nonEmpty, path, "must not be blank")

  /** Non-empty, with no leading or trailing whitespace (identifier-like tokens). */
  def token(path: String, s: String): Errors =
    if (s.isEmpty) err(path, "must not be empty")
    else check(s == s.strip(), path, "must not have leading or trailing whitespace")

  def optNonBlank(path: String, s: Option[String]): Errors =
    s.fold(ok)(nonBlank(path, _))

  def schemaVersion(path: String, v: Int): Errors =
    check(
      SchemaVersions.Supported.contains(v),
      path,
      s"unsupported schema version $v (supported: ${SchemaVersions.Supported.toVector.sorted.mkString(", ")})"
    )

  /** Confidence must be finite and within [0, 1]; NaN and infinities are rejected. */
  def confidence(path: String, d: Double): Errors =
    if (d.isNaN || d.isInfinite) err(path, s"confidence must be finite, got $d")
    else check(d >= 0.0 && d <= 1.0, path, s"confidence $d is outside [0, 1]")

  def finite(path: String, d: Double): Errors =
    check(!d.isNaN && !d.isInfinite, path, s"must be finite, got $d")

  def nonNegative(path: String, n: Long): Errors =
    check(n >= 0, path, s"must not be negative, got $n")

  def nonNegativeFinite(path: String, d: Double): Errors =
    if (d.isNaN || d.isInfinite) err(path, s"must be finite, got $d")
    else check(d >= 0.0, path, s"must not be negative, got $d")

  /** Four-digit publication year. */
  def year(path: String, y: Int): Errors =
    check(y >= 1000 && y <= 9999, path, s"year $y is outside 1000..9999")

  def optYear(path: String, y: Option[Int]): Errors = y.fold(ok)(year(path, _))

  /** Start year must not exceed end year. */
  def window(path: String, start: Int, end: Int): Errors =
    year(s"$path.start", start) ++ year(s"$path.end", end) ++
      check(start <= end, path, s"start year $start exceeds end year $end")

  def id(path: String, kind: IdKind, s: String): Errors =
    fromEither(path, StableIds.validate(kind, s))

  def idAny(path: String, kinds: Set[IdKind], s: String): Errors =
    fromEither(path, StableIds.validateAny(kinds, s))

  def optId(path: String, kinds: Set[IdKind], s: Option[String]): Errors =
    s.fold(ok)(idAny(path, kinds, _))

  def ids(path: String, kinds: Set[IdKind], xs: Vector[String]): Errors =
    xs.zipWithIndex.flatMap((x, i) => idAny(s"$path[$i]", kinds, x))

  /** Strictly increasing in byte-wise UTF-8 order (sorted and distinct). */
  def sortedDistinct(path: String, xs: Vector[String]): Errors =
    xs.zip(xs.drop(1)).zipWithIndex.flatMap { case ((a, b), i) =>
      check(
        Pairs.isCanonical(a, b),
        s"$path[${i + 1}]",
        s"must be sorted and distinct ('$a' then '$b')"
      )
    }

  def distinct(path: String, xs: Vector[String]): Errors =
    check(xs.distinct.size == xs.size, path, "must not contain duplicates")

  def absoluteUri(path: String, s: String): Errors =
    Try(new URI(s)).toOption match {
      case Some(u) if u.isAbsolute && s == s.strip() && s.nonEmpty => ok
      case _ => err(path, s"must be an absolute URI, got '$s'")
    }

  def optUri(path: String, s: Option[String]): Errors = s.fold(ok)(absoluteUri(path, _))

  /** ISO-8601 instant in UTC with a `Z` suffix, for example `2026-11-05T12:00:00Z`. */
  def utcInstant(path: String, s: String): Errors =
    check(
      s.endsWith("Z") && Try(Instant.parse(s)).isSuccess,
      path,
      s"must be an ISO-8601 UTC instant ending in Z, got '$s'"
    )

  def mapKeys(path: String, keys: Iterable[String]): Errors =
    keys.toVector.flatMap(k => token(s"$path.$k", k))

  def externalId(path: String, e: ExternalId): Errors =
    Namespace.fromKey(e.namespace) match {
      case None => err(s"$path.namespace", s"unknown namespace '${e.namespace}'")
      case Some(ns) =>
        ExternalIds.normalize(ns, e.id) match {
          case Left(m) => err(s"$path.id", m)
          case Right(n) => check(n == e.id, s"$path.id", s"not in normalized form (expected '$n')")
        }
    }

  def externalIds(path: String, xs: Vector[ExternalId]): Errors =
    xs.zipWithIndex.flatMap((e, i) => externalId(s"$path[$i]", e)) ++
      check(xs.distinct.size == xs.size, path, "must not contain duplicates")

  def orcid(path: String, o: Option[String]): Errors = o.fold(ok) { v =>
    ExternalIds.normalizeOrcid(v) match {
      case Left(m) => err(path, m)
      case Right(n) => check(n == v, path, s"not in normalized form (expected '$n')")
    }
  }

  private def recomputed(path: String, actual: String, expected: Either[String, String]): Errors =
    expected match {
      case Left(m) => err(path, s"cannot recompute ID: $m")
      case Right(e) => check(e == actual, path, s"does not match its formula (expected '$e')")
    }

  // ---------------------------------------------------------------------------------------------
  // Provenance (shared contract S4).
  // ---------------------------------------------------------------------------------------------

  /**
   * A snapshot label of a given source (shared contract S3a): a valid label, and for `SCHOLARCHAIN`
   * (a run's derived output) exactly `run-<uuid>`.
   */
  def snapshotRef(path: String, source: SourceType, snapshot: String): Errors =
    if (!StableIds.isSnapshotLabel(snapshot))
      err(path, s"malformed snapshot label '$snapshot'")
    else
      check(
        source != SourceType.ScholarChain || RunIds.isRunSnapshotLabel(snapshot),
        path,
        s"a SCHOLARCHAIN snapshot must be run-<uuid>, got '$snapshot'"
      )

  /** Provenance of a record whose own schema version is `recordVersion`. */
  def provenance(path: String, p: Provenance, recordVersion: Int): Errors =
    check(
      StableIds.isSnapshotLabel(p.snapshot),
      s"$path.snapshot",
      s"provenance snapshot '${p.snapshot}' is missing or malformed"
    ) ++
      check(
        p.sourceRecordIds.nonEmpty,
        s"$path.sourceRecordIds",
        "provenance sourceRecordIds must not be empty"
      ) ++
      p.sourceRecordIds.zipWithIndex.flatMap((s, i) =>
        SourceRecordIds
          .check(p.sourceType, s)
          .fold(ok)(m => err(s"$path.sourceRecordIds[$i]", m))
      ) ++
      id(s"$path.runId", IdKind.Run, p.runId) ++
      schemaVersion(s"$path.schemaVersion", p.schemaVersion) ++
      check(
        p.schemaVersion == recordVersion,
        s"$path.schemaVersion",
        s"provenance schemaVersion ${p.schemaVersion} differs from the record's $recordVersion"
      ) ++
      p.upstreamSnapshots.zipWithIndex.flatMap((u, i) =>
        snapshotRef(s"$path.upstreamSnapshots[$i].snapshot", u.sourceType, u.snapshot)
      ) ++
      optNonBlank(s"$path.policyVersion", p.policyVersion) ++
      (if (p.sourceType == SourceType.ScholarChain)
         check(
           p.upstreamSnapshots.nonEmpty,
           s"$path.upstreamSnapshots",
           "derived (SCHOLARCHAIN) provenance must list its upstream snapshots"
         ) ++ (RunIds.snapshotLabel(p.runId) match {
           case Right(expected) =>
             check(
               p.snapshot == expected,
               s"$path.snapshot",
               s"derived (SCHOLARCHAIN) provenance snapshot must be run-<uuid> of its run ID " +
                 s"(expected '$expected')"
             )
           case Left(_) => ok // the malformed run ID is reported at runId
         })
       else ok)

  given Validator[Provenance] = (p, path) => provenance(path, p, p.schemaVersion)

  private def common(path: String, version: Int, p: Provenance): Errors =
    schemaVersion(s"$path.schemaVersion", version) ++ provenance(s"$path.provenance", p, version)

  /**
   * Cross-record citation check (CONTRACTS.md sections 3.6 and 7; audit 05 finding 6). A `dblp-pid`
   * carried by a record under `SCHOLARCHAIN` provenance is entity-resolution-attached: the record's
   * provenance `sourceRecordIds` must cite an `md1:` match decision and, for each distinct PID, the
   * DBLP person record `src1:dblp:homepages/<pid>` that yields exactly that PID
   * (`StableIds.dblpPidOfPersonRecord`). A `dblp-pid` under a source's own provenance is
   * source-supplied and is not checked here. `carried` lists each external ID with its JSON path.
   * Errors are reported at `<path>.provenance.sourceRecordIds`.
   */
  def attachedPidCitationErrors(
      path: String,
      p: Provenance,
      carried: Vector[(String, ExternalId)]
  ): Errors =
    if (p.sourceType != SourceType.ScholarChain) ok
    else {
      val pids = carried.collect {
        case (at, e) if e.namespace == Namespace.DblpPid.key => (at, e.id)
      }
      if (pids.isEmpty) ok
      else {
        val at = s"$path.provenance.sourceRecordIds"
        val byPid = pids.groupMap(_._2)(_._1)
        val order = pids.map(_._2).distinct
        val citedPids =
          p.sourceRecordIds.flatMap(s => StableIds.dblpPidOfPersonRecord(s).toOption).distinct
        val cited = if (citedPids.isEmpty) "none" else citedPids.mkString(", ")
        val hasDecision =
          p.sourceRecordIds.exists(s => StableIds.validate(IdKind.MatchDecision, s).isRight)
        check(
          hasDecision,
          at,
          s"a SCHOLARCHAIN record that carries a dblp-pid (at ${pids.map(_._1).mkString(", ")}) " +
            "carries an entity-resolution-attached PID, so its provenance sourceRecordIds must " +
            "cite the md1: match decision that attached it (CONTRACTS.md section 3.6)"
        ) ++
          order.flatMap { pid =>
            check(
              citedPids.contains(pid),
              at,
              s"a SCHOLARCHAIN record that carries dblp-pid '$pid' (at " +
                s"${byPid(pid).mkString(", ")}) must cite the DBLP person record " +
                s"src1:dblp:${StableIds.DblpPersonKeyPrefix}$pid in its provenance " +
                s"sourceRecordIds (CONTRACTS.md section 3.6); cited person records yield: $cited"
            )
          }
      }
    }

  private def indexed(path: String, xs: Vector[ExternalId]): Vector[(String, ExternalId)] =
    xs.zipWithIndex.map((e, i) => (s"$path[$i]", e))

  // ---------------------------------------------------------------------------------------------
  // Records.
  // ---------------------------------------------------------------------------------------------

  given Validator[AuthorMention] = (m, path) =>
    common(path, m.schemaVersion, m.provenance) ++
      id(s"$path.mentionId", IdKind.AuthorMention, m.mentionId) ++
      idAny(s"$path.workId", StableIds.WorkKinds, m.workId) ++
      check(
        m.position >= 1,
        s"$path.position",
        s"position must be at least 1, got ${m.position}"
      ) ++
      nonBlank(s"$path.rawName", m.rawName) ++
      nonBlank(s"$path.normalizedName", m.normalizedName) ++
      orcid(s"$path.orcid", m.orcid) ++
      externalIds(s"$path.sourceAuthorIds", m.sourceAuthorIds) ++
      attachedPidCitationErrors(
        path,
        m.provenance,
        indexed(s"$path.sourceAuthorIds", m.sourceAuthorIds)
      ) ++
      ids(s"$path.institutionIds", StableIds.InstitutionKinds, m.institutionIds)

  given Validator[WorkRecord] = (w, path) => {
    val mentionV = summon[Validator[AuthorMention]]
    common(path, w.schemaVersion, w.provenance) ++
      idAny(s"$path.workId", StableIds.WorkKinds, w.workId) ++
      SourceRecordIds
        .check(w.source, w.sourceRecordId)
        .fold(ok)(m => err(s"$path.sourceRecordId", m)) ++
      nonBlank(s"$path.title", w.title) ++
      nonBlank(s"$path.normalizedTitle", w.normalizedTitle) ++
      optYear(s"$path.year", w.year) ++
      optId(s"$path.venueId", StableIds.VenueKinds, w.venueId) ++
      w.doi.fold(ok)(d =>
        ExternalIds.normalizeDoi(d) match {
          case Left(m) => err(s"$path.doi", m)
          case Right(n) => check(n == d, s"$path.doi", s"not in normalized form (expected '$n')")
        }
      ) ++
      w.arxivId.fold(ok)(a =>
        ExternalIds.normalizeArxiv(a) match {
          case Left(m) => err(s"$path.arxivId", m)
          case Right(n) =>
            check(n == a, s"$path.arxivId", s"not in normalized form (expected '$n')")
        }
      ) ++
      check(
        !w.workId.startsWith("w1:doi:") || w.doi.contains(w.workId.stripPrefix("w1:doi:")),
        s"$path.doi",
        "a DOI work ID requires the same DOI in the doi field"
      ) ++
      optUri(s"$path.abstractTextRef", w.abstractTextRef) ++
      check(
        w.provenance.sourceType == w.source,
        s"$path.provenance.sourceType",
        "must equal source"
      ) ++
      check(
        w.provenance.sourceRecordIds.contains(w.sourceRecordId),
        s"$path.provenance.sourceRecordIds",
        "must contain the work's sourceRecordId"
      ) ++
      w.authors.zipWithIndex.flatMap { (a, i) =>
        val ap = s"$path.authors[$i]"
        mentionV.errors(a, ap) ++
          check(
            a.position == i + 1,
            s"$ap.position",
            s"author positions must be 1..n in order, got ${a.position} at index $i"
          ) ++
          check(a.workId == w.workId, s"$ap.workId", "must equal the work's workId") ++
          recomputed(
            s"$ap.mentionId",
            a.mentionId,
            StableIds.authorMention(w.source, w.sourceRecordId, a.position)
          )
      }
  }

  given Validator[CanonicalResearcher] = (r, path) => {
    val anchor = r.identityAnchor
    val anchorErrors: Errors =
      if (r.researcherId.startsWith(IdKind.OrcidResearcher.prefix)) {
        val o = r.researcherId.stripPrefix(s"${IdKind.OrcidResearcher.prefix}orcid:")
        check(
          anchor.namespace == "orcid" && anchor.id == o,
          s"$path.identityAnchor",
          "an ORCID researcher ID must be anchored on the same ORCID"
        ) ++ check(r.orcid.contains(o), s"$path.orcid", "must equal the ORCID of the researcher ID")
      } else
        IdentityAnchor.parse(anchor.namespace, anchor.id) match {
          case Left(m) => err(s"$path.identityAnchor", m)
          case Right(a) =>
            recomputed(s"$path.researcherId", r.researcherId, StableIds.scholarChainResearcher(a))
        }
    common(path, r.schemaVersion, r.provenance) ++
      idAny(s"$path.researcherId", StableIds.ResearcherKinds, r.researcherId) ++
      anchorErrors ++
      nonBlank(s"$path.displayName", r.displayName) ++
      r.nameVariants.zipWithIndex.flatMap((n, i) => nonBlank(s"$path.nameVariants[$i]", n)) ++
      orcid(s"$path.orcid", r.orcid) ++
      externalIds(s"$path.externalIds", r.externalIds) ++
      attachedPidCitationErrors(
        path,
        r.provenance,
        (s"$path.identityAnchor" -> anchor) +: indexed(s"$path.externalIds", r.externalIds)
      ) ++
      check(r.mentionIds.nonEmpty, s"$path.mentionIds", "must not be empty") ++
      ids(s"$path.mentionIds", Set(IdKind.AuthorMention), r.mentionIds) ++
      sortedDistinct(s"$path.mentionIds", r.mentionIds) ++
      ids(s"$path.institutionIds", StableIds.InstitutionKinds, r.institutionIds) ++
      nonBlank(s"$path.policyVersion", r.policyVersion)
  }

  given Validator[AuthorshipRecord] = (a, path) =>
    common(path, a.schemaVersion, a.provenance) ++
      idAny(s"$path.workId", StableIds.WorkKinds, a.workId) ++
      id(s"$path.mentionId", IdKind.AuthorMention, a.mentionId) ++
      idAny(s"$path.researcherId", StableIds.ResearcherKinds, a.researcherId) ++
      recomputed(
        s"$path.authorshipId",
        a.authorshipId,
        StableIds.authorship(a.workId, a.mentionId, a.researcherId)
      ) ++
      check(
        a.position >= 1,
        s"$path.position",
        s"position must be at least 1, got ${a.position}"
      ) ++
      optId(s"$path.matchDecisionId", Set(IdKind.MatchDecision), a.matchDecisionId) ++
      confidence(s"$path.confidence", a.confidence)

  given Validator[PublicationTeam] = (t, path) =>
    common(path, t.schemaVersion, t.provenance) ++
      idAny(s"$path.workId", StableIds.WorkKinds, t.workId) ++
      optYear(s"$path.year", t.year) ++
      ids(s"$path.researcherIds", StableIds.ResearcherKinds, t.researcherIds) ++
      sortedDistinct(s"$path.researcherIds", t.researcherIds) ++
      check(t.authorCount >= 1, s"$path.authorCount", "must be at least 1") ++
      check(
        t.researcherIds.size <= t.authorCount,
        s"$path.researcherIds",
        s"${t.researcherIds.size} resolved researchers exceed authorCount ${t.authorCount}"
      )

  given Validator[CoauthorPairCandidate] = (c, path) =>
    common(path, c.schemaVersion, c.provenance) ++
      idAny(s"$path.researcherA", StableIds.ResearcherKinds, c.researcherA) ++
      idAny(s"$path.researcherB", StableIds.ResearcherKinds, c.researcherB) ++
      Pairs.check(c.researcherA, c.researcherB).fold(ok)(m => err(s"$path.researcherB", m)) ++
      check(
        c.workIds.nonEmpty || c.undatedWorkIds.nonEmpty,
        s"$path.workIds",
        "workIds and undatedWorkIds must not both be empty"
      ) ++
      ids(s"$path.workIds", StableIds.WorkKinds, c.workIds) ++
      sortedDistinct(s"$path.workIds", c.workIds) ++
      ids(s"$path.undatedWorkIds", StableIds.WorkKinds, c.undatedWorkIds) ++
      sortedDistinct(s"$path.undatedWorkIds", c.undatedWorkIds) ++
      check(
        !c.undatedWorkIds.exists(c.workIds.contains),
        s"$path.undatedWorkIds",
        "must not contain a dated work (a work listed in workIds)"
      ) ++
      ((c.firstYear, c.lastYear) match {
        case (Some(f), Some(l)) =>
          year(s"$path.firstYear", f) ++ year(s"$path.lastYear", l) ++
            check(f <= l, s"$path.firstYear", s"firstYear $f exceeds lastYear $l") ++
            check(
              c.workIds.nonEmpty,
              s"$path.firstYear",
              "years must be null when there is no dated work"
            )
        case (None, None) =>
          check(
            c.workIds.isEmpty,
            s"$path.firstYear",
            "firstYear and lastYear are required when workIds is not empty"
          )
        case _ => err(s"$path.firstYear", "firstYear and lastYear must both be set or both be null")
      })

  given Validator[CoauthorEdge] = (e, path) =>
    common(path, e.schemaVersion, e.provenance) ++
      idAny(s"$path.researcherA", StableIds.ResearcherKinds, e.researcherA) ++
      idAny(s"$path.researcherB", StableIds.ResearcherKinds, e.researcherB) ++
      Pairs.check(e.researcherA, e.researcherB).fold(ok)(m => err(s"$path.researcherB", m)) ++
      window(s"$path.window", e.windowStartYear, e.windowEndYear) ++
      nonBlank(s"$path.policyVersion", e.policyVersion) ++
      recomputed(
        s"$path.edgeId",
        e.edgeId,
        StableIds.coauthorEdge(
          e.researcherA,
          e.researcherB,
          e.windowStartYear,
          e.windowEndYear,
          e.policyVersion
        )
      ) ++
      check(e.jointPublicationCount >= 1, s"$path.jointPublicationCount", "must be at least 1") ++
      check(
        e.firstCollaborationYear <= e.lastCollaborationYear,
        s"$path.firstCollaborationYear",
        s"firstCollaborationYear ${e.firstCollaborationYear} exceeds lastCollaborationYear ${e.lastCollaborationYear}"
      ) ++
      check(
        e.firstCollaborationYear >= e.windowStartYear && e.lastCollaborationYear <= e.windowEndYear,
        s"$path.firstCollaborationYear",
        "collaboration years must lie inside the graph window"
      ) ++
      check(
        e.representativeWorkIds.nonEmpty,
        s"$path.representativeWorkIds",
        "must not be empty"
      ) ++
      ids(s"$path.representativeWorkIds", StableIds.WorkKinds, e.representativeWorkIds) ++
      sortedDistinct(s"$path.representativeWorkIds", e.representativeWorkIds) ++
      optUri(s"$path.supportingWorksRef", e.supportingWorksRef) ++
      nonNegative(s"$path.excludedUndatedWorkCount", e.excludedUndatedWorkCount) ++
      (if (e.workIdsComplete)
         check(
           e.jointPublicationCount == e.representativeWorkIds.size.toLong,
           s"$path.jointPublicationCount",
           s"must equal the number of listed works (${e.representativeWorkIds.size}) when workIdsComplete"
         )
       else
         check(
           e.jointPublicationCount > e.representativeWorkIds.size.toLong,
           s"$path.jointPublicationCount",
           "must exceed the number of listed works when the list is truncated"
         ) ++ check(
           e.supportingWorksRef.isDefined,
           s"$path.supportingWorksRef",
           "is required when workIdsComplete is false"
         ))

  given Validator[ResearcherMetrics] = (m, path) =>
    common(path, m.schemaVersion, m.provenance) ++
      idAny(s"$path.researcherId", StableIds.ResearcherKinds, m.researcherId) ++
      nonNegative(s"$path.publicationCount", m.publicationCount) ++
      nonNegative(s"$path.distinctCoauthorCount", m.distinctCoauthorCount) ++
      nonNegative(s"$path.totalCoauthorOccurrences", m.totalCoauthorOccurrences) ++
      nonNegative(s"$path.maximumCoauthorsOnOnePaper", m.maximumCoauthorsOnOnePaper) ++
      nonNegativeFinite(s"$path.averageCoauthorsPerPaper", m.averageCoauthorsPerPaper) ++
      nonNegativeFinite(s"$path.weightedDegree", m.weightedDegree) ++
      check(
        m.distinctCoauthorCount <= m.totalCoauthorOccurrences,
        s"$path.distinctCoauthorCount",
        "must not exceed totalCoauthorOccurrences"
      ) ++
      check(
        m.maximumCoauthorsOnOnePaper <= m.totalCoauthorOccurrences,
        s"$path.maximumCoauthorsOnOnePaper",
        "must not exceed totalCoauthorOccurrences"
      ) ++
      (if (m.publicationCount == 0)
         check(
           m.totalCoauthorOccurrences == 0 && m.averageCoauthorsPerPaper == 0.0,
           s"$path.publicationCount",
           "a researcher with no publications has no coauthor occurrences"
         )
       else {
         val expected = m.totalCoauthorOccurrences.toDouble / m.publicationCount.toDouble
         check(
           math.abs(m.averageCoauthorsPerPaper - expected) <= 1e-9 * math.max(1.0, expected),
           s"$path.averageCoauthorsPerPaper",
           s"must equal totalCoauthorOccurrences / publicationCount ($expected)"
         )
       }) ++
      nonBlank(s"$path.componentId", m.componentId) ++
      optNonBlank(s"$path.communityId", m.communityId) ++
      m.bridgeScore.fold(ok)(finite(s"$path.bridgeScore", _)) ++
      m.coreness.fold(ok)(c => nonNegative(s"$path.coreness", c.toLong)) ++
      window(s"$path.window", m.windowStartYear, m.windowEndYear) ++
      nonBlank(s"$path.policyVersion", m.policyVersion) ++
      nonNegative(s"$path.excludedUndatedWorkCount", m.excludedUndatedWorkCount)

  given Validator[Venue] = (v, path) =>
    common(path, v.schemaVersion, v.provenance) ++
      idAny(s"$path.venueId", StableIds.VenueKinds, v.venueId) ++
      nonBlank(s"$path.name", v.name) ++
      externalIds(s"$path.externalIds", v.externalIds) ++
      attachedPidCitationErrors(path, v.provenance, indexed(s"$path.externalIds", v.externalIds))

  private val CountryCode = "^[A-Z]{2}$".r

  given Validator[Institution] = (i, path) =>
    common(path, i.schemaVersion, i.provenance) ++
      idAny(s"$path.institutionId", StableIds.InstitutionKinds, i.institutionId) ++
      nonBlank(s"$path.name", i.name) ++
      i.countryCode.fold(ok)(c =>
        check(
          CountryCode.matches(c),
          s"$path.countryCode",
          s"must be ISO 3166-1 alpha-2 upper case, got '$c'"
        )
      ) ++
      externalIds(s"$path.externalIds", i.externalIds) ++
      attachedPidCitationErrors(path, i.provenance, indexed(s"$path.externalIds", i.externalIds))

  given Validator[Topic] = (t, path) =>
    common(path, t.schemaVersion, t.provenance) ++
      idAny(s"$path.topicId", StableIds.TopicKinds, t.topicId) ++
      nonBlank(s"$path.name", t.name) ++
      optId(s"$path.parentTopicId", StableIds.TopicKinds, t.parentTopicId) ++
      check(
        !t.parentTopicId.contains(t.topicId),
        s"$path.parentTopicId",
        "a topic cannot be its own parent"
      ) ++
      externalIds(s"$path.externalIds", t.externalIds) ++
      attachedPidCitationErrors(path, t.provenance, indexed(s"$path.externalIds", t.externalIds))

  /**
   * True when a match-decision feature key, rule or reason code names DBLP-PID equality: its
   * letters and digits, lower-cased with `Locale.ROOT`, contain `dblppid` (for example
   * `dblpPidEqual`, `exact-dblp-pid`, `DBLP_PID_MATCH`). CONTRACTS.md section 7 (review 03 R3-L1).
   */
  def assertsDblpPidEquality(token: String): Boolean =
    token.filter(_.isLetterOrDigit).toLowerCase(java.util.Locale.ROOT).contains("dblppid")

  /**
   * Words that name an entity-resolution outcome rather than a preliminary feature (P4-2; review A
   * n5; CONTRACTS.md section 7.1). Each word and its plural.
   */
  val DecisionWords: Vector[String] = Vector(
    "score",
    "scores",
    "decision",
    "decisions",
    "threshold",
    "thresholds",
    "confidence",
    "confidences",
    "probability",
    "probabilities",
    "match",
    "matches"
  )

  /**
   * The words of a feature name: split at every character that is not a letter or digit, and inside
   * a run of letters and digits before an upper-case letter that follows a lower-case letter or a
   * digit (`titleTokenJaccard` gives `title`, `token`, `jaccard`), and before the last upper-case
   * letter of an upper-case run that is followed by a lower-case letter (`MLScore` gives `ml`,
   * `score`). Words are lower-cased with `Locale.ROOT`.
   */
  def featureNameWords(name: String): Vector[String] = {
    val words = Vector.newBuilder[String]
    val cur = new java.lang.StringBuilder
    def flush(): Unit = if (cur.length > 0) {
      words += cur.toString.toLowerCase(java.util.Locale.ROOT); cur.setLength(0)
    }
    val cps = name.codePoints().toArray
    cps.indices.foreach { i =>
      val cp = cps(i)
      if (!Character.isLetterOrDigit(cp)) flush()
      else {
        if (i > 0 && Character.isUpperCase(cp)) {
          val prev = cps(i - 1)
          val next = if (i + 1 < cps.length) Some(cps(i + 1)) else None
          if (Character.isLowerCase(prev) || Character.isDigit(prev)) flush()
          else if (Character.isUpperCase(prev) && next.exists(Character.isLowerCase)) flush()
        }
        cur.appendCodePoint(cp)
      }
    }
    flush()
    words.result()
  }

  /**
   * Why a `MatchCandidate` feature name would carry an entity-resolution decision, or None (P4-2;
   * review A n5). A name is rejected when
   *   1. any of its words ([[featureNameWords]]) is a [[DecisionWords]] entry (so a name equal to,
   *      starting with, containing or ending in such a word: `score`, `matchScore`, `name_match`,
   *      `scoreDelta`, `isMatch`, `MATCH_PROBABILITY`), or
   *   2. its letters and digits, lower-cased with `Locale.ROOT`, end in a [[DecisionWords]] entry
   *      (catches names without word boundaries, such as `matchscore` or `NAMEMATCH`).
   * Rule 2 deliberately over-rejects some names whose last word merely ends in such a word
   * (`yearMismatch`, `underscore`); a feature must then use another name (`yearDiffers`).
   */
  def decisionLikeFeatureName(name: String): Option[String] = {
    val words = featureNameWords(name)
    val squashed =
      name.filter(_.isLetterOrDigit).toLowerCase(java.util.Locale.ROOT)
    words.find(DecisionWords.contains) match {
      case Some(w) =>
        Some(
          s"feature name '$name' contains the word '$w', which names an entity-resolution " +
            "score, decision, threshold, confidence, probability or match; those belong to " +
            "entity resolution, not to a match candidate (P4-2)"
        )
      case None =>
        DecisionWords
          .find(squashed.endsWith)
          .map(w =>
            s"feature name '$name' ends in '$w', which names an entity-resolution score, " +
              "decision, threshold, confidence, probability or match; those belong to entity " +
              "resolution, not to a match candidate (P4-2)"
          )
    }
  }

  /**
   * Review 03 R3-L1, rescoped in repair round 4 (CONTRACTS.md sections 3.6 and 7). The only
   * supported DBLP mention source is the bulk XML (`dblp.xml` under `dblp.dtd`), whose `author`
   * element declares no PID attribute, so a mention has no source-supplied DBLP PID that a decision
   * could compare. A decision whose source or target is an author mention (`am1:`) therefore cannot
   * use DBLP-PID equality as evidence. Name equality is separate evidence (candidate name evidence,
   * not PID evidence); this rule does not prescribe how a mention is linked. The rule cannot see
   * the source format (deferred item X1). Each offending feature, rule or reason code is reported
   * at its path.
   */
  private def pidEqualityErrors(path: String, d: MatchDecision): Errors = {
    val mentionSide = Vector(d.sourceId, d.targetId)
      .find(s => StableIds.kindOf(s).contains(IdKind.AuthorMention))
    mentionSide.fold(ok) { m =>
      def msg(t: String) =
        s"'$t' asserts DBLP-PID equality, but '$m' is an author mention, and the supported " +
          "DBLP mention source, the bulk XML (dblp.xml under dblp.dtd), supplies no author PID, " +
          "so PID equality cannot be evidence for it (CONTRACTS.md section 3.6); name equality " +
          "is separate evidence, not PID evidence; cite the DBLP person record as " +
          "src1:dblp:homepages/<pid>"
      d.features.keys.toVector.sorted
        .filter(assertsDblpPidEquality)
        .flatMap(k => err(s"$path.features.$k", msg(k))) ++
        d.rulesFired.zipWithIndex.collect {
          case (r, i) if assertsDblpPidEquality(r) =>
            ValidationError(s"$path.rulesFired[$i]", msg(r))
        } ++
        d.reasonCodes.zipWithIndex.collect {
          case (r, i) if assertsDblpPidEquality(r) =>
            ValidationError(s"$path.reasonCodes[$i]", msg(r))
        }
    }
  }

  given Validator[MatchDecision] = (d, path) =>
    common(path, d.schemaVersion, d.provenance) ++
      pidEqualityErrors(path, d) ++
      check(
        StableIds.kindOf(d.sourceId).isDefined,
        s"$path.sourceId",
        s"'${d.sourceId}' is not a ScholarChain stable ID"
      ) ++
      check(
        StableIds.kindOf(d.targetId).isDefined,
        s"$path.targetId",
        s"'${d.targetId}' is not a ScholarChain stable ID"
      ) ++
      check(d.sourceId != d.targetId, s"$path.targetId", "must differ from sourceId") ++
      mapKeys(s"$path.features", d.features.keys) ++
      d.features.toVector.flatMap((k, v) => finite(s"$path.features.$k", v)) ++
      d.rulesFired.zipWithIndex.flatMap((r, i) => token(s"$path.rulesFired[$i]", r)) ++
      optNonBlank(s"$path.modelVersion", d.modelVersion) ++
      confidence(s"$path.confidence", d.confidence) ++
      check(d.reasonCodes.nonEmpty, s"$path.reasonCodes", "must not be empty") ++
      d.reasonCodes.zipWithIndex.flatMap((r, i) => token(s"$path.reasonCodes[$i]", r)) ++
      nonBlank(s"$path.policyVersion", d.policyVersion) ++
      utcInstant(s"$path.decidedAt", d.decidedAt) ++
      id(s"$path.runId", IdKind.Run, d.runId) ++
      check(d.runId == d.provenance.runId, s"$path.runId", "must equal provenance.runId") ++
      recomputed(
        s"$path.decisionId",
        d.decisionId,
        StableIds.matchDecision(d.sourceId, d.targetId, d.policyVersion, d.runId)
      )

  /** Stable-ID kinds that a node of each type may have. */
  def nodeKinds(t: GraphNodeType): Set[IdKind] = t match {
    case GraphNodeType.Researcher => StableIds.ResearcherKinds
    case GraphNodeType.AuthorMention => Set(IdKind.AuthorMention)
    case GraphNodeType.Work => StableIds.WorkKinds
    case GraphNodeType.Venue => StableIds.VenueKinds
    case GraphNodeType.Institution => StableIds.InstitutionKinds
    case GraphNodeType.Topic => StableIds.TopicKinds
    case GraphNodeType.TextChunk => Set(IdKind.TextUnit)
    case GraphNodeType.DatasetSnapshot => Set(IdKind.DatasetSnapshot)
  }

  /** Every kind that a graph node may have. */
  val AnyNodeKinds: Set[IdKind] = GraphNodeType.values.toSet.flatMap(nodeKinds)

  /** Allowed (from, to) endpoint kinds for each edge type (CONTRACTS.md section 5.4). */
  def endpointKinds(t: GraphEdgeType): (Set[IdKind], Set[IdKind]) = t match {
    case GraphEdgeType.Authored => (StableIds.ResearcherKinds, StableIds.WorkKinds)
    case GraphEdgeType.ResolvesTo => (Set(IdKind.AuthorMention), StableIds.ResearcherKinds)
    case GraphEdgeType.CoauthoredWith => (StableIds.ResearcherKinds, StableIds.ResearcherKinds)
    case GraphEdgeType.PublishedIn => (StableIds.WorkKinds, StableIds.VenueKinds)
    case GraphEdgeType.AffiliatedWith =>
      (StableIds.ResearcherKinds + IdKind.AuthorMention, StableIds.InstitutionKinds)
    case GraphEdgeType.HasTopic =>
      (StableIds.WorkKinds ++ StableIds.ResearcherKinds, StableIds.TopicKinds)
    case GraphEdgeType.DerivedFrom => (AnyNodeKinds, Set(IdKind.DatasetSnapshot))
    case GraphEdgeType.SupportedBy => (AnyNodeKinds, AnyNodeKinds)
  }

  /** Property keys a `COAUTHORED_WITH` edge must carry. */
  val CoauthoredWithRequiredProperties: Vector[String] =
    Vector("jointPublicationCount", "firstCollaborationYear", "lastCollaborationYear")

  given Validator[GraphNode] = (n, path) =>
    common(path, n.schemaVersion, n.provenance) ++
      idAny(s"$path.nodeId", nodeKinds(n.nodeType), n.nodeId) ++
      nonBlank(s"$path.label", n.label) ++
      mapKeys(s"$path.properties", n.properties.keys)

  private def coauthoredWithProperties(path: String, props: Map[String, String]): Errors = {
    val missing = CoauthoredWithRequiredProperties.filterNot(props.contains)
    val count = props.get("jointPublicationCount").flatMap(_.toLongOption)
    val first = props.get("firstCollaborationYear").flatMap(_.toIntOption)
    val last = props.get("lastCollaborationYear").flatMap(_.toIntOption)
    check(
      missing.isEmpty,
      path,
      s"COAUTHORED_WITH requires properties ${missing.mkString(", ")}"
    ) ++
      check(
        props.contains("supportingWorkIds") || props.contains("supportingWorksRef"),
        path,
        "COAUTHORED_WITH requires supportingWorkIds or supportingWorksRef"
      ) ++
      (if (props.contains("jointPublicationCount"))
         check(
           count.exists(_ >= 1),
           s"$path.jointPublicationCount",
           "must be an integer of at least 1"
         )
       else ok) ++
      ((first, last) match {
        case (Some(f), Some(l)) =>
          check(
            f <= l,
            s"$path.firstCollaborationYear",
            s"firstCollaborationYear $f exceeds lastCollaborationYear $l"
          )
        case _ if missing.isEmpty => err(path, "collaboration years must be integers")
        case _ => ok
      }) ++
      props.get("supportingWorksRef").fold(ok)(absoluteUri(s"$path.supportingWorksRef", _)) ++
      props
        .get("supportingWorkIds")
        .fold(ok)(s => supportingWorkIds(path, s, count, props.contains("supportingWorksRef")))
  }

  /**
   * The `supportingWorkIds` property of a `COAUTHORED_WITH` edge: work IDs separated by a single
   * space, sorted and distinct, checked against `jointPublicationCount` under the CoauthorEdge
   * rule: as many IDs as the count means the list is complete; fewer requires `supportingWorksRef`;
   * more is an error.
   */
  private def supportingWorkIds(
      path: String,
      value: String,
      count: Option[Long],
      hasRef: Boolean
  ): Errors = {
    val p = s"$path.supportingWorkIds"
    val listed = value.split(" ", -1).toVector
    if (value.isEmpty || listed.exists(_.isEmpty))
      err(p, "must be work IDs separated by a single space")
    else
      ids(p, StableIds.WorkKinds, listed) ++ sortedDistinct(p, listed) ++
        count.filter(_ >= 1).fold(ok) { n =>
          val k = listed.size.toLong
          if (k == n) ok
          else if (k > n) err(p, s"lists $k works but jointPublicationCount is $n")
          else
            check(
              hasRef,
              p,
              s"lists $k of $n works; supportingWorksRef is required when the list is truncated"
            )
        }
  }

  given Validator[GraphEdge] = (e, path) => {
    val (fromKinds, toKinds) = endpointKinds(e.edgeType)
    common(path, e.schemaVersion, e.provenance) ++
      idAny(s"$path.fromId", fromKinds, e.fromId) ++
      idAny(s"$path.toId", toKinds, e.toId) ++
      (if (e.edgeType.undirected)
         Pairs.check(e.fromId, e.toId).fold(ok)(m => err(s"$path.toId", m))
       else check(e.fromId != e.toId, s"$path.toId", "self-loops are not allowed")) ++
      nonBlank(s"$path.policyVersion", e.policyVersion) ++
      check(e.sourceEvidenceIds.nonEmpty, s"$path.sourceEvidenceIds", "must not be empty") ++
      e.sourceEvidenceIds.zipWithIndex.flatMap((s, i) =>
        StableIds
          .sourceEvidenceError(e.edgeType, s)
          .fold(ok)(m => err(s"$path.sourceEvidenceIds[$i]", m))
      ) ++
      sortedDistinct(s"$path.sourceEvidenceIds", e.sourceEvidenceIds) ++
      (if (e.edgeType == GraphEdgeType.CoauthoredWith)
         coauthoredWithProperties(s"$path.properties", e.properties)
       else ok) ++
      mapKeys(s"$path.properties", e.properties.keys) ++
      recomputed(
        s"$path.edgeId",
        e.edgeId,
        StableIds.graphEdge(e.edgeType, e.fromId, e.toId, e.policyVersion, e.sourceEvidenceIds)
      )
  }

  given Validator[EvidenceItem] = (e, path) =>
    common(path, e.schemaVersion, e.provenance) ++
      optId(s"$path.workId", StableIds.WorkKinds, e.workId) ++
      absoluteUri(s"$path.sourceUri", e.sourceUri) ++
      optId(s"$path.chunkId", Set(IdKind.TextUnit), e.chunkId) ++
      e.graphPath.fold(ok)(gp =>
        check(gp.nonEmpty, s"$path.graphPath", "must not be empty when present") ++
          ids(s"$path.graphPath", AnyNodeKinds, gp)
      ) ++
      finite(s"$path.score", e.score) ++
      (e.evidenceType match {
        case EvidenceType.TextChunk =>
          check(e.chunkId.isDefined, s"$path.chunkId", "TEXT_CHUNK evidence requires chunkId") ++
            check(e.text.isDefined, s"$path.text", "TEXT_CHUNK evidence requires text")
        case EvidenceType.GraphPath =>
          check(e.graphPath.isDefined, s"$path.graphPath", "GRAPH_PATH evidence requires graphPath")
        case EvidenceType.CoauthorEdge =>
          e.graphPath.fold(ok) {
            case Vector(x, y) => Pairs.check(x, y).fold(ok)(m => err(s"$path.graphPath", m))
            case other =>
              err(
                s"$path.graphPath",
                s"COAUTHOR_EDGE graphPath must be exactly two endpoints, got ${other.size}"
              )
          }
        case EvidenceType.WorkMetadata | EvidenceType.Authorship =>
          check(
            e.workId.isDefined,
            s"$path.workId",
            s"${e.evidenceType.wire} evidence requires workId"
          )
        case _ => ok
      }) ++
      recomputed(
        s"$path.evidenceId",
        e.evidenceId,
        StableIds.evidence(e.evidenceType, e.sourceUri, e.workId, e.chunkId, e.graphPath)
      )

  given Validator[EvidenceBundle] = (b, path) => {
    val itemV = summon[Validator[EvidenceItem]]
    common(path, b.schemaVersion, b.provenance) ++
      id(s"$path.queryId", IdKind.QueryPlan, b.queryId) ++
      b.items.zipWithIndex.flatMap((it, i) => itemV.errors(it, s"$path.items[$i]")) ++
      distinct(s"$path.items", b.items.map(_.evidenceId)) ++
      recomputed(
        s"$path.bundleId",
        b.bundleId,
        StableIds.evidenceBundle(b.queryId, b.items.map(_.evidenceId))
      )
  }

  given Validator[QueryPlan] = (q, path) =>
    common(path, q.schemaVersion, q.provenance) ++
      nonBlank(s"$path.question", q.question) ++
      check(q.steps.nonEmpty, s"$path.steps", "must not be empty") ++
      q.steps.zipWithIndex.flatMap((s, i) =>
        mapKeys(s"$path.steps[$i].parameters", s.parameters.keys)
      ) ++
      ids(s"$path.researcherIds", StableIds.ResearcherKinds, q.researcherIds) ++
      ((q.windowStartYear, q.windowEndYear) match {
        case (Some(s), Some(e)) => window(s"$path.window", s, e)
        case (None, None) => ok
        case _ =>
          err(s"$path.window", "windowStartYear and windowEndYear must both be set or both be null")
      }) ++
      nonBlank(s"$path.plannerVersion", q.plannerVersion) ++
      recomputed(s"$path.queryId", q.queryId, StableIds.queryPlan(q.provenance.runId, q.question))

  private def statusRules(
      path: String,
      status: VerificationStatus,
      evidenceCount: Int,
      uncertainty: Option[String]
  ): Errors =
    check(
      !status.requiresEvidence || evidenceCount > 0,
      s"$path.evidenceIds",
      s"${status.wire} requires at least one evidence ID"
    ) ++ check(
      status == VerificationStatus.Supported || uncertainty.isDefined,
      s"$path.uncertainty",
      s"${status.wire} requires an uncertainty statement"
    ) ++ optNonBlank(s"$path.uncertainty", uncertainty)

  given Validator[AnswerClaim] = (c, path) =>
    common(path, c.schemaVersion, c.provenance) ++
      id(s"$path.queryId", IdKind.QueryPlan, c.queryId) ++
      check(c.ordinal >= 0, s"$path.ordinal", "must not be negative") ++
      nonBlank(s"$path.text", c.text) ++
      ids(s"$path.evidenceIds", Set(IdKind.Evidence), c.evidenceIds) ++
      distinct(s"$path.evidenceIds", c.evidenceIds) ++
      statusRules(path, c.verificationStatus, c.evidenceIds.size, c.uncertainty) ++
      recomputed(s"$path.claimId", c.claimId, StableIds.claim(c.queryId, c.ordinal, c.text))

  given Validator[AnswerResponse] = (a, path) => {
    val claimV = summon[Validator[AnswerClaim]]
    common(path, a.schemaVersion, a.provenance) ++
      id(s"$path.queryId", IdKind.QueryPlan, a.queryId) ++
      nonBlank(s"$path.answerText", a.answerText) ++
      id(s"$path.evidenceBundleId", IdKind.EvidenceBundle, a.evidenceBundleId) ++
      a.claims.zipWithIndex.flatMap { (c, i) =>
        val cp = s"$path.claims[$i]"
        claimV.errors(c, cp) ++
          check(c.queryId == a.queryId, s"$cp.queryId", "must equal the answer's queryId") ++
          check(
            c.ordinal == i,
            s"$cp.ordinal",
            s"claim ordinals must be 0..n-1 in order, got ${c.ordinal} at index $i"
          )
      } ++
      check(
        a.verificationStatus != VerificationStatus.Supported || (a.claims.nonEmpty && a.claims
          .forall(
            _.verificationStatus == VerificationStatus.Supported
          )),
        s"$path.verificationStatus",
        "SUPPORTED requires at least one claim and every claim SUPPORTED"
      ) ++
      check(
        a.verificationStatus == VerificationStatus.Supported || a.uncertainty.isDefined,
        s"$path.uncertainty",
        s"${a.verificationStatus.wire} requires an uncertainty statement"
      ) ++
      optNonBlank(s"$path.uncertainty", a.uncertainty) ++
      nonBlank(s"$path.modelVersion", a.modelVersion) ++
      recomputed(
        s"$path.answerId",
        a.answerId,
        StableIds.answer(a.queryId, a.evidenceBundleId, a.answerText)
      )
  }

  private val StagePattern = "^[a-z][a-z0-9-]*$".r

  given Validator[RunManifest] = (r, path) =>
    common(path, r.schemaVersion, r.provenance) ++
      id(s"$path.runId", IdKind.Run, r.runId) ++
      check(
        StagePattern.matches(r.stage),
        s"$path.stage",
        s"must match [a-z][a-z0-9-]*, got '${r.stage}'"
      ) ++
      nonBlank(s"$path.codeVersion", r.codeVersion) ++
      utcInstant(s"$path.startedAt", r.startedAt) ++
      check(r.inputs.nonEmpty, s"$path.inputs", "must not be empty") ++
      r.inputs.zipWithIndex.flatMap { (in, i) =>
        snapshotRef(s"$path.inputs[$i].snapshot", in.sourceType, in.snapshot) ++
          absoluteUri(s"$path.inputs[$i].uri", in.uri)
      } ++
      (r.inputs
        .map(in => StableIds.datasetSnapshot(in.sourceType, in.snapshot))
        .partitionMap(identity) match {
        case (Vector(), snapshots) =>
          val expected = IdEncoding.sortedDistinct(snapshots)
          check(
            r.provenance.sourceRecordIds == expected,
            s"$path.provenance.sourceRecordIds",
            s"must be the sorted, distinct ds1: IDs of the inputs (expected ${expected.mkString(", ")})"
          )
        case _ => ok // malformed input snapshots are reported at inputs
      }) ++
      r.parentRunIds.zipWithIndex.flatMap((p, i) =>
        id(s"$path.parentRunIds[$i]", IdKind.Run, p) ++
          check(p != r.runId, s"$path.parentRunIds[$i]", "a run cannot be its own parent")
      ) ++
      mapKeys(s"$path.policyVersions", r.policyVersions.keys) ++
      mapKeys(s"$path.parameters", r.parameters.keys) ++
      check(r.provenance.runId == r.runId, s"$path.provenance.runId", "must equal runId") ++
      check(
        r.provenance.sourceType == SourceType.ScholarChain,
        s"$path.provenance.sourceType",
        "a run manifest is a SCHOLARCHAIN record"
      )

  // ---------------------------------------------------------------------------------------------
  // Pre-entity-resolution records (Phase 4 proposal; CONTRACTS.md sections 5.3 and 7.1).
  // ---------------------------------------------------------------------------------------------

  /**
   * Fields shared by the mention-level team, authorship and pair records: a dataset source (not
   * `SCHOLARCHAIN`), a normalized source record ID, the recomputed `sw1:` source work ID, a work
   * ID, an optional year, and derived (`SCHOLARCHAIN`) provenance that cites the source work ID and
   * lists an upstream snapshot of the source.
   */
  private def sourceWorkFields(
      path: String,
      sourceWorkId: String,
      source: SourceType,
      sourceRecordId: String,
      workId: String,
      year: Option[Int],
      p: Provenance
  ): Errors =
    (if (source == SourceType.ScholarChain)
       err(s"$path.source", "must be a dataset source, not SCHOLARCHAIN")
     else
       SourceRecordIds
         .check(source, sourceRecordId)
         .fold(ok)(m => err(s"$path.sourceRecordId", m)) ++
         recomputed(
           s"$path.sourceWorkId",
           sourceWorkId,
           StableIds.sourceWork(source, sourceRecordId)
         )) ++
      idAny(s"$path.workId", StableIds.WorkKinds, workId) ++
      optYear(s"$path.year", year) ++
      check(
        p.sourceType == SourceType.ScholarChain,
        s"$path.provenance.sourceType",
        "a pre-entity-resolution record is derived by its run: provenance must be SCHOLARCHAIN"
      ) ++
      check(
        p.sourceRecordIds.contains(sourceWorkId),
        s"$path.provenance.sourceRecordIds",
        s"must contain the source work ID '$sourceWorkId'"
      ) ++
      check(
        source == SourceType.ScholarChain || p.upstreamSnapshots.exists(_.sourceType == source),
        s"$path.provenance.upstreamSnapshots",
        s"must list a snapshot of the record's source ${source.wire}"
      )

  private def mentionOf(
      path: String,
      mentionId: String,
      source: SourceType,
      sourceRecordId: String,
      position: Int
  ): Errors =
    if (source == SourceType.ScholarChain || position < 1)
      id(path, IdKind.AuthorMention, mentionId)
    else recomputed(path, mentionId, StableIds.authorMention(source, sourceRecordId, position))

  /** Every error of a mention-level team (also used by [[MentionPairs.expand]]). */
  def mentionTeamErrors(path: String, t: MentionTeam): Errors =
    common(path, t.schemaVersion, t.provenance) ++
      sourceWorkFields(
        path,
        t.sourceWorkId,
        t.source,
        t.sourceRecordId,
        t.workId,
        t.year,
        t.provenance
      ) ++
      check(
        t.authorCount >= 0,
        s"$path.authorCount",
        s"must not be negative, got ${t.authorCount}"
      ) ++
      check(
        t.mentionIds.size == t.authorCount,
        s"$path.mentionIds",
        s"lists ${t.mentionIds.size} mentions but authorCount is ${t.authorCount}"
      ) ++
      distinct(s"$path.mentionIds", t.mentionIds) ++
      t.mentionIds.zipWithIndex.flatMap((m, i) =>
        mentionOf(s"$path.mentionIds[$i]", m, t.source, t.sourceRecordId, i + 1)
      )

  given Validator[MentionTeam] = (t, path) => mentionTeamErrors(path, t)

  given Validator[MentionAuthorship] = (a, path) =>
    common(path, a.schemaVersion, a.provenance) ++
      sourceWorkFields(
        path,
        a.sourceWorkId,
        a.source,
        a.sourceRecordId,
        a.workId,
        a.year,
        a.provenance
      ) ++
      check(
        a.authorCount >= 1,
        s"$path.authorCount",
        s"must be at least 1, got ${a.authorCount}"
      ) ++
      check(
        a.position >= 1 && a.position <= a.authorCount,
        s"$path.position",
        s"position ${a.position} is outside 1..${a.authorCount}"
      ) ++
      mentionOf(s"$path.mentionId", a.mentionId, a.source, a.sourceRecordId, a.position)

  given Validator[MentionPairCandidate] = (c, path) => {
    def position(name: String, v: Int): Errors =
      check(
        v >= 1 && v <= c.teamSize,
        s"$path.$name",
        s"$name $v is outside 1..${c.teamSize}"
      )
    common(path, c.schemaVersion, c.provenance) ++
      sourceWorkFields(
        path,
        c.sourceWorkId,
        c.source,
        c.sourceRecordId,
        c.workId,
        c.year,
        c.provenance
      ) ++
      check(
        c.teamSize >= 2,
        s"$path.teamSize",
        s"a pair needs a team of at least 2, got ${c.teamSize}"
      ) ++
      position("positionA", c.positionA) ++
      position("positionB", c.positionB) ++
      check(
        c.positionA != c.positionB,
        s"$path.positionB",
        "positionA and positionB must differ"
      ) ++
      Pairs.check(c.mentionA, c.mentionB).fold(ok)(m => err(s"$path.mentionB", m)) ++
      mentionOf(s"$path.mentionA", c.mentionA, c.source, c.sourceRecordId, c.positionA) ++
      mentionOf(s"$path.mentionB", c.mentionB, c.source, c.sourceRecordId, c.positionB) ++
      recomputed(s"$path.pairId", c.pairId, StableIds.mentionPair(c.mentionA, c.mentionB))
  }

  given Validator[MatchCandidate] = (c, path) => {
    val mentionSide =
      Vector(c.leftId, c.rightId).find(s => StableIds.kindOf(s).contains(IdKind.AuthorMention))
    common(path, c.schemaVersion, c.provenance) ++
      StableIds
        .matchCandidateSidesError(c.candidateKind, c.leftId, c.rightId)
        .fold(ok)(m => err(s"$path.rightId", m)) ++
      check(c.blockKeys.nonEmpty, s"$path.blockKeys", "must not be empty") ++
      c.blockKeys.zipWithIndex.flatMap((k, i) =>
        BlockingKeys.syntaxError(k).fold(ok)(m => err(s"$path.blockKeys[$i]", m))
      ) ++
      sortedDistinct(s"$path.blockKeys", c.blockKeys) ++
      check(c.features.nonEmpty, s"$path.features", "must not be empty") ++
      mapKeys(s"$path.features", c.features.keys) ++
      c.features.toVector.sortBy(_._1).flatMap((k, v) => finite(s"$path.features.$k", v)) ++
      c.features.keys.toVector.sorted.flatMap(k =>
        decisionLikeFeatureName(k).fold(ok)(m => err(s"$path.features.$k", m))
      ) ++
      mentionSide.fold(ok)(m =>
        c.features.keys.toVector.sorted
          .filter(assertsDblpPidEquality)
          .flatMap(k =>
            err(
              s"$path.features.$k",
              s"'$k' asserts DBLP-PID equality, but '$m' is an author mention, and the supported " +
                "DBLP mention source, the bulk XML (dblp.xml under dblp.dtd), supplies no author " +
                "PID (CONTRACTS.md section 3.6)"
            )
          )
      ) ++
      token(s"$path.featureSetVersion", c.featureSetVersion) ++
      check(
        c.provenance.sourceType == SourceType.ScholarChain,
        s"$path.provenance.sourceType",
        "a match candidate is derived by its run: provenance must be SCHOLARCHAIN"
      ) ++
      check(
        c.provenance.sourceRecordIds.contains(c.leftId) &&
          c.provenance.sourceRecordIds.contains(c.rightId),
        s"$path.provenance.sourceRecordIds",
        "must contain both compared IDs (leftId and rightId)"
      ) ++
      recomputed(
        s"$path.candidateId",
        c.candidateId,
        StableIds.matchCandidate(c.candidateKind, c.leftId, c.rightId, c.featureSetVersion)
      )
  }

  /**
   * An unsupported identifier (P4-3; CONTRACTS.md sections 5.6 and 7.1): a dataset source and its
   * normalized record ID; a field path without whitespace or control characters and without a
   * leading `/`; a non-blank raw label and raw value; for `UNSUPPORTED_NAMESPACE`, no core
   * namespace, and a label that is not itself a core namespace key (case-insensitive, after
   * `strip`); for `INVALID_FOR_NAMESPACE`, a core namespace key under which the raw value does
   * **not** normalize (a value that normalizes is supported and must be an `ExternalId`); and the
   * source's own provenance citing the carrying record.
   */
  given Validator[UnsupportedIdentifier] = (u, path) => {
    val sourceErrors =
      if (u.source == SourceType.ScholarChain)
        err(s"$path.source", "must be a dataset source, not SCHOLARCHAIN")
      else
        SourceRecordIds
          .check(u.source, u.sourceRecordId)
          .fold(ok)(m => err(s"$path.sourceRecordId", m))
    val fieldPathErrors =
      if (u.fieldPath.isEmpty) err(s"$path.fieldPath", "must not be empty")
      else if (u.fieldPath.exists(c => Character.isWhitespace(c) || Character.isISOControl(c)))
        err(s"$path.fieldPath", "must not contain whitespace or control characters")
      else check(!u.fieldPath.startsWith("/"), s"$path.fieldPath", "must not start with '/'")
    val labelKey = u.rawNamespace.strip().toLowerCase(java.util.Locale.ROOT)
    val reasonErrors = u.reason match {
      case UnsupportedIdentifierReason.UnsupportedNamespace =>
        check(
          u.coreNamespace.isEmpty,
          s"$path.coreNamespace",
          "must be null for UNSUPPORTED_NAMESPACE"
        ) ++
          check(
            Namespace.fromKey(labelKey).isEmpty,
            s"$path.rawNamespace",
            s"label '${u.rawNamespace}' is the core namespace '$labelKey', which is supported: " +
              "emit an ExternalId, or report INVALID_FOR_NAMESPACE when the value fails its rule"
          )
      case UnsupportedIdentifierReason.InvalidForNamespace =>
        u.coreNamespace match {
          case None =>
            err(s"$path.coreNamespace", "must name a core namespace for INVALID_FOR_NAMESPACE")
          case Some(k) =>
            Namespace.fromKey(k) match {
              case None => err(s"$path.coreNamespace", s"unknown core namespace '$k'")
              case Some(ns) =>
                ExternalIds.normalize(ns, u.rawValue) match {
                  case Left(_) => ok
                  case Right(n) =>
                    err(
                      s"$path.rawValue",
                      s"value normalizes to '$n' under '$k', so it is supported: emit an " +
                        "ExternalId, not an unsupported identifier"
                    )
                }
            }
        }
    }
    common(path, u.schemaVersion, u.provenance) ++
      sourceErrors ++
      fieldPathErrors ++
      nonBlank(s"$path.rawNamespace", u.rawNamespace) ++
      nonBlank(s"$path.rawValue", u.rawValue) ++
      reasonErrors ++
      check(
        u.provenance.sourceType == u.source,
        s"$path.provenance.sourceType",
        s"an unsupported identifier is read from its source: provenance must be ${u.source.wire}"
      ) ++
      check(
        u.provenance.sourceRecordIds.contains(u.sourceRecordId),
        s"$path.provenance.sourceRecordIds",
        s"must contain the carrying record '${u.sourceRecordId}'"
      )
  }

  /**
   * R3-N1 (CONTRACTS.md section 5.5): checks that `linked`, the entity-resolution version of an
   * author mention, is a supersession of `ingest`, the version read from the source: same
   * `mentionId`; `ingest` under its source's provenance and `linked` under `SCHOLARCHAIN`
   * provenance that cites the ingest mention; every source field equal; every source-supplied
   * author ID kept. Only `sourceAuthorIds` may grow (an entity-resolution-attached PID) and only
   * provenance may differ.
   */
  def linkedMentionErrors(ingest: AuthorMention, linked: AuthorMention): Errors = {
    def same[A](field: String, f: AuthorMention => A): Errors =
      check(f(ingest) == f(linked), s"$$.linked.$field", s"must equal the ingest version's $field")
    check(
      ingest.provenance.sourceType != SourceType.ScholarChain,
      "$.ingest.provenance.sourceType",
      "the ingest version is under its source's provenance, not SCHOLARCHAIN"
    ) ++
      check(
        linked.provenance.sourceType == SourceType.ScholarChain,
        "$.linked.provenance.sourceType",
        "the linked version is a SCHOLARCHAIN record"
      ) ++
      same("mentionId", _.mentionId) ++
      same("schemaVersion", _.schemaVersion) ++
      same("workId", _.workId) ++
      same("position", _.position) ++
      same("rawName", _.rawName) ++
      same("normalizedName", _.normalizedName) ++
      same("orcid", _.orcid) ++
      same("institutionIds", _.institutionIds) ++
      check(
        ingest.sourceAuthorIds.forall(linked.sourceAuthorIds.contains),
        "$.linked.sourceAuthorIds",
        "must keep every author ID of the ingest version"
      ) ++
      check(
        linked.provenance.sourceRecordIds.contains(ingest.mentionId),
        "$.linked.provenance.sourceRecordIds",
        s"must cite the ingest mention '${ingest.mentionId}'"
      )
  }
}
