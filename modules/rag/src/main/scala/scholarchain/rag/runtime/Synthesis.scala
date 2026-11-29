package scholarchain.rag.runtime

import java.time.Duration

import scala.util.control.NonFatal

import scholarchain.core.json.RankingEvidence
import scholarchain.core.model.*
import scholarchain.rag.context.SemanticContextItem
import software.amazon.awssdk.auth.credentials.{AwsCredentialsProvider, ProfileCredentialsProvider}
import software.amazon.awssdk.http.apache.ApacheHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient
import software.amazon.awssdk.services.bedrockruntime.model.{
  ContentBlock,
  ConversationRole,
  ConverseRequest,
  InferenceConfiguration,
  Message
}
import scholarchain.storage.aws.AwsClients

// -------------------------------------------------------------------------------------------------
// Provider boundary (RAG.md section 13.7).
// -------------------------------------------------------------------------------------------------

/** One model call: the rendered prompt, the output-token bound and the temperature. */
final case class ModelRequest(prompt: String, maxTokens: Int, temperature: Double)

/** A model reply: its text and token counts when the provider reports them. */
final case class ModelReply(text: String, inputTokens: Option[Long], outputTokens: Option[Long])

/** A provider failure (no reply), with a safe code; never a secret or a raw exception message. */
final case class ModelFailure(code: String, message: String)

/** The provider boundary: every model call of the runtime goes through one of these. */
trait ModelTransport {
  def modelId: String
  def complete(r: ModelRequest): Either[ModelFailure, ModelReply]
}

/** Why a structured-output attempt failed. */
enum StructuredFailure(val detail: String) {

  /** The reply was not valid JSON of the schema (retried within the policy). */
  case Invalid(d: String) extends StructuredFailure(d)

  /** The provider gave no reply (never retried by the policy). */
  case Unavailable(code: String) extends StructuredFailure(code)
}

/**
 * `StructuredOutputPolicy` (RAG.md section 13.7): one attempt plus at most [[MaxRetries]] retries
 * of output that fails validation; a provider failure stops at once. Returns the value and the
 * number of attempts made.
 */
object StructuredOutputPolicy {
  val MaxRetries: Int = 2

  def run[A](
      retries: Int
  )(attempt: () => Either[StructuredFailure, A]): Either[StructuredFailure, (A, Int)] = {
    val bound = math.max(0, math.min(retries, MaxRetries))
    @annotation.tailrec
    def go(n: Int): Either[StructuredFailure, (A, Int)] =
      attempt() match {
        case Right(a) => Right((a, n))
        case Left(u: StructuredFailure.Unavailable) => Left(u)
        case Left(i) => if (n > bound) Left(i) else go(n + 1)
      }
    go(1)
  }
}

/**
 * Bedrock Converse transport for the configured Claude Haiku 4.5 model (human decision H9-1). Model
 * ID, Region and timeout come only from configuration (and the narrow environment override of
 * `RuntimeSettings`, R13-1); the credentials provider is given by the wiring (H13-13: the ECS task
 * role's container provider in the services, `LiveRuntimeFactory.aws`; a named profile for the
 * CLIs, the auxiliary constructor), never the SDK default chain. It is built only by the live
 * composition (`mode = live`); tests never invoke it. The client is built lazily on first use with
 * SDK retries off (the structured-output policy is the only retry loop), so constructing the
 * transport sends nothing and builds no client. Extended thinking is not enabled; no reasoning
 * content is read.
 */
