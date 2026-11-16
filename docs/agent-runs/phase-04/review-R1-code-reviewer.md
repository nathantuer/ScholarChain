# Review R1 (code-reviewer, read-only): C0, A4, A5, package B (2026-11-08)

Dispatched 19:03 CST with a 45-minute budget; it returned inside the budget, and the timer was stopped. Condensed from the reviewer's report; the reviewer's wording governs.

**Verdict: REQUEST-CHANGES**, driven entirely by package B. No BLOCKER.

| Package | Verdict |
|---|---|
| A4 | APPROVE, no findings |
| A5 | APPROVE, no findings |
| C0 | APPROVE, NITs only |
| B | REQUEST-CHANGES: 2 MAJOR, 6 MINOR, 3 NIT |

## Findings

| ID | Sev | Pkg | Finding | Evidence |
|---|---|---|---|---|
| MAJOR-1 | MAJOR | B | DBLP scanner can loop forever. `endTagHere` scans whitespace after `</name` with no bound. At 64 KiB (the buffer size) `fill` asks `in.read` for 0 bytes, which returns 0, so the loop never ends. `maxRecordBytes` is not checked there. A hostile or odd end tag hangs the mapper. **The orchestrator confirmed this by reading the code** (`:96`, `:105-115`, `:155-161`); it has not been run. | `DblpRecordScanner.scala:96,105-120,155-161` |
| MAJOR-2 | MAJOR | B | Job 1 does not yet emit README job 1 fields (venue, ee, url, record type). It is now unblocked by C0 and P4-l: emit `source-work-attributes`. The `mdate` check is regex-only, while core rejects impossible dates, so the two should agree. | `DblpRecordParser.scala:30-45,88,219,259-343`; `DblpExtractJob.scala:130-139`; README:1127 |
| MINOR-1 | MINOR | B | Duplicated `mergeProvenance`; use core's public one. | `Teams.scala:112-132` |
| MINOR-2 | MINOR | B | Rejects from jobs 2 and 3 have an empty `inputUri` and snapshot. Job 2 hard-codes `source = DBLP`. | `MentionTeamsJob.scala:82-83,130-146,184`; `MentionPairsJob.scala:54,99-113` |
| MINOR-3 | MINOR | B | A conflict across snapshots rejects every copy of a team, while the works and mentions are still written, so a work has no `MentionTeam`. Undocumented and untested. | `MentionTeamsJob.scala:159-185`; `PipelineSuite.scala:404-451` |
| MINOR-4 | MINOR (**human decision**) | B | An invalid `@orcid` (or `@mdate`) rejects the whole publication. P4-3 wording suggests keeping the record and reporting an `UnsupportedIdentifier` (`INVALID_FOR_NAMESPACE`) instead. | `DblpRecordParser.scala:219-228`; CONTRACTS.md:114-118; HADOOP.md:89 |
| MINOR-5 | MINOR | B | The compressed (`.gz`) DBLP input path is untested. | `DblpXmlInputFormat.scala:89-90,117-121` |
| MINOR-6 | MINOR | B | G2-5(a) is still open: retention and cleanup policy for `rejects/`, `reports/` and `_work/`. | `HADOOP.md:139-141` |
| NIT-1 | NIT | B | The reject reason is chosen by matching core's error message text. | `DblpRecordParser.scala:332` |
| NIT-2 | NIT | B | The `probe` temp directory is never deleted. The common-name fixture is used by no test. | `PipelineSuite.scala:116`; `TestSupport.scala:33` |
| NIT-3 | NIT | B | `getProgress` is always 0 for compressed input. | `DblpXmlInputFormat.scala:145-147` |
| NIT-4 | NIT | C0 | `crossrefKey` only checks whitespace (acceptable as approved). The §11 heading is stale after G2. | `Validation.scala:1388`; CONTRACTS.md:1251 |
| NIT-5 | NIT | C0 | Process: Bash/python edits bypassed the formatter hook (inside the agent's own paths). | C0 report |

## Verified by reading

- Real MapReduce (P4-7), record boundaries and split tests, n(n−1)/2 expansion, stable-ID use (`sw1:`, `mp1:`, `am1:`, work-ID precedence), provenance, layout and `_SUCCESS`.
- Ownership; hadoop depends only on core; no score, threshold or decision in hadoop.
- C0 validator matches §5.7 and §7.1; G2-7b holds; the §10.2 marking and the S3A wording are correct.
- A4 `dotSegmentError` and the `UnsupportedIdentifier` validator; A5 SLF4J binding and the Python gate.
- No secrets, no network access, external entities disabled.

## Not verified (reviewer)

- No commands run. Test counts and hashes rest on the orchestrator's evidence.
- MAJOR-1 not executed.
- Gzip byte determinism and the on-disk sample outputs.
- S3A and EMR `promote` behaviour (a rename per part file is copy plus delete on S3A).
- A4 `TextNormalization` and the locale tests, and the C0 test and fixture files, not read in full.
- A5 `BuildPolicy`, `Versions` and `TestMarker` not read.
- Fixture contents against the test assertions.
- README gate item 1197 (test-engineer adversarial cases) not done.
