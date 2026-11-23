package scholarchain.storage.aws

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import munit.FunSuite
import software.amazon.awssdk.awscore.exception.AwsErrorDetails
import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.core.exception.ApiCallTimeoutException
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.*
import scholarchain.storage.fixtures.NeptuneFixtures.{ResearcherA, ResearcherB, Window}
import scholarchain.storage.fixtures.StorageFixtures.GraphRunId
import scholarchain.storage.graph.CypherQueries
import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass

/**
 * Request construction and response/error mapping of the Neptune data API adapters on a stub of the
 * `NeptunedataClient` interface (no network, no credentials; STORAGE.md sections 3.1, 3.2, 3.6).
 */
class NeptuneDataAdaptersSuite extends FunSuite {

  private val req = LoaderRequest.forFile(
    "s3://example-graph-bucket/output/graph/graph/exports/type=neptune-csv/window=all/run=r/vertices-work/part-00000.csv",
    "arn:aws:iam::000000000000:role/example-neptune-loader",
    "us-east-2",
    "LOW"
  )

  private def err(
      b: NeptunedataException.Builder,
      status: Int,
      code: String
  ): Throwable =
    b.statusCode(status).awsErrorDetails(AwsErrorDetails.builder().errorCode(code).build()).build()

  private final class Stub extends NeptunedataClient {
    val starts = mutable.ArrayBuffer.empty[StartLoaderJobRequest]
    val statuses = mutable.ArrayBuffer.empty[GetLoaderJobStatusRequest]
    val lists = mutable.ArrayBuffer.empty[ListLoaderJobsRequest]
    val queries = mutable.ArrayBuffer.empty[ExecuteOpenCypherQueryRequest]
    var startResult: Either[Throwable, StartLoaderJobResponse] =
      Right(
        StartLoaderJobResponse
          .builder()
          .status("200 OK")
          .payload(Map("loadId" -> "load-a").asJava)
          .build()
      )
    var statusPayload: Document = Document.fromNull()
    var queryResult: Either[Throwable, Document] = Right(Document.fromList(java.util.List.of()))
    def serviceName(): String = "neptune-db"
    def close(): Unit = ()
    override def startLoaderJob(r: StartLoaderJobRequest): StartLoaderJobResponse = {
      starts += r; startResult.fold(t => throw t, identity)
    }
    override def getLoaderJobStatus(r: GetLoaderJobStatusRequest): GetLoaderJobStatusResponse = {
      statuses += r;
      GetLoaderJobStatusResponse.builder().status("200 OK").payload(statusPayload).build()
    }
    override def listLoaderJobs(r: ListLoaderJobsRequest): ListLoaderJobsResponse = {
      lists += r
      ListLoaderJobsResponse
        .builder()
        .status("200 OK")
        .payload(LoaderIdResult.builder().loadIds("load-b", "load-a").build())
        .build()
    }
    override def executeOpenCypherQuery(
        r: ExecuteOpenCypherQueryRequest
    ): ExecuteOpenCypherQueryResponse = {
      queries += r;
      queryResult.fold(
        t => throw t,
        d => ExecuteOpenCypherQueryResponse.builder().results(d).build()
      )
    }
  }

  test(
    "StartLoaderJob request: section 3.1 parameters on SDK model fields (s3BucketRegion, mode NEW)"
  ) {
    val r = NeptuneDataBulkLoader.startRequest(req)
    assertEquals(r.source, req.source)
    assertEquals(r.formatAsString, "csv")
    assertEquals(r.format, Format.CSV)
    assertEquals(r.iamRoleArn, req.iamRoleArn)
    assertEquals(r.s3BucketRegionAsString, "us-east-2")
    assertEquals(r.modeAsString, "NEW")
    assertEquals(r.parallelismAsString, "LOW")
    assertEquals(
      (r.failOnError, r.updateSingleCardinalityProperties, r.queueRequest),
      (java.lang.Boolean.TRUE, java.lang.Boolean.TRUE, java.lang.Boolean.TRUE)
    )
    assert(!r.hasDependencies)
    assertEquals(r.edgeOnlyLoad, null)
  }

  test("startLoad returns the payload loadId; refuses a non-s3 source without a request") {
    val stub = new Stub
    val a = new NeptuneDataBulkLoader(stub)
    assertEquals(a.startLoad(req), Right("load-a"))
    assertEquals(
      a.startLoad(req.copy(source = "s3a://b/k")).left.map(_.code),
      Left("INVALID_SOURCE")
    )
    assertEquals(stub.starts.size, 1)
  }

  test(
    "startLoad errors: 5xx and timeouts are NeptuneLoadAmbiguous; 400 is validation; 429 throttling"
  ) {
    val stub = new Stub
    val a = new NeptuneDataBulkLoader(stub)
    def cls(t: Throwable) = { stub.startResult = Left(t); a.startLoad(req).left.map(_.errorClass) }
    assertEquals(
      cls(err(InternalFailureException.builder(), 500, "InternalFailureException")),
      Left(ErrorClass.NeptuneLoadAmbiguous)
    )
    assertEquals(
      cls(err(ClientTimeoutException.builder(), 408, "ClientTimeoutException")),
      Left(ErrorClass.NeptuneLoadAmbiguous)
    )
    assertEquals(
      cls(ApiCallTimeoutException.builder().message("t").build()),
      Left(ErrorClass.NeptuneLoadAmbiguous)
    )
    assertEquals(
      cls(err(BadRequestException.builder(), 400, "BadRequestException")),
      Left(ErrorClass.Validation)
    )
    assertEquals(
      cls(err(TooManyRequestsException.builder(), 429, "TooManyRequestsException")),
      Left(ErrorClass.Throttling)
    )
    assertEquals(
      cls(err(AccessDeniedException.builder(), 403, "AccessDeniedException")),
      Left(ErrorClass.Authorization)
    )
  }

