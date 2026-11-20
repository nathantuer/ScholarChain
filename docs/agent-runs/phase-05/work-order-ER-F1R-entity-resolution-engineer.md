# Work order ER-F1R: entity-resolution-engineer, repair of R-ER-F1

**Authority:**
- **H21:** no merge when verified identifiers conflict.
- **The review:** `review-R-ER-F1.md`.

This is a narrow repair of a confirmed MAJOR. Owner: entity-resolution-engineer, the only editing agent running.

## Read first

`review-R-ER-F1.md`, `ER-F1-report-and-verification.md`, ER.md §5.1 (K1, about :255-290) and §12.7, `cluster/SharedIdMerge.scala`, `cluster/Clusters.scala` (`violations`, `forbiddenPairs`), `exact/ExactPolicy.scala` (`ConflictReport.groupKeys`), and the three suites.

## Items

### 1. MAJOR-1

- A shared identifier whose K1 group key (`<ns>:<value>`) is in `ConflictReport.groupKeys` is **not verified**, at both the work and researcher levels. It goes to `UNMERGEABLE_UNVERIFIED_SHARED_ID`, and the run fails closed.
- Also refuse a merge, with `UNMERGEABLE_CLUSTER_CONFLICT`, when a pairwise decision stored as CONFLICT connects members of the clusters being joined. R-ER-F1 Q5 is answered here only for CONFLICT, per H21. Do not block on REJECTED; that stays a human question.
- Thread the conflict report through the existing parameters. Do not compute K1 again.
- **Tests, at both levels:**
  - the reviewer's example (a {A100, O1}, b {A100}, c {A100, O2} in another cluster), built through `ConflictGroups.detect`, is not merged and fails closed;
  - the work-level analogue (a shared DOI that is a K1 key);
  - a CONFLICT decision between the clusters blocks the merge.

### 2. MINOR-2

Add tests for:
- 3 or more work clusters joined through two different shared IDs, which merge as one component;
- a component where a 2-cluster subset would pass but the whole fails, which gives exactly one `ClusterUnmergeable` and no partial merge;
- a researcher group of 3 or more clusters.

### 3. MINOR-3

A `w1:doi:X` carried by a record that does not itself hold DOI X gives `UNMERGEABLE_UNVERIFIED_SHARED_ID`.

### 4. NITs 4–7

- **NIT-4:** an explicit fail-closed check on a non-empty `unmergeable` in `resolveClusters`, with a test.
- **NIT-5:** document in §12.7 and §13.4 that the F9 check now sees merged work clusters.
- **NIT-6:** ER.md §13.5 and §13.3.
- **NIT-7:** fix the scaladoc placement.

## Out of scope

- The R-ER-F1 questions Q1–Q4, which go to the human.
- The real run (ER-F2).
- Any change to scoring, thresholds, the pairwise pipeline, the eval harness, the queue generator or core.

## Rules (H16 pattern)

- **No labels are created.** Never write any path under `gold-set/labels/`. Synthetic fixtures go only in temporary directories.
- **No real-data run.** No network, AWS, live model calls, downloads or dependency changes.
- **Budget: 30 minutes of editing, hard.** Run `date` at the start and after every 3 edits.
- **Validation:** only `sbt -batch "entityResolution/test" > <scratchpad>/er-f1r-test.log 2>&1; echo "sbt exit=$?"`, at most twice. Do NOT run the full check.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only.
- **Off limits:** core; staging or committing; `pkill`; `timeout` wrappers.
- **Guard blocks:** report them verbatim and never retry. Keep globs, `.*` regex words, Markdown and the test-marker path out of Bash text.
- **Pending human decisions stay open.**
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 contract, plus:
- an item table with the status and test names for each item;
- the `entityResolution/test` result line;
- every `date` reading.
