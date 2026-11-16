# Work order C1: domain-engineer, record the P4-l approval in CONTRACTS.md (text only)

**Owner:** domain-engineer. You are the only editing agent. **Wall-clock budget: 30 minutes, hard.**

**Authority:** `docs/agent-runs/phase-04/decision-register.md`, section "P4-l sign-off (2026-11-08, after C0)", and the human's approval of the R1 follow-up work.

## Scope: `modules/core/CONTRACTS.md` only, text only

1. **Mark P4-l approved** wherever it says "proposed, awaiting human sign-off" or "not decided". Use "approved 2026-11-08 (P4-l)". The places are:
   - the top status note and the source table;
   - the §5.3 heading and row;
   - §5.7 heading;
   - §6.1 and §6.2 lists;
   - §7.1 heading and rule;
   - §9;
   - §10.2 (the intro sentence and the P4-l item);
   - §11.7;
   - any other occurrence.

   Record the approved design in §10.2 P4-l:
   - `ee` links preserved in source order, duplicates included;
   - `venueText` is `journal`, otherwise `booktitle`;
   - `sourceModified` is `YYYY-MM-DD` when present;
   - the key is the existing `sw1:` (no new formula);
   - no venue IDs and no DBLP person records (X2).
2. **R1 NIT-4:** the §11 heading "Change log (contract not yet accepted; still proposed, awaiting human sign-off)" is stale. Reword it to say that the Phase 3 items were accepted at the Phase 3 gate (check the wording against §10 and the Phase 3 records, and do not invent a status), and that the Phase 4 items were decided at G2 and by the P4-l sign-off. If the accurate status of any item is unclear, leave its text and say so in your report.
3. Add a one-line change-log entry (§11.8 or similar).

**Optional:** you may also update the Scaladoc "proposed, awaiting human sign-off" mentions of P4-l in `CuratedLayout.scala`, `SourceWorkAttributes.scala`, `Validation.scala` and the test sources. Make **comment-only** changes, through the Edit tool only.

## Constraints

- No code, test, fixture, formula, field, wire value or validator change.
- Use **only the Edit or Write tools for file changes**: no Bash or python edits (R1 NIT-5). If the guard blocks anything, report it verbatim and do not rephrase, split or script around it.
- Do not stage, commit or push. No network and no AWS.

## Validate and report

- Run `sbt -batch check > <scratch log> 2>&1; echo "sbt exit=$?"` and report the exit code, the counts and the `markTestRun` hash.
- Report `git diff --stat`.
- Use the `docs/agents.md` §7 contract, and list every changed line range.
