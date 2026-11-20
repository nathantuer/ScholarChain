# ER-D1: adjudication request, prompt, response schema and outcome mapping (report and verification)

Assembled by the orchestrator. This is not human acceptance. Offline only: no model call and no new dependency.

## Agent report (summary)

**Status: COMPLETE** (agent claim).

**Timing:** started 12:30:50. Last edit about 13:03:35 (33 minutes in). Check from 13:03:40 to 13:13:09. Report at 13:16:44 (46 minutes in). No overrun and no stall.

### Files

- **New**, all under `modules/entity-resolution/`:
  - `src/main/scala/scholarchain/er/adjudication/Adjudication.scala`
  - `src/main/resources/scholarchain/er/adjudication/er-adjudication-prompt-v1.txt`, template sha256 `3ee303a6…fe29`
  - `src/main/resources/scholarchain/er/adjudication/er-adjudication-response-v1.schema.json`, a documentation copy; the Scala validator is binding
  - `src/test/scala/scholarchain/er/AdjudicationSuite.scala`, 28 tests
- **Modified:** `ER.md`: version rows in §1, and a new §14 (eligibility, request and prompt, schema and vocabulary, mapping and O8).
- **Not touched:** `Pipeline.decideAll`, `Clusters.run`, `ResolveRun` and the formulas.

### What was delivered

1. **Request:**
   - canonical, sorted-key JSON in which `<`, `>` and `&` are \u-escaped;
   - named fields `left/right.{name,title,year,venue,coauthors,affiliations}`, `identifier.<ns>` (SAME, DIFFERENT or MISSING) and `feature.<name>`;
   - records the prompt version, template sha256, schema version and policy version, and no run ID.

   The template has instructions, an untrusted-data statement and one delimited data block.
2. **Schema** `er-adjudication-response-v1`:
   - exactly one JSON object, at most 16 KiB;
   - no duplicate keys and no extra properties;
   - `decision` is ACCEPT, REJECT or ABSTAIN;
   - `candidateIds` is the request pair as a set;
   - `citedFields` is a non-empty, distinct subset of the request's field names;
   - `confidence` is in [0, 1];
   - `reasonCodes` is non-empty and drawn from a closed vocabulary of 16 codes, for example NAME_CONSISTENT, COAUTHORS_SHARED and EVIDENCE_TOO_WEAK.

   A response object can only be built through the validator.
3. **Mapping:**
   - ACCEPT gives ACCEPTED, REJECT gives REJECTED, ABSTAIN gives UNRESOLVED;
   - `path:llm-adjudicated`, `state:candidate`, `er-adjudication-map-v1`;
   - `modelVersion` = `<model-id>@<prompt-version>`;
   - confidence is model-reported and uncalibrated;
   - the prior's `policyVersion` is kept, so the md1 ID is unchanged.
   - **O8:** only `LLM_ELIGIBLE` pairs are sendable. An ACCEPT on an `AUTHORITATIVE_DIFFERENT*` pair gives UNRESOLVED with `LLM_O8_REFUSED`. Every mapped record passes the core validator.

### Agent assumptions needing match-policy review

- reusing the prior's `policyVersion` and md1 ID, so the LLM decision replaces the UNRESOLVED one;
- the O8-refused decision keeps the model's confidence and carries both LLM_ACCEPT and LLM_O8_REFUSED;
- the reason-code vocabulary;
- the 500-character and 50-entry evidence caps, which are not in the `er-v1` digest;
- whether soft-capped pairs may be sent (R-ER-B1-2 questions 2 and 3).

### Agent risks

- Duplicate keys are found by a hand-written scanner; only one case is tested.
- `ujson` edge cases (NaN, BOM, huge exponents) are untested.
- The prompt has never met a live model (DP-3).
- ER-D2 must route LLM ACCEPTED decisions through the cluster-conflict check.

### Deviations

Two failed development runs of `testOnly`: a compile error, then one wrong assertion. Both were fixed, and the agent observed the failures.

## Orchestrator verification

- **Path check:** `find -newer` the work order found the 4 new files, `ER.md` and the marker. No gold-set path. No sbt process left.
- **§8.2:** `sbt -batch check > <scratchpad>/orch-er-d1-check.log 2>&1`, 13:17:28 to 13:26:33 CST (534 s). **sbt exit=0.**

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | entity-resolution | 317 (was 289) | 0 |
  | hadoop | 257 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=a19bf218b66a5388e70d0070590f7bc275ce398787416928a83c8061fc4054e8` over 364 files, equal to the agent's.

## Next

- Review R-ER-D1 (code-reviewer, read-only).
- ER-D2 after approval.
