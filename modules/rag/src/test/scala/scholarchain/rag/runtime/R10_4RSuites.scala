package scholarchain.rag.runtime

import java.util.concurrent.{Executors, TimeUnit}

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.RuntimeTestFixture.*

/** Shared planning helpers for the R10-4R suites (T9 windows, so the reviewer's years apply). */
trait R10_4RPlanning { self: FunSuite =>
  protected val t9Windows: Vector[String] = Vector("w2015-2019", "w2020-2024", "w2015-2024")
  private val prov = RuntimeProvenance(TraceId, fixture.graphRunId)

  protected def plan(q: String): Either[RuntimeError, RuntimePlan] =
    new QueryPlanner(t9Windows, RuntimeBudgets()).plan(q, TraceId, prov)

  /** Refused by the accounted-implies-applied backstop (fixed G9-10 text, nothing echoed). */
  protected def refusedUnaccounted(q: String): Unit =
    assertEquals(
      plan(q).left.map(e => (e.code, e.message, e.reasonCode)),
      Left(
        (
          "UNSUPPORTED_OPERATION",
          QueryPlanner.UnaccountedWordsMessage,
          Some(AnswerReasonCode.UnsupportedOperation)
        )
      ),
      q
    )

  /** Refused with UNSUPPORTED_OPERATION by any gate; never a ranking. */
  protected def refused(q: String): Unit =
    assertEquals(plan(q).left.map(_.code), Left("UNSUPPORTED_OPERATION"), q)

  protected def ranking(q: String): RuntimePlan = {
    val p = plan(q).fold(e => fail(s"refused '$q': ${e.code} ${e.message}"), identity)
    assertEquals(p.ops.headOption, Some(QueryOperation.ResearcherRanking), q)
    p
  }

  protected def years(p: RuntimePlan): (Option[String], Option[String]) =
    (p.param(PlanParameters.WindowStartYear), p.param(PlanParameters.WindowEndYear))

  protected def roles(q: String, steps: Vector[QueryStep], restricted: Boolean = false) =
    PlanGrammar.tokenAccount(q, steps, restricted)

  protected def unaccounted(q: String, steps: Vector[QueryStep]): Vector[String] =
    PlanGrammar.unappliedTokens(q, steps, filterRestricted = false)

  protected def rank(params: (String, String)*): QueryStep =
    QueryStep(
      QueryOperation.ResearcherRanking,
      Map(
        PlanParameters.Metric -> CollaborationMetric.DistinctCoauthorCount.wire,
        PlanParameters.Limit -> "10"
      ) ++ params
    )
}

/** R10-4R item 2 (MAJ-A): every year, range or label must be exactly the plan's window. */
class WindowAccountingSuite extends FunSuite with R10_4RPlanning {

  private val base = "Which researchers have the most distinct coauthors"

  test("MAJ-A: the reviewer's four time wordings are refused, never a widest or partial window") {
    Vector(
      s"$base during 2020?",
      s"$base in 2019 and 2021?",
      s"$base from 2015 to 2017 in 2020?"
    ).foreach(refusedUnaccounted)
    // Uncomputed labels are refused before the backstop (WINDOW_NOT_COMPUTED); computed ones by it.
    assert(plan(s"$base between w2015-2017 and w2018-2020?").isLeft)
    refusedUnaccounted(s"$base between w2015-2019 and w2020-2024?")
  }

  test("MAJ-A: the earlier gates admitted these wordings; the backstop is what refuses them") {
    Vector(s"$base during 2020?", s"$base in 2019 and 2021?", s"$base from 2015 to 2017 in 2020?")
      .foreach { q =>
        assertEquals(PlanGrammar.unaccountedWords(q), Vector(), q)
        assertEquals(PlanGrammar.unparsedQualifiers(q), Vector(), q)
      }
  }

  test("MAJ-A: a year the plan's window does not use is unaccounted (token level)") {
    // The grammar's year reading takes 2019 only; 2021 is admitted by the lexicon, not applied.
    val q = s"$base in 2019 and 2021?"
    val steps = Vector(
      rank(PlanParameters.WindowStartYear -> "2019", PlanParameters.WindowEndYear -> "2019")
    )
    assert(unaccounted(q, steps).contains("2021"), roles(q, steps).toString)
    // A plan whose window is not the stated year does not consume it either.
    val other = Vector(rank())
    assert(unaccounted(s"$base in 2018?", other).contains("2018"))
    assertEquals(
      unaccounted(
        s"$base in 2018?",
        Vector(
          rank(PlanParameters.WindowStartYear -> "2018", PlanParameters.WindowEndYear -> "2018")
        )
      ),
      Vector()
    )
  }

