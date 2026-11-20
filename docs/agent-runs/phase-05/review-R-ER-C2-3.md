# Review R-ER-C2-3 (code-reviewer, read-only re-review, synthetic scope), 2026-11-17

**Verdict: APPROVE.** 0 BLOCKER, 0 MAJOR, 0 MINOR, 3 NIT. This is an AI verdict, not human acceptance. The reviewer ran nothing and relied on the orchestrator's check (exit 0, ER 289, `9912d440…19bd`).

## Resolved from R-ER-C2-2

All items are resolved, with file:line evidence:

| Finding | Evidence |
|---|---|
| MINOR-A | `ResolveRun.scala:875-885`. The write stays atomic and write-once, and the failure test is portable to Linux. |
| MINOR-B | `Resolved.scala:478-486`, `:368-376` |
| O14 Q1 | `Resolved.scala:135-140`, deterministic, with no partial output |
| MINOR-C, NIT-C | `ResolvedSuite.scala:601-683` |
| NIT-B | `ResolveRunSuite.scala:618-646` |
| NIT-D | no check lost (`Resolved.scala:378-383`) |
| NIT-E | scoped by label, `ResolveRun.scala:769-783` |
| NIT-A | `ER.md:1140-1151` |

**Invariants:** these rest on the orchestrator's path check, because the module is untracked and cannot be diffed.

## Non-blocking findings (owner: entity-resolution-engineer; carried to a later order)

- **NIT-1:** the test at `ResolveRunSuite.scala:555-568` claims more than it checks. The ordering itself is proven by `:534-553`.
- **NIT-2:** `writeDiagnostic` does not recheck `target`. With operator error, two concurrent runs sharing one ER run ID could leave a diagnostic beside a published run, which contradicts `ER.md:1269-1270`.
- **NIT-3:** `clustersInvolved` and "carried by N clusters" count clusters per ID, not distinct clusters.

## Policy questions for the human

- **Q1:** a shared representative is reported as both a RESOLVED_ and a RECORD_ collision. Keep the double report, or suppress the record collision when the resolved one already covers it?
- **Q2:** stale diagnostics are deleted, not archived, before a run is published. Is that enough as DP-5 evidence?
