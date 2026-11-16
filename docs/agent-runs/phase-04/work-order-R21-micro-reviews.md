# Work order R21: micro-reviews of what is still unreviewed after HX4

**Authorized by the human 2026-11-14** (decision register, "R20 decision"). **Read-only.** Six code-reviewer instances in parallel, about 1-2 files each.

**Budget: 45 minutes each, hard.** At 35 minutes, stop reading and report, with a coverage table. The order is dispatched only after the orchestrator's `sbt -batch check` for HX4 has passed. No editing agent runs meanwhile.

## Rules

- Stay inside your micro-slice. Read outside it only to answer one specific question, and say so.
- Do not re-open the human decisions in `decision-register.md` ("HP3 and R19 decisions", "R20 decision").
- Do not repeat findings already in `review-R16-sliced.md` to `review-R20-sliced.md` unless the code changed.
- Report findings as BLOCKER / MAJOR / MINOR / NIT, each with `file:line` and the owner.
- Give a verdict for your slice: APPROVE, REQUEST-CHANGES or BLOCKED-ON.
- Use the `docs/agents.md` §7 report contract.

## Common context

`HX3-report-and-verification.md`, `HX4-report-and-verification.md`, `review-R20-sliced.md` (the "Not covered" rows).

Paths: main = `modules/hadoop/src/main/scala/scholarchain/hadoop/`; test = `modules/hadoop/src/test/scala/scholarchain/hadoop/`.

## Slices

| Slice | Files | Question |
|---|---|---|
| M1 | test `RefineSuite.scala` | For each refine behaviour (key order, the self-pair merge, the memory bound, loss identities, the `n2` check, the HX3 item 7 retention test at about line 650, the threshold tests), would the test fail if that behaviour were reverted? Is anything vacuous? |
| M2 | test `BlockingSuite.scala` (policy tests and the HX4 item 2 pins), test `MatchCandidateSuite.scala` (the HX4 item 1 changes) | Are the old-policy pins sound and deterministic (the `TestSupport.linesDigest` input order)? Does the pair-guard test reach the reducer? Are the counter assertions sensitive to a revert? |
| M3 | main `pipeline/HadoopDriver.scala`, test `LocalSampleRun.scala` | Is driver output bounded (oversize teams and blocks capped, source named)? Does `counters.json` hold what the docs claim? Does `LocalSampleRun` take its parameters as reported, and is it deterministic? |
| M4 | `modules/hadoop/HADOOP.md` "README job 7" table | Check each row's directory, writer and partition columns against the code (`CuratedLayout` / `RecordTypes` in core, and the promote calls in `HadoopPipeline.scala`; read only those). Is the table complete against README Phase 4 job 7? |
| M5 | `modules/hadoop/HADOOP.md`, the sections HP3 item 0 changed (grep for the HP2 section "Work-topic links…", the ORCID sections, the scanner refusal list, team stats; about lines 870-1300) | Does each statement match the code? Check run order, counters, reports and the `TeamsBySource` bound. |
| M6 | main `jobs/JobSupport.scala` (`oversizeTeamThreshold`), the HX4 changes in `jobs/RefineJob.scala` (`n2` check, `WorkLevels` / `MentionLevels`) and in `pipeline/HadoopPipeline.scala` (manifest parameters); the HADOOP.md inventory, refine-section and job 5 text that HX3 and HX4 changed | Is the code correct? Does failing at setup with no default break any caller or test path? Do the docs match the code, and are the inventories complete? |
