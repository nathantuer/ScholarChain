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

### P4-l sign-off (2026-11-08, after C0)

The human **approved P4-l**, the additive `SourceWorkAttributes` contract (CONTRACTS.md §5.7), with the design as implemented in C0:
- `ee` links preserved in source order, duplicates included;
- the venue is the `journal` text when present, otherwise `booktitle`;
- `sourceModified`, when present, must be `YYYY-MM-DD`;
- the key is the existing `sw1:` source work ID (no new formula);
- no venue IDs and no DBLP person-record handling (X2 stays deferred).

**Recording in CONTRACTS.md is pending.** The orchestrator cannot write `modules/core/**`, which domain-engineer owns. The human also ordered no editing agent until the C0/A4/A5/B review is done and reviewed. So a text-only domain-engineer task marks §10.2 P4-l (and §5.3, §5.7, §6.1, §6.2, §7.1, §9 and §11) as "approved 2026-11-08" after that review, subject to the human's go-ahead.

### Standing constraints from this message

No commit or push; no AWS; no large downloads. No change to the approved stable-ID formulas or layout beyond these decisions, and no change to accepted v1 semantics. No discarding of uncommitted work and no overlapping editing agents. Work orders short and time-boxed. Guard blocks reported, never rephrased. Stop and explain if an approved amendment cannot be applied safely.

## R2 follow-up decisions (2026-11-08, after review R2)

The human accepted the R2 result (APPROVE for package B) and decided:

1. **R2-MINOR-1 approved:** CONTRACTS §5.6 to state that job 1 also produces `UnsupportedIdentifier` (invalid DBLP `@orcid`). Text only; domain-engineer (work order D1).
2. **R2-MINOR-2:** establish first whether `reject-v1` was accepted or externally consumed. If so, keep v1 and propose `reject-v2`; if never released or relied upon, document the evidence and keep `reject-v1`. No version change until established. Findings: `reject-v1-compatibility-findings.md` (never released; recommend keeping `reject-v1`), presented for approval.
3. **G2-5(a) retention approved:** human-controlled. No automatic deletion of `rejects/`, `reports/` or `_work/`; cleanup needs explicit human authorization.
4. **`dblp-snapshot-conflict-v1` approved** (reject every conflicting copy across snapshots), provided each conflict is recorded with provenance and unrelated records are not silently discarded.
5. **`field-diagnostic-v1` and its codes accepted provisionally.** Document codes, fields, provenance and tests; flag any new contract or schema for separate approval.
6. **Short, bounded follow-up for R2-NIT-1 to NIT-6 approved**, correctness and regression tests first.

Routing: domain-engineer for contract text, hadoop-engineer for Hadoop corrections; one editing agent at a time, narrow work orders, explicit time limits. Work orders D1 and B3 and the reject-v1 findings go to the human before dispatch. No commit, push, AWS, large download or destructive operation.

Approved later the same night: the `reject-v1` findings (keep `reject-v1`; incompatible changes after Phase 4 acceptance need `reject-v2` or later), D1 then B3; B3 scanner tests must not be able to leave a runaway thread or process; diagnostics stay provisional.

## C3 overrun decision: Option A (2026-11-11)

The human approved finishing C3 from the existing partial state: "Do not revert or discard the partial C3 work." Preserve all uncommitted changes. hadoop-engineer completes the remaining R4 corrections (missing tests, identifier diagnostics, counters, abstract-stripping verification). Then the orchestrator runs `sbt -batch check`, a read-only review follows, and remaining MAJOR findings are addressed. Continue Phase 4 under the existing approved contracts. Stop for new contract decisions or destructive operations. No commit, push, AWS or large downloads.

## B3 retention decision: Option A (2026-11-09, 03:29 CST)

- The pipeline may move completed output files from `_work/` into `curated/`, `rejects/` and `reports/` as normal output promotion.
- Hadoop may clean up its own internal `_temporary/` scratch files.
- No automatic deletion of completed outputs, retained evidence, rejects, reports or other remaining `_work/` contents.
- Document these distinctions accurately in `HADOOP.md` and test the resulting output layout.

