package scholarchain.tests.runtime

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.core.validation.RuntimeValidators
import scholarchain.rag.runtime.*
import scholarchain.storage.load.{LoadError, RecordSource, RowError}
import scholarchain.storage.repo.{KeyValueOps, ResearcherMetricCache}
import scholarchain.storage.testkit.{FakeKeyValueTable, RuntimeFixture}
import scholarchain.tests.runtime.T9Data.*

/**
 * Work order T9-2: independent adversarial tests of the R-P9 repairs (M1-M3, m3, m4) and the D9-3
 * N5 core rule, end to end through the offline workflow and scripted model transports. Expected
 * values come from [[T9Oracle]] (plain Scala over [[T9Data]]) and from the fixed sentence shapes
 * documented in RAG.md sections 13.8-13.9 and modules/core/CONTRACTS.md; never from rag's verifier
 * or renderer.
 */
object T9RepairData {

  /** Display names and work titles (the labels the fixed templates print). */
  val Labels: Map[String, String] = Names.toMap ++ Works.map(w => w.id -> w.title).toMap

  /** `Name (ID)`, the fixed label of a researcher or work (RAG.md section 13.8). */
  def who(id: String): String = s"${Labels(id)} ($id)"

  /** One fixed single-subject sentence: `<label>[ in <window>]: <term> <value>; ...`. */
  def sentence(subject: String, window: Option[String], parts: Vector[(String, String)]): String =
    who(subject) + window.fold("")(w => s" in $w") + ": " +
      parts.map((t, v) => s"$t $v").mkString("; ") + "."

  /** The S3 topic filter sentence (decision S3; RAG.md section 13.8). */
  def topicSentence(topic: String, window: String): String =
    s"Among researchers with at least one paper on the topic \"$topic\" in $window; " +
      s"counts cover all their papers in $window."

  private def metricCache(base: RuntimeFixture, ms: Vector[ResearcherMetricsV2]) = {
    val table = new FakeKeyValueTable(RuntimeFixture.MetricTableName)
    val cache = new ResearcherMetricCache(KeyValueOps(table, base.retrier), 300000L)
    ms.foreach(m => cache.put(m).fold(e => throw new IllegalStateException(e.message), identity))
    table
  }

  /**
   * The T9 fixture where `r` has no bridge value at all: the metric records (S3 and DynamoDB) carry
   * `bridgeScore = None` (and no measure) and the `BridgeMetric` rows of `r` are moved to a
   * researcher ID that is not in the graph (so every table file keeps its row count).
   */
  def withoutBridge(r: String): RuntimeFixture = {
    val base = T9Fixture.build()
    def patch(m: ResearcherMetricsV2): ResearcherMetricsV2 =
      if (m.researcherId == r) m.copy(bridgeScore = None, bridgeMeasure = None) else m
    val patched = base.metrics.map(patch)
    val oldM = base.sources.metrics
    val ms = new RecordSource[ResearcherMetricsV2] {
      def read(f: LoadFile): Either[LoadError, Vector[Either[RowError, ResearcherMetricsV2]]] =
        oldM.read(f).map(_.map(_.map(patch)))
    }
    val elsewhere = RuntimeFixture.researcherId(999)
    val oldB = base.sources.bridges
    val bs = new RecordSource[BridgeMetric] {
      def read(f: LoadFile): Either[LoadError, Vector[Either[RowError, BridgeMetric]]] =
        oldB
          .read(f)
          .map(_.map(_.map(b => if (b.researcherId == r) b.copy(researcherId = elsewhere) else b)))
    }
    base.copy(
      metricTable = metricCache(base, patched),
      sources = base.sources.copy(metrics = ms, bridges = bs),
      metrics = patched
    )
  }

  /** The T9 fixture with one researcher vertex's identity status replaced. */
  def withIdentityStatus(r: String, status: String): RuntimeFixture = {
    val fx = T9Fixture.build()
    val v = fx.graph.snapshot.vertices(r)
    fx.graph.seedVertex(v.copy(properties = v.properties + ("identityStatus" -> status)))
    fx
  }
}

/** Shared checks of the T9-2 suites. */
trait T9RepairHelpers extends T9AdversarialHelpers { self: FunSuite =>

