# Work order I1: infra-engineer, read-only Spark 4.2.1 / EMR compatibility investigation

**Authority:** the human's request of 2026-11-21 ("delegate a read-only Spark 4.2.1 / EMR compatibility investigation to infra-engineer").

**Writes nothing in the repository** (`docs/agents.md` §8.3: a non-editing agent). The result is the agent report only. Budget: 60 minutes, hard.

**Allowed:**
- Read-only AWS inspection: aws-api MCP or the AWS CLI with read-only calls such as `describe-*`, `list-*` and `get-*`, and the Pricing API.
- AWS documentation (aws-docs MCP).
- Reading the repository.

**Forbidden:**
- creating, modifying or deleting any resource;
- `terraform plan` or `apply`;
- uploads;
- EC2 `--dry-run` launches;
- any paid call;
- printing credentials or account IDs (redact the account ID).

## Context (verified, 2026-11-21)

- **The job:** `modules/spark` GraphRun (see `modules/spark/SPARK.md`), Scala 3.3.9.
  - Spark 4.2.1 and Hadoop 3.5.0 are `Provided` (`project/Versions.scala`), consumed through the Scala 2.13 artifacts.
  - It runs on Java 17 and reads and writes `s3a://` roots.
  - The job jar comes from `sparkAnalytics/assembly` (about 4.6 MiB; Spark and Hadoop excluded).
  - The local real-data run takes about 200 s on a laptop. The inputs are about 50 MB (`<scratchpad>/p6/hadoop-run-r`, `er-run-h3`).
- **The account:** the earlier SCP deny on EMR is lifted for reads.
  - In us-east-2, STS, EMR `list-clusters`, `list-release-labels`, `describe-release-label` and EMR Serverless `list-applications` all succeed.
  - The newest release is emr-7.14.0: Spark 3.5.8, Hadoop 3.4.2.
  - `EMR_DefaultRole` and `EMR_EC2_DefaultRole` do not exist.
  - The EC2 On-Demand Standard vCPU quota is 16, and a default VPC exists.
  - `infra/terraform/` and `scripts/` are empty.
- **Earlier notes:** `docs/agent-runs/phase-06/emr-approval-request.md` (its SCP section is now out of date), and the Phase 4 decision P4-6 (`docs/agent-runs/phase-04/decision-register.md`).

## Questions to answer, with evidence (a documentation URL, or the exact read-only command and its output)

1. **EMR releases:** which EMR on EC2, EMR Serverless and EMR on EKS releases, if any, provide Spark 4.x on Scala 2.13? Which Scala version does EMR 7.x Spark use, and which Java is the default on EMR 7.14?
2. **Paths:** compare the feasible ways to run a Spark 4.2.1 / Scala 2.13 application on AWS, at minimum:
   - (a) EMR on EC2 with a bootstrap action that installs Apache Spark 4.2.1 (the Hadoop 3 build) and runs `spark-submit --master yarn` from a step;
   - (b) EMR on EC2 running Spark 4.2.1 in standalone mode on the nodes;
   - (c) an EMR Serverless custom image;
   - (d) anything simpler you find.

   For each, give the risks: the YARN 3.4.2 and Hadoop client interaction, S3A (hadoop-aws and AWS SDK v2 bundle versions matching Spark 4.2.1's Hadoop) against EMRFS, the shuffle service and dynamic allocation, Java 17, and how the Spark tarball is staged (internet download versus an S3 copy).
3. **Recommendation:** the single simplest feasible bounded path, with:
   - instance types and counts (smallest viable; the vCPU quota is 16);
   - auto-termination and idle timeout, and a maximum step time;
   - the logging location;
   - the networking (public subnet, no NAT gateway).
4. **Exact cost** in us-east-2 for the recommended path, from the AWS Pricing API or the documented price pages:
   - the EC2 on-demand rate and the EMR per-instance rate;
   - EBS;
   - S3 storage and requests;
   - any data transfer;
   - the estimate for one run (assume 1 hour), and a cost ceiling including retries;
   - the cost if the cluster were left running for 24 hours.
5. **The full resource list** the Terraform must create:
   - the S3 bucket(s), with encryption, public access block and lifecycle;
   - the EMR service role, the EC2 instance profile and its role, with exact managed or inline least-privilege policies;
   - the security groups;
   - the cluster definition or the submit-script approach. Should the cluster be Terraform-managed or created by an approved script? Weigh this against the CLAUDE.md rule that infrastructure is created only through Terraform, and the P8 guard on capacity changes;
   - teardown.
6. **Permission risks** you can identify read-only:
   - SCPs that may still deny `ec2:RunInstances`, `iam:CreateRole`/`PassRole` or S3 (say which you could and could not determine);
   - the service-linked role for EMR;
   - quotas.

## Report

The common report contract (`docs/agents.md` §7). Mark every unverified statement as unverified.
