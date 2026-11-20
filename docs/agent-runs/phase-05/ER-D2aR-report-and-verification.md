# ER-D2aR: repair of review R-ER-D2a under O17 (report and verification)

Assembled by the orchestrator. This is not human acceptance.

## Agent report (summary)

**Status: COMPLETE**, on the narrowed gate under the H16 pattern.

**Timing:** editing ran 23:52:11Z to about 00:05:44Z, about 14 of 40 minutes. One test run.

**Files modified:**
- `AdjudicationRun.scala`
- `Adjudication.scala`
- `AdjudicatorSuite.scala`, 35 → 53 tests
- `ER.md` §14.6

| Finding | Fix |
|---|---|
| MAJOR-1 | `SealedJsonlStore.update` runs every read-modify-write under an exclusive `<name>.lock` (CREATE_NEW). A leftover lock fails closed with a manual-recovery message and is never broken. The lock is released in `finally`. Tests: a held lock, release after success and failure, a leftover lock, and 8 concurrent writers losing nothing. |
| MINOR-2 (O17 Q1) | `AdjudicatorKind` added. The cache is now `er-adjudication-cache-v2`, with `adjudicatorKind` on every entry. Only Live may record to or read from the cache; non-live entries fail closed. |
| MINOR-3 (O17 Q2) | Fallback codes make a prior not sendable within a run. `LLM_ELIGIBLE` is kept. |
| MINOR-4 (O17 Q4) | Exhaustion is sticky, including on a retry (N8). |
| MINOR-1 | A `replayed` counter. The summary invariant is enforced at run end. |
| MINOR-5 | `BudgetGuard` documented as single-threaded. `cancel` refunds a CacheMiss or Disabled result from a billable adjudicator. Output charged is capped at the reservation. |
| MINOR-6 | Tests: a resealed INVALID→VALID entry is never replayed; two VALID entries fail closed. |
| N1, N2, N5 | Meaningful replay-miss assertion; manifest format checked before any path use; `verify` checks the `@promptVersion` suffix and the reason-code set. |
| N3, N4, N6, N7 | Documented as known limits and recovery in ER.md §14.6. |

**Agent assumptions:**
- Sticky exhaustion also skips free cache lookups.
- A Fake run does not touch the cache.
- `adjudicatorKind` is declared by the implementation; tests use a Live test double.

**Agent risks:**
- The lock is advisory, and CREATE_NEW is not atomic on network file systems.
- The concurrency test depends on timing.
- A v1 cache now fails closed; none exist.

**Guard block (reported verbatim, not retried):** a read-only grep/wc Bash command was blocked as a possible marker write, a glob over-block of the B3/B10 kind. The agent read the files with the Read tool instead.

**Harness note:** a "stalled" notification arrived after the hand-back. The files were last modified at 18:05:48 CST at the latest, before my check started at 18:07:12, so it is spurious.

## Orchestrator verification (§8.2, monitored per H16)

- **Path check:** exactly the 4 reported files changed. No gold-set path. No stray lock files. No sbt process left.
- **Full check:** `sbt -batch check > <scratchpad>/orch-er-d2ar-check.log 2>&1`, 18:07:12 to 18:17:28 CST (605 s). **sbt exit=0.**

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | entity-resolution | 407 (was 389) | 0 |
  | hadoop | 257 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=64b7c1ee82caf1c362d40183684ab89abd73386e9b63d5659bd75de36f330abb` over 366 files.
- **Stop hook:** it refused one turn while this check ran. The hook's run timed out after a lock wait and wrote no failure record.

## Next

- Re-review R-ER-D2a-2 (read-only).