  val Wide: RuntimeBudgets = RuntimeBudgets(contextChars = 200000)

  def atMostPartial(r: WorkflowResult): Unit =
    assert(
      Set(
        VerificationStatus.PartiallySupported,
        VerificationStatus.Unsupported,
        VerificationStatus.Conflicting
      ).contains(r.answer.verificationStatus),
      s"status ${r.answer.verificationStatus} (reasons ${r.answer.reasonCodes})"
    )

  def verifiedClaims(r: WorkflowResult): Vector[AnswerClaim] =
    r.answer.claims.filter(_.verificationStatus == VerificationStatus.Verified)

  /** Runs one scripted draft (one model call) for `q`. */
  def drafted(q: String, reply: String): (WorkflowResult, T9ScriptedTransport) = {
    val t = new T9ScriptedTransport(Vector(reply))
    val r = ask(model(T9Fixture.build(), t, Wide), q)
    floor(r)
    assertEquals(t.calls, 1, s"the draft is schema-valid (one call): ${r.answer.reasonCodes}")
    (r, t)
  }
}

/**
 * R-P9 M1: model prose whose meaning differs from the verified assertions. In every case the
 * assertions are right and the wording is wrong. The final text of every VERIFIED claim must hold
 * none of the drafted wording and must equal the fixed rendering of the oracle values.
 */
class T9ProseRepairSuite extends FunSuite with T9RepairHelpers {

  import ClaimPredicate as P
  import T9RepairData.*

  private val Wh = T9Oracle(Whole)
  private val teamQ = "What is the largest team Mia Moss has worked in?"
  private val breadthQ = "How many distinct coauthors does Nadia Novak have?"

  private lazy val team = ask(T9Fixture.workflow(T9Fixture.build()), teamQ)
  private lazy val breadth = ask(T9Fixture.workflow(T9Fixture.build()), breadthQ)

  private def teamAssertions(withYear: Boolean): Vector[ClaimAssertion] = {
    val m = find(team, P.MaximumCoauthorsOnOnePaper, Mia, Some(Whole))
    val mt = find(team, P.MaximumTeamWork, Mia, Some(Whole))
    val n = find(team, P.WorkAuthorCount, K(12))
    val y = find(team, P.WorkYear, K(12))
    assertEquals(
      (m.value, mt.value, n.value, y.value),
      (
        Wh.M(Mia).toString,
        K(12),
        Wh.authorCount(K(12)).toString,
        Wh.year(K(12)).toString
      ),
      "oracle"
    )
    assert(Wh.maxTeamWorks(Mia).contains(K(12)), "oracle: k12 is Mia's maximum-team work")
    Vector(m, mt, n) ++ Option.when(withYear)(y).toVector
  }

  private def nadia(ps: ClaimPredicate*): Vector[ClaimAssertion] =
    ps.toVector.map(p => find(breadth, p, Nadia, Some(Whole)))

  /** The single drafted claim: VERIFIED, rendered exactly as `expected`, no bad fragment kept. */
  private def proseCase(
      q: String,
      text: String,
      xs: Vector[ClaimAssertion],
      expected: String,
      bad: Vector[String]
  ): Unit = {
    val (r, _) = drafted(q, draft(text -> xs))
    val vs = verifiedClaims(r)
    assertEquals(r.answer.claims.size, 1, r.answer.answerText)
    assertEquals(vs.size, 1, s"the right assertions verify: ${r.verification}")
    vs.foreach { c =>
      assertEquals(c.text, expected, "VERIFIED claim text is the rendering of the oracle values")
      bad.foreach(b =>
        assert(
          !c.text.toLowerCase.contains(b.toLowerCase),
          s"VERIFIED claim keeps drafted wording '$b': ${c.text}"
        )
      )
    }
    assert(!r.answer.answerText.contains(text), "the drafted sentence reached the answer text")
    r.verification.foreach(o =>
      assert(o.textSource != TextSource.Draft, s"a claim kept its drafted text: $o")
    )
  }

