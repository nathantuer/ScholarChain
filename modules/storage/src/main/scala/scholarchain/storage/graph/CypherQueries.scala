package scholarchain.storage.graph

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.TimeWindow
import scholarchain.storage.ports.{GraphQuery, StoreError}
import scholarchain.storage.retry.ErrorClass

/** Q1 result-size variants (section 3.6): a requested limit is rounded up to the next variant. */
enum ResultLimit(val value: Int) {
  case L10 extends ResultLimit(10)
  case L25 extends ResultLimit(25)
  case L50 extends ResultLimit(50)
  case L100 extends ResultLimit(100)
}

object ResultLimit {

  /** The smallest variant >= `requested` (1-100); above 100 or below 1 is refused. */
  def forRequest(requested: Int): Either[StoreError, ResultLimit] =
    if (requested < 1 || requested > 100)
      Left(StoreError.validation("INVALID_LIMIT", s"limit $requested is outside 1..100"))
    else Right(values.find(_.value >= requested).get)
}

/** Q3 hop-bound variants (section 3.6); above 3 is refused at runtime. */
enum HopBound(val value: Int) {
  case H1 extends HopBound(1)
  case H2 extends HopBound(2)
  case H3 extends HopBound(3)
}

object HopBound {
  def of(h: Int): Either[StoreError, HopBound] =
    values
      .find(_.value == h)
      .toRight(StoreError.validation("INVALID_HOPS", s"hop bound $h is outside 1..3"))
}

/** A constant query text and its parameters, ready for [[GraphQuery.query]]. */
final case class CypherCall(text: String, parameters: ujson.Obj) {

  /** The `parameters` field of `ExecuteOpenCypherQuery`: one canonical JSON line `[V4]`. */
  def parametersJson: String = CypherQueries.encodeParameters(parameters)
}

/** Q1 row. */
final case class NeighbourRow(
    coauthorId: String,
    displayName: Option[String],
    edgeId: String,
    coauthorEdgeId: String,
    jointPublicationCount: Long,
    firstYear: Long,
    lastYear: Long
)

/** Q2 row. */
final case class PairEdgeRow(
    edgeId: String,
    coauthorEdgeId: String,
    jointPublicationCount: Long,
    firstYear: Long,
    lastYear: Long,
    supportingWorkIds: Vector[String],
    supportingWorksRef: Option[String]
)

/** Q3 row: the researcher and edge IDs of the path, and its length. */
final case class PathRow(researcherIds: Vector[String], edgeIds: Vector[String], hops: Int)

/** Q4 row. */
final case class ResearcherRow(
    researcherId: String,
    displayName: Option[String],
    identityStatus: Option[String],
    mentionCount: Option[Long],
    orcid: Option[String]
)

/** Q5 row. */
final case class WorkRow(workId: String, title: Option[String], year: Option[Long])

/**
 * Parameterized openCypher queries (STORAGE.md section 3.6). Every text is a constant; values are
 * passed only as parameters, encoded as one canonical JSON line with core `Json.canonicalLine`
 * `[V4]`. Every query filters by `runId` and has a literal `LIMIT`; there is no `LIMIT $x` and no
 * `SKIP` (`[V5]`: non-static `SKIP`/`LIMIT` values are not supported, and whether a parameter is
 * static is `[U]`). Labels and hop bounds are query text, chosen from validated enumerations, never
 * by string building from caller input.
 */
object CypherQueries {

  // Per-label element counts (section 3.2 success check). Directed edge patterns: each edge once.
  val CountResearcher: String =
    "MATCH (n:Researcher) WHERE n.runId = $runId RETURN count(n) AS c"
  val CountWork: String = "MATCH (n:Work) WHERE n.runId = $runId RETURN count(n) AS c"
  val CountTopic: String = "MATCH (n:Topic) WHERE n.runId = $runId RETURN count(n) AS c"
  val CountVenue: String = "MATCH (n:Venue) WHERE n.runId = $runId RETURN count(n) AS c"
  val CountInstitution: String =
    "MATCH (n:Institution) WHERE n.runId = $runId RETURN count(n) AS c"
  val CountAuthored: String =
    "MATCH ()-[e:AUTHORED]->() WHERE e.runId = $runId RETURN count(e) AS c"
  val CountCoauthoredWith: String =
    "MATCH ()-[e:COAUTHORED_WITH]->() WHERE e.runId = $runId RETURN count(e) AS c"
  val CountHasTopic: String =
    "MATCH ()-[e:HAS_TOPIC]->() WHERE e.runId = $runId RETURN count(e) AS c"
  val CountAffiliatedWith: String =
    "MATCH ()-[e:AFFILIATED_WITH]->() WHERE e.runId = $runId RETURN count(e) AS c"
  val CountPublishedIn: String =
    "MATCH ()-[e:PUBLISHED_IN]->() WHERE e.runId = $runId RETURN count(e) AS c"

