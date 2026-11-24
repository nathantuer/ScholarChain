# Phase 8 human prompts (verbatim)

Two human messages define Phase 8. Both are reproduced exactly as received on 2026-11-23.

## 1. Scope request

# ScholarChain — Phase 8: Embeddings and S3 Vectors

We are officially preparing to begin ScholarChain Phase 8.

## 1. Current project status

Phase 7 has been human-accepted for its local implementation, manually committed, and pushed to GitHub.

**Phase 7 commit:** `ae046ce`

Phase 7 results:
- 2,045 tests passed, 0 failed.
- Independent code-review approval.
- Storage adapters, loaders, Terraform definitions, and local integration tests implemented.
- Live AWS integration testing deferred.
- No live AWS validation may be claimed.

The total AWS project budget remains **$25**, not $25 additional.

Our target is to complete as much required functionality as possible on November 23, 2026, leaving November 24 for final implementation, verification, and submission preparation.

## 2. First task — Verify the exact Phase 8 requirements

Before implementing anything, read:

- `README.md`, especially the complete Phase 8 section, its work order, and acceptance gate.
- `CLAUDE.md`.
- `docs/agents.md`.
- The relevant architecture and module contracts.
- `docs/agent-runs/phase-07/human-gate.md`.
- `docs/agent-runs/phase-07/decision-register.md`.
- `docs/agent-runs/phase-07/morning-handoff.md`.
- The Phase 7 storage documentation and integration interfaces.

Do not rely on assumptions or summaries when the authoritative repository files are available.

The README identifies Phase 8 as:

**Create embeddings and populate S3 Vectors.**

Verify the full requirements, including:

### Storage-engineer responsibilities

1. Implement a bounded embedding work queue using SQS or a manifest-driven batch design.
2. Implement vector write batches through the S3 Vectors API.
3. Store authoritative source text and generated profile documents in ordinary S3.
4. Store compact metadata including vector key, researcher/community ID, time window, topic/institution IDs, document type, source dataset, model version, text hash, and run ID.
5. Detect and skip unchanged content using text hashes and embedding model versions.
6. Record failures and retry counts in RunLedger.

### RAG-engineer responsibilities

1. Define deterministic templates for researcher profiles, community profiles, collaboration paths, and representative-paper summaries.
2. Define chunking policies for permitted abstracts and longer source text.
3. Define embedding model versioning.
4. Create retrieval smoke tests with known expected researcher, topic, or community neighbors.
5. Create a compact semantic-context format for the later synthesis agent.

### Required S3 Vectors indexes

- `researcher-profile-v1`
- `collaboration-community-v1`
- `paper-abstract-v1`
- `collaboration-path-v1`
- `topic-institution-summary-v1`

### Required ingestion and reporting

The README calls for a bounded AWS ingestion of at least 10,000 vectors, or an instructor-approved smaller corpus when the selected dataset does not produce 10,000 meaningful units.

Do not assume a smaller corpus is automatically approved.

Report:
- Throughput.
- Rejected records.
- Duplicate handling.
- Query latency samples.
- Index counts.
- Metadata schema.
- Embedding model version.
- Cost and object counts.

Clearly distinguish local measurements from live AWS measurements.

### Phase 8 acceptance gate

Verify every criterion:

1. The same vector key cannot silently refer to different text.
2. The embedding model version is stored.
3. Source text or generated profile content is retrievable through the vector result's ordinary S3 pointer.
4. Retrieval smoke tests pass.
5. Exact counts, shortest paths, components, and bridge metrics come from graph or metric stores, never vector similarity.
6. Cost and object counts are reported.

## 3. Identify existing functionality and gaps

Inspect the current repository and determine:

- Which Phase 8 components already exist.
- Which Phase 6 semantic summaries can be used directly.
- Which required document types lack usable source data.
- Whether the Phase 7 S3 Vectors adapter is ready for Phase 8 ingestion.
- Whether the existing storage interfaces support all five indexes.
- What embedding model and generation mechanism are available.
- Whether a manifest-driven batch is preferable to SQS under the $25 budget.
- Whether TextChunk needs to be added in Phase 8, as deferred from Phase 7.
- What must be completed before Phase 9 can consume semantic context.
- Which requirements need real AWS access.
- Which requirements depend on instructor approval.

Do not fabricate missing abstracts, researcher interests, institution summaries, collaboration paths, or evidence.

