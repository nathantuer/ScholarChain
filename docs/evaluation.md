# ScholarChain evaluation (consolidated existing evidence)

This page consolidates evaluation evidence that already exists in the repository
([`submission-checklist.md`](agent-runs/phase-14/submission-checklist.md) §C). **No new run was made
for it.** Phase 15 (pipeline and elasticity experiments) was not executed, and Phase 16 evaluation
exists only as the offline evaluations on this page; no phase-15 or phase-16 run record exists
(F17-8 in [`phase-17/decision-register.md`](agent-runs/phase-17/decision-register.md)).

Results are kept in four separate categories: **real AWS execution** (Phase 14 live window, §10),
**local execution on PLACEHOLDER data** (§6), **real-data offline retrieval** with a lexical,
non-semantic embedder (§5), and **not demonstrated** (§11). `H14-NN` rows are in
[`phase-14/decision-register.md`](agent-runs/phase-14/decision-register.md).

## 1. Entity resolution

| Measure | Value | Source |
|---|---|---|
| Labelled pairs | 360 labelled by the human; 234 evaluated test pairs | [`phase-05-gate-record-DRAFT.md`](agent-runs/phase-05/phase-05-gate-record-DRAFT.md) |
| Weighted precision (Wilson 95 %) | 1.000 [0.885-1.000] | same (ER-H1 FULL) |
| Weighted recall | 0.688 [0.546-0.802] | same |
| F1 | 0.815 | same |
| Errors | 0 false positives, 64 false negatives; probabilistic-path recall 0.265 | same |
| Live LLM adjudication | PARTIAL: 11 of 17 targeted items VALID (6 accept, 3 reject, 2 abstain); 27 calls of a 40-call cap | [`phase-05-live-verification-record.md`](agent-runs/phase-05/phase-05-live-verification-record.md) |
| Replay of cached decisions | pooled P 1.000, R 0.725, F1 0.841; LLM row n = 4, P 1.000, R 0.793; "indicative only" | gate record addendum |
| ER v2 (`er-cluster-v2`) | **failed**: 426 F9 decision-reference errors; not evaluated | [`agent-reports/ER14-1.md`](agent-runs/phase-14/agent-reports/ER14-1.md) |

Threats (from the gate record): one labeller, blinding by protocol only; work cells of 1-5 items;
recall measured on emitted candidates only; cohort bias in the oversize blocks.

## 2. Hadoop and Spark execution

| Measure | Value | Source |
|---|---|---|
| Hadoop determinism | 610 of 614 files byte-identical across two same-run-ID runs | [`phase-04-acceptance-evidence.md`](agent-runs/phase-04/phase-04-acceptance-evidence.md) §2 |
| Hadoop rejects | dblp-extract 26, source-normalize 15, orcid-normalize 11 | same §3 |
| Spark on EMR (e301) | 1,288 stages, 11,009 tasks, 0 failed; application 418.8 s; step 536 s | [`emr-run-report-e301.md`](agent-runs/phase-06/emr-run-report-e301.md) §2-3 |
| EMR against local reference | 118 folders content-identical; 330 of 330 counters identical | same §4 |
| Path benchmark | 63 pairs, 75 queries; 0 asymmetric distances; 0 hops without an edge | same §5 |
| Final cost of e301 | estimate about $0.12; final billed cost unknown (never updated in the record) | same §2; [`phase-06/human-gate.md`](agent-runs/phase-06/human-gate.md) |

## 3. Graph metrics (headline window w1985-2026, e301)

C_r p50 4, p90 12, max 42; W_r p50 5, max 50; M_r max 28; 383 components, largest 54 (2.6 % of 2,105);
419 communities; max coreness 28; participation coefficient max 0.737, p99 0.5, mean 0.036
(`emr-run-report-e301.md` §5; full distributions in `emr-run-e301/metric-distributions-e301.txt`).

## 4. Storage

Local only ([`phase-07/human-gate.md`](agent-runs/phase-07/human-gate.md) §1): Neptune IDs equal the
Spark output IDs; every `COAUTHORED_WITH` edge traces to its works; DynamoDB access by GetItem or
Query only; loaders idempotent (created N, then unchanged N). **AWS integration tests were not run.**

Live (real AWS, Phase 14): DynamoDB 5,483 records created, 40 of 40 files verified, 0 rejected
(H14-43); Neptune bulk load 255,699 records, LOADED (H14-48, H14-50); graph run e301 ACTIVE in Neptune
and DynamoDB, 628 of 628 S3 files verified (H14-54). Entity-link load result: unknown (H14-50). No
query ever read these stores.

## 5. Embeddings and retrieval

Local only ([`phase-08/human-gate.md`](agent-runs/phase-08/human-gate.md)): 7,403 planned vectors from
e301; gates G1-G3 and G5 met on fakes; G4 retrieval smoke tests pass with the lexical offline embedder
(cross-window check weakened); `RetrievalLiveIT` not run.

Real-data offline retrieval (category 3): the rag dry run over the real e301 graph, shard 0/96,
planned and ingested 69 units into in-memory fakes; 5 of 5 smoke queries returned the expected
document at rank 1. **The embedder was the offline lexical hash, not a semantic model**
([`local-e2e-validation.md`](agent-runs/phase-14/local-e2e-validation.md), path B).

Live ingestion (real AWS, Phase 14): the first Titan attempt stopped with FAIL_FAST after 841 vectors
on HTTP 429 throttling (H14-51); the reduced, paced ingest wrote 432 vectors, 6 of 6 shards ingested
and verified (H14-54). **No retrieval quality was measured on Titan vectors**: no application query
ever read them.

