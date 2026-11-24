# Review R-P8-3 (code-reviewer, read-only): delta re-review of repair-03, 04, 05, 06

Archived by the orchestrator from the reviewer's report (2026-11-24). Commands: none. Relied on the
orchestrator check (exit 0, 2,258 passed, 0 failed, 8 ignored, `ce6ff334…f137`).

**Verdict: APPROVE. 0 BLOCKER, 0 MAJOR, 0 new MINOR, 5 new NIT.**

| R-P8-2 finding | Status |
|---|---|
| N-MINOR-1 credential failures (storage, rag) | RESOLVED (`AwsErrors.scala:109-116, :138-182`; `Providers.scala:102-107`; tests) |
| N-MINOR-2 scaling procedure | RESOLVED (documented; unbuilt items listed: all-manifest `SLOT_KEY_CHANGED`, two-ingest-run test, 100k heap measurement) |
| N-MINOR-3 runbook | PARTIAL (commands match the CLI; one stale "`--shard` not exposed" line, NIT-A) |
| N-MINOR-4 Phase 7 loader grants | DEFERRED-TO-HUMAN (note at README :962-980) |
| N-MINOR-5 persist rejections | RESOLVED (`CorpusRejectedFile.scala`, put-if-absent before plan) |
| N-MINOR-6 store fatal test | RESOLVED |
| N-NIT-1, 2, 3, 4, 6, 7, 8 | RESOLVED |
| N-NIT-5 T8 injection assertion | OPEN (no order covered it; test-engineer) |

Specific checks PASS: credential detection never copies exception text; ordinary I/O stays
retryable (residual: the generic marker "token is expired" fails safe as FAIL_FAST);
`corpus-rejected.jsonl` holds IDs and reasons (bounded `detail`, NIT-D); runbook commands match;
ledger counters equal result counters (repair-06); cost lines cover every request; ownership.

New NIT: **A** README §11 stale `--shard` line, missing `corpusRejected` output, ingest
`STORE_ROOT_MISMATCH`, +1 PUT (infra); **B** `reportPutRequests` flat 4 (storage, documented); **C**
whole-graph exclusions repeat per shard (rag, documented); **D** `detail` free text (rag); **E**
DynamoDB priced line not asserted numerically (storage).
