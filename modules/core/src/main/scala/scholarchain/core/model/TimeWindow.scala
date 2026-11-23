package scholarchain.core.model

import upickle.default.ReadWriter

/**
 * An inclusive year window of the Phase 6 graph (D6-4; CONTRACTS.md section 5.13; approved
 * 2026-11-21 (G6-0, DP-4/DP-6)). `label` is exactly `w<startYear>-<endYear>` with four-digit years
 * and `startYear <= endYear`. The label `all` is reserved for tables that are not windowed and is
 * never a `TimeWindow`.
 */
final case class TimeWindow(label: String, startYear: Int, endYear: Int) derives ReadWriter {

  /** True when `year` lies inside the window (both bounds inclusive). */
  def contains(year: Int): Boolean = year >= startYear && year <= endYear
}

/** A comparison window that the defaults omit, with the reason (D6-4). */
final case class OmittedWindow(startYear: Int, endYear: Int, reason: String) derives ReadWriter

/**
 * The D6-4 window plan of one run: the comparison windows kept, the headline window, the optional
 * query window, and the comparison windows omitted (reported in the run manifest).
 */
final case class WindowPlan(
    minYear: Int,
    maxYear: Int,
    comparison: Vector[TimeWindow],
    headline: TimeWindow,
    query: Option[TimeWindow],
    omitted: Vector[OmittedWindow]
)

object TimeWindow {

  /** The label of tables that are not windowed (never a window label). */
  val AllLabel: String = "all"

  private val LabelPattern = "^w([0-9]{4})-([0-9]{4})$".r

  /** Last year of the first comparison window; the second starts the year after (D6-4). */
  val FirstCut: Int = 2015

  /** Last year of the second comparison window (D6-4). */
  val SecondCut: Int = 2020

  /** First year of the optional since-2015 query window (D6-4). */
  val QueryStart: Int = 2015

  private def fourDigit(y: Int): Boolean = y >= 1000 && y <= 9999

  /** The window `[start, end]` with its label; rejects years outside 1000..9999 and start > end. */
  def of(startYear: Int, endYear: Int): Either[String, TimeWindow] =
    if (!fourDigit(startYear) || !fourDigit(endYear))
      Left(s"window years must be four-digit (1000..9999), got $startYear and $endYear")
    else if (startYear > endYear)
      Left(s"window start year $startYear exceeds end year $endYear")
    else Right(TimeWindow(s"w$startYear-$endYear", startYear, endYear))

  /** Parses a window label `w<start>-<end>`; `all` and every other string are rejected. */
  def parse(label: String): Either[String, TimeWindow] = label match {
    case LabelPattern(s, e) => of(s.toInt, e.toInt)
    case AllLabel => Left("'all' is the label of a table that is not windowed, not a window")
    case _ => Left(s"window label '$label' must be w<start>-<end> with four-digit years")
  }

  /** True when `label` is a valid window label. */
  def isWindowLabel(label: String): Boolean = parse(label).isRight

  /** Why `w` is not a consistent window, or None. */
  def error(w: TimeWindow): Option[String] =
    of(w.startYear, w.endYear) match {
      case Left(m) => Some(m)
      case Right(expected) if expected.label != w.label =>
        Some(s"window label '${w.label}' does not match its years (expected '${expected.label}')")
      case Right(_) => None
    }

  /**
   * The D6-4 defaults for the outer bounds of the dated works of the input (`minYear`, `maxYear`):
   * comparison windows `w<minYear>-2015`, `w2016-2020`, `w2021-<maxYear>`; the headline window
   * `w<minYear>-<maxYear>`; the optional query window `w2015-<maxYear>`. A comparison window that
   * would be inverted, or that shares no year with `[minYear, maxYear]`, is omitted and reported in
   * `omitted`; the query window is None when 2015 > `maxYear`.
   */
  def defaults(minYear: Int, maxYear: Int): Either[String, WindowPlan] =
    of(minYear, maxYear).map { headline =>
      val candidates =
        Vector((minYear, FirstCut), (FirstCut + 1, SecondCut), (SecondCut + 1, maxYear))
      val (omitted, kept) = candidates.partitionMap { (s, e) =>
        if (s > e) Left(OmittedWindow(s, e, s"inverted: start year $s exceeds end year $e"))
        else if (e < minYear || s > maxYear)
          Left(OmittedWindow(s, e, s"empty: no year inside the data bounds $minYear..$maxYear"))
        else of(s, e).left.map(m => OmittedWindow(s, e, m))
      }
      val query = if (QueryStart <= maxYear) of(QueryStart, maxYear).toOption else None
      WindowPlan(minYear, maxYear, kept, headline, query, omitted)
    }
}
