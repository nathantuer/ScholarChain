# Review R-ER-G1 (code-reviewer, read-only), 2026-11-19

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: APPROVE.** 3 MINOR, 4 NIT; none blocks Phase 5. MINOR-1 should be fixed before any live run.

The reviewer relied on the orchestrator's check: exit 0, ER 612, marker `cec8173e…6da7`.

## Verified (pass)

1. **Security.**
   - No credential is read in code (`DefaultCredentialsProvider` at run time), and `fromEnv` is used nowhere.
   - Fault texts name only the exception class, and a test pins this.
   - The real client is built only in `live()`, and tests inject a scripted transport.
   - The 40-call and concurrency-2 caps are enforced in code and tested. The budget guard charges every attempt, including the retry.
   - The example configuration holds placeholders only, and a test pins this.
2. **README.**
   - The request carries only the model, `max_tokens` 12288 and the canonical prompt.
   - Replies go through the unchanged validator. Refusal, empty and non-text replies are invalid.
   - ABSTAIN is preserved, the cache key is unchanged, and the cache is consulted before use in live mode.
3. **Targeted mode.** Only listed, sendable items are sent; unknown IDs fail closed and unlisted decisions are unchanged. `labels` path segments are refused, and the leakage guards are intact.
4. **`er-eval-compat-v1`.** It refuses fake and disabled runs, untargeted changes, a different base run and a mismatched list. It is recorded in `evaluation.json`. Behaviour is unchanged without the flags, and the label gate runs first.
5. **Fake mode cannot contaminate a live cache or an evaluable run.**
6. **Scope** is clean: 23 new tests.

## Findings

- **MINOR-1.** `Compatibility.scala:125` requires `path:llm-adjudicated` on every changed decision. A targeted pair that falls back (`LLM_INVALID_OUTPUT`, `LLM_BUDGET_EXHAUSTED`, `LLM_CACHE_MISS`; `Adjudication.scala:611-623`) makes the whole live run unevaluable, and a replay does not help. Fix before the live run.
- **MINOR-2.** The adjudicated run reuses the base run ID (`Compatibility.scala:72-76`; ER.md:2112-2117). Two run directories then share one `run1:` ID. The link to the base run is inferred, not recorded. (HQ1)
- **MINOR-3.** Live mode does not require `--adjudicate-only` (`ResolveRun.scala:457, 499`). An untargeted live run would spend its calls in `decisionId` order. (HQ2)
- **NIT-1.** Stale comments: `AdjudicationSettings.scala:55-56` and `ResolveRun.scala:260, 436, 542-543`.
- **NIT-2.** Missing compatibility tests: disabled mode, a different run ID, a different inputs or parent run, a different parameters or policy, and a different `md1:` set.
- **NIT-3.** Nothing pins `maxRetries(0)` or the client construction, and OkHttp's transport-level retry on connection failure is unverified.
- **NIT-4.** The list is not checked against the `QueueLlmBandList` selection, so a hand-picked list would pass. (HQ4)

## Human questions, with the orchestrator's interim choices (conservative, within the H23 L1 scope; PROPOSED; the human may override)

- **HQ1.** The adjudicated run gets a **new run ID**, and its manifest records `adjudication.base-run` explicitly. Comparison sets `runId` aside. This preserves stable-ID provenance for Phase 6.
- **HQ2.** `mode = live` **requires** `--adjudicate-only`. Only L1 is approved.
- **HQ3.** The 40-call cap becomes **cumulative** across reruns that share a cache or provenance directory. A live run counts the live calls already recorded there and refuses to exceed the cap.
- **HQ4.** The compatibility rule **requires** the list to equal the `QueueLlmBandList` selection recomputed from the sealed `strata.jsonl` and the base run.
