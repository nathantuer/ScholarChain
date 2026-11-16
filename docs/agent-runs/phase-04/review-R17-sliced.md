# Review R17 (code-reviewer, read-only, four slices): HX2 and DS5 changed lines (2026-11-13)

Work order: `work-order-R17-sliced-rereviews.md`. Test evidence: orchestrator §8.2 for DS5 (marker `0753d6a0…a204e`).

## T2: ORCID job and normalizer — REQUEST-CHANGES (1 MINOR, 2 NIT, hadoop-engineer)

All seven S1 findings fixed in code, each with a revert-sensitive test except one half of S1-3. No new defect in changed lines. Note: HX2 also kept SCHEMA_FAILURE iD-keyed (beyond the routing note's two codes); consistent with the rationale and accepted by the orchestrator.

| ID | Finding |
|---|---|
| T2-MINOR-1 | The iD-keyed reject path (MALFORMED_DOI, NAME_NOT_PUBLIC, SCHEMA_FAILURE; `OrcidNormalizeJob.scala:55-59, 132-133`) has no behavioural test: keying every reject by location would pass all tests. Add a local-runner case where a valid record of iD X and an iD-keyed reject of X meet (both rejected; `Conflict` = 1). |
| T2-NIT-1 | Core-validation SCHEMA_FAILURE branches (`OrcidNormalizer.scala:664-683`) untested; document fail-closed or test. |
| T2-NIT-2 | OVERSIZE_RECORD and UNCLOSED_RECORD tested at unit level only. |

Disposition: small test items folded into HP2 item 0 (no separate fix order).

## T1: job 3 and occurrences — REQUEST-CHANGES (1 MINOR, 1 NIT, hadoop-engineer)

8 of 9 findings fixed with revert-sensitive tests (S3-MAJOR-1 crafted test verified in detail; S3-MINOR-1; S3-NIT-1..4; S4-7). No new defects.

| ID | Finding |
|---|---|
| T1-MINOR-1 | S3-MINOR-2 partly fixed: the ORCID non-self RELATED_WORK_ID agreement assertion (`ExactIdentifierSuite.scala:548-572`) compares two empty sets (all 21 committed `external-id-relationship` values are `self`); the `openalex` W claimed branch is also vacuous. Require non-empty and feed a crafted input with a non-self relationship (local runner). |
| T1-NIT-1 | Reverse WORK_ID check omits `source` from the compared tuple (`:538-547`). |

Disposition: folded into HP2 item 0 (crafted local-runner input; no fixture change needed).

## T4: wiring, docs and the validator — REQUEST-CHANGES (2 MINOR, 3 NIT)

Every T4 R16 finding fixed in the named files (S5-MINOR-2/3 tested; S5-NIT-2 partial as reported; S6-MINOR-1/2 and S6-NIT-1..3 fixed and tested on the validator side; S4-6 fixed).

| ID | Owner | Finding |
|---|---|---|
| R17-T4-1 | hadoop-engineer | HADOOP.md:913-918, 933 and `Identifiers.scala:44-47` stale after DS5 (still list the two differences DS5 removed). |
| R17-T4-2 | hadoop-engineer | The Hadoop half of S6-MINOR-1/2 is untested: blank/whitespace/missing value skipped (`OrcidNormalizer.scala:584`) and non-canonical for every core namespace (`:603`); a revert fails no Hadoop test. Add crafted `OrcidNormalizerSuite` cases mirroring the validator tests. |
| R17-T4-3 | hadoop-engineer | HADOOP.md:1267 says "below" for a section above. |
| R17-T4-4 | dataset-engineer | No regression test that `NONCANONICAL_ID` is absent from the schema notes; sidecar wording left on purpose. |
| R17-T4-5 | dataset-engineer | A real sidecar with no `record_ids` now fails (intended, tested, undocumented). |

## Summary and disposition

All four slices inside budget. No BLOCKER or MAJOR. T3 APPROVE; T1, T2, T4 REQUEST-CHANGES with MINOR test/doc items only. Hadoop items (T1-MINOR-1, T1-NIT-1, T2-MINOR-1, T2-NIT-1/2, T3 NITs, R17-T4-1/2/3) are folded into HP2 item 0; dataset NITs R17-T4-4/5 are deferred to the next dataset-engineer order. The HX2/DS5 round is accepted on that basis.

## T3: DBLP, counters and non-canonical — APPROVE (3 NIT, hadoop-engineer)

All 13 findings (S2-MINOR-1..3, S2-NIT-1..4, S4-1..5, S6-NIT-4) fixed, each behaviour fix with a revert-sensitive test (S2-MINOR-1 partial on two large ORCID fixtures, documented). NITs: `Identifiers.scala:43-47`/HADOOP.md:913-918 stale after DS5 (already in HP2 item 0); `SourceR5Suite.scala:566-567` comment says four output counters (now five); `DblpRecordScanner.scala:166-172` ASCII check passes non-ASCII names (internal callers only). Folded into HP2 item 0.
