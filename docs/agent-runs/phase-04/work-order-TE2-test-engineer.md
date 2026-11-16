# Work order TE2: test-engineer, tighten the adversarial suite (R22 F4)

**Authorized by the human 2026-11-15** (decision register, "R22 decisions" 1). Owner: test-engineer, the only editing agent. It runs after HX7 has been verified.

- **Budget:** 45 minutes wall-clock, hard. Run `date` at the start and after every 3-4 edits. When over budget, stop and return FAILED or BLOCKED-ON.
- **Writes:** only `tests/**`, with Edit or Write. Never edit `modules/**`, `datasets/**` or build files.
- **Production defects:** if one appears, report BLOCKED-ON with the failing test.
- **Reading:** use the Read tool. Use Bash only for `date`, `git status --porcelain tests/`, read-only `git grep` / `git ls-files`, and sbt.

Read first: `review-R22-final.md`, section F4, which lists the findings with file:line.

## Items

1. **F4-MINOR-1:** remove the direct call to `DblpXmlInputFormat.getSplits` in `HadoopAdversarialSuite.scala:72-78`. Derive the expected split count from the file size and the configured split maximum, or use a count the pipeline reports.
2. **F4-MINOR-2:** make `CROSS_SOURCE_KEYS` and `DUPLICATE_KEYS` (`:317-318`) and `OVERSIZE_BLOCK` (`:338`) exact. The fixtures are fully known.
3. **NITs:**
   - F4-NIT-1: give the MALFORMED_KEY OpenAlex record the right real key in the no-partial-record check.
   - F4-NIT-2: remove the redundant `contains`, or replace it.
   - F4-NIT-3: remove `esc`, which does nothing, or make it real.
   - F4-NIT-4: compute the straddle count correctly for the duplicated text.
4. **Validate:**
   - Run `sbt -batch "tests/testOnly scholarchain.tests.hadoop.HadoopAdversarialSuite"`. All tests must pass.
   - Then run the full check: `sbt -batch check > <scratchpad>/te2-check.log 2>&1; echo "sbt exit=$?"`. It must finish under 600 s. It was 548 s at HX7, so add no pipeline run; the changes must be assertion-only.

## Constraints

- No network or AWS. Leave no background process.
- No stage, commit or push.
- Report guard blocks verbatim and never retry them.

## Report

Use the §7 contract, and include:
- the item table with test names;
- exact pass and fail counts;
- the final check result: exit code, counts, time and hash.
