# ScholarChain Terraform remote state: design (not implemented)

Owner: infra-engineer. Authority: Phase 12 work order I12-1 item 1; human decision H12-A2 ("Keep
local backends for the course environment; document a reproducible remote-state design with
locking; do not migrate"). Open item P7 (docs/agents.md section 10: plan permissions against
remote state are decided with the backend choice).

**Status: design only.** Every root keeps `backend "local"`. Nothing in this file has been
created, initialised, migrated or tested. No AWS call was made to write it. The documentation facts
below are from general knowledge of Terraform and S3 and are marked `[U]`: they were not re-read in
this session, because no documentation server was available to the agent. The human, or a later
approved session, checks them before the migration.

## 1. Why remote state, and why not now

- Local state lives in one folder on one laptop. It has no lock shared between people, no
  versioned history, and no backup unless the human makes one. It also cannot be read by a CI
  job or by a second operator.
- The course environment has one operator, the human, so these gaps are accepted for now
  (H12-A2). A migration is itself a state operation (`terraform init -migrate-state`), which
  agents may not run. It needs its own approval.
- **When to migrate:** before a second operator or CI runs Terraform, before any persistent
  environment (`environment = "prod"`, `cost_guard = "persistent"`) is created, or when the human
  decides.

## 2. Design

| Item | Choice | Why |
|---|---|---|
| Backend | `s3` with `use_lockfile = true` (S3-native lock files) | Terraform 1.10 and later can lock with a lock object next to the state object, so no DynamoDB lock table is needed [U]. The pin is `= 1.17.0`, which satisfies 1.10 or later. The `dynamodb_table` argument is deprecated [U] and is not used. |
| State bucket | One dedicated bucket, `scholarchain-tfstate-<generated suffix>`, in us-east-2 | It is kept apart from the run bucket, because run data is emptied at teardown and state never is. The generated suffix keeps the account ID out of the repository, as `base` does. |
| Versioning | Enabled | Every state write keeps a recoverable previous version. This is the only undo for a bad apply or a corrupted state. |
| Noncurrent versions | A lifecycle rule expires noncurrent versions after 90 days and keeps at least the 10 newest | This bounds storage cost without losing recent history. |
| Encryption | SSE-S3 (AES256) by default, plus `encrypt = true` in the backend | AWS-managed encryption (H12-A7). State holds resource IDs and ARNs. With the ScholarChain design (no secret values in Terraform, H12-A7) it never holds a secret value. SSE-KMS with a customer-managed key is not justified for one operator. |
| Public access | All four public-access-block settings true; `BucketOwnerEnforced` | State is never public. |
| Transport | A bucket policy denies `aws:SecureTransport = false` and TLS below 1.2 | The same as the run bucket (`base/s3.tf`). |
| Access policy | A bucket policy that allows only (a) the human's administrator role (read and write of every key) and (b) an optional read-only planning role. Everyone else is denied, using `aws:PrincipalArn` conditions. | See section 4. |
| Deletion safeguard | `force_destroy = false` and `prevent_destroy = true` on the bucket resource | The bucket outlives every other root. Deleting it is a human data deletion with a recorded approval. |
| Keys | One key per root and environment: `scholarchain/<environment>/<root>/terraform.tfstate` | Roots stay isolated: one root's apply cannot overwrite another root's state. |
| Region | `us-east-2` | The same as every resource (H12-A1). |

Per-root keys for the course environment. `base` and `emr-run` were created before the
`environment` variable existed, and they stay `course`:

| Root | Key |
|---|---|
| `base` | `scholarchain/course/base/terraform.tfstate` |
| `emr-run` | `scholarchain/course/emr-run/terraform.tfstate` |
| `storage-it` | `scholarchain/course/storage-it/terraform.tfstate` |
| `neptune-it` | `scholarchain/course/neptune-it/terraform.tfstate` |
| `foundation` | `scholarchain/course/foundation/terraform.tfstate` |
| `network` | `scholarchain/course/network/terraform.tfstate` |
| `identity` | `scholarchain/course/identity/terraform.tfstate` |
| I12-2 roots | `scholarchain/course/<root>/terraform.tfstate` |

### 2.1 Bootstrap of the state bucket

The bucket cannot hold its own state before it exists. It is therefore created by a small
bootstrap root (`state-backend`, to be authored by infra-engineer when the migration is approved)
that keeps a **local** backend for good. The human backs up that local state file outside the
repository. The bootstrap root contains exactly the resources in section 2: the bucket, versioning,
encryption, the public access block, ownership controls, lifecycle and policy. It contains nothing
else.

### 2.2 Backend configuration (partial configuration, nothing account-specific committed)

Each root would get:

```hcl
terraform {
  backend "s3" {}
}
```

with a private, uncommitted `backend.hcl` per root, kept outside the repository:

```hcl
bucket       = "scholarchain-tfstate-<suffix>"
key          = "scholarchain/course/network/terraform.tfstate"
region       = "us-east-2"
encrypt      = true
use_lockfile = true
```

Partial configuration keeps the bucket name out of the repository [U]. In every consumer, the
`terraform_remote_state` data sources change from `backend = "local"` (`config.path`) to
`backend = "s3"` with the same bucket and the producer's key. That is a reviewed code change by
infra-engineer.

## 3. Migration procedure (human only, after a recorded approval; never by an agent)

Order: producers before consumers, so that each consumer can read the migrated state. Migrate
`base`, then `foundation`, `network` and `identity` (any order among these three), then
`storage-it`, then `neptune-it`, then the I12-2 roots. `emr-run` is migrated only while its state
is empty (between runs).

For each root:

1. Confirm that no apply is running and that `terraform plan` shows no changes.
2. Back up the local state file to a private location outside the repository, and record its
   SHA-256 under `docs/agent-runs/` (the checksum only, never the content).
3. Replace `backend "local" { ... }` with `backend "s3" {}` (an infra-engineer change, reviewed).
4. Run `terraform init -migrate-state -backend-config=<private backend.hcl>` and answer `yes`
   to the copy prompt.
5. Run `terraform plan`. Expect **no changes**. Any change means stop: restore the backup (step
   2) and ask infra-engineer.
6. Only after every producer of a consumer has been migrated: switch that consumer's
   `terraform_remote_state` sources to `s3` (a reviewed change). Plan the consumer and expect no
   changes.
7. Keep the local backup until the next successful apply, then delete it (a human action).

Rollback: restore the backed-up local state file, put `backend "local"` back, and run
`terraform init -migrate-state` back to local.

## 4. Plan permissions against remote state (P7, for the human's decision)

| Principal | State bucket permissions | Use |
|---|---|---|
| Human administrator role | `s3:ListBucket` on the bucket; `s3:GetObject`, `s3:PutObject` on `scholarchain/*`; `s3:DeleteObject` on `scholarchain/*.tflock` only (lock release) | plan, apply, migration |
| Read-only planning role (optional) | `s3:ListBucket`; `s3:GetObject` on `scholarchain/*`; nothing else | `terraform plan -lock=false` only. Without write access it cannot take the lock, so it must not run while an apply is in progress. Its cloud permissions are the read-only profile's. |

A plan run with the lock enabled writes and deletes `<key>.tflock` [U]. A read-only role therefore
plans with `-lock=false`. A read-only role must never apply. Even with write permission it could
not apply a plan it cannot lock.
