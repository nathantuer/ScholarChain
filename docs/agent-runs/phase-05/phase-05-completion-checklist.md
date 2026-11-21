# Phase 5 completion checklist against the README (2026-11-18; A8 and A12 updated 2026-11-20, H32)

Assembled by the orchestrator. This is not human acceptance. Status is at the AI-review level unless stated.

Sources: README.md "Phase 5: implement entity resolution" (:1200-1245), "Required dataset scope" (:459-467), "Entity linkage policy" (:516-548), the rubric (:3034, :3061), `docs/agents.md` §4 (Phase 5 gate), and the decision register.

## A. Mandatory blockers for Phase 5 acceptance

| # | Requirement (source) | Status | What closes it | Who |
|---|---|---|---|---|
| A1 | ER-E2a evaluation harness: P/R/F1, confusion matrix, coverage, per-path metrics, leakage guards (README :1231-1232, gate :1243) | **Done (AI level).** Check exit 0 (ER 555); R-ER-E2a-3 APPROVE | — | — |
| A2 | ER-E2b: threshold sensitivity analysis (:1234), error analysis with at least 10 FP and 10 FN when available (:1233), the recall caveat and threats to validity | **Done (AI level).** After ER-E2bR: check exit 0 (ER 566, marker `08c0412a…26a6`); R-ER-E2b-2 APPROVE | — | — |
| A3 | **DP-5** (stable-ID collisions) | **Decided: (b) merge (H21).** ER-F1 and ER-F1R are implemented; check passed; R-ER-F1-2 APPROVE | — | — |
| A4 | Real-data entity-resolution run over the Phase 4 `MatchCandidate` outputs, producing accepted, rejected, unresolved and conflict outputs (:1226), with byte determinism | **Done (ER-F2).** Deterministic; 1 + 5 clean merges; pairwise decisions identical to ER-B2 | — | — |
| A5 | Real review queue generated and sealed; the human records the queue-manifest sha256 (H19 Q4) | **Done (AI level).** The t360 queue (249 test) is outside Git under P3 (H22); R-ER-F3 APPROVE | The human confirms 360 (HQ1) and records `751429bb…87b9` at hand-out | **Human** |
| A6 | Decisions needed before labeling starts: label-manifest format, UNSURE-note rule, preprint rule, duplicate-ORCID rule, DBLP-suffix wording, queue size (O21 Q3) | Pending human | Human answers (each has a PROPOSED default) | **Human** |
| A7 | At least 200 manually reviewed pairs (:464, :1230); gold labels human-reviewed (gate) | No labels exist | The human labels the queue and writes `labels-manifest.json`. **Or** a recorded instructor approval for 168 pairs plus the written explanation of the limiting factor that :467 requires; the professor's approval is **not in the project records** (H20), so the threshold stays 200 | **Human** |
| A8 | Metrics for the LLM-adjudicated path and the model and prompt versions (:1232, :1238) | **Partially met; documented deviation (H32, 2026-11-20).** 11 of the 17 targeted items have VALID live decisions. 6 do not: 4 never sent, 1 throttled, and 1 INVALID twice whose re-send was denied. The live runs ended on the 10 requests-per-minute quota throttle (H30) and on `PermissionDeniedException` (H31). 27 of 40 calls are journaled. Offline replay run e7 plus EvaluateRun FULL `--base-run`: LLM-adjudicated row n = 4 (researcher pairs), weighted P 1.000, R 0.793, with very wide intervals. Model `us.anthropic.claude-haiku-4-5-20251001-v1:0`, prompt `er-adjudication-prompt-v1` (`phase-05-live-verification-record.md`) | Not closed in Phase 5: the human stopped AWS work (H32). Finishing the 6 items needs a new authorization, the permission error fixed, and paced sends | **Human** |
| A9 | The FULL gold-set evaluation run and report: policy version, features, thresholds, model and prompt versions, confusion matrix, unresolved rate, representative errors (:1237-1238) | Blocked on A5, A7, A8 | `EvaluateRun` FULL, exit 0, then the ER-E2b analyses on the real labels | entity-resolution-engineer (run), orchestrator check |
| A10 | Reviewer verifies no leakage from evaluation labels into matching logic (gate :1243) | Guards exist (source and class constant-pool scans); final verification pending | Final review over the accepted tree | code-reviewer |
| A11 | Match-policy review (`docs/agents.md` §4 Phase 5 gate): O8, O9, reason codes, caps, budgets; confirm or override interim answers O13-O22 | Pending human | Human review | **Human** |
| A12 | Phase 5 gate record and commit (CLAUDE.md rule 9) | **Offline deliverable accepted and committed** (gate record signed 2026-11-20; commit `1d1db94`). The live-evidence follow-up commit (H30-H32 addendum) is prepared for the human | Human gate decision and commit hash under `docs/agent-runs/phase-05/` | **Human** |

Already met at the AI-review level (ER-A through ER-E1, approved reviews): exact-ID rules, normalization, feature functions, versioned scoring policy, separate thresholds, conflict detection (no silent merge on ID conflict), bounded LLM band with a strict schema and abstention, the no-new-identifier rule, the adjudication cache key, the four outcomes, traceability to source records, and the review queue generator.

## B. Blocks Phase 6 entry, not Phase 5 acceptance

- **DP-4:** Phase 6 inputs and the ER-owned output layout. O5 says Phase 6 must not read ER outputs until DP-4 is decided (human sign-off, domain-engineer).
- **DP-1:** the core configuration contract for ER thresholds and the LLM band. Interim O3 holds; needed only if Phase 6 or later stages read the configuration.

## C. Optional improvements (not blocking)

- Unifying the generator join and the harness join (R-ER-E2a-2 NIT-1; documented as an exclusion, not a misjoin).
- NIT-3 part comparison on real data (follows A4 if time allows).
- DP-2, the gold-label shell-write guard fix (constitutional; the file-tool fence already holds).
- Known guard over-blocks B2 and B10 (documented workarounds).

Non-blocking human questions:
- R-ER-E2a-3: undecided hard-case candidates take quota slots.
- R-ER-E2b-2: a separate LLM line in the sensitivity output.
- NIT-4: `originalScore` in `evaluation.md`.

## D. Critical path

A1 and A2 are done. Next: the human's A3, A6, A8 and A11 → A4 → A5 → A7 (human labeling) → A9 → A10 → A12.

The human items A3, A6, A7, A8 and A11 are the only steps that agents cannot complete. A7 (labeling at least 200 pairs) is the longest and can start only after A5.
