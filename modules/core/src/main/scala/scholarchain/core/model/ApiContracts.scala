package scholarchain.core.model

import scala.collection.mutable

import upickle.core.{ArrVisitor, ObjVisitor, Visitor}
import upickle.default.{ReadWriter, Reader, Writer, macroW}

/*
 * Phase 10 API contracts (work order D10-1; CONTRACTS.md section 5.18). Shared by services, storage,
 * rag and the cross-module tests. No new stable-ID formula: a job is identified by the existing
 * `run1:` request run ID (D10-D3), and every record is keyed by existing IDs (`run1:`, `qp1:`,
 * `ev1:`, `eb1:`, `an1:`) or by a content hash that is not an ID kind.
 */

/** Execution mode of `POST /v1/query` (README "REST API contract"); lower-case wire values. */
enum ExecutionMode(val wire: String) {

  /** The answer is returned in the response. */
  case Synchronous extends ExecutionMode("synchronous")

  /** A job reference is returned; the answer is read from the Jobs API. */
  case Asynchronous extends ExecutionMode("asynchronous")
}

object ExecutionMode {
  def fromWire(s: String): Option[ExecutionMode] = values.find(_.wire == s)
  given ReadWriter[ExecutionMode] = WireEnum.codec("ExecutionMode", values.toSeq, _.wire)
}

/**
 * The `constraints` section of a query request. Absent lists are empty lists; an absent year is
 * null. Whether the runtime can honour a constraint is decided by services and rag (D10-D6: a typed
 * 422, never silently discarded), not by this contract.
 */
final case class QueryConstraints(
    yearFrom: Option[Int],
    yearTo: Option[Int],
    topics: Vector[String],
    institutions: Vector[String],
    venues: Vector[String]
) derives Writer

object QueryConstraints {
  val Empty: QueryConstraints =
    QueryConstraints(None, None, Vector.empty, Vector.empty, Vector.empty)
}

/** The `analysis` section; null means "not requested" (the runtime default applies). */
final case class AnalysisOptions(
    rankingMetric: Option[CollaborationMetric],
    includeTeamSize: Option[Boolean],
    includeBridgeMetrics: Option[Boolean],
    includeCommunities: Option[Boolean],
    includePaths: Option[Boolean]
) derives Writer

object AnalysisOptions {
  val Empty: AnalysisOptions = AnalysisOptions(None, None, None, None, None)
}

/** The `retrieval` section; null means "not requested". */
final case class RetrievalOptions(
    graphLimit: Option[Int],
    vectorLimit: Option[Int],
    maxPathDepth: Option[Int]
) derives Writer

object RetrievalOptions {
  val Empty: RetrievalOptions = RetrievalOptions(None, None, None)
}

/** The `output` section; null means "not requested". */
final case class OutputOptions(
    includeEvidence: Option[Boolean],
    includeScores: Option[Boolean],
    includeUncertainty: Option[Boolean]
) derives Writer

object OutputOptions {
  val Empty: OutputOptions = OutputOptions(None, None, None)
}

/**
 * The `POST /v1/query` request (README "REST API contract"; D10-D6), versioned by the `/v1/` path.
 * A helper value type: it has no `schemaVersion` of its own; inside a [[JobRecord]] it is covered
 * by the job's schema version.
 *
 * Reading is the client wire form (CONTRACTS.md section 5.18, "Request reading"), which differs
 * from the stored-record convention of section 6 on purpose: a missing or null section is the empty
 * section, a missing or null optional field is null (lists: empty), a missing or null `mode` is
 * `synchronous`, and `question` is required. Unknown keys and duplicate keys are **rejected** at
 * every level, so a misspelled or repeated constraint is never silently discarded. Writing always
 * writes every key (section 6), so two requests that read to the same value have the same canonical
 * form and the same request hash (`json.ApiHashes.requestSha256`).
 */
final case class ApiQueryRequest(
    question: String,
    constraints: QueryConstraints,
    analysis: AnalysisOptions,
    retrieval: RetrievalOptions,
    output: OutputOptions,
    mode: ExecutionMode
)

object ApiQueryRequest {

  /** Longest question, in UTF-16 code units. */
  val MaxQuestionLength: Int = 1000

  /** Most entries of each constraint list (`topics`, `institutions`, `venues`). */
  val MaxListEntries: Int = 10

  /** Longest constraint list entry, in UTF-16 code units (the plan-parameter text bound). */
  val MaxEntryLength: Int = PlanParameters.MaxTextLength

