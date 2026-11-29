package scholarchain.storage.aws

import java.net.URI
import java.time.Duration

import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.core.exception.{
  ApiCallAttemptTimeoutException,
  ApiCallTimeoutException
}
import software.amazon.awssdk.http.apache.ApacheHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.*
import scholarchain.storage.config.StorageSettings
import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass

/**
 * Neptune data API helpers shared by the two adapters (STORAGE.md sections 3.1, 3.2, 3.6): the
 * client builder, `Document` to JSON conversion and error mapping.
 */
object NeptuneData {

  /**
   * The `neptunedata` client for `https://<endpoint>:<port>` (SigV4 with the given provider, SDK
   * retries off, explicit Region). Building it sends nothing; tests never build one.
   */
  def client(
      s: StorageSettings,
      credentials: AwsCredentialsProvider,
      apiCallTimeout: Duration
  ): NeptunedataClient =
    NeptunedataClient
      .builder()
      .region(Region.of(s.region))
      .endpointOverride(URI.create(s"https://${s.neptuneEndpoint}:${s.neptunePort}"))
      .credentialsProvider(credentials)
      .httpClientBuilder(ApacheHttpClient.builder())
      .overrideConfiguration(AwsClients.overrideConfiguration(apiCallTimeout))
      .build()

  /** The client with the provider of the settings' credential mode (`AwsClients`). */
  def client(s: StorageSettings, apiCallTimeout: Duration): NeptunedataClient =
    client(s, AwsClients.credentialsProvider(s), apiCallTimeout)

  /** An SDK `Document` as a JSON value (numbers kept exact). */
  def toJson(d: Document): ujson.Value =
    if (d == null || d.isNull) ujson.Null
    else if (d.isBoolean) ujson.Bool(d.asBoolean())
    else if (d.isString) ujson.Str(d.asString())
    else if (d.isNumber) ujson.Num(BigDecimal(d.asNumber().stringValue()).toDouble)
    else if (d.isList) ujson.Arr.from(d.asList().asScala.map(toJson))
    else if (d.isMap)
      ujson.Obj.from(d.asMap().asScala.toSeq.sortBy(_._1).map((k, v) => k -> toJson(v)))
    else ujson.Null

  /** Query-bound exceptions `[V4]`: `QUERY_BOUND_EXCEEDED`, never retried (section 3.6). */
  val QueryBoundCodes: Set[String] = Set(
    "TimeLimitExceededException",
    "ClientTimeoutException",
    "MemoryLimitExceededException",
    "QueryTooLargeException"
  )

  /** The exception class name, which the `neptunedata` model uses as the error code. */
  private def codeOf(e: AwsServiceException): Option[String] =
    Option(e.awsErrorDetails())
      .flatMap(d => Option(d.errorCode()))
      .orElse(Some(e.getClass.getSimpleName))

  /**
   * `StartLoaderJob` errors: a client timeout, an I/O error or HTTP 5xx may have started a load
   * (section 3.1), so they are `NeptuneLoadAmbiguous` and the loader reconciles before
   * resubmitting.
   */
  def startLoadError(t: Throwable): StoreError = {
    val base = t match {
      case e: AwsServiceException =>
        val code = codeOf(e)
        val st = e.statusCode()
        val cls =
          if (st >= 500 || code.contains("ClientTimeoutException")) ErrorClass.NeptuneLoadAmbiguous
          else AwsErrors.classify(st, code)
        StoreError(
          cls,
          code.getOrElse(s"HTTP_$st"),
          s"StartLoaderJob failed with HTTP $st",
          Some(st)
        )
      case other => AwsErrors.fromThrowable(other)
    }
    if (base.errorClass == ErrorClass.Timeout || base.errorClass == ErrorClass.ServerError)
      base.copy(errorClass = ErrorClass.NeptuneLoadAmbiguous)
    else base
  }

