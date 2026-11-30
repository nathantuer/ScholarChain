# Release record: Phase 14 deployment attempt of commit `a51883b` (D14)

| Field | Value |
|---|---|
| Release status | **FAILED / NOT RELEASED** |
| Record type | Release record reconstructed from archived repository evidence. This is not a deployment execution report: deploy-engineer did not run the deployment. |
| Author | deploy-engineer, 2026-11-30, under work order DE-F (Phase 17), human approval F17-10 (`docs/agent-runs/phase-17/decision-register.md`); updated the same day under the DE-F follow-up (same approval) to cite the archived G-F5 approval file, and under work order DE-R (same approval) to correct the G-F8 wording (F17-15, F17-17) |
| Sources | Repository files only. No AWS call, no aws-api MCP call, no script from `scripts/**`, no network, no Docker, no Git mutation was made to write this record. |
| Environment | `course`, AWS us-east-2, live window W4 (opened 2026-11-30T03:35:47Z, H14-39) |
| Executor of every AWS action | The human (H14-13, H14-44 / H14-45: G-F5 with the human as deploy executor in the clean clone). Agents prepared commands only. |

All times are CST (UTC-6) unless marked Z. Truncated values (`…`) are copied exactly as the evidence
truncates them and are not completed here. Account IDs, credentials, API keys, endpoints and bucket
names are deliberately left out. A value that the repository does not hold is written as "not
recorded in the repository".

## 1. Release identity

| Item | Value | Evidence |
|---|---|---|
| Commit (commit B) | `a51883b2acb37ae7a82009784fcd64ba13aee22d` | `docs/agent-runs/phase-14/commit.txt`; `approval-deploy-1.md` (`git-sha:`); `batches/common.sh:32` |
| Commit subject | `phase-14 infra-engineer, service-engineer, test-engineer: SSM loader and live runtime validation` | `commit.txt` |
| Commit date and author | 2026-11-29 20:04:44 -0600, Nathan Tueres (the human, sole Git author) | `commit.txt` |
| Parent | `58399dcec61c496b9a8b445b72749b238e5df97d` | `commit.txt` |
| Branch | `main`; committed and pushed by the human (H14-31). In Phase 17 a fresh clone showed HEAD equal to `origin/main` (F17-2). | H14-31; `docs/agent-runs/phase-17/decision-register.md` F17-2 |
| Deployment workspace | The clean commit B clone `~/sc-b-a51883b` (HEAD `a51883b`), with only the untracked approval file allowed (`git status` must equal `?? <approval file>`). Terraform plans and applies ran from the main checkout `~/ScholarChain` (local backend), with `git diff a51883b -- infra/terraform scripts` empty. | H14-34, H14-35; `batches/batch-9-continue.sh:48`, `batch-11-deploy.sh:51` |
| Package record | `scripts/package.sh` finished at about 20:39 CST 2026-11-29 with exit 0 in the clean commit B clone (human-reported). The package output itself is not recorded in the repository. | H14-36 |
| Build record (image) | `deploy.sh` built the image itself from the clean clone (`deploy.sh:71`, per H14-34). Build logs are private (`deploy-1b.log`, `deploy-1c.log`) and not in the repository. | H14-34, H14-57, H14-58 |
| `sbt check` at this commit | A fresh-clone `sbt -batch clean check` was started in Phase 17 (F17-2); its result file `docs/agent-runs/phase-17/verification/fresh-clone-check.md` did not exist when this record was written. Result: not recorded in the repository. | F17-2 |

## 2. Human approvals and gate IDs

