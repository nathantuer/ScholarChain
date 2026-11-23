# Agent report S7-0R (storage-engineer), verbatim

```text
STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: S7-0R: amend modules/storage/STORAGE.md (Markdown only) to cite the AWS facts verified under decision O8 (aws-docs-verification.md V1-V10 and Maven), apply the corrections those facts require, and update §8 dependencies and the §11 cost plan. No sbt, no AWS calls, no Git writes.

FILES CREATED: none
FILES MODIFIED: modules/storage/STORAGE.md (rewritten in full: about 900 lines became 1,293)

COMMANDS RUN:
- awk/python3 line-length and `[U]` count on STORAGE.md before editing: exit 0. 108 lines were over 100 characters and there were 45 `[U]` marks.
- grep on project/Versions.scala and build.sbt, plus sed of core Json.scala, to confirm the Hadoop ledger entries and `Json.canonicalLine`: exit 0.
- python3 -I check after editing: exit 0. Output: no line over 100 characters, no trailing whitespace. Counts were `U 37 V 133 Maven 8`. The `[U]` figure includes the tag's definition in §0 and the §14 heading.
- The same python3 check again after two small fixes: exit 0, printed "ok".
- git status --short (read-only): exit 0. Only `docs/agent-runs/phase-07/` and `modules/storage/STORAGE.md` are untracked.

TEST RESULTS: not run. The work order says Markdown only, no sbt. STORAGE.md matches no §8.1 relevance rule: rule 3 makes Markdown irrelevant and rule 2 does not list it, so the Stop hook should not need a rerun.

VALIDATION RESULTS:
- Every line is 100 characters or fewer and none has trailing whitespace (python check above).
- To meet the line limit, wide tables became lists. All § numbers are kept.
- Two wrong cross-references from S7-0 are fixed: the validator is §3.7 and the queries are §3.6.
- §0 is rewritten. It defines the tags `[V<n>]` and `[Maven]` (wording as the work order asks), `[U]` ("not stated in the documentation read" or not looked up) and `[P6]`.
- §14 now lists the facts that are still `[U]`.

Corrections applied:
- openCypher limits (V5): `LIMIT $limit` is removed. Every query now ends with a literal LIMIT. Q1 has fixed variants L ∈ {10, 25, 50, 100}, picked from a validated `ResultLimit`. Q3 keeps its hop variants. No query uses SKIP.
- `parameters` (V4): stated as a JSON-encoded string. The adapter builds a `ujson.Obj` and encodes it with core `Json.canonicalLine`.
- Loader `source` (V1): must be `s3://` or HTTPS, never `s3a://`, which confirms §2.5. New: because a source key acts as a prefix, I added a `SOURCE_PREFIX_NOT_UNIQUE` check before submitting.
- Other loader parameters (V1): `region` vs `s3BucketRegion`, a queue limit of 64, `parallelism` values, `mode` NEW vs AUTO, the same-Region rule, and the S3 gateway endpoint plus read/list-only role as prerequisites.
- Reload semantics (V1, V3): single values are replaced under TRUE, edge properties are always single, and data loaded before a failure persists. Reload of an existing `~id` beyond that is kept as `[U]` and is checked by `NeptuneIT`.
- Loader statuses (V2), §3.2: aligned with the documented list. `LOAD_FAILED_BECAUSE_DEPENDENCY_NOT_SATISFIED` is not retryable. `LOAD_S3_READ_ERROR` is retryable with at most 3 submissions. Unknown statuses fail. Error codes are copied into the report, the limits of 1,024 jobs and 10,000 error details are noted, and paging defaults are stated.
- S3 Vectors (V9): new buckets are ENHANCED; the design fits the CLASSIC limits (2 KB filterable, 40 KB total, 2 KB string value, 50 keys, key names up to 63 characters, 10 non-filterable keys per index, fixed at creation); `topK` limited to 1..100; `$startsWith` not used; the loader rejects in-run duplicate keys itself; cross-run re-puts are refused through ArtifactRegistry; same-run re-puts are `[U]` and checked by `S3VectorsIT`, with a `GetVectors` fallback; the `GetVectors` IAM permission is noted, and the error list is aligned.
- DynamoDB (V7): conditional writes use PutItem or UpdateItem only, never BatchWriteItem; `putIdempotent` uses `attribute_not_exists(pk)` plus `ReturnValuesOnConditionCheckFailure = ALL_OLD`, then a hash compare (drops S7-0's `ReturnValues = ALL_OLD` and its OR-condition); a 500 on a write is handled by the condition or by a strongly consistent read-back, counted in `ambiguousRetries`; retryable and non-retryable lists aligned; `UnrecognizedClientException` fails fast (a design choice); defaults 50 ms base delay and 60 s bound; key size limits of 2,048 and 1,024 bytes validated; every reader checks `expiresAt`.
- S3 (V8): 412 is a typed outcome and never retried; 409 (a delete raced the write) is retried up to 3 times and classified by HTTP status; keys limited to 1,024 UTF-8 bytes with no `.` or `..` segments, validated; SHA-256 is a supported checksum.
- Neptune network (V6): VPC-only, no public endpoints. IAM actions cited. `CancelQuery` added to the never-granted list.
- §8 dependencies: the four SDK artifacts at 2.46.8 and parquet-hadoop 1.16.0 cited `[Maven]`. Preferred Hadoop source: `hadoop-client-api` plus `hadoop-client-runtime` 3.4.2 (already in the build and ledger), Compile scope for storage. Fallback `hadoop-common` 3.4.2 with exclusions; build-engineer verifies by compiling.
- §11 cost plan: V10 prices as N. Virginia examples, every figure an estimate; Neptune 30-day free trial noted (eligibility unknown); forecast under $0.40 without the trial, about $0.02 with it; the Neptune step stays last and separately approved.

[U] RESOLVED: §2.3 SHA-256 [V8]; §2.4 412 and 409 [V8]; §3.1 loader queue limit, request, format, region, parallelism, updateSingleCardinalityProperties, queueRequest [V1]; §3.1 reload partially [V1][V3]; §3.2 status [V2]; §3.6 parameters [V4], id()/~id [V5]; §3.8 neptune-db actions [V6]; §4 400 KB [V7]; §4.3 TTL [V7]; §4.6 BatchWriteItem [V7]; §5.1 limits [V9] except vector key length; batch max 500 and topK [V9]; §7 400 KB [V7]; §8 artifacts [Maven]; §11 and §9 prices partly [V10]; §4 ReturnValues replaced [V7].

[U] REMAINING (§14, 19 items): Neptune reload beyond single cardinality and totalDuplicates on reload; LOAD_S3_READ_ERROR transience; $parameter in LIMIT/SKIP; openCypher query timeout; Neptune throttling exception name; neptune-db:connect; QueryLanguage condition values; UTF-8 BOM in Gremlin CSV; S3 SHA-256 header and encoding; S3 409 error code string; S3 503 SlowDown; S3 bucket-name rule; DynamoDB UpdateItem ConditionExpression semantics; TransactionConflictException; S3 Vectors key length; PutVectors on an existing key and in-request duplicates; OpenSearch minimum billing; several prices; SDK and library facts (apache-client, sso, ssooidc, sts at 2.46.8; whether the profile needs sso; parquet-hadoop's Hadoop classes against the shaded client jars).

ASSUMPTIONS: line rule applies to the whole file; LOAD_S3_READ_ERROR treated as transient per the work order; `Json.canonicalLine` for parameters; new storage-local reason codes (SOURCE_PREFIX_NOT_UNIQUE, INVALID_OBJECT_KEY, KEY_TOO_LONG, BOM_PRESENT, METADATA_KEY_TOO_LONG, QUERY_BOUND_EXCEEDED, UNKNOWN_LOAD_STATUS), no core change; three design changes for code-reviewer: `putIdempotent`, S3 Vectors cross-run refusal, Neptune source-prefix uniqueness check.

RISKS: verification from public pages, not the approved aws-docs tool; design-critical [U] items 1, 13, 16 only checked by unapproved RequiresAws tests; N. Virginia estimates and unknown Neptune trial eligibility; parquet-mr against the shaded Hadoop client unverified until build-engineer compiles it.

MANUAL ACTION REQUIRED: the human decides whether an aws-docs-tool recheck is required, checks Neptune free-trial eligibility before any Neptune approval, and decides H7-1.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer review of modules/storage/STORAGE.md (Phase 7 design), then human acceptance before S7-1.
```

Orchestrator note: the report's "human acceptance before S7-1" is not a requirement of the Phase 7
work order (`prompt.md` authorizes implementation); a code-reviewer design review (R-D7) runs
before implementation instead. Some lists above are joined into paragraphs for length; the content
is unchanged.
