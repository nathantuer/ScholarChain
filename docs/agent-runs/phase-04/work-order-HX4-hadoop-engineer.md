# Work order HX4: hadoop-engineer, R20 fixes

**Authorized by the human 2026-11-14** (decision register, "R20 decision"). Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 90 minutes, hard.** Run `date` at start and after every 3-4 edits. When over budget, stop and return FAILED or BLOCKED-ON with the item table.

- Edit or Write only; no scripted edits.
- Write only `modules/hadoop/**`.
- Preserve all uncommitted work.
- No core, contract, dataset or stable-ID change.
- Keep the full check under 500 s. Add no new pipeline run to the test suite; extend existing shared runs instead.

Read first: `review-R20-sliced.md` (findings with file:line), `HX3-report-and-verification.md`.

## Items, in order

1. **W2-MINOR-1:**
   - Assert `ScholarChain.CandidatePairs` `DUPLICATE_MEMBERS_MERGED == 0`, and the refine `DUPLICATE_ENTRIES == 0`, on an existing shared pipeline run.
   - Add a test with crafted input that runs `CandidatePairsReducer` itself, or the smallest job path, with a duplicated member. It must show the merge is counted and no self-pair is written, so that reverting the call at `CandidateJobs.scala:620` to a plain append fails the test.
2. **Old-policy output pin:** add (or name, if one already exists) a test that pins the `chunk-sorted-v1` and `skip-oversize-v1` block, member, pair and candidate outputs, using a digest or golden on an existing shared run or a small crafted run. If HP3 or HX3 changed those outputs, explain why; the sample-run comparison says only the `policy` field and the chunk sub-blocks differ.
3. **W3-NIT-2:** a team of exactly the threshold size must be treated the same by `mention-teams` (oversize flag) and job 4 (coauthor contexts). Test it through both call sites, not only through `Teams.isOversize`.
4. **NITs:**
   - W1-NIT-1: assert `n2 >= 0`, or document the defensive path.
   - W2-NIT-1: record the refine level order in the run-manifest parameters, for example `refine-work-levels=title-token-pair-v1,title-token-year-v1`. No contract change; parameters are free-form, so confirm that against core's manifest validation by reading it.
   - W2-NIT-2: state "per task, summed" for `TOKEN_SIZE_CHARS` in HADOOP.md.
   - W3-NIT-1: correct the comment at `HP3CarryOverSuite.scala:127-143`.
   - W3-NIT-3: use one default for the threshold key in both jobs.
   - The two W4 questions: state the definition of `membersWithoutLevel2Key` in HADOOP.md, and qualify "complete" in the acceptance-summary wording, because Hadoop omits counters that are 0. Do not rewrite the archived summary.
5. **Validate:**
   - Run `testOnly` on the touched suites, then the full `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`.
   - Run no new sample run unless item 4's manifest change alters output. If it does, run the default-policy sample twice, compare byte for byte, and write the figures to `<scratchpad>/hx4-acceptance-summary.txt`.

## Constraints

- No network, AWS or downloads.
- Leave no background process.
- Do not edit while a check runs.
- No stage, commit or push.
- Report guard blocks verbatim and never retry them in any form.
- Keep Markdown, `.*` regexes and the test-marker path out of Bash command text.

## Report

- Item table with test names.
- Files changed.
- Check result: exit status, counts, time, hash.
- The `docs/agents.md` §7 contract.
