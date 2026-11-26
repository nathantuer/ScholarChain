package scholarchain.storage.testkit

import java.nio.charset.StandardCharsets
import scala.collection.mutable

import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.uri.S3Uri

/** A vertex of [[FakeGraph]]: label and single-cardinality properties (raw CSV strings). */
final case class FakeVertex(id: String, label: String, properties: Map[String, String])

/** An edge of [[FakeGraph]]. */
final case class FakeEdge(
    id: String,
    label: String,
    from: String,
    to: String,
    properties: Map[String, String]
)

/** A consistent copy of the fake graph for query handlers and assertions. */
final case class GraphSnapshot(vertices: Map[String, FakeVertex], edges: Map[String, FakeEdge])

/**
 * In-memory Neptune: [[GraphBulkLoader]] over Gremlin CSV read from an [[ObjectStore]], and
 * [[GraphQuery]] through registered handlers (STORAGE.md sections 3.1-3.3, 3.6).
 *
 * Documented semantics modelled:
 *   - `source` must be `s3://` (`s3a://` is not accepted `[V1]`) and acts as a key prefix: every
 *     object whose key starts with it is loaded, in byte-wise key order `[V1]`; vertex files before
 *     edge files within one request `[V1]`.
 *   - `failOnError = "TRUE"` stops at the first error, and data loaded before it persists `[V1]`.
 *   - Rows with an identical `~id` apply to one element `[V3]`. A single-cardinality property with
 *     a different value is replaced when `updateSingleCardinalityProperties = "TRUE"`, else
 *     `SINGLE_CARDINALITY_VIOLATION` `[V1]` `[V3]`. An empty cell is absent and never removes a
 *     value `[V3]`.
 *   - An edge endpoint that is not a vertex: `FROM_OR_TO_VERTEX_ARE_MISSING` `[V2]`.
 *
 * Design assumptions (`[U]`, section 14 items 1 and 20; checked later by `NeptuneIT`):
 *   - Reloading an existing `~id` with the same label, endpoints and values changes nothing; the
 *     fake counts such rows in `totalDuplicates`.
 *   - An existing edge `~id` with different `~from`, `~to` or label:
 *     `ID_ASSIGNED_TO_MULTIPLE_EDGES`. An existing vertex `~id` with a different label:
 *     `LABEL_CONFLICT` (fake-only code).
 *   - `totalRecords` is the number of data rows read (the service may count otherwise).
 *   - A source prefix with no object fails the load with the fake-only code `NO_SOURCE_FILES`.
 *
 * Status progression: each load is applied when it is submitted; [[FakeGraph.setPollsInProgress]]
 * makes the first `n` status reads report `LOAD_IN_PROGRESS`. [[FakeGraph.scriptStatus]] makes the
 * next load of a source end in a given status without applying any data (for the retryable and
 * failure statuses). An injected failure with `applied = true` on `startLoad` models the ambiguous
 * `StartLoaderJob`: the load exists and the caller gets the error.
 */
