# Phase 6 readiness report (round 2, 2026-11-21)

Assembled by the orchestrator. Facts are taken from the files and logs named here. Estimates are marked as estimates.

> **Superseded in part (2026-11-23 UTC):** the bounded EMR run is no longer "prepared, not executed". Run e301 completed (`emr-run-report-e301.md`). The current gate status is in `phase-6-acceptance.md`. The rest of this report stands as the round 2 record.

**Status:**
- **Code review:** final review R-FINAL-06-2 returned **APPROVE**.
- **Full check:** the last orchestrator `sbt -batch check` passed: exit 0, **1,578 tests, 0 failed**, markTestRun inputs-sha256 `1d88e7e9…ac8fd`. Log: `<scratchpad>/p6/check-final.log`.
  - After that run, only Markdown and Terraform comments changed (S7, I4). Neither is relevant under §8.1.
- **EMR:** the bounded EMR run is **prepared, not executed**.
- **Acceptance:** Phase 6 is **not accepted**; the gate is the human's.
- **Actions not taken:** nothing committed, nothing pushed, no AWS resource created, no upload, no spend.

## 1. Completed this round

| Work order | Owner | Result | Review |
|---|---|---|---|
| Human decisions, round 2 | human | DR6-1 option A; `pe1:`/`ss1:` signed off; D6-4 accepted; Neptune scope deferred to Phase 7; O17 accepted; EMR authoring authorized; EMR path (emr-spark-8.2.0, re-pin, 1+1 nodes, two Terraform roots, $3 cap) | — |
| I1: EMR compatibility (read only) | infra-engineer | emr-spark-8.2.0 = Spark 4.1.3 / Scala 2.13 / Hadoop 3.4.2 / Java 17; finding F1; pricing | — |
| C1C2R4 / C1C2R5 / C1C2R6 | domain-engineer | Core `TemporalMembershipChange` and its measure enum, validator, layout, Parquet mapping, `jaccard(researcherId, a, b)`, test NITs | R-C1C2R4 APPROVE; R-DCB APPROVE |
| D1 | dependency-updater | Spark 4.2.1 → 4.1.3, Hadoop 3.5.0 → 3.4.2; no known CVEs added; no API fixes needed | R-DCB APPROVE |
| B1 / B2 | build-engineer | Versions.scala comments; `.gitignore` `/infra/terraform/**/run.auto.tfvars` | R-DCB APPROVE |
| S6 / S7 | spark-engineer | Job 9 membership rows (4 measures, distributed Jaccard, hand-computed test); 7 R-S5R NITs; cluster session (F1); documentation fixes | R-FINAL-06-2 APPROVE |
| I2 / I2R / I2R2 / I3 / I4 | infra-engineer | Terraform `base` and `emr-run`, 4 scripts, README; repairs | R-I2 → R-I2R → **R-I2R2 APPROVE**; I3 and I4 checked in R-FINAL-06-2 |

**Real-data evidence (local, Spark 4.1.3):**
- graph-run-5 and graph-run-6 exited 0 with 982 files each.
- Repeat runs: 124 of 127 folders identical; the remaining differences are timing and plan reports.
- Membership rows: 9,660. The Jaccard over 41 researchers present in both windows of a pair: median 0.222, max 0.333. Invalid rows: 0.

## 2. Remaining blockers before Phase 6 can be accepted

1. **The bounded EMR Spark run (README :1335)** has not been executed. It needs the approvals in section 5.
2. **The human gate decision** (README :1339-1348), and the Phase 6 commit (human).

Nothing else blocks the gate. Known open items, not blocking:
- The Stop-hook budget: 840 s against about 1,400 s for `sbt check`. The hook also competes with agents for sbt (factory-engineer).
- No guard rule for `scripts/emr-upload-inputs.sh` (factory-engineer).
- The Terraform and provider pins sit outside the `project/*` ledger (human: an exception or an amendment).
- No read-only AWS profile for agents; the default profile has full access (human or factory-engineer).
- shellcheck and tfsec/checkov are not installed.
- `local-cluster` is unverified.
- pyarrow cannot read the Parquet output.
- The HADOOP.md counter-limit note was checked on Hadoop 3.5.0, not 3.4.2.

