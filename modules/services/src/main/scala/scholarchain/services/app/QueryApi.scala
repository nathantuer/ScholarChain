package scholarchain.services.app

import java.nio.ByteBuffer
import java.nio.charset.{CharacterCodingException, CodingErrorAction, StandardCharsets}
import java.time.Instant

import scala.util.{Failure, Success, Try}

import scholarchain.core.ids.RunIdGenerator
import scholarchain.core.json.ApiHashes
import scholarchain.core.model.*
import scholarchain.core.validation.ApiValidators.given
import scholarchain.core.validation.Validation
import scholarchain.rag.runtime.{QueryRequestError, RuntimeWorkflow}
import scholarchain.services.http.{
  ApiError,
  ApiServer,
  ErrorCatalog,
  FieldIssue,
  Reply,
  RequestContext
}
import scholarchain.services.resilience.{Bounded, BoundedExecutor, CircuitBreaker, StoreCalls}
import scholarchain.storage.repo.{IdempotencyPut, IdempotencyUpdate, IdempotentOutcome}

/**
 * Settings of `POST /v1/query` (SERVICES.md section 6, `scholarchain.services.query`).
 *
 * @param syncTimeoutMillis
 *   the deadline of a synchronous workflow run (504 `WORKFLOW_TIMEOUT` after it).
 * @param inProgressStaleMillis
 *   a synchronous idempotency record still in progress after this long belongs to a request that
 *   was interrupted (a crash): it is closed as 500 `REQUEST_INTERRUPTED` (review Q6).
 */
final case class QuerySettings(syncTimeoutMillis: Long, inProgressStaleMillis: Long) {
  require(syncTimeoutMillis >= 1L, "syncTimeoutMillis must be positive")
  require(
    inProgressStaleMillis > syncTimeoutMillis,
    "inProgressStaleMillis must exceed syncTimeoutMillis"
  )
}

object QuerySettings {
  val Default: QuerySettings = QuerySettings(30000L, 120000L)
}

/**
 * The Query API use case (`POST /v1/query`; README "REST API contract"; SERVICES.md section 2).
 *
 * Synchronous: the workflow runs on the bounded workflow pool with a deadline; the answer
 * (abstentions included, L9-3) is 200. Asynchronous: a `QUEUED` job is created (job ID = the
 * request run ID, D10-D3) and 202 is returned with the status URL; the worker runs it.
 *
 * `Idempotency-Key`: the record is keyed by the hash of (API key ID, key); the same key with the
 * same request hash replays the stored outcome, a different hash is 409. Cross-repository order
 * (STORAGE.md section 18.2, "Across repositories"): for an asynchronous request the idempotency
 * record is written first and **every** replay re-creates the job when it is missing (`ensureJob`),
 * so a crash between the two writes never leaves a replayable record without a job.
 */
