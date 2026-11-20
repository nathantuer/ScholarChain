package scholarchain.er

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.model.{MatchDecision, MatchOutcome}
import scholarchain.core.validation.{Validation, Validators}
import scholarchain.core.validation.Validators.given
import scholarchain.er.decision.{DecisionContext, ExactDecisions}
import scholarchain.er.exact.*
import scholarchain.er.exact.ExactNamespace as NS

/** Decision construction under convention O1 (ER.md section 6). */
class ExactDecisionSuite extends munit.FunSuite {

  private val ctx = DecisionContext(Fixtures.ErRun, Fixtures.DecidedAt)
  private val c = Fixtures.MentionCandidate

  private def decide(
      l: IdentifierSet,
      r: IdentifierSet,
      cand: scholarchain.core.model.MatchCandidate = c
  ) =
    Fixtures.right(ExactDecisions.decide(cand, l, r, ConflictReport.empty, ctx))

  private val sameOrcid = IdentifierSet.of(NS.Orcid -> Fixtures.OrcidA)

  private def accepted: MatchDecision =
    decide(sameOrcid, IdentifierSet.of(NS.Orcid -> s"https://orcid.org/${Fixtures.OrcidA}"))._2.get

  test("fixture candidates are valid core MatchCandidate records") {
    assertEquals(Validation.errors(Fixtures.MentionCandidate), Vector.empty)
    assertEquals(Validation.errors(Fixtures.WorkCandidate), Vector.empty)
  }

  test("ACCEPTED exact-id decision passes the core MatchDecision validator") {
    val d = accepted
    assertEquals(Validation.errors(d), Vector.empty)
    assertEquals(d.decision, MatchOutcome.Accepted)
    assertEquals(d.rulesFired, Vector("path:exact-id", ExactPolicy.AcceptRule, "state:verified"))
    assertEquals(d.policyVersion, "er-exact-policy-v1")
    assertEquals(d.provenance.policyVersion, Some("er-exact-policy-v1"))
    assertEquals(d.modelVersion, None)
    assertEquals(d.confidence, 1.0)
  }

  test("decision cites the mc1 candidate and both compared IDs in provenance") {
    val d = accepted
    assert(d.provenance.sourceRecordIds.contains(c.candidateId))
    assert(d.provenance.sourceRecordIds.contains(c.leftId))
    assert(d.provenance.sourceRecordIds.contains(c.rightId))
    assertEquals(d.sourceId, c.leftId)
    assertEquals(d.targetId, c.rightId)
  }

  test("runId and decidedAt are the injected values; upstream lists the Hadoop run") {
    val d = accepted
    assertEquals(d.runId, Fixtures.ErRun)
    assertEquals(d.provenance.runId, Fixtures.ErRun)
    assertEquals(d.decidedAt, Fixtures.DecidedAt)
    assert(d.provenance.upstreamSnapshots.exists(_.snapshot == c.provenance.snapshot))
  }

  test("md1 ID is the core formula and is stable across builds") {
    val d1 = accepted
    val d2 = accepted
    assertEquals(d1.decisionId, d2.decisionId)
    assertEquals(
      d1.decisionId,
      Fixtures.right(StableIds.matchDecision(c.leftId, c.rightId, ExactPolicy.Version, ctx.runId))
    )
    assert(d1.decisionId.startsWith("md1:"))
  }

  test("same input twice gives byte-identical canonical JSON") {
    val a = Json.canonicalLine(accepted)
    val b = Json.canonicalLine(accepted)
    assertEquals(a, b)
    assertEquals(Json.parse[MatchDecision](a), Right(accepted))
  }

  test("CONFLICT decision is valid and names the namespaces in reason codes") {
    val l = IdentifierSet.of(NS.Orcid -> Fixtures.OrcidA, NS.OpenAlexAuthor -> "A1")
    val r = IdentifierSet.of(NS.Orcid -> Fixtures.OrcidA, NS.OpenAlexAuthor -> "A2")
    val (o, d) = decide(l, r)
    assertEquals(o.kind, ExactOutcomeKind.Conflict)
    val rec = d.get
    assertEquals(rec.decision, MatchOutcome.Conflict)
    assertEquals(Validation.errors(rec), Vector.empty)
    assert(rec.reasonCodes.contains("EXACT_SAME_ORCID"))
    assert(rec.reasonCodes.contains("EXACT_DIFFERENT_OPENALEX_A"))
    assertEquals(rec.features("exactId.orcid"), 1.0)
    assertEquals(rec.features("exactId.openalex-a"), -1.0)
  }

  test("work-level ACCEPTED decision is valid and records only work-level features") {
    val (_, d) = decide(
      IdentifierSet.of(NS.Doi -> "10.1000/x", NS.Orcid -> Fixtures.OrcidA),
      IdentifierSet.of(NS.Doi -> "10.1000/X", NS.Orcid -> Fixtures.OrcidB),
      Fixtures.WorkCandidate
    )
    val rec = d.get
    assertEquals(Validation.errors(rec), Vector.empty)
    assert(
      rec.features.keySet.forall(k =>
        NS.values.exists(n => k == s"exactId.${n.key}" && n.level == EntityLevel.Work)
      )
    )
  }

  test("no exact decision yields no record") {
    val (o, d) = decide(sameOrcid, IdentifierSet.empty)
    assertEquals(o.kind, ExactOutcomeKind.NoDecision)
    assertEquals(d, None)
  }

  test("a malformed run ID or a non-UTC timestamp is rejected, never defaulted") {
    val l = sameOrcid
    val none = ConflictReport.empty
    assert(ExactDecisions.decide(c, l, l, none, ctx.copy(runId = "run1:nope")).isLeft)
    assert(
      ExactDecisions.decide(c, l, l, none, ctx.copy(decidedAt = "2026-11-15T12:00:00+01:00")).isLeft
    )
  }

  test("no feature, rule or reason code of any decision asserts DBLP-PID equality") {
    val l = IdentifierSet.of(NS.Orcid -> Fixtures.OrcidA, NS.OpenAlexAuthor -> "A1")
    val r = IdentifierSet.of(NS.Orcid -> Fixtures.OrcidA, NS.OpenAlexAuthor -> "A2")
    val recs = Vector(accepted, decide(l, r)._2.get)
    recs.foreach { d =>
      (d.features.keys ++ d.rulesFired ++ d.reasonCodes).foreach(t =>
        assert(!Validators.assertsDblpPidEquality(t), t)
      )
    }
  }
}