  /** The count text of each loaded label. */
  val CountByLabel: Map[String, String] = Map(
    "Researcher" -> CountResearcher,
    "Work" -> CountWork,
    "Topic" -> CountTopic,
    "Venue" -> CountVenue,
    "Institution" -> CountInstitution,
    "AUTHORED" -> CountAuthored,
    "COAUTHORED_WITH" -> CountCoauthoredWith,
    "HAS_TOPIC" -> CountHasTopic,
    "AFFILIATED_WITH" -> CountAffiliatedWith,
    "PUBLISHED_IN" -> CountPublishedIn
  )

  private def q1(limit: Int): String =
    "MATCH (r:Researcher)-[e:COAUTHORED_WITH]-(n:Researcher)\n" +
      "WHERE id(r) = $researcherId AND e.windowLabel = $windowLabel AND e.runId = $runId\n" +
      "RETURN id(n) AS coauthorId, n.displayName AS displayName, id(e) AS edgeId,\n" +
      "       e.coauthorEdgeId AS coauthorEdgeId, e.jointPublicationCount AS jointPublicationCount,\n" +
      "       e.firstCollaborationYear AS firstYear, e.lastCollaborationYear AS lastYear\n" +
      "ORDER BY jointPublicationCount DESC, coauthorId ASC\n" +
      s"LIMIT $limit"

  /** Q1 texts, one per [[ResultLimit]] (the literal differs, nothing else). */
  val Q1: Map[ResultLimit, String] = ResultLimit.values.map(l => l -> q1(l.value)).toMap

  val Q2: String =
    "MATCH (a:Researcher)-[e:COAUTHORED_WITH]-(b:Researcher)\n" +
      "WHERE id(a) = $researcherA AND id(b) = $researcherB\n" +
      "  AND e.windowLabel = $windowLabel AND e.runId = $runId\n" +
      "RETURN id(e) AS edgeId, e.coauthorEdgeId AS coauthorEdgeId,\n" +
      "       e.jointPublicationCount AS jointPublicationCount,\n" +
      "       e.firstCollaborationYear AS firstYear, e.lastCollaborationYear AS lastYear,\n" +
      "       e.supportingWorkIds AS supportingWorkIds, e.supportingWorksRef AS supportingWorksRef\n" +
      "LIMIT 2"

  private def q3(h: Int): String =
    s"MATCH p = (a:Researcher)-[es:COAUTHORED_WITH*1..$h]-(b:Researcher)\n" +
      "WHERE id(a) = $sourceId AND id(b) = $targetId\n" +
      "  AND all(e IN es WHERE e.windowLabel = $windowLabel AND e.runId = $runId)\n" +
      "RETURN [n IN nodes(p) | id(n)] AS researcherIds, [e IN relationships(p) | id(e)] AS edgeIds,\n" +
      "       length(p) AS hops\n" +
      "ORDER BY hops ASC, researcherIds ASC, edgeIds ASC\n" +
      "LIMIT 1"

  /** Q3 texts, one per [[HopBound]] (only `*1..H` differs). */
  val Q3: Map[HopBound, String] = HopBound.values.map(h => h -> q3(h.value)).toMap

  val Q4: String =
    "MATCH (r:Researcher) WHERE id(r) = $researcherId AND r.runId = $runId\n" +
      "RETURN id(r) AS researcherId, r.displayName AS displayName, r.identityStatus AS identityStatus,\n" +
      "       r.mentionCount AS mentionCount, r.orcid AS orcid\n" +
      "LIMIT 1"

  val Q5: String =
    "MATCH (a:Researcher)-[:AUTHORED]->(w:Work)<-[:AUTHORED]-(b:Researcher)\n" +
      "WHERE id(a) = $researcherA AND id(b) = $researcherB AND id(w) IN $workIds AND w.runId = $runId\n" +
      "RETURN DISTINCT id(w) AS workId, w.title AS title, w.year AS year\n" +
      "ORDER BY workId\n" +
      "LIMIT 20"

  /** Q5 bound: at most 20 work IDs (the edge's list bound, SPARK.md section 8a.3). */
  val MaxWorkIds: Int = 20

  /** Every constant text (the count texts, Q1-Q5 with every variant). */
  val All: Vector[String] =
    CountByLabel.values.toVector.sorted ++ ResultLimit.values.map(Q1) ++ Vector(Q2) ++
      HopBound.values.map(Q3) ++ Vector(Q4, Q5)

  /** The `parameters` string: one canonical JSON line (sorted keys, no whitespace, UTF-8). */
  def encodeParameters(p: ujson.Obj): String = Json.canonicalLine[ujson.Value](p)

