# Re-review R-ER-F1-2 (code-reviewer, read-only), 2026-11-18

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: APPROVE.** 0 BLOCKER, 0 MAJOR, 0 MINOR, 2 NIT (non-blocking).

The reviewer relied on the orchestrator's check: exit 0, ER 587, marker `673ac276…5f01` over 389 files.

## Verified

- **MAJOR-1 is fixed at both levels.**
  - `k1Hit` uses `ExactPolicy.groupKeyOf`, which builds the same key that `ConflictGroups.detect` builds (`ExactPolicy.scala:93-94, 261`; `CuratedLayout.scala:275`).
  - The namespace keys (doi, arxiv, openalex W, orcid, openalex A) and the normalized values match. The merge and the pairwise exact path now agree.
  - A work merge requires no K1 hit (`SharedIdMerge.scala:118, 259, 296`), and so does a researcher anchor (`:349-367`).
  - A stored CONFLICT decision, or a refused work edge, blocks the merge (`:155-216`). REJECTED does not; that is open as Q5.
  - The K1 report is passed through, not recomputed (`Clusters.scala:566-573, 615-622`). No other merge path exists.
  - The tests would fail without the fix (`SharedIdMergeSuite.scala:83-234`), and they include positive controls.
- **The MINOR-2 and MINOR-3 tests are meaningful.** The whole-component test would fail under a partial merge.
- **NIT-4:** an explicit fail-closed check runs before `write`, so no run directory is created. NITs 5–7 are done.
- **No regression:** `idOf`, the pairwise decisions, merge provenance and deterministic ordering are unchanged. No scoring, eval, queue or core change was made.

## NITs (block Phase 5: no)

- **NIT-A.** An unverified researcher collision records `causes` empty (`SharedIdMerge.scala:361-366`). The cluster IDs and the group code are still present.
- **NIT-B.** The NIT-4 wiring is tested only alongside an ID collision; a case with a non-empty `unmergeable` and no remaining collision is untested. It may not be reachable.

## Human questions (open; for the labeling and policy package)

R-ER-F1 Q1–Q4 and Q5 (should a REJECTED decision block a merge?).
