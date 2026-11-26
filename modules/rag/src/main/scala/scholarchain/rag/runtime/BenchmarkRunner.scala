package scholarchain.rag.runtime

import java.nio.charset.StandardCharsets

import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.core.model.*
import upickle.default.ReadWriter

/**
 * One benchmark question (RAG.md section 13.13): JSON Lines, one object per line with `questionId`
 * (non-blank, unique), `question`, and `fixture` (the name of a workflow the caller supplies, or
 * null for the default).
 */
final case class BenchmarkQuestion(questionId: String, question: String, fixture: Option[String])
    derives ReadWriter

/** One claim of a benchmark result. */
final case class BenchmarkClaim(
    ordinal: Int,
    text: String,
    status: VerificationStatus,
    evidenceIds: Vector[String],
    assertions: Vector[ClaimAssertion]
) derives ReadWriter

/** One draft's verification outcome (kept, removed, text source, failures). */
final case class BenchmarkOutcome(
    draftIndex: Int,
    status: VerificationStatus,
    kept: Boolean,
    textSource: String,
    failures: Vector[String]
) derives ReadWriter

/**
 * The result of one question. `outcome` is `ANSWERED` (an answer, possibly abstained) or `REFUSED`
 * (no answer: `errorCode`, and `reasonCodes` holds the refusal's reason code when it has one).
 * Deterministic graph evidence and descriptive semantic context are reported separately.
 */
final case class BenchmarkResult(
    questionId: String,
    question: String,
    fixture: Option[String],
    outcome: String,
    errorCode: Option[String],
    plan: Option[QueryPlan],
    windowLabel: Option[String],
    resolutions: Vector[ResearcherResolution],
    answerStatus: Option[VerificationStatus],
    abstained: Boolean,
    reasonCodes: Vector[AnswerReasonCode],
    claims: Vector[BenchmarkClaim],
    verification: Vector[BenchmarkOutcome],
    deterministicEvidenceIds: Vector[String],
    deterministicEvidenceTypes: Map[String, Int],
    descriptiveEvidenceIds: Vector[String],
    semanticContextKeys: Vector[String],
    answerText: Option[String],
    answerSha256: Option[String],
    stageLatencyMs: Map[String, Long],
    totalLatencyMs: Long
) derives ReadWriter

/** Counts over a benchmark run, graph retrieval and semantic retrieval kept apart. */
final case class BenchmarkSummary(
    questions: Int,
    answered: Int,
    refused: Int,
    abstained: Int,
    byStatus: Map[String, Int],
    byReasonCode: Map[String, Int],
    claims: Int,
    verifiedClaims: Int,
    removedDrafts: Int,
    deterministicEvidenceItems: Int,
    questionsWithDeterministicEvidence: Int,
    semanticContextItems: Int,
    questionsWithSemanticContext: Int
) derives ReadWriter

/**
 * The benchmark runner (RAG.md section 13.13; for test-engineer's T9). It runs each question
 * through a supplied offline workflow and returns deterministic results: the request run of a
 * question is derived from its ID ([[traceIdOf]]), and with a fixed [[RuntimeClock]] every latency
 * is 0 and every timestamp is fixed, so equal inputs give byte-identical output ([[write]]). The
 * questions and the independent oracle are test-engineer's; this runner holds neither.
 */
object BenchmarkRunner {

  /** Parses benchmark JSON Lines (blank lines ignored); duplicate or blank IDs are refused. */
  def parse(text: String): Either[String, Vector[BenchmarkQuestion]] = {
    val lines = text.split("\n").toVector.map(_.strip()).zipWithIndex.filter(_._1.nonEmpty)
    lines
      .foldLeft[Either[String, Vector[BenchmarkQuestion]]](Right(Vector.empty)) {
        case (acc, (l, i)) =>
          acc.flatMap(v =>
            Json.parse[BenchmarkQuestion](l).left.map(m => s"line ${i + 1}: $m").map(v :+ _)
          )
      }
      .flatMap { qs =>
        val ids = qs.map(_.questionId)
        if (ids.exists(_.strip().isEmpty)) Left("a questionId is blank")
        else if (ids.distinct.size != ids.size) Left("questionIds must be unique")
        else Right(qs)
      }
  }

  /** A `run1:` request run derived from the question ID (version-4 shaped, deterministic). */
  def traceIdOf(questionId: String): String = {
    val h = IdEncoding.sha256Hex(s"benchmark $questionId".getBytes(StandardCharsets.UTF_8))
    s"run1:${h.substring(0, 8)}-${h.substring(8, 12)}-4${h.substring(13, 16)}-8${h.substring(17, 20)}-${h.substring(20, 32)}"
  }

