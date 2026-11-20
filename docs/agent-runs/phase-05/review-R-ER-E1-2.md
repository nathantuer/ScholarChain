# Review R-ER-E1-2 (code-reviewer, read-only re-review of code, synthetic scope), 2026-11-17

**Verdict: REQUEST-CHANGES (code).** 0 BLOCKER, 0 MAJOR, 3 MINOR, 7 NIT. This is an AI verdict, not human acceptance. The reviewer ran nothing and relied on the orchestrator's check (exit 0, ER 490, `aae9b579…035b`). The documentation was known not to be done and is not counted as a finding.

## Resolved from R-ER-E1

These are resolved in code, with sound tests:
- MAJOR-1: a separate item hash, and a deterministic correlation test with a control;
- O21 Q1/Q2: the `labeler/` and `sealed/` layout, with no split for the labeler;
- MINOR-1: normalize once; the temporary directory is in the checked parent; non-ASCII and `labels` refusals;
- MINOR-2;
- MINOR-4;
- MINOR-5;
- NIT-2..6 and NIT-8.

MINOR-3 is resolved apart from MINOR-B; provenance is adequate under rule 6.

No `gold-set/labels` path exists.

## New findings (owner: entity-resolution-engineer)

- **MINOR-A:** the visible `candidateId` in `labeler/` lets anyone recompute the hidden split and the sampling hash from the published formulas (`Evidence.scala:42,218`; `ReviewQueue.scala:101-107`). This is a policy question (Q1).
- **MINOR-B:** an empty or wrong `--curated-root` exits 0 with 0 items, because the join rate is 1.0 with no candidates and `CuratedIndex.load` returns an empty index (`ReviewQueue.scala:42`; `Suite:718-723`).
- **MINOR-C:** tests pass repository-relative paths aimed at labels directories (`Suite:547-548,554`). If `safeOutput` regressed, the suite would create `modules/entity-resolution/gold-set/labels/…`, a human-owned path. This breaks "tests use temporary directories".

### NITs

- **a:** the "no part file" branch is unexercised.
- **b:** `toRealPath` exceptions are uncaught.
- **c:** the real-path branch is untested.
- **d:** the empty-directory delete before the move opens a window; a killed run leaves a temporary directory containing labeler files.
- **e:** parse and hash happen in separate reads.
- **f:** the ASCII check is on the raw argument only.
- **g:** the team size is not taken from `authorCount`.

The test count delta, 477 to 490, does not match 42 ReviewQueueSuite tests. Not reconciled; low risk.

## Documentation fixes required (known not done)

**LABELING.md:**
- §1: `labeler/` only, plus the CSV neutralization;
- §2: duplicate ORCID records, and DBLP-suffix circularity (NIT-7, Q7);
- §4: `mentionTeamSize`, 1-based position, work-side fields (NIT-3, NIT-9), and `sealed/` as not allowed;
- §5: remove the `split` row;
- §6: the new refusals;
- §7: the split is recomputed, weighted estimates, and the warning below 200.

**ER.md §15:**
- 15.1: join and manifest checks;
- 15.2: the item hash;
- 15.3: where the split lives, and recompute;
- 15.4: the row keys;
- 15.5: the layout and manifest fields;
- 15.6: the exit codes;
- 15.7: the labeler gets `labeler/` only.

## Policy questions for the human

Interim answers are in O22.

1. Should `candidateId` (and `candidateSourceRecordIds`) move out of `labeler/`?
2. Should zero candidates, or zero joined decisions, be a refusal?
3. Ratify the 0.9 join-rate threshold?
