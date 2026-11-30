# INC-2026-11-30-01: Phase 14 ECS deployment never became stable (exit code 2, configuration file cannot be read)

| Field | Value |
|---|---|
| Incident ID | INC-2026-11-30-01 |
| Status | Closed by teardown. **Not repaired.** The root cause is inferred, not verified. |
| Severity | Service never available. No data loss attributable to the incident. |
| Environment | Phase 14 live window W4, AWS us-east-2, commit `a51883b2…` (commit B) |
| Author | incident-responder, 2026-11-30, under work order IR-F (human approval F17-10) |
| Sources | Archived repository evidence only. No AWS call, no rollback, no recovery action was run for this record. |

All times are CST (UTC-6) on 2026-11-30 unless stated. "About" times are the times recorded in the
decision-register rows, which were written shortly after the events. A time that is not in the
evidence is marked "not recorded". This was a real incident in the live window, not a manufactured
exercise.

## 1. Start and end time

| Point | Time | Evidence |
|---|---|---|
| Start of the failure (first `the configuration file cannot be read` log line) | 07:27Z = **01:27 CST** | H14-59 ("from 07:27Z") |
| Start of the deploy-path defect chain (contributing events, §5) | about 00:55 CST (batch 9, first `deploy.sh` failure) | H14-55 |
| Detection (`wait-stable` failed) | **01:42:00 CST** | H14-58 |
| Decision not to repair, go to teardown | about 01:45 CST | H14-58 |
| End of service impact (ECS services removed by the runtime destroy, 21 destroyed) | not recorded exactly; batch 12 ran at about 02:30, and the row reporting it was written at about 02:45 | H14-60, `cleanup-evidence.md` "Sequence" |
| Teardown verified (inventory after) | **03:03 CST** | H14-62, `cleanup-evidence.md` |

## 2. Detection source

- Primary: `deploy.sh` step `wait-stable`, which failed after its 900 s bound (private log `deploy-1c.log`,
  verified by the orchestrator and recorded in H14-58). For 15 minutes every one of the six services
  showed `desired = 1, running = 0, deployments = 1, rollout = COMPLETED`, and no task reached RUNNING.
- Diagnosis: the read-only ECS diagnostics captured in batch 5 step 0 (private file
  `ecs-diagnostics-20261130T074649Z.txt`, H14-59). The deploy log itself held no stopped-task reasons
  or container logs (H14-58).

## 3. User-visible impact

- None of the six runtime services ever served a request. No API endpoint was reachable through a
  running task, and there were 0 load balancers (`cleanup-evidence.md`, inventory before).
- No live end-to-end query was recorded in the window: no evidence query, explain, unsupported-claim
  check, latency sample or elasticity run (H14-58). Elasticity was reported NOT DEMONSTRATED (H14-49,
  H14-58).
- There were no external users. The impact is on the project's live demonstration and evidence.
  Local substitutes were run later without AWS (H14-63, `local-e2e-validation.md`); they are not live
  evidence.

## 4. Relevant trace and run IDs

No request reached a running service, so no request trace ID exists. ECS task IDs are not in the
repository evidence (not recorded). The identifiers below are truncated exactly as the register
truncates them.

| Identifier | Value | Evidence |
|---|---|---|
| Commit (image tag) | `a51883b2…` | H14-54, H14-55 |
| First image digest (OCI index, deleted) | `sha256:3a96464a…1b17` | H14-55 |
| Deployed image digest | `sha256:5c3f820d…c53a` | H14-57 |
| Runtime plan applied in batch 9 (inferred) | sha256 `65849ca3a5dd32165923ce617e07cde6e769b0fe8f5908aa52a45347df48e1f5`; file name and create count not recorded. Inferred to be the applied plan from the batch-9 gate (`apply_saved` refuses a plan with a different sha256); the apply log is private. | `approval-deploy-1.md:6`; H14-55; release record §3 |
| Runtime batch-8 plan (not applied) | `runtime-20261130T063635Z.tfplan`, sha256 `b0b5b17a…1f41`, 26 creates; batch 8 stopped at the runtime gate, nothing applied | H14-54 |
| Graph run served by the backend | `run1:…e301` (ACTIVE in Neptune and DynamoDB) | H14-54 |
| Neptune load run | `run1:a0be6523…` | H14-50 |
| ECS diagnostics file (private) | `ecs-diagnostics-20261130T074649Z.txt` | H14-59 |
| Evidence archive (private, redacted, not uploaded) | `evidence-20261130T074818Z-a51883b2acb3-p14-window`, 42 files, manifest sha256 `23302d13…3ff6` | H14-59, `cleanup-evidence.md` |
| Neptune destroy plan interrupted by ExpiredToken | `cleanup-neptune.tfplan`, sha256 `eff385ad…683e` | H14-60 |
| Private logs | `deploy-1b.log`, `deploy-1c.log`, `batch-5.log`, `batch-12.log`, `batch-13.log`, `batch-6.log` | H14-57..H14-62, `cleanup-evidence.md` |

