# Work order R14: code-reviewer, targeted re-check of CD3 and DS3

**Read-only.** Owner: code-reviewer. **Budget: 45 minutes, hard; report at 40 minutes** with a coverage table. Dispatched after the orchestrator's `sbt -batch check` for CD3+DS3 passed. No editing agent runs.

Inputs: `review-R13a-code-reviewer.md`, `review-R13b-code-reviewer.md`, `work-order-CD3-DS3-fixes.md`, `CD3-DS3-report-and-verification.md`.

Scope, only the lines the fixes touched:
- CD3: `modules/core/src/main/scala/scholarchain/core/model/PersonRecord.scala` (the `ClaimedWork` scaladoc), CONTRACTS.md §5.9 and §11.11, `PersonRecordSuite.scala` (the non-work claimed-ID test).
- DS3: `datasets/scripts/parsers.py` (`java_strip`, `starts_with_java_ci`, the read paths, the comment block), `validate_manifest.py` (`normalized_sidecar_record_id`, `sidecar_record_ids_agree`), `make_phase4_fixtures.py` (the schema-note text), the "Identifier read rules" sections of `datasets/schemas/{dblp,crossref,openalex,orcid}.md` and `phase4-fixtures.md`, `datasets/tests/test_normalization.py`, `test_fetch.py`.

Check: each R13-a and R13-b finding is fixed and, where behavioural, tested so a revert fails; `java_strip` matches Java `Character.isWhitespace` (compare with `Namespaces.scala` and CONTRACTS.md §2.0); the stated per-path rules in the schema notes match the code; no fixture outcome or byte changed; the normalized sidecar comparison cannot accept a wrong record ID.

Output: verdict APPROVE / REQUEST-CHANGES / BLOCKED-ON; findings with `file:line` and owner; coverage table; the `docs/agents.md` §7 contract.
