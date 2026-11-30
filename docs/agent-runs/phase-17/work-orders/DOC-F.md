# Work order DOC-F: final documentation revision (Phase 17)

- **Owner:** documentation-engineer.
- **Dispatched:** 2026-11-30, 13:47 CST.
- **Wall-clock budget:** 75 minutes. At the budget, return a partial status report (FAILED or BLOCKED-ON, stating what is done and what is not).
- **Scope:** edit only your owned paths: `README.md`, `docs/**` except `docs/agents.md`, `docs/agent-runs/**` and `docs/incidents/**`; and `reports/**`.
  - Do not touch source, tests, build, infrastructure, scripts, `releases/`, or any record under `docs/agent-runs/`.
  - No AWS, no network, no paid calls, no Git mutations. Non-cloud command replay only.

## Rules

- Write only from verified repository state and the archived evidence named below. **Never invent results.**
- Where a result does not exist, write "not demonstrated" or "not executed", with the reason. Remove every `PENDING` / `PENDING-LIVE` marker by replacing it with the final status. If a value is unknown, say "unknown" and why.
- Keep `docs/assignment.md` byte-identical (sha256 `6a0edd…2695`).
- Every claim about results cites a record path (file, and row ID where there is one).

## Evidence to use (all in the repository)

- `docs/agent-runs/phase-14/decision-register.md`: rows H14-31..H14-63, the live window from start to teardown.
- `docs/agent-runs/phase-14/cleanup-evidence.md`: D20 inventory before and after, retained state, provisional cost.
- `docs/agent-runs/phase-14/local-e2e-validation.md`: today's local runs.
- `docs/agent-runs/phase-14/verification/full-check-4.md`: the last full `sbt check` (4,585 tests).
- `docs/agent-runs/phase-17/decision-register.md`: Phase 17 events. The fresh-clone `sbt clean check` of a51883b is running; **do not state its result.** Write "see `docs/agent-runs/phase-17/verification/fresh-clone-check.md`"; the orchestrator fills that file in.
- Earlier phases: `docs/agent-runs/evidence-index.md` and the phase folders.

## Four categories to keep strictly separate in every document

1. **Real AWS execution (Phase 14):**
   - DynamoDB load: 5,483 records (H14-47).
   - Neptune bulk load: 255,699 records, LOADED (H14-50).
   - Graph-run activation: ACTIVE (H14-58).
   - Reduced Titan ingest: 432 vectors, 6 of 6 shards verified (H14-58).
   - Identity re-plan and runtime Terraform applied.
   - Services image built, ECR-scanned and gated; digest `sha256:5c3f820d…c53a` (the register rows for batches 10 and 11).
   - Deploy run executed. Earlier phases: the EMR Spark graph run e301 (Phase 6) and the live entity-resolution adjudication (partial).
2. **Local application execution on PLACEHOLDER data:** the services `local` role with the `local-fixture` backend (path A of local-e2e-validation.md).
3. **Real-data offline retrieval:** the rag dry run over the real e301 graph with the offline lexical embedder, not semantic (path B).
4. **Incomplete / not demonstrated:**
   - **ECS startup failure:** every task exits with code 2, "the configuration file cannot be read"; the cause is inferred, not verified (H14-59).
   - **No live real-data end-to-end query.** Neptune and DynamoDB were loaded, but no runtime query was ever answered against them.
   - **No elasticity demonstration.** Phase 15 was not executed and `experiments/` is empty.
   - No live Bedrock synthesis; no Terraform security-scan results; no release smoke test or rollback; no performance evaluation; no EMR Hadoop run.

## Required content

- **README.md:**
  - Current status and final D01-D20 statuses (COMPLETE, PARTIAL or INCOMPLETE, as in the F17-A audit summarised in the phase-17 register).
  - Corrected minimum-criteria list: criteria 5 and 6 met; criterion 7 stored but never queried; criteria 8 and 12 not met.
  - Reproduction instructions: build, the local placeholder run, the real-data dry run, and the cloud route with its known defects.
  - Links to cleanup evidence and incidents.
  - The university email placeholder: leave it as a clearly marked human TODO. Do not invent an address.
- **reports/final-report.md:** a complete report with no PENDING markers, including:
  - §21 Failures, listing all of these:
    - the ECS exit-2 failure;
    - the Titan 429 FAIL_FAST and the reduced ingest;
    - the OCI-index scan failure and the `deploy.sh` pagination parsing defect;
    - the `cleanup.sh` foundation defect and the direct-destroy deviation;
    - the ExpiredToken interruption of the teardown;
    - the overrun of the 02:15 teardown (final inventory at 03:03);
    - the credential incidents: a session token pasted into an external chat service (H14-51); the orchestrator printing a session token into its own session output; the orchestrator running one AWS call against rule H14-13; credential-bearing DEBUG logs kept private.
  - Cost labelled provisional.
  - Remove or label these overstatements:
    - final-report.md about :306 (cost "kept bounded"): it was bounded but overran the teardown time;
    - :187-190 (independent scaling): design only;
    - :220-222 (security highlights): design only, not live-verified.
- **docs/evaluation.md, docs/architecture.md, docs/data-lineage.md, docs/threat-model.md, docs/runbook.md, docs/api.md, docs/service-limits.md:** final statuses, no PENDING.
  - threat-model.md gets the credential incidents.
  - runbook.md gets the known defects and the manual workarounds that were used.
- **docs/demo-script.md:** rewrite it for a recording **today**, with the environment destroyed.
  - Segments: (1) the constitution and agents; (2) the build and test (`sbt check` from the fresh clone); (3) archived evidence of the real AWS loads, activation, image scan and the ECS failure, shown from the register and logs; (4) the local placeholder end-to-end query (labelled placeholder), exactly as in local-e2e-validation.md; (5) the real-data dry run (labelled offline lexical embedder); (6) cleanup evidence; (7) the limitations.
  - Give exact commands, expected output and a short narration script for each segment.
  - Never present path A as real data.

Report with the contract in `docs/agents.md` §7. List every PENDING marker removed and every claim you could not support.
