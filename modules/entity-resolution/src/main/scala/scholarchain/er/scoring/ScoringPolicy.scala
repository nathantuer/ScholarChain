package scholarchain.er.scoring

import java.util.Locale

import scholarchain.core.ids.IdEncoding
import scholarchain.core.model.MatchOutcome
import scholarchain.er.features.Features

/**
 * Thresholds of one kind (ER.md section 8.3). The invariant
 * `0 <= reject <= llmBandMin <= llmBandMax <= accept <= 1` is checked at construction; a violation
 * throws `IllegalArgumentException` (use [[Thresholds.validated]] for an `Either`).
 */
final case class Thresholds(
    accept: Double,
    reject: Double,
    llmBandMin: Double,
    llmBandMax: Double
) {
  require(
    Thresholds.invariantError(accept, reject, llmBandMin, llmBandMax).isEmpty,
    Thresholds.invariantError(accept, reject, llmBandMin, llmBandMax).getOrElse("")
  )
}

object Thresholds {

  def invariantError(accept: Double, reject: Double, min: Double, max: Double): Option[String] =
    if (Seq(accept, reject, min, max).exists(v => v.isNaN || v.isInfinite))
      Some("thresholds must be finite")
    else if (!(0.0 <= reject && reject <= min && min <= max && max <= accept && accept <= 1.0))
      Some(
        s"thresholds violate 0 <= reject <= llmBandMin <= llmBandMax <= accept <= 1: " +
          s"reject=$reject llmBandMin=$min llmBandMax=$max accept=$accept"
      )
    else None

  def validated(
      accept: Double,
      reject: Double,
      min: Double,
      max: Double
  ): Either[String, Thresholds] =
    invariantError(accept, reject, min, max).toLeft(Thresholds(accept, reject, min, max))
}

/** The scoring definition of one candidate kind: bias, weights and thresholds. */
final case class KindPolicy(bias: Double, weights: Map[String, Double], thresholds: Thresholds) {
  require(
    (bias +: weights.values.toVector).forall(v => !v.isNaN && !v.isInfinite),
    "bias and weights must be finite"
  )
}

/** The outcome of thresholding one score (interim DP-1 boundary convention, ER.md section 8.3). */
final case class ScoreOutcome(decision: MatchOutcome, reasonCode: String, llmEligible: Boolean)

/**
 * A versioned scoring policy (interim O3: defined inside the module, not core configuration). Every
 * value is part of [[ScoringPolicy.digest]]; a pinned test fails when a value changes without a new
 * version.
 *
 * @param sourcePairPriors
 *   `source.pairPrior` value per source pair (`Features.sourcePairKey`); any pair not listed is 0.
 */
final case class ScoringPolicy(
    version: String,
    featureVersion: String,
    researcher: KindPolicy,
    work: KindPolicy,
    researcherSourcePriors: Map[String, Double],
    workSourcePriors: Map[String, Double]
)

object ScoringPolicy {

  def logistic(x: Double): Double = 1.0 / (1.0 + math.exp(-x))

  /**
   * `logistic(bias + Σ w·f)` over the **present** features that have a weight, summed in feature
   * name order (byte-wise UTF-8) so the result is deterministic. A present feature without a weight
   * contributes nothing. The result is an **uncalibrated score**, not a probability (no gold labels
   * exist; ER.md section 10.4).
   */
  def score(kind: KindPolicy, features: Map[String, Double]): Double = {
    val keys = IdEncoding.sortedDistinct(features.keys)
    val z = keys.foldLeft(kind.bias)((s, k) => s + kind.weights.getOrElse(k, 0.0) * features(k))
    logistic(z)
  }

  /**
   * Interim boundary convention (DP-1 proposal, pending human confirmation):
   *   - score >= accept: ACCEPTED (`SCORE_ACCEPT`; the pipeline writes `SCORE_ACCEPT_CAPPED`
   *     instead when a cap turns it into UNRESOLVED);
   *   - score < reject: REJECTED (`SCORE_REJECT`);
   *   - llmBandMin <= score < llmBandMax: UNRESOLVED, `LLM_ELIGIBLE`;
   *   - otherwise: UNRESOLVED (`SCORE_UNRESOLVED`).
   */
  def outcome(t: Thresholds, score: Double): ScoreOutcome =
    if (score >= t.accept) ScoreOutcome(MatchOutcome.Accepted, "SCORE_ACCEPT", false)
    else if (score < t.reject) ScoreOutcome(MatchOutcome.Rejected, "SCORE_REJECT", false)
    else if (score >= t.llmBandMin && score < t.llmBandMax)
      ScoreOutcome(MatchOutcome.Unresolved, "LLM_ELIGIBLE", true)
    else ScoreOutcome(MatchOutcome.Unresolved, "SCORE_UNRESOLVED", false)

