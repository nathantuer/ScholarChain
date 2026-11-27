package scholarchain.core.validation

import java.time.Instant
import scala.util.Try

import scholarchain.core.ids.{IdEncoding, IdKind, StableIds}
import scholarchain.core.json.ApiHashes
import scholarchain.core.model.*

/**
 * Validators of the Phase 10 API contracts (work order D10-1; CONTRACTS.md sections 5.18 and 7.4).
 * Import `ApiValidators.given` for the new types. Structural rules only: whether the runtime can
 * honour a request is decided by services and rag (D10-D6).
 */
object ApiValidators {
  import Validators.*

  private val CodePattern = "^[A-Z][A-Z0-9_]*$".r

  /** Longest `JobError.message` and trace text value, in UTF-16 code units. */
  val MaxMessageLength: Int = 500

  /** Longest trace token (mode, template, index, dependency, cache, component, filter key). */
  val MaxTokenLength: Int = 200

  private def sha256(path: String, s: String): Errors =
    check(IdEncoding.isSha256Hex(s), path, s"must be 64 lowercase hex characters, got '$s'")

  private def instant(s: String): Option[Instant] =
    if (s.endsWith("Z")) Try(Instant.parse(s)).toOption else None

  private def bounded(path: String, v: Option[Int], max: Int): Errors =
    v.fold(ok)(n => check(n >= 1 && n <= max, path, s"must be in 1..$max, got $n"))

  /** An identifier-like trace or error token: non-empty, no surrounding space, no control chars. */
  private def traceToken(path: String, s: String): Errors =
    token(path, s) ++
      check(!s.exists(Character.isISOControl), path, "must not contain control characters") ++
      check(s.length <= MaxTokenLength, path, s"must be at most $MaxTokenLength characters")

  /** SCHOLARCHAIN runtime provenance of the request run `runId` that cites `cited`. */
  private def runtimeProvenance(path: String, p: Provenance, runId: String, cited: String): Errors =
    check(
      p.sourceType == SourceType.ScholarChain,
      s"$path.provenance.sourceType",
      "a runtime API record is a SCHOLARCHAIN record"
    ) ++
      check(
        p.runId == runId,
        s"$path.provenance.runId",
        s"must equal the request run ID $runId"
      ) ++
      check(
        p.sourceRecordIds.contains(cited),
        s"$path.provenance.sourceRecordIds",
        s"must contain '$cited'"
      )

  // ---------------------------------------------------------------------------------------------
  // Query request.
  // ---------------------------------------------------------------------------------------------

  private def entries(path: String, xs: Vector[String]): Errors =
    check(
      xs.size <= ApiQueryRequest.MaxListEntries,
      path,
      s"must have at most ${ApiQueryRequest.MaxListEntries} entries, got ${xs.size}"
    ) ++
      xs.zipWithIndex.flatMap((x, i) =>
        RuntimeValidators.text(s"$path[$i]", x, ApiQueryRequest.MaxEntryLength)
      ) ++ distinct(path, xs)

  given Validator[ApiQueryRequest] = (r, path) => {
    val c = r.constraints
    val q = r.retrieval
    RuntimeValidators.text(s"$path.question", r.question, ApiQueryRequest.MaxQuestionLength) ++
      optYear(s"$path.constraints.yearFrom", c.yearFrom) ++
      optYear(s"$path.constraints.yearTo", c.yearTo) ++
      ((c.yearFrom, c.yearTo) match {
        case (Some(f), Some(t)) =>
          check(f <= t, s"$path.constraints.yearFrom", s"yearFrom $f exceeds yearTo $t")
        case _ => ok
      }) ++
      entries(s"$path.constraints.topics", c.topics) ++
      entries(s"$path.constraints.institutions", c.institutions) ++
      entries(s"$path.constraints.venues", c.venues) ++
      bounded(s"$path.retrieval.graphLimit", q.graphLimit, ApiQueryRequest.MaxGraphLimit) ++
      bounded(s"$path.retrieval.vectorLimit", q.vectorLimit, ApiQueryRequest.MaxVectorLimit) ++
      bounded(s"$path.retrieval.maxPathDepth", q.maxPathDepth, ApiQueryRequest.MaxPathDepth)
  }

