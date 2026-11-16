# Work order R19: sliced code reviews of HP3

**Authorized by the human 2026-11-13** ("Fix, then sliced reviews"). **Read-only.** Four code-reviewer instances in parallel. **Budget: 60 minutes each, hard; report at 50 minutes** with a coverage table. Dispatched only after the orchestrator's `sbt -batch check` for HP3 passed. No editing agent runs meanwhile.

## Rules

- Review only your slice's files. Read other files only to answer a specific question, and say so.
- Report BLOCKER, MAJOR, MINOR and NIT findings with `file:line` and the owner.
- Do not repeat findings already recorded in `review-R16-sliced.md`, `review-R17-sliced.md` or `review-R18-sliced.md` unless the code changed.
- Give a verdict for your slice: APPROVE, REQUEST-CHANGES or BLOCKED-ON.
- Use the `docs/agents.md` §7 report contract.

## Common context

- `work-order-HP3-hadoop-engineer.md`, `HP3-report-and-verification.md`
- `decision-package-D1.md` "Refined fallback keys", and D1 decision 6 in `decision-register.md`
- CONTRACTS.md §2.3, §5.12 (`MatchCandidate`) and §8.1
- README Phase 4 jobs 4, 5 and 7, and the giant-reducer-group requirement
- `docs/agents.md` §3.4: no score, threshold or decision in Hadoop

Paths are under `modules/hadoop/src/main/scala/scholarchain/hadoop/` (main) and `modules/hadoop/src/test/scala/scholarchain/hadoop/` (test).

## Slices

| Slice | Files | Focus |
|---|---|---|
| V1 Refine policy | main `jobs/RefineJob.scala`, the HP3 changes in `jobs/BlockingJob.scala`; test `RefineSuite.scala`, the `BlockingSuite.scala` policy test | key functions vs D1 and §2.3 syntax and versioning; determinism (rarest-token order, ties); bounded reducer memory (at most max+1); per-level loss accounting and the identity IMPLIED = EMITTED + NOT_EMITTED per original block; fallback to `chunk-sorted-v1`; tests that would fail on a revert; the `name-given-surname-v1` re-implementation against core's key |
| V2 Candidate wiring and driver | the HP3 changes in `jobs/CandidateJobs.scala`, `jobs/JobSupport.scala`, `pipeline/HadoopPipeline.scala`, `pipeline/HadoopDriver.scala`, `common/Common.scala`; test `LocalSampleRun.scala` | `parents` in block identity and the PD2 shuffle keys (old bytes kept when absent); counting of pairs written by several blocks; `candidateId` and the feature-set version unchanged; the default policy and its setup-time validation; the oversize-team cap; counters and reports bounded; run order and `_work` paths; `chunk-sorted-v1` and `skip-oversize-v1` outputs unchanged |
| V3 R18 carry-overs | main `source/UnroutedIdentifiers.scala`, `source/SourceLinks.scala`, `jobs/MentionTeamsJob.scala` (HP3 changes); test `HP3CarryOverSuite.scala` and the HP3 changes in `HP2Suite.scala`, `SourceJobPolicySuite.scala`, `SourcePipelineSuite.scala` | each R18 item in `review-R18-sliced.md` closed, with a test that would fail on a revert; `LabelReads` counts whole-value identifiers without double counting or hiding sibling IDs; how the DBLP golden digest was derived and whether it is sound |
| V4 Docs and acceptance evidence | `modules/hadoop/HADOOP.md` (the "`refine-then-chunk-v1`" section, the "README job 7" table, and the sections HP3 changed) | docs match the code (keys, counters, reports, run order, paths, partition columns); the job 7 table is complete against README job 7; the HP3 sample-run figures are consistent with the documented identities |
