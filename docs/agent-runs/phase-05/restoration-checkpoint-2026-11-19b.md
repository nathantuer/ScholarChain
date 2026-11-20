# Phase 5 restoration checkpoint D, 2026-11-19 (about 03:50 CST)

Assembled by the orchestrator. This is not human acceptance. It supersedes checkpoint C.

## State

- **No agent is running.**
- **Test marker:** current. `inputs-sha256=58e2a7f76af3a8a668eb8864f1850e3ac306537b9b79f16a9810e0633a024ef6` over 394 files (ER-G2 check, exit 0: core 384, tests 34, hadoop 257, ER 620).
- **Gold labels:** none. No `labels` directory exists.
- **Repository:** nothing committed. No AWS, live calls or spending.
- **Queue t360:** outside Git, under `<private queue root>/hp5-run-a-t360/` (the path is in the ledger). Hand-out hash `751429bb…87b9`; 249 test, 111 dev.
- **Real runs h1, h2, the ER-G1/ER-G2 fake runs and the HP5 inputs:** in session scratchpads, which a reboot can clear. They are reproducible with the commands in the evidence.

## Done since checkpoint C (all with a check exit 0 and review APPROVE)

| Order | Check | Review |
|---|---|---|
| ER-F3 (P3, t360) | ER 589 | R-ER-F3 APPROVE |
| ER-F4 (placeholders, B5, alignment) | Markdown only, marker unaffected | R-DP3B part 2 APPROVE |
| DP3-B (Anthropic Java SDK 2.75.0, Bedrock) | 15 pins | R-DP3B APPROVE |
| DP3-B2 (ANTHROPIC_* isolation) | ER 589 | R-DP3B2 APPROVE |
| ER-G1 (Bedrock adjudicator, targeted mode, compatibility rule) | ER 612 | R-ER-G1 APPROVE |
| ER-G2 (pre-live fixes, compat v2) | ER 620 | R-ER-G1-2 APPROVE |

## Waiting on the human

- **A1–A11:** labeling rules (decisions-brief-2026-11-19.md and the chat).
- **B1–B5:** merge policy. The B5 check found 0 crossing decisions.
- **DP-3 approval 1:** the SDK dependency entry and its transitive set.
- **The live-run decision (L1).** If approved:
  - first ER-G3, the pre-live order (MINOR-A/B/C, NIT-1/3, HQ-B);
  - then a check and a review;
  - then the human runs the prepared command (ER.md §14.8), at most 34 calls, with fresh cache and provenance directories recorded in the gate record.
- **Pre-commit:** redact the username and absolute paths in the phase-05 evidence (H23).

## Next once A1–A11 are approved

1. The orchestrator gives the labeling guide.
2. A documentation order marks the approved rules final in LABELING.md.
3. The human labels t360 outside the repository, then copies the labels into `gold-set/labels/` and writes `labels-manifest.json`.
4. EvaluateRun FULL.
