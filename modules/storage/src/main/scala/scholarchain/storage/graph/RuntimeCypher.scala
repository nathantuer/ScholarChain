package scholarchain.storage.graph

import java.text.Normalizer
import java.util.Locale

import scholarchain.core.ids.{IdEncoding, IdKind, RunIds, StableIds}
import scholarchain.core.model.{FilterKind, TimeWindow}
import scholarchain.core.validation.RuntimeValidators
import scholarchain.storage.ports.StoreError
import scholarchain.storage.retry.ErrorClass

/**
 * Eligible-set size variants of the Phase 9 eligibility queries (STORAGE.md section 17.3). The
 * query text carries the literal `LIMIT cap + 1`, so finding one row more than the cap shows that
 * the eligible set exceeds it; a configured cap (1..5,000) selects the smallest variant that holds
 * it and the result is checked against the configured cap in Scala.
 */
enum CandidateCap(val value: Int) {
  case C100 extends CandidateCap(100)
  case C1000 extends CandidateCap(1000)
  case C5000 extends CandidateCap(5000)

  /** The literal `LIMIT` of the variant: one row beyond the cap detects overflow. */
  def limit: Int = value + 1
}

object CandidateCap {

  /** Largest configurable cap. */
  val Max: Int = 5000

  /** The smallest variant >= `cap` (1..5,000); anything else is refused. */
  def forCap(cap: Int): Either[StoreError, CandidateCap] =
    if (cap < 1 || cap > Max)
      Left(StoreError.validation("INVALID_CANDIDATE_CAP", s"candidate cap $cap is outside 1..$Max"))
    else Right(values.find(_.value >= cap).get)
}

/** One topic, venue or institution vertex matched by a filter name (section 17.4). */
final case class FilterEntityRow(id: String, name: Option[String])

/** One `AFFILIATED_WITH` edge of a researcher (section 17.5). */
final case class AffiliationRow(institutionId: String, name: Option[String], edgeId: String)

/**
 * One work with its **total author count** (`teamSize`, the number of author positions, SPARK.md
 * section 8a), never the coauthor count M_r = authors - 1 (section 17.6).
 */
final case class WorkAuthorCountRow(
    workId: String,
    title: Option[String],
    year: Option[Long],
    authorCount: Option[Long]
)

/**
 * The Phase 9 parameterized openCypher templates (STORAGE.md section 17.3; same rules as section
 * 3.6): constant texts, values only as parameters (strings, integers, lists of strings) encoded as
 * one canonical JSON line, a literal `LIMIT` in fixed variants, a `runId` filter on every matched
 * element that carries one, no `SKIP`, no `LIMIT $x`. Bounds are detected with one row beyond the
 * bound and reported, never cut silently.
 */
object RuntimeCypher {

  /** Filter-name lookups return at most this many matches (more is `RESULT_BOUND_EXCEEDED`). */
  val MaxNameMatches: Int = 25

  /** Most filter IDs in one eligibility query. */
  val MaxFilterIds: Int = 20

  /** Most affiliations of one researcher. */
  val MaxAffiliations: Int = 50

  /** Most works of one researcher in one window. */
  val MaxResearcherWorks: Int = 100

  /**
   * Most cross-community edges of one community in one read (`GraphAnalyticsReads`; review R-C9 n1:
   * its own bound, not the researcher-works bound).
   */
  val MaxCrossCommunityEdges: Int = 100

  /** Most works in one by-ID lookup (the `maxTeamWorkIds` list bound). */
  val MaxWorkIds: Int = 20

  /** Longest filter text, in UTF-16 code units (core `PlanParameters.MaxTextLength`). */
  val MaxNameLength: Int = 200

  // E1-E3: eligibility (complete eligible set of a window, one row beyond the cap).

  private def eligibleByTopic(limit: Int): String =
    "MATCH (r:Researcher)-[a:AUTHORED]->(w:Work)-[h:HAS_TOPIC]->(t:Topic)\n" +
      "WHERE id(t) IN $topicIds AND w.year >= $windowStartYear AND w.year <= $windowEndYear\n" +
      "  AND r.runId = $runId AND a.runId = $runId AND w.runId = $runId AND h.runId = $runId\n" +
      "  AND t.runId = $runId\n" +
      "RETURN DISTINCT id(r) AS researcherId\n" +
      "ORDER BY researcherId\n" +
      s"LIMIT $limit"