final class FakeGraph(objects: ObjectStore, val injector: FailureInjector = new FailureInjector)
    extends GraphBulkLoader
    with GraphQuery {

  private val vertices = mutable.Map.empty[String, FakeVertex]
  private val edges = mutable.Map.empty[String, FakeEdge]
  private val loads = mutable.LinkedHashMap.empty[String, (LoaderJobState, Int)]
  private val scripted = mutable.Map.empty[String, mutable.Queue[LoaderJobStatus]]
  private val handlers =
    mutable.Map.empty[
      String,
      (GraphSnapshot, ujson.Obj) => Either[StoreError, Vector[Map[String, ujson.Value]]]
    ]
  private var pollsInProgress = 0
  private var nextId = 0
  private var submitted = Vector.empty[LoaderRequest]

  /** Every request received by `startLoad`, in order (including ambiguous ones). */
  def requests: Vector[LoaderRequest] = synchronized(submitted)

  /** The first `n` status reads of each later load report `LOAD_IN_PROGRESS`. */
  def setPollsInProgress(n: Int): Unit = synchronized { pollsInProgress = n }

  /** The next load of `source` ends in `status` and applies nothing. */
  def scriptStatus(source: String, status: LoaderJobStatus): Unit = synchronized {
    scripted.getOrElseUpdate(source, mutable.Queue.empty).enqueue(status)
  }

  /** Registers the handler of one constant query text. */
  def registerQuery(text: String)(
      handler: (GraphSnapshot, ujson.Obj) => Either[StoreError, Vector[Map[String, ujson.Value]]]
  ): Unit = synchronized { handlers(text) = handler }

  def snapshot: GraphSnapshot = synchronized(GraphSnapshot(vertices.toMap, edges.toMap))

  /** Adds or replaces a vertex directly, without a load (offline fixtures, `RuntimeFixture`). */
  def seedVertex(v: FakeVertex): Unit = synchronized { vertices(v.id) = v }

  /** Adds or replaces an edge directly, without a load (offline fixtures, `RuntimeFixture`). */
  def seedEdge(e: FakeEdge): Unit = synchronized { edges(e.id) = e }

  override def startLoad(request: LoaderRequest): Either[StoreError, String] = synchronized {
    submitted :+= request
    if (!request.source.startsWith("s3://") || S3Uri.parse(request.source).isLeft)
      Left(StoreError.validation("INVALID_SOURCE", s"source '${request.source}' is not s3://"))
    else if (request.format != "csv")
      Left(StoreError.validation("INVALID_FORMAT", s"format '${request.format}' is not csv"))
    else {
      val injected = injector.next(FakeGraph.Ops.StartLoad)
      injected match {
        case Some(f) if !f.applied => Left(f.error)
        case _ =>
          nextId += 1
          val loadId = f"load-$nextId%04d"
          val state = scripted.get(request.source).filter(_.nonEmpty).map(_.dequeue()) match {
            case Some(st) => emptyState(loadId, request.source, st)
            case None => apply(loadId, request)
          }
          loads(loadId) = (state, pollsInProgress)
          injected.fold[Either[StoreError, String]](Right(loadId))(f => Left(f.error))
      }
    }
  }

  private def emptyState(loadId: String, source: String, st: LoaderJobStatus): LoaderJobState =
    LoaderJobState(loadId, st, Some(source), 0L, 0L, 0L, 0L, 0L, Vector.empty)

  private final class LoadFailure(val code: String, val message: String, val file: String)
      extends Exception(message)

  private def apply(loadId: String, request: LoaderRequest): LoaderJobState = {
    val loc = S3Uri.parse(request.source).toOption.get
    var records = 0L
    var duplicates = 0L
    def failed(code: String, msg: String, file: String) =
      LoaderJobState(
        loadId,
        LoaderJobStatus.Failed,
        Some(request.source),
        records,
        duplicates,
        if (code == "PARSING_ERROR") 1L else 0L,
        0L,
        if (code == "PARSING_ERROR") 0L else 1L,
        Vector(LoadErrorDetail(code, msg, file))
      )
    val listing = objects.listKeys(loc.bucket, loc.key, 1000)
    listing match {
      case Left(e) => failed("S3_ACCESS_DENIED_ERROR", e.message, request.source)
      case Right(l) if l.keys.isEmpty =>
        failed("NO_SOURCE_FILES", "no object under the source prefix", request.source)
      case Right(l) =>
        val files = l.keys.flatMap { k =>
          objects.get(loc.copy(key = k)).toOption.flatten.map { o =>
            k -> new String(o.bytes, StandardCharsets.UTF_8)
          }
        }
        val parsed = files.map((k, text) => (k, FakeGraph.parseCsv(text)))
        val ordered = parsed.sortBy((_, rows) => rows.headOption.exists(_.contains("~from")))
        val replace = request.updateSingleCardinalityProperties == "TRUE"
        try {
          ordered.foreach { (file, rows) =>
            if (rows.isEmpty) throw new LoadFailure("PARSING_ERROR", "empty file", file)
            rows match {
              case header +: data =>
                if (!header.contains("~id"))
                  throw new LoadFailure("PARSING_ERROR", "header has no ~id", file)
                val isEdge = header.contains("~from")
                data.foreach { row =>
                  if (row.size != header.size)
                    throw new LoadFailure("PARSING_ERROR", "column count differs", file)
                  records += 1
                  val cells = header.zip(row).toMap
                  val props = header
                    .zip(row)
                    .collect {
                      case (h, v) if !h.startsWith("~") && v.nonEmpty => h.takeWhile(_ != ':') -> v
                    }
                    .toMap
                  val id = cells("~id")
                  val label = cells.getOrElse("~label", "")
                  if (isEdge)
                    loadEdge(file, id, label, cells, props, replace, () => duplicates += 1)
                  else loadVertex(file, id, label, props, replace, () => duplicates += 1)
                }
              case _ => ()
            }
          }
          LoaderJobState(
            loadId,
            LoaderJobStatus.Completed,
            Some(request.source),
            records,
            duplicates,
            0L,
            0L,
            0L,
            Vector.empty
          )
        } catch {
          case f: LoadFailure => failed(f.code, f.message, f.file)
        }
    }
  }

  private def merge(
      file: String,
      id: String,
      old: Map[String, String],
      props: Map[String, String],
      replace: Boolean
  ): Map[String, String] = {
    props.foreach { (k, v) =>
      if (!replace && old.get(k).exists(_ != v))
        throw new LoadFailure(
          "SINGLE_CARDINALITY_VIOLATION",
          s"$id property $k already has a value",
          file
        )
    }
    old ++ props
  }

  private def loadVertex(
      file: String,
      id: String,
      label: String,
      props: Map[String, String],
      replace: Boolean,
      duplicate: () => Unit
  ): Unit =
    vertices.get(id) match {
      case None => vertices(id) = FakeVertex(id, label, props)
      case Some(v) if v.label != label =>
        throw new LoadFailure("LABEL_CONFLICT", s"vertex $id has label ${v.label}", file)
      case Some(v) =>
        if (props.forall((k, x) => v.properties.get(k).contains(x))) duplicate()
        vertices(id) = v.copy(properties = merge(file, id, v.properties, props, replace))
    }

  private def loadEdge(
      file: String,
      id: String,
      label: String,
      cells: Map[String, String],
      props: Map[String, String],
      replace: Boolean,
      duplicate: () => Unit
  ): Unit = {
    val from = cells.getOrElse("~from", "")
    val to = cells.getOrElse("~to", "")
    if (!vertices.contains(from) || !vertices.contains(to))
      throw new LoadFailure("FROM_OR_TO_VERTEX_ARE_MISSING", s"edge $id: $from -> $to", file)
    edges.get(id) match {
      case None => edges(id) = FakeEdge(id, label, from, to, props)
      case Some(e) if e.from != from || e.to != to || e.label != label =>
        throw new LoadFailure("ID_ASSIGNED_TO_MULTIPLE_EDGES", s"edge $id differs", file)
      case Some(e) =>
        if (props.forall((k, x) => e.properties.get(k).contains(x))) duplicate()
        edges(id) = e.copy(properties = merge(file, id, e.properties, props, replace))
    }
  }

  override def loadStatus(loadId: String, errorPage: Int): Either[StoreError, LoaderJobState] =
    synchronized {
      if (errorPage < 1) Left(StoreError.validation("INVALID_PAGE", "page must be at least 1"))
      else
        injector.next(FakeGraph.Ops.LoadStatus) match {
          case Some(f) => Left(f.error)
          case None =>
            loads.get(loadId) match {
              case None => Left(StoreError.missing("LOAD_NOT_FOUND", s"no load $loadId"))
              case Some((state, polls)) if polls > 0 =>
                loads(loadId) = (state, polls - 1)
                Right(state.copy(status = LoaderJobStatus.InProgress))
              case Some((state, _)) =>
                Right(if (errorPage == 1) state else state.copy(errors = Vector.empty))
            }
        }
    }

  override def listLoads(limit: Int): Either[StoreError, Vector[String]] = synchronized {
    if (limit < 1 || limit > 1024)
      Left(StoreError.validation("INVALID_LIMIT", s"limit $limit is outside 1..1024"))
    else
      injector.next(FakeGraph.Ops.ListLoads) match {
        case Some(f) => Left(f.error)
        case None => Right(loads.keys.toVector.reverse.take(limit))
      }
  }

  private def validParameter(v: ujson.Value): Boolean = v match {
    case ujson.Str(_) => true
    case ujson.Num(n) => n.isWhole
    case ujson.Arr(items) => items.forall(_.isInstanceOf[ujson.Str])
    case _ => false
  }

  override def query(
      text: String,
      parameters: ujson.Obj
  ): Either[StoreError, Vector[Map[String, ujson.Value]]] = synchronized {
    if (!parameters.value.values.forall(validParameter))
      Left(
        StoreError.validation(
          "INVALID_PARAMETER",
          "parameters are strings, integers or lists of strings"
        )
      )
    else
      injector.next(FakeGraph.Ops.Query) match {
        case Some(f) => Left(f.error)
        case None =>
          handlers.get(text) match {
            case None => Left(StoreError.validation("UNSUPPORTED_QUERY", "no handler for query"))
            case Some(h) => h(GraphSnapshot(vertices.toMap, edges.toMap), parameters)
          }
      }
  }
}

