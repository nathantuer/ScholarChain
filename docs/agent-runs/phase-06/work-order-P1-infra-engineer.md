# Work order P1: infra-engineer, read-only plan of infra/terraform/base

**Authority:** `decision-register.md`, "Human decisions, round 3". It is a narrow amendment that lets you plan `base` only. The README line "Agents never plan" is superseded for this step only; do not edit the README.

**Writes nothing in the repository.** Terraform may touch `infra/terraform/base/.terraform/` (already initialised with provider 6.73.0). All outputs go to `<scratchpad>/p6/plan-base/`. Budget: 30 minutes.

## Forbidden

- `terraform apply`, `destroy`, `import`, `state` subcommands, `-auto-approve`, `-refresh-only` applies.
- Any `emr-run` plan, any upload, any AWS write or mutation, any spend.
- Printing credentials. Redact the 12-digit account ID in everything you report (replace it with `<ACCOUNT>`).
- Running `sbt`.
- Re-running `terraform init` with upgrade. Run plain `terraform init` only if `validate` reports that init is required, and report the download.

Never type the words apply or destroy in a Bash command; the guard blocks them literally. Put any notes in your report, not in heredocs.

## Steps

1. Run `aws sts get-caller-identity` and `aws configure get region` with the profile in use, redacted. If the session has expired, stop: return BLOCKED-ON human ("run `! aws login`").
2. Read-only checks:
   - `aws iam get-role --role-name AWSServiceRoleForEMRCleanup` (exists or not; this decides `create_emr_cleanup_service_linked_role`);
   - `aws emr list-clusters --active --region us-east-2 --query 'length(Clusters)'`;
   - any existing `scholarchain-emr-run-*` bucket, VPC or role names that would collide with the plan.
3. In `infra/terraform/base`, run `terraform fmt -check` and `terraform validate`.
4. Run `terraform plan -input=false -no-color -out=<scratchpad>/p6/plan-base/base.tfplan` in `infra/terraform/base`. Then:
   - `terraform show -no-color <that plan>` saved to `base.plan.txt` (account ID redacted in a second copy, `base.plan.redacted.txt`, which is the one reviewers read);
   - `terraform show -json` saved to `base.plan.json`;
   - `shasum -a 256` of the `.tfplan`.
   Use the Write tool or plain redirects into the scratchpad; do not leave plan files inside `infra/`.
5. Summarise from the plan:
   - the resource counts (add, change, destroy) and the list of resource addresses;
   - every IAM statement: actions, resources, conditions; the managed policy ARNs; trust policies; PassRole scope;
   - S3: name pattern, encryption, public access block, ownership, bucket policy, lifecycle rules (does `expire-spark-events` show `and { prefix = "spark-events/", object_size_greater_than = 0 }`?), versioning, `force_destroy`, the marker object;
   - network: VPC and subnet CIDRs, IGW, routes, endpoint, security groups and every rule (confirm no ingress);
   - the Region in the provider, and the tags.
   - Compare each item against `infra/terraform/README.md` §1.1, §3.2 and §7, and list every difference.
6. Charges: list every resource in the plan that bills while idle (expected: S3 storage only). Name any that bills per hour.
7. Teardown: list what a later `base` teardown must remove and in what order (README §6). Note anything that `force_destroy = false` or the service-linked role would block.

Report with the contract in `docs/agents.md` §7. Include the plan checksum, the counts and the scratchpad paths.

Scratchpad: `<scratchpad>`.
