# Review R11b-2 (code-reviewer, read-only): CD1 remaining conformance (2026-11-13)

**Verdict: APPROVE for the R11b-2 scope.** 0 BLOCKER, 0 MAJOR, 1 MINOR, 2 NIT. Inside budget. No files written; no commands run.

## Coverage

| Check | Result |
|---|---|
| 1a F1 absent | PASS: `src1:` accepts `dblp` only (`StableIds.scala:54, 256-262`); `MatchCandidateKind` has its 3 values (`Enums.scala:299-313`); pinned in `PersonRecordSuite.scala:156-162` |
| 1b No group or conflict type | PASS: only `MatchOutcome.Conflict` (Phase 3 entity-resolution outcome) exists; no score/verdict/conflict/group field in `ExactIdentifierOccurrence` |
| 2 Interpretation 1 (RECORD_ID namespace per source) | PASS: `SourceRecordIds.normalize` and `ExternalIds.normalize` use the same function for all five sources; versioned arXiv rejected as value and as `sourceRecordId`. Test gap: MINOR-1 |
| 3a Partition-key edge cases | PASS |
| 3b R11-MINOR-2 (contiguity) | **Closed**: no normalized value in any namespace contains a character at or below 0x20 (`Namespaces.scala:44-47, 68, 80-81, 110, 136, 157-158`); a contiguity test exists (`ExactIdentifierSuite.scala:278-294`) |
| 4 Contract text against code | PASS except NIT-1; NIT-2 is a missing scope sentence |

## Findings

| ID | Owner | Finding |
|---|---|---|
| R11b2-MINOR-1 | domain-engineer | `ExactIdentifierSuite.scala:109-136` tests RECORD_ID namespaces for DBLP, ORCID and Crossref only; OPENALEX→`openalex` and ARXIV→`arxiv` (including a versioned arXiv value) are untested. |
| R11b2-NIT-1 | domain-engineer | The message template at `CONTRACTS.md:1208` does not match `Validation.scala:1452, 1727` exactly ("its" vs "their source"; phrasing). Real messages are tested. |
| R11b2-NIT-2 | domain-engineer | §5.8 should state, as §5.7 does, that DBLP `www`/`homepages` person records (deferred X2) produce no `exact-identifiers` in v1 (`CONTRACTS.md:815`; `Validation.scala:1572-1586`). |

R11-MINOR-1 and R11-NIT-1 remain open (outside this scope).
