package scholarchain.er.adjudication

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}

import scala.util.Try

/**
 * The adjudication run modes a ResolveRun accepts. `disabled` and `replay` as in O18 P1; ER-G1 adds
 * (PROPOSED, pending the human) `live` (the billable Bedrock adjudicator, capped: `max-calls` at
 * most [[AdjudicationSettings$.LiveMaxCalls]], `max-concurrency` at most
 * [[AdjudicationSettings$.LiveMaxConcurrency]]) and `fake` (an offline, deterministic ABSTAIN
 * adjudicator for end-to-end proofs; its `model-id` must start with
 * [[AdjudicationSettings$.FakeModelPrefix]], so every fake decision names itself in
 * `modelVersion`). ER.md section 14.8.
 */
enum AdjudicationMode(val wire: String) {
  case Disabled extends AdjudicationMode("disabled")
  case Replay extends AdjudicationMode("replay")
  case Live extends AdjudicationMode("live")
  case Fake extends AdjudicationMode("fake")
}

/**
 * Interim module-local adjudication settings (parent order deliverable 7, O3, O18 P1; ER.md section
 * 14.7). Every key is required; there are no defaults. Credentials are never accepted.
 */
final case class AdjudicationSettings(
    mode: AdjudicationMode,
    modelId: String,
    region: String,
    promptVersion: String,
    budget: AdjudicationBudget,
    cacheDir: Path,
    provenanceDir: Path
)

/**
 * Loader of the settings file `er-adjudication-settings-v1` (ER.md section 14.7). The format is a
 * strict flat subset: one `key = value` per line; blank lines and lines starting with `#` are
 * ignored; no quoting, includes, substitutions or nesting. A value is never echoed, and a line that
 * fails rule 0 is reported by its line number only (R-ER-D2b MINOR-2), so a pasted secret, for
 * example a base64 string ending in `=`, is never printed. Rules, in this order; the first failing
 * rule is reported: 0. every other line must be `key = value` with a key name matching
 * `[a-z][a-z0-9-]*`; any other line is reported by line number only, never its text; only keys that
 * passed this rule are ever named in an error;
 *   1. a key name that contains, case-insensitively, `secret`, `token`, `key`, `password` or
 *      `credential` is rejected, unless it is exactly one of the documented budget keys
 *      `max-input-tokens` and `max-output-tokens` (no other exemption: `model-id` contains none of
 *      the words);
 *   2. an unknown key is rejected;
 *   3. a duplicate key is rejected;
 *   4. every key of [[AdjudicationSettings$.Keys]] is required;
 *   5. a value that still holds a placeholder (`<...>`) is rejected;
 *   6. each value is checked, in this order, and the first failure is reported: `mode` is
 *      `disabled`, `replay`, `live` or `fake` (ER-G1), and `model-id` starts with `fake-` exactly
 *      when `mode` is `fake`; `model-id` matches `[A-Za-z0-9][A-Za-z0-9._:/-]*`; `region` matches
 *      `[a-z]{2}(-[a-z]+)+-[0-9]+`; `prompt-version` names a loadable prompt template; `max-calls`,
 *      `max-input-tokens` and `max-output-tokens` are non-negative integers, with `max-calls` at
 *      most `Int.MaxValue`; `max-concurrency` is an integer from 1 to `Int.MaxValue`; the budget
 *      then passes `AdjudicationBudget.check`; `cache-dir` and `provenance-dir` are absolute paths,
 *      and neither equals nor lies inside the other (R-ER-D2b NIT-4; lexical, after normalization;
 *      symbolic links are not resolved).
 */
object AdjudicationSettings {
  val Version: String = "er-adjudication-settings-v1"

  val Keys: Vector[String] = Vector(
    "cache-dir",
    "max-calls",
    "max-concurrency",
    "max-input-tokens",
    "max-output-tokens",
    "mode",
    "model-id",
    "prompt-version",
    "provenance-dir",
    "region"
  )

  /** ER-G1 (PROPOSED): the L1 cap on billable calls of one `live` run. */
  val LiveMaxCalls: Int = 40

