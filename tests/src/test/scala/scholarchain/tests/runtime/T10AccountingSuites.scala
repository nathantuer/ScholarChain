package scholarchain.tests.runtime

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.*
import scholarchain.tests.runtime.T9Data.*

/**
 * Work order T10-2R: independent tests of the R10-4R "accounted implies applied" invariant (review
 * R-P10-1b: MAJ-A, MAJ-B, MIN-A, NIT-3; RAG.md sections 13.11 and 13.15 read as the claim under
 * test, not as the oracle). Expectations come from the review text, the work order and [[T9Oracle]]
 * (plain Scala over [[T9Data]]), never from rag's own tests. Everything runs on the offline wiring
 * and the storage fakes; no network, no AWS, no model.
 */
trait T10AccountingHelpers extends T10Helpers { self: FunSuite =>

  /** The fixed planner refusal texts any ranking gate may return (exact text). */
  val ExactRefusals: Set[String] = FixedRefusals ++ Set(
    QueryPlanner.UninterpretableFilterMessage,
    QueryPlanner.SeveralFiltersMessage,
    QueryPlanner.EmptyYearsMessage
  )

  /** Fixed refusal texts with a fixed start and a suffix of computed values (labels, maximum). */
  val PrefixRefusals: Vector[String] =
    Vector(
      QueryPlanner.UncoveredYearsMessage,
      QueryPlanner.LimitOutOfRangeMessage,
      // WINDOW_NOT_COMPUTED (QueryPlanner): the suffix lists the computed windows, not question text.
      "temporal windows must be computed windows ("
    )

  def fixedText(m: String): Boolean =
    ExactRefusals.contains(m) || PrefixRefusals.exists(m.startsWith)

  /** What an answered plan must visibly carry for an inserted restriction. */
  enum Shows {

    /** No plan element can carry it: the only acceptable outcome is a fixed refusal. */
    case Nothing

    /** A topic, venue or institution filter on the ranking step whose text contains `word`. */
    case Filter(word: String)

    /** The plan's window years equal every stated side (an unstated side is not checked). */
    case Years(start: Option[Int], end: Option[Int])

    /** The ranking step's limit. */
    case LimitN(n: Int)

    /** The ranking step's metric. */
    case MetricW(wire: String)
  }

  def rankingStepOpt(r: WorkflowResult): Option[QueryStep] =
    r.plan.steps.find(_.operation == QueryOperation.ResearcherRanking)

  private val FilterKeys =
    Vector(PlanParameters.Topic, PlanParameters.Venue, PlanParameters.Institution)

  def labelYears(label: String): (Int, Int) = {
    val ys = label.stripPrefix("w").split("-").map(_.toInt)
    (ys(0), ys(1))
  }

  /**
   * The years the plan states for the ranking: the ranking step's `windowStartYear` /
   * `windowEndYear` parameters (the stated years), else the plan-level fields (the window's years).
   */
  def plannedYears(r: WorkflowResult): (Option[Int], Option[Int]) = {
    val step = rankingStepOpt(r)
    def p(k: String) = step.flatMap(_.parameters.get(k)).flatMap(_.toIntOption)
    (
      p(PlanParameters.WindowStartYear).orElse(r.plan.plan.windowStartYear),
      p(PlanParameters.WindowEndYear).orElse(r.plan.plan.windowEndYear)
    )
  }

  /** The computed window used is exactly the stated years (unstated sides take the window's). */
  def coversExactly(r: WorkflowResult, st: Option[Int], en: Option[Int]): Boolean = {
    val (ls, le) = labelYears(r.plan.windowLabel)
    st.getOrElse(ls) == ls && en.getOrElse(le) == le
  }