| Gate / row | Decision | Evidence |
|---|---|---|
| G-F0 (H14-27) | Option F approved with the SSM port-forwarding loader; reaffirmed after the corrected organisation simulation (H14-30). | H14-27, H14-30 |
| H14-32 | Hard teardown start 00:15 CST, $8.25 bound, $12 stop, $25 budget; G-F2 pending plan review. | H14-32 |
| G-F2 (H14-35 review, H14-36 approval) | Human-only apply of the saved set-1 plans (foundation, identity, data); base needs no apply. Applies passed (H14-37). | H14-35..H14-37 |
| G-F3 (H14-37(3), H14-47, H14-53) | Titan ingest, cap $0.50, raised to $3.00 (H14-47); reduced paced shard ingest approved (H14-53). | H14-37, H14-47, H14-53 |
| G-F4 (conditional H14-37(1)) | Network and Neptune applies under conditions; network review PASS (H14-38), applied (H14-39, W4 opened); Neptune review PASS (H14-40), applied (H14-41). | H14-37..H14-41 |
| H14-44 / H14-45 items 1-4 | (1) automated conformance check in place of chat plan review for the loader-host, identity and runtime plans; (2) **G-F5** deploy, with the human as executor in the clone; (3) **G-F6** live queries, at most 80; (4) **G-F7** elasticity. Approved with hardening conditions (H14-45). | H14-44, H14-45 |
| H14-49 | Batches 2b and 4 approved; elasticity reported NOT DEMONSTRATED unless completed; **G-F8 retention proposal** (keep `base`; destroy runtime, neptune, identity, data, network, foundation). | H14-49 |
| H14-53 | Reduced path approved: teardown start 02:15 CST (08:15Z), verified cleanup by 03:15 CST; no repeated retries if the reduced ingest fails. | H14-53 |
| **G-F5 approval file** | [`docs/agent-runs/phase-14/approval-deploy-1.md`](../../docs/agent-runs/phase-14/approval-deploy-1.md), the `--approval-ref` passed to every `deploy.sh` run (`docs/agent-runs/phase-14/approval-deploy-1.md` in the clone). Archived unchanged by the orchestrator from the clean deploy clone (orchestrator statement: same sha256 as the source). Quoted fields: `approved-by: Nathan Tueres (human), decision H14-44`; **`approved-at: 2026-11-30T06:46:12Z`** (00:46:12 CST); `environment: course`; `git-sha: a51883b2acb37ae7a82009784fcd64ba13aee22d`; `runtime-plan-sha256: 65849ca3a5dd32165923ce617e07cde6e769b0fe8f5908aa52a45347df48e1f5`; `desired-counts: query-api=1,query-worker=1,jobs-api=1,evidence-api=1,graph-api=1,explain-api=1`; `elasticity (G-F7): query-api 1 -> 2 -> 1 through this script, same plan and commit`. sha256 of the archived file (computed by deploy-engineer for this record): `bf004274dad77d74aaf953e9e848286afb15e0e74e321443dc7c840e7dc4ac6c`. | `approval-deploy-1.md`; `batches/batch-9-continue.sh:35-47` |
| G-F5 file, stale window line | The file's `window:` line says `hard teardown start 2026-11-30T06:15:00Z` (00:15 CST). That was the H14-32 value at the time the batch-9 template was written; H14-53 had already moved the hard start to 08:15Z (02:15 CST) before the file was created at 06:46:12Z. The register (H14-53) governs; the file was not edited. | `approval-deploy-1.md`; H14-53 |
| H14-56 | Batch 10 (delete only the index tag, rebuild, redeploy) approved when the human runs the script; same approval file and runtime plan checksum. | H14-56; `batch-10-repush.sh:36-39` |
| H14-57 / H14-58 | Batch 11 prepared (H14-57) and run by the human (H14-58) with the same approval file and checksum. No separate approval wording for batch 11 is recorded beyond the human running it. | H14-57, H14-58; `batch-11-deploy.sh:48-51` |
| G-F8 | Base retained: scope proposed as G-F8 in H14-49, not ratified before the teardown; outcome and scope ratified retrospectively by the human on 2026-11-30 at 14:18 CST (F17-15). The teardown schedule was approved (H14-49: the 00:15 teardown; H14-53: the 02:15 hard start), and the human executed every teardown batch (H14-59..H14-62). `cleanup-evidence.md` (corrected, line 68) states the same status. The archived batch scripts' "Retained (G-F8)" comments are records written at the time and are not edited (F17-17). | H14-49, H14-53, H14-59..H14-62, `cleanup-evidence.md`; `docs/agent-runs/phase-17/decision-register.md` F17-15, F17-17 |

## 3. Terraform roots applied (human-run; checksums as recorded)