final class BedrockConverseTransport(settings: BedrockSettings, credentials: AwsCredentialsProvider)
    extends ModelTransport {

  /** The CLIs' form: the named profile's credentials provider (H13-13). */
  def this(settings: BedrockSettings, profile: String) =
    this(settings, ProfileCredentialsProvider.create(profile))

  def modelId: String = settings.modelId

  private lazy val client = BedrockRuntimeClient
    .builder()
    .region(Region.of(settings.region))
    .credentialsProvider(credentials)
    .httpClientBuilder(ApacheHttpClient.builder())
    .overrideConfiguration(
      AwsClients.overrideConfiguration(Duration.ofSeconds(settings.apiCallTimeoutSeconds.toLong))
    )
    .build()

  def complete(r: ModelRequest): Either[ModelFailure, ModelReply] =
    try {
      val resp = client.converse(BedrockConverseTransport.request(settings.modelId, r))
      val text = Option(resp.output())
        .flatMap(o => Option(o.message()))
        .map(
          _.content().toArray.toVector
            .collect {
              case b: ContentBlock if b.text() != null => b.text()
            }
            .mkString
        )
        .getOrElse("")
      val usage = Option(resp.usage())
      Right(
        ModelReply(
          text,
          usage.flatMap(u => Option(u.inputTokens())).map(_.longValue),
          usage.flatMap(u => Option(u.outputTokens())).map(_.longValue)
        )
      )
    } catch {
      case NonFatal(e) => Left(ModelFailure("MODEL_CALL_FAILED", e.getClass.getSimpleName))
    }
}

object BedrockConverseTransport {

  /** The Converse request: one user message, the token bound and the temperature. */
  def request(modelId: String, r: ModelRequest): ConverseRequest =
    ConverseRequest
      .builder()
      .modelId(modelId)
      .messages(
        Message
          .builder()
          .role(ConversationRole.USER)
          .content(ContentBlock.fromText(r.prompt))
          .build()
      )
      .inferenceConfig(
        InferenceConfiguration
          .builder()
          .maxTokens(Integer.valueOf(r.maxTokens))
          .temperature(java.lang.Float.valueOf(r.temperature.toFloat))
          .build()
      )
      .build()
}

// -------------------------------------------------------------------------------------------------
// Synthesis (README Phase 9 stage 8).
// -------------------------------------------------------------------------------------------------

/** One drafted claim: text, cited evidence IDs and typed assertions (`answer-draft-v1`). */
final case class DraftClaim(
    text: String,
    evidenceIds: Vector[String],
    assertions: Vector[ClaimAssertion]
)

/**
 * A group of facts the deterministic synthesizer turns into one claim (built by the workflow from
 * the stage outputs; RAG.md section 13.7). `refs` pair an evidence ID with a fact of that item;
 * `filters` are the eligibility filters of the windowed assertions (decision S3).
 */
final case class FactGroup(
    kind: String,
    refs: Vector[(String, Fact)],
    filters: Vector[EligibilityFilter] = Vector.empty
)

/** Everything a synthesizer may read. */
final case class SynthesisInput(
    question: String,
    plan: RuntimePlan,
    bundle: EvidenceBundle,
    facts: Map[String, Vector[Fact]],
    groups: Vector[FactGroup],
    names: Map[String, String],
    context: Vector[SemanticContextItem],
    budgets: RuntimeBudgets
)

/** A synthesizer's output and what it cost. */
final case class SynthesisOutput(
    claims: Vector[DraftClaim],
    modelId: String,
    modelVersion: String,
    inputTokens: Option[Long],
    outputTokens: Option[Long],
    reasonCodes: Vector[AnswerReasonCode],
    promptVersions: Map[String, String]
)

trait Synthesizer {
  def synthesize(in: SynthesisInput): SynthesisOutput
}

/**
 * The offline, default synthesizer: one claim per fact group, assertions copied from the facts,
 * text from the fixed templates of [[ClaimRenderer]]. No model call, no token counts.
 */
object DeterministicSynthesizer extends Synthesizer {

