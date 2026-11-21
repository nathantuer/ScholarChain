package scholarchain.er

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*
import scala.util.Using

import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.er.PipelineFixtures.*
import scholarchain.er.adjudication.*
import scholarchain.er.decision.{DecisionContext, ExactDecisions, Pipeline}
import scholarchain.er.decision.ExactDecisions.DecisionSpec
import scholarchain.er.exact.ConflictGroups
import scholarchain.er.scoring.{ScoringPolicy, Thresholds}

/**
 * Work order ER-D2a: adjudicators, cache, provenance store and bounds (offline). Synthetic data
 * only; every file is written under a temporary directory.
 */
class AdjudicatorSuite extends munit.FunSuite {

  private val P = ScoringPolicy.V1
  private val Ctx = DecisionContext(Fixtures.ErRun, Fixtures.DecidedAt)
  private val Model = "test-model-v0"
  private val T = Fixtures.right(PromptTemplate.load())

  /** A real LLM_ELIGIBLE decision of the pipeline (as in AdjudicationSuite). */
  private lazy val fixture: (MatchCandidate, MatchDecision) = {
    val a = paper("conf/x/WangA24", Vector(Au("Wei Wang 0001")), title = "Alpha Graphs")
    val b = paper("conf/x/WangB24", Vector(Au("Wei Wang 0001")), title = "Beta Trees")
    val c = mm(a.mention(1), b.mention(1))
    val idx = index(Seq(a, b), Seq(c))
    def run(p: ScoringPolicy) =
      Fixtures
        .right(Pipeline.decideAll(idx, ConflictGroups.detect(idx.occurrences), p, Ctx))
        .filter(_.sourceId == c.leftId)
        .head
    val s0 = run(P).confidence
    val t = Thresholds(math.nextUp(s0), math.nextDown(s0), s0, math.nextUp(s0))
    (c, run(P.copy(version = "er-test-band", researcher = P.researcher.copy(thresholds = t))))
  }
  private def cand: MatchCandidate = fixture._1
  private def eligible: MatchDecision = fixture._2

  private val Ev = SideEvidence(name = Some("Wei Wang"), title = Some("Alpha Graphs"))

  /** The i-th synthetic sendable item: its own mention pair, so its own md1. */
  private def item(i: Int, codes: Vector[String] = Vector("LLM_ELIGIBLE")): AdjudicationItem = {
    val c = Fixtures.candidate(
      MatchCandidateKind.MentionMention,
      Fixtures.mention(s"conf/s/Syn$i", 1),
      Fixtures.mention(s"conf/s/Syn${i}b", 1)
    )
    val d = Fixtures.right(
      ExactDecisions.buildRecord(
        c,
        DecisionSpec(
          MatchOutcome.Unresolved,
          eligible.features,
          Vector("path:probabilistic", "er-pipeline-v1"),
          codes,
          0.6,
          eligible.policyVersion,
          Vector.empty
        ),
        Ctx
      )
    )
    AdjudicationItem(c, d, Ev, Ev)
  }

  private def answer(r: AdjudicationRequest, decision: String = "ACCEPT"): String =
    s"""{"decision":"$decision","candidateIds":["${r.candidateIds._1}","${r.candidateIds._2}"],""" +
      """"citedFields":["left.name"],"confidence":0.7,"reasonCodes":["NAME_CONSISTENT"]}"""

  private def fake(f: (AdjudicationRequest, Int) => String = (r, _) => answer(r)) =
    FakeAdjudicator(Model, f)

  /**
   * Test double of a later live adjudicator (kind `Live`, billable): scripted, counts calls. Only a
   * `Live` adjudicator reads or writes the cache (O17 Q1).
   */
  private final class LiveDouble(f: (AdjudicationRequest, Int) => String) extends Adjudicator {
    private val inner = FakeAdjudicator(Model, f)
    val modelId: String = Model
    val billable: Boolean = true
    val kind: AdjudicatorKind = AdjudicatorKind.Live
    def calls: Int = inner.calls
    def call(r: AdjudicationRequest, p: String): Either[AdjudicatorFailure, String] =
      inner.call(r, p)
  }

  private def live(f: (AdjudicationRequest, Int) => String = (r, _) => answer(r)) = LiveDouble(f)

  /** A billable adjudicator that always returns `failure` (MINOR-5). */
  private final class BillableFailing(failure: AdjudicatorFailure) extends Adjudicator {
    var count = 0
    val modelId: String = Model
    val billable: Boolean = true
    val kind: AdjudicatorKind = AdjudicatorKind.Fake
    def call(r: AdjudicationRequest, p: String): Either[AdjudicatorFailure, String] = {
      count += 1; Left(failure)
    }
  }

  /**
   * Writes a fully resealed, internally consistent store (entry hashes, file hash and manifest
   * recomputed), as an attacker who can write the directory could (MINOR-6, MINOR-2).
   */
  private def reseal(d: Path, name: String, format: String, es: Vector[ujson.Obj]): Unit = {
    val lines = es
      .map { e =>
        val u = ujson.Obj.from(e.value.toVector.filterNot(_._1 == "entrySha256"))
        val h = Adjudication.sha256Hex(Adjudication.canonical(u))
        Adjudication.canonical(ujson.Obj.from(u.value.toVector :+ ("entrySha256" -> ujson.Str(h))))
      }
      .distinct
      .sorted
    val text = lines.map(_ + "\n").mkString
    val sha = Adjudication.sha256Hex(text)
    Files.writeString(d.resolve(s"$name-entries-$sha.jsonl"), text)
    val m = ujson.Obj(
      "entries" -> lines.size,
      "entriesFile" -> s"$name-entries-$sha.jsonl",
      "entriesSha256" -> sha,
      "format" -> format
    )
    Files.writeString(d.resolve(s"$name-manifest.json"), Adjudication.canonical(m) + "\n")
  }

  private def req(it: AdjudicationItem): AdjudicationRequest =
    Fixtures.right(Adjudication.buildRequest(it.candidate, it.prior, Ev, Ev, T))

  /** Every file name and its bytes, to show a store is unchanged. */
  private def snapshot(d: Path): Vector[(String, Vector[Byte])] =
    filesOf(d).map(p => p.getFileName.toString -> Files.readAllBytes(p).toVector)

  private val Big = AdjudicationBudget(100, 10000000L, 10000000L, 1)

  private def run(
      items: Vector[AdjudicationItem],
      a: Adjudicator,
      b: AdjudicationBudget = Big,
      cache: Option[AdjudicationCache] = None
  ) = AdjudicationRunner.run(items, a, b, cache, T, Ctx)

