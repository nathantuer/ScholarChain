package scholarchain.er.adjudication

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

import scala.util.Try

import scholarchain.core.model.{MatchCandidate, MatchDecision, MatchOutcome}
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.er.decision.{DecisionContext, ExactDecisions}
import scholarchain.er.decision.ExactDecisions.DecisionSpec
import scholarchain.er.exact.ExactNamespace

/** Versions of the LLM adjudication artefacts (ER.md section 14). */
object AdjudicationVersions {
  val PromptVersion: String = "er-adjudication-prompt-v1"
  val ResponseSchemaVersion: String = "er-adjudication-response-v1"

  /**
   * v2 (G11-2, amended by G11-7): an ACCEPT with a weak-evidence code maps to UNRESOLVED (ER.md
   * section 14.4).
   */
  val MappingVersion: String = "er-adjudication-map-v2"
  val LimitsVersion: String = "er-adjudication-limits-v1"
  val PathRule: String = "path:llm-adjudicated"
}

/**
 * The request and response limits `er-adjudication-limits-v1` (ER.md section 14.2). The version is
 * recorded in every request; changing any value needs a new version.
 */
object AdjudicationLimits {
  val Version: String = AdjudicationVersions.LimitsVersion

  /** Upper bound of one evidence text, in Unicode code points. */
  val MaxTextCodePoints: Int = 500

  /** Upper bound of one evidence list, in entries. */
  val MaxListEntries: Int = 50

  /** Upper bound of a raw model response, in UTF-16 code units. */
  val MaxResponseLength: Int = 16384

  /** Upper bound of model-supplied text echoed in an error message, in code points. */
  val MaxErrorEcho: Int = 200
}

/** The closed vocabularies of `er-adjudication-response-v1` (ER.md section 14.3). */
object AdjudicationVocabulary {
  val Decisions: Vector[String] = Vector("ACCEPT", "REJECT", "ABSTAIN")

  val ReasonCodes: Vector[String] = Vector(
    "NAME_CONSISTENT",
    "NAME_INCONSISTENT",
    "COAUTHORS_SHARED",
    "COAUTHORS_DISJOINT",
    "AFFILIATION_CONSISTENT",
    "AFFILIATION_INCONSISTENT",
    "TITLE_CONSISTENT",
    "TITLE_INCONSISTENT",
    "VENUE_CONSISTENT",
    "VENUE_INCONSISTENT",
    "YEARS_CONSISTENT",
    "YEARS_INCONSISTENT",
    "IDENTIFIER_CONSISTENT",
    "IDENTIFIER_INCONSISTENT",
    "EVIDENCE_TOO_WEAK",
    "EVIDENCE_CONTRADICTORY"
  )

  val ResponseKeys: Vector[String] =
    Vector("candidateIds", "citedFields", "confidence", "decision", "reasonCodes")

  /** Array and number bounds of the response schema (kept equal to the schema resource). */
  val CandidateIdsItems: Int = 2
  val CitedFieldsMinItems: Int = 1
  val ReasonCodesMinItems: Int = 1
  val ConfidenceMinimum: Double = 0.0
  val ConfidenceMaximum: Double = 1.0

  /** Reason codes the mapping itself writes. */
  val LlmAccept: String = "LLM_ACCEPT"
  val LlmReject: String = "LLM_REJECT"
  val LlmAbstain: String = "LLM_ABSTAIN"

  /**
   * G11-2 (human decision, review R-P11-1C MINOR-1): the response codes that state insufficient or
   * contradictory evidence. An ACCEPT that carries any of them is treated as an abstain: it maps to
   * UNRESOLVED with [[LlmAbstain]] and [[LlmWeakAccept]] and creates no edge. Included: every
   * `*_INCONSISTENT` code (the evidence of that field contradicts a match), `EVIDENCE_TOO_WEAK`
   * (insufficient) and `EVIDENCE_CONTRADICTORY` (contradictory). Not included: the `*_CONSISTENT`
   * codes and `COAUTHORS_SHARED`, which support a match, and `COAUTHORS_DISJOINT` (human decision
   * G11-7, amending G11-2: disjoint co-author histories do not by themselves show different people,
   * so the code is neutral, neither supporting nor weak).
   */
  val WeakEvidenceCodes: Vector[String] = Vector(
    "NAME_INCONSISTENT",
    "AFFILIATION_INCONSISTENT",
    "TITLE_INCONSISTENT",
    "VENUE_INCONSISTENT",
    "YEARS_INCONSISTENT",
    "IDENTIFIER_INCONSISTENT",
    "EVIDENCE_TOO_WEAK",
    "EVIDENCE_CONTRADICTORY"
  )

  /** Mapping code of an ACCEPT treated as abstain (G11-2); written after [[LlmAbstain]]. */
  val LlmWeakAccept: String = "LLM_ACCEPT_WEAK_EVIDENCE"