  def drafts(in: SynthesisInput): Vector[DraftClaim] =
    in.groups
      .flatMap { g =>
        val present = g.refs.filter((id, _) => in.facts.contains(id))
        Option.when(present.nonEmpty) {
          val as = present.map { (id, f) =>
            ClaimAssertion(
              f.subjectId,
              f.predicate,
              f.value,
              f.objectId,
              f.measure,
              f.windowLabel,
              Option.when(f.predicate.windowed)(MetricScope.WholeWindow),
              if (f.predicate.windowed) g.filters else Vector.empty,
              Vector(id)
            )
          }
          val merged = as
            .groupBy(a => (a.subjectId, a.predicate, a.value, a.objectId, a.measure, a.windowLabel))
            .values
            .map(xs => xs.head.copy(evidenceIds = xs.flatMap(_.evidenceIds).distinct.sorted))
            .toVector
            .sortBy(a =>
              as.indexWhere(x =>
                x.subjectId == a.subjectId && x.predicate == a.predicate && x.value == a.value && x.objectId == a.objectId
              )
            )
          DraftClaim(
            ClaimRenderer.render(merged, in.names, Map.empty),
            merged.flatMap(_.evidenceIds).distinct.sorted,
            merged
          )
        }
      }
      .take(in.budgets.maxClaims)

  def synthesize(in: SynthesisInput): SynthesisOutput =
    SynthesisOutput(
      drafts(in),
      QueryAuditRecord.OfflineModelId,
      RuntimeArtifacts.DeterministicVersion,
      None,
      None,
      Option.when(in.groups.size > in.budgets.maxClaims)(AnswerReasonCode.BudgetExceeded).toVector,
      Map(RuntimeArtifacts.TemplatesId -> RuntimeArtifacts.TemplatesVersion)
    )
}

/**
 * The model synthesizer over the provider boundary (H9-1). The prompt gives the model the question,
 * the facts of the bundle as bounded rows (never raw `RANKING` text, review R-C9-2 N7) and the
 * semantic excerpts, each block delimited and declared data. A prompt over the context budget is
 * never sent (`BUDGET_EXCEEDED`). The reply is checked against `answer-draft-v1` and retried at
 * most twice; then the deterministic synthesizer answers over the same bundle with
 * `MODEL_OUTPUT_INVALID` (or `MODEL_UNAVAILABLE`). Either way the claims are verified alike.
 */
final class ModelSynthesizer(transport: ModelTransport, temperature: Double) extends Synthesizer {

  private def fallback(
      in: SynthesisInput,
      code: AnswerReasonCode,
      in0: Option[Long],
      out0: Option[Long]
  ): SynthesisOutput = {
    val d = DeterministicSynthesizer.synthesize(in)
    d.copy(
      modelId = transport.modelId,
      // R-P11-1D NIT-3: a count the provider did not report (or no call) stays absent, never 0.
      inputTokens = in0,
      outputTokens = out0,
      reasonCodes = (d.reasonCodes :+ code).distinct,
      promptVersions = d.promptVersions ++ ModelSynthesizer.promptVersions
    )
  }

  def synthesize(in: SynthesisInput): SynthesisOutput =
    (for {
      prompt <- RuntimeArtifacts.answerPrompt
      schema <- RuntimeArtifacts.answerDraftSchema
    } yield (prompt, schema)) match {
      case Left(_) => fallback(in, AnswerReasonCode.ModelUnavailable, None, None)
      case Right((prompt, schema)) =>
        val text = prompt.render(
          Map(
            "QUESTION" -> in.question,
            "FACTS" -> ModelSynthesizer.factsBlock(in),
            "CONTEXT" -> ModelSynthesizer.contextBlock(in.context)
          )
        )
        if (text.length > in.budgets.contextChars)
          fallback(in, AnswerReasonCode.BudgetExceeded, None, None)
        else {
          var inTok = Option.empty[Long]
          var outTok = Option.empty[Long]
          def add(a: Option[Long], b: Option[Long]) =
            if (a.isEmpty && b.isEmpty) None else Some(a.getOrElse(0L) + b.getOrElse(0L))
          val res = StructuredOutputPolicy.run(in.budgets.maxRetries) { () =>
            transport
              .complete(ModelRequest(text, in.budgets.maxOutputTokens, temperature))
              .left
              .map(f => StructuredFailure.Unavailable(f.code))
              .flatMap { r =>
                inTok = add(inTok, r.inputTokens)
                outTok = add(outTok, r.outputTokens)
                ModelSynthesizer.decode(r.text, schema).left.map(StructuredFailure.Invalid(_))
              }
          }
          res match {
            case Right((claims, _)) =>
              SynthesisOutput(
                claims.take(in.budgets.maxClaims),
                transport.modelId,
                transport.modelId,
                inTok,
                outTok,
                Option
                  .when(claims.size > in.budgets.maxClaims)(AnswerReasonCode.BudgetExceeded)
                  .toVector,
                ModelSynthesizer.promptVersions
              )
            case Left(StructuredFailure.Unavailable(_)) =>
              fallback(in, AnswerReasonCode.ModelUnavailable, inTok, outTok)
            case Left(_) => fallback(in, AnswerReasonCode.ModelOutputInvalid, inTok, outTok)
          }
        }
    }
}