  private def eligibleByVenue(limit: Int): String =
    "MATCH (r:Researcher)-[a:AUTHORED]->(w:Work)-[p:PUBLISHED_IN]->(v:Venue)\n" +
      "WHERE id(v) IN $venueIds AND w.year >= $windowStartYear AND w.year <= $windowEndYear\n" +
      "  AND r.runId = $runId AND a.runId = $runId AND w.runId = $runId AND p.runId = $runId\n" +
      "  AND v.runId = $runId\n" +
      "RETURN DISTINCT id(r) AS researcherId\n" +
      "ORDER BY researcherId\n" +
      s"LIMIT $limit"

  private def eligibleByInstitution(limit: Int): String =
    "MATCH (i:Institution)<-[f:AFFILIATED_WITH]-(r:Researcher)-[a:AUTHORED]->(w:Work)\n" +
      "WHERE id(i) IN $institutionIds AND w.year >= $windowStartYear AND w.year <= $windowEndYear\n" +
      "  AND r.runId = $runId AND f.runId = $runId AND a.runId = $runId AND w.runId = $runId\n" +
      "  AND i.runId = $runId\n" +
      "RETURN DISTINCT id(r) AS researcherId\n" +
      "ORDER BY researcherId\n" +
      s"LIMIT $limit"

  /** E1 topic eligibility texts, one per [[CandidateCap]]. */
  val EligibleByTopic: Map[CandidateCap, String] =
    CandidateCap.values.map(c => c -> eligibleByTopic(c.limit)).toMap

  /** E2 venue eligibility texts. */
  val EligibleByVenue: Map[CandidateCap, String] =
    CandidateCap.values.map(c => c -> eligibleByVenue(c.limit)).toMap

  /** E3 institution eligibility texts (affiliation is undated in Phase 6; work in the window). */
  val EligibleByInstitution: Map[CandidateCap, String] =
    CandidateCap.values.map(c => c -> eligibleByInstitution(c.limit)).toMap

  // N1-N3: filter-name resolution (every match, bounded).

  private def byName(label: String): String =
    s"MATCH (n:$label) WHERE n.runId = $$runId AND toLower(n.name) = $$name\n" +
      "RETURN id(n) AS id, n.name AS name\n" +
      "ORDER BY id\n" +
      s"LIMIT ${MaxNameMatches + 1}"

  val TopicsByName: String = byName("Topic")
  val VenuesByName: String = byName("Venue")
  val InstitutionsByName: String = byName("Institution")

  /** A1: institutions a researcher is affiliated with (identity disambiguation). */
  val ResearcherAffiliations: String =
    "MATCH (r:Researcher)-[f:AFFILIATED_WITH]->(i:Institution)\n" +
      "WHERE id(r) = $researcherId AND r.runId = $runId AND f.runId = $runId AND i.runId = $runId\n" +
      "RETURN id(i) AS institutionId, i.name AS name, id(f) AS edgeId\n" +
      "ORDER BY institutionId, edgeId\n" +
      s"LIMIT ${MaxAffiliations + 1}"

  /** W1: works of a researcher in a window, with total author counts. */
  val ResearcherWorks: String =
    "MATCH (r:Researcher)-[a:AUTHORED]->(w:Work)\n" +
      "WHERE id(r) = $researcherId AND w.year >= $windowStartYear AND w.year <= $windowEndYear\n" +
      "  AND r.runId = $runId AND a.runId = $runId AND w.runId = $runId\n" +
      "RETURN DISTINCT id(w) AS workId, w.title AS title, w.year AS year, w.teamSize AS authorCount\n" +
      "ORDER BY workId\n" +
      s"LIMIT ${MaxResearcherWorks + 1}"

  /** W2: works by ID (for example `maxTeamWorkIds`), with total author counts. */
  val WorksById: String =
    "MATCH (w:Work) WHERE id(w) IN $workIds AND w.runId = $runId\n" +
      "RETURN id(w) AS workId, w.title AS title, w.year AS year, w.teamSize AS authorCount\n" +
      "ORDER BY workId\n" +
      s"LIMIT $MaxWorkIds"

  /** Every Phase 9 constant text. */
  val All: Vector[String] =
    CandidateCap.values.toVector.flatMap(c =>
      Vector(EligibleByTopic(c), EligibleByVenue(c), EligibleByInstitution(c))
    ) ++ Vector(
      TopicsByName,
      VenuesByName,
      InstitutionsByName,
      ResearcherAffiliations,
      ResearcherWorks,
      WorksById
    )

  // Parameter checks.

  private def bad(code: String, msg: String) = Left(StoreError.validation(code, msg))

