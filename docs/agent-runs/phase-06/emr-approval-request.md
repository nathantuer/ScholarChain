# Phase 6: bounded EMR Spark run, status and approval request (2026-11-21)

> **Update, later on 2026-11-21:** the account was upgraded to the paid plan and AWS advanced features were activated.
> - Read-only rechecks in us-east-2 now succeed: STS, EMR `list-clusters`, `list-release-labels`, `describe-release-label` and EMR Serverless `list-applications`. **The SCP deny described below no longer blocks these reads.**
> - New facts: the newest release, emr-7.14.0, ships Spark 3.5.8 and Hadoop 3.4.2. `EMR_DefaultRole` and `EMR_EC2_DefaultRole` do not exist. The On-Demand Standard vCPU quota is 16. A default VPC exists.
> - The human authorized authoring of the EMR artifacts (no execution); see `decision-register.md` round 2.
> - The rest of this file is the original record.

Prepared by the orchestrator. **Nothing has been provisioned, uploaded, submitted or spent.**

## Requirement

README.md :1335: "Run sbt check, a local or small-cluster Spark integration test, and a bounded EMR Spark run."

**This item is OUTSTANDING.** Phase 6 cannot be accepted in full until it is done, or until the human records a deviation decision.

## What was found (read-only checks, G6-0)

On 2026-11-21 at 07:15Z, the AWS CLI 2.38.4 was authenticated as the account's full-access role. Every call was refused with `AccessDeniedException … with an explicit deny in a service control policy`:

| Call | Region | Result |
|---|---|---|
| `aws emr list-release-labels` | us-east-1, us-east-2, us-west-2 | explicit SCP deny |
| `aws emr describe-release-label --release-label emr-7.9.0` | us-east-1 | explicit SCP deny |
| `aws emr-serverless list-applications` | us-east-1 | explicit SCP deny |

- Two different organization SCPs were named. Account and policy IDs are redacted here.
- An SCP deny cannot be overridden by IAM inside the account. **EMR on EC2 and EMR Serverless are therefore unavailable in this account as configured**, even read-only. The question of which EMR release has Spark 4 on Scala 2.13 could not be answered here.

## Options for the human

| Option | What it needs | Fit with README :1335 | Approximate cost |
|---|---|---|---|
| **A. Ask the organization administrator** (likely the course staff) to allow EMR or EMR Serverless for this account, or to name an approved account | Human contact; then Terraform by infra-engineer (S3 buckets, EMR roles, security group, default-VPC public subnet, auto-termination), plan review, human apply, upload of about 50 MB of sample inputs, a submit script, and an experiment-engineer run | Full | About $1 per run (1 primary + 2 core m5.xlarge for about 1 hour at about $0.24 per node-hour); a cap of $5 including retries |
| **B. Another AWS account without the deny** | The same as A in that account | Full | As A |
| **C. Documented deviation** | A human decision recorded in the decision register; Phase 6 evidence from the local `local[N]` integration run | **README :1335 unmet** for the EMR part | $0 |

**Runtime risk for A and B** (Phase 2 record, unverified): EMR 7.x likely ships Spark 3.5 on Scala 2.12, which Scala 3 code cannot use. If no EMR release offers Spark 4 on Scala 2.13, the fallback is EMR on EC2 with a bootstrap action that installs Apache Spark 4.2.1 (Scala 2.13 build, about 400 MB) and runs `spark-submit --master yarn` on EMR's YARN. That has its own risks: the Hadoop 3.5 client against EMR's YARN version, and Java 17 on the nodes.

## Recommendation

1. The human asks the course staff whether EMR is intended to be available (option A), or whether the course accepts a local Spark run for Phase 6.
2. Until then, Phase 6 continues locally, and the EMR item stays outstanding in every status report.
3. **No paid AWS action without a separate explicit approval** naming the account, Region, resources, cost cap and maximum run time.

## Ready if approved

- `GraphRun` is designed to read `s3a://` roots through the core layouts. The job jar is built by `sparkAnalytics/assembly` (about 4.6 MiB; Spark and Hadoop excluded, S0).
- infra-engineer would author the Terraform and the submit script under `infra/terraform/` and `scripts/`. The human applies; experiment-engineer runs.
