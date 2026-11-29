package scholarchain.rag.embed

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.time.Duration

import scala.util.control.NonFatal

import scholarchain.core.ids.IdEncoding
import scholarchain.storage.embedding.*
import software.amazon.awssdk.auth.credentials.{AwsCredentialsProvider, ProfileCredentialsProvider}
import software.amazon.awssdk.core.SdkBytes
import software.amazon.awssdk.core.exception.{
  ApiCallAttemptTimeoutException,
  ApiCallTimeoutException,
  SdkClientException
}
import scholarchain.storage.aws.{AwsClients, AwsErrors}
import software.amazon.awssdk.http.apache.ApacheHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient
import software.amazon.awssdk.services.bedrockruntime.model.{
  BedrockRuntimeException,
  InvokeModelRequest
}

/**
 * Titan Text Embeddings V2 over Bedrock `InvokeModel` (RAG.md section 5.1). Request and response go
 * through the seam `invoke` (request bytes to response bytes), so the JSON mapping and the error
 * classification are tested without a client or network. One text per call (`maxBatchSize` 1); a
 * longer vector of texts is sent as one call per text. `inputTokens` sums `inputTextTokenCount`.
 */
final class BedrockTitanEmbedder(invoke: Array[Byte] => Either[ProviderError, Array[Byte]])
    extends Embedder {

  val descriptor: EmbeddingModelDescriptor = Descriptors.TitanV2

  def embed(texts: Vector[String], purpose: EmbedPurpose): Either[EmbedError, EmbedResult] =
    texts
      .foldLeft[Either[ProviderError, (Vector[Vector[Float]], Long)]](Right(Vector() -> 0L)) {
        (acc, t) =>
          acc.flatMap { (vs, tokens) =>
            Descriptors
              .titanTokenGuard(t)
              .left
              .map(m => ProviderError("TITAN_TOKEN_BOUND", None, m))
              .flatMap(_ => invoke(BedrockTitanEmbedder.requestBytes(t)))
              .flatMap(BedrockTitanEmbedder.parse)
              .map((v, n) => (vs :+ v, tokens + n))
          }
      }
      .left
      .map(ProviderErrors.toEmbedError)
      .map((vs, tokens) =>
        EmbedResult(vs, Some(tokens), texts.map(t => EmbeddingChecks.codePoints(t).toLong).sum)
      )
}

object BedrockTitanEmbedder {

  /** `{"inputText", "dimensions": 1024, "normalize": true, "embeddingTypes": ["float"]}` `[V]`. */
  def requestJson(text: String): ujson.Obj = ujson.Obj(
    "inputText" -> text,
    "dimensions" -> Descriptors.Dimension,
    "normalize" -> true,
    "embeddingTypes" -> ujson.Arr("float")
  )

  def requestBytes(text: String): Array[Byte] =
    ujson.write(requestJson(text)).getBytes(StandardCharsets.UTF_8)

  /** `embedding` (floats) and `inputTextTokenCount` `[V]`; anything else is unparseable. */
  def parse(bytes: Array[Byte]): Either[ProviderError, (Vector[Float], Long)] =
    try {
      val j = ujson.read(new String(bytes, StandardCharsets.UTF_8))
      val v = j("embedding").arr.map(_.num.toFloat).toVector
      val n = j("inputTextTokenCount").num.toLong
      if (v.isEmpty) Left(ProviderError("RESPONSE_UNPARSEABLE", None, "empty embedding"))
      else Right(v -> n)
    } catch {
      case NonFatal(e) =>
        Left(ProviderError("RESPONSE_UNPARSEABLE", None, e.getClass.getSimpleName))
    }

  /**
   * Maps an SDK failure to a [[ProviderError]] (exception name, HTTP status; never the text). A
   * client error raised by the credential provider chain (review R-P8-2 N-MINOR-1) is
   * `CREDENTIALS_UNAVAILABLE`, which is FATAL: no retry repairs missing or expired credentials. The
   * detection is storage's `AwsErrors.credentialFailure`, so both modules share one rule; it is
   * checked after timeouts and before the I/O mapping (an instance-metadata step that failed to
   * connect carries an I/O cause). The exception message is never copied.
   */
  def classify(t: Throwable): ProviderError = t match {
    case e: BedrockRuntimeException =>
      val name = e.getClass.getSimpleName
      val code = if (name == "BedrockRuntimeException") "BEDROCK_ERROR" else name
      ProviderError(code, Option(e.statusCode()).filter(_ > 0), "service error")
    case _: ApiCallTimeoutException | _: ApiCallAttemptTimeoutException =>
      ProviderError("SDK_TIMEOUT", None, "API call timeout")
    case e: SdkClientException if AwsErrors.credentialFailure(e) =>
      ProviderError(
        AwsErrors.CredentialsUnavailable,
        None,
        "credential provider failure (not retried)"
      )
    case _: SdkClientException => ProviderError("IO_ERROR", None, "client or I/O error")
    case e => ProviderError("UNEXPECTED_ERROR", None, e.getClass.getSimpleName)
  }