### Overnight authorization (same message)

About 3 h of work, absolute 4 h wall-clock limit from 03:29 CST (**hard stop 07:29 CST**): (1) rerun B3, 75 min hard; (2) verify and `sbt -batch check`; (3) if it passes, a read-only review, max 35 min; (4) if no BLOCKER or MAJOR, draft Package C (jobs 2 and 3) work orders, **not dispatched**. Stop on any new human decision, contract change, BLOCKER, MAJOR or destructive need. No overlapping editors, no commit, push, AWS, real-dataset or large downloads, destructive commands, guard bypasses, unbounded background tasks or whole-disk searches. End with a ledger update and one overnight report.

## D1 decisions: remaining Phase 4 contract-dependent work (2026-11-12)

The human approved decision package D1 (`decision-package-D1.md`) as follows:

1. **APPROVED** `ExactIdentifierOccurrence` (A1) with **K1** (no per-key conflict record; counters and a hadoop report; entity resolution decides conflicts).
2. **APPROVED** `PersonRecord` (ORCID only in v1), with **F1 (`src1:orcid:`) deferred**.
3. **APPROVED** `SourceWorkTopic`.
4. **APPROVED** `SourceMentionAttributes`.
5. **APPROVED** correcting the ORCID fixtures so they follow the existing approved normalization rules (core §2 stays normative; lower-case `x` and a `doi:` prefix are valid after normalization).
6. **APPROVED** `refine-then-chunk-v1`, including deterministic fallback behaviour and accounting for omitted pairs.
7. **APPROVED** extending teams, authorships and coauthor pairs (README job 6) to OpenAlex and Crossref.
8. **APPROVED** adding the `path-segment-v1` citation to CONTRACTS.md §5.6 (R7-MINOR-4).
9. **`license_id` (R7-MINOR-3):** add to the backstop exclusion list only with a documented justification and a regression test.

Instructions: follow the D1 sequence with one editing agent at a time; preserve existing contracts, stable-ID formulas, uncommitted work and evidence; verify independently and obtain code reviews; continue toward all Phase 4 README requirements (remaining jobs, integration tests, deterministic reruns, final acceptance evidence). Routine implementation decisions are delegated; stop only for a new contract decision, significant architectural change or destructive operation. No commit, push, AWS, large download or discarding of work without explicit approval.

## Review continuation decision (2026-11-13)

After the R11 and R12 overruns (no verdicts, no blocking defects), the human chose "Narrow + 90 min": read-only continuation reviews limited to the unfinished checks, run in parallel, 90 minutes each with a report at 80 minutes (R11b-1 additivity and tests; R11b-2 remaining conformance; R12b manifest, sidecars, generators and the HX1 comparison with the old text). Then one short fix order per owner, then the main Hadoop work.

## HP1 review decisions (2026-11-13)

After the R15-a/R15-b overruns, the human chose:
1. **Fix, then sliced reviews:** a short hadoop-engineer fix order (HP1b) for the known R15 findings (verify the possible MAJOR on OpenAlex/Crossref author field paths with a test and fix it if real; the MINOR findings), then reviews in small slices (at most about three source files plus their tests per reviewer, several in parallel, 60 minutes each). The same slicing applies to R14b and every later review.
2. **ORCID reject excerpts mask names:** reject excerpts for ORCID records drop or mask the personal-details elements (consistent with the D1 personal-data note).
3. **Hadoop's ORCID external-ID rule is the reference:** group-level external IDs, case-insensitive type. dataset-engineer aligns the validator and adds a fixture where the two rules used to disagree.

## HP3 and R19 decisions (2026-11-14)