| Root | Saved plan checksum as recorded | Result | Evidence |
|---|---|---|---|
| base | `5718bd39…08d0` | 0/0/0, no apply needed; **retained** | H14-35, H14-36 |
| foundation | `bb20a37a…4cbf` | applied, outputs only (0/0/0) | H14-35..H14-37 |
| identity | `730ab307…f2bf` | applied, 19 added | H14-35..H14-37 |
| data | `33136320…b8c4` | applied, 16 added (6 DynamoDB tables, vector bucket, 5 indexes, IAM) | H14-35..H14-37 |
| network | `92a33818…32c4` | applied, 60 added, 0 changed, 0 destroyed; W4 opened 03:35:47Z | H14-38, H14-39 |
| neptune | `e56f97a9…b5ba` (`neptune-20261130T033853Z.tfplan`) | applied, 8 added (one `db.t4g.medium`, engine 1.4.8.1, IAM auth) | H14-40, H14-41 |
| loader-host (batch 1) | not recorded in the repository (gated by the automated conformance check) | 4 added at 22:41; 4 destroyed at 23:19 | H14-50 |
| identity re-plan (batch 3) | not recorded in the repository (gated) | 0 added, 3 changed, 0 destroyed at 22:41 | H14-46, H14-50 |
| runtime (batch 8 plan) | `b0b5b17a…1f41` (`runtime-20261130T063635Z.tfplan`) | **not applied**: batch 8 stopped at the runtime gate (H14-54) | H14-54 |
| runtime (batch 9 plan) | **`65849ca3a5dd32165923ce617e07cde6e769b0fe8f5908aa52a45347df48e1f5`**, quoted from `approval-deploy-1.md` (`runtime-plan-sha256:`). Batch 9 re-ran `plan_root runtime` and wrote the sha256 of that plan into the approval file (`batch-9-continue.sh:20-24, 42`); `apply_saved` refuses a plan whose sha256 differs from the gated one (`common.sh:204-206`). That this exact plan was the one applied is inferred from the script; the apply log is private. The plan file name is not recorded in the repository. | applied by the human ("the runtime was applied", H14-55). Create count for this plan: not recorded in the repository (the batch-8 plan had 26 creates, H14-54). | `approval-deploy-1.md`; H14-55 |

## 4. Image

| Item | Value | Evidence |
|---|---|---|
| Tag | `a51883b2…` (the full commit SHA, per `image_tag = $SHA`) | H14-54, H14-55; `batch-9-continue.sh:20` |
| First push (rejected) | `sha256:3a96464a…1b17`, an **OCI image index** (`application/vnd.oci.image.index.v1+json`) from Docker buildx default provenance attestations. ECR basic scanning gave `ScanNotFoundException`; `deploy.sh` failed at STEP push, exit 6 ("image scan did not complete within 300 s (last status 'unknown')"). Only that index tag was deleted (batch 10). | H14-55, H14-56 |
| Deployed image digest | `sha256:5c3f820d…c53a`, single manifest, rebuilt with `BUILDX_NO_DEFAULT_ATTESTATIONS=1` | H14-57 |
| Repository scanning | `scanOnPush = true`, registry scan type BASIC; tags IMMUTABLE (`runtime/ecr.tf`) | H14-55, H14-56 |
| ECR basic scan result | COMPLETE with CRITICAL = 0, from the independent read-only `--no-paginate` check in batch 11 (which STOPs unless status COMPLETE, CRITICAL 0 and the expected digest). The full severity counts are in a private log and not recorded in the repository. | H14-57, H14-58; `batch-11-deploy.sh:26-35` |
| Scan gate | `deploy.sh`'s own gate (COMPLETE and 0 CRITICAL) **passed** in batch 11, with no `--allow-*` flag. The pagination defect (`COMPLETE` + newline + `None`, `deploy.sh:462-465`) that failed batch 10 at exit 6 was worked around with a private PATH wrapper adding `--no-paginate` to that one AWS CLI call; `deploy.sh` itself ran unchanged. Not repaired in source at `a51883b`. | H14-57, H14-58; runbook §8 |
| Image after teardown | ECR: 2 image IDs deleted in batch 5; the ECR repository was removed with the runtime root. | H14-59, `cleanup-evidence.md` |

## 5. Deployed revisions

