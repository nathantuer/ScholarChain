package scholarchain.rag.runtime

import munit.FunSuite
import scholarchain.core.model.*

/**
 * R10-6R (G10-1; R-P10-1c MAJ-C, MIN-D): question words, auxiliaries and modals are empty only by
 * position. A question word or copula after a metric phrase, and a future or hypothetical modal,
 * are refused with the existing fixed text of the accounted-implies-applied backstop.
 */
class PositionalFunctionWordSuite extends FunSuite with R10_4RPlanning {

  import PlanGrammar.TokenRole

  private def answered(q: String): RuntimePlan = {
    val p = ranking(q)
    val acc = roles(q, p.steps, p.requiresFilterRestrictedMetric)
    assertEquals(acc.filter(_._2 == TokenRole.Unaccounted), Vector(), s"$q: $acc")
    p
  }

  test("MAJ-C: a relative clause after the metric phrase is refused, never a topic filter") {
    Vector(
      "Which researchers have the most distinct coauthors who are in graph mining?",
      "Which researchers have the most distinct coauthors which are in graph mining?",
      "Which researchers have the most distinct coauthors who were in graph mining?",
      "Which researchers have the most publications which are in graph mining?"
    ).foreach(refusedUnaccounted)
  }

  test("MAJ-C: the question word and the copula after the metric are both unaccounted") {
    val q = "Which researchers have the most distinct coauthors who are in graph mining?"
    val steps = Vector(rank(PlanParameters.Topic -> "graph mining"))
    val left = unaccounted(q, steps)
    assert(left.contains("who"), left.toString)
    assert(left.contains("are"), left.toString)
  }

  test("MAJ-C: other wh-words and auxiliaries after the metric phrase are refused") {
    Vector(
      "Which researchers have the most distinct coauthors whom are in graph mining?",
      "Which researchers have the most distinct coauthors that have been in graph mining?",
      "Which researchers have the most distinct coauthors who have published in graph mining?",
      "Which researchers have the most publications that were in graph mining?"
    ).foreach(refused)
  }

  test("MIN-D: future and hypothetical modals are refused") {
    Vector(
      "Which researchers will have the most distinct coauthors?",
      "Which researchers would have the most distinct coauthors?",
      "Who might have the most distinct coauthors?",
      "Who could have the most distinct coauthors?",
      "Which researchers should have the most distinct coauthors?",
      "Which researchers may have the most distinct coauthors?",
      "Which researchers shall have the most distinct coauthors?",
      "Who will have the most distinct coauthors?"
    ).foreach(refused)
  }

  test("MIN-D: a modal outside the opening 'can you' / 'could you' request is unaccounted") {
    Vector(
      "Which researchers will have the most distinct coauthors?" -> "will",
      "Which researchers would have the most distinct coauthors?" -> "would",
      "Who could have the most distinct coauthors?" -> "could"
    ).foreach { (q, w) =>
      assert(unaccounted(q, Vector(rank())).contains(w), q)
    }
  }

  test("controls: every benchmark ranking question still plans with every token accounted") {
    Vector(
      "Which 3 researchers have the most distinct coauthors?",
      "Which 3 researchers have the strongest repeated collaboration?",
      "Which researchers are the strongest bridges between communities?",
      "Which researchers have the most distinct coauthors in stream processing?",
      "Which researchers have the most publications published in Journal of Data Systems?",
      "Which researchers at Eastlake Institute have the most distinct coauthors?",
      "Which researchers have the most distinct coauthors, only counting papers in graph mining?",
      "Which ten researchers have the broadest coauthorship networks in stream processing since " +
        "2015, which of them have published papers with the largest author teams, and which of " +
        "them are most important for connecting otherwise separate collaboration communities?",
      "Which ten researchers have the broadest coauthorship networks in graph mining since 2015, " +
        "which of them have published papers with the largest author teams, and which of them " +
        "are most important for connecting otherwise separate collaboration communities? Show " +
        "direct collaboration counts, shortest-path or bridge evidence, representative papers, " +
        "topics, institutions, and uncertainty in researcher identity resolution."
    ).foreach(answered)
  }

  test("controls: the accepted opening forms still answer") {
    val topic = answered("Which researchers have the most distinct coauthors in graph mining?")
    assertEquals(topic.param(PlanParameters.Topic), Some("graph mining"))
    answered("Who has the most distinct coauthors?")
    val top5 = answered("Can you list the top 5 researchers by distinct coauthors?")
    assertEquals(top5.param(PlanParameters.Limit), Some("5"))
    answered("Could you list the top 5 researchers by distinct coauthors?")
  }

  test("an opening modal needs 'you' and a request verb or question word after it") {
    Vector(
      "Can we list the top 5 researchers by distinct coauthors?",
      "Could you please list the top 5 researchers by distinct coauthors?"
    ).foreach(refused)
  }
}