  /**
   * The outcome and the `LLM_*` codes of a validated response decision and its reason codes
   * (`er-adjudication-map-v2`): ACCEPT is ACCEPTED (`LLM_ACCEPT`) unless a code of
   * [[WeakEvidenceCodes]] is present, then UNRESOLVED (`LLM_ABSTAIN`, `LLM_ACCEPT_WEAK_EVIDENCE`);
   * REJECT is REJECTED (`LLM_REJECT`); ABSTAIN is UNRESOLVED (`LLM_ABSTAIN`). None for a decision
   * outside the vocabulary.
   */
  def mapping(decision: String, codes: Vector[String]): Option[(MatchOutcome, Vector[String])] =
    decision match {
      case "ACCEPT" if codes.exists(WeakEvidenceCodes.contains) =>
        Some((MatchOutcome.Unresolved, Vector(LlmAbstain, LlmWeakAccept)))
      case "ACCEPT" => Some((MatchOutcome.Accepted, Vector(LlmAccept)))
      case "REJECT" => Some((MatchOutcome.Rejected, Vector(LlmReject)))
      case "ABSTAIN" => Some((MatchOutcome.Unresolved, Vector(LlmAbstain)))
      case _ => None
    }

  /**
   * Retired codes: never written (H16 Q2). `LLM_O8_REFUSED` marked an UNRESOLVED decision from an
   * ACCEPT on an authoritative-DIFFERENT prior; every answer on such a prior is now a Left.
   */
  val Retired: Set[String] = Set("LLM_O8_REFUSED")

  /** Prefix of the Left for an answer on a prior that must never have been routed to the LLM. */
  val RoutingIntegrityError: String = "LLM_ROUTING_INTEGRITY_ERROR"

  /**
   * Codes of a sendable pair that was not adjudicated (ER.md section 14.6). The pair keeps its
   * prior UNRESOLVED decision (same `md1:`), with one of these codes added by
   * [[Adjudication.keepUnresolved]].
   */
  val LlmCacheMiss: String = "LLM_CACHE_MISS"
  val LlmDisabled: String = "LLM_DISABLED"
  val LlmBudgetExhausted: String = "LLM_BUDGET_EXHAUSTED"
  val LlmInvalidOutput: String = "LLM_INVALID_OUTPUT"
  val FallbackCodes: Vector[String] =
    Vector(LlmCacheMiss, LlmDisabled, LlmBudgetExhausted, LlmInvalidOutput)
}

/**
 * Policy-permitted evidence of one side of a pair, as plain text. Every value is untrusted data.
 * Empty values are omitted from the request.
 */
final case class SideEvidence(
    name: Option[String] = None,
    title: Option[String] = None,
    year: Option[Int] = None,
    venue: Option[String] = None,
    coauthors: Vector[String] = Vector.empty,
    affiliations: Vector[String] = Vector.empty
)

/**
 * One canonical adjudication request (`er-adjudication-prompt-v1`). `fields` maps every field name
 * to its JSON value; `candidateIds` are (sourceId, targetId) of the eligible decision;
 * `truncatedFields` names every field whose text or list was cut under `limitsVersion`.
 */
final case class AdjudicationRequest(
    candidateIds: (String, String),
    candidateKind: String,
    fields: Vector[(String, ujson.Value)],
    truncatedFields: Vector[String],
    policyVersion: String,
    promptVersion: String,
    templateSha256: String,
    responseSchemaVersion: String,
    limitsVersion: String
) {
  def fieldNames: Set[String] = fields.map(_._1).toSet

  private def idsJs = ujson.Arr(candidateIds._1, candidateIds._2)

  /** The JSON object placed inside the delimited data block (sorted keys). */
  def dataJson: ujson.Value = ujson.Obj.from(
    Vector(
      "allowedDecisions" -> ujson.Arr.from(AdjudicationVocabulary.Decisions.map(ujson.Str(_))),
      "candidateIds" -> idsJs,
      "fields" -> ujson.Obj.from(fields),
      "truncatedFields" -> ujson.Arr.from(truncatedFields.sorted.map(ujson.Str(_)))
    )
  )

  /** Canonical request JSON (see [[Adjudication.canonical]]); pure ASCII. */
  def canonicalJson: String = Adjudication.canonical(
    ujson.Obj.from(
      Vector(
        "candidateIds" -> idsJs,
        "candidateKind" -> ujson.Str(candidateKind),
        "data" -> dataJson,
        "limitsVersion" -> ujson.Str(limitsVersion),
        "policyVersion" -> ujson.Str(policyVersion),
        "promptVersion" -> ujson.Str(promptVersion),
        "responseSchemaVersion" -> ujson.Str(responseSchemaVersion),
        "templateSha256" -> ujson.Str(templateSha256)
      )
    )
  )

  /** SHA-256 of the UTF-8 bytes of [[canonicalJson]] (which is ASCII). */
  def sha256: String = Adjudication.sha256Hex(canonicalJson)
}

/**
 * A response that passed [[AdjudicationResponse.validate]]. Not a case class: only the validator
 * constructs one (no public constructor, `apply`, `copy` or `fromProduct`). `rawSha256` is the
 * SHA-256 of the raw answer's UTF-8 bytes; `requestSha256` names the request it was validated
 * against.
 */
final class AdjudicationResponse private (
    val decision: String,
    val candidateIds: Vector[String],
    val citedFields: Vector[String],
    val confidence: Double,
    val reasonCodes: Vector[String],
    val rawSha256: String,
    val requestSha256: String
) {
  override def toString: String =
    s"AdjudicationResponse($decision,$candidateIds,$citedFields,$confidence,$reasonCodes)"
}

object AdjudicationResponse {

  /** Upper bound of a raw response, in characters. */
  val MaxLength: Int = AdjudicationLimits.MaxResponseLength

