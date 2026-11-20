# ER-B1R4: repair of R-ER-B1-2 (report and verification)

Assembled by the orchestrator. This is not human acceptance.

## Agent report

**Status:** COMPLETE. All 7 items were done within budget; editing ran 23:35 to 23:44. The session stalled after the check and was resumed for its report only.

**Files:**
- New: `PipelineRulesSuite.scala`, 15 tests.
- Modified:
  - `Features.scala` (MINOR-C)
  - `PipelineRules.scala`
  - `Pipeline.scala` (MINOR-E: the DB rules now read data in `PipelineRules`; same logic)
  - `ScoringFeatureSuite.scala` (re-pin)
  - `ER.md`

**Items:**
- MAJOR-A: the generic-title list, the first-token rule, the stopword boundary, and `genericWorkPair` unit and pipeline tests, each with a control.
- MINOR-B: the same name on both "Preface" works gives no DB-M1 and no ACCEPTED.
- MINOR-D: ORCID {A,B} against {A} ends UNRESOLVED; a name-only pair in the band stays LLM_ELIGIBLE.
- MINOR-A: pinned with tests only; ER.md marks "any value above 0" as pending the human.
- MINOR-C: multi-valued detection now uses normalized, valid, distinct values.
- MINOR-E: the DB conditions, the person-record deferral, the feature caps and the affiliation stopwords are in the digest.
- NIT-A.

**Digest:** `2e7f618b…8942` → `8979fd0a1a32b63b0be90d733a1375f77ace8125cc058bad7a836ca562adb716`.

**Behaviour change (MINOR-C):** two spellings of one ID, or one valid and one invalid value, now keep their exactId evidence. This can lift the name-only cap.

**Orchestrator annotation, 2026-11-17, from R-ER-B1-3 MINOR-F:** the agent's claim that MINOR-C "can lift the name-only cap" is **not correct on the researcher path**. A single-valued researcher SAME always ends on the exact path. The actual effect is that DIFFERENT (-1) values are now kept, which can only lower scores.

**Open policy point:** the feature-level multi-valued omission still covers all namespaces. ExactPolicy limits it to SingleValued namespaces.

**Residual:** the condition descriptor lines are maintained by hand (documented in §10.8).

## Orchestrator verification (§8.2)

- **Path check:** 6 files, all under `modules/entity-resolution/`, plus the marker. No gold-set path, and no sbt process before the check.
- **Command:** `sbt -batch check > <scratchpad>/orch-er-b1r4-check.log 2>&1`, run from 2026-11-16 23:58:14 to 2026-11-17 00:07:55 CST.
- **Result:** **exit 0**, total time 571 s.

| Suite | Passed | Failed |
|---|---|---|
| Python | 378 | 0 |
| core | 384 | 0 |
| hadoop | 257 | 0 |
| entity-resolution | 181 | 0 |
| tests | 34 | 0 |

- **Marker:** markTestRun wrote `inputs-sha256=78ef76b6a6601c3628b4eb0189b1913ca54ae078c5fa048504268ed9732c6de5` over 352 files, equal to the agent's.

## Next

Re-review R-ER-B1-3 by code-reviewer.
