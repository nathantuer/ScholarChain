# Work order HX7: hadoop-engineer, last R22 fixes and the DBLP blocking title key

**Authorized by the human 2026-11-15** (decision register, "R22 decisions" 1 and 2). Owner: hadoop-engineer, the only editing agent.

- **Budget:** 60 minutes wall-clock, hard. Run `date` at the start and after every 3-4 edits. When over budget, stop and return FAILED or BLOCKED-ON.
- **Edits:** Edit or Write only. Write only `modules/hadoop/**`. Never edit `tests/**`.
- **Preserve:** all uncommitted work.
- **No contract changes:** no core, contract, dataset or stable-ID change.
- **Runtime:** the full check must stay under 600 s (it was 501 s at HX6). Add no new pipeline run.

Read first: `review-R22-final.md` (findings with file:line), `HX6-report-and-verification.md`.

## Items

1. **F3-MINOR-1 (decision 2):** for DBLP works, job 4 (`BlockingJob.scala:346-347`) must build its title keys from the already-decoded title through the same helper as `normalizedTitle` (`DblpRecordParser.titleNormalizationInput`, or a shared equivalent), so the keys agree with `normalizedTitle`.
   - OpenAlex and Crossref titles still go through core's title rule unchanged.
   - Add a test with a DBLP title holding escaped markup and entities (for example, XML `&lt;b&gt;bold&lt;/b&gt; &amp;amp; x`). The test must show that the title-token and prefix keys agree with `normalizedTitle`, and that they fail if the change is reverted.
   - Confirm that the pinned digests (DBLP, old policies, refine) are unchanged. If any changes, explain it line by line.
2. **F5-MINOR-1:** `HADOOP.md:2219-2222` must say that the manifest path reaches `PipelineResult.manifestPath` and the driver's printed summary, not `counters.json`. Do not add a field.
3. **F2-MINOR-1:** in `HadoopDriverSuite`, write a valid config file into the test's temp directory. Then assert exit 1 and the `malformed --input '…'` message.
4. **NITs:**
   - **F2-NIT-1:** test a malformed `--started-at` (exit 1).
   - **F2-NIT-2:** reject a known option in a value position as a usage error (exit 2), or document that it is not caught.
   - **F2-NIT-3:** test the job 4 mapper under refine with a threshold of 1.
   - **F1-NIT-1:** add a comment on the redundant union.
   - **F3-NIT-1:** reword the comment at `DblpRecordParser.scala:124`.
   - **F5-NIT-1:** change "the driver" to "the pipeline".
   - **F5-NIT-2:** narrow the `largestTeam` wording.
5. **Validate:**
   - `testOnly` on the touched suites.
   - `sbt -batch "tests/testOnly scholarchain.tests.hadoop.HadoopAdversarialSuite"`.
   - The full check: `sbt -batch check > <scratchpad>/hx7-check.log 2>&1; echo "sbt exit=$?"`.
   - If any curated output changed, run the default-policy sample twice and compare byte for byte, writing `<scratchpad>/hx7-acceptance-summary.txt`.

## Constraints

- No network, AWS or downloads. Leave no background process. Do not edit while a check runs.
- No stage, commit or push.
- Report guard blocks verbatim; never retry them.
- Keep Markdown, `.*` regexes and the test-marker path out of Bash command text.

## Report

The §7 contract, with:
- the item table with test names;
- the files changed;
- whether any output changed;
- the final check result: exit status, counts, time and hash.
