# Review R-ER-D2a (code-reviewer, read-only, offline scope), 2026-11-17

**Verdict: REQUEST-CHANGES.** 0 BLOCKER, 1 MAJOR, 6 MINOR, 8 NIT. This is an AI verdict, not human acceptance. The reviewer ran nothing and relied on the orchestrator's check (exit 0, ER 389, `43a40cfb…7537`).

## Deliverables

| # | Deliverable | Result |
|---|---|---|
| 1 | Adjudicators and `keepUnresolved` | met, with MINOR-2 and MINOR-3. No live or network code. |
| 2 | Cache | met, with MAJOR-1. The key is unambiguous and covers all 4 inputs. Replay is VALID-only and re-validated. Reads fail closed. |
| 3 | Provenance, `verify`, `persistThenVerify` | met. `WritePermit` cannot be forged outside the package. `verify` covers the O15 fields. |
| 4 | Bounds | met, with MINOR-1, MINOR-4 and MINOR-5. No off-by-one. The summary adds up. |
| 5 | NITs H–L | resolved |
| 6 | ER.md §14.6 | present, with gaps |
| Tests | | 38 new (at least 25 required) |

## Findings (owner: entity-resolution-engineer)

- **MAJOR-1: no protection against concurrent writers** (`AdjudicationRun.scala:152-186,220-230,317-322`).
  - Every write is read, then write a whole new manifest, with no lock. The last manifest wins.
  - A provenance entry can be lost after its `WritePermit` was issued (breaking H16 Q3), and the duplicate checks (O15 P1) can be bypassed.
  - ER.md does not mention it.
- **MINOR-1:** replay hits are not counted in `cacheHits` (`:588-616`).
- **MINOR-2:** `FakeAdjudicator` is in main and billable. Its answers are recorded as VALID under any model ID and could later be replayed as genuine model output. Cache entries do not record which adjudicator produced them.
- **MINOR-3:** a decision kept by `keepUnresolved` is still sendable within a run (it keeps `LLM_ELIGIBLE`, and fallback codes are ignored by `baseIneligibility`). The audit trail could then be misleading.
- **MINOR-4:** budget exhaustion is first-fit, not "the remaining pairs are exhausted" as the order says.
- **MINOR-5:**
  - the concurrency guard has no effect, and `BudgetGuard` is not safe for concurrent use;
  - a CacheMiss or Disabled result from a billable adjudicator leaks a slot;
  - `release` does not cap the output charged.
- **MINOR-6:** untested paths: a fully resealed INVALID→VALID entry, and two VALID entries for one key.

### NIT

- **N1:** the replay "counting fake" assertion is vacuous.
- **N2:** the manifest's `entriesSha256` is used in a path before its format is checked; the manifest's key set and canonical form are not checked.
- **N3:** no fsync.
- **N4:** a first-write crash permanently blocks the store, and the recovery is undocumented.
- **N5:** `verify` does not check the modelVersion suffix or the reason-code subset.
- **N6:** a `WritePermit` is not bound to a store or run.
- **N7:** a manifest rollback passes the read checks (documented as no authenticity guarantee).
- **N8:** no test for a retry when the budget is exhausted.

## Policy questions for the human

Interim answers are in O17.

1. Should fake mode exist in production builds? Must its responses be barred from the shared cache?
2. Should `keepUnresolved` keep `LLM_ELIGIBLE`? Is a decision with a fallback code re-sendable within a run?
3. Should a single Fault, build error or mapping Left fail the whole run (as built), or only keep that pair UNRESOLVED?
4. Budget exhaustion: sticky or first-fit?
