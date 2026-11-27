package scholarchain.rag.runtime

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.RuntimeTestFixture.*

/** R10-1 item 9 (D10-D6): every request field is honoured and visible, or rejected (422). */
class RequestConstraintSuite extends FunSuite with WorkflowHelpers {

  import RequestConstraints as RC

  private val Ranking = "Which researchers have the most distinct coauthors?"
  private val Path = "What is the shortest path between Bob Baker and Dan Diaz?"
  private val Temporal =
    "How did the distinct coauthors of Alice Archer change between 2016-2020 and 2021-2026?"

  private def req(
      q: String,
      c: QueryConstraints = QueryConstraints.Empty,
      a: AnalysisOptions = AnalysisOptions.Empty,
      r: RetrievalOptions = RetrievalOptions.Empty,
      o: OutputOptions = OutputOptions.Empty
  ): ApiQueryRequest = ApiQueryRequest(q, c, a, r, o, ExecutionMode.Synchronous)

  private def run(r: ApiQueryRequest): Either[QueryRequestError, RequestResult] =
    fresh().runRequest(r, TraceId)

  private def answered(r: ApiQueryRequest): RequestResult =
    run(r) match {
      case Right(x) => floor(x.result); x
      case Left(e) => fail(s"not answered: $e")
    }

  private def rejected(r: ApiQueryRequest, expected: (String, String)*): Unit =
    assertEquals(
      run(r).left.map {
        case QueryRequestError.Rejected(rs) => rs.map(x => (x.field, x.reason))
        case other => fail(s"not a rejection: $other")
      },
      Left(expected.toVector)
    )

  private def topics(ts: String*) = QueryConstraints.Empty.copy(topics = ts.toVector)

  test("a request with only a question runs exactly like run(question); output defaults to true") {
    val x = answered(ApiQueryRequest.of(Ranking))
    assertEquals(x.result.answer, ask(Ranking).answer)
    assertEquals(x.output, OutputSelection(true, true, true))
  }

  test("constraints.topics: applied to a ranking without its own filter, visible in the plan") {
    val x = answered(req(Ranking, topics("distributed systems")))
    assertEquals(x.result.plan.param(PlanParameters.Topic), Some("distributed systems"))
    val inForm = ask(Ranking.dropRight(1) + " in distributed systems?")
    assertEquals(ranks(x.result), ranks(inForm))
    assert(
      assertions(x.result)
        .filter(_.predicate == ClaimPredicate.RankPosition)
        .forall(_.eligibilityFilters.map(_.resolvedId) == Vector(Some(T1)))
    )
    assertEquals(
      x.result.trace.metadataFilters.values,
      Vector(MetadataFilter("eligibility.topic", T1))
    )
  }

  test(
    "constraints filters: agreement honoured; disagreement, a second filter, a non-ranking rejected"
  ) {
    val inForm = "Which researchers have the most distinct coauthors in distributed systems?"
    assert(run(req(inForm, topics("Distributed  Systems"))).isRight)
    rejected(req(inForm, topics("databases")), "constraints.topics[0]" -> RC.DisagreesWithQuestion)
    rejected(
      req(inForm, QueryConstraints.Empty.copy(venues = Vector("Journal of Graphs"))),
      "constraints.venues[0]" -> RC.DisagreesWithQuestion
    )
    rejected(
      req(Ranking, topics("distributed systems", "databases")),
      "constraints.topics[1]" -> RC.OneFilterOnly
    )
    rejected(
      req(
        Ranking,
        QueryConstraints.Empty.copy(topics = Vector("databases"), institutions = Vector("x"))
      ),
      "constraints.institutions[0]" -> RC.OneFilterOnly
    )
    rejected(
      req("Who is Alice Archer?", topics("databases")),
      "constraints.topics[0]" -> RC.AppliesToRanking
    )
  }