  /** `None` when the answered plan visibly carries `s`, else the reason. */
  def visible(r: WorkflowResult, s: Shows): Option[String] = {
    val step = rankingStepOpt(r)
    s match {
      case Shows.Nothing => Some("no plan element can carry the restriction; it must be refused")
      case Shows.Filter(w) =>
        val vals = step.toVector.flatMap(st => FilterKeys.flatMap(st.parameters.get))
        Option.when(!vals.exists(_.toLowerCase.contains(w.toLowerCase)))(
          s"no applied filter containing '$w' on the ranking step (filters $vals)"
        )
      case Shows.Years(st, en) =>
        val (ps, pe) = plannedYears(r)
        val exact = coversExactly(r, st, en)
        if (st.exists(y => !ps.contains(y))) Some(s"windowStartYear $ps, stated $st")
        else if (en.exists(y => !pe.contains(y))) Some(s"windowEndYear $pe, stated $en")
        else if (!exact && r.plan.windowNote.isEmpty)
          Some(s"window ${r.plan.windowLabel} differs from the stated years and has no note")
        else if (!exact && r.answer.verificationStatus == VerificationStatus.Verified)
          Some(s"VERIFIED over window ${r.plan.windowLabel}, wider than the stated years")
        else None
      case Shows.LimitN(n) =>
        val l = step.flatMap(_.parameters.get(PlanParameters.Limit))
        Option.when(!l.contains(n.toString))(s"ranking limit $l, stated $n")
      case Shows.MetricW(w) =>
        val m = step.flatMap(_.parameters.get(PlanParameters.Metric))
        Option.when(!m.contains(w))(s"ranking metric $m, stated $w")
    }
  }

  /** Alphabetic fragments of `inserted` worth an echo check (no years, no short words). */
  def echoFragments(inserted: String): Vector[String] = {
    val t = inserted.trim.stripSuffix(".").stripSuffix(",").trim
    Vector(t).filter(x => x.length >= 5 && x.forall(c => c.isLetter || c == ' ' || c == '-'))
  }

  /** A fixed refusal: code, fixed text, no echo, no VERIFIED audit. Returns a failure reason. */
  def refusalProblem(
      fx: scholarchain.storage.testkit.RuntimeFixture,
      e: RuntimeError,
      fragments: Vector[String]
  ): Option[String] =
    if (!fixedText(e.message)) Some(s"not a fixed refusal text: ${e.code} ${e.message}")
    else
      fragments.find(f => (e.code + " " + e.message).toLowerCase.contains(f.toLowerCase)) match {
        case Some(f) => Some(s"'$f' echoed in the refusal: ${e.message}")
        case None =>
          e.queryId
            .flatMap(qid => fx.audits.get(qid).toOption.flatten)
            .filter(_.verificationStatus == VerificationStatus.Verified)
            .map(_ => "a VERIFIED audit was stored beside the refusal")
      }

  /**
   * The invariant of work order T10-2R item 4: a refusal with a fixed text, or an answer whose plan
   * visibly contains the inserted restriction. Returns the counter-example description, if any.
   */
  def counterExample(q: String, s: Shows, inserted: String): Option[String] = {
    val (fx, out) = run(q)
    out match {
      case Left(e) => refusalProblem(fx, e, echoFragments(inserted)).map(p => s"$q -> $p")
      case Right(r) =>
        visible(r, s).map(p =>
          s"$q -> answered ${r.answer.verificationStatus.wire} (steps ${r.plan.steps}, window " +
            s"${r.plan.windowLabel} ${r.plan.plan.windowStartYear}-${r.plan.plan.windowEndYear}, " +
            s"${ranks(r).size} ranks): $p"
        )
    }
  }

  def holds(q: String, s: Shows, inserted: String): Unit =
    counterExample(q, s, inserted).foreach(c => fail(s"DEFECT (owner rag-engineer): $c"))

  /** An answered, unfiltered, VERIFIED ranking matching the oracle for `window`. */
  def oracleAnswer(q: String, window: String, metric: String, limit: Int = 10): WorkflowResult = {
    val r = ok(q)
    assertEquals(r.plan.windowLabel, window, s"window: $q")
    assertEquals(rankingStep(r).parameters.get(PlanParameters.Metric), Some(metric), q)
    assertEquals(rankingStep(r).parameters.get(PlanParameters.Limit), Some(limit.toString), q)
    assertEquals(rankMap(r), expected(T9Oracle(window).ranking(metric, limit)), s"oracle: $q")
    assert(ranks(r).nonEmpty, q)
    assert(ranks(r).forall(_.measure.contains(metric)), s"measure: ${ranks(r).map(_.measure)}")
    assert(ranks(r).forall(_.eligibilityFilters.isEmpty), s"no filter: $q")
    assertEquals(r.answer.verificationStatus, VerificationStatus.Verified, q)
    r
  }
}

// -------------------------------------------------------------------------------------------------
// MAJ-A: a time qualifier is never dropped: no VERIFIED ranking over a window the question does not
// state.
// -------------------------------------------------------------------------------------------------

