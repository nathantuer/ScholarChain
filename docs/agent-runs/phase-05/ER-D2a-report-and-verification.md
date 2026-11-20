# ER-D2a: adjudicators, cache, provenance store and bounds (report and verification)

Assembled by the orchestrator. This is not human acceptance. Offline: no live implementation and no model call.

## Agent report (summary)

**Status: COMPLETE**, on the narrowed gate under the H16 pattern.

**Timing:** editing ran 16:35:47 to about 16:46 CST, about 11 of 40 minutes. Tests passed at 16:46:33. Two test runs: the first had 2 bugs in the tests themselves, fixed in the test file only.

**Files:**
- **New:**
  - `adjudication/AdjudicationRun.scala`
  - `AdjudicatorSuite.scala`, 35 tests
- **Modified:**
  - `Adjudication.scala`: fallback codes, `keepUnresolved`, NIT-J/K/L
  - `AdjudicationSuite.scala`: 65 tests, +3
  - `ER.md` §14.6 and the NIT notes

The template and schema resources, core, Pipeline, Clusters and ResolveRun are untouched.

### What was delivered

- **Adjudicators:** Fake, Replay (cache only; a miss gives `LLM_CACHE_MISS` without a call) and Disabled (`LLM_DISABLED`).
  - The pure `keepUnresolved(prior, code)` keeps the prior's md1 and adds no modelVersion. It **keeps `LLM_ELIGIBLE`**, an agent choice for policy review, and passes the core validator.
  - The fallback codes are `LLM_CACHE_MISS`, `LLM_DISABLED`, `LLM_BUDGET_EXHAUSTED` and `LLM_INVALID_OUTPUT`.
- **Cache key** (`er-adjudication-cache-key-v1`): sha256 over the header line, then length-prefixed `<len>:<value>\n` for the canonical request, the prompt version, the model ID and the policy version.
- **Sealed JSON Lines store**, shared by the cache and the provenance store:
  - a content-addressed entries file plus a manifest, written atomically with the manifest last;
  - a per-entry `entrySha256`;
  - full verification on read, failing closed;
  - superseded entries files stay on disk.
- **Cache** `er-adjudication-cache-v1`:
  - VALID and INVALID entries;
  - only a re-checked VALID entry is replayed;
  - a conflicting second VALID entry for the same key is refused.
- **Provenance** `er-adjudication-provenance-v1`:
  - one entry per decisionId (O15 P1);
  - `verify` checks the entry against the decision and the loaded template;
  - `persistThenVerify` returns a `WritePermit` with a private constructor, for ER-D2b (H16 Q3).
- **Bounds:**
  - only sendable pairs are adjudicated, in decisionId order;
  - a budget on calls and on input and output tokens; the estimate is `er-token-estimate-v1` = ceil(UTF-8 bytes / 4), and each call reserves the worst-case output of 12,288 tokens;
  - one retry;
  - a concurrency guard;
  - a run summary.

  A Fault, a request build error, a mapping Left (including `LLM_ROUTING_INTEGRITY_ERROR`) or an invalid stored response fails the whole run.
- **NIT-H..L:**
  - **H:** a work-pair repo-url test;
  - **I:** the ER.md count corrected;
  - **J:** the scaladoc;
  - **K:** the `buildRequest` candidateId check;
  - **L:** a uniqueness test.

**Agent risks:**
- The store hashes detect corruption, not a writer who recomputes them.
- Superseded files accumulate.
- A future live implementation must cap model output at the response limit.
- `keepUnresolved` keeping LLM_ELIGIBLE is a policy question.

## Orchestrator verification (§8.2, monitored per H16)

- **Path check:** exactly the 2 new and 3 modified files changed, last modified 16:39:31 to 16:46:11 CST. No gold-set path. No sbt process left.
- **Full check:** `sbt -batch check > <scratchpad>/orch-er-d2a-check.log 2>&1`, 16:47:17 to 17:46:30 CST. **sbt exit=0.**

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | entity-resolution | 389 (was 351) | 0 |
  | hadoop | 257 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=43a40cfb0650ae9c4491a537a4b0ece7dd6e655d3bd98b4c4fa7a7b5e2d07537` over 366 files.
- **Duration anomaly:** sbt took 3,542 s, against about 600 s normally. This is the third such slow run today: ER-C2R at about 7 hours, ER-D1R at 78 minutes, and now 59 minutes. Each time, unchanged inputs ran at normal speed elsewhere. The cause is environmental and not established; host sleep is likely but unverified. It does not affect the result. Under H16, the orchestrator's monitored check carries the duration; the agent stayed within its budget.

## Next

- Review R-ER-D2a (read-only).
