package scholarchain.storage.embedding

import munit.FunSuite
import scholarchain.storage.testkit.FakeEmbedder

/**
 * STORAGE.md section 16.1: descriptor, canonical version string, answer checks, offline refusal.
 */
class EmbeddingDescriptorSuite extends FunSuite {

  val titan: EmbeddingModelDescriptor = EmbeddingModelDescriptor(
    EmbeddingProvider.Bedrock,
    "amazon.titan-embed-text-v2:0",
    1024,
    Normalization.L2,
    "cosine",
    1,
    50000,
    InputTransform.Identity
  )

  val voyage: EmbeddingModelDescriptor = EmbeddingModelDescriptor(
    EmbeddingProvider.Voyage,
    "voyage-4-lite",
    1024,
    Normalization.L2Client,
    "cosine",
    1000,
    32000,
    InputTransform.VoyageRetrieval
  )

  test("version strings are stable literals (Titan 69 characters, R-D8-2 NIT-2; Voyage 55)") {
    assertEquals(
      titan.version,
      "emb1;bedrock;amazon.titan-embed-text-v2:0;d1024;l2;cosine;in=identity"
    )
    assertEquals(titan.version.length, 69)
    assertEquals(voyage.version, "emb1;voyage;voyage-4-lite;d1024;l2c;cosine;in=voyage-rt")
    assertEquals(voyage.version.length, 55)
    assertEquals(
      FakeEmbedder.descriptor().version,
      "emb1;offline-test;fake-hash-embedding-v1;d4;l2c;cosine;in=identity"
    )
  }

  test("every identity field changes the version; call limits do not") {
    val changed = Vector(
      titan.copy(provider = EmbeddingProvider.Voyage),
      titan.copy(modelId = "amazon.titan-embed-text-v2:1"),
      titan.copy(dimension = 512),
      titan.copy(normalization = Normalization.L2Client),
      titan.copy(inputTransform = InputTransform.VoyageRetrieval)
    )
    assertEquals((changed.map(_.version) :+ titan.version).distinct.size, 6)
    assertEquals(titan.copy(maxBatchSize = 7, maxInputChars = 9).version, titan.version)
  }

  test("validation: each failure code") {
    def codes(d: EmbeddingModelDescriptor) =
      EmbeddingModelDescriptor.errors(d).map(_.takeWhile(_ != ':'))
    assertEquals(codes(titan), Vector())
    assertEquals(codes(titan.copy(modelId = "bad id")), Vector("INVALID_MODEL_ID"))
    assertEquals(codes(titan.copy(dimension = 0)), Vector("INVALID_DIMENSION"))
    assertEquals(codes(titan.copy(dimension = 4097)), Vector("INVALID_DIMENSION"))
    assertEquals(codes(titan.copy(dimension = 4096)), Vector())
    assertEquals(codes(titan.copy(metric = "euclidean")), Vector("UNSUPPORTED_METRIC"))
    assertEquals(codes(titan.copy(maxBatchSize = 0)), Vector("INVALID_BATCH_SIZE"))
    assertEquals(codes(titan.copy(maxInputChars = 0)), Vector("INVALID_MAX_INPUT_CHARS"))
  }

  test("version length: 96 characters accepted, 97 refused MODEL_VERSION_TOO_LONG") {
    val fixed = titan.copy(modelId = "").version.length // modelId contributes its own length
    val at96 = titan.copy(modelId = "m" * (96 - fixed))
    val at97 = titan.copy(modelId = "m" * (97 - fixed))
    assertEquals(at96.version.length, 96)
    assertEquals(EmbeddingModelDescriptor.errors(at96), Vector())
    assertEquals(at97.version.length, 97)
    assertEquals(
      EmbeddingModelDescriptor.errors(at97),
      Vector("MODEL_VERSION_TOO_LONG: 97 characters > 96")
    )
  }

