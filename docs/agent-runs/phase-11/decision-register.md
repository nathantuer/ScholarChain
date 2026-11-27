# Phase 11 decision register

Phase 11: adversarial testing and full repository review (README.md:1660-1747, authoritative). Started
2026-11-26 from commit `1b7fd3a` ("Phase 10: record human gate and commit evidence"), whose parent is the
Phase 10 implementation commit `5b319626ef848886e7851676ceafe090250b753c`.

## Human instruction (2026-11-26)

Begin Phase 11; proceed autonomously through planning, testing, review, repair and validation; stop only
at a genuine blocker or the final Phase 11 human acceptance gate. Do not begin Phase 12.

## Standing constraints

- No AWS API calls, paid model calls, paid services, Terraform plan/apply/destroy, deployment or live
  AWS integration tests. No additional cloud or paid model spending (project budget $25 total).
- No Git staging, commits, pushes, tags or history mutations (CLAUDE.md rule 10).
- No modification of hooks, guards, permissions or safety controls; guard blocks reported, never
  bypassed or retried.
- test-engineer never modifies production code; code-reviewer never edits any file; one editing agent at
  a time (§8.3); the orchestrator runs the full `sbt -batch check` at integration gates (§8.2).
- Preserve the 36-question runtime and HTTP benchmarks and their independent expectations; preserve the
  accepted Phase 10 conservative refusal policies (G10-1, G10-2, G10-6, G10-8) unless a verified material
  correctness or security defect requires a narrowly scoped repair; no ranking-grammar expansion.
- Preserve `docs/autograder-repair-backlog.md` and record dispositions against its AG identifiers.
- Preserve the Phase 10 outstanding prerequisites (AWS backend integration, readiness, replay, IAM, TTL,
  live storage validation, deployment). Local fakes and offline tests are never presented as AWS results.
- Archive every agent report verbatim (AG-15).
- A repair that repeatedly fails independent review is escalated to the human with the concrete defect,
  attempted repairs and options, not looped.

## Baseline (Phase 10 final check, `docs/agent-runs/phase-10/checks.md`)

4,021 passing Scala tests, 0 failed, 0 errors, 8 ignored: core 598, storage 638 (4 ignored), rag 394 (3
ignored), services 119, tests 1214, batch modules 654, 257, 147 (1 ignored). Test marker
`inputs-sha256=a30849bcb24727de1b56096d0fccabac73764005750bffd710fe8ae28a580944` (757 files), current at
Phase 11 start (verified: tree clean apart from the untracked backlog). Benchmark 36/36 runtime and 36/36
through the HTTP API.

## Execution plan (orchestrator)

| # | Work order | Agent | Kind | Purpose |
|---|---|---|---|---|
| 1 | R-P11-1A, R-P11-1B | code-reviewer (two in parallel; both read-only, marker current) | Read-only | Full adversarial repository review in the README order: A = categories 1-6 (+ AG-05, AG-06, AG-07, AG-03, AG-04 batch items); B = categories 7-12 (+ AG-02 claims, AG-13) |
| 2 | T11-1 | test-engineer | Editing (`tests/**`) | Coverage matrix over all 21 categories from existing tests; gap tests only; tests that pin verified review defects; AG-05 fixture hygiene |
| 3 | Repairs | owning agents, one at a time | Editing | Grouped by owner per the README repair loop |
| 4 | T11-2 | test-engineer | Editing (`tests/**`) | Rerun relevant adversarial tests after repairs |
| 5 | R-P11-2 | code-reviewer | Read-only | Reread the complete diff; APPROVE or REQUEST_CHANGES |
| 6 | Gate | orchestrator | — | Final human acceptance report and human-gate documentation |

