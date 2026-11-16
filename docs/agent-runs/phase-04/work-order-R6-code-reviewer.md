# Work order R6: code-reviewer, re-review of README job 2 after C4

**Read-only.** Owner: code-reviewer. **Budget: 45 minutes.** Dispatched only after the orchestrator's `sbt -batch check` for C4 passes (hash in `C4-report-and-verification.md`). No editing agent runs.

Inputs: `review-R5-code-reviewer.md`, `review-R4-code-reviewer.md`, `work-order-C4-hadoop-engineer.md`, `C4-report-and-verification.md`, CONTRACTS.md §2, §2.1, §5.6, `modules/hadoop/HADOOP.md`, the real samples `datasets/samples/openalex/openalex-works.real.jsonl` and `datasets/samples/crossref/crossref-works.real.jsonl`.

Scope: `modules/hadoop/src/main/scala/scholarchain/hadoop/source/*`, `common/Common.scala`, `jobs/SourceNormalizeJob.scala`, and the tests `SourceR4Suite`, `SourceR5Suite`, `SourceNormalizerSuite`, `SourceJobPolicySuite`, `SourcePipelineSuite`.

Check:
1. Each R5 finding (MAJOR-1, MINOR-1 to MINOR-4, NIT-1, NIT-2): is it fixed, and would a test fail if the fix were removed?
2. Silent loss, judged against both real samples: is any identifier-bearing field still unread, apart from the agent's documented list (`keywords[].id`, `sustainable_development_goals[].id`, `mesh[].descriptor_ui`, `grants[]`)?
3. §5.6 conformance of the new `UnsupportedIdentifier` records:
   - `UNSUPPORTED_NAMESPACE` versus `INVALID_FOR_NAMESPACE`;
   - no supported value diverted;
   - `rawNamespace` follows line 701;
   - the `fieldPath` locates exactly one value;
   - the file key stays unique.
4. Abstract safety: any remaining path from input text to a reject excerpt, a reason or a diagnostic `rawValue` beyond the documented residual.
5. Regressions against the behaviour R4 and R5 verified; whether the pinned-expectation changes are justified; counter bounds.

Out of scope: R4-MINOR-1, MINOR-2, MINOR-4, NIT-3 and R5-NIT-3 to NIT-5 (pending with the human or noted).

Output: verdict APPROVE / REQUEST-CHANGES / BLOCKED-ON; findings BLOCKER / MAJOR / MINOR / NIT with `file:line` and owner; what you could not verify; the `docs/agents.md` §7 contract.
