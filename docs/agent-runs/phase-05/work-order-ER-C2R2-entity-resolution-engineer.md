# Work order ER-C2R2: entity-resolution-engineer, repair of review R-ER-C2-2

**Authority:** the human-approved review and repair process (H15). Interim answers: O14. Owner: entity-resolution-engineer, the only editing agent running.

**Scope:** only the R-ER-C2-2 findings (`review-R-ER-C2-2.md`).

**Must not change:**
- the `sr1:`/`r1:` formulas;
- `Pipeline.decideAll`;
- `Clusters.run`;
- cluster membership.

**No real runs.** Real-data runs stay blocked on DP-5.

## Rules

- **Budget:** 45 minutes wall-clock, hard. **Stop at the limit rather than overrun.**
  - Run `date` at the start and after every 3 edits.
  - **At 30 minutes, stop editing** and start the final check.
  - Run `sbt -batch "entityResolution/test"` once after item 3.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only.
  - Never write any `gold-set/labels/` path.
  - Make no Bash file writes.
- **Off limits:**
  - no network, no AWS, no new dependency;
  - no staging, committing or pushing;
  - no `pkill`, and no `timeout` wrapper around sbt (it is not installed on this host).
  - Report guard blocks and permission denials verbatim and never retry them.
  - Keep Markdown and glob words out of Bash command text.
- **Scratchpad:** `<scratchpad>`.
- **If the harness moves the final check to the background,** wait for its completion notice. Then read the log result and the markTestRun hash and report immediately.

## Items (priority order)

1. **MINOR-A:** remove the stale diagnostic **before** the run directory is published. A run that reaches `write` has no collision. Test that a stale diagnostic is gone after a successful run. If you can do it without a fault-injection framework, also test that a failure to delete it does not leave a published run directory with exit 1. Update `ER.md:1245-1246` if needed.
2. **MINOR-B (O14):** in the F9 check, an authorship's cited `sw1:` must be the mention's own source work. Thread whatever index is needed into `ReferenceCheck.all`. Test the rejection of a mention placed on another produced work with a consistent workId.
3. **O14 Q1:** detect a record work ID carried by two or more work clusters even when their representatives differ. Fail with `RECORD_WORK_ID_COLLISION (DP-5 pending)` and report it in the same diagnostic, alongside the work collisions. Test it.
4. **MINOR-C and NIT-C:**
   - realistic tests that run `decisionErrors` (or `resolveClusters`) on a link-refused rewritten decision and on a link-unchecked decision whose mention sits on a work outside the universe. Both must pass.
   - a negative test where both sides of the cited link fall on one side of the decision. It must fail.
5. **NIT-B:** a runner-level (`execute`) test for a work collision, and one for both collision kinds together.
6. **NIT-D, NIT-E and NIT-A:**
   - remove the quadratic and redundant `produced` scan;
   - make the diagnostic write robust: clean up the temporary file on failure, and keep the collision message when the diagnostic write fails;
   - correct `ER.md:1140-1143` and the ResolveRun Scaladoc at :222 and :226-229 to the current stage order.

## Validate

1. `sbt -batch "entityResolution/test"`.
2. Run the full check once, with the Bash timeout of 600000 ms:

   ```
   sbt -batch check > <scratchpad>/er-c2r2-check.log 2>&1; echo "sbt exit=$?"
   ```

## Report

The §7 report contract, plus:
- a finding-by-finding table with test names;
- the test counts;
- the check result;
- the timing.
