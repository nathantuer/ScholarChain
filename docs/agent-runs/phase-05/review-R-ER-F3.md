# Review R-ER-F3 (code-reviewer, read-only), 2026-11-19

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: APPROVE.** 0 BLOCKER, 0 MAJOR, 0 MINOR, 2 NIT, 2 INFO. None blocks Phase 5.

The reviewer relied on the orchestrator's check: exit 0 including scalafmt, ER 589, marker `6447ba8a…79f8`.

## Verified (PASS)

1. **The selection is preserved by construction.**
   - Only the fill quota depends on the target (`ReviewQueue.scala:132-143`). The quota picks take no target (`:386-389`). Fill is a hash-ordered prefix (`:391-395`). `Version` is unchanged, and the hashes still read it.
   - The new subset test is meaningful: 6 synthetic worlds, the legacy result equals the new code at 300, every field matches, and every added item is fill with a higher hash (`ReviewQueueSuite.scala:107-152`).
2. **t300 versus t360, inspected directly.**
   - All 300 IDs are present and exactly 60 are new; spot-checked lines and rows are byte-identical.
   - Cell deltas are +2, +10 and +48, matching the owner.
   - The t360 manifest shows target 360 and a 111/249 split, with the same inputs as t300 and no warnings.
   - The t360 labeler files are blinded, and the template is blank.
3. **P3 privacy.** The repository holds only `LABELING.md` under `gold-set/queue`. §15.4, §15.8 and LABELING.md agree with H22 and H8. The §15.8 hashes match both manifests.
4. **The F-2 stale statements** are all rewritten, and the real-run facts match the ER-F2 evidence.
5. **Scope.** Only the 5 files changed, with no labels, and the leakage tests are intact.
6. **Whether a REJECTED decision lay between merged clusters** cannot be determined from the readable files. It needs the gz parts.

## NIT and INFO (block Phase 5: no)

- **N-1.** `LegacySelection` reuses the production hash and classification helpers. The version pin and the real-data identity of the t300 items cover this.
- **N-2.** ER.md:2128, :2206 and LABELING.md:9 write the absolute private path, which contains the OS username, into committed docs. A placeholder would be more portable.
- **I-1.** The reviewer could not check the gz-based pair-fallback counts. The item half (0 of 360 and 0 of 300 with a source-record count other than 2) is verified.
- **I-2.** ER.md:2086-2088 says ER-E2aR2 "touches no `Target`". It is historically scoped but could be misread.

## Human questions

- **HQ1:** confirm the target of 360 and keeping `er-review-queue-v1` (the sealed `target` identifies the size).
- **HQ2:** the absolute private path in committed docs, or a placeholder?
- **HQ3:** if it matters for B5, route a read-only count of REJECTED decisions between merged clusters over the gz outputs.
