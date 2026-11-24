# Work order R-C8: code-reviewer, closing review (H8-6, H8-7, redaction)

Budget: 25 minutes. Read-only. The orchestrator's final `sbt -batch check` passed on the code (exit
0, 2,258 passed, 0 failed, 8 ignored, `cb160459…2814`; `verifyBuildPolicy` OK). Human decisions:
`decision-register.md` "Closing decisions".

Review:

1. **B8-2 / H8-6:** `project/AwsIntegrationTest.scala` (new), `project/BuildPolicy.scala`,
   `build.sbt` (registration, comments). Default builds and `sbt check` stay AWS-isolated (tag
   excluded in every project; isolation env unchanged for default `Test`); the opt-in gate cannot
   be passed accidentally (exact `SCHOLARCHAIN_AWS_IT=1`, named profile, Region); settings changes
   are transient; no credentials read; marker never written; `--dry-run` cannot reach AWS; the
   `check` alias cannot include the command; policy checks catch regressions.
2. **I8-2 / H8-7:** `infra/terraform/storage-it/iam.tf` (loader `WriteVectors` now test index only)
   and README §9.1, §11.2-§11.4. Confirm no Phase 7 loader code path needs `PutVectors`/`GetVectors`
   on a production index (check `StorageLoadMain` subcommands such as `status`, `abandon-load
   --store s3-vectors`, and the frozen `load-vectors`), that the runtime role and the Phase 8 roles
   are unchanged, and that the derived plan counts are labelled as derived.
3. **I8-3:** README runbook for `awsIntegrationTest` matches `project/AwsIntegrationTest.scala`.
4. **S8-7:** `modules/storage/STORAGE.md:43` redacted; no private local path remains in the Phase 8
   changed or new files.

Verdict APPROVE / REQUEST-CHANGES with ranked findings, file:line evidence and owner.
