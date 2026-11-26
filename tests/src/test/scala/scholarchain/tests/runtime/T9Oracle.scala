package scholarchain.tests.runtime

import scala.collection.mutable

import scholarchain.core.ids.IdEncoding
import scholarchain.core.model.ClaimValues
import scholarchain.tests.runtime.T9Data.Wk

/**
 * The independent oracle of work order T9 (human decision H9-3). Plain Scala over the fixture's own
 * inputs ([[T9Data]]: work author lists, years, topics, venues, affiliations, windows and the
 * declared communities) and the README metric definitions (README :65-76):
 *
 *   - P_r publications; C_r distinct coauthors; T_r total coauthor occurrences (authors − 1
 *     summed); A_r = T_r / P_r; M_r = max (authors − 1); W_r = sum over coauthors of joint
 *     publications.
 *   - Components: connected parts of the window's coauthor graph (ID: the smallest researcher ID,
 *     the fixture's convention). Communities: declared groups, else the components.
 *   - Coreness: the k-core number (largest k such that the researcher is in the k-core).
 *   - Bridge measures (SPARK.md section 8f): participation coefficient 1 − Σ_c (k_rc / k_r)²,
 *     cross-community degree, communities connected, over distinct neighbours.
 *   - Shortest paths: breadth-first, within the hop bound.
 *   - Rankings: canonical value descending, then ID byte-wise; competition rank; ties at the cut.
 *
 * Nothing here calls rag (planner, synthesizer, verifier or renderer) or storage's fixture
 * derivations; only core value rendering (`ClaimValues`) and byte-wise ID order are shared.
 */
object T9Oracle {

  def lt(a: String, b: String): Boolean = IdEncoding.compareUtf8(a, b) < 0
  def sortIds(xs: Iterable[String]): Vector[String] = xs.toVector.distinct.sortWith(lt)
  def pair(a: String, b: String): (String, String) = if (lt(a, b)) (a, b) else (b, a)
  def dec(d: Double): String =
    ClaimValues.decimal(d).fold(e => throw new IllegalStateException(e), identity)

  private val cache = mutable.Map.empty[String, WindowOracle]

  def apply(label: String): WindowOracle =
    cache.getOrElseUpdate(
      label,
      new WindowOracle(
        label,
        T9Data.Works,
        Option.when(label == T9Data.Whole)(T9Data.WholeCommunities)
      )
    )

  /** One ranked researcher: competition rank and canonical value. */
  final case class Ranked(researcherId: String, rank: Int, value: String)

  /**
   * An exact ranking: `rows` are the first `limit`, `ties` the researchers beyond the cut whose
   * value equals the last row's. `values` are canonical strings; decimals compare as numbers.
   */
  def rank(values: Map[String, String], limit: Int): (Vector[Ranked], Vector[Ranked]) = {
    val order = values.toVector.sortWith { case ((a, va), (b, vb)) =>
      val c = BigDecimal(va).compare(BigDecimal(vb))
      c > 0 || (c == 0 && lt(a, b))
    }
    val all =
      order.map((r, v) => Ranked(r, 1 + order.count(x => BigDecimal(x._2) > BigDecimal(v)), v))
    val rows = all.take(limit)
    val ties =
      rows.lastOption.fold(Vector.empty[Ranked])(l => all.drop(limit).filter(_.value == l.value))
    (rows, ties)
  }
}

