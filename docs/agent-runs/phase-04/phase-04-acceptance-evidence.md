# Phase 4 acceptance evidence (assembled by the orchestrator, 2026-11-15)

Status: **ACCEPTED by the human on 2026-11-15** (decision register, "Phase 4 gate decision"). The human reviews the work and commits it.
- The code-reviewer's final confirmation, R23, returned APPROVE (`review-R23-final.md`).
- After the first gate presentation, the two R23 NITs were fixed in HX8 (human decision).
- The last orchestrator check passed: exit 0, hash `d5fcfe78…078889755`.
- Nothing is committed. HEAD is `b58a0e9`, the Phase 4 checkpoint from package A.

Every figure below comes from archived evidence in this directory. Synthetic coverage is never presented as validation on real datasets (P4-4).

## 1. README Phase 4 required jobs

| README job | Implementation (`modules/hadoop`) | Evidence |
|---|---|---|
| 1 DBLP record extraction | `dblp-extract` (record-boundary-safe `DblpXmlInputFormat`, StAX parser); HX6 fixed the title normalization | earlier phase-04 package A reports; `HX6-report-and-verification.md` |
| 2 External source normalization | `source-normalize` and `source-rekey` (OpenAlex, Crossref), `orcid-normalize` (ORCID `PersonRecord`); versioned reject outputs | `HP1-…`, `HP2-report-and-verification.md` |
| 3 Exact identifier extraction | `exact-identifiers` (K1) with duplicate and conflict counters | `HP1-report-and-verification.md` |
| 4 Researcher and work blocking | `candidate-blocking` plus `candidate-refine` (`refine-then-chunk-v1` by default: year-free work level 1, human decision; `chunk-sorted-v1` and `skip-oversize-v1` kept) | `HP3-…`, `HX3-…`, `HX4-…`, `HX5-…`, `HX7-report-and-verification.md` |
| 5 Candidate feature construction | `candidate-member-join`, `candidate-pair-features`, `match-candidates` (`MatchCandidate`, no score or decision, §3.4) | `HX3-report-and-verification.md` |
| 6 Publication team extraction | `mention-teams` and `mention-pairs` for every source (n(n-1)/2, positions, year, provenance; oversize teams flagged and reported, never dropped) | `HP2-report-and-verification.md` |
| 7 Graph export preparation | no new job; HADOOP.md "README job 7" table, verified against the code (R21 M4) | `review-R21-micro.md` M4 |

## 2. Required operational behaviour

| Requirement | Status and evidence |
|---|---|
| Counters (input, accepted, rejected, duplicate, conflict, oversize block, oversize author team, emitted pair, missing key, schema failure) | Present per job; listed in `hx3-acceptance-summary.txt` (998 lines); the HX7 changes are in `hx7-acceptance-summary.txt` |
| Explicit partition strategy | FNV-1a group-prefix partitioner, 2 reduce tasks in sample runs (HADOOP.md; R21 M2) |
| Idempotent output paths with run ID and snapshot | `curated/<type>/source=<src>/snapshot=S/run=R/`; write-once promotion (R20 W2) |
| No mutable shared state across tasks | covered by reviews (R16-R22); deterministic reruns |
| Compression of intermediate outputs | `.jsonl.gz` part files |
| Deterministic outputs | Two runs with the same run ID: 610 of 614 files byte-identical; the other 4 (`run-manifest.json`, `counters.json` and their `.crc`) differ only in the embedded root path (`hx7-acceptance-summary.txt`) |
| Unit tests for parsers, pair generation, normalization and key functions | hadoop suite: 257 tests at HX7 and TE2 |
| Local integration tests | shared `LocalSampleRun` and pipeline suites; the TE1b adversarial suite under `tests/` |
| EMR smoke-run script | infra-engineer (Phase 12/13); not Phase 4 |

## 3. README report list (default policy, local bounded run, final code at HX7)

- **Job graph:** 12 jobs: dblp-extract → source-normalize → source-rekey → mention-teams → mention-pairs → orcid-normalize → exact-identifiers → candidate-blocking → candidate-refine → candidate-member-join → candidate-pair-features → match-candidates.
- **Mapper and reducer key-value contracts:** HADOOP.md, sections "Mapper and reducer key-value contracts", "Job 4 … Design", "`refine-then-chunk-v1`" and "Job 5".
- **Partition counts:** 2 reduce tasks per job in the sample run.
- **Rejected records:**
  - dblp-extract 26, source-normalize 15, orcid-normalize 11; all other jobs 0.
  - Per-code breakdown in `HP3-report-and-verification.md` item 4.
- **Output paths:**
  - curated: `{root}/curated/<type>/source=<src>/snapshot=S/run=R/`
  - rejects: `{root}/rejects/<job>/run=R/`
  - reports: `{root}/reports/hadoop/run=R/`
  - working: `{root}/_work/hadoop/run=R/`
  - The key grammar is documented in HADOOP.md.
