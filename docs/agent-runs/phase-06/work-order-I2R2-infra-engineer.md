# Work order I2R2: infra-engineer, repairs from re-review R-I2R

**Edits:** `infra/terraform/**` and `scripts/**` only. **Budget: 45 minutes, hard.** The prohibitions of I2 and I2R apply. Do not run sbt.

Read `review-R-I2R.md`.

1. **N1:** allow `s3:GetObject` on the exact bare keys `${bucket_arn}/spark-events`, `${bucket_arn}/output` and `${bucket_arn}/work` in the instance-role policy, so that a HEAD on a missing key returns 404, not 403. Keep everything else least-privilege, and document why in README §1.1.
2. **N2:**
   - README plan-review step: the base plan must show `object_size_greater_than = 0` on the `spark-events` lifecycle rule;
   - a post-apply read-only check: `aws s3api get-bucket-lifecycle-configuration --bucket <bucket>` must show `ObjectSizeGreaterThan: 0`.
   - Add the check to `emr-preflight.sh` (read-only) if that is simple.
3. **N3:** reword the `emr-upload-inputs.sh` header and README §3.3. The `/dev/tty` gate stops plain non-interactive callers, such as the agent Bash tool (which has no terminal). A pseudo-terminal wrapper can defeat it. The remaining barriers are the permission prompt (no allow rule) and policy. The guard rule is a pending factory-engineer item.
4. **N4:** README §1.4 and §6: destroy `emr-run` before emptying the bucket or deleting the marker. Give the fallback `terraform destroy -refresh=false` for when the marker is gone.
5. **NITs:**
   - reject `.` path segments (`/./`, a leading `./`, a trailing `/.`) in the prefix validations and in the script checks;
   - route the stdout of `aws s3 cp` in the upload and fetch scripts through `redact` as well.
6. **Test harness:** make it write a persistent summary log (for example `<scratchpad>/scripttest/last-run.log`) with each case name and its result, so the reviewer can read it.

## Checks

`terraform fmt -check -recursive`, `validate` in both roots, `bash -n`, and the harness. Show every exit code.

## Report

The common report contract.
