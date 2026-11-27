package scholarchain.core

import scholarchain.core.json.{ApiHashes, Json}
import scholarchain.core.model.*
import scholarchain.core.validation.{ApiValidators, Validation, ValidationError, Validator}
import scholarchain.core.validation.ApiValidators.given

/** Phase 10 API contracts (work order D10-1; CONTRACTS.md sections 5.18 and 7.4). */
class Phase10ContractSuite extends munit.FunSuite {
  import Phase10Samples.*

  private def errs[A: Validator](a: A): Vector[ValidationError] = Validation.errors(a)

  private def assertRejects[A: Validator](a: A, path: String, fragment: String)(using
      munit.Location
  ): Unit = {
    val es = errs(a)
    assert(
      es.exists(e => e.path == path && e.message.contains(fragment)),
      s"expected an error at $path containing '$fragment', got: ${es.mkString("; ")}"
    )
  }

  private def assertValid[A: Validator](a: A)(using munit.Location): Unit =
    assertEquals(errs(a), Vector.empty)

  private def readFails(json: String, fragment: String)(using munit.Location): Unit = {
    val r = Json.parse[ApiQueryRequest](json)
    assert(r.left.exists(_.contains(fragment)), s"expected a read error with '$fragment', got $r")
  }

  // -----------------------------------------------------------------------------------------------
  // Enums.
  // -----------------------------------------------------------------------------------------------

  test("enums: ExecutionMode, JobState, TraceAvailability wire values; unknown values rejected") {
    assertEquals(ExecutionMode.values.toVector.map(_.wire), Vector("synchronous", "asynchronous"))
    assertEquals(
      JobState.values.toVector.map(s => s.wire -> s.terminal),
      Vector("QUEUED" -> false, "RUNNING" -> false, "SUCCEEDED" -> true, "FAILED" -> true)
    )
    assertEquals(
      TraceAvailability.values.toVector.map(_.wire),
      Vector("RECORDED", "NOT_APPLICABLE", "NOT_INSTRUMENTED")
    )
    assert(Json.parse[JobState]("\"CANCELLED\"").left.exists(_.contains("unknown JobState")))
    assert(Json.parse[ExecutionMode]("\"SYNCHRONOUS\"").isLeft)
    assert(Json.parse[TraceAvailability]("\"ESTIMATED\"").isLeft)
  }

  test("JobState.Allowed: exactly the documented changes; terminal states have none") {
    import JobState.*
    assertEquals(
      JobState.Allowed,
      Set(
        Queued -> Running,
        Running -> Running,
        Running -> Succeeded,
        Running -> Failed,
        Running -> Queued
      )
    )
    assert(JobState.Allowed.forall((from, _) => !from.terminal))
  }

  test("JobStages.All mirrors the rag stage names (RAG.md 13.10) in order") {
    assertEquals(
      JobStages.All,
      Vector(
        "plan",
        "resolve",
        "metrics",
        "paths",
        "communities",
        "semantic",
        "evidence",
        "synthesis",
        "verification",
        "audit"
      )
    )
  }

  // -----------------------------------------------------------------------------------------------
  // Query request: frozen form, client reading, hash.
  // -----------------------------------------------------------------------------------------------