  test("descriptor JSON round trip; a stored version that differs is refused") {
    Vector(titan, voyage, FakeEmbedder.descriptor()).foreach { d =>
      assertEquals(EmbeddingModelDescriptor.fromJson(EmbeddingModelDescriptor.toJson(d)), Right(d))
    }
    val j = EmbeddingModelDescriptor.toJson(titan)
    j("version") = ujson.Str("emb1;other")
    assert(EmbeddingModelDescriptor.fromJson(j).isLeft)
    assert(EmbeddingModelDescriptor.fromJson(ujson.Obj("provider" -> "bedrock")).isLeft)
  }

  test("EmbedResult carries token and character counts (code points)") {
    val e = new FakeEmbedder()
    val r = e.embed(Vector("a b c", "😀 x"), EmbedPurpose.Document).toOption.get
    assertEquals(r.inputTokens, Some(5L))
    assertEquals(r.inputChars, 8L) // 5 + 3 code points (the emoji is one)
    val quiet = new FakeEmbedder(reportTokens = false)
    assertEquals(quiet.embed(Vector("a"), EmbedPurpose.Query).map(_.inputTokens), Right(None))
    assertEquals(quiet.calls.toVector, Vector(Vector("a") -> EmbedPurpose.Query))
  }

  test("answer checks: count, dimension, non-finite, normalization") {
    val d = FakeEmbedder.descriptor(dimension = 2)
    def chk(vs: Vector[Vector[Float]], texts: Int = 1) =
      EmbeddingChecks.check(d, Vector.fill(texts)("t"), EmbedResult(vs, None, 1L)).left.map(_.code)
    assertEquals(chk(Vector(Vector(1f, 0f))), Right(()))
    assertEquals(chk(Vector(Vector(1f, 0f)), texts = 2), Left("EMBEDDING_COUNT_MISMATCH"))
    assertEquals(chk(Vector(Vector(1f, 0f, 0f))), Left("DIMENSION_MISMATCH"))
    assertEquals(chk(Vector(Vector(Float.NaN, 0f))), Left("NON_FINITE_VALUE"))
    assertEquals(chk(Vector(Vector(1.01f, 0f))), Left("NOT_NORMALIZED"))
    assertEquals(chk(Vector(Vector(1.0009f, 0f))), Right(()))
    val raw = d.copy(normalization = Normalization.Unnormalized)
    assertEquals(
      EmbeddingChecks.check(raw, Vector("t"), EmbedResult(Vector(Vector(3f, 4f)), None, 1L)),
      Right(())
    )
  }

  test("the fake embedder is deterministic, unit length, and refused by every live path") {
    val e = new FakeEmbedder(dimension = 8)
    val a = e.embed(Vector("same"), EmbedPurpose.Document).toOption.get.vectors.head
    val b = e.embed(Vector("same"), EmbedPurpose.Document).toOption.get.vectors.head
    assertEquals(a, b)
    assertEquals(
      EmbeddingChecks.check(e.descriptor, Vector("same"), EmbedResult(Vector(a), None, 4L)),
      Right(())
    )
    assert(
      EmbeddingChecks
        .refuseOffline(e.descriptor)
        .left
        .exists(_.startsWith("OFFLINE_EMBEDDER_REFUSED"))
    )
    assertEquals(EmbeddingChecks.refuseOffline(titan), Right(()))
  }

  test("failure injection: failNext and answer") {
    val e = new FakeEmbedder()
    e.failNext(EmbedError("ThrottlingException", "slow", true), 2)
    assertEquals(e.embed(Vector("a"), EmbedPurpose.Document).left.map(_.retryable), Left(true))
    assertEquals(e.embed(Vector("a"), EmbedPurpose.Document).left.map(_.retryable), Left(true))
    assert(e.embed(Vector("a"), EmbedPurpose.Document).isRight)
    e.answer(_ => EmbedResult(Vector(), None, 0L))
    assertEquals(e.embed(Vector("a"), EmbedPurpose.Document).map(_.vectors), Right(Vector()))
    assertEquals(e.callCount, 4)
  }
}