  test("GetLoaderJobStatus request (details, errors, page, errorsPerPage 10) and payload parsing") {
    val r = NeptuneDataBulkLoader.statusRequest("load-a", 2)
    assertEquals(
      (r.loadId, r.details, r.errors, r.page, r.errorsPerPage),
      (
        "load-a",
        java.lang.Boolean.TRUE,
        java.lang.Boolean.TRUE,
        Integer.valueOf(2),
        Integer.valueOf(10)
      )
    )
    val stub = new Stub
    stub.statusPayload = Document.fromMap(
      Map(
        "overallStatus" -> Document.fromMap(
          Map(
            "fullUri" -> Document.fromString(req.source),
            "status" -> Document.fromString("LOAD_FAILED"),
            "totalRecords" -> Document.fromNumber(8),
            "totalDuplicates" -> Document.fromNumber(1),
            "parsingErrors" -> Document.fromNumber(2),
            "datatypeMismatchErrors" -> Document.fromNumber(0),
            "insertErrors" -> Document.fromNumber(3)
          ).asJava
        ),
        "errors" -> Document.fromMap(
          Map(
            "errorLogs" -> Document.fromList(
              java.util.List.of(
                Document.fromMap(
                  Map(
                    "errorCode" -> Document.fromString("PARSING_ERROR"),
                    "errorMessage" -> Document.fromString("bad row"),
                    "fileName" -> Document.fromString("part-00000.csv")
                  ).asJava
                )
              )
            )
          ).asJava
        )
      ).asJava
    )
    val st = new NeptuneDataBulkLoader(stub).loadStatus("load-a", 1).toOption.get
    assertEquals(
      st,
      LoaderJobState(
        "load-a",
        LoaderJobStatus.Failed,
        Some(req.source),
        8L,
        1L,
        2L,
        0L,
        3L,
        Vector(LoadErrorDetail("PARSING_ERROR", "bad row", "part-00000.csv"))
      )
    )
    stub.statusPayload = Document.fromMap(Map.empty[String, Document].asJava)
    assertEquals(
      new NeptuneDataBulkLoader(stub).loadStatus("load-a", 1).left.map(_.code),
      Left("UNEXPECTED_RESULT")
    )
  }

  test("ListLoaderJobs: limit and includeQueuedLoads; IDs in the service's order; limit range") {
    val stub = new Stub
    val a = new NeptuneDataBulkLoader(stub)
    assertEquals(a.listLoads(50), Right(Vector("load-b", "load-a")))
    assertEquals(
      (stub.lists.head.limit, stub.lists.head.includeQueuedLoads),
      (Integer.valueOf(50), java.lang.Boolean.TRUE)
    )
    assertEquals(a.listLoads(1025).left.map(_.code), Left("INVALID_LIMIT"))
  }

  test(
    "ExecuteOpenCypherQuery: constant text, parameters as one canonical JSON line; rows decoded"
  ) {
    val call = CypherQueries.pairEdge(ResearcherA, ResearcherB, Window, GraphRunId).toOption.get
    val r = NeptuneDataQuery.request(call.text, call.parameters)
    assertEquals(r.openCypherQuery, CypherQueries.Q2)
    assertEquals(
      r.parameters,
      s"""{"researcherA":"$ResearcherA","researcherB":"$ResearcherB","runId":"$GraphRunId","windowLabel":"$Window"}"""
    )
    val stub = new Stub
    stub.queryResult = Right(
      Document.fromList(
        java.util.List.of(
          Document.fromMap(Map("c" -> Document.fromNumber(3)).asJava)
        )
      )
    )
    val rows = new NeptuneDataQuery(stub).query(call.text, call.parameters)
    assertEquals(rows, Right(Vector(Map("c" -> ujson.Num(3)))))
    assertEquals(stub.queries.head.parameters, r.parameters)
  }

  test(
    "query bounds are QUERY_BOUND_EXCEEDED (QueryBound, never retried); other errors keep their class"
  ) {
    val stub = new Stub
    val q = new NeptuneDataQuery(stub)
    def out(t: Throwable) = {
      stub.queryResult = Left(t);
      q.query(CypherQueries.Q4, ujson.Obj()).left.map(e => (e.errorClass, e.code))
    }
    Vector(
      err(TimeLimitExceededException.builder(), 500, "TimeLimitExceededException"),
      err(ClientTimeoutException.builder(), 408, "ClientTimeoutException"),
      err(MemoryLimitExceededException.builder(), 500, "MemoryLimitExceededException"),
      err(QueryTooLargeException.builder(), 400, "QueryTooLargeException"),
      ApiCallTimeoutException.builder().message("t").build()
    ).foreach(t => assertEquals(out(t), Left((ErrorClass.QueryBound, "QUERY_BOUND_EXCEEDED"))))
    assert(!ErrorClass.QueryBound.retryable)
    assertEquals(
      out(err(TooManyRequestsException.builder(), 429, "TooManyRequestsException")).left.map(_._1),
      Left(ErrorClass.Throttling)
    )
    assertEquals(
      out(err(MalformedQueryException.builder(), 400, "MalformedQueryException")).left.map(_._1),
      Left(ErrorClass.Validation)
    )
  }

  test("results that are not a list of rows are UNEXPECTED_RESULT") {
    assertEquals(NeptuneDataQuery.rows(ujson.Str("x")).left.map(_.code), Left("UNEXPECTED_RESULT"))
    assertEquals(NeptuneDataQuery.rows(ujson.Null), Right(Vector.empty))
  }
}
