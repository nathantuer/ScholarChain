# Review R-ER-D1-4 (code-reviewer, read-only re-review, offline scope), 2026-11-17

**Verdict: APPROVE.** 0 BLOCKER, 0 MAJOR, 0 MINOR, 5 NIT. This is an AI verdict, not human acceptance. The reviewer ran nothing and relied on the orchestrator's check (exit 0, ER 351, `9be47bea…2aec`), corroborated by the test report XML (62 tests, 0 failures).

This satisfies the H16 gate's "independent code-review approval" for ER-D1, which comprises ER-D1, ER-D1R, ER-D1R2 and ER-D1R3.

## Resolved from R-ER-D1-3

| Finding | Evidence |
|---|---|
| MINOR-B | `Adjudication.scala:574-575,606-611`. Checked against `ExactIds.scala:36-95`: 8 authoritative namespaces count, `repo-url` does not, and an unknown key fails closed. Tests at `Suite:660-690`. |
| NIT-E | `:581-592`. Consistent with `ExactPolicy.scala:133`. Labels are distinct. |
| NIT-F | `:684-685`. Every legitimate prior cites its candidate (`ExactDecisions.scala:165-167`). |
| NIT-G | `Suite:618-653`. `buildRequest` and `adjudicate` share `CurrentTemplate`. |

## Overall safety (reviewer)

- No LLM decision can be produced for a pair with an authoritative violation, the wrong pair, or the wrong run.
- No legitimate LLM_ELIGIBLE pair is refused: the pipeline caps or rejects every authoritative DIFFERENT (`Pipeline.scala:278,308,374-375,413`).

## NITs (owner: entity-resolution-engineer; folded into ER-D2a)

- **NIT-H:** the repo-url test uses a researcher fixture; a work-pair fixture would match the order.
- **NIT-I:** ER.md:1522 says "55 tests"; it is now 62.
- **NIT-J:** the `adjudicate` scaladoc omits the NIT-F check.
- **NIT-K:** `buildRequest` does not check `candidateId ∈ sourceRecordIds`, so a bad candidate costs at most a wasted call.
- **NIT-L:** the namespace lookups take the first match and depend on key and label uniqueness, which no test pins. Add a uniqueness test, or treat any authoritative match as a violation.

## Policy questions for the human

- **Q1:** confirm O16: only authoritative namespaces block; a supporting `repo-url` DIFFERENT stays sendable.
- **Q2:** fail closed on any negative `exactId` value, not only on -1? The pipeline writes only 1, -1 or 0 today.
- **Q3:** `er-adjudication-map-v1` changed again without a version bump. It is frozen at the first ER-D2 run (O16).
