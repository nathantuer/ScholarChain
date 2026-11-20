# Work order ER-E1R2: entity-resolution-engineer, follow-up to R-ER-E1-2

**Status: approved by the human, H17 (2026-11-18), under §8.3,** after the ER-E1R overrun. Dispatched 2026-11-18.

**Authority:** H17, the review and repair process (H15), the H16 pattern, and O21 and O22 (interim). Owner: entity-resolution-engineer, the only editing agent running.

**Required scope (H17):** MINOR-A, MINOR-B, MINOR-C, the listed documentation corrections, and the associated tests. The NITs (item 5) are optional and come only after those. Keep every existing safety and gold-label protection.

**Scope:**
- the R-ER-E1-2 code findings (MINOR-A, B, C and NIT a–g);
- the listed documentation fixes to `LABELING.md` and ER.md §15.

Files:
- `review/*.scala`
- `ReviewQueueSuite.scala`
- the synthetic fixtures
- `LABELING.md`
- ER.md §15

**No labels are created. Never write any `gold-set/labels/` path. No real queue.** No change to core, Pipeline, Clusters, the formulas, or the template and schema resources; no network, AWS or dependency.

## Rules (H17)

- **Budget:** 30 minutes of editing, hard. Stop editing at the limit.
  - Run `date` at the start and after every 3 edits.
  - Run `sbt -batch "entityResolution/test"` at most twice. Do NOT run the full check.
  - Report immediately after the tests pass.
- **Writes:** the Edit and Write tools only; no Bash file writes.
  - **Tests use temporary directories only, including for relative-path cases.**
- **Off limits:**
  - no globs, `.*` words or the marker path in Bash text;
  - no staging or committing;
  - no `pkill`, and no `timeout` wrapper.
  - Report guard blocks verbatim.
- **Tool note:** the Edit and Write tools decode a typed backslash-u escape into the literal character. Use a code-point helper and hex spelling.

## Items (priority order)

1. **MINOR-C:** rewrite the relative-path refusal tests so that nothing can ever be created outside a temporary directory. Test `safeOutput` alone, which writes nothing, or resolve against a temporary base.
2. **Documentation (required before any labeling):** apply every item in the "Documentation fixes required" list of `review-R-ER-E1-2.md`, for both `LABELING.md` and ER.md §15. Keep the preprint rule marked PROPOSED.
3. **MINOR-A (O22 Q1):**
   - move `candidateId` and `candidateSourceRecordIds` to `sealed/`;
   - update the tests (no `candidateId` in any `labeler/` file);
   - document the residual risk.
4. **MINOR-B (O22 Q2):** exit 1 when there are zero candidates, or when decisions exist but none join. Test it.
5. **NITs:**
   - **a:** exercise the "no part file" branch;
   - **b:** catch `toRealPath` failures and map them to exit 3;
   - **c:** a symlink-to-`labels` test inside a temporary directory;
   - **d:** drop the pre-move delete, and document or clean up leftover temporary directories;
   - **e:** hash and parse the same bytes;
   - **f:** apply the ASCII check to the absolute normalized path;
   - **g:** take the team size from `authorCount` where present.

## Report

The §7 report contract, plus a finding-by-finding table with test names, the `entityResolution/test` result line, and the timing.
