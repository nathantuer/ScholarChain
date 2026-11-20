# ER-B1R3b: ER.md, remaining review items and trial (report and verification), plus the combined §8.2 check for R3a and R3b

Assembled by the orchestrator. This is not human acceptance.

## Agent report

**Status:** BLOCKED-ON orchestrator. All items were done within budget. The agent did not see its own check result, because its session stalled; it was resumed for its report only.

**Files modified:**
- `ER.md`
- `tools/InspectRun.scala` (one counter line)
- `PipelineSuite.scala`
- `ScoringFeatureSuite.scala`

**Items:**
- MINOR-6a: DB-M1 is now tested with only the position differing.
- MINOR-6b: a suffix of -1 blocks DB-M1.
- MINOR-6c: X3 is asserted on the MENTION_PERSON_RECORD decision.
- NIT-3.
- ER.md: §1, §8–8.4, §9 (MINOR-7), §10.1–10.3, §10.5 (O8 binds ER-D), §10.6, §10.7 (corrected: name, suffix, prior and venue reach 0.9526, and only NAME_ONLY_EVIDENCE prevents ACCEPTED), and a new §10.8 (`er-pipeline-v1`, 15 canonical lines). The O9 rules are marked interim.
- NIT-5 is explained: the same sw1 at the same position gives the same am1.

**Trial on HP5 run A** (agent-reported; not reproduced by the orchestrator):

| Path | Outcome | ER-B1R | R3b |
|---|---|---|---|
| deterministic | ACCEPTED | 3,761 | 3,755 |
| probabilistic | ACCEPTED | 1,518 | 1,521 |
| probabilistic | UNRESOLVED | 6,241 | 6,244 |

- Every other count is unchanged. The cause of the shift is not established, because ER-B1R recorded no per-pair data.
- Reason counts:
  - NAME_ONLY_EVIDENCE 4,330;
  - SCORE_ACCEPT_CAPPED 2;
  - SCORE_LLM_BAND_CAPPED 1;
  - GENERIC_OR_SHORT_WORK_EVIDENCE 4;
  - MISSING_EXACT_ID_MULTI_VALUED 14;
  - LLM_ELIGIBLE 5,288.
- No differing duplicates.

**Deviation:** one stray command, `sbt -batch "entityResolution/Test/runMain scala.Predef"`, with its output discarded. It wrote nothing in the repository.

## Orchestrator verification (§8.2, covering ER-B1R3a and ER-B1R3b)

- **Path check:** since R3a's record, 4 files changed, all under `modules/entity-resolution/`, plus the marker. No gold-set path, no sbt process left before the check.
- **Command:** `sbt -batch check > <scratchpad>/orch-er-b1r3-check.log 2>&1`, 23:19:23 to 23:28:35 CST.
- **Result:** **exit 0**, total time 539 s.

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | hadoop | 257 | 0 |
  | entity-resolution | 166 | 0 |
  | tests | 34 | 0 |

- **Marker:** markTestRun wrote `inputs-sha256=e59ee67d148eeac1b3023bf1f810096b98d9f6ebc196431e6d2655291153721b` over 351 files. This equals the agent's R3b check.
- **Policy digest:** `2e7f618b62a58c1df021b43a55b17e159a7bf82dc1e76d3744aef89d06918942` (`er-v1`, interim O9).

## Next

The re-review R-ER-B1-2 by code-reviewer covers the whole of ER-B1 as repaired. ER-B2 waits for its approval (H15).
