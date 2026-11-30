# ScholarChain service limits, quotas and caps

Configured bounds as they stand at commit `a51883b`, each with its source. These are configuration
and policy values, not measurements. **No live latency or throughput was ever measured**: the
deployed services never started (H14-58, H14-59 in
[`phase-14/decision-register.md`](agent-runs/phase-14/decision-register.md)). One live limit was
observed: Titan Embed V2 throttled (HTTP 429) at about 3.4 calls per second in us-east-2 (H14-51; see §4). Prices are in
[`infra/terraform/COSTS.md`](../infra/terraform/COSTS.md) and are estimates, many labelled `[U]` there.

## 1. Runtime services (defaults, [`SERVICES.md`](../modules/services/SERVICES.md) §4)

| Limit | Value |
|---|---|
| Synchronous query deadline | `query.sync-timeout-ms` 30 s; then 504 `WORKFLOW_TIMEOUT` |
| Workflow pool | `query.workflow-threads` 4, no queue |
| Asynchronous job | `worker.job-timeout-ms` 120 s |
| Store call | `store.timeout-ms` 5 s, `store.threads` 16, 1 retry, 100 ms backoff (retryable classes only) |
| Circuit breakers | open after 5 consecutive downstream failures, open 30 s |
| Rate limit per API key | 20 requests/s, burst 40; 429 `RATE_LIMITED` |
| HTTP | 16 handler threads, queue 64, then 429 `SERVICE_SATURATED`; body at most 64 KiB |
| Graph exploration | `depth` 1..3, `limit` 1..200, 1..5 edge types, frontier 1,000 nodes per hop, cursor ≤ 4,096 characters |

## 2. Runtime workflow and Bedrock (live configuration)

Source: `modules/services/src/main/resources/scholarchain/services/application.aws.conf` (Sv14-1, Sv14-2).

| Limit | Value |
|---|---|
| Output tokens per synthesis call | `budgets.max-output-tokens = 1024` (the effective bound) |
| `bedrock.max-tokens` | 1024, **not read** by ModelSynthesizer (dead key, R-P14-3b MA1; rag-engineer follow-up) |
| One Bedrock API call | `api-call-timeout-seconds = 9` (Converse and the Titan query embed); the SDK does not retry |
| Stage and total budgets | `budgets.stage-timeout-ms` 10 s (advisory), `budgets.total-timeout-ms` 60 s |
| Planner | grammar planner only; `planner.llm-enabled = true` fails startup (L9-7) |
| Model | `us.anthropic.claude-haiku-4-5-20251001-v1:0`, `us-east-2`, temperature 0 |
| Account quota (observed in Phase 5) | 10 cross-Region inference requests per minute for Claude Haiku 4.5; 13 requests in 17 s were throttled ([`phase-05-live-verification-record.md`](agent-runs/phase-05/phase-05-live-verification-record.md)) |

The comment in the configuration notes that a synchronous query can still end in 504 in the worst
case (three 9 s attempts plus the Titan embed and store reads).

## 3. Deployment and capacity

| Limit | Value | Source |
|---|---|---|
| ECS desired count per role | 0..2 (more needs human thresholds, P8) | `scripts/deploy.sh` header line 17 |
| Default desired counts | 0 | [`infra/terraform/README.md`](../infra/terraform/README.md) §14.10 |
| Loader host lifetime | terminates itself 120 min after boot | [`human-commands-f.md`](agent-runs/phase-14/human-commands-f.md) §3 |
| Neptune automatic stop | **none**; `stop_by_utc` is a tag and plan precondition only | H14-26, [`option-f-plan.md`](agent-runs/phase-14/option-f-plan.md) |
| EMR bounded run | step timeout 2,700 s, fetch timeout 300 s, kill-after 120 s, idle auto-termination ≤ 3,600 s, cost cap 0.01..25.00 USD | `scripts/run-bounded-pipeline.sh` header |
| Smoke test | total 180 s, per request 35 s (defaults) | `scripts/smoke-test.sh` header |

## 4. Project and agent-system caps

| Cap | Value | Source |
|---|---|---|
| Total project spend, AWS and external APIs | $25 | [`COSTS.md`](../infra/terraform/COSTS.md) |
| Live window bound | $8.25 with contingency; stop when spend plus remaining bound > $12 | H14-32 |
| Titan ingest (W3) | $0.50, raised to $3.00 including retries | H14-24, H14-47 |
| Titan Embed V2 on-demand rate (observed) | throttled at about 3.4 calls/s; the reduced ingest was paced to an average under about 1 call/s | H14-51, H14-53 |
| Phase 5 live Bedrock calls | 40-call cap; 27 used | `phase-05-live-verification-record.md` |
| Dataset download without approval | 100 MB | [`docs/agents.md`](agents.md) §5 (P9) |
| Stop-hook `sbt check` budget | 840 s internal, 900 s settings timeout | [`docs/agents.md`](agents.md) §8 floor 2 |
| Guard command length | 64 KiB, longer commands blocked | [`docs/agents.md`](agents.md) §8 residual risks |

## 5. Data volumes of the bounded sample (run e301)

2,105 researchers, 542 works, 16,403 `COAUTHORED_WITH` export edges; Neptune load manifest 80 files /
29,300 records; DynamoDB 40 / 5,483; S3 Vectors 61 / 2,761; graph bucket 70,677,599 bytes
([`emr-run-report-e301.md`](agent-runs/phase-06/emr-run-report-e301.md) §5; H14-27). Phase 8 corpus:
7,403 vectors ([`phase-08/human-gate.md`](agent-runs/phase-08/human-gate.md) §3).
