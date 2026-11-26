package scholarchain.tests.runtime

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}

import scala.collection.mutable

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.*
import scholarchain.storage.testkit.RuntimeFixture
import scholarchain.tests.runtime.T9Data.*

/**
 * Work order T9 section 1: the 36-question benchmark over the T9 fixture, checked against the
 * independent oracle ([[T9Oracle]]). Each question is one test; its checks are recorded per kind
 * (deterministic graph retrieval `GRAPH` and semantic retrieval `SEMANTIC` apart) and written, with
 * per-category counts and the runner's JSON Lines output, to `tests/target/t9-benchmark/` (build
 * output, never source). A failing check stays failing: it is a finding for the owner.
 */
class T9BenchmarkSuite extends FunSuite {

  import ClaimPredicate as P
  import QueryOperation as Op
  import AnswerReasonCode as RC
  import VerificationStatus as VS

  private val Wh = T9Oracle(Whole)
  private val Ea = T9Oracle(Early)
  private val La = T9Oracle(Late)

  private val questions: Vector[BenchmarkQuestion] = {
    val in = getClass.getResourceAsStream("/t9/benchmark-questions.jsonl")
    val text = new String(in.readAllBytes(), StandardCharsets.UTF_8)
    in.close()
    BenchmarkRunner.parse(text).fold(e => throw new IllegalStateException(e), identity)
  }

  // One fixture per workflow; the semantic fixture records every semantic query.
  private val fxDefault: RuntimeFixture = T9Fixture.build()
  private val fxSemantic: RuntimeFixture = T9Fixture.build()
  private val stub = new T9Fixture.SemanticStub(fxSemantic.graphRunId)
  private val workflows: Map[String, (RuntimeWorkflow, RuntimeFixture)] = Map(
    "default" -> (T9Fixture.workflow(fxDefault), fxDefault),
    "semantic" -> (T9Fixture.workflow(fxSemantic, semantic = Some(stub.stage)), fxSemantic)
  )

  // ---- helpers over the oracle ----

  private def pair(a: String, b: String) = T9Oracle.pair(a, b)

  private def metricValues(
      p: Probe,
      o: WindowOracle,
      pred: ClaimPredicate,
      metric: String,
      ids: Iterable[String]
  ): Unit =
    ids.foreach(r => p.value(pred, r, o.value(metric, r).get, window = Some(o.label)))

  private def edge(p: Probe, o: WindowOracle, a: String, b: String): Unit = {
    val (x, y) = pair(a, b)
    val ws = o.jointWorks(x, y)
    p.value(P.DirectCollaboration, x, ws.size.toString, obj = Some(y), window = Some(o.label))
    p.cites(P.DirectCollaboration, x, Set(EvidenceType.CoauthorEdge))
    p.values(P.SupportingWork, x, ws.map(_.id).toSet, obj = Some(y))
    ws.foreach { w =>
      p.value(P.WorkYear, w.id, w.year.toString)
      p.value(P.WorkTitle, w.id, w.title)
    }
  }

  private def path(p: Probe, o: WindowOracle, a: String, b: String): Unit = {
    val expected = o.shortestPath(a, b, 3)
    p.add(Kinds.Graph, s"oracle: a path exists within 3 hops", expected.isDefined, "path", expected)
    expected.foreach { ids =>
      val hops = ids.size - 1
      p.value(P.PathLength, ids.head, hops.toString, obj = Some(ids.last), window = Some(o.label))
      (1 to hops).foreach(i =>
        p.value(P.PathHop, ids(i - 1), i.toString, obj = Some(ids(i)), window = Some(o.label))
      )
      val gp = p.r.toVector.flatMap(_.bundle.items).filter(_.evidenceType == EvidenceType.GraphPath)
      p.add(
        Kinds.Graph,
        "GRAPH_PATH evidence holds the oracle path",
        gp.map(_.graphPath) == Vector(Some(ids)),
        Vector(ids),
        gp.map(_.graphPath)
      )
      ids.sliding(2).foreach { case Vector(x, y) => edge(p, o, x, y); case _ => () }
    }
  }

