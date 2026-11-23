# Review R-C1C2 (code-reviewer, 2026-11-21): REQUEST-CHANGES

Summary by the orchestrator. The reviewer's full report is in the session transcript.

**Verdicts:** `pe1:` REQUEST-CHANGES; `ss1:` REQUEST-CHANGES; overall REQUEST-CHANGES.

**What passed:**
- ownership;
- hash-v1 encoding with new domain tags and no collision between kinds;
- input checks;
- the Python vectors (a real reimplementation, standard library only);
- the D6-2 and D6-3 text, word for word;
- the v2 hard rules, with the positional diagnostic not a rule;
- the §9.1 evolution (v1 codec, validator and field set kept);
- RunComplete (no timestamps, sorted, excludes itself, five kinds of mismatch);
- ResolutionLayout matches `ResolveRun.scala:94-162`, and discovery names `parentRunIds` (`ResolveRun.scala:1083`);
- ResolvedWork has the same fields, order and types as the ER record;
- TimeWindow, GraphLayout and the Parquet mapping;
- additivity as far as `git status` shows.

**Findings:**
1. **MAJOR:** `CrossCommunityEdge` reuses `ce1:` with community labels (researcher IDs), so it can collide with a `CoauthorEdge` ID. This breaks the guarantee that kinds never collide (§3.3), and it would be accepted as `COAUTHORED_WITH` evidence and in `PathEvidence.edgeIds`. The cause is the orchestrator's work-order wording.
2. **MAJOR (`pe1:`):** `maxHops` is not an input, so `NOT_FOUND_WITHIN_H` for H=3 and H=6 would share one ID.
3. **MAJOR (`ss1:`):** the relation between `text`, `textRef` and textHash is undefined. An excerpt with `textRef` would hash only the excerpt.
4. **MAJOR:** no core rule says which year a multi-source resolved work has. S1 and S2 could disagree, which would make windows inconsistent.
5. **MINOR:** v2 dropped `M_r <= T_r`, which follows from the D6-2 definitions.
6. **MINOR:** `PathEvidence.edgeIds` accepts both `ge1:` and `ce1:`.
7. **MINOR:** the Neptune CSV vertex property cardinality is not stated. The default `set` cardinality would accumulate values on reload.
8. **MINOR:** the D6-3 slot (resolved work, position) can flag different people when sources order authors differently.
9. **MINOR:** `ss1:` does not hash `evidenceIds`.
10. to 13. **NITs:** a message range, the `componentId`/`communityId` checks, `ss1` vectors that bypass textHash, and wording about `private[validation]`.

## Orchestrator rulings (O3, 2026-11-21)

These repair the orchestrator's own work-order wording, or the two formulas that are still pending review. No approved DP-4 or DP-6 decision changes.

- **F1:** drop `edgeId` from `CrossCommunityEdge` (a schema change to a record that was never accepted). The key is (`windowLabel`, `communityA`, `communityB`, `policyVersion`). No new ID kind.
- **F2:** add `maxHops` (an integer) to `pe1:` after `policyVersion`.
- **F3 and F9:** `text` always holds the full summary text, and textHash is over the full text. `textRef` is an optional pointer to a copy. Add the sorted, distinct `evidenceIds` list to `ss1:` as the last input. The long-text rule of README :2326 applies to S3 Vectors metadata, which Phase 7 and 8 handle through `textRef`.
- **F4:** add one core rule, `resolvedWorkYear`:
  - among the member source records whose `recordWorkId` equals the `resolvedWorkId`, the smallest dated year;
  - if none of them is dated, the smallest dated year among all members;
  - otherwise undated.
  - Members with different dated years give a counted diagnostic `RESOLVED_WORK_YEAR_DISAGREEMENT`.
  - Inputs: `ResolvedWork` plus the `MentionTeam` or `WorkRecord` year of each source work.
  - Every Phase 6 job uses it.
- **F5:** restore `M_r <= T_r` as a hard v2 rule. It follows from the definitions, since each term teamSize − 1 ≥ 0.
- **F6:** `PathEvidence.edgeIds` accepts `ge1:` only.
- **F7:** vertex property columns use `(single)` cardinality, as in `name:String(single)`. State that an empty cell means absent.
- **F8:** **keep the approved D6-3 definition unchanged.** Document the limit in §5.14 (author order that differs between sources can flag different people; a partner holding several positions counts once per group). The duplicated-slot violation record also carries the source records and their `authorCount`, so the evidence can be read. Reported to the human.
- **F10 to F13:** fix them.