  // ---------------------------------------------------------------------------------------------
  // Jobs.
  // ---------------------------------------------------------------------------------------------

  def jobError(path: String, e: JobError): Errors =
    check(
      CodePattern.matches(e.code),
      s"$path.code",
      s"must be an upper-case token [A-Z][A-Z0-9_]*, got '${e.code}'"
    ) ++ RuntimeValidators.text(s"$path.message", e.message, MaxMessageLength)

  given Validator[JobRecord] = (j, path) => {
    val requestV = summon[Validator[ApiQueryRequest]]
    val running = j.state == JobState.Running
    val updated = instant(j.updatedAt)
    common(path, j.schemaVersion, j.provenance) ++
      runtimeProvenance(path, j.provenance, j.jobId, j.queryId) ++
      id(s"$path.jobId", IdKind.Run, j.jobId) ++
      requestV.errors(j.request, s"$path.request") ++
      check(
        j.request.mode == ExecutionMode.Asynchronous,
        s"$path.request.mode",
        "a job exists only for an asynchronous request"
      ) ++
      recomputed(s"$path.queryId", j.queryId, StableIds.queryPlan(j.jobId, j.request.question)) ++
      check(
        j.requestSha256 == ApiHashes.requestSha256(j.request),
        s"$path.requestSha256",
        s"must be the SHA-256 of the request's canonical line JSON " +
          s"(expected '${ApiHashes.requestSha256(j.request)}')"
      ) ++
      j.stage.fold(ok)(s =>
        check(
          JobStages.All.contains(s),
          s"$path.stage",
          s"must be one of ${JobStages.All.mkString(", ")}, got '$s'"
        )
      ) ++
      check(
        j.state != JobState.Queued || j.stage.isEmpty,
        s"$path.stage",
        "a QUEUED job has no stage"
      ) ++
      utcInstant(s"$path.createdAt", j.createdAt) ++
      utcInstant(s"$path.updatedAt", j.updatedAt) ++
      ((instant(j.createdAt), updated) match {
        case (Some(c), Some(u)) =>
          check(!u.isBefore(c), s"$path.updatedAt", "must not be before createdAt")
        case _ => ok
      }) ++
      check(
        j.attempts >= 0 && j.attempts <= JobRecord.MaxAttempts,
        s"$path.attempts",
        s"must be in 0..${JobRecord.MaxAttempts}, got ${j.attempts}"
      ) ++
      (if (j.state == JobState.Queued)
         check(
           j.attempts < JobRecord.MaxAttempts,
           s"$path.attempts",
           s"a QUEUED job has attempts below ${JobRecord.MaxAttempts}, got ${j.attempts}"
         )
       else
         check(
           j.attempts >= 1,
           s"$path.attempts",
           s"a ${j.state.wire} job has been claimed at least once, got ${j.attempts}"
         )) ++
      (if (running)
         j.leaseOwner.fold(err(s"$path.leaseOwner", "a RUNNING job has a lease owner"))(o =>
           traceToken(s"$path.leaseOwner", o)
         ) ++
           j.leaseExpiresAt.fold(
             err(s"$path.leaseExpiresAt", "a RUNNING job has a lease expiry")
           ) { e =>
             utcInstant(s"$path.leaseExpiresAt", e) ++
               ((instant(e), updated) match {
                 case (Some(x), Some(u)) =>
                   check(x.isAfter(u), s"$path.leaseExpiresAt", "must be after updatedAt")
                 case _ => ok
               })
           }
       else
         check(
           j.leaseOwner.isEmpty,
           s"$path.leaseOwner",
           s"only a RUNNING job has a lease owner, got state ${j.state.wire}"
         ) ++
           check(
             j.leaseExpiresAt.isEmpty,
             s"$path.leaseExpiresAt",
             s"only a RUNNING job has a lease expiry, got state ${j.state.wire}"
           )) ++
      (if (j.state == JobState.Succeeded)
         j.answerId.fold(err(s"$path.answerId", "a SUCCEEDED job names its answer"))(a =>
           id(s"$path.answerId", IdKind.Answer, a)
         )
       else
         check(
           j.answerId.isEmpty,
           s"$path.answerId",
           s"only a SUCCEEDED job has an answer, got state ${j.state.wire}"
         )) ++
      (if (j.state == JobState.Failed)
         j.error.fold(err(s"$path.error", "a FAILED job states its error"))(e =>
           jobError(s"$path.error", e)
         )
       else
         check(
           j.error.isEmpty,
           s"$path.error",
           s"only a FAILED job has an error, got state ${j.state.wire}"
         )) ++
      check(j.version >= 1, s"$path.version", s"must be at least 1, got ${j.version}")
  }

