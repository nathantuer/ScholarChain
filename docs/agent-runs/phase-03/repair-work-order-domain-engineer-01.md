# Repair work order: domain-engineer, Phase 3 dispatch 06

**Owner:** domain-engineer. **Scope:** `modules/core/**` only. **Input:** `docs/agent-runs/phase-03/review-report-01.md` (code-reviewer, REQUEST-CHANGES), and the shared contract amendments A1 (S3a, snapshot labels) and A2 (normalized source record IDs) in `docs/agent-runs/phase-03/shared-contract.md`. Read both, and the code they cite, before changing anything. dataset-engineer repairs `datasets/**` in parallel against the same amendments. The contracts are not yet accepted, so changing frozen fixtures and IDs is allowed now. Document every change in CONTRACTS.md, and keep the "proposed, awaiting human sign-off" marking.

## Required repairs

1. **M1 (A2).** Define one normalized `sourceRecordId` form per source in CONTRACTS.md §2. Validation rejects a non-normalized `sourceRecordId` or `sourceRecordIds` entry with a clear message. The ID functions that hash source record IDs (am1, wf1, vnf1, inf1, tpf1, and any others) must not hash two forms of the same ID differently: normalize first, or reject. Choose one and document it. Add tests with URL-form and mixed-case inputs, for example `https://openalex.org/W…` versus `W…`, and DOI case.
2. **M2 and M3 (A1).** The snapshot label syntax becomes `^[A-Za-z0-9][A-Za-z0-9._-]*$`, with no `:`. Derived records use `run-<uuid>`, the UUID of `run1:<uuid>`. Update the validator, the path rendering in `ScholarChainConfig`, the samples and the frozen fixtures. Test that a rendered raw, curated or derived prefix contains no `:` in any segment, and that a label containing `:` is rejected.
3. **M4.**
   - `PairConsolidation.consolidate` must check each candidate with `Pairs.check`, so that a non-canonical pair or a self-pair is rejected. Report it as an error; never swap it or group it separately.
   - `toEdge` must check that the candidate years lie inside the window. Its output must pass the CoauthorEdge validator: assert that in tests.
   - Add tests for (B, A) input, self-pairs and out-of-window years.
4. **L6.** Make `StableIds.graphEdge` accept exactly the source-evidence forms that the GraphEdge validator accepts. For COAUTHORED_WITH, parse the `supportingWorkIds` property and check it against `jointPublicationCount` under the same rule as CoauthorEdge. Test both.
5. **L7.** Undated works. Do not drop them silently. Choose a minimal explicit rule, document it as needing human sign-off, and test it. For example: undated joint works are excluded from windowed edges, and the count of excluded undated works must be recorded, through a field or a RunManifest counter, so that the exclusion is visible.
6. **L8.** Make the additive-change policy consistent with the reader. Either any field addition bumps the schema version, or readers default a missing `Option` field to `None`, with a documented rule and a test. Pick one, and update CONTRACTS.md and the tests.
7. **L9.** In CONTRACTS.md §3.6, document where the sr1 rank-0 anchor (a DBLP person PID) may come from: DBLP person records, linked by the entity-resolution stage. A publication mention carries no PID. Document the stability consequence.
8. **N2.** Either commit the independent recomputation (for example a small script plus a test-vector file under `modules/core/src/test/resources/`, with a test that reads the vectors), or remove the claim from the test comment. Fix or remove the test that cannot fail (`ContractSuite.scala:93`).
9. **N4.** Decide whether evidence IDs for an undirected single-edge graph path depend on direction. Either canonicalize, or document why the order is meaningful. Test it.
10. **N5.** Make pair ordering and hashing agree for non-NFC input: compare NFC forms, or reject non-NFC IDs in validation. Test it with a non-ASCII pair.

## Verification

Run `sbt -batch core/scalafmtAll`, then `sbt -batch check`. Paste the exit code, the per-suite counts, the total (run, passed, failed, skipped) and the `markTestRun` line. dataset-engineer may be running sbt or writing `datasets/**`: if you hit "Address already in use", "server is already booting" or "inputs changed", wait and rerun once, and report it. The orchestrator reruns everything itself (§8.2). Do not stage, commit or push.

## Report

Use the report contract (`docs/agents.md` §7), with one line per finding ID: fixed, or not fixed with the reason. List every changed stable-ID formula or fixture, and every item that now needs human sign-off.
