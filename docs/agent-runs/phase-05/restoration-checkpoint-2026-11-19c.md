# Phase 5 restoration checkpoint E, 2026-11-19 (about 11:25 CST)

Assembled by the orchestrator. This is not human acceptance. It supersedes checkpoint D.

## State

- **No agent is running.**
- **Test marker:** current. `inputs-sha256=4038870668f9a11c82c6f2f8aecbbb7d247feec767bc4c94b8800c6ae64e1a85` over 395 files (ER-G4 check, exit 0: core 384, tests 34, hadoop 257, ER 634).
- **Gold labels:** none in the repository. The human is labeling t360 outside it (labeling-guide-t360.md).
- **Repository:** nothing committed. No AWS, live calls or spending.
- **H24:** A1–A11, B1–B5 and the DP-3 dependency are approved; HQ-A and HQ-B are decided. The live run is NOT authorized.

## Done since checkpoint D

| Order | Check | Review |
|---|---|---|
| ER-G3 (v3 recompute, journal, MINOR-A/B, NIT-1/3, LABELING.md final) | ER 629, `00ae299c` | R-ER-G3 REQUEST-CHANGES (MAJOR-1) |
| ER-G4 (base reproduction, MINOR-1/2/3, live-flag hardening) | ER 634, `40388706` | R-ER-G3-2 APPROVE |

## Inputs the live run and evaluation depend on (session scratchpads; a reboot can clear them)

- **Base run h1:** `<scratchpad>/p5-er-run-h1/derived/entity-resolution/run=run-5a1e3c00-0000-4000-8000-0000000000e1`.
- **HP5 run A curated root:** `<session root>/ff6956d5-…/scratchpad/p5-real-run-a`. v3 re-reads it from the recorded path.
- **The 17-item list:** `<scratchpad>/er-g1/t360-llm-band.txt`, sha256 `4c36d83c…c124f4`.
- **The labeling helper:** `<scratchpad>/label-helper.html` (the human copies it).

## Waiting on the human

1. **Labeling** t360. Tell the orchestrator before copying labels into the repository.
2. **The separate live-run authorization** (ER.md §14.8), then run it from your own terminal and fill in the gate record.
3. Later: the match-policy review, the Phase 5 gate and commit (redact paths first), and DP-4 before Phase 6.

## Deferred, non-blocking

- MINOR-N1 (R-ER-G3-2).
- The remaining wording in ER.md §14.8's heading ("PROPOSED").