  /**
   * Whether `next` may replace `prev` (CONTRACTS.md section 5.18, "Job state changes"); paths start
   * at `$` (`next`). Validate both records on their own as well. Storage applies the write with the
   * condition `version = prev.version`.
   */
  def jobUpdate(prev: JobRecord, next: JobRecord): Errors = {
    val path = "$"
    val prevLease = prev.leaseExpiresAt.flatMap(instant)
    val nextAt = instant(next.updatedAt)
    def same[A](field: String, a: A, b: A): Errors =
      check(a == b, s"$path.$field", s"must not change ($field is immutable)")
    def attemptsKept: Errors =
      check(
        next.attempts == prev.attempts,
        s"$path.attempts",
        s"only a claim changes attempts (${prev.attempts} to ${next.attempts})"
      )
    def leaseExpired: Option[Boolean] =
      for { e <- prevLease; n <- nextAt } yield !n.isBefore(e)
    same("jobId", prev.jobId, next.jobId) ++
      same("schemaVersion", prev.schemaVersion, next.schemaVersion) ++
      same("queryId", prev.queryId, next.queryId) ++
      same("request", prev.request, next.request) ++
      same("requestSha256", prev.requestSha256, next.requestSha256) ++
      same("createdAt", prev.createdAt, next.createdAt) ++
      check(
        next.version == prev.version + 1,
        s"$path.version",
        s"must be ${prev.version + 1} (one more than the replaced record), got ${next.version}"
      ) ++
      ((instant(prev.updatedAt), nextAt) match {
        case (Some(p), Some(n)) =>
          check(!n.isBefore(p), s"$path.updatedAt", "must not be before the replaced updatedAt")
        case _ => ok
      }) ++
      (if (prev.state.terminal)
         err(s"$path.state", s"${prev.state.wire} is final; no change is allowed")
       else if (!JobState.Allowed.contains(prev.state -> next.state))
         err(s"$path.state", s"${prev.state.wire} to ${next.state.wire} is not an allowed change")
       else
         (prev.state, next.state) match {
           case (JobState.Queued, JobState.Running) =>
             check(
               next.attempts == prev.attempts + 1,
               s"$path.attempts",
               s"a claim increments attempts to ${prev.attempts + 1}, got ${next.attempts}"
             )
           case (JobState.Running, JobState.Running) =>
             attemptsKept ++
               check(
                 next.leaseOwner == prev.leaseOwner,
                 s"$path.leaseOwner",
                 "only the lease owner updates a RUNNING job"
               ) ++
               check(
                 !leaseExpired.getOrElse(false),
                 s"$path.updatedAt",
                 "the lease has expired; the job can only be recovered"
               )
           case (JobState.Running, JobState.Queued) =>
             attemptsKept ++
               check(
                 leaseExpired.getOrElse(false),
                 s"$path.state",
                 "RUNNING to QUEUED is lease-expiry recovery only; the lease has not expired"
               ) ++
               check(
                 prev.attempts < JobRecord.MaxAttempts,
                 s"$path.state",
                 s"attempts ${prev.attempts} reached ${JobRecord.MaxAttempts}; recovery fails the " +
                   s"job with ${JobRecord.AttemptsExhaustedCode}"
               )
           case _ => attemptsKept
         })
  }