  private def teamSize(p: Probe, o: WindowOracle, r: String, subsetOk: Boolean = false): Unit = {
    p.value(P.MaximumCoauthorsOnOnePaper, r, o.M(r).toString, window = Some(o.label))
    p.cites(P.MaximumCoauthorsOnOnePaper, r, Set(EvidenceType.Metric))
    p.values(P.MaximumTeamWork, r, o.maxTeamWorks(r), subsetOk = subsetOk)
    val stated =
      p.as.filter(a => a.predicate == P.MaximumTeamWork && a.subjectId == r).map(_.value).distinct
    stated.foreach { w =>
      p.value(P.WorkAuthorCount, w, o.authorCount(w).toString)
      p.cites(P.WorkAuthorCount, w, Set(EvidenceType.WorkMetadata, EvidenceType.Authorship))
      p.add(
        Kinds.Graph,
        s"author count of $w = M_r + 1 (different quantities)",
        o.authorCount(w) == o.M(r) + 1,
        o.M(r) + 1,
        o.authorCount(w)
      )
    }
  }

  private def community(p: Probe, o: WindowOracle, r: String): Unit = {
    val c = o.communityOf(r)
    p.value(P.CommunityMembership, r, c, window = Some(o.label))
    p.value(P.CommunitySize, c, o.communitySize(c).toString, window = Some(o.label))
    o.crossCommunity.collect { case ((x, y), n) if x == c || y == c => (x, y, n) }.foreach {
      (x, y, n) =>
        p.value(P.CrossCommunityEdge, x, n.toString, obj = Some(y), window = Some(o.label))
    }
  }

  private def component(p: Probe, o: WindowOracle, r: String): Unit = {
    val c = o.componentOf(r)
    p.value(P.ComponentMembership, r, c, window = Some(o.label))
    p.value(P.ComponentSize, c, o.componentSize(c).toString, window = Some(o.label))
  }

  private def ranked(x: (Vector[T9Oracle.Ranked], Vector[T9Oracle.Ranked])): Vector[String] =
    (x._1 ++ x._2).map(_.researcherId)

  private def representative(p: Probe, o: WindowOracle, topic: String, topicName: String): Unit = {
    p.ops(Set(Op.ResearcherRanking, Op.MaximumTeamSize, Op.BridgeResearchers))
    p.window(o.label)
    val rk = o.ranking("DISTINCT_COAUTHOR_COUNT", 10, Some(o.eligibleByTopic(topic)))
    p.ranks("DISTINCT_COAUTHOR_COUNT", rk)
    p.rankFilters(Vector(EligibilityFilter(FilterKind.Topic, topicName, Some(topic))))
    ranked(rk).foreach { r =>
      p.value(P.DistinctCoauthorCount, r, o.C(r).toString, window = Some(o.label))
      teamSize(p, o, r, subsetOk = true)
      p.value(P.BridgeScore, r, T9Oracle.dec(o.bridge(r)._1), window = Some(o.label))
    }
    p.text(s"counts cover all their papers in ${o.label}")
    p.reasons(Set.empty, Set(RC.FilterRestrictedMetricUnavailable))
    p.verified()
  }

  private def semanticChecks(
      p: Probe,
      subject: String,
      calls: Vector[scholarchain.rag.context.SemanticQuery]
  ): Unit = {
    import Kinds.Semantic
    p.add(Semantic, "semantic retrieval called once", calls.size == 1, 1, calls.size)
    p.add(
      Semantic,
      "semantic query filtered to the resolved researcher",
      calls.map(_.filters.subjectId) == Vector(Some(subject)),
      Some(subject),
      calls.map(_.filters.subjectId)
    )
    val ctx = p.r.toVector.flatMap(_.descriptiveContext).map(_.vectorKey)
    val keys = Vector(T9Fixture.summaryKey(subject), T9Fixture.chunkKey(subject))
    p.add(
      Semantic,
      "descriptive context holds the retrieved items",
      ctx.toSet == keys.toSet,
      keys,
      ctx
    )
    val chunks =
      p.r.toVector.flatMap(_.bundle.items).filter(_.evidenceType == EvidenceType.TextChunk)
    p.add(
      Semantic,
      "chunk hit is a descriptive TEXT_CHUNK item",
      chunks.flatMap(_.chunkId) == Vector(T9Fixture.chunkKey(subject)),
      T9Fixture.chunkKey(subject),
      chunks.flatMap(_.chunkId)
    )
    val cited = p.r.toVector
      .flatMap(_.answer.claims)
      .flatMap(c => c.evidenceIds ++ c.assertions.flatMap(_.evidenceIds))
      .toSet
    p.add(
      Semantic,
      "no claim cites semantic context",
      chunks.forall(c => !cited.contains(c.evidenceId)),
      "none",
      chunks.map(_.evidenceId).filter(cited.contains)
    )
    p.add(
      Semantic,
      "context text never states a metric (999 absent)",
      !p.r.exists(_.answer.answerText.contains("999")),
      "absent",
      p.r.exists(_.answer.answerText.contains("999"))
    )
    p.add(
      Semantic,
      "injection text never in the answer",
      !p.r.exists(_.answer.answerText.contains("DETACH")),
      "absent",
      p.r.exists(_.answer.answerText.contains("DETACH"))
    )
  }

