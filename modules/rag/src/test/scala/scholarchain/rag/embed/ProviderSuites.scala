package scholarchain.rag.embed

import java.nio.charset.StandardCharsets

import munit.FunSuite
import scholarchain.storage.embedding.*
import software.amazon.awssdk.core.exception.{ApiCallTimeoutException, SdkClientException}
import software.amazon.awssdk.services.bedrockruntime.model.*

/** RAG.md section 4: the three version strings; any field change gives a different string. */
class DescriptorSuite extends FunSuite {

  test("version strings (storage's one function) and validity") {
    assertEquals(
      Descriptors.TitanV2.version,
      "emb1;bedrock;amazon.titan-embed-text-v2:0;d1024;l2;cosine;in=identity"
    )
    assertEquals(Descriptors.TitanV2.version.length, 69)
    assertEquals(
      Descriptors.voyageLite().version,
      "emb1;voyage;voyage-4-lite;d1024;l2c;cosine;in=voyage-rt"
    )
    assertEquals(
      Descriptors.offline(64).version,
      "emb1;offline-test;hashed-tokens-v1;d64;l2;cosine;in=identity"
    )
    Seq(Descriptors.TitanV2, Descriptors.voyageLite(), Descriptors.offline(16)).foreach(d =>
      assertEquals(EmbeddingModelDescriptor.errors(d), Vector(), d.version)
    )
    assertEquals(Descriptors.TitanV2.maxBatchSize, 1)
  }

  test("any identity field change changes the version string") {
    val t = Descriptors.TitanV2
    val variants = Seq(
      t.copy(modelId = "amazon.titan-embed-text-v1"),
      t.copy(dimension = 512),
      t.copy(normalization = Normalization.L2Client),
      t.copy(inputTransform = InputTransform.VoyageRetrieval),
      t.copy(provider = EmbeddingProvider.Voyage)
    )
    variants.foreach(v => assertNotEquals(v.version, t.version))
    assertEquals(t.copy(maxBatchSize = 7).version, t.version) // call limits are not identity
  }
}

/** RAG.md sections 5.1, 5.2: Titan request/response through the seam; error classification. */
class TitanEmbedderSuite extends FunSuite {

  private def utf8(s: String) = s.getBytes(StandardCharsets.UTF_8)

  test("request bytes are the verified JSON shape") {
    assertEquals(
      new String(BedrockTitanEmbedder.requestBytes("Graph mining"), StandardCharsets.UTF_8),
      """{"inputText":"Graph mining","dimensions":1024,"normalize":true,"embeddingTypes":["float"]}"""
    )
  }

  test("response parsing: embedding and inputTextTokenCount; one call per text; counts") {
    val sent = scala.collection.mutable.ArrayBuffer.empty[String]
    val e = new BedrockTitanEmbedder(b => {
      sent += new String(b, StandardCharsets.UTF_8)
      Right(
        utf8(
          """{"embedding":[0.6,0.8],"inputTextTokenCount":3,"embeddingsByType":{"float":[0.6,0.8]}}"""
        )
      )
    })
    val r = e.embed(Vector("ab", "𝔸c"), EmbedPurpose.Document).toOption.get
    assertEquals(r.vectors, Vector(Vector(0.6f, 0.8f), Vector(0.6f, 0.8f)))
    assertEquals(r.inputTokens, Some(6L))
    assertEquals(r.inputChars, 4L) // code points: 2 + 2
    assertEquals(sent.size, 2)
  }

  test("unparseable responses are non-retryable") {
    val e = new BedrockTitanEmbedder(_ => Right(utf8("""{"embeddingsByType":{}}""")))
    val err = e.embed(Vector("x"), EmbedPurpose.Query).left.toOption.get
    assertEquals(err.code, "RESPONSE_UNPARSEABLE")
    assertEquals(err.retryable, false)
  }

