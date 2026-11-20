# Work order ER-G1: entity-resolution-engineer, the Bedrock adjudicator and targeted adjudication (offline only)

**Authority:**
- **H23**: targeted LLM evaluation (L1) approved in principle; prepare the DP-3 implementation and offline tests.
- **DP3-B**: the Anthropic Java SDK 2.75.0 with `anthropic-java-bedrock`, which contains `com.anthropic.bedrock.backends.BedrockMantleBackend` and `BedrockBackend`.

**No AWS call, no credentials, no network, no spending.** The live run is a later, separate human approval, executed by the human.

Owner: entity-resolution-engineer, the only editing agent running.

## Read first

- ER.md §14 (adjudication: the `Adjudicator` trait, `AdjudicationRunner`, budget guard, cache, replay, the strict schema validator, and the §14.7 settings and `ResolveRun` wiring).
- `adjudication/*.scala` and `ResolveRun.scala`.
- `decision-packages.md` DP-3 (verification plan).
- `work-order-DP3-B-build-engineer.md` and the R-DP3B review, which the orchestrator will paste into the ledger.
- **SDK usage, never guessed.** The orchestrator's Claude API reference says the following about Scala and the Java SDK:
  - The client is `AnthropicOkHttpClient.builder().backend(BedrockMantleBackend.fromEnv()).build()`, with the backend in `com.anthropic.bedrock.backends`.
  - Bedrock model IDs take an `anthropic.` prefix, or an inference-profile ID. The model ID is configuration only (`model-id`).
  - SDK releases below 3.0.0 send the older API version. Keep the pin, and do **not** set `temperature`, `top_p` or `top_k` unless the existing prompt template already does. Do not add new request parameters.
  - Any class or method name you are unsure of must be found with `jar tf` or `javap` on the resolved 2.75.0 jars in the Coursier cache. Write the code, then let the compiler correct the names. Do not run reflection programs.

## Items

### 1. `BedrockAdjudicator`

- A `Live`, billable implementation of the existing `Adjudicator` trait. It builds the SDK client from the settings `region` and the standard AWS credential chain at run time. No credential is read in code or written to a log or the cache.
- It sends exactly the existing canonical request (template, prompt version) and returns the raw text, so that the existing strict schema validator, retry rule, budget guard, cache-before-use and provenance all apply unchanged.
- It reads token usage from the response's usage fields into the run summary.
- Errors map to the existing outcomes: invalid output, budget exhausted, and so on. Network or API failures are counted, never silently retried beyond the existing rule.
- Make it reachable from `ResolveRun` only through a new settings `mode = live` (PROPOSED), alongside `disabled`, `replay` and `fake`.
  - `live` requires every budget key, and `max-calls` must be at most 40 (the L1 cap; PROPOSED, the human may change it).
  - `max-concurrency` must be at most 2.

### 2. Targeted adjudication (L1)

- A new optional `ResolveRun` argument `--adjudicate-only=<file>`. The file lists `mc1:` candidate IDs, one per line, sorted, with no duplicates.
- Only LLM-band decisions whose candidate is listed are sendable. Every other LLM-band decision stays UNRESOLVED, exactly as built.
- The list is selected by queue membership, never by labels. The runner must not read any labels path; the leakage guards must still pass.
- Add a small read-only tool, `scholarchain.er.tools.QueueLlmBandList`, that writes such a list.
  - It reads a sealed `strata.jsonl` and a resolution run's decisions, and selects the queue items whose primary stratum is the LLM-eligible one.
  - Its output path refuses any `labels` segment, as QueueRun's does.

### 3. Evaluation compatibility

- The queue manifest records the base run's `resolvedDecisionsSha256` (`Evaluation.scala:243`).
- Determine how EvaluateRun treats a **different** resolution run: the targeted, adjudicated run built from the same inputs.
- Implement and document (PROPOSED) a fail-closed rule that allows evaluating the adjudicated run against the sealed queue only when:
  - its run manifest names the base run and the same Hadoop inputs and policy;
  - its pairwise decisions outside the targeted list are byte-identical to the base run's;
  - the difference is recorded in `evaluation.json`.
- If this cannot be done safely within the budget, stop and report it as BLOCKED-ON, with the design, rather than weakening the check.

### 4. Offline proof

- **Unit tests** (no network): request building from the template; response parsing, including a schema-invalid response and a refusal-style or empty response; usage capture; and the settings rules for `live` (caps, required keys, a key containing "secret" or "token" rejected as before).
- **An end-to-end offline run** on real run-A inputs into the scratchpad: `mode = fake` with `--adjudicate-only` on the t360 LLM-band list, where `<private queue root>` is `<private queue root>/hp5-run-a-t360/sealed/strata.jsonl`. Show that:
  - only the listed items are sent, and the count is reported;
  - every other decision is byte-identical to h1;
  - EvaluateRun on that run with an empty labels directory still exits 4.
- **A prepared live command for the human** (not run): a settings template file `adjudication-live.example.conf` with placeholders only (no real model ID, no account details), and the exact `ResolveRun` command line. Put both in ER.md §14.8.

## Rules

- **Offline tests inject the client (R-DP3B2 NOTE-3).** Design `BedrockAdjudicator` so that its tests inject a fake client or transport. No test, untagged or otherwise, may build an SDK client from the environment (`fromEnv`) or call a real endpoint. The production path builds the real client only inside `mode = live`.
- **No network, AWS, credentials, or live calls.**
  - Tests use fakes and replays only; a real-client test must be tagged `RequiresAws` (excluded).
  - Never set or read AWS environment variables.
- **No labels.** Never write any `gold-set/labels/` path.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools. The tool and run outputs go to the scratchpad.
- **Budget: 45 minutes of editing, hard.** Run `date` at the start and after every 3 edits.
- **Validation:** `sbt -batch "entityResolution/test" > <scratchpad>/er-g1-test.log 2>&1; echo "sbt exit=$?"`, at most twice. Do NOT run the full check.
- **Off limits:** core; build files (BLOCKED-ON build-engineer if needed); policy values and thresholds; queue selection; staging or committing; `pkill`; `timeout`.
- **Guard blocks:** report them verbatim and never retry.
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 contract, plus:
- the class and method names used, and how each was verified;
- the new settings rules;
- the targeted-list count for t360;
- the evaluation-compatibility rule;
- the offline run evidence;
- the prepared live command;
- the `entityResolution/test` result line;
- every `date` reading.
