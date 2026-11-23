# Review R-C1C2R4 (code-reviewer, 2026-11-21): APPROVE (4 NIT, 1 observation)

Summary by the orchestrator.

**Verified:**
- **Additivity:** `TemporalChange`, `CollaborationMetric` and every stable-ID formula are unchanged.
- **The enum and record**, and the exact semantics of the four measures.
- **The validator:** every rule has its own literal test. The agent's three extra rules are correct and consistent with Spark: both values null is a defect, sizes are whole numbers, and the overlap bounds 1/(a+b−1) ≤ J ≤ min/max were proven.
- **The frozen example**, checked by hand (overlap 0.25).
- **The layout and the §6.7 nullability.**
- **The sign-off wording** in every place, and the R-S5 #8 NITs.

## NITs (domain-engineer)

1. `GraphValidators.scala:528`: an infinite or non-whole size of at least 1 still enters the bounds check, so the row gets a duplicate error. Guard the check with finite, whole and ≥ 1, and add a test.
2. `GraphContracts.scala:39-45`: the `jaccard` scaladoc says both sets hold the researcher, but the function does not check it. Either add a researcher parameter that is checked, or state it as a precondition.
3. `Phase6ContractSuite.scala:524-525, :709`: two rejections are asserted by prefix, not literally.
4. `CONTRACTS.md:2353`: the historical C2-12 row; append "(since signed off; C1C2R4)".

**Observation:** `StableIds.scala:721` still says "a community is named by its final label", which has been stale since O12 (the community is named by its smallest member).

## Orchestrator ruling O21

- NITs 1 to 4 and the observation go to **C1C2R5** (domain-engineer). It runs right after D1, before S6, so that the Spark Jaccard test can use the checked reference.
- The reviewer's downstream points go into S6 Part A:
  - the Jaccard sizes must be consistent with the member sets;
  - the comparability note must change;
  - membership rows must cite record IDs in their provenance.