  /** ER-G1 (PROPOSED): the cap on `max-concurrency` of a `live` run. */
  val LiveMaxConcurrency: Int = 2

  /** ER-G1 (PROPOSED): a `fake` run's model ID must start with this; a `live` one must not. */
  val FakeModelPrefix: String = "fake-"

  /** Key names exempt from the secret-like word rule (the documented token budgets). */
  val SecretRuleExemptions: Set[String] = Set("max-input-tokens", "max-output-tokens")

  /** Words that make a key name secret-like (case-insensitive substring match). */
  val SecretWords: Vector[String] = Vector("secret", "token", "key", "password", "credential")

  /** The file name of the committed example (placeholders only). */
  val ExampleResource: String = "/scholarchain/er/adjudication/adjudication.example.conf"

  /** Every key name must match this before any other rule (R-ER-D2b MINOR-2). */
  val KeyPattern: scala.util.matching.Regex = "[a-z][a-z0-9-]*".r

  private val ModelIdPattern = "[A-Za-z0-9][A-Za-z0-9._:/-]*".r
  private val RegionPattern = "[a-z]{2}(-[a-z]+)+-[0-9]+".r
  private val Placeholder = ".*<[^>]*>.*".r

  def isSecretLike(key: String): Boolean =
    !SecretRuleExemptions.contains(key) &&
      SecretWords.exists(w => key.toLowerCase(java.util.Locale.ROOT).contains(w))

  /** Parses the text of a settings file. */
  def parse(text: String): Either[String, AdjudicationSettings] = {
    val lines = text.split("\n", -1).toVector.map(_.stripSuffix("\r")).zipWithIndex
    // MINOR-2 (R-ER-D2b): the key name is checked before anything else; a line that is not
    // `<key> = <value>` with a valid key is reported by its number only, never its text.
    val pairs = lines.collect {
      case (l, i) if l.strip().nonEmpty && !l.strip().startsWith("#") =>
        val eq = l.indexOf('=')
        val key = if (eq < 0) "" else l.substring(0, eq).strip()
        if (eq < 0 || !KeyPattern.matches(key))
          Left(
            s"line ${i + 1}: not a `key = value` line with a key name matching " +
              "[a-z][a-z0-9-]* (the line is not shown)"
          )
        else Right(key -> l.substring(eq + 1).strip())
    }
    pairs.collectFirst { case Left(e) => e } match {
      case Some(e) => Left(s"$Version: $e")
      case None =>
        val kvs = pairs.collect { case Right(kv) => kv }
        val names = kvs.map(_._1)
        // NIT-A (R-ER-D2b-2, O20): credential-like and unknown keys are reported by line number
        // only; their text never appears in an error. Only the fixed known keys may be named.
        val numbered = lines.collect {
          case (l, i) if l.strip().nonEmpty && !l.strip().startsWith("#") =>
            (l.substring(0, l.indexOf('=')).strip(), i + 1)
        }
        val secretLines = numbered.collect { case (k, n) if isSecretLike(k) => n }
        val unknownLines = numbered.collect {
          case (k, n) if !Keys.contains(k) && !isSecretLike(k) => n
        }
        val dup = names.diff(names.distinct).distinct.sorted
        val missing = Keys.filterNot(names.contains)
        val placeholders = kvs.collect { case (k, v) if Placeholder.matches(v) => k }.sorted
        if (secretLines.nonEmpty)
          Left(
            s"$Version: credential-like keys are never accepted (lines " +
              s"${secretLines.mkString(", ")}; the key text is not shown)"
          )
        else if (unknownLines.nonEmpty)
          Left(
            s"$Version: unknown keys on lines ${unknownLines.mkString(", ")} (the key text is not " +
              s"shown); the known keys are: ${Keys.mkString(", ")}"
          )
        else if (dup.nonEmpty) Left(s"$Version: duplicate keys: ${dup.mkString(", ")}")
        else if (missing.nonEmpty) Left(s"$Version: missing keys: ${missing.mkString(", ")}")
        else if (placeholders.nonEmpty)
          Left(s"$Version: placeholder values: ${placeholders.mkString(", ")}")
        else build(kvs.toMap)
    }
  }

