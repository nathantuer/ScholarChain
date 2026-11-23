# Phase 7 work order given to the orchestrator (verbatim, 2026-11-23)

Earlier in the same session, the human also set the AWS budget constraint quoted in
`decision-register.md` (B-25).

---

# ScholarChain — Phase 7 Overnight Autonomous Implementation

We are officially authorizing **Phase 7 LOCAL IMPLEMENTATION** of ScholarChain.

This is an **overnight execution assignment, not another planning-only exercise**.

My goal is to wake up with as much of Phase 7 implemented, tested, repaired, independently reviewed, and documented as possible.

You are the orchestrator. Coordinate the appropriate agents and continue working autonomously through all authorized local tasks.

**Do not stop after producing a plan. Do not stop after the first implementation pass.**

## 1. Read and verify project authority

Before implementing anything, read:

- The complete root `README.md`, especially Phase 7, lines approximately 1350–1433.
- The Phase 6 requirements and acceptance evidence.
- The Phase 8 boundary.
- `CLAUDE.md`, including ratified rule 10.
- `docs/agents.md`, including agent ownership, autonomy levels, review requirements, human gates, and Git authorship rules.
- Relevant agent definitions and work-order procedures.
- `docs/agent-runs/phase-06/human-gate.md`.
- `modules/spark/SPARK.md`, especially §8l.
- Phase 6 e301 export contracts, manifests, and load evidence.

The Phase 6 implementation and acceptance commits are `5354372` and `f4123d5`, respectively.

Phase 6 is human-accepted, with the final AWS bill pending.

Verify repository state before proceeding.

Follow the professor's actual requirements. Do not invent requirements or silently change project scope.

## 2. Absolute AWS budget restriction

**The entire ScholarChain project has a $25 TOTAL AWS spending ceiling.**

This includes all prior AWS spending, not $25 of additional funds.

Our latest estimated total is under $1, but this is **not a verified billing amount**.

During this overnight run:

- Do not create, deploy, load, modify, or delete AWS resources.
- Do not launch EMR, EC2, Neptune, OpenSearch, or other billable services.
- Do not execute Terraform apply or destroy.
- Do not make live AWS requests that could incur charges.
- Do not make paid LLM or embedding API calls.
- Do not run unbounded cloud jobs.
- Do not assume an AWS budget alert prevents spending.

Use local development, deterministic fixtures, mocks, fakes, and local tests.

You may consult current AWS documentation through approved documentation tools to verify service limits and APIs.

Record the $25 budget restriction in the appropriate Phase 7 decision register, subject to the project's ownership and file-writing rules.

Prepare a cost-conscious AWS integration plan for later human approval.

**No AWS deployment or live integration test is authorized tonight.**

## 3. Agent ownership and delegation

Respect the verified ownership map.

**storage-engineer**
- Owns `modules/storage/**`.
- Implements Phase 7 storage ports, adapters, loaders, and tests.
- Does not modify Terraform, runtime HTTP routes, or answer synthesis.

**domain-engineer**
- Owns shared contracts in `modules/core/**`.
- Handles required shared schema changes.
- Must preserve compatibility with Phase 6.

**infra-engineer**
- Owns `infra/terraform/**`.
- May prepare and validate local infrastructure definitions and plans within authorized boundaries.
- Must not apply, destroy, or modify live AWS resources.

**code-reviewer**
- Performs independent read-only review.
- Evaluates schema design, failure handling, evidence traceability, idempotency, and project compliance.

Use other authorized agents where the constitution requires them.

Only **one editing agent at a time**.

If an agent encounters a file outside its ownership, return a `BLOCKED-ON` handoff and delegate to the correct owner.

Follow all existing agentic work-order, review, repair, and evidence procedures.

Do not bypass guards or permissions.

## 4. Ordinary S3 implementation

Implement the required storage ports, adapters, and supporting contracts for:

- Raw data.
- Curated data.
- Graph data.
- Semantic context.
- Reports.
- Logs.

Include:

- Versioned object keys.
- Run manifests.
- Content hashes.
- Source references.
- Deterministic serialization and deserialization.
- Input validation.
- Appropriate retry and failure behavior.
- Idempotent operations.

Reuse the existing Phase 6 outputs and contracts.

Do not invent incompatible researcher IDs, publication IDs, or provenance structures.

## 5. Neptune implementation

Implement the Neptune storage layer and bulk-loading preparation.

Required node types:

- Researcher
- Work
- Venue
- Institution
- Topic
- Selected context nodes

Required relationships, as applicable to the implemented graph model:

- `AUTHORED`
- `COAUTHORED_WITH`
- `PUBLISHED_IN`
- `AFFILIATED_WITH`
- `HAS_TOPIC`
- `RESOLVES_TO`
- `DERIVED_FROM`
- `SUPPORTED_BY`

Coauthor edges must preserve:

- `jointPublicationCount`
- `firstCollaborationYear`
- `lastCollaborationYear`
- Selected time window.
- Evidence pointer.

Also implement:

- Bulk-loader manifests and appropriate import formats.
- Stable, idempotent identifiers.
- Researcher collaboration metrics needed for bounded runtime lookup.
- Parameterized openCypher query interfaces.
- Read-only runtime access design.
- Validation of edge endpoints.
- Supporting publication evidence validation.
- Repeatable loading without duplicate graph entities.

**Important Phase 6 handoff issue:**

AuthorMention vertices and `RESOLVES_TO` edges were deferred from Neptune exports in Phase 6.

Inspect the existing Parquet outputs and supporting evidence.

Determine whether those records should be included in the Phase 7 Neptune graph.

Document the options, tradeoffs, and your recommendation.

Do not silently authorize a major graph-scope expansion.

Continue implementing all unaffected Neptune functionality.

If a required relationship cannot be reconstructed from existing evidence, report the gap rather than fabricating data.

Also handle the Phase 6 `s3a://` versus AWS SDK `s3://` path translation correctly.

## 6. DynamoDB implementation

Implement the following required tables and corresponding storage interfaces:

1. `RunLedger`
2. `EntityLinkCache`
3. `QuerySession`
4. `EvidenceBundle`
5. `ArtifactRegistry`

Implement `ResearcherMetricCache` only if justified by documented access patterns.

For every table, specify:

- Partition key.
- Sort key where appropriate.
- Access patterns.
- Item structure.
- Conditional-write strategy.
- Idempotency behavior.
- TTL policy, only where data is genuinely disposable.
- Error handling.

Implement local fake-based tests for conditional writes, duplicate operations, and failure scenarios.

Avoid unnecessary scans and unjustified secondary indexes.

## 7. S3 Vectors implementation

Implement the vector bucket and index abstractions required for Phase 7.

The professor requires these five indexes:

1. `researcher-profile-v1`
2. `collaboration-community-v1`
3. `paper-abstract-v1`
4. `collaboration-path-v1`
5. `topic-institution-summary-v1`

Implement:

- Stable vector keys.
- Compact metadata.
- Metadata validation.
- Ordinary S3 references for long text and generated profiles.
- Metadata filters for researcher, year window, source, topic, institution, community, and document type where permitted by AWS limits.
- Batched writes.
- Retry handling for transient errors.
- Rejected-vector records.
- Duplicate-key handling.
- Index configuration and query abstractions.

Verify service limits using current AWS documentation when accessible.

**Do not generate embeddings or populate live S3 Vectors indexes tonight.**

Phase 8 handles embedding generation and index population.

Do not implement Phase 8 prematurely.

## 8. OpenSearch decision

OpenSearch is optional.

Given the $25 total budget, do not provision or implement an unnecessary OpenSearch tier.

Document why it is excluded unless the current architecture demonstrates a compelling requirement.

Do not introduce an undocumented second source of truth.

## 9. Local infrastructure preparation

Where appropriate, delegate infrastructure preparation to `infra-engineer`.

Prepare necessary local Terraform definitions and IAM/security design for the required storage services, while respecting Phase 12's infrastructure responsibilities.

Permitted:

- Terraform source development.
- Formatting.
- Static validation.
- Offline schema checks.
- Documentation of deployment dependencies.
- Preparation of future integration plans.

Not permitted:

- Terraform apply.
- Terraform destroy.
- AWS resource mutation.
- Paid resource provisioning.
- Unapproved live plans or operations.

Do not claim infrastructure is deployed merely because Terraform code exists.

## 10. Required testing

Implement and run all feasible local Phase 7 tests.

The README requires:

- Serialization and deserialization.
- Idempotent reload.
- Missing metadata.
- Malformed metadata.
- Duplicate vector keys.
- Neptune coauthor-edge endpoint validation.
- Neptune coauthor-edge evidence validation.
- DynamoDB conditional-write behavior.
- Local fakes or test containers where possible.
- Bounded AWS integration tests behind an explicit profile.

The AWS integration tests must be implemented or prepared where feasible, but **not executed tonight**.

Run:

` sbt -batch check `

Use the actual repository command syntax and remove any formatting artifacts before execution.

Also run the bounded **local** storage integration suite.

The orchestrator must independently run the required project checks before accepting an agent's `COMPLETE`.