  private def bad(code: String, msg: String) = Left(StoreError.validation(code, msg))

  private def checkRun(runId: String): Either[StoreError, String] =
    if (RunIds.isValid(runId)) Right(runId) else bad("INVALID_RUN_ID", s"'$runId' is not a run ID")

  private def researcher(name: String, id: String): Either[StoreError, String] =
    StableIds
      .validateAny(StableIds.ResearcherKinds, id)
      .left
      .map(m => StoreError.validation("INVALID_RESEARCHER_ID", s"$name: $m"))
      .map(_ => id)

  private def window(label: String): Either[StoreError, String] =
    if (TimeWindow.isWindowLabel(label)) Right(label)
    else bad("INVALID_WINDOW_LABEL", s"'$label' is not a window label")

  def count(label: String, runId: String): Either[StoreError, CypherCall] =
    for {
      text <- CountByLabel
        .get(label)
        .toRight(StoreError.validation("UNKNOWN_LABEL", s"no count query for label '$label'"))
      r <- checkRun(runId)
    } yield CypherCall(text, ujson.Obj("runId" -> r))

  def neighbours(
      researcherId: String,
      windowLabel: String,
      runId: String,
      limit: ResultLimit
  ): Either[StoreError, CypherCall] =
    for {
      a <- researcher("researcherId", researcherId)
      w <- window(windowLabel)
      r <- checkRun(runId)
    } yield CypherCall(Q1(limit), ujson.Obj("researcherId" -> a, "windowLabel" -> w, "runId" -> r))

  def pairEdge(
      researcherA: String,
      researcherB: String,
      windowLabel: String,
      runId: String
  ): Either[StoreError, CypherCall] =
    for {
      a <- researcher("researcherA", researcherA)
      b <- researcher("researcherB", researcherB)
      w <- window(windowLabel)
      r <- checkRun(runId)
    } yield CypherCall(
      Q2,
      ujson.Obj("researcherA" -> a, "researcherB" -> b, "windowLabel" -> w, "runId" -> r)
    )

  def path(
      sourceId: String,
      targetId: String,
      windowLabel: String,
      runId: String,
      hops: HopBound
  ): Either[StoreError, CypherCall] =
    for {
      a <- researcher("sourceId", sourceId)
      b <- researcher("targetId", targetId)
      w <- window(windowLabel)
      r <- checkRun(runId)
    } yield CypherCall(
      Q3(hops),
      ujson.Obj("sourceId" -> a, "targetId" -> b, "windowLabel" -> w, "runId" -> r)
    )

  def researcherVertex(researcherId: String, runId: String): Either[StoreError, CypherCall] =
    for {
      a <- researcher("researcherId", researcherId)
      r <- checkRun(runId)
    } yield CypherCall(Q4, ujson.Obj("researcherId" -> a, "runId" -> r))

  def supportingWorks(
      researcherA: String,
      researcherB: String,
      workIds: Vector[String],
      runId: String
  ): Either[StoreError, CypherCall] =
    for {
      a <- researcher("researcherA", researcherA)
      b <- researcher("researcherB", researcherB)
      ws <-
        if (workIds.isEmpty || workIds.size > MaxWorkIds)
          bad("INVALID_WORK_IDS", s"${workIds.size} work IDs, expected 1..$MaxWorkIds")
        else
          workIds.find(w => StableIds.validateAny(StableIds.WorkKinds, w).isLeft) match {
            case Some(w) => bad("INVALID_WORK_IDS", s"'$w' is not a work ID")
            case None => Right(IdEncoding.sortedDistinct(workIds))
          }
      r <- checkRun(runId)
    } yield CypherCall(
      Q5,
      ujson.Obj(
        "researcherA" -> a,
        "researcherB" -> b,
        "workIds" -> ujson.Arr.from(ws.map(ujson.Str(_))),
        "runId" -> r
      )
    )

  // Decoders.

  private def corrupt(msg: String): StoreError =
    StoreError(ErrorClass.Validation, "UNEXPECTED_RESULT", msg)

  type Row = Map[String, ujson.Value]

  private def str(row: Row, k: String): Either[StoreError, String] = row.get(k) match {
    case Some(ujson.Str(s)) => Right(s)
    case _ => Left(corrupt(s"column $k is missing or not a string"))
  }

  private def optStr(row: Row, k: String): Either[StoreError, Option[String]] = row.get(k) match {
    case None | Some(ujson.Null) => Right(None)
    case Some(ujson.Str(s)) => Right(Some(s))
    case _ => Left(corrupt(s"column $k is not a string"))
  }

