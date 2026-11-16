# Work order PD1: hadoop-engineer, R7 cleanups and README job 4 (bounded researcher and work blocking)

**Authorized by the human 2026-11-11** ("Continue making progress toward completing Phase 4 using the existing approved contracts"). Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 150 minutes, hard.** Run `date` at start and after every 3-4 edits; stop immediately when over budget and return FAILED or BLOCKED-ON with the item table.

File changes only with the Edit or Write tools (no scripted edits). Write only `modules/hadoop/**`. Preserve all uncommitted work (no `git checkout`, `restore`, `stash`, `reset`). No core, contract, schema or stable-ID change: if needed, stop that item, report BLOCKED-ON domain-engineer with the exact change, and continue.

**Numbering:** "job 4" here is README Phase 4 job 4 ("Researcher and work blocking"). `HADOOP.md` currently numbers internal jobs differently; add a clear mapping table between internal job names and README job numbers as part of item 2.

**Authority:**
- README Phase 4 job 4 and "Required operational behavior": counters for oversize blocks; explicit partition strategy; compression; determinism. The README report also asks for the "largest observed blocking group".
- P4-2 (Hadoop owns distributed blocking and bounded candidate generation; no scores or decisions) and P4-9 (pathological blocking groups: a deterministic, documented, measurable policy, with any candidate loss reported).
- CONTRACTS.md §2.2, §2.3 (`BlockingKeys`, `blocking-keys-v1`, and Hadoop-defined functions under the same syntax), §5.3 (`MatchCandidate`, consumed in PD2), §7.1, §8.1 (`max-block-size`, `oversize-block-policy`, the `blocking.*` keys, `reduce-tasks`).
- `review-R7-code-reviewer.md`.

## Items, in order

0. **R7 cleanups (README job 2):**
   - MINOR-1: make the static "consumed" patterns conditional on what the normalizer actually read, or list each case as a documented exclusion with a test;
   - MINOR-2 (hadoop side): when `grants` is present but `funders`/`awards` are absent, report the grants IDs (do not only count them as `EXCLUDED`); test;
   - NIT-1 to NIT-6 as described in R7 (NIT-4: a bounded depth, or document the limit; NIT-6: cap `message`).

   Leave R7-MINOR-3 (`license_id`) and MINOR-4 unchanged: they are with the human.
1. **Design note first.** Before coding job 4, add a short `HADOOP.md` section for README job 4 covering:
   - inputs (DBLP author mentions and works from job 1; OpenAlex/Crossref mentions and works from README job 2);
   - entity kinds blocked (mentions for `MENTION_MENTION`, source works for `WORK_WORK`; no person records, X2 deferred);
   - the block-key functions emitted (core `name-surname-initial-v1`, `title-prefix<n>-v1`, `title-token-v1`, plus any Hadoop-defined functions under the §2.3 syntax, each with a version);
   - the mapper and reducer key-value contract, partitioning and compression;
   - the oversize-block policy name(s) implemented and exactly what each does with a block larger than `max-block-size` (deterministic sub-blocking or capping), how every candidate pair **not** emitted is counted and reported (P4-9), and the rejection of unknown policy names at job setup;
   - the output: a hadoop-owned working output under `_work/` (input to PD2) plus a `reports/` block-size report. **No curated record type**: blocks are not a core contract.
2. **Implement README job 4** as a real `org.apache.hadoop.mapreduce` job (or jobs) following the design note:
   - deterministic output, no mutable shared state;
   - counters: input, blocks, block keys, oversize blocks, candidate pairs implied, candidate pairs emitted, candidate pairs not emitted by policy, largest block size, plus the README-required names;
   - a report listing the largest observed blocking groups.
3. **Tests:**
   - unit tests for each key function used and for the policy (exactly at `max-block-size`, one over, very large);
   - a pipeline test on the Phase 4 fixtures, including `dblp-phase4-common-name.synthetic.xml` (the pathological common-name block) and the giant team, asserting block sizes, the counters, the reported loss and determinism (two runs);
   - an unknown policy name fails at setup.
4. **Wire it into `HadoopPipeline`** and `LocalSampleRun`. Keep pipeline-test runtime small (`sbt check` already takes about 6-19 min).

## Constraints

- No network, AWS or large downloads; no whole-disk `find`; leave no background process.
- No stage, commit or push.
- Report guard blocks verbatim; do not retry a blocked command in any reworded or narrowed form. Keep Markdown, `.*` regexes and the test-marker path out of Bash command text.

## Validate and report

- `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`: exit code, per-module counts, `markTestRun` hash.
- `LocalSampleRun` counters for job 4 (two runs, showing determinism); the largest blocking group observed; block-size distribution.
- An item table with test names; files created and modified; the `docs/agents.md` §7 contract.
