# Review R9 (code-reviewer, read-only): PD2, R8 cleanups and README job 5 `MatchCandidate` (2026-11-11)

**Verdict: APPROVE.** 0 BLOCKER, 0 MAJOR, 4 MINOR, 4 NIT. No files written; no commands run; inside the 60-minute budget; timer stopped.

## Checks

1. **R8 items:** MINOR-1 (streamed rejects, `BlockingJob.scala:535-544`), MINOR-2 (tested, `BlockingSuite.scala:394-464`), MINOR-3 (`countAndTop` at most 4k; streamed driver read; tested), MINOR-5 (`diagnosticLine` in both jobs; `SourceR7Suite.scala:278-312` fails on removal), NIT-2, NIT-3, NIT-4: all fixed.
2. **Job 5:** `StableIds.matchCandidate` with canonical order (`CandidateJobs.scala:562-567`); cross-block merge keyed `C\t<id>\t<blockKey>` grouped on `C\t<id>`, `blockKeys` sorted and distinct; profile parts sort before references; group-prefix partitioner and comparator correct for any reducer count; join holds at most 3 parts, pairs reducer at most max-block-size (fails loudly above), match-candidates reducer bounded by keys shared (NIT-4); core validator before every write; curated `match-candidates` with `_SUCCESS`.
3. **Features (P4-2):** deterministic, finite, omission never NaN, map never empty (`sameSource`); no weighted sums, thresholds or decision words (tested); no reimplemented shared normalization. `blockKeyCount` acceptable with a documentation caveat (MINOR-3).
4. **Reconciliation:** occurrences = job 4 emitted; written + merged + rejected = occurrences (tested); nothing dropped silently.
5. **Operations:** bounded counters; compression; partitioning; `_SUCCESS` on kept outputs (tested). README counter names under-populated (MINOR-2).
6. **Determinism and tests:** recomputation independent of job 5 code; byte-identical rerun of the three jobs.
7. **Regressions:** none found by reading.

## Findings

| ID | Owner | Finding |
|---|---|---|
| MINOR-1 | hadoop-engineer | Job 5 failure and edge paths untested: map-side `SCHEMA_FAILURE` in all three jobs, the profile-conflict branch, member-without-record, and the validator-reject branch of `match-candidates` (`CandidateJobs.scala:378-420, 463-473, 517-519, 619-621, 684-703`). |
| MINOR-2 | hadoop-engineer | README:1161 names "conflict" and "emitted pair" counters; for jobs 4 and 5 `CONFLICT_RECORDS` and `EMITTED_PAIRS` are zero-filled (`HadoopPipeline.scala:961`) while the values live in `PROFILE_CONFLICTS`, `PAIR_OCCURRENCES`/`CANDIDATES_WRITTEN`, `CANDIDATE_PAIRS_EMITTED`. Increment the standard counters or document the mapping. |
| MINOR-3 | hadoop-engineer | `blockKeyCount` counts written blocks that emitted the pair, so it depends on `max-block-size` and the policy, which are not in the feature-set version or `mc1:`. State this in the feature definition. |
| MINOR-4 | hadoop-engineer | Full check about 701 s against the 840 s Stop-hook bound; `MatchCandidateSuite.scala:239-248` runs another full pipeline including the 1000-author giant team. Reduce test runtime. |
| NIT-1 | hadoop-engineer | A member whose parts all conflicted is counted as `MEMBERS_WITHOUT_RECORD` and again as `PROFILE_CONFLICTS` (`CandidateJobs.scala:471-473`; HADOOP.md:992-994 says "no part at all"). |
| NIT-2 | hadoop-engineer | Nothing pins that job 4 rejects are ordered by offset (one reject per test file). |
| NIT-3 | hadoop-engineer; orchestrator | The sample-run evidence predates the `_SUCCESS` fix, and the one differing file of 178 is not named. Rerun `LocalSampleRun` on the final code before the phase gate. |
| NIT-4 | hadoop-engineer | The `match-candidates` reducer holds every occurrence line of a candidate; bounded by shared title words, not configuration. Say so in HADOOP.md:1006-1007. |

## Not verified by the reviewer

Test execution (relied on the orchestrator's §8.2 run); the sample-run numbers (arithmetic consistent); real heap use; multi-snapshot behaviour (all fixtures single-snapshot). Risk: a profile conflict drops all of that tag's fields, so a changed field in a later snapshot removes most WORK_WORK features (documented; untested).

## Orchestrator disposition

- **README job 5 accepted** for Phase 4 progress under existing contracts.
- All findings go to hadoop-engineer in PD3 (cleanups only, no new job), which ends with a fresh two-run `LocalSampleRun` on the final code (NIT-3).
- Afterwards, R8-MINOR-6 (core example config) goes to domain-engineer as a separate one-line work order.
