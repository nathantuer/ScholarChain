# Phase 8 decision register

## Human decisions

- **B-25 (carried, restated 2026-11-23).** $25 **total** project ceiling, now explicitly including
  AWS and external API spending (Anthropic, Voyage, other paid services), tracked separately and
  combined. Not a spending target. No paid operation is authorized by the Phase 8 authorization.
  Position at Phase 8 start: AWS about $0.50 or less spent or committed (Phase 7 record; not a
  verified bill; Phase 5 LLM calls went through Bedrock and are inside the AWS figure); Anthropic
  direct $0; Voyage $0.
- **P8-0. Scope report approved; local implementation authorized** (human, 2026-11-23,
  `prompt.md` §2). Not acceptance; not authorization for paid operations.
- **H8-1. Corpus size: APPROVED.** Use the existing bounded real-data corpus and generate all
  meaningful required documents; no fabricated vectors; the pipeline scales later without
  architectural change; the live-ingestion requirement is not complete until real ingestion and
  retrieval are demonstrated. Relies on Q1 below.
- **H8-2. Embedding model: APPROVED.** Titan Text Embeddings V2 primary, 1,024 dimensions if the
  documentation confirms it; configurable provider interface for the Voyage `voyage-4-lite`
  fallback (adapter in Phase 8 if it does not delay the required work, else a scoped follow-up).
  Facts to verify: model ID, Region availability, dimensions, normalization and similarity, API
  contract, quotas, pricing. No live Bedrock or Voyage requests. Offline deterministic embedder for
  tests only.
- **H8-3. Work queue: APPROVED** manifest-driven batch now, bounded, resumable, idempotent, with a
  queue abstraction for later SQS. Experiment C (SQS-backed elastic workers) remains outstanding.
- **H8-4. Content scope: APPROVED A and B.** Researcher profiles (headline and time-window),
  communities, paths, representative publications (compact paper summaries), topics, institutions;
  deterministic versioned templates; grounded content only; evidence and provenance kept.
  `INSTITUTION` subject-type extension approved on the conditions: existing stable IDs unchanged,
  contracts compatible, regression tests, documentation. No invented institution descriptions.
  OpenAlex abstract retrieval deferred unless essential and feasible. Neptune `TextChunk` stays
  deferred (graph-model issue documented). Chunking policy with stable chunk IDs. No Neptune
  graph-model expansion.
- **H8-5. AWS integration: NOT APPROVED YET.** No AWS or paid API calls, no deployment, no
  Terraform apply/destroy, no live ingestion or live suites. Local Terraform configuration and
  offline validation authorized. A separate AWS integration plan is to be prepared.

## Professor Q&A allowances (human-reported; source not in the repository)

The human states that the professor's published ScholarChain Q&A contains the items below. **The
Q&A text is not in the repository and the orchestrator has not seen it**, so these are recorded as
human-reported, not independently verified. The source (a link or a copy for
`docs/agent-runs/phase-08/`) is requested from the human before any report presents them as
verified.

- **Q1. Reduced S3 Vectors scale:** up to 10,000 vectors, or fewer when the bounded real-data
  subset yields fewer meaningful units. Conditions: meaningful legitimate records; report the
  actual count; explain generation; demonstrate functioning ingestion and retrieval; explain
  limitations; no filler, fabricated summaries or meaningless duplicates.
- **Q2. S3 Vectors fallback:** exact vector search over embeddings in ordinary S3 when AWS account
  restrictions prevent native S3 Vectors. Native implementation retained, one abstraction, modes
  clearly distinguished, never substituted silently when native is available, restriction and
  configuration documented.
- **Q3. Embedding fallback:** Voyage AI `voyage-4-lite` for students facing Bedrock embedding quota
  restrictions; Bedrock stays configurable; exact model ID, dimensions, configuration and version
  recorded; stored and query embeddings use the same model; indexes rebuilt on a model or dimension
  change; limitations and external API costs tracked.

## Orchestrator rulings

- **O1. Parallel design orders.** S8-0 and R8-0 write only Markdown that `sbt check` does not read
  (§8.1 rule 3: `STORAGE.md`, `modules/rag/RAG.md`), run no sbt, and start while the test marker
  is current (Phase 7 final check, hash `a5f21b1c…513b`, tree unchanged since `ae046ce`). Their
  stop hooks therefore find tests current and start no sbt. They run in parallel with each other
  and with the documentation-fetch agents (which write nothing in the repository). Every order
  that changes relevant files runs alone (`docs/agents.md` §8.3).
- **O2. Module boundary** for the approved plan: `phase8-common-rules.md` ("Module boundary").
  The module graph is unchanged (rag → storage → core).
- **O3. `DocumentType` values for chunk IDs.** `ch1:` takes a `DocumentType`; today's values do not
  cover community, path, topic or institution summaries. D8-1 adds the missing values, additively,
  under the same conditions as the approved `INSTITUTION` extension (existing IDs unchanged,
  regression tests, documentation). Recorded for the human's review; reversible before acceptance.
