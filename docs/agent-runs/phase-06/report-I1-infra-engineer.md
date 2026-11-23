# Report I1 (infra-engineer, read-only, 2026-11-21): Spark 4 on EMR

Summary by the orchestrator of the agent's COMPLETE report. Nothing was written to the repository or created in AWS. Account, organization and policy IDs are redacted.

## Releases (verified with `describe-release-label` in us-east-2 and the AWS release guides)

| Release | Spark | Scala | Hadoop/YARN | Java |
|---|---|---|---|---|
| emr-7.14.0 | 3.5.8 | 2.12.18 | 3.4.2 | Corretto 17 |
| **emr-spark-8.2.0** (LTS, 2026-11-18) | **4.1.3-amzn-0** | **2.13.17** | **3.4.2-amzn-3** | 17 (default), 21 |
| emr-spark-8.1.0 | 4.1.1 | 2.13.17 | — | — |
| emr-spark-8.0.0 | 4.0.2 | — | — | 17 |

- The emr-spark-8.x labels are also on EMR Serverless and EMR on EKS. No release ships Spark 4.2.x.
- Source: https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark820-release.html

## Paths compared

| Path | Verdict |
|---|---|
| **(d) EMR on EC2, emr-spark-8.2.0, native Spark on YARN** | **Recommended:** no bootstrap; S3A supported; Java 17 |
| (a) emr-7.14 with a Spark 4.2.1 bootstrap | Many unverified parts: hadoop-aws and the SDK bundle, the Spark 3.5 shuffle service, staging the tarball |
| (b) emr-7.14 with Spark standalone | Worst option |
| (c) EMR Serverless custom image | Base still 4.1.x; needs ECR and an image push |

## Findings

- **F1 (verified in code):**
  - `SparkSessions.scala:22-23` forces `spark.driver.host` and `spark.driver.bindAddress` to `127.0.0.1`, and this setting cannot be overridden (:51-52).
  - `:56` sets the builder master from GraphRun's `--master` (default `local[*]`).
  - A multi-node YARN run therefore cannot work until this is fixed.
- **Runtime gap:**
  - The jar is compiled against Spark 4.2.1 and Hadoop 3.5.0, but the runtime is 4.1.3 and 3.4.2, so there is a risk of NoSuchMethodError at run time. The human decided to fix this by re-pinning to 4.1.3 and 3.4.2.
  - Scala 2.13.17 at run time against the 2.13.18 library at compile time is unverified, with low risk.

## Cost (Pricing API, us-east-2)

| Item | Rate |
|---|---|
| EC2 m5.xlarge | $0.192/h |
| EMR fee, m5.xlarge | $0.048/h |
| Public IPv4 | $0.005/h |
| EBS (EMR defaults) | about $0.0104/h |
| **Per node-hour, all-in** | **$0.2554** |

- S3 storage and requests (assumed up to 1 GB, 20k PUT/LIST, 200k GET): about $0.25.
- One 1-hour run on 1 primary + 1 core: about **$0.76**. Three attempts: about $2.30, so the cap is $3.
- Left running 24 h: $12.26.
- The account budget is $25 a month, with $0.045 spent.

## Permissions (read-only evidence)

- `iam simulate-principal-policy` with Region us-east-2 says `AllowedByOrganizations` true for every action needed:
  - EC2: RunInstances (m5.xlarge) and CreateSecurityGroup;
  - IAM: CreateRole, PassRole, CreateServiceLinkedRole, PutRolePolicy and CreateInstanceProfile;
  - S3;
  - EMR: RunJobFlow, AddJobFlowSteps and TerminateJobFlows.
- us-east-1 and us-west-2 are explicitly denied by an SCP, so the setup is limited to us-east-2 (inference).
- The SCP text itself cannot be read, so this is strong evidence, not proof.
- The EMR service-linked role does not exist yet; EMR creates it automatically, or Terraform can.
- The vCPU quota is 16. EMR block public access is on, and only port 22 is permitted.
- **Credential scope:** the default CLI profile is `AccountFullAccessRole`, not a read-only profile (`docs/agents.md` §9). Agents could mutate AWS through Bash. Recommended human or factory-engineer action: give agents a genuinely read-only profile.

## Resource list proposed for Terraform

See work order I2.
