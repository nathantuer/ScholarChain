# Work order ER-D1R: entity-resolution-engineer, repair of review R-ER-D1

**Authority:** the human-approved review and repair process (H15). Interim answers: O15. Owner: entity-resolution-engineer, the only editing agent running.

**Scope:** only the R-ER-D1 findings (`review-R-ER-D1.md`) in the ER-D1 files.

**Off limits:**
- no ResolveRun wiring (that is ER-D2);
- no change to `Pipeline.decideAll`, `Clusters.run` or any formula;
- no core change, no network, no new dependency, no model call.

## Rules

- **Budget:** 45 minutes wall-clock, hard. **Stop at the limit rather than overrun.**
  - Run `date` at the start and after every 3 edits.
  - **At 30 minutes, stop editing** and start the final check.
  - Run `sbt -batch "entityResolution/test"` once after item 2.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only.
  - Never write any `gold-set/labels/` path.
  - Make no Bash file writes.
- **Off limits:**
  - no staging, committing or pushing;
  - no `pkill`, and no `timeout` wrapper.
  - Report guard blocks verbatim and never retry them.
  - Keep Markdown and glob words out of Bash command text.
- **Scratchpad:** `<scratchpad>`.
- **If the harness moves the final check to the background,** wait for its completion notice. Then read the log result and the markTestRun hash and report immediately.

## Items (priority order)

1. **MAJOR-1:** decode every top-level key before the duplicate comparison, or detect duplicates with a ujson visitor.
   - Test:
     - an escaped duplicate of `decision` (the ACCEPT-after-REJECT case is rejected);
     - an escaped quote inside a key;
     - whitespace around the colon;
     - a duplicate inside a nested object. State the rule in ER.md; rejecting it is preferred.
2. **MINOR-1:** check final, already-adjudicated, path and non-`LLM_ELIGIBLE` conditions before the O8 refusal. A non-sendable prior is always a Left. O8 still refuses ACCEPT on a sendable prior that carries `AUTHORITATIVE_DIFFERENT*`, if that shape can exist; if it cannot, keep the refusal as defense in depth and test it with a directly constructed prior.
   - Test REJECT and ABSTAIN on such a prior.
   - Test the realistic pipeline shape, `SCORE_LLM_BAND_CAPPED` with `AUTHORITATIVE_DIFFERENT`, which must give a Left.
3. **MINOR-2 and MINOR-3 (O15):**
   - truncate at a code-point boundary;
   - add an explicit truncation marker field or suffix;
   - name the caps in a versioned constant recorded in the request;
   - escape **all** non-ASCII characters in the data block as `\uXXXX` (surrogate pairs as two escapes);
   - test both caps, a surrogate pair at the cut, look-alike delimiters, bidi and zero-width characters, U+2028/2029 and newlines.
4. **MINOR-5 (O15):** the LLM decision cites:
   - the template sha256;
   - a sha256 of the canonical request;
   - a sha256 of the raw response;
   - the prior's context.

   Use only fields the core MatchDecision contract already permits (read the contract and validator, read-only). If the contract cannot hold them, do not change core. Expose them on a returned ER-side value for an ER-D2 sidecar, document this in ER.md, and report it.
5. **MINOR-4:**
   - make the injection test decode and compare the full title, delimiter and fake JSON included;
   - add tests for NaN, Infinity, `1e999`, a BOM and `-0`;
   - extend schema sync to minItems, maxItems and the bounds.
6. **NITs:**
   - **NIT-1:** fix the ER.md escapes text.
   - **NIT-2:** normalise `-0` to `0.0`.
   - **NIT-3:** bound echoed text in error messages to 200 characters.
   - **NIT-4:** check that each delimiter occurs exactly once around the placeholder.
   - **NIT-5:** check the field names against the request in `toDecision`; verify or close the `fromProduct` bypass, for example with a non-case class or private companion members, and test it if possible.

## Validate

1. `sbt -batch "entityResolution/test"`.
2. Run the full check once, with the Bash timeout of 600000 ms:

   ```
   sbt -batch check > <scratchpad>/er-d1r-check.log 2>&1; echo "sbt exit=$?"
   ```

## Report

The §7 report contract, plus:
- a finding-by-finding table with test names;
- the new template sha256, if it changed;
- the test counts;
- the check result;
- the timing.