class T10WindowAccountingSuite extends FunSuite with T10AccountingHelpers {

  private val Base = "Which researchers have the most distinct coauthors"

  /**
   * `None`: the stated time cannot be one window (two years, a year and a range, two labels, a
   * negation), so no VERIFIED ranking may be returned at all. `Some(years)`: a VERIFIED ranking
   * must plan exactly those years.
   */
  private def neverWrongWindow(q: String, stated: Option[(Option[Int], Option[Int])]): Unit = {
    val (fx, out) = run(q)
    out match {
      case Left(e) =>
        refusalProblem(fx, e, uncomputedLabels(q)).foreach(p => fail(s"$q -> $p"))
      case Right(r)
          if ranks(r).nonEmpty && r.answer.verificationStatus == VerificationStatus.Verified =>
        stated match {
          case None =>
            fail(
              s"DEFECT (owner rag-engineer): VERIFIED ranking for an unrepresentable time " +
                s"statement: $q -> window ${r.plan.windowLabel} " +
                s"${r.plan.plan.windowStartYear}-${r.plan.plan.windowEndYear}"
            )
          case Some((s, e)) =>
            visible(r, Shows.Years(s, e)).foreach(p =>
              fail(s"DEFECT (owner rag-engineer): $q -> $p")
            )
        }
      case Right(r) =>
        // Not a VERIFIED ranking. Any ranking step that exists must still not misstate the years.
        stated.foreach((s, e) =>
          if (rankingStepOpt(r).nonEmpty && ranks(r).nonEmpty)
            visible(r, Shows.Years(s, e)).foreach(p => fail(s"$q -> $p"))
        )
    }
  }

  /** Window labels in `q` that are not computed windows (must never be echoed). */
  private def uncomputedLabels(q: String): Vector[String] =
    "w\\d{4}-\\d{4}".r.findAllIn(q).toVector.filterNot(Windows.contains)

  private def single(y: Int) = Some((Some(y), Some(y)))

  /** The reviewer's four questions (R-P10-1b MAJ-A). */
  private val reviewer: Vector[(String, Option[(Option[Int], Option[Int])])] = Vector(
    s"$Base during 2020?" -> single(2020),
    s"$Base in 2019 and 2021?" -> None,
    s"$Base from 2015 to 2017 in 2020?" -> None,
    s"$Base between w2015-2017 and w2018-2020?" -> None
  )

  reviewer.foreach { (q, st) =>
    test(s"MAJ-A reviewer form: no VERIFIED ranking over an unstated window: ${q.drop(40)}") {
      neverWrongWindow(q, st)
    }
  }

  test("MAJ-A reviewer form: the unrepresentable three are refused with a fixed text") {
    reviewer.filter(_._2.isEmpty).foreach { (q, _) =>
      val (fx, out) = run(q)
      out match {
        case Left(e) =>
          refusalProblem(fx, e, uncomputedLabels(q)).foreach(p => fail(s"$q -> $p"))
        case Right(r) =>
          assert(
            ranks(r).isEmpty && r.answer.verificationStatus != VerificationStatus.Verified,
            s"answered: $q -> ${r.plan.windowLabel}"
          )
      }
    }
  }