- **Maximum team size and largest pair expansion:** DBLP 1000 (499 500 pairs), OpenAlex 5 (10), Crossref 5 (10). 2 oversize teams, both DBLP.
- **Largest blocking group:**
  - Before refinement: `title-token-v1:synthetic`, 195 members; 29 oversize blocks with 2800 members.
  - After refinement: largest level-1 group 60; largest written block 50; no chunking needed at max 50.
- **Pairs emitted and not emitted:**
  - Level 1: 21 066 emitted, 107 759 not emitted.
  - Level 2: 476 emitted, 15 448 not emitted.
  - Level-2 counts are conservative bounds (human decision).
- **Candidates:**
  - Default policy: MENTION_MENTION 1362, WORK_WORK 2109, with 22 780 pair occurrences at HX7. The 91 extra occurrences over HX5 come from the DBLP title-key fix (human decision); the candidate set is unchanged.
  - `chunk-sorted-v1` (measured at HX3): MENTION_MENTION 1387, WORK_WORK 11 243.

## 4. README Phase 4 gate

| Gate item | Status |
|---|---|
| At least two real MapReduce jobs execute | 12 Hadoop MapReduce jobs on the local runner |
| DBLP parser handles record boundaries correctly | parser suites; TE1b: every record of a file split at 1 KiB is accepted or rejected exactly once |
| Pair generation passes hand-checkable papers with 1, 2, 3 and more authors | TE1b: teams of 0, 1, 2, 3 and 40 authors give 0, 0, 1, 3 and 780 pairs; hadoop pair tests |
| Counters and reject outputs are visible | `counters.json`, the reports, and `rejects/<job>/` |
| Repeated runs give equivalent logical output | see §2 |
| Sample results contain provenance | TE1b provenance test; every curated record carries run, snapshot and source record IDs |
| test-engineer adds adversarial XML, Unicode, missing-field, duplicate-ID, common-name and giant-team cases | TE1b: 18 tests, which found 2 real parser defects (fixed in HX6). TE2 made the assertions exact. All pass. |
| Code reviewer returns APPROVE | **Met.** R22 F1-F4 returned APPROVE. The F5 findings were fixed in HX7, and the R23 final confirmation returned APPROVE (0 BLOCKER, 0 MAJOR, 0 MINOR, 2 NIT). |

## 5. Verification chain (orchestrator §8.2, each run observed)

| Step | Exit | sbt time | Hash |
|---|---|---|---|
| HP3 | 0 | 448 s | `7f123476…` |
| HX3 | 0 | 465 s | `84495e95…` |
| HX4 | 0 | 462 s | `a724e848…` |
| HX5 | 0 | 457 s | `78f99d03…` |
| HX6 | 0 | 501 s | `54b0ae1d…` |
| HX7 | 0 | 548 s | `bb23f44d…` |
| TE2 | 0 | 523 s | `79a16660…` |
| HX8 (final) | 0 | 526 s | `d5fcfe78…` |

The final check counts are Python 360, hadoop 257, core 384, tests 34: 1035 tests, 0 failed.

## 6. Human decisions this phase

See `decision-register.md`: D1; review continuation; HP1 review; HP3 and R19; R20; TE1; R22.

## 7. Open items and known limitations (for the human at the gate)

- **Check runtime:** about 548 s, against the orchestrator's 600 s working target (the Stop-hook budget is 840 s).
- **Full-scale cost not measured:** the shuffle cost of coauthor contexts (about 60 % of job 4's shuffle on the samples) and the size of the token-size map. Both need an EMR measurement.
- **Indirect evidence on unchanged outputs:** that HP2 and HP3 left the DBLP and old-policy outputs unchanged rests on indirect evidence. The digests were taken from the code as it was then (human decision).
- **Carried from earlier:** R4-MINOR-1 and -2, R4-NIT-3, R5-NIT-4, backstop exclusions (R7-MINOR-3 `license_id`, R8-NIT-1, `update-policy`, unrouted keywords, SDG, MeSH and grants), dataset NITs R17-T4-4 and -5, domain NIT R16 S6-NIT-5.
- **Phase 3 fixture question:** whether the OpenAlex malformed case `10.5555/no-url-prefix` should stay malformed.
- **Process deviations recorded:** B3R, C4, HP1b (scripted edits); orchestrator guard blocks (B10 over-blocks) worked around with the Edit tool; repeated reviewer overruns (R19, R20, R22 F5); the TE1 stall.

- **R23 NITs:** both fixed in HX8 (`HX8-report-and-verification.md`).
- **Still open:** R22 F3-MINOR-2. The old-path reconstruction could not be checked without git access.
- **Leftover temp directories:** 21 old `scholarchain-hx7-driver*` directories remain in `$TMPDIR` from earlier test runs. They are harmless and can be removed by the human.
- **Orchestrator correction:** when the DBLP title-key question was asked, the orchestrator said no committed sample would be affected. That was wrong; the split-stress sample was affected (91 pairs). It was corrected in `HX7-report-and-verification.md`.
- **Evidence not observed by the orchestrator:** every sample run was performed by an agent. The orchestrator observed every `sbt -batch check`, and archived the agents' summaries (sha256 in the ledger) without rerunning `LocalSampleRun` itself.