If tests fail:

1. Diagnose the actual failure.
2. Delegate repairs to the appropriate owning agent.
3. Rerun affected tests.
4. Rerun the required overall checks.
5. Obtain independent review.
6. Repeat until passing or genuinely blocked.

Do not stop at the first failure.

Do not weaken tests merely to produce green results.

## 11. Required agentic evidence

Create the appropriate Phase 7 evidence under:

`docs/agent-runs/phase-07/`

Follow the repository's established evidence conventions.

Include, where applicable:

- `prompt.md`
- `agent-report.md`
- `review-report.md`
- `test-report.md`
- `repair-01.md` and subsequent repair records
- `human-gate.md`
- `commit.txt`
- Decision register and implementation work orders

Record actual commands, results, decisions, and limitations.

Do not fabricate agent reviews or test results.

Draft the human gate, but do not mark it accepted.

Do not invent a commit hash for uncommitted work.

## 12. Phase 7 acceptance gate

Evaluate the implementation against every professor-defined gate:

- Long text is not stuffed into vector metadata.
- Neptune graph identifiers match Spark output identifiers.
- `COAUTHORED_WITH` edges can be traced to supporting work evidence.
- DynamoDB keys support stated access patterns.
- Loaders are idempotent.
- AWS integration tests are bounded and separately enabled.
- The reviewer approves schema and failure-handling behavior.

For each gate, report:

- PASS
- PARTIAL
- BLOCKED
- NOT YET TESTED

Include supporting evidence.

Do not declare complete acceptance based only on local mocks.

## 13. Overnight autonomous execution policy

This is an explicit authorization to continue through **safe local engineering work** without requesting human confirmation for every routine step.

Work in this order:

1. Verify repository and requirements.
2. Prepare the Phase 7 implementation work order.
3. Delegate required shared-contract changes.
4. Implement S3 storage.
5. Implement Neptune storage.
6. Implement DynamoDB storage.
7. Implement S3 Vectors storage.
8. Prepare authorized infrastructure definitions.
9. Run local tests.
10. Delegate independent review.
11. Repair issues.
12. Rerun tests.
13. Complete documentation and evidence.
14. Prepare the morning handoff.

Adjust this order when dependencies justify it.

Do not stop after planning.

Do not stop after one agent completes.

Do not stop after one test suite passes.

Continue through all independent authorized tasks.

If a human-only decision is required, document it and continue other work that does not depend on that decision.

If a permission is denied, respect the denial. Do not bypass the guard or seek an alternative route to perform the prohibited action.

Do not modify unrelated project phases.

## 14. Git ownership

I am the sole Git author.

You and all agents are prohibited from:

- `git add`
- `git commit`
- `git push`
- `git tag`
- `git rebase`
- `git reset`
- `git cherry-pick`
- Rewriting history.
- Adding `Co-Authored-By` trailers.
- Claiming Git authorship.

Read-only Git inspection is permitted.

Leave all Phase 7 changes uncommitted for my review.

I will personally stage, commit, and push the accepted work.

## 15. Morning handoff report

When you have completed all feasible authorized work, provide a comprehensive report containing:

1. Exact Phase 7 requirements addressed.
2. What is fully implemented.
3. What is partially implemented.
4. What remains blocked.
5. Every created or modified file.
6. Storage schemas and access patterns.
7. Neptune loader and graph evidence.
8. DynamoDB table design and conditional writes.
9. S3 Vectors indexes, metadata, and validation.
10. Local test commands and actual pass/fail counts.
11. Independent reviewer findings.
12. Repairs performed.
13. Remaining AWS integration work.
14. Estimated AWS costs for future testing.
15. Remaining Phase 6 handoff decisions.
16. Human approvals needed.
17. Git working-tree status.
18. Suggested human-only commit procedure.
19. Exact remaining work before Phase 7 acceptance.

Clearly distinguish:

**LOCAL IMPLEMENTATION COMPLETE**

**AWS INTEGRATION PENDING**

**HUMAN ACCEPTANCE PENDING**

Do not misrepresent partial work as fully complete.

## 16. Final instruction

**Begin Phase 7 local implementation immediately.**

Delegate the work to the correct agents.

Continue through implementation, testing, review, repairs, and documentation without stopping unnecessarily.

Make substantial progress while I am away.

Do not perform AWS writes, paid operations, Git mutations, or human-only approvals.

By morning, I want the repository to be as close as reasonably possible to a locally completed, independently reviewed Phase 7 implementation, ready for my inspection and a separately approved bounded AWS integration run.

**Start now.**