final class QueryApi(
    runner: QueryRunner,
    stores: ServiceStores,
    storeCalls: StoreCalls,
    workflowPool: BoundedExecutor,
    breaker: CircuitBreaker,
    settings: QuerySettings,
    graphRunId: String,
    runIds: RunIdGenerator,
    now: () => Instant,
    log: String => Unit,
    onJobCreated: () => Unit = () => ()
) {

  private def err(e: ApiError, traceId: Option[String] = None, retryAfter: Boolean = false) =
    Reply.Error(e, traceId, if (retryAfter) Vector("Retry-After" -> "1") else Vector.empty)

  /** The route handler. */
  def submit(ctx: RequestContext): Reply =
    (for {
      principal <- ctx.principal.toRight(err(ErrorCatalog("AUTH_REQUIRED")))
      request <- QueryApi.parse(ctx.body).left.map(err(_))
      _ <- QueryApi.questionCheck(request).left.map(err(_))
      _ <- Validation.validate(request).left.map(es => err(ErrorMapping.invalid(es)))
      keySha <- ctx.header("Idempotency-Key") match {
        // Review R-P11-1B NIT-2: two or more Idempotency-Key values are refused, never keyed on one.
        case Some(_) if ctx.repeated("Idempotency-Key") =>
          Left(err(ErrorCatalog(ApiServer.DuplicateHeader)))
        case None => Right(None)
        case Some(k) =>
          ApiHashes
            .idempotencyKeySha256(principal.keyId, k)
            .map(Some(_))
            .left
            .map(_ => err(ErrorCatalog("INVALID_IDEMPOTENCY_KEY")))
      }
    } yield (request, keySha)) match {
      case Left(r) => r
      case Right((request, keySha)) =>
        val runId = runIds.nextRunId()
        request.mode match {
          case ExecutionMode.Synchronous => synchronous(request, runId, keySha)
          case ExecutionMode.Asynchronous => asynchronous(request, runId, keySha)
        }
    }

  // -----------------------------------------------------------------------------------------------
  // Synchronous.
  // -----------------------------------------------------------------------------------------------

  /** A synchronous run: the reply and, when answered, the answer ID. */
  private def runSync(request: ApiQueryRequest, runId: String): (Reply, Option[String]) =
    if (!breaker.allow()) (err(ErrorCatalog("SERVICE_UNAVAILABLE"), Some(runId), true), None)
    else
      workflowPool.run(settings.syncTimeoutMillis)(
        runner.run(request, runId, RuntimeWorkflow.NoProgress)
      ) match {
        case Bounded.Saturated =>
          breaker.release()
          (err(ErrorCatalog("SERVICE_SATURATED"), Some(runId), true), None)
        case Bounded.TimedOut =>
          breaker.recordFailure()
          (err(ErrorCatalog("WORKFLOW_TIMEOUT"), Some(runId)), None)
        case Bounded.Crashed(_) =>
          breaker.recordFailure()
          (err(ErrorCatalog("INTERNAL_ERROR"), Some(runId)), None)
        case Bounded.Done(Left(QueryRequestError.Rejected(rs))) =>
          breaker.recordSuccess()
          (err(ErrorMapping.rejected(rs), Some(runId)), None)
        case Bounded.Done(Left(QueryRequestError.Failed(e))) =>
          val api = ErrorMapping.runtime(e)
          if (ErrorMapping.isDownstreamFailure(api)) breaker.recordFailure()
          else breaker.recordSuccess()
          (err(api, Some(runId)), None)
        case Bounded.Done(Right(rr)) =>
          breaker.recordSuccess()
          val a = rr.result.answer
          (
            Reply.Json(
              200,
              Rendering
                .answer(ExecutionMode.Synchronous, a, Some(rr.result.bundle), rr.output, None),
              Some(runId)
            ),
            Some(a.answerId)
          )
      }

  private def synchronous(
      request: ApiQueryRequest,
      runId: String,
      keySha: Option[String]
  ): Reply =
    keySha match {
      case None => runSync(request, runId)._1
      case Some(k) =>
        ApiRecords.idempotency(k, request, runId, graphRunId, ApiRecords.stamp(now())) match {
          case Left(_) => err(ErrorCatalog("INTERNAL_ERROR"), Some(runId))
          case Right(rec) =>
            storeCalls.call(stores.idempotency.put(rec, now())) match {
              case Left(f) => err(ErrorMapping.store(f), Some(runId))
              case Right(t) =>
                t.value match {
                  case IdempotencyPut.Existing(e) => replay(e, request)
                  case IdempotencyPut.Created(r) =>
                    val (reply, answerId) = runSync(request, runId)
                    recordOutcome(r, reply, answerId)
                    reply
                }
            }
        }
    }

  /** Stores the synchronous outcome; a failed write is logged (the record expires, Q6). */
  private def recordOutcome(r: ApiIdempotencyRecord, reply: Reply, answerId: Option[String]) = {
    val update = (reply, answerId) match {
      case (_, Some(a)) => storeCalls.call(stores.idempotency.markAnswered(r, a))
      case (Reply.Error(e, _, _), _) =>
        storeCalls.call(stores.idempotency.markFailed(r, e.status, e.code))
      case _ => storeCalls.call(stores.idempotency.markFailed(r, 500, "INTERNAL_ERROR"))
    }
    update match {
      case Right(IdempotencyUpdate.Applied(_, _)) => ()
      case Right(IdempotencyUpdate.Conflict(reason, _)) =>
        log(s"idempotency outcome not stored: conflict=$reason runId=${r.runId}")
      case Left(_) => log(s"idempotency outcome not stored: store failure runId=${r.runId}")
    }
  }

  // -----------------------------------------------------------------------------------------------
  // Asynchronous.
  // -----------------------------------------------------------------------------------------------

  private def accepted(job: JobRecord, replayed: Boolean): Reply =
    Reply.Json(
      202,
      Rendering.accepted(job),
      Some(job.jobId),
      Vector("Location" -> Rendering.jobPath(job.jobId)) ++
        (if (replayed) Vector("Idempotent-Replayed" -> "true") else Vector.empty)
    )

  /** Creates the job; `Created` and `Unchanged` both mean the job exists. */
  private def createJob(job: JobRecord): Either[ApiError, JobRecord] =
    storeCalls.call(stores.jobs.create(job)).left.map(ErrorMapping.store).flatMap { t =>
      t.value match {
        case IdempotentOutcome.Conflict(_, _) =>
          // Another record holds this job ID (a replay whose job has already moved on).
          storeCalls
            .call(stores.jobs.get(job.jobId))
            .left
            .map(ErrorMapping.store)
            .flatMap(_.toRight(ErrorCatalog("INTERNAL_ERROR")))
        case IdempotentOutcome.Created =>
          onJobCreated()
          Right(job)
        case _ => Right(job)
      }
    }

  private def asynchronous(
      request: ApiQueryRequest,
      runId: String,
      keySha: Option[String]
  ): Reply = {
    val created = ApiRecords.stamp(now())
    ApiRecords.job(request, runId, graphRunId, created) match {
      case Left(_) => err(ErrorCatalog("INTERNAL_ERROR"), Some(runId))
      case Right(job) =>
        keySha match {
          case None => createJob(job).fold(e => err(e, Some(runId)), accepted(_, false))
          case Some(k) =>
            ApiRecords.idempotency(k, request, runId, graphRunId, created) match {
              case Left(_) => err(ErrorCatalog("INTERNAL_ERROR"), Some(runId))
              case Right(rec) =>
                storeCalls.call(stores.idempotency.put(rec, now())) match {
                  case Left(f) => err(ErrorMapping.store(f), Some(runId))
                  case Right(t) =>
                    t.value match {
                      case IdempotencyPut.Existing(e) => replay(e, request)
                      case IdempotencyPut.Created(_) =>
                        createJob(job).fold(e => err(e, Some(runId)), accepted(_, false))
                    }
                }
            }
        }
    }
  }

  /**
   * The job of a stored asynchronous outcome; re-created (the same `QUEUED` record, from the
   * record's run ID and creation time) when it is missing (STORAGE.md section 18.2).
   */
  private def ensureJob(
      e: ApiIdempotencyRecord,
      request: ApiQueryRequest
  ): Either[ApiError, JobRecord] =
    storeCalls.call(stores.jobs.get(e.runId)).left.map(ErrorMapping.store).flatMap {
      case Some(j) => Right(j)
      case None =>
        ApiRecords
          .job(request, e.runId, graphRunId, e.createdAt)
          .left
          .map(_ => ErrorCatalog("INTERNAL_ERROR"))
          .flatMap(createJob)
    }

  // -----------------------------------------------------------------------------------------------
  // Replay.
  // -----------------------------------------------------------------------------------------------

  private def replayed(r: Reply): Reply = r match {
    case j: Reply.Json => j.copy(headers = j.headers :+ ("Idempotent-Replayed" -> "true"))
    case e: Reply.Error => e.copy(headers = e.headers :+ ("Idempotent-Replayed" -> "true"))
    case t: Reply.Text => t.copy(headers = t.headers :+ ("Idempotent-Replayed" -> "true"))
  }

  private def stale(e: ApiIdempotencyRecord): Boolean =
    Try(Instant.parse(e.createdAt)).toOption.exists { c =>
      !now().isBefore(c.plusMillis(settings.inProgressStaleMillis))
    }

  private def replay(e: ApiIdempotencyRecord, request: ApiQueryRequest): Reply = {
    val trace = Some(e.runId)
    if (e.requestSha256 != ApiHashes.requestSha256(request))
      err(ErrorCatalog("IDEMPOTENCY_CONFLICT"), trace)
    else
      e.mode match {
        case ExecutionMode.Asynchronous =>
          ensureJob(e, request).fold(x => err(x, trace), accepted(_, true))
        case ExecutionMode.Synchronous =>
          (e.httpStatus, e.answerId, e.errorCode) match {
            case (None, _, _) if stale(e) =>
              // Q6: a synchronous request interrupted by a crash; one conditional write closes it.
              storeCalls.call(
                stores.idempotency.markFailed(e, 500, "REQUEST_INTERRUPTED")
              ) match {
                case Right(IdempotencyUpdate.Applied(r, _)) => replayStored(r, request)
                case Right(IdempotencyUpdate.Conflict(_, Some(cur))) if cur.httpStatus.isDefined =>
                  replayStored(cur, request)
                case Right(_) => err(ErrorCatalog("IDEMPOTENCY_IN_PROGRESS"), trace, true)
                case Left(f) => err(ErrorMapping.store(f), trace)
              }
            case (None, _, _) => err(ErrorCatalog("IDEMPOTENCY_IN_PROGRESS"), trace, true)
            case _ => replayStored(e, request)
          }
      }
  }

  /** Replays a stored synchronous outcome (answered or failed). */
  private def replayStored(e: ApiIdempotencyRecord, request: ApiQueryRequest): Reply = {
    val trace = Some(e.runId)
    val reply = (e.httpStatus, e.answerId, e.errorCode) match {
      case (Some(200), Some(a), _) =>
        val output = Rendering.outputOf(request)
        (for {
          answer <- storeCalls
            .call(stores.sessions.answer(e.runId, a))
            .left
            .map(ErrorMapping.store)
            .flatMap(_.toRight(ErrorCatalog("INTERNAL_ERROR")))
          bundle <-
            if (!output.includeEvidence) Right(None)
            else
              storeCalls
                .call(stores.bundles.get(answer.queryId, answer.evidenceBundleId))
                .left
                .map(ErrorMapping.store)
        } yield Rendering.answer(ExecutionMode.Synchronous, answer, bundle, output, None)) match {
          case Right(body) => Reply.Json(200, body, trace)
          case Left(x) => err(x, trace)
        }
      // SWO-2 MINOR-2: a stored retryable failure says it is a replay and asks for a new key.
      case (Some(_), _, Some(code)) => err(ErrorCatalog.replayed(code), trace)
      case _ => err(ErrorCatalog("INTERNAL_ERROR"), trace)
    }
    replayed(reply)
  }
}

