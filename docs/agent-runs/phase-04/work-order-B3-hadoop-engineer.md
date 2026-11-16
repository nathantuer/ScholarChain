# Work order B3: hadoop-engineer, R2 NITs, reject-v1 note, diagnostics docs, snapshot-conflict test

**Status: APPROVED by the human 2026-11-08, with the amendments to items 1, 5 and 8 below; dispatched after D1 is verified.** Owner: hadoop-engineer. Only editing agent; runs after D1 is verified. **Wall-clock budget: 75 minutes, hard**, with a checkpoint at about 40 minutes: append a "done / in progress / not started" note under `## B3 progress (temporary)` in `modules/hadoop/HADOOP.md`, removed at the end. Run `date` at start. At 75 minutes stop and return FAILED or BLOCKED-ON with what is done.

You write only `modules/hadoop/**`. File changes through the Edit or Write tools only. No core, contract, schema or stable-ID change: if one is needed, stop and return BLOCKED-ON domain-engineer with the exact proposed change.

**Authority:** `review-R2-code-reviewer.md`; `reject-v1-compatibility-findings.md`; the human decisions of 2026-11-08 in `decision-register.md` ("R2 follow-up decisions").

## Order of work (correctness and regression tests first)

1. **R2-NIT-5, scanner hang test.** Make the MAJOR-1 regression tests fail fast instead of hanging, not at the 840 s Stop-hook bound. **Human requirement: the mechanism must not be able to leave a runaway thread or process behind.** A plain thread or `Future` that is abandoned on timeout does not meet this, because a JVM thread spinning in `fill` cannot be killed. Prefer, in this order:
   - (a) a **bounded design**: the scanner itself has a hard bound (for example a maximum number of consecutive zero-progress reads, or total bytes/iterations proportional to input size) so a regression throws instead of spinning, and the test asserts that bound; or
   - (b) a **safely terminable subprocess**: run the scanner in a forked JVM (`ProcessBuilder` on the test classpath) with a timeout, `destroyForcibly()` and `waitFor` on timeout, and a `finally` that guarantees the process is gone.
   State which you chose and show it terminates: for example against a deliberately spinning stub inside the test (not by reverting production code), and show no thread or process remains afterwards.
2. **R2-NIT-3, job 2 attribute detection.** Identify `source-work-attributes` input from the driver's input list (configuration or input split path compared with the paths the driver added), not by a path-segment match. Regression test: an output root whose path contains `source-work-attributes` still gives correct output.
3. **Snapshot-conflict condition (human decision 4).** Add a test, if not already present, with two snapshots where key K conflicts and key U does not: every copy of K is rejected as `SNAPSHOT_CONFLICT` with provenance (source, snapshot, input URI, locator, run ID) per copy; U and its team, pairs and attributes are written unchanged; counters balance. Name the test in the report.
4. **R2-NIT-4.** A pipeline-level test that reject lines from jobs 2 and 3 carry the real input URI, line-offset locator, source and snapshot.
5. **R2-MINOR-2 (human decision 2).** Keep the label `reject-v1`. In `HADOOP.md`, add a short version note: the code set was finalized before any release (evidence in `docs/agent-runs/phase-04/reject-v1-compatibility-findings.md`; the earlier set exists only in the unaccepted local checkpoint `b58a0e9`); from Phase 4 acceptance, any incompatible change to codes or fields requires `reject-v2` or a later label, with `v1` kept readable. (Human decision, 2026-11-08.)
6. **Diagnostics documentation (human decision 5, provisional).** In `HADOOP.md`, for `field-diagnostic-v1` and `dblp-snapshot-conflict-v1`: a table of every exact code, every field, the provenance fields, the counter names, and the tests that cover each code. Mark both "provisionally accepted 2026-11-08" and keep them provisional (do not describe them as final or frozen). If any code has no test, add one or list it as untested.
7. **Docs NITs:** R2-NIT-1 (remove the `key=<record key>` locator from the docs, or produce it); R2-NIT-2 (fix the `L` value docs to `K`/`Values.located`; delete `Values.line` if unused); R2-NIT-6 (state that `line-offset=` is a byte offset in the decompressed stream, or whatever the code actually measures; check it).
8. **Retention: RESOLVED by the human, Option A (2026-11-09, B3 rerun).** Do **not** stop on the `promote` rename or the committer's `_temporary/` cleanup; both are approved:
   - the pipeline may move completed part files from `_work/` into `curated/`, `rejects/` and `reports/` as normal output promotion;
   - Hadoop may clean up its own internal `_temporary/` scratch;
   - nothing else is deleted automatically: no completed output, retained evidence, rejects, reports or other remaining `_work/` contents.
   Do: correct `HADOOP.md` (line 253 "never deletes or overwrites anything" is wrong; line 238) to state these distinctions exactly, and add a test that runs the local pipeline and asserts the resulting layout: destinations hold the promoted parts and `_SUCCESS`; `_work/` holds what `HADOOP.md` says it holds (e.g. job 1's attribute working files, empty dirs, Hadoop `_SUCCESS`) and no `_temporary/`; nothing under `rejects/`/`reports/` was removed. Stop as BLOCKED-ON human only if you find any **other** automatic deletion not covered above.
   Original item 8 text (first B3 run), kept for the record: do this check **first, before item 1**. Find every code path in `modules/hadoop/src/main/**` that deletes, renames away or overwrites anything under `rejects/`, `reports/` or `_work/` (including temporary work outputs). `HADOOP.md` must say no automatic deletion happens and cleanup needs explicit human authorization. **If existing code conflicts with that policy, do not change that code: stop immediately and return `STATUS: BLOCKED-ON` the human, with file:line evidence, what is deleted and when.** Test-only temp directories under the test's own scratch location are not in scope; list them anyway.

## Constraints

Do not change stable-ID formulas, core contracts, v1 semantics, or the `reject-v1` field set. Bounded tests; no network, no AWS, no large downloads. No stage, commit or push; no destructive git command. Report guard blocks verbatim; do not rephrase or script around them.

## Validate and report

- `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`: exit code, per-module counts, `markTestRun` hash.
- `git diff --stat` for `modules/hadoop`, and new files.
- A table of each item above: done, partly done, or not done, with test names.
- The `docs/agents.md` §7 contract.