  test(
    "frozen api-query-request.json: parse, validate, sample, exact canonical bytes, round trips"
  ) {
    val c = Contracts.apiRequest
    val frozen = Contracts.resource(Contracts.Dir + c.file)
    val parsed = Json.parseValidated[ApiQueryRequest](frozen)
    assertEquals(parsed, Right(c.sample))
    assertEquals(Json.canonical(c.sample), frozen)
    assertEquals(Json.parse[ApiQueryRequest](Json.compact(c.sample)), Right(c.sample))
    assertEquals(Json.parse[ApiQueryRequest](Json.canonicalLine(c.sample)), Right(c.sample))
    // Field sets are pinned here (the request is not in field-sets.json: no schemaVersion).
    val js = ujson.read(frozen).obj
    assertEquals(js.keys.toVector.sorted, ApiQueryRequest.TopLevelKeys.sorted)
    assertEquals(js("constraints").obj.keys.toVector.sorted, ApiQueryRequest.ConstraintKeys.sorted)
    assertEquals(js("analysis").obj.keys.toVector.sorted, ApiQueryRequest.AnalysisKeys.sorted)
    assertEquals(js("retrieval").obj.keys.toVector.sorted, ApiQueryRequest.RetrievalKeys.sorted)
    assertEquals(js("output").obj.keys.toVector.sorted, ApiQueryRequest.OutputKeys.sorted)
    assertEquals(
      c.sample.productElementNames.toVector.sorted,
      ApiQueryRequest.TopLevelKeys.sorted
    )
  }

  test("the README request example reads as written; mode defaults to synchronous; valid") {
    val r = Json.parseValidated[ApiQueryRequest](ReadmeRequestJson)
    assertEquals(r, Right(readmeRequest))
    assertEquals(readmeRequest.mode, ExecutionMode.Synchronous)
  }

  test("client reading: missing and null sections and fields read as empty; all keys written") {
    val minimal = ApiQueryRequest.of("Who coauthored with Josiah Carberry?")
    val forms = Vector(
      """{"question":"Who coauthored with Josiah Carberry?"}""",
      """{"question":"Who coauthored with Josiah Carberry?","constraints":null,"analysis":null,
        |"retrieval":null,"output":null,"mode":null}""".stripMargin,
      """{"mode":"synchronous","output":{},"retrieval":{},"analysis":{},
        |"constraints":{"topics":null,"yearFrom":null},
        |"question":"Who coauthored with Josiah Carberry?"}""".stripMargin
    )
    forms.foreach(f => assertEquals(Json.parse[ApiQueryRequest](f), Right(minimal), f))
    // One canonical form and one hash for every equivalent client form.
    val hashes =
      forms.map(f => ApiHashes.requestSha256(Json.parse[ApiQueryRequest](f).toOption.get))
    assertEquals(hashes.distinct.size, 1)
    val written = ujson.read(Json.compact(minimal)).obj
    assertEquals(written.keys.toSet, ApiQueryRequest.TopLevelKeys.toSet)
    assertEquals(written("constraints").obj.keys.toSet, ApiQueryRequest.ConstraintKeys.toSet)
    assertEquals(written("mode").str, "synchronous")
    assertValid(minimal)
  }

  test("client reading: unknown keys are rejected at every level (never silently discarded)") {
    readFails("""{"question":"q","constraint":{}}""", "unknown key 'constraint'")
    readFails("""{"question":"q","constraints":{"author":"x"}}""", "unknown key 'author'")
    readFails("""{"question":"q","analysis":{"rankBy":"CORENESS"}}""", "unknown key 'rankBy'")
    readFails("""{"question":"q","retrieval":{"hybrid":true}}""", "unknown key 'hybrid'")
    readFails("""{"question":"q","output":{"includeChainOfThought":true}}""", "unknown key")
  }

  test("client reading: duplicate keys are rejected at every level") {
    readFails("""{"question":"a","question":"b"}""", "duplicate key 'question'")
    readFails(
      """{"question":"q","constraints":{"yearFrom":2015,"yearFrom":2020}}""",
      "duplicate key 'yearFrom'"
    )
  }

