# Work order I5: infra-engineer, R-P1 repairs and the replan of `base`

**Authority:** `decision-register.md`, round 3 ("R-P1 disposition: option A", O26). **Source:** `review-R-P1.md`. Budget: 45 minutes.

You may edit only `infra/terraform/**` and `scripts/**`. Both are your owned paths, and neither is relevant under §8.1, so do not run sbt.

## Forbidden

- `terraform apply`, `destroy`, `import`, `state`, `-auto-approve`.
- Any `emr-run` plan, upload, or AWS mutation.
- Printing credentials.

Redact account IDs as `<ACCOUNT>`. Never type the literal words apply or destroy in a Bash command; put prose in files with the Write and Edit tools, not in heredocs. The shell is zsh. AWS uses the default profile, whose Region is us-east-1, so pass `--region us-east-2` on every regional check.

## Repairs

1. **F1, MAJOR: remove the `expire-spark-events` lifecycle rule** from `base/s3.tf`. Keep `expire-emr-logs` and `abort-incomplete-multipart-uploads`. The marker then never expires.
   - Update every place that expects the rule:
     - README §1.4 and §3.2: drop the size-filter checks, and state that event logs are removed when the bucket is emptied in §6.2;
     - the cost text, if it mentions expiry;
     - `scripts/emr-preflight.sh`: the `--bucket` lifecycle check now confirms that **no** lifecycle rule's filter matches `spark-events/` or the whole bucket with an Expiration. The abort-multipart rule has an empty filter but no Expiration, so it is fine;
     - the script test harness `<scratchpad>/p6/scripttest/run-tests.sh` if it covers this check. Update its cases and run it.
2. **F2, MINOR:** add the exact key `<bucket>/spark-events_$folder$` (GetObject only) to the `HeadBareDirectoryKeys` statement in `base/iam.tf`, and update README §1.1 (the reason: EMRFS probes the `_$folder$` key; unverified, from review). Add no other keys.
3. **F3, MINOR, documentation and checks:** add two read-only checks to README:
   - before the launch: `aws emr get-block-public-access-configuration --region us-east-2`;
   - after the launch: `aws ec2 describe-security-groups --region us-east-2 --group-ids <primary> <core>` to inspect the rules EMR added (expect no 0.0.0.0/0 ingress except what EMR documents).
   Also qualify the §7 "no ingress rules at all" line as "none declared; EMR adds its own at launch".
4. **F4, MINOR, documentation:** in README §3.2, rerun `aws iam get-role --role-name AWSServiceRoleForEMRCleanup` immediately before the apply. Note in §6 that destroying `base` deletes this account-wide role, and that EMR re-creates it on demand.
5. **F5 to F7, NITs:** document only, in one README "Accepted review notes" list. Change no code:
   - F5: StringEquals for PassRole is correct in the `aws` partition.
   - F6: the VPC's default security group is unused and left at its AWS defaults.
   - F7: `DeleteObject` covers the marker; the `emr-run` precondition catches a deleted marker.

## Verification

In `infra/terraform/base`:
- `terraform fmt -check -recursive` (also over `infra/terraform`) and `terraform validate`;
- `bash -n` on every changed script, and the script test harness.

Then, read only:
- `aws iam get-role --role-name AWSServiceRoleForEMRCleanup` (expect NoSuchEntity);
- `terraform plan -input=false -no-color -out=<scratchpad>/p6/plan-base-2/base.tfplan`;
- `terraform show -no-color`, saved to `base.plan.txt`, plus the redacted copy `base.plan.redacted.txt` (with a scan for 12 digits), and `show -json`, saved to `base.plan.json`;
- `shasum -a 256 base.tfplan`.

Leave no plan files in `infra/`. Expect 26 to add; the count does not change, because a rule is not a resource. Report:
- the new checksum;
- the counts;
- the exact planned lifecycle block;
- the HeadBareDirectoryKeys literal keys from `iam.tf`;
- a diff summary of every changed file.

Report with the contract in `docs/agents.md` §7.

Scratchpad: `<scratchpad>`.
