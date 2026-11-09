# Phase 4 work order (verbatim, as given by the human on 2026-11-07)

We are now authorizing the ScholarChain Phase 4 implementation.

Phase 3 has been formally accepted and pushed to GitHub. The authoritative Phase 4 work order is the section of README.md titled "Phase 4: implement raw ingestion and Hadoop MapReduce."

Your previous Phase 4 orientation report and P4-1 through P4-9 decision register have been reviewed. The following implementation baseline is approved, subject to the repository's mandatory human approval and ratification gates.

## Objective

Complete as much of Phase 4 as possible in one sustained, well-managed execution effort, including prerequisite work, all seven Hadoop MapReduce jobs, integration, adversarial testing, independent review, debugging, and final verification.

Do not stop after completing only the first work package. Continue autonomously through subsequent authorized work whenever dependencies and project rules permit.

The objective is to produce a substantially complete, tested, review-ready Phase 4 implementation, not merely a scaffold or initial demonstration.

## Authoritative requirements

Read and follow CLAUDE.md, docs/agents.md, the relevant agent role definitions, CONTRACTS.md, and the complete README Phase 4 work order.

Preserve all seven required jobs:

1. DBLP record extraction with correct XML record boundaries.
2. External source normalization with versioned reject outputs.
3. Exact identifier extraction and join preparation.
4. Bounded researcher and work blocking.
5. Deterministic candidate feature construction producing MatchCandidate records.
6. Publication team, authorship, and coauthor pair extraction.
7. Partitioned graph export preparation.

Implement the required Hadoop counters, provenance, deterministic output, partitioning, compression, idempotent run paths, tests, and reporting.

The Phase 4 acceptance gate requires at least two actual Hadoop MapReduce jobs to execute, not local collection simulations.

Do not redefine, weaken, or omit any README requirement without identifying the issue and obtaining approval where required.

## Approved architectural direction

P4-1: Use additive, versioned pre-entity-resolution core records. Preserve existing accepted records and their meanings. Have domain-engineer propose and implement the necessary contracts, subject to the project's required human sign-off on new stable-ID formulas.

P4-2: Hadoop owns distributed blocking, bounded candidate generation, and deterministic preliminary features. Entity resolution owns later scoring, thresholds, and identity decisions. Shared normalization belongs in core. Any required agent ownership amendment must follow the factory-engineer ratification process.

P4-3: Do not integrate a new Semantic Scholar dataset or API. However, investigate supporting its identifier namespace through deterministic normalization without external retrieval. Preserve and report unsupported identifiers rather than silently discarding them. Escalate any unavoidable deviation from the README.

P4-4: Use committed samples and sufficiently rich synthetic adversarial fixtures for bounded local verification. Do not download large real datasets without approval. Do not misrepresent synthetic fixture coverage as real-dataset validation.

P4-5: Preserve abstract availability through appropriately documented references to raw source data, respecting source permissions. Do not commit copyrighted abstract text. Avoid claiming a raw archive exists unless the implementation actually provides it.

P4-6: Use Hadoop FileSystem-compatible output paths with deterministic run and snapshot identifiers. Prepare for eventual S3 integration without provisioning AWS. Coordinate with infra-engineer to author the bounded EMR smoke-run script required by Phase 4, without executing it or creating infrastructure.

P4-7: Execute actual org.apache.hadoop.mapreduce jobs using the Hadoop local runner, including the framework's shuffle/sort where applicable. Validate the local runner early. Direct in-memory collection processing does not satisfy the gate.

P4-8: Use canonical core-compatible JSON Lines for curated outputs, with documented compression, partitioning, and downstream Spark compatibility.

P4-9: Preserve complete unordered pair expansion for bounded author teams, with deterministic ordering, configurable oversize-team detection, and visible counters. Do not silently drop pairs. For pathological blocking groups, use a deterministic, documented, measurable policy and report any candidate loss.

## Execution approach

Operate as the Phase 4 orchestrator.

Use specialized agents according to the repository's ownership rules. Prefer sequential agent execution when concurrent execution risks build collisions, hook interference, or conflicting file changes.

