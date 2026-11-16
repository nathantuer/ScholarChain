# Work order HX5: hadoop-engineer, R21 fixes (final Hadoop fix round before the Phase 4 gate)

**Authorized by the human 2026-11-12/14** (D1 approval: "continue toward satisfying all Phase 4 README requirements … obtain code reviews"; "R20 decision"). README Phase 4 gate: "Code reviewer returns APPROVE".

- **Owner:** hadoop-engineer, the only editing agent.
- **Wall-clock budget:** 90 minutes, hard. Run `date` at the start and after every 3-4 edits. When over budget, stop and return FAILED or BLOCKED-ON with the item table.
- **Edits:** Edit or Write only. Write only under `modules/hadoop/**`. Preserve all uncommitted work.
- **No contract changes:** no core, contract, dataset or stable-ID change.
- **Runtime:** keep the full check under 500 s, and add no new pipeline run. Extend the existing shared runs or crafted runs.

Read `review-R21-micro.md` first (it has every finding with file:line), then `HX4-report-and-verification.md`.

## Items, in order

1. **M6-MINOR-1:** in the `RefineSplitter` merge (`RefineJob.scala:552-565`), fail the task when a merged copy of one member carries a level-2 key list different from the pending copy, so that silent miscounts cannot happen on such input. Keep the `n2 < 0` check. Add a test using the counterexample in the review (the test case plus a member `d` with no level-2 key in `g-v1:a`, max 2): it must fail, and the normal input must pass. Make the comment and HADOOP.md (`:1726-1732`) say exactly what is guarded.
2. **M3-MINOR-1:** test the HP3 refined-block report outputs on the existing refine run:
   - the `counters.json` fields `refinedBlockCount`, `refinedBlocks` (cap of 10 and its order) and `refinedBlocksReport`;
   - the `refined blocks …` and `refined block …` summary lines;
   - the derived counters `LARGEST_LEVEL1_GROUP` and `LARGEST_WRITTEN_BLOCK`.

   Follow the existing oversize-block and oversize-team report tests.
3. **M4-MINOR-1:** make HADOOP.md `:2174-2176` accurate. Either add `reports/team-stats` to `outputs`, or narrow the sentence, and state that `run-manifests` reaches the report as `manifestPath`.
4. **M4-MINOR-2:** document the grammar of the `outputs` map keys in HADOOP.md (DBLP `<rt>/<snapshot>` against `<rt>/<source>/<snapshot>`, and the `work/…` and report keys), so a Phase 6 reader has one written rule. Do not change the keys: that would change behaviour, and the review accepts documenting them.
5. **M1-MINOR-1:** reword the RefineSuite title "identities hold" and the class doc. The identities hold by construction; the exact counter pins and the checks across jobs are the real guards. No logic change.
6. **NITs:**
   - **M1:**
     - NIT-1: a byte-order case using a supplementary character against a character in U+E000-U+FFFF.
     - NIT-2: check the merged contents in the splitter.
     - NIT-3: pin threshold value 2 as accepted, and check that each job calls the reader, through a job setup or the smallest path available.
     - NIT-4: pin `pairsEmittedLevel2 > 0` for the max-40 rerun, if the run reaches it; otherwise explain why not.
     - NIT-5: leave as is, or add one comparator check.
   - **M2:**
     - NIT-1: correct the comment at `BlockingSuite.scala:561-565`.
     - NIT-2: assert job 4's `Counters.Duplicate` in the pipeline test, and soften the comment.
   - **M3:**
     - NIT-1: correct the comment at `LocalSampleRun.scala:19-20`.
     - NIT-2: change the "at most 40 held" wording to 4k+1, or trim earlier; optionally share `countAndTop`.
     - NIT-3: add a small `HadoopDriver` argument test, and reject unknown options if that is cheap.
   - **M4:**
     - NIT-1: correct the wording of the exact-identifiers row.
     - NIT-2: add a pointer to `run-manifests` in the job 7 section.
   - **M5:**
     - NIT-2: fix the label diagnostic wording, and document the overflow case.
     - NIT-3: add the `maxRecordBytes >= 64` refusal to the docs.
   - **M6:**
     - NIT-1: an early threshold check (at least 2) in `runUnsafe`, next to the policy check.
     - NIT-2: say in the docs that job 4 reads the threshold only under refine.
7. **Validate:**
   - Run `testOnly` on the touched suites, then the full `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`.
   - If any curated or report output changes, run the default-policy sample twice and compare it byte for byte, writing `<scratchpad>/hx5-acceptance-summary.txt`. Otherwise state that no output changed.

## Constraints

- No network, AWS or downloads. Leave no background process. Do not edit while a check runs.
- No stage, commit or push.
- Report guard blocks verbatim and never retry them in any form.
- Keep Markdown, `.*` regexes and the test-marker path out of Bash command text.

## Report

Item table with test names, files changed, check result (exit status, counts, time, hash), and the `docs/agents.md` §7 contract.