  /** openCypher errors: query bounds and API call timeouts are `QueryBound` (section 3.6). */
  def queryError(t: Throwable): StoreError = t match {
    case e: AwsServiceException if codeOf(e).exists(QueryBoundCodes.contains) =>
      StoreError(
        ErrorClass.QueryBound,
        "QUERY_BOUND_EXCEEDED",
        s"${codeOf(e).get}",
        Some(e.statusCode())
      )
    case _: ApiCallAttemptTimeoutException | _: ApiCallTimeoutException =>
      StoreError(ErrorClass.QueryBound, "QUERY_BOUND_EXCEEDED", "the query API call timed out")
    case other => AwsErrors.fromThrowable(other)
  }

  def call[A](onError: Throwable => StoreError)(body: => A): Either[StoreError, A] =
    try Right(body)
    catch { case NonFatal(t) => Left(onError(t)) }
}

/**
 * [[GraphBulkLoader]] on `NeptunedataClient` (STORAGE.md sections 3.1, 3.2): `StartLoaderJob`,
 * `GetLoaderJobStatus` (details and errors, `errorsPerPage = 10`), `ListLoaderJobs`. One request
 * per call; retrying is the loader's `Retrier`. The SDK field for the bucket Region is
 * `s3BucketRegion` `[V1]`.
 */
final class NeptuneDataBulkLoader(client: NeptunedataClient) extends GraphBulkLoader {

  import NeptuneDataBulkLoader.*

  override def startLoad(request: LoaderRequest): Either[StoreError, String] =
    if (!request.source.startsWith("s3://"))
      Left(StoreError.validation("INVALID_SOURCE", "the loader source must be s3://"))
    else
      NeptuneData
        .call(NeptuneData.startLoadError)(client.startLoaderJob(startRequest(request)))
        .flatMap { r =>
          Option(r.payload())
            .flatMap(p => Option(p.get("loadId")))
            .filter(_.nonEmpty)
            .toRight(
              StoreError(
                ErrorClass.NeptuneLoadAmbiguous,
                "NO_LOAD_ID",
                "StartLoaderJob returned no loadId"
              )
            )
        }

  override def loadStatus(loadId: String, errorPage: Int): Either[StoreError, LoaderJobState] =
    if (errorPage < 1) Left(StoreError.validation("INVALID_PAGE", "page must be at least 1"))
    else
      NeptuneData
        .call(AwsErrors.fromThrowable(_))(
          client.getLoaderJobStatus(statusRequest(loadId, errorPage))
        )
        .flatMap(r => parseStatus(loadId, NeptuneData.toJson(r.payload())))

  override def listLoads(limit: Int): Either[StoreError, Vector[String]] =
    if (limit < 1 || limit > 1024)
      Left(StoreError.validation("INVALID_LIMIT", s"limit $limit is outside 1..1024"))
    else
      NeptuneData.call(AwsErrors.fromThrowable(_))(client.listLoaderJobs(listRequest(limit))).map {
        r =>
          Option(r.payload())
            .filter(_.hasLoadIds)
            .fold(Vector.empty[String])(_.loadIds.asScala.toVector)
      }
}

object NeptuneDataBulkLoader {

  /** The SDK request of one load (section 3.1 parameters; `dependencies` never set). */
  def startRequest(r: LoaderRequest): StartLoaderJobRequest =
    StartLoaderJobRequest
      .builder()
      .source(r.source)
      .format(r.format)
      .iamRoleArn(r.iamRoleArn)
      .s3BucketRegion(r.region)
      .mode(r.mode)
      .failOnError(r.failOnError == "TRUE")
      .parallelism(r.parallelism)
      .updateSingleCardinalityProperties(r.updateSingleCardinalityProperties == "TRUE")
      .queueRequest(r.queueRequest == "TRUE")
      .build()

  /** `GetLoaderJobStatus(details = true, errors = true, page, errorsPerPage = 10)` `[V2]`. */
  def statusRequest(loadId: String, page: Int): GetLoaderJobStatusRequest =
    GetLoaderJobStatusRequest
      .builder()
      .loadId(loadId)
      .details(true)
      .errors(true)
      .page(page)
      .errorsPerPage(10)
      .build()