  test("MAJ-A: more than one time expression, or an unsupported preposition, is refused") {
    Vector(
      s"$base in 2018 or 2019?",
      s"$base since 2015 since 2017?",
      s"$base in w2015-2019 and 2020?",
      s"$base in 2015-2019 and in 2020-2024?",
      s"$base in w2015-2019 or w2020-2024?",
      s"$base between 2015 and 2019 and 2020?",
      s"$base after 2015 after 2016?",
      s"$base before 2020 until 2019?",
      s"$base within 2018?",
      s"$base till 2020?",
      s"$base over 2020?",
      s"$base before w2015-2019?"
    ).foreach(q => assert(plan(q).isLeft, q))
  }

  test("MAJ-A controls: one time expression that the window represents exactly still plans") {
    Vector(
      s"$base since 2015?" -> (Some("2015"), None),
      s"$base after 2015?" -> (Some("2016"), None),
      s"$base before 2020?" -> (None, Some("2019")),
      s"$base through 2020?" -> (None, Some("2020")),
      s"$base in 2018?" -> (Some("2018"), Some("2018")),
      s"$base between 2015 and 2019?" -> (Some("2015"), Some("2019")),
      s"$base from 2015 to 2019?" -> (Some("2015"), Some("2019")),
      s"$base in 2015-2019?" -> (Some("2015"), Some("2019")),
      s"$base in w2015-2019?" -> (Some("2015"), Some("2019")),
      s"$base during 2015-2019?" -> (Some("2015"), Some("2019")),
      s"$base since 2015 until 2019?" -> (Some("2015"), Some("2019")),
      s"$base after 2015 before 2020?" -> (Some("2016"), Some("2019"))
    ).foreach((q, y) => assertEquals(years(ranking(q)), y, q))
  }
}

/** R10-4R item 3 (MAJ-B) and item 4 (MIN-A). */
class LeadWordAccountingSuite extends FunSuite with R10_4RPlanning {

  test("MAJ-B: `per` outside a consumed metric phrase is refused") {
    Vector(
      "Which researchers have the most distinct coauthors per team?",
      "Which researchers have the most distinct coauthors per collaboration?",
      "Which researchers have the highest average number of coauthors per team?",
      "Which researchers rank highest by distinct coauthors per team?",
      "Who are the leading researchers by distinct coauthors per team?"
    ).foreach(refused)
    // Two metrics sharing words ("distinct coauthors per paper") are an ambiguous key.
    refused("List the top 5 researchers by distinct coauthors per paper")
  }

  test("MAJ-B control: `per` inside the consumed average phrase still plans") {
    val p = ranking("Which researchers have the highest average number of coauthors per paper?")
    assertEquals(
      p.steps.head.parameters.get(PlanParameters.Metric),
      Some(CollaborationMetric.AverageCoauthorsPerPaper.wire)
    )
  }

  test("MAJ-B: lead adjectives in the subject are not empty words") {
    Vector(
      "Which prolific researchers have the most distinct coauthors?",
      "Who are the prolific researchers with the most distinct coauthors?",
      "Which best researchers have the most distinct coauthors?",
      "Which young prolific researchers have the most distinct coauthors?",
      "Who is the best connected researcher by distinct coauthors?"
    ).foreach(refused)
  }

  test("MIN-A: leading/top without a limit, and the appositive, are refused (fail closed)") {
    Vector(
      "Which leading researchers have the most distinct coauthors?",
      "Which top researchers have the most distinct coauthors?",
      "Which researchers have the most distinct coauthors, the leading researchers?",
      "Which researchers have the most distinct coauthors among the leading researchers?",
      "Which researchers, the leading ones, have the most distinct coauthors?",
      "Who are the top researchers in graph mining by distinct coauthors?",
      "Who are the top researchers, by distinct coauthors?",
      "Which researchers have the most distinct coauthors, leading 5?"
    ).foreach(refused)
  }

