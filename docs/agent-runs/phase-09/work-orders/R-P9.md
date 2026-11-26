# Work order R-P9 (code-reviewer, read-only): Phase 9 implementation review

Phase 9, step 6. Wall-clock budget: 1 h. Read-only; you write nothing. Marker current: orchestrator
`sbt -batch check` exit 0, inputs-sha256 26635c2b31a27d3dc85cfb6423c0d17b8f288b4f739f09f8ccd5ea59aab327cd
(2,496 passed, 0 failed, 8 ignored; see `docs/agent-runs/phase-09/progress-ledger.md`).

Inputs: `docs/agent-runs/phase-09/decision-register.md` (S2, S3 conditions, safeguards);
work orders `R9.md`, `T9.md`, `R9-2.md`; reports `agent-reports/R9.md`, `T9.md`, `R9-2.md`; your
earlier reviews `reviews/R-C9.md`, `reviews/R-C9-2.md` (N1-N8). Code: `modules/rag/**` (runtime
package, RAG.md §13), `prompts/runtime/**`, `prompts/schemas/**`, `tests/src/test/scala/scholarchain/tests/runtime/**`,
`tests/src/test/resources/t9/**`; README "Phase 9" (lines 1484-1575, gate 1566-1574).

Review, with `file:line` evidence:
1. README Phase 9 gate items and all ten runtime stages present and wired offline; the provider
   boundary (configurable Haiku 4.5 Bedrock Converse, never invoked in tests; H9-1).
2. The four safeguards: exact filtered rankings (eligibility vs whole-window scope wording, S3; never
   topic-restricted claims from whole-window counts; FILTER_RESTRICTED_METRIC_UNAVAILABLE);
   verification of final answer prose (subject-predicate-value-evidence binding, not mere presence;
   rendered typed assertions when prose cannot be validated); author vs coauthor (M_r vs author
   count); meaningful abstention.
3. R-C9-2 obligations N1, N2, N4, N6, N7 actually enforced in the verifier, not only in tests.
4. Injection: no user text reaches query text; plan cannot be steered by question content (D2 fix);
   prompts delimit data; model output schema strict with bounded retries and verified fallback.
5. Test independence: T9 oracle does not use rag code paths; tests would fail on the defects they
   claim to cover; nothing ignored to pass.
6. Audit records, budgets, offline defaults, no network or credentials, ownership (no writes outside
   owners' paths).
7. Anything that would make a VERIFIED answer unsupported.

Verdict APPROVE, REQUEST-CHANGES or BLOCKED-ON with ranked findings (BLOCKER, MAJOR, MINOR, NIT) and
owners; §7 fields with plain `LABEL:` fields, `OWNER: code-reviewer`; state that you modified no files.