final class WindowOracle(
    val label: String,
    allWorks: Vector[Wk],
    groups: Option[Vector[Set[String]]]
) {
  import T9Oracle.*

  private val years: Vector[Int] = label.stripPrefix("w").split("-").toVector.map(_.toInt)
  val startYear: Int = years(0)
  val endYear: Int = years(1)
  val works: Vector[Wk] = allWorks.filter(w => w.year >= startYear && w.year <= endYear)
  val members: Vector[String] = sortIds(works.flatMap(_.authors))

  /** Joint works per sorted pair. */
  val joint: Map[(String, String), Vector[Wk]] =
    (for {
      w <- works
      a <- w.authors
      b <- w.authors
      if lt(a, b)
    } yield (a, b) -> w).groupMap(_._1)(_._2)

  def neighbours(r: String): Set[String] =
    joint.keySet.collect { case (a, b) if a == r => b; case (a, b) if b == r => a }

  def worksOf(r: String): Vector[Wk] = works.filter(_.authors.contains(r))
  def has(r: String): Boolean = members.contains(r)

  def P(r: String): Long = worksOf(r).size.toLong
  def C(r: String): Long = neighbours(r).size.toLong
  def T(r: String): Long = worksOf(r).map(_.authors.size - 1L).sum
  def A(r: String): Double = T(r).toDouble / P(r).toDouble
  def M(r: String): Long = worksOf(r).map(_.authors.size - 1L).max
  def W(r: String): Long = neighbours(r).toVector.map(n => joint(pair(r, n)).size.toLong).sum
  def maxTeamWorks(r: String): Set[String] =
    worksOf(r).filter(_.authors.size - 1L == M(r)).map(_.id).toSet
  def authorCount(workId: String): Long = allWorks.find(_.id == workId).get.authors.size.toLong
  def year(workId: String): Int = allWorks.find(_.id == workId).get.year
  def jointWorks(a: String, b: String): Vector[Wk] = joint.getOrElse(pair(a, b), Vector.empty)

  // Components (breadth-first).
  val componentOf: Map[String, String] = {
    val out = mutable.Map.empty[String, String]
    members.foreach { r =>
      if (!out.contains(r)) {
        val seen = mutable.Set(r)
        var frontier = Set(r)
        while (frontier.nonEmpty) {
          frontier = frontier.flatMap(neighbours).filterNot(seen.contains)
          seen ++= frontier
        }
        val id = sortIds(seen).head
        seen.foreach(out(_) = id)
      }
    }
    out.toMap
  }
  def componentSize(c: String): Long = componentOf.values.count(_ == c).toLong

  val communityOf: Map[String, String] = groups match {
    case None => componentOf
    case Some(gs) => gs.flatMap(g => g.toVector.map(_ -> sortIds(g).head)).toMap
  }
  def communitySize(c: String): Long = communityOf.values.count(_ == c).toLong

  /** Joint-publication counts between distinct communities (sorted community pair). */
  val crossCommunity: Map[(String, String), Long] =
    joint.toVector
      .collect {
        case ((a, b), ws) if communityOf(a) != communityOf(b) =>
          pair(communityOf(a), communityOf(b)) -> ws.size.toLong
      }
      .groupMapReduce(_._1)(_._2)(_ + _)

  /** k-core numbers: the largest k such that r survives repeated removal of degree < k. */
  val coreness: Map[String, Int] = {
    val out = mutable.Map.empty[String, Int]
    members.foreach(out(_) = 0)
    var k = 1
    var alive = members.toSet
    while (alive.nonEmpty) {
      var changed = true
      while (changed) {
        val drop = alive.filter(r => neighbours(r).count(alive.contains) < k)
        changed = drop.nonEmpty
        alive = alive -- drop
      }
      alive.foreach(out(_) = k)
      k += 1
    }
    out.toMap
  }

  /** (participation coefficient, cross-community degree, communities connected). */
  def bridge(r: String): (Double, Long, Long) = {
    val ns = neighbours(r).toVector
    if (ns.isEmpty) (0.0, 0L, 0L)
    else {
      val byC = ns.groupBy(communityOf).view.mapValues(_.size.toDouble).toMap
      val k = ns.size.toDouble
      val pc = 1.0 - byC.values.map(x => (x / k) * (x / k)).sum
      val own = communityOf(r)
      (pc, ns.count(communityOf(_) != own).toLong, byC.keySet.count(_ != own).toLong)
    }
  }

  /** Shortest path within `maxHops` (the smallest ID sequence among shortest ones), if any. */
  def shortestPath(a: String, b: String, maxHops: Int): Option[Vector[String]] = {
    var paths = Vector(Vector(a))
    var hops = 0
    var found = Vector.empty[Vector[String]]
    while (found.isEmpty && hops < maxHops && paths.nonEmpty) {
      paths = paths.flatMap(p => sortIds(neighbours(p.last)).filterNot(p.contains).map(p :+ _))
      hops += 1
      found = paths.filter(_.last == b)
    }
    found.sortWith((x, y) => x.zip(y).find(_ != _).exists((p, q) => lt(p, q))).headOption
  }

  def eligibleByTopic(t: String): Set[String] =
    works.filter(_.topics.contains(t)).flatMap(_.authors).toSet
  def eligibleByVenue(v: String): Set[String] =
    works.filter(_.venue.contains(v)).flatMap(_.authors).toSet
  def eligibleByInstitution(i: String): Set[String] =
    T9Data.Affiliations.collect { case (r, `i`) if has(r) => r }.toSet

  /** Canonical value of a rankable metric (`None` when the record has no value). */
  def value(metric: String, r: String): Option[String] = metric match {
    case "PUBLICATION_COUNT" => Some(P(r).toString)
    case "DISTINCT_COAUTHOR_COUNT" => Some(C(r).toString)
    case "TOTAL_COAUTHOR_OCCURRENCES" => Some(T(r).toString)
    case "AVERAGE_COAUTHORS_PER_PAPER" => Some(dec(A(r)))
    case "MAXIMUM_COAUTHORS_ON_ONE_PAPER" => Some(M(r).toString)
    case "WEIGHTED_DEGREE" => Some(W(r).toString)
    case "BRIDGE_SCORE" => Some(dec(bridge(r)._1))
    case "CORENESS" => Option.when(r != T9Data.NoCoreness)(coreness(r).toString)
    case other => throw new IllegalArgumentException(other)
  }

  def ranking(
      metric: String,
      limit: Int,
      eligible: Option[Set[String]] = None
  ): (Vector[Ranked], Vector[Ranked]) = {
    val set = eligible.getOrElse(members.toSet)
    rank(set.toVector.flatMap(r => value(metric, r).map(r -> _)).toMap, limit)
  }
}