## 4. Prepare the Phase 8 implementation plan

Create a detailed plan covering:

- Work orders for storage-engineer and rag-engineer.
- Module and file ownership.
- Implementation sequence and dependencies.
- Embedding model selection and versioning.
- Content hashing and idempotency.
- Data provenance.
- Local tests and retrieval smoke tests.
- Independent code review.
- Repair loops.
- Human acceptance criteria.
- AWS integration and cost risks.
- A realistic minimum viable implementation that preserves the required functionality.

Use specialist agents in accordance with `docs/agents.md`.

Identify substantive decisions requiring human authorization. Routine implementation decisions should be resolved using the documented agent authority.

## 5. Required first response — STOP before implementation

Before making any Phase 8 code changes, report:

**A. Official Phase 8 scope**

Explain exactly what the README requires, with file and line references.

**B. Current repository readiness**

List what already exists and what is missing.

**C. Proposed implementation**

Explain the architecture, work orders, embedding model, storage strategy, and testing approach.

**D. Risks and limitations**

Identify source-data gaps, AWS requirements, cost risks, and potential README compliance issues.

**E. Human decisions**

Present only decisions that genuinely require human approval, with options, tradeoffs, and your recommendation.

**F. Execution plan**

Provide the order of work, estimated complexity, and expected deliverables.

**G. Phase 9 readiness**

Explain what Phase 8 must produce so the runtime collaboration-analysis agents can use semantic retrieval.

**STOP after presenting this report.**

Wait for my explicit confirmation that we agree on the Phase 8 scope and implementation plan.

Do not start implementation, delegate implementation work orders, or modify Phase 8 code before that confirmation.

## 6. Standing restrictions

These restrictions apply throughout Phase 8:

- Total AWS project budget: **$25**.
- No AWS API calls, deployments, paid resources, or Terraform apply/destroy without separate explicit human approval.
- No agent Git staging, commits, pushes, tags, or history mutations.
- Git commits and pushes remain human-only.
- No claim of successful AWS integration without actual test evidence.
- Do not mark Phase 8 human-accepted without my explicit authorization.
- Preserve the accepted Phase 7 implementation and document cross-phase changes.
- Do not include instructions intended to manipulate course grading agents.
- Do not silently weaken, omit, or redefine README requirements.
- Keep test results, costs, and limitations accurate.
- Avoid competing sbt runs and unnecessary agent watchdog collisions.

After I approve the scope and plan, you may proceed autonomously with authorized local implementation, tests, repairs, and independent reviews. Stop again for any substantive human decision or separate AWS authorization.

## 7. Final instruction

**Begin by reading the authoritative repository files and presenting the Phase 8 scope and implementation plan. Do not begin coding yet.**

We will review your report before authorizing Phase 8 implementation.

## 2. Implementation authorization

# ScholarChain — Phase 8 Implementation Authorization
## Embedding Generation, Semantic Retrieval, and S3 Vectors

I have reviewed your Phase 8 scope report and implementation proposal.

**I approve proceeding with Phase 8 local implementation now**, subject to the decisions and restrictions below.

This is implementation authorization, not final Phase 8 human acceptance and not authorization for paid cloud operations.

Our priority is to complete a working, tested, independently reviewed Phase 8 implementation as efficiently as possible while preserving the professor's requirements and the project's existing architecture.

Do not stop for routine implementation decisions. Continue through implementation, testing, repair, and independent review unless a genuine human authorization gate is encountered.

---

## 1. Current project state

Phase 7 has been human-accepted for local implementation, manually committed, and pushed to GitHub.

Accepted Phase 7 implementation commit:

`ae046ce`

Phase 7 evidence:
- 2,045 tests passed.
- Zero reported test failures.
- Independent review approval.
- S3, DynamoDB, Neptune, and S3 Vectors adapters implemented.
- Storage loaders and Terraform integration-test infrastructure implemented.
- Live AWS integration deferred.
- No live AWS validation has been claimed.

Preserve this accepted implementation and its documented decisions.

Read the authoritative repository sources before changing code:

- README.md, especially Phase 8 and its acceptance gate.
- CLAUDE.md.
- docs/agents.md.
- Core architecture and ownership contracts.
- STORAGE.md.
- SPARK.md.
- Phase 6 semantic-summary contracts and outputs.
- Phase 7 decision register, human gate, handoff, and deferred-review findings.
- The Phase 8 scope report you just presented.