  private def isJsonWs(c: Char): Boolean = c == ' ' || c == '\t' || c == '\n' || c == '\r'

  /** Strips JSON whitespace only (space, tab, LF, CR); a BOM or other Unicode space stays. */
  private def jsonTrim(s: String): String = {
    var a = 0
    var b = s.length
    while (a < b && isJsonWs(s.charAt(a))) a += 1
    while (b > a && isJsonWs(s.charAt(b - 1))) b -= 1
    s.substring(a, b)
  }

  /**
   * The first duplicate object key at any depth, compared after decoding every JSON escape, or
   * None. Runs only on text that `ujson` already parsed, so the syntax is valid. ujson keeps the
   * last of two equal keys, so this check is what makes duplicates an error (ER.md section 14.3). A
   * scan failure is reported as a duplicate (fail closed).
   */
  def duplicateKey(json: String): Option[String] =
    Try {
      final class Frame(val obj: Boolean) {
        var expectKey: Boolean = obj
        val keys: scala.collection.mutable.HashSet[String] = scala.collection.mutable.HashSet.empty
      }
      var stack = List.empty[Frame]
      var dup = Option.empty[String]
      var i = 0
      while (i < json.length && dup.isEmpty) {
        json.charAt(i) match {
          case '{' => stack = Frame(true) :: stack; i += 1
          case '[' => stack = Frame(false) :: stack; i += 1
          case '}' | ']' => stack = stack.drop(1); i += 1
          case ',' => stack.headOption.foreach(f => if (f.obj) f.expectKey = true); i += 1
          case '"' =>
            val sb = new StringBuilder
            i += 1
            while (json.charAt(i) != '"') {
              val c = json.charAt(i)
              if (c == '\\') {
                json.charAt(i + 1) match {
                  case 'u' =>
                    sb.append(Integer.parseInt(json.substring(i + 2, i + 6), 16).toChar); i += 6
                  case 'b' => sb.append('\b'); i += 2
                  case 'f' => sb.append('\f'); i += 2
                  case 'n' => sb.append('\n'); i += 2
                  case 'r' => sb.append('\r'); i += 2
                  case 't' => sb.append('\t'); i += 2
                  case other => sb.append(other); i += 2
                }
              } else { sb.append(c); i += 1 }
            }
            i += 1
            stack.headOption.foreach { f =>
              if (f.obj && f.expectKey) {
                if (!f.keys.add(sb.toString)) dup = Some(sb.toString)
                f.expectKey = false
              }
            }
          case _ => i += 1
        }
      }
      dup
    }.getOrElse(Some("<unscannable>"))

  private def strings(v: ujson.Value): Option[Vector[String]] = v match {
    case ujson.Arr(xs) =>
      val ss = xs.toVector.collect { case ujson.Str(s) => s }
      Option.when(ss.size == xs.size)(ss)
    case _ => None
  }

  /**
   * Validates a raw model answer against `er-adjudication-response-v1` and the request. JSON only
   * (surrounding JSON whitespace allowed); exactly the five keys, no duplicate key at any depth;
   * every error is listed, and model text echoed in an error is clipped.
   */
  def validate(
      raw: String,
      request: AdjudicationRequest
  ): Either[Vector[String], AdjudicationResponse] = {
    // NIT-D: the length check runs before any other work on the raw text, including jsonTrim.
    if (raw.length > MaxLength) Left(Vector(s"response longer than $MaxLength characters"))
    else
      unfence(jsonTrim(raw)) match {
        case Left(e) => Left(Vector(e))
        case Right(json) => validateBounded(raw, json, request)
      }
  }

  private val FenceOpen = "```json"
  private val FenceClose = "```"

  /**
   * H28 (ER.md section 14.3): one optional fence around the answer. When the trimmed text is
   * exactly "```json" + (LF or CRLF) + body + (LF or CRLF) + "```", the result is jsonTrim(body); a
   * body that itself contains "```" is an error. Any other text is returned unchanged, so every
   * other fence form (bare, other info string, no newline, unclosed, prose around it, tildes) fails
   * the single-object check that follows. The raw text is never altered.
   */
  private def unfence(trimmed: String): Either[String, String] = {
    val openLen =
      if (trimmed.startsWith(FenceOpen + "\r\n")) FenceOpen.length + 2
      else if (trimmed.startsWith(FenceOpen + "\n")) FenceOpen.length + 1
      else -1
    val closeLen =
      if (trimmed.endsWith("\r\n" + FenceClose)) FenceClose.length + 2
      else if (trimmed.endsWith("\n" + FenceClose)) FenceClose.length + 1
      else -1
    if (openLen < 0 || closeLen < 0 || trimmed.length < openLen + closeLen) Right(trimmed)
    else {
      val body = trimmed.substring(openLen, trimmed.length - closeLen)
      if (body.contains(FenceClose)) Left("response has more than one Markdown fence")
      else Right(jsonTrim(body))
    }
  }