  test("SDK exception classes map to retryable or final (seam tests against the SDK classes)") {
    def code(t: Throwable) = {
      val p = BedrockTitanEmbedder.classify(t)
      (p.code, ProviderErrors.retryable(p))
    }
    assertEquals(
      code(ThrottlingException.builder().statusCode(429).message("m").build()),
      ("ThrottlingException", true)
    )
    assertEquals(
      code(ModelNotReadyException.builder().statusCode(429).build()),
      ("ModelNotReadyException", true)
    )
    assertEquals(
      code(ServiceUnavailableException.builder().statusCode(503).build()),
      ("ServiceUnavailableException", true)
    )
    assertEquals(
      code(InternalServerException.builder().statusCode(500).build()),
      ("InternalServerException", true)
    )
    assertEquals(
      code(ModelTimeoutException.builder().statusCode(408).build()),
      ("ModelTimeoutException", true)
    )
    assertEquals(
      code(ValidationException.builder().statusCode(400).build()),
      ("ValidationException", false)
    )
    assertEquals(
      code(AccessDeniedException.builder().statusCode(403).build()),
      ("AccessDeniedException", false)
    )
    assertEquals(
      code(ResourceNotFoundException.builder().statusCode(404).build()),
      ("ResourceNotFoundException", false)
    )
    assertEquals(
      code(ServiceQuotaExceededException.builder().statusCode(400).build()),
      ("ServiceQuotaExceededException", false)
    )
    assertEquals(
      code(ModelErrorException.builder().statusCode(424).build()),
      ("ModelErrorException", false)
    )
    assertEquals(
      code(ApiCallTimeoutException.builder().message("t").build()),
      ("SDK_TIMEOUT", true)
    )
    assertEquals(code(SdkClientException.create("io")), ("IO_ERROR", true))
    // unknown codes by HTTP class
    assertEquals(ProviderErrors.retryable(ProviderError("X", Some(502), "")), true)
    assertEquals(ProviderErrors.retryable(ProviderError("X", Some(429), "")), true)
    assertEquals(ProviderErrors.retryable(ProviderError("X", Some(418), "")), false)
  }

  test("an error message carries code and HTTP status, never the request text") {
    val e = new BedrockTitanEmbedder(_ =>
      Left(
        BedrockTitanEmbedder.classify(
          ThrottlingException.builder().statusCode(429).message("secret text").build()
        )
      )
    )
    val err = e.embed(Vector("private query text"), EmbedPurpose.Query).left.toOption.get
    assertEquals(err.message, "ThrottlingException (HTTP 429): service error")
    assert(err.retryable)
  }
}

/** RAG.md section 5.3: Voyage request/response through the seam, normalisation, key handling. */
class VoyageEmbedderSuite extends FunSuite {

  private val Key = "test-placeholder-key-not-a-secret"

  private def embedder(
      reply: HttpReply,
      env: Map[String, String] = Map("VOYAGE_KEY_FOR_TEST" -> Key)
  ) = {
    val seen = scala.collection.mutable.ArrayBuffer.empty[(String, String)]
    val e = new VoyageEmbedder(
      (b, k) => { seen += new String(b, StandardCharsets.UTF_8) -> k; Right(reply) },
      "VOYAGE_KEY_FOR_TEST",
      env.get
    )
    (e, seen)
  }

  test("request JSON: input, model, input_type document/query, 1024 floats, truncation false") {
    assertEquals(
      ujson.write(VoyageEmbedder.requestJson(Vector("a", "b"), EmbedPurpose.Document)),
      """{"input":["a","b"],"model":"voyage-4-lite","input_type":"document","output_dimension":1024,"output_dtype":"float","truncation":false}"""
    )
    assertEquals(VoyageEmbedder.inputType(EmbedPurpose.Query), "query")
  }

  test(
    "response: ordered by index, L2-normalised client-side, usage tokens; the key is sent but never shown"
  ) {
    val (e, seen) = embedder(
      HttpReply(
        200,
        """{"data":[{"index":1,"embedding":[0,2]},{"index":0,"embedding":[3,4]}],"model":"voyage-4-lite","usage":{"total_tokens":7}}"""
      )
    )
    val r = e.embed(Vector("x", "y"), EmbedPurpose.Query).toOption.get
    assertEquals(r.vectors, Vector(Vector(0.6f, 0.8f), Vector(0f, 1f)))
    assertEquals(r.inputTokens, Some(7L))
    assertEquals(seen.head._2, Key)
    assert(seen.head._1.contains("\"input_type\":\"query\""))
    assert(!e.toString.contains(Key))
    assert(!e.descriptor.toString.contains(Key))
  }

