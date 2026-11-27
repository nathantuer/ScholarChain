package scholarchain.rag.runtime

import java.text.Normalizer

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.RuntimeTestFixture.*

/**
 * R10-3R item 1 (T10-1R D1; G9-10): `among` admits only `among` + optional `all`/`the` + the bare
 * population noun or a consumed filter span; every other allowlist rule that admits a following
 * noun phrase (`with`, an article) never silently accepts an unconsumed modifier.
 */
class AmongModifierSuite extends FunSuite with EntryGateHelpers with WorkflowHelpers {

  private val Qualifier = QueryPlanner.PopulationQualifierMessage

  /** The four D1 questions of T10-1R, verbatim. */
  private val D1 = Vector(
    "Which researchers have the most distinct coauthors among the leading researchers?",
    "Which researchers, among the leading researchers, have the most distinct coauthors?",
    "Which researchers have the most distinct coauthors among the best researchers?",
    "Which researchers have the most distinct coauthors among all leading researchers?"
  )

  test("D1: the four questions are refused with the fixed qualifier text, 'among' reported") {
    D1.foreach { q =>
      assert(PlanGrammar.unparsedQualifiers(q).contains("among"), q)
      refused(q, Qualifier)
    }
  }

  test("D1: any lead or structural word between 'among' and the noun makes it a qualifier") {
    Vector("top", "prolific", "best", "leading", "greatest", "most", "highest")
      .foreach { w =>
        Vector(
          s"Which researchers have the most distinct coauthors among the $w researchers?",
          s"Which researchers have the most distinct coauthors among $w researchers?",
          s"Which researchers have the most distinct coauthors among all the $w researchers?"
        ).foreach { q =>
          assert(PlanGrammar.unparsedQualifiers(q).contains("among"), q)
          refused(q)
        }
      }
  }

  test("D1: an unlisted adjective is refused or applied as a topic filter, never dropped") {
    // An unlisted adjective before the noun is read as a pre-nominal topic (RAG.md 13.11): the
    // consumed filter span is the one allowed `among` target, and the filter is then applied.
    Vector("senior", "young", "zzz").foreach { w =>
      Vector(
        s"Which researchers have the most distinct coauthors among the $w researchers?",
        s"Which researchers have the most distinct coauthors among $w researchers?"
      ).foreach { q =>
        plan(q) match {
          case Left(e) => assertEquals(e.code, "UNSUPPORTED_OPERATION", q)
          case Right(p) =>
            val rank = p.steps.filter(_.operation == QueryOperation.ResearcherRanking)
            assert(rank.nonEmpty && rank.forall(_.parameters.contains(PlanParameters.Topic)), q)
        }
        val r = fresh().run(q, TraceId)
        r.foreach(x => assertNotEquals(x.answer.verificationStatus, VerificationStatus.Verified, q))
      }
    }
  }

  test("D1 end to end: no ranking is returned and no question word is echoed") {
    D1.foreach { q =>
      val r = fresh().run(q, TraceId)
      assertEquals(r.left.map(_.message), Left(Qualifier), q)
      Vector("leading", "best").foreach(w => assert(r.left.exists(!_.message.contains(w)), q))
    }
  }

  test("D1 same principle: 'with' or an article after a preposition never admits a modifier") {
    Vector(
      "Which researchers have the most distinct coauthors with the leading graph mining researchers?",
      "Which researchers have the most distinct coauthors with the best graph mining researchers?",
      "Which researchers have the most distinct coauthors among the top graph mining researchers?"
    ).foreach(q => refused(q))
  }

  test("D1 controls: bare 'among', a metric after lead words, and the ranked subject still plan") {
    Vector(
      "Which researchers have the most distinct coauthors among all researchers?",
      "Which researchers have the most distinct coauthors among the researchers?",
      "Which researchers have the most distinct coauthors among researchers?",
      "Which researchers have the most distinct coauthors among all the researchers?",
      "Which researchers with the largest author teams rank highest?",
      "Who are the top 5 researchers by distinct coauthors?",
      "Who are the top researchers by distinct coauthors?",
      "Show the top 3 experts by distinct coauthors"
    ).foreach { q =>
      assertEquals(PlanGrammar.unparsedQualifiers(q), Vector(), q)
      assert(plan(q).isRight, s"$q: ${plan(q)}")
    }
  }
}

/**
 * R10-3R item 2 (T10-1R D2; G9-10): a question in ranking form is never answered as a non-ranking
 * plan; when it cannot be planned as a ranking it is refused with fixed text.
 */
class RankingFormSuite extends FunSuite with EntryGateHelpers with WorkflowHelpers {

  private val NotPlanned = QueryPlanner.UnaccountedWordsMessage
  private val Qualifier = QueryPlanner.PopulationQualifierMessage

  private val D2 = "Which researchers have the most distinct coauthors among researchers like " +
    "Alice Archer?"

  test("D2: the precondition holds: the grammar reads the question as a named breadth plan") {
    val steps = PlanGrammar.parse(D2, 10, 3).map(_.steps).getOrElse(Vector())
    assert(steps.nonEmpty && !steps.exists(_.operation == QueryOperation.ResearcherRanking))
    assert(PlanGrammar.isRankingForm(D2))
  }