  private def validateBounded(
      raw: String,
      trimmed: String,
      request: AdjudicationRequest
  ): Either[Vector[String], AdjudicationResponse] = {
    import AdjudicationVocabulary.*
    if (!Adjudication.isWellFormedUtf16(raw))
      Left(Vector("response contains an unpaired surrogate"))
    else if (!trimmed.startsWith("{") || !trimmed.endsWith("}"))
      Left(
        Vector("response is not a single JSON object (no prose; only one exact ```json fence)")
      )
    else
      Try(ujson.read(trimmed)).toOption match {
        case Some(obj: ujson.Obj) =>
          val errs = Vector.newBuilder[String]
          duplicateKey(trimmed).foreach(k => errs += s"duplicate key: ${Adjudication.clip(k)}")
          val extra = obj.value.keySet.toSet -- ResponseKeys
          val missing = ResponseKeys.toSet -- obj.value.keySet
          if (extra.nonEmpty)
            errs += s"additional properties: ${Adjudication.clip(extra.toVector.sorted.mkString(","))}"
          if (missing.nonEmpty)
            errs += s"missing properties: ${missing.toVector.sorted.mkString(",")}"
          val decision = obj.value.get("decision").collect {
            case ujson.Str(s) if Decisions.contains(s) => s
          }
          if (decision.isEmpty) errs += "decision must be one of ACCEPT, REJECT, ABSTAIN"
          val pair = Set(request.candidateIds._1, request.candidateIds._2)
          val ids = obj.value.get("candidateIds").flatMap(strings)
          if (!ids.exists(v => v.size == CandidateIdsItems && v.toSet == pair))
            errs += "candidateIds must be exactly the two request IDs"
          val cited = obj.value.get("citedFields").flatMap(strings)
          if (!cited.exists(v => v.size >= CitedFieldsMinItems && v.distinct.size == v.size))
            errs += "citedFields must be a non-empty array of distinct strings"
          cited.foreach { v =>
            val unknown = v.filterNot(request.fieldNames.contains)
            if (unknown.nonEmpty)
              errs += s"unknown citedFields: ${Adjudication.clip(unknown.mkString(","))}"
          }
          val conf = obj.value.get("confidence").collect {
            case ujson.Num(d)
                if !d.isNaN && !d.isInfinite && d >= ConfidenceMinimum && d <= ConfidenceMaximum =>
              Adjudication.noNegativeZero(d)
          }
          if (conf.isEmpty) errs += "confidence must be a number in [0, 1]"
          val codes = obj.value.get("reasonCodes").flatMap(strings)
          if (!codes.exists(v => v.size >= ReasonCodesMinItems && v.distinct.size == v.size))
            errs += "reasonCodes must be a non-empty array of distinct strings"
          codes.foreach { v =>
            val unknown = v.filterNot(ReasonCodes.contains)
            if (unknown.nonEmpty)
              errs += s"unknown reasonCodes: ${Adjudication.clip(unknown.mkString(","))}"
          }
          val es = errs.result()
          if (es.nonEmpty) Left(es)
          else
            Right(
              new AdjudicationResponse(
                decision.get,
                ids.get,
                cited.get,
                conf.get,
                codes.get,
                Adjudication.sha256Hex(raw),
                request.sha256
              )
            )
        case Some(_) => Left(Vector("response is not a JSON object"))
        case None => Left(Vector("response is not valid JSON"))
      }
  }
}

/** The versioned prompt template; only [[PromptTemplate.fromText]] constructs one. */
final class PromptTemplate private (val version: String, val text: String) {
  val sha256: String = Adjudication.sha256Hex(text)
  def render(request: AdjudicationRequest): String =
    text.replace(PromptTemplate.Placeholder, Adjudication.canonical(request.dataJson))
}

object PromptTemplate {
  val Placeholder: String = "{{DATA_BLOCK}}"
  val BeginDelimiter: String = "<<<SCHOLARCHAIN_UNTRUSTED_DATA_BEGIN>>>"
  val EndDelimiter: String = "<<<SCHOLARCHAIN_UNTRUSTED_DATA_END>>>"

  private def occurrences(text: String, s: String): Int =
    text.split(java.util.regex.Pattern.quote(s), -1).length - 1

  /**
   * Checks a template: the placeholder and each delimiter occur exactly once, in the order begin
   * delimiter, placeholder, end delimiter (NIT-4).
   */
  def fromText(version: String, text: String): Either[String, PromptTemplate] =
    if (occurrences(text, Placeholder) != 1)
      Left(s"$version must contain the placeholder exactly once")
    else if (occurrences(text, BeginDelimiter) != 1)
      Left(s"$version must contain the begin delimiter exactly once")
    else if (occurrences(text, EndDelimiter) != 1)
      Left(s"$version must contain the end delimiter exactly once")
    else if (
      !(text.indexOf(BeginDelimiter) < text.indexOf(Placeholder) &&
        text.indexOf(Placeholder) < text.indexOf(EndDelimiter))
    ) Left(s"$version must place the placeholder between the begin and end delimiters")
    else Right(new PromptTemplate(version, text))

  /**
   * The shape a prompt version must have before it is used in a resource path (R-ER-D2b-2 NIT-F):
   * `er-adjudication-prompt-v<digits>`, so no separator, dot or other text reaches the lookup.
   */
  val VersionPattern: scala.util.matching.Regex = "er-adjudication-prompt-v[0-9]{1,6}".r