  private def mia(withYear: Boolean): String = {
    val work = Vector("authors" -> Wh.authorCount(K(12)).toString) ++
      Option.when(withYear)("year" -> Wh.year(K(12)).toString).toVector
    sentence(
      Mia,
      Some(Whole),
      Vector(
        "maximum coauthors on one paper" -> Wh.M(Mia).toString,
        "maximum-team work" -> who(K(12))
      )
    ) + " " + sentence(K(12), None, work)
  }

  test("M1(a): an author count worded as 'coauthors' is never kept") {
    // 6 is the work's author count; Mia has 5 coauthors on it (safeguard 3).
    proseCase(
      teamQ,
      s"Mia Moss has ${Wh.authorCount(K(12))} coauthors on her maximum-team work ${Labels(K(12))}.",
      teamAssertions(withYear = false),
      mia(withYear = false),
      Vector(s"${Wh.authorCount(K(12))} coauthors", "her maximum-team")
    )
  }

  test("M1(b): two values of one sentence swapped crosswise are never kept") {
    val c = Wh.C(Nadia)
    val m = Wh.M(Nadia)
    assertNotEquals(c, m, "oracle: the two values differ")
    proseCase(
      breadthQ,
      s"Nadia Novak has $m distinct coauthors, and at most $c coauthors on one paper.",
      nadia(P.DistinctCoauthorCount, P.MaximumCoauthorsOnOnePaper),
      sentence(
        Nadia,
        Some(Whole),
        Vector("distinct coauthors" -> c.toString, "maximum coauthors on one paper" -> m.toString)
      ),
      Vector(s"$m distinct", s"at most $c", "Nadia Novak has")
    )
  }

  private val c = Wh.C(Nadia)
  private val forms = Vector(
    "ordinal rank" -> (s"Nadia Novak is ranked 2nd with $c distinct coauthors." -> Vector(
      "2nd",
      "ranked"
    )),
    "number word" -> ("Nadia Novak has four distinct coauthors." -> Vector("four")),
    "negation" -> (s"Nadia Novak does not have $c distinct coauthors." -> Vector("not", "does")),
    "comparative" -> (s"Nadia Novak has more than $c distinct coauthors." -> Vector(
      "more than"
    )),
    "superlative" -> (s"Nadia Novak has the most distinct coauthors of anyone, $c." -> Vector(
      "the most",
      "anyone"
    )),
    "lowercase topic restriction" ->
      (s"Nadia Novak has $c distinct coauthors on graph mining papers." -> Vector(
        "graph mining",
        "papers"
      ))
  )

  forms.foreach { case (label, (text, bad)) =>
    test(s"M1(c): $label is never kept") {
      assertEquals(c, 4L, "oracle: 'four' is the right value as a word")
      proseCase(
        breadthQ,
        text,
        nadia(P.DistinctCoauthorCount),
        sentence(Nadia, Some(Whole), Vector("distinct coauthors" -> c.toString)),
        bad
      )
    }
  }

  test("M1(d): a number equal to a work year is never kept as a metric value") {
    val y = Wh.year(K(12))
    proseCase(
      teamQ,
      s"Mia Moss has $y coauthors on ${Labels(K(12))}, published in $y.",
      teamAssertions(withYear = true),
      mia(withYear = true),
      Vector(s"$y coauthors", "published in")
    )
  }

  test("M1: a draft mixing every bad form keeps none of them in any claim, any status") {
    val xs = nadia(P.DistinctCoauthorCount, P.MaximumCoauthorsOnOnePaper)
    val texts = forms.map(_._2._1)
    val (r, _) = drafted(breadthQ, draft(texts.map(_ -> xs)*))
    texts.foreach(t => assert(!r.answer.answerText.contains(t), s"drafted text kept: $t"))
    r.answer.claims.foreach(c =>
      Vector("2nd", "four", "does not", "more than", "the most", "graph mining").foreach(b =>
        assert(!c.text.contains(b), s"claim (${c.verificationStatus}) keeps '$b': ${c.text}")
      )
    )
  }
}

/**
 * R-P9 M2: a filtered ranking whose draft strips the eligibility filters and the rank assertions.
 * Every claim about a researcher of the filtered ranking still carries the S3 sentence, and no
 * claim reads as topic-restricted.
 */
class T9AppliedFilterSuite extends FunSuite with T9RepairHelpers {

