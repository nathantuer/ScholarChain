# Review R-ER-A (code-reviewer, read-only): REQUEST-CHANGES

Archived by the orchestrator from the reviewer's hand-back on 2026-11-16, condensed. The findings keep the reviewer's severities and file references. The reviewer ran no commands, and counted 72 `test(` declarations, which matches the reported total.

## Findings

| ID | Severity | Finding | Failure scenario |
|---|---|---|---|
| MAJOR-1 | MAJOR | The exact-path ACCEPT ignores K1 conflict groups. `ExactPolicy.decide` (`ExactPolicy.scala:61-109`) and `ExactDecisions.decide` (`:128-138`) take no conflict-group input. Nothing in main code uses `ConflictGroups.detect` (`:174`). ER.md §5.1 leaves out the work-order clause "not otherwise blocked by a conflict". | Works a, b and c share DOI X; a has arXiv P1, c has P2, b has none. K1 flags `doi:X`, yet (a,b) and (b,c) are ACCEPTED at 1.0 and only (a,c) is CONFLICT. Later clustering then merges a and c through b, which the README gate forbids. Untested. |
| MINOR-2 | MINOR | Confusable map: `'ν' -> 'v'` is applied after case folding (`CompareNormalization.scala:43`, 62, 105, 131). | "Νick" with Greek capital Nu becomes "vick", equal to "Vick" (a wrong merge). Capital-only look-alikes (Cyrillic В, Н, Т, М, К) are never caught. Untested. |
| MINOR-3 | MINOR | The INVALID feature code is -2, on the negative scale (`ExactIds.scala:291-307`). | A linear use in ER-B would treat INVALID as stronger negative evidence than DIFFERENT. |
| MINOR-4 | MINOR | Multi-valued authoritative IDs inside one entity are not flagged (`ExactIds.scala:367-370`). | ORCIDs {A,B} against {A} gives SAME, then ACCEPT at 1.0, with no reason code about the inconsistent entity. |
| MINOR-5 | MINOR | The matching values and the source records that supplied them are dropped (`ExactDecisions.scala:95-117`). | An auditor sees `EXACT_SAME_ORCID` but not which iD matched or where it came from (CLAUDE.md rule 6). |
| MINOR-6 | MINOR | `CuratedIndex` merges every `snapshot=`/`run=` directory (`:159-172`, `:181`), drops duplicate candidates silently (`:148`) and skips blank lines without a report (`:203`). | Two runs under one root give mixed provenance. |
| MINOR-7 | MINOR | Missing tests: index building from `AuthorMention` and `WorkRecord` identifiers; INVALID with one valid side; a K1 member missing the other namespace is not a disagreement; `levelOf(MentionPersonRecord)`; repository SAME beside an authoritative SAME; determinism under permuted inputs. | — |
| NIT-8 | NIT | Semantic Scholar paper and corpus namespaces could disagree after a merge and give a false CONFLICT (latent: no coverage). | — |
| NIT-9 | NIT | Repository URLs: `.git` is stripped only from the last segment; old GitLab URLs without `/-/`; no percent-encoding normalization. | — |
| NIT-10 | NIT | Names: "JP DOE" against "J.P. Doe"; a `Jr.` suffix; a non-DBLP trailing four-digit token is taken as a suffix. Document these. | — |
| NIT-11 | NIT | The orchestrator's verification file gives 10 ExactDecision and 7 CuratedIndex tests; the source has 11 and 6. The total of 72 is unchanged. | — |

## Checks that passed (by reading the code)

- The identifier rules reuse the core normalizers. Semantic Scholar and repository URL rules match the work order.
- SAME and DIFFERENT need valid values on both sides. MISSING is never negative. INVALID never matches.
- CONFLICT and ACCEPT need the same entity level. Supporting namespaces never decide. DIFFERENT alone gives no decision.
- K1 classification follows §5.8, and its output is independent of input order.
- `md1` comes from the core formula, and the core validator runs on every record.
- O1 conventions hold. `runId` and `decidedAt` are injected; no clock or randomness is used.
- No DBLP-PID tokens.
- All files are in the module. No `gold-set/labels/` path exists. The module depends on core only, and no core contract changed.
- `Locale.ROOT` is used, and nothing depends on HashMap iteration order. No exception is swallowed.

## Orchestrator disposition

- **MAJOR-1:** fixed in ER-A, not deferred to clustering. The clause is in the orchestrator's ER-A work order (§4), so this is not a new decision.
- **MINOR-2 to MINOR-7:** repaired in the same order (ER-AR).
- **NIT-8 to NIT-10:** documented in ER.md, or fixed where cheap.
- **NIT-11:** corrected by the orchestrator in `ER-A-report-and-verification.md`.
