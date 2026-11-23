# Work order C1C2R5: domain-engineer, NITs from review R-C1C2R4

**Edits:** `modules/core/**` only. **Budget: 30 minutes, hard.** Read `review-R-C1C2R4.md` first.

1. **`GraphValidators.scala:528`:** enter the overlap-bounds check only when both sizes are finite, whole and ≥ 1. Add a literal test: `fromValue = Infinity`, `toValue = 3`, `overlap = 0.25` must give exactly the finite-value error, and no bounds error.
2. **`GraphContracts.scala:39-45`:** give `TemporalMembership.jaccard` a `researcherId` parameter. Return `Left` when either set lacks the researcher, and add tests. Update the scaladoc and the CONTRACTS.md text if it mentions the signature. No other code uses this function yet.
3. **`Phase6ContractSuite.scala:524-525, :709`:** assert the two rejections literally, with the complete error vector.
4. **`CONTRACTS.md:2353`:** append "(since signed off; C1C2R4)" to the historical C2-12 row.
5. **`StableIds.scala:721`:** the comment must say that a community is named by its smallest member (ruling O12; CONTRACTS.md community ID definition). Comment only.

Run `sbt -batch "core/test"`. Before running it, check with `ps` that no other sbt JVM is running. The orchestrator runs the full check.

## Report

The common report contract.
