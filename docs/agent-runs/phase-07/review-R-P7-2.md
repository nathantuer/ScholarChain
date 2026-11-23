# Review R-P7-2 (code-reviewer, 2026-11-23): APPROVE (0 BLOCKER, 0 MAJOR, 0 MINOR, 3 NIT)

Focused re-review of repair-01, repair-02 and repair-03 against the R-P7 findings (Read, Grep,
Glob only; relied on the orchestrator's recorded check: exit 0, 2,011 passed,
`inputs-sha256=1cd0d737…0ccb`). Condensed by the orchestrator; evidence references are the
reviewer's.

**Every R-P7 finding is fixed as directed, and repair-03 is correct.**

- **m1:** `priorLoads` also takes TIMED_OUT, FAILED and RUNNING steps of earlier invocations
  (NeptuneLoader.scala:322-346, 815-816); the timeout `endStep` result is reported
  (STEP_NOT_RECORDED, :558-559, :656-662). A load from a different manifest cannot be adopted (the
  RUN# content hash covers the manifest URI and SHA-256: REGISTRY_CONFLICT first,
  ArtifactRegistry.scala:402-423; and the header's manifestSha256 must match, :328); nor from a
  different graph run (candidates come only from `RUN#<this run>.loadRunIds`, :323-324); only loads
  Neptune reports as succeeded or running are adopted (:445-458). Tests at NeptuneLoaderSuite.scala
  :454-547.
- **m2:** cleanup issues reported in all loaders (NeptuneLoader.scala:665-731; VectorLoader.scala
  :174-216; MetricCacheLoader.scala:126-139; LoadSupport.scala:152-178); a SUCCEEDED report gets a
  WARNING so it stays valid.
- **m5:** duplicates found in validation before any write (MetricCacheLoader.scala:190-215).
- **m6, n1, n2:** documented (STORAGE.md:1812, 1837-1842, 1496). **n3:** SizeLimit, not retried
  (AwsErrors.scala:41, 76). **n4:** try/finally temporary directory; `deleteTree` does not follow
  symbolic links (StorageLoadMain.scala:140-166). §14 items 28 and 29 present, `[U]`.
- **m3, m4:** `s3:ListBucket` on the bucket ARN only, object grants prefix-scoped
  (storage-it/iam.tf:50-86); `s3vectors:GetIndex` on `index/*`, writes and queries on explicit
  index ARNs (:106-135). **No write permission is widened.**
- **n5:** no account-root fallback (main.tf:50-52); the variable is required, non-empty, and every
  entry must be a role or user ARN (variables.tf:89-108); README commands pass it.
- **repair-03:** the report code is derived from the error class only when the code is not upper
  snake (IssueCodes.scala:41-45); retry decisions use the error class alone and run before the
  mapping, so a validation failure cannot appear retryable; code checks that matter run on raw codes
  before mapping; every issue and rejected record goes through the safety net, so reports are
  written on every failure path; no credentials or record text reach details (no SDK `getMessage`
  in the adapters).

| # | Finding (owner: storage-engineer) |
|---|---|
| NIT-1 | The serviceCode `clean` limit (IssueCodes.scala:31-38) is bypassed in practice: the raw service code also appears unsanitised in `StoreError.message` (AwsErrors.scala:103; S3VectorsStore.scala:59; Retrier.scala:69). Not a security defect (service codes are not secrets), but STORAGE.md:1324 overstates the guarantee. |
| NIT-2 | No test pins the m1 adoption filter's negative cases at the `priorLoads` level (a different manifestSha256 in an earlier header; a different Neptune sourceUri). Protection is structural. |
| NIT-3 | `adoptOrSubmit` adopts when Neptune returns no sourceUri (`forall`, NeptuneLoader.scala:450); predates the repairs; m1 widens how often it applies. Consider `exists` once the real status shape is verified `[U]`. |

Reviewer risks: all AWS behaviours stay `[U]` (S3 404 vs 403 under the new grant; S3 Vectors
not-found vs access denied; the real Neptune status fields); m3 lets the loader list every key name
in the base bucket (documented); edge case: an earlier invocation whose header is SUCCEEDED but
whose step stayed RUNNING would have its completed load adopted on a later reload (harmless).

**Orchestrator disposition (O15):** Phase 7 code review complete with APPROVE. The three NITs are
recorded as open items for storage-engineer before the first `RequiresAws` window; they are not
changed tonight, so the reviewed code stays as reviewed.
