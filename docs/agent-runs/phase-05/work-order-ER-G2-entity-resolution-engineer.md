# Work order ER-G2: entity-resolution-engineer, repair R-ER-G1 before any live run (offline only)

**Authority:**
- **H23**: prepare DP-3, L1 targeted adjudication only.
- **The review:** `review-R-ER-G1.md`, including the orchestrator's interim HQ1–HQ4 choices (PROPOSED).

**No AWS, credentials, network or live calls.** Owner: entity-resolution-engineer, the only editing agent running.

## Items

1. **MINOR-1.** `er-eval-compat-v1` (renamed `er-eval-compat-v2` if its semantics change) also accepts a targeted decision whose only change from the base is the fallback the adjudication stage adds: one of `LLM_INVALID_OUTPUT`, `LLM_BUDGET_EXHAUSTED` or `LLM_CACHE_MISS`, with no other field changed except as `Adjudication.keepUnresolved` defines.
   - Record these pairs separately in `inputs.compatibility` (count and IDs). The evaluation reports them as fallback (UNRESOLVED), not as LLM-adjudicated.
   - **Tests:** a run with one fallback targeted pair passes. A pair with any other change is refused.
2. **HQ1 / MINOR-2: a new run ID for the adjudicated run.**
   - The adjudicated run uses its own `run1:` ID. Its manifest records `adjudication.base-run` (the base run ID and the sha256 of its `resolved-decisions` part).
   - Compatibility compares decisions with `runId` and other run-ID-derived fields set aside. Name exactly which fields, and show that the `md1:` decision IDs and the stable entity IDs are unchanged, or explain why they differ.
   - Update ER.md §14.8 and the prepared live command.
   - **Tests:** a different base-run record is refused; a correct one passes.
3. **HQ2 / MINOR-3.** `mode = live` without `--adjudicate-only` is refused (exit 2, or the settings error path). **Test.**
4. **HQ3: a cumulative cap.** Before any live call, count the live calls already recorded in the configured cache and provenance directories, using the existing `live-usage` or provenance entries. Refuse to start if recorded + `max-calls` would exceed 40.
   - Document this, and say what a human must do to reset it: a fresh directory, recorded in the gate record.
   - **Tests:** prior entries are counted; going over the cap is refused.
5. **HQ4 / NIT-4.** The compatibility rule recomputes the `QueueLlmBandList` selection from the sealed `strata.jsonl` and the base run, and requires the list to equal it exactly. **Test:** a hand-modified list is refused, even when its sha256 is recorded in the manifest.
6. **NITs.**
   - **NIT-1:** fix the stale comments.
   - **NIT-2:** add the missing compatibility tests (disabled mode, run ID or base record, inputs or parent run, parameters or policy, `md1:` set).
   - **NIT-3:** add a test that pins `maxRetries(0)` on the constructed client options, if the SDK exposes them without network. Determine from the 2.75.0 jars whether `AnthropicOkHttpClient` sets OkHttp `retryOnConnectionFailure(false)`, and report it. If it does not, say so; do not patch the SDK.
7. **Offline end-to-end, again.** Run the fake targeted run on run-A into the scratchpad with the new run ID. Then run EvaluateRun with `--base-run` and an empty labels directory: expect exit 4. Also exercise the compatibility check directly in a test or a small offline harness on that real pair of runs, so the **pass path is shown on real data**. Fake runs must still be refused, so show it on a synthetic `replay`-mode copy, or report why that is not possible.

## Rules

- **No labels.** Never write any `gold-set/labels/` path.
- **Tests inject the client;** never `fromEnv`.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools. Outputs go to the scratchpad.
- **Budget: 40 minutes of editing, hard.** Run `date` at the start and after every 3 edits.
- **Validation:** `sbt -batch "entityResolution/test" > <scratchpad>/er-g2-test.log 2>&1; echo "sbt exit=$?"`, at most twice. Do NOT run the full check.
- **Off limits:** core; build; policy and thresholds; queue selection; staging or committing; `pkill`; `timeout`.
- **Guard blocks:** report them verbatim and never retry.
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 contract, plus:
- an item table with the status and test names for each item;
- the run-ID fields set aside;
- the cumulative-cap design;
- the OkHttp retry finding;
- the real-data pass-path evidence;
- the updated live command;
- the test result line;
- every `date` reading.
