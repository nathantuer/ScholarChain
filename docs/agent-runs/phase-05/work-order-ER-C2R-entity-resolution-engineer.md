# Work order ER-C2R: entity-resolution-engineer, repair of review R-ER-C2

**Authority:** the human-approved review and repair process (H15). Interim answers: O12 and O13. Owner: entity-resolution-engineer, the only editing agent running.

**Scope:** only the R-ER-C2 findings (`review-R-ER-C2.md`).

**Must not change:**
- the `sr1:`/`r1:` formulas;
- `Pipeline.decideAll`;
- cluster membership.

**The real runs stay blocked on DP-5.** Do not attempt them, except as the optional diagnostic in item 3.

## Rules

- **Budget:** 60 minutes wall-clock, hard. **Stop at the limit rather than overrun.**
  - Run `date` at the start and after every 3 edits.
  - **At 40 minutes, stop editing** and start the final check.
  - Run `sbt -batch "entityResolution/test"` after item 2 and again after item 4.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only.
  - Never write any `gold-set/labels/` path.
  - Make no Bash file writes: no `sed -i`, no redirects into the repository.
- **Off limits:**
  - no network, no AWS, no new dependency;
  - no staging, committing or pushing;
  - no stray sbt commands, and no `pkill`.
  - Report guard blocks and permission denials verbatim and never retry them.
  - Keep Markdown and glob words out of Bash command text.
- **Scratchpad:** `<scratchpad>`.
- **If the harness moves the final check to the background,** wait for its completion notice. Then read the log result and the markTestRun hash and report immediately.

## Items (priority order)

1. **MAJOR-1 and O13 P4: decision-level F9.** Before anything is written, validate every decision in `match-decisions` and `resolved-decisions`:
   - every cited `md1:` exists in the run;
   - every cited `md1:` concerns the decision: its sides are the source works, or members of the work clusters, of the decision's two mentions.

   Any failure fails the run. Test both a passing case and a failing case.
2. **MINOR-1 and O13 P4: authorship F9.**
   - `matchDecisionId` must be ACCEPTED and must have the mention itself as a side.
   - `workId` must equal the resolvedWorkId of the authorship's own `sw1:`.
   - Test every rejection.
3. **MAJOR-3 and O13 P3: work-ID collisions.** Detect a resolvedWorkId issued to two or more work clusters. Fail with `RESOLVED_WORK_ID_COLLISION (DP-5 pending)`, and include it in the collision diagnostic. Test it.
   - **Optional, only if time remains:** a run on HP5 run A into `<scratchpad>/p5-er-run-g` to count work-ID collisions. It will exit 1 because of the known researcher collision; report what the diagnostic shows.
4. **MAJOR-2: runner tests for the collision branch.**
   - exit 1;
   - no run directory and no temporary directory remain;
   - the diagnostic file's bytes are identical on a rerun;
   - the `r1:orcid` collision case;
   - the "decisions between clusters" branch.
5. **MINOR-2: the diagnostic file.**
   - Write it atomically: to a temporary file, then rename.
   - Add `runId`, `hadoopRunId`, the policy digest and the code version.
   - Write null, not 0, for values that were never computed.
   - Document how a stale diagnostic relates to a later successful run, or remove the stale diagnostic on success.
6. **MINOR-4: stronger tests.**
   - An end-to-end fixture with at least one merged researcher cluster of size 2 or more, and at least one merged work cluster with different record workIds. Assert the representative work ID on the authorships and a cluster-stage rewrite.
   - A test choosing the linking decision in a cluster of 3 or more.
   - Validate authorships in the "every output" test.
   - An F9 error fails `resolveClusters`.
7. **MINOR-3 and NIT-1..5.**
   - ER.md:1229 becomes a DP-4 proposal.
   - Update the ResolveRun header.
   - Add the `ResolvedWorks.errors` checks.
   - A duplicate authorship fails instead of being dropped.
   - Sort the authorship `upstreamSnapshots`.
   - Remove `ids.drop(0)`.

## Validate

1. `sbt -batch "entityResolution/test"`.
2. Run the full check once, with the Bash timeout of 600000 ms:

   ```
   sbt -batch check > <scratchpad>/er-c2r-check.log 2>&1; echo "sbt exit=$?"
   ```

## Report

The §7 report contract, plus:
- a finding-by-finding table with test names;
- the optional work-collision count;
- the test counts;
- the check result.