  test("client reading: question required; types, metric and mode wire values enforced") {
    readFails("""{}""", "question: is required")
    readFails("""{"question":null}""", "question: is required")
    readFails("""{"question":7}""", "question: must be a string")
    readFails("""[]""", "must be a JSON object")
    readFails("""{"question":"q","constraints":[]}""", "constraints: must be a JSON object")
    readFails(
      """{"question":"q","constraints":{"yearFrom":"2015"}}""",
      "yearFrom: must be an integer"
    )
    readFails(
      """{"question":"q","constraints":{"yearFrom":2015.5}}""",
      "yearFrom: must be an integer"
    )
    readFails("""{"question":"q","constraints":{"topics":"ai"}}""", "topics: must be an array")
    readFails("""{"question":"q","constraints":{"topics":[1]}}""", "topics[0]: must be a string")
    readFails("""{"question":"q","analysis":{"includePaths":"yes"}}""", "must be a boolean")
    readFails("""{"question":"q","retrieval":{"graphLimit":1e12}}""", "must be an integer")
    readFails(
      """{"question":"q","analysis":{"rankingMetric":"H_INDEX"}}""",
      "unknown CollaborationMetric value 'H_INDEX'"
    )
    readFails("""{"question":"q","mode":"batch"}""", "unknown ExecutionMode value 'batch'")
  }

  test("request validation: question text rules and bound") {
    assertRejects(ApiQueryRequest.of("   "), "$.question", "must not be blank")
    assertRejects(ApiQueryRequest.of(" q"), "$.question", "leading or trailing whitespace")
    assertRejects(ApiQueryRequest.of("a\u0000b"), "$.question", "control characters")
    assertRejects(ApiQueryRequest.of("é"), "$.question", "NFC")
    assertValid(ApiQueryRequest.of("x" * ApiQueryRequest.MaxQuestionLength))
    assertRejects(
      ApiQueryRequest.of("x" * (ApiQueryRequest.MaxQuestionLength + 1)),
      "$.question",
      "at most 1000"
    )
  }

  test("request validation: years, lists and retrieval bounds") {
    val c = readmeRequest.constraints
    def withC(k: QueryConstraints) = readmeRequest.copy(constraints = k)
    def withR(k: RetrievalOptions) = readmeRequest.copy(retrieval = k)
    assertRejects(
      withC(c.copy(yearFrom = Some(2026), yearTo = Some(2015))),
      "$.constraints.yearFrom",
      "exceeds yearTo"
    )
    assertRejects(withC(c.copy(yearTo = Some(99))), "$.constraints.yearTo", "outside 1000..9999")
    assertValid(withC(c.copy(yearFrom = None)))
    assertRejects(
      withC(c.copy(topics = Vector.tabulate(11)(i => s"topic $i"))),
      "$.constraints.topics",
      "at most 10 entries"
    )
    assertRejects(withC(c.copy(venues = Vector(" "))), "$.constraints.venues[0]", "blank")
    assertRejects(
      withC(c.copy(institutions = Vector("x" * 201))),
      "$.constraints.institutions[0]",
      "at most 200"
    )
    assertRejects(withC(c.copy(topics = Vector("a", "a"))), "$.constraints.topics", "duplicates")
    val r = readmeRequest.retrieval
    assertRejects(withR(r.copy(graphLimit = Some(0))), "$.retrieval.graphLimit", "1..1000")
    assertRejects(withR(r.copy(vectorLimit = Some(1001))), "$.retrieval.vectorLimit", "1..1000")
    assertRejects(withR(r.copy(maxPathDepth = Some(11))), "$.retrieval.maxPathDepth", "1..10")
    assertValid(withR(RetrievalOptions(Some(1000), Some(1), Some(10))))
  }

  test("requestSha256: pinned values (recomputed independently with Python); mode is hashed") {
    // Python: json.dumps(sort_keys=True, separators=(',', ':'), ensure_ascii=False) of the frozen
    // api-query-request.json, then SHA-256 (and the same with "mode" = "synchronous").
    assertEquals(
      ApiHashes.requestSha256(asyncRequest),
      "8ee1b949fb15aa568456ab4ab44a90dcb33b26f417014ccd7a1783b830a0b969"
    )
    assertEquals(
      ApiHashes.requestSha256(readmeRequest),
      "c0f3c46447886f1b9b8c05454538ae16128734ade89ecff36d932ad00ee174eb"
    )
    // Key order and whitespace do not change the hash.
    val reordered = Json.parse[ApiQueryRequest](ReadmeRequestJson).toOption.get
    assertEquals(ApiHashes.requestSha256(reordered), ApiHashes.requestSha256(readmeRequest))
  }