| Item | Value | Evidence |
|---|---|---|
| Services (6) | `query-api`, `query-worker`, `jobs-api`, `evidence-api`, `graph-api`, `explain-api`, each at desired count 1 (as approved in `approval-deploy-1.md`) | `approval-deploy-1.md`; `batch-11-deploy.sh:54`; H14-58 |
| ECS cluster name | not recorded in the repository | — |
| Task definition families and revision numbers | not recorded in the repository. `deploy.sh`'s task-definition step passed (H14-57). Retained task-definition revisions are kept INACTIVE by design (`skip_destroy`, O13-4). | H14-57; `cleanup-evidence.md`; runbook §5 step 7 |
| Deploy record files | `deploy-record-1c.txt` (and `-1`, `-1b`) in the human's private folder; not in the repository | `batch-11-deploy.sh:55` |
| Graph run served by the backend | `run1:…e301`, ACTIVE in Neptune and DynamoDB (activation, batch 8) | H14-54 |

## 6. Deploy runs and outcome

All three runs used `--approval-ref docs/agent-runs/phase-14/approval-deploy-1.md` and
`--runtime-plan-sha256` read from that file (`batch-9-continue.sh:52`, `batch-10-repush.sh:38-43`,
`batch-11-deploy.sh:50-55`).

| Run | Time | Outcome | Evidence |
|---|---|---|---|
| Batch 9 `deploy.sh` (record 1) | about 00:55 | Built and pushed the OCI index `sha256:3a96464a…1b17`; **FAILED** at STEP push, exit 6 (no scan). Services not updated. | H14-55 |
| Batch 10 `deploy.sh` (record 1b) | about 01:09 | Rebuilt `sha256:5c3f820d…c53a`; build, prerequisite-image and task-definition steps passed; **FAILED** at STEP push, exit 6, after 23 polls (pagination parse defect; the scan had completed). | H14-57 |
| Batch 11 `deploy.sh` (record 1c) | update before 01:27; failure at 01:42:00 | Independent scan check passed; **scan gate passed**; update-services passed; **FAILED at wait-stable** after 900 s. For 15 min all six services showed `desired = 1, running = 0, deployments = 1, rollout = COMPLETED`; no task reached RUNNING. | H14-58 |

**Cause (from batch 5 diagnostics, H14-59):** every task stopped with `EssentialContainerExited`,
**exit code 2**; the query-api and graph-api logs repeat `ERROR scholarchain.services -- the
configuration file cannot be read` about every 50-60 s from 07:27Z (01:27 CST). `/app/config/application.conf`
exists in the image (`docker cp` check), so the underlying cause is **inferred, not verified**: file
permissions or ownership for the container user, or a path mismatch. Incident record:
[`INC-2026-11-30-01`](../../docs/incidents/INC-2026-11-30-01-ecs-deploy-config-read-failure.md).

## 7. Smoke tests and elasticity

**Smoke tests NOT RUN.** The services never became stable, and every batch stopped at the failed
`deploy.sh` call before its smoke-test step (`batch-10-repush.sh:49`, `batch-11-deploy.sh:61`:
`deploy … || die`). No live query, evidence or explain call, unsupported-claim check or latency
sample (G-F6) was recorded (H14-58). Local substitutes without AWS (H14-63,
`local-e2e-validation.md`) are not smoke tests of this release.

**Elasticity (G-F7): approved, never executed.** `approval-deploy-1.md` approves `query-api 1 -> 2 -> 1
through this script, same plan and commit`, and H14-45 approved G-F7. The scale-out and scale-in
step comes after the smoke test in every batch (`batch-11-deploy.sh:92-101`) and was never reached,
because the batch stopped at the failed deploy. Elasticity: NOT DEMONSTRATED (H14-49, H14-58).

## 8. Rollback

**NOT PERFORMED.** `scripts/rollback.sh` was not run (runbook §7: "No rollback has been executed";
INC-2026-11-30-01 §7). There was no previous stable release of the runtime to roll back to: this was
the first deployment of the runtime root in this window (inferred in INC-2026-11-30-01 §7). Recovery
was the teardown on the approved schedule (H14-49: the 00:15 teardown; H14-53: the 02:15 hard start),
executed by the human in every batch. Base retained: scope proposed as G-F8 in H14-49, not ratified
before the teardown; outcome and scope ratified retrospectively by the human on 2026-11-30 at 14:18
CST (F17-15).