Organize the work into substantial packages:

A. Prerequisites: relevant Phase 3 follow-ups, build integration, local Hadoop runner verification, contracts, output layout, synthetic fixtures, and required agent workflow repairs.

B. Hadoop jobs 1 and 6: DBLP parsing, correct record boundaries, ordered author mentions, publication teams, authorship records, pair expansion, counters, and tests.

C. Hadoop jobs 2 and 3: selected-source normalization, exact identifier preparation, reject handling, provenance, and tests.

D. Hadoop jobs 4 and 5: bounded blocking, deterministic feature construction, MatchCandidate emission, and adversarial tests.

E. Hadoop job 7: graph export preparation, complete local pipeline integration, deterministic reruns, partition and output validation, and operational reporting.

F. Independent adversarial testing, code review, corrections, final verification, and Phase 4 acceptance evidence.

These packages are organizational guidance, not permission to omit requirements or bypass agent ownership rules.

## Autonomous work authorization

Within approved scope, you may:

- Create and modify Phase 4 implementation files.
- Dispatch appropriate specialized agents.
- Run local builds, tests, and bounded Hadoop jobs.
- Diagnose and fix compilation, runtime, schema, and test failures.
- Rerun verification after fixes.
- Add necessary tests and documentation.
- Address independent reviewer findings.
- Continue to the next authorized package without asking for routine permission.

Do not stop merely because a test fails. Investigate, fix, and retry where reasonable.

After each substantial work package, record progress and verification evidence under docs/agent-runs/phase-04/, following repository conventions.

Run the required independent verification after agent completion reports, including sbt -batch check where specified by the project instructions.

Maintain a clear distinction between implemented behavior, tested behavior, and unverified assumptions.

## Mandatory stop conditions

Stop and request human approval before:

- Ratifying constitutional or agent ownership amendments.
- Finalizing new stable-ID formulas when the project requires human sign-off.
- Changing previously accepted contract semantics.
- Making material architectural or scope changes outside the approved baseline.
- Downloading datasets beyond approved limits.
- Accessing, provisioning, or spending on AWS resources.
- Running destructive or irreversible operations.
- Staging, committing, or pushing Git changes.
- Waiving or weakening an acceptance gate.

If one workstream is blocked on a mandatory approval, complete other independent authorized work where safe and permitted. Then present the specific decision needed, your recommendation, and its consequences.

Do not repeatedly request approval for ordinary implementation details already covered by this authorization.

## Quality and completion requirements

Before reporting Phase 4 as ready for human acceptance:

- Implement all seven required jobs.
- Demonstrate at least two genuine Hadoop MapReduce jobs executing.
- Verify DBLP XML record boundaries.
- Test pair counts for teams of 1, 2, 3, and larger sizes.
- Verify counters, rejected records, and provenance.
- Verify deterministic logical output across repeated runs.
- Run the bounded local integrated pipeline.
- Run sbt -batch check and applicable additional tests.
- Obtain test-engineer adversarial verification.
- Obtain code-reviewer APPROVE with no unresolved blockers.
- Document the job graph, mapper/reducer key-value contracts, partition counts, counters, rejects, output paths, largest observed team, largest pair expansion, and largest blocking group.

If any requirement remains incomplete, report it explicitly rather than claiming full completion.

## Final deliverable

Produce a comprehensive Phase 4 report containing:

1. Completed work packages and files changed.
2. Implementation status of all seven jobs.
3. Tests executed and their actual results.
4. Evidence that real Hadoop MapReduce jobs ran.
5. Determinism and adversarial test results.
6. Independent code-review findings and disposition.
7. Remaining blockers, risks, and deferred items.
8. All human decisions still required.
9. Phase 4 acceptance checklist against the authoritative README.
10. Git working-tree status and recommended next steps.

Do not commit, push, or declare Phase 4 human-accepted.

Work continuously through the authorized scope, following the project's mandatory gates. Stop only when a required human decision prevents further safe progress, or when the authorized work is complete.

Begin execution now.
