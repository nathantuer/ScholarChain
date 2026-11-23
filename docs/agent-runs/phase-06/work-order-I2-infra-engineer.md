# Work order I2: infra-engineer, author the bounded EMR run artifacts (no execution)

**Authority:** the human's decisions of 2026-11-21 (`decision-register.md`, round 2: "EMR preparation authorized (authoring only)" and "EMR path"). Background: `report-I1-infra-engineer.md`.
**Edits:** `infra/terraform/**` and `scripts/**` only. **Budget: 120 minutes, hard.**

**Forbidden:** `terraform plan`, `apply`, `destroy`, `import` or any state command; every AWS call that creates, changes or deletes anything; uploads; any paid call.

**Allowed:**
- `terraform fmt`;
- `terraform init -backend=false` to fetch the pinned provider for `validate`. Report the download size. If it exceeds 300 MB, stop and report instead;
- `terraform validate`;
- `bash -n`;
- read-only AWS calls if needed.

`tfsec`, `checkov` and `shellcheck` are not installed. Do not install them; report the security scan as not run, and do a manual checklist instead.

## Design (approved)

- **Region:** us-east-2 only. Never hard-code the account ID.
- **Every resource** carries the tag `project=scholarchain`. The EMR-managed policy also requires `for-use-with-amazon-emr-managed-policies=true` on the cluster, the subnet and the security groups.

### Root `infra/terraform/base` (long-lived)

- **S3 run bucket:**
  - SSE-S3 with the bucket key on, a public access block with all four settings true, BucketOwnerEnforced, and a TLS-only bucket policy;
  - lifecycle: expire `emr-logs/` and `spark-events/` after 30 days, and abort incomplete multipart uploads after 1 day;
  - prefixes `input/`, `jars/`, `config/`, `output/`, `work/`, `emr-logs/`, `spark-events/`;
  - versioning off;
  - `force_destroy = false`. Emptying the bucket is a human data deletion.
- **EMR service role:** trusts `elasticmapreduce.amazonaws.com` and has `AmazonEMRServicePolicy_v2`. Add an inline `iam:PassRole` for the instance role, with `iam:PassedToService=ec2.amazonaws.com`.
- **EC2 instance role and profile:** trusts `ec2.amazonaws.com`. Inline least privilege:
  - `s3:ListBucket` on the bucket;
  - `s3:GetObject` on `input/*`, `jars/*` and `config/*`;
  - Get, Put, Delete, AbortMultipartUpload and ListMultipartUploadParts on `output/*`, `work/*`, `emr-logs/*` and `spark-events/*`.

  No managed `AmazonElasticMapReduceforEC2Role`. If the EMR on-cluster agents need more, document exactly what and why.
- **Service-linked role:** `aws_iam_service_linked_role` for EMR cleanup, or a documented reliance on EMR creating it automatically. Choose one and state why.
- **Network:**
  - a dedicated VPC with one public subnet (map public IP), an internet gateway, a route table and a free S3 gateway endpoint;
  - **no NAT gateway**;
  - EMR-managed primary and core security groups with no ingress from 0.0.0.0/0, egress all, and `revoke_rules_on_delete = true`.
- **Outputs:** the bucket name, role ARNs, subnet ID and security group IDs, consumed by `emr-run` through `terraform_remote_state` (local backend) or through variables. Choose the simpler.

### Root `infra/terraform/emr-run` (one bounded run)

- **One `aws_emr_cluster`:**
  - release `emr-spark-8.2.0`, applications Spark;
  - 1 primary + 1 core m5.xlarge, on-demand;
  - `keep_job_flow_alive_when_no_steps = false`, and `auto_termination_policy` with idle_timeout = 900 s;
  - log URI `s3://<bucket>/emr-logs/`;
  - configurations: `spark.dynamicAllocation.enabled=false`, fixed executors sized for one m5.xlarge core node (document the numbers), the Spark event log to `s3://<bucket>/spark-events/`, and Java 17 (the default).
- **One step:** `command-runner.jar`, `ActionOnFailure = TERMINATE_CLUSTER`, running:

  ```
  timeout 2700 spark-submit --master yarn --deploy-mode client --class scholarchain.spark.GraphRun s3://<bucket>/jars/<jar> <GraphRun args>
  ```

  - The GraphRun arguments come from variables: `--curated-root`, `--hadoop-run`, `--er-root`, `--er-run`, `--graph-root`, `--graph-run`, `--started-at`, and `--config`.
  - GraphRun reads `--config` through the Hadoop file system (`GraphRun.scala` `readConfigText`), so an `s3a://` config path is expected to work. Verify by reading the code; do not assume.
  - The roots use `s3a://` (GraphRun's layouts; see `modules/spark/SPARK.md`).
  - spark-engineer is changing `SparkSessions` in parallel (work order S6, F1) so that the master and driver address come from spark-submit when GraphRun runs on a cluster. Expose the GraphRun `--master` argument as a variable and leave it empty by default. Document that the final value must match S6's documented cluster usage, which the orchestrator will confirm.
- **Variables:** the run ID, started-at, the jar key and its expected SHA-256 (record it as a cluster tag for provenance), the input keys, and the config key.

### Backend

- Use a local backend for both roots (P7 is undecided).
- State files are sensitive and must never be committed. Check whether `.gitignore` covers `*.tfstate`, `*.tfstate.*` and `.terraform/`. `.gitignore` is owned by build-engineer, so if it does not, report BLOCKED-ON build-engineer for that line only and continue.

### Pins

Pin the Terraform `required_version` and the AWS provider exactly. The version ledger rule in CLAUDE.md names `project/*`; state where Terraform pins live and flag it for the human if it is a ledger question.

### Scripts under `scripts/` (bash, `set -euo pipefail`, no secrets)

| Script | Purpose | Notes |
|---|---|---|
| `emr-preflight.sh` | Local checks before any approval request | Read-only AWS (STS caller, active EMR clusters = 0, running instances); confirms the jar file exists and prints its SHA-256; confirms the local input folders and their `_SUCCESS` and `_RUN_COMPLETE.json` markers; prints the planned cost cap. Creates nothing |
| `emr-upload-inputs.sh` | Uploads the jar, the config and the two input trees | **HUMAN-RUN ONLY.** States so at the top; refuses to run without an explicit `--i-am-the-human-and-approved` flag. The guard blocks agents anyway |
| `emr-run-status.sh` | Read-only cluster and step status by cluster ID | Prints the S3 log paths |
| `emr-fetch-results.sh` | Downloads the run's graph output folder and reports to a local folder | Human-run |
| `emr-teardown.md` (or a section of a README under `infra/terraform/`) | The exact human teardown sequence | `terraform destroy` of `emr-run` after each run; `base` after the phase; emptying the bucket (human); how to confirm that no cluster, instance or ENI remains |

### Documentation

Add `infra/terraform/README.md`:
- the architecture;
- the exact human command sequence, from preflight through init, plan, plan review, apply of base, upload, apply of emr-run (= launch), status, fetch, destroy;
- the cost table from `report-I1-infra-engineer.md` with the $3 cap, the 45-minute step and the 15-minute idle;
- what happens on failure (TERMINATE_CLUSTER, then destroy).

## Checks

Run `terraform fmt -check -recursive`, `terraform validate` in each root, and `bash -n` on each script. Do a manual security checklist:
- no 0.0.0.0/0 ingress;
- least-privilege IAM;
- encryption;
- a public access block;
- TLS only;
- no secrets;
- no NAT gateway;
- self-termination.

## Report

The common report contract (`docs/agents.md` §7), with the exact commands and outputs.
