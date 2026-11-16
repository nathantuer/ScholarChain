# Work order R23: final code-reviewer confirmation of HX7 and TE2, plus the doc items F5 left unverified

**Authorized by the human 2026-11-15** (decision register, "R22 decisions" 1: "one code-reviewer (45 min) confirms the fixes and the unverified F5 items").

**Read-only. One code-reviewer.**

**Budget: 45 minutes, hard.** At 35 minutes, stop and report, including a coverage table.

Dispatch only after the orchestrator's `sbt -batch check` for TE2 has passed. No editing agent runs meanwhile.

Read only the regions listed. Use Grep to locate them.

## Checks, in priority order

1. **HX7 F3-MINOR-1:** `modules/hadoop/src/main/scala/scholarchain/hadoop/jobs/BlockingJob.scala`, `titleKeyInput`, and its use for title keys.
   - DBLP titles must go through `DblpRecordParser.titleNormalizationInput`.
   - OpenAlex and Crossref titles must be unchanged.
   - The BlockingSuite "HX7 (R22 F3-MINOR-1)" fixture test must fail on a revert.
   - The 91-record sample impact in `HX7-report-and-verification.md` must be consistent with the code.
2. **HX7 driver:** `pipeline/HadoopDriver.scala` (value-position check) and `HadoopDriverSuite.scala` (the HX7 tests). Do the F2-MINOR-1 and F2-NIT-1 tests reach the input and started-at paths with a valid config? Is exit 2 correct for a known option in a value position?
3. **TE2:** the changes TE2 made under `tests/src/test/scala/scholarchain/tests/hadoop/`, compared with the F4 findings in `review-R22-final.md`. Are they closed, with exact assertions and no internal-class call?
4. **F5 items not yet verified,** a quick check of each doc claim against the code:
   - `modules/hadoop/HADOOP.md` DBLP title bullet (about lines 192-204) vs `DblpRecordParser.titleNormalizationInput`.
   - The M5-NIT-2 label diagnostic wording vs `UnroutedIdentifiers.scala` (about lines 459-478).
   - M5-NIT-3, `maxRecordBytes >= 64`, vs `DblpRecordScanner.scala`.
   - The `countAndTop` "at most 40 held" doc lines vs the three `countAndTop` copies.
   - The HX7 HADOOP.md wording changes: manifest path, "the pipeline", `largestTeam`.

## Report

- Findings as BLOCKER / MAJOR / MINOR / NIT, with `file:line` and owner.
- An overall verdict: APPROVE / REQUEST-CHANGES / BLOCKED-ON.
- A coverage table.
- The `docs/agents.md` §7 contract.