object ModelSynthesizer {

  val promptVersions: Map[String, String] =
    Map(RuntimeArtifacts.AnswerPromptId -> RuntimeArtifacts.PromptVersion)

  private def opt(o: Option[String]) = o.getOrElse("-")

  /**
   * The FACTS block: one line per fact (evidence ID, predicate, subject, object, measure, window,
   * value), and for a `RANKING` item only its bounded rows (rank, researcher, value), never its raw
   * text (review R-C9-2 N7). Names are given as `name(id)=...` lines; all of it is data.
   */
  def factsBlock(in: SynthesisInput): String = {
    val lines = Vector.newBuilder[String]
    in.bundle.items.foreach { it =>
      if (it.evidenceType == EvidenceType.Ranking)
        RankingEvidence.record(it).toOption.foreach { r =>
          lines += s"${it.evidenceId} RANKING metric=${r.metric.wire} measure=${opt(r.bridgeMeasure.map(_.wire))} window=${r.windowLabel} complete=${r.complete} excluded=${r.excluded.size}"
          (r.rows ++ r.tiesAtCut).take(PlanParameters.MaxLimit).foreach { row =>
            lines += s"${it.evidenceId} RANK_POSITION subject=${row.researcherId} measure=${r.metric.wire} window=${r.windowLabel} value=${row.rank}"
          }
        }
      else
        in.facts.getOrElse(it.evidenceId, Vector.empty).foreach { f =>
          lines += s"${it.evidenceId} ${f.predicate.wire} subject=${f.subjectId} object=${opt(f.objectId)} measure=${opt(f.measure)} window=${opt(f.windowLabel)} value=${f.value}"
        }
    }
    in.names.toVector.sortBy(_._1).foreach((id, n) => lines += s"name($id)=$n")
    lines.result().mkString("\n")
  }

  def contextBlock(items: Vector[SemanticContextItem]): String =
    items
      .map(i => s"[descriptive ${i.vectorKey} subject=${i.subjectId}] ${i.excerpt}")
      .mkString("\n")

  /** A reply as drafted claims: JSON of `answer-draft-v1`, else the violations. */
  def decode(text: String, schema: JsonSchemaLite): Either[String, Vector[DraftClaim]] =
    scala.util.Try(ujson.read(text)).toOption.toRight("not JSON").flatMap { j =>
      val vs = schema.violations(j)
      if (vs.nonEmpty) Left(vs.take(5).mkString("; "))
      else
        scala.util
          .Try(j("claims").arr.toVector.map { c =>
            DraftClaim(
              c("text").str,
              c("evidenceIds").arr.toVector.map(_.str),
              c("assertions").arr.toVector.map { a =>
                def os(k: String) = a(k).strOpt
                ClaimAssertion(
                  a("subjectId").str,
                  ClaimPredicate.fromWire(a("predicate").str).get,
                  a("value").str,
                  os("objectId"),
                  os("measure"),
                  os("windowLabel"),
                  os("metricScope").flatMap(MetricScope.fromWire),
                  a("eligibilityFilters").arr.toVector.map(f =>
                    EligibilityFilter(
                      FilterKind.fromWire(f("kind").str).get,
                      f("value").str,
                      f("resolvedId").strOpt
                    )
                  ),
                  a("evidenceIds").arr.toVector.map(_.str)
                )
              }
            )
          })
          .toEither
          .left
          .map(_ => "draft does not decode")
    }
}
