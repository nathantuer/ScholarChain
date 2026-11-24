package scholarchain.storage.embedding

/**
 * The embedding port (STORAGE.md section 16.1; H8-2, Q3). Storage owns the port and the model
 * descriptor; rag implements [[Embedder]] (Titan V2 over Bedrock, Voyage) and storage never names a
 * rag type. The deterministic `offline-test` provider exists only for tests
 * (`testkit.FakeEmbedder`) and every live path refuses it ([[EmbeddingChecks.refuseOffline]]).
 */
enum EmbeddingProvider(val wire: String) {
  case Bedrock extends EmbeddingProvider("bedrock")
  case Voyage extends EmbeddingProvider("voyage")
  case OfflineTest extends EmbeddingProvider("offline-test")
}

object EmbeddingProvider {
  def fromWire(s: String): Option[EmbeddingProvider] = values.find(_.wire == s)
}

/** Why a text is embedded: a corpus unit (`DOCUMENT`) or a retrieval query (`QUERY`). */
enum EmbedPurpose(val wire: String) {
  case Document extends EmbedPurpose("DOCUMENT")
  case Query extends EmbedPurpose("QUERY")
}

/**
 * Vector normalization: `l2` normalized by the provider (Titan `normalize = true`), `l2c` L2
 * normalized client-side (Voyage, ruling O9 m2), `none`.
 */
enum Normalization(val wire: String) {
  case L2 extends Normalization("l2")
  case L2Client extends Normalization("l2c")
  case Unnormalized extends Normalization("none")
}

object Normalization {
  def fromWire(s: String): Option[Normalization] = values.find(_.wire == s)
}

/**
 * How the provider transforms the text before embedding: `identity` (embedded exactly, Titan) or
 * `voyage-rt` (Voyage `input_type` prepends a retrieval prompt: `document` for the corpus, `query`
 * for queries).
 */
enum InputTransform(val wire: String) {
  case Identity extends InputTransform("identity")
  case VoyageRetrieval extends InputTransform("voyage-rt")
}

object InputTransform {
  def fromWire(s: String): Option[InputTransform] = values.find(_.wire == s)
}

/**
 * One embedding model as configured (section 16.1). `metric` is `cosine` (the project's choice; no
 * provider recommends a metric `[NF]`). `maxBatchSize` is the number of texts per provider call
 * (Titan: 1), `maxInputChars` the longest text in code points (Titan: 50,000 `[VB]`).
 */
final case class EmbeddingModelDescriptor(
    provider: EmbeddingProvider,
    modelId: String,
    dimension: Int,
    normalization: Normalization,
    metric: String,
    maxBatchSize: Int,
    maxInputChars: Int,
    inputTransform: InputTransform
) {

  /**
   * The canonical version string written to `embeddingModel`
   * ([[EmbeddingModelDescriptor.version]]).
   */
  def version: String = EmbeddingModelDescriptor.version(this)
}

object EmbeddingModelDescriptor {

  val VersionFormat: String = "emb1"
  val MaxVersionLength: Int = 96
  val MaxDimension: Int = 4096
  val Cosine: String = "cosine"
  private val ModelIdPattern = "^[A-Za-z0-9._:-]+$".r

  /**
   * The one canonical version string (section 16.1):
   * `emb1;<provider>;<modelId>;d<dimension>;<normalization>;<metric>;in=<inputTransform>`. Any
   * field change changes the string, so a model is never reused silently (Q3). `maxBatchSize` and
   * `maxInputChars` are call limits, not model identity, and are not part of it.
   */
  def version(d: EmbeddingModelDescriptor): String =
    Vector(
      VersionFormat,
      d.provider.wire,
      d.modelId,
      s"d${d.dimension}",
      d.normalization.wire,
      d.metric,
      s"in=${d.inputTransform.wire}"
    ).mkString(";")