Use actual repository content as authority. Do not assume that this prompt supersedes unrelated README requirements.

---

## 2. Professor's Q&A — Important requirements clarification

The professor's published ScholarChain Q&A includes conditional approvals that must be reflected in Phase 8 planning and evidence.

### 2.1 Reduced S3 Vectors ingestion scale

The professor approved ingesting up to 10,000 vectors, or fewer when the bounded real-data subset produces fewer meaningful units.

Conditions:
- Use meaningful, legitimate records from the real-data subset.
- Report the actual vector count.
- Explain how the vectors were generated.
- Demonstrate functioning ingestion and retrieval.
- Explain any limitations caused by reduced scale.
- Do not create filler, fabricated summaries, or meaningless duplicates to reach an arbitrary count.

This is a conditional scale allowance, not permission to omit S3 Vectors functionality.

Update H8-1 accordingly.

The current corpus is estimated to support approximately 2,760–7,100 meaningful vectors depending on the approved document-generation strategy. Verify actual counts rather than relying on estimates.

Document the relevant professor Q&A approval, its conditions, and the observed dataset limitations.

If the applicable Q&A evidence is not present in the repository, request the source before representing it as independently verified. The human has reviewed the published Q&A, but you must not invent citations or professor correspondence.

### 2.2 S3 Vectors fallback

The professor approved an exact-vector-search fallback using embeddings stored in ordinary S3 when AWS account restrictions prevent native S3 Vectors use.

Requirements:
- Retain the native S3 Vectors implementation.
- Keep storage and retrieval behind a consistent abstraction.
- Clearly distinguish native S3 Vectors, exact-search fallback, local fakes, emulators, and actual AWS testing.
- Do not silently substitute the fallback when native S3 Vectors is available.
- Document the restriction and configuration.

Do not implement an unnecessary fallback unless there is an actual restriction or the existing design can accommodate it efficiently.

### 2.3 Embedding model fallback

The professor has approved Voyage AI `voyage-4-lite` for students facing Bedrock embedding quota restrictions, with Bedrock remaining configurable.

Requirements:
- Record the exact model identifier and embedding dimensions.
- Record model configuration and version.
- Ensure stored vectors and query embeddings use the same model and configuration.
- Rebuild affected vector indexes when changing embedding models or dimensions.
- Document the fallback and its limitations.
- Track external API costs.

Treat the published approval as conditional on the applicable restrictions and requirements, not as authorization to incur paid API charges.

### 2.4 Budget

The overall project spending ceiling is **$25 TOTAL**, including AWS and external API expenses.

Track AWS, Anthropic, Voyage, and other paid services separately, plus their combined total.

The $25 ceiling is not a spending target.

No paid operations are authorized by this prompt.

### 2.5 Prioritize actual functionality

The professor emphasized that a working end-to-end AWS deployment is more important than unnecessarily large experiments.

Therefore:
- Prioritize correct implementation.
- Preserve meaningful evaluation.
- Avoid artificial scale.
- Keep all deviations and limitations explicit.
- Do not claim local testing demonstrates live AWS behavior.

---

## 3. Approved human decisions

### H8-1 — Corpus size

APPROVED: use the existing bounded real-data corpus and generate all meaningful required semantic documents.

The published professor Q&A conditionally permits fewer than 10,000 vectors.

Do not fabricate extra vectors.

Build the ingestion pipeline to scale beyond the current corpus so a larger legitimate dataset can be ingested later without architectural changes.

Do not mark the live-ingestion requirement complete until actual ingestion and retrieval have been demonstrated.

### H8-2 — Embedding model

APPROVED: implement Amazon Titan Text Embeddings V2 as the primary Bedrock embedding provider, using 1,024 dimensions if authoritative documentation confirms the configuration.

Also design a configurable provider interface capable of supporting the approved Voyage AI fallback.

Prefer implementing the Voyage adapter during Phase 8 if doing so does not materially delay the required local implementation. Otherwise, document it as a clearly scoped follow-up.

Verify:
- Exact Bedrock model identifier.
- Model availability in the intended AWS region.
- Output dimensions.
- Normalization and similarity settings.
- API request/response contracts.
- Relevant quotas.
- Pricing.

Do not assume Bedrock access is operational merely because an SDK dependency compiles.

No live Bedrock or Voyage requests are authorized.