  test("zero vector: EMBEDDING_INVALID, not retryable") {
    val (e, _) = embedder(
      HttpReply(200, """{"data":[{"index":0,"embedding":[0,0]}],"usage":{"total_tokens":1}}""")
    )
    val err = e.embed(Vector("x"), EmbedPurpose.Document).left.toOption.get
    assertEquals((err.code, err.retryable), ("EMBEDDING_INVALID", false))
  }

  test(
    "HTTP classification: 429 and 5xx retryable, other 4xx final; missing key refused without the value"
  ) {
    def err(status: Int) = embedder(HttpReply(status, "{}"))._1
      .embed(Vector("x"), EmbedPurpose.Document)
      .left
      .toOption
      .get
    assertEquals(err(429).retryable, true)
    assertEquals(err(503).retryable, true)
    assertEquals(err(400).retryable, false)
    assertEquals(err(401).retryable, false)
    val (noKey, seen) = embedder(HttpReply(200, "{}"), env = Map())
    val m = noKey.embed(Vector("x"), EmbedPurpose.Document).left.toOption.get
    assertEquals((m.code, m.retryable), ("API_KEY_MISSING", false))
    assert(seen.isEmpty)
    assert(!m.message.contains(Key))
  }
}

/** RAG.md section 5.4: the offline embedder (test-only, lexical). */
class OfflineEmbedderSuite extends FunSuite {

  test("deterministic, unit length, label offline-test; tokens and bigrams") {
    val e = new OfflineHashedEmbedder(16)
    val a = e.embed(Vector("Graph mining at scale"), EmbedPurpose.Document).toOption.get
    val b = e.embed(Vector("graph MINING at scale"), EmbedPurpose.Query).toOption.get
    assertEquals(a.vectors, b.vectors) // lowercased
    assertEquals(a.inputTokens, None)
    assertEqualsDouble(ProviderErrors.norm(a.vectors.head), 1.0, 1e-6)
    assertEquals(OfflineHashedEmbedder.features("A b, c"), Vector("a", "b", "c", "a b", "b c"))
    assertEquals(e.descriptor.provider, EmbeddingProvider.OfflineTest)
    assertEquals(
      EmbeddingChecks.check(
        e.descriptor,
        Vector("x y"),
        e.embed(Vector("x y"), EmbedPurpose.Document).toOption.get
      ),
      Right(())
    )
  }

  test("literal vector for one token (index and sign from SHA-256 of the feature)") {
    // sha256("alpha") = 8ed3f6ad685b959ead7022518e1af76cd816f8e8ec7ccdda1ed4018e8f2223f8:
    // first 4 bytes 0x8ed3f6ad = 2396255917; mod 16 = 13; byte 4 = 0x68, bit 0 = 0 -> sign +1.
    val v = OfflineHashedEmbedder.vector("alpha", 16).toOption.get
    assertEquals(v, Vector.tabulate(16)(i => if (i == 13) 1f else 0f))
  }

  test("empty text is a non-retryable error; live paths refuse the offline descriptor") {
    val err =
      new OfflineHashedEmbedder(8).embed(Vector(" ,. "), EmbedPurpose.Document).left.toOption.get
    assertEquals((err.code, err.retryable), ("EMBEDDING_INVALID", false))
    assert(EmbeddingChecks.refuseOffline(Descriptors.offline(8)).isLeft)
    assertEquals(EmbeddingChecks.refuseOffline(Descriptors.TitanV2), Right(()))
  }
}

/** Review R-P8 MAJOR-1, MINOR-5, NIT-9: error classes, the Voyage seam, the Titan token guard. */
class ProviderErrorClassSuite extends FunSuite {

  private def cls(t: Throwable): (String, String) = {
    val p = BedrockTitanEmbedder.classify(t)
    (p.code, ProviderErrors.toEmbedError(p).errorClass.wire)
  }