## 3. Estimated AWS cost (us-east-2; Pricing API rates from I1; the arithmetic is an estimate)

| Item | Rate | Basis |
|---|---|---|
| EC2 m5.xlarge | $0.192/h | Pricing API |
| EMR fee, m5.xlarge | $0.048/h | Pricing API |
| Public IPv4 | $0.005/h | Pricing API |
| EBS (EMR defaults) | about $0.0104/h | gp3/gp2 rates × default sizes |
| **Per node-hour** | **$0.2554** | |

- **One attempt (1 primary + 1 core):**
  - worst-case step 2,820 s (2,700 s timeout + 120 s kill), plus about 13 min for provisioning and termination;
  - about 1 h of node time, so about $0.51 for compute;
  - plus about $0.25 for S3 requests and storage;
  - **about $0.76 per attempt.**
  - The expected step is much shorter: the local run takes about 3 min.
- **Three attempts:** about $2.30.
- **Cost ceiling: $3.00** (human decision), against the account budget of $25/month (I1 read $0.045 spent; you set an alert at $20).
- **Guardrails:**
  - the cluster terminates itself after its step;
  - the step is killed at 2,820 s;
  - the idle timeout is 900 s;
  - TERMINATE_CLUSTER on failure.
- **If it were left running anyway:** $12.26 per day at 1+1 nodes. The guardrails above prevent this; `terraform destroy` is the human's backstop.
- Downloading results is $0 within the 100 GB free tier, or about $0.045 above it.

## 4. Preconditions to prepare (local, no cost)

- **Rebuild the job jar** from the approved tree: `sbt sparkAnalytics/assembly`. The I2 preflight SHA-256 comes from a pre-S6 jar and must not be used.
- **Run** `scripts/emr-preflight.sh` (read-only) with the backup inputs (hadoop-run-r, er-run-h3) and the run config. The config uses `benchmark-pairs = "default"`, so no extra S3 file is needed.
- **Optional (R-DCB finding 1):** a local test run with scala-library forced to 2.13.17, the EMR run-time version. It needs a build-engineer work order.

## 5. Approvals required before execution (all yours)

1. **Approve paid execution:** account (redacted), Region us-east-2, 1 primary + 1 core m5.xlarge on demand, emr-spark-8.2.0, cap $3, a 45-minute step (47 minutes with the kill), a 15-minute idle timeout.
2. **`infra/terraform/base`:**
   - `terraform init`, then `plan`, then your review. This is a security review of IAM: the instance role, including `HeadBareDirectoryKeys`, and the EMR service role with PassRole. Confirm that the lifecycle rule shows `object_size_greater_than = 0`.
   - Then **you** run `apply`, followed by the read-only lifecycle check (README §3.2).
3. **Upload** about 50 MB of inputs, plus the jar and the config. **You** run `scripts/emr-upload-inputs.sh` (human-only; it needs the flag and a typed confirmation).
4. **`infra/terraform/emr-run`:** `plan`, your review, then **you** run `apply`. Applying it launches the cluster.
5. **After the run:** `scripts/emr-run-status.sh` and `emr-fetch-results.sh`, then **you** destroy `emr-run` (README §6.1). Destroy `base` and empty the bucket after the phase (§6.2).
6. **The Phase 6 gate decision**, with the EMR evidence (the README :1336 report from the cluster run), and then the commit (no Claude co-author trailer).

**Also yours to decide (optional, not blocking):**
- the Terraform pins: an exception or a ledger amendment;
- the guard rule for the upload script;
- a read-only AWS profile for agents;
- the Stop-hook budget;
- installing shellcheck and tfsec.