  /** An integer column: a JSON number, or a string of digits (CSV text). */
  private def optLong(row: Row, k: String): Either[StoreError, Option[Long]] = row.get(k) match {
    case None | Some(ujson.Null) => Right(None)
    case Some(ujson.Num(n)) if n.isWhole => Right(Some(n.toLong))
    case Some(ujson.Str(s)) if s.toLongOption.isDefined => Right(s.toLongOption)
    case _ => Left(corrupt(s"column $k is not an integer"))
  }

  private def long(row: Row, k: String): Either[StoreError, Long] =
    optLong(row, k).flatMap(_.toRight(corrupt(s"column $k is missing")))

  private def strList(row: Row, k: String): Either[StoreError, Vector[String]] = row.get(k) match {
    case Some(ujson.Arr(xs)) if xs.forall(_.isInstanceOf[ujson.Str]) =>
      Right(xs.toVector.map(_.str))
    case _ => Left(corrupt(s"column $k is not a list of strings"))
  }

  private def all[A](
      rows: Vector[Row]
  )(f: Row => Either[StoreError, A]): Either[StoreError, Vector[A]] =
    rows.foldLeft[Either[StoreError, Vector[A]]](Right(Vector.empty))((acc, r) =>
      acc.flatMap(v => f(r).map(v :+ _))
    )

  /** A count query result: exactly one row with column `c`. */
  def decodeCount(rows: Vector[Row]): Either[StoreError, Long] = rows match {
    case Vector(r) => long(r, "c")
    case other => Left(corrupt(s"a count query returned ${other.size} rows"))
  }

  /** Q1 rows, cut to the caller's `requested` limit in Scala (the variant may be larger). */
  def decodeNeighbours(
      rows: Vector[Row],
      requested: Int
  ): Either[StoreError, Vector[NeighbourRow]] =
    all(rows) { r =>
      for {
        c <- str(r, "coauthorId")
        d <- optStr(r, "displayName")
        e <- str(r, "edgeId")
        ce <- str(r, "coauthorEdgeId")
        j <- long(r, "jointPublicationCount")
        f <- long(r, "firstYear")
        l <- long(r, "lastYear")
      } yield NeighbourRow(c, d, e, ce, j, f, l)
    }.map(_.take(requested))

  /** Q2: at most one edge; two rows are an invariant violation (`DUPLICATE_PAIR_EDGE`). */
  def decodePairEdge(rows: Vector[Row]): Either[StoreError, Option[PairEdgeRow]] =
    if (rows.size > 1)
      Left(
        StoreError(
          ErrorClass.Validation,
          "DUPLICATE_PAIR_EDGE",
          "two COAUTHORED_WITH edges for one pair and window"
        )
      )
    else
      all(rows) { r =>
        for {
          e <- str(r, "edgeId")
          ce <- str(r, "coauthorEdgeId")
          j <- long(r, "jointPublicationCount")
          f <- long(r, "firstYear")
          l <- long(r, "lastYear")
          ws <- optStr(r, "supportingWorkIds")
          ref <- optStr(r, "supportingWorksRef")
        } yield PairEdgeRow(
          e,
          ce,
          j,
          f,
          l,
          ws.filter(_.nonEmpty).fold(Vector.empty[String])(_.split(" ").toVector),
          ref.filter(_.nonEmpty)
        )
      }.map(_.headOption)

  /** Q3: the path, or `None` (`NOT_FOUND_WITHIN_H` is a valid answer). */
  def decodePath(rows: Vector[Row]): Either[StoreError, Option[PathRow]] =
    all(rows) { r =>
      for {
        rs <- strList(r, "researcherIds")
        es <- strList(r, "edgeIds")
        h <- long(r, "hops")
        _ <-
          if (rs.size == es.size + 1 && h == es.size.toLong) Right(())
          else Left(corrupt("path lists do not match its length"))
      } yield PathRow(rs, es, h.toInt)
    }.map(_.headOption)

  def decodeResearcher(rows: Vector[Row]): Either[StoreError, Option[ResearcherRow]] =
    all(rows) { r =>
      for {
        id <- str(r, "researcherId")
        d <- optStr(r, "displayName")
        s <- optStr(r, "identityStatus")
        m <- optLong(r, "mentionCount")
        o <- optStr(r, "orcid")
      } yield ResearcherRow(id, d, s, m, o)
    }.map(_.headOption)

  def decodeWorks(rows: Vector[Row]): Either[StoreError, Vector[WorkRow]] =
    all(rows) { r =>
      for {
        w <- str(r, "workId")
        t <- optStr(r, "title")
        y <- optLong(r, "year")
      } yield WorkRow(w, t, y)
    }

  /** Runs a call through the port. */
  def run(query: GraphQuery, call: CypherCall): Either[StoreError, Vector[Row]] =
    query.query(call.text, call.parameters)
}