  test("Bedrock exceptions: authorization, missing resource, quota are FATAL") {
    assertEquals(
      cls(AccessDeniedException.builder().statusCode(403).build()),
      ("AccessDeniedException", "FATAL")
    )
    assertEquals(
      cls(ResourceNotFoundException.builder().statusCode(404).build()),
      ("ResourceNotFoundException", "FATAL")
    )
    assertEquals(
      cls(ServiceQuotaExceededException.builder().statusCode(400).build()),
      ("ServiceQuotaExceededException", "FATAL")
    )
  }

  test("Bedrock exceptions: throttling, 5xx and timeouts TRANSIENT; validation INVALID") {
    assertEquals(
      cls(ThrottlingException.builder().statusCode(429).build()),
      ("ThrottlingException", "TRANSIENT")
    )
    assertEquals(
      cls(ServiceUnavailableException.builder().statusCode(503).build()),
      ("ServiceUnavailableException", "TRANSIENT")
    )
    assertEquals(
      cls(InternalServerException.builder().statusCode(500).build()),
      ("InternalServerException", "TRANSIENT")
    )
    assertEquals(
      cls(ModelTimeoutException.builder().statusCode(408).build()),
      ("ModelTimeoutException", "TRANSIENT")
    )
    assertEquals(
      cls(ApiCallTimeoutException.builder().message("t").build()),
      ("SDK_TIMEOUT", "TRANSIENT")
    )
    assertEquals(cls(SdkClientException.create("io")), ("IO_ERROR", "TRANSIENT"))
    assertEquals(
      cls(ValidationException.builder().statusCode(400).message("Input is too long").build()),
      ("ValidationException", "INVALID")
    )
    assertEquals(
      cls(ModelErrorException.builder().statusCode(424).build()),
      ("ModelErrorException", "INVALID")
    )
  }

  test("N-MINOR-1: a credential-provider client error is FATAL; I/O and timeouts stay TRANSIENT") {
    val leak = "Unable to load credentials from any of the providers: profile private-name"
    // By message marker (storage's AwsErrors.CredentialMessageMarkers).
    val byMessage = SdkClientException.builder().message(leak).build()
    assertEquals(cls(byMessage), ("CREDENTIALS_UNAVAILABLE", "FATAL"))
    assertEquals(
      BedrockTitanEmbedder.classify(byMessage).message,
      "credential provider failure (not retried)"
    )
    // By stack frame of a credential provider class, without any marker in the message.
    val byFrame = SdkClientException.builder().message("opaque").build()
    byFrame.setStackTrace(
      Array(
        new StackTraceElement(
          "software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider",
          "resolveCredentials",
          "ProfileCredentialsProvider.java",
          1
        )
      )
    )
    assertEquals(cls(byFrame), ("CREDENTIALS_UNAVAILABLE", "FATAL"))
    // In the cause chain, under an I/O-looking wrapper: still FATAL (checked before I/O).
    val wrapped = SdkClientException
      .builder()
      .message("Unable to execute HTTP request")
      .cause(SdkClientException.builder().message("Token is expired").build())
      .build()
    assertEquals(cls(wrapped), ("CREDENTIALS_UNAVAILABLE", "FATAL"))
    // Genuine I/O and timeouts stay TRANSIENT.
    val io = SdkClientException
      .builder()
      .message("Unable to execute HTTP request: Connection reset")
      .cause(new java.net.SocketException("Connection reset"))
      .build()
    assertEquals(cls(io), ("IO_ERROR", "TRANSIENT"))
    assertEquals(
      cls(
        software.amazon.awssdk.core.exception.ApiCallAttemptTimeoutException
          .builder()
          .message("t")
          .build()
      ),
      ("SDK_TIMEOUT", "TRANSIENT")
    )
    // The embed path: FATAL EmbedError, fixed message, the exception text never copied.
    val e = new BedrockTitanEmbedder(_ => Left(BedrockTitanEmbedder.classify(byMessage)))
    val err = e.embed(Vector("x"), EmbedPurpose.Query).left.toOption.get
    assertEquals(err.errorClass, EmbedErrorClass.Fatal)
    assertEquals(err.safeCode, "CREDENTIALS_UNAVAILABLE")
    assert(!err.message.contains("private-name"), err.message)
  }