  /** Contract bounds (sanity bounds, not runtime capabilities; D10-D6). */
  val MaxGraphLimit: Int = 1000
  val MaxVectorLimit: Int = 1000
  val MaxPathDepth: Int = 10

  val TopLevelKeys: Vector[String] =
    Vector("question", "constraints", "analysis", "retrieval", "output", "mode")
  val ConstraintKeys: Vector[String] =
    Vector("yearFrom", "yearTo", "topics", "institutions", "venues")
  val AnalysisKeys: Vector[String] = Vector(
    "rankingMetric",
    "includeTeamSize",
    "includeBridgeMetrics",
    "includeCommunities",
    "includePaths"
  )
  val RetrievalKeys: Vector[String] = Vector("graphLimit", "vectorLimit", "maxPathDepth")
  val OutputKeys: Vector[String] = Vector("includeEvidence", "includeScores", "includeUncertainty")

  /** A request with only a question: every section empty, mode synchronous. */
  def of(question: String): ApiQueryRequest = ApiQueryRequest(
    question,
    QueryConstraints.Empty,
    AnalysisOptions.Empty,
    RetrievalOptions.Empty,
    OutputOptions.Empty,
    ExecutionMode.Synchronous
  )

  private def fail(msg: String): Nothing = throw new IllegalArgumentException(msg)

  private def fields(
      path: String,
      v: ujson.Value,
      allowed: Vector[String]
  ): collection.Map[String, ujson.Value] = v match {
    case ujson.Obj(m) =>
      m.keys
        .find(k => !allowed.contains(k))
        .foreach(k => fail(s"$path: unknown key '$k' (allowed: ${allowed.mkString(", ")})"))
      m
    case _ => fail(s"$path: must be a JSON object")
  }

  private def present(m: collection.Map[String, ujson.Value], k: String): Option[ujson.Value] =
    m.get(k).filter(_ != ujson.Null)

  private def int(path: String, v: ujson.Value): Int = v match {
    case ujson.Num(d) if d.isValidInt => d.toInt
    case _ => fail(s"$path: must be an integer")
  }

  private def bool(path: String, v: ujson.Value): Boolean = v match {
    case ujson.Bool(b) => b
    case _ => fail(s"$path: must be a boolean")
  }

  private def str(path: String, v: ujson.Value): String = v match {
    case ujson.Str(s) => s
    case _ => fail(s"$path: must be a string")
  }

  private def strings(path: String, v: ujson.Value): Vector[String] = v match {
    case ujson.Arr(xs) => xs.toVector.zipWithIndex.map((x, i) => str(s"$path[$i]", x))
    case _ => fail(s"$path: must be an array of strings")
  }

  private def section[A](
      m: collection.Map[String, ujson.Value],
      key: String,
      keys: Vector[String],
      empty: A
  )(f: collection.Map[String, ujson.Value] => A): A =
    present(m, key).fold(empty)(v => f(fields(key, v, keys)))

  /** Reads the client wire form (see the class documentation). Throws on a malformed request. */
  def fromJson(v: ujson.Value): ApiQueryRequest = {
    val m = fields("request", v, TopLevelKeys)
    val question = present(m, "question").fold(fail("question: is required"))(str("question", _))
    val constraints = section(m, "constraints", ConstraintKeys, QueryConstraints.Empty) { c =>
      def list(k: String) = present(c, k).fold(Vector.empty[String])(strings(s"constraints.$k", _))
      QueryConstraints(
        present(c, "yearFrom").map(int("constraints.yearFrom", _)),
        present(c, "yearTo").map(int("constraints.yearTo", _)),
        list("topics"),
        list("institutions"),
        list("venues")
      )
    }
    val analysis = section(m, "analysis", AnalysisKeys, AnalysisOptions.Empty) { a =>
      def flag(k: String) = present(a, k).map(bool(s"analysis.$k", _))
      AnalysisOptions(
        present(a, "rankingMetric").map { x =>
          val s = str("analysis.rankingMetric", x)
          CollaborationMetric
            .fromWire(s)
            .getOrElse(
              fail(
                s"analysis.rankingMetric: unknown CollaborationMetric value '$s' (allowed: " +
                  s"${CollaborationMetric.values.map(_.wire).mkString(", ")})"
              )
            )
        },
        flag("includeTeamSize"),
        flag("includeBridgeMetrics"),
        flag("includeCommunities"),
        flag("includePaths")
      )
    }
    val retrieval = section(m, "retrieval", RetrievalKeys, RetrievalOptions.Empty) { r =>
      def n(k: String) = present(r, k).map(int(s"retrieval.$k", _))
      RetrievalOptions(n("graphLimit"), n("vectorLimit"), n("maxPathDepth"))
    }
    val output = section(m, "output", OutputKeys, OutputOptions.Empty) { o =>
      def flag(k: String) = present(o, k).map(bool(s"output.$k", _))
      OutputOptions(flag("includeEvidence"), flag("includeScores"), flag("includeUncertainty"))
    }
    val mode = present(m, "mode").fold(ExecutionMode.Synchronous) { x =>
      val s = str("mode", x)
      ExecutionMode
        .fromWire(s)
        .getOrElse(
          fail(
            s"mode: unknown ExecutionMode value '$s' (allowed: " +
              s"${ExecutionMode.values.map(_.wire).mkString(", ")})"
          )
        )
    }
    ApiQueryRequest(question, constraints, analysis, retrieval, output, mode)
  }

