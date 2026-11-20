# Work order ER-D2a: entity-resolution-engineer, adjudicators, cache, provenance store and bounds (offline)

**Authority:**
- `work-order-ER-D-entity-resolution-engineer.md`, deliverables 4–6 (authorized 2026-11-15; H6, H12), under its "ER-D2 split" note;
- H16: the gate is met by R-ER-D1-4 APPROVE; Q3 requires persisted, verified provenance;
- O15 and O16.

Owner: entity-resolution-engineer, the only editing agent running.

**No live model call of any kind:**
- no AWS SDK, no HTTP client, no new dependency;
- no network, no credentials.

**No ResolveRun wiring** (that is ER-D2b). Do not change:
- `Pipeline.decideAll`, `Clusters.run`, any formula;
- the prompt template or schema resources, which stay frozen at v1;
- core.

## Rules (H16 pattern)

- **Budget: 40 minutes of editing, hard. Stop editing at the limit.**
  - Run `date` at the start and after every 3 edits.
  - If an item is unfinished at 40 minutes, stop and report it as not done.
- **Validation:**
  - Run only `sbt -batch "entityResolution/test" > <scratchpad>/er-d2a-test.log 2>&1; echo "sbt exit=$?"`, at most twice.
  - **Do NOT run the full `sbt -batch check`;** the orchestrator runs and monitors it.
  - Report as soon as the tests pass, or when the budget is reached.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only.
  - Never write any `gold-set/labels/` path.
  - Make no Bash file writes.
- **Off limits:**
  - no staging or committing;
  - no `pkill`, and no `timeout` wrapper.
  - Report guard blocks verbatim and never retry them.
  - Keep Markdown and glob words out of Bash command text.
- **Tool note:** the Edit and Write tools turn a typed backslash-u escape into the literal character. Use a code-point helper and hex spelling, and never place invisible characters in files.
- **Tests write only to temporary directories**, never into the repository.
- **Scratchpad:** `<scratchpad>`.

## Read first

- The parent ER-D order, deliverables 4–6 and its test list.
- `review-R-ER-D1-4.md`.
- `decision-register.md`: H16, O15 and O16.
- The current `adjudication/Adjudication.scala`, `AdjudicationSuite.scala`, and ER.md §14.

## Deliverables (priority order)

1. **`Adjudicator` interface** (parent deliverable 4):
   - `FakeAdjudicator`: scripted raw responses, for tests;
   - `ReplayAdjudicator`: cache only; a miss gives UNRESOLVED with `LLM_CACHE_MISS` and never calls;
   - `DisabledAdjudicator`: gives UNRESOLVED with `LLM_DISABLED`.

   The interface takes a built `AdjudicationRequest` and returns raw response text, or a typed failure. All validation and mapping go through the existing `validate` / `adjudicate`. The interface makes a later live implementation a thin addition. **Write no live implementation.**

   The new UNRESOLVED codes (`LLM_CACHE_MISS`, `LLM_DISABLED`, `LLM_BUDGET_EXHAUSTED`, `LLM_INVALID_OUTPUT`) are produced by a documented, pure "keep the prior as UNRESOLVED and add a code" function.
   - It keeps the prior's md1 (O15 P1).
   - It must pass the core validator.
2. **Cache** (parent deliverable 5):
   - The key is sha256 over a documented encoding of: the canonical request JSON, the prompt version, the model ID and the policy version.
   - A deterministic, append-only, content-addressed file store under a given directory: sorted JSON Lines plus a store-level manifest.
   - A hit replays only a stored **validated** response. Invalid responses are stored, marked invalid, and never replayed as valid.
   - Writes are atomic. Corrupt or tampered entries are detected (hash mismatch) and fail closed.
   - Test that the key changes for **each** of the 4 inputs.
3. **Provenance sidecar store** (H16 Q3, O15 MINOR-5):
   - An ER-owned, append-only, deterministic store of `AdjudicationProvenance` keyed by decisionId, with a documented schema and `schemaVersion`.
   - A `verify` function confirms that a provenance entry exists and matches its decision: decisionId, template sha, request and response sha, the prior fields.
   - **Expose an API for ER-D2b:** "persist then verify, then allow the write". A decision whose provenance cannot be persisted and verified must not be writable.
   - Enforce one provenance entry per decisionId per store (O15 P1): a second one for the same decisionId fails.
4. **Bounds** (parent deliverable 6):
   - Only sendable pairs (the existing `ineligibility`) are adjudicated.
   - A budget guard enforces maximum calls, maximum input and output tokens per run, and maximum concurrency. Token counts are a documented deterministic estimate, because no tokenizer is available. Once the budget is exhausted, the remaining pairs give `LLM_BUDGET_EXHAUSTED`.
   - An invalid response gets at most one retry, then `LLM_INVALID_OUTPUT`.
   - A pure run-summary counter type, for ER-D2b to write.
   - Processing order is deterministic, for example sorted by decisionId, so budget exhaustion is reproducible.
5. **R-ER-D1-4 NITs:**
   - **H:** a work-pair repo-url fixture.
   - **I:** the ER.md test count.
   - **J:** the scaladoc.
   - **K:** the `buildRequest` candidateId check.
   - **L:** a uniqueness test for namespace keys and reason labels, **or** treat any authoritative match as a violation.
6. **ER.md:** a new §14.6 covering the adjudicators, the cache key and store, the provenance store and its verify API, the bounds and the codes.

## Tests (at least 25 new)

From the parent list:
- ABSTAIN is UNRESOLVED;
- one retry, then `LLM_INVALID_OUTPUT`;
- budget exhaustion, reproducible;
- each of the 4 cache-key inputs changes the key;
- a hit replays; a miss in replay mode never calls (assert with a counting fake);
- invalid responses are stored but never replayed as valid;
- a tampered cache or provenance entry fails closed;
- a duplicate provenance decisionId fails;
- a decision whose provenance fails to persist or verify is refused;
- determinism of the store bytes;
- Disabled gives `LLM_DISABLED`;
- every produced record passes the core validator.

## Report

The §7 report contract, plus:
- the cache-key definition;
- the store and provenance schemas;
- the new reason codes;
- a deliverable-by-deliverable table with test names;
- the `entityResolution/test` result line;
- the timing.
