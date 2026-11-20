# Work order ER-D2b: entity-resolution-engineer, adjudication settings and ResolveRun wiring (offline)

**Authority:**
- `work-order-ER-D-entity-resolution-engineer.md`, deliverable 7, its amended Validate step 2, and the "ER-D2 split" note;
- H16: Q3 requires persisted, verified provenance before any adjudicated write;
- O3 (settings, until DP-1);
- O15 P1 (one decision per md1 per run);
- O17 and O18;
- ER-D2a approved by R-ER-D2a-2.

Owner: entity-resolution-engineer, the only editing agent running.

**No live model call of any kind.** No AWS SDK or HTTP client, no new dependency, no network, no credentials. DP-3 is pending.

**Real-data runs are blocked on DP-5.** ResolveRun on HP5 exits 1 on the collision. Do not attempt them. The band size is read-only, from the run-d part (item 6).

## Rules (H16 pattern)

- **Budget: 40 minutes of editing, hard. Stop editing at the limit.**
  - Run `date` at the start and after every 3 edits.
  - Report unfinished items as not done.
- **Validation:**
  - Run only `sbt -batch "entityResolution/test" > <scratchpad>/er-d2b-test.log 2>&1; echo "sbt exit=$?"`, at most twice.
  - **Do NOT run the full check.**
  - Report as soon as the tests pass.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only.
  - Never write any `gold-set/labels/` path.
  - Make no Bash file writes.
  - Tests use temporary directories only.
- **Must not change:**
  - `Pipeline.decideAll`, `Clusters.run` or any ID formula;
  - the prompt template or schema resources;
  - the existing ER-C2 output semantics, except to add the adjudication stage.
- **Off limits:**
  - no staging or committing;
  - no `pkill`, and no `timeout` wrapper.
  - Report guard blocks verbatim and never retry them.
  - Keep globs, Markdown and the test-marker path out of Bash text. Use the Read tool for files.
- **Tool note:** the Edit and Write tools decode a typed backslash-u escape into the literal character. Use a code-point helper and hex spelling.
- **Scratchpad:** `<scratchpad>`.

## Items (priority order)

1. **Settings (parent deliverable 7, O3, O18 P1):** a module-local settings loader with:
   - `mode`, which is `disabled|replay` only (O18);
   - `model-id`, `region`, `prompt-version`;
   - the budgets: max calls, input tokens, output tokens, concurrency;
   - `cache-dir`, `provenance-dir`.

   **Required keys, with no defaults.** Reject unknown keys, and any key name containing `secret`, `token` (except the documented budget keys, which are named explicitly), `key` (except `model-id`), `password` or `credential`. State the exact rule in ER.md.

   Commit `adjudication.example.conf` with placeholders only (module resources, or the module root), and test that it loads apart from the placeholders.
2. **ResolveRun wiring:**
   - An optional adjudication-settings argument or flag. With none given, behaviour and outputs are byte-identical to today: test this against the existing determinism tests.
   - With settings, after `decideAll` and **before** the cluster stage, the sendable pairs go through `AdjudicationRun` with the configured adjudicator: Disabled, or Replay (a Live-only cache).
   - The adjudicated or kept decision replaces the prior **by md1**. Exactly one decision per md1 in `match-decisions` (O15 P1). A duplicate fails the run.
   - **H16 Q3:** every `path:llm-adjudicated` decision is written only with a `WritePermit` from `persistThenVerify`. If persisting or verifying fails, the run fails, and no output is published (atomic O5 write).
   - LLM ACCEPTED decisions then go through the existing cluster stage and conflict check unchanged. Test that an LLM ACCEPT which would merge conflicting clusters is rewritten to CONFLICT.
   - **Manifest:** the run manifest records the adjudication mode, the model ID, the prompt version plus template sha256, the schema, limits, mapping and cache versions, and the run-summary counts. The cache and provenance directories are recorded as inputs, with their manifest hashes.
3. **O18 P1 and P3 (provenance):**
   - provenance entries record `adjudicatorKind`, the response's decision and the response's reason codes;
   - `verify` checks the decision's codes against them;
   - `persistThenVerify` refuses kinds other than Live, or Replay of a Live entry;
   - bump the provenance schema label.
4. **R-ER-D2a-2 NITs:**
   - **NIT-1:** a token-owned lock.
   - **NIT-2:** check the cache lock before the first billable call.
   - **NIT-3:** make `record` `private[adjudication]`.
   - **NIT-4:** reject inconsistent `kind` and `billable` combinations.
   - **NIT-5:** fix the vacuous assertions.
   - **NIT-6:** the recovery text for an unreadable store that has a manifest: preserve the files and escalate.
   - **NIT-7:** test hygiene.
5. **Tests:** at least 20 new, covering:
   - the settings loader: missing, unknown and secret-like keys, and the example conf;
   - no settings gives byte-identical outputs;
   - Disabled gives `LLM_DISABLED`, and an empty-cache Replay gives `LLM_CACHE_MISS`, end to end on a synthetic tree;
   - a Replay hit, with a Live-kind entry seeded in a temporary cache through a package-private test path, is adjudicated, has its provenance persisted and verified, and appears in `match-decisions` with one decision per md1;
   - a provenance failure publishes nothing;
   - an LLM ACCEPT goes through the cluster-conflict rewrite;
   - the manifest fields;
   - determinism across output roots.
6. **Band size (amended Validate step 2), read-only:** count the decisions whose reason codes include `LLM_ELIGIBLE` in the existing run-d pairwise part file under `<scratchpad>/p5-er-run-d` (sha256 `16391204…d5c3`).
   - Use a read-only `python3 -I` or `gzip -dc` pipeline whose output goes to stdout.
   - Report the count, and the split by candidate kind if easy.
   - Write nothing.
7. **ER.md:** a §14.7 covering the settings, the wiring order, the persist-verify-write rule, the manifest fields, and O18.

## Report

The §7 report contract, plus:
- the settings key list and rejection rule;
- the wiring order;
- the manifest fields;
- the band-size count;
- a finding and item table with test names;
- the `entityResolution/test` result line;
- the timing.