  private val writer: Writer[ApiQueryRequest] = macroW[ApiQueryRequest]

  private val reader: Reader[ApiQueryRequest] =
    new Reader.Delegate[ujson.Value, ujson.Value](StrictJsonValue).map(fromJson)

  given ReadWriter[ApiQueryRequest] = ReadWriter.join(reader, writer)
}

/**
 * A `ujson.Value` builder that rejects a repeated key in any JSON object (the default builder keeps
 * the last value, which would silently discard the first). Used by the [[ApiQueryRequest]] reader.
 */
private[core] object StrictJsonValue
    extends Visitor.Delegate[ujson.Value, ujson.Value](ujson.Value) {

  override def visitObject(
      length: Int,
      jsonableKeys: Boolean,
      index: Int
  ): ObjVisitor[ujson.Value, ujson.Value] = {
    val inner = ujson.Value.visitObject(length, jsonableKeys, index)
    new ObjVisitor[ujson.Value, ujson.Value] {
      private val seen = mutable.HashSet.empty[String]
      def visitKey(index: Int): Visitor[?, ?] = inner.visitKey(index)
      def visitKeyValue(v: Any): Unit = {
        val k = v.toString
        if (!seen.add(k)) throw new IllegalArgumentException(s"duplicate key '$k'")
        inner.visitKeyValue(v)
      }
      def subVisitor: Visitor[?, ?] = StrictJsonValue
      def visitValue(v: ujson.Value, index: Int): Unit = inner.visitValue(v, index)
      def visitEnd(index: Int): ujson.Value = inner.visitEnd(index)
    }
  }

  override def visitArray(length: Int, index: Int): ArrVisitor[ujson.Value, ujson.Value] = {
    val inner = ujson.Value.visitArray(length, index)
    new ArrVisitor[ujson.Value, ujson.Value] {
      def subVisitor: Visitor[?, ?] = StrictJsonValue
      def visitValue(v: ujson.Value, index: Int): Unit = inner.visitValue(v, index)
      def visitEnd(index: Int): ujson.Value = inner.visitEnd(index)
    }
  }
}

// -------------------------------------------------------------------------------------------------
// Asynchronous jobs (D10-D3, D10-D4).
// -------------------------------------------------------------------------------------------------

/**
 * State of an asynchronous job (CONTRACTS.md section 5.18). Allowed changes: `QUEUED` to `RUNNING`
 * (a claim); `RUNNING` to `RUNNING` (stage progress or lease renewal by the lease owner, before the
 * lease expires); `RUNNING` to `SUCCEEDED` or `FAILED`; `RUNNING` to `QUEUED` only by lease-expiry
 * recovery with `attempts` below [[JobRecord.MaxAttempts]]. `SUCCEEDED` and `FAILED` are final.
 */
enum JobState(val wire: String, val terminal: Boolean) {
  case Queued extends JobState("QUEUED", false)
  case Running extends JobState("RUNNING", false)
  case Succeeded extends JobState("SUCCEEDED", true)
  case Failed extends JobState("FAILED", true)
}

object JobState {
  def fromWire(s: String): Option[JobState] = values.find(_.wire == s)
  given ReadWriter[JobState] = WireEnum.codec("JobState", values.toSeq, _.wire)

  /** Every allowed (from, to) pair; `RUNNING` to `QUEUED` is recovery only. */
  val Allowed: Set[(JobState, JobState)] = Set(
    Queued -> Running,
    Running -> Running,
    Running -> Succeeded,
    Running -> Failed,
    Running -> Queued
  )
}

