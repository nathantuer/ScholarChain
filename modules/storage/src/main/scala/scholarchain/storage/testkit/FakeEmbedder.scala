package scholarchain.storage.testkit

import scala.collection.mutable

import scholarchain.core.ids.IdEncoding
import scholarchain.storage.embedding.*

/**
 * The test-only embedder (STORAGE.md section 16.1): provider `offline-test`, never a semantic
 * model. A text's vector is `literal(text)` when given, else a deterministic unit vector derived
 * from the SHA-256 of the text (hash bytes as signed values, L2-normalized), so equal texts give
 * equal vectors and tests are reproducible. `inputTokens` is reported as the number of
 * whitespace-split words unless `reportTokens` is false. Failures are injected per call with
 * [[failNext]]; [[answer]] overrides a whole result (to exercise the runner's checks). Every call
 * is recorded.
 */
class FakeEmbedder(
    dimension: Int = 4,
    maxBatchSize: Int = 16,
    maxInputChars: Int = 50000,
    literal: Map[String, Vector[Float]] = Map.empty,
    reportTokens: Boolean = true
) extends Embedder {

  val descriptor: EmbeddingModelDescriptor = FakeEmbedder.descriptor(
    dimension,
    maxBatchSize,
    maxInputChars
  )

  /** Every call: the texts and the purpose. */
  val calls: mutable.ArrayBuffer[(Vector[String], EmbedPurpose)] = mutable.ArrayBuffer.empty

  private val failures = mutable.Queue.empty[EmbedError]
  private val answers = mutable.Queue.empty[Vector[String] => EmbedResult]

  /** The next `times` calls fail with `e`. */
  def failNext(e: EmbedError, times: Int = 1): Unit = (1 to times).foreach(_ => failures += e)

  /** The next call answers `f(texts)` instead of the computed result. */
  def answer(f: Vector[String] => EmbedResult): Unit = answers += f

  def embed(texts: Vector[String], purpose: EmbedPurpose): Either[EmbedError, EmbedResult] = {
    calls += texts -> purpose
    if (failures.nonEmpty) Left(failures.dequeue())
    else if (answers.nonEmpty) Right(answers.dequeue()(texts))
    else if (texts.size > descriptor.maxBatchSize)
      Left(EmbedError("BATCH_TOO_LARGE", s"${texts.size} > ${descriptor.maxBatchSize}", false))
    else
      Right(
        EmbedResult(
          texts.map(t => literal.getOrElse(t, FakeEmbedder.vectorOf(t, dimension))),
          Option.when(reportTokens)(texts.map(_.split("\\s+").count(_.nonEmpty).toLong).sum),
          texts.map(t => EmbeddingChecks.codePoints(t).toLong).sum
        )
      )
  }

  /** Number of provider calls so far. */
  def callCount: Int = calls.size
}

object FakeEmbedder {

  val ModelId: String = "fake-hash-embedding-v1"

  def descriptor(
      dimension: Int = 4,
      maxBatchSize: Int = 16,
      maxInputChars: Int = 50000
  ): EmbeddingModelDescriptor =
    EmbeddingModelDescriptor(
      EmbeddingProvider.OfflineTest,
      ModelId,
      dimension,
      Normalization.L2Client,
      EmbeddingModelDescriptor.Cosine,
      maxBatchSize,
      maxInputChars,
      InputTransform.Identity
    )

  /** The deterministic unit vector of `text` (never all zero: a zero hash prefix gets e1). */
  def vectorOf(text: String, dimension: Int): Vector[Float] = {
    val bytes = IdEncoding
      .sha256Hex(text.getBytes("UTF-8"))
      .grouped(2)
      .map(h => Integer.parseInt(h, 16).toByte.toDouble)
      .toVector
    val raw = Vector.tabulate(dimension)(i => bytes(i % bytes.size))
    val norm = math.sqrt(raw.map(x => x * x).sum)
    if (norm == 0.0) Vector.tabulate(dimension)(i => if (i == 0) 1f else 0f)
    else raw.map(x => (x / norm).toFloat)
  }

  /** L2-normalizes `v` (test helper for literal vectors). */
  def unit(v: Vector[Float]): Vector[Float] = {
    val n = math.sqrt(v.map(f => f.toDouble * f.toDouble).sum)
    v.map(f => (f / n).toFloat)
  }
}
