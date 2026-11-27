package scholarchain.rag.runtime

import munit.FunSuite
import scholarchain.core.model.*

/**
 * R10-5R (T10-2R): `within`, `over` and `throughout` followed by exactly one year range or window
 * label plan exactly the stated years, as `in` and `during` do (RAG.md section 13.11). Single years
 * after them and every multi-expression form stay refused.
 */
class RangePrepositionWindowSuite extends FunSuite with R10_4RPlanning {

  import PlanGrammar.TokenRole

  private val base = "Which researchers have the most distinct coauthors"

  private val forms: Vector[(String, (Option[String], Option[String]), String)] = Vector(
    ("throughout 2020-2024", (Some("2020"), Some("2024")), "w2020-2024"),
    ("within 2015-2019", (Some("2015"), Some("2019")), "w2015-2019"),
    ("over 2020-2024", (Some("2020"), Some("2024")), "w2020-2024"),
    ("throughout w2015-2019", (Some("2015"), Some("2019")), "w2015-2019"),
    ("within w2020-2024", (Some("2020"), Some("2024")), "w2020-2024"),
    ("over w2015-2024", (Some("2015"), Some("2024")), "w2015-2024"),
    ("within 2015 to 2019", (Some("2015"), Some("2019")), "w2015-2019"),
    ("over 2020 through 2024", (Some("2020"), Some("2024")), "w2020-2024")
  )

  forms.foreach { (tail, ys, w) =>
    test(s"R10-5R: '$tail' plans exactly the stated years") {
      val q = s"$base $tail?"
      val p = ranking(q)
      assertEquals(years(p), ys, q)
      assertEquals(p.windowLabel, w, q)
      val acc = roles(q, p.steps)
      assertEquals(acc.filter(_._2 == TokenRole.Unaccounted), Vector(), acc.toString)
      assertEquals(acc.filter(_._2 == TokenRole.Window).map(_._1), Vector(tail), q)
    }
  }

  test("R10-5R: the three forms read exactly as `in` and `during` do") {
    Vector("2015-2019", "2020-2024", "w2015-2024").foreach { r =>
      val reference = years(ranking(s"$base in $r?"))
      Vector("during", "within", "over", "throughout").foreach(prep =>
        assertEquals(years(ranking(s"$base $prep $r?")), reference, s"$prep $r")
      )
    }
  }

  test("R10-5R negative: a single year after within, over or throughout is refused") {
    Vector(
      s"$base within 2018?",
      s"$base over 2020?",
      s"$base throughout 2020?"
    ).foreach(refusedUnaccounted)
  }

  test("R10-5R negative: two time expressions with within, over or throughout are refused") {
    Vector(
      s"$base within 2015-2019 and 2020-2024?",
      s"$base over 2020-2024 since 2021?",
      s"$base throughout 2015-2019 or w2020-2024?",
      s"$base within w2015-2019 in 2020?",
      s"$base over 2015-2019 over 2020-2024?"
    ).foreach(q => assert(plan(q).isLeft, q))
  }

  test("R10-5R negative: within, over or throughout not before a year range stay unaccounted") {
    Vector(
      s"$base over the years?",
      s"$base throughout their careers?",
      s"$base over 2020-2024? Show topics over 2020-2024."
    ).foreach(refused)
    // Token level: the word is unaccounted unless a range follows directly.
    assert(PlanGrammar.unaccountedWords(s"$base over the years?").contains("over"))
    assert(PlanGrammar.unaccountedWords(s"$base throughout 2020?").contains("throughout"))
    assertEquals(PlanGrammar.unaccountedWords(s"$base throughout 2020-2024?"), Vector())
  }

  test("R10-5R negative: the backstop still refuses a range the plan does not use") {
    val q = s"$base over 2020-2024?"
    val wide =
      Vector(rank(PlanParameters.WindowStartYear -> "2015", PlanParameters.WindowEndYear -> "2024"))
    val left = unaccounted(q, wide)
    assert(left.contains("over") && left.contains("2020-2024"), roles(q, wide).toString)
  }
}
