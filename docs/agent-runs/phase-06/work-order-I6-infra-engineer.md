# Work order I6: infra-engineer, EMR preflight, run variables and read-only `emr-run` plan

**Authority:** `decision-register.md`, round 4: the read-only `emr-run` plan, the per-run `run.auto.tfvars`, and the read-only preflight. Budget: 40 minutes.

**Allowed writes:**
- `infra/terraform/emr-run/run.auto.tfvars` (gitignored);
- `infra/terraform/emr-run/.terraform/`;
- the scratchpad.

## Forbidden

- No other repository edit unless a concrete defect blocks the plan. In that case, stop and report it instead of fixing it.
- No `sbt`.
- No `terraform apply`, `destroy`, `state` or `-auto-approve`. Never type the words apply or destroy in a Bash command.
- No running `scripts/emr-upload-inputs.sh`.
- No AWS write.
- Redact the account ID as `<ACCOUNT>`.

AWS uses the default profile, whose Region is us-east-1, so pass `--region us-east-2` explicitly. The shell is zsh.

## Fixed inputs

| Item | Value |
|---|---|
| Bucket (`base` applied by the human) | `scholarchain-emr-run-5d293c4dd02bdbc760ec3dea19` |
| Jar (rebuilt 2026-11-22 by the orchestrator) | `<repo>/modules/spark/target/scala-3.3.9/scholarchain-spark-0.1.0-SNAPSHOT.jar`, SHA-256 `6b04ed1c09319e3cbea5a8d51a60f5b515f7a2569b2297376c4e021b7d728cd0` |
| Hadoop root and run | `<private-backup>/p6-inputs-backup/hadoop-run-r`, `run1:5a1e3c00-0000-4000-8000-000000000005` |
| ER root and run | `<private-backup>/p6-inputs-backup/er-run-h3`, `run1:5a1e3c00-0000-4000-8000-0000000000e1` |
| Config | `<scratchpad>/p6/s4r-graph.conf` (the same config as graph-run-5 and graph-run-6; `benchmark-pairs = "default"`) |
| Graph run ID for the EMR attempt | `run1:5a1e3c00-0000-4000-8000-00000000e301` (a retry would use `…e302`) |
| `started_at` | `2026-11-22T18:00:00Z` |
| `jar_key` | `jars/scholarchain-spark-0.1.0-SNAPSHOT-6b04ed1c.jar` |
| `config_key` | `config/graph-emr-e301.conf` |

## Steps

1. **Preflight, read-only:** run `scripts/emr-preflight.sh` with the inputs above and `--bucket <bucket>`. It must print `PREFLIGHT PASSED`, 0 active clusters in us-east-2, the lifecycle OK line, and a jar SHA-256 equal to the one above. Save the output to `<scratchpad>/p6/preflight-e301.log`. If anything fails, stop and report.
2. **Run variables:** write `infra/terraform/emr-run/run.auto.tfvars` with the values above (README §3.4). Leave `graphrun_master` unset.
3. **Plan:** in `infra/terraform/emr-run`, run `terraform init -input=false -lockfile=readonly` (no upgrade; report any download), `terraform fmt -check`, `terraform validate`, and then:
   ```
   terraform plan -input=false -no-color -out=<scratchpad>/p6/plan-emr-run/emr-run.tfplan
   ```
   Then:
   - save `terraform show -no-color` to `emr-run.plan.txt`;
   - make a redacted copy, `emr-run.plan.redacted.txt`, and scan it for 12-digit runs;
   - save `terraform show -json` to `emr-run.plan.json`;
   - run `shasum -a 256` on the `.tfplan`.
4. **Report from the plan:**
   - the counts (expect 1 to add);
   - the release label;
   - the instance groups (type, count, market);
   - `keep_job_flow_alive_when_no_steps`, the `auto_termination_policy`, and `termination_protection`;
   - the log URI and the service role, instance profile, subnet and security groups (redacted);
   - the **exact step args, in full**;
   - `action_on_failure`;
   - the configurations (Spark sizing, event log dir, core-site);
   - the tags.
   Also give the worst-case cost of one attempt, from README §2.
5. **The upload command:** give the exact `scripts/emr-upload-inputs.sh` command line for the human, with every argument filled in from the table above, and the expected object counts from the preflight.

Report with the contract in `docs/agents.md` §7.

Scratchpad: `<scratchpad>`.
