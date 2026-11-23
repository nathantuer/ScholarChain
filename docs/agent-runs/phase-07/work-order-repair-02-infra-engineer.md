# Work order repair-02: infra-engineer, findings from review R-P7

Budget: 30 minutes. Write `infra/terraform/**` only. Same limits as work order I7: `terraform fmt`,
`terraform init -backend=false` (local plugin dir) and `terraform validate` only; no plan, apply,
destroy, import, AWS CLI, API or MCP call; no Git writes. Read
`docs/agent-runs/phase-07/review-report.md`.

1. **m3:** grant the loader role `s3:ListBucket` on the bucket ARN without the `s3:prefix`
   condition (so S3 returns 404, not 403, for a missing object), keeping every object-level grant
   prefix-scoped; say in README §9 why, and that it is `[U]` until the first approved window.
2. **m4:** grant `s3vectors:GetIndex` on the vector bucket's index ARN pattern (`…/index/*`) so
   `describeIndex` of an absent index returns not-found rather than access denied; keep every write
   and query grant on explicit index ARNs.
3. **n5:** require a non-empty `trusted_principal_arns` (variable validation) in both roots instead
   of defaulting to the account root; update README §9 and §10 (the human names their role before
   any plan).
4. Run `terraform fmt -check -recursive infra/terraform`, and `terraform validate` in both roots;
   report exact output.

Report with the `docs/agents.md` §7 contract, one line per finding.
