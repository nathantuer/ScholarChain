# Review R15-b (code-reviewer, read-only): HP1 job 3 and wiring (2026-11-13) — INCOMPLETE

**Status: FAILED (budget overrun, §8.3).** 90-minute budget; partial report on check-in. **No verdict.** No files written; no commands run.

## Findings (hadoop-engineer)

| ID | Severity | Finding |
|---|---|---|
| 1 | **MAJOR (unverified)** | `SourceOccurrences.scala:67-70, 117-119` index the source JSON arrays (`authorships`, `author`) by the index in `w.authors`, and use it in the `fieldPath`, while the occurrence position is `m.position`. Correct only if the OpenAlex and Crossref normalizers keep every authorship one to one and in order; otherwise the field path points at the wrong element (§5.8), the non-canonical check reads the wrong raw value, and position and path disagree. DBLP not affected. Check whether either normalizer can skip or reorder an author entry, and add a test with a dropped authorship before a kept one. |
| 2 | MINOR | Job 3 reducer holds all distinct record IDs and holder/position maps for one identifier with no cap (`ExactIdentifiersJob.scala:170-176, 220-236`). Cap with a counter, or document the bound. |
| 3 | MINOR | The `exact-identifier-conflicts` report has bounded lines but an unbounded number of them (`:271-279`); the groups report is capped at 50 per reducer. Cap or state it. |
| 4 | MINOR | An OpenAlex work DOI present at both `doi` and `ids.doi` yields one occurrence (`SourceOccurrences.scala:57-64`); §5.8 says one line per occurrence. Emit both or document. |

Consistent by reading: partition contiguity for any reducer count; occurrences written only for retained copies (jobs 1 and 2); no divergence route through rekey; no identifier in curated output missing from occurrences; K1 in job code; every relation validated twice.

## Not reviewed

`OrcidNormalizeJob.scala`, `SourceRecords.scala`, `HadoopPipeline.scala` (grep only: wiring, manifest, retention, report placement), `HadoopDriver.scala`, `Common.scala`, the normalizers' author alignment (finding 1), counter reconciliation in code, determinism, all six test suites, HADOOP.md sections.

## Orchestrator disposition (R15-a and R15-b)

- Overruns recorded. Every review since R11 except the narrowly scoped ones has overrun: whole-order scopes are too large for one reviewer. Human asked (§8.3) how to continue, with a proposal: fix the known findings first (HP1b), then review in small slices (at most about three source files plus their tests per reviewer).
- Two human policy points raised: ORCID reject excerpt masking (R15a-MINOR-2) and the reference side for the ORCID external-ID rule (R15a-MINOR-1).
