package scholarchain.rag.embed

import scholarchain.storage.embedding.*

/**
 * The embedding model descriptors rag supplies to storage (RAG.md section 4). The version string is
 * storage's `EmbeddingModelDescriptor.version`; any field change is a new string and a new index.
 */
object Descriptors {

  val TitanModelId: String = "amazon.titan-embed-text-v2:0"
  val VoyageModelId: String = "voyage-4-lite"
  val OfflineModelId: String = "hashed-tokens-v1"
  val Dimension: Int = 1024

  /**
   * Titan Text Embeddings V2 `[V]`: 1,024 (default), normalize true (`l2`), one text per call,
   * 50,000 characters.
   */
  val TitanV2: EmbeddingModelDescriptor = EmbeddingModelDescriptor(
    EmbeddingProvider.Bedrock,
    TitanModelId,
    Dimension,
    Normalization.L2,
    EmbeddingModelDescriptor.Cosine,
    1,
    50000,
    InputTransform.Identity
  )

  /**
   * Voyage `voyage-4-lite` `[V]`: 1,024 (default), L2-normalised client-side (`l2c`), `input_type`
   * document/query (`voyage-rt`), 64 texts per call (configured; the service allows 1,000).
   */
  def voyageLite(batch: Int = 64): EmbeddingModelDescriptor = EmbeddingModelDescriptor(
    EmbeddingProvider.Voyage,
    VoyageModelId,
    Dimension,
    Normalization.L2Client,
    EmbeddingModelDescriptor.Cosine,
    batch,
    8000,
    InputTransform.VoyageRetrieval
  )

  /** Titan Text Embeddings V2 input limit in tokens `[V]` (8,192). */
  val TitanMaxTokens: Int = 8192

  /**
   * The plan-time Titan token bound (review R-P8 NIT-9), character-based because the Titan
   * tokenizer is not published `[NF]`: a text is accepted only when its UTF-8 encoding has at most
   * [[TitanTokenGuardBytes]] bytes. This is **conservative under the assumption** that a token
   * covers at least one byte of UTF-8 input (true of byte-level and byte-fallback subword
   * tokenizers), so the token count stays below 8,192 with a margin of 192 for special tokens. A
   * text above the bound is rejected before planning (`TITAN_TOKEN_BOUND`), never truncated.
   */
  val TitanTokenGuardBytes: Int = 8000

  /** `Left(TITAN_TOKEN_BOUND detail)` when `text` exceeds [[TitanTokenGuardBytes]] UTF-8 bytes. */
  def titanTokenGuard(text: String): Either[String, Unit] = {
    val n = text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
    if (n <= TitanTokenGuardBytes) Right(())
    else Left(s"TITAN_TOKEN_BOUND: $n UTF-8 bytes > $TitanTokenGuardBytes (conservative bound)")
  }

  /** The offline deterministic test embedder: lexical, never a semantic model. */
  def offline(dimension: Int): EmbeddingModelDescriptor = EmbeddingModelDescriptor(
    EmbeddingProvider.OfflineTest,
    OfflineModelId,
    dimension,
    Normalization.L2,
    EmbeddingModelDescriptor.Cosine,
    1000,
    8000,
    InputTransform.Identity
  )
}

/**
 * A provider failure before classification: a code (service exception name or HTTP class), the HTTP
 * status when known, and a message that never holds request text or credentials.
 */
final case class ProviderError(code: String, status: Option[Int], message: String)

/**
 * The error classification of RAG.md section 5.2 (review R-P8 MAJOR-1), feeding storage's
 * `EmbedErrorClass`:
 *
 *   - `FATAL` (the provider cannot serve any text; storage stops the attempt with `FAIL_FAST` and
 *     dead-letters nothing): authorization (`AccessDeniedException`, HTTP 401 and 403), missing
 *     model or resource (`ResourceNotFoundException`, HTTP 404), quota exhausted
 *     (`ServiceQuotaExceededException`), missing API key (`API_KEY_MISSING`).
 *   - `TRANSIENT` (retried with backoff): throttling (429), model not ready, 5xx, timeouts (408,
 *     SDK), I/O.
 *   - `INVALID` (this text or batch is rejected): validation (400, input too long), model errors,
 *     `EMBEDDING_INVALID`, unparseable responses, and any other 4xx.
 *
 * Known codes decide first; an unknown code is classified by its HTTP status.
 */
object ProviderErrors {

  private val TransientCodes = Set(
    "ThrottlingException",
    "ModelNotReadyException",
    "ServiceUnavailableException",
    "InternalServerException",
    "ModelTimeoutException",
    "SDK_TIMEOUT",
    "IO_ERROR"
  )
  private val FatalCodes = Set(
    "AccessDeniedException",
    "ResourceNotFoundException",
    "ServiceQuotaExceededException",
    "API_KEY_MISSING",
    "UnrecognizedClientException",
    "ExpiredTokenException",
    "CREDENTIALS_UNAVAILABLE"
  )
  private val InvalidCodes = Set(
    "ValidationException",
    "ModelErrorException",
    "ModelStreamErrorException",
    "EMBEDDING_INVALID",
    "RESPONSE_UNPARSEABLE",
    "TITAN_TOKEN_BOUND"
  )

  /** The class of `e`: known codes first, then the HTTP status (`INVALID` when nothing applies). */
  def classify(e: ProviderError): EmbedErrorClass =
    if (FatalCodes.contains(e.code)) EmbedErrorClass.Fatal
    else if (TransientCodes.contains(e.code)) EmbedErrorClass.Transient
    else if (InvalidCodes.contains(e.code)) EmbedErrorClass.Invalid
    else
      e.status match {
        case Some(s) if s == 401 || s == 403 || s == 404 => EmbedErrorClass.Fatal
        case Some(s) if s == 429 || s == 408 || s >= 500 => EmbedErrorClass.Transient
        case _ => EmbedErrorClass.Invalid
      }

  /** `TRANSIENT` only. */
  def retryable(e: ProviderError): Boolean = classify(e) == EmbedErrorClass.Transient

  def toEmbedError(e: ProviderError): EmbedError = {
    val clean = e.message.filter(c => c >= ' ' && c < '\u007f').take(200)
    EmbedError(
      e.code,
      s"${e.code}${e.status.fold("")(s => s" (HTTP $s)")}: $clean",
      classify(e)
    )
  }

  /** The L2 norm of `v`. */
  def norm(v: Vector[Float]): Double = math.sqrt(v.map(f => f.toDouble * f.toDouble).sum)
}
