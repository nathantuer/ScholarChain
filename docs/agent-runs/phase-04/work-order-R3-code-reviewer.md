# Work order R3: code-reviewer, review of B3 (overnight partial run plus B3R)

**Read-only.** Owner: code-reviewer. **Budget: 40 minutes.** Runs only while no editing agent runs and the test marker is current (orchestrator `sbt -batch check` exit 0, hash `429f1b6f…7327` over 242 files).

## Scope

The B3 changes in `modules/hadoop/**`. The baseline is not committed: B2 was reviewed and approved in R2 (`review-R2-code-reviewer.md`), so focus on what B3 adds or changes. Inputs: `work-order-B3-hadoop-engineer.md` (items 1-8; item 8 is Option A), `work-order-B3R-hadoop-engineer.md`, `B3R-report-and-verification.md`, `decision-register.md` ("R2 follow-up decisions", "B3 retention decision: Option A").

Check in particular:
1. Item 1: `ProgressGuard` / `ScannerStalledException` / `MaxStalls` in `DblpRecordScanner.scala`. Can a correct scan of valid input, including large whitespace runs, records spanning buffer refills, split boundaries and gzip input, ever trip the bound (false positive that rejects good data)? Can a regression still spin without tripping it? Does the test leave no thread behind?
2. Item 2: `JobKeys.AttributeInputs` and how `MentionTeamsJob` identifies attribute input; path comparison robustness (qualified vs unqualified paths, `file:` URIs, trailing `/`, globs).
3. Item 3, 4, 8 tests: do they assert what the work order requires (provenance per rejected copy; untouched record U; counters balance; layout after a run, no `_temporary/`, nothing removed from `rejects/`/`reports/`)?
4. `HADOOP.md`: accuracy of the retention text against the code (Option A wording), the `reject-v1` version note, the diagnostics tables (every code, field, provenance, counter, test; marked provisional), locator docs (byte offsets).
5. Any change outside the B3 scope in the overnight edits (`Common.scala`, `JobSupport.scala`, `MentionTeamsJob.scala`, `HadoopPipeline.scala`) and any regression against R2-approved behaviour.

## Output

Verdict APPROVE, REQUEST-CHANGES or BLOCKED-ON, with findings classed BLOCKER / MAJOR / MINOR / NIT and `file:line` evidence. State what you could not verify (you cannot run commands).
