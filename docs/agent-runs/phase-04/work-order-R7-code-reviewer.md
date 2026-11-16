# Work order R7: code-reviewer, re-review of README job 2 after C5

**Read-only.** Owner: code-reviewer. **Budget: 45 minutes.** Dispatched only after the orchestrator's `sbt -batch check` for C5 passes (hash in `C5-report-and-verification.md`). No editing agent runs.

Inputs: `review-R6-code-reviewer.md`, `work-order-C5-hadoop-engineer.md`, `C5-report-and-verification.md`, CONTRACTS.md §2, §2.1, §5.6, `modules/hadoop/HADOOP.md` (in particular "Generic backstop" and `path-segment-v1`), the real samples `datasets/samples/openalex/openalex-works.real.jsonl` and `datasets/samples/crossref/crossref-works.real.jsonl`.

Scope: `modules/hadoop/src/main/scala/scholarchain/hadoop/source/*` (in particular the new `UnroutedIdentifiers.scala`), `common/Common.scala`, `jobs/SourceNormalizeJob.scala`, and the source test suites (in particular the new `SourceC5Suite`).

Check:
1. Each R6 finding (MAJOR-1, MINOR-1, NIT-1 to NIT-3): is it fixed, and would a test fail if the fix were removed?
2. **The backstop as a structural guarantee:**
   - Can an identifier-bearing member still be dropped with no diagnostic, counter or `UnsupportedIdentifier`, apart from the documented residual (identifiers inside consumed text fields; unshaped values under non-identifier keys)?
   - Is "consumed" sound? Could a static "consumed" pattern hide a member the normalizer does not actually read?
   - Is every exclusion justified?
   - Is it deterministic and bounded?
3. `path-segment-v1`: is it injective, does it keep `fieldPath` free of whitespace, and do the §5.6 file keys stay unique? Did it change any existing path?
4. §5.6 conformance of the new `UnsupportedIdentifier` records, and abstract safety on every new rendering path (backstop `rawValue`, the `*` overflow).
5. Regressions against the behaviour verified in R4, R5 and R6; whether the pinned changes are justified; the counter bound (at most 104 of 120).

Out of scope: the items pending with the human (R4-MINOR-1, MINOR-2, MINOR-4, NIT-3; R5-NIT-3 to NIT-5; R6-MINOR-2).

Output: verdict APPROVE / REQUEST-CHANGES / BLOCKED-ON; findings BLOCKER / MAJOR / MINOR / NIT with `file:line` and owner; what you could not verify; the `docs/agents.md` §7 contract.
