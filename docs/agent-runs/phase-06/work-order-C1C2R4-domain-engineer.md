# Work order C1C2R4: domain-engineer, DR6-1 option A (temporal membership record)

**Authority:** the human's decision DR6-1 option A, 2026-11-21 (`decision-register.md`, "Human decisions, round 2").
**Edits:** `modules/core/**` only. **Budget: 75 minutes, hard.**

Read first:
- `decision-request-DR6-1-temporal-membership.md`
- `review-R-FINAL-06.md` (findings 1 and 2)
- `review-R-S5.md` (finding 8)
- CONTRACTS.md §5.13, §5.15, §6.6 and §6.7
- the existing `TemporalChange` record, its validator, its frozen example and its tests

## The change (additive; nothing existing changes meaning)

1. **New enum** in `model/GraphEnums.scala`: `TemporalMembershipMeasure`, with wire values `COMPONENT_SIZE`, `COMMUNITY_SIZE`, `COMMUNITY_MEMBERSHIP_JACCARD`, `COMMUNITIES_CONNECTED`. Same codec pattern as the other Phase 6 enums.
2. **New record** `TemporalMembershipChange`, schema version 1, in §5.15. Fields:
   - `researcherId`, `fromWindow`, `toWindow`, `measure: TemporalMembershipMeasure`;
   - `fromValue`, `toValue`, `delta` (all `Option[Double]`);
   - `overlap: Option[Double]`;
   - `comparabilityNote`;
   - plus the provenance and schema fields used by the other §5.15 records.

   **Semantics (state them exactly in CONTRACTS.md):**
   - `COMPONENT_SIZE`: the size of the researcher's connected component in each window. `fromValue` or `toValue` is null when the researcher is absent from that window. `delta` = to − from when both are set. `overlap` is null.
   - `COMMUNITY_SIZE`: the same, for the researcher's community (after the connected split).
   - `COMMUNITIES_CONNECTED`: the same, for the bridge measure "communities connected" (the number of distinct other communities directly connected).
   - `COMMUNITY_MEMBERSHIP_JACCARD`:
     - `overlap` = |A ∩ B| / |A ∪ B|, where A is the set of researcher IDs in the researcher's community in `fromWindow` and B the set in `toWindow`. It is set only when the researcher is present in both windows; otherwise it is null.
     - `fromValue` and `toValue` are the sizes |A| and |B| (null when absent), and `delta` follows the general rule.
     - State that community IDs are never compared, only member sets.
3. **Validator** in `GraphValidators`, with rules for:
   - windows that differ;
   - a known measure;
   - `overlap` in [0, 1] and set only for the Jaccard measure;
   - `overlap` null unless both sides are present;
   - sizes ≥ 1 when set, and `COMMUNITIES_CONNECTED` ≥ 0;
   - `delta` consistency;
   - a non-empty note.
4. **Layout** under `GraphLayout`: a new family type, for example `metrics/type=temporal-membership/window=<toWindow>`, consistent with how `temporal` is placed.
5. **§6.7:** add its Parquet mapping, with nullability.
6. **A frozen example**, a `field-sets.json` entry, round-trip and contract tests, and validator tests that make every rejection fire (literal expectations).
7. **Fix the CONTRACTS.md §5.13 text** "documented membership overlap" (R-FINAL finding 2) so that it names `TemporalMembershipChange`. Update §1 and §11.12 (the C2 inventory and the change log) as the document's conventions require.
8. **R-S5 finding 8 (NIT):**
   - remove the stale "proposed, pending independent review" wording in the test comments: `Phase6LayoutSuite.scala:12` and :326, `PreResolutionSuite.scala:108`, `StableIdVectorSuite.scala:24`;
   - add the encoded-segment rule to the `validateRoot` scaladoc (`CuratedLayout.scala:110-115`).
9. **Stable-ID status:** the human signed off `pe1:` and `ss1:` on 2026-11-21. Update the status wording in CONTRACTS.md (the header, §10.3) and in the `StableIds` scaladocs from "human stable-ID sign-off still to be recorded" to "signed off by the human on 2026-11-21 (Phase 6 decision register, round 2)". Do not change any formula.

## Checks

Run `sbt -batch "core/test"` and a downstream compile (`sbt -batch "Test/compile"`). The orchestrator runs the full `sbt -batch check`. Before each sbt run, check with `ps` that no other sbt JVM is running.

## Report

The common report contract, with the exact commands and test counts.
