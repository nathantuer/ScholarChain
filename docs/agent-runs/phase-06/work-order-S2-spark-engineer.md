# Work order S2: spark-engineer, jobs 2 and 3 (weighted coauthorship graph and collaboration statistics)

**Authority:** G6-0, DP-6 (D6-2, D6-3, D6-4, §4.4). **Common rules:** `docs/agent-runs/phase-06/spark-common-rules.md` (binding). Depends on S1 (reviewed).

**Budget: 120 minutes, hard.**

## Part 0: carry-over from review R-S1-2 (do first)

Read `docs/agent-runs/phase-06/review-R-S1-2.md`.
- **R2-1:** replace the two runtime `compareUtf8` expectations in `CanonicalGraphJobSuite` (about :186 and :280-281) with literals.
- **R2-2:** add tests that make `OUTPUT_RECORD_INVALID`, `nodes.<type>.invalid` and `edges.<type>.invalid`, `authorMentions.duplicateIds` and a `works.undated` count above 0 fire, with literal expectations (hand-built rows).
- **R2-3:** the orchestrator records the S1R real-data rerun in the ledger. Update SPARK.md §9 from the S5 run later; for now, mark §9 as "S1 run; superseded by S5".
- **R2-4:** state in SPARK.md that the listener queue can drop events (`spark.scheduler.listenerbus.eventqueue.capacity`), or record Spark's dropped-event count.
- **R2-5:**
  - (a) a GraphRun-level test for the F8 call site;
  - (b) assert the failure message in the exit-1 tests;
  - (c) document the concurrent same-ID run limit;
  - (d) document the inner-join limit of the team-size check;
  - (e) use `spark.sparkContext.hadoopConfiguration` for `stages.json` and publication where available, or document why not.

## Job 2: temporal weighted coauthorship graph (README :1272-1278)

- **Input:** `mention-pair-candidates`, joined to entity-resolution `authorships` on each mention (researcher and resolved work); `mention-authorships` for years; the windows.
- **Steps:**
  - map each pair to (researcherOf(mentionA), researcherOf(mentionB), resolvedWorkId, year);
  - drop self-pairs (count them);
  - canonical order (core `Pairs`);
  - group by window and pair, and aggregate exactly as core `PairConsolidation` does: distinct dated work IDs, minimum and maximum year, undated works separated and counted (§4.4).
  - Note: the pair's year is the resolved work's year from core `ResolvedWorkYear`, the same table job 1 uses (R-C1C2 F4). Never use the source-work year directly.
- **Edge records:**
  - core `CoauthorEdge` (`ce1:`, `maxListedWorks` 20, `supportingWorksRef` when truncated: a stable `file:` or `s3:` pointer to a supporting-works table written by this job);
  - the `COAUTHORED_WITH` graph edge (`ge1:`) with the §5.2 properties, plus `windowLabel` and `ambiguousWorkCount` (D6-3, `CONTRACTS.md`).
  - Both pass the core validators.
- **Windows:** every comparison window, the headline window and the optional query window, all keyed by `windowLabel` in one pass (no loop of full recomputations), unless SPARK.md justifies otherwise.
- **Integrity and diagnostics:**
  - `DUPLICATE_SLOT_SPLIT_IDENTITY`: one violation per (resolved work, position) held by two or more researchers. Expected on the sample: 108 slots.
  - Test that no researcher pair sharing a slot becomes an edge only through that slot.

## Job 3: collaboration breadth and team size (README :1280-1289)

- **Definitions:** exactly as `CONTRACTS.md` (D6-2), per researcher and window: P_r, C_r, T_r, A_r, M_r with `maxTeamWorkIds`, and W_r.
  - teamSize = the maximum `authorCount` over the resolved work's source records.
- **Output:** core `ResearcherMetrics` v2:
  - `ambiguousCoauthorLinks` per the D6-3 definition (expected total on the sample: 412 links over 265 researchers in the headline window, measured by the orchestrator's script `slot_analysis.py`; report the value obtained and explain any difference);
  - `identityStatus` from job 1;
  - `componentId`, community, bridge and coreness fields are filled by later jobs. Write job 3's partial metrics to an intermediate table, and assemble the final `ResearcherMetrics` v2 after jobs 4 to 8 (S4 or S5). Document this in SPARK.md.
- **Counted diagnostic, not a failure:** researchers with `W_r - ambiguousCoauthorLinks > T_r` (`WEIGHTED_DEGREE_EXCEEDS_POSITIONAL`).
- **Hard invariants, checked by the validator:** C_r ≤ W_r, A_r ≤ M_r, P_r ≥ 1.

## Tests (hand-checkable, README :1343)

- **Known graph:**
  - 4 works: a 3-author work (A, B, C) in 2016; a 2-author work (A, B) in 2017; a 4-author work (A, D, E, F) in 2021, where one author position is unresolved, which `authorCount` shows; an undated work (B, C).
  - Expected per window:
    - edges A–B weight 2 (2016–2017), A–C 1, B–C 1 (the undated work excluded and counted), A–D, A–E, D–E 1 in 2021;
    - P_A, C_A, T_A, A_A, M_A with its works, W_A, all written out.
- **Duplicate pairs across sources:** the same work in DBLP and OpenAlex with the same resolved researchers gives weight 1, not 2.
- **Self-pair** from identity resolution: dropped and counted.
- **Duplicated slot:** the fixture from the readiness clarification: X split into X and X′ in one source. Expected: edges Y–X and Y–X′ each with weight 1; no X–X′ edge; `ambiguousCoauthorLinks(Y)` = 1; one violation; team size = `authorCount`.
- **Windows:** the boundary years 2015, 2016, 2020 and 2021 fall in the right windows; a work outside every comparison window appears only in the headline window.
- **Truncation:** an edge with more than 20 works has `workIdsComplete` false and a valid pointer.
- **Partition independence:** identical outputs with 2 and 8 partitions.

## Report

The common report, plus the counts on the synthetic end-to-end tree.
