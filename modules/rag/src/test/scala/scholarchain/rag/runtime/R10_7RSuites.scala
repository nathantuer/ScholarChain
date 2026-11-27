package scholarchain.rag.runtime

import munit.FunSuite
import scholarchain.core.model.*

/**
 * R10-7R (G10-2; R-P10-1d Q3): a follow-up clause that starts with `which` or `who` after `and` or
 * a clause comma or semicolon reads like "which of them". A filter, window, limit or population
 * inside it qualifies the follow-up, not the ranking, so the ranking is refused with the existing
 * fixed text of the accounted-implies-applied backstop. Follow-ups that carry no restriction keep
 * answering.
 */
class FollowUpClauseSuite extends FunSuite with R10_4RPlanning {

  import PlanGrammar.TokenRole

  private val refusedForms = Vector(
    "Which researchers have the most distinct coauthors, and which are in graph mining?",
    "Which researchers have the most distinct coauthors and which are in graph mining?",
    "Which researchers have the most distinct coauthors, and who are in graph mining?",
    "Which researchers have the most distinct coauthors and who are in graph mining?",
    "Which researchers have the most distinct coauthors, which are in graph mining?",
    "Which researchers have the most distinct coauthors; which are in graph mining?",
    "Which researchers have the most distinct coauthors, who are in graph mining?"
  )

  refusedForms.foreach { q =>
    test(s"Q3: a restricted follow-up clause is refused with the fixed text: ${q.take(90)}") {
      refusedUnaccounted(q)
    }
  }

  // Further-step follow-ups without "of them": an earlier gate (several metrics, no "which of
  // them") already refuses them with its own fixed text; the token rule below covers them too.
  test("Q3: a restricted further-step follow-up without 'of them' is refused") {
    Vector(
      "Which researchers have the most distinct coauthors, and which are the strongest bridges " +
        "in graph mining?",
      "Which researchers have the most distinct coauthors and which are the strongest bridges " +
        "in graph mining?",
      "Which researchers have the most papers, and which have the largest teams since 2020?"
    ).foreach(refused)
  }

  private def isUnaccounted(acc: Vector[(String, TokenRole)], part: String): Boolean =
    acc.exists((t, r) => r == TokenRole.Unaccounted && t.toLowerCase.contains(part))

  test("Q3: the follow-up filter is unaccounted even when the plan applies it to the ranking") {
    val steps = Vector(rank(PlanParameters.Topic -> "graph mining"))
    Vector(
      "Which researchers have the most distinct coauthors, and which are in graph mining?",
      "Which researchers have the most distinct coauthors and who are in graph mining?",
      "Which researchers have the most distinct coauthors, which are in graph mining?"
    ).foreach(q =>
      assert(isUnaccounted(roles(q, steps), "graph mining"), s"$q: ${roles(q, steps)}")
    )
    // Non-vacuity: the same plan consumes the filter on the ranked noun.
    val control = "Which researchers in graph mining have the most distinct coauthors?"
    assertEquals(unaccounted(control, steps), Vector(), control)
  }

  test("Q3: a filter in a further-step follow-up is unaccounted even when the plan applies it") {
    val steps = Vector(
      rank(PlanParameters.Topic -> "graph mining"),
      QueryStep(QueryOperation.BridgeResearchers, Map.empty)
    )
    val q = "Which researchers have the most distinct coauthors, and which are the strongest " +
      "bridges in graph mining?"
    assert(isUnaccounted(roles(q, steps), "graph mining"), roles(q, steps).toString)
  }

  test("Q3: the follow-up window and limit are unaccounted even when the plan applies them") {
    val win = Vector(
      rank(PlanParameters.WindowStartYear -> "2020", PlanParameters.WindowEndYear -> "2024")
    )
    val q1 = "Which researchers have the most distinct coauthors, and which are active since 2020?"
    assert(isUnaccounted(roles(q1, win), "2020"), roles(q1, win).toString)
    val c1 = "Which researchers have the most distinct coauthors since 2020?"
    assert(!isUnaccounted(roles(c1, win), "2020"), roles(c1, win).toString)
    val q2 = "Which researchers have the most distinct coauthors, and which are the top 10?"
    assert(unaccounted(q2, Vector(rank())).contains("10"), unaccounted(q2, Vector(rank())))
    val c2 = "Which 10 researchers have the most distinct coauthors?"
    assertEquals(unaccounted(c2, Vector(rank())), Vector(), c2)
  }

  test("Q3 controls: the same restriction on the ranked noun is still applied") {
    val p = ranking("Which researchers in graph mining have the most distinct coauthors?")
    assertEquals(p.param(PlanParameters.Topic).map(_.toLowerCase), Some("graph mining"))
  }

  test("Q3 controls: follow-up clauses with no restriction keep answering") {
    Vector(
      "Which researchers have the most distinct coauthors, and which of them have the largest " +
        "teams?",
      "Which 3 researchers have the most distinct coauthors, and which of them have published " +
        "papers with the largest author teams?",
      "Which 3 researchers have the most distinct coauthors, and which of them are most " +
        "important for connecting otherwise separate collaboration communities?",
      "Which ten researchers have the broadest coauthorship networks in distributed systems " +
        "since 2015, which of them have published papers with the largest author teams, and " +
        "which of them are most important for connecting otherwise separate collaboration " +
        "communities?",
      "Which ten researchers have the broadest coauthorship networks in stream processing since " +
        "2015, which of them have published papers with the largest author teams, and which of " +
        "them are most important for connecting otherwise separate collaboration communities?",
      "Which ten researchers have the broadest coauthorship networks in graph mining since " +
        "2015, which of them have published papers with the largest author teams, and which of " +
        "them are most important for connecting otherwise separate collaboration communities?"
    ).foreach(ranking)
  }

  test("Q3 controls: a question word with no metric phrase before it is not a follow-up") {
    val steps = Vector(rank(PlanParameters.Topic -> "graph mining"))
    val q = "Honestly, which researchers in graph mining have the most distinct coauthors?"
    assert(!isUnaccounted(roles(q, steps), "graph mining"), roles(q, steps).toString)
  }
}
