# Work order R22: final code-reviewer confirmation (HX5, HX6, TE1b)

**Authorized by the human 2026-11-12/14/15** (D1 approval "obtain code reviews"; "R20 decision"; README Phase 4 gate: "Code reviewer returns APPROVE").

**Read-only.** Five code-reviewer instances run in parallel, one micro-slice each. **Budget: 45 minutes each, hard. At 35 minutes, stop and report** with a coverage table. The work is dispatched only after the orchestrator's `sbt -batch check` for HX6 has passed. No editing agent runs meanwhile.

## Rules

- Review only the changes HX5, HX6 and TE1b made.
- Do not re-open earlier findings or human decisions (`decision-register.md`).
- Confirm that the R21 findings each slice covers are closed.
- Report BLOCKER / MAJOR / MINOR / NIT with `file:line` and owner.
- Give a verdict for the slice: APPROVE / REQUEST-CHANGES / BLOCKED-ON.
- Use the `docs/agents.md` §7 contract.

## Common context

`review-R21-micro.md`, `HX5-report-and-verification.md`, `HX6-report-and-verification.md`, `TE1-report-and-verification.md`.

Paths: main = `modules/hadoop/src/main/scala/scholarchain/hadoop/`; test = `modules/hadoop/src/test/scala/scholarchain/hadoop/`.

## Slices

| Slice | Files | Question |
|---|---|---|
| F1 | main `jobs/RefineJob.scala` (HX5: merge check on level-2 key sets, `n2` backstop, `RefinedBlockReport.countAndTop`); test `RefineSuite.scala` (the HX5 tests) | Is M6-MINOR-1 closed? Do the new tests fail on a revert? Is the shared `countAndTop` the same as the old fold? |
| F2 | main `pipeline/HadoopDriver.scala` and `pipeline/HadoopPipeline.scala` (HX5: option validation, `runUnsafe` threshold check); test `HadoopDriverSuite.scala`, `MentionTeamsMapperSuite.scala` (HX5 test) | Do exit codes and usage errors match the docs? Does the early threshold check run before any output? Do the job-setup threshold tests reach the real setup path? |
| F3 | main `dblp/DblpRecordParser.scala` (HX6); test `HX6TitleSuite.scala` | Are D1 and D2 fixed at the root? Are entities decoded exactly once? Is the sample-equivalence test sound and not vacuous? Do any other fields have the same defect? |
| F4 | `tests/src/test/scala/scholarchain/tests/hadoop/` (3 files: `AdversarialSupport`, `AdversarialFixtures`, `HadoopAdversarialSuite`) | Does each README adversarial category have real coverage? Are assertions exact rather than vacuous? Is the suite deterministic and black-box (public entry points only)? Does it add no fixtures outside the test's temp directory? |
| F5 | `modules/hadoop/HADOOP.md`: the HX5 changes (`outputs` sentence and key-grammar table, the threshold and refine-guard text, driver exit codes, countAndTop bound) and the HX6 title bullet | Do the docs match the code? Are R21 M4, M5 and M6 doc items closed? |