  private def checkRun(runId: String): Either[StoreError, String] =
    if (RunIds.isValid(runId)) Right(runId) else bad("INVALID_RUN_ID", s"'$runId' is not a run ID")

  private def researcher(id: String): Either[StoreError, String] =
    StableIds
      .validateAny(StableIds.ResearcherKinds, id)
      .left
      .map(m => StoreError.validation("INVALID_RESEARCHER_ID", m))
      .map(_ => id)

  private def window(label: String): Either[StoreError, TimeWindow] =
    TimeWindow.parse(label).left.map(m => StoreError.validation("INVALID_WINDOW_LABEL", m))

  /** The ID kinds a filter of `kind` may resolve to. */
  def filterIdKinds(kind: FilterKind): Set[IdKind] = RuntimeValidators.filterKinds(kind)

  private def filterIds(kind: FilterKind, ids: Vector[String]): Either[StoreError, Vector[String]] =
    if (ids.isEmpty || ids.size > MaxFilterIds)
      bad("INVALID_FILTER_IDS", s"${ids.size} filter IDs, expected 1..$MaxFilterIds")
    else
      ids.find(i => StableIds.validateAny(filterIdKinds(kind), i).isLeft) match {
        case Some(_) =>
          bad("INVALID_FILTER_IDS", s"a filter ID is not a ${kind.wire} ID")
        case None => Right(IdEncoding.sortedDistinct(ids))
      }

  private def strs(xs: Vector[String]): ujson.Arr = ujson.Arr.from(xs.map(ujson.Str(_)))

  /**
   * The lookup form of a filter name: NFC, surrounding whitespace removed, inner whitespace runs
   * collapsed to one space, lower-cased with `Locale.ROOT`. It is compared with openCypher
   * `toLower(n.name)` (section 17.4: whether Neptune's `toLower` matches `Locale.ROOT` beyond ASCII
   * is `[U]`, section 14 item 37). Blank, over-long or control-character text is refused.
   */
  def nameKey(text: String): Either[StoreError, String] = {
    val n = Normalizer.normalize(text, Normalizer.Form.NFC).strip().split("\\s+").mkString(" ")
    if (n.isEmpty) bad("INVALID_FILTER_NAME", "the filter name is blank")
    else if (text.length > MaxNameLength)
      bad("INVALID_FILTER_NAME", s"the filter name has ${text.length} characters > $MaxNameLength")
    else if (n.exists(Character.isISOControl))
      bad("INVALID_FILTER_NAME", "the filter name contains a control character")
    else Right(n.toLowerCase(Locale.ROOT))
  }

  /** E1-E3 for one filter kind, its resolved IDs, a window and a cap variant. */
  def eligible(
      kind: FilterKind,
      ids: Vector[String],
      windowLabel: String,
      runId: String,
      cap: CandidateCap
  ): Either[StoreError, CypherCall] =
    for {
      fs <- filterIds(kind, ids)
      w <- window(windowLabel)
      r <- checkRun(runId)
    } yield {
      val (text, key) = kind match {
        case FilterKind.Topic => (EligibleByTopic(cap), "topicIds")
        case FilterKind.Venue => (EligibleByVenue(cap), "venueIds")
        case FilterKind.Institution => (EligibleByInstitution(cap), "institutionIds")
      }
      CypherCall(
        text,
        ujson.Obj(
          key -> strs(fs),
          "windowStartYear" -> ujson.Num(w.startYear.toDouble),
          "windowEndYear" -> ujson.Num(w.endYear.toDouble),
          "runId" -> r
        )
      )
    }

  /** N1-N3: entities of `kind` whose name matches `text` (lookup form, [[nameKey]]). */
  def byName(kind: FilterKind, text: String, runId: String): Either[StoreError, CypherCall] =
    for {
      n <- nameKey(text)
      r <- checkRun(runId)
    } yield {
      val q = kind match {
        case FilterKind.Topic => TopicsByName
        case FilterKind.Venue => VenuesByName
        case FilterKind.Institution => InstitutionsByName
      }
      CypherCall(q, ujson.Obj("name" -> n, "runId" -> r))
    }

  def affiliations(researcherId: String, runId: String): Either[StoreError, CypherCall] =
    for {
      a <- researcher(researcherId)
      r <- checkRun(runId)
    } yield CypherCall(ResearcherAffiliations, ujson.Obj("researcherId" -> a, "runId" -> r))

