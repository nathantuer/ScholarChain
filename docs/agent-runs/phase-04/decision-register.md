# Phase 4 decision register (approved baseline, 2026-11-07)

Source: the orchestrator's P4-1 to P4-9 register, as approved with modifications in `prompt.md` ("Approved architectural direction"). The human's wording governs where it differs from the orchestrator's recommendation.

| ID | Approved direction (human wording, condensed) | Gate still required |
|---|---|---|
| P4-1 | Additive, versioned pre-entity-resolution `core` records; existing accepted records and meanings preserved; domain-engineer proposes and implements | Human sign-off of new stable-ID formulas (G2) |
| P4-2 | Hadoop owns distributed blocking, bounded candidate generation and deterministic preliminary features; entity resolution owns later scoring, thresholds and decisions; shared normalization in `core` | Any ownership amendment through factory-engineer and ratification (G1) |
| P4-3 | No new Semantic Scholar dataset or API. Investigate supporting its ID namespace through deterministic normalization without retrieval. Preserve and report unsupported identifiers | Escalate any unavoidable README deviation |
| P4-4 | Committed samples plus rich synthetic adversarial fixtures. No large downloads without approval. Synthetic coverage is never presented as real-dataset validation | — |
| P4-5 | Abstract availability preserved through documented references to raw source data, respecting permissions. No copyrighted abstract text committed. No claim that a raw archive exists unless one is implemented | — |
| P4-6 | Hadoop FileSystem-compatible output paths with deterministic run and snapshot identifiers; prepare for S3 without provisioning AWS. **infra-engineer authors the bounded EMR smoke-run script in Phase 4**, without running it or creating infrastructure | — |
| P4-7 | Real `org.apache.hadoop.mapreduce` jobs through the Hadoop local runner, with the framework's shuffle and sort; validate the local runner early; in-memory processing does not count | — |
| P4-8 | Canonical, `core`-compatible JSON Lines for curated outputs, with documented compression, partitioning and Spark compatibility | — |
| P4-9 | Complete unordered pair expansion for bounded teams, deterministic order, configurable oversize-team detection, visible counters, no silently dropped pairs. Pathological blocking groups: a deterministic, documented, measurable policy, with any candidate loss reported | — |

## G1 and G2 human decisions (2026-11-08)

Recorded by the orchestrator from the human's message of 2026-11-08 ("ScholarChain Phase 4 — Human approval of G1/G2 decisions and controlled execution"). The human's wording governs. These decisions are **not** blanket authorization for unrelated changes. G1 items are **initial approvals only**: final human ratification of the applied changes, and a session restart, are still required.

Sources: the G1 and G2 approval packages presented in the conversation on 2026-11-08, `G1-proposal-factory-engineer.md` and `modules/core/CONTRACTS.md` §10.2.

### G1: constitutional and workflow amendments

| Item | Decision | Kind | Conditions and human wording |
|---|---|---|---|
| G1-1 P4-2 responsibility clarification (proposal §7.1, §7.2) | APPROVE | Unconditional (initial) | — |
| G1-2 F6(a) stop-hook lock and bounded retries (§7.4, §7.6 stop-hook cases, §7.3 test-stop row) | APPROVE | **Conditional** | "conditional on successful self-tests and independent code review" |
| G1-3 F6(b) narrowing of the B6 redirect over-block (§7.5) | **REJECT** | Rejection | "Preserve the existing command guards." B6 stays as documented, with the Write-tool workaround. |
| G1-4 F6(c) dispatch rule (§8.3) | APPROVE WITH REVISIONS | **Revision** | "Require only one editing agent at a time regardless of foreground/background execution. Allow read-only agents under the documented safe conditions. Require a checkpoint at each agent's wall-clock budget, with a partial status report when work overruns. Remove the impractical background-command allow-rule restriction." |
| G1-5 B10 documentation and regression tests (§7.7, F640/F641) | APPROVE | Unconditional (initial) | — |
| G1-6 m5 Markdown test-freshness scope (not in the original proposal) | APPROVE REVISION | **Revision** | "Identify Markdown files actually consumed by tests, then prepare coordinated hook and build-marker changes with matching hash scopes. Preserve fail-closed behavior." |

- The factory-engineer's prohibited retry of blocked commands (`G1-proposal-factory-engineer.md` §6) **stays documented**. Blocked commands are not to be repeated or bypassed.
- Execution order set by the human:
  1. record the decisions;
  2. prepare the exact revised amendments (no incomplete or unreviewed constitutional change is applied);
  3. apply only the approved items through factory-engineer, with no other agent editing, preserving all Phase 4 work and using no destructive Git command;
  4. run the guard self-tests, the Bash 3.2 compatibility tests and agent-file validation; code-reviewer reviews the applied changes; any BLOCKER or MAJOR is resolved without weakening guards;
  5. present everything for **final human ratification** and stop;
  6. the human restarts Claude Code. No package C, D or E or other implementation agent is dispatched before that restart.

### G2: Phase 4 core contract decisions (CONTRACTS.md §10.2)