  test("idempotencyKeySha256: pinned value; length-prefixed fields; invalid keys rejected") {
    // Python: sha256 of the section 3.1 string fields (tag, scope, key).
    assertEquals(
      idempotencyKeySha256,
      "08a6136f817ddb04f788372c739d40a6a9c66f8076ff982e189ae4f9bdf63eca"
    )
    assertNotEquals(
      ApiHashes.idempotencyKeySha256("ab", "c"),
      ApiHashes.idempotencyKeySha256("a", "bc")
    )
    assertNotEquals(
      ApiHashes.idempotencyKeySha256("caller-a", IdempotencyKey),
      ApiHashes.idempotencyKeySha256("caller-b", IdempotencyKey)
    )
    assert(ApiHashes.idempotencyKeySha256(CallerScope, "").isLeft)
    assert(ApiHashes.idempotencyKeySha256(CallerScope, "has space").isLeft)
    assert(ApiHashes.idempotencyKeySha256(CallerScope, "kéy").isLeft)
    assert(ApiHashes.idempotencyKeySha256(CallerScope, "k" * 256).isLeft)
    assert(ApiHashes.idempotencyKeySha256(CallerScope, "k" * 255).isRight)
    assert(ApiHashes.idempotencyKeySha256(" scope", "k").isLeft)
  }

  // -----------------------------------------------------------------------------------------------
  // Job records.
  // -----------------------------------------------------------------------------------------------

  test("jobs: every state sample is valid; the job ID is the run ID; qp1 recomputed") {
    Vector(queuedJob, runningJob, succeededJob, failedJob).foreach(j => assertValid(j))
    assertEquals(runningJob.jobId, runningJob.provenance.runId)
    assertEquals(
      jobQueryId,
      "qp1:71d9fc9e65b5d12122794137f07ce3619df5ac243c4c0643709d112b445fc8b8"
    )
    assertRejects(runningJob.copy(queryId = Samples.queryId), "$.queryId", "does not match")
    assertRejects(runningJob.copy(jobId = "job-01J"), "$.jobId", "")
    assertRejects(
      runningJob.copy(requestSha256 = "0" * 64),
      "$.requestSha256",
      "canonical line JSON"
    )
    val sync = readmeRequest
    assertRejects(
      runningJob.copy(request = sync, requestSha256 = ApiHashes.requestSha256(sync)),
      "$.request.mode",
      "only for an asynchronous request"
    )
    assertRejects(
      runningJob.copy(request = asyncRequest.copy(question = " q")),
      "$.request.question",
      "whitespace"
    )
  }

  test("jobs: lease is present exactly when RUNNING") {
    assertRejects(runningJob.copy(leaseOwner = None), "$.leaseOwner", "has a lease owner")
    assertRejects(runningJob.copy(leaseExpiresAt = None), "$.leaseExpiresAt", "lease expiry")
    assertRejects(
      runningJob.copy(leaseExpiresAt = Some("2026-09-14T18:00:12Z")),
      "$.leaseExpiresAt",
      "after updatedAt"
    )
    assertRejects(
      runningJob.copy(leaseExpiresAt = Some("2026-09-14 18:01")),
      "$.leaseExpiresAt",
      "ISO-8601"
    )
    Vector(queuedJob, succeededJob, failedJob).foreach { j =>
      assertRejects(j.copy(leaseOwner = Some("w")), "$.leaseOwner", "only a RUNNING job")
      assertRejects(
        j.copy(leaseExpiresAt = Some("2026-09-14T18:05:00Z")),
        "$.leaseExpiresAt",
        "only a RUNNING job"
      )
    }
  }