  def load(version: String = AdjudicationVersions.PromptVersion): Either[String, PromptTemplate] =
    if (!VersionPattern.matches(version))
      Left("prompt version does not match er-adjudication-prompt-v<digits> (NIT-F; not shown)")
    else {
      val path = s"/scholarchain/er/adjudication/$version.txt"
      Option(getClass.getResourceAsStream(path)) match {
        case None => Left(s"prompt template resource $path not found")
        case Some(in) =>
          try fromText(version, new String(in.readAllBytes(), StandardCharsets.UTF_8))
          finally in.close()
      }
    }
}

/**
 * Provenance of one LLM decision (MINOR-5, O15). The core `MatchDecision` contract has no field for
 * these values, so they are returned beside the decision for the ER-D2 sidecar (ER.md section
 * 14.5).
 */
final case class AdjudicationProvenance(
    promptVersion: String,
    templateSha256: String,
    responseSchemaVersion: String,
    limitsVersion: String,
    mappingVersion: String,
    requestSha256: String,
    responseSha256: String,
    modelVersion: String,
    priorDecisionId: String,
    priorDecision: MatchOutcome,
    priorConfidence: Double,
    priorRulesFired: Vector[String],
    priorReasonCodes: Vector[String],
    priorPolicyVersion: String,
    // O18 P3: the validated response's decision and reason codes, so `verify` can check the
    // decision's codes against them.
    responseDecision: String,
    responseReasonCodes: Vector[String],
    // R-ER-D2b MINOR-3, O19 Q3: the ER run that produced the decision (the prior's and the
    // decision's `runId`), so leftover entries of a failed run can be identified (ER.md 14.7).
    runId: String,
    // O18 P1: what produced the response. `adjudicate` cannot know it and writes `unset`; the
    // runner sets the adjudicator's kind. `persistThenVerify` refuses every kind except `live` and
    // `replay` (a Replay adjudicator serves only VALID live cache entries).
    adjudicatorKind: String = AdjudicationProvenance.UnsetKind
)

object AdjudicationProvenance {
  val UnsetKind: String = "unset"
}

/** An LLM decision and its provenance. */
final case class AdjudicatedDecision(decision: MatchDecision, provenance: AdjudicationProvenance)

/** Request builder, O8 eligibility predicate and outcome mapping (ER.md section 14). */
object Adjudication {

  val MaxTextLength: Int = AdjudicationLimits.MaxTextCodePoints
  val MaxListEntries: Int = AdjudicationLimits.MaxListEntries

  /** Codes that make a decision never sendable (O8, O9 Q8; ER.md section 10.5). */
  val NeverSendable: Set[String] = Set("SCORE_LLM_BAND_CAPPED", "SCORE_ACCEPT_CAPPED")

  def sha256Hex(s: String): String =
    MessageDigest
      .getInstance("SHA-256")
      .digest(s.getBytes(StandardCharsets.UTF_8))
      .map(b => f"${b & 0xff}%02x")
      .mkString

  /** True when every surrogate in `s` is part of a pair (so UTF-8 encoding is lossless). */
  def isWellFormedUtf16(s: String): Boolean = {
    var i = 0
    var ok = true
    while (ok && i < s.length) {
      val c = s.charAt(i)
      if (Character.isHighSurrogate(c)) {
        ok = i + 1 < s.length && Character.isLowSurrogate(s.charAt(i + 1)); i += 2
      } else { ok = !Character.isLowSurrogate(c); i += 1 }
    }
    ok
  }

  /** `-0.0` becomes `0.0` (NIT-2); other values are unchanged. */
  def noNegativeZero(d: Double): Double = if (d == 0.0) 0.0 else d

  /** Model text echoed in an error, cut to `MaxErrorEcho` code points (NIT-3). */
  def clip(s: String): String = {
    val n = s.codePointCount(0, s.length)
    if (n <= AdjudicationLimits.MaxErrorEcho) s
    else s.substring(0, s.offsetByCodePoints(0, AdjudicationLimits.MaxErrorEcho)) + "...(clipped)"
  }

  private def hex4(c: Char): String = {
    val h = Integer.toHexString(c.toInt)
    "\\u" + ("0" * (4 - h.length)) + h
  }

  /**
   * Compact JSON with sorted keys and pure ASCII output: `<`, `>`, `&` and every character above
   * U+007E (including surrogates, one escape per UTF-16 unit) are written as lowercase `\u`
   * escapes. Outside strings the compact output is ASCII, so only string content is escaped.
   */
  def canonical(v: ujson.Value): String = {
    def sortKeys(x: ujson.Value): ujson.Value = x match {
      case ujson.Obj(fs) => ujson.Obj.from(fs.toVector.sortBy(_._1).map((k, y) => k -> sortKeys(y)))
      case ujson.Arr(xs) => ujson.Arr.from(xs.map(sortKeys))
      case other => other
    }
    val s = ujson.write(sortKeys(v), indent = -1)
    val sb = new StringBuilder(s.length)
    s.foreach { c =>
      if (c == '<' || c == '>' || c == '&' || c > '~') sb.append(hex4(c)) else sb.append(c)
    }
    sb.toString
  }

  def isAuthoritativeDifferent(code: String): Boolean = code.startsWith("AUTHORITATIVE_DIFFERENT")

