# D1 (domain-engineer): CONTRACTS.md text after R2, report and orchestrator verification (2026-11-08)

**Agent status:** COMPLETE. 23:49:08 to 23:54:19 CST (about 6 min of agent time; about 6 min wall clock including its sbt check) against a 30-minute hard budget. No guard blocks. Edit tool only, 6 edits.

## Changes (modules/core/CONTRACTS.md only)

1. §5.6: job 1 (DBLP extraction) added as an `UnsupportedIdentifier` producer, plus a bullet describing it (invalid `@orcid` → `INVALID_FOR_NAMESPACE`, `fieldPath author[i].orcid` 0-based, DBLP provenance, publication kept, `orcid` null; written only for kept publications; blank `@orcid` is a hadoop field diagnostic, not an `UnsupportedIdentifier`). Agent cited `DblpRecordParser.scala:322-347, 358-365, 395-417`.
2. §6.2: one bullet: `rejects/`, `reports/`, `_work/` and their formats are hadoop-owned, not core contracts, not Spark inputs.
3. §10.2 P4-e: G2-5(a) marked **done** with the human's retention decision of 2026-11-08.
4. §11 introduction aligned (both G2-5 conditions done); new §11.9 change-log entry. Text only.

Agent notes: job numbers in §5.6 follow the README numbering (HADOOP.md numbers its pipeline differently; a cross-reference would be hadoop-engineer's); the §11 intro still says "§11.5-§11.7 are the Phase 4 additions" (stale before D1, left). Out-of-scope stale "proposed" wording listed by the agent: CONTRACTS.md lines 3, 307, 475, 1125, 1132, 1148, 1150, 1403, 1421, and Scaladoc in 11 core files. Not changed.

## Orchestrator verification

- **Scope:** `find modules datasets project tests build.sbt -newer work-order-D1-domain-engineer.md` → only `modules/core/CONTRACTS.md`. Diff fingerprint of all other core files: `b0a416ad…defe`, equal to the agent's before and after values.
- **§8.2:** `sbt -batch check > scratchpad/check-D1-orch.log 2>&1` → **`sbt exit=0`**; Passed 328 / 44 / 16 (plus the Python suite inside check); `markTestRun … inputs-sha256=140d0746d4839dbc44fc0a4ee62ace8bb9ae956d5451360cedfe0fd70c6b9304 over 240 relevant files`, equal to the agent's.
- **Next:** B3 hadoop-engineer.