- **O4. S3 exact-search fallback (Q2).** No AWS restriction has been observed (no AWS call has been
  made). The native S3 Vectors path stays primary. The `VectorStore` port already isolates the
  store, so an exact-search adapter over S3 objects is a bounded follow-up, built only if storage
  work finishes early or a restriction is observed; never selected silently (explicit
  configuration mode).
- **O5. Documentation facts.** The `aws-docs` tool still cannot start (`uvx` absent). Under H7-5 the
  orchestrator uses read-only web-fetch agents for current public AWS and Voyage pages and archives
  the facts in `bedrock-titan-verification.md`; every fact is reverified before live use.
- **O6. Guard block (2026-11-23).** An orchestrator `python3` command that would have copied the
  human's prompt from the session transcript into `prompt.md` was blocked by the guard ("could
  write, move, or delete .claude/.last-test-run"; the transcript path contains `.claude`). Not
  retried; `prompt.md` was written with the Write tool instead.
- **O7. RAG.md open items O-1 to O-5 (routine; orchestrator, 2026-11-23).**
  - O-1 community minimum size: **5 in every window**, the Phase 6 `MinCommunitySize` (SPARK.md
    §8j), for consistency and to avoid low-information units (H8-1). Communities of 3-4 members get
    no document; they are counted in the corpus report.
  - O-2 community dominant topic: **gap kept.** A dominant-topic rule is a new metric definition
    that H8-4 did not approve; not emitted; recorded as a limitation.
  - O-3 institution content: as designed in RAG.md §1.5, only facts present in the data. If the
    dry run shows that `AFFILIATED_WITH` evidence does not join to `AUTHORED` mentions, the template
    drops the affiliated-works part and keeps only edge-backed facts; nothing is inferred.
  - O-4 provider facts: resolved by `bedrock-titan-verification.md` (Titan V2 ID, us-east-2,
    1,024 default, normalize default true, one text per call, 8,192 tokens / 50,000 characters,
    6,000 RPM). Titan price and any metric recommendation are not found; cosine is the project's
    design choice.
  - O-5 Voyage key: **environment-variable name only** in Phase 8; Secrets Manager support is a
    follow-up (no new dependency).
