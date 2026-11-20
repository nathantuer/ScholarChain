# ER-A: report and orchestrator verification

## Agent run

- **Owner:** entity-resolution-engineer. **Work order:** `work-order-ER-A-entity-resolution-engineer.md` (75 minutes, hard).
- **Outcome:** the agent session **terminated early because of an infrastructure fault**, not a code fault. The harness notification read: "Agent terminated early due to an API error: API Error: Can't reach the API server — check your internet or DNS (ENOTFOUND)". It had run for about 45 minutes (2,703 s) with 60 tool uses.
- **No §7 report was received.** The agent's own claims are therefore unavailable, and nothing below comes from the agent.
- The safety-classifier note on the notification ("claude-sonnet-5 … was unavailable") came from the same outage. The orchestrator verified the files directly instead.
- The human restored connectivity and asked for recovery (2026-11-15). After the outage, no sbt or Java process remained.

## Orchestrator inspection

**Files** (all untracked, all under `modules/entity-resolution/`; last write 22:19). No file outside the agent's owned path changed. No `gold-set/labels/` path exists.

| File | Lines |
|---|---|
| `ER.md` | 252 |
| `src/main/scala/scholarchain/er/normalize/CompareNormalization.scala` | 270 |
| `src/main/scala/scholarchain/er/exact/ExactIds.scala` | 383 |
| `src/main/scala/scholarchain/er/exact/ExactPolicy.scala` | 216 |
| `src/main/scala/scholarchain/er/decision/ExactDecisions.scala` | 139 |
| `src/main/scala/scholarchain/er/input/CuratedIndex.scala` | 239 |
| `src/test/scala/scholarchain/er/Fixtures.scala` and five suites | 880 |

**Deliverables against the work order:**

| # | Deliverable | Status | Evidence |
|---|---|---|---|
| 1 | `ER.md`: versions, O1/O3/O5 rules, authority classes, missing versus negative, conflict rule | Done | ER.md §1–§8 |
| 2 | `er-compare-norm-v1`: NFKC, case and diacritic folding, confusables, punctuation, core title and DOI reuse, structured names (order, initials, hyphens, DBLP suffix) | Done | ER.md §3; `CompareNormalizationSuite` (20 tests) |
| 3 | `er-exact-id-v1`: DOI, arXiv, ORCID, OpenAlex W and A, Semantic Scholar (paper, corpus, author), repository URL; authority classes; SAME/DIFFERENT/MISSING/INVALID; coverage reporting | Done | ER.md §4; `ExactIdSuite` (19 tests) |
| 4 | `er-exact-policy-v1`: CONFLICT and ACCEPTED rules, DIFFERENT alone is not a REJECT, the DOI-versions caveat, K1 conflict groups | Done | ER.md §5; `ExactPolicySuite` (16 tests) |
| 5 | v1 `MatchDecision` built per O1: md1, `path:exact-id`, `mc1:` cited, injected run ID and time, core validator | Done | ER.md §6; `ExactDecisionSuite` (11 tests; corrected from 10 after review R-ER-A NIT-11) |
| 6 | `CuratedIndex`: deterministic indexes from a curated root through core types; skipped and invalid input reported | Done | ER.md §7; `CuratedIndexSuite` (6 tests; corrected from 7 after review R-ER-A NIT-11) |
| — | At least 40 meaningful tests | Done | 72 |
| — | Final full check and §7 report | Not done by the agent (outage) | The orchestrator ran the check (below) |

**Partial or deferred items, as stated by the work itself:**
- Name particles are not recognised (ER.md §3.4, §8).
- Forge case folding is not verified against live services.
- `MENTION_PERSON_RECORD` has no person-record identifiers (X2).
- No output files are written yet (O5, ER.md §2). Writing them is planned for ER-B.

**Not yet done:** independent review of ER-A by code-reviewer. It is scheduled; ER-A is not accepted until then.

## Orchestrator verification (§8.2)

1. `sbt -batch "entityResolution/test"`: exit 0, 10 s, **Passed: Total 72, Failed 0**.
2. `sbt -batch check` (log in the session scratchpad, `er-a-orch-check.log`): **exit 0, 532 s**.
   - Python 360, core 384, hadoop 257, tests 34, entity-resolution 72.
   - markTestRun `inputs-sha256=b7312ddb4d953a7ce663370deb6405e78198035831ef2da2cfa25e6bd6e03ecd` over 324 relevant files: 313 at Phase 4 plus 11 new Scala files.
   - The hash was the same at build load, before tests and in the marker.

**Verdict:** the ER-A deliverables exist and pass the full check. ER-A is **verified pending review**. No recovery work order is needed for missing deliverables.