  test("jobs: answerId exactly when SUCCEEDED; error exactly when FAILED") {
    assertRejects(succeededJob.copy(answerId = None), "$.answerId", "names its answer")
    assertRejects(succeededJob.copy(answerId = Some(jobQueryId)), "$.answerId", "")
    Vector(queuedJob, runningJob, failedJob).foreach(j =>
      assertRejects(j.copy(answerId = Some(jobAnswerId)), "$.answerId", "only a SUCCEEDED job")
    )
    assertRejects(failedJob.copy(error = None), "$.error", "states its error")
    val e = failedJob.error.get
    Vector(queuedJob, runningJob, succeededJob).foreach(j =>
      assertRejects(j.copy(error = Some(e)), "$.error", "only a FAILED job")
    )
    assertRejects(failedJob.copy(error = Some(e.copy(code = "timeout"))), "$.error.code", "token")
    assertRejects(failedJob.copy(error = Some(e.copy(message = ""))), "$.error.message", "blank")
    assertRejects(
      failedJob.copy(error = Some(e.copy(message = "x" * 501))),
      "$.error.message",
      "at most 500"
    )
  }

  test("jobs: stage, attempts, times and version rules") {
    assertRejects(runningJob.copy(stage = Some("CLAIM_VERIFICATION")), "$.stage", "must be one of")
    assertRejects(queuedJob.copy(stage = Some("plan")), "$.stage", "QUEUED job has no stage")
    assertValid(runningJob.copy(stage = None))
    assertRejects(runningJob.copy(attempts = 0), "$.attempts", "claimed at least once")
    assertRejects(runningJob.copy(attempts = 4), "$.attempts", "0..3")
    assertRejects(queuedJob.copy(attempts = 3), "$.attempts", "below 3")
    assertValid(queuedJob.copy(attempts = 2))
    assertRejects(
      runningJob.copy(createdAt = "2026-09-14T18:00:13Z"),
      "$.updatedAt",
      "before createdAt"
    )
    assertRejects(runningJob.copy(version = 0L), "$.version", "at least 1")
    assertRejects(
      runningJob.copy(provenance =
        runningJob.provenance.copy(sourceRecordIds = Vector(jobAnswerId))
      ),
      "$.provenance.sourceRecordIds",
      "must contain"
    )
  }

  test("jobs: round trip; a missing key is a read error naming it") {
    Vector(queuedJob, runningJob, succeededJob, failedJob).foreach { j =>
      assertEquals(Json.parse[JobRecord](Json.compact(j)), Right(j))
      assertEquals(Json.parse[JobRecord](Json.canonicalLine(j)), Right(j))
    }
    val o = ujson.read(Json.compact(runningJob)).obj
    o.remove("leaseOwner")
    assert(Json.parse[JobRecord](ujson.write(o)).left.exists(_.contains("leaseOwner")))
  }

  // -----------------------------------------------------------------------------------------------
  // Job state changes.
  // -----------------------------------------------------------------------------------------------

  private val claimed: JobRecord = runningJob.copy(version = 2L, stage = None)

  test("jobUpdate: claim, progress, completion, failure and recovery are accepted") {
    assertEquals(ApiValidators.jobUpdate(queuedJob, claimed), Vector.empty)
    assertEquals(ApiValidators.jobUpdate(claimed, runningJob), Vector.empty)
    assertEquals(ApiValidators.jobUpdate(runningJob, succeededJob), Vector.empty)
    assertEquals(ApiValidators.jobUpdate(runningJob, failedJob), Vector.empty)
    val recovered = queuedJob.copy(updatedAt = "2026-09-14T18:01:12Z", attempts = 1, version = 4L)
    assertValid(recovered)
    assertEquals(ApiValidators.jobUpdate(runningJob, recovered), Vector.empty)
  }