  test("D2: refused with the fixed text, never answered as the named researcher's own count") {
    refused(D2, NotPlanned)
    val r = fresh().run(D2, TraceId)
    assertEquals(r.left.map(e => (e.code, e.message)), Left(("UNSUPPORTED_OPERATION", NotPlanned)))
    assert(r.left.exists(e => !e.message.contains("Alice") && !e.message.contains("Archer")))
  }

  test("D2: other ranking openers with a named researcher are refused") {
    Vector(
      "Who has the highest number of distinct coauthors, Alice Archer?",
      "Who has the most publications like Alice Archer?",
      "Which researchers have the most publications, such as Alice Archer?",
      "Which 3 researchers have the most distinct coauthors with Alice Archer?",
      "Who are the top researchers by distinct coauthors near Alice Archer?",
      "Rank researchers by publications, starting with Alice Archer",
      "Top 5 researchers by distinct coauthors including Alice Archer"
    ).foreach { q =>
      assert(PlanGrammar.isRankingForm(q), q)
      refused(q, NotPlanned, Qualifier)
    }
  }

  test("D2 controls: non-ranking questions are not in ranking form and still plan") {
    Vector(
      "How many distinct coauthors does Alice Archer have?",
      "What is the largest team Alice Archer has worked in?",
      "Who is Alice Archer?",
      "Explain the research of Alice Archer",
      "Who are the direct coauthors of Alice Archer?"
    ).foreach { q =>
      assert(!PlanGrammar.isRankingForm(q), q)
      assert(plan(q).isRight, s"$q: ${plan(q)}")
    }
  }

  test("D2 controls: ranking questions stay in ranking form and plan as rankings") {
    Vector(
      "Which 3 researchers have the most distinct coauthors?",
      "Who are the top 5 researchers by distinct coauthors?",
      "Which researchers rank highest by publications?"
    ).foreach { q =>
      assert(PlanGrammar.isRankingForm(q), q)
      assert(
        plan(q).exists(_.steps.exists(_.operation == QueryOperation.ResearcherRanking)),
        s"$q: ${plan(q)}"
      )
    }
  }
}

/**
 * R10-3R item 3 (T10-1R F-NIT-C): `PLAN_INVALID` keeps the fixed message and names the violated
 * core `QueryPlan` rule by a fixed identifier, never by a value from the plan.
 */
class PlanInvalidRuleSuite extends FunSuite with WorkflowHelpers {

  private def llmPlanner(json: String) = new QueryPlanner(
    Vector(Early, Late, Whole),
    RuntimeBudgets(),
    Some(new LlmPlanner(new ScriptedTransport(Vector(RuntimeTestSupport.ok(json))), 2, 500))
  )

  private def breadth(name: String) =
    s"""{"schemaId":"query-plan-v1","steps":[{"operation":"COAUTHOR_BREADTH","parameters":{"researcherName":"$name","metric":"DISTINCT_COAUTHOR_COUNT"}}],"requiresFilterRestrictedMetric":false}"""

  test("F-NIT-C: a decomposed (NFD) plan value is refused naming the NFC rule, no value echoed") {
    val nfc = Normalizer.normalize("Ålice Ärcher", Normalizer.Form.NFC)
    val nfd = Normalizer.normalize(nfc, Normalizer.Form.NFD)
    assertNotEquals(nfc, nfd)
    val r = llmPlanner(breadth(nfd)).plan(
      s"Give me information regarding $nfc",
      TraceId,
      RuntimeProvenance(TraceId, fixture.graphRunId)
    )
    val e = r.left.getOrElse(fail(s"accepted: $r"))
    assertEquals(e.code, "PLAN_INVALID")
    assertEquals(e.reasonCode, Some(AnswerReasonCode.UnsupportedOperation))
    assertEquals(e.message, s"${QueryPlanner.PlanInvalidMessage} (violated rule: NFC)")
    assert(e.message.startsWith(QueryPlanner.PlanInvalidMessage), e.message)
    Vector(nfc, nfd, "lice", "rcher", PlanParameters.ResearcherName, "$.steps").foreach(v =>
      assert(!e.message.contains(v), s"echoes '$v': ${e.message}")
    )
  }

  test("F-NIT-C: rule identifiers come only from the fixed allowlist, never from a message") {
    val messages = Vector(
      "'INJECTED_VALUE' is not a rankable metric (rankable: X)",
      "must be in Unicode NFC form",
      "must be at most 200 characters",
      "must not be blank",
      "must not have leading or trailing whitespace",
      "must not contain control characters",
      "unsupported value 'zzz secret'"
    )
    messages.foreach(m => assert(QueryPlanner.PlanRuleIds.contains(QueryPlanner.planRuleId(m)), m))
    val all = QueryPlanner.planInvalidMessage(messages)
    assertEquals(
      all,
      s"${QueryPlanner.PlanInvalidMessage} (violated rule: NFC, NON_BLANK, " +
        "NO_SURROUNDING_WHITESPACE, NO_CONTROL_CHARACTERS, MAX_LENGTH, OTHER)"
    )
    Vector("INJECTED_VALUE", "zzz secret", "200", "rankable").foreach(v =>
      assert(!all.contains(v), s"echoes '$v'")
    )
    assertEquals(
      QueryPlanner.planInvalidMessage(Vector()),
      s"${QueryPlanner.PlanInvalidMessage} (violated rule: OTHER)"
    )
  }
}
