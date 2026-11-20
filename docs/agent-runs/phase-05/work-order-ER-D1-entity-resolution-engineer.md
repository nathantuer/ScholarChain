# Work order ER-D1: entity-resolution-engineer, adjudication request, prompt, response schema and outcome mapping (offline)

**Authority:** `work-order-ER-D-entity-resolution-engineer.md` (authorized 2026-11-15; H6, H12), deliverables 1–3 under its split note. Owner: entity-resolution-engineer, the only editing agent running.

**Read the parent order ER-D in full.** Its rules apply, except where this order narrows them.

**No live model call of any kind:**
- no AWS SDK, no HTTP client, no new dependency;
- no network, no credentials.

## Rules

- **Budget:** 60 minutes wall-clock, hard. **Stop at the limit rather than overrun.**
  - Run `date` at the start and after every 3 edits.
  - **At 40 minutes, stop editing** and start the final check.
  - Run `sbt -batch "entityResolution/test"` once after deliverable 2, and once at the end.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only. Prompts and schemas go under `src/main/resources/` (H6).
  - Never write any `gold-set/labels/` path.
  - Make no Bash file writes.
- **Off limits:**
  - no staging, committing or pushing;
  - no `pkill`, and no `timeout` wrapper.
  - Report guard blocks verbatim and never retry them.
  - Keep Markdown and glob words out of Bash command text.
- **Must not change:**
  - `Pipeline.decideAll`;
  - `Clusters.run`;
  - the cluster or ID formulas;
  - existing outputs.

  ER-D1 adds new code only; `ResolveRun` wiring is ER-D2.
- **Scratchpad:** `<scratchpad>`.
- **If the harness moves the final check to the background,** wait for its completion notice. Then read the log result and the markTestRun hash and report immediately.

## Deliverables

These are ER-D deliverables 1–3, as written in the parent order.

1. **Request builder and the versioned prompt template** `er-adjudication-prompt-v1`:
   - the delimited, untrusted data block;
   - the prompt version, template sha256 and schema version recorded in the request.
2. **The strict `er-adjudication-response-v1` schema and validator:**
   - JSON only;
   - no additional properties;
   - `candidateIds` exactly the request pair;
   - `citedFields` a non-empty subset of the request's field names;
   - `confidence` in [0, 1];
   - a closed reason-code vocabulary, documented in ER.md.
3. **The mapping to v1 MatchDecision outcomes (O1):**
   - `path:llm-adjudicated`, `state:candidate`;
   - `modelVersion` = `<model-id>@<prompt-version>`;
   - confidence documented as model-reported and uncalibrated;
   - reason codes `LLM_<DECISION>` plus the response's codes.
   - **The O8 binding:**
     - a pure eligibility predicate: only `LLM_ELIGIBLE` is sendable; `SCORE_LLM_BAND_CAPPED`, `SCORE_ACCEPT_CAPPED`, CONFLICT and authoritative-DIFFERENT pairs are never sendable;
     - the mapping refuses ACCEPTED on any `AUTHORITATIVE_DIFFERENT*` pair, giving UNRESOLVED with `LLM_O8_REFUSED`.
   - The mapped decision must pass the core MatchDecision validator.
4. **ER.md:** a new section with the request fields, the prompt and data-block rules, the schema, the reason-code vocabulary, the mapping and O8.

## Tests (at least 25 new)

From the parent order's list, the parts that apply to deliverables 1–3:
- every invalid schema shape, including a fabricated or third ID, a swapped ID, prose or Markdown fences around the JSON, an unknown field name and an empty `citedFields`;
- ABSTAIN maps to UNRESOLVED;
- prompt injection (instruction text, a fake JSON answer and closing delimiters stay escaped inside the data block, and a fake "obeying" answer with a fabricated ID is rejected);
- eligibility: out-of-band, capped, CONFLICT and authoritative-DIFFERENT pairs are never sendable;
- `LLM_O8_REFUSED`;
- request determinism and canonical JSON;
- the mapped decisions pass the core validator.

## Validate

1. `sbt -batch "entityResolution/test"`.
2. Run the full check once, with the Bash timeout of 600000 ms:

   ```
   sbt -batch check > <scratchpad>/er-d1-check.log 2>&1; echo "sbt exit=$?"
   ```

## Report

The §7 report contract, plus:
- the schema;
- the reason-code vocabulary;
- a finding-by-deliverable table with test names;
- the test counts;
- the check result;
- the timing.
