# Decision request DR6-1: temporal membership measures (job 9)

**Status: open, waiting for the human.** Raised by the orchestrator on 2026-11-21, from the S5 hand-back (spark-engineer, STATUS BLOCKED-ON domain-engineer).

## The issue

README :1315-1318 (job 9) asks for changes in "distinct coauthors, team sizes, component membership, community membership, and bridge behavior".

The core record `TemporalChange` (CONTRACTS.md §5.15, approved 2026-11-21 under G6-0 DP-4/DP-6) carries `metric: CollaborationMetric`.
- `CollaborationMetric` is a committed Phase 3 enum (`modules/core/src/main/scala/scholarchain/core/model/Enums.scala`).
- It has no value for component size, community size, membership overlap (Jaccard) or communities connected.
- The §5.15 validator rejects `COMPONENT_ID` and `COMMUNITY_ID`.
- CONTRACTS.md §5.13 says temporal comparisons use "the researcher measures of `TemporalChange` and documented membership overlap", but no record holds the overlap.

What S5 delivered for job 9: `TemporalChange` rows for every measure core allows (P, C, T, A, M, W, `BRIDGE_SCORE` as the participation coefficient, and coreness), between consecutive comparison windows, each with a comparability note. **Missing:** component size, community Jaccard overlap, community size change, communities connected, and the hand-computed Jaccard test.

Under G6-0 the orchestrator does not change an approved contract without your approval, so nothing has been changed.

## Options

**A. A new additive Phase 6 record (recommended).**
- `TemporalMembershipChange` in §5.15, with fields `researcherId`, `fromWindow`, `toWindow`, `measure`, `fromValue`, `toValue`, `delta` and `comparabilityNote`.
- `measure` is a new `GraphEnums` enum with the values `COMPONENT_SIZE`, `COMMUNITY_SIZE`, `COMMUNITY_MEMBERSHIP_JACCARD` and `COMMUNITIES_CONNECTED`.
- Plus a `GraphLayout` family, the Parquet mapping, a frozen example and a validator.
- The Phase 3 `CollaborationMetric` and the approved `TemporalChange` stay as they are.
- Work orders: domain-engineer (core), a review, spark-engineer (job 9 completion and the Jaccard test), a review, and the check.
- Estimated effort: two short work orders.

**B. Extend `CollaborationMetric`** with the four values and relax the §5.15 validator.
- This changes a committed Phase 3 enum that the runtime (Phase 9) also uses.
- Not recommended.

**C. Accept a documented deviation.**
- Membership changes appear only in the summaries and documentation; no table is added.
- Job 9 does not fully meet README :1316.

## Requested from you

Choose A, B or C. With A or B, the orchestrator dispatches the work orders in the next session.