  test("constraints years: fill unstated years; disagreement and comparisons rejected") {
    val x = answered(
      req(Ranking, QueryConstraints.Empty.copy(yearFrom = Some(2016), yearTo = Some(2020)))
    )
    assertEquals(x.result.plan.windowLabel, Early)
    assertEquals(x.result.plan.param(PlanParameters.WindowStartYear), Some("2016"))
    assertEquals(x.result.plan.param(PlanParameters.WindowEndYear), Some("2020"))
    val since = "Which researchers have the most distinct coauthors since 2021?"
    assertEquals(
      answered(
        req(since, QueryConstraints.Empty.copy(yearFrom = Some(2021)))
      ).result.plan.windowLabel,
      ask(since).plan.windowLabel
    )
    rejected(
      req(since, QueryConstraints.Empty.copy(yearFrom = Some(2016))),
      "constraints.yearFrom" -> RC.DisagreesWithQuestion
    )
    rejected(
      req(since, QueryConstraints.Empty.copy(yearTo = Some(2020))),
      "constraints.yearTo" -> RC.YearOrder
    )
    rejected(
      req(Temporal, QueryConstraints.Empty.copy(yearFrom = Some(2016))),
      "constraints.yearFrom" -> RC.YearsForComparison
    )
  }

  test("analysis.rankingMetric: agreement only") {
    assert(
      run(
        req(
          Ranking,
          a = AnalysisOptions.Empty.copy(rankingMetric =
            Some(CollaborationMetric.DistinctCoauthorCount)
          )
        )
      ).isRight
    )
    rejected(
      req(
        Ranking,
        a = AnalysisOptions.Empty.copy(rankingMetric = Some(CollaborationMetric.PublicationCount))
      ),
      "analysis.rankingMetric" -> RC.DisagreesWithQuestion
    )
    rejected(
      req(
        "Who is Alice Archer?",
        a = AnalysisOptions.Empty.copy(rankingMetric = Some(CollaborationMetric.PublicationCount))
      ),
      "analysis.rankingMetric" -> RC.AppliesToRanking
    )
  }

  test("analysis include flags: agreement with the plan only") {
    val withTeams =
      "Which researchers have the most distinct coauthors, and which of them have the largest teams?"
    assert(
      run(req(withTeams, a = AnalysisOptions.Empty.copy(includeTeamSize = Some(true)))).isRight
    )
    assert(run(req(Ranking, a = AnalysisOptions.Empty.copy(includeTeamSize = Some(false)))).isRight)
    rejected(
      req(Ranking, a = AnalysisOptions(None, Some(true), Some(true), Some(true), Some(true))),
      "analysis.includeTeamSize" -> RC.DisagreesWithQuestion,
      "analysis.includeBridgeMetrics" -> RC.DisagreesWithQuestion,
      "analysis.includeCommunities" -> RC.DisagreesWithQuestion,
      "analysis.includePaths" -> RC.DisagreesWithQuestion
    )
    assert(run(req(Path, a = AnalysisOptions.Empty.copy(includePaths = Some(true)))).isRight)
    rejected(
      req(withTeams, a = AnalysisOptions.Empty.copy(includeTeamSize = Some(false))),
      "analysis.includeTeamSize" -> RC.DisagreesWithQuestion
    )
  }

  test("retrieval.graphLimit sets an unstated ranking limit; a stated one must agree") {
    val x = answered(req(Ranking, r = RetrievalOptions(Some(2), None, None)))
    assertEquals(x.result.plan.param(PlanParameters.Limit), Some("2"))
    val three = "Which 3 researchers have the most distinct coauthors?"
    assert(run(req(three, r = RetrievalOptions(Some(3), None, None))).isRight)
    rejected(
      req(three, r = RetrievalOptions(Some(5), None, None)),
      "retrieval.graphLimit" -> RC.DisagreesWithQuestion
    )
    rejected(
      req(Ranking, r = RetrievalOptions(Some(101), None, None)),
      "retrieval.graphLimit" -> RC.exceedsLimit(PlanParameters.MaxLimit)
    )
    rejected(
      req(Path, r = RetrievalOptions(Some(5), None, None)),
      "retrieval.graphLimit" -> RC.AppliesToRanking
    )
  }

