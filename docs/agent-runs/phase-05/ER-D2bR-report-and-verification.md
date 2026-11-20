# ER-D2bR: repair of review R-ER-D2b under O19 (report and verification)

Assembled by the orchestrator. This is not human acceptance.

## Agent report (summary)

**Status: COMPLETE**, on the narrowed gate under the H16 pattern.

**Timing:** editing ran 01:02:41Z to about 01:13:20Z, about 11 of 40 minutes. One test run: 442 passed (+11).

**Files modified:**
- `ResolveRun.scala`
- `AdjudicationSettings.scala`
- `AdjudicationRun.scala`
- `Adjudication.scala` (a provenance `runId` field)
- `AdjudicationWiringSuite.scala` (35 tests)
- `AdjudicatorSuite.scala`
- `CacheSeed.scala`
- `ER.md` §14.6 and §14.7

| Finding | Fix |
|---|---|
| MINOR-2 | The key pattern `[a-z][a-z0-9-]*` is checked first. Any other line is reported by line number only. Tested with base64, non-ASCII, space and uppercase lines: no fragment of the line appears, and the error is ASCII. **Residual:** a secret made only of `[a-z0-9-]` before `=` could still be named as an unknown key. |
| MINOR-1 | `persistAllThenVerify`: one locked write per run, then a read and a verify of every entry, then the permits. All or nothing. Tested: one new entries file, and the permits equal the entries. |
| MINOR-3 and O19 Q3 | Provenance is now `v3`, with `runId`, which `verify` checks. ER.md §14.7 documents leftover entries and how to identify them. Tested: a verify failure after a persist issues no permit (store level); a failure on item k publishes nothing and leaves the store unchanged (run level). |
| NIT-1 | Adjudicated decisions enter only as `permit.decision`. `permitCheck` runs at the end of the stage and again before `write`. |
| NIT-2 | Documented as a known limit. |
| NIT-3 | The cache manifest hash is re-taken after replay and must be unchanged. |
| NIT-4 | Nested or overlapping cache, provenance, output and curated directories are rejected (lexical, on normalized paths). |
| NIT-5 | `notSendable` and `items` count the full decision set. |
| NIT-6 | Stale v1 references removed. |
| NIT-7 | `CodeVersion` is now `er-d2`; `adjudication-cache-key` is in `policyVersions`. |
| NIT-8 | The token-mismatch release is tested. |
| NIT-9 | The error prefix is added; `verify` uses the configured prompt version. |

**Not done:**
- A run-level verify-failure test (store level only; the run behaviour follows from the code).
- The unreachable duplicate and unknown md1 branches remain untested.

**Guard block (reported verbatim, not retried):** a read-only grep with a `.*` regex word was blocked (the B10 over-block).

## Orchestrator verification (§8.2, monitored per H16)

- **Path check:** exactly the 8 reported files changed, all last modified by 19:13:21 CST, before the check started. No gold-set path. No sbt process left.
- **Full check:** `sbt -batch check > <scratchpad>/orch-er-d2br-check.log 2>&1`, 19:14:55 to 20:04:30 CST. **sbt exit=0.**

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | entity-resolution | 442 (was 431) | 0 |
  | hadoop | 257 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=35dff795ac4c84a36a8da94e9cb3e4e8e8a393d41867f22b0ab7dcd1610e0e97` over 370 files.
- **Duration anomaly:** sbt took 2,959 s, the fourth environmental slow run today. The cause is not established, and it does not affect the result.

## Next

- Re-review R-ER-D2b-2 (read-only).