Use a deterministic offline embedding implementation for local tests. Never present its output as genuine semantic-model embeddings.

### H8-3 — Work queue

APPROVED: manifest-driven batch processing now.

Use a bounded, resumable, idempotent design.

Preserve a queue abstraction suitable for later SQS integration.

The later Experiment C requirement for SQS-backed elastic embedding workers remains outstanding and must not be represented as completed.

Do not introduce paid infrastructure merely to implement the local queue.

### H8-4 — Content scope

APPROVED: Options A and B together.

Implement meaningful semantic documents for:
- Researcher profiles.
- Time-window researcher profiles.
- Collaboration communities.
- Collaboration paths.
- Representative publications.
- Topic summaries.
- Institution summaries.

Use deterministic rendering templates with versioned definitions.

All generated content must be grounded in real source records or previously computed graph metrics.

Preserve evidence IDs and provenance.

Approve the necessary INSTITUTION semantic-summary subject-type extension, subject to:
- Existing stable IDs remaining unchanged.
- Existing contracts remaining compatible.
- Appropriate regression tests.
- Documentation of the change.

Do not invent institution descriptions when supporting data is unavailable.

The README permits compact paper summaries in the paper-abstract index. Use that option when actual permitted abstracts are unavailable.

Additional OpenAlex abstract retrieval is deferred unless essential and feasible within the remaining time.

The Neptune TextChunk vertex remains deferred. Document the unresolved graph-model issue.

Implement chunking policies for permitted longer content, with stable chunk IDs where applicable.

Do not expand the Neptune graph model without a new substantive decision.

### H8-5 — AWS integration

NOT APPROVED YET.

Do not:
- Invoke AWS services.
- Invoke paid external APIs.
- Deploy infrastructure.
- Run Terraform apply or destroy.
- Create billable cloud resources.
- Start live ingestion.
- Run live integration suites.
- Spend money.

Local Terraform configuration and offline validation are authorized.

Prepare a separate AWS integration plan for later human review, including:
- Resources to create.
- Expected cost and remaining budget.
- Estimated runtime.
- Ingestion size.
- Region and model availability.
- IAM permissions.
- Cleanup procedure.
- Stop conditions.
- Phase 7 integration dependencies.
- What evidence will be collected.

No live activity may begin until separately approved.

---

## 4. Required Phase 8 implementation

### 4.1 Storage-engineer work

Implement the manifest-driven embedding ingestion pipeline.

Required behavior:

1. Build a bounded manifest of embedding work units.
2. Assign stable vector keys and document identifiers.
3. Store authoritative text and generated profiles in ordinary S3 through the existing storage abstractions.
4. Preserve content hashes and source references.
5. Implement bounded embedding batches.
6. Use the existing S3 Vectors adapter and VectorLoader where appropriate.
7. Skip unchanged content using text hash and embedding-model version.
8. Reject conflicting reuse of a vector key.
9. Detect malformed metadata before writing.
10. Handle duplicate work units deterministically.
11. Retry transient failures with bounded attempts and backoff.
12. Support resuming a partially completed run.
13. Record failed, rejected, skipped, retried, and completed units.
14. Record appropriate run state and counters in RunLedger.
15. Preserve idempotency across repeated runs.
16. Implement retrieval of source content through the ordinary S3 pointer.
17. Verify retrieved text against its expected hash.
18. Expose a typed retrieval interface for Phase 9.
19. Keep exact graph metrics separate from semantic similarity.
20. Preserve compatibility with the five required indexes.

Address the eight deferred Phase 7 review nits that were required before the first real AWS load, where applicable to this implementation.

Document any remaining nits that cannot be resolved locally.

### 4.2 RAG-engineer work

Implement the Phase 8 semantic corpus and embedding layer.

Required behavior:

1. Deterministic researcher-profile rendering.
2. Deterministic community-profile rendering.
3. Deterministic collaboration-path rendering.
4. Deterministic representative-paper rendering.
5. Deterministic topic-summary rendering.
6. Deterministic institution-summary rendering.
7. Time-window-aware researcher profiles.
8. Versioned rendering templates.
9. Chunking policies for permitted longer text.
10. Stable source references and evidence IDs.
11. Embedding provider interface.
12. Titan V2 embedding implementation.
13. Configurable model identifier and dimensions.
14. Offline deterministic test embedder.
15. Optional Voyage provider adapter if feasible.
16. Compact semantic-context output for Phase 9.
17. Retrieval smoke tests using known expected neighbors.
18. Tests ensuring unsupported facts are not invented.