  /** `ListLoaderJobs` with queued loads included. */
  def listRequest(limit: Int): ListLoaderJobsRequest =
    ListLoaderJobsRequest.builder().limit(limit).includeQueuedLoads(true).build()

  private def num(v: ujson.Value, k: String): Long =
    v.objOpt.flatMap(_.get(k)).flatMap(_.numOpt).map(_.toLong).getOrElse(0L)

  /**
   * The status payload `[V2]`: `overallStatus.status`, the counters, `overallStatus.fullUri` (the
   * source; field name `[U]`, section 14) and `errors.errorLogs`.
   */
  def parseStatus(loadId: String, payload: ujson.Value): Either[StoreError, LoaderJobState] = {
    val overall = payload.objOpt.flatMap(_.get("overallStatus"))
    overall.flatMap(_.objOpt).flatMap(_.get("status")).flatMap(_.strOpt) match {
      case None =>
        Left(
          StoreError(
            ErrorClass.Validation,
            "UNEXPECTED_RESULT",
            "status payload has no overallStatus.status"
          )
        )
      case Some(s) =>
        val o = overall.get
        val errors = payload.objOpt
          .flatMap(_.get("errors"))
          .flatMap(_.objOpt)
          .flatMap(_.get("errorLogs"))
          .flatMap(_.arrOpt)
          .fold(Vector.empty[LoadErrorDetail])(_.toVector.map { e =>
            def str(k: String) = e.objOpt.flatMap(_.get(k)).flatMap(_.strOpt).getOrElse("")
            LoadErrorDetail(str("errorCode"), str("errorMessage"), str("fileName"))
          })
        Right(
          LoaderJobState(
            loadId,
            LoaderJobStatus.fromWire(s),
            o.objOpt.flatMap(_.get("fullUri")).flatMap(_.strOpt),
            num(o, "totalRecords"),
            num(o, "totalDuplicates"),
            num(o, "parsingErrors"),
            num(o, "datatypeMismatchErrors"),
            num(o, "insertErrors"),
            errors
          )
        )
    }
  }
}

/**
 * [[GraphQuery]] on `NeptunedataClient` (`ExecuteOpenCypherQuery`, STORAGE.md section 3.6): the
 * constant text and the parameters as one canonical JSON line (`CypherQueries.encodeParameters`).
 * The result document is a list of rows `[V4]`; each row becomes column name to JSON value.
 */
final class NeptuneDataQuery(client: NeptunedataClient) extends GraphQuery {

  override def query(
      text: String,
      parameters: ujson.Obj
  ): Either[StoreError, Vector[Map[String, ujson.Value]]] =
    NeptuneData
      .call(NeptuneData.queryError)(
        client.executeOpenCypherQuery(NeptuneDataQuery.request(text, parameters))
      )
      .flatMap(r => NeptuneDataQuery.rows(NeptuneData.toJson(r.results())))
}

object NeptuneDataQuery {

  def request(text: String, parameters: ujson.Obj): ExecuteOpenCypherQueryRequest =
    ExecuteOpenCypherQueryRequest
      .builder()
      .openCypherQuery(text)
      .parameters(scholarchain.storage.graph.CypherQueries.encodeParameters(parameters))
      .build()

  /** The result rows; anything other than a list of objects is `UNEXPECTED_RESULT`. */
  def rows(results: ujson.Value): Either[StoreError, Vector[Map[String, ujson.Value]]] =
    results match {
      case ujson.Null => Right(Vector.empty)
      case ujson.Arr(xs) if xs.forall(_.objOpt.isDefined) =>
        Right(xs.toVector.map(_.obj.toMap))
      case _ =>
        Left(
          StoreError(ErrorClass.Validation, "UNEXPECTED_RESULT", "results is not a list of rows")
        )
    }
}