  // ---------------------------------------------------------------------------------------------
  // Idempotency.
  // ---------------------------------------------------------------------------------------------

  given Validator[ApiIdempotencyRecord] = (r, path) =>
    common(path, r.schemaVersion, r.provenance) ++
      runtimeProvenance(path, r.provenance, r.runId, r.queryId) ++
      sha256(s"$path.keySha256", r.keySha256) ++
      sha256(s"$path.requestSha256", r.requestSha256) ++
      id(s"$path.runId", IdKind.Run, r.runId) ++
      id(s"$path.queryId", IdKind.QueryPlan, r.queryId) ++
      utcInstant(s"$path.createdAt", r.createdAt) ++
      optId(s"$path.answerId", Set(IdKind.Answer), r.answerId) ++
      r.errorCode.fold(ok)(c =>
        check(
          CodePattern.matches(c),
          s"$path.errorCode",
          s"must be an upper-case token [A-Z][A-Z0-9_]*, got '$c'"
        )
      ) ++
      (r.mode match {
        case ExecutionMode.Asynchronous =>
          check(
            r.jobId.contains(r.runId),
            s"$path.jobId",
            s"an asynchronous outcome names its job, the request run ID ${r.runId}"
          ) ++
            check(
              r.httpStatus.contains(202),
              s"$path.httpStatus",
              s"an asynchronous outcome is 202, got ${r.httpStatus.getOrElse("null")}"
            ) ++
            check(r.answerId.isEmpty, s"$path.answerId", "an asynchronous outcome has no answer") ++
            check(
              r.errorCode.isEmpty,
              s"$path.errorCode",
              "an asynchronous outcome has no error code"
            )
        case ExecutionMode.Synchronous =>
          check(r.jobId.isEmpty, s"$path.jobId", "a synchronous outcome has no job") ++
            (r.httpStatus match {
              case None =>
                check(
                  r.answerId.isEmpty && r.errorCode.isEmpty,
                  s"$path.httpStatus",
                  "an in-progress synchronous record has no answer and no error code"
                )
              case Some(200) =>
                check(r.answerId.isDefined, s"$path.answerId", "a 200 outcome names its answer") ++
                  check(r.errorCode.isEmpty, s"$path.errorCode", "a 200 outcome has no error code")
              case Some(s) if s >= 400 && s <= 599 =>
                check(
                  r.errorCode.isDefined,
                  s"$path.errorCode",
                  s"a $s outcome states its error code"
                ) ++
                  check(r.answerId.isEmpty, s"$path.answerId", s"a $s outcome has no answer")
              case Some(s) =>
                err(
                  s"$path.httpStatus",
                  s"a synchronous outcome is 200 or 400..599 (or null in progress), got $s"
                )
            })
      })

  // ---------------------------------------------------------------------------------------------
  // Execution trace.
  // ---------------------------------------------------------------------------------------------

  private def traced[A](path: String, t: Traced[A])(values: Vector[A] => Errors): Errors =
    t.availability match {
      case TraceAvailability.Recorded =>
        check(
          t.values.nonEmpty,
          s"$path.values",
          "a RECORDED item carries the observed values (use NOT_APPLICABLE when the activity " +
            "did not happen)"
        ) ++ values(t.values)
      case other =>
        check(
          t.values.isEmpty,
          s"$path.values",
          s"a ${other.wire} item carries no values"
        )
    }

  private def tokens(path: String, xs: Vector[String]): Errors =
    xs.zipWithIndex.flatMap((x, i) => traceToken(s"$path[$i]", x)) ++ distinct(path, xs)

  private def sortedNames(path: String, names: Vector[String]): Errors =
    names.zipWithIndex.flatMap((n, i) => traceToken(s"$path[$i]", n)) ++
      sortedDistinct(path, names)

