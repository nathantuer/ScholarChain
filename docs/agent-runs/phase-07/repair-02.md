# Repair 02: infra-engineer, review R-P7 findings m3, m4, n5

- **Findings:** `review-report.md` m3 (`s3:ListBucket` only with an `s3:prefix` condition, so a
  missing object likely gives 403 instead of 404), m4 (`s3vectors:GetIndex` only on existing index
  ARNs, so `describeIndex` of an absent index likely gives 403), n5 (role trust defaulted to the
  account root).
- **Routed owner:** infra-engineer (`work-order-repair-02-infra-engineer.md`).
- **Repair report (condensed from the verbatim hand-back):** STATUS COMPLETE. Files modified:
  `infra/terraform/storage-it/iam.tf`, `main.tf`, `variables.tf`, `infra/terraform/README.md`.
  - m3 FIXED: statement `ListBucketForNotFound` grants `s3:ListBucket` on the bucket ARN with no
    condition; every `GetObject`/`PutObject` grant stays prefix-scoped. README §9.1 explains why and
    marks the 404 behaviour `[U]` until an approved window. Risk: the loader can list every key name
    in the base bucket (not read contents).
  - m4 FIXED: `DescribeAnyIndexInBucket` grants `s3vectors:GetIndex` on
    `<vector bucket ARN>/index/*`; `PutVectors`, `GetVectors` and `QueryVectors` stay on explicit
    index ARNs. README §9.1 updated; not-found behaviour `[U]`.
  - n5 FIXED in storage-it: `trusted_principal_arns` has no default, `nullable = false`, validation
    `length > 0`; the existing ARN regex rejects `:root`; the account-root fallback is removed.
    README §9.1, §9.3 and §9.4 pass the variable explicitly and check for no `:root` principal.
    neptune-it has no human trust policy (its loader role trusts only the Neptune service; its
    data-plane policies attach to the trust-gated storage-it roles), documented in README §10.1.
  - Commands: `terraform fmt -check -recursive infra/terraform` exit 0; `terraform validate` in both
    roots "Success! The configuration is valid." exit 0. One **guard block**: `terraform providers
    schema -json` ("Bash command mutates Terraform state; no agent has state-write permission
    (P7)"), probably an over-block; not retried; `validate` confirmed the attribute instead.
    `init` not rerun (providers unchanged). No sbt run (not relevant files). Expected plan counts
    unchanged.
- **Re-validation:** no relevant file changed (Terraform and Markdown, `docs/agents.md` §8.1), so
  the orchestrator's last `sbt -batch check` (`inputs-sha256=1cd0d737…0ccb`) stays current; focused
  re-review R-P7-2.
