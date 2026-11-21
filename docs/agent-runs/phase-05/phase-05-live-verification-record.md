# Phase 5 live Bedrock verification and targeted adjudication record (2026-11-20)

This is the separate live-run record that H27 Option B anticipated. The orchestrator assembled it from the attempt journals, caches, run logs and evidence snapshots it inspected read-only, plus the human's reports. Evidence directories are outside Git (P3); paths are redacted (H23). Fields marked [human] are the human's to complete.

**Result: PARTIAL.** 11 of the 17 targeted LLM-band items have VALID live decisions. 6 do not. A8 is not fully met (H32).

## Live attempts, all counted toward the 40-call project cap

| Run | Where | Journaled sends | Outcome | CloudWatch |
|---|---|---|---|---|
| First attempt (H28) | human terminal | 11 | 6 responses INVALID: valid JSON inside a ```json fence. Fixed by ER-J1 (H28) and ER-J2 (H29) | — |
| Verification | human terminal | 1 | 1 VALID accept; 58,578 decisions processed; 0 faults | 1 invocation (933 in, 226 out tokens) |
| H30 run 1 | orchestrator shell | 1 | Java SDK credentials error (`SdkClientException`); never reached Bedrock | no record |
| H30 run 2 | human terminal | 13 | 10 VALID; 1 item INVALID twice; the 13th send throttled (`RateLimitException`); fails closed, no output | 12 invocations + 1 throttle; 11,092 in, 3,056 out tokens; matches the journal |
| H31 sub-run 3a | human terminal | 1 | `PermissionDeniedException` on the first send; fails closed, no output; sub-run 3b not started | not checked (H31: no further AWS troubleshooting) |
| **Total** | | **27** | 13 of the 40 calls unused. No further calls are authorized in Phase 5 (H32) | |

- The 26 sends before sub-run 3a: the 12 earlier sends show 8 CloudWatch invocations, plus the 12 invocations and 1 throttle of run 2.
- **Throttling cause (H30 run 2):** the account quota "Cross-region model inference requests per minute for Anthropic Claude Haiku 4.5" is 10. The runner sent 13 requests in 17 s.
- **Permission denial (H31):** a 403 from Bedrock. Its cause was not investigated, per the human's instruction. Possible causes, unverified: expired or different credentials in the terminal, an IAM or SCP change, or model access. The journal line is counted as an attempt.

## The 17 targeted items

| Status | Items |
|---|---|
| VALID live decision, cached | 11: 6 accept, 3 reject, 2 abstain |
| INVALID twice (LLM_INVALID_OUTPUT): cited field names that do not exist (`feature.title.similarity`, `feature.title.MISSING`); its re-send in 3a was denied | 1 (md1:16f3…) |
| Throttled (run 2) | 1 (md1:bd9a…) |
| Never sent | 4 |

## Evidence integrity, checked read-only

- **Cache:** the current entries file `cache-entries-22ae8913…` (sha256 matches its name and the cache manifest) holds 13 entries: 11 VALID and 2 INVALID. It is identical before and after sub-run 3a (`diff -r` of the before snapshot against the live directory). The cache is append-only; no record was changed.
- **Journal:** 15 lines before 3a and 16 after. The only new line is attempt 1 for md1:16f3… at 04:44:11Z.
- **Snapshots** (private root): `p5-final-before-run3` and `p5-final-after-run3`. The after snapshot equals the live directory. The original first-attempt and verification evidence is backed up there unchanged.
- No run since the verification wrote an output or a provenance entry, because every failure fails closed.

## Offline evaluation of the cached decisions (no inference)

- **Replay run** …e7: mode `replay` on a copy of the same cache (entries sha256 `22ae8913…`), with the same 17-item list (sha256 `4c36d83c…24f4`) and base run h1. Exit 0, 0 calls. 17 sendable: 11 replayed, 6 cache misses.
  - Each of the 6 cache misses keeps its h1 base decision, LLM_CACHE_MISS.
  - Model `us.anthropic.claude-haiku-4-5-20251001-v1:0`, prompt `er-adjudication-prompt-v1`, policy `er-v1`.
- **EvaluateRun FULL `--base-run`** with the code after ER-K1: exit 0.
  - er-eval-compat-v3 passed against h1 (resolved-decisions `f41af6f3…d092`). The resolved-decisions of …e7 have sha256 `6f86a342…d254`.
  - Labels `d7e41618…17fa` unchanged; manifest verified; 234 evaluated test rows.
  - Outputs, outside Git: `evaluation.json` `c07e1720b29129dcd2564da7cb64559d368b9e71d1c905fde4dcee0749bcded6` and `evaluation.md` `4b69015effe3146301f2f7f5c053a185fc0102ec228c6f5180f20211e3ee34b7`.
  - These differ from the earlier preview only in the corrected threat text.

| Weighted (Wilson 95%) | n | Precision | Recall | F1 | h1 base, for comparison |
|---|---|---|---|---|---|
| Pooled | 234 | 1.000 [0.892-1.000] | 0.725 [0.585-0.832] | 0.841 | P 1.000, R 0.688, F1 0.815 |
| Probabilistic path | 192 | 1.000 [0.595-1.000] | 0.297 [0.146-0.511] | 0.458 | R 0.265 |
| LLM-adjudicated path | 4 | 1.000 [0.433-1.000] | 0.793 [0.327-0.968] | 0.885 | — |

LLM-adjudicated, sample: 3 of 4 labeled MATCH items accepted, 1 abstained. All 4 are researcher pairs; the work LLM row has n = 0.

### Coverage limits, stated in full

- **Only 11 of the 17 targeted items** were adjudicated; the other 6 keep their base decisions. The figures are therefore neither a full targeted LLM run nor an estimate for the LLM band as a whole (up to 5,288 pairs, DP-3).
- **The LLM row has n = 4 test items** (the other 13 items are dev, UNSURE or abstained). Its intervals are very wide, and it is indicative only.
- No NON_MATCH test item reached the LLM path, so its precision rests on 3 accepts.
- One model, one prompt version and one run. There is no repeat-run stability measure.
- The pooled gain over h1 comes from a handful of LLM accepts in high-weight cells; it is not evidence that the LLM path generalizes.

## Checklist (ER.md §14.8)

- **Run IDs:** e5 (H30 runs 1 and 2, and H31 3a; no output); e7 (offline replay). **Settings:** `adjudication.conf` (max-calls 9), `adjudication-3a.conf` (4), `adjudication-3b.conf` (5; never used).
- **Code state:** the H30 runs and sub-run 3a ran after ER-J2. Sub-run 3a also ran after ER-K1, which changes only report text.
- **Attempt-journal line count, all live runs:** 27: 11 in the first-attempt journal, plus 16 in the final directory's journal, which began as a copy of the verification journal (1 line).
- **CloudWatch Invocations:** see the table. Sub-run 3a was not checked.
- **Cost:** [human]. Estimated well under $0.05: the recorded tokens are 12,025 input and 3,282 output (verification plus run 2), plus the first attempt's, which were not itemized here.
- **`AWS_BEARER_TOKEN_BEDROCK` unset:** the runner scripts unset it (H29), and the code refuses to run in live mode if it is set.
- **Captured stderr from the first attempt** checked for leaked service text before archiving (R-ER-J1): [human].

## Decision

- **Live LLM path verified end to end:** YES (one VALID call, and 10 more in H30 run 2). **Targeted 17-item evaluation complete:** NO: 11 of 17 (H32 deviation).
- **Date:** [human]. **Signed:** [human]
- **Commit hash:** [filled in after commit]; no Claude co-author trailer (H26).
