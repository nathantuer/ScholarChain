# Work order R5: code-reviewer, re-review of C2 after C3 and C3B (README job 2)

**Read-only.** Owner: code-reviewer. **Budget: 45 minutes.** Dispatched only after the orchestrator's `sbt -batch check` for C3B passes (hash in `C3B-report-and-verification.md`). No editing agent runs.

Inputs: `review-R4-code-reviewer.md` (findings to verify), `work-order-C3-hadoop-engineer.md`, `work-order-C3B-hadoop-engineer.md`, `C3-report-and-verification.md`, `C3B-report-and-verification.md`, `modules/core/CONTRACTS.md` §2.1, §5.1, §5.4, §5.6, `modules/hadoop/HADOOP.md`.

Scope: `modules/hadoop/src/main/scala/scholarchain/hadoop/source/*`, `jobs/SourceNormalizeJob.scala`, `jobs/SourceRekeyJob.scala`, `common/Common.scala`, `pipeline/HadoopPipeline.scala`, `pipeline/HadoopDriver.scala`, and the tests `SourceR4Suite`, `SourceJobPolicySuite`, `SourceNormalizerSuite`, `SourcePipelineSuite`.

Check:
1. Each R4 finding: MAJOR-1, MAJOR-2, MAJOR-3, MINOR-3, NIT-1, NIT-2, NIT-4 and NIT-6. Is it fixed, and does a test fail if the fix is removed?
2. MAJOR-1:
   - Is every identifier-bearing field of the two sources now read?
   - Are invalid values `INVALID_FOR_NAMESPACE` only when §5.6 allows it?
   - Are the per-pattern diagnostic and the `IdNotPreserved` counters correct and bounded (`OTHER` bucket, 64-character names)?
   - Is anything still silently dropped?
3. MAJOR-3: the `JsonExcerpt` strip and cut logic. Is there any path where abstract text still reaches a reject excerpt or a diagnostic (including `rawValue`), other than the documented residual?
4. Regressions: the C2 behaviour that R4 verified (contract conformance, determinism, counter balance, R3 corrections), and the test expectations changed by design (the per-pattern relation diagnostic). Are those changes justified?
5. New code quality: `NotPreservedCounters`, `Envelope.notPreserved` (wire compatibility of existing envelopes), and the reducer counting each retained copy.

Out of scope: R4-MINOR-1, MINOR-2, MINOR-4 and NIT-3. These are pending with the human; note them only if the new code changes them.

Output: verdict APPROVE / REQUEST-CHANGES / BLOCKED-ON; findings BLOCKER / MAJOR / MINOR / NIT with `file:line` and owner; what you could not verify; the `docs/agents.md` §7 contract.