  test("MIN-A controls: top/leading + number in the limit position, and `top … by` a metric") {
    assertEquals(
      ranking("Which top 5 researchers have the most distinct coauthors?").param(
        PlanParameters.Limit
      ),
      Some("5")
    )
    assertEquals(
      ranking("Which leading 5 researchers have the most distinct coauthors?").param(
        PlanParameters.Limit
      ),
      Some("5")
    )
    ranking("Who are the top researchers by distinct coauthors?")
    ranking("List the leading researchers by distinct coauthors")
    assertEquals(
      ranking("Who are the top researchers by distinct coauthors in graph mining?").param(
        PlanParameters.Topic
      ),
      Some("graph mining")
    )
  }
}

/** R10-4R item 1: the invariant itself, token by token. */
class TokenAccountSuite extends FunSuite with R10_4RPlanning {

  import PlanGrammar.TokenRole

  private val t933 =
    "Which ten researchers have the broadest coauthorship networks in graph mining since 2015, " +
      "which of them have published papers with the largest author teams, and which of them are " +
      "most important for connecting otherwise separate collaboration communities? Show direct " +
      "collaboration counts, shortest-path or bridge evidence, representative papers, topics, " +
      "institutions, and uncertainty in researcher identity resolution."

  test("every token of the T9-33 benchmark question is consumed by the plan or an empty word") {
    val p = ranking(t933)
    val acc = roles(t933, p.steps, p.requiresFilterRestrictedMetric)
    assertEquals(acc.filter(_._2 == TokenRole.Unaccounted), Vector(), acc.toString)
    val byRole = acc.groupBy(_._2).map((r, v) => r -> v.map(_._1))
    assertEquals(byRole(TokenRole.Limit), Vector("ten"))
    assertEquals(byRole(TokenRole.Filter), Vector("in graph mining"))
    assertEquals(byRole(TokenRole.Window), Vector("since 2015"))
    assertEquals(byRole(TokenRole.Population), Vector("researchers"))
    assertEquals(
      byRole(TokenRole.Metric),
      Vector(
        "broadest coauthorship networks",
        "published papers with the largest author teams",
        "most important for connecting otherwise separate collaboration communities"
      )
    )
    assertEquals(byRole(TokenRole.OutputRequest).size, 1)
  }

  test("a span the grammar reads but the plan does not apply is unaccounted") {
    val q = "Which 3 researchers have the most distinct coauthors in graph mining?"
    // The plan carries no topic: the filter span is not consumed.
    assert(
      unaccounted(q, Vector(rank(PlanParameters.Limit -> "3")))
        .containsSlice(Vector("in", "graph", "mining"))
    )
    // The plan carries another limit: the stated number is not consumed.
    assert(
      unaccounted(q, Vector(rank(PlanParameters.Topic -> "graph mining"))).contains("3")
    )
    // The plan ranks by another metric: the metric phrase is not consumed.
    val pubs = QueryStep(
      QueryOperation.ResearcherRanking,
      Map(
        PlanParameters.Metric -> CollaborationMetric.PublicationCount.wire,
        PlanParameters.Limit -> "3",
        PlanParameters.Topic -> "graph mining"
      )
    )
    assert(
      unaccounted(q, Vector(pubs)).containsSlice(Vector("the", "most", "distinct", "coauthors"))
    )
    // The plan applying all three accounts for every token.
    assertEquals(
      unaccounted(
        q,
        Vector(rank(PlanParameters.Limit -> "3", PlanParameters.Topic -> "graph mining"))
      ),
      Vector()
    )
  }

  test("a stated limit that the plan does not use is refused (9876543)") {
    refusedUnaccounted("Which 9876543 researchers have the most distinct coauthors?")
  }

  test("a filter or year inside a back-reference clause qualifies that clause and is refused") {
    Vector(
      "Which researchers have the most papers, and which of them have the most distinct " +
        "coauthors in graph mining?",
      "Which researchers have the most papers, and which of them have the largest teams since 2020?",
      "Which researchers have the most distinct coauthors, and which of them are in graph mining?",
      "Which researchers have the most distinct coauthors and which of them?"
    ).foreach(q => assert(plan(q).isLeft, q))
    ranking(
      "Which researchers have the most distinct coauthors, and which of them have the largest teams?"
    )
  }