object QueryApi {

  /**
   * The question's own typed refusals (review T10-2 N3), checked before the core validator: a blank
   * question (only whitespace) is 400 `EMPTY_QUESTION`, one longer than
   * `ApiQueryRequest.MaxQuestionLength` characters is 400 `QUESTION_TOO_LONG`, both with the field
   * `question` and fixed catalog text. Every other question or request defect stays
   * `INVALID_REQUEST` with its field paths.
   */
  def questionCheck(request: ApiQueryRequest): Either[ApiError, Unit] = {
    val field = Vector(FieldIssue("question"))
    if (request.question.strip().isEmpty) Left(ErrorCatalog("EMPTY_QUESTION", field))
    else if (request.question.length > ApiQueryRequest.MaxQuestionLength)
      Left(ErrorCatalog("QUESTION_TOO_LONG", field))
    else Right(())
  }

  /** Decodes UTF-8 strictly (malformed or unmappable input is an error, never replaced). */
  def utf8(body: Array[Byte]): Option[String] =
    try
      Some(
        StandardCharsets.UTF_8
          .newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(body))
          .toString
      )
    catch { case _: CharacterCodingException => None }

  private def readerMessage(t: Throwable): Option[String] =
    Iterator
      .iterate(t)(_.getCause)
      .takeWhile(_ != null)
      .take(8)
      .collectFirst { case e: IllegalArgumentException => e.getMessage }
      .flatMap(Option(_))

  /**
   * Reads the body with the core strict reader (`upickle.default.read[ApiQueryRequest]`, which
   * rejects unknown and duplicate keys; review MIN-4). Not JSON: 400 `INVALID_JSON`. JSON that the
   * reader refuses: 400 `INVALID_REQUEST` with at most the field path; the reader's message is
   * never returned.
   */
  def parse(body: Array[Byte]): Either[ApiError, ApiQueryRequest] =
    utf8(body) match {
      case None => Left(ErrorCatalog("INVALID_JSON"))
      case Some(text) =>
        Try(upickle.default.read[ApiQueryRequest](text)) match {
          case Success(r) => Right(r)
          case Failure(ex) =>
            // Classification only: a plain parse tells "not JSON" from "JSON the contract refuses".
            if (Try(ujson.read(text)).isFailure) Left(ErrorCatalog("INVALID_JSON"))
            else Left(ErrorMapping.unreadable(readerMessage(ex)))
        }
    }
}
