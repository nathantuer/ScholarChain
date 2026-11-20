# Review R-ER-D2a-2 (code-reviewer, read-only re-review, offline scope), 2026-11-17

**Verdict: APPROVE.** 0 BLOCKER, 0 MAJOR, 0 MINOR, 7 NIT. This is an AI verdict, not human acceptance. The reviewer ran nothing and relied on the orchestrator's check (exit 0, ER 407, `64b7c1ee…0abb`).

## Resolved from R-ER-D2a

| Finding | Evidence |
|---|---|
| MAJOR-1 | The lock is held around the whole read-modify-write (`AdjudicationRun.scala:199-252`). It is never broken and is released in `finally`. The duplicate checks run inside the lock. No time-of-check-to-time-of-use gap; no half-written state is visible. The concurrency test is sound. |
| MINOR-1..6 | All resolved: the v2 cache is live-only (`:296-319`); fallback codes are not sendable; sticky exhaustion; the `replayed` counter and invariant; correct cancel and cap; resealed and duplicate VALID entries fail closed. |
| N1 | mostly resolved (see NIT-5) |
| N2, N5 | resolved |
| N3, N4, N6, N7 | documented (see NIT-6) |
| Scope | no wiring, network, schema or core change |

## NITs (owner: entity-resolution-engineer; folded into ER-D2b)

- **NIT-1:** lock release does not check ownership. Use a random token in the lock file.
- **NIT-2:** a Live run pays for a call before it tries the cache lock. Check the lock before the first billable call.
- **NIT-3:** `AdjudicationCache.record` is public and the `Adjudicator` trait is unsealed. Make `record` `private[adjudication]`.
- **NIT-4:** `kind` and `billable` are independent. Reject inconsistent combinations.
- **NIT-5:** the N1 residue: the zero-budget replay assertion and `f2.calls == 0` are vacuous.
- **NIT-6:** the ER.md recovery text sends an unreadable store that has a manifest to the "no manifest" case, which could discard committed provenance. It needs a "preserve the files and escalate" instruction.
- **NIT-7:** the concurrency test's retry condition matches the release-failure message, and `join` results are ignored.

## Policy questions for the human

Interim answers are in O18.

- **P1:** a `mode=fake` run still produces `path:llm-adjudicated` decisions with WritePermits, and provenance does not record `adjudicatorKind`. Should provenance record the kind, or should non-Live decisions be refused?
- **P2:** sticky exhaustion also skips free cache hits. Keep it?
- **P3:** the sidecar stores only `responseSha256`, so `verify` cannot check the response's actual reason codes. Should the sidecar store them?