  def runOne(q: BenchmarkQuestion, workflow: RuntimeWorkflow): BenchmarkResult =
    workflow.run(q.question, traceIdOf(q.questionId)) match {
      case Left(e) =>
        BenchmarkResult(
          q.questionId,
          q.question,
          q.fixture,
          "REFUSED",
          Some(e.code),
          None,
          None,
          Vector.empty,
          None,
          false,
          e.reasonCode.toVector,
          Vector.empty,
          Vector.empty,
          Vector.empty,
          Map.empty,
          Vector.empty,
          Vector.empty,
          None,
          None,
          Map.empty,
          0L
        )
      case Right(r) =>
        val det = r.bundle.items.filter(_.evidenceType.evidenceClass == EvidenceClass.Deterministic)
        val desc = r.bundle.items.filter(_.evidenceType.evidenceClass == EvidenceClass.Descriptive)
        BenchmarkResult(
          q.questionId,
          q.question,
          q.fixture,
          "ANSWERED",
          None,
          Some(r.plan.plan),
          Some(r.plan.windowLabel),
          r.resolutions,
          Some(r.answer.verificationStatus),
          r.answer.abstained,
          r.answer.reasonCodes,
          r.answer.claims.map(c =>
            BenchmarkClaim(c.ordinal, c.text, c.verificationStatus, c.evidenceIds, c.assertions)
          ),
          r.verification.map(o =>
            BenchmarkOutcome(o.draftIndex, o.status, o.kept, o.textSource, o.failures)
          ),
          det.map(_.evidenceId),
          det.groupBy(_.evidenceType.wire).view.mapValues(_.size).toMap,
          desc.map(_.evidenceId),
          r.descriptiveContext.map(_.vectorKey),
          Some(r.answer.answerText),
          Some(r.audit.answerSha256),
          r.audit.stageLatencyMs,
          r.audit.totalLatencyMs
        )
    }

  /**
   * Runs every question with the workflow its `fixture` names (`None` → `default`). A question
   * whose fixture is unknown is `REFUSED` with `UNKNOWN_FIXTURE`.
   */
  def run(
      questions: Vector[BenchmarkQuestion],
      workflows: Map[String, RuntimeWorkflow],
      default: String = "default"
  ): Vector[BenchmarkResult] =
    questions.map { q =>
      workflows.get(q.fixture.getOrElse(default)) match {
        case Some(w) => runOne(q, w)
        case None => unknownFixture(q)
      }
    }

  private def unknownFixture(q: BenchmarkQuestion): BenchmarkResult =
    BenchmarkResult(
      q.questionId,
      q.question,
      q.fixture,
      "REFUSED",
      Some("UNKNOWN_FIXTURE"),
      None,
      None,
      Vector.empty,
      None,
      false,
      Vector.empty,
      Vector.empty,
      Vector.empty,
      Vector.empty,
      Map.empty,
      Vector.empty,
      Vector.empty,
      None,
      None,
      Map.empty,
      0L
    )

  /** Results as canonical JSON Lines (sorted keys, one result per line, question order). */
  def write(results: Vector[BenchmarkResult]): String =
    results.map(Json.canonicalLine(_)).mkString("", "\n", "\n")

  def summary(results: Vector[BenchmarkResult]): BenchmarkSummary = {
    val answered = results.filter(_.outcome == "ANSWERED")
    def count(xs: Vector[String]) = xs.groupBy(identity).view.mapValues(_.size).toMap
    BenchmarkSummary(
      questions = results.size,
      answered = answered.size,
      refused = results.size - answered.size,
      abstained = answered.count(_.abstained),
      byStatus = count(answered.flatMap(_.answerStatus.map(_.wire))),
      byReasonCode = count(results.flatMap(_.reasonCodes.map(_.wire))),
      claims = answered.map(_.claims.size).sum,
      verifiedClaims = answered.map(_.claims.count(_.status == VerificationStatus.Verified)).sum,
      removedDrafts = answered.map(_.verification.count(!_.kept)).sum,
      deterministicEvidenceItems = answered.map(_.deterministicEvidenceIds.size).sum,
      questionsWithDeterministicEvidence = answered.count(_.deterministicEvidenceIds.nonEmpty),
      semanticContextItems = answered.map(_.semanticContextKeys.size).sum,
      questionsWithSemanticContext = answered.count(_.semanticContextKeys.nonEmpty)
    )
  }
}