  /**
   * Every ineligibility reason except the `AUTHORITATIVE_DIFFERENT*` codes: final outcome, not on
   * the probabilistic path, already adjudicated, not `LLM_ELIGIBLE`, a never-sendable code, or any
   * fallback code (R-ER-D2a MINOR-3, O17 Q2: a decision kept by [[keepUnresolved]] is not sendable
   * again within the run).
   */
  def baseIneligibility(d: MatchDecision): Option[String] =
    if (d.decision != MatchOutcome.Unresolved) Some(s"outcome ${d.decision} is final")
    else if (!d.rulesFired.contains("path:probabilistic")) Some("not on the probabilistic path")
    else if (d.modelVersion.nonEmpty) Some("already adjudicated")
    else if (!d.reasonCodes.contains("LLM_ELIGIBLE")) Some("not LLM_ELIGIBLE")
    else
      d.reasonCodes
        .find(c => NeverSendable.contains(c) || AdjudicationVocabulary.FallbackCodes.contains(c))
        .map(c => s"carries $c")

  /**
   * Why a decision may not be sent, or None when it is sendable. Only an UNRESOLVED probabilistic
   * decision carrying `LLM_ELIGIBLE`, no never-sendable code and no `AUTHORITATIVE_DIFFERENT*` code
   * is sendable.
   */
  def ineligibility(d: MatchDecision): Option[String] =
    baseIneligibility(d).orElse(authoritativeViolation(d))

  def isSendable(d: MatchDecision): Boolean = ineligibility(d).isEmpty

  /** Cuts a text at a code-point boundary; true when it was cut. */
  private[adjudication] def cut(s: String): (String, Boolean) =
    if (s.codePointCount(0, s.length) <= AdjudicationLimits.MaxTextCodePoints) (s, false)
    else (s.substring(0, s.offsetByCodePoints(0, AdjudicationLimits.MaxTextCodePoints)), true)

  private def sideFields(side: String, e: SideEvidence): Vector[(String, ujson.Value, Boolean)] = {
    def text(name: String, s: String) = {
      val (v, c) = cut(s)
      (s"$side.$name", ujson.Str(v): ujson.Value, c)
    }
    def list(name: String, xs: Vector[String]) = {
      val kept = xs.filter(_.strip().nonEmpty)
      val cs = kept.take(AdjudicationLimits.MaxListEntries).map(cut)
      val cutAny = kept.size > AdjudicationLimits.MaxListEntries || cs.exists(_._2)
      (s"$side.$name", ujson.Arr.from(cs.map(c => ujson.Str(c._1))): ujson.Value, cutAny)
    }
    Vector(
      e.name.filter(_.strip().nonEmpty).map(text("name", _)),
      e.title.filter(_.strip().nonEmpty).map(text("title", _)),
      e.year.map(y => (s"$side.year", ujson.Num(y.toDouble): ujson.Value, false)),
      e.venue.filter(_.strip().nonEmpty).map(text("venue", _)),
      Option.when(e.coauthors.exists(_.strip().nonEmpty))(list("coauthors", e.coauthors)),
      Option.when(e.affiliations.exists(_.strip().nonEmpty))(list("affiliations", e.affiliations))
    ).flatten
  }

  private def identifierState(v: Double): String =
    if (v == 1.0) "SAME" else if (v == -1.0) "DIFFERENT" else "MISSING"

  /**
   * Builds the canonical request of one sendable decision: the two IDs, the policy-permitted
   * evidence of both sides, the identifier states (`identifier.<ns>`) and every other feature value
   * (`feature.<name>`). A non-sendable decision, or a candidate that does not match it, is a Left.
   */
  def buildRequest(
      candidate: MatchCandidate,
      decision: MatchDecision,
      left: SideEvidence,
      right: SideEvidence,
      template: PromptTemplate
  ): Either[String, AdjudicationRequest] =
    ineligibility(decision) match {
      case Some(why) => Left(s"decision ${decision.decisionId} is not sendable: $why")
      case None
          if candidate.leftId != decision.sourceId || candidate.rightId != decision.targetId =>
        Left("candidate does not match the decision")
      case None if !decision.provenance.sourceRecordIds.contains(candidate.candidateId) =>
        Left("candidate ID is not in the decision's provenance sourceRecordIds")
      case None if templateError(template).nonEmpty => Left(templateError(template).get)
      case None =>
        val feats = decision.features.toVector.map { (k, v) =>
          if (k.startsWith("exactId."))
            (s"identifier.${k.stripPrefix("exactId.")}", ujson.Str(identifierState(v)), false)
          else (s"feature.$k", ujson.Num(noNegativeZero(v)), false)
        }
        val all = (sideFields("left", left) ++ sideFields("right", right) ++ feats).sortBy(_._1)
        Right(
          AdjudicationRequest(
            candidateIds = (decision.sourceId, decision.targetId),
            candidateKind = candidate.candidateKind.toString,
            fields = all.map(f => f._1 -> f._2),
            truncatedFields = all.collect { case (n, _, true) => n },
            policyVersion = decision.policyVersion,
            promptVersion = template.version,
            templateSha256 = template.sha256,
            responseSchemaVersion = AdjudicationVersions.ResponseSchemaVersion,
            limitsVersion = AdjudicationLimits.Version
          )
        )
    }

  private val ModelIdPattern = "[A-Za-z0-9][A-Za-z0-9._:/-]*".r