  import ClaimPredicate as P
  import T9RepairData.*

  private val Wh = T9Oracle(Whole)
  private val q = "Which researchers have the most distinct coauthors in graph mining?"
  private val s3 = topicSentence("graph mining", Whole)

  // Revised in work order T9-3 to the human closing decision G9-6 (an assertion whose subject was
  // selected under an applied filter in the same window but which omits that filter is rejected:
  // not VERIFIED, never rewritten, never shown unfiltered). The pre-G9-6 version required every
  // such claim to survive (`about.size == ranked.size`).
  test(
    "M2 (G9-6): a draft that strips the applied filter is never VERIFIED or shown unfiltered; kept claims carry the filter and the S3 sentence"
  ) {
    val base = ask(T9Fixture.workflow(T9Fixture.build(), RuntimeSettings(budgets = Wide)), q)
    val eligible = Wh.eligibleByTopic(GraphMining)
    val (rows, ties) = Wh.ranking("DISTINCT_COAUTHOR_COUNT", 10, Some(eligible))
    val ranked = (rows ++ ties).map(_.researcherId)
    assertEquals(ranked.toSet, eligible, "oracle: every eligible researcher is listed")
    // The draft: per researcher only the metric assertion, with no filter, and topic-restricted,
    // rank-asserting wording.
    val claims = ranked.map { id =>
      val full = find(base, P.DistinctCoauthorCount, id, Some(Whole))
      assert(
        full.eligibilityFilters.map(f => (f.kind, f.resolvedId)) ==
          Vector((FilterKind.Topic, Some(GraphMining))),
        s"precondition: ${Labels(id)} was selected under the topic filter"
      )
      val a = full.copy(eligibilityFilters = Vector())
      s"${Labels(id)} is a top graph mining researcher with ${a.value} distinct coauthors on graph mining papers." -> Vector(
        a
      )
    }
    val (r, _) = drafted(q, draft(claims*))
    assert(!as(r).exists(_.predicate == P.RankPosition), "a rank survived without the draft")
    // Every drafted claim omitted the applied filter: none is VERIFIED (and none is rewritten
    // into a VERIFIED claim).
    assertEquals(r.verification.map(_.draftIndex).toSet, ranked.indices.toSet, "one outcome each")
    r.verification.foreach(o =>
      assertNotEquals(o.status, VerificationStatus.Verified, s"a filter-omitting draft: $o")
    )
    val about = r.answer.claims.filter(c => c.assertions.exists(a => ranked.contains(a.subjectId)))
    assertEquals(
      about.filter(_.verificationStatus == VerificationStatus.Verified),
      Vector(),
      r.answer.answerText
    )
    atMostPartial(r)
    // Whatever is kept about a filter-selected subject is never unfiltered: it carries the filter,
    // the S3 sentence and WHOLE_WINDOW, and never reads as topic-restricted or ranked.
    about.foreach { c =>
      val id = c.assertions.head.subjectId
      c.assertions
        .filter(a => ranked.contains(a.subjectId) && a.windowLabel.contains(Whole))
        .foreach { a =>
          assertEquals(
            a.eligibilityFilters.map(f => (f.kind, f.resolvedId)),
            Vector((FilterKind.Topic, Some(GraphMining))),
            s"kept claim shown unfiltered: ${c.text}"
          )
          assertEquals(a.metricScope, Some(MetricScope.WholeWindow))
        }
      assert(c.text.contains(s3), s"claim about ${Labels(id)} lacks the S3 sentence: ${c.text}")
      val rest = c.text.replace(s3, "")
      Vector("graph mining", "top", "rank", "papers").foreach(b =>
        assert(!rest.contains(b), s"claim reads as topic-restricted or ranked ('$b'): ${c.text}")
      )
    }
    claims.foreach((text, _) => assert(!r.answer.answerText.contains(text), "drafted text kept"))
    // NIT-5 (R-P9-4, work order T9-5): a dropped filter must not be rewritten into a kept claim of
    // any status (PARTIALLY_SUPPORTED included) whose stored assertion lacks the filter. Every
    // stored assertion of a kept claim about a filter-selected subject, of the drafted predicate or
    // in any window, carries the topic filter, in the plan window only, WHOLE_WINDOW.
    r.answer.claims.foreach { c =>
      c.assertions
        .filter(a =>
          ranked.contains(a.subjectId) &&
            (a.predicate == P.DistinctCoauthorCount || a.windowLabel.isDefined)
        )
        .foreach { a =>
          assertEquals(
            a.eligibilityFilters.map(f => (f.kind, f.resolvedId)),
            Vector((FilterKind.Topic, Some(GraphMining))),
            s"kept ${c.verificationStatus.wire} claim stores ${a.predicate.wire} of " +
              s"${a.subjectId} without the applied filter: ${c.text}"
          )
          assertEquals(a.windowLabel, Some(Whole), s"rewritten into another window: ${c.text}")
          assertEquals(a.metricScope, Some(MetricScope.WholeWindow), c.text)
        }
    }
    // The stored audit agrees with the answer (no unfiltered claim hidden behind the status).
    assertEquals(
      (r.audit.verificationStatus, r.audit.abstained),
      (r.answer.verificationStatus, r.answer.abstained)
    )
    // When nothing is kept about the ranked subjects, no ranked subject is named without the S3
    // sentence (the abstaining case checks something, too).
    if (about.isEmpty)
      claims.foreach((_, xs) =>
        xs.foreach(a =>
          assert(
            !r.answer.answerText.contains(s"${Labels(a.subjectId)} (${a.subjectId})") ||
              r.answer.answerText.contains(s3),
            s"a ranked subject is named without the S3 sentence: ${r.answer.answerText}"
          )
        )
      )
  }

