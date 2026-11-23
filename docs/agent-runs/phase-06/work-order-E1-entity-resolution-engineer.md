# Work order E1: entity-resolution-engineer, run completion marker and run h3

**Authority:** G6-0, D4-4 and D4-6 (`docs/agent-runs/phase-06/decision-register.md`). Depends on the core contracts of work order C1C2 (`RunComplete`, `ResolutionLayout`, `ResolvedWork` v1, `CONTRACTS.md` §6 additions). Read those first.

**Offline only. No AWS, no Bedrock, no labels.** Owner: entity-resolution-engineer, the only editing agent running.

## Items

1. **Marker.** In `ResolveRun`'s write step, after every output file and every `_SUCCESS` is written in the temporary run directory, and before the single rename:
   - build `RunComplete` with core's builder over every file in the temporary directory except the marker itself (relative paths, sizes, sha256, record counts for `.jsonl.gz` files), with:
     - `stage` = `entity-resolution`;
     - `parentRunIds` = the Hadoop run ID;
     - `policyVersions` = the run manifest's `policyVersions`;
     - `codeVersion` = the manifest's;
   - write it as `_RUN_COMPLETE.json` (canonical JSON line plus `\n`) as the last file, through a temporary file and a move inside the temporary directory;
   - then publish by the existing rename.
   - A failure to build or write the marker fails the run (exit 1) and publishes nothing.
   - Use the core path name from `ResolutionLayout`. Bump `codeVersion` to `scholarchain-entity-resolution/er-e1`.
2. **Core `ResolvedWork`** (D4-6). Write `resolved-works` through the core `ResolvedWork` v1 codec and validator. The bytes must not change: the same field set and canonical JSON. Keep `ResolvedWorks.errors`, or delegate it to the core validator, with the existing tests passing.
3. **Tests** (temporary directories only, synthetic inputs as in the existing runner suites):
   - a successful run has `_RUN_COMPLETE.json`, and core's verify function reports no mismatch against the published directory;
   - the marker lists every file and not itself;
   - record counts equal the line counts;
   - two runs into different roots give identical markers except for the entries of files that legitimately differ (`run-manifest.json`);
   - a forced failure before the move publishes nothing;
   - `resolved-works` bytes are unchanged.
   - Update ER.md (§11.2, §13.5, and the O5/DP-4 notes) to describe the marker and `er-layout-v1`, citing D4-2, D4-4 and D4-6.
4. **Run h3** after the tests pass. Use the regenerated Hadoop tree `<scratchpad>/p6/hadoop-run-r` (work order P6-0, verified by the orchestrator) and the same arguments as h1, **including the same run ID**, so that every record is directly comparable:
   ```text
   sbt -batch "entityResolution/runMain scholarchain.er.ResolveRun <scratchpad>/p6/hadoop-run-r run1:5a1e3c00-0000-4000-8000-000000000005 <scratchpad>/p6/er-run-h3 run1:5a1e3c00-0000-4000-8000-0000000000e1 2026-11-16T00:00:00Z er-v1"
   ```
   - No adjudication flags: h1 used none (mode disabled by default). Check this against ER.md §13.6 and §14 and report what you find.
   - Log to `<scratchpad>/p6/er-run-h3.log`.
5. **Compare h3 with h1**, read only. h1 is at `<scratchpad>/p5-er-run-h1/derived/entity-resolution/run=run-5a1e3c00-0000-4000-8000-0000000000e1`.
   - For every file present in both: byte-identical or not, with sha256.
   - Every file present in only one.
   - For each file that differs: what differs. Expected: `run-manifest.json` (output root, start time, `codeVersion`, output parameters) and the new `_RUN_COMPLETE.json`.
   - Expected identical: every `part-*.jsonl.gz`, `resolved-works.jsonl.gz`, `_SUCCESS`, `summary.json`, `coverage.json`, `conflict-groups.json`, `cluster-report.json`.
   - Report the record counts of each JSON Lines folder in both.
   - Say "matches" only for what the comparison establishes. **If any substantive record differs, stop and report it. Do not adjust anything to make it match.**

## Rules

- **Read only:** h1, the Hadoop trees, `<private-backup>/`, and every Phase 5 evidence folder. Writes go only to `modules/entity-resolution/**` (code, tests, ER.md) and `<scratchpad>/p6/`.
- **Do not change** the policy, thresholds, features, clustering, prompts, adjudication, stable IDs or any output other than the marker and `codeVersion`.
- **No labels:** never open `gold-set/labels/` or the private queue root.
- **Validation:** run `sbt -batch "entityResolution/scalafmt; entityResolution/Test/scalafmt"` once. Then run `sbt -batch "entityResolution/test" > <scratchpad>/p6/e1-test.log 2>&1; echo "sbt exit=$?"`, at most twice. Check with `ps` that no other sbt JVM is running before each sbt run. No full check; the orchestrator runs it.
- **Off limits:** core, build files, staging or committing, `pkill`, `timeout`.
- **Budget: 60 minutes, hard.**
- **Guard blocks:** report verbatim; never retry them.
- **Report:** the report contract in `docs/agents.md` §7, with the comparison table.