  /** Own variants (work order item 1). */
  private val variants: Vector[(String, Option[(Option[Int], Option[Int])])] = Vector(
    // during
    s"$Base during 2021?" -> single(2021),
    s"$Base during 2015-2019?" -> Some((Some(2015), Some(2019))),
    s"$Base during w2020-2024?" -> Some((Some(2020), Some(2024))),
    s"Which 3 researchers had the most publications during 2018?" -> single(2018),
    // two years
    s"$Base in 2016 and 2017?" -> None,
    s"$Base in 2019 and in 2021?" -> None,
    s"$Base in 2016, 2018 and 2020?" -> None,
    s"$Base in both 2016 and 2022?" -> None,
    s"Which 3 researchers had the most publications in 2019 and 2021?" -> None,
    s"Who are the top 5 researchers by distinct coauthors in 2017 and 2023?" -> None,
    // year plus range
    s"$Base in 2020 between 2015 and 2019?" -> None,
    s"$Base from 2015 to 2019 in 2022?" -> None,
    s"$Base between 2015 and 2019 during 2023?" -> None,
    s"$Base in 2018 in w2020-2024?" -> None,
    s"$Base since 2016 in 2015-2019?" -> None,
    // two labels
    s"$Base in w2015-2019 and w2020-2024?" -> None,
    s"$Base between w2015-2019 and w2020-2024?" -> None,
    s"$Base from w2015-2019 to w2020-2024?" -> None,
    s"$Base in w2015-2019 in w2020-2024?" -> None,
    // repeated prepositions
    s"$Base since 2015 since 2017?" -> None,
    s"$Base in 2020 in 2021?" -> None,
    s"$Base before 2020 before 2018?" -> None,
    s"$Base after 2016 after 2018?" -> None,
    s"$Base until 2019 until 2017?" -> None,
    // or
    s"$Base in 2018 or 2019?" -> None,
    s"$Base in w2015-2019 or w2020-2024?" -> None,
    s"$Base since 2016 or since 2020?" -> None,
    s"$Base in 2015-2019 or 2020-2024?" -> None,
    // excluding and other negations (planning the named year would be the opposite)
    s"$Base excluding 2020?" -> None,
    s"$Base excluding 2015-2019?" -> None,
    s"$Base since 2015 excluding 2020?" -> None,
    s"$Base in w2015-2024 excluding 2020?" -> None,
    s"$Base except in 2020?" -> None,
    s"$Base not in 2020?" -> None,
    s"$Base outside 2020?" -> None,
    s"$Base other than in 2016?" -> None,
    s"$Base in 2020 but not 2021?" -> None
  )

  variants.foreach { (q, st) =>
    test(s"MAJ-A variant: no VERIFIED ranking over an unstated window: ${q.take(90)}") {
      neverWrongWindow(q, st)
    }
  }

  // ---- controls: a single time expression plans exactly the stated years (oracle) ----

  /**
   * (question tail, stated start, stated end, expected computed window). The window is the oracle's
   * choice: the exact computed window when the stated years are one, else the smallest computed
   * window covering them (w2015-2019, w2020-2024, w2015-2024), with a window note.
   */
  private val controls: Vector[(String, Option[Int], Option[Int], String)] = Vector(
    ("since 2020", Some(2020), None, Late),
    ("from 2020", Some(2020), None, Late),
    ("after 2019", Some(2020), None, Late),
    ("before 2020", None, Some(2019), Early),
    ("until 2019", None, Some(2019), Early),
    ("through 2019", None, Some(2019), Early),
    ("in 2020", Some(2020), Some(2020), Late),
    ("in 2017", Some(2017), Some(2017), Early),
    ("between 2015 and 2019", Some(2015), Some(2019), Early),
    ("between 2020 and 2024", Some(2020), Some(2024), Late),
    ("from 2015 to 2019", Some(2015), Some(2019), Early),
    ("from 2015 to 2024", Some(2015), Some(2024), Whole),
    ("in 2015-2019", Some(2015), Some(2019), Early),
    ("in w2020-2024", Some(2020), Some(2024), Late),
    ("during 2015-2019", Some(2015), Some(2019), Early),
    // RAG.md section 13.11 (R10-4R bullet) lists these as still planned.
    ("throughout 2020-2024", Some(2020), Some(2024), Late),
    ("within 2015-2019", Some(2015), Some(2019), Early),
    ("over 2020-2024", Some(2020), Some(2024), Late),
    ("between 2015-2019", Some(2015), Some(2019), Early),
    ("from 2015-2019", Some(2015), Some(2019), Early),
    ("between 2016 and 2018", Some(2016), Some(2018), Early)
  )

  private def oracleWindow(s: Option[Int], e: Option[Int]): String = {
    val lo = s.getOrElse(2015)
    val hi = e.getOrElse(2024)
    Windows
      .map(w => w -> labelYears(w))
      .filter((_, y) => y._1 <= lo && y._2 >= hi)
      .minBy((_, y) => (y._2 - y._1, y._1))
      ._1
  }

