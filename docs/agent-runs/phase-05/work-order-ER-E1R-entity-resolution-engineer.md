# Work order ER-E1R: entity-resolution-engineer, repair of review R-ER-E1

**Authority:** the review and repair process (H15), the H16 pattern, and O21 (the interim answers). Owner: entity-resolution-engineer, the only editing agent running.

**Scope:** only the R-ER-E1 findings, in:
- `review/ReviewQueue.scala`, `review/Evidence.scala`, `review/QueueRun.scala`;
- `ReviewQueueSuite.scala`, `review/synthetic/SyntheticQueueFixtures.scala`;
- `src/test/resources/gold-set/queue/LABELING.md`;
- `AdjudicationSettings.scala` (doc only, NIT-8);
- `AdjudicationWiringSuite.scala` (the MINOR-5 rename);
- ER.md §15.

**No labels are created. Never write any `gold-set/labels/` path. No real queue.**

**Off limits:** core, `Pipeline.decideAll`, `Clusters.run`, the formulas, and the template and schema resources; network, AWS and dependencies.

## Rules (H16 pattern)

- **Budget: 40 minutes of editing, hard. Stop editing at the limit.**
  - Run `date` at the start and after every 3 edits.
  - Report unfinished items as not done.
- **Validation:**
  - Run only `sbt -batch "entityResolution/test" > <scratchpad>/er-e1r-test.log 2>&1; echo "sbt exit=$?"`, at most twice.
  - **Do NOT run the full check.**
  - Report as soon as the tests pass.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only.
  - Make no Bash file writes.
  - Tests use temporary directories.
- **Off limits:**
  - no staging or committing;
  - no `pkill`, and no `timeout` wrapper.
  - Report guard blocks verbatim and never retry them.
  - Keep globs, `.*` regex words, Markdown and the test-marker path out of Bash text. Use the Read tool.
- **Tool note:** the Edit and Write tools decode a typed backslash-u escape into the literal character. Use a code-point helper and hex spelling.
- **Scratchpad:** `<scratchpad>`.

## Items (priority order)

1. **MAJOR-1:**
   - derive the item ID and the item order from a separate hash, for example `sha256("er-review-queue-v1/item" LF candidateId)`, independent of the sampling hash;
   - test that the item order is not the sampling order, and that the order does not correlate with stratum on a synthetic world with unequal strata, for example a rank test or a simple check that the first k items are not drawn mostly from the largest stratum;
   - correct ER.md.
2. **O21 Q1 and Q2:**
   - outputs are split into `labeler/` (`queue.jsonl`, `queue.csv`, `labels-template.csv`, with **no `split`**) and `sealed/` (`strata.jsonl`, the split per item, the manifest);
   - update LABELING.md (the labeler receives only `labeler/`) and the tests, including a test that no labeler file contains `split` or a stratum.
3. **MINOR-1:**
   - normalize the output path once and use that same normalized path for the check and for every write;
   - reject any non-ASCII output path;
   - check `labels` segments case-insensitively after normalizing;
   - optionally also check the real path of the nearest existing parent;
   - test `..`, relative and non-ASCII paths, with nothing created.
4. **MINOR-2:** in `queue.csv` only, neutralize cells that start with `=`, `+`, `-`, `@`, a tab or a CR, with a leading `'`. Document it, and leave `queue.jsonl` unchanged. Test it.
5. **MINOR-3:**
   - read the resolution run's manifest;
   - check that `parentRunIds` contains `--hadoop-run`, and record the resolution run ID;
   - hash every part file, and fail on a missing one rather than writing `absent`;
   - refuse with a non-zero exit when the decision join rate is below a documented threshold, for example 90%;
   - store paths relative to the given roots, not absolute paths.

   Test each.
6. **MINOR-4 (O21 Q3):** a warning on stderr, recorded in the sealed manifest, when there are fewer than 200 test items. The target stays at 300. Test it.
7. **MINOR-5 (O21 Q5):** rename the `AdjudicationWiringSuite` test at about :866 so that it describes what it asserts, and remove the unused `res`. Accept the partial coverage.
8. **NITs:**
   - **1:** done by item 2.
   - **2:** percent-encode DOIs in URLs.
   - **3:** add the team size, and state "1-based".
   - **4:** atomic write: a temporary directory, then a rename, then the output.
   - **5:** join by `candidateId` where available; fail on duplicates.
   - **6:** make `Csv.parse` strict.
   - **7:** LABELING.md wording on ORCID and duplicate records.
   - **8:** the doc rule.
   - **9:** document the work-side fields for the labeler.
   - **10:** state in ER.md that ER-E2 recomputes the split.

## Report

The §7 report contract, plus:
- a finding-by-finding table with test names;
- the `entityResolution/test` result line;
- the timing.