  given Validator[QueryExecutionTrace] = (t, path) =>
    common(path, t.schemaVersion, t.provenance) ++
      runtimeProvenance(path, t.provenance, t.runId, t.queryId) ++
      id(s"$path.queryId", IdKind.QueryPlan, t.queryId) ++
      id(s"$path.runId", IdKind.Run, t.runId) ++
      traced(s"$path.retrievalModes", t.retrievalModes)(
        tokens(s"$path.retrievalModes.values", _)
      ) ++
      traced(s"$path.queryTemplateIds", t.queryTemplateIds)(
        tokens(s"$path.queryTemplateIds.values", _)
      ) ++
      traced(s"$path.indexesQueried", t.indexesQueried)(
        tokens(s"$path.indexesQueried.values", _)
      ) ++
      traced(s"$path.metadataFilters", t.metadataFilters) { fs =>
        val vp = s"$path.metadataFilters.values"
        fs.zipWithIndex.flatMap((f, i) =>
          traceToken(s"$vp[$i].key", f.key) ++
            RuntimeValidators.text(s"$vp[$i].value", f.value, MaxMessageLength)
        ) ++ check(fs.distinct.size == fs.size, vp, "must not contain duplicates")
      } ++
      traced(s"$path.scoreComponents", t.scoreComponents) { cs =>
        val vp = s"$path.scoreComponents.values"
        sortedNames(vp, cs.map(_.name)) ++
          cs.zipWithIndex.flatMap((c, i) => finite(s"$vp[$i].weight", c.weight))
      } ++
      traced(s"$path.retryCounters", t.retryCounters) { rs =>
        val vp = s"$path.retryCounters.values"
        sortedNames(vp, rs.map(_.dependency)) ++
          rs.zipWithIndex.flatMap((r, i) => nonNegative(s"$vp[$i].retries", r.retries))
      } ++
      traced(s"$path.cacheCounters", t.cacheCounters) { cs =>
        val vp = s"$path.cacheCounters.values"
        sortedNames(vp, cs.map(_.cache)) ++
          cs.zipWithIndex.flatMap((c, i) =>
            nonNegative(s"$vp[$i].hits", c.hits) ++ nonNegative(s"$vp[$i].misses", c.misses)
          )
      } ++
      utcInstant(s"$path.recordedAt", t.recordedAt)

  // ---------------------------------------------------------------------------------------------
  // Evidence index.
  // ---------------------------------------------------------------------------------------------

  given Validator[EvidenceIndexEntry] = (e, path) =>
    common(path, e.schemaVersion, e.provenance) ++
      check(
        e.provenance.sourceType == SourceType.ScholarChain,
        s"$path.provenance.sourceType",
        "a runtime API record is a SCHOLARCHAIN record"
      ) ++
      check(
        e.provenance.sourceRecordIds.contains(e.bundleId),
        s"$path.provenance.sourceRecordIds",
        s"must contain '${e.bundleId}'"
      ) ++
      id(s"$path.evidenceId", IdKind.Evidence, e.evidenceId) ++
      id(s"$path.queryId", IdKind.QueryPlan, e.queryId) ++
      id(s"$path.bundleId", IdKind.EvidenceBundle, e.bundleId) ++
      utcInstant(s"$path.recordedAt", e.recordedAt)

  /**
   * An index entry against the bundle it names (paths from `$`, the entry): same bundle and query,
   * and the evidence ID is an item of the bundle. Validate both on their own as well.
   */
  def evidenceIndexAgainstBundle(e: EvidenceIndexEntry, b: EvidenceBundle): Errors =
    check(e.bundleId == b.bundleId, "$.bundleId", s"must equal the bundle's ${b.bundleId}") ++
      check(e.queryId == b.queryId, "$.queryId", s"must equal the bundle's queryId ${b.queryId}") ++
      check(
        b.items.exists(_.evidenceId == e.evidenceId),
        "$.evidenceId",
        s"'${e.evidenceId}' is not an item of bundle ${b.bundleId}"
      )
}