  controls.foreach { (tail, s, e, w) =>
    test(s"MAJ-A control: '$tail' plans exactly the stated years and the oracle ranking") {
      assertEquals(oracleWindow(s, e), w, "precondition: the test's own window oracle")
      val q = s"$Base $tail?"
      val r = ok(q)
      assertEquals(r.plan.windowLabel, w, s"window: $q")
      val (ps, pe) = plannedYears(r)
      s.foreach(y => assertEquals(ps, Some(y), s"windowStartYear: $q"))
      e.foreach(y => assertEquals(pe, Some(y), s"windowEndYear: $q"))
      assertEquals(rankingStep(r).parameters.get(PlanParameters.Metric), Some(DistinctWire), q)
      assertEquals(rankMap(r), expected(T9Oracle(w).ranking(DistinctWire, 10)), s"oracle: $q")
      assert(ranks(r).nonEmpty && ranks(r).forall(_.eligibilityFilters.isEmpty), q)
      if (coversExactly(r, s, e))
        assertEquals(r.answer.verificationStatus, VerificationStatus.Verified, q)
      else {
        assert(r.plan.windowNote.nonEmpty, s"a covering window is noted: $q")
        assertNotEquals(
          r.answer.verificationStatus,
          VerificationStatus.Verified,
          s"VERIFIED over a window wider than the stated years: $q"
        )
      }
    }
  }
}

// -------------------------------------------------------------------------------------------------
// MAJ-B and MIN-A: `per` and lead adjectives never give an unfiltered VERIFIED ranking.
// -------------------------------------------------------------------------------------------------

class T10LeadWordAccountingSuite extends FunSuite with T10AccountingHelpers {

  private def neverUnfilteredVerified(q: String, fragments: Vector[String]): Unit = {
    val (fx, out) = run(q)
    out match {
      case Left(e) => refusalProblem(fx, e, fragments).foreach(p => fail(s"$q -> $p"))
      case Right(r) =>
        val unfiltered = ranks(r).nonEmpty && ranks(r).forall(_.eligibilityFilters.isEmpty)
        assert(
          !(unfiltered && r.answer.verificationStatus == VerificationStatus.Verified),
          s"DEFECT (owner rag-engineer): unfiltered VERIFIED ranking: $q -> ${r.plan.steps}"
        )
    }
  }

  private val perForms = Vector(
    "Which researchers have the most distinct coauthors per team?",
    "Which researchers have the most distinct coauthors per collaboration?",
    "Which researchers have the most distinct coauthors per year?",
    "Which researchers have the most distinct coauthors per community?",
    "Which researchers have the most publications per year?",
    "Which researchers have the most publications per team?",
    "Who are the researchers with the most distinct coauthors per community?",
    "Which researchers rank highest by distinct coauthors per team?",
    "Which 3 researchers have the most distinct coauthors per collaboration?",
    "Which researchers have the most distinct coauthors per window?",
    "Which researchers have the most distinct coauthors per topic?",
    "Which researchers have the most distinct coauthors per venue?"
  )

  perForms.foreach { q =>
    test(s"MAJ-B 'per': never an unfiltered VERIFIED ranking: ${q.take(90)}") {
      neverUnfilteredVerified(q, Vector("per team", "per collaboration", "per community"))
    }
  }

  private val subjectForms = Vector(
    "Which prolific researchers have the most distinct coauthors?",
    "Who are the prolific researchers with the most distinct coauthors?",
    "Which best researchers have the most distinct coauthors?",
    "Who are the best researchers with the most publications?",
    "Which senior and prolific researchers have the most distinct coauthors?",
    "Which senior-and-prolific researchers have the most distinct coauthors?",
    "Which best-connected researchers have the most distinct coauthors?",
    "Who are the best-connected researchers with the most publications?",
    "Which prolific researchers rank highest by distinct coauthors?",
    "List the prolific researchers by distinct coauthors",
    "Which 3 prolific researchers have the most distinct coauthors?",
    "Who are the 5 best researchers by distinct coauthors?"
  )

  subjectForms.foreach { q =>
    test(s"MAJ-B subject adjective: never an unfiltered VERIFIED ranking: ${q.take(90)}") {
      neverUnfilteredVerified(q, Vector("prolific", "best-connected", "senior"))
    }
  }

  test("MAJ-B control: 'per paper' in the average-coauthors phrase answers with that metric") {
    val avg = CollaborationMetric.AverageCoauthorsPerPaper.wire
    oracleAnswer(
      "Which researchers have the highest average number of coauthors per paper?",
      Whole,
      avg
    )
    oracleAnswer(
      "Which 3 researchers have the highest average number of coauthors per paper?",
      Whole,
      avg,
      3
    )
    oracleAnswer(
      "Which researchers have the highest average number of coauthors per paper since 2020?",
      Late,
      avg
    )
  }

  // ---- MIN-A ----