## 5. Timeline

| Time (CST) | Event | Evidence |
|---|---|---|
| about 00:55 | Batch 9: runtime gate passed; the human applied the runtime plan `65849ca3…` (inferred from the batch-9 gate; create count not recorded; the 26 creates belong to the unapplied batch-8 plan `b0b5b17a…`). `deploy.sh` built and pushed `sha256:3a96464a…`, then failed at STEP push, exit 6: "image scan did not complete within 300 s (last status 'unknown')". Services not updated. | H14-54, H14-55 |
| about 01:00 | **Contributing event A (OCI index not scannable).** Human-run read-only diagnostic: `ScanNotFoundException`; `imageManifestMediaType = application/vnd.oci.image.index.v1+json`; registry scan type BASIC. The buildx default provenance attestations made the tag an OCI image index, which ECR basic scanning does not scan. `--allow-unscanned-image` would not have applied (it covers FAILED or UNSUPPORTED_IMAGE only). | H14-56 |
| about 01:09 | Batch 10: only the index tag was deleted, and the image was rebuilt with `BUILDX_NO_DEFAULT_ATTESTATIONS=1` and pushed again (`sha256:5c3f820d…`). Build, prerequisite-image (including the `docker cp` check that `/app/config/application.conf` exists) and task-definition steps passed. | H14-56, H14-57, H14-59 |
| about 01:09 | **Contributing event B (scan-status pagination parse defect).** `deploy.sh` failed at STEP push, exit 6, after 23 polls with `last status 'COMPLETE` + newline + `None'`. `describe-image-scan-findings` is paginated; with `--output text` the CLI applied the query to every page, and `deploy.sh:462-465` compared the whole capture with `COMPLETE`. The scan itself had completed. | H14-57 |
| before about 01:45 (exact time not recorded) | Batch 11: an independent read-only `--no-paginate` scan check passed (COMPLETE, CRITICAL 0, digest `5c3f820d…`). A **private PATH wrapper** added `--no-paginate` only to `aws ecr describe-image-scan-findings`; `deploy.sh` ran unchanged from the clean clone and its scan gate passed with 0 CRITICAL and no `--allow-*` flag. update-services passed. | H14-57, H14-58 |
| 01:27 (07:27Z) | First `ERROR scholarchain.services -- the configuration file cannot be read` in the query-api and graph-api logs, repeating about every 50-60 s. Every task stopped with `EssentialContainerExited`, exit code 2. | H14-59 |
| 01:27-01:42 (inferred: 900 s before the failure) | `wait-stable` polled: six services at desired 1, running 0. | H14-58 |
| **01:42:00** | `wait-stable` failed after 900 s. **Detection.** | H14-58 |
| about 01:45 | Assessment: a fix needs a diagnosis, then a configuration, image or infrastructure change and a redeploy; none fits before the 01:55 query cutoff, and none is approved. Decision: no repair; teardown (batch 5). | H14-58 |
| 01:46-01:51 | Batch 5 (human): ECS diagnostics captured; evidence archived (42 files); inventory before; ECR: 2 image IDs deleted; `cleanup.sh` LIST created destroy plans for runtime 21, neptune 8, identity 19, data 16, network 60, emr-run 0. | H14-59, `cleanup-evidence.md` |
| 01:46-01:51 | **Contributing event C (cleanup.sh foundation defect).** `cleanup.sh` FAILED at `foundation` with "no Plan: line": an outputs-only leftover state has nothing to destroy, and its plan prints no Plan line. No delete run was possible without a complete manifest. | H14-59 |
| about 02:25 | Orchestrator prepared `batch-12-destroy.sh`, which applies the five saved destroy plans **directly**, each gated (delete-only, exact counts 21, 8, 19, 16, 60, all CONFORM in a local read-only pre-check). Disclosed as a **deviation** from the `cleanup.sh` delete route (its manifest and checksum confirmation). Base retained. | H14-59 |
| about 02:30 (exact time of the runtime destroy not recorded) | Batch 12 (human): **runtime destroy succeeded, 21 destroyed.** The six ECS services ended here. | H14-60, `cleanup-evidence.md` |
| 02:30:01 | **Contributing event D (ExpiredToken).** The neptune apply of `cleanup-neptune.tfplan` started and was interrupted by `ExpiredToken` while waiting for the deletion of instance `scholarchain-course-neptune-1`. Neptune state partially updated; identity, data and network not reached; no local state lock file left (file names only). | H14-60 |
| about 02:45 | The human re-authenticated (`aws login`). `batch-13-resume-destroy.sh` prepared: fresh gated neptune destroy plan from current state, then identity, data and network. | H14-60 |
| 02:53-02:58 | Batch 13 (human): Neptune cluster still `available` at 02:53; fresh gated plan destroyed 5 (3 had gone in batch 12); identity 19, data 16, network 60 destroyed; "BATCH 13 DONE". | H14-61, `cleanup-evidence.md` |
| 03:03 | Batch 6 (human): inventory after shows Neptune none, 0 interface endpoints, 0 ACTIVE ECS clusters, 0 tables, 0 vector buckets, 0 HTTP APIs, 0 NAT, 0 load balancers. Cost Explorer `-0.0000000001 USD` (lagging; spend provisional, estimate about USD 6-7). Verified cleanup target was 03:15. | H14-62, `cleanup-evidence.md` |

