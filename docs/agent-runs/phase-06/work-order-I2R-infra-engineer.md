# Work order I2R: infra-engineer, repairs from review R-I2

**Authority:** as I2. **Edits:** `infra/terraform/**` and `scripts/**` only. **Budget: 60 minutes, hard.**

The same prohibitions as I2: no plan, apply, destroy, import or state commands; no AWS mutation; no uploads; no paid calls; do not run sbt.

Read the R-I2 findings in `review-R-I2.md`.

## Repairs

1. **F1, the event-log folder:**
   - make sure `s3://<bucket>/spark-events/` exists before the run, for example with an `aws_s3_object` marker in `base`, or a marker written by the human-run upload script;
   - or move the event log under a prefix that is sure to exist.

   Document the choice.
2. **F2, the step bound:** use `timeout --kill-after=120 2700 …`. Extend the precondition to require `--kill-after`, and update README §1.3 and §4. Work out the real worst-case step time (2,820 s) and put it in the cost table.
3. **F3, the upload script:**
   - correct the header comment: the guard does not block this script; the protection is the required flag, a typed confirmation, the absence of an allow rule (so a prompt appears), and policy;
   - remove `--yes`, or read the confirmation from `/dev/tty`, so that a non-interactive caller cannot confirm.

   The guard rule is factory-engineer's; do not touch `.claude/`.
4. **F4:** give usage errors exit 2 in all four scripts, including an option given last without its value.
5. **F5:** in `count_objects` and `head-object`, treat only a not-found result (404 / NoSuchKey) as absent. Any other AWS error aborts with exit 1 and a redacted message.
6. **F6:** route stderr from AWS calls through `redact` in all scripts, and make the README claim match what the scripts do.
7. **F7:** account for the application master's vCore. Set `spark.yarn.am.cores=1` explicitly and state the scheduler assumption, or size the executors so that vCores fit (for example 1 executor × 3 cores, or 2 × 1), whichever is simplest and documented. Memory must still fit.
8. **F8:** Terraform validations so that:
   - the three run IDs differ;
   - `graphrun_master` is either empty or does not start with `local`;
   - prefixes contain no `//` and have no leading or trailing slash.
9. **F10:** rerun `terraform init -backend=false` in `base` so that its lock file records `= 6.73.0`.
   - If `terraform providers lock -platform=darwin_amd64 -platform=linux_amd64` needs no state and no AWS call, add those hashes. Otherwise note it.
   - Use `TF_PLUGIN_CACHE_DIR` in the scratchpad to avoid a second download.
   - Do not name `.terraformrc` or `.terraform.d` in Bash text; that is a known guard block.
10. **F11, F12:** a comment on `bucket_key_enabled` (no effect under SSE-S3), or remove it. Optionally restrict the S3 endpoint policy if that is simple and safe; otherwise leave it.

**Out of scope:**
- F9 (`.gitignore`): build-engineer.
- F13: S6.
- F14: the human.

## Checks

The same as I2: `terraform fmt -check -recursive`, `terraform validate` in both roots, and `bash -n` on every script. Test each script's usage-error exit code and the upload script's refusal locally, with no AWS. Show exit codes with `echo "exit=$?"` right after each command.

## Report

The common report contract.
