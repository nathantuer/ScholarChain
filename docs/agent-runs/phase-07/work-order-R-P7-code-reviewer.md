# Work order R-P7: code-reviewer, Phase 7 implementation review

Budget: 60 minutes. Read-only (Read, Grep, Glob). Review the whole Phase 7 change set against the
README gate, with emphasis on **schema and failure-handling behaviour** (README :1432: "The reviewer
approves schema and failure-handling behavior").

Scope (all uncommitted; `git status` shows the set):
- `modules/storage/**` (code, tests, `STORAGE.md`, example config);
- `tests/src/test/scala/scholarchain/tests/storage/**`;
- `build.sbt` and `project/Versions.scala` (work order B7);
- `infra/terraform/storage-it/**`, `infra/terraform/neptune-it/**`, `infra/terraform/README.md`
  changes (work order I7).

Sources: README.md :1350-1433 (Phase 7 and gate), :640-668, :2295-2349; `CLAUDE.md` (module
boundaries, security invariants); `docs/agents.md` §3 (ownership); `docs/agent-runs/phase-07/`
(decision register, `aws-docs-verification.md`, design reviews R-D7 and R-D7-2, agent reports,
`test-report.md`, `progress-ledger.md`).

Check:

1. **Schema:** DynamoDB keys and items, vector index specs and metadata, Neptune file sets and
   headers, `LoadReport` and `RejectedRecord`, run manifests: consistent with STORAGE.md and the core
   contracts; no invented IDs; Phase 6 layouts unchanged.
2. **Failure handling:** retry classification (only transient errors retried; validation and
   condition failures never retried; ambiguous 500s handled); conditional writes and the
   ArtifactRegistry occupant claim (serialization, other run refused after a failure, holder
   re-check); Neptune loader status handling and reconciliation; vector duplicate keys; rejected
   records are recorded, never silently dropped or written; nothing writes after a failed
   validation.
3. **Gate items 1-6:** do the tests (module tests and T7) actually prove what they claim? Look for
   tests that pass vacuously, assert only zero, or compute expected values from the code under test.
4. **Security and cost:** no credentials, account IDs or real ARNs in code, config, tests or
   Terraform; the CLI refuses AWS writes without `--profile` and `--confirm-run`; `RequiresAws` suites
   are excluded by `sbt check` and bounded; IAM least privilege in the Terraform (read-only runtime
   role); Neptune not public; cost-guard tags; nothing in the change can create AWS resources without
   a human apply.
5. **Boundaries and build:** `storage` depends only on `core`; parquet and Hadoop stay `Optional`
   and out of `rag` and `services`; ownership (each file written by its owner per `docs/agents.md`
   §3); no Phase 8 work (no embedding generation, no index population).
6. **Honesty of documentation:** STORAGE.md §14 (unverified facts) and §15 (implementation status)
   match the code; nothing is claimed deployed or verified against AWS.

Return a verdict (APPROVE, REQUEST-CHANGES or BLOCKED-ON) with findings ranked BLOCKER, MAJOR,
MINOR, NIT, each with `file:line` evidence and the owner.