  private def ok(
      items: Vector[AdjudicationItem],
      a: Adjudicator,
      b: AdjudicationBudget = Big,
      cache: Option[AdjudicationCache] = None
  ) = Fixtures.right(run(items, a, b, cache))

  private def withTmp(f: Path => Unit): Unit = {
    val d = Files.createTempDirectory("er-d2a-")
    try f(d)
    finally
      Using.resource(Files.walk(d))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(p => Files.deleteIfExists(p))
      )
  }

  private def filesOf(d: Path): Vector[Path] =
    Using.resource(Files.list(d))(_.iterator.asScala.toVector.sortBy(_.getFileName.toString))

  /** The entries file the manifest names (superseded entries files stay on disk). */
  private def entriesFile(d: Path, name: String): Path =
    d.resolve(ujson.read(Files.readString(d.resolve(s"$name-manifest.json")))("entriesFile").str)

  private def resultOf(rs: Vector[ItemResult], it: AdjudicationItem): ItemResult =
    rs.find(r => allDecisions(Vector(r)).head.decisionId == it.prior.decisionId).get

  private def kept(r: ItemResult): (MatchDecision, String) = r match {
    case ItemResult.KeptUnresolved(d, c) => (d, c)
    case other => fail(s"expected KeptUnresolved, got $other")
  }

  private def adjudicated(r: ItemResult): AdjudicatedDecision = r match {
    case ItemResult.Adjudicated(a) => a
    case other => fail(s"expected Adjudicated, got $other")
  }

  private def assertCoreValid(d: MatchDecision): Unit =
    assert(Validation.validate(d).isRight, s"core validator: $d")

  private def allDecisions(rs: Vector[ItemResult]): Vector[MatchDecision] = rs.map {
    case ItemResult.Adjudicated(a) => a.decision
    case ItemResult.KeptUnresolved(d, _) => d
    case ItemResult.NotSent(d, _) => d
  }

  // --- deliverable 1: adjudicators and the fallback function -----------------------------------

  test("fake: ACCEPT is adjudicated through validate and adjudicate, valid core record") {
    val f = fake()
    val (rs, s) = ok(Vector(item(1)), f)
    val a = adjudicated(rs.head)
    assertEquals(a.decision.decision, MatchOutcome.Accepted)
    assertEquals(a.decision.decisionId, item(1).prior.decisionId)
    assertEquals(f.calls, 1)
    assertEquals((s.calls, s.accepted, s.sendable), (1, 1, 1))
    assertCoreValid(a.decision)
  }

  test("ABSTAIN is UNRESOLVED") {
    val (rs, s) = ok(Vector(item(1)), fake((r, _) => answer(r, "ABSTAIN")))
    val a = adjudicated(rs.head)
    assertEquals(a.decision.decision, MatchOutcome.Unresolved)
    assert(a.decision.reasonCodes.contains("LLM_ABSTAIN"))
    assertEquals(s.abstained, 1)
  }

  test("disabled gives LLM_DISABLED, no call, no budget used") {
    val (rs, s) = ok(Vector(item(1), item(2)), DisabledAdjudicator(Model))
    rs.foreach(r => assertEquals(kept(r)._2, "LLM_DISABLED"))
    assertEquals((s.disabled, s.calls, s.inputTokens), (2, 0, 0L))
  }

  test("keepUnresolved keeps the prior's md1, adds the code and passes the core validator") {
    AdjudicationVocabulary.FallbackCodes.foreach { c =>
      val d = Fixtures.right(Adjudication.keepUnresolved(eligible, c))
      assertEquals(d.decisionId, eligible.decisionId)
      assertEquals(d.decision, MatchOutcome.Unresolved)
      assertEquals(d.reasonCodes, eligible.reasonCodes :+ c)
      assertEquals(d.modelVersion, None)
      assertCoreValid(d)
    }
    assertEquals(
      AdjudicationVocabulary.FallbackCodes,
      Vector("LLM_CACHE_MISS", "LLM_DISABLED", "LLM_BUDGET_EXHAUSTED", "LLM_INVALID_OUTPUT")
    )
  }

  test("keepUnresolved refuses an unknown code and a non-sendable prior") {
    assert(Adjudication.keepUnresolved(eligible, "LLM_ACCEPT").isLeft)
    val auth = item(1, Vector("LLM_ELIGIBLE", "AUTHORITATIVE_DIFFERENT")).prior
    assert(Adjudication.keepUnresolved(auth, "LLM_DISABLED").isLeft)
  }

  test("only sendable pairs are adjudicated; others are NotSent and never called") {
    val f = fake()
    val never = Vector(
      item(1, Vector("SCORE_UNRESOLVED")),
      item(2, Vector("LLM_ELIGIBLE", "SCORE_LLM_BAND_CAPPED")),
      item(3, Vector("LLM_ELIGIBLE", "AUTHORITATIVE_DIFFERENT"))
    )
    val (rs, s) = ok(never, f)
    assert(rs.forall(_.isInstanceOf[ItemResult.NotSent]), rs.toString)
    assertEquals((f.calls, s.notSendable, s.sendable), (0, 3, 0))
  }

  test("a duplicate decisionId among the items is a Left (O15 P1)") {
    assert(run(Vector(item(1), item(1)), fake()).swap.exists(_.contains("duplicate decisionId")))
  }

  // --- deliverable 4: bounds ----------------------------------------------------------------

  test("one retry after an invalid response, then LLM_INVALID_OUTPUT") {
    val f = fake((_, _) => "not json")
    val (rs, s) = ok(Vector(item(1)), f)
    val (d, code) = kept(rs.head)
    assertEquals(code, "LLM_INVALID_OUTPUT")
    assertEquals(d.decisionId, item(1).prior.decisionId)
    assertCoreValid(d)
    assertEquals(f.calls, 2, "exactly one retry")
    assertEquals((s.calls, s.retries, s.invalidResponses, s.invalidOutput), (2, 1, 2, 1))
  }

  test("an invalid response followed by a valid retry is adjudicated") {
    val f = fake((r, n) => if (n == 0) "prose " + answer(r) else answer(r, "REJECT"))
    val (rs, s) = ok(Vector(item(1)), f)
    assertEquals(adjudicated(rs.head).decision.decision, MatchOutcome.Rejected)
    assertEquals((f.calls, s.retries, s.rejected), (2, 1, 1))
  }

  test("budget exhaustion by calls follows decisionId order and is reproducible") {
    val items = Vector(item(3), item(1), item(2), item(4))
    val b = Big.copy(maxCalls = 2)
    val (rs1, s1) = ok(items, fake(), b)
    val (rs2, s2) = ok(items.reverse, fake(), b)
    assertEquals(rs1, rs2)
    assertEquals(s1, s2)
    val ids = items.map(_.prior.decisionId).sorted
    assertEquals(allDecisions(rs1).map(_.decisionId), ids)
    assertEquals(
      rs1.take(2).map(adjudicated(_).decision.decision).distinct,
      Vector(MatchOutcome.Accepted)
    )
    rs1.drop(2).foreach(r => assertEquals(kept(r)._2, "LLM_BUDGET_EXHAUSTED"))
    assertEquals((s1.calls, s1.budgetExhausted), (2, 2))
  }

  test("budget: input tokens are estimated deterministically and bound the calls") {
    val items = Vector(item(1), item(2))
    val ests = items.map { it =>
      val req = Fixtures.right(Adjudication.buildRequest(it.candidate, it.prior, Ev, Ev, T))
      it.prior.decisionId -> TokenEstimate.tokens(T.render(req))
    }.sorted
    val b = Big.copy(maxInputTokens = ests.map(_._2).max)
    val (rs, s) = ok(items, fake(), b)
    assertEquals(s.calls, 1)
    assertEquals(s.inputTokens, ests.head._2, "the first in decisionId order was sent")
    assertEquals(kept(rs(1))._2, "LLM_BUDGET_EXHAUSTED")
  }

  test("budget: output reservation below one worst-case response means no call at all") {
    val f = fake()
    val b = Big.copy(maxOutputTokens = TokenEstimate.ReservedOutputPerCall - 1)
    val (rs, s) = ok(Vector(item(1)), f, b)
    assertEquals(kept(rs.head)._2, "LLM_BUDGET_EXHAUSTED")
    assertEquals((f.calls, s.calls, s.outputTokens), (0, 0, 0L))
  }

  test("token estimate: UTF-8 bytes divided by 4, rounded up") {
    assertEquals(TokenEstimate.tokens(""), 0L)
    assertEquals(TokenEstimate.tokens("abcd"), 1L)
    assertEquals(TokenEstimate.tokens("abcde"), 2L)
    assertEquals(TokenEstimate.tokens(Character.toString(0xe9) * 2), 1L)
    assertEquals(TokenEstimate.ReservedOutputPerCall, 12288L)
  }

  test("concurrency: the guard refuses an acquire above maxConcurrency; 0 is invalid") {
    val g = BudgetGuard(Big.copy(maxConcurrency = 1))
    assert(g.tryAcquire("x"))
    assert(!g.tryAcquire("x"), "a second in-flight call exceeds maxConcurrency 1")
    g.release("y")
    assert(g.tryAcquire("x"))
    assertEquals(g.peakConcurrency, 1)
    assert(Big.copy(maxConcurrency = 0).check.isLeft)
    assert(Big.copy(maxCalls = -1).check.isLeft)
    assert(run(Vector(item(1)), fake(), Big.copy(maxConcurrency = 0)).isLeft)
  }

  test("run summary counts everything and serialises deterministically") {
    val items = Vector(item(1), item(2), item(3, Vector("SCORE_UNRESOLVED")))
    val (_, s) = ok(items, fake(), Big.copy(maxCalls = 1))
    assertEquals((s.items, s.sendable, s.notSendable), (3, 2, 1))
    assertEquals((s.calls, s.accepted, s.budgetExhausted, s.peakConcurrency), (1, 1, 1, 1))
    val j = s.toJson
    assertEquals(j.value.keys.toVector, j.value.keys.toVector.sorted)
    assertEquals(j("tokenEstimate").str, "er-token-estimate-v1")
    assertEquals(
      Adjudication.canonical(j),
      Adjudication.canonical(ok(items, fake(), Big.copy(maxCalls = 1))._2.toJson)
    )
  }

  // --- deliverable 2: cache ----------------------------------------------------------------

  private val Req0 = "{\"a\":1}"
  private val K0 = AdjudicationCache.key(Req0, "p1", "m1", "pol1")

  test("cache key: changes with the canonical request") {
    assertNotEquals(AdjudicationCache.key("{\"a\":2}", "p1", "m1", "pol1"), K0)
  }

  test("cache key: changes with the prompt version") {
    assertNotEquals(AdjudicationCache.key(Req0, "p2", "m1", "pol1"), K0)
  }

  test("cache key: changes with the model ID") {
    assertNotEquals(AdjudicationCache.key(Req0, "p1", "m2", "pol1"), K0)
  }

  test("cache key: changes with the policy version") {
    assertNotEquals(AdjudicationCache.key(Req0, "p1", "m1", "pol2"), K0)
  }

  test("cache key: the documented length-prefixed encoding, unambiguous") {
    val enc = "er-adjudication-cache-key-v1\n7:{\"a\":1}\n2:p1\n2:m1\n4:pol1\n"
    assertEquals(K0, Adjudication.sha256Hex(enc))
    assertNotEquals(
      AdjudicationCache.key("x", "y\n1:z", "m", "p"),
      AdjudicationCache.key("x", "y", "z", "m")
    )
    val req = Fixtures.right(Adjudication.buildRequest(cand, eligible, Ev, Ev, T))
    assertEquals(
      AdjudicationCache.keyOf(req, Model),
      AdjudicationCache.key(req.canonicalJson, req.promptVersion, Model, req.policyVersion)
    )
  }

  test("cache: a hit replays without a call; a replay miss never calls (counting fake)") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      val f1 = live()
      ok(Vector(item(1)), f1, cache = Some(cache))
      assertEquals(f1.calls, 1)
      val f2 = live()
      val (rs, s) = ok(Vector(item(1)), f2, cache = Some(cache))
      assertEquals(f2.calls, 0, "a VALID hit is replayed, never called")
      assertEquals((s.cacheHits, s.calls), (1, 0))
      assertEquals(adjudicated(rs.head).decision.decision, MatchOutcome.Accepted)
      // N1, NIT-5: a replay miss never calls a model. Replay is not billable, so the budget is
      // not the evidence; the evidence is that no live adjudicator exists in this run (f2 is not
      // passed), no budget is charged, and the cache store is not written.
      val before = snapshot(d)
      val (rr, sr) = ok(Vector(item(1), item(2)), ReplayAdjudicator(Model, cache))
      assertEquals(
        adjudicated(resultOf(rr, item(1))).decision.decision,
        MatchOutcome.Accepted
      )
      assertEquals(kept(resultOf(rr, item(2)))._2, "LLM_CACHE_MISS")
      assertEquals((sr.cacheMiss, sr.calls, sr.budgetExhausted, sr.replayed), (1, 0, 0, 1))
      assertEquals(snapshot(d), before, "a replay run writes nothing")
      assertEquals((sr.inputTokens, sr.outputTokens, sr.peakConcurrency), (0L, 0L, 0))
    }
  }

  test("cache: a replay under another model ID is a miss") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      ok(Vector(item(1)), live(), cache = Some(cache))
      val (rs, _) = ok(Vector(item(1)), ReplayAdjudicator("other-model", cache))
      assertEquals(kept(rs.head)._2, "LLM_CACHE_MISS")
    }
  }

  test("cache: invalid responses are stored, marked INVALID, never replayed as valid") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      ok(Vector(item(1)), live((_, n) => s"bad $n"), cache = Some(cache))
      val es = Fixtures.right(cache.entries)
      assertEquals(es.map(_("status").str), Vector("INVALID", "INVALID"))
      assert(es.forall(_("errors").arr.nonEmpty))
      val (rs, _) = ok(Vector(item(1)), ReplayAdjudicator(Model, cache))
      assertEquals(kept(rs.head)._2, "LLM_CACHE_MISS")
    }
  }

  // --- ER-J1 (H28): one exact ```json fence, the same validator on every path -----------------

  private def fenced(s: String): String = "```json\n" + s + "\n```"

  test("H28: record of a fenced valid response is VALID, raw text and its sha256 kept") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      val r = req(item(1))
      val raw = fenced(answer(r))
      assertEquals(CacheSeed.record(cache, r, Model, raw, AdjudicatorKind.Live), Right(true))
      val es = Fixtures.right(cache.entries)
      assertEquals(es.map(_("status").str), Vector("VALID"))
      assertEquals(es.head("rawResponse").str, raw)
      assertEquals(es.head("responseSha256").str, Adjudication.sha256Hex(raw))
      assertEquals(cache.lookupValid(r, Model), Right(Some(raw)))
    }
  }

  test("H28: a fenced malformed response is recorded INVALID and never returned") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      val r = req(item(1))
      val raw = "```json\n{\"decision\":\"ACCEPT\",\n```"
      Fixtures.right(CacheSeed.record(cache, r, Model, raw, AdjudicatorKind.Live))
      val es = Fixtures.right(cache.entries)
      assertEquals(es.map(_("status").str), Vector("INVALID"))
      assertEquals(es.head("rawResponse").str, raw)
      assertEquals(cache.lookupValid(r, Model), Right(None))
    }
  }

  test("H28: a live run on a fenced response and its replay give the same decision") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      val (rl, sl) = ok(Vector(item(1)), live((r, _) => fenced(answer(r))), cache = Some(cache))
      assertEquals((sl.calls, sl.invalidResponses, sl.retries), (1, 0, 0))
      val es = Fixtures.right(cache.entries)
      assertEquals(es.map(_("status").str), Vector("VALID"))
      assertEquals(es.head("rawResponse").str, fenced(answer(req(item(1)))))
      val (rr, sr) = ok(Vector(item(1)), ReplayAdjudicator(Model, cache))
      assertEquals((sr.replayed, sr.cacheMiss, sr.invalidResponses), (1, 0, 0))
      val a = adjudicated(rl.head).decision
      val b = adjudicated(rr.head).decision
      assertEquals(a.decision, MatchOutcome.Accepted)
      assertEquals(b, a)
      // ER-J2 m2: the provenance hash is the hash of the raw fenced text and of the cache entry.
      val fencedSha = Adjudication.sha256Hex(fenced(answer(req(item(1)))))
      assertEquals(adjudicated(rl.head).provenance.responseSha256, fencedSha)
      assertEquals(adjudicated(rl.head).provenance.responseSha256, es.head("responseSha256").str)
      assertEquals(adjudicated(rr.head).provenance.responseSha256, fencedSha)
    }
  }

  test("ER-J2 m1: an INVALID entry, then a VALID one with the same key and sha256, is replayable") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      val r = req(item(1))
      val raw = fenced(answer(r))
      // A pre-H28 record of the same fenced text, seeded at store level as INVALID.
      val old = ujson.Obj(
        "adjudicatorKind" -> AdjudicationCache.Live,
        "cacheKey" -> AdjudicationCache.keyOf(r, Model),
        "errors" -> ujson.Arr(ujson.Str("not a single JSON object (pre-H28)")),
        "modelId" -> Model,
        "policyVersion" -> r.policyVersion,
        "promptVersion" -> r.promptVersion,
        "rawResponse" -> raw,
        "requestSha256" -> r.sha256,
        "responseSha256" -> Adjudication.sha256Hex(raw),
        "status" -> AdjudicationCache.Invalid
      )
      assertEquals(CacheSeed.seedStoreEntry(d, old), Right(()))
      assertEquals(cache.lookupValid(r, Model), Right(None))
      assertEquals(CacheSeed.record(cache, r, Model, raw, AdjudicatorKind.Live), Right(true))
      val es = Fixtures.right(cache.entries)
      assertEquals(es.size, 2)
      assertEquals(es.map(_("status").str).sorted, Vector("INVALID", "VALID"))
      assertEquals(es.map(_("cacheKey").str).distinct, Vector(AdjudicationCache.keyOf(r, Model)))
      assertEquals(es.map(_("responseSha256").str).distinct, Vector(Adjudication.sha256Hex(raw)))
      assertEquals(cache.lookupValid(r, Model), Right(Some(raw)))
    }
  }

  test("H28: a fenced invalid response in a live run is retried, then LLM_INVALID_OUTPUT") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      val bad = live((r, _) => "```JSON\n" + answer(r) + "\n```")
      val (rs, s) = ok(Vector(item(1)), bad, cache = Some(cache))
      val st = Fixtures.right(cache.entries).map(_("status").str)
      assert(st.nonEmpty && st.forall(_ == "INVALID"), st.toString)
      assertEquals((s.calls, s.invalidResponses, s.retries), (2, 2, 1))
      assertEquals(kept(rs.head)._2, "LLM_INVALID_OUTPUT")
    }
  }

  test("cache: a second, different VALID response for one key is refused") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      val req = Fixtures.right(Adjudication.buildRequest(cand, eligible, Ev, Ev, T))
      val L = AdjudicatorKind.Live
      assertEquals(CacheSeed.record(cache, req, Model, answer(req), L), Right(true))
      assertEquals(
        CacheSeed.record(cache, req, Model, answer(req), L),
        Right(true),
        "identical: idempotent"
      )
      assert(CacheSeed.record(cache, req, Model, answer(req, "REJECT"), L).isLeft)
      assertEquals(Fixtures.right(cache.entries).size, 1)
    }
  }

  test("cache: a tampered entries file fails closed") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      ok(Vector(item(1)), live(), cache = Some(cache))
      val f = entriesFile(d, "cache")
      Files.writeString(f, Files.readString(f).replace("ACCEPT", "REJECT"))
      assert(cache.entries.swap.exists(_.contains("hash mismatch")), cache.entries.toString)
      assert(run(Vector(item(1)), ReplayAdjudicator(Model, cache)).isLeft)
      assert(run(Vector(item(1)), live(), cache = Some(cache)).isLeft)
      assert(!Files.exists(cache.lockFile), "the lock is released after a failed read")
    }
  }

  test("cache: an entry tampered with the file hash and manifest recomputed fails closed") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      ok(Vector(item(1)), live(), cache = Some(cache))
      val f = entriesFile(d, "cache")
      val text = Files.readString(f).replace("ACCEPT", "REJECT")
      val sha = Adjudication.sha256Hex(text)
      val g = d.resolve(s"cache-entries-$sha.jsonl")
      Files.writeString(g, text)
      val m = d.resolve("cache-manifest.json")
      Files.writeString(
        m,
        Files.readString(m).replace(f.getFileName.toString.drop(14).dropRight(6), sha)
      )
      val e = cache.entries
      assert(e.swap.exists(_.contains("entry hash mismatch")), e.toString)
    }
  }

  test("cache: entries without a manifest fail closed") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      ok(Vector(item(1)), live(), cache = Some(cache))
      Files.delete(d.resolve("cache-manifest.json"))
      assert(cache.entries.swap.exists(_.contains("without a manifest")))
    }
  }

  test("cache: store bytes are deterministic, whatever the insertion order") {
    withTmp { d =>
      val a = d.resolve("a")
      val b = d.resolve("b")
      val r1 =
        Fixtures.right(Adjudication.buildRequest(item(1).candidate, item(1).prior, Ev, Ev, T))
      val r2 =
        Fixtures.right(Adjudication.buildRequest(item(2).candidate, item(2).prior, Ev, Ev, T))
      val L = AdjudicatorKind.Live
      Fixtures.right(CacheSeed.record(AdjudicationCache(a), r1, Model, answer(r1), L))
      Fixtures.right(CacheSeed.record(AdjudicationCache(a), r2, Model, "bad", L))
      Fixtures.right(CacheSeed.record(AdjudicationCache(b), r2, Model, "bad", L))
      Fixtures.right(CacheSeed.record(AdjudicationCache(b), r1, Model, answer(r1), L))
      def bytes(p: Path) = Files.readAllBytes(p).toVector
      assertEquals(bytes(a.resolve("cache-manifest.json")), bytes(b.resolve("cache-manifest.json")))
      assertEquals(bytes(entriesFile(a, "cache")), bytes(entriesFile(b, "cache")))
      val text = new String(bytes(entriesFile(a, "cache")).toArray, StandardCharsets.US_ASCII)
      val lines = text.split("\n").toVector
      assertEquals(lines, lines.sorted)
      assertEquals(filesOf(a).count(_.getFileName.toString.endsWith(".tmp")), 0)
    }
  }

  private def set(e: ujson.Obj, k: String, v: String): ujson.Obj = set(e, k, ujson.Str(v))

  private def set(e: ujson.Obj, k: String, v: ujson.Value): ujson.Obj =
    ujson.Obj.from(e.value.toVector.map((k0, v0) => if (k0 == k) k0 -> v else k0 -> v0))

  // --- R-ER-D2a MINOR-2 (O17 Q1): only live output is cached and replayed --------------------

  test("MINOR-2: fake output is never recorded in the cache and never replayable") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      val f = fake()
      val (rs, s) = ok(Vector(item(1)), f, cache = Some(cache))
      assertEquals(adjudicated(rs.head).decision.decision, MatchOutcome.Accepted)
      assertEquals((f.calls, s.cacheHits), (1, 0))
      assertEquals(cache.entries, Right(Vector.empty), "a fake answer is never recorded")
      val r1 = req(item(1))
      val refused = CacheSeed.record(cache, r1, Model, answer(r1), AdjudicatorKind.Fake)
      assert(refused.swap.exists(_.contains("only a live adjudicator")), refused.toString)
      assertEquals(filesOf(d), Vector.empty, "nothing written")
      val (rr, _) = ok(Vector(item(1)), ReplayAdjudicator(Model, cache))
      assertEquals(kept(rr.head)._2, "LLM_CACHE_MISS")
    }
  }

  test("MINOR-2: entries record adjudicatorKind live; a resealed fake entry is never replayed") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      ok(Vector(item(1)), live(), cache = Some(cache))
      assertEquals(AdjudicationCache.Format, "er-adjudication-cache-v2")
      val es = Fixtures.right(cache.entries)
      assertEquals(es.map(_("adjudicatorKind").str), Vector("live"))
      reseal(d, "cache", AdjudicationCache.Format, es.map(set(_, "adjudicatorKind", "fake")))
      assert(cache.entries.isRight, "the resealed store is internally consistent")
      val l = cache.lookupValid(req(item(1)), Model)
      assert(l.swap.exists(_.contains("not live output")), l.toString)
      assert(run(Vector(item(1)), ReplayAdjudicator(Model, cache)).isLeft)
    }
  }

  // --- R-ER-D2a MINOR-6: resealed tampering ----------------------------------------------------

  test("MINOR-6: a fully resealed INVALID to VALID entry is never replayed as valid") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      ok(Vector(item(1)), live((_, _) => "bad"), cache = Some(cache))
      val es = Fixtures.right(cache.entries)
      assertEquals(es.map(_("status").str), Vector("INVALID"))
      reseal(
        d,
        "cache",
        AdjudicationCache.Format,
        es.map(e => set(set(e, "status", "VALID"), "errors", ujson.Arr()))
      )
      assert(cache.entries.isRight, "the resealed store is internally consistent")
      val l = cache.lookupValid(req(item(1)), Model)
      assert(l.swap.exists(_.contains("fails validation")), l.toString)
      assert(run(Vector(item(1)), ReplayAdjudicator(Model, cache)).isLeft)
      assert(run(Vector(item(1)), live(), cache = Some(cache)).isLeft)
    }
  }

  test("MINOR-6: two VALID entries for one key fail closed") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      ok(Vector(item(1)), live(), cache = Some(cache))
      val e = Fixtures.right(cache.entries).head
      val raw2 = answer(req(item(1)), "REJECT")
      val e2 = set(set(e, "rawResponse", raw2), "responseSha256", Adjudication.sha256Hex(raw2))
      reseal(d, "cache", AdjudicationCache.Format, Vector(e, e2))
      assertEquals(Fixtures.right(cache.entries).size, 2)
      val l = cache.lookupValid(req(item(1)), Model)
      assert(l.swap.exists(_.contains("more than one VALID")), l.toString)
      assert(run(Vector(item(1)), ReplayAdjudicator(Model, cache)).isLeft)
    }
  }

  // --- R-ER-D2a MAJOR-1 (O17): the store lock --------------------------------------------------

  private def noLock(d: Path): Vector[(String, Vector[Byte])] =
    snapshot(d).filterNot(_._1.endsWith(".lock"))

  test("MAJOR-1: a held lock makes a second writer fail without changing the store") {
    withTmp { d =>
      val cache = AdjudicationCache(d.resolve("c"))
      val prov = ProvenanceStore(d.resolve("p"))
      ok(Vector(item(1)), live(), cache = Some(cache))
      Fixtures.right(prov.persist(adjudicatedOne()))
      val (c0, p0) = (noLock(d.resolve("c")), noLock(d.resolve("p")))
      Files.createFile(cache.lockFile) // writer A holds the lock
      Files.createFile(prov.lockFile)
      val r2 = req(item(2))
      val w = CacheSeed.record(cache, r2, Model, answer(r2), AdjudicatorKind.Live)
      assert(w.swap.exists(_.contains("lock")), w.toString)
      assert(run(Vector(item(2)), live(), cache = Some(cache)).isLeft)
      val (rs2, _) = ok(Vector(item(2)), fake())
      val pw = prov.persist(adjudicated(rs2.head))
      assert(pw.swap.exists(_.contains("lock")), pw.toString)
      assert(prov.persistThenVerify(adjudicated(rs2.head)).isLeft, "no permit")
      assertEquals(noLock(d.resolve("c")), c0, "cache unchanged")
      assertEquals(noLock(d.resolve("p")), p0, "provenance unchanged")
      assert(Files.exists(cache.lockFile) && Files.exists(prov.lockFile), "never broken")
      Files.delete(cache.lockFile) // writer A releases
      Files.delete(prov.lockFile)
      assertEquals(
        CacheSeed.record(cache, r2, Model, answer(r2), AdjudicatorKind.Live),
        Right(true)
      )
      Fixtures.right(prov.persist(adjudicated(rs2.head)))
      assertEquals(Fixtures.right(cache.entries).size, 2)
      assertEquals(Fixtures.right(prov.entries).size, 2)
    }
  }

  test("MAJOR-1: the lock is released after success and after failure") {
    withTmp { d =>
      val cache = AdjudicationCache(d.resolve("c"))
      val prov = ProvenanceStore(d.resolve("p"))
      val r1 = req(item(1))
      val L = AdjudicatorKind.Live
      assertEquals(CacheSeed.record(cache, r1, Model, answer(r1), L), Right(true))
      assert(!Files.exists(cache.lockFile), "released after success")
      assert(CacheSeed.record(cache, r1, Model, answer(r1, "REJECT"), L).isLeft)
      assert(!Files.exists(cache.lockFile), "released after a refused write")
      val a = adjudicatedOne()
      Fixtures.right(prov.persistThenVerify(a))
      assert(!Files.exists(prov.lockFile), "released after success")
      assert(prov.persist(a).isLeft)
      assert(!Files.exists(prov.lockFile), "released after a duplicate (O15 P1)")
      val f = entriesFile(d.resolve("p"), "provenance")
      Files.writeString(f, Files.readString(f) + "x")
      assert(prov.persist(adjudicated(ok(Vector(item(2)), fake())._1.head)).isLeft)
      assert(!Files.exists(prov.lockFile), "released after a failed read")
    }
  }

  test("MAJOR-1: a leftover lock fails closed with the manual-recovery message") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      Files.createFile(cache.lockFile) // a writer crashed while holding the lock
      val r1 = req(item(1))
      val w = CacheSeed.record(cache, r1, Model, answer(r1), AdjudicatorKind.Live)
      assert(
        w.swap.exists(m => m.contains("never broken automatically") && m.contains("by hand")),
        w.toString
      )
      assert(Files.exists(cache.lockFile), "the lock is never broken automatically")
      assertEquals(cache.entries, Right(Vector.empty), "reads still work")
      assertEquals(filesOf(d).map(_.getFileName.toString), Vector("cache.lock"))
    }
  }

  test("MAJOR-1: concurrent writers lose no provenance entry") {
    withTmp { d =>
      val (rs, _) = ok((1 to 8).map(item(_)).toVector, fake())
      val as = rs.map(adjudicated)
      val st = ProvenanceStore(d)
      val start = new java.util.concurrent.CountDownLatch(1)
      val errors = java.util.concurrent.ConcurrentLinkedQueue[String]()
      val threads = as.map { a =>
        val t = new Thread(() => {
          start.await()
          var done = false
          var tries = 0
          while (!done && tries < 5000) {
            tries += 1
            st.persist(a) match {
              case Right(_) => done = true
              // NIT-7: retry only on a held lock, never on a release failure.
              case Left(e) if e.contains("exists: another writer holds it") => Thread.sleep(1)
              case Left(e) => errors.add(e); done = true
            }
          }
          if (!done) errors.add("gave up")
        })
        t.start(); t
      }
      start.countDown()
      threads.foreach(_.join(60000))
      // NIT-7: every writer finished; a thread still alive after the join is a failure.
      assertEquals(threads.count(_.isAlive), 0, "every writer thread finished")
      assertEquals(errors.asScala.toVector, Vector.empty)
      assertEquals(
        Fixtures.right(st.entries).map(_("decisionId").str).sorted,
        as.map(_.decision.decisionId).sorted
      )
      assert(!Files.exists(st.lockFile))
    }
  }

  // --- R-ER-D2a MINOR-3 (O17 Q2): fallback codes are not sendable within a run ---------------

  test("MINOR-3: a prior carrying any fallback code is not sendable within the run") {
    AdjudicationVocabulary.FallbackCodes.foreach { c =>
      val k = Fixtures.right(Adjudication.keepUnresolved(eligible, c))
      assert(!Adjudication.isSendable(k), c)
      assert(Adjudication.baseIneligibility(k).exists(_.contains(c)), c)
      assert(Adjudication.keepUnresolved(k, "LLM_DISABLED").isLeft, c)
      assert(Adjudication.buildRequest(cand, k, Ev, Ev, T).isLeft, c)
      val f = fake()
      val (rs, s) = ok(Vector(item(1, Vector("LLM_ELIGIBLE", c))), f)
      assert(rs.head.isInstanceOf[ItemResult.NotSent], rs.toString)
      assertEquals((f.calls, s.notSendable), (0, 1))
    }
  }

  // --- R-ER-D2a MINOR-4 (O17 Q4) and N8: sticky exhaustion ------------------------------------

  test("MINOR-4: exhaustion is sticky; a later, smaller prompt is not sent (token case)") {
    val base = Vector(item(1), item(2), item(3))
    val first = base.minBy(_.prior.decisionId).prior.decisionId
    val longEv = SideEvidence(name = Some("Wei Wang"), title = Some("x" * 400))
    val items =
      base.map(it =>
        if (it.prior.decisionId == first) it.copy(left = longEv, right = longEv) else it
      )
    def est(it: AdjudicationItem) = TokenEstimate.tokens(
      T.render(
        Fixtures.right(Adjudication.buildRequest(it.candidate, it.prior, it.left, it.right, T))
      )
    )
    val small = items.filterNot(_.prior.decisionId == first).map(est).max
    assert(est(items.find(_.prior.decisionId == first).get) > small)
    val f = fake()
    val (rs, s) = ok(items, f, Big.copy(maxInputTokens = small))
    rs.foreach(r => assertEquals(kept(r)._2, "LLM_BUDGET_EXHAUSTED"))
    assertEquals((f.calls, s.calls, s.budgetExhausted), (0, 0, 3))
  }

  test("N8: a retry refused at exhaustion is LLM_BUDGET_EXHAUSTED, and so is every later pair") {
    val f = fake((_, _) => "bad")
    val (rs, s) = ok(Vector(item(1), item(2)), f, Big.copy(maxCalls = 1))
    rs.foreach(r => assertEquals(kept(r)._2, "LLM_BUDGET_EXHAUSTED"))
    assertEquals(f.calls, 1)
    assertEquals((s.calls, s.invalidResponses, s.retries, s.budgetExhausted), (1, 1, 0, 2))
    assertEquals(s.invariantErrors, Vector.empty)
  }

  // --- R-ER-D2a MINOR-1: replay hits are counted ----------------------------------------------

  test("MINOR-1: replayed answers are counted and the summary invariant holds") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      val (_, s0) = ok(Vector(item(1), item(2)), live(), cache = Some(cache))
      val (_, s1) = ok(Vector(item(1), item(3)), live(), cache = Some(cache))
      val (_, s2) = ok(Vector(item(1), item(2), item(4)), ReplayAdjudicator(Model, cache))
      assertEquals((s1.cacheHits, s1.calls), (1, 1))
      assertEquals((s2.replayed, s2.cacheMiss, s2.calls), (2, 1, 0))
      assertEquals(s2.toJson("replayed").num, 2.0)
      Vector(s0, s1, s2).foreach(s => assertEquals(s.invariantErrors, Vector.empty, s.toString))
      assert(AdjudicationSummary(items = 1).invariantErrors.nonEmpty)
      assert(AdjudicationSummary(items = 1, sendable = 1, accepted = 1).invariantErrors.nonEmpty)
    }
  }

  // --- R-ER-D2a MINOR-5: guard leaks and the output cap ----------------------------------------

  test("MINOR-5: a CacheMiss or Disabled from a billable adjudicator leaks no slot or call") {
    Vector(
      AdjudicatorFailure.CacheMiss -> "LLM_CACHE_MISS",
      AdjudicatorFailure.Disabled -> "LLM_DISABLED"
    ).foreach { (failure, code) =>
      val a = BillableFailing(failure)
      val (rs, s) = ok(Vector(item(1), item(2), item(3)), a, Big.copy(maxCalls = 1))
      rs.foreach(r => assertEquals(kept(r)._2, code))
      assertEquals(a.count, 3, "every pair reached the adjudicator: no slot or call leaked")
      assertEquals((s.calls, s.inputTokens, s.budgetExhausted), (0, 0L, 0))
    }
  }

  test("MINOR-5: cancel refunds the call, the input estimate and the slot") {
    val g = BudgetGuard(Big.copy(maxCalls = 1, maxConcurrency = 1))
    assert(g.tryAcquire("abcdefgh"))
    g.cancel("abcdefgh")
    assertEquals((g.callsUsed, g.inputTokensUsed, g.inFlightNow), (0, 0L, 0))
    assert(g.tryAcquire("abcdefgh"), "the slot and the call are free again")
  }

  test("MINOR-5: the output charged per call is capped at the reservation") {
    val g = BudgetGuard(Big)
    assert(g.tryAcquire("x"))
    g.release("x" * 60000)
    assertEquals(g.outputTokensUsed, TokenEstimate.ReservedOutputPerCall)
    val (rs, s) = ok(Vector(item(1)), fake((_, _) => "x" * 60000))
    assertEquals(kept(rs.head)._2, "LLM_INVALID_OUTPUT")
    assertEquals((s.calls, s.outputTokens), (2, 2 * TokenEstimate.ReservedOutputPerCall))
  }

  // --- R-ER-D2a N2: manifest format --------------------------------------------------------

  test("N2: the manifest key set, canonical form and hash format are checked before path use") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      ok(Vector(item(1)), live(), cache = Some(cache))
      val mp = d.resolve("cache-manifest.json")
      val good = ujson.Obj.from(ujson.read(Files.readString(mp)).obj)
      val sha = good("entriesSha256").str
      def expect(text: String, want: String): Unit = {
        Files.writeString(mp, text)
        val e = cache.entries
        assert(e.swap.exists(_.contains(want)), s"$text -> $e")
      }
      def canon(o: ujson.Obj) = Adjudication.canonical(o) + "\n"
      expect(canon(set(good, "entriesSha256", "../../outside")), "64 lowercase hex")
      expect(canon(set(good, "entriesSha256", sha.toUpperCase)), "64 lowercase hex")
      expect(canon(ujson.Obj.from(good.value.toVector :+ ("extra" -> ujson.Str("y")))), "key set")
      expect(canon(ujson.Obj.from(good.value.toVector.filterNot(_._1 == "format"))), "key set")
      expect(ujson.write(good, indent = 2) + "\n", "not canonical")
      expect(canon(set(good, "entries", ujson.Num(-1))), "non-negative integer")
      Files.writeString(mp, canon(good))
      assert(cache.entries.isRight)
    }
  }

  // --- deliverable 3: provenance sidecar -------------------------------------------------------

  private def adjudicatedOne(): AdjudicatedDecision = {
    // O18 P1: only a live (or replay-of-live) answer gets a write permit; the Live test double.
    val (rs, _) = ok(Vector(item(1)), live())
    adjudicated(rs.head)
  }

  test("provenance: persist then verify gives a write permit for exactly that decision") {
    withTmp { d =>
      val a = adjudicatedOne()
      val st = ProvenanceStore(d)
      val permit = Fixtures.right(st.persistThenVerify(a))
      assertEquals(permit.decision, a.decision)
      val e = Fixtures.right(st.entries).head
      assertEquals(e("schemaVersion").str, "er-adjudication-provenance-v3")
      assertEquals(e("runId").str, Fixtures.ErRun, "MINOR-3, O19 Q3: the ER run ID")
      assertEquals(e("adjudicatorKind").str, "live")
      assertEquals(e("responseDecision").str, "ACCEPT")
      assertEquals(e("responseReasonCodes").arr.map(_.str).toVector, Vector("NAME_CONSISTENT"))
      assertEquals(e("decisionId").str, a.decision.decisionId)
      assertEquals(e("templateSha256").str, T.sha256)
      assertEquals(e("requestSha256").str, a.provenance.requestSha256)
      assertEquals(e("responseSha256").str, a.provenance.responseSha256)
      assertEquals(permit.provenanceEntrySha256, e("entrySha256").str)
      assertEquals(e.value.keySet.toSet, ProvenanceStore.EntryKeys + "entrySha256")
    }
  }

  test("provenance: a duplicate decisionId fails (O15 P1)") {
    withTmp { d =>
      val a = adjudicatedOne()
      val st = ProvenanceStore(d)
      Fixtures.right(st.persist(a))
      assert(st.persist(a).swap.exists(_.contains("already exists")))
      assert(st.persistThenVerify(a).isLeft, "no permit for a second entry")
      assertEquals(Fixtures.right(st.entries).size, 1)
    }
  }

  test("provenance: verify refuses a missing entry and a mismatching decision or provenance") {
    withTmp { d =>
      val a = adjudicatedOne()
      val st = ProvenanceStore(d)
      assert(st.verify(a.decision, a.provenance).swap.exists(_.contains("no entry")))
      Fixtures.right(st.persist(a))
      assert(st.verify(a.decision, a.provenance).isRight)
      val badPv = Vector(
        a.provenance.copy(templateSha256 = "0" * 64),
        a.provenance.copy(requestSha256 = "1" * 64),
        a.provenance.copy(responseSha256 = "2" * 64),
        a.provenance.copy(priorConfidence = 0.123),
        a.provenance.copy(priorReasonCodes = Vector("X"))
      )
      badPv.foreach(p => assert(st.verify(a.decision, p).isLeft, p.toString))
      val badDec = Vector(
        a.decision.copy(modelVersion = Some("other@er-adjudication-prompt-v1")),
        a.decision.copy(policyVersion = "other-policy"),
        a.decision.copy(rulesFired = Vector("path:probabilistic"))
      )
      badDec.foreach(x => assert(st.verify(x, a.provenance).isLeft, x.toString))
    }
  }

  test("N5: verify checks the @promptVersion suffix of the model version") {
    withTmp { d =>
      val a = adjudicatedOne()
      val st = ProvenanceStore(d)
      val mv = s"$Model@other-prompt"
      val p = a.provenance.copy(modelVersion = mv)
      Fixtures.right(st.persist(AdjudicatedDecision(a.decision.copy(modelVersion = Some(mv)), p)))
      val v = st.verify(a.decision.copy(modelVersion = Some(mv)), p)
      assert(v.swap.exists(_.contains("suffix")), v.toString)
    }
  }

  test("N5: verify checks that the reason codes are the mapping's") {
    withTmp { d =>
      val a = adjudicatedOne()
      val st = ProvenanceStore(d)
      Fixtures.right(st.persist(a))
      assert(st.verify(a.decision, a.provenance).isRight)
      val rc = a.decision.reasonCodes
      val bad = Vector(
        rc :+ "NOT_A_CODE",
        rc.filterNot(_ == "LLM_ACCEPT"),
        rc :+ "LLM_ELIGIBLE",
        rc.map(c => if (c == "LLM_ACCEPT") "LLM_REJECT" else c)
      )
      bad.foreach { codes =>
        val v = st.verify(a.decision.copy(reasonCodes = codes), a.provenance)
        assert(v.swap.exists(_.contains("reason codes")), s"$codes -> $v")
      }
    }
  }

  test("provenance: a tampered store fails closed and gives no permit") {
    withTmp { d =>
      val a = adjudicatedOne()
      val st = ProvenanceStore(d)
      Fixtures.right(st.persist(a))
      val f = entriesFile(d, "provenance")
      Files.writeString(f, Files.readString(f).replace(a.provenance.responseSha256, "3" * 64))
      assert(st.verify(a.decision, a.provenance).isLeft)
      assert(ProvenanceStore(d).persistThenVerify(adjudicatedOne()).isLeft)
    }
  }

  test("provenance: a decision whose provenance cannot be persisted is refused (no permit)") {
    withTmp { d =>
      val notADir = d.resolve("file")
      Files.writeString(notADir, "x")
      val r = ProvenanceStore(notADir).persistThenVerify(adjudicatedOne())
      assert(r.isLeft, r.toString)
    }
  }

  test("provenance: store bytes are deterministic, whatever the insertion order") {
    withTmp { d =>
      val (rs, _) = ok(Vector(item(1), item(2)), fake())
      val as = rs.map(adjudicated)
      val a = ProvenanceStore(d.resolve("a"))
      val b = ProvenanceStore(d.resolve("b"))
      as.foreach(x => Fixtures.right(a.persist(x)))
      as.reverse.foreach(x => Fixtures.right(b.persist(x)))
      def bytes(p: Path) = Files.readAllBytes(p).toVector
      assertEquals(
        bytes(d.resolve("a").resolve("provenance-manifest.json")),
        bytes(d.resolve("b").resolve("provenance-manifest.json"))
      )
      assertEquals(
        bytes(entriesFile(d.resolve("a"), "provenance")),
        bytes(entriesFile(d.resolve("b"), "provenance"))
      )
    }
  }

  test("every produced record passes the core validator") {
    withTmp { d =>
      val cache = AdjudicationCache(d)
      val items = Vector(item(1), item(2), item(3), item(4), item(5, Vector("SCORE_UNRESOLVED")))
      val f = live((r, n) =>
        r.candidateIds._1.hashCode.abs % 3 match {
          case 0 => answer(r, "REJECT")
          case 1 => answer(r, "ABSTAIN")
          case _ => if (n == 0) "bad" else answer(r)
        }
      )
      val produced = Vector(
        ok(items, f, Big.copy(maxCalls = 3), Some(cache))._1,
        ok(items, ReplayAdjudicator(Model, cache))._1,
        ok(items, DisabledAdjudicator(Model))._1,
        ok(items, fake((_, _) => "bad"))._1
      ).flatten
      allDecisions(produced).foreach(assertCoreValid)
    }
  }
}
