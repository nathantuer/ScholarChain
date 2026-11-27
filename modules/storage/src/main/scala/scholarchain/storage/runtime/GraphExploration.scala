package scholarchain.storage.runtime

import scholarchain.core.ids.IdEncoding
import scholarchain.storage.graph.{
  CypherQueries,
  ExplorationCypher,
  GraphNodeRow,
  NeighbourCursor,
  NeighbourNode
}
import scholarchain.storage.ports.{GraphQuery, StoreError}

/** Outcome of a node lookup: the node, or a typed not-found. */
enum NodeLookup {
  case Found(node: GraphNodeRow)
  case NotFound(nodeId: String)
}

/** One neighbour page: at most `limit` nodes in node-ID order, and the cursor of the next page. */
final case class NeighbourPage(nodes: Vector[NeighbourNode], nextCursor: Option[String])

/**
 * Bounded graph reads for the Graph exploration API (STORAGE.md section 18.6): node lookup (G1) and
 * cursored neighbours (G2) of the graph run `runId` (the active run, `ActiveGraphRun`). Every bound
 * is validated before the first call. Service query bounds (`QUERY_BOUND_EXCEEDED`, section 3.6)
 * come back as the adapter's typed error, never retried.
 */
final class GraphExploration(graph: GraphQuery) {

  /** The node `nodeId` of the run (`INVALID_NODE_ID` for an ID of no graph node kind). */
  def node(nodeId: String, runId: String): Either[StoreError, NodeLookup] =
    for {
      call <- ExplorationCypher.node(nodeId, runId)
      rows <- CypherQueries.run(graph, call)
      row <- ExplorationCypher.decodeNode(rows, nodeId)
    } yield row.fold(NodeLookup.NotFound(nodeId))(NodeLookup.Found(_))

  /**
   * The intermediate hops 1..depth-1 of a breadth-first expansion: the nodes found with their hop,
   * the last frontier and every node seen (start included). Stops early when a frontier is empty. A
   * hop that reaches more than `ExplorationCypher.FrontierCap` nodes is
   * `ExplorationCypher.FanOutExceeded`, and no further query is sent.
   */
  private def intermediate(
      q: ExplorationCypher.NeighbourQuery
  ): Either[StoreError, (Vector[(String, Int)], Vector[String], Vector[String])] = {
    def loop(
        hop: Int,
        frontier: Vector[String],
        seen: Vector[String],
        found: Vector[(String, Int)]
    ): Either[StoreError, (Vector[(String, Int)], Vector[String], Vector[String])] =
      if (hop >= q.depth.value || frontier.isEmpty) Right((found, frontier, seen))
      else
        CypherQueries
          .run(graph, ExplorationCypher.frontierCall(q, frontier, seen))
          .flatMap(rows =>
            ExplorationCypher.decodeHop(rows, ExplorationCypher.FrontierCap + 1, seen.toSet, None)
          )
          .flatMap { ids =>
            if (ids.size > ExplorationCypher.FrontierCap) Left(ExplorationCypher.FanOutExceeded)
            else loop(hop + 1, ids, seen ++ ids, found ++ ids.map(_ -> hop))
          }
    loop(1, Vector(q.nodeId), Vector(q.nodeId), Vector.empty)
  }

  /**
   * One page of the nodes reachable from `nodeId` in 1..`depth` hops over `edgeTypes` in
   * `direction`, each with its fewest hops, in node-ID order after `cursor`. `nextCursor` is set
   * exactly when another page exists. An unknown start node gives an empty page (the service checks
   * the node with [[node]] for its 404).
   *
   * Work bound (review MIN-5): at most `depth` one-hop queries, never a variable-length pattern.
   * Hops 1..depth-1 read every new node (at most `FrontierCap`, else `QUERY_BOUND_EXCEEDED`); the
   * last hop reads at most `variant + 1` new nodes after the keyset position. The page is the
   * byte-wise first `variant + 1` of the earlier hops' nodes after the position and the last hop's
   * rows, which are disjoint (the last hop excludes every seen node).
   */
  def neighbours(
      nodeId: String,
      runId: String,
      direction: String,
      depth: Int,
      limit: Int,
      edgeTypes: Vector[String],
      cursor: Option[String]
  ): Either[StoreError, NeighbourPage] =
    for {
      q <- ExplorationCypher.neighbourQuery(nodeId, runId, direction, depth, limit, edgeTypes)
      after <- cursor match {
        case None => Right(None)
        case Some(c) => NeighbourCursor.decode(q, c).map(Some(_))
      }
      levels <- intermediate(q)
      (found, frontier, seen) = levels
      last <-
        if (frontier.isEmpty) Right(Vector.empty)
        else
          CypherQueries
            .run(graph, ExplorationCypher.lastHopCall(q, frontier, seen, after))
            .flatMap(rows =>
              ExplorationCypher.decodeHop(rows, q.variant.value + 1, seen.toSet, after)
            )
      earlier = found.filter((id, _) => after.forall(a => IdEncoding.compareUtf8(id, a) > 0))
      merged = (earlier ++ last.map(_ -> q.depth.value))
        .sortWith((a, b) => IdEncoding.compareUtf8(a._1, b._1) < 0)
        .take(q.variant.value + 1)
      rows = merged.map((id, h) =>
        Map[String, ujson.Value]("nodeId" -> ujson.Str(id), "hops" -> ujson.Num(h.toDouble))
      )
      ns <- ExplorationCypher.decodeNeighbours(rows, q, after)
    } yield {
      val page = ns.take(q.limit)
      val next =
        Option.when(ns.size > q.limit)(NeighbourCursor.encode(q, page.last.nodeId))
      NeighbourPage(page, next)
    }
}