  private def updateRejects(prev: JobRecord, next: JobRecord, path: String, fragment: String)(using
      munit.Location
  ): Unit = {
    val es = ApiValidators.jobUpdate(prev, next)
    assert(
      es.exists(e => e.path == path && e.message.contains(fragment)),
      s"expected an error at $path containing '$fragment', got: ${es.mkString("; ")}"
    )
  }

  test("jobUpdate: terminal states are final; disallowed changes rejected") {
    updateRejects(succeededJob, succeededJob.copy(version = 5L), "$.state", "is final")
    updateRejects(failedJob, runningJob.copy(version = 5L), "$.state", "is final")
    updateRejects(queuedJob, succeededJob.copy(version = 2L), "$.state", "not an allowed change")
    updateRejects(queuedJob, queuedJob.copy(version = 2L), "$.state", "not an allowed change")
  }

  test("jobUpdate: version, immutable fields, time order and attempts") {
    updateRejects(queuedJob, claimed.copy(version = 3L), "$.version", "must be 2")
    updateRejects(queuedJob, claimed.copy(createdAt = "2026-09-14T17:00:00Z"), "$.createdAt", "")
    updateRejects(queuedJob, claimed.copy(jobId = Samples.BatchRunId), "$.jobId", "immutable")
    updateRejects(
      queuedJob,
      claimed.copy(request = asyncRequest.copy(question = "Other?")),
      "$.request",
      "immutable"
    )
    updateRejects(queuedJob, claimed.copy(attempts = 2), "$.attempts", "increments attempts to 1")
    updateRejects(runningJob, succeededJob.copy(attempts = 2), "$.attempts", "only a claim")
    updateRejects(
      runningJob,
      succeededJob.copy(updatedAt = "2026-09-14T18:00:11Z"),
      "$.updatedAt",
      "before the replaced"
    )
  }

  test("jobUpdate: lease owner and expiry govern progress and recovery") {
    updateRejects(
      claimed,
      runningJob.copy(leaseOwner = Some("worker-placeholder-2")),
      "$.leaseOwner",
      "only the lease owner"
    )
    updateRejects(
      claimed,
      runningJob.copy(
        updatedAt = "2026-09-14T18:01:12Z",
        leaseExpiresAt = Some("2026-09-14T18:02:12Z")
      ),
      "$.updatedAt",
      "lease has expired"
    )
    val early = queuedJob.copy(updatedAt = "2026-09-14T18:01:00Z", attempts = 1, version = 4L)
    updateRejects(runningJob, early, "$.state", "the lease has not expired")
    val lastAttempt = runningJob.copy(attempts = JobRecord.MaxAttempts)
    val requeued = queuedJob.copy(
      updatedAt = "2026-09-14T18:01:12Z",
      attempts = JobRecord.MaxAttempts,
      version = 4L
    )
    updateRejects(lastAttempt, requeued, "$.state", JobRecord.AttemptsExhaustedCode)
    val exhausted = failedJob.copy(
      attempts = JobRecord.MaxAttempts,
      updatedAt = "2026-09-14T18:01:12Z",
      error = Some(
        JobError(JobRecord.AttemptsExhaustedCode, "The job exhausted its attempts.", false)
      )
    )
    assertValid(exhausted)
    assertEquals(ApiValidators.jobUpdate(lastAttempt, exhausted), Vector.empty)
  }

  // -----------------------------------------------------------------------------------------------
  // Idempotency records.
  // -----------------------------------------------------------------------------------------------

  test("idempotency: every outcome sample is valid; no raw key is stored") {
    Vector(asyncIdempotency, syncInProgress, syncAnswered, syncFailed).foreach(r => assertValid(r))
    assert(!Json.compact(asyncIdempotency).contains(IdempotencyKey))
    assert(!Json.compact(asyncIdempotency).contains(CallerScope))
  }