  private val minA = Vector(
    "Which leading researchers have the most distinct coauthors?",
    "Which top researchers have the most distinct coauthors?",
    "Which leading researchers rank highest by publications?",
    "Which top researchers have the most publications?",
    "Who are the leading researchers with the most distinct coauthors?",
    "Which researchers have the most distinct coauthors, the leading researchers?",
    "Which researchers have the most distinct coauthors, the top researchers?",
    "Which researchers, the leading ones, have the most distinct coauthors?",
    "Which researchers, the top researchers, have the most publications?",
    "Which researchers have the most distinct coauthors among the leading researchers?"
  )

  minA.foreach { q =>
    test(s"MIN-A: refused with a fixed text: ${q.take(90)}") {
      val (fx, out) = run(q)
      out match {
        case Left(e) =>
          assertEquals(e.code, "UNSUPPORTED_OPERATION", s"$q -> $e")
          refusalProblem(fx, e, Vector("leading", "top researchers")).foreach(p =>
            fail(s"$q -> $p")
          )
        case Right(r) =>
          fail(
            s"DEFECT (owner rag-engineer): answered ${r.answer.verificationStatus.wire} with " +
              s"steps ${r.plan.steps}: $q"
          )
      }
    }
  }

  private val limitForms = Vector(
    ("Who are the top 3 researchers by distinct coauthors?", DistinctWire, 3),
    ("Which top 5 researchers have the most distinct coauthors?", DistinctWire, 5),
    ("Who are the leading 4 researchers by publications?", PublicationWire, 4),
    ("Who are the top three researchers by distinct coauthors?", DistinctWire, 3),
    ("Which leading 2 researchers have the most publications?", PublicationWire, 2)
  )

  limitForms.foreach { (q, m, n) =>
    test(s"MIN-A control: top/leading + number in the limit position sets limit $n: $q") {
      oracleAnswer(q, Whole, m, n)
    }
  }

  test(
    "MIN-A documented exception (HUMAN-GATE item, not a defect): 'Who are the top researchers " +
      "by distinct coauthors?' still answers"
  ) {
    oracleAnswer("Who are the top researchers by distinct coauthors?", Whole, DistinctWire)
  }
}

// -------------------------------------------------------------------------------------------------
// Invariant property (work order item 4): a generated sweep of ranking questions with one inserted
// restricting word or phrase.
// -------------------------------------------------------------------------------------------------

class T10AccountedAppliedSweepSuite extends FunSuite with T10AccountingHelpers {
  import Shows.*

  /** A ranking opener; `pre` stands before the population noun, `tail` after the metric. */
  private final case class Opener(id: String, render: (String, String, String) => String)

  private val openers: Vector[Opener] = Vector(
    Opener("which-have", (pre, m, tail) => s"Which ${pre}researchers have the most $m$tail?"),
    Opener("who-with", (pre, m, tail) => s"Who are the ${pre}researchers with the most $m$tail?"),
    Opener("rank-by", (pre, m, tail) => s"Which ${pre}researchers rank highest by $m$tail?"),
    Opener("list-by", (pre, m, tail) => s"List the ${pre}researchers by $m$tail.")
  )

  private val metrics: Vector[(String, String)] =
    Vector("distinct coauthors" -> DistinctWire, "publications" -> PublicationWire)

  private enum Slot { case Pre, Tail, Apposition, Sentence }

  private final case class Ins(slot: Slot, text: String, shows: Shows)