- **O9. R-D8 repair rulings (shared contract, both designs must match).**
  - Chunks (M1): a chunk's text is an **exact substring** of the parent text, `[startChar,
    endChar)` in **Unicode code points**; no prefix, no trimming; overlap allowed (ordinals strictly
    increasing, starts strictly increasing); `ChunkSpec` carries the chunk text; storage recomputes
    `ch1:` from that text and checks it equals the parent substring; the chunk document stores every
    `ch1:` input (`entityId`, `sourceVersion`, chunk `DocumentType`, `ordinal`, `textHash`), the
    offsets and `parentSummaryId`. The field name is `ordinal` (core naming).
  - Filters (M2): `SearchFilters` adds `subjectId`, list-valued `topicIds` and `institutionIds`
    (`$in`), and `sourceDataset` (on `sourceDatasets`); rag uses exactly these names.
  - Corpus fields (M3): one shared field list in §16.2; rag produces `sourceRefs` (`LoadFile.path`
    and `sha256` of every table read); paper `source` = the source type of the work's selected
    member record when the graph has it, else omitted and counted (no inference); rag's `origin`
    becomes the existing `templateVersion` distinction (dropped); the plan request and manifest
    header carry `corpusRunId`.
  - Cost (M4): `Embedder.embed` returns vectors plus `inputTokens` (when the provider reports it)
    and `inputChars`; the load report gets a `costAndObjects` section (S3 objects written by kind,
    manifest parts, report objects, vectors per index, embed calls, input tokens and characters,
    `PutVectors` calls and bytes, `getVectors`/query calls) and a cost estimate computed from
    configured unit prices that are labelled **assumptions** unless verified.
  - RunLedger (M5): option **(b)**: one ledger key per attempt (Phase 7 contract unchanged), steps
    `STEP#S3_VECTORS#BATCH#<nnnnn>` added as a new step kind with the existing state machine; resume
    reads earlier attempts' outcomes and re-checks with `getVectors`; no reopened header, no new
    run state; a run with failed (dead-lettered) units ends `FAILED` with `deadLettered` > 0 (m9).
  - Community minimum 5 (M6, O7). T7 compatibility (M7): keep `IndexSchema.subject` (primary
    subject) and add `subjects`; only defaulted trailing parameters on public case classes.
  - Sequencing (M8): B8-1 first (tree green), then D8-1, then S8-1 whose first step restores
    storage compilation; the orchestrator's next `sbt -batch check` is after S8-1.
  - Providers (m1, m2): Titan `maxBatchSize` = 1; Voyage vectors L2-normalised client-side, with
    normalization value `l2c` in the version string, and `in=voyage-rt` (document for corpus,
    query for queries); Titan `in=identity`.
  - Cuts (feasibility): no storage dry run (rag's only); no `LocalMirrorObjectStore` in storage
    (rag provides a local file object store for its dry run if needed); no batch splitting; the
    slot history check reads only the newest earlier manifest of the index binding.
  - Documents after the unchanged check (m6); S3_VECTORS registration before `loadRunIds` (m11);
    excerpts marked untrusted and not citable as metrics (m10).
- **O10. R-D8-2 (APPROVE) minor findings carried into implementation as conditions.**
  - MINOR-1: storage's `fetchText` verifies a chunk's parent (`ss1:` recomputed, `textHash`,
    substring) and returns `parentSummaryId`, `startChar`, `endChar`; rag relies on it.
  - MINOR-2: chunk offsets index `summary.text` **exactly as stored**; text is never normalized
    before cutting; rag asserts the stored text equals its NFC form (core hashes NFC) and rejects a
    non-NFC text for chunking with a counted reason.
  - MINOR-3: rag's `ingest` takes `--manifest`, `--verify`; `--confirm-run` names the graph run;
    `build-corpus` takes the store root and, when writing to S3, requires `--profile` and
    `--confirm-run` (never run in Phase 8).
  - MINOR-4: `sourceDatasets` per unit = the source types of the unit's own provenance
    `sourceRecordIds` when it has any; otherwise the producing run's datasets. Both documents state
    this meaning, and the corpus report counts the units that fell back to run-level values. The
    `sourceDataset` filter uses `$in` with one value, behaviour `[U]` until the live run.
  - MINOR-5: every T7-used storage symbol stays source-compatible (list in `review-R-D8-2.md`).
  - MINOR-6: the new `[U]` items are added to STORAGE.md §14.
  - NITs: fixed by their owners during implementation; NIT-8 build comment in B8-1.
- **O11. Repairs beyond the MAJORs.** After R-P8-2 (APPROVE) the orchestrator routed the
  pre-AWS-window minors to their owners (repair-03 infra, repair-04 storage, repair-05 rag) rather than
  leaving them for the window; the orchestrator check then failed (T8 counter invariant), repair-06
  fixed it, and R-P8-3 approved. Remaining NITs are listed for the owners before the AWS window.
- **Open for the human (not decided by the orchestrator):** H8-6 a run path for `RequiresAws`
  suites (build-engineer order; build.sbt:86 requires human approval); H8-7 keep or drop the
  Phase 7 loader role's grants on the production indexes (review N-MINOR-4) before any apply; H8-5
  the AWS window; the professor Q&A source; Phase 8 local acceptance.
## Closing decisions (human, 2026-11-24, verbatim where quoted)

- **H8-6 APPROVED:** "Implement the explicit, opt-in execution path for RequiresAws integration
  tests for Phases 7 and 8. Preserve all existing safety controls. Default local builds and sbt
  check must remain AWS-isolated. Do not execute any live AWS tests." (work order B8-2)
- **H8-7 APPROVED TO REMOVE:** "Remove the Phase 7 loader role's unnecessary write permissions on
  the five production vector indexes. Preserve the permissions required for legitimate Phase 7
  functionality and the dedicated Phase 8 ingestion role. Validate the Terraform configuration
  locally." (work order I8-2)
- **H8-5 DEFERRED:** "No AWS calls, Bedrock calls, Voyage API calls, Terraform plan, apply,
  destroy, or paid operations are authorized."
- **Professor Q&A:** "Keep the allowances documented as human-reported and not independently
  verified for now. I will provide the original source separately. Do not invent citations or claim
  individual instructor approval."
- **Private directory:** "Redact the private directory reference in STORAGE.md:43 and check the
  Phase 8 staging inventory for other unnecessary private paths." (work order S8-7)
- **Phase 8 acceptance:** "I approve the local implementation, conditional upon successful
  completion and validation of the authorized closing changes." Wording once the checks pass:
  "HUMAN ACCEPTED — LOCAL IMPLEMENTATION ONLY; AWS INTEGRATION AND LIVE INGESTION DEFERRED."
- **Acceptance recorded (orchestrator, 2026-11-24, after the conditions were met):** "HUMAN
  ACCEPTED — LOCAL IMPLEMENTATION ONLY; AWS INTEGRATION AND LIVE INGESTION DEFERRED." Conditions:
  closing changes done (B8-2, I8-2, I8-3, S8-7); final check exit 0, 2,258 passed,
  `cb160459…2814`; Terraform validated offline; R-C8 APPROVE (minors deferred to before the AWS
  window).
- Closing constraints: narrowly scoped changes only; focused tests and review; one final full
  `sbt -batch check` after all code changes; Terraform validated locally; no Git writes; no
  Phase 9.

- **O8. Design review and S8-0 length.** STORAGE.md §16 is about 364 lines (order: about 300);
  accepted. Both designs go to code-reviewer (R-D8) before implementation.
