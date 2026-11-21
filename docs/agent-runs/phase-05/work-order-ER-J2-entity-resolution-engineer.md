# Work order ER-J2: entity-resolution-engineer, repair R-ER-J1 (offline only)

**Authority:** H29 (decision-register.md, 2026-11-20). The review is `review-R-ER-J1.md`.

**No AWS, credentials, network or live calls.** Owner: entity-resolution-engineer, the only editing agent running. Keep every change limited to the items below.

## Items

1. **M1:** delete `BedrockAdjudicator.scala:57`, `System.err.println(s"DEBUG: ${e.getMessage}")`.
   - The transport failure keeps returning only `transport failure: <exception class>`, as the :55 comment and ER.md:2029 require.
   - Add no other logging. If a test can pin it cheaply, add one: a transport exception whose message contains a sentinel string gives a Left that does not contain the sentinel. Report whether stderr can be checked; do not build stderr capture machinery.
2. **M2 docs:** `BedrockBackend` is ratified (H29) as a deviation from DP3-B.
   - Update the Scaladoc at `BedrockAdjudicator.scala:169-175` and remove the orphaned duplicate block.
   - Update ER.md:2010, and any other ER.md text that names `BedrockMantleBackend` as the live client, to describe `BedrockBackend`.
   - In ER.md, record the deviation in one sentence citing H29.
   - Change no code behaviour for this item.
3. **The `AWS_BEARER_TOKEN_BEDROCK` precedence:**
   - **(a) Verify offline.** Read the SDK's `BedrockBackend` and its builder from the resolved jar in the local coursier or ivy cache, with `javap -c -p` or the sources jar if it is cached. No downloads; if it is not cached, say so. Report, with evidence, whether a bearer token in the environment overrides or ignores an explicit `awsCredentialsProvider`, and in which order the builder resolves them. See also `project/BuildPolicy.scala:163-164` (read only).
   - **(b) Handle safely, either way.** In live mode only, refuse to build the live client when `AWS_BEARER_TOKEN_BEDROCK` is set and non-empty, with a clear message telling the operator to unset it.
     - Fail closed, before any attempt journal write or send.
     - Implement it as a pure check over an injected environment map, so it is testable offline.
     - Tests: the variable set gives a refusal; unset or empty gives no refusal.
     - Document the rule in ER.md §14.8 (the live command and gate-record checklist): "unset AWS_BEARER_TOKEN_BEDROCK".
4. **m1:** a regression test for an INVALID cache entry followed by a VALID one with the same key and the same sha256.
   - Seed an INVALID entry at store level, simulating a pre-H28 record of fenced text. Then `record` the same raw text.
   - Assert that the cache holds two entries, one INVALID and one VALID, and that `lookupValid` returns `Some(raw)`.
   - Temp directories only.
5. **m2:** in the H28 live-then-replay test (`AdjudicatorSuite.scala` about 465-480), assert that the provenance `responseSha256` equals `sha256Hex(fenced text)` and equals the cache entry's `responseSha256`.

## Rules

- **No labels.** Never open, read, print or write anything under `gold-set/labels/`, the private queue root, or any real cache, provenance or journal directory. Never read environment secrets or credential files. Do not print the value of `AWS_BEARER_TOKEN_BEDROCK`; only test for its presence in an injected map.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools.
- **Do not change** stable IDs, thresholds, the policy, the queue, the cluster stage, prompts, the request format, the fence grammar (H28), the cache format, the live-call bounds, or the backend choice.
- **Budget: 30 minutes of editing, hard.** Run `date` at the start and after every 3 edits.
- **Validation:** run `sbt -batch "entityResolution/scalafmt; entityResolution/Test/scalafmt"` once at the end. Then run `sbt -batch "entityResolution/test" > <scratchpad>/er-j2-test.log 2>&1; echo "sbt exit=$?"`, at most twice. Before each sbt run, check with `ps` that no other sbt JVM is running; if one is, wait. No full check; the orchestrator runs it.
- **Off limits:** core; build files (`project/` is read-only); staging or committing; `pkill`; `timeout`.
- **Guard blocks:** report them verbatim and never retry.
- **Scratchpad:** `<scratchpad>`

## Report

The §7 contract, plus:
- an item table;
- the precedence evidence: the class, method and bytecode or source lines;
- the test names;
- the test result line;
- every `date` reading.
