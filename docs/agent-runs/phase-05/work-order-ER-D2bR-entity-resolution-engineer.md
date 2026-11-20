# Work order ER-D2bR: entity-resolution-engineer, repair of review R-ER-D2b

**Authority:** the review and repair process (H15), the H16 pattern, and O19 (the interim answers). Owner: entity-resolution-engineer, the only editing agent running.

**Scope:** only the R-ER-D2b findings, in the ER-D2b files:
- `ResolveRun.scala`
- `AdjudicationSettings.scala`
- `AdjudicationRun.scala`
- `Adjudication.scala`, provenance only
- `AdjudicationWiringSuite.scala`
- `AdjudicatorSuite.scala`
- `CacheSeed.scala`
- ER.md §14.6 and §14.7

**Off limits:**
- no change to core, `Pipeline.decideAll`, `Clusters.run`, the formulas, or the template and schema resources;
- no network, AWS, live implementation or dependency;
- no real-data run.

## Rules (H16 pattern)

- **Budget: 40 minutes of editing, hard. Stop editing at the limit.**
  - Run `date` at the start and after every 3 edits.
  - Report unfinished items as not done.
- **Validation:**
  - Run only `sbt -batch "entityResolution/test" > <scratchpad>/er-d2br-test.log 2>&1; echo "sbt exit=$?"`, at most twice.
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
  - Keep globs, Markdown and the test-marker path out of Bash text. Use the Read tool for files.
- **Tool note:** the Edit and Write tools decode a typed backslash-u escape into the literal character. Use a code-point helper and hex spelling.
- **Scratchpad:** `<scratchpad>`.

## Items (priority order)

1. **MINOR-2:**
   - a key must match `[a-z][a-z0-9-]*` before any other check;
   - a line that does not match is reported by line number only, never its text;
   - the unknown-key and credential-like-key errors print only keys that passed that pattern.
   - Test: a bare base64-like line ending in `=`, and a line with Unicode or space characters in the key, where no fragment of the line appears in the error.
   - Fix the scaladoc claim so it matches.
2. **MINOR-1 (O19):**
   - a batch API: persist every provenance entry in **one** locked `update`, then verify each entry against its decision, then issue the `WritePermit`s;
   - all or nothing: if any entry fails to persist or verify, no permit is issued and the run fails;
   - ResolveRun uses it, so each run writes the store once.
   - Keep the H16 Q3 guarantee: no permit without a persisted and verified entry.
   - Test: a run with many adjudicated decisions writes exactly one new entries file; the permits match the entries.
3. **MINOR-3 and O19 Q3:**
   - every provenance entry records the ER `runId`, which bumps the provenance schema;
   - tests: a verify failure after a successful persist publishes nothing; a failure on item k publishes nothing;
   - document in ER.md §14.7 that leftover entries can follow a failed run, and that they are identified by `runId` cross-checked against `match-decisions`.

   Persist stays strict under O19 Q2.
4. **NITs:**
   - **1:** the writer accepts adjudicated decisions only through `WritePermit`s, and a final check fails the run if any `path:llm-adjudicated` decision in the merged set lacks a permit.
   - **3:** take the cache manifest hash under the lock, or check that it is unchanged after replay, and test it.
   - **4:** reject nested or overlapping cache, provenance, output and curated directories.
   - **5:** count `notSendable` from the full decision set.
   - **6:** fix the stale v1 references.
   - **7:** bump `CodeVersion` to an ER-D2 value, and add the cache-key encoding version to `policyVersions`.
   - **8:** test the token-mismatch lock release.
   - **9:** add the error prefix; `verify` uses the configured prompt version.
   - **2:** document it in ER.md as a known limit: the kind is self-declared, and no custom adjudicator is reachable from the command line.

## Report

The §7 report contract, plus:
- a finding-by-finding table with test names;
- the `entityResolution/test` result line;
- the timing.