  /** Every reason `d` is not usable, as `CODE: detail` (empty when valid). */
  def errors(d: EmbeddingModelDescriptor): Vector[String] =
    Vector(
      Option.when(!ModelIdPattern.matches(d.modelId))(
        "INVALID_MODEL_ID: modelId must match [A-Za-z0-9._:-]+"
      ),
      Option.when(d.dimension < 1 || d.dimension > MaxDimension)(
        s"INVALID_DIMENSION: ${d.dimension} is outside 1..$MaxDimension"
      ),
      Option.when(d.metric != Cosine)(s"UNSUPPORTED_METRIC: '${d.metric.take(32)}' is not cosine"),
      Option.when(d.maxBatchSize < 1)(s"INVALID_BATCH_SIZE: maxBatchSize ${d.maxBatchSize} < 1"),
      Option.when(d.maxInputChars < 1)(
        s"INVALID_MAX_INPUT_CHARS: maxInputChars ${d.maxInputChars} < 1"
      ),
      Option.when(version(d).length > MaxVersionLength)(
        s"MODEL_VERSION_TOO_LONG: ${version(d).length} characters > $MaxVersionLength"
      )
    ).flatten

  def validate(d: EmbeddingModelDescriptor): Either[Vector[String], EmbeddingModelDescriptor] =
    errors(d) match {
      case Vector() => Right(d)
      case es => Left(es)
    }

  /** The descriptor as a JSON object (manifest header, load report); `version` included. */
  def toJson(d: EmbeddingModelDescriptor): ujson.Obj =
    ujson.Obj(
      "dimension" -> ujson.Num(d.dimension.toDouble),
      "inputTransform" -> ujson.Str(d.inputTransform.wire),
      "maxBatchSize" -> ujson.Num(d.maxBatchSize.toDouble),
      "maxInputChars" -> ujson.Num(d.maxInputChars.toDouble),
      "metric" -> ujson.Str(d.metric),
      "modelId" -> ujson.Str(d.modelId),
      "normalization" -> ujson.Str(d.normalization.wire),
      "provider" -> ujson.Str(d.provider.wire),
      "version" -> ujson.Str(d.version)
    )

  /** Reads [[toJson]]; the stored `version` must equal the recomputed one. */
  def fromJson(j: ujson.Value): Either[String, EmbeddingModelDescriptor] =
    try {
      val o = j.obj
      def int(k: String): Int = {
        val n = o(k).num
        if (n.isWhole && n >= Int.MinValue && n <= Int.MaxValue) n.toInt
        else throw new IllegalArgumentException(s"$k is not an integer")
      }
      val d = for {
        p <- EmbeddingProvider.fromWire(o("provider").str).toRight("unknown provider")
        n <- Normalization.fromWire(o("normalization").str).toRight("unknown normalization")
        t <- InputTransform.fromWire(o("inputTransform").str).toRight("unknown inputTransform")
      } yield EmbeddingModelDescriptor(
        p,
        o("modelId").str,
        int("dimension"),
        n,
        o("metric").str,
        int("maxBatchSize"),
        int("maxInputChars"),
        t
      )
      d.flatMap { x =>
        if (o.get("version").map(_.str).contains(x.version)) Right(x)
        else Left("descriptor version differs from its fields")
      }.flatMap(x => validate(x).left.map(_.mkString("; ")))
    } catch {
      case e: (NoSuchElementException | upickle.core.Abort | IllegalArgumentException) =>
        Left(s"malformed descriptor: ${e.getClass.getSimpleName}")
    }
}

/**
 * One provider call's result: one vector per text, `inputTokens` when the provider reports it
 * (Titan `inputTextTokenCount`, Voyage `usage.total_tokens`), `inputChars` always (code points of
 * the texts sent). Aggregation (review R-D8-2 NIT-6): reported tokens are summed; calls without a
 * token count are counted separately (`inputTokensUnreported`), never estimated.
 */
final case class EmbedResult(
    vectors: Vector[Vector[Float]],
    inputTokens: Option[Long],
    inputChars: Long
)

/**
 * The class of a provider error (section 16.1, review R-P8 MAJOR-1), set by rag:
 *
 *   - `TRANSIENT`: throttling, 5xx, timeouts; retried with backoff, then the batch is requeued.
 *   - `FATAL`: the provider cannot serve any text (authorization, missing model or resource, quota
 *     exhausted, missing API key). The runner stops the attempt with `FAIL_FAST` before any dead
 *     letter, and the batch stays receivable for a later attempt.
 *   - `INVALID`: this text or batch is rejected; per-unit rejection (the batch is dead-lettered).
 */
enum EmbedErrorClass(val wire: String) {
  case Transient extends EmbedErrorClass("TRANSIENT")
  case Fatal extends EmbedErrorClass("FATAL")
  case Invalid extends EmbedErrorClass("INVALID")
}