## 6. Root cause

**Proximate cause (verified from logs and source).** Each service process exited with code 2 at
startup. The logged message is produced only by the configuration read in
`modules/services/src/main/scala/scholarchain/services/Main.scala:95-101`: the path comes from the
first argument or `SCHOLARCHAIN_SERVICES_CONFIG`, and when `Files.readAllBytes` throws, `fail`
(`Main.scala:57-60`) logs the line and calls `sys.exit(2)`. ECS then stopped every task as
`EssentialContainerExited` and replaced it, so no task reached RUNNING.

**Underlying cause: inferred, not verified.** `deploy.sh`'s prerequisite-image step found
`/app/config/application.conf` in the image (`docker cp`), so the file exists, but the service
process could not read it at startup (H14-59). The register's candidates are file permissions or
ownership for the container user, or a path mismatch in the image packaging (build-engineer,
`docker/**`).

Incident-responder observations from a read-only source review, **inferred and not tested**:

- `docker/services/Dockerfile` copies the file with `--chown=root:root --chmod=0444` to
  `/app/config/application.conf`, sets `SCHOLARCHAIN_SERVICES_CONFIG` to that path, and runs as
  `USER 10001:10001`. The task definition passes `SCHOLARCHAIN_SERVICES_CONFIG` from
  `var.services_config_path` (`infra/terraform/runtime/ecs.tf:73`), whose default is the same path
  (`infra/terraform/runtime/variables.tf:105-108`). On these defaults the path matches; whether the
  applied plan overrode it is not recorded.
- The file mode 0444 is readable by uid 10001. A remaining candidate is the mode of the parent
  directory `/app/config`, which the `COPY` creates implicitly; if uid 10001 cannot traverse it, the
  read fails. This was not checked.
- A `docker cp` check runs with daemon privileges, so it shows that the file exists, not that uid
  10001 can read it.
- `Main.scala:99-101` discards the exception (`Try(...).getOrElse`), so the log cannot distinguish
  "permission denied" from "no such file". This made the live diagnosis slower (a diagnosability
  gap, service-engineer).