object FakeGraph {

  /** Operation names for [[FailureInjector]]. */
  object Ops {
    val StartLoad = "startLoad"
    val LoadStatus = "loadStatus"
    val ListLoads = "listLoads"
    val Query = "query"
  }

  /** A query-bound error (`QUERY_BOUND_EXCEEDED`, section 3.6), for injection. */
  def queryBound(code: String): StoreError =
    StoreError(ErrorClass.QueryBound, code, "query bound exceeded", Some(500))

  /**
   * RFC 4180 CSV (`\n` or `\r\n`, quoted fields with doubled quotes `[V3]`). A final line break is
   * optional; an empty line is skipped.
   */
  def parseCsv(text: String): Vector[Vector[String]] = {
    val rows = Vector.newBuilder[Vector[String]]
    var row = Vector.newBuilder[String]
    val field = new StringBuilder
    var inQuotes = false
    var rowHasData = false
    var i = 0
    def endField(): Unit = { row += field.toString; field.clear(); rowHasData = true }
    def endRow(): Unit = {
      if (rowHasData || field.nonEmpty) { endField(); rows += row.result() }
      row = Vector.newBuilder[String]; rowHasData = false
    }
    while (i < text.length) {
      val c = text.charAt(i)
      if (inQuotes) {
        if (c == '"' && i + 1 < text.length && text.charAt(i + 1) == '"') { field += '"'; i += 1 }
        else if (c == '"') inQuotes = false
        else field += c
      } else
        c match {
          case '"' => inQuotes = true; rowHasData = true
          case ',' => endField()
          case '\r' if i + 1 < text.length && text.charAt(i + 1) == '\n' => ()
          case '\n' => endRow()
          case other => field += other
        }
      i += 1
    }
    endRow()
    rows.result()
  }
}
