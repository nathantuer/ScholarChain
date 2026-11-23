package scholarchain.storage.ports

/**
 * Neptune loader status values (STORAGE.md section 3.2; values `[V2]`, classes the design's). An
 * unknown string is kept as [[LoaderJobStatus.Unknown]] with its raw value.
 */
enum LoaderJobStatus(val wire: String) {
  case NotStarted extends LoaderJobStatus("LOAD_NOT_STARTED")
  case InQueue extends LoaderJobStatus("LOAD_IN_QUEUE")
  case InProgress extends LoaderJobStatus("LOAD_IN_PROGRESS")
  case Completed extends LoaderJobStatus("LOAD_COMPLETED")
  case CommittedWithWriteConflicts extends LoaderJobStatus("LOAD_COMMITTED_W_WRITE_CONFLICTS")
  case DataDeadlock extends LoaderJobStatus("LOAD_DATA_DEADLOCK")
  case S3ReadError extends LoaderJobStatus("LOAD_S3_READ_ERROR")
  case Failed extends LoaderJobStatus("LOAD_FAILED")
  case FailedInvalidRequest extends LoaderJobStatus("LOAD_FAILED_INVALID_REQUEST")
  case S3AccessDenied extends LoaderJobStatus("LOAD_S3_ACCESS_DENIED_ERROR")
  case FeedModifiedOrDeleted
      extends LoaderJobStatus("LOAD_DATA_FAILED_DUE_TO_FEED_MODIFIED_OR_DELETED")
  case DependencyNotSatisfied
      extends LoaderJobStatus("LOAD_FAILED_BECAUSE_DEPENDENCY_NOT_SATISFIED")
  case CancelledByUser extends LoaderJobStatus("LOAD_CANCELLED_BY_USER")
  case CancelledDueToErrors extends LoaderJobStatus("LOAD_CANCELLED_DUE_TO_ERRORS")
  case UnexpectedError extends LoaderJobStatus("LOAD_UNEXPECTED_ERROR")
  case Unknown(raw: String) extends LoaderJobStatus(raw)
}

object LoaderJobStatus {

  /** Every known status, in section 3.2 order. */
  val Known: Vector[LoaderJobStatus] = Vector(
    NotStarted,
    InQueue,
    InProgress,
    Completed,
    CommittedWithWriteConflicts,
    DataDeadlock,
    S3ReadError,
    Failed,
    FailedInvalidRequest,
    S3AccessDenied,
    FeedModifiedOrDeleted,
    DependencyNotSatisfied,
    CancelledByUser,
    CancelledDueToErrors,
    UnexpectedError
  )

  def fromWire(s: String): LoaderJobStatus = Known.find(_.wire == s).getOrElse(Unknown(s))
}

/**
 * One `StartLoaderJob` request (section 3.1). `source` must be an `s3://` URI (the caller renders
 * it with `S3Uri.render`). Flags are the loader's string values (`"TRUE"`/`"FALSE"`).
 */
final case class LoaderRequest(
    source: String,
    format: String,
    iamRoleArn: String,
    region: String,
    mode: String,
    failOnError: String,
    parallelism: String,
    updateSingleCardinalityProperties: String,
    queueRequest: String
)

object LoaderRequest {

  /**
   * The section 3.1 parameters for one file: `csv`, `NEW`, fail on error, single values replaced.
   */
  def forFile(
      source: String,
      iamRoleArn: String,
      region: String,
      parallelism: String
  ): LoaderRequest =
    LoaderRequest(source, "csv", iamRoleArn, region, "NEW", "TRUE", parallelism, "TRUE", "TRUE")
}

/** One error detail of a load (section 3.2). */
final case class LoadErrorDetail(errorCode: String, errorMessage: String, fileName: String)

/** `GetLoaderJobStatus` response fields used by the loader (section 3.2 `[V2]`). */
final case class LoaderJobState(
    loadId: String,
    status: LoaderJobStatus,
    sourceUri: Option[String],
    totalRecords: Long,
    totalDuplicates: Long,
    parsingErrors: Long,
    datatypeMismatchErrors: Long,
    insertErrors: Long,
    errors: Vector[LoadErrorDetail]
)

/** Neptune bulk loader port (section 3.1, 3.2). */
trait GraphBulkLoader {

  /** `StartLoaderJob`: the load ID. An ambiguous outcome is `Left` with `NeptuneLoadAmbiguous`. */
  def startLoad(request: LoaderRequest): Either[StoreError, String]

  /** `GetLoaderJobStatus(details = true, errors = true, page, errorsPerPage = 10)`. */
  def loadStatus(loadId: String, errorPage: Int): Either[StoreError, LoaderJobState]

  /** `ListLoaderJobs`: the most recent load IDs, newest first, at most `limit` (1-1,024). */
  def listLoads(limit: Int): Either[StoreError, Vector[String]]
}

/**
 * openCypher query port (section 3.6): a constant query text and its parameters; the adapter
 * encodes the parameters as one canonical JSON line. Rows are column name to JSON value. Query
 * bounds are `Left` with class `QueryBound` (`QUERY_BOUND_EXCEEDED`), never retried.
 */
trait GraphQuery {
  def query(
      text: String,
      parameters: ujson.Obj
  ): Either[StoreError, Vector[Map[String, ujson.Value]]]
}
