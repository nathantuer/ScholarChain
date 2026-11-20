# Review R-ER-D2b-2 (code-reviewer, read-only re-review, offline scope), 2026-11-17

**Verdict: APPROVE.** 0 BLOCKER, 0 MAJOR, 0 MINOR, 6 NIT. This is an AI verdict, not human acceptance. The reviewer ran nothing and relied on the orchestrator's check (exit 0, ER 442, `35dff795…0e97`).

With this review, ER-D (offline adjudication) is complete at AI-review level: ER-D1, ER-D1R, ER-D1R2, ER-D1R3, ER-D2a, ER-D2aR, ER-D2b and ER-D2bR.

## Resolved from R-ER-D2b

| Finding | Evidence |
|---|---|
| MINOR-2 | `AdjudicationSettings.scala:91-114,182`; tests `Wiring:120-144`. NIT-A is the residual. |
| MINOR-1 | `AdjudicationRun.scala:428-441,551-575`. One locked write per run; all or nothing. H16 Q3 holds: a permit is built only at `:574`, after a verify on a read that follows the write. |
| MINOR-3 | runId is recorded and verified; schema v3; the failure-path tests and the leftover-entries docs are accurate. NIT-B is the gap. |
| NIT-1..9 | All resolved. No `path:llm-adjudicated` decision can reach `match-decisions` without an equal permit (`ResolveRun.scala:294-307,436,474,1077`). |
| No-settings regression | Holds, apart from the intended `CodeVersion` `er-d2`. |
| Scope | No live, network or AWS code; the files are not diffed (they are untracked). |

## NITs (owner: entity-resolution-engineer; carried into ER-E)

- **NIT-A:** unknown and credential-like keys matching `[a-z][a-z0-9-]*` are still named in the error. A lowercase hex or UUID-shaped secret followed by `=` could be printed. Recommendation: report them by line number only.
- **NIT-B:** no run-level test for a verify failure after a persist; the repeated-decisionId branch of `persistAll` is untested.
- **NIT-C:** the verify read happens outside the lock. The decision checks could run in memory before the persist. Optional.
- **NIT-D:** stale docs:
  - ER.md:1791-1792 does not mention that the diagnostic embeds `CodeVersion`;
  - §13 still says `er-c2` and §11 says `er-b2`;
  - the superseded §14.6 lines (1651, 1655-1657) are not marked.
- **NIT-E:** ER.md does not say plainly that the LLM rows in `resolved-decisions` are derived and not permit-checked.
- **NIT-F:** `adjudicationVersions` records the default prompt version, not the configured one; `prompt-version` reaches a resource path unvalidated.

## Policy questions for the human

1. Should settings errors never contain key text, so that unknown and credential-like keys are reported by line number only? The reviewer recommends yes. Interim answer O20: yes.
2. Is the store-level verify-failure test enough, or is a run-level test needed before acceptance? Interim answer O20: add it.
3. Superseded provenance entries files grow linearly with the number of runs. Should there be a retention or archival note?