## 6. Runtime answers

Offline ([`phase-09/acceptance-gate.md`](agent-runs/phase-09/acceptance-gate.md) §3): 36 of 36
benchmark questions in 11 categories; 356 of 356 graph retrieval checks; 21 of 21 semantic checks with
a stub retriever; 177 of 177 cross-module runtime tests. Through the API (Phase 10-11): benchmark 36 of
36 over HTTP; T10ApiBenchmarkSuite 38 of 38 ([`phase-11/human-gate.md`](agent-runs/phase-11/human-gate.md) §1).
Limits L9-4..L9-7: ranking questions with structural qualifiers are not fully supported.
Local end-to-end on **PLACEHOLDER** data (category 2): the services `local` role with the
`local-fixture` backend (8 fictional researchers) answered a coauthor query, VERIFIED with 2 claims and
2 evidence IDs that resolve, and a path query, VERIFIED with 2 hops
([`local-e2e-validation.md`](agent-runs/phase-14/local-e2e-validation.md), path A). Not real data.

Live groundedness, live unsupported-claim behaviour and latency: **not executed**; the deployed
services never started (H14-58, H14-59).

## 7. Adversarial testing

Phase 11: final `sbt -batch check` 4,177 passed, 0 failed, 8 ignored; 387 Python dataset tests OK;
findings repaired with rerun evidence, for example R-P11-1C MAJOR-1 (a rejected pair merged
transitively) repaired in ER11-1 ([`phase-11/human-gate.md`](agent-runs/phase-11/human-gate.md),
[`repair-record.md`](agent-runs/phase-11/repair-record.md)).

## 8. Agentic factory

| Measure (Phase 14) | Value | Source |
|---|---|---|
| Full checks | 4 run: 1 FAILED (EXIT=1, 4139 s), 2 PASSED (4,537 tests), 3 PASSED (4,578), 4 PASSED (4,585) | `docs/agent-runs/phase-14/verification/full-check-1..4.md` |
| Reviews | R-P14-1 REQUEST-CHANGES; R-P14-2 APPROVE (conditional, met); R-P14-3a APPROVE (IN14-4 security scope); R-P14-3b REQUEST-CHANGES; R-P14-3c APPROVE (conditional, met) | `docs/agent-runs/phase-14/reviews/` |
| Missing hand-backs | T14-1, T14-2 | [`decision-register.md`](agent-runs/phase-14/decision-register.md) |
| Budget overruns | T14-1 57 of 40 min; IN14-1 47 of 45 min | same |
| Stop-hook overlaps | during full checks 2, 3 and 4, each stopped at its budget | same |

Earlier phases' factory metrics (BLOCKED-ON events, findings, repair iterations, guard blocks) can be
counted from their ledgers; that count was not made here.

## 9. Reproducibility

- Last full check: EXIT=0, 4,585 tests, `inputs-sha256=f7d4cf21…b0c25b7e` over 803 files
  ([`full-check-4.md`](agent-runs/phase-14/verification/full-check-4.md)).
- Clean-checkout `sbt -batch check` at `985e03c`: succeeded about 22:30 CST on 2026-11-28, 4,500 Scala
  and 387 Python tests passed, 0 failures, 8 ignored. **Human-reported; not observed by the
  orchestrator** ([`human-reported-prerequisites.md`](agent-runs/phase-14/human-reported-prerequisites.md)).
- Fresh-clone `sbt -batch clean check` of `a51883b` (F17-2; `a51883b` equals `origin/main`): exit 0
  in 2297 s, 4,585 tests, 4,583 passed, 2 skipped, 8 ignored, 0 failed,
  `inputs-sha256=f7d4cf21…b0c25b7e` over 803 files, equal to full check 4. Observed by the
  orchestrator ([`fresh-clone-check.md`](agent-runs/phase-17/verification/fresh-clone-check.md)).
- On the same clean clone: `validate-agent-files.sh` 0 failures, 2 notes; `guard-selftest.sh` 293
  passed, 0 failed, 0 skipped (F17-3).

## 10. Live data plane (real AWS, Phase 14)

| Measure | Value | Source |
|---|---|---|
| DynamoDB load | 5,483 records, 0 rejected | H14-43 |
| Neptune bulk load | 255,699 records, LOADED | H14-48, H14-50 |
| Activation | e301 ACTIVE (Neptune, DynamoDB); 628/628 S3 files verified | H14-54 |
| Titan ingest | first attempt FAIL_FAST (429), 841 vectors; reduced ingest 432 vectors, 6/6 shards verified | H14-51, H14-54 |
| Image | scanned, scan gate passed, digest `sha256:5c3f820d…c53a` | H14-57, H14-58 |
| Deploy | 3 runs, all failed; tasks exit code 2 | H14-55..H14-59 |
| Cleanup | all roots except `base` destroyed; final inventory 03:03 CST | [`cleanup-evidence.md`](agent-runs/phase-14/cleanup-evidence.md) |
| Cost | provisional: Cost Explorer lagging; estimate about USD 6-7 | same, "Cost (provisional)" |

## 11. Performance and elasticity: not demonstrated

No performance evaluation and no elasticity demonstration exist. The planned latency sample and the
scale-out 1→2 and scale-in ([`option-f-plan.md`](agent-runs/phase-14/option-f-plan.md)) could not run
because no service task ever started (H14-58), and Phase 15 was not executed (F17-8). `experiments/`
and `load-tests/` hold only `.gitkeep`.