  private def num(d: Double): String = String.format(Locale.ROOT, "%.17g", d)

  private def kindLines(name: String, k: KindPolicy): Vector[String] =
    Vector(
      s"$name.bias=${num(k.bias)}",
      s"$name.accept=${num(k.thresholds.accept)}",
      s"$name.reject=${num(k.thresholds.reject)}",
      s"$name.llmBandMin=${num(k.thresholds.llmBandMin)}",
      s"$name.llmBandMax=${num(k.thresholds.llmBandMax)}"
    ) ++ k.weights.toVector.map((f, w) => s"$name.weight.$f=${num(w)}")

  /**
   * The canonical text of every value of the policy, one sorted line per value, including every
   * parameter of the pipeline rule set [[PipelineRules]] (review R-ER-B1 MINOR-3).
   */
  def canonicalText(p: ScoringPolicy): String = {
    val lines = Vector(s"version=${p.version}", s"featureVersion=${p.featureVersion}") ++
      kindLines("researcher", p.researcher) ++ kindLines("work", p.work) ++
      p.researcherSourcePriors.toVector.map((k, v) => s"researcher.prior.$k=${num(v)}") ++
      p.workSourcePriors.toVector.map((k, v) => s"work.prior.$k=${num(v)}") ++
      PipelineRules.canonicalLines
    IdEncoding.sortedDistinct(lines).mkString("\n")
  }

  /** SHA-256 of [[canonicalText]] (pinned by a test together with the version). */
  def digest(p: ScoringPolicy): String = IdEncoding.textHash(canonicalText(p))

  import Features.{R, W}

  /**
   * Policy `er-v1`. Every value is set **a priori**, not tuned: no gold labels exist (H9, H13).
   * Rationale per value: ER.md section 10.7.
   */
  val V1: ScoringPolicy = ScoringPolicy(
    version = "er-v1",
    featureVersion = Features.Version,
    researcher = KindPolicy(
      bias = -5.0,
      weights = Map(
        R.NameForm -> 2.0,
        R.NameSurname -> 1.0,
        R.NameGiven -> 1.5,
        R.NameGivenFull -> 1.0,
        R.NameSuffix -> 1.5,
        R.OrderPosition -> 0.25,
        R.OrderRelative -> -0.25,
        R.CoauthorJaccard -> 3.0,
        R.CoauthorShared -> 0.6,
        R.AffInstitution -> 1.5,
        R.AffText -> 1.0,
        R.Year -> -0.03,
        R.VenueId -> 0.5,
        R.VenueName -> 0.5,
        R.Citation -> 0.0,
        R.SourcePrior -> 1.0,
        "exactId.orcid" -> 4.0,
        "exactId.openalex-a" -> 3.0,
        "exactId.s2-author" -> 2.0
      ),
      thresholds = Thresholds(accept = 0.95, reject = 0.2, llmBandMin = 0.5, llmBandMax = 0.95)
    ),
    work = KindPolicy(
      bias = -6.0,
      weights = Map(
        W.TitleEqual -> 3.0,
        W.TitleJaccard -> 2.0,
        W.TitleChars -> 2.0,
        W.Year -> -1.0,
        W.VenueId -> 0.5,
        W.VenueName -> 0.5,
        W.AuthorSurnames -> 2.0,
        W.AuthorCount -> 1.0,
        W.SourcePrior -> 1.0,
        "exactId.doi" -> 2.0,
        "exactId.arxiv" -> 2.0,
        "exactId.openalex-w" -> 2.0,
        "exactId.s2-paper" -> 1.5,
        "exactId.s2-corpus" -> 1.5,
        "exactId.repo-url" -> 0.5
      ),
      thresholds = Thresholds(accept = 0.95, reject = 0.2, llmBandMin = 0.5, llmBandMax = 0.95)
    ),
    researcherSourcePriors = Map(
      "DBLP|DBLP" -> 0.5,
      "CROSSREF|CROSSREF" -> -0.25
    ),
    workSourcePriors = Map(
      "DBLP|DBLP" -> -0.5,
      "OPENALEX|OPENALEX" -> -0.5,
      "CROSSREF|CROSSREF" -> -0.5
    )
  )
}
