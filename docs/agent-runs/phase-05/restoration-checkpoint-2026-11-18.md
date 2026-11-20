# Phase 5 restoration checkpoint, 2026-11-18 (session paused by the human)

Assembled by the orchestrator. This is not human acceptance. **No agent is running. No new work starts until the human returns.**

## 1. State at the pause

- **Editing agent:** none running. ER-E2a was stopped at a safe checkpoint on the human's instruction. It finished cleanly and left no partial edit and no temporary directory.
- **Test marker:** last written by the orchestrator's verified check, at `inputs-sha256=0572aa4c596b49bfe38a9d60292d9af9654ccf2cec7a7793d4bf92a5a6c4b697` (ER-E1R2).
  - It is now **stale**, because ER-E2a added one source file (`eval/Labels.scala`).
  - ER-E2a's `entityResolution/test` passed after that file was added: 497 passed, 0 failed (`<scratchpad>/er-e2a-test.log`).
  - **No full `sbt -batch check` has run on the current tree.** The Stop hook may run one at a turn end.
- **Gold labels:** none exist. No `labels` path exists in `modules/entity-resolution`; checked with `find` at the pause.
- **Nothing staged, committed or pushed.** No AWS calls, live model calls or downloads.

## 2. Where Phase 5 stands (AI-review level only; nothing is human-accepted)

| Slice | Status |
|---|---|
| ER-A, ER-B1, ER-B2, ER-C1, ER-C2 | AI review APPROVE. Real-data runs blocked on **DP-5**. |
| ER-D (offline adjudication: D1, D2a, D2b with repairs) | AI review APPROVE (R-ER-D1-4, R-ER-D2a-2, R-ER-D2b-2) |
| ER-E1 (queue generator and labeling protocol, with E1R and E1R2) | AI review APPROVE (R-ER-E1-3); the H17 gate is met |
| **ER-E2a** (evaluation harness core and leakage guards) | **In progress, paused.** Item 1 is partly done; items 2–9 are not started. |
| ER-E2b (threshold sensitivity, error analysis, caveats) | Not started |
| Real queue, real runs, NIT-3 part comparison, byte determinism on real data | Blocked on DP-5 |
| Live Bedrock test proposal | Not yet written. The band size is up to 5,288 pairs (from ER-D2b). |

## 3. ER-E2a progress (`work-order-ER-E2a-entity-resolution-engineer.md`)

**Agent timing:** 08:02:16 to 08:05:15 CST, about 3 minutes of the 40-minute budget. One of the two allowed test runs is used.

**File created:** `modules/entity-resolution/src/main/scala/scholarchain/er/eval/Labels.scala`, last modified 08:04:48 CST. It is complete and compiles, but nothing references it yet and **it has no tests**.

| Item | Status |
|---|---|
| 1. Label reader | **Partly done.** `Labels.read(dir)` reads only and uses the strict `Csv.parse`, stripping a leading BOM. It validates the header, the labels, dates (YYYY-MM-DD, a real date) and non-empty initials, requires a note on UNSURE, refuses duplicate item IDs across files, counts blank template rows as `blankRows`, and supports an optional freeze manifest `labels-manifest.json` = `{"files":{"<name>.csv":"<sha256>"}}` (a missing, extra or changed file is refused). **Not done:** its tests, including that the labels directory is unchanged after a run. |
| 2. Join and split recompute | Not started |
| 3. Refusal (`BLOCKED ON HUMAN LABELING`) | Not started |
| 4. Metrics and stratum weighting (O21 Q4) | Not started |
| 5. `EvaluateRun` | Not started |
| 6. Leakage guards | Not started |
| 7. R-ER-E1-3 NITs 1–4 | Not started |
| 8. Tests (at least 25) | 0 written |
| 9. ER.md §16 | Not started |

## 4. Exact next steps on resume

1. **The human decides** whether to re-dispatch ER-E2a. No §8.3 overrun occurred, so this is a normal continuation of the H17-gated order.
2. **Before re-dispatch, the orchestrator runs** `sbt -batch check > <scratchpad>/orch-pre-e2a-resume-check.log 2>&1` (§8.2) to bring the marker current with `Labels.scala` in the tree, and records the hash.
3. **Re-dispatch ER-E2a to entity-resolution-engineer:** a fresh 40-minute editing budget under the H16 pattern, with this checkpoint and the agent's design notes (§5) pasted in. Start with item 1's tests, then items 2–9 in order.
4. **Then:** the orchestrator's full check, review R-ER-E2a, any repairs, then ER-E2b.

## 5. ER-E2a design notes from the agent (not yet written; for the resumer)