  test("idempotency: asynchronous outcome rules") {
    val a = asyncIdempotency
    assertRejects(a.copy(jobId = None), "$.jobId", "names its job")
    assertRejects(a.copy(jobId = Some(Samples.BatchRunId)), "$.jobId", "names its job")
    assertRejects(a.copy(httpStatus = Some(200)), "$.httpStatus", "is 202")
    assertRejects(a.copy(answerId = Some(jobAnswerId)), "$.answerId", "no answer")
    assertRejects(a.copy(errorCode = Some("X")), "$.errorCode", "no error code")
  }

  test("idempotency: synchronous outcome rules") {
    assertRejects(syncAnswered.copy(jobId = Some(jobId)), "$.jobId", "has no job")
    assertRejects(syncAnswered.copy(answerId = None), "$.answerId", "names its answer")
    assertRejects(syncAnswered.copy(errorCode = Some("X")), "$.errorCode", "no error code")
    assertRejects(syncFailed.copy(errorCode = None), "$.errorCode", "states its error code")
    assertRejects(syncFailed.copy(answerId = Some(jobAnswerId)), "$.answerId", "no answer")
    assertRejects(syncFailed.copy(errorCode = Some("timeout")), "$.errorCode", "token")
    assertRejects(syncInProgress.copy(answerId = Some(jobAnswerId)), "$.httpStatus", "in-progress")
    assertRejects(syncAnswered.copy(httpStatus = Some(302)), "$.httpStatus", "200 or 400..599")
  }

  test("idempotency: hashes, IDs, time and provenance") {
    val a = asyncIdempotency
    assertRejects(a.copy(keySha256 = IdempotencyKey), "$.keySha256", "64 lowercase hex")
    assertRejects(a.copy(requestSha256 = "ABC"), "$.requestSha256", "64 lowercase hex")
    assertRejects(a.copy(queryId = Samples.BatchRunId), "$.queryId", "")
    assertRejects(a.copy(createdAt = "yesterday"), "$.createdAt", "ISO-8601")
    assertRejects(
      a.copy(provenance = a.provenance.copy(sourceType = SourceType.Dblp)),
      "$.provenance.sourceType",
      "SCHOLARCHAIN"
    )
    assertRejects(
      a.copy(runId = Samples.BatchRunId, jobId = Some(Samples.BatchRunId)),
      "$.provenance.runId",
      "request run ID"
    )
  }

  // -----------------------------------------------------------------------------------------------
  // Execution trace.
  // -----------------------------------------------------------------------------------------------

  test("trace: the sample is valid and uses every availability marker") {
    assertValid(executionTrace)
    val t = executionTrace
    val marks = Vector(
      t.retrievalModes.availability,
      t.queryTemplateIds.availability,
      t.indexesQueried.availability,
      t.metadataFilters.availability,
      t.scoreComponents.availability,
      t.retryCounters.availability,
      t.cacheCounters.availability
    )
    assertEquals(marks.toSet, TraceAvailability.values.toSet)
  }

  test("trace: RECORDED carries values; NOT_APPLICABLE and NOT_INSTRUMENTED carry none") {
    val t = executionTrace
    assertRejects(
      t.copy(retrievalModes = Traced.recorded(Vector.empty)),
      "$.retrievalModes.values",
      "RECORDED item carries the observed values"
    )
    assertRejects(
      t.copy(indexesQueried = Traced(TraceAvailability.NotApplicable, Vector("vector-index"))),
      "$.indexesQueried.values",
      "NOT_APPLICABLE item carries no values"
    )
    assertRejects(
      t.copy(cacheCounters =
        Traced(TraceAvailability.NotInstrumented, Vector(CacheCounter("c", 1, 0)))
      ),
      "$.cacheCounters.values",
      "NOT_INSTRUMENTED item carries no values"
    )
  }

