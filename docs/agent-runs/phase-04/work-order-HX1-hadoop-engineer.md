# Work order HX1: hadoop-engineer, align Hadoop tests with the DS1 fixtures

**Authorized by the human 2026-11-12** (D1 item 5; DS1 BLOCKED-ON hadoop-engineer as expected). Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 60 minutes, hard.** Run `date` at start and after every 3-4 edits; stop when over budget and return FAILED or BLOCKED-ON with the item table.

File changes only with the Edit or Write tools. Write only `modules/hadoop/**`. Preserve all uncommitted work. No core, contract, dataset or stable-ID change.

Input: `DS1-report-and-verification.md` (the 5 failing tests and the derived values), the DS1 fixture changes under `datasets/samples/**` (read only), the dataset engineer's log `scratchpad/sbt-check-ds1.log`.

## Items

1. Update the 5 failing tests to the new fixtures, **observing** every value (the derived ones in the DS1 report are not observed):
   - `SourceNormalizerSuite` OpenAlex (7 cases) and Crossref (8 cases) malformed expectations, with the kept works asserted as kept and their invalid ORCID reported (`UnsupportedIdentifier` `INVALID_FOR_NAMESPACE` or the existing diagnostic), so the R4-MINOR-4 keep-the-work path is shown by the fixtures;
   - `SourcePipelineSuite` job 2 counters and curated-output sizes;
   - the gzip determinism test: compare only works from the valid input file.
   Do not weaken any assertion beyond the count changes the new records explain.
2. Any other Hadoop test or pinned value affected by the DS1 fixture changes (for example sample-run expectations, job 4/5/6 counts, `SharedRuns`): update with observed values and a one-line reason each.

Out of scope here (comes in the next hadoop order): the ORCID normalizer, non-canonical counting, job 3, the new D1 record types.

## Constraints

- No network, AWS or downloads; leave no background process. Run sbt in the foreground (`testOnly` first, the full check last); do not wait on background notifications.
- No stage, commit or push. Report guard blocks verbatim; never retry a blocked command in any form. Keep Markdown, `.*` regexes and the test-marker path out of Bash command text. macOS has no `timeout`.

## Validate and report

- `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`: exit code, per-module counts, `markTestRun` hash.
- Each changed assertion: old value, new value, reason. The `docs/agents.md` §7 contract.
