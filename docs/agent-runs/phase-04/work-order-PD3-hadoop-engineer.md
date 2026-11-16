# Work order PD3: hadoop-engineer, R9 cleanups for README jobs 4 and 5, and the final sample run

**Authorized by the human 2026-11-11** ("Continue making progress toward completing Phase 4 using the existing approved contracts"). Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 120 minutes, hard.** Run `date` at start and after every 3-4 edits; stop immediately when over budget and return FAILED or BLOCKED-ON with the item table.

File changes only with the Edit or Write tools (no scripted edits). Write only `modules/hadoop/**`. Preserve all uncommitted work (no `git checkout`, `restore`, `stash`, `reset`). No core, contract, schema or stable-ID change, and no new job: cleanups only. If a core change is needed, stop that item and report BLOCKED-ON domain-engineer.

Authority: `review-R9-code-reviewer.md`; README Phase 4 "Required operational behavior"; HADOOP.md "Job 4" and "Job 5".

## Items, in order

1. **R9-MINOR-4 first (test runtime):** bring the full `sbt -batch check` well under the 840 s Stop-hook bound (target under 500 s on this machine), without losing coverage: for example, share one pipeline run between suites, or run job 5 on fixtures without the 1000-author giant team where the giant team is already covered by job 4 and job 6 tests. Report the before and after suite times.
2. **R9-MINOR-1:** tests for job 5's failure and edge paths: a map-side `SCHEMA_FAILURE` in each of the three jobs, the profile-conflict branch, a member without a record, and the validator-reject branch of `match-candidates`.
3. **R9-MINOR-2:** for jobs 4 and 5, either increment the README-named standard counters (`CONFLICT_RECORDS`, `EMITTED_PAIRS`) from the real values, or document in HADOOP.md exactly which counter carries each README-named value for each job. Prefer incrementing; test it.
4. **R9-MINOR-3:** state in the `blockKeyCount` definition (HADOOP.md and code doc) that it counts the written blocks that emitted the pair and so depends on `max-block-size` and the oversize policy. Do not change the feature-set version unless the value changes.
5. **R9-NIT-1, NIT-2, NIT-4:** correct the `MEMBERS_WITHOUT_RECORD` double count or its documentation; a test pinning offset order of job 4 rejects (at least two rejects in one file); the HADOOP.md memory-bound note for the `match-candidates` reducer.
6. **R9-NIT-3, last:** after `sbt -batch check` passes, run `LocalSampleRun` twice on the final code (same run ID, reduce tasks 2, max-block-size 50, `chunk-sorted-v1`) into two scratchpad roots. Compare every data file with `cmp`, naming every file that differs and why. Report the job 4 and job 5 counters, candidates per kind, feature omissions, the largest blocking group, the maximum team size and the largest pair expansion (README Phase 4 report list).

## Constraints

- No network, AWS or large downloads; no whole-disk `find`; leave no background process. Do not wait on background notifications: run commands in the foreground (a single tool call may take up to 600 000 ms; run `testOnly` subsets first, and the full check last).
- No stage, commit or push.
- Report guard blocks verbatim; do not retry a blocked command in any reworded or narrowed form. Keep Markdown, `.*` regexes and the test-marker path out of Bash command text. macOS has no `timeout` command.

## Validate and report

- `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`: exit code, per-module counts, total duration, `markTestRun` hash.
- The item 6 sample-run results.
- An item table with test names; files created and modified; the `docs/agents.md` §7 contract.
