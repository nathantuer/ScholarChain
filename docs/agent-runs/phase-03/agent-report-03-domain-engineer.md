# Dispatch 03 report: domain-engineer (as returned; unverified until the orchestrator's §8.2 check)

STATUS: COMPLETE
OWNER: domain-engineer
WORK ORDER: Phase 3 dispatch 03 (work-order-domain-engineer-01.md). In modules/core/** only: immutable domain records, enums, stable-ID functions, pair canonicalization and consolidation, accumulating validation, uPickle codecs with frozen JSON contracts, a HOCON config loader, CONTRACTS.md, and MUnit tests, all following shared-contract.md S1-S5.

FILES CREATED:
- modules/core/CONTRACTS.md
- modules/core/src/main/resources/reference.conf
- modules/core/src/main/scala/scholarchain/core/ids/{IdEncoding,Namespaces,Pairs,RunIds,StableIds}.scala
- modules/core/src/main/scala/scholarchain/core/model/{Enums,Records,PairConsolidation}.scala
- modules/core/src/main/scala/scholarchain/core/validation/Validation.scala
- modules/core/src/main/scala/scholarchain/core/json/Json.scala
- modules/core/src/main/scala/scholarchain/core/config/ScholarChainConfig.scala
- modules/core/src/test/scala/scholarchain/core/{Samples,Contracts,ContractSuite,JsonSuite,StableIdSuite,PairSuite,ValidationSuite,ConfigSuite}.scala
- modules/core/src/test/resources/config/local-example.conf
- modules/core/src/test/resources/contracts/v1/*.json: 21 positive examples (provenance, author-mention, work-record, canonical-researcher, authorship-record, publication-team, coauthor-pair-candidate, coauthor-edge, researcher-metrics, venue, institution, topic, match-decision, graph-node, graph-edge, evidence-item, evidence-bundle, query-plan, answer-claim, answer-response, run-manifest)
- modules/core/src/test/resources/contracts/v1/negative/*.json: 7 (unknown-enum-value, unsupported-schema-version, missing-provenance, provenance-empty-source-record-ids, wrong-pair-order, inverted-collaboration-years, confidence-out-of-range)

FILES MODIFIED: none (existing .gitkeep files in modules/core untouched)

COMMANDS RUN:
- `sbt -batch "core/testOnly scholarchain.core.ProbeSuite"`, exit 0: a temporary uPickle probe suite, deleted afterwards. Observed: None is written as `null`; a missing Option key is a read error; a Long above 2^53 is written as a string; 1.0 is written as `1`; unknown keys are ignored.
- `sbt -batch core/compile` (3 times), exit 0.
- `sbt -batch "core/testOnly scholarchain.core.TmpGenSuite"`, exit 0: a temporary fixture generator, 0 validation errors for all 21 samples; deleted afterwards.
- `python3 -I .../scratchpad/xcheck.py` and `xcheck2.py`, exit 0: an independent hashlib recomputation of sr1, ce1, am1, wf1, the text hash, ch1 (with and without ordinal) and ge1. All matched the Scala output.
- `python3 -I .../scratchpad/neg.py <contracts dir>`, exit 0: wrote the negative fixtures.
- `sbt -batch "core/testOnly scholarchain.core.StableIdSuite"`, exit 1: the only failure was the frozen seeded run ID, a deliberate placeholder; the observed value was then frozen.
- `sbt -batch core/test`: a compile error (unused default parameter in ConfigSuite, fixed); then exit 1, 1 of 114 failing (a wrong HOCON expectation in a test, fixed); then exit 0, 114 passed.
- `sbt -batch core/scalafmtAll`, exit 0.
- `sbt -batch check`, exit 1: markTestRun found that relevant inputs changed after sbt loaded the build (81 files at load, 83 before tests, the new files under datasets/ from the concurrent dataset-engineer). Marker not written. Not a lock error.
- `sbt -batch check` (rerun), exit 0.

TEST RESULTS (`sbt -batch check`, exit 0): ConfigSuite 16, ContractSuite 30, ValidationSuite 22, JsonSuite 13, PairSuite 10, StableIdSuite 23 (all 0 failed, 0 ignored). `[info] Passed: Total 114, Failed 0, Errors 0, Passed 114`. `[info] markTestRun: wrote .claude/.last-test-run (inputs-sha256=c07a473587988260437ad7ec6f0c974020b8d19ea6d7da71530cde4b8d2e995f over 87 relevant files)`.

VALIDATION RESULTS: all writes under modules/core/**; no new libraries; each of the 21 frozen examples passes parse then validate, re-serialization to the exact frozen bytes, and a round trip; every negative fixture is rejected with the expected path or message; stable-ID values are frozen, and 7 match an independent Python recomputation; pair-order and time-window tests pass; config precedence and invalid-config tests pass without reading the real environment (injected Map, noSystem resolution).

RECORDS AND SCHEMA VERSIONS: all schemaVersion 1, supported set {1}. Provenance, AuthorMention, WorkRecord, CanonicalResearcher, AuthorshipRecord, PublicationTeam, CoauthorPairCandidate, CoauthorEdge, ResearcherMetrics, Venue, Institution, Topic, MatchDecision, GraphNode, GraphEdge, EvidenceItem, EvidenceBundle, QueryPlan, AnswerClaim, AnswerResponse, RunManifest. Unversioned components: SnapshotRef, ExternalId, QueryStep, RunInput. Provenance.schemaVersion must equal the enclosing record's. Departures documented in CONTRACTS.md §5: WorkRecord.source and GraphEdge.edgeType are enums; EvidenceItem.workId is optional; CoauthorEdge adds edgeId, window, policyVersion, workIdsComplete and supportingWorksRef; MatchDecision adds decisionId, rulesFired, modelVersion and decidedAt. Enums: SourceType (S1 values plus a core-only SCHOLARCHAIN), MatchOutcome, EvidenceType, CollaborationMetric, QueryOperation, VerificationStatus, GraphNodeType, GraphEdgeType, DocumentType, VenueType.

STABLE-ID FORMULAS (CONTRACTS.md §3; proposed, awaiting human sign-off):
- hash-v1 encoding: domain tag `scholarchain/<code><ver>`, then the fields; a string is a 4-byte big-endian length plus NFC UTF-8; an integer is its decimal string; an optional is 0x00, or 0x01 plus the value; a list is a 4-byte count plus string fields. JDK SHA-256, 64 lowercase hex, no truncation. Identifier inputs with surrounding whitespace are rejected, never trimmed. A version change alters the prefix and the tag; the validator rejects unsupported versions with "unsupported <Kind> ID version N ... (supported: 1)".
- Work: authoritative `w1:<doi|arxiv|dblp|openalex>:<normalized id>`, default precedence doi > arxiv > dblp > openalex; fallback `wf1:` + H(sourceType, sourceRecordId).
- Researcher: `r1:orcid:<ORCID>` with a valid MOD 11-2 check digit; otherwise `sr1:` + H(anchorKind, anchorValue), anchor chosen DBLP PID > OpenAlex A-ID > mention ID, smallest value in byte order within a kind (stability limits in CONTRACTS.md §3.6).
- Coauthor edge: `ce1:` + H(A, B, windowStart, windowEnd, policyVersion), with (A, B) canonical.
- Chunk or profile: `ch1:` + H(entityId, sourceVersion, documentType, opt ordinal, textHash), where textHash = sha256(NFC UTF-8 text).
- Graph edge: `ge1:` + H(edgeType, from, to, policyVersion, list(sourceEvidence)); undirected types use canonical endpoints; sourceEvidence is the sorted, deduplicated stable IDs of the records the edge is derived from (for COAUTHORED_WITH, the ce1 ID).
- Evidence: `ev1:` + H(evidenceType, sourceUri, opt workId, opt chunkId, opt graphPath); score, text and provenance excluded.
- Run: `run1:<UUID v4>`, with an injectable RunIdGenerator, stored with an immutable RunManifest.
- Also: am1, au1, md1, eb1, qp1, cl1, an1 (hashed); vn1, in1, tp1, each with an f1 fallback; ds1 = `ds1:<manifest key>:<snapshot>`.

PAIR CANONICALIZATION RULE: unsigned byte-wise UTF-8 order, locale-independent; canonical pair (smaller, larger); a self-pair is rejected; validation rejects a stored pair in the wrong order and never swaps it. Consolidation: work IDs unioned, sorted and deduplicated; count = number of distinct works; firstYear = minimum, lastYear = maximum; provenance merged by union, or the merge is rejected if the provenances are incompatible. Commutative, associative and idempotent, tested with shuffled generated inputs under a fixed seed.

CONFIGURATION: precedence is an environment variable (injected Map, mapped keys only) over the explicitly given file (ConfigSource File, Resource or Text) over reference.conf. reference.conf has only config-version=1, run-mode="local", log-level="INFO". 17 required keys: 3 buckets; graph window start and end, graph policy version; ER accept and review thresholds, ER policy version; bridge algorithm, sample fraction, top-k, seed; runtime answer model, embedding model, graph endpoint, vector index name. Mapping: `SCHOLARCHAIN_` + the key path after `scholarchain.`, uppercased, `.` and `-` replaced by `_` (for example `SCHOLARCHAIN_STORAGE_RAW_BUCKET`; full table in CONTRACTS.md §8). Rejected: unknown config-version, a missing key (the error names the key and its variable), an inverted window, thresholds outside [0, 1] or review > accept, bad bucket names or endpoints, and secret-like keys unless they end in -arn.

REPRESENTATIVE FROZEN JSON: `contracts/v1/provenance.json`, `coauthor-edge.json` and `answer-claim.json` (pasted verbatim in the hand-back; the files are the source of truth).

DOWNSTREAM MODULES AFFECTED: hadoop, entity-resolution, spark, storage, rag, services and tests (all may depend on core). These are new contracts, so nothing breaks. For dataset-engineer: schema notes should cite CONTRACTS.md §2 for identifier normalization; snapshot labels must match `^[A-Za-z0-9][A-Za-z0-9._:-]*$` and must not be "unresolved".

FORMULAS NEEDING HUMAN SIGN-OFF (CONTRACTS.md §10): (1) the hash-v1 encoding, NFC and whitespace rules, SHA-256 rendering and versioning policy; (2) every ID formula, especially the work namespace precedence and wf1 fallback, sr1 anchor selection and stability, the graph-edge source-evidence definition, the evidence ID exclusions, and UUID v4 run IDs; (3) namespace normalization, including dropping arXiv version suffixes; (4) byte-wise pair order, self-pair rejection and consolidation; (5) the snapshot label syntax, and snapshot = runId for derived records.

ASSUMPTIONS: integer schemaVersion 1; OpenAlex IDs limited to W, A, I, S, T; years 1000..9999; bridge and runtime keys are placeholders for Phases 6 and 9; COAUTHORED_WITH supportingWorkIds stored as a space-separated string in `Map[String,String]`; only CanonicalResearcher, WorkRecord and RunManifest are constrained on SCHOLARCHAIN provenance; a non-SUPPORTED claim or answer must state uncertainty.

RISKS: validation recomputes hashed IDs only where the inputs are in the record, otherwise syntax only; sr1 IDs change on cluster split or merge, or on DBLP PID reassignment (no lineage); the canonical JSON depends on ujson number formatting (the frozen-byte tests would catch a change); the marker hashed dataset-engineer's work in progress; the fixtures were generated from code and then frozen.

MANUAL ACTION REQUIRED: human sign-off on CONTRACTS.md §10. Nothing staged, committed or pushed.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: orchestrator `sbt -batch check` (§8.2), code-reviewer, human stable-ID sign-off.
