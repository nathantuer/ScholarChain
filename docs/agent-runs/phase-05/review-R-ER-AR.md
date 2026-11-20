# Review R-ER-AR (code-reviewer, read-only, narrow re-review): APPROVE

Archived by the orchestrator from the reviewer's hand-back on 2026-11-16, condensed.
- **Coverage:** every R-ER-A finding was checked against the repaired code and tests. The reviewer counted 96 `test(` declarations, which matches. Review time about 25 minutes. The reviewer ran no commands.
- **Verdict:** **APPROVE**. MAJOR-1, MINOR-2..7 and NIT-8..10 are verified repaired and tested, with file:line references in the reviewer's hand-back.
- **Key confirmations:**
  - The K1 group key equals `RecordKeys.exactIdentifierPartition(coreKey, normalizedValue)`.
  - The core validator requires normalized occurrence values, so the keys match.
  - No main code uses `ConflictReport.empty`.
  - The confusable mapping fires only in mixed-script runs, and the reviewer found no new wrong-merge path.
  - Reason codes that carry values pass core validation, with no PID-token risk.

## Remaining findings

| ID | Severity | Finding | Routed to |
|---|---|---|---|
| MINOR-R1 | MINOR | K1 blocks a single shared key only. A chain across two keys can still give two exact ACCEPTs that clustering would join. Example: a and b share DOI X; b and c share OpenAlex W Y; a has arXiv P1, c has P2. ER.md:257 overclaims ("clustering cannot merge a and c through b"). | ER.md wording: ER-B1. Cluster-level conflict re-check, a binding test: ER-C. |
| NIT-R2 | NIT | `ConflictReport.empty` and `ExactDecisions.build` are public, and the report records no input fingerprint. | ER-B2: the runner builds the report from the same index, tested. |
| NIT-R3 | NIT | K1 sees occurrences only; identifier sets also take values from `WorkRecord` and `AuthorMention` fields. | ER-B1: state the assumption in ER.md, or check it against the HP5 real run. |
| NIT-R4 | NIT | Which duplicate candidate is kept when contents differ depends on input order (it is reported as an error). | ER-B1 (small fix). |
| NIT-R5 | NIT | A paragraph in ER.md:184-186 breaks an ordered list (an artifact of the scripted edit). | ER-B1. |
| NIT-R6 | NIT | No test of an `openalex:W…` or `openalex:A…` group hit. | ER-B1. |

**ER-A status:** reviewed and APPROVED by code-reviewer and verified by the orchestrator (§8.2). This is an AI review verdict, not human acceptance.