  test("retrieval.vectorLimit is rejected; maxPathDepth must equal the plan's hop bound") {
    rejected(
      req(Ranking, r = RetrievalOptions(None, Some(30), None)),
      "retrieval.vectorLimit" -> RC.VectorLimitUnsupported
    )
    assert(run(req(Path, r = RetrievalOptions(None, None, Some(3)))).isRight)
    rejected(
      req(Path, r = RetrievalOptions(None, None, Some(2))),
      "retrieval.maxPathDepth" -> RC.PathDepthDiffers
    )
    rejected(
      req(Path, r = RetrievalOptions(None, None, Some(6))),
      "retrieval.maxPathDepth" -> RC.exceedsLimit(3)
    )
    rejected(
      req(Ranking, r = RetrievalOptions(None, None, Some(3))),
      "retrieval.maxPathDepth" -> RC.PathOnly
    )
  }

  test(
    "output: includeEvidence and includeScores are passed on; includeUncertainty=false rejected"
  ) {
    val x = answered(req(Ranking, o = OutputOptions(Some(false), Some(false), Some(true))))
    assertEquals(x.output, OutputSelection(false, false, true))
    rejected(
      req(Ranking, o = OutputOptions(None, None, Some(false))),
      "output.includeUncertainty" -> RC.UncertaintyRequired
    )
  }

  test("the README example request is rejected field by field, never partly applied") {
    val q = "Which researchers have the most distinct coauthors in distributed systems since 2016?"
    val r = ApiQueryRequest(
      q,
      QueryConstraints(Some(2016), Some(2026), Vector("distributed systems"), Vector(), Vector()),
      AnalysisOptions(
        Some(CollaborationMetric.DistinctCoauthorCount),
        Some(true),
        Some(true),
        Some(true),
        Some(true)
      ),
      RetrievalOptions(Some(100), Some(30), Some(6)),
      OutputOptions(Some(true), Some(true), Some(true)),
      ExecutionMode.Synchronous
    )
    rejected(
      r,
      "analysis.includeTeamSize" -> RC.DisagreesWithQuestion,
      "analysis.includeBridgeMetrics" -> RC.DisagreesWithQuestion,
      "analysis.includeCommunities" -> RC.DisagreesWithQuestion,
      "analysis.includePaths" -> RC.DisagreesWithQuestion,
      "retrieval.vectorLimit" -> RC.VectorLimitUnsupported,
      "retrieval.maxPathDepth" -> RC.exceedsLimit(3)
    )
  }

  test(
    "rejection reasons never repeat a request value; a refused question is Failed, not Rejected"
  ) {
    val secret = "zzq-untrusted-topic"
    run(req("Who is Alice Archer?", topics(secret))) match {
      case Left(QueryRequestError.Rejected(rs)) =>
        rs.foreach(x => assert(!x.reason.contains(secret)))
      case other => fail(s"$other")
    }
    assertEquals(
      run(ApiQueryRequest.of("Delete all researchers named Alice Archer")).left.map {
        case QueryRequestError.Failed(e) => e.code
        case other => fail(s"$other")
      },
      Left("UNSUPPORTED_OPERATION")
    )
    // Constraints never bypass a planner gate: a qualified ranking is refused with a constraint too.
    assertEquals(
      run(
        req(
          "Which researchers in the largest community have the most distinct coauthors?",
          topics("databases")
        )
      ).left.map {
        case QueryRequestError.Failed(e) => e.code
        case other => fail(s"$other")
      },
      Left("UNSUPPORTED_OPERATION")
    )
  }

  test("an invalid request or trace ID is a typed failure naming only field paths") {
    val bad = ApiQueryRequest.of(" Who is Alice Archer?")
    assertEquals(
      run(bad).left.map {
        case QueryRequestError.Failed(e) => (e.code, e.message.contains("Alice"))
        case other => fail(s"$other")
      },
      Left(("INVALID_REQUEST", false))
    )
    assertEquals(
      fresh().runRequest(ApiQueryRequest.of(Ranking), "not-a-run").left.map {
        case QueryRequestError.Failed(e) => e.code
        case other => fail(s"$other")
      },
      Left("INVALID_TRACE_ID")
    )
  }

  test("runRequest reports progress through every stage") {
    val seen = Vector.newBuilder[String]
    assert(
      fresh().runRequest(req(Ranking, topics("distributed systems")), TraceId, seen += _).isRight
    )
    assertEquals(seen.result(), Stages.All)
  }
}
