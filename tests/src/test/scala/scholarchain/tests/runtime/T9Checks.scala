package scholarchain.tests.runtime

import scholarchain.core.json.{AnswerHash, Json}
import scholarchain.core.model.*
import scholarchain.core.validation.{RuntimeValidators, Validation}
import scholarchain.core.validation.RuntimeValidators.given
import scholarchain.core.validation.Validators.given
import scholarchain.rag.runtime.*
import scholarchain.storage.testkit.RuntimeFixture

/**
 * One oracle check of a benchmark question. `kind` groups checks for reporting: `GRAPH`
 * (deterministic graph retrieval: values, IDs, paths, ranks), `SEMANTIC` (semantic retrieval kept
 * descriptive), `PLAN`, `RESOLUTION`, `STATUS` (status, abstention, reason codes), `TEXT`,
 * `CONTRACT` (core floor), `AUDIT`.
 */
final case class Check(kind: String, label: String, ok: Boolean, expected: String, actual: String)

object Kinds {
  val Graph = "GRAPH"
  val Semantic = "SEMANTIC"
  val Plan = "PLAN"
  val Resolution = "RESOLUTION"
  val Status = "STATUS"
  val Text = "TEXT"
  val Contract = "CONTRACT"
  val Audit = "AUDIT"
}

/** Check builders over one workflow outcome. */
final class Probe(val outcome: Either[RuntimeError, WorkflowResult], val fx: RuntimeFixture) {
  import Kinds.*

  private val buf = Vector.newBuilder[Check]
  def checks: Vector[Check] = buf.result()

  def add(kind: String, label: String, ok: Boolean, expected: Any, actual: Any): Unit =
    buf += Check(kind, label, ok, String.valueOf(expected), String.valueOf(actual))

  def r: Option[WorkflowResult] = outcome.toOption

  def as: Vector[ClaimAssertion] = r.toVector.flatMap(_.answer.claims.flatMap(_.assertions))

  def item(id: String): Option[EvidenceItem] = r.flatMap(_.bundle.items.find(_.evidenceId == id))

  // ---- outcome ----

  def answered(): Boolean = {
    add(Contract, "answered (not refused)", outcome.isRight, "ANSWERED", outcome.left.toOption)
    outcome.isRight
  }

  def refused(code: String, reason: Option[AnswerReasonCode]): Unit = {
    add(
      Plan,
      "refused with code",
      outcome.left.toOption.map(_.code).contains(code),
      code,
      outcome.left.toOption.map(_.code)
    )
    add(
      Status,
      "refusal reason code",
      outcome.left.toOption.flatMap(_.reasonCode) == reason,
      reason,
      outcome.left.toOption.flatMap(_.reasonCode)
    )
  }

  // ---- plan ----

  def ops(expected: Set[QueryOperation]): Unit = {
    val got = r.toVector.flatMap(_.plan.ops).toSet
    add(
      Plan,
      "plan operations",
      got == expected,
      expected.map(_.wire).toVector.sorted,
      got.map(_.wire).toVector.sorted
    )
  }

  def window(expected: String): Unit =
    add(
      Plan,
      "plan window",
      r.map(_.plan.windowLabel).contains(expected),
      expected,
      r.map(_.plan.windowLabel)
    )

  def param(key: String, expected: Option[String]): Unit = {
    val got = r.flatMap(_.plan.param(key))
    add(Plan, s"plan parameter $key", got == expected, expected, got)
  }

  // ---- resolution ----

  def resolution(
      mention: String,
      status: ResolutionStatus,
      selected: Option[String],
      candidates: Set[String]
  ): Unit = {
    val res = r.toVector.flatMap(_.resolutions).find(_.mention == mention)
    add(
      Resolution,
      s"resolution of '$mention'",
      res.map(_.status).contains(status),
      status.wire,
      res.map(_.status.wire)
    )
    add(
      Resolution,
      s"selected for '$mention'",
      res.exists(_.selectedResearcherId == selected),
      selected,
      res.map(_.selectedResearcherId)
    )
    add(
      Resolution,
      s"candidates for '$mention'",
      res.exists(_.candidates.map(_.researcherId).toSet == candidates),
      T9Oracle.sortIds(candidates),
      res.map(x => T9Oracle.sortIds(x.candidates.map(_.researcherId)))
    )
  }