  /**
   * The CLIs' live seam (H13-13: the CLIs keep named profiles): [[live]] with the named profile's
   * credentials provider. Never called by tests (H8-5).
   */
  def live(
      profile: String,
      region: String,
      timeout: Duration
  ): Array[Byte] => Either[ProviderError, Array[Byte]] =
    live(ProfileCredentialsProvider.create(profile), region, timeout)

  /**
   * The live seam: a client built lazily on first use, with the given credentials provider (a named
   * profile for the CLIs; in ECS the container provider of the task role, `credentials =
   * container`, H13-13, never the SDK default chain) and Region, SDK retries off (max attempts 1;
   * storage's bounded policy is the only retry loop) and the configured API call timeout
   * (`api-call-timeout-seconds`, review R-P8-2 N-NIT-2). Building the seam sends nothing and builds
   * no client. Never called by tests (H8-5).
   */
  def live(
      credentials: AwsCredentialsProvider,
      region: String,
      timeout: Duration
  ): Array[Byte] => Either[ProviderError, Array[Byte]] = {
    lazy val client = BedrockRuntimeClient
      .builder()
      .region(Region.of(region))
      .credentialsProvider(credentials)
      .httpClientBuilder(ApacheHttpClient.builder())
      .overrideConfiguration(AwsClients.overrideConfiguration(timeout))
      .build()
    (body: Array[Byte]) =>
      try
        Right(
          client
            .invokeModel(
              InvokeModelRequest
                .builder()
                .modelId(Descriptors.TitanModelId)
                .contentType("application/json")
                .accept("application/json")
                .body(SdkBytes.fromByteArray(body))
                .build()
            )
            .body()
            .asByteArray()
        )
      catch { case NonFatal(e) => Left(classify(e)) }
  }
}

/** One HTTP reply of the Voyage seam. */
final case class HttpReply(status: Int, body: String)

/**
 * Voyage `voyage-4-lite` over `java.net.http` (RAG.md section 5.3). The API key is read per call
 * from the environment variable whose **name** is configured (`apiKeyEnv`; O7 O-5); it is never a
 * field, never logged and never in an error or `toString`. Vectors are L2-normalised client-side
 * (`l2c`); a zero vector is a non-retryable `EMBEDDING_INVALID`. `truncation` is false so an
 * over-long input fails instead of being cut silently.
 */
final class VoyageEmbedder(
    send: (Array[Byte], String) => Either[ProviderError, HttpReply],
    apiKeyEnv: String,
    env: String => Option[String],
    batch: Int = 64
) extends Embedder {

  val descriptor: EmbeddingModelDescriptor = Descriptors.voyageLite(batch)

  override def toString: String = s"VoyageEmbedder(${descriptor.version}, key from env name)"

  def embed(texts: Vector[String], purpose: EmbedPurpose): Either[EmbedError, EmbedResult] =
    (for {
      key <- env(apiKeyEnv)
        .filter(_.nonEmpty)
        .toRight(
          ProviderError("API_KEY_MISSING", None, "the configured environment variable is unset")
        )
      reply <- send(VoyageEmbedder.requestBytes(texts, purpose), key)
      parsed <-
        if (reply.status == 200) VoyageEmbedder.parse(reply.body, texts.size)
        else Left(ProviderError(s"HTTP_${reply.status}", Some(reply.status), "Voyage error status"))
    } yield parsed).left
      .map(ProviderErrors.toEmbedError)
      .map((vs, tokens) =>
        EmbedResult(vs, tokens, texts.map(t => EmbeddingChecks.codePoints(t).toLong).sum)
      )
}

object VoyageEmbedder {

  val Endpoint: String = "https://api.voyageai.com/v1/embeddings"

  def inputType(p: EmbedPurpose): String = p match {
    case EmbedPurpose.Document => "document"
    case EmbedPurpose.Query => "query"
  }

  def requestJson(texts: Vector[String], purpose: EmbedPurpose): ujson.Obj = ujson.Obj(
    "input" -> ujson.Arr.from(texts.map(ujson.Str(_))),
    "model" -> Descriptors.VoyageModelId,
    "input_type" -> inputType(purpose),
    "output_dimension" -> Descriptors.Dimension,
    "output_dtype" -> "float",
    "truncation" -> false
  )

  def requestBytes(texts: Vector[String], purpose: EmbedPurpose): Array[Byte] =
    ujson.write(requestJson(texts, purpose)).getBytes(StandardCharsets.UTF_8)

