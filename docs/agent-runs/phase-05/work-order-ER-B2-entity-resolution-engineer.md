# Work order ER-B2: entity-resolution-engineer, local resolution run, outputs, run manifest

**Authorized by the human 2026-11-15** (`prompt.md` §3 item 11, §4 "ER-B"; decision register H3, O4, O5). Owner: entity-resolution-engineer, the only editing agent running. It runs after ER-B1 is verified and reviewed.

## Rules

- **Budget:** 60 minutes wall-clock, hard. **Stop at the limit rather than overrun (H15).**
  - Run `date` at the start and after every 3-4 edits.
  - **At 40 minutes, stop editing** and start the final check.
  - Run `sbt -batch "entityResolution/test"` early: after the runner compiles, and again after the tests.
  - When over budget, stop and return FAILED or BLOCKED-ON, stating what is done.
  - If the harness moves the final check to the background, wait for its completion notice, then read the log result and the markTestRun hash and report immediately.
- **Scratchpad:** `<scratchpad>`.
- **Writes:** only `modules/entity-resolution/**` in the repository. Run outputs go only under the session scratchpad. Never write any `gold-set/labels/` path.
- **Off limits:** no network, no AWS, no new dependency. Leave no background process. Do not stage, commit or push. Report guard blocks verbatim and never retry them. Keep Markdown and `.*` out of Bash command text.
- **Machine note:** the full check takes about 1500–1700 s at present. Run it once, at the end, in the foreground.

## Read first

- `ER.md` (as updated by ER-AR and ER-B1).
- `HP5-report-and-verification.md`, and `modules/hadoop/HADOOP.md`, section "Phase 5 evaluation run".
- `CONTRACTS.md`: `RunManifest` (`Records.scala:375-390`) and §6 (JSON Lines envelope, gzip parts, `_SUCCESS`).

## Deliverables

1. **Runner `scholarchain.er.ResolveRun`.** Arguments, all required with no defaults:
   - the curated root;
   - the Hadoop run to read (as in ER-AR);
   - the output root;
   - the entity-resolution run ID (`run1:<uuid>`);
   - `decidedAt` (ISO-8601 UTC);
   - the policy version, which must equal a known version (for example `er-v1`).

   Exit 0 on success, 1 on a run failure, 2 on a usage error. The usage text is in Scaladoc.
2. **Outputs under the O5 layout** (`{out}/derived/entity-resolution/run=<run>/`):
   - `match-decisions/part-00000.jsonl.gz`: every decision (ACCEPTED, REJECTED, UNRESOLVED, CONFLICT), sorted by `decisionId`, in canonical JSON Lines through the core codec, then `_SUCCESS`;
   - `conflict-groups.json`: the K1 report;
   - `coverage.json`: namespace and feature coverage, including "citation coverage unavailable";
   - `summary.json`: counts by kind × outcome × path × state, unresolved rate per kind, `LLM_ELIGIBLE` counts, missing-feature counts;
   - a core `RunManifest` (`run-manifest.json`): `parentRunIds` = the Hadoop run; `policyVersions` = every entity-resolution version label; `parameters` = thresholds and the run arguments; `inputs` = the curated root's match-candidates, mentions, works and exact-identifier directories.
   - Write atomically: write to a temporary directory, then rename.
3. **The run on the real HP5 data:**
   - Run `ResolveRun` twice, on run A of HP5 (`<scratchpad>/p5-real-run-a`, Hadoop run `run1:5a1e3c00-0000-4000-8000-000000000005`):
     - entity-resolution run ID `run1:5a1e3c00-0000-4000-8000-0000000000e1`;
     - `decidedAt` `2026-11-16T00:00:00Z`;
     - output roots `<scratchpad>/p5-er-run-a` and `<scratchpad>/p5-er-run-b`.
   - Compare the outputs byte for byte. Expected: identical, except files you document as root-dependent.
   - Report the `summary.json` contents, the run time and the peak memory if observable.
   - Document the exact command in ER.md.
4. **NIT-R2 (review R-ER-AR):** the runner builds the K1 `ConflictReport` with `ConflictGroups.detect(idx.occurrences)` from the **same** `CuratedIndex` it resolves. No main-code path uses `ConflictReport.empty`. Test this.
5. **R-ER-B1-3 carry-overs (amended 2026-11-17):**
   - **MINOR-F:** correct ER.md:398-400. MINOR-C changes feature values: DIFFERENT is kept, so probabilistic outcomes can move between REJECTED, UNRESOLVED and the band, but never to ACCEPTED.
   - **MINOR-G:** pipeline tests showing that ORCID {A, A-url} against {A}, and {A, invalid} against {A}, each end as `path:exact-id` ACCEPTED.
   - **NIT-B:** `PipelineRulesSuite.scala:255` asserts `== -1.0`.
   - **NIT-C:**
     - the ER.md descriptor notes include `pipeline.dbA1` and `pipeline.exactId.multiValued`;
     - make the multi-valued descriptor say that it counts normalized valid values, which re-pins the digest, so report the old and new values;
     - ER.md:17 summarizes all of `er-pipeline-v1`.
   - The runner must call `Pipeline.decideAll` (ER-B1) with policy `er-v1`, which exists only as the interim O9 policy. Record the policy digest in the run manifest's `parameters`.
6. **Tests:**
   - The runner's argument errors (exit 2).
   - An end-to-end run on a small synthetic curated tree built in the test with core types: output layout, ordering, `_SUCCESS`, manifest fields, byte determinism across two runs.
   - Every output decision passes the core validator.

## Validate

1. `sbt -batch "entityResolution/test"`.
2. The two real runs and the comparison.
3. Run once, in the foreground:

   ```
   sbt -batch check > <scratchpad>/er-b2-check.log 2>&1; echo "sbt exit=$?"
   ```

## Report

The §7 contract, plus:
- the commands;
- the output tree listing;
- the `summary.json` of the real run;
- the determinism result;
- the test counts;
- the check result: exit status, time and hash.