Use existing Phase 6 semantic summaries where valid.

Avoid duplicating Phase 6 functionality unnecessarily.

Do not use LLM-generated guesses to fill gaps in missing abstracts, affiliations, community topics, or institution descriptions.

### 4.3 Required indexes

Implement and preserve all five:

- researcher-profile-v1
- collaboration-community-v1
- paper-abstract-v1
- collaboration-path-v1
- topic-institution-summary-v1

Use model-compatible dimensions and similarity settings.

Document:
- Key construction.
- Metadata schema.
- Filterable fields.
- Non-filterable fields.
- Source pointer format.
- Text hashing.
- Model version.
- Index migration behavior.

Do not assume an existing index can safely change its immutable configuration.

### 4.4 Phase 9 retrieval interface

Phase 8 must deliver a reusable typed retrieval layer that Phase 9 can consume.

It should support:
- Index selection.
- Query embeddings.
- Bounded result counts.
- Researcher filters.
- Community filters.
- Time-window filters.
- Topic and institution filters where supported.
- Document-type filters.
- Similarity scores.
- Source S3 pointers.
- Evidence IDs.
- Source-text retrieval.
- Model compatibility checks.

The semantic-context output must clearly identify descriptive context.

Vector similarity must never be used as proof of:
- Coauthorship edges.
- Publication counts.
- Shortest paths.
- Component membership.
- Exact bridge metrics.
- Exact collaboration statistics.

Those facts must come from deterministic graph or metric stores.

---

## 5. Terraform and infrastructure preparation

Authorize infra-engineer to prepare the required Terraform changes locally.

Include:
- S3 Vectors bucket.
- Five required vector indexes.
- Correct dimensions and similarity configuration.
- Appropriate metadata configuration.
- Least-privilege IAM for ingestion and retrieval.
- Embedding-provider permissions where applicable.
- Required storage dependencies.
- Documented cleanup instructions.

Run only offline checks and planning operations that do not require AWS credentials or API calls.

Do not claim that Terraform has been deployed.

Do not execute AWS-backed Terraform planning or provider refresh without separate approval.

Avoid unnecessary infrastructure expansion.

---

## 6. Tests and verification

Testing is a required part of implementation, not an optional final step.

### Local tests

Implement tests for:
- Serialization and deserialization.
- Corpus construction.
- Deterministic summary rendering.
- Source evidence preservation.
- Content hashing.
- Embedding model versioning.
- Vector key stability.
- Duplicate-key conflicts.
- Malformed metadata.
- Missing source references.
- Source pointer round trips.
- Text hash verification.
- Idempotent reruns.
- Unchanged-content skipping.
- Changed-content behavior.
- Stale embedding-model detection.
- Partial-run recovery.
- Retry limits.
- Failed-unit recording.
- RunLedger counters.
- Query embedding compatibility.
- Retrieval filtering.
- Retrieval result bounds.
- Expected semantic neighbors.
- Missing institution or abstract data.
- Cross-module integration.
- Separation of exact graph metrics from semantic context.

Use deterministic fixtures for offline tests.

Do not mistake deterministic test embeddings for production embeddings.

### Required verification

Run:

`sbt -batch check`

Also run any relevant bounded Phase 8 integration suites that do not invoke live cloud services.

Report:
- Exact test counts.
- Passed tests.
- Failed tests.
- Skipped tests.
- Tests not run because AWS access was withheld.
- Build exit code.
- Any flaky or environment-dependent behavior.

Do not report a test as passed unless it actually executed successfully.

### Independent review

After implementation:
1. Obtain an independent code-reviewer assessment.
2. Identify blocker, major, minor, and nit findings.
3. Repair blockers and majors.
4. Rerun relevant tests.
5. Obtain independent re-review.
6. Preserve all findings and repairs in Phase 8 evidence.

Do not self-certify independent approval.

---

## 7. Agent orchestration

Follow the approved work-order structure:

- S8-0 / R8-0: design additions.
- R-D8: independent design review.
- D8-1: approved INSTITUTION subject-type extension.
- B8-1: embedding SDK/build dependencies.
- S8-1: storage ingestion implementation.
- R8-1: RAG and embedding implementation.
- T8: cross-module integration testing.
- R-P8: independent implementation review and repairs.
- I8-1: local infrastructure definitions and validation.

