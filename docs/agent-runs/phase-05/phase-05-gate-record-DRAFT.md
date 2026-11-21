# Phase 5 gate record

## Decision

- **Phase 5 (entity resolution):** ACCEPTED (offline deliverable; live Bedrock evaluation pending)
- **Date:** 2026-11-20. **Signed:** Nathan Tueres
- **Scope (H27 Option B):** the offline Phase 5 deliverable. The bounded live LLM run (≤ 34 Bedrock calls, ER.md §14.8) is pending. It will be added as a separate evidence commit with its own gate record (CloudWatch usage, attempt journal, cost).

## Evidence summary

| Requirement (README Phase 5) | Evidence |
|---|---|
| Scoring, thresholds, conflict detection, four outcomes, provenance | ER-A … ER-D2 (reviews APPROVE); policy `er-v1` (H25 thresholds unchanged) |
| DP-5 stable-ID collisions | Option (b) merge on verified shared IDs (H21); ER-F1/F1R; B1–B5 approved (H24) |
| Real-data run over Phase 4 candidates | ER-F2: deterministic; 2,105 researchers; 1,421 source works in 542 clusters; 1 ORCID and 5 DOI merges, 0 unmergeable |
| At least 200 human-reviewed pairs | 360 labeled by the human (`labels-t360.csv` sha256 `d7e41618…17fa`, manifest verified); 234 evaluated test pairs after the join |
| Hand-out hash recorded (A8) | sealed `queue-manifest.json` sha256 `751429bb960100116dbf62319cdc9daac5b483d0720382a5e309dc90a39187b9` — Hash published to the labeler in `labeling-guide-t360.md` at 10:04 CST on 2026-11-19, before the queue was copied at 11:50 CST. Not separately recorded by the human before labeling. |
| Gold-set evaluation: P/R/F1, confusion matrix, coverage, per-path metrics, error analysis, sensitivity | ER-H1 FULL (`ER-H1-report-and-verification.md`): weighted P 1.000 [0.885–1.000], R 0.688 [0.546–0.802], F1 0.815; probabilistic-path recall 0.265; 0 false positives, 64 false negatives; dev-only sensitivity reported, not adopted |
| LLM-adjudicated path (bounded, strict schema, abstention, cache) | Built and tested offline: DP-3 SDK 2.75.0, Bedrock adjudicator, targeted mode, `er-eval-compat-v3`, attempt journal (ER-G1…G4, reviews APPROVE). **Live metrics pending (Option B).** |
| Match-policy review | Thresholds unchanged (H25); O8, O9, O13–O22 confirmed (H27) |
| No label leakage into matching | Leakage guards (ER-E2a) plus the final review R-FINAL-05: **APPROVE**, no leakage, no BLOCKER or MAJOR (`review-R-FINAL-05.md`) |
| `sbt check` | Final orchestrator check, 2026-11-20 01:33Z: exit 0; core 384, tests 34, hadoop 257, ER 635; marker `5841f0472fe02a1a0bb6e26f5771d864f7d855debc65ac2241dba09b9a4e6bfb` |
| Privacy | Queue files outside Git (P3, H22); only hashes are committed; paths in the evidence redacted (H23) |

## Threats and limitations (stated in the evaluation report)

- A single labeler; blinding by protocol only (A10).
- Work cells hold 1–5 items, so their intervals are very wide (A11).
- Recall is candidate-level only; pairs that blocking never emitted are not measured (HP5 NOT_EMITTED bounds).
- Cohort bias: the oversize blocks are East Asian surname-plus-initial keys.
- The 168-pair exception was not found in the records, so 200 is kept (H20).
- The LLM path is not yet exercised live.

## Before Phase 6

- **DP-4:** the entity-resolution output layout and contracts that Phase 6 reads (domain-engineer; human sign-off).
- **DP-1:** the ER configuration contract. It is needed only if later stages read the thresholds.

## Addendum (2026-11-20): live LLM evaluation, partial (H30-H32)

Prepared by the orchestrator. It does not change the signed decision above, which covers the offline deliverable.

- **Status of the live part: PARTIAL, a documented deviation on A8 (H32).** 11 of the 17 targeted LLM-band items have VALID live decisions. 6 do not.
- **Why it stopped:** a 10 requests-per-minute quota throttle (H30 run 2), then `PermissionDeniedException` (H31). Its cause was not investigated: the human stopped AWS troubleshooting.
- **Calls:** 27 of the 40-call cap journaled; CloudWatch matches the journal for run 2.
- **Offline result from cached decisions** (replay run e7, EvaluateRun FULL `--base-run`, compat v3 passed): pooled weighted P 1.000, R 0.725, F1 0.841. LLM-adjudicated row: n = 4, P 1.000, R 0.793. Indicative only (`phase-05-live-verification-record.md`).
- **Threat text corrected** (ER-K1, review R-ER-K1 APPROVE).
- **Final check:** see `progress-ledger.md`, 2026-11-20 closing entry.
- **Human sign-off of this addendum:** [human]. **Date:** [human]

## Commit

- **Commit hash:** [filled in after commit]
- **Author:** [human Git identity]; no Claude co-author trailer (H26).
