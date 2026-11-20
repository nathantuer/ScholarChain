# Work order ER-B2R: entity-resolution-engineer, repair of review R-ER-B2

**Authority:** the human-approved Phase 5 review and repair process (`prompt.md`; H15). The interim answers are in O10. Owner: entity-resolution-engineer, the only editing agent running.

**Scope:** only the R-ER-B2 findings (`review-R-ER-B2.md`), as O10 resolves them. **No change to policy, features or decisions:** the part file must keep sha256 `163912044e0aeb5c569e301de913fe59181f56397939b357ebe38d28d6ffd5c3` on HP5 run A.

## Rules

- **Budget: 45 minutes wall-clock, hard. Stop at the limit rather than overrun.**
  - Run `date` at the start and after every 3 edits.
  - **At 25 minutes, stop editing** and start the final check.
  - Run `sbt -batch "entityResolution/test"` after item 2, and again after item 5.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only. Never write any `gold-set/labels/` path. Make no Bash file writes.
- **Off limits:** no network, no AWS, no new dependency. Do not stage, commit or push. No stray sbt commands. Report guard blocks verbatim and never retry them. Keep Markdown and glob words (`*`, `.*`) out of Bash command text.
- **Scratchpad:** `<scratchpad>`. Run outputs go only there.
- If the harness moves the final check to the background, wait for its completion notice, then read the log result and the markTestRun hash and report immediately.

## Items (priority order)

1. **MAJOR-1 (O10 P1):** the manifest `inputs` list every complete selected-run directory of every record type `CuratedIndex.load` reads.
   - Take them from one shared list used by both the runner and `CuratedIndex`, so the two cannot drift.
   - Update `provenance.sourceRecordIds` and `upstreamSnapshots` to match.
   - Fix the test that locked the defect in, and update ER.md.
2. **MINOR-3 (O10 P3):** a selected-run directory without `_SUCCESS`, for any read record type, makes the run fail with exit 1 and an `error:` message.
   - Add to summary.json: blank lines, `duplicateCandidates`, the `differingDuplicates` per record type, and `skippedDirectories`.
   - Test both.
3. **MINOR-2:** wrap load, walk and directory creation so that every I/O failure gives exit 1 with an `error:` message and leaves no temporary directory behind.
   - Test a corrupt (truncated) gzip part.
   - Test an invalid input line.
4. **MINOR-1 (O10 P2):** `startedAt` is the real wall-clock start.
   - Inject the clock, so tests can fix it.
   - Document that `run-manifest.json` is root- and time-dependent while every other file is byte-identical.
5. **MINOR-4 (O10 P6):** set the run directory to mode 755 after the rename, and document it.
6. **MINOR-5:**
   - assert `err2` on the missing-candidates test;
   - test partial-write cleanup;
   - make the "no temp" check catch empty directories.
7. **NIT-1..7:**
   - **NIT-1:** take the path with `find`.
   - **NIT-2:** check the record-type segment, not a URI substring.
   - **NIT-3:** document the `_tmp-run=` leftovers and the time-of-check gap.
   - **NIT-4:** ER.md §5.1 says "in another namespace".
   - **NIT-5:** ER.md:17 names every `er-pipeline-v1` line.
   - **NIT-6:** document the conflict-groups.json fields; write `level` as a declared wire value (keep the current spelling if possible); add the run ID.
   - **NIT-7:** document `CodeVersion` as a literal pending P8.
   - Record P4, P5 and P7–P10 as open points in ER.md.

## Validate

1. `sbt -batch "entityResolution/test"`.
2. Re-run `ResolveRun` twice on HP5 run A, with new output roots `<scratchpad>/p5-er-run-c` and `<scratchpad>/p5-er-run-d` and the same arguments as ER-B2 (see ER.md §11).
   - Report the part-file sha256, which must be unchanged: `16391204…d5c3`.
   - Report a `cmp` of every file across C and D, and the new `inputs` list.
3. The full check, once:

   ```
   sbt -batch check > <scratchpad>/er-b2r-check.log 2>&1; echo "sbt exit=$?"
   ```

   Use the Bash timeout of 600000 ms.

## Report

The §7 report contract, plus:
- the item table with test names;
- the real-run comparison;
- the test counts;
- the check result.