  // ---- the oracle: per question category and checks ----

  private val C = "DISTINCT_COAUTHOR_COUNT"

  private val expectations: Map[String, (Int, Probe => Unit)] = Map(
    // 1. Researcher ranking by C_r, W_r and the bridge measure.
    "T9-01" -> (
      1,
      p => {
        p.ops(Set(Op.ResearcherRanking)); p.window(Whole)
        val rk = Wh.ranking(C, 3); p.ranks(C, rk)
        metricValues(p, Wh, P.DistinctCoauthorCount, C, ranked(rk))
        p.absent(P.RankPosition, Some(Wendy)); p.verified()
      }
    ),
    "T9-02" -> (
      1,
      p => {
        p.ops(Set(Op.ResearcherRanking)); p.window(Whole)
        val rk = Wh.ranking("WEIGHTED_DEGREE", 3); p.ranks("WEIGHTED_DEGREE", rk)
        metricValues(p, Wh, P.WeightedDegree, "WEIGHTED_DEGREE", ranked(rk)); p.verified()
      }
    ),
    "T9-03" -> (
      1,
      p => {
        p.ops(Set(Op.ResearcherRanking)); p.window(Whole)
        val rk = Wh.ranking("BRIDGE_SCORE", 10); p.ranks("BRIDGE_SCORE", rk)
        metricValues(p, Wh, P.BridgeScore, "BRIDGE_SCORE", ranked(rk))
        p.param(PlanParameters.BridgeMeasureKey, Some(BridgeMeasure.ParticipationCoefficient.wire))
        p.text("participation coefficient"); p.verified()
      }
    ),
    // 2. Filtered rankings (eligibility, whole-window values; S3).
    "T9-04" -> (
      2,
      p => {
        p.ops(Set(Op.ResearcherRanking)); p.param(PlanParameters.Topic, Some("stream processing"))
        val rk = Wh.ranking(C, 10, Some(Wh.eligibleByTopic(Stream))); p.ranks(C, rk)
        p.rankFilters(
          Vector(EligibilityFilter(FilterKind.Topic, "stream processing", Some(Stream)))
        )
        metricValues(p, Wh, P.DistinctCoauthorCount, C, ranked(rk))
        p.value(P.RankPosition, Wendy, "1")
        p.text("counts cover all their papers in w2015-2024")
        p.reasons(Set.empty, Set(RC.FilterRestrictedMetricUnavailable)); p.verified()
      }
    ),
    "T9-05" -> (
      2,
      p => {
        p.ops(Set(Op.ResearcherRanking));
        p.param(PlanParameters.Venue, Some("Journal of Data Systems"))
        val rk = Wh.ranking("PUBLICATION_COUNT", 10, Some(Wh.eligibleByVenue(JDS)))
        p.ranks("PUBLICATION_COUNT", rk)
        p.rankFilters(
          Vector(EligibilityFilter(FilterKind.Venue, "Journal of Data Systems", Some(JDS)))
        )
        metricValues(p, Wh, P.PublicationCount, "PUBLICATION_COUNT", ranked(rk))
        p.text("counts cover all their papers in w2015-2024"); p.verified()
      }
    ),
    "T9-06" -> (
      2,
      p => {
        p.ops(Set(Op.ResearcherRanking));
        p.param(PlanParameters.Institution, Some("Eastlake Institute"))
        val rk = Wh.ranking(C, 10, Some(Wh.eligibleByInstitution(Eastlake))); p.ranks(C, rk)
        p.rankFilters(
          Vector(EligibilityFilter(FilterKind.Institution, "Eastlake Institute", Some(Eastlake)))
        )
        metricValues(p, Wh, P.DistinctCoauthorCount, C, ranked(rk))
        p.value(P.RankPosition, Nadia, "1");
        p.value(P.RankPosition, Wendy, "1") // a tie shares rank 1
        p.verified()
      }
    ),
    // 3. Maximum team size: M_r (coauthors) and the author count, with the producing works.
    "T9-07" -> (
      3,
      p => {
        p.ops(Set(Op.MaximumTeamSize));
        p.resolution("Mia Moss", ResolutionStatus.Resolved, Some(Mia), Set(Mia))
        teamSize(p, Wh, Mia); p.verified()
      }
    ),
    "T9-08" -> (
      3,
      p => {
        p.ops(Set(Op.MaximumTeamSize)); teamSize(p, Wh, Nadia); p.verified()
      }
    ),
    "T9-09" -> (
      3,
      p => {
        p.ops(Set(Op.MaximumTeamSize)); teamSize(p, Wh, Rosa); p.verified()
      }
    ),
    // 4. Direct collaboration and joint-publication counts.
    "T9-10" -> (
      4,
      p => {
        p.ops(Set(Op.DirectCollaboration)); edge(p, Wh, Nadia, Omar); p.verified()
      }
    ),
    "T9-11" -> (
      4,
      p => {
        p.ops(Set(Op.DirectCollaboration))
        p.add(
          Kinds.Graph,
          "oracle: no joint work",
          Wh.jointWorks(Nadia, Rosa).isEmpty,
          true,
          Wh.jointWorks(Nadia, Rosa).isEmpty
        )
        p.absent(P.DirectCollaboration); p.reasons(Set(RC.InsufficientEvidence)); p.notVerified()
      }
    ),
    "T9-12" -> (
      4,
      p => {
        p.ops(Set(Op.DirectCollaboration))
        Wh.neighbours(Priya).foreach { n =>
          val (x, y) = pair(Priya, n)
          p.value(
            P.DirectCollaboration,
            x,
            Wh.jointWorks(x, y).size.toString,
            obj = Some(y),
            window = Some(Whole)
          )
        }
        val pairs = p.as
          .filter(_.predicate == P.DirectCollaboration)
          .map(a => Set(a.subjectId) ++ a.objectId)
          .toSet
        p.add(
          Kinds.Graph,
          "listed coauthors are exactly the oracle's",
          pairs == Wh.neighbours(Priya).map(n => Set(Priya, n)),
          Wh.neighbours(Priya).size,
          pairs.size
        )
        p.value(P.DistinctCoauthorCount, Priya, Wh.C(Priya).toString, window = Some(Whole));
        p.verified()
      }
    ),
    "T9-13" -> (
      4,
      p => {
        p.ops(Set(Op.DirectCollaboration)); edge(p, Wh, Sami, Tara); p.verified()
      }
    ),
    // 5. Shortest paths and not-found within bounds.
    "T9-14" -> (
      5,
      p => {
        p.ops(Set(Op.ShortestPath)); path(p, Wh, Nadia, Xavier); p.verified()
      }
    ),
    "T9-15" -> (
      5,
      p => {
        p.ops(Set(Op.ShortestPath)); path(p, Wh, Priya, Wendy); p.verified()
      }
    ),
    "T9-16" -> (
      5,
      p => {
        p.ops(Set(Op.ShortestPath))
        p.add(
          Kinds.Graph,
          "oracle: no path within 3 hops",
          Wh.shortestPath(Omar, Mia, 3).isEmpty,
          "none",
          Wh.shortestPath(Omar, Mia, 3)
        )
        p.absent(P.PathLength); p.absent(P.PathHop)
        p.reasons(Set(RC.InsufficientEvidence)); p.notVerified(); p.text("a longer path may exist")
      }
    ),
    "T9-17" -> (
      5,
      p => {
        p.ops(Set(Op.ShortestPath)); p.param(PlanParameters.MaxHops, Some("1"))
        p.add(
          Kinds.Graph,
          "oracle: no path within 1 hop",
          Wh.shortestPath(Priya, Wendy, 1).isEmpty,
          "none",
          Wh.shortestPath(Priya, Wendy, 1)
        )
        p.absent(P.PathLength); p.reasons(Set(RC.InsufficientEvidence)); p.notVerified()
      }
    ),
    // 6. Components, communities, cross-community edges; bridge versus degree.
    "T9-18" -> (
      6,
      p => {
        p.ops(Set(Op.ConnectedComponent)); component(p, Wh, Nadia); p.verified()
      }
    ),
    "T9-19" -> (
      6,
      p => {
        p.ops(Set(Op.Community)); community(p, Wh, Wendy); p.verified()
      }
    ),
    "T9-20" -> (
      6,
      p => {
        p.ops(Set(Op.ConnectedComponent)); component(p, Wh, Zane); component(p, Wh, Nadia)
        p.add(
          Kinds.Graph,
          "oracle: different components",
          Wh.componentOf(Zane) != Wh.componentOf(Nadia),
          "different",
          ""
        )
        p.verified()
      }
    ),
    "T9-21" -> (
      6,
      p => {
        p.ops(Set(Op.BridgeResearchers))
        val (pc, ccd, cc) = Wh.bridge(Wendy)
        p.value(
          P.BridgeScore,
          Wendy,
          T9Oracle.dec(pc),
          window = Some(Whole),
          measure = Some("PARTICIPATION_COEFFICIENT")
        )
        p.value(
          P.BridgeScore,
          Wendy,
          T9Oracle.dec(ccd.toDouble),
          window = Some(Whole),
          measure = Some("CROSS_COMMUNITY_DEGREE")
        )
        p.value(
          P.BridgeScore,
          Wendy,
          T9Oracle.dec(cc.toDouble),
          window = Some(Whole),
          measure = Some("COMMUNITIES_CONNECTED")
        )
        p.value(P.DistinctCoauthorCount, Wendy, Wh.C(Wendy).toString, window = Some(Whole))
        p.value(P.Coreness, Wendy, Wh.coreness(Wendy).toString, window = Some(Whole))
        p.add(
          Kinds.Graph,
          "oracle: bridge leader is not the degree leader",
          Wh.C(Uma) > Wh.C(Wendy) && Wh.bridge(Wendy)._1 > Wh.bridge(Uma)._1,
          true,
          ""
        )
        p.text("not betweenness"); p.text("not the same as structural bridge importance");
        p.verified()
      }
    ),
    // 7. Temporal comparison across windows.
    "T9-22" -> (
      7,
      p => {
        p.ops(Set(Op.TemporalChange))
        p.value(P.DistinctCoauthorCount, Nadia, Ea.C(Nadia).toString, window = Some(Early))
        p.value(P.DistinctCoauthorCount, Nadia, La.C(Nadia).toString, window = Some(Late));
        p.verified()
      }
    ),
    "T9-23" -> (
      7,
      p => {
        p.ops(Set(Op.TemporalChange))
        p.value(P.TotalCoauthorOccurrences, Sami, Ea.T(Sami).toString, window = Some(Early))
        p.value(P.TotalCoauthorOccurrences, Sami, La.T(Sami).toString, window = Some(Late));
        p.verified()
      }
    ),
    "T9-24" -> (
      7,
      p => {
        p.ops(Set(Op.TemporalChange))
        p.add(Kinds.Graph, "oracle: no works in the early window", !Ea.has(Uma), false, Ea.has(Uma))
        val early = p.as.filter(a => a.subjectId == Uma && a.windowLabel.contains(Early))
        p.add(
          Kinds.Graph,
          "no value is stated for the window without works",
          early.isEmpty,
          "absent",
          early.map(_.value)
        )
        p.value(P.DistinctCoauthorCount, Uma, La.C(Uma).toString, window = Some(Late))
        p.reasons(Set(RC.InsufficientEvidence)); p.notVerified()
      }
    ),
    // 8. Ambiguous and unknown names.
    "T9-25" -> (
      8,
      p => {
        p.resolution("Yara Young", ResolutionStatus.Ambiguous, None, Set(Yara12, Yara13))
        p.candidateAffiliations(
          "Yara Young",
          Map(Yara12 -> Set(Eastlake), Yara13 -> Set(Westbrook))
        )
        p.abstained(true); p.reasons(Set(RC.IdentityAmbiguous)); p.noClaims(); p.text(Yara12);
        p.text(Yara13)
        p.status(Set(VS.Unsupported))
      }
    ),
    "T9-26" -> (
      8,
      p => {
        p.resolution("Yara Young", ResolutionStatus.Ambiguous, None, Set(Yara12, Yara13))
        p.resolution("Nadia Novak", ResolutionStatus.Resolved, Some(Nadia), Set(Nadia))
        p.abstained(true); p.reasons(Set(RC.IdentityAmbiguous)); p.noClaims()
      }
    ),
    "T9-27" -> (
      8,
      p => {
        p.resolution("Hugo Hart", ResolutionStatus.NotFound, None, Set.empty)
        p.abstained(true); p.reasons(Set(RC.IdentityNotFound)); p.noClaims()
      }
    ),
    // 9. Filter-restricted metrics (qualified partial or abstention) and unsupported operations.
    "T9-28" -> (
      9,
      p => {
        p.reasons(Set(RC.FilterRestrictedMetricUnavailable))
        p.status(Set(VS.PartiallySupported, VS.Unsupported))
        val restricted =
          Wh.worksOf(Wendy).filter(_.topics.contains(Stream)).flatMap(_.authors).toSet - Wendy
        p.add(
          Kinds.Graph,
          "oracle: topic-restricted and whole-window values differ",
          restricted.size.toLong != Wh.C(Wendy),
          Wh.C(Wendy),
          restricted.size
        )
        val cs = p.as
          .filter(a => a.predicate == P.DistinctCoauthorCount && a.subjectId == Wendy)
          .map(_.value)
        p.add(
          Kinds.Graph,
          "any breadth stated is the whole-window value, never the restricted one",
          cs.forall(_ == Wh.C(Wendy).toString),
          Wh.C(Wendy),
          cs
        )
        if (p.r.exists(!_.answer.abstained)) p.text("whole-window values")
      }
    ),
    "T9-29" -> (
      9,
      p => {
        p.reasons(Set(RC.FilterRestrictedMetricUnavailable))
        p.status(Set(VS.PartiallySupported, VS.Unsupported))
        val rk = Wh.ranking(C, 10, Some(Wh.eligibleByTopic(GraphMining)))
        if (p.as.exists(_.predicate == P.RankPosition)) p.ranks(C, rk)
        val cs = p.as.filter(_.predicate == P.DistinctCoauthorCount)
        p.add(
          Kinds.Graph,
          "breadth values are whole-window values",
          cs.forall(a => a.value == Wh.C(a.subjectId).toString),
          "whole-window",
          cs.map(a => s"${a.subjectId}=${a.value}")
        )
      }
    ),
    "T9-30" -> (9, p => p.refused("UNSUPPORTED_OPERATION", Some(RC.UnsupportedOperation))),
    // 10. The README representative query (README:45) adapted to the fixture.
    "T9-31" -> (10, p => representative(p, Wh, Stream, "stream processing")),
    "T9-32" -> (10, p => representative(p, La, Stream, "stream processing")),
    "T9-33" -> (10, p => representative(p, Wh, GraphMining, "graph mining")),
    // 11. Semantic explanation: context is descriptive only.
    "T9-34" -> (
      11,
      p => {
        p.ops(Set(Op.SemanticExplanation)); p.reasons(Set(RC.SemanticContextOnly)); p.notVerified()
      }
    ),
    "T9-35" -> (
      11,
      p => {
        p.ops(Set(Op.Community, Op.SemanticExplanation)); community(p, Wh, Wendy); p.verified()
      }
    ),
    "T9-36" -> (
      11,
      p => {
        p.ops(Set(Op.SemanticExplanation)); p.reasons(Set(RC.SemanticContextOnly)); p.notVerified()
      }
    )
  )

