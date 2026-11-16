# Review R11b-1 (code-reviewer, read-only): CD1 additivity and tests (2026-11-13)

**Verdict: REQUEST-CHANGES (MINOR only).** 0 BLOCKER, 0 MAJOR, 4 MINOR, 3 NIT. Inside budget. No files written; no commands run.

## Coverage

| Check | Result |
|---|---|
| 1a No ID formula or vector changed | PASS (file-time order; fixture IDs match independent Python vectors) |
| 1b No existing record, field or frozen example changed | PASS (27 positive and 20 negative fixtures predate CD1; frozen bytes pinned; `field-sets.json` 31 keys) |
| 1c Pre-existing validators unchanged | PASS with a stated limit (no git baseline; D1 code in a separate block; enum and `RecordKeys` appended) |
| 1d Existing tests not weakened | PASS (core 328 → 381 = +53, all accounted for by new tests) |
| 2a-2b Suites, fixtures, field sets | PASS |
| 2c Every rule has a failing case with an asserted message | **Partly met** (MINOR-A to D) |
| 2d `sw1:`/`am1:` computed by `StableIds` | PASS |

## Findings

| ID | Owner | Finding |
|---|---|---|
| MINOR-A | domain-engineer | Interpretation 4 (Unicode space separators in `fieldPath`) has no failing case (`Validation.scala:1467`). |
| MINOR-B | domain-engineer | Some failing cases assert only the path, not the message (`SourceWorkTopicSuite.scala:71, 86, 87, 138`; `SourceMentionAttributesSuite.scala:80, 83`). |
| MINOR-C | domain-engineer | Two `PersonRecord` branches untested: a `rawName` that normalizes to empty (`Validation.scala:1661-1662`); an empty relationship token (`:1642-1643`). |
| MINOR-D | domain-engineer | `CONTRACTS.md:1360-1363` overstates the coverage given A-C. |
| NIT-1 | domain-engineer | "Exactly one defect" test title vs a fixture with two error paths (one logical defect). |
| NIT-2 | domain-engineer | `hadoop-local-example.conf` header still calls every value an unapproved placeholder; `chunk-sorted-v1` is real. |
| NIT-3 | domain-engineer | New record types inserted mid-list in `RecordTypes.All` (no order dependence found). |

Observation (for R11b-2's area): the pre-existing `UnsupportedIdentifier` `fieldPath` check (`Validation.scala:1295`) does not reject Unicode space separators while the D1 check does; documented in §5.6, consistent with CD1 not touching the existing validator.

## Orchestrator disposition (with R11 and R11b-2)

- CD1 code review complete: **no BLOCKER or MAJOR across R11, R11b-1, R11b-2**. CD1 accepted subject to the CD2 fix order (all MINOR and NIT findings, test-and-text only, plus R11-MINOR-1).
- R11-MINOR-1 routing (routine, within the approved design): D1 says `ClaimedWork.externalIds` are "in §2 normal form" with no namespace restriction; CD1's restriction to work namespaces (interpretation 3) is what made non-work IDs homeless. CD2 relaxes `ClaimedWork.externalIds` to any core §2 namespace while keeping `CLAIMED_WORK_ID` / `RELATED_WORK_ID` occurrences to work namespaces, and states it in §5.9.