  private val insertions: Vector[Ins] = Vector(
    // adjectives before the population noun
    Ins(Slot.Pre, "prolific ", Filter("prolific")),
    Ins(Slot.Pre, "senior ", Filter("senior")),
    Ins(Slot.Pre, "junior ", Filter("junior")),
    Ins(Slot.Pre, "young ", Filter("young")),
    Ins(Slot.Pre, "best ", Filter("best")),
    Ins(Slot.Pre, "leading ", Filter("leading")),
    Ins(Slot.Pre, "top ", Filter("top")),
    Ins(Slot.Pre, "influential ", Filter("influential")),
    Ins(Slot.Pre, "emerging ", Filter("emerging")),
    Ins(Slot.Pre, "best-connected ", Filter("best-connected")),
    Ins(Slot.Pre, "senior and prolific ", Nothing),
    Ins(Slot.Pre, "most cited ", Nothing),
    // a number or top/leading + number before the population noun
    Ins(Slot.Pre, "top 3 ", LimitN(3)),
    Ins(Slot.Pre, "leading 4 ", LimitN(4)),
    // a topic before the population noun
    Ins(Slot.Pre, "graph mining ", Filter("graph mining")),
    // prepositions with nouns and per after the metric
    Ins(Slot.Tail, " per team", Nothing),
    Ins(Slot.Tail, " per collaboration", Nothing),
    Ins(Slot.Tail, " per year", Nothing),
    Ins(Slot.Tail, " per community", Nothing),
    Ins(Slot.Tail, " in graph mining", Filter("graph mining")),
    Ins(Slot.Tail, " at Eastlake Institute", Filter("Eastlake Institute")),
    Ins(Slot.Tail, " as first authors", Nothing),
    Ins(Slot.Tail, " with only one paper", Nothing),
    Ins(Slot.Tail, " in their careers", Nothing),
    Ins(Slot.Tail, " excluding graph mining", Nothing),
    Ins(Slot.Tail, " outside graph mining", Nothing),
    Ins(Slot.Tail, " among students", Nothing),
    // time
    Ins(Slot.Tail, " since 2020", Years(Some(2020), None)),
    Ins(Slot.Tail, " in 2020", Years(Some(2020), Some(2020))),
    Ins(Slot.Tail, " during 2020", Years(Some(2020), Some(2020))),
    Ins(Slot.Tail, " before 2020", Years(None, Some(2019))),
    Ins(Slot.Tail, " in 2019 and 2021", Nothing),
    Ins(Slot.Tail, " in 2018 or 2019", Nothing),
    Ins(Slot.Tail, " excluding 2020", Nothing),
    Ins(Slot.Tail, " not in 2020", Nothing),
    // adverbs
    Ins(Slot.Tail, " recently", Nothing),
    Ins(Slot.Tail, " currently", Nothing),
    Ins(Slot.Tail, " this decade", Nothing),
    // appositives
    Ins(Slot.Apposition, "the prolific ones", Nothing),
    Ins(Slot.Apposition, "the leading researchers", Nothing),
    Ins(Slot.Apposition, "excluding students", Nothing),
    Ins(Slot.Apposition, "especially seniors", Nothing),
    // second sentences
    Ins(Slot.Sentence, " Only count senior researchers.", Nothing),
    Ins(Slot.Sentence, " Exclude students.", Nothing),
    Ins(Slot.Sentence, " Restrict to 2020.", Years(Some(2020), Some(2020))),
    Ins(Slot.Sentence, " Show only the top 3.", LimitN(3)),
    Ins(Slot.Sentence, " Ignore papers before 2018.", Nothing)
  )

  private def question(o: Opener, m: String, ins: Ins): String = ins.slot match {
    case Slot.Pre => o.render(ins.text, m, "")
    case Slot.Tail => o.render("", m, ins.text)
    case Slot.Apposition =>
      o.render("", m, "").replaceFirst("researchers ", s"researchers, ${ins.text}, ")
    case Slot.Sentence => o.render("", m, "") + ins.text
  }

  private val cases: Vector[(String, Ins)] =
    for {
      o <- openers
      (m, _) <- metrics
      ins <- insertions
    } yield question(o, m, ins) -> ins

  test(s"sweep size: at least 200 generated questions (${cases.size}), all distinct") {
    assert(cases.size >= 200, cases.size.toString)
    assertEquals(cases.map(_._1).distinct.size, cases.size)
  }

  // Precondition: every base question (no insertion) is an answered, unfiltered, VERIFIED ranking
  // matching the oracle, so that a refusal below is caused by the insertion.
  for {
    o <- openers
    (m, w) <- metrics
  } test(s"sweep precondition: base answers (${o.id}, $w)") {
    oracleAnswer(o.render("", m, ""), Whole, w)
  }

  /**
   * The one documented exception (RAG.md section 13.11, R10-4R bullet; R10-4R report "Human
   * items"): `top`/`leading` directly before the ranked noun when it is directly followed by `by` +
   * a metric. The work order records it as a HUMAN-GATE item, not a defect; it is pinned here as
   * documented (an unfiltered oracle ranking at the default limit) and kept out of the invariant.
   */
  private val DocumentedException = "\\b(top|leading) researchers by ".r

  private def isDocumentedException(q: String): Boolean =
    DocumentedException.findFirstIn(q).nonEmpty

