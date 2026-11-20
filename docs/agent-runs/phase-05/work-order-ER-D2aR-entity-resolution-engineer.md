# Work order ER-D2aR: entity-resolution-engineer, repair of review R-ER-D2a

**Authority:** the review and repair process (H15), the H16 pattern, and O17 (the interim answers). Owner: entity-resolution-engineer, the only editing agent running.

**Scope:** only the R-ER-D2a findings, in the ER-D2a files:
- `AdjudicationRun.scala`
- `Adjudication.scala`
- `AdjudicatorSuite.scala`
- `AdjudicationSuite.scala`
- ER.md §14

**Off limits:**
- no ResolveRun wiring;
- no change to the template or schema resources, core, Pipeline or Clusters;
- no network, AWS, live implementation or dependency.

## Rules (H16 pattern)

- **Budget: 40 minutes of editing, hard. Stop editing at the limit.**
  - Run `date` at the start and after every 3 edits.
  - If an item is unfinished, report it as not done.
- **Validation:**
  - Run only `sbt -batch "entityResolution/test" > <scratchpad>/er-d2ar-test.log 2>&1; echo "sbt exit=$?"`, at most twice.
  - **Do NOT run the full check.**
  - Report as soon as the tests pass.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only.
  - Never write any `gold-set/labels/` path.
  - Make no Bash file writes.
  - Tests use temporary directories only.
- **Off limits:**
  - no staging or committing;
  - no `pkill`, and no `timeout` wrapper.
  - Report guard blocks verbatim and never retry them.
- **Tool note:** the Edit and Write tools decode a typed backslash-u escape into the literal character. Use a code-point helper and hex spelling.
- **Scratchpad:** `<scratchpad>`.

## Items (priority order)

1. **MAJOR-1 (O17):** an exclusive per-store-directory lock file (atomic `CREATE_NEW`), held around every read-modify-write in `append`, `record` and `persist`, and released in `finally`.
   - An existing lock fails closed with a clear manual-recovery message. Never break it automatically.
   - Document the single-writer rule and the recovery in ER.md §14.6. The same section covers the N4 first-write-crash recovery.
   - Tests:
     - a held lock makes a second writer fail without changing the store;
     - the lock is released after both success and failure;
     - a leftover lock fails closed.
2. **MINOR-2 (O17 Q1):**
   - cache entries record `adjudicatorKind` (`live|fake`);
   - only a live adjudicator's responses are recorded in the cache, and a fake's never are;
   - Replay serves only `live` entries.

   Bump the cache schema label, for example `er-adjudication-cache-v2`, since nothing is released. Test that fake output is never replayable.
3. **MINOR-3 (O17 Q2):** a prior that carries any fallback code is not sendable within a run (`baseIneligibility`). Test it.
4. **MINOR-4 (O17 Q4):** sticky exhaustion: after the first budget refusal, every remaining pair is `LLM_BUDGET_EXHAUSTED`. Test the token case and the retry-at-exhaustion case (N8).
5. **MINOR-1:** count replay hits, in `cacheHits` or a `replayed` counter. Update the summary invariant and test it.
6. **MINOR-5:**
   - document `BudgetGuard` as single-threaded;
   - stop a CacheMiss or Disabled result from a billable adjudicator leaking a slot or a call;
   - cap the charged output at the response limit, or treat an overlong response as invalid.

   Test each.
7. **MINOR-6:** test a fully resealed INVALID→VALID entry (it must not replay as valid) and two VALID entries for one key (it must fail closed).
8. **NITs:**
   - **N1:** make the replay-miss assertion meaningful.
   - **N2:** validate the manifest format: the key set, canonical form, and `entriesSha256` as 64 lowercase hex characters, checked before any path use.
   - **N5:** `verify` checks the `@promptVersion` suffix and the reason-code subset.
   - **N3, N6, N7:** document them in ER.md as known limits.

## Report

The §7 report contract, plus:
- a finding-by-finding table with test names;
- the `entityResolution/test` result line;
- the timing.
