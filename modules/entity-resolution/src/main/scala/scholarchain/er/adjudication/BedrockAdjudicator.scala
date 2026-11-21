package scholarchain.er.adjudication

import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*
import scala.util.control.NonFatal

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.bedrock.backends.BedrockBackend
import com.anthropic.models.messages.{Message, MessageCreateParams}
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.regions.Region

/**
 * What a Messages transport returned for one prompt (ER-G1; ER.md section 14.8): the concatenated
 * text of the text blocks (None when the response held no text block, or a non-text block), the
 * stop reason as its wire string, and the usage the service reported.
 */
final case class TransportReply(
    text: Option[String],
    stopReason: Option[String],
    inputTokens: Long,
    outputTokens: Long
)

/**
 * The one network seam of [[BedrockAdjudicator]] (ER-G1, R-DP3B2 NOTE-3). Tests inject a fake; the
 * production implementation is [[SdkMessagesTransport]], built only by [[BedrockAdjudicator.live]]
 * from settings `mode = live`. A thrown exception or a Left is a transport failure.
 */
trait MessagesTransport {
  def send(modelId: String, maxTokens: Long, prompt: String): Either[String, TransportReply]
}

/**
 * The Anthropic Java SDK 2.75.0 transport (DP3-B). It sends exactly one user message, the rendered
 * prompt, with the model ID and `max_tokens` only: no system prompt, temperature, top_p, top_k,
 * tools or other parameter (the existing template sets none). The client is built with
 * `maxRetries(0)`, so the SDK never retries on its own; the only retry is the runner's one retry of
 * an invalid answer (ER.md section 14.6).
 */
final class SdkMessagesTransport(client: AnthropicClient) extends MessagesTransport {
  def send(modelId: String, maxTokens: Long, prompt: String): Either[String, TransportReply] =
    try
      Right(
        SdkMessagesTransport.reply(
          client
            .messages()
            .create(
              SdkMessagesTransport.params(modelId, maxTokens, prompt)
            )
        )
      )
    catch {
      // The message names the exception class only: a service error text may echo request data.
      case NonFatal(e) => Left(s"transport failure: ${e.getClass.getName}")
    }
}

object SdkMessagesTransport {

  /** The SDK request: model, `max_tokens` and one user message holding the prompt; nothing else. */
  def params(modelId: String, maxTokens: Long, prompt: String): MessageCreateParams =
    MessageCreateParams
      .builder()
      .model(modelId)
      .maxTokens(maxTokens)
      .addUserMessage(prompt)
      .build()

  /**
   * The reply of one SDK message. Text is kept only when every content block is a text block (a
   * tool-use or other block makes the reply text None, which the validator then rejects).
   */
  def reply(m: Message): TransportReply = {
    val blocks = m.content().asScala.toVector
    val text =
      if (blocks.nonEmpty && blocks.forall(_.isText))
        Some(blocks.flatMap(_.text().toScala).map(_.text()).mkString)
      else None
    TransportReply(
      text,
      m.stopReason().toScala.map(_.asString()),
      m.usage().inputTokens(),
      m.usage().outputTokens()
    )
  }
}

/**
 * The live, billable Bedrock adjudicator (ER-G1, PROPOSED; DP-3, DP3-B; ER.md section 14.8). Kind
 * `Live`, so the runner applies the cache-before-use, the budget guard, the strict validator, the
 * one retry and the provenance unchanged; this class only sends the canonical prompt and returns
 * the raw text.
 *
 * Error mapping (no new outcome): an empty, refusal-style or non-text response is returned as its
 * text (or the empty string), so the validator marks it invalid and the runner's existing rule
 * applies (one retry, then `LLM_INVALID_OUTPUT`); a transport or API failure is a `Fault`, which
 * fails the run closed (ER.md section 14.6). Nothing is retried here.
 *
 * Usage: the service-reported input and output tokens are summed in [[reportedInputTokens]] and
 * [[reportedOutputTokens]] for the run manifest; the budget guard keeps its own deterministic
 * estimate (`er-token-estimate-v1`). Faults and refusals are counted.
 */