/**
 * The stage names a job can report: the keys of `QueryAuditRecord.stageLatencyMs`, mirrored from
 * rag `scholarchain.rag.runtime.Stages.All` (core cannot depend on rag). The two lists must stay
 * equal; a change in rag needs the same change here.
 */
object JobStages {
  val All: Vector[String] = Vector(
    "plan",
    "resolve",
    "metrics",
    "paths",
    "communities",
    "semantic",
    "evidence",
    "synthesis",
    "verification",
    "audit"
  )
}

/**
 * Why a job failed. `code` is an upper-case token; `message` is fixed text chosen by the code that
 * failed the job, never user input (the question, a constraint value or a downstream message).
 */
final case class JobError(code: String, message: String, retryable: Boolean) derives ReadWriter

/**
 * An asynchronous query job (D10-D3, D10-D4; CONTRACTS.md section 5.18). Stored with conditional
 * writes on `version`.
 *
 * @param jobId
 *   the request run ID (`run1:`, D10-D3); equals `provenance.runId`.
 * @param queryId
 *   `qp1:` of (`jobId`, `request.question`), recomputed by validation.
 * @param request
 *   the validated request; its `mode` is `asynchronous`.
 * @param requestSha256
 *   `json.ApiHashes.requestSha256(request)`, recomputed by validation.
 * @param stage
 *   the current or last stage ([[JobStages.All]]); null while `QUEUED`.
 * @param attempts
 *   claims so far, at most [[JobRecord.MaxAttempts]].
 * @param leaseOwner
 *   the worker holding the job; set exactly when `RUNNING`.
 * @param leaseExpiresAt
 *   the lease expiry, after `updatedAt`; set exactly when `RUNNING`.
 * @param answerId
 *   the answer (`an1:`); set exactly when `SUCCEEDED`.
 * @param error
 *   set exactly when `FAILED`.
 * @param version
 *   1 when created, plus one on every write (the conditional-update token).
 */
final case class JobRecord(
    jobId: String,
    schemaVersion: Int,
    queryId: String,
    request: ApiQueryRequest,
    requestSha256: String,
    state: JobState,
    stage: Option[String],
    createdAt: String,
    updatedAt: String,
    attempts: Int,
    leaseOwner: Option[String],
    leaseExpiresAt: Option[String],
    answerId: Option[String],
    error: Option[JobError],
    version: Long,
    provenance: Provenance
) derives ReadWriter

object JobRecord {

  /** The contract bound on `attempts`: a job is claimed at most this many times. */
  val MaxAttempts: Int = 3

  /** Error code of a job whose lease expired after its last allowed attempt. */
  val AttemptsExhaustedCode: String = "ATTEMPTS_EXHAUSTED"
}

// -------------------------------------------------------------------------------------------------
// API idempotency (README "Idempotency-Key support for POST operations"; D10-D4).
// -------------------------------------------------------------------------------------------------

/**
 * The idempotency record of one `(caller key scope, Idempotency-Key)` pair (CONTRACTS.md section
 * 5.18). The raw key is never stored: `keySha256` is `json.ApiHashes.idempotencyKeySha256`. No
 * secret material is stored.
 *
 * Outcome (the fields needed to replay a response):
 *   - `asynchronous`: `jobId` = `runId`, `httpStatus` 202; `answerId` and `errorCode` null.
 *   - `synchronous`, in progress: `httpStatus`, `answerId`, `errorCode` and `jobId` null.
 *   - `synchronous`, answered: `httpStatus` 200 and `answerId` (`an1:`).
 *   - `synchronous`, failed: `httpStatus` 400..599 and `errorCode` (the typed API error code).
 */
final case class ApiIdempotencyRecord(
    keySha256: String,
    schemaVersion: Int,
    requestSha256: String,
    runId: String,
    queryId: String,
    mode: ExecutionMode,
    createdAt: String,
    httpStatus: Option[Int],
    answerId: Option[String],
    jobId: Option[String],
    errorCode: Option[String],
    provenance: Provenance
) derives ReadWriter

object ApiIdempotencyRecord {

  /** Longest `Idempotency-Key` header value accepted (visible ASCII only). */
  val MaxKeyLength: Int = 255

  /** True when `key` is 1..[[MaxKeyLength]] visible ASCII characters (0x21..0x7E). */
  def isValidKey(key: String): Boolean =
    key.nonEmpty && key.length <= MaxKeyLength && key.forall(c => c >= '!' && c <= '~')
}

