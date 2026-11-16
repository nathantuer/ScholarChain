# Work order HX8: hadoop-engineer, the two R23 NITs

**Authorized by the human 2026-11-15** (decision register, "Phase 4 gate, first presentation"). Owner: hadoop-engineer, the only editing agent.

- **Budget:** 20 minutes wall-clock for edits and targeted tests, hard, plus the time for the final full check. Run `date` at the start.
- **Edits:** Edit/Write only, under `modules/hadoop/**` only. No change to `tests/**`, core, contracts, datasets or stable IDs.
- **Uncommitted work:** preserve it.

## Items

1. **R23-NIT-1:** in `modules/hadoop/HADOOP.md:198-200`, the DBLP title bullet must say that the normalized title is the normalization of the stored title *read as literal text*. Match the wording of the Scaladoc at `DblpRecordParser.scala:124-126` and the comment at `HX6TitleSuite.scala:40-42`.
2. **R23-NIT-2:** in `HadoopDriverSuite.scala`:
   - Delete the temp directories that `validConfig()` creates (around lines 67-68 and 119-120) after each test.
   - Make the `--started-at` test (F2-NIT-1) assert the exact failure message instead of a substring.

## Validate

1. Run `sbt -batch "hadoop/testOnly scholarchain.hadoop.HadoopDriverSuite"`.
2. Run the full check: `sbt -batch check > <scratchpad>/hx8-check.log 2>&1; echo "sbt exit=$?"`.

Both run in the foreground. Do not edit while a check runs. No output change is expected.

## Constraints

- No network or AWS.
- No stage, commit or push.
- Leave no background process.
- Report guard blocks verbatim; never retry them.
- Keep `.*` and Markdown out of Bash command text.

## Report

The §7 contract, with the item table, files changed, and the check result (exit status, counts, time, hash).
