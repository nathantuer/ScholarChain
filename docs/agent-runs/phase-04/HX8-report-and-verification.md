# HX8 (hadoop-engineer): the two R23 NITs. Report and verification (2026-11-15)

**Agent status:** COMPLETE.
- Edits took about 1 minute (14:24:53 to 14:25:48 CST), well inside the 20-minute budget; the full check finished at 14:35.
- Edit only, under `modules/hadoop/**`; no production code changed.
- One client block: `sleep 240; cat …` was blocked by the harness's sleep rule. It was reported verbatim and not retried; the agent waited for the notification instead.

| Item | Change |
|---|---|
| R23-NIT-1 | The HADOOP.md DBLP title bullet now reads "normalization of the stored title read as literal text". It adds the Scaladoc qualifiers: applying the rule directly gives the same result only when the text has no `&`, `<` or `>`, and job 4 uses the same helper. |
| R23-NIT-2 | `HadoopDriverSuite`: `afterEach` now deletes the temp directories from `validConfig()`; checked by hand, 0 new directories remain. The `--started-at` test now asserts the exact JDK parse message. |

**Agent's check:** exit 0 (sbt 558 s). Tests 34, core 384, hadoop 257. Hash `d5fcfe780142372846ae3d78bdd5b5311117d6638250bbd59174637078889755` over 313 files.

**Leftover temp directories:** 21 older `scholarchain-hx7-driver*` directories from earlier HX7 runs remain in `$TMPDIR`. They are harmless. The human may remove them; the orchestrator does not delete them.

## Orchestrator verification (§8.2)

- Timer stopped. No sbt or java process running.
- Files changed since the HX8 work order: only `modules/hadoop/HADOOP.md` and `HadoopDriverSuite.scala`.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-hx8.log 2>&1`: **exit 0**, observed 14:39:32 to 14:48:31 CST (sbt 526 s, wall 538 s).
- Results: Python 360, core 384, tests 34, hadoop 257.
- markTestRun `inputs-sha256=d5fcfe780142372846ae3d78bdd5b5311117d6638250bbd59174637078889755 over 313 relevant files`, equal to the agent's.
- HX8 accepted as verified COMPLETE. The human's gate decision ("I verify, then come back to this gate") does not require a further review.