  test("M2: a draft that drops the filter only from the metric assertion keeps the S3 sentence") {
    val base = ask(T9Fixture.workflow(T9Fixture.build(), RuntimeSettings(budgets = Wide)), q)
    val rank = find(base, P.RankPosition, Uma, Some(Whole))
    val c =
      find(base, P.DistinctCoauthorCount, Uma, Some(Whole)).copy(eligibilityFilters = Vector())
    val (r, _) =
      drafted(q, draft(s"Uma Ueda has ${Wh.C(Uma)} graph mining coauthors." -> Vector(rank, c)))
    val claims = r.answer.claims.filter(_.assertions.exists(_.subjectId == Uma))
    assert(claims.nonEmpty, r.answer.answerText)
    claims.foreach { cl =>
      assert(cl.text.contains(s3), cl.text)
      assert(!cl.text.replace(s3, "").contains("graph mining"), cl.text)
    }
  }
}

/**
 * R-P9 M3: a requested metric with no stored value is INSUFFICIENT_EVIDENCE with a "not computed"
 * disclosure naming the metric, at most PARTIALLY_SUPPORTED, and no value is invented.
 */
class T9MissingMetricSuite extends FunSuite with T9RepairHelpers {

  import ClaimPredicate as P
  import T9RepairData.*

  private val Wh = T9Oracle(Whole)

  /**
   * Every M3 obligation is checked; one failure lists all that are not met (expected vs actual).
   */
  private def notComputed(r: WorkflowResult, metric: String, id: String): Unit = {
    val partial = Set(
      VerificationStatus.PartiallySupported,
      VerificationStatus.Unsupported,
      VerificationStatus.Conflicting
    )
    val problems = Vector(
      Option.when(!r.answer.reasonCodes.contains(AnswerReasonCode.InsufficientEvidence))(
        s"expected reason INSUFFICIENT_EVIDENCE, actual ${r.answer.reasonCodes.map(_.wire)}"
      ),
      Option.when(!partial.contains(r.answer.verificationStatus))(
        s"expected status at most PARTIALLY_SUPPORTED, actual ${r.answer.verificationStatus.wire}"
      ),
      Option.when(!r.answer.answerText.contains(s"The $metric is not computed for $id"))(
        s"expected the disclosure 'The $metric is not computed for $id', absent"
      )
    ).flatten
    assert(problems.isEmpty, problems.mkString("\n") + "\nanswer text:\n" + r.answer.answerText)
  }

