# Work order C1C2R3: domain-engineer, deferred contract text items

**Authority:** G6-0; orchestrator ruling O13 (`docs/agent-runs/phase-06/review-R-S4.md`); deferred items from `review-R-S1.md` (F4, NIT 10) and `review-R-S1-2.md` (the `validateRoot` observation). Offline; writes only `modules/core/**`; you are the only editing agent running. **Budget: 30 minutes, hard.**

## Items

1. **`communityId` (R-S4 F2, O12).** In §5.15 and the `CommunityMembership` scaladoc and validator text, define `communityId` as the smallest member researcher ID (byte-wise) of the community. A community is a connected part of a final-label group (method `lpa-weighted-sync-selfvote-v1`, ruling O12). Remove "= the final label". The validator already requires a researcher ID; if cheap, also require `communityId <= researcherId` byte-wise, as for `componentId`. Note it in §11.12.
2. **Parquet nullability (R-S1 F4).** In §6.7, say that non-`Option` fields are required **in content**: validated non-null by the core validator before writing. The Spark Parquet writer marks every column nullable in the physical schema, so readers must not rely on the physical nullability flag. Text only.
3. **Reviewed status of `pe1:` and `ss1:` (R-S1 NIT 10).** Change "proposed, pending independent review (G6-0)" to "approved by independent review R-C1C2-2 (2026-11-21) under G6-0; human stable-ID sign-off still to be recorded at the Phase 6 gate". Apply this in the CONTRACTS header, §3.5, §10.3 and the `StableIds` scaladocs. No formula change.
4. **Percent-encoded segments (R-S1-2 observation).** `CuratedLayout.validateRoot` must also reject a root whose path contains `%` (percent-encoding), so `%2E%2E` cannot hide a `..` segment. Add a test. The other layout validators reuse `validateRoot`; confirm that in the report.

## Validation

Run `sbt -batch "core/scalafmt; core/Test/scalafmt"`, then `sbt -batch "core/test"` (at most twice), then `sbt -batch "entityResolution/compile; sparkAnalytics/compile; tests/Test/compile"`. Check with `ps` that no other sbt JVM is running before each sbt run; never chain an sbt command after a `ps` check that found one.

## Rules

As C1C2. Report guard blocks verbatim and never retry them; write Markdown with the Write and Edit tools. Report with the report contract.
