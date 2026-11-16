# Review R2 (code-reviewer, read-only): package B after B2 (2026-11-08)

Dispatched 21:39 CST with a 45-minute budget; returned inside it, and the timer was stopped. Condensed; the reviewer's wording governs.

**Verdict: APPROVE (package B).** No BLOCKER and no MAJOR. All 11 R1 findings are verified fixed by reading:
- MINOR-2 is only unit-tested;
- NIT-3 is untested;
- for MAJOR-1, the reviewer found no path that can still spin in `fill`, the look-ahead (at most 16 bytes), the end tag or the root end.

MINOR-4 follows the human's decision exactly. No core edit, contract, schema, stable-ID formula or v1 meaning changed. Counters balance, and no regressions were found.

## New findings

| ID | Sev | Owner | Finding | Evidence |
|---|---|---|---|---|
| R2-MINOR-1 | MINOR | domain-engineer (text); human approves | CONTRACTS §5.6 names jobs 2 and 3 as `UnsupportedIdentifier` producers; job 1 now also emits it for an invalid `@orcid` (human MINOR-4 decision). Text only. | `CONTRACTS.md:679-680`; `DblpRecordParser.scala:332-347` |
| R2-MINOR-2 | MINOR | hadoop-engineer; **human decides** | `reject-v1` changed its code set but kept its label. Either bump it to `reject-v2`, or record `reject-v1` as unreleased before B2. | `Common.scala:36-56`; `HADOOP.md:205-210,245-247` |
| R2-NIT-1 | NIT | hadoop-engineer | `key=<record key>` locator is documented but no longer produced | `HADOOP.md:197` |
| R2-NIT-2 | NIT | hadoop-engineer | `L` value docs are stale (`K`/`Values.located` is used); `Values.line` is unused | `HADOOP.md:37-38`; `Common.scala:282-289` |
| R2-NIT-3 | NIT | hadoop-engineer | Job 2 detects attribute input by a path segment, so an output root containing `source-work-attributes` would break it. Use the driver's file list instead. | `MentionTeamsJob.scala:77-79` |
| R2-NIT-4 | NIT | hadoop-engineer | No pipeline-level test of the provenance of reject lines from jobs 2 and 3 | `RejectProvenanceSuite.scala:20-53` |
| R2-NIT-5 | NIT | hadoop-engineer | Whether `munitTimeout` interrupts a synchronous spin is unverified; a regression might hang until 840 s | `DblpRecordScannerSuite.scala:100-141` |
| R2-NIT-6 | NIT | hadoop-engineer | `line-offset=` is a byte offset; the docs don't say so | `HADOOP.md:200-201` |

## Manual actions for the human (from the reviewer)

1. Decide R2-MINOR-2.
2. Approve the §5.6 text amendment (R2-MINOR-1).
3. Accept the G2-5(a) retention policy (`HADOOP.md:251-264`).
4. Review `field-diagnostic-v1` and `dblp-snapshot-conflict-v1`.

## Not verified

- No commands were run; counts rest on the orchestrator.
- MAJOR-1 not executed; the munit timeout question above.
- The sample-run counters.
- Codec, S3A and EMR streams returning 0 bytes (such a read now fails the task).
- Gzip determinism on a cluster; S3A `promote`.
- Unchanged files not re-read.
- Fixture contents.
- README gate item 1197 (test-engineer adversarial cases) is still open.
