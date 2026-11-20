# ER-D1R3: repair of review R-ER-D1-3 under H16 and O16 (report and verification)

Assembled by the orchestrator. This is not human acceptance.

## Agent report (summary)

**Status: COMPLETE**, on the narrowed gate (`entityResolution/test` only).

**Timing:** editing ran 22:13:46 to about 22:16:17 UTC (about 3.5 minutes). One test run. No overrun.

**Files modified:**
- `Adjudication.scala`
- `AdjudicationSuite.scala`, 55 → 62 tests
- `ER.md` §10.5, §14.1 and §14.4

| Finding | Change |
|---|---|
| MINOR-B (O16) | `exactId.<ns> = -1` counts only if `ExactNamespace.fromKey(ns).forall(_.isAuthoritative)`. Supporting `repo-url` does not count; an unknown namespace fails closed. Tested: `repo-url` alone stays sendable and all 3 answers map; all 8 authoritative namespaces give a Left; an unknown key gives a Left. |
| NIT-E | An `EXACT_DIFFERENT_<label>` code is a violation for an authoritative or unknown label. `EXACT_DIFFERENT_REPO_URL` stays sendable. |
| NIT-F | `adjudicate` returns a Left unless `candidate.candidateId` is in `prior.provenance.sourceRecordIds`. |
| NIT-G | The 8k-depth test is now meaningful: ujson parses the input, and a deep `confidence` gives exactly the range error. `buildRequest` refuses a template other than the loaded one. |

**Agent risks:**
- The `adjudicate` scaladoc does not mention the NIT-F check (ER.md §14.4 documents it).
- The O16 points to change, if the human overrides, are `authoritativeOrUnknownKey` and `authoritativeOrUnknownLabel`.

**Harness note:** a "stalled" notification arrived after the hand-back. All 3 files were modified between 16:15:10 and 16:16:21 CST, before my check started, so it is spurious.

## Orchestrator verification (§8.2, monitored per H16)

- **Path check:** exactly the 3 reported files changed. No gold-set path. No sbt process left.
- **Full check:** `sbt -batch check > <scratchpad>/orch-er-d1r3-check.log 2>&1`, 16:17:35 to 16:28:03 CST (614 s). **sbt exit=0.**

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | entity-resolution | 351 (was 344) | 0 |
  | hadoop | 257 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=9be47bea62813ba01fa9628fbdbba66e6cafa24b320393d29696994869172aec` over 364 files.
- **Stop hook:** it refused one turn while this check ran. The hook's run timed out after a lock wait and wrote no failure record.

## Next

- Re-review R-ER-D1-4 (read-only), the H16 gate.