  test("trace: value rules (tokens, distinct, sorted counters, non-negative, finite)") {
    val t = executionTrace
    assertRejects(
      t.copy(retrievalModes = Traced.recorded(Vector("GRAPH", "GRAPH"))),
      "$.retrievalModes.values",
      "duplicates"
    )
    assertRejects(
      t.copy(queryTemplateIds = Traced.recorded(Vector(" t"))),
      "$.queryTemplateIds.values[0]",
      "whitespace"
    )
    assertRejects(
      t.copy(retryCounters =
        Traced.recorded(Vector(RetryCounter("vector-store", 0), RetryCounter("graph-store", 1)))
      ),
      "$.retryCounters.values[1]",
      "sorted and distinct"
    )
    assertRejects(
      t.copy(retryCounters = Traced.recorded(Vector(RetryCounter("graph-store", -1)))),
      "$.retryCounters.values[0].retries",
      "negative"
    )
    assertRejects(
      t.copy(cacheCounters = Traced.recorded(Vector(CacheCounter("plan-cache", 1, -2)))),
      "$.cacheCounters.values[0].misses",
      "negative"
    )
    assertRejects(
      t.copy(scoreComponents = Traced.recorded(Vector(ScoreComponent("similarity", Double.NaN)))),
      "$.scoreComponents.values[0].weight",
      "finite"
    )
    assertRejects(
      t.copy(metadataFilters = Traced.recorded(Vector(MetadataFilter("topic", "")))),
      "$.metadataFilters.values[0].value",
      "blank"
    )
    assertValid(
      t.copy(
        scoreComponents = Traced.recorded(
          Vector(ScoreComponent("graphProximity", 0.4), ScoreComponent("similarity", 0.6))
        ),
        cacheCounters = Traced.recorded(Vector(CacheCounter("plan-cache", 0, 1)))
      )
    )
    assertRejects(t.copy(runId = "run-1"), "$.runId", "")
    assertRejects(t.copy(queryId = jobAnswerId), "$.queryId", "")
  }

  test("trace: an unknown availability is rejected on read; round trip") {
    assertEquals(
      Json.parse[QueryExecutionTrace](Json.compact(executionTrace)),
      Right(executionTrace)
    )
    val o = ujson.read(Json.compact(executionTrace)).obj
    o("cacheCounters")("availability") = ujson.Str("ESTIMATED")
    assert(
      Json
        .parse[QueryExecutionTrace](ujson.write(o))
        .left
        .exists(_.contains("unknown TraceAvailability value 'ESTIMATED'"))
    )
  }

  // -----------------------------------------------------------------------------------------------
  // Evidence index.
  // -----------------------------------------------------------------------------------------------

  test("evidence index: valid sample; ID kinds, time and provenance rules") {
    val e = evidenceIndexEntry
    assertValid(e)
    assertRejects(e.copy(evidenceId = "ev-work-33"), "$.evidenceId", "")
    assertRejects(e.copy(bundleId = e.queryId), "$.bundleId", "")
    assertRejects(e.copy(queryId = e.bundleId), "$.queryId", "")
    assertRejects(e.copy(recordedAt = "2026-11-24"), "$.recordedAt", "ISO-8601")
    assertRejects(
      e.copy(provenance = e.provenance.copy(sourceRecordIds = Vector(e.queryId))),
      "$.provenance.sourceRecordIds",
      "must contain"
    )
  }

  test("evidence index against its bundle") {
    val e = evidenceIndexEntry
    val b = Samples.evidenceBundle
    assertEquals(ApiValidators.evidenceIndexAgainstBundle(e, b), Vector.empty)
    val other = Phase9Samples.rankingBundle
    val es = ApiValidators.evidenceIndexAgainstBundle(
      e.copy(evidenceId = Phase9Samples.rankingEvidence.evidenceId),
      b
    )
    assertEquals(es.map(_.path), Vector("$.evidenceId"))
    assertEquals(
      ApiValidators.evidenceIndexAgainstBundle(e, other).map(_.path),
      Vector("$.bundleId")
    )
  }
}
