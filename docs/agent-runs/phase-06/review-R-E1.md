# Review R-E1 (code-reviewer, 2026-11-21): APPROVE

Summary by the orchestrator.

**Verdict: APPROVE**, on condition of the orchestrator's §8.2 check and an archived evidence record. Both conditions are closed below. No BLOCKER, MAJOR or MINOR findings.

**Passed:**
- The marker is written last inside the temporary run directory, before the single rename (`ResolveRun.scala:1597-1641`). Its own temporary file is never listed (:1379-1390).
- A failure publishes nothing (tested: build failure, write failure, failure after the marker).
- The marker covers every file except itself (exact path-set test, and verification against the published listing).
- Record counts: only JSON Lines files carry one, null otherwise.
- No timestamps.
- The marker matches the core contract.
- `ResolvedWork` is now the core type, with bytes unchanged (tested against a pinned legacy class).
- No other output or policy change.
- ER.md updates are accurate.
- Ownership; no labels touched.

**Findings:**
1. **INFO (evidence):** archive the agent report and confirm the manifest difference. Closed by the orchestrator:
   - The field-by-field diff of the h1 and h3 `run-manifest.json` shows only `codeVersion` (er-d2 → er-e1), `startedAt`, `arg.curated-root` and `arg.output-root`, plus input URIs whose suffix after `/curated/` is equal.
   - The E1 report is summarized in `progress-ledger.md`. Logs: `<scratchpad>/p6/e1-test.log`, `<scratchpad>/p6/er-run-h3.log`.
2. **NIT:** `CONTRACTS.md` §6.4 does not define how a last line without a trailing `\n` is counted. Added to C1C2R2.
3. **NIT:** the test of the two validators corrupts two fields at once. Optional.
4. **NIT (pre-existing):** the ER.md:862 manifest row lists 7 policy-version labels; there are actually 11. Optional.