- **Item 2** (`eval/Evaluation.scala`):
  - Read `sealed/strata.jsonl` and `queue-manifest.json`, and check the manifest's sha256 of the strata.
  - Recompute `ReviewQueue.splitOf(candidateId)` and `itemIdOf(candidateId)`. A mismatch is a refusal; an unknown itemId is a refusal.
  - Read the run with `QueueRun.readResolution(run, manifest.inputs.hadoopRun)`, and check its runId and part sha256s against the sealed `inputs`.
  - Join by `provenance.sourceRecordIds` containing the candidateId, with a pair fallback. Two decisions for one candidate are a refusal.
  - Kind comes from the stratum prefix, or from `sw1:` on both sides. Path comes from `rulesFired`, in the order llm-adjudicated, exact-id, deterministic-bibliographic, else probabilistic.
- **Item 3:**
  - Fewer than 200 non-UNSURE test labels: print `BLOCKED ON HUMAN LABELING` with the counts (total, dev/test, by label, blank rows) and write nothing.
  - `--partial` writes a report marked PARTIAL.
  - This check runs before decisions are read.
- **Item 4:**
  - Weighted rate p = K/W, with n_eff = W²/Σw² (Kish), and Wilson 95% (z = 1.959964) at (p, n_eff). With w = 1 this is exactly Wilson.
  - TP and FP from ACCEPTED. The recall denominator is all MATCH; UNRESOLVED and CONFLICT are non-accepts, reported as abstentions.
  - Coverage = (ACCEPTED + REJECTED) / total.
  - The confusion matrix is 4×2.
  - w_s = available_s / sampled_s.
  - Report per stratum, kind, path and kind×path. Pooled figures are labeled "sample, not a population estimate". Test split only.
- **Item 5,** `EvaluateRun --sealed --labels --resolution-run --output [--partial]`. Exit codes:
  - 0: written
  - 1: input, tamper or mismatch
  - 2: usage
  - 3: output refused (`safeOutput` plus a non-empty check before any input is read)
  - 4: BLOCKED
  - 5: PARTIAL

  The output is written atomically, through a temporary directory and a rename.
- **Item 6:**
  - a source scan of main sources outside `eval/` for `scholarchain.er.eval`, `gold-set/labels`, `labels-manifest` and `eval.Labels`;
  - a byte scan of `.class` and `.tasty` files outside `scholarchain/er/eval` for `scholarchain/er/eval`.
- **Item 7:**
  - **NIT 1:** reword ER.md:1983.
  - **NIT 2:** extend the LABELING.md §4 field list.
  - **NIT 3:** apply `printableAscii` to the real path in `safeOutput`.
  - **NIT 4:** mark both cautions PROPOSED.
- **Item 8:** synthetic helpers under `src/test/scala/scholarchain/er/eval/synthetic/`, in temporary directories. For the exit-0 fixture, build with `ReviewQueue.build(...)` and `QueueRun.write(...)` using the ReviewQueueSuite.scala:708-737 pattern, and assert `testItems >= 200`.

## 6. New decisions for the human (from ER-E2a)

- **The label-manifest format** `labels-manifest.json` = `{"files":{"<name>.csv":"<sha256>"}}`. The human writes this file.
- **The UNSURE-note rule:** UNSURE without a note refuses the whole label set (from LABELING.md §5). Keep it, or warn instead?
- **Weighting assumption:** labels are missing at random within each stratum.

## 7. Other open human decisions (unchanged)

- **DP-5**, covering researcher, work and record ID collisions. It blocks real runs and the real queue. Recommendation: (b), merge.
- **DP-4**: Phase 6 inputs and the ER-owned file layout.
- **The match-policy review** (O8, O9, reason codes, caps, budgets).
- **Interim answers to confirm or override:** O13–O22.
- **Labeling design:**
  - the preprint rule (PROPOSED);
  - the duplicate-ORCID UNSURE rule (R-ER-E1-3 Q1);
  - the DBLP-suffix wording;
  - the residual recomputation risk (R-ER-E1-3 Q2);
  - the queue size (O21 Q3).
- **The live Bedrock test proposal:** DP-3, sized at up to 5,288 pairs. No live calls without a specific authorization and budget.

## 8. Environment notes

- Five orchestrator checks today ran far longer than the usual ~10 minutes (59 minutes, about 49 minutes, about 7 hours, about 6.8 hours, and a 78-minute agent check). Each passed. The likely cause is host sleep, not verified.
- The Stop hook refuses turn ends while the marker is stale. Its own `sbt check` waits on a lock and times out without writing a failure record. This is expected under §8.3.
- Known guard over-blocks hit this session: B10 (`.*` words) and glob words in grep commands. Each was reported verbatim and never retried.
