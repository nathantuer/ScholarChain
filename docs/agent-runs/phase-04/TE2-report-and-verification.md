# TE2 (test-engineer): tighten the adversarial suite (R22 F4). Report and verification (2026-11-15)

**Agent status:** COMPLETE.

- **Timing:** 13:42 to 13:56 CST, inside the 45-minute budget. The agent's session stalled while it waited for its background check: the harness stream watchdog ended it at about 600 s with no progress. The orchestrator confirmed that the check had finished and resumed the agent for its report only, with no further commands.
- **Edits:** two files under `tests/**`, both with Edit. Assertion-only; no new pipeline run.
- **Guard and rules:** no guard block. One read-only `grep` of its own scratchpad log went beyond the Bash rules in the work order.

## Items

| Item | Change |
|---|---|
| F4-MINOR-1 | The direct `DblpXmlInputFormat.getSplits` call is removed. The split count is now derived from file size, SplitMax and SPLIT_SLOP (`DblpXmlInputFormat` overrides only `isSplitable`). |
| F4-MINOR-2 | `CROSS_SOURCE_KEYS` and `DUPLICATE_KEYS` are now exact (1). `OVERSIZE_BLOCK` must equal the expected (kind, key) set, and the oversize-blocks report must list exactly that set: 6 blocks under refine, 5 under chunk-sorted, with the derivation documented. |
| F4-NIT-1 | The MALFORMED_KEY record now uses its real key, `X12345`. |
| F4-NIT-2 | The reject codes for W77770000000023 are now exactly `Vector("MALFORMED_YEAR")`. |
| F4-NIT-3 | The no-op `esc` is removed; leaving the fixture text unescaped is documented as intended. |
| F4-NIT-4 | The straddle count now uses exact byte ranges, each checked to decode to its own record. |

## Agent's results

- Adversarial suite: 18/18 pass.
- Full check: **exit 0**. hadoop 257, core 384, tests 34, Python 360.
- Time: sbt 590 s; `/usr/bin/time` wall clock 601.47 s.
- markTestRun: `inputs-sha256=79a166603e022be978646d73cee1e1d2cd5d85432dc39cdafd6b3afda6ad7e6f over 313 relevant files`.

## Runtime note

The wall-clock time is just over the orchestrator's 600 s working target. That target is not a human decision; the Stop-hook budget is 840 s. The agent added no run. HX7 took 548 s on the same suites, so the difference looks like run-to-run variance; this is not verified. It is reported to the human at the gate.

## Orchestrator verification (§8.2)

- **Before the check:**
  - The timer was stopped, and no sbt or java process was running.
  - No change outside `modules/hadoop`, `modules/core`, `datasets`, `docs/agent-runs` and the `tests/…/hadoop/` directory.
  - No file under `modules/` or `datasets` was newer than HX7, so TE2 changed only `tests/`.
- **Check:** `caffeinate -i sbt -batch check > scratchpad/orch-check-te2.log 2>&1` gave **exit 0**. Observed 14:00:49 to 14:09:45 CST: sbt 523 s, wall clock 536 s, under 600 s. That supports run-to-run variance as the cause of the agent's 601 s.
- **Counts:** Python 360, hadoop 257, core 384, tests 34.
- **Hash:** markTestRun `inputs-sha256=79a166603e022be978646d73cee1e1d2cd5d85432dc39cdafd6b3afda6ad7e6f over 313 relevant files`, equal to the agent's.
- **Result:** TE2 accepted as verified COMPLETE, pending R23 (`work-order-R23-final-confirm.md`).