  private def nonNegLong(m: Map[String, String], k: String): Either[String, Long] =
    Try(m(k).toLong).toOption
      .filter(_ >= 0)
      .toRight(s"$Version: $k must be a non-negative integer")

  private def absPath(m: Map[String, String], k: String): Either[String, Path] =
    Try(Paths.get(m(k))).toOption
      .filter(_.isAbsolute)
      .map(_.normalize)
      .toRight(s"$Version: $k must be an absolute path")

  /**
   * True when two absolute paths are equal or one lies inside the other (R-ER-D2b NIT-4). Lexical,
   * on normalized paths; symbolic links are not resolved.
   */
  def overlap(a: Path, b: Path): Boolean = {
    val (x, y) = (a.normalize, b.normalize)
    x.startsWith(y) || y.startsWith(x)
  }

  private def build(m: Map[String, String]): Either[String, AdjudicationSettings] =
    for {
      mode <- AdjudicationMode.values
        .find(_.wire == m("mode"))
        .toRight(s"$Version: mode must be disabled, replay, live or fake (O18 P1, ER-G1)")
      model <- Either.cond(
        ModelIdPattern.matches(m("model-id")),
        m("model-id"),
        s"$Version: model-id is not a valid model ID"
      )
      // ER-G1 (PROPOSED): fake decisions name themselves; a live model ID never looks fake.
      _ <- Either.cond(
        (mode == AdjudicationMode.Fake) == model.startsWith(FakeModelPrefix),
        (),
        s"$Version: model-id must start with $FakeModelPrefix exactly when mode is fake (ER-G1)"
      )
      region <- Either.cond(
        RegionPattern.matches(m("region")),
        m("region"),
        s"$Version: region is not a valid region name"
      )
      pv <- PromptTemplate
        .load(m("prompt-version"))
        .map(_.version)
        .left
        .map(_ => s"$Version: prompt-version names no loadable prompt template")
      calls <- nonNegLong(m, "max-calls")
        .filterOrElse(_ <= Int.MaxValue, s"$Version: max-calls is too large")
      in <- nonNegLong(m, "max-input-tokens")
      out <- nonNegLong(m, "max-output-tokens")
      conc <- nonNegLong(m, "max-concurrency")
        .filterOrElse(c => c >= 1 && c <= Int.MaxValue, s"$Version: max-concurrency must be >= 1")
      budget <- AdjudicationBudget(calls.toInt, in, out, conc.toInt).check
      // ER-G1 (PROPOSED): the L1 caps of a live run.
      _ <- Either.cond(
        mode != AdjudicationMode.Live || budget.maxCalls <= LiveMaxCalls,
        (),
        s"$Version: max-calls must be at most $LiveMaxCalls when mode is live (ER-G1, L1 cap)"
      )
      _ <- Either.cond(
        mode != AdjudicationMode.Live || budget.maxConcurrency <= LiveMaxConcurrency,
        (),
        s"$Version: max-concurrency must be at most $LiveMaxConcurrency when mode is live (ER-G1)"
      )
      cache <- absPath(m, "cache-dir")
      prov <- absPath(m, "provenance-dir")
      _ <- Either.cond(
        !overlap(cache, prov),
        (),
        s"$Version: cache-dir and provenance-dir must differ and not be nested (NIT-4)"
      )
    } yield AdjudicationSettings(mode, model, region, pv, budget, cache, prov)

  /** Loads a settings file; an unreadable file is a Left. */
  def load(path: Path): Either[String, AdjudicationSettings] =
    Try(new String(Files.readAllBytes(path), StandardCharsets.UTF_8)).toEither.left
      .map(e => s"$Version: cannot read settings file: ${e.getClass.getSimpleName}")
      .flatMap(parse)

  /** The committed example text (placeholders only). */
  def exampleText: Either[String, String] =
    Option(getClass.getResourceAsStream(ExampleResource)) match {
      case None => Left(s"example resource $ExampleResource not found")
      case Some(in) =>
        try Right(new String(in.readAllBytes(), StandardCharsets.UTF_8))
        finally in.close()
    }
}
