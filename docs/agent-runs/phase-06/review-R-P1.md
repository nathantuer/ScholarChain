# Review R-P1 (code-reviewer, 2026-11-22): REQUEST-CHANGES (0 BLOCKER, 1 MAJOR, 3 MINOR, 3 NIT)

Summary by the orchestrator. This review covers the read-only plan of `infra/terraform/base` from work order P1.
- **Plan:** 26 to add, 0 to change, 0 to destroy, us-east-2, SHA-256 `a5944e2cee1bd5e15257562a1cc29bdb99d3698366d4c289dbd19fee74e22907`.
- **Plan files:** `<scratchpad>/p6/plan-base/`. Share only `base.plan.redacted.txt`.
- **Orchestrator checks:** the orchestrator recomputed the checksum, confirmed the 26/0/0 counts, confirmed that the redacted copy holds no 12-digit number, and confirmed that nothing under `infra/` changed.

**There is no security defect in IAM, S3 access or the network.**

## Findings

1. **F1, MAJOR (infra-engineer):** the `expire-spark-events` lifecycle size filter is unreliable.
   - `s3.tf:89-94` sets `object_size_greater_than = 0`. The plan shows that value and also `object_size_less_than = 0`, a provider default that `s3.tf` does not set.
   - The provider probably treats 0 as "unset", so neither value would reach S3.
   - The likely outcomes: S3 stores only the prefix, so the marker would expire after about 30 days (the failure is safe), or the apply would reject the `And` block.
   - None of these outcomes is a security problem or adds cost.
   - **Recommended before the apply:** set `object_size_greater_than = 1`, align README and the preflight with it, and have the preflight check that `ObjectSizeLessThan` is absent. A new plan follows.
   - **Simpler alternative:** drop the rule, because the bucket is emptied at the end of the phase.
2. **F2, MINOR:** EMRFS may probe `spark-events_$folder$`, which IAM does not allow. That would cost at worst one failed attempt.
   - **Fix:** use `s3a://` for `spark.eventLog.dir` in `emr-run`, or add the exact key to the IAM statement.
3. **F3, MINOR:** EMR adds its own security-group rules at launch.
   - **Fix:** add read-only checks to the README: `describe-security-groups` after launch, and `emr get-block-public-access-configuration` before launch.
4. **F4, MINOR:** AWSServiceRoleForEMRCleanup is account-wide.
   - **Fix:** rerun `get-role` just before the apply (P1 found the role absent). Destroying `base` deletes the role, and EMR re-creates it on demand.
5. **F5, NIT:** the PassRole condition uses StringEquals, where AWS uses StringLike `ec2.amazonaws.com*`. Both are correct in the `aws` partition.
6. **F6, NIT:** the VPC's default security group is left at its AWS defaults. It is unused.
7. **F7, NIT:** `DeleteObject` on `spark-events/*` also covers the marker. The `emr-run` precondition would catch a deleted marker.

## Unverified (from the reviewer's memory, stated as such)

- How the provider handles a size value of 0.
- EMRFS `_$folder$` probing.
- The exact security-group rules EMR adds in public subnets.

## Disposition

Pending the human: fix F1 (and F2) and plan again, or apply the current plan with the post-apply lifecycle check made mandatory.