Respect the ownership rules in docs/agents.md.

Use parallel agents when their work is genuinely independent and does not create conflicting file edits or builds.

Do not serialize every task unnecessarily.

Avoid competing sbt runs and watchdog collisions.

If an agent is blocked by a missing dependency, work on another independent task instead of waiting idly.

Do not create a new human gate for ordinary coding choices already covered by this authorization.

---

## 8. Time and efficiency expectations

The project deadline is approaching.

Prioritize completing a working, tested implementation over producing excessive planning documents.

The Phase 8 scope and plan have already been reviewed and approved in this message.

Do not repeat the entire planning process.

Start the approved work orders promptly.

Use the existing Phase 8 plan as the baseline and adjust only when repository evidence requires it.

Keep documentation sufficient for reproducibility, review, and the professor's agentic-workflow requirements, but avoid unnecessary prose expansion.

Prioritize:
1. Correct semantic corpus generation.
2. Real embedding-provider integration code.
3. Bounded and resumable vector ingestion.
4. Five-index support.
5. Retrieval and source-pointer verification.
6. Local tests and independent review.
7. Terraform preparation.
8. Evidence and handoff.

If a nonessential enhancement threatens completion, defer it explicitly rather than silently dropping a required acceptance criterion.

Do not fabricate a completion time or mark incomplete work as finished.

---

## 9. Required Phase 8 evidence

Maintain:

`docs/agent-runs/phase-08/`

Include the required agentic-workflow artifacts, including:

- prompt.md
- agent-report.md
- test-report.md
- review-report.md
- human-gate.md
- commit.txt
- decision-register.md
- progress ledger
- relevant repair reports
- final handoff

Use the repository's established conventions for exact filenames.

The human-gate document must remain pending until explicit human acceptance.

The commit record must not invent a commit hash.

Record:
- Implemented functionality.
- Exact index names.
- Actual corpus counts.
- Embedding-provider configuration.
- Model version and dimensions.
- Test results.
- Review findings.
- Known limitations.
- Deferred AWS validation.
- Remaining professor requirements.
- Expected AWS costs and cleanup steps.

Keep local evidence separate from live AWS evidence.

---

## 10. Human authorization boundaries

The following remain human-only:

- Git staging.
- Git commits.
- Git pushes.
- Git tags.
- Git history modifications.
- AWS deployments.
- Paid API invocations.
- Terraform apply/destroy.
- Final Phase 8 acceptance.
- Any substantive architecture change outside the approvals above.

Do not perform these actions.

Do not include instructions intended to influence or manipulate grading agents.

Do not conceal known limitations.

Do not alter accepted Phase 7 evidence to claim work that was never performed.

---

## 11. What I expect when you finish

Continue through authorized local implementation, testing, repairs, and independent review.

When Phase 8 is ready for human review, provide:

**A. Implementation summary**
- What was completed.
- Files and modules changed.
- Required indexes supported.
- Corpus counts and content types.

**B. Test results**
- Exact tests executed.
- Pass/fail counts.
- Exit codes.
- AWS tests deferred.

**C. Review results**
- Independent reviewer verdict.
- Findings.
- Repairs completed.
- Remaining issues.

**D. README compliance**
- Requirements satisfied locally.
- Requirements requiring AWS.
- Requirements deferred.
- Professor Q&A allowances applied.

**E. AWS integration proposal**
- Required resources.
- Cost estimate.
- Execution window.
- Cleanup plan.
- Budget impact.
- Human approvals needed.

**F. Human acceptance request**
- Any remaining substantive decisions.
- Whether the local implementation is ready for acceptance.
- Exact human-only Git commands, but do not execute them.

**G. Phase 9 handoff**
- Interfaces Phase 9 can consume.
- Missing dependencies.
- Remaining integration risks.

Do not mark Phase 8 accepted until I explicitly approve it.

---

## 12. Final instruction

**Begin Phase 8 implementation now.**

You already completed the scope review. Do not stop to ask me to reconfirm H8-1 through H8-4.

The decisions above are approved.

Work autonomously through authorized local implementation, testing, repairs, and independent review.

Only interrupt for a genuine blocking decision, a substantive scope change, or a separately required AWS authorization.

The goal is to deliver a working, reviewed Phase 8 local implementation as quickly as reasonably possible without compromising correctness or the professor's requirements.
