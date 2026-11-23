# Work order I7: infra-engineer, Terraform source for the bounded storage integration stack

Budget: 60 minutes. Write `infra/terraform/**` only. **Not allowed:** `terraform plan`, `apply`,
`destroy`, `import`, any AWS CLI or AWS API call, any MCP AWS call (decision P7-0; budget B-25).
Allowed: writing Terraform source, `terraform fmt`, `terraform init -backend=false` (provider
download from the public registry only; no AWS call) and `terraform validate`. No Git writes.

Sources: `modules/storage/STORAGE.md` (§3.8 roles and network, §4 tables, §5.2 vector bucket and
indexes, §11 cost-conscious integration plan, §14 open facts);
`docs/agent-runs/phase-07/aws-docs-verification.md`; `docs/agent-runs/phase-07/decision-register.md`;
the existing roots `infra/terraform/base` and `infra/terraform/emr-run` and `infra/terraform/README.md`
(conventions: exact provider pins, AWS provider 6.73.0 already cached in `base/.terraform`).

1. A new root **`infra/terraform/storage-it`** for the bounded integration stack of STORAGE.md §11,
   created and destroyed by the human per approved test window:
   - DynamoDB tables (on demand) with the exact keys of STORAGE.md §4 (no GSI unless §4 requires
     one; TTL only where §4 enables it, which is none);
   - an S3 Vectors vector bucket and the five indexes (`researcher-profile-v1`,
     `collaboration-community-v1`, `paper-abstract-v1`, `collaboration-path-v1`,
     `topic-institution-summary-v1`) with dimension and metric as variables and the
     non-filterable keys of `IndexSpec`, plus the small test index of §9 (`S3VectorsIT`) if §9
     needs it; check in the provider schema that these resources exist in 6.73.0
     (`aws_s3vectors_vector_bucket`, `aws_s3vectors_index`); if not, report it;
   - IAM: a loader role and a read-only runtime role with only the actions STORAGE.md §3.8 and §5
     list; nothing with `*` actions on data stores;
   - reuse the `base` bucket by remote state or variables for objects (no new bucket unless §11
     requires one).
2. A **separate** root **`infra/terraform/neptune-it`** (Neptune is the cost risk): the smallest
   cluster of §11 (one instance, IAM auth on, no public endpoint, in the `base` VPC; the loader role
   attached; deletion protection off; backup retention minimum), plus the in-VPC client §11 chooses,
   or a documented TODO if that choice needs the human. Variables default to nothing billable
   being created without explicit values where Terraform allows it.
3. Tags on everything: project, phase, `cost-guard = destroy-after-test`.
4. `infra/terraform/README.md`: a section per new root: what it creates, estimated cost per hour
   and per test window (from STORAGE.md §11; labelled estimates), the human-only apply and destroy
   steps with the expected `plan` summary, and the teardown checks.
5. Run `terraform fmt -check -recursive infra/terraform`, and in each new root
   `terraform init -backend=false` and `terraform validate`; report exact output.

Report with the `docs/agents.md` §7 contract. Do not claim anything is deployed.
