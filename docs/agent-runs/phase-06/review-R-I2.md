# Review R-I2 (code-reviewer, 2026-11-21): REQUEST-CHANGES (3 MAJOR, 6 MINOR, 3 NIT, 1 dependency, 1 human item)

Summary by the orchestrator, from the review of the I2 EMR Terraform and scripts.

## Findings

1. **MAJOR:** `spark.eventLog.dir` points at the `spark-events/` prefix, but nothing creates that folder. Spark would fail at startup (reviewer's knowledge, unverified).
2. **MAJOR:** `timeout 2700` has no `--kill-after`. A driver that hangs during shutdown would keep the step running, and the idle timeout does not apply while a step is running. The 45-minute bound can be escaped.
3. **MAJOR:** the human-only protection of `emr-upload-inputs.sh` is overstated. The guard does not block it, and `--yes` skips the confirmation. The only structural barrier today is the permission prompt (no allow rule).
   - Script fix: infra-engineer.
   - Guard rule: factory-engineer, with the human's ratification.
4. **MINOR:** usage errors exit 1, not 2.
5. **MINOR:** the upload script's AWS-error checks fail open.
6. **MINOR:** account-ID redaction is incomplete; stderr is not redacted.
7. **MINOR:** the YARN vCore count leaves out the application master (5 against 4).
8. **MINOR:** Terraform accepts some arguments that GraphRun rejects: equal run IDs, a `local` master, and `//` in prefixes.
9. **MINOR:** `run.auto.tfvars` is not gitignored (build-engineer).
10. **NIT:** the `base` lock file is stale (`~> 6.0`).
11. **NIT:** `bucket_key_enabled` has no effect under SSE-S3.
12. **NIT:** the S3 endpoint policy is the default full-access policy (accepted).
13. **Dependency:** `graphrun_master` cannot be set until S6 (F1) lands.
14. **For the human:** the Terraform and provider pins, and the EMR release, sit outside the `project/*` ledger.

**Verified correct:**
- no ingress rules and no NAT gateway;
- encryption, the public access block, TLS only;
- least-privilege IAM, with confused-deputy conditions on the service role;
- the tags;
- 1+1 m5.xlarge on demand, us-east-2 hard-coded, idle timeout 900 s, TERMINATE_CLUSTER;
- the step arguments match GraphRunArgs;
- the README sequence matches D2 and P7.

## Orchestrator ruling O20

- Findings 1 to 8 and 10 to 12 go to **I2R** (infra-engineer).
- Finding 9 is a one-line `.gitignore` change. It goes to build-engineer after S6, when no other agent is editing.
- The guard rule of finding 3 is a constitutional change: it is recorded for the human and not dispatched.
- Finding 13 is handled by S6.
- Finding 14 goes to the human.