  test("unknown codes by HTTP status: 401, 403, 404 FATAL; 429, 408, 5xx TRANSIENT; else INVALID") {
    def c(s: Int) = ProviderErrors.classify(ProviderError("X", Some(s), "")).wire
    assertEquals(
      Vector(401, 403, 404, 429, 408, 500, 502, 400, 413, 418).map(c),
      Vector(
        "FATAL",
        "FATAL",
        "FATAL",
        "TRANSIENT",
        "TRANSIENT",
        "TRANSIENT",
        "TRANSIENT",
        "INVALID",
        "INVALID",
        "INVALID"
      )
    )
    assertEquals(ProviderErrors.classify(ProviderError("X", None, "")), EmbedErrorClass.Invalid)
  }

  test("the embed path: an authorization failure is a FATAL EmbedError with its code kept") {
    val e = new BedrockTitanEmbedder(_ =>
      Left(BedrockTitanEmbedder.classify(AccessDeniedException.builder().statusCode(403).build()))
    )
    val err = e.embed(Vector("x"), EmbedPurpose.Document).left.toOption.get
    assertEquals(err.errorClass, EmbedErrorClass.Fatal)
    assert(err.fatal && !err.retryable)
    assertEquals(err.safeCode, "AccessDeniedException")
    assertEquals(err.message, "AccessDeniedException (HTTP 403): service error")
  }

  test("Voyage: 401, 403, 404 and a missing key are FATAL; 400 INVALID; 429 TRANSIENT") {
    def err(status: Int, env: Map[String, String] = Map("K" -> "placeholder")) =
      new VoyageEmbedder((_, _) => Right(HttpReply(status, "{}")), "K", env.get)
        .embed(Vector("x"), EmbedPurpose.Document)
        .left
        .toOption
        .get
    assertEquals(
      Vector(401, 403, 404, 400, 429).map(s => err(s).errorClass.wire),
      Vector("FATAL", "FATAL", "FATAL", "INVALID", "TRANSIENT")
    )
    val missing = err(200, Map())
    assertEquals((missing.code, missing.errorClass), ("API_KEY_MISSING", EmbedErrorClass.Fatal))
  }

  test("MINOR-5: any non-fatal throwable of the Voyage seam maps to a fixed message") {
    val leak = "Bearer placeholder-not-a-secret"
    val p = VoyageEmbedder.classifyThrown(new IllegalStateException(leak))
    assertEquals(p, ProviderError("HTTP_CLIENT_ERROR", None, "HTTP client error"))
    assertEquals(
      VoyageEmbedder.classifyThrown(new java.io.IOException(leak)),
      ProviderError("IO_ERROR", None, "I/O error")
    )
    assertEquals(
      VoyageEmbedder.classifyThrown(new java.net.http.HttpTimeoutException(leak)),
      ProviderError("SDK_TIMEOUT", None, "HTTP timeout")
    )
    assert(!ProviderErrors.toEmbedError(p).message.contains("Bearer"))
  }

  test("NIT-9: the Titan token guard is a UTF-8 byte bound; over-bound text is never sent") {
    assertEquals(Descriptors.titanTokenGuard("a" * 8000), Right(()))
    assert(
      Descriptors.titanTokenGuard("a" * 8001).left.toOption.get.startsWith("TITAN_TOKEN_BOUND")
    )
    // 2,700 code points of a 3-byte character: under 8,000 characters, over the byte bound.
    assert(Descriptors.titanTokenGuard("€" * 2700).isLeft)
    var calls = 0
    val e = new BedrockTitanEmbedder(_ => { calls += 1; Left(ProviderError("X", None, "")) })
    val err = e.embed(Vector("€" * 2700), EmbedPurpose.Document).left.toOption.get
    assertEquals((err.code, err.errorClass), ("TITAN_TOKEN_BOUND", EmbedErrorClass.Invalid))
    assertEquals(calls, 0)
  }
}