final class BedrockAdjudicator(val modelId: String, transport: MessagesTransport)
    extends Adjudicator {
  val billable: Boolean = true
  val kind: AdjudicatorKind = AdjudicatorKind.Live

  private var sent = 0
  private var faultCount = 0
  private var refusalCount = 0
  private var emptyCount = 0
  private var in = 0L
  private var out = 0L

  def calls: Int = sent
  def faults: Int = faultCount
  def refusals: Int = refusalCount
  def emptyResponses: Int = emptyCount
  def reportedInputTokens: Long = in
  def reportedOutputTokens: Long = out

  def call(request: AdjudicationRequest, prompt: String): Either[AdjudicatorFailure, String] = {
    sent += 1
    val r =
      try transport.send(modelId, BedrockAdjudicator.MaxTokens, prompt)
      catch { case NonFatal(e) => Left(s"transport failure: ${e.getClass.getName}") }
    r match {
      case Left(e) =>
        faultCount += 1
        Left(AdjudicatorFailure.Fault(s"bedrock: $e (fail closed; no SDK retry)"))
      case Right(rep) =>
        in += math.max(0L, rep.inputTokens)
        out += math.max(0L, rep.outputTokens)
        if (rep.stopReason.contains(BedrockAdjudicator.RefusalStopReason)) refusalCount += 1
        val text = rep.text.getOrElse("")
        if (text.strip().isEmpty) emptyCount += 1
        Right(text)
    }
  }

  /** The canonical JSON of the counters, for the run manifest (`adjudication.live-usage`). */
  def usageJson: ujson.Obj = ujson.Obj(
    "calls" -> sent,
    "emptyResponses" -> emptyCount,
    "faults" -> faultCount,
    "refusals" -> refusalCount,
    "reportedInputTokens" -> in.toDouble,
    "reportedOutputTokens" -> out.toDouble,
    "source" -> "service-reported usage (not the er-token-estimate-v1 budget estimate)"
  )
}

object BedrockAdjudicator {

  /**
   * `max_tokens` of every request: the per-call output reservation of the budget guard
   * (`TokenEstimate.ReservedOutputPerCall`), so the service can never return more output than the
   * guard reserved.
   */
  val MaxTokens: Long = TokenEstimate.ReservedOutputPerCall

  /** The stop reason of a refusal (`StopReason.REFUSAL` in the SDK). */
  val RefusalStopReason: String = "refusal"

  /** The environment variable that must be unset or empty for a live run (ER-J2, H29). */
  val BearerTokenVar: String = "AWS_BEARER_TOKEN_BEDROCK"

  /**
   * ER-J2 (H29): the pure live-mode refusal over an injected environment. A non-empty
   * `AWS_BEARER_TOKEN_BEDROCK` is refused (fail closed), so the live client can only authenticate
   * through the explicit AWS credential provider. Only the presence of the variable is tested; its
   * value is never read into the message.
   */
  def bearerTokenRefusal(env: Map[String, String]): Option[String] =
    if (env.get(BearerTokenVar).exists(_.nonEmpty))
      Some(
        s"bedrock: $BearerTokenVar is set; unset it before a live run " +
          "(the live client authenticates only through the AWS credential provider; fail closed)"
      )
    else None

  /**
   * The SDK client on a given backend, with `maxRetries(0)` (no SDK retry). ER-G2 NIT-3: a test
   * builds it on an inert stub backend (no request is made) and reads `options().maxRetries()`. The
   * SDK 2.75.0 OkHttp wrapper (`com.anthropic.client.okhttp.OkHttpClient`) itself builds its
   * `okhttp3.OkHttpClient` with `retryOnConnectionFailure(false)` (verified with `javap -c`).
   */
  private[er] def client(
      backend: com.anthropic.backends.Backend
  ): com.anthropic.client.AnthropicClient =
    AnthropicOkHttpClient.builder().backend(backend).maxRetries(0).build()

  /**
   * The production adjudicator of settings `mode = live`. Builds the SDK client on `BedrockBackend`
   * (the Bedrock InvokeModel backend; ratified by H29 as a deviation from DP3-B, which named
   * `BedrockMantleBackend`) from the settings region and the standard AWS credential chain
   * (`DefaultCredentialsProvider`), resolved by the AWS SDK at run time; no credential is read,
   * logged or cached here, and `fromEnv` is never called. A set `AWS_BEARER_TOKEN_BEDROCK` is
   * refused before anything is built ([[bearerTokenRefusal]]). `maxRetries(0)`: no SDK retry. Only
   * `ResolveRun` calls this, only in `live` mode; no test builds a client with it.
   */
  def live(s: AdjudicationSettings): Either[String, BedrockAdjudicator] =
    liveWith(s, Option(System.getenv(BearerTokenVar)).map(BearerTokenVar -> _).toMap)

  /** [[live]] over an injected environment (ER-J2): the refusals run before any client is built. */
  private[er] def liveWith(
      s: AdjudicationSettings,
      env: Map[String, String]
  ): Either[String, BedrockAdjudicator] =
    if (s.mode != AdjudicationMode.Live) Left("bedrock: only settings mode live builds a client")
    else
      bearerTokenRefusal(env) match {
        case Some(refusal) => Left(refusal)
        case None => build(s)
      }

  private def build(s: AdjudicationSettings): Either[String, BedrockAdjudicator] =
    try {
      val backend = BedrockBackend
        .builder()
        .awsCredentialsProvider(DefaultCredentialsProvider.builder().build())
        .region(Region.of(s.region))
        .build()
      Right(BedrockAdjudicator(s.modelId, SdkMessagesTransport(client(backend))))
    } catch {
      case NonFatal(e) => Left(s"bedrock: cannot build the client: ${e.getClass.getName}")
    }
}