  def researcherWorks(
      researcherId: String,
      windowLabel: String,
      runId: String
  ): Either[StoreError, CypherCall] =
    for {
      a <- researcher(researcherId)
      w <- window(windowLabel)
      r <- checkRun(runId)
    } yield CypherCall(
      ResearcherWorks,
      ujson.Obj(
        "researcherId" -> a,
        "windowStartYear" -> ujson.Num(w.startYear.toDouble),
        "windowEndYear" -> ujson.Num(w.endYear.toDouble),
        "runId" -> r
      )
    )

  def worksById(workIds: Vector[String], runId: String): Either[StoreError, CypherCall] =
    for {
      ws <-
        if (workIds.isEmpty || workIds.size > MaxWorkIds)
          bad("INVALID_WORK_IDS", s"${workIds.size} work IDs, expected 1..$MaxWorkIds")
        else
          workIds.find(w => StableIds.validateAny(StableIds.WorkKinds, w).isLeft) match {
            case Some(_) => bad("INVALID_WORK_IDS", "a work ID is not a stable work ID")
            case None => Right(IdEncoding.sortedDistinct(workIds))
          }
      r <- checkRun(runId)
    } yield CypherCall(WorksById, ujson.Obj("workIds" -> strs(ws), "runId" -> r))

  // Decoders.

  type Row = Map[String, ujson.Value]

  private def corrupt(msg: String): StoreError =
    StoreError(ErrorClass.Validation, "UNEXPECTED_RESULT", msg)

  private def str(row: Row, k: String): Either[StoreError, String] = row.get(k) match {
    case Some(ujson.Str(s)) => Right(s)
    case _ => Left(corrupt(s"column $k is missing or not a string"))
  }

  private def optStr(row: Row, k: String): Either[StoreError, Option[String]] = row.get(k) match {
    case None | Some(ujson.Null) => Right(None)
    case Some(ujson.Str(s)) => Right(Some(s))
    case _ => Left(corrupt(s"column $k is not a string"))
  }

  private def optLong(row: Row, k: String): Either[StoreError, Option[Long]] = row.get(k) match {
    case None | Some(ujson.Null) => Right(None)
    case Some(ujson.Num(n)) if n.isWhole => Right(Some(n.toLong))
    case Some(ujson.Str(s)) if s.toLongOption.isDefined => Right(s.toLongOption)
    case _ => Left(corrupt(s"column $k is not an integer"))
  }

  private def all[A](rows: Vector[Row])(f: Row => Either[StoreError, A]) =
    rows.foldLeft[Either[StoreError, Vector[A]]](Right(Vector.empty))((acc, r) =>
      acc.flatMap(v => f(r).map(v :+ _))
    )

  /** `RESULT_BOUND_EXCEEDED` when `rows` has more than `bound` entries. */
  def bounded[A](rows: Vector[A], bound: Int, what: String): Either[StoreError, Vector[A]] =
    if (rows.size > bound)
      Left(
        StoreError(ErrorClass.Validation, "RESULT_BOUND_EXCEEDED", s"more than $bound $what")
      )
    else Right(rows)

  /** E1-E3 rows: distinct researcher IDs (not cut; the caller compares with its cap). */
  def decodeEligible(rows: Vector[Row]): Either[StoreError, Vector[String]] =
    all(rows)(r => str(r, "researcherId")).flatMap { ids =>
      if (ids.distinct.size != ids.size) Left(corrupt("eligibility rows repeat a researcher"))
      else Right(ids)
    }

  def decodeFilterEntities(rows: Vector[Row]): Either[StoreError, Vector[FilterEntityRow]] =
    all(rows)(r => for { i <- str(r, "id"); n <- optStr(r, "name") } yield FilterEntityRow(i, n))
      .flatMap(bounded(_, MaxNameMatches, "filter-name matches"))

  def decodeAffiliations(rows: Vector[Row]): Either[StoreError, Vector[AffiliationRow]] =
    all(rows)(r =>
      for {
        i <- str(r, "institutionId")
        n <- optStr(r, "name")
        e <- str(r, "edgeId")
      } yield AffiliationRow(i, n, e)
    ).flatMap(bounded(_, MaxAffiliations, "affiliations"))

  def decodeWorks(rows: Vector[Row], bound: Int): Either[StoreError, Vector[WorkAuthorCountRow]] =
    all(rows)(r =>
      for {
        w <- str(r, "workId")
        t <- optStr(r, "title")
        y <- optLong(r, "year")
        a <- optLong(r, "authorCount")
      } yield WorkAuthorCountRow(w, t, y, a)
    ).flatMap(bounded(_, bound, "works"))
}