// -------------------------------------------------------------------------------------------------
// Explain trace (D10-D5).
// -------------------------------------------------------------------------------------------------

/**
 * Whether an explain item was observed (D10-D5). `RECORDED`: the runtime observed the item during
 * this execution and the values are what it observed (at least one). `NOT_APPLICABLE`: the
 * execution did not perform the activity (for example no vector retrieval, so no index).
 * `NOT_INSTRUMENTED`: the runtime has no instrumentation for the item, so nothing is known. The
 * last two carry no values, so an unobserved value cannot be presented as recorded.
 */
enum TraceAvailability(val wire: String) {
  case Recorded extends TraceAvailability("RECORDED")
  case NotApplicable extends TraceAvailability("NOT_APPLICABLE")
  case NotInstrumented extends TraceAvailability("NOT_INSTRUMENTED")
}

object TraceAvailability {
  def fromWire(s: String): Option[TraceAvailability] = values.find(_.wire == s)
  given ReadWriter[TraceAvailability] =
    WireEnum.codec("TraceAvailability", values.toSeq, _.wire)
}

/**
 * One explain item: an availability marker and the observed values (non-empty exactly when
 * `RECORDED`).
 */
final case class Traced[A](availability: TraceAvailability, values: Vector[A])

object Traced {
  given [A: ReadWriter]: ReadWriter[Traced[A]] = upickle.default.macroRW[Traced[A]]

  def recorded[A](values: Vector[A]): Traced[A] = Traced(TraceAvailability.Recorded, values)
  def notApplicable[A]: Traced[A] = Traced(TraceAvailability.NotApplicable, Vector.empty)
  def notInstrumented[A]: Traced[A] = Traced(TraceAvailability.NotInstrumented, Vector.empty)
}

/** A metadata filter applied to a retrieval (for example `windowLabel` = `w2020-2025`). */
final case class MetadataFilter(key: String, value: String) derives ReadWriter

/** A score component and its weight in the evidence ranking. */
final case class ScoreComponent(name: String, weight: Double) derives ReadWriter

/** Retries made against one dependency (for example a store or the model provider). */
final case class RetryCounter(dependency: String, retries: Long) derives ReadWriter

/** Hits and misses of one cache. */
final case class CacheCounter(cache: String, hits: Long, misses: Long) derives ReadWriter

/**
 * The execution trace of one query (D10-D5; CONTRACTS.md section 5.18), read by the Explain API
 * beside the plan and the audit record. **Every value must come from the actual execution**: a
 * value is recorded only when the runtime observed it, never estimated, defaulted or copied from
 * configuration. An item that did not happen is `NOT_APPLICABLE`; one the runtime cannot observe is
 * `NOT_INSTRUMENTED`. Neither carries values.
 *
 * @param retrievalModes
 *   retrieval modes selected, in execution order, distinct tokens.
 * @param queryTemplateIds
 *   parameterized query-template IDs executed, in execution order, distinct tokens.
 * @param indexesQueried
 *   indexes queried, distinct tokens.
 * @param metadataFilters
 *   metadata filters applied, distinct.
 * @param scoreComponents
 *   score components and weights, sorted by name, distinct names.
 * @param retryCounters
 *   retries per dependency, sorted by dependency, distinct.
 * @param cacheCounters
 *   hits and misses per cache, sorted by cache, distinct.
 */
final case class QueryExecutionTrace(
    queryId: String,
    schemaVersion: Int,
    runId: String,
    retrievalModes: Traced[String],
    queryTemplateIds: Traced[String],
    indexesQueried: Traced[String],
    metadataFilters: Traced[MetadataFilter],
    scoreComponents: Traced[ScoreComponent],
    retryCounters: Traced[RetryCounter],
    cacheCounters: Traced[CacheCounter],
    recordedAt: String,
    provenance: Provenance
) derives ReadWriter

// -------------------------------------------------------------------------------------------------
// Evidence index (Evidence API lookup by evidence ID).
// -------------------------------------------------------------------------------------------------

/**
 * Where an evidence item is stored: the bundle (`eb1:`) of the query (`qp1:`) that contains it
 * (CONTRACTS.md section 5.18, including when one `ev1:` ID occurs in several bundles).
 */
final case class EvidenceIndexEntry(
    evidenceId: String,
    schemaVersion: Int,
    queryId: String,
    bundleId: String,
    recordedAt: String,
    provenance: Provenance
) derives ReadWriter
