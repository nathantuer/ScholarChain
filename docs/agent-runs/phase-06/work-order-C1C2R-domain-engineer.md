# Work order C1C2R: domain-engineer, repairs after review R-C1C2

**Authority:** G6-0, and the orchestrator rulings O3 in `docs/agent-runs/phase-06/review-R-C1C2.md`. Read both, and your C1C2 work order. Offline only; writes only `modules/core/**`; you are the only editing agent running.

## Repairs (exactly the rulings)

1. **F1:** remove `edgeId` from `CrossCommunityEdge`. The record's key is (`windowLabel`, `communityA`, `communityB`, `policyVersion`), with A < B. Update the record, validator, frozen example, field set (the record was never accepted, so change it in place and note it in §11.12), and CONTRACTS.md §5.15, including the removal of the collision text.
2. **F2:** `pe1:` = `H(scholarchain/pe1; windowStartYear, windowEndYear, policyVersion, maxHops, sourceResearcherId, targetResearcherId, status, list(researcherIds))`. Update the Scala code, the Python vectors (regenerate them with the script), the frozen sample and §3.5. Validate that the record's `maxHops` equals the hashed value.
3. **F3 and F9:** `ss1:` = `H(scholarchain/ss1; subjectType, subjectId, windowStartYear, windowEndYear, templateVersion, textHash, list(sorted distinct evidenceIds))`.
   - textHash is always over the full `text`, and `text` always holds the full summary.
   - `textRef` is an optional pointer to a copy.
   - The validator recomputes the ID from the record.
   - Update the vectors, the sample and the docs.
   - Also add one vector that hashes raw text in Python (NFC) and checks it against Scala's textHash (F12).
4. **F4:** a core function `ResolvedWorkYear` (pure, in core):
   - input: a `ResolvedWork` plus a map from source work ID to (recordWorkId, year option);
   - output: the year option and a disagreement flag, per the ruling (members whose `recordWorkId` equals `resolvedWorkId` first, their smallest dated year; otherwise the smallest dated year of all members; otherwise undated);
   - add the integrity code `RESOLVED_WORK_YEAR_DISAGREEMENT`;
   - document it in §5.12 or a new subsection, and reference it from the D6-2 definition of works(r, w).
   - Tests: representative dated; representative undated but another member dated; all undated; disagreement.
5. **F5:** restore the hard v2 rule `M_r <= T_r`, and correct the §5.14 text.
6. **F6:** `PathEvidence.edgeIds` accepts only `ge1:` IDs.
7. **F7:** Neptune CSV: every vertex property header uses `(single)` cardinality (`name:String(single)`); an empty cell means the property is absent. Update the header constants and §6.8.
8. **F8:** do not change the D6-3 definition. Add the limit text to §5.14. Specify that a `DUPLICATE_SLOT_SPLIT_IDENTITY` violation's `entityIds` hold the researcher IDs and the mention IDs, and that `detail` names the source records and their `authorCount`.
9. **F10 to F13:**
   - make the BridgeMetric message match the check;
   - validate the v2 `componentId` and `communityId` as researcher IDs (`r1:` or `sr1:`);
   - add the text-hash vector (item 3);
   - correct the `private[validation]` wording in §11.12.

## Validation

- Run `sbt -batch "core/scalafmt; core/Test/scalafmt"`. Then run `sbt -batch "core/test" > <scratchpad>/c1c2r-test.log 2>&1; echo "sbt exit=$?"`, at most 3 times. Then run `sbt -batch "entityResolution/compile; hadoop/compile; sparkAnalytics/compile; tests/Test/compile"` once. Check with `ps` that no other sbt JVM is running before each sbt run.
- Run the Python vector script and report its exit status.
- Report `git diff --stat` for `modules/core`.

## Rules

As C1C2: no other module, no build files, no labels, no staging, no `pkill`, no `timeout`. Report guard blocks verbatim and never retry them; write Markdown with the Write and Edit tools (guard over-block B10). **Budget: 45 minutes, hard.** Report with the report contract.