Reviewers run first so that test-engineer can pin verified defects with failing tests (README: "Leave any
production defect exposed by a failing test").

## Decisions

| ID | Date | Decision |
|---|---|---|
| G11-1 | 2026-11-26 | R-P11-1C MAJOR-1 (reproduced by T11-1): **cannot-link, fail closed**. A REJECTED pairwise decision between two clusters blocks their merge on both paths (union-find clustering and the shared-ID merge, closing the Phase 5 open question Q5), with the blocked groups reported as for CONFLICT today. Implemented by entity-resolution-engineer as a new er-cluster version with ER.md updated (human match-policy decision). |
| G11-2 | 2026-11-26 | R-P11-1C MINOR-1: an LLM ACCEPT that carries a weak-evidence or inconsistency reason code (for example EVIDENCE_TOO_WEAK, NAME_INCONSISTENT) is **treated as abstain** (the existing abstain/UNRESOLVED outcome), so it creates no edge. Fail closed. |

## Gate decisions (human, 2026-11-27)

| ID | Decision |
|---|---|
| G11-3 | **Phase 11 accepted locally** (local validation: 4,161 Scala tests and 387 Python tests passing, 0 failures, unchanged benchmark expectations, all 21 categories covered, R-P11-2 APPROVE). **AWS validation has not been performed.** Final acceptance completes after the G11-7 repair is validated and independently reviewed. |
| G11-4 | AG-06: planning of a narrowly scoped factory-engineer amendment adding the missing S3 Vectors destructive-operation case to the guard self-test is authorized for a later appropriate phase. Any actual safety-control modification requires separate human ratification. Nothing is modified now. |
| G11-5 | AG-15: add a truthful, dated retrospective note that Phase 10 agent reports were archived as faithful condensations rather than verbatim. Historical reports are not reconstructed or misrepresented. |
| G11-6 | `docs/autograder-repair-backlog.md` was produced by documentation-engineer at the orchestrator's direction during the earlier autograder investigation; it is an internal working document retained locally with human knowledge and approval. Preserve it at its location and leave it unstaged (closes R-P11-1A F7). |
| G11-7 | Amends G11-2: remove COAUTHORS_DISJOINT from the weak-evidence set as a standalone reason for abstention (disjoint coauthor histories do not by themselves show different people). The other fail-closed protections stay. Narrow repair by the owner, independent test update, required validation and independent review before final acceptance; unrelated tests are not weakened. |
| G11-8 | Retain the existing CONFLICT policy: in union-find a pairwise CONFLICT is not a cannot-link; G11-1 applies to REJECTED decisions as approved. Documented as a remaining limitation (R-P11-2 P-1); no further clustering policy change. |
| G11-9 | Existing `er-cluster-v1` output must be regenerated before subsequent graph processing. Dependency chain: (1) reuse the existing Hadoop inputs; (2) rerun entity resolution locally under er-cluster-v2 with adjudication disabled as in h3; (3) compare the resulting clusters against h3; (4) regenerate the Spark graph from the new ER output; (5) rebuild the embedding corpus from the regenerated graph; (6) use the regenerated artifacts for subsequent live storage loading and embedding ingestion. Phase 5, 6 and 8 outputs are preserved as historical evidence; old outputs are not relabelled v2 and no regeneration is claimed. Regeneration is planned with the deployment and experiment phases to avoid duplicate AWS spending; none is authorized now. |
| G11-10 | AG-03 and AG-04: the reviewer's evidence that the literals and constants are justified, likely false positives, is accepted. Evidence preserved; final security and hard-coding verification required before release. The grading deductions are not claimed to be conclusively removed. |
| G11-12 | Commit recorded (2026-11-27): the human committed and pushed Phase 11 as `4afde7ea46dfdf1003775d70523877308032dca1` ("Phase 11: adversarial testing and full repository review"), 114 files, 7,281 insertions, 348 deletions; HEAD, main, origin/main and origin/HEAD equal (orchestrator read-only check). Final local validation: 4,177 Scala tests and 387 Python tests passing, 0 failures, 8 ignored; R-P11-2 and R-P11-3 APPROVE. AWS validation, the G11-9 regeneration, the G11-4 self-test amendment, the G11-10 release verification and the Phase 10 deployment prerequisites remain outstanding. |
| G11-11 | Phase 8 ruling O3 explicitly ratified: additive DocumentType values for community, path, topic and institution summaries, provided existing ID formulas and values remain unchanged and the documented regression tests pass. |
