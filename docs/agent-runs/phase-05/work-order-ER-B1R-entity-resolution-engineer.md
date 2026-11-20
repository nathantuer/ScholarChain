# Work order ER-B1R: entity-resolution-engineer, ER-B1 completion (decision pipeline, remaining tests, rationale)

**Authorized by the human 2026-11-15** (`prompt.md` §4 "ER-B"). Owner: entity-resolution-engineer, the only editing agent running.

This order is limited to what the partial ER-B1 left unfinished. ER-B1 returned FAILED: it was over budget and is not a code failure. Its own `sbt -batch check` passed, giving entity-resolution 106 tests and hash `85bf7bd9…799d`.

**Do not redo or rewrite the delivered features, policy `er-v1` or index extension**, except where a pipeline item below needs a small change. If you change any policy value, the pinned digest changes, and you must say so.

## Rules

- **Budget:** 75 minutes wall-clock, hard.
  - Run `date` at the start and after every 3-4 edits.
  - **At 55 minutes, stop adding scope** and run the validation.
  - When over budget, return FAILED or BLOCKED-ON with a done and not-done table.
- **Writes:** only `modules/entity-resolution/**`, **with the Edit or Write tools only**, never through Bash. Never write any `gold-set/labels/` path. No change to core, hadoop, `tests/**`, the build or `prompts/**`.
- **Off limits:** no network, no AWS, no new dependency. Do not stage, commit or push. Report guard blocks verbatim and never retry them. Keep Markdown and `.*` out of Bash command text.
- **Leave no background process.** Run the final check **in the foreground**; it took about 11 minutes last time. Do not report before you have seen its exit status.

## Read first

- `work-order-ER-B1-entity-resolution-engineer.md`: items 4 and 5, the Tests section, and the carry-overs.
- `decision-register.md` **O8**, which amends item 4.5.
- `ER.md` section 8.
- The ER-B1 sources:
  - `features/`;
  - `scoring/ScoringPolicy.scala`;
  - `decision/ExactDecisions.scala` (the shared `buildRecord`/`DecisionSpec`);
  - `input/CuratedIndex.scala`.

## Deliverables

1. **The decision pipeline** (ER-B1 item 4, all sub-items). Decisions are built through the shared builder and validated by core, with no duplicate code.
   - Ordering: works before mentions; exact path first.
   - `deterministic-bibliographic` rules, with documented IDs: work ACCEPTED, mention ACCEPTED, and the same-work mention REJECTED.
   - The probabilistic path through `er-v1`, using the boundary convention already implemented: `LLM_ELIGIBLE` stays UNRESOLVED with the reason code `LLM_ELIGIBLE`.
   - **Authoritative DIFFERENT, as O8 states it:**
     - researcher ORCID DIFFERENT → REJECTED, `AUTHORITATIVE_DIFFERENT`;
     - researcher OpenAlex-A or Semantic Scholar author DIFFERENT → at most UNRESOLVED, `AUTHORITATIVE_DIFFERENT_SPLIT_CAVEAT`;
     - work → at most UNRESOLVED, `AUTHORITATIVE_DIFFERENT_DOI_VERSION_CAVEAT`.
   - CONFLICT precedence: a pair in CONFLICT is never re-decided by a later path.
   - X3 state on every outcome.
   - Confidence: the score on the probabilistic path, documented as uncalibrated; 1.0 on the exact and deterministic paths.
   - A single public entry point that ER-B2's runner will call, for example `Pipeline.decideAll(index, conflicts, policy, ctx): Vector[MatchDecision]`, sorted by `decisionId`.
2. **The never-silent-merge tests** (ER-B1 item 5): a high non-ID score combined with each authoritative DIFFERENT case in O8; CONFLICT stays CONFLICT.
3. **The per-value rationale table in ER.md** for every `er-v1` weight, prior and threshold, marked "a priori, not tuned, no gold labels".
4. **NIT-R3:** a check on HP5 run A. The data is at `<scratchpad>/p5-real-run-a`, with the scratchpad at `<scratchpad>`; Hadoop run `run1:5a1e3c00-0000-4000-8000-000000000005`.
   - Check it through a test-free path: a one-off `sbt "entityResolution/runMain …"` of a small main object in the module or the Scala console. No committed data.
   - Report the counts.
   - Optional, if cheap: a smoke run of the pipeline on the same tree, reporting the outcome × path counts. No outputs are committed.
5. **A direct load test for the new `CuratedIndex` record types** (the ER-B1 risk).

## Tests

**At least 25 new meaningful tests**, bringing ER-B1 to the required 35. Cover:
- each path and rule, including work-before-mention ordering;
- the same-work REJECT;
- every O8 case with a high score;
- CONFLICT precedence;
- X3 state entries on each path;
- determinism: shuffled input order gives byte-identical serialized decisions;
- every decision passes the core validator, with no DBLP-PID tokens;
- the threshold boundaries through the pipeline;
- the load test.

## Validate

1. `sbt -batch "entityResolution/test"`.
2. In the foreground, once, at the end:

   ```
   sbt -batch check > <scratchpad>/er-b1r-check.log 2>&1; echo "sbt exit=$?"
   ```

## Report

The §7 contract, plus:
- a deliverable table with test names;
- the rule IDs and reason-code list;
- the NIT-R3 counts;
- the smoke-run counts, if run;
- the test counts;
- the check result: exit status, elapsed time and hash.