| Item | §10.2 | Decision | Kind | Conditions and human wording |
|---|---|---|---|---|
| G2-1 sw1, mp1 and mc1 formulas | P4-a | APPROVE | Unconditional | As documented (§3.5) |
| G2-2 Pre-resolution records and validation | P4-b | APPROVE | Unconditional | — |
| G2-3 Pair expansion and consolidation | P4-c | APPROVE | Unconditional | — |
| G2-4 Normalization and blocking keys | P4-d | APPROVE | Unconditional | — |
| G2-5 Curated output layout | P4-e | APPROVE | **Conditional** | (a) Document the Hadoop-owned `rejects/`, `reports/` and temporary `_work/` directories, their retention and cleanup policy, and how they differ from curated outputs. (b) "Correct the claim that S3A categorically forbids colons in object keys; retain the approved colon-free path convention for interoperability." |
| G2-6 JSON Lines envelope | P4-f | APPROVE | Unconditional | — |
| G2-7a Abstract-reference format | P4-g | APPROVE | Unconditional | — |
| G2-7b Tighten the accepted v1 `WorkRecord` validator | P4-g | **REJECT** | Rejection | "do not tighten the previously accepted v1 WorkRecord validator" |
| G2-8 R3-N1 mention precedence | P4-h | APPROVE | Unconditional | — |
| G2-9 Hadoop configuration keys | P4-i | APPROVE | Unconditional | — |
| G2-10 `UnsupportedIdentifier` | P4-j | APPROVE | Unconditional | — |
| G2-11 `MatchCandidate` feature-name rule | P4-j | APPROVE | Unconditional | — |
| G2-12 Semantic Scholar | P4-k | **APPROVE OPTION C** | Conditional, bounded | "Permit only a bounded, documentation-only attempt to verify Semantic Scholar identifier formats using authoritative documentation. No new dataset, bulk download, data API, AWS operation, or unsupported identifier assumption. Implement normalization only for forms supported by captured evidence. If verification remains unavailable, preserve and report the identifiers as unsupported, document the README gap, and return for human decision rather than inventing a format." |

**G2 follow-up work** (not yet done; each is an implementation agent, so per the execution order none is dispatched before the G1 restart):
- G2-5(a): hadoop-engineer documents those paths and the retention policy (`modules/hadoop/HADOOP.md`).
- G2-5(b): domain-engineer corrects the S3A wording in CONTRACTS.md §6.2.
- G2-12: dataset-engineer runs the bounded documentation-only verification; domain-engineer then adds normalization only for evidenced forms.
- CONTRACTS.md §10.2: domain-engineer marks the decided items with the human's decisions.

### G1 final ratification review: human decisions (2026-11-08, second message)

1. **FIX MINOR-1 and MINOR-2 before final ratification**, through a narrowly scoped, time-boxed factory-engineer correction task. Preserve fail-closed behaviour and every existing guard protection.
2. **KEEP the broader m5 scope**, including `datasets/samples/` and `datasets/evidence/`.
3. No change to any other approved G1 behaviour, the stable-ID formulas or accepted contracts. NIT-1 to NIT-3 are therefore not in scope.
4. After the corrections:
   - rerun the guard self-tests under bash 5.3 and bash 3.2;
   - run agent-file validation;
   - run `sbt -batch check`;
   - obtain independent code-review approval of the corrected changes.
5. Preserve all uncommitted work. No commit, push, AWS operation, large download or unrelated implementation.
6. Present the final evidence and verdict for ratification. Do not assume ratification, restart the session, or dispatch Phase 4 implementation agents. Stop and report if the budget is exceeded.

### G1 final ratification (2026-11-08, third message)

The human granted **final ratification** of the corrected G1 amendments as applied:

| Item | Final decision |
|---|---|
| G1-1 P4-2 responsibility clarification | APPROVED |
| G1-2 F6(a) stop-hook lock and bounded retries | APPROVED, including the MINOR-1 and MINOR-2 corrections (G1-D) |
| G1-3 F6(b) B6 narrowing | Remains REJECTED (not applied) |
| G1-4 F6(c) dispatch rule (§8.3, revised) | APPROVED |
| G1-5 B10 documentation and regression tests | APPROVED |
| G1-6 m5 test-freshness scope | APPROVED, keeping the broader scope (`datasets/samples/`, `datasets/evidence/`) |

- Ratified file state: the hashes in `G1-review-and-ratification-package.md`, with the G1-D values for `verify-tests-ran.sh` (`41cc70fa…f11a`), `guard-selftest.sh` (`6a78476d…c9ee`) and `docs/agents.md` (`cd54127f…bd09`). `project/TestMarker.scala` `eb854c1f…fa87`.
- The human **accepts the remaining non-blocking NITs as documented** (G1-C NIT-1 to NIT-3; G1E-NIT-1 to NIT-4).
- Takes full effect after the human restarts Claude Code. Nothing is committed.
- Constraints: no implementation-code change while recording; preserve all uncommitted work; no commit, push, or AWS operation; no further implementation agents in this session.

### Standing constraints from this message

No commit or push; no AWS; no large downloads. No change to the approved stable-ID formulas or layout beyond these decisions, and no change to accepted v1 semantics. No discarding of uncommitted work and no overlapping editing agents. Work orders short and time-boxed. Guard blocks reported, never rephrased. Stop and explain if an approved amendment cannot be applied safely.