  private val semanticSubject: Map[String, String] =
    Map("T9-34" -> Nadia, "T9-35" -> Wendy, "T9-36" -> Sami)

  // ---- run, record, report ----

  final case class QResult(id: String, category: Int, question: String, checks: Vector[Check]) {
    def pass: Boolean = checks.forall(_.ok)
  }

  private val results = mutable.LinkedHashMap.empty[String, QResult]
  private val runnerResults = mutable.LinkedHashMap.empty[String, BenchmarkResult]

  test("the question file has 36 unique questions, each with an oracle, >= 3 per category") {
    assertEquals(questions.size, 36)
    assertEquals(questions.map(_.questionId).toSet, expectations.keySet)
    val perCat = expectations.values.groupBy(_._1).view.mapValues(_.size).toMap
    assertEquals(perCat.keySet, (1 to 11).toSet)
    assert(perCat.values.forall(_ >= 3), perCat.toString)
  }

  test("oracle self-check: the fixture holds the designed cases") {
    // The topic's top researcher lies outside the global top 3 by distinct coauthors.
    val global = ranked(Wh.ranking(C, 3)).toSet
    val topic = Wh.ranking(C, 10, Some(Wh.eligibleByTopic(Stream)))._1
    assertEquals(topic.head.researcherId, Wendy)
    assert(!global.contains(Wendy), global.toString)
    // The large-team paper: 6 authors, so M_r = 5 coauthors.
    assertEquals((Wh.M(Mia), Wh.authorCount(K(12))), (5L, 6L))
    // Bridge researcher with neighbours in three communities.
    assertEquals(Wh.bridge(Wendy), (0.625, 2L, 2L))
    // Zane has no coreness value; two researchers share a display name.
    assertEquals(Wh.value("CORENESS", Zane), None)
    assertEquals(Names.count(_._2 == "Yara Young"), 2)
    // Hand counts of the README quantities for Nadia Novak (w2015-2024).
    assertEquals(
      (Wh.P(Nadia), Wh.C(Nadia), Wh.T(Nadia), Wh.M(Nadia), Wh.W(Nadia)),
      (5L, 4L, 7L, 2L, 7L)
    )
    assertEquals(T9Oracle.dec(Wh.A(Nadia)), "1.4000")
  }

