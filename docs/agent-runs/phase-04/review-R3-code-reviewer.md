# Review R3 (code-reviewer, read-only): B3 overnight partial run plus B3R (2026-11-11)

**Verdict: APPROVE.** 0 BLOCKER, 0 MAJOR, 3 MINOR, 3 NIT. Inside its 40-minute budget. No files written; no commands run (reviewer tools are Read, Grep, Glob).

## Checks (condensed from the report)

1. `ProgressGuard` (`DblpRecordScanner.scala:57-91, 156, 244-289`): no false positive on valid input; by trace, at most 1 consecutive stall against the bound 8. Refills, split boundaries, gzip input and long whitespace runs cannot trip it. Every loop in `next()` is guarded, and `fill` has its own invariants. The guard starts no thread.
2. `AttributeInputs` (`JobSupport.scala:27-38, 51-64`; `MentionTeamsJob.scala:75-83`): both sides of the comparison are qualified, so qualified vs unqualified paths and `file:/` vs `file:///` match. Inputs are concrete part files.
3. Item 3 (`SnapshotConflictSuite.scala:92-169`) and item 4 (`RunLayoutSuite.scala:96-203`) meet the work order. The item 8 test is weaker than the docs say (MINOR-1).
4. `HADOOP.md` is accurate on Option A retention, the `reject-v1` note, the provisional diagnostics tables, the `key=` locator removal, `K`/`Values.located`, and byte-offset locators.
5. Scope: no core, contract, schema, stable-ID or `reject-v1` field change seen. The reviewer could not run a diff-level comparison against the uncommitted R2 baseline.

## Findings

| ID | Severity | Owner | Finding | Evidence |
|---|---|---|---|---|
| R3-MINOR-1 | MINOR | hadoop-engineer | The retention test asserts less than HADOOP.md says. (a) The `_temporary` check walks regular files only, so an empty `_temporary/` directory passes. (b) `reports/` field-diagnostics and oversize-teams: only `_SUCCESS` is checked, not line counts against the counters. (c) Kept-attribute count compared with `max(j1, j2)`, which hides a job 1 / job 2 mismatch. | `TestSupport.scala:99-107`; `RunLayoutSuite.scala:218-220, 247-252, 262-270`; `HADOOP.md:318, 350-355` |
| R3-MINOR-2 | MINOR | hadoop-engineer | The hang test exercises `ProgressGuard` alone, so removing a `guard.step` call from a scanner loop fails no test. HADOOP.md states the protection without qualification. Fix: scope the docs, or inject the guard and test it inside the scanner. | `DblpRecordScannerSuite.scala:164-187`; `DblpRecordScanner.scala:249-278, 168-183`; `HADOOP.md:86-90` |
| R3-MINOR-3 | MINOR | hadoop-engineer | The new fail-fast `input … was not listed by the driver` in the mention-teams mapper is untested (CLAUDE.md rule 5). | `MentionTeamsJob.scala:81-82` |
| R3-NIT-1 | NIT | hadoop-engineer | Untested path robustness: double encoding of roots containing a space or `%` (`toUri.toString` then `new Path(String)`), and glob characters in `addInputPath`. The same pattern was already in job 1; not a B3 regression. | `HadoopPipeline.scala:234, 433, 476, 538` |
| R3-NIT-2 | NIT | hadoop-engineer | The doc comment says "at most two consecutive stalls"; the trace gives 1. | `DblpRecordScanner.scala:52-54` |
| R3-NIT-3 | NIT | human | Judge the B3R possible rephrased retry after a guard block. | `B3R-report-and-verification.md` |

## Orchestrator disposition

- MINOR-1 to MINOR-3 and NIT-1 (tests only) and NIT-2 are routine hadoop-engineer corrections inside the approved B3 scope. They are folded into the first Package C hadoop-engineer work order, as its first item, before new job code. No contract change is involved.
- NIT-3 is presented to the human.
