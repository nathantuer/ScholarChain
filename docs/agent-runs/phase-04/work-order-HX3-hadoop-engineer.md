# Work order HX3: hadoop-engineer, R19 fixes and the year-free work key

**Authorized by the human 2026-11-14** (decision register, "HP3 and R19 decisions" 1-4). Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 150 minutes, hard.** Run `date` at start and after every 3-4 edits; stop when over budget and return FAILED or BLOCKED-ON with the item table.

Edit or Write only (no scripted edits). Write only `modules/hadoop/**`. Preserve all uncommitted work. No core, contract, dataset or stable-ID change (if one is needed, return BLOCKED-ON with evidence).

Read first: `review-R19-sliced.md` (every finding, with file:line), `decision-register.md` "HP3 and R19 decisions", `HP3-report-and-verification.md`, HADOOP.md "`refine-then-chunk-v1`".

## Items, in order

1. **Human decision 2: work key order.**
   - Under `refine-then-chunk-v1`, work level 1 becomes `title-token-pair-v1` (year-free).
   - Level 2, used only inside a level-1 group that is still oversize, becomes `title-token-year-v1`.
   - Then the `chunk-sorted-v1` fallback.
   - Decide the companion for prefix blocks (`title-prefix-year-v1`) consistently: either a year-free level 1 plus a year level 2, or document why not.
   - Update the design note, the tests and the loss accounting. The author-mention keys are unchanged.
2. **Self-pair (raised by V2, unchecked).** Can one member enter one refined block twice, for example two coauthors with the same `name-coauthor-v1` key? Can `CandidatePairsReducer` (`CandidateJobs.scala:600-606`) then emit `left == right`? Check, add a test that reproduces the case, and fix it (de-duplicate members per block, and/or guard in the reducer and count what the guard removes).
3. **V1-MINOR-1:**
   - Make the reducer memory bound true: flush the residual `chunk1` when the first section-1 entry arrives, or measure the total held across buffers.
   - Make `maxHeld` (or a new metric) report the total.
   - Add a test that fails if the bound is broken.
   - Correct the doc at `RefineJob.scala:247` and in HADOOP.md.
4. **Human decision 3:** document in HADOOP.md (refine section and counters) that EMITTED is a lower bound and NOT_EMITTED an upper bound for level-2 pairs, with the reason. No code change.
5. **V1-MINOR-3 and V1-MINOR-4:**
   - Measure on the sample run the extra `candidate-blocking` shuffle records and bytes from coauthor contexts, and the size of the token-size map.
   - Report both figures.
   - Bound or restrict them if that is cheap and stays deterministic (for example, restrict the token-size map to tokens that occur in oversize members). Otherwise document the bound and the full-scale risk in HADOOP.md.
6. **V3-MINOR-1:** make the U1-MINOR-1 test fail when any of the read rules at `UnroutedIdentifiers.scala:251-254, 276-278` is removed (for example, a number value at each label path, or pin `Consumed` for those patterns directly). Cover `subject[]` and Crossref `affiliation[].name`.
7. **V4-MAJOR-1 and V2-NIT-1 (docs):** add HP3's outputs to every inventory:
   - in HADOOP.md: the reports list, the directories table, the `_work` "holds only" text, the version-label list and the retention text;
   - in the `HadoopPipeline.scala` comments: the job graph and numbering (the jobs after `candidate-refine` are 10 to 12), the object and `run` docs, and the reports and paths lists.

   Check whether the run-layout or retention test asserts the new `_work` directories; if not, add that.
8. **V4-MINOR-1 and V4-MINOR-2:** fix the job 5 reconciliation text (the occurrences include `candidate-refine` `PAIR_OCCURRENCES`). Fix the reducer-memory bound and the `blockKeyCount` definition so they cover refined and parent-scoped keys.
9. **NITs:**
   - V1-NIT-1: record the prefix length in the prefix-year key, or document why not.
   - V1-NIT-2: check `<= teamThreshold` against `MentionTeamsJob`'s definition of an oversize team, and align or document.
   - V4-NIT-1 to V4-NIT-4.
10. **Acceptance sample run, again.**
    - Keep the full check under 500 s.
    - Run `LocalSampleRun` twice with the same run ID under the default policy, and once with `chunk-sorted-v1`, with the same parameters as HP3.
    - Compare every data file byte for byte, naming every file that differs and why.
    - Report the same README Phase 4 list as HP3, plus the WORK_WORK and MENTION_MENTION counts under both policies, and the before and after refinement blocking-group figures per level.
    - **Write a plain-text summary of these figures** (the per-job counters, the oversize and refined block report lines, the identities) to `<scratchpad>/hx3-acceptance-summary.txt`, so the orchestrator can archive it as evidence (R19 V4 could not verify the HP3 figures).

## Constraints

- No network, AWS or downloads; leave no background process. Run sbt in the foreground (`testOnly` first, full check last). If the Bash tool moves a command to the background, wait for it; do not edit while a check runs.
- No stage, commit or push. Report guard blocks verbatim; never retry a blocked command in any form.
- Keep Markdown, `.*` regexes and the test-marker path out of Bash command text (use `grep -E` patterns without a dot directly before `*`). macOS has no `timeout`.

## Validate and report

Report:
- the result of `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"` (exit status, counts, total time, hash);
- the item table with test names;
- the item 10 sample-run report and the summary file path;
- the files changed;
- the `docs/agents.md` §7 contract.