  /** `data[i].embedding` ordered by `data[i].index`, normalised; `usage.total_tokens`. */
  def parse(
      body: String,
      expected: Int
  ): Either[ProviderError, (Vector[Vector[Float]], Option[Long])] =
    try {
      val j = ujson.read(body)
      val data = j("data").arr.toVector
        .map(d => d("index").num.toInt -> d("embedding").arr.map(_.num.toFloat).toVector)
        .sortBy(_._1)
      val tokens = j.obj.get("usage").flatMap(_.obj.get("total_tokens")).map(_.num.toLong)
      if (data.map(_._1) != (0 until expected).toVector)
        Left(ProviderError("RESPONSE_UNPARSEABLE", None, "indexes do not cover the inputs"))
      else
        data
          .foldLeft[Either[ProviderError, Vector[Vector[Float]]]](Right(Vector())) { (acc, d) =>
            acc.flatMap { vs =>
              val n = ProviderErrors.norm(d._2)
              if (n == 0.0 || n.isNaN || n.isInfinite)
                Left(ProviderError("EMBEDDING_INVALID", None, s"vector ${d._1} has zero norm"))
              else Right(vs :+ d._2.map(f => (f / n).toFloat))
            }
          }
          .map(_ -> tokens)
    } catch {
      case NonFatal(e) =>
        Left(ProviderError("RESPONSE_UNPARSEABLE", None, e.getClass.getSimpleName))
    }

  /** The live seam over `java.net.http` (never called by tests, H8-5). */
  def live(timeoutSeconds: Int = 30): (Array[Byte], String) => Either[ProviderError, HttpReply] = {
    lazy val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
    (body: Array[Byte], key: String) =>
      try {
        val req = HttpRequest
          .newBuilder(URI.create(Endpoint))
          .timeout(Duration.ofSeconds(timeoutSeconds.toLong))
          .header("Content-Type", "application/json")
          .header("Authorization", s"Bearer $key")
          .POST(HttpRequest.BodyPublishers.ofByteArray(body))
          .build()
        val r = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
        Right(HttpReply(r.statusCode(), r.body()))
      } catch { case NonFatal(e) => Left(VoyageEmbedder.classifyThrown(e)) }
  }

  /**
   * Maps any non-fatal throwable of the HTTP seam to a [[ProviderError]] with a **fixed** message
   * (review R-P8 MINOR-5): never the exception text, which could echo a header or the request.
   */
  def classifyThrown(t: Throwable): ProviderError = t match {
    case _: java.net.http.HttpTimeoutException => ProviderError("SDK_TIMEOUT", None, "HTTP timeout")
    case _: java.io.IOException => ProviderError("IO_ERROR", None, "I/O error")
    case _ => ProviderError("HTTP_CLIENT_ERROR", None, "HTTP client error")
  }
}

/**
 * The offline deterministic embedder `offline-test` (RAG.md section 5.4): lexical, **not a semantic
 * model**, for tests and the dry run only; every live path refuses it. Lowercase NFC text, tokens
 * split on non-letter/digit; features = tokens and adjacent token bigrams; index = the first 4
 * bytes of SHA-256(feature) (unsigned, big-endian) mod d, sign = bit 0 of byte 4; weight 1 +
 * ln(tf); L2-normalised. An empty feature set is a non-retryable `EMBEDDING_INVALID`.
 */
final class OfflineHashedEmbedder(dimension: Int) extends Embedder {

  val descriptor: EmbeddingModelDescriptor = Descriptors.offline(dimension)

  def embed(texts: Vector[String], purpose: EmbedPurpose): Either[EmbedError, EmbedResult] =
    texts
      .foldLeft[Either[EmbedError, Vector[Vector[Float]]]](Right(Vector())) { (acc, t) =>
        acc.flatMap(vs => OfflineHashedEmbedder.vector(t, dimension).map(vs :+ _))
      }
      .map(vs => EmbedResult(vs, None, texts.map(t => EmbeddingChecks.codePoints(t).toLong).sum))
}

object OfflineHashedEmbedder {

  def tokens(text: String): Vector[String] =
    Normalizer
      .normalize(text, Normalizer.Form.NFC)
      .toLowerCase(java.util.Locale.ROOT)
      .split("[^\\p{L}\\p{Nd}]+")
      .toVector
      .filter(_.nonEmpty)

  def features(text: String): Vector[String] = {
    val ts = tokens(text)
    ts ++ ts.zip(ts.drop(1)).map((a, b) => s"$a $b")
  }

  def vector(text: String, d: Int): Either[EmbedError, Vector[Float]] = {
    val fs = features(text)
    if (fs.isEmpty)
      Left(EmbedError("EMBEDDING_INVALID", "the text has no tokens", EmbedErrorClass.Invalid))
    else {
      val acc = Array.fill(d)(0.0)
      fs.groupBy(identity).toVector.sortBy(_._1).foreach { (f, occ) =>
        val h = IdEncoding.sha256Hex(f.getBytes(StandardCharsets.UTF_8))
        val idx = (java.lang.Long.parseLong(h.substring(0, 8), 16) % d).toInt
        val sign = if ((Integer.parseInt(h.substring(8, 10), 16) & 1) == 1) -1.0 else 1.0
        acc(idx) += sign * (1.0 + math.log(occ.size.toDouble))
      }
      val n = math.sqrt(acc.map(x => x * x).sum)
      if (n == 0.0)
        Left(EmbedError("EMBEDDING_INVALID", "the features cancel out", EmbedErrorClass.Invalid))
      else Right(acc.toVector.map(x => (x / n).toFloat))
    }
  }
}