/**
 * A provider error with its class. `retryable` is derived (`TRANSIENT`); the three-argument
 * `EmbedError(code, message, retryable: Boolean)` stays source-compatible and maps `true` to
 * `TRANSIENT` and `false` to `INVALID` (never `FATAL`: rag sets `FATAL` explicitly).
 */
final case class EmbedError(code: String, message: String, errorClass: EmbedErrorClass) {
  def retryable: Boolean = errorClass == EmbedErrorClass.Transient
  def fatal: Boolean = errorClass == EmbedErrorClass.Fatal

  /** The provider code as recorded in reasons, steps and reports ([[EmbedError.safeCode]]). */
  def safeCode: String = EmbedError.safeCode(code)
}

object EmbedError {

  val MaxCodeLength: Int = 64

  def apply(code: String, message: String, retryable: Boolean): EmbedError =
    EmbedError(
      code,
      message,
      if (retryable) EmbedErrorClass.Transient else EmbedErrorClass.Invalid
    )

  /**
   * A provider code safe to record: only `[A-Za-z0-9_.-]` kept, at most 64 characters, `UNKNOWN`
   * when nothing is left. Never the message or exception text.
   */
  def safeCode(code: String): String = {
    val kept = code.filter(ch =>
      (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') ||
        ch == '_' || ch == '.' || ch == '-'
    )
    if (kept.isEmpty) "UNKNOWN" else kept.take(MaxCodeLength)
  }
}

/** The batch embedding port; `texts.size` ≤ `descriptor.maxBatchSize`. */
trait Embedder {
  def descriptor: EmbeddingModelDescriptor
  def embed(texts: Vector[String], purpose: EmbedPurpose): Either[EmbedError, EmbedResult]
}

/** A check failure of an embedding result (section 16.1), with a detail without vector values. */
final case class EmbedCheckFailure(code: String, detail: String)

/** The runner's checks of every provider answer (section 16.1). */
object EmbeddingChecks {

  val NormTolerance: Double = 1e-3

  /** Code points of `s` (the unit of `maxInputChars` and `inputChars`). */
  def codePoints(s: String): Int = s.codePointCount(0, s.length)

  /**
   * One vector per text (`EMBEDDING_COUNT_MISMATCH`), each of the descriptor's dimension
   * (`DIMENSION_MISMATCH`), finite (`NON_FINITE_VALUE`) and, for `l2`/`l2c`, of unit length within
   * 1e-3 (`NOT_NORMALIZED`).
   */
  def check(
      d: EmbeddingModelDescriptor,
      texts: Vector[String],
      r: EmbedResult
  ): Either[EmbedCheckFailure, Unit] = {
    def fail(c: String, m: String) = Left(EmbedCheckFailure(c, m))
    if (r.vectors.size != texts.size)
      fail("EMBEDDING_COUNT_MISMATCH", s"${r.vectors.size} vectors for ${texts.size} texts")
    else
      r.vectors.zipWithIndex.iterator
        .map { (v, i) =>
          if (v.size != d.dimension)
            fail("DIMENSION_MISMATCH", s"vector $i has ${v.size} values, not ${d.dimension}")
          else if (v.exists(f => f.isNaN || f.isInfinite))
            fail("NON_FINITE_VALUE", s"vector $i has a non-finite value")
          else if (d.normalization != Normalization.Unnormalized) {
            val norm = math.sqrt(v.map(f => f.toDouble * f.toDouble).sum)
            if (math.abs(norm - 1.0) > NormTolerance)
              fail("NOT_NORMALIZED", f"vector $i has norm $norm%.6f")
            else Right(())
          } else Right(())
        }
        .collectFirst { case l @ Left(_) => l.asInstanceOf[Either[EmbedCheckFailure, Unit]] }
        .getOrElse(Right(()))
  }

  /** Every live path refuses the test-only provider (`OFFLINE_EMBEDDER_REFUSED`). */
  def refuseOffline(d: EmbeddingModelDescriptor): Either[String, Unit] =
    if (d.provider == EmbeddingProvider.OfflineTest)
      Left("OFFLINE_EMBEDDER_REFUSED: the offline-test embedder is for tests only, never live")
    else Right(())
}