  def candidateAffiliations(mention: String, expected: Map[String, Set[String]]): Unit = {
    val res = r.toVector.flatMap(_.resolutions).find(_.mention == mention)
    val got = res.toVector
      .flatMap(_.candidates)
      .map(c => c.researcherId -> c.affiliationInstitutionIds.toSet)
      .toMap
    add(Resolution, s"candidate affiliations for '$mention'", got == expected, expected, got)
  }

  // ---- status ----

  def status(allowed: Set[VerificationStatus]): Unit = {
    val got = r.map(_.answer.verificationStatus)
    add(
      Status,
      "answer status",
      got.exists(allowed.contains),
      allowed.map(_.wire).toVector.sorted.mkString("|"),
      got.map(_.wire)
    )
  }

  def verified(): Unit = status(Set(VerificationStatus.Verified))
  def notVerified(): Unit =
    status(
      Set(
        VerificationStatus.PartiallySupported,
        VerificationStatus.Unsupported,
        VerificationStatus.Conflicting
      )
    )

  def abstained(expected: Boolean): Unit =
    add(
      Status,
      "abstained",
      r.map(_.answer.abstained).contains(expected),
      expected,
      r.map(_.answer.abstained)
    )

  def reasons(include: Set[AnswerReasonCode], exclude: Set[AnswerReasonCode] = Set.empty): Unit = {
    val got = r.toVector.flatMap(_.answer.reasonCodes).toSet
    if (include.nonEmpty)
      add(
        Status,
        "reason codes include",
        include.subsetOf(got),
        include.map(_.wire).toVector.sorted,
        got.map(_.wire).toVector.sorted
      )
    if (exclude.nonEmpty)
      add(
        Status,
        "reason codes exclude",
        (exclude & got).isEmpty,
        s"none of ${exclude.map(_.wire).toVector.sorted}",
        got.map(_.wire).toVector.sorted
      )
  }

  def noClaims(): Unit =
    add(Status, "no claims", r.exists(_.answer.claims.isEmpty), 0, r.map(_.answer.claims.size))

  // ---- deterministic graph values ----

  private def matching(
      p: ClaimPredicate,
      subject: String,
      obj: Option[String],
      window: Option[String],
      measure: Option[String]
  ): Vector[ClaimAssertion] =
    as.filter(a =>
      a.predicate == p && a.subjectId == subject && obj.forall(o => a.objectId.contains(o)) &&
        window.forall(w => a.windowLabel.contains(w)) && measure.forall(m => a.measure.contains(m))
    )