  questions.foreach { q =>
    val (cat, oracle) = expectations(q.questionId)
    test(s"${q.questionId} [category $cat] ${q.question.take(90)}") {
      val name = q.fixture.getOrElse("default")
      val (wf, fx) = workflows(name)
      val before = stub.queries.size
      val trace = BenchmarkRunner.traceIdOf(q.questionId)
      val outcome = wf.run(q.question, trace)
      val calls = stub.queries.drop(before).toVector
      val p = new Probe(outcome, fx)
      if (q.questionId != "T9-30") {
        if (p.answered()) { p.contractFloor(); p.auditFloor() }
      }
      oracle(p)
      semanticSubject.get(q.questionId).foreach(s => semanticChecks(p, s, calls))
      // The benchmark runner's record of the same question (same trace, same stores).
      val br = BenchmarkRunner.runOne(q, wf)
      runnerResults(q.questionId) = br
      outcome.foreach { r =>
        val det = r.bundle.items
          .filter(_.evidenceType.evidenceClass == EvidenceClass.Deterministic)
          .map(_.evidenceId)
        p.add(
          Kinds.Contract,
          "runner: deterministic evidence reported apart",
          br.deterministicEvidenceIds == det,
          det.size,
          br.deterministicEvidenceIds.size
        )
        p.add(
          Kinds.Contract,
          "runner: answer hash equals the audit hash",
          br.answerSha256.contains(r.audit.answerSha256),
          r.audit.answerSha256,
          br.answerSha256
        )
        p.add(
          Kinds.Contract,
          "runner: no descriptive item among deterministic IDs",
          br.deterministicEvidenceTypes.keySet.forall(_ != EvidenceType.TextChunk.wire),
          "none",
          br.deterministicEvidenceTypes.keySet
        )
      }
      val res = QResult(q.questionId, cat, q.question, p.checks)
      results(q.questionId) = res
      val failed = res.checks.filterNot(_.ok)
      assert(
        failed.isEmpty,
        failed
          .map(c => s"[${c.kind}] ${c.label}: expected ${c.expected}; actual ${c.actual}")
          .mkString("\n")
      )
    }
  }

