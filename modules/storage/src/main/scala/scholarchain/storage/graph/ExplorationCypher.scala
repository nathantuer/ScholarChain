package scholarchain.storage.graph

import java.nio.charset.StandardCharsets
import java.util.Base64
import scala.util.Try

import scholarchain.core.ids.{IdEncoding, IdKind, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.storage.ports.StoreError
import scholarchain.storage.retry.ErrorClass

/** Direction of a neighbour expansion (`direction=out|in|both`); part of the query text. */
enum NeighbourDirection(val wire: String) {
  case Out extends NeighbourDirection("out")
  case In extends NeighbourDirection("in")
  case Both extends NeighbourDirection("both")
}

object NeighbourDirection {
  def fromWire(s: String): Either[StoreError, NeighbourDirection] =
    values
      .find(_.wire == s)
      .toRight(StoreError.validation("INVALID_DIRECTION", "direction must be out, in or both"))
}

/**
 * Page-size variants of the neighbour query (`limit=1..200`, README "GET
 * /v1/graph/nodes/{nodeId}/neighbors"): the text carries the literal `LIMIT variant + 1`, the
 * request is rounded up to the next variant and cut to the request in Scala; the extra row shows
 * that another page exists. The same rule as [[ResultLimit]] (section 3.6), with a 200 variant.
 */
enum NeighbourLimit(val value: Int) {
  case L10 extends NeighbourLimit(10)
  case L25 extends NeighbourLimit(25)
  case L50 extends NeighbourLimit(50)
  case L100 extends NeighbourLimit(100)
  case L200 extends NeighbourLimit(200)
}

object NeighbourLimit {
  val Max: Int = 200

  def forRequest(requested: Int): Either[StoreError, NeighbourLimit] =
    if (requested < 1 || requested > Max)
      Left(StoreError.validation("INVALID_LIMIT", s"limit $requested is outside 1..$Max"))
    else Right(values.find(_.value >= requested).get)
}

/** A node label of the graph and the ID kinds of its node IDs (CONTRACTS.md section 5.16). */
enum NodeLabel(val name: String, val kinds: Set[IdKind], val properties: Vector[String]) {
  case Researcher
      extends NodeLabel(
        "Researcher",
        StableIds.ResearcherKinds,
        Vector("displayName", "identityStatus", "mentionCount", "orcid")
      )
  case Work
      extends NodeLabel(
        "Work",
        StableIds.WorkKinds,
        Vector("title", "year", "teamSize", "sourceWorkCount")
      )
  case Topic extends NodeLabel("Topic", StableIds.TopicKinds, Vector("name"))
  case Venue extends NodeLabel("Venue", StableIds.VenueKinds, Vector("name", "venueType"))
  case Institution
      extends NodeLabel("Institution", StableIds.InstitutionKinds, Vector("name", "countryCode"))
}

object NodeLabel {

  /** The label of a node ID, from its ID kind; `None` for any other string. */
  def of(nodeId: String): Option[NodeLabel] =
    values.find(l => StableIds.validateAny(l.kinds, nodeId).isRight)
}

/** One node: its ID, label (from the ID kind) and the label's properties that are present. */
final case class GraphNodeRow(nodeId: String, label: NodeLabel, properties: Map[String, String])

/** One neighbour: its ID, label and the fewest hops at which it was reached (1..depth). */
final case class NeighbourNode(nodeId: String, label: NodeLabel, hops: Int)

/**
 * Graph exploration templates for `GET /v1/graph/nodes/{nodeId}` and `.../neighbors` (STORAGE.md
 * section 18.6; same rules as sections 3.6 and 17.3): constant texts, values only as parameters
 * (strings, integers, lists of strings) in one canonical JSON line, a `runId` filter on every
 * element, literal `LIMIT` in fixed variants, no `SKIP`, no `LIMIT $x`. Label, direction, depth and
 * page size are query text chosen from validated enumerations, never built from caller input.
 * Paging is keyset paging on the node ID (`id(n) > $after`), so a page never depends on `SKIP`.
 */
object ExplorationCypher {

  /** The edge types a neighbour expansion may follow (README allow-list). */
  val EdgeTypes: Vector[String] =
    Vector("AFFILIATED_WITH", "AUTHORED", "COAUTHORED_WITH", "HAS_TOPIC", "PUBLISHED_IN")

  private def nodeText(l: NodeLabel): String =
    s"MATCH (n:${l.name}) WHERE id(n) = $$nodeId AND n.runId = $$runId\n" +
      "RETURN id(n) AS nodeId" + l.properties.map(p => s", n.$p AS $p").mkString + "\n" +
      "LIMIT 1"

  /** G1 node lookup texts, one per label. */
  val NodeByLabel: Map[NodeLabel, String] = NodeLabel.values.map(l => l -> nodeText(l)).toMap

  /**
   * Most distinct nodes one intermediate hop of a neighbour expansion may reach (review MIN-5). A
   * hop that reaches more is refused with `QUERY_BOUND_EXCEEDED` (class `QueryBound`, never
   * retried) instead of being expanded further.
   */
  val FrontierCap: Int = 1000

  private def step(d: NeighbourDirection): String = d match {
    case NeighbourDirection.Out => "(m)-[e]->(n)"
    case NeighbourDirection.In => "(m)<-[e]-(n)"
    case NeighbourDirection.Both => "(m)-[e]-(n)"
  }

  /**
   * One hop of a breadth-first expansion: the distinct nodes one edge away from the frontier, not
   * seen at an earlier hop, after the keyset position. One relationship per row, never a
   * variable-length path, so the work is bounded by the edges of the frontier, not by the number of
   * paths (review MIN-5).
   */
  private def hopText(d: NeighbourDirection, limit: Int): String =
    s"MATCH ${step(d)}\n" +
      "WHERE id(m) IN $frontier AND m.runId = $runId AND n.runId = $runId\n" +
      "  AND type(e) IN $edgeTypes AND e.runId = $runId\n" +
      "  AND NOT id(n) IN $seen AND id(n) > $after\n" +
      "RETURN DISTINCT id(n) AS nodeId\n" +
      "ORDER BY nodeId\n" +
      s"LIMIT $limit"

  /** G2 last-hop texts, one per (direction, page-size variant): 15 constants, `LIMIT L + 1`. */
  val Neighbours: Map[(NeighbourDirection, NeighbourLimit), String] =
    (for {
      d <- NeighbourDirection.values.toVector
      l <- NeighbourLimit.values.toVector
    } yield (d, l) -> hopText(d, l.value + 1)).toMap

  /** G2 intermediate-hop texts, one per direction: 3 constants, `LIMIT FrontierCap + 1`. */
  val Frontier: Map[NeighbourDirection, String] =
    NeighbourDirection.values.toVector.map(d => d -> hopText(d, FrontierCap + 1)).toMap

  /** Every constant text of this object. */
  val All: Vector[String] =
    NodeLabel.values.toVector.map(NodeByLabel) ++
      (for {
        d <- NeighbourDirection.values.toVector
        l <- NeighbourLimit.values.toVector
      } yield Neighbours((d, l))) ++
      NeighbourDirection.values.toVector.map(Frontier)

  private def bad(code: String, msg: String) = Left(StoreError.validation(code, msg))

  private def checkRun(runId: String): Either[StoreError, String] =
    if (RunIds.isValid(runId)) Right(runId) else bad("INVALID_RUN_ID", "not a run ID")

  /** The label of a node ID; an ID of no graph node kind is `INVALID_NODE_ID`. */
  def labelOf(nodeId: String): Either[StoreError, NodeLabel] =
    NodeLabel.of(nodeId).toRight(StoreError.validation("INVALID_NODE_ID", "not a graph node ID"))

  def node(nodeId: String, runId: String): Either[StoreError, CypherCall] =
    for {
      l <- labelOf(nodeId)
      r <- checkRun(runId)
    } yield CypherCall(NodeByLabel(l), ujson.Obj("nodeId" -> nodeId, "runId" -> r))

  /** A validated neighbour request (every bound checked). */
  final case class NeighbourQuery(
      nodeId: String,
      runId: String,
      direction: NeighbourDirection,
      depth: HopBound,
      limit: Int,
      variant: NeighbourLimit,
      edgeTypes: Vector[String]
  )

  /**
   * Validates a neighbour request: node ID of a graph node kind, run ID, `direction` out/in/both,
   * `depth` 1..3 (`INVALID_DEPTH`), `limit` 1..200 (`INVALID_LIMIT`), 1..5 edge types from
   * [[EdgeTypes]] (`INVALID_EDGE_TYPE`; sorted and distinct).
   */
  def neighbourQuery(
      nodeId: String,
      runId: String,
      direction: String,
      depth: Int,
      limit: Int,
      edgeTypes: Vector[String]
  ): Either[StoreError, NeighbourQuery] =
    for {
      _ <- labelOf(nodeId)
      r <- checkRun(runId)
      d <- NeighbourDirection.fromWire(direction)
      h <- HopBound
        .of(depth)
        .left
        .map(_ => StoreError.validation("INVALID_DEPTH", s"depth $depth is outside 1..3"))
      v <- NeighbourLimit.forRequest(limit)
      ts <-
        if (edgeTypes.isEmpty) bad("INVALID_EDGE_TYPE", "at least one edge type is required")
        else if (edgeTypes.exists(t => !EdgeTypes.contains(t)))
          bad("INVALID_EDGE_TYPE", s"edge types must be from ${EdgeTypes.mkString(", ")}")
        else Right(IdEncoding.sortedDistinct(edgeTypes))
    } yield NeighbourQuery(nodeId, r, d, h, limit, v, ts)

  private def hopCall(
      text: String,
      q: NeighbourQuery,
      frontier: Vector[String],
      seen: Vector[String],
      after: Option[String]
  ): CypherCall = {
    def arr(xs: Vector[String]) = ujson.Arr.from(IdEncoding.sortedDistinct(xs).map(ujson.Str(_)))
    CypherCall(
      text,
      ujson.Obj(
        "after" -> after.getOrElse(""),
        "edgeTypes" -> arr(q.edgeTypes),
        "frontier" -> arr(frontier),
        "runId" -> q.runId,
        "seen" -> arr(seen)
      )
    )
  }

  /**
   * An intermediate hop (1..depth-1): every new node one edge from `frontier`, at most
   * [[FrontierCap]] + 1 rows (one more than the cap shows that the cap was exceeded).
   */
  def frontierCall(q: NeighbourQuery, frontier: Vector[String], seen: Vector[String]): CypherCall =
    hopCall(Frontier(q.direction), q, frontier, seen, None)

  /** The last hop (`depth`): the first `variant + 1` new nodes after the keyset position. */
  def lastHopCall(
      q: NeighbourQuery,
      frontier: Vector[String],
      seen: Vector[String],
      after: Option[String]
  ): CypherCall =
    hopCall(Neighbours((q.direction, q.variant)), q, frontier, seen, after)

  /** The typed refusal of a hop that reached more than [[FrontierCap]] nodes (review MIN-5). */
  val FanOutExceeded: StoreError =
    StoreError(
      ErrorClass.QueryBound,
      "QUERY_BOUND_EXCEEDED",
      s"a neighbour hop reached more than $FrontierCap nodes; use a smaller depth or fewer edge types"
    )

  // Decoders.

  type Row = Map[String, ujson.Value]

  private def corrupt(msg: String): StoreError =
    StoreError(ErrorClass.Validation, "UNEXPECTED_RESULT", msg)

  private def cell(v: ujson.Value): Either[StoreError, Option[String]] = v match {
    case ujson.Null => Right(None)
    case ujson.Str(s) => Right(Some(s))
    case ujson.Num(n) if n.isWhole => Right(Some(n.toLong.toString))
    case ujson.Bool(b) => Right(Some(b.toString))
    case _ => Left(corrupt("a property column is not a string, integer or boolean"))
  }

  /** G1: the node, or `None`; its ID must be the requested one. */
  def decodeNode(rows: Vector[Row], nodeId: String): Either[StoreError, Option[GraphNodeRow]] =
    rows match {
      case Vector() => Right(None)
      case Vector(r) =>
        for {
          id <- r.get("nodeId") match {
            case Some(ujson.Str(s)) if s == nodeId => Right(s)
            case _ => Left(corrupt("nodeId column is missing or names another node"))
          }
          l <- labelOf(id).left.map(_ => corrupt("the node ID has no node label"))
          props <- l.properties.foldLeft[Either[StoreError, Map[String, String]]](
            Right(Map.empty)
          ) { (acc, p) =>
            acc.flatMap(m => cell(r.getOrElse(p, ujson.Null)).map(_.fold(m)(v => m + (p -> v))))
          }
        } yield Some(GraphNodeRow(id, l, props))
      case _ => Left(corrupt("a node lookup returned more than one row"))
    }

  /**
   * One hop's rows: node IDs of a graph node kind, in strictly increasing byte order, after
   * `after`, none of them in `seen`, at most `maxRows` rows (the query's literal `LIMIT`).
   */
  def decodeHop(
      rows: Vector[Row],
      maxRows: Int,
      seen: Set[String],
      after: Option[String]
  ): Either[StoreError, Vector[String]] = {
    val decoded = rows.foldLeft[Either[StoreError, Vector[String]]](Right(Vector.empty)) {
      (acc, r) =>
        acc.flatMap { v =>
          r.get("nodeId") match {
            case Some(ujson.Str(id)) if NodeLabel.of(id).isDefined => Right(v :+ id)
            case _ => Left(corrupt("a neighbour row is malformed"))
          }
        }
    }
    decoded.flatMap { ids =>
      val ordered = ids.zip(ids.drop(1)).forall((a, b) => IdEncoding.compareUtf8(a, b) < 0)
      val afterOk = after.forall(a => ids.forall(i => IdEncoding.compareUtf8(i, a) > 0))
      if (ids.size > maxRows) Left(corrupt("more rows than the query's LIMIT"))
      else if (!ordered || !afterOk || ids.exists(seen.contains))
        Left(corrupt("neighbour rows are not in keyset order or repeat a seen node"))
      else Right(ids)
    }
  }

  /**
   * G2 page rows (assembled from the hops): distinct node IDs in strictly increasing byte order
   * after `after`, hops in 1..depth. At most `variant + 1` rows; the caller cuts to its limit.
   */
  def decodeNeighbours(
      rows: Vector[Row],
      q: NeighbourQuery,
      after: Option[String]
  ): Either[StoreError, Vector[NeighbourNode]] = {
    val decoded = rows.foldLeft[Either[StoreError, Vector[NeighbourNode]]](Right(Vector.empty)) {
      (acc, r) =>
        acc.flatMap { v =>
          (r.get("nodeId"), r.get("hops")) match {
            case (Some(ujson.Str(id)), Some(ujson.Num(h)))
                if h.isWhole && h >= 1 && h <= q.depth.value =>
              labelOf(id).left
                .map(_ => corrupt("a neighbour ID has no node label"))
                .map(l => v :+ NeighbourNode(id, l, h.toInt))
            case _ => Left(corrupt("a neighbour row is malformed"))
          }
        }
    }
    decoded.flatMap { ns =>
      val ids = ns.map(_.nodeId)
      val ordered = ids.zip(ids.drop(1)).forall((a, b) => IdEncoding.compareUtf8(a, b) < 0)
      val afterOk = after.forall(a => ids.forall(i => IdEncoding.compareUtf8(i, a) > 0))
      if (ns.size > q.variant.value + 1) Left(corrupt("more rows than the query's LIMIT"))
      else if (!ordered || !afterOk || ids.contains(q.nodeId))
        Left(corrupt("neighbour rows are not in keyset order"))
      else Right(ns)
    }
  }
}

/**
 * The opaque neighbour cursor (STORAGE.md section 18.6): `gnc1.<payload>.<check>`, where `payload`
 * is the base64url (no padding) of the canonical JSON line of `{after, depth, direction, edgeTypes,
 * nodeId, runId, v}` and `check` the first 32 hex characters of SHA-256 over the tag and the
 * payload. Deterministic (equal inputs give equal cursors). Any change to the text, a wrong check,
 * a non-canonical payload, or a cursor of another request (node, run, direction, depth or edge
 * types) is `INVALID_CURSOR`, never an exception. The check is tamper-evident, not authenticated: a
 * forged cursor can only move the keyset position, because every bound is taken from the validated
 * request, never from the cursor.
 */
object NeighbourCursor {

  val Prefix: String = "gnc1"
  val Tag: String = "scholarchain/graph-neighbour-cursor-v1"
  val MaxLength: Int = 4096

  private def check(payload: String): String =
    IdEncoding.sha256Hex(s"$Tag\n$payload".getBytes(StandardCharsets.UTF_8)).take(32)

  private def fields(q: ExplorationCypher.NeighbourQuery, after: String): ujson.Obj =
    ujson.Obj(
      "after" -> after,
      "depth" -> ujson.Num(q.depth.value.toDouble),
      "direction" -> q.direction.wire,
      "edgeTypes" -> ujson.Arr.from(q.edgeTypes.map(ujson.Str(_))),
      "nodeId" -> q.nodeId,
      "runId" -> q.runId,
      "v" -> ujson.Num(1)
    )

  def encode(q: ExplorationCypher.NeighbourQuery, after: String): String = {
    val json = Json.canonicalLine[ujson.Value](fields(q, after))
    val payload =
      Base64.getUrlEncoder.withoutPadding.encodeToString(json.getBytes(StandardCharsets.UTF_8))
    s"$Prefix.$payload.${check(payload)}"
  }

  private def invalid(msg: String): StoreError = StoreError.validation("INVALID_CURSOR", msg)

  /** The keyset position of `cursor` for request `q`. */
  def decode(q: ExplorationCypher.NeighbourQuery, cursor: String): Either[StoreError, String] =
    if (cursor.length > MaxLength) Left(invalid("the cursor is too long"))
    else
      cursor.split("\\.", -1) match {
        case Array(Prefix, payload, c) if c == check(payload) =>
          val decoded = Try(
            new String(Base64.getUrlDecoder.decode(payload), StandardCharsets.UTF_8)
          ).toOption
          val after = for {
            json <- decoded
            v <- Try(ujson.read(json)).toOption
            a <- v.objOpt.flatMap(_.get("after")).flatMap(_.strOpt)
            if NodeLabel.of(a).isDefined
            if Json.canonicalLine[ujson.Value](v) == json
            if encode(q, a) == cursor
          } yield a
          after.toRight(invalid("the cursor is malformed or belongs to another request"))
        case _ => Left(invalid("the cursor is malformed"))
      }
}