  test("link verbs and population nouns after a metric phrase qualify something else") {
    Vector(
      "Which researchers have the most distinct coauthors that work in graph mining?",
      "Who has the most distinct coauthors who are researchers?",
      "Which have the most distinct coauthors, researchers?",
      "Which researchers' networks are broadest?"
    ).foreach(refusedUnaccounted)
    assertEquals(
      ranking("Which researchers who work at Eastlake Institute have the most distinct coauthors?")
        .param(PlanParameters.Institution),
      Some("Eastlake Institute")
    )
  }

  test("a later sentence is accounted only as a closed evidence request") {
    ranking("Which researchers have the most distinct coauthors? Show topics and institutions.")
    Vector(
      "Which researchers have the most distinct coauthors? Show only those in the largest community.",
      "Which researchers have the most distinct coauthors? Show topics for the senior ones.",
      "Which researchers have the most distinct coauthors? Include representative papers from 2020.",
      "Which researchers have the most distinct coauthors? Only the senior ones."
    ).foreach(refused)
  }

  test("symbols, coordination and trailing words are never empty") {
    Vector(
      "Which researchers have the most distinct coauthors - senior ones?",
      "Which researchers have the most distinct coauthors / senior?",
      "Which researchers have the most distinct coauthors & papers?",
      "Which researchers and institutions have the most distinct coauthors?",
      "Which researchers or teams have the most distinct coauthors?",
      "Which researchers have the most distinct coauthors overall?",
      "Which researchers recently have the most distinct coauthors?"
    ).foreach(refused)
  }

  test("a lower-casing that changes the length consumes nothing") {
    val q = "Which researchers have the most distinct coauthors İ?"
    assert(roles(q, Vector(rank())).forall(_._2 == TokenRole.Unaccounted))
  }
}

/** R10-4R item 5 (NIT-3): contract refusals are fixed text with a fixed rule identifier. */
class ContractMessageSuite extends FunSuite {

  test("NIT-3: CLAIM_INVALID, ANSWER_CONTRACT_VIOLATION and AUDIT_INVALID texts are fixed") {
    import RuntimeWorkflow.*
    Vector(ClaimInvalidMessage, AnswerContractMessage, AuditInvalidMessage).foreach { base =>
      ContractRuleIds.foreach(id =>
        assertEquals(contractMessage(base, id), s"$base (violated rule: $id)")
      )
      // Anything outside the fixed identifiers (for example validator text) is never repeated.
      assertEquals(
        contractMessage(base, "answer.text: got 'zorblax'"),
        s"$base (violated rule: OTHER)"
      )
    }
  }
}

/** R10-4R item 6 (NIT-4): the read log is safe when reads happen on other threads. */
class ReadLogThreadSuite extends FunSuite {

  test("NIT-4: a log captured on the run thread counts every read from a pool exactly") {
    val pool = Executors.newFixedThreadPool(8) // threads exist before the run's scope
    try {
      val log = new ReadLog
      ReadLog.within(log) {
        val captured = ReadLog.capture().getOrElse(fail("no current log"))
        val tasks = (1 to 8).map(_ =>
          pool.submit(new Runnable {
            def run(): Unit = (1 to 1000).foreach(_ => captured.read(()))
          })
        )
        tasks.foreach(_.get(30, TimeUnit.SECONDS))
      }
      assertEquals(log.issued, 8000)
    } finally pool.shutdownNow()
  }

  test(
    "NIT-4: a pool read that skips the capture is not counted (under-records, never fabricates)"
  ) {
    val pool = Executors.newSingleThreadExecutor()
    try {
      pool.submit(new Runnable { def run(): Unit = () }).get(30, TimeUnit.SECONDS) // thread exists
      val log = new ReadLog
      ReadLog.within(log) {
        pool.submit(new Runnable { def run(): Unit = ReadLog.read(()) }).get(30, TimeUnit.SECONDS)
      }
      assertEquals(log.issued, 0)
    } finally pool.shutdownNow()
  }

  test("NIT-4: a thread started inside the run inherits the run's log") {
    val log = new ReadLog
    ReadLog.within(log) {
      val t = new Thread(() => { ReadLog.read(()); () })
      t.start()
      t.join(30000)
    }
    assertEquals(log.issued, 1)
  }
}