  /**
   * Keeps a sendable prior that was not adjudicated as UNRESOLVED and adds one fallback code
   * (`AdjudicationVocabulary.FallbackCodes`, ER.md section 14.6). Pure. Everything else is the
   * prior's, so the `md1:` ID is the prior's (O15 P1) and `LLM_ELIGIBLE` stays, so a later run,
   * which derives a fresh prior, may still adjudicate the pair (O17 Q2). The result carries a
   * fallback code, so it is not sendable within the run (MINOR-3). The record must pass the core
   * validator. A non-sendable prior (including one that already carries a fallback code) or an
   * unknown code is a Left.
   */
  def keepUnresolved(prior: MatchDecision, code: String): Either[String, MatchDecision] =
    if (!AdjudicationVocabulary.FallbackCodes.contains(code)) Left(s"unknown fallback code $code")
    else
      ineligibility(prior) match {
        case Some(why) => Left(s"prior not sendable: $why")
        case None =>
          val d = prior.copy(reasonCodes = (prior.reasonCodes :+ code).distinct)
          Validation
            .validate(d)
            .left
            .map(es => es.map(e => s"${e.path}: ${e.message}").mkString("; "))
            .filterOrElse(_.decisionId == prior.decisionId, "decision ID changed")
      }

  /** [[adjudicate]] without the provenance. */
  def toDecision(
      candidate: MatchCandidate,
      prior: MatchDecision,
      request: AdjudicationRequest,
      response: AdjudicationResponse,
      modelId: String,
      ctx: DecisionContext
  ): Either[String, MatchDecision] =
    adjudicate(candidate, prior, request, response, modelId, ctx).map(_.decision)

  /**
   * True when a namespace key names an authoritative namespace, or names no known namespace (O16:
   * an unknown namespace fails closed). A supporting namespace (`repo-url`) is false.
   */
  def authoritativeOrUnknownKey(nsKey: String): Boolean = {
    // NIT-L: every namespace with this key counts, not only the first; any authoritative match is
    // a violation, so the result does not depend on key uniqueness.
    val ms = ExactNamespace.values.toVector.filter(_.key == nsKey)
    ms.isEmpty || ms.exists(_.isAuthoritative)
  }

  /**
   * True when a reason-code label (`EXACT_DIFFERENT_<label>`) names an authoritative namespace, or
   * names no known namespace (fail closed, O16). Any authoritative match counts (NIT-L).
   */
  def authoritativeOrUnknownLabel(label: String): Boolean = {
    val ms = ExactNamespace.values.toVector.filter(_.reasonLabel == label)
    ms.isEmpty || ms.exists(_.isAuthoritative)
  }

  private val ExactDifferentPrefix: String = "EXACT_DIFFERENT_"

  /**
   * True for an `EXACT_DIFFERENT_<label>` code (an optional `:value` suffix is ignored) whose label
   * is authoritative or unknown (NIT-E, O16).
   */
  def isAuthoritativeExactDifferent(code: String): Boolean =
    code.startsWith(ExactDifferentPrefix) &&
      authoritativeOrUnknownLabel(code.stripPrefix(ExactDifferentPrefix).takeWhile(_ != ':'))

  /**
   * Why a prior violates an authoritative-ID restriction (O8, ER.md section 10.5; O16), or None: it
   * carries an `AUTHORITATIVE_DIFFERENT*` code, or an `EXACT_DIFFERENT_<NS>` code of an
   * authoritative namespace, or an `exactId.<ns>` feature of an authoritative namespace is
   * DIFFERENT (-1). Only authoritative namespaces count; a supporting namespace (`repo-url`) does
   * not; an unknown namespace key or label fails closed and counts.
   */
  def authoritativeViolation(prior: MatchDecision): Option[String] =
    prior.reasonCodes
      .find(c => isAuthoritativeDifferent(c) || isAuthoritativeExactDifferent(c))
      .map(c => s"carries $c")
      .orElse(
        prior.features.toVector.sortBy(_._1).collectFirst {
          case (k, v)
              if k.startsWith("exactId.") && v == -1.0 &&
                authoritativeOrUnknownKey(k.stripPrefix("exactId.")) =>
            s"feature $k is DIFFERENT"
        }
      )

  /** The template every request must have been built from (NIT-B). */
  private lazy val CurrentTemplate: Either[String, PromptTemplate] = PromptTemplate.load()

  /**
   * Why a template is not the loaded `PromptTemplate.load()` template (version, text and sha256),
   * or None (NIT-G). `buildRequest` accepts only the template `adjudicate` accepts.
   */
  private def templateError(t: PromptTemplate): Option[String] =
    CurrentTemplate match {
      case Left(e) => Some(s"prompt template not loadable: $e")
      case Right(cur) =>
        if (t.version != cur.version) Some("prompt version does not match the loaded template")
        else if (t.sha256 != cur.sha256 || t.text != cur.text)
          Some("template sha256 does not match the loaded template")
        else None
    }

  /** Request fields that must equal the loaded template, the candidate and the versions (NIT-B). */
  private def requestBindingError(
      candidate: MatchCandidate,
      request: AdjudicationRequest
  ): Option[String] =
    CurrentTemplate match {
      case Left(e) => Some(s"prompt template not loadable: $e")
      case Right(t) =>
        if (request.promptVersion != t.version) Some("prompt version does not match the template")
        else if (request.templateSha256 != t.sha256)
          Some("template sha256 does not match the loaded template")
        else if (request.candidateKind != candidate.candidateKind.toString)
          Some("candidate kind does not match the candidate")
        else if (request.responseSchemaVersion != AdjudicationVersions.ResponseSchemaVersion)
          Some("response schema version mismatch")
        else if (request.limitsVersion != AdjudicationLimits.Version)
          Some("limits version mismatch")
        else None
    }