| Batch | Time | Result | Evidence |
|---|---|---|---|
| 5 | 01:46-01:51 | ECS diagnostics; evidence archive `evidence-20261130T074818Z-a51883b2acb3-p14-window` (42 files, manifest sha256 `23302d13…3ff6`, private); ECR 2 image IDs deleted; `cleanup.sh` list run FAILED at `foundation` ("no Plan: line") | H14-59 |
| 12 | about 02:30 | Saved destroy plans applied directly (recorded deviation from the `cleanup.sh` delete route): **runtime 21 destroyed**; neptune (`cleanup-neptune.tfplan`, sha256 `eff385ad…683e`) interrupted by `ExpiredToken` | H14-60 |
| 13 | 02:53-02:58 | Fresh gated neptune destroy plan: 5 destroyed (3 had gone in batch 12); saved plans identity 19, data 16, network 60 destroyed. Other destroy-plan checksums are in the private `batch-13.log`, not in the repository. | H14-61, `cleanup-evidence.md` |
| 6 | 03:03 | Inventory after; Cost Explorer; local credential hygiene | H14-62, `cleanup-evidence.md` |

Not reconciled in the repository: the batch-8 runtime plan had 26 creates (H14-54), and the runtime
destroy removed 21 (H14-60). The create count of the applied batch-9 plan (`65849ca3…`) is not recorded.

## 9. Final state

**Destroyed; base retained.** Inventory after (03:03 CST): no Neptune cluster, 0 interface
endpoints, 0 ACTIVE ECS clusters, 0 DynamoDB tables, 0 vector buckets, 0 HTTP APIs, 0 NAT gateways,
0 load balancers. Retained: the base VPC, internet gateway, public route table, subnet, default
security groups, and the e301 EMR run bucket holding the graph output. Base retained: scope proposed
as G-F8 in H14-49, not ratified before the teardown; outcome and scope ratified retrospectively by
the human on 2026-11-30 at 14:18 CST (F17-15). Tag-listing rows that remain after deletion are
inferred to be listing lag (not verified); a read-only re-check a day later is an open, optional
human action (`cleanup-evidence.md`).

Cost: provisional. Cost Explorer showed `-0.0000000001 USD` month to date at 03:03 (lagging); the
orchestrator's estimate is about USD 6-7, not a billed figure (H14-62).

## 10. Release status

**FAILED / NOT RELEASED.** The runtime services never ran a task, smoke tests were not run,
elasticity was approved but not executed, no rollback target existed, and the environment was torn
down. No version of ScholarChain is deployed.

Open follow-ups (from INC-2026-11-30-01 §9 and runbook §8; none repaired in source at `a51883b`):
build-engineer with service-engineer for the exit-2 configuration read and a container-start test;
infra-engineer for the `deploy.sh` pagination defect, the OCI-index gate, the `cleanup.sh`
no-change root, and `wait-stable` diagnostics.

## 11. Evidence

- [`docs/agent-runs/phase-14/approval-deploy-1.md`](../../docs/agent-runs/phase-14/approval-deploy-1.md) (G-F5 approval file, archived)
- [`docs/agent-runs/phase-14/decision-register.md`](../../docs/agent-runs/phase-14/decision-register.md), rows H14-27..H14-63
- [`docs/agent-runs/phase-14/cleanup-evidence.md`](../../docs/agent-runs/phase-14/cleanup-evidence.md)
- [`docs/agent-runs/phase-14/commit.txt`](../../docs/agent-runs/phase-14/commit.txt)
- [`docs/agent-runs/phase-14/batches/`](../../docs/agent-runs/phase-14/batches/) `batch-9-continue.sh`, `batch-10-repush.sh`, `batch-11-deploy.sh`, `common.sh`
- [`docs/incidents/INC-2026-11-30-01-ecs-deploy-config-read-failure.md`](../../docs/incidents/INC-2026-11-30-01-ecs-deploy-config-read-failure.md)
- [`docs/runbook.md`](../../docs/runbook.md) §4, §5, §7, §8
- [`reports/final-report.md`](../../reports/final-report.md) §21
- [`docs/agent-runs/phase-17/decision-register.md`](../../docs/agent-runs/phase-17/decision-register.md) F17-2, F17-10, F17-15, F17-17
