# Work order C1C2R2: domain-engineer, minor contract follow-ups

**Authority:** G6-0; ruling O4 in `docs/agent-runs/phase-06/review-R-C1C2-2.md`; `review-R-E1.md` finding 2. Offline only; writes only `modules/core/**`; you are the only editing agent running.

## Items

1. **Neptune CSV text** (R-C1C2-2 finding 2). In `CONTRACTS.md` §6.8 and the `GraphContracts` scaladoc:
   - say that replacing an existing single-cardinality value on reload depends on the bulk loader's `updateSingleCardinalityProperties` request parameter (Phase 7 sets it), stated as "to be verified against AWS documentation by Phase 7";
   - say that an empty cell cannot clear a value that is already loaded, so Phase 7 must load each run into a fresh graph or clear stale properties.
   - Text only; no header change.
2. **Duplicated-slot detail** (finding 3). The validator requires the `detail` of a `DUPLICATE_SLOT_SPLIT_IDENTITY` violation to contain at least one `sw1:` token and `authorCount`. Update the text in §5.14 and §11.12 to state exactly what is checked. Add a test.
3. **Stale scaladocs** (finding 4): the `IdKind.PathEvidence` and `IdKind.SemanticSummary` formulas must match §3.5.
4. **Year dependency** (finding 5): document in §5.12.1 that `ResolvedWorkYear` relies on upstream four-digit year validation. Add a guard: a member year outside 1000..9999 is ignored and reported through a new disagreement-style flag, or simply documented if adding a flag would change the return type. Choose the smallest safe option and report it.
5. **Line count** (R-E1 finding 2). Define in §6.4: the `records` count of a JSON Lines file is the number of `\n`-terminated lines, plus 1 if the decompressed content is non-empty and does not end in `\n`. Add a pure core helper `RunCompletion.countLines(bytes: Array[Byte]): Long` (on decompressed bytes) with tests, so Spark and other writers use one definition. Do not change the entity-resolution module; its existing `lineCount` gives the same results, and you may note that in §11.12.

## Validation

Run `sbt -batch "core/scalafmt; core/Test/scalafmt"`, then `sbt -batch "core/test" > <scratchpad>/c1c2r2-test.log 2>&1; echo "sbt exit=$?"` (at most twice), then `sbt -batch "entityResolution/compile; sparkAnalytics/compile; tests/Test/compile"` once. Check with `ps` that no other sbt JVM is running before each sbt run.

## Rules

As C1C2. Report guard blocks verbatim and never retry them; write Markdown with the Write and Edit tools (B10). **Budget: 25 minutes, hard.** Report with the report contract.
