package scholarchain.services.app

import scholarchain.services.http.{ErrorCatalog, FieldIssue, PathSegment, Reply, RequestContext}
import scholarchain.services.resilience.GuardedReads
import scholarchain.storage.graph.{ExplorationCypher, NeighbourCursor}
import scholarchain.storage.ports.StoreError
import scholarchain.storage.runtime.NodeLookup

/**
 * The Graph exploration API (README "GET /v1/graph/nodes/{nodeId}/neighbors"; SERVICES.md section
 * 2) over the active graph run. Routes stay thin: every bound and the traversal itself belong to
 * storage's `GraphExploration` (STORAGE.md section 18.6: `depth` 1..3, `limit` 1..200, 1..5 edge
 * types from the allow-list, a direction, a breadth-first expansion with a frontier cap and keyset
 * cursor). This use case parses the query string, validates every bound with storage's own
 * validators before any store call (so a malformed request is 400 even for an unknown node), checks
 * the node (404), then reads one page.
 */
final class GraphApi(stores: ServiceStores, reads: GuardedReads, graphRunId: String) {

  private def read[A](op: => Either[StoreError, A]): Either[Reply, A] =
    reads.call(op).left.map(f => Reply.Error(ErrorMapping.read(f)))

  private def refusal(e: StoreError): Reply =
    if (ErrorMapping.ReadRefusals.contains(e.code)) Reply.error(e.code)
    else Reply.error("INTERNAL_ERROR")

  private def nodeId(ctx: RequestContext): Either[Reply, String] =
    ctx.params
      .get("nodeId")
      .toRight(Reply.error("INVALID_NODE_ID"))
      .flatMap(id => ExplorationCypher.labelOf(id).left.map(refusal).map(_ => id))

  private def found(id: String): Either[Reply, scholarchain.storage.graph.GraphNodeRow] =
    read(stores.exploration.node(id, graphRunId)).flatMap {
      case NodeLookup.Found(n) => Right(n)
      case NodeLookup.NotFound(_) => Left(Reply.error("NODE_NOT_FOUND"))
    }

  /** `GET /v1/graph/nodes/{nodeId}`. */
  def node(ctx: RequestContext): Reply =
    (for {
      id <- nodeId(ctx)
      n <- found(id)
    } yield ujson.Obj(
      "nodeId" -> n.nodeId,
      "label" -> n.label.name,
      "properties" -> ujson.Obj.from(n.properties.toVector.sortBy(_._1).map((k, v) => k -> v)),
      "graphRunId" -> graphRunId,
      "links" -> ujson.Obj("neighbors" -> s"${GraphApi.nodePath(n.nodeId)}/neighbors")
    )).fold(identity, Reply.Json(200, _))

  /** `GET /v1/graph/nodes/{nodeId}/neighbors`. */
  def neighbors(ctx: RequestContext): Reply =
    (for {
      id <- nodeId(ctx)
      p <- GraphApi.params(ctx.query)
      q <- ExplorationCypher
        .neighbourQuery(id, graphRunId, p.direction, p.depth, p.limit, p.edgeTypes)
        .left
        .map(refusal)
      _ <- p.cursor.fold(Right(()))(c =>
        NeighbourCursor.decode(q, c).left.map(refusal).map(_ => ())
      )
      _ <- found(id)
      page <- read(
        stores.exploration
          .neighbours(id, graphRunId, p.direction, p.depth, p.limit, p.edgeTypes, p.cursor)
      )
    } yield {
      val body = ujson.Obj(
        "nodeId" -> id,
        "graphRunId" -> graphRunId,
        "direction" -> q.direction.wire,
        "depth" -> q.depth.value,
        "limit" -> q.limit,
        "edgeTypes" -> ujson.Arr.from(q.edgeTypes.map(ujson.Str(_))),
        "neighbors" -> ujson.Arr.from(page.nodes.map { n =>
          ujson.Obj("nodeId" -> n.nodeId, "label" -> n.label.name, "hops" -> n.hops)
        }),
        "nextCursor" -> page.nextCursor.fold(ujson.Null)(ujson.Str(_))
      )
      body("links") = ujson.Obj(
        "node" -> GraphApi.nodePath(id),
        "next" -> page.nextCursor.fold(ujson.Null)(c => ujson.Str(GraphApi.nextPath(id, q, c)))
      )
      body
    }).fold(identity, Reply.Json(200, _))
}

object GraphApi {

  /** The parsed neighbour parameters (bounds are checked by storage's validator). */
  final case class Params(
      direction: String,
      depth: Int,
      limit: Int,
      edgeTypes: Vector[String],
      cursor: Option[String]
  )

  val DefaultDirection: String = "both"
  val DefaultDepth: Int = 1
  val DefaultLimit: Int = 25

  /** The accepted query parameters; any other name is 400 `INVALID_QUERY_PARAMETER`. */
  val Names: Vector[String] = Vector("direction", "depth", "limit", "edgeTypes", "cursor")

  private def bad(code: String, field: String): Reply =
    Reply.Error(ErrorCatalog(code, Vector(FieldIssue(field))))

  private val Digits = "^[0-9]{1,4}$".r

  /**
   * Parameters from the query string. Defaults: `direction=both`, `depth=1`, `limit=25`, every
   * allow-listed edge type. A malformed query string, an unknown name (the name is not echoed: the
   * field is `query`) or a repeated name is `INVALID_QUERY_PARAMETER`; a non-integer depth or limit
   * is `INVALID_DEPTH` or `INVALID_LIMIT`; `edgeTypes` is a comma-separated list.
   */
  def params(query: Option[Map[String, Vector[String]]]): Either[Reply, Params] =
    query match {
      case None => Left(bad("INVALID_QUERY_PARAMETER", "query"))
      case Some(m) =>
        val unknown = m.keySet.exists(k => !Names.contains(k))
        val repeated = Names.find(n => m.get(n).exists(_.size > 1))
        def one(n: String): Option[String] = m.get(n).flatMap(_.headOption)
        if (unknown) Left(bad("INVALID_QUERY_PARAMETER", "query"))
        else
          repeated match {
            case Some(n) => Left(bad("INVALID_QUERY_PARAMETER", n))
            case None =>
              def int(n: String, default: Int, code: String): Either[Reply, Int] =
                one(n) match {
                  case None => Right(default)
                  case Some(Digits()) => Right(one(n).get.toInt)
                  case Some(_) => Left(Reply.error(code))
                }
              for {
                depth <- int("depth", DefaultDepth, "INVALID_DEPTH")
                limit <- int("limit", DefaultLimit, "INVALID_LIMIT")
              } yield Params(
                one("direction").getOrElse(DefaultDirection),
                depth,
                limit,
                one("edgeTypes").fold(ExplorationCypher.EdgeTypes)(_.split(",", -1).toVector),
                one("cursor")
              )
          }
    }

  /** The path of a node: its ID as one percent-encoded segment (a Work ID may contain `/`). */
  def nodePath(id: String): String = s"/v1/graph/nodes/${PathSegment.encode(id)}"

  /** The path of the next page: the same validated request with the cursor. */
  def nextPath(id: String, q: ExplorationCypher.NeighbourQuery, cursor: String): String =
    s"${nodePath(id)}/neighbors?direction=${q.direction.wire}&depth=${q.depth.value}" +
      s"&limit=${q.limit}&edgeTypes=${q.edgeTypes.mkString(",")}&cursor=$cursor"
}