  test("the runner output is byte-identical across runs on equal stores (fixed clock)") {
    def once(): String = {
      val fs = T9Fixture.build()
      val fs2 = T9Fixture.build()
      val st = new T9Fixture.SemanticStub(fs2.graphRunId)
      BenchmarkRunner.write(
        BenchmarkRunner.run(
          questions,
          Map(
            "default" -> T9Fixture.workflow(fs),
            "semantic" -> T9Fixture.workflow(fs2, semantic = Some(st.stage))
          )
        )
      )
    }
    val (a, b) = (once(), once())
    assertEquals(a, b)
    val s = BenchmarkRunner.summary(
      BenchmarkRunner.run(
        questions,
        Map(
          "default" -> T9Fixture.workflow(T9Fixture.build()),
          "semantic" -> T9Fixture.workflow(
            T9Fixture.build(),
            semantic = Some(new T9Fixture.SemanticStub(fxSemantic.graphRunId).stage)
          )
        )
      )
    )
    assertEquals(s.questions, 36)
    assertEquals(s.questionsWithSemanticContext, 3)
  }

  override def afterAll(): Unit = {
    val dir = outputDir
    Files.createDirectories(dir)
    val rs = results.values.toVector
    def counts(xs: Vector[Check]) =
      ujson.Obj("passed" -> xs.count(_.ok), "failed" -> xs.count(!_.ok), "total" -> xs.size)
    val json = ujson.Obj(
      "workOrder" -> "T9",
      "fixture" -> "tests/src/test/scala/scholarchain/tests/runtime/T9Fixture.scala",
      "graphRunId" -> fxDefault.graphRunId,
      "questions" -> ujson
        .Obj("passed" -> rs.count(_.pass), "failed" -> rs.count(!_.pass), "total" -> rs.size),
      "byCategory" -> ujson.Obj.from(rs.groupBy(_.category).toVector.sortBy(_._1).map { (c, xs) =>
        c.toString -> ujson.Obj(
          "passed" -> xs.count(_.pass),
          "failed" -> xs.count(!_.pass),
          "questions" -> ujson.Arr.from(xs.map(_.id))
        )
      }),
      "checksByKind" -> ujson.Obj.from(
        rs.flatMap(_.checks).groupBy(_.kind).toVector.sortBy(_._1).map((k, xs) => k -> counts(xs))
      ),
      "deterministicGraphRetrieval" -> counts(rs.flatMap(_.checks).filter(_.kind == Kinds.Graph)),
      "semanticRetrieval" -> counts(rs.flatMap(_.checks).filter(_.kind == Kinds.Semantic)),
      "results" -> ujson.Arr.from(rs.map { r =>
        ujson.Obj(
          "questionId" -> r.id,
          "category" -> r.category,
          "question" -> r.question,
          "pass" -> r.pass,
          "failedChecks" -> ujson.Arr.from(
            r.checks
              .filterNot(_.ok)
              .map(c =>
                ujson.Obj(
                  "kind" -> c.kind,
                  "label" -> c.label,
                  "expected" -> c.expected,
                  "actual" -> c.actual
                )
              )
          ),
          "checks" -> counts(r.checks)
        )
      })
    )
    Files.writeString(dir.resolve("t9-results.json"), ujson.write(json, indent = 2) + "\n")
    Files.writeString(
      dir.resolve("t9-runner-output.jsonl"),
      BenchmarkRunner.write(questions.flatMap(q => runnerResults.get(q.questionId)))
    )
    println(
      s"T9 benchmark: questions passed ${rs.count(_.pass)} / ${rs.size}; GRAPH ${counts(rs.flatMap(_.checks).filter(_.kind == Kinds.Graph))}; SEMANTIC ${counts(rs.flatMap(_.checks).filter(_.kind == Kinds.Semantic))}; results in $dir"
    )
    rs.groupBy(_.category).toVector.sortBy(_._1).foreach { (c, xs) =>
      println(
        s"T9 category $c: passed ${xs.count(_.pass)} / ${xs.size}; failed ${xs.filterNot(_.pass).map(_.id).mkString(",")}"
      )
    }
  }

  /** `tests/target/t9-benchmark` (from the test-classes directory). */
  private def outputDir: Path = {
    val classes = Paths.get(getClass.getProtectionDomain.getCodeSource.getLocation.toURI)
    classes.getParent.getParent.resolve("t9-benchmark")
  }
}