**Why it reached production:** no test started the services container as its runtime user and
checked that it reached readiness before the live deploy (runbook §8 names "a local container-start
test of the services image" as the first check to add). Inference, not tested: a redeploy of the
same image would fail the same way (runbook §8).

**Contributing deploy-path defects (each verified in the register):** A, the buildx OCI index that
ECR basic scanning cannot scan (H14-56); B, the `deploy.sh` scan-status pagination parse defect
(H14-57); C, the `cleanup.sh` foundation "no Plan: line" defect (H14-59); D, the `ExpiredToken`
interruption of the neptune destroy (H14-60). A and B consumed about 30 minutes of the window
before the image reached ECS (inferred: from the first `deploy.sh` failure at about 00:55 to the
first task log line at 01:27; H14-55, H14-59), which left no time to diagnose
and fix the startup failure before the 01:55 query cutoff. C and D did not cause the failure; they
lengthened and complicated the teardown.

## 7. Recovery action

- **No repair was attempted.** The services were not fixed, rolled back or redeployed (H14-58).
  `scripts/rollback.sh` was not run; there is no record of a rollback in the evidence. Inferred: this
  was the first deployment of the runtime in the account, so no prior good task-definition revision
  existed to roll back to.
- **Recovery was teardown**, on the approved teardown schedule (H14-49: the 00:15 teardown; H14-53:
  the 02:15 hard start); base retained: scope proposed as G-F8 in H14-49, not ratified before the
  teardown; outcome and scope ratified retrospectively by the human on 2026-11-30 at 14:18 CST
  (F17-15). Batches:
  batch 5 (diagnostics, archive, ECR image deletion, cleanup LIST), batch 12 (runtime 21 destroyed;
  neptune interrupted), batch 13 (neptune 5, identity 19, data 16, network 60), batch 6 (inventory
  after, local hygiene). All were run by the human (H14-59..H14-62).
- **Workarounds used for the contributing defects** (none repaired in source at `a51883b`; runbook §8):
  - A: delete only the index tag; rebuild with `BUILDX_NO_DEFAULT_ATTESTATIONS=1` (H14-56, H14-57).
  - B: an independent `--no-paginate` scan check plus a private PATH wrapper adding `--no-paginate`
    to that one call. `deploy.sh` ran unchanged and still enforced COMPLETE and 0 CRITICAL (H14-57,
    H14-58). The wrapper is private and not part of the repository.
  - C: **deviation** from the `cleanup.sh` delete route: the saved destroy plans were applied
    directly, each gated delete-only with the approved count, us-east-2, account-consistent ARNs and
    a checksum re-check just before the apply (H14-59, `cleanup-evidence.md`).
  - D: re-authentication, then a fresh gated neptune destroy plan from the current state (H14-60,
    H14-61).

## 8. Data-integrity assessment

- **The incident itself affected no stored data.** No service task reached RUNNING, so no request
  read or wrote DynamoDB, Neptune or S3 Vectors through the runtime (inferred from H14-58 and H14-59:
  running 0 throughout).
- The loaded data (DynamoDB 5,483 records, H14-43; Neptune load `run1:a0be6523…`, H14-50; 432
  verified vectors, H14-54; activation of `run1:…e301`, H14-54) was **deliberately destroyed by the
  teardown** (schedule approved in H14-49 and H14-53; every batch run by the human), not by the
  incident. The `data`, `neptune` and related roots were destroyed; base retained: scope proposed as
  G-F8 in H14-49, not ratified before the teardown; outcome and scope ratified retrospectively by
  the human on 2026-11-30 at 14:18 CST (F17-15).
- **Retained:** the base e301 EMR run bucket with the graph output, and the ingest report and
  manifest under the retained base bucket (H14-51, `cleanup-evidence.md` "Retained state"). Their
  integrity after the window was not re-checked by incident-responder (no AWS calls allowed).
- **Terraform state:** the ExpiredToken interruption left the neptune state partially updated
  (H14-60). Batch 13 planned from the current state and destroyed the remaining 5 resources; the
  inventory after shows no Neptune cluster (H14-61, H14-62). Inferred consistent; no separate state
  audit is recorded.
- **Tag listing residue:** the tag listing after teardown still lists ECS, EC2 instance, EMR, secret
  and VPC-endpoint rows while the direct checks show 0. Inferred, not verified: the listing lags
  after deletion. A read-only re-run of the tag listing a day later is an open optional check for
  the human (`cleanup-evidence.md`).

## 9. Follow-up owner

| Item | Owner | Evidence |
|---|---|---|
| Diagnose and fix the exit-2 configuration read in the services image (permissions, ownership, parent-directory mode or path) | **build-engineer** (`docker/**`, `project/*`), with **service-engineer** | H14-59, runbook §8 |
| Log the exception class or reason when the configuration read fails (`Main.scala:99-101`) | service-engineer | this record §6 (inferred diagnosability gap) |
| `deploy.sh` scan-status pagination: add `--no-paginate` or take the first line, plus a test | infra-engineer | H14-57 |
| Deploy build produces a single scannable manifest (no OCI index) without a manual environment variable, or a gate that detects an index before the scan wait | infra-engineer (scripts), with build-engineer (packaging) | H14-56 |
| `cleanup.sh` handles a no-change or outputs-only root (no "Plan:" line) | infra-engineer (`scripts/**`); the register names no owner, ownership taken from the map | H14-59, runbook §8 |
| `deploy.sh` `wait-stable` failure prints stopped-task reasons and the last container log lines | infra-engineer | H14-58 (the deploy log held neither) |
| Credential lifetime for long teardowns (ExpiredToken) | human (authentication), with infra-engineer for a pre-apply session-lifetime check | H14-60 |
| Optional read-only tag listing re-check | human | `cleanup-evidence.md` |

## 10. Preventive test or control

1. **Container-start test (build-engineer, with service-engineer):** build the services image, run it
   as its runtime user (uid 10001) with the deployed `application.conf`, and assert that the process
   reads the configuration and reaches readiness or a documented not-ready state, not exit 2. Also
   assert that `/app/config` and the file are readable by that user. This is the first check to add
   before any repeat of the cloud route (runbook §8).
2. **Startup diagnostics (service-engineer):** a unit test that a configuration read failure logs
   the reason (for example permission denied versus missing), without printing configuration values.
3. **Scan-status parsing (infra-engineer):** a script test that feeds the paginated
   `COMPLETE` + newline + `None` output to the scan-status parser and expects COMPLETE.
4. **Single-manifest image (infra-engineer, build-engineer):** a gate that checks the pushed
   manifest media type and refuses an OCI index before the scan wait, with a test.
5. **Cleanup no-change root (infra-engineer):** a `cleanup.sh` test with an outputs-only state
   that expects "nothing to destroy" instead of a failure.
6. **Deploy diagnostics (infra-engineer):** `wait-stable` failure output includes stopped reasons
   and exit codes, with a stubbed test.
7. **Control kept:** the scan gate and the 0-CRITICAL rule stayed enforced throughout; no
   `--allow-*` flag was used (H14-56, H14-58). Every destroy was gated delete-only with a checksum
   re-check (`cleanup-evidence.md`).

None of these tests or controls exists in the repository today (runbook §8: "None of the defects is
repaired in source at `a51883b`"). Each needs a work order to its owner.

## 11. Evidence

- [`docs/agent-runs/phase-14/decision-register.md`](../agent-runs/phase-14/decision-register.md), rows
  H14-43, H14-49, H14-50, H14-54..H14-63.
- [`docs/agent-runs/phase-14/cleanup-evidence.md`](../agent-runs/phase-14/cleanup-evidence.md).
- [`docs/runbook.md`](../runbook.md) §8.
- [`reports/final-report.md`](../../reports/final-report.md) §21, items 1 and 3-7.
- Source read (read-only): `modules/services/src/main/scala/scholarchain/services/Main.scala:57-60, 92-101`;
  `docker/services/Dockerfile`; `infra/terraform/runtime/ecs.tf:73`;
  `infra/terraform/runtime/variables.tf:105-114`.
- Private evidence named in the register (not in the repository, not read for this record):
  `deploy-1b.log`, `deploy-1c.log`, `ecs-diagnostics-20261130T074649Z.txt`, `batch-5.log`,
  `batch-12.log`, `batch-13.log`, `batch-6.log`, the evidence archive above.
