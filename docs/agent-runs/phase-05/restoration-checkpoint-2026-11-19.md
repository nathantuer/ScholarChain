# Phase 5 restoration checkpoint C, 2026-11-19 (about 00:30 CST)

Assembled by the orchestrator. This is not human acceptance. It supersedes checkpoint B for current state.

## State

- **No agent is running.**
- **Test marker:** current. `inputs-sha256=b421e7aae9a674b35eab9c25bcc115149433ec1694f9f71264be733256eb840c` over 394 files (ER-F2 check: exit 0, ER 587).
- **Gold labels:** none. No `labels` directory exists.
- **Repository:** nothing staged, committed or pushed. No AWS, live model calls or downloads.
- **Real queue (untracked):** `modules/entity-resolution/src/test/resources/gold-set/queue/hp5-run-a/{labeler,sealed}`. The sealed manifest sha256 is `b12d7ac5…e091`.
- **Real run outputs (outside Git):** `<this session's scratchpad>/p5-er-run-h1` and `h2`. HP5 inputs are in the `ff6956d5…` scratchpad. A reboot can clear both. They are reproducible with the commands in `ER-F2-report-and-verification.md`.

## Done since checkpoint B (AI level)

| Order | Check | Review |
|---|---|---|
| ER-F1 (DP-5 b merge) | exit 0, ER 574 | R-ER-F1: REQUEST-CHANGES (K1) |
| ER-F1R | exit 0, ER 587 | R-ER-F1-2: **APPROVE** |
| ER-F2 (real run and queue) | exit 0, ER 587 | R-ER-F2: REQUEST-CHANGES (docs, after the human's F-1 decision) |

## Waiting on the human

`labeling-approval-package.md`:
- the queue size (A or B);
- the 10 labeling defaults;
- the workload;
- F-1 privacy and commit (P1, P2 or P3);
- blinding;
- work per-path figures;
- DP-3 / the LLM gap;
- R-ER-F1 Q1–Q5.

## Next agent work, after the human's answers

1. A documentation-only order for R-ER-F2 F-2, in the wording chosen for F-1, including the pair-fallback check on real data.
2. If B is chosen, the target change and a regeneration.
3. Check and review.
4. Human labeling.
5. EvaluateRun FULL.
