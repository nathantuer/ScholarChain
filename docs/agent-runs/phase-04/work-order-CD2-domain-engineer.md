# Work order CD2: domain-engineer, CD1 review fixes (R11, R11b-1, R11b-2)

**Authorized by the human 2026-11-13** ("Narrow + 90 min": "then one short fix order per owner"). Owner: domain-engineer. Only editing agent. **Wall-clock budget: 75 minutes, hard.** Run `date` at start and after every 3-4 edits; stop when over budget and return FAILED or BLOCKED-ON with the item table.

File changes only with Edit or Write. Write only `modules/core/**`. Preserve all uncommitted work. **No ID formula, existing record, field, frozen example or `vectors-v1.json` change**, and no new rule beyond the approved D1 designs. Tests and text, plus the one relaxation in item 1.

Inputs: `review-R11-code-reviewer.md`, `review-R11b-1-code-reviewer.md`, `review-R11b-2-code-reviewer.md`, `decision-package-D1.md`.

## Items

1. **R11-MINOR-1:** relax `ClaimedWork.externalIds` to any core §2 namespace in normal form (the approved D1 text), so a claimed-work identifier in `orcid`, `dblp-pid` or `openalex` A has a valid home. Keep `CLAIMED_WORK_ID` and `RELATED_WORK_ID` occurrences limited to work namespaces (`ExactIdentifierOccurrence` unchanged). State in §5.9 that non-work-namespace claimed IDs are carried on the `PersonRecord` only and never become occurrences. Tests: an accepted non-work claimed ID; the occurrence rule unchanged.
2. **Test gaps:** R11b-1 MINOR-A (a Unicode space separator in `fieldPath`, message asserted, for at least `ExactIdentifierOccurrence` and `SourceWorkTopic`), MINOR-B (assert the messages listed), MINOR-C (the two `PersonRecord` branches); R11b2-MINOR-1 (RECORD_ID for OPENALEX→`openalex` and ARXIV→`arxiv`, positive and wrong-namespace cases, and a versioned arXiv value).
3. **Text:** R11b-1 MINOR-D (make §9 coverage claims true), NIT-1 (test title), NIT-2 (example config header: `oversize-block-policy` names a Hadoop-defined policy), NIT-3 (append new record types at the end of `RecordTypes.All` if nothing depends on order; otherwise document); R11-NIT-1 (§5.6 citation range: types that have a `fieldPath`); R11b2-NIT-1 (message template at `CONTRACTS.md:1208`); R11b2-NIT-2 (§5.8: DBLP person records produce no `exact-identifiers` in v1, as §5.7 says for `SourceWorkAttributes`).

## Constraints

- No network, AWS or downloads; leave no background process. Run sbt in the foreground (`testOnly` first, full check last); do not wait on background notifications; do not edit files while a check is running.
- No stage, commit or push. Report guard blocks verbatim; never retry a blocked command in any form. Keep Markdown, `.*` regexes and the test-marker path out of Bash command text. macOS has no `timeout`.

## Validate and report

`sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`: exit code, per-module counts, `markTestRun` hash. Item table with test names; files modified; the `docs/agents.md` §7 contract.
