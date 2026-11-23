# Review R-I6 (code-reviewer, 2026-11-22): APPROVE (0 BLOCKER, 0 MAJOR, 2 MINOR, 2 NIT)

Summary by the orchestrator. This is the pre-launch review of the concrete `emr-run` e301 plan: 1 to add, SHA-256 `72d88fe244b3e66caeaf4458211102e17d3051128be953a070c013ae5cfce487`. The evidence is in `emr-run-e301/`.

## Checks

All five checks pass:
1. **Step arguments:** they match SPARK.md §1.0 exactly, and GraphRun accepts every value (roots, run IDs, `startedAt`, config).
2. **Bounds:**
   - `timeout --kill-after=120 2700`, TERMINATE_CLUSTER, no keep-alive, idle 900, no termination protection;
   - 1+1 m5.xlarge on demand;
   - cost: worst case about $0.76 per attempt, about $2.28 for three attempts, under the $3 target.
3. **Sizing:** 10,112 of 12,288 MiB and 4 of 4 vCores fit; the event-log folder and the core-site Region are set.
4. **Inputs:** the upload layout matches what GraphRun reads. The preflight passed. No extra S3 file is needed.
5. **Launch failure or overspend:** none found.

## Findings

1. **F1, MINOR:** the preflight hashed the scratchpad copy of the config.
   - **Resolved by the orchestrator:** `shasum -a 256 emr-run-e301/graph-emr-e301.conf` = `8b1c325e8c185306157f5fe2ec8fb1c74843343181bed3de04c25d4cde89cc6b`, identical to the preflight file. The human uploads the `docs/agent-runs` copy.
2. **F2, MINOR:** the upload script does not compare the jar with the planned `jar_sha256`.
   - **Handled by a manual check** in the human execution block: the jar hash is checked before the upload, and the upload's printed SHA must equal `6b04ed1c…8cd0`.
3. **F3, NIT:** `--started-at` is nominal (`2026-11-22T18:00:00Z`). The real apply time and step times are recorded in the run evidence.
4. **F4, NIT (accepted):** three items stay unverified until the run:
   - S3A credentials on the client-mode driver;
   - EMRFS accepting the `spark-events/` marker;
   - the security-group rules EMR adds at launch.

   Each would fail fast under TERMINATE_CLUSTER.
