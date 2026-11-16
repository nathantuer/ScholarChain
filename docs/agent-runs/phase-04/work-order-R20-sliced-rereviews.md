# Work order R20: narrow sliced re-reviews after HX3

**Authorized by the human 2026-11-14** (decision register, "HP3 and R19 decisions" 1). **Read-only.** Four code-reviewer instances in parallel. **Budget: 60 minutes each, hard. At 50 minutes, stop reading and report**, with a coverage table. This is mandatory: every R19 slice overran. The order is dispatched only after the orchestrator's `sbt -batch check` for HX3 has passed. No editing agent runs meanwhile.

## Scope and rules

- Scope is **only** the parts R19 did not cover and the lines HX3 changed (`review-R19-sliced.md` "Not covered" rows; `HX3-report-and-verification.md`).
- Do not repeat findings recorded in `review-R16-sliced.md` to `review-R19-sliced.md` unless the code changed.
- Report BLOCKER / MAJOR / MINOR / NIT findings with `file:line` and the owner.
- Give a verdict for the slice: APPROVE / REQUEST-CHANGES / BLOCKED-ON.
- Use the `docs/agents.md` §7 report contract.
- Read outside the slice only to answer one specific question, and say so.

## Common context

- `decision-register.md`, section "HP3 and R19 decisions" (the human decisions; do not re-open them)
- `work-order-HX3-hadoop-engineer.md`
- `HX3-report-and-verification.md`
- `hx3-acceptance-summary.txt`
- CONTRACTS.md §2.3 and §5.12

Paths: main = `modules/hadoop/src/main/scala/scholarchain/hadoop/`, test = `modules/hadoop/src/test/scala/scholarchain/hadoop/`.

## Slices

### W1: Refine policy after HX3

Files:
- main `jobs/RefineJob.scala` (HX3 changes)
- main `jobs/BlockingJob.scala` (HX3 changes)
- test `RefineSuite.scala`
- test `BlockingSuite.scala` (the policy test)

Focus:
- The year-free level 1 and year-scoped level 2 (decision 2).
- The self-pair fix: distinct level-2 keys and the `DUPLICATE_ENTRIES` merge.
- The memory bound (max+1 across buffers) and the total in `maxHeld`.
- Whether the tests fail on a revert of each HX3 fix and each HP3 behaviour.
- `name-given-surname-v1` against core's name split (read core only for this).

### W2: Candidates, driver and pipeline tail

Files:
- main `jobs/CandidateJobs.scala` (`addMember`, `DUPLICATE_MEMBERS_MERGED`)
- main `pipeline/HadoopDriver.scala`
- main `pipeline/HadoopPipeline.scala` from line 940 to the end, plus the HX3 doc and graph changes
- test `LocalSampleRun.scala`

Focus:
- The pair-reducer guard: is it correct, and can it hide a real defect?
- Driver output is bounded, and the oversize-team cap applies.
- The manifest, `runJob` and `PolicyVersions`.
- `chunk-sorted-v1` and `skip-oversize-v1` outputs unchanged (find the test that pins this, or say there is none).
- The new counters contain no paths (the reason HX3's first check failed).

### W3: Team and carry-over tests

Files:
- main `jobs/MentionTeamsJob.scala` and `jobs/Teams.scala` (`isOversize`)
- the HP3 changes in test `HP2Suite.scala`, `SourceJobPolicySuite.scala` and `SourcePipelineSuite.scala`
- the HX3 items 6, 7 and 9 in test `HP3CarryOverSuite.scala`

Focus:
- U2-MINOR-2 and U2-MINOR-3 really closed: external-only runs produce teams; the W105 merge; non-DBLP provenance.
- U1-NIT-4 (REAL Crossref subjects).
- `Teams.isOversize` used consistently.
- The HX3 item 7 retention test.
- Every test fails if its fix is reverted.

### W4: Docs and acceptance evidence

Files:
- `modules/hadoop/HADOOP.md`: the "README job 7" table, the HP3 item 0 doc sections (about lines 870-1300), and the sections HX3 changed (inventories, refine section, job 5)
- `docs/agent-runs/phase-04/hx3-acceptance-summary.txt`

Focus:
- Check the job 7 table's directories, writers and partition columns against `CuratedLayout`, `RecordTypes` and the promote calls; read code only for this.
- The HP3 item 0 doc text matches the code.
- The inventories are complete.
- The summary's figures satisfy the documented identities and match each other (counters, refined-block lines, the policy comparison).