After the R19 overruns (all four slices FAILED (overrun) with partial coverage, no BLOCKER), the human chose:
1. **Fix, then narrow re-reviews:** a hadoop-engineer fix order (HX3) for every R19 finding and the possible self-pair in refined level-2 blocks. The orchestrator verifies with `sbt -batch check`. Then read-only re-reviews, sliced and 60 minutes each, limited to the parts R19 did not cover and the lines HX3 fixed.
2. **Default oversize-block policy:** keep `refine-then-chunk-v1`, but use a year-free work key first. Work level 1 becomes `title-token-pair-v1`; `title-token-year-v1` is used only when a level-1 group is still oversize. This changes the key order inside the D1 key set; there is no contract change.
3. **Not-emitted accounting:** accept the conservative count (a level-2 pair counts in its smallest shared key's group). EMITTED is a lower bound and NOT_EMITTED an upper bound; document this in HADOOP.md and in the acceptance evidence.
4. **DBLP golden:** accept digests taken from the current code. Identity with the output from before HP2 rests on HP2's recorded sample-run comparison.

## R20 decision (2026-11-14)

After the R20 overruns (all four slices FAILED (overrun), no BLOCKER or MAJOR), the human chose **small fix, then micro-reviews**: a short hadoop-engineer order (HX4, 90 min) fixes W2-MINOR-1 and the worthwhile NITs, and adds a test that pins the old policies' outputs. The orchestrator verifies. Then six read-only micro-reviews (about 1-2 files each, 45 min) cover only what is still unreviewed. Then the orchestrator assembles the Phase 4 acceptance evidence for the human gate.

## TE1 decision (2026-11-15)

After the TE1 overrun (no work done, about 5 h), the human chose: **rerun TE1 in the foreground** (TE1b), with a fresh test-engineer, the same scope and a 120-minute budget. Run in the foreground so that any permission prompt is visible. The agent reads with the Read and Grep tools, not with Bash, and is given the entry points and doc sections that the first run found.

## R22 decisions (2026-11-15)

1. **Last small fix, then one confirmation:**
   - HX7: hadoop-engineer, 60 min. Fixes F5-MINOR-1, F2-MINOR-1 and the F1/F2/F3/F5 NITs, plus decision 2 below.
   - TE2: test-engineer, 45 min. Fixes the F4 MINORs and NITs.
   - The orchestrator verifies.
   - One code-reviewer (45 min) confirms the fixes and the F5 items left unverified.
   - Then the orchestrator assembles the acceptance evidence for the human gate.
2. **F3-MINOR-1 is in Phase 4 scope:**
   - For DBLP works, job 4 builds title keys from the already-decoded title, using the same helper as `normalizedTitle`. OpenAlex and Crossref are unchanged.
   - Add a test. Pinned outputs are expected not to change.

## Phase 4 gate, first presentation (2026-11-15)

Human decision: **fix the 2 R23 NITs first.** A short hadoop-engineer order (HX8) fixes R23-NIT-1 (HADOOP.md DBLP title wording) and R23-NIT-2 (driver test temp directories and the exact `started-at` message). The orchestrator verifies and then returns to the gate.

## Phase 4 gate decision (2026-11-15)

**ACCEPTED by the human**, with the open items listed in `phase-04-acceptance-evidence.md` §7. The human reviews the diff and the evidence and commits; the orchestrator does not commit. No push.
- Final verified state: `sbt -batch check` exit 0, Python 360, core 384, tests 34, hadoop 257, markTestRun `inputs-sha256=d5fcfe780142372846ae3d78bdd5b5311117d6638250bbd59174637078889755` over 313 relevant files.
- Code-reviewer verdict: APPROVE (R23, NITs fixed in HX8).
- HEAD remains `b58a0e9`; all Phase 4 work is uncommitted in the working tree.

## Phase 4 history redaction (2026-11-15)

**Approved by the human** (all six plan steps). Before the first push, the two unpushed commits were replaced so that the checkpoint no longer contains local personal paths.
- `b58a0e9` → `4d0db05`: 7 evidence files redacted with placeholders only.
- `2089a4f` → `31be258`: identical tree.
- Backup: a branch and a bundle in `~/ScholarChain-backups/`.
- Published history and the 97 already-published files with local paths stay unchanged; published history is not rewritten.
- No push, force-push or deletion.
- One documentation-only follow-up commit records the change. Details and verification: `history-redaction-record.md`.
