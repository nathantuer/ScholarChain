# Review R-ER-E1-3 (code-reviewer, read-only re-review, synthetic scope), 2026-11-18

**Verdict: APPROVE.** 0 BLOCKER, 0 MAJOR, 0 MINOR, 4 NIT. This is an AI verdict, not human acceptance. The reviewer ran nothing and relied on the orchestrator's check (exit 0, ER 497, `0572aa4c…b697`).

This satisfies H17's "independent code-review approval before proceeding to ER-E2". ER-E1 (with ER-E1R and ER-E1R2) is complete at AI-review level.

## Resolved from R-ER-E1-2

| Finding | Evidence |
|---|---|
| MINOR-C | Relative paths go only to `safeOutput`, which creates nothing (`Suite:581`; `QueueRun.scala:156-178`), or are resolved under a temporary root (`:590`). |
| MINOR-A | No candidate ID in any `labeler/` file, by name or value (`Evidence.scala:42-49`; `Suite:158-163`). The residual is documented consistently. |
| MINOR-B | `QueueRun.scala:397-407`. No remaining exit-0 path on a broken input. |
| Documentation list | Matches the code. The preprint rule is still PROPOSED. |
| NIT a, c, d, e, g | Resolved and tested. The NIT-d failure mode is safe on every platform. |
| NIT b, f | Accepted untested (trivial refusals). |
| Test count | 49 in the suite; 497 overall reconciles. |
| Scope | No labels path and no leftover temporary directories. |

## NITs (owner: entity-resolution-engineer; folded into ER-E2a)

1. ER.md:1983 says exit 3 happens "before any input is read". The non-empty-output check runs in `write`, after the inputs are loaded.
2. The `LABELING.md:72-75` allowed-evidence list leaves out `entityId`, `entityType`, `kind`, `candidateKind` and `queueVersion`.
3. The ASCII check does not cover the real path (`QueueRun.scala:160` against `:170-175`). On a case-folding disk, a planted non-ASCII symlink target is possible.
4. The duplicate-ORCID caution (`LABELING.md:49-52`) adds a labeling rule. It is not marked PROPOSED, and ER.md:1994-1996 states both cautions as fact.

## Policy questions for the human

1. Should suspected duplicate ORCID records be labeled UNSURE? That excludes hard identity cases from the metrics.
2. Is "the protocol forbids it" enough for the residual risk of recomputing the candidate ID from `entityId` plus the public `mc1:` formula?
