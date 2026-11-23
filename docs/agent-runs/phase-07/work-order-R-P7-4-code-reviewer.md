# Work order R-P7-4: code-reviewer, focused re-review of repair-04

Read-only. Budget: 30 minutes. Return a verdict (APPROVE, REQUEST-CHANGES or BLOCKED-ON) with
findings ranked BLOCKER, MAJOR, MINOR, NIT, each with `file:line` evidence.

Inputs: your earlier review `review-R-P7-3.md`; the repair order
`work-order-repair-04-storage-engineer.md`; the agent's report `repair-04.md` (claims to verify).

Files changed by repair-04 (all under `modules/storage/`):
`src/main/scala/scholarchain/storage/load/EntityLinkLoader.scala`,
`src/main/scala/scholarchain/storage/load/LoadSupport.scala` (`LoadBook.finish(sortRejected)`,
`LoadBook.sortedRejected`), `src/main/scala/scholarchain/storage/graph/NeptuneFileSets.scala`
(comment only), `src/test/scala/scholarchain/storage/load/EntityLinkLoaderSuite.scala`, `STORAGE.md`
(§3.9, §4.2, §15.2).

Check:

1. Each of MINOR-1, MINOR-2 (documentation only, behaviour unchanged), MINOR-3, NIT-1, NIT-2,
   NIT-3, NIT-5 is fixed as claimed, with tests where behaviour changed.
2. The shared `LoadSupport` change leaves the Neptune, metric-cache and vector loaders' behaviour
   and report order unchanged (opt-in default false).
3. `NeptuneFileSets.scala` change is comment only (H7-1 option A: still no author-mention or
   `RESOLVES_TO` file set accepted).
4. `ORCID_NOT_NORMALIZED`: valid issue code; detail never echoes the ORCID; cannot reject the
   normalized ORCIDs Phase 6 writes.
5. The removal of the item-level `DUPLICATE_KEY_CONFLICT` branch is safe (truly unreachable), and
   differing duplicates are still rejected where the work order item 4 requires.
6. No new defect introduced. NIT-4, NIT-6, NIT-7 were deliberately left open.

The orchestrator's `sbt -batch check` after repair-04: exit 0; projects 257, 486, 654, 457
(4 ignored), 147 (1 ignored), 44 passed, 0 failed (2,045);
`inputs-sha256=a5f21b1c2595dc454e1ef248237c6e6ea93b7cde1af1e613e47e63b21727513b` over 563 files.