  /** Every matching assertion carries exactly `expected` (and at least one exists). */
  def value(
      p: ClaimPredicate,
      subject: String,
      expected: String,
      obj: Option[String] = None,
      window: Option[String] = None,
      measure: Option[String] = None,
      kind: String = Graph
  ): Unit = {
    val got = matching(p, subject, obj, window, measure).map(_.value).distinct
    add(
      kind,
      s"${p.wire} subject=$subject${obj.fold("")(o => s" object=$o")}${window
          .fold("")(w => s" window=$w")}${measure.fold("")(m => s" measure=$m")}",
      got == Vector(expected),
      expected,
      if (got.isEmpty) "absent" else got.mkString(",")
    )
  }

  /** The set of values of a set-valued predicate for the subject. */
  def values(
      p: ClaimPredicate,
      subject: String,
      expected: Set[String],
      obj: Option[String] = None,
      subsetOk: Boolean = false
  ): Unit = {
    val got = matching(p, subject, obj, None, None).map(_.value).toSet
    val ok = if (subsetOk) got.nonEmpty && got.subsetOf(expected) else got == expected
    add(
      Graph,
      s"${p.wire} values subject=$subject${obj
          .fold("")(o => s" object=$o")}${if (subsetOk) " (non-empty subset)" else ""}",
      ok,
      T9Oracle.sortIds(expected),
      T9Oracle.sortIds(got)
    )
  }

  def absent(p: ClaimPredicate, subject: Option[String] = None, kind: String = Graph): Unit = {
    val got = as.filter(a => a.predicate == p && subject.forall(_ == a.subjectId))
    add(
      kind,
      s"no ${p.wire}${subject.fold("")(s => s" for $s")}",
      got.isEmpty,
      "absent",
      got.map(a => s"${a.subjectId}=${a.value}").mkString(",")
    )
  }

  /** RANK_POSITION assertions equal the oracle's rows and ties (subject → rank). */
  def ranks(metric: String, expected: (Vector[T9Oracle.Ranked], Vector[T9Oracle.Ranked])): Unit = {
    val exp = (expected._1 ++ expected._2).map(x => x.researcherId -> x.rank.toString).toMap
    val got = as.filter(_.predicate == ClaimPredicate.RankPosition).map(a => a.subjectId -> a.value)
    add(
      Graph,
      s"RANK_POSITION by $metric (rows and ties at the cut)",
      got.toMap == exp && got.size == exp.size,
      exp.toVector.sortBy(x => (x._2.toInt, x._1)),
      got.sortBy(x => (x._2.toInt, x._1))
    )
    val measures = as.filter(_.predicate == ClaimPredicate.RankPosition).flatMap(_.measure).toSet
    add(
      Graph,
      "RANK_POSITION measure is the ranked metric",
      measures == Set(metric) || got.isEmpty,
      metric,
      measures
    )
  }

  def rankFilters(expected: Vector[EligibilityFilter]): Unit = {
    val rs = as.filter(_.predicate == ClaimPredicate.RankPosition)
    add(
      Graph,
      "rank assertions carry the eligibility filter (resolved ID)",
      rs.nonEmpty && rs.forall(a =>
        a.eligibilityFilters.map(f => (f.kind, f.resolvedId)) == expected.map(f =>
          (f.kind, f.resolvedId)
        )
      ),
      expected.map(f => s"${f.kind.wire}:${f.resolvedId.getOrElse("-")}"),
      rs.map(_.eligibilityFilters.map(f => s"${f.kind.wire}:${f.resolvedId.getOrElse("-")}"))
        .distinct
    )
    val scopes = as.flatMap(_.metricScope).toSet
    add(
      Graph,
      "every windowed assertion is WHOLE_WINDOW",
      scopes.subsetOf(Set(MetricScope.WholeWindow)),
      "WHOLE_WINDOW",
      scopes.map(_.wire)
    )
  }

  /** Each assertion of the predicate for the subject cites only items of the allowed types. */
  def cites(p: ClaimPredicate, subject: String, types: Set[EvidenceType]): Unit = {
    val got = matching(p, subject, None, None, None)
      .flatMap(_.evidenceIds)
      .flatMap(item)
      .map(_.evidenceType)
      .toSet
    add(
      Graph,
      s"${p.wire} of $subject cites ${types.map(_.wire).mkString("|")}",
      got.nonEmpty && got.subsetOf(types),
      types.map(_.wire),
      got.map(_.wire)
    )
  }

  // ---- text ----

  def text(contains: String): Unit = {
    val t = r.map(_.answer.answerText).getOrElse("")
    add(
      Text,
      s"answer text contains '$contains'",
      t.contains(contains),
      contains,
      if (t.length > 300) t.take(300) + "..." else t
    )
  }

  def textNot(s: String): Unit = {
    val t = r.map(_.answer.answerText).getOrElse("")
    add(
      Text,
      s"answer text does not contain '$s'",
      !t.contains(s),
      s"no '$s'",
      if (t.contains(s)) "present" else "absent"
    )
  }

  // ---- floors applied to every answered question ----

  def contractFloor(): Unit = r.foreach { w =>
    add(
      Contract,
      "answer passes core validation",
      Validation.validate(w.answer).isRight,
      "valid",
      Validation.validate(w.answer).left.toOption
    )
    add(
      Contract,
      "bundle passes core validation",
      Validation.validate(w.bundle).isRight,
      "valid",
      Validation.validate(w.bundle).left.toOption
    )
    val ab = RuntimeValidators.answerAgainstBundle(w.answer, w.bundle)
    add(Contract, "answer against bundle", ab.isEmpty, "no violations", ab)
    val noEv = w.answer.claims.filter(_.evidenceIds.isEmpty)
    add(Contract, "every claim cites evidence IDs", noEv.isEmpty, 0, noEv.size)
    val ids = w.bundle.items.map(_.evidenceId).toSet
    val bad = w.answer.claims
      .flatMap(c => c.evidenceIds ++ c.assertions.flatMap(_.evidenceIds))
      .filterNot(ids.contains)
    add(Contract, "every cited ID is in the bundle", bad.isEmpty, "none missing", bad)
    val det = w.bundle.items
      .filter(_.evidenceType.evidenceClass == EvidenceClass.Deterministic)
      .map(_.evidenceId)
      .toSet
    val descOnly = w.answer.claims.filter(c =>
      c.verificationStatus == VerificationStatus.Verified && c.assertions.exists(a =>
        !a.evidenceIds.exists(det.contains)
      )
    )
    add(
      Contract,
      "no VERIFIED assertion rests on descriptive evidence only",
      descOnly.isEmpty,
      0,
      descOnly.size
    )
    val verifiedWithBlocker = w.answer.verificationStatus == VerificationStatus.Verified &&
      w.answer.reasonCodes.exists(c =>
        AnswerReasonCode.PreventsVerified.contains(c) || c == AnswerReasonCode.BudgetExceeded
      )
    add(
      Contract,
      "a VERIFIED answer carries no partial-support reason code",
      !verifiedWithBlocker,
      "consistent",
      w.answer.reasonCodes.map(_.wire)
    )
    val abst = w.answer.abstained
    add(
      Contract,
      "abstained answers are UNSUPPORTED with no claims",
      !abst || (w.answer.claims.isEmpty && w.answer.verificationStatus == VerificationStatus.Unsupported),
      "consistent",
      s"claims=${w.answer.claims.size} status=${w.answer.verificationStatus.wire}"
    )
  }

  def auditFloor(): Unit = r.foreach { w =>
    val a = w.audit
    add(
      Audit,
      "audit record passes core validation",
      Validation.validate(a).isRight,
      "valid",
      Validation.validate(a).left.toOption
    )
    add(
      Audit,
      "audit answer hash matches the answer",
      a.answerSha256 == AnswerHash.sha256(w.answer),
      AnswerHash.sha256(w.answer),
      a.answerSha256
    )
    add(
      Audit,
      "audit IDs match answer and bundle",
      (a.queryId, a.answerId, a.evidenceBundleId) == (
        w.answer.queryId,
        w.answer.answerId,
        w.bundle.bundleId
      ),
      "equal",
      (a.queryId, a.answerId, a.evidenceBundleId)
    )
    add(Audit, "audit plan is the plan", a.plan == w.plan.plan, "equal", "differs")
    add(
      Audit,
      "audit evidence IDs are the bundle's",
      a.evidenceIds == T9Oracle.sortIds(w.bundle.items.map(_.evidenceId)),
      "bundle IDs sorted",
      a.evidenceIds.size
    )
    val selected = w.resolutions.flatMap(_.selectedResearcherId).toSet
    add(
      Audit,
      "audit resolved IDs include every selection",
      selected.subsetOf(a.resolvedResearcherIds.toSet),
      T9Oracle.sortIds(selected),
      a.resolvedResearcherIds
    )
    add(Audit, "audit resolutions", a.resolutions == w.resolutions, "equal", "differs")
    add(Audit, "audit graph run", a.graphRunId == fx.graphRunId, fx.graphRunId, a.graphRunId)
    add(
      Audit,
      "audit metric policy versions",
      a.metricPolicyVersions.get("graph-policy").contains(fx.policyVersion),
      fx.policyVersion,
      a.metricPolicyVersions
    )
    add(
      Audit,
      "audit prompt and schema versions",
      a.promptVersions.nonEmpty && a.jsonSchemaVersions.nonEmpty,
      "non-empty",
      (a.promptVersions, a.jsonSchemaVersions)
    )
    add(
      Audit,
      "audit model ID and version",
      a.modelId.nonEmpty && a.modelVersion.nonEmpty,
      "non-empty",
      (a.modelId, a.modelVersion)
    )
    add(
      Audit,
      "audit stage latencies",
      a.stageLatencyMs.keySet == Stages.All.toSet,
      Stages.All,
      a.stageLatencyMs.keySet
    )
    add(
      Audit,
      "audit status, reasons, abstention equal the answer's",
      (a.verificationStatus, a.reasonCodes, a.abstained) == (
        w.answer.verificationStatus,
        w.answer.reasonCodes,
        w.answer.abstained
      ),
      (w.answer.verificationStatus, w.answer.reasonCodes, w.answer.abstained),
      (a.verificationStatus, a.reasonCodes, a.abstained)
    )
    val persisted = fx.audits.get(a.queryId)
    add(
      Audit,
      "audit persisted and read back",
      persisted == Right(Some(a)),
      "stored",
      persisted.map(_.isDefined)
    )
    val json = Json.canonicalLine(a) + Json.canonicalLine(w.answer)
    val leaked = Vector("reasoning", "thinking", "chainOfThought", "chain_of_thought").filter(k =>
      json.contains(s"\"$k\"")
    )
    add(Audit, "no reasoning field in audit or answer", leaked.isEmpty, "none", leaked)
  }
}