  test("M3: coreness asked for Zane Zito (no stored coreness)") {
    assertEquals(Wh.value("CORENESS", Zane), None, "oracle")
    val r = ask(T9Fixture.workflow(T9Fixture.build()), "What is the coreness of Zane Zito?")
    floor(r)
    notComputed(r, "coreness", Zane)
    assert(!as(r).exists(a => a.predicate == P.Coreness && a.subjectId == Zane), tuples(r).toString)
    r.answer.claims.foreach(c => assert(!c.text.contains("coreness"), c.text))
    // The other stated values are the oracle's.
    assertEquals(find(r, P.DistinctCoauthorCount, Zane, Some(Whole)).value, Wh.C(Zane).toString)
  }

  test("M3 control: coreness asked for Wendy Wu (stored) is stated with the oracle value") {
    val r = ask(T9Fixture.workflow(T9Fixture.build()), "What is the coreness of Wendy Wu?")
    floor(r)
    assertEquals(find(r, P.Coreness, Wendy, Some(Whole)).value, Wh.coreness(Wendy).toString)
    assert(!r.answer.answerText.contains("not computed for"), r.answer.answerText)
  }

  test("M3: a named bridge question with no BridgeMetric row") {
    val r = ask(
      T9Fixture.workflow(withoutBridge(Wendy)),
      "How important is Wendy Wu as a bridge between communities?"
    )
    floor(r)
    notComputed(r, "bridge score (participation coefficient)", Wendy)
    assert(
      !as(r).exists(a => a.predicate == P.BridgeScore && a.subjectId == Wendy),
      tuples(r).toString
    )
    r.answer.claims.foreach(c => assert(!c.text.contains("bridge score"), c.text))
  }

  test("M3: a bridge ranking with a missing bridge row for a ranked researcher") {
    val q =
      "Which 3 researchers have the most distinct coauthors, and which of them are most important for connecting otherwise separate collaboration communities?"
    val r = ask(T9Fixture.workflow(withoutBridge(Uma)), q)
    floor(r)
    val (rows, ties) = Wh.ranking("DISTINCT_COAUTHOR_COUNT", 3)
    assertEquals(rows.head.researcherId, Uma, "oracle: Uma Ueda ranks first")
    assert(r.plan.has(QueryOperation.BridgeResearchers), r.plan.ops.toString)
    assert(
      !as(r).exists(a => a.predicate == P.BridgeScore && a.subjectId == Uma),
      tuples(r).toString
    )
    // The others keep their oracle bridge values.
    (rows ++ ties).map(_.researcherId).filterNot(_ == Uma).foreach { id =>
      assertEquals(
        find(r, P.BridgeScore, id, Some(Whole)).value,
        T9Oracle.dec(Wh.bridge(id)._1),
        Labels(id)
      )
    }
    notComputed(r, "bridge score", Uma)
  }

  test("M3: a ranking by bridge score never ranks or values a researcher with no bridge value") {
    val r = ask(
      T9Fixture.workflow(withoutBridge(Wendy)),
      "Which researchers are the strongest bridges between communities?"
    )
    floor(r)
    val eligible = Wh.members.toSet - Wendy
    val (rows, ties) = Wh.ranking("BRIDGE_SCORE", 10, Some(eligible))
    val got = as(r).filter(_.predicate == P.RankPosition).map(a => a.subjectId -> a.value).toMap
    assertEquals(got, (rows ++ ties).map(x => x.researcherId -> x.rank.toString).toMap)
    assert(!as(r).exists(a => a.subjectId == Wendy), tuples(r).filter(_.contains(Wendy)).toString)
    atMostPartial(r)
    assert(
      r.answer.answerText.contains("without a recorded value are excluded"),
      r.answer.answerText
    )
  }
}

/** R-P9 m3 and m4, and D9-3 N5 (core `answerAgainstBundle`). */
class T9MinorRepairSuite extends FunSuite with T9RepairHelpers {

  import ClaimPredicate as P
  import T9RepairData.*

  private val Wh = T9Oracle(Whole)
  private val listQ = "Who are the direct coauthors of Priya Patel?"

  private def listing(limit: Int): WorkflowResult = {
    val r = ask(
      T9Fixture.workflow(
        T9Fixture.build(),
        RuntimeSettings(budgets = RuntimeBudgets(neighbourLimit = limit))
      ),
      listQ
    )
    floor(r)
    r
  }