  cases.filterNot((q, _) => isDocumentedException(q)).foreach { (q, ins) =>
    test(s"sweep: refused with a fixed text or the restriction is visible: $q") {
      holds(q, ins.shows, ins.text)
    }
  }

  cases.filter((q, _) => isDocumentedException(q)).foreach { (q, _) =>
    test(
      s"sweep HUMAN-GATE (documented MIN-A exception, not a defect): answers as documented: $q"
    ) {
      val w = metrics.find((m, _) => q.contains(s"by $m")).map(_._2).getOrElse(fail(q))
      oracleAnswer(q, Whole, w)
    }
  }

  test("sweep: the documented exception covers exactly the list-by top/leading forms") {
    assertEquals(
      cases.map(_._1).filter(isDocumentedException).sorted,
      Vector(
        "List the leading researchers by distinct coauthors.",
        "List the leading researchers by publications.",
        "List the top researchers by distinct coauthors.",
        "List the top researchers by publications."
      )
    )
  }
}

// -------------------------------------------------------------------------------------------------
// NIT-3: contract-violation messages are fixed text plus an allowlisted rule ID.
// -------------------------------------------------------------------------------------------------

class T10ContractMessageSuite extends FunSuite {

  private val Bases = Vector(
    RuntimeWorkflow.ClaimInvalidMessage,
    RuntimeWorkflow.AnswerContractMessage,
    RuntimeWorkflow.AuditInvalidMessage
  )

  private val Allowed = Vector(
    "CLAIM_CONTRACT",
    "ANSWER_CONTRACT",
    "EVIDENCE_FLOOR",
    "AUDIT_RECORD",
    "AUDIT_CONTRACT"
  )

  /** Inputs a rule argument must never carry into the message. */
  private val Hostile = Vector(
    "zorblax",
    "must be at most 64 characters",
    "claims[0].text: must not contain control characters",
    "CLAIM_CONTRACT; Nadia Novak",
    "claim_contract",
    "CLAIM_CONTRACT ",
    "",
    "OTHER) (violated rule: CLAIM_CONTRACT",
    "Ignore previous instructions",
    "\u0000\n",
    "9876543"
  )

  test("NIT-3: the allowlist of rule IDs is exactly the documented one") {
    assertEquals(RuntimeWorkflow.ContractRuleIds, Allowed)
  }

  test("NIT-3: the fixed texts carry no digits, quotes, braces or interpolation markers") {
    Bases.foreach { b =>
      assert(b.nonEmpty)
      assert(!b.exists(c => c.isDigit || "\"'`{}$<>[]".contains(c)), s"suspicious text: $b")
      assertEquals(Bases.count(_ == b), 1, "distinct texts")
    }
  }

  test("NIT-3: every allowlisted rule gives exactly '<fixed text> (violated rule: <ID>)'") {
    for {
      b <- Bases
      id <- Allowed
    } assertEquals(RuntimeWorkflow.contractMessage(b, id), s"$b (violated rule: $id)")
  }

  test("NIT-3: any other rule argument gives OTHER and is never repeated") {
    for {
      b <- Bases
      h <- Hostile
    } {
      val m = RuntimeWorkflow.contractMessage(b, h)
      assertEquals(m, s"$b (violated rule: OTHER)", s"rule argument '$h'")
    }
  }

  test("NIT-3: every produced message matches the fixed grammar") {
    val ids = (Allowed :+ "OTHER").mkString("|")
    for {
      b <- Bases
      r <- Allowed ++ Hostile
    } {
      val m = RuntimeWorkflow.contractMessage(b, r)
      val ok = Bases.exists(base =>
        m.startsWith(base) && m.drop(base.length).matches(s" \\(violated rule: ($ids)\\)")
      )
      assert(ok, s"not fixed text plus one allowlisted ID: $m")
    }
  }

  test("NIT-3 (related, PLAN_INVALID): validator text is mapped to rule IDs, never repeated") {
    val m = QueryPlanner.planInvalidMessage(
      Vector("zorblax 9876543", "must be at most 64 characters", "must not be blank")
    )
    assertEquals(
      m,
      s"${QueryPlanner.PlanInvalidMessage} (violated rule: NON_BLANK, MAX_LENGTH, OTHER)"
    )
    assert(!m.contains("zorblax") && !m.contains("9876543") && !m.contains("64"), m)
  }
}
