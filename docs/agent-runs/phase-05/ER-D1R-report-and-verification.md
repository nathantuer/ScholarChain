# ER-D1R: repair of review R-ER-D1 (report and verification)

Assembled by the orchestrator. This is not human acceptance.

## Status and overrun (§8.3)

- **Agent STATUS: FAILED** because of a wall-clock overrun. The budget was 45 minutes, hard; the agent reported at about 86 minutes.
- **Editing:** 13:30:54 to 13:38:36, about 8 minutes, well before the 30-minute stop-editing point.
- **The overrun came entirely from the agent's final `sbt -batch check`:** 13:38:45 to 14:56:32, 4,660 s, exit 0. The cause is not established.
- **My rerun, with unchanged inputs, took a normal 563 s** (below), so the slowness was environmental, not in the code. Host sleep is again possible but not verified: my `pmset` sleep-log query was blocked by the guard as a possible marker write (an over-block) and was not retried.
- **Per §8.3 rule 3:** the overrun is recorded, and the human is asked before another editing agent starts on `modules/entity-resolution/**`. A read-only re-review edits nothing and is dispatched.

## Agent report (summary)

**Files modified:**
- `Adjudication.scala`
- `er-adjudication-prompt-v1.txt`, new sha256 `aaf453b2ec019ac56d2cb60f7c2f9fb4692ce24cec68501ef582f557a01a3f8f`, kept as v1 because ER-D1 was never released (agent assumption)
- `AdjudicationSuite.scala`, 28 → 47 tests
- `ER.md` §1 and §14.2–14.5

The schema resource is unchanged.

| Finding | Fix |
|---|---|
| MAJOR-1 | `duplicateKey` decodes every JSON escape and rejects a duplicate key at any depth. It fails closed. Tests: escaped duplicate ACCEPT-after-REJECT, escaped quote, whitespace around the colon, nested duplicate. |
| MINOR-1 | Base ineligibility (final, path, already adjudicated, not LLM_ELIGIBLE, never-sendable codes) is checked before O8. A non-sendable prior is always a Left. The O8 refusal stays as defense in depth, tested with priors built directly and with the pipeline shape BAND_CAPPED + AUTHORITATIVE_DIFFERENT. |
| MINOR-2 | Versioned limits `er-adjudication-limits-v1` are recorded in the request as `limitsVersion`. Texts are cut at a code-point boundary at 500 code points; lists keep 50 entries; a `truncatedFields` marker is added. Surrogate pairs are never split. |
| MINOR-3 | Every character above U+007E, plus `<`, `>` and `&`, is escaped as `\uXXXX`. The request is pure printable ASCII. |
| MINOR-4 | The injection test decodes and compares the full values. NaN, Infinity, `1e999`, a BOM and an unpaired surrogate are rejected; `-0` becomes 0.0. Schema sync now covers minItems, maxItems, uniqueItems and the bounds. |
| MINOR-5 | Core MatchDecision v1 cannot hold the provenance, so core is unchanged. `adjudicate` returns `AdjudicatedDecision(decision, AdjudicationProvenance)` with the template, request and response sha256, the versions, and the prior's ID, outcome, confidence, rules and codes. It is for an ER-D2 sidecar, documented in ER.md §14.5. |
| NIT-1..5 | Escapes text fixed; `-0` normalised; echoed text bounded to 200 code points; template delimiters checked exactly once and in order; `AdjudicationResponse` made a non-case class with a private constructor, so there is no `fromProduct`; a response is bound to its request by `requestSha256` and the field names. |

**Agent risks:**
- The provenance is in memory only until ER-D2 persists it.
- `AdjudicationRequest` still has a public `apply`, mitigated by the hash and prior checks.
- P1–P4 are pending the match-policy review.

**Deviation:** one compile-failure rerun of `entityResolution/test`.

## Orchestrator verification

- **Path check:** exactly the 4 reported files plus the marker. No gold-set path. No sbt process left.
- **§8.2:** `sbt -batch check > <scratchpad>/orch-er-d1r-check.log 2>&1`, 15:06:19 to 15:15:57 CST (563 s). **sbt exit=0.**

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | entity-resolution | 336 (was 317) | 0 |
  | hadoop | 257 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=2762c18f817e016c7fab84a79d57603225c1acc7289e02eb8b190d72b094a939` over 364 files, equal to the agent's.

## Next

- Re-review R-ER-D1-2 (read-only).
- Any further editing on these paths, including ER-D2, waits for the human's §8.3 decision.