  test("m3: a cut coauthor listing is BUDGET_EXCEEDED and not VERIFIED; a full one is not cut") {
    val n = Wh.C(Priya).toInt
    assert(n >= 2, "oracle: Priya has at least two coauthors")
    val cut = listing(n - 1)
    assert(cut.answer.reasonCodes.contains(AnswerReasonCode.BudgetExceeded))
    atMostPartial(cut)
    assertEquals(
      cut.answer.claims.count(_.assertions.exists(_.predicate == P.DirectCollaboration)),
      n - 1
    )
    val full = listing(n)
    assert(
      !full.answer.reasonCodes.contains(AnswerReasonCode.BudgetExceeded),
      full.answer.reasonCodes.toString
    )
    assertEquals(
      as(full)
        .filter(a => a.predicate == P.DirectCollaboration)
        .flatMap(a => Vector(a.subjectId) ++ a.objectId.toVector)
        .filterNot(_ == Priya)
        .toSet,
      Wh.neighbours(Priya)
    )
  }

  test("m4: a lone SINGLETON_UNDECIDED link abstains with a reason") {
    val r = ask(
      T9Fixture.workflow(withIdentityStatus(Liam, "SINGLETON_UNDECIDED")),
      "How many distinct coauthors does Liam Lund have?"
    )
    floor(r)
    assertEquals(
      r.resolutions.map(x => (x.status, x.selectedResearcherId)),
      Vector((ResolutionStatus.NotFound, None))
    )
    assert(r.answer.abstained)
    assertEquals(r.answer.verificationStatus, VerificationStatus.Unsupported)
    assert(r.answer.claims.isEmpty)
    assert(r.answer.reasonCodes.contains(AnswerReasonCode.InsufficientEvidence))
    assert(r.answer.answerText.contains("SINGLETON_UNDECIDED"), r.answer.answerText)
    assert(r.answer.answerText.contains(Liam), r.answer.answerText)
    assert(!r.answer.answerText.contains(s"distinct coauthors ${Wh.C(Liam)}"), r.answer.answerText)
  }

  private lazy val path =
    ask(
      T9Fixture.workflow(T9Fixture.build()),
      "What is the shortest path between Nadia Novak and Xavier Xu?"
    )

  /** The path answer, with the GRAPH_PATH item of `p` routed through work `k4` at position 1. */
  private def throughWork(p: ClaimPredicate): (AnswerResponse, EvidenceBundle) = {
    val r = path
    assertEquals(RuntimeValidators.answerAgainstBundle(r.answer, r.bundle), Vector(), "control")
    val a = as(r).find(_.predicate == p).getOrElse(fail(s"no ${p.wire}"))
    val gp = r.bundle.items
      .filter(i => a.evidenceIds.contains(i.evidenceId) && i.evidenceType == EvidenceType.GraphPath)
    assertEquals(gp.size, 1)
    val stored = gp.head.graphPath.get
    assertEquals(stored, Wh.shortestPath(Nadia, Xavier, 3).get, "oracle path")
    val bad = stored.updated(1, K(4))
    val bundle = r.bundle.copy(items =
      r.bundle.items.map(i =>
        if (i.evidenceId == gp.head.evidenceId) i.copy(graphPath = Some(bad)) else i
      )
    )
    assertEquals(r.answer.verificationStatus, VerificationStatus.Verified)
    (r.answer, bundle)
  }

  test("N5: a GRAPH_PATH through a work node cannot support a VERIFIED PATH_LENGTH") {
    val (answer, bundle) = throughWork(P.PathLength)
    val errs = RuntimeValidators.answerAgainstBundle(answer, bundle)
    assert(
      errs.exists(_.message.contains("researcher-only graphPath")),
      s"expected a researcher-only violation, got $errs"
    )
  }

  test("N5: a GRAPH_PATH through a work node cannot support VERIFIED PATH_HOP assertions") {
    val (answer, bundle) = throughWork(P.PathHop)
    val errs = RuntimeValidators.answerAgainstBundle(answer, bundle)
    assert(errs.exists(_.message.contains("researcher-only graphPath")), errs.toString)
  }
}
