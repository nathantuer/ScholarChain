# ER-D2b: adjudication settings and ResolveRun wiring (report and verification)

Assembled by the orchestrator. This is not human acceptance. Offline: no live implementation, no model call. Real runs are blocked on DP-5.

## Agent report (summary)

**Status: COMPLETE**, on the narrowed gate under the H16 pattern.

**Timing:** editing ran 00:26:16Z to about 00:41:22Z, about 14 of 40 minutes. One test run: 431 passed (+24, all in `AdjudicationWiringSuite`).

### Files

- **New:**
  - `adjudication/AdjudicationSettings.scala`
  - `src/main/resources/scholarchain/er/adjudication/adjudication.example.conf`. The orchestrator read it: placeholders only, with no model ID, region or credential values.
  - `src/test/.../adjudication/CacheSeed.scala`, the package-private test path for recording to the cache
  - `AdjudicationWiringSuite.scala`
- **Modified:**
  - `ResolveRun.scala`
  - `Adjudication.scala`, provenance fields only
  - `AdjudicationRun.scala`
  - `AdjudicatorSuite.scala`
  - `ER.md` §14.6 and §14.7

### What was delivered

- **Settings `er-adjudication-settings-v1`:** a flat `key = value` file. Every key is required, and none has a default:
  - `mode` (`disabled|replay` only, O18);
  - `model-id`, `region`, `prompt-version`;
  - the 4 budgets;
  - `cache-dir` and `provenance-dir`, which must be absolute and different.

  Key names containing secret, token, key, password or credential are rejected, except exactly `max-input-tokens` and `max-output-tokens`. Unknown, duplicate, missing and placeholder values are rejected. Errors name keys only, never values.
- **Wiring:**
  1. `decideAll` runs, unchanged.
  2. With the optional `--adjudication-settings=<path>` (an invalid file exits 2), the sendable decisions go through `AdjudicationRunner`, either Disabled or Replay (a live-only cache).
  3. `persistThenVerify` gives each decision a WritePermit; any failure fails the run before anything is written (H16 Q3).
  4. Decisions are replaced by md1; a duplicate or unknown md1 fails the run (O15 P1).
  5. The existing validation, cluster stage and conflict check, F9 and the atomic write run unchanged.

  Without the flag, the output bytes are identical, tested.
- **Manifest:**
  - eight adjudication policy versions;
  - parameters for the mode, model, region, prompt plus template sha256, the budgets, the write-permit count and the summary JSON;
  - the cache and provenance directories with their manifest sha256s, recorded as **parameters, not core RunInputs**. This deviates from the order's wording, to avoid a core change; see below.
- **O18:**
  - provenance v2 records `adjudicatorKind` and the response's decision and reason codes, and `verify` checks them;
  - a permit only for Live, or Replay of a Live entry.
- **R-ER-D2a-2 NIT-1..7:**
  - **NIT-1:** a token-owned lock (the token-mismatch release path is not tested directly);
  - **NIT-2:** the lock is checked before the first billable call;
  - **NIT-3:** `record` is private;
  - **NIT-4:** kind and billable are validated together;
  - **NIT-5:** the assertions are fixed;
  - **NIT-6:** the recovery text: an unreadable store with a manifest means preserve the files and escalate;
  - **NIT-7:** test hygiene.

### Band size (read-only, amended Validate step 2)

- The run-d part sha256 is `163912044e0aeb5c569e301de913fe59181f56397939b357ebe38d28d6ffd5c3`, which matches.
- **5,288 LLM_ELIGIBLE decisions out of 58,578:** 5,286 mention pairs and 2 work pairs. All are UNRESOLVED and probabilistic, with no never-sendable or authoritative-DIFFERENT code.
- This is an upper bound: exactId feature-level checks were not applied in the count. It sizes the DP-3 live-test proposal.

### Agent assumptions and risks

- **Stores recorded as manifest parameters, not core `RunInput`s.** RunInput feeds dataset-snapshot provenance, so using it would need a core change, which needs the human under H2.
- Side evidence sends the name, title, year and coauthors; venue and affiliations are not sent yet.
- **Provenance is persisted before the cluster stage.** A later failure, such as a DP-5 collision, leaves the entries behind, and a rerun into the same provenance directory then fails on the md1 (O15 P1). This is documented in §14.7: use a fresh provenance directory for a rerun.
- The lock is advisory.
- The conflict-rewrite test depends on the current cluster rules.

**Guard block (reported verbatim, not retried):** a read-only grep with glob-like characters was blocked as a possible marker write (a B3/B10 over-block). The agent read the file with the Read tool instead.

**Harness note:** a "stalled" notification arrived after the hand-back. All the files were last modified by 18:41:18 CST, before my check started at 18:42:21, so it is spurious.

## Orchestrator verification (§8.2, monitored per H16)

- **Path check:** exactly the 4 new and 5 modified files changed. No gold-set path. No sbt process left.
- **Full check:** `sbt -batch check > <scratchpad>/orch-er-d2b-check.log 2>&1`, 18:42:21 to 18:54:17 CST (700 s). **sbt exit=0.**

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | entity-resolution | 431 (was 407) | 0 |
  | hadoop | 257 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=37ec15dfdf730e5eb4358d4d0e9f17f7ace8e7b93c58e3b5009b5871305dafc6` over 370 files.
- **Stop hook:** it refused one turn while this check ran. The hook's run timed out after a lock wait and wrote no failure record.

## Next

- Review R-ER-D2b (read-only).
