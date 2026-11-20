# Review R-ER-C2-2 (code-reviewer, read-only re-review, synthetic scope), 2026-11-17

**Verdict: REQUEST-CHANGES.** 0 BLOCKER, 0 MAJOR, 3 MINOR, 5 NIT. This is an AI verdict, not human acceptance. The reviewer ran no commands and relied on the orchestrator's check evidence (exit 0, hash `3ddd4d33…4a68a`).

## Resolved from R-ER-C2

| Finding | Status | Evidence |
|---|---|---|
| MAJOR-1 | yes | `Resolved.scala:388-427`; checked before any write, `ResolveRun.scala:238-244`. The crosswise mapping is correct for DB-M1. A sw1 outside the universe is not falsely rejected. |
| MAJOR-2 | yes | `ResolveRunSuite.scala:440-505` |
| MAJOR-3 | yes | `Resolved.scala:120-125`, with fixed check order (`ResolveRun.scala:245-251,283-290`) and no partial output |
| MINOR-1 | partial | see MINOR-B |
| MINOR-2 | partial | see MINOR-A |
| MINOR-3, MINOR-4, NIT-1..5 | yes | `ER.md:1256`; `ResolvedSuite.scala:132-380`; `ResolveRun.scala:70-88` |
| Invariants | yes | on the orchestrator's path evidence |

## New findings (owner: entity-resolution-engineer)

### MINOR

- **MINOR-A: the stale diagnostic is deleted after the run directory is published** (`ResolveRun.scala:717-723`).
  - If that delete fails, the run exits 1 although a valid run directory exists.
  - A rerun then fails write-once, and the stale diagnostic stays beside the run directory. This contradicts `ER.md:1245-1246` and is untested.
- **MINOR-B: an authorship's `sw1:` is not tied to its mention** (`Resolved.scala:351-363`, `:451-462`).
  - An authorship placing a mention on another produced work, with a consistent workId, passes F9.
- **MINOR-C: decision F9 is untested on link-refused and link-unchecked rewritten decisions.**
  - The O12 fixture (`ResolvedSuite.scala:443-483`) cites an unrealistic link that `decisionErrors` would reject.

### NIT

- **NIT-A:** stale stage-order documentation at `ER.md:1140-1143`, and Scaladoc at `ResolveRun.scala:222,226-229`.
- **NIT-B:** no runner-level test for a work collision, or for both collision kinds together.
- **NIT-C:** no negative test where both sides of a link fall on one side of the decision.
- **NIT-D:** the `produced` check (`Resolved.scala:347`) is O(authorships × works) and redundant with `ownWork`.
- **NIT-E:**
  - a crash between `createTempFile` and the move leaves a `_tmp-collisions-run=*.json` file that is never cleaned up;
  - if the diagnostic write fails, the generic catch hides the collision message.

## Policy questions

- **Q1:** should a record work ID carried by two work clusters with different representatives be detected? Interim answer: O14, fail.
- **Q2:** DP-5 needs an explicit option for work IDs. The 5 DOI-identical collisions in run g were never linked by any candidate.
