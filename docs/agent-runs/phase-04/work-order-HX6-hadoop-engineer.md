# Work order HX6: hadoop-engineer, DBLP title normalization defects D1 and D2 (found by TE1b)

**Authorized by the human 2026-11-12/15** (D1 approval; routine BLOCKED-ON routing per CLAUDE.md rule 3). Owner: hadoop-engineer, the only editing agent.

- **Budget:** 75 minutes wall-clock, hard. Run `date` at start and after every 3-4 edits; stop when over budget and return FAILED or BLOCKED-ON.
- **Edits:** Edit or Write only. Write only under `modules/hadoop/**`.
- **Off limits:** do not edit `tests/**`. Those tests belong to test-engineer and are the acceptance evidence.
- **Work in progress:** preserve all uncommitted work.
- **No contract changes:** no core, contract, dataset or stable-ID change. If the correct fix needs a change to core `title-norm-v1`, stop and return BLOCKED-ON domain-engineer with evidence.

Read first: `TE1-report-and-verification.md`, the failing tests in `tests/src/test/scala/scholarchain/tests/hadoop/HadoopAdversarialSuite.scala` (about lines 140-165), HADOOP.md:170-200, `DblpRecordParser.scala` (around lines 157, 254 and 439).

## Defects

- **D1:** a CDATA title gives `normalizedTitle` "cdata alpha beta gamma". It should be "alpha beta gamma".
- **D2:** a title containing a comment and a processing instruction gives "visible secret words words te1pi hidden here". It should be "visible words here".
- The stored `title` is already correct in both cases. HADOOP.md:192-194 says markup is "removed and decoded exactly once".

## Items

1. **Fix the parser.** Make `normalizedTitle` come from the same decoded title text that `title` uses. CDATA content is kept as text, without the CDATA wrapper. Comments and processing instructions are dropped. Entities are decoded once.
   - Check the other parsed text fields for the same defect: author names, venue fields, `ee` and URL. Fix any that have it, and test each fix in `modules/hadoop` tests.
2. **Sample impact.** Check whether any committed DBLP sample contains CDATA, comments or PIs inside parsed fields. If DBLP outputs change, the HX3 DBLP digests and the HX4 pins must be updated, with each change explained line by line. If nothing changes, say so.
3. **Validate.**
   - Run `testOnly` on the touched hadoop suites.
   - Run `sbt -batch "tests/testOnly scholarchain.tests.hadoop.HadoopAdversarialSuite"`. All 18 must pass.
   - Run the full `sbt -batch check > <scratchpad>/hx6-check.log 2>&1; echo "sbt exit=$?"`. It must stay under 600 s.
   - If any curated output changed, run the default-policy sample twice and compare byte for byte. Write `<scratchpad>/hx6-acceptance-summary.txt`.

## Constraints

- No network, AWS or downloads. Leave no background process. Do not edit while a check runs.
- Do not stage, commit or push.
- Report guard blocks verbatim; never retry them.
- Keep Markdown, `.*` regexes and the test-marker path out of Bash command text.

## Report

The §7 contract, with:
- the root cause;
- the files changed;
- the tests added;
- whether any sample output changed (and the comparison if so);
- the final check: exit status, counts, time and hash.
