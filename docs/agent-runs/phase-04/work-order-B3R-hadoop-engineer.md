# Work order B3R: hadoop-engineer, finish B3 after the interrupted overnight run

**Status: authorized by the human 2026-11-11** ("resolve the formatting failure in RunLayoutSuite.scala using the authorized hadoop-engineer … finish the remaining approved work"). Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 90 minutes, hard.** Run `date` at start. At the budget, stop and return FAILED or BLOCKED-ON with a done / partial / not-done table.

You write only `modules/hadoop/**`, with the Edit or Write tools. **Preserve all existing uncommitted work**: do not revert, discard or rewrite other people's changes; no `git checkout`, `git restore`, `git stash` or other destructive git command. No core, contract, schema or stable-ID change: if one is needed, stop and return BLOCKED-ON domain-engineer with the exact proposed change.

**Authority:** `work-order-B3-hadoop-engineer.md` (items 1-8, with item 8 resolved as Option A), `decision-register.md` ("R2 follow-up decisions", "B3 retention decision: Option A"), `review-R2-code-reviewer.md`, `reject-v1-compatibility-findings.md`.

## Context

The previous B3 rerun (2026-11-09) was stopped by the orchestrator with no report. It left uncommitted, unverified edits in `DblpRecordScanner.scala`, `DblpRecordScannerSuite.scala`, `JobSupport.scala`, `MentionTeamsJob.scala`, `Common.scala`, `HadoopPipeline.scala`, and a new `RunLayoutSuite.scala`. `HADOOP.md` has no B3 changes. The Stop hook's `sbt check` failed at `hadoop / Test / scalafmtCheck`: `RunLayoutSuite.scala isn't formatted properly`. Compile and tests were not reached.

## Order of work

1. **Formatting first.** Fix the formatting of `RunLayoutSuite.scala` (run `sbt -batch hadoop/Test/scalafmt` or `sbt -batch fmt`, or edit by hand). Then run `sbt -batch check` and fix any compile or test failures inside `modules/hadoop/**`.
2. **Inventory.** Read the existing uncommitted hadoop diff (`git diff -- modules/hadoop`, plus the untracked `RunLayoutSuite.scala` and `RejectProvenanceSuite.scala`) against B3 items 1-8, and classify each item as done, partial, or not started. Do not discard the partial work; complete it.
3. **Finish the remaining B3 items** in the B3 order (correctness and tests first, then docs). Keep the B3 requirements, in particular:
   - item 1: the scanner hang guard must not be able to leave a runaway thread or process (bounded design preferred); show it terminates against a deliberately spinning stub, not by reverting production code;
   - item 3: name the snapshot-conflict test;
   - items 5-7: `HADOOP.md` text, diagnostics marked "provisionally accepted 2026-11-08";
   - item 8 (Option A): correct `HADOOP.md` lines about deletion and promotion, and the layout test. Stop BLOCKED-ON human only for an automatic deletion not covered by Option A.
4. No `## B3 progress (temporary)` note is required this time; instead keep your final table accurate.

## Constraints

Bounded tests only (no unbounded loops, no abandoned threads); no network, AWS, or large downloads; no whole-disk `find` (search only inside the repository, `~/.ivy2`, `~/.cache/coursier` or `~/.sbt`). No stage, commit or push. Report guard blocks verbatim; do not rephrase or script around them. Do not leave any background process running.

## Validate and report

- `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`: exit code, per-module test counts, `markTestRun` hash.
- `git diff --stat -- modules/hadoop`, and new files.
- A table of B3 items 1-8: done / partial / not done, with test names.
- The `docs/agents.md` §7 contract.
