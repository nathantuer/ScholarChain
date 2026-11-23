# Work order R-I2: code-reviewer, review of the EMR Terraform and scripts (I2)

**Read only.** Verdict: APPROVE, REQUEST-CHANGES or BLOCKED-ON, with numbered findings (BLOCKER, MAJOR, MINOR, NIT) and file and line evidence. Budget: 60 minutes.

## Sources

- `work-order-I2-infra-engineer.md`
- `report-I1-infra-engineer.md`
- `decision-register.md`, round 2
- CLAUDE.md "Security invariants"
- `docs/agents.md` §5 and §8 (D2, P7, P8)

## Scope

- `infra/terraform/README.md`
- `infra/terraform/base/*.tf` and `.terraform.lock.hcl`
- `infra/terraform/emr-run/*.tf` and `.terraform.lock.hcl`
- `scripts/emr-preflight.sh`, `emr-upload-inputs.sh`, `emr-run-status.sh`, `emr-fetch-results.sh`

Ignore `.terraform/` directories (provider binaries).

## Check

1. **Security:**
   - no ingress from 0.0.0.0/0;
   - least-privilege IAM, including the two extra bucket-level actions;
   - the trust policies, with their confused-deputy conditions;
   - the PassRole scope;
   - encryption, the public access block, BucketOwnerEnforced, TLS only;
   - no secrets and no account IDs;
   - no NAT gateway;
   - the S3 endpoint policy.
2. **Bounded cost:**
   - `keep_job_flow_alive_when_no_steps=false`;
   - idle timeout 900 s;
   - `timeout 2700` with its precondition;
   - `ActionOnFailure=TERMINATE_CLUSTER`;
   - the variable validations;
   - exactly 1 primary and 1 core m5.xlarge on demand;
   - the `emr-spark-8.2.0` release;
   - us-east-2 only.

   Can any variable value or input escape the $3 / 45-minute / 15-minute limits?
3. **Correctness:**
   - EMR tagging for `AmazonEMRServicePolicy_v2`;
   - the `terraform_remote_state` wiring with the local backend;
   - the service-linked role handling;
   - the executor and YARN sizing;
   - the Spark event log;
   - the `core-site` classification for `fs.s3a.endpoint.region`;
   - the step arguments against GraphRunArgs (`modules/spark/src/main/scala/scholarchain/spark/GraphRunArgs.scala`);
   - the `s3a://` roots;
   - the `graphrun_master` variable. S6 (F1) is pending, so flag the dependency rather than failing it.
4. **Rules:**
   - Nothing lets an agent plan, apply or destroy, or upload without the human.
   - Is the human-only enforcement of `emr-upload-inputs.sh` adequate?
   - Do the README command sequence and teardown match D2 and P7?
5. **Scripts:**
   - `set -euo pipefail`;
   - quoting;
   - read-only behaviour of the preflight and status scripts;
   - the refusal path of the upload script;
   - redaction of account IDs;
   - the negative-path exit codes of the preflight (I2 did not observe them).
6. **The pins question:** Terraform and provider pins live outside the `project/*` ledger. Record it as a finding for the human. It is not a defect of I2.