  /**
   * Maps a validated response to a v1 `MatchDecision` on `path:llm-adjudicated` (O1, ER.md section
   * 14.4) and its provenance (section 14.5). Checked in this order, each failure a Left: the model
   * ID; an authoritative-ID violation of the prior (H16 Q2: every answer, ACCEPT, REJECT or
   * ABSTAIN, is a Left prefixed `LLM_ROUTING_INTEGRITY_ERROR`); every other ineligibility of the
   * prior; the run ID and the candidate pair against the prior (MINOR-A); the candidate's ID among
   * the prior's `provenance.sourceRecordIds` (NIT-F); the request against the template, candidate
   * kind and versions (NIT-B) and against the prior; the response against the request (request
   * hash, pair, cited field names). The record is checked by the core validator, and its
   * `decisionId` must equal the prior's (O15 P1).
   */
  def adjudicate(
      candidate: MatchCandidate,
      prior: MatchDecision,
      request: AdjudicationRequest,
      response: AdjudicationResponse,
      modelId: String,
      ctx: DecisionContext
  ): Either[String, AdjudicatedDecision] = {
    import AdjudicationVocabulary.*
    val pair = Set(prior.sourceId, prior.targetId)
    val auth = authoritativeViolation(prior)
    val base = baseIneligibility(prior)
    val binding = requestBindingError(candidate, request)
    if (!ModelIdPattern.matches(modelId)) Left(s"invalid model ID '${clip(modelId)}'")
    else if (auth.nonEmpty)
      Left(
        s"$RoutingIntegrityError: prior ${prior.decisionId} ${auth.get}; an authoritative-DIFFERENT" +
          s" pair must never reach the LLM, so the ${response.decision} answer is refused"
      )
    else if (base.nonEmpty) Left(s"prior not sendable: ${base.get}")
    else if (ctx.runId != prior.runId) Left("run ID does not match the prior decision")
    else if (candidate.leftId != prior.sourceId || candidate.rightId != prior.targetId)
      Left("candidate does not match the prior decision")
    else if (!prior.provenance.sourceRecordIds.contains(candidate.candidateId))
      Left("candidate ID is not in the prior's provenance sourceRecordIds")
    else if (binding.nonEmpty) Left(binding.get)
    else if (request.candidateIds != (prior.sourceId, prior.targetId))
      Left("request does not match the prior decision")
    else if (request.policyVersion != prior.policyVersion) Left("policy version mismatch")
    else if (response.requestSha256 != request.sha256)
      Left("response was validated against a different request")
    else if (response.candidateIds.toSet != pair) Left("response does not match the pair")
    else if (!response.citedFields.forall(request.fieldNames.contains))
      Left("response cites a field that is not in the request")
    else {
      // G11-2: an ACCEPT with a weak-evidence code is an abstain (UNRESOLVED, no edge).
      val (outcome, llmCodes) =
        AdjudicationVocabulary
          .mapping(response.decision, response.reasonCodes)
          .getOrElse((MatchOutcome.Unresolved, Vector(LlmAbstain)))
      val rules = Vector(AdjudicationVersions.PathRule, AdjudicationVersions.MappingVersion)
      val spec = DecisionSpec(
        decision = outcome,
        features = prior.features,
        rulesFired = rules,
        reasonCodes = (llmCodes ++ response.reasonCodes ++
          prior.reasonCodes.filterNot(_ == "LLM_ELIGIBLE")).distinct,
        confidence = response.confidence,
        policyVersion = prior.policyVersion,
        evidence = prior.provenance.sourceRecordIds
      )
      val modelVersion = s"$modelId@${request.promptVersion}"
      for {
        built <- ExactDecisions.buildRecord(candidate, spec, ctx)
        withModel = built.copy(modelVersion = Some(modelVersion))
        valid <- Validation
          .validate(withModel)
          .left
          .map(es => es.map(e => s"${e.path}: ${e.message}").mkString("; "))
        _ <- Either.cond(
          valid.decisionId == prior.decisionId,
          (),
          s"decision ID ${valid.decisionId} does not equal the prior's ${prior.decisionId}"
        )
      } yield AdjudicatedDecision(
        valid,
        AdjudicationProvenance(
          promptVersion = request.promptVersion,
          templateSha256 = request.templateSha256,
          responseSchemaVersion = request.responseSchemaVersion,
          limitsVersion = request.limitsVersion,
          mappingVersion = AdjudicationVersions.MappingVersion,
          requestSha256 = request.sha256,
          responseSha256 = response.rawSha256,
          modelVersion = modelVersion,
          priorDecisionId = prior.decisionId,
          priorDecision = prior.decision,
          priorConfidence = prior.confidence,
          priorRulesFired = prior.rulesFired,
          priorReasonCodes = prior.reasonCodes,
          priorPolicyVersion = prior.policyVersion,
          responseDecision = response.decision,
          responseReasonCodes = response.reasonCodes,
          runId = ctx.runId
        )
      )
    }
  }
}
