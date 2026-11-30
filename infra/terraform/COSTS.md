# Phases 14-16 cost estimates (H13-11)

Owner: infra-engineer. Work order I13-1 item 7. Written offline: **no Pricing API, no AWS call,
no documentation server** in this session. These are bounded estimates for approval decisions,
not quotes and not guaranteed prices (H12-G1).

Labels: **verified** = Phase 6 Pricing API, us-east-2 (README section 2, report I1), not
re-verified since; **[V10]** = STORAGE.md section 11 figures (N. Virginia, not us-east-2);
**[U]** = general knowledge, not re-read. The human checks every [U] price on the AWS pricing
page before the approval that enables the window.

**Limit.** The total project spending limit is **$25, including AWS and external APIs** (H13-11,
H12-G1), counted over the whole project, including what Phases 1-13 already spent. The existing
$25 MONTHLY AWS budget ("ScholarChain Monthly Cost Budget", A12-1) only alerts; it is not a hard
cap and does not stop anything. Spend to date is **[U]**: the human reads it in Billing (Cost
Explorer, all services, project start to today) before the first approval below.

## 1. Unit prices used

| Item | Price | Status |
|---|---|---|
| EMR node-hour, m5.xlarge (EC2 + EMR fee + public IPv4 + EBS) | $0.2554 | verified |
| Public IPv4 address | $0.005/h | verified (included in the EMR rate above) |
| Fargate x86, per vCPU-hour / per GB-hour | $0.04048 / $0.004445 | [U] |
| Interface endpoint, per endpoint per AZ-hour / per GB | $0.01 / $0.01 | [U] |
| Neptune db.t4g.medium instance-hour | not read; **bound $0.35/h** (db.r5.large example $0.348/h) | [U] bound from [V10] |
| Neptune storage / I/O | $0.10/GB-month / $0.20 per million | [V10] |
| DynamoDB on demand, per million write / read request units | $0.625 / $0.125 | [U] |
| S3 Vectors storage / PUT / queries | $0.06/GB-month / $0.20/GB / $2.50 per million | [V10] |
| S3 Standard storage | $0.023/GB-month | [U] |
| CloudWatch Logs ingestion | $0.50/GB | [U] |
| Secrets Manager secret | $0.40/month | [U] |
| SQS requests | first million per month free | [U] |
| Step Functions standard | $0.025 per 1,000 transitions | [U] |
| API Gateway HTTP API | $1.00 per million requests | [U] |
| Cloud Map private namespace (Route 53 hosted zone) | $0.50/month | [U] |
| ECR storage | $0.10/GB-month | [U] |
| Bedrock Titan Text Embeddings V2 | $0.02 per million input tokens | [U] |
| Bedrock Claude Haiku 4.5 (inference profile) | $1 per million input, $5 per million output tokens | [U] |
| EC2 t4g.micro on demand (loader host, IN14-4) / gp3 storage | about $0.0084/h / $0.08/GB-month | [U] |
| Session Manager sessions and port forwarding | no charge of its own (the SSM endpoints bill as interface endpoints) | [U] |

## 2. Hourly building blocks

| Block | Quantity (repository defaults) | Per hour |
|---|---|---|
| Runtime tasks, one per role | 2 x (1 vCPU, 2 GB) + 4 x (0.5 vCPU, 1 GB) = 4 vCPU, 8 GB | $0.162 + $0.036 = **$0.198** [U] |
| Runtime tasks, two per role (P8 maximum) | 8 vCPU, 16 GB | **$0.395** [U] |
| Interface endpoints | 6 services x 1 AZ (HD-8) | **$0.06** [U] |
| Neptune | 1 x db.t4g.medium | **at most $0.35** [U] |
| One-off loader task (HD-10 option D) | 1 vCPU, 2 GB | **$0.05** [U] |
| SSM loader host (Phase 14, IN14-4; README section 14.5, option D): EC2 + 8 GB gp3 | 1 x t4g.micro | **about $0.01** [U]; at most 2 h (self-terminates), so **at most $0.02** per window |
| SSM interface endpoints for the loader host | 3 services (ssm, ssmmessages, ec2messages) x 1 AZ | **$0.03** [U] (about $0.10 for a 3 h load slot, plus per-GB data, negligible for a port forward) |
| EMR, primary + 1 core | 2 x m5.xlarge | **$0.51** verified |
| EMR, managed-scaling maximum | 1 + 3 x m5.xlarge | **$1.02** verified |

A **forgotten runtime window** (6 tasks, 6 endpoints, Neptune) costs about **$0.61/h, $14.6/day**:
it alone exceeds the remaining project limit in under two days. Every window below therefore ends
with its teardown step inside the window's time bound. EMR clusters are bounded by their own idle
auto-termination (900 s) and step timeouts; Neptune, endpoints and tasks have no automatic stop.
The loader host is the only Phase 14 resource with a real self-stop (it terminates itself 2 h
after boot). Its SSM endpoints do not stop with it, and neither does anything else. Neptune's
`stop_by_utc` is a tag and a plan precondition only and stops nothing.

## 3. Billable windows

Hours are wall-clock hours while the resource exists. **Startup** is billed from creation (Neptune
creation about 20 minutes [U]; EMR provisioning up to 15 minutes [U]); **retry** is one full
repeat of the work part; **idle and cleanup** is the time between the end of the work and the
completed teardown apply.

| ID | Window (phase) | What bills | Startup | Work | Retry | Idle and cleanup | Hours | Rate | Estimate |
|---|---|---|---|---|---|---|---|---|---|
| W1 | Hadoop MapReduce on EMR, AG-09 (15) | EMR 2 nodes | in the cluster bound | cluster bound 91 min (run-bounded-pipeline.sh dry run) | 1 repeat | in the bound (idle termination 900 s) | 2 x 1.85 h worst case | $0.51 | **$1.88** (expected one attempt $0.94) |
| W2 | Spark graph run on EMR, GraphRun (14/15) | EMR 2 nodes | 15 min | step bound 47 min | 1 repeat | 15 min idle + 10 min shutdown | 2 x 1.45 h | $0.51 | **$1.48** (expected $0.74) |
| W3 | Embedding ingest, `RagCorpusMain ingest --queue sqs` (14) | Titan V2 (about 8,000 texts x 300 tokens = 2.4 M tokens), S3 Vectors PUT (about 40 MB), DynamoDB and S3 requests; SQS within the free tier | none | one pass | resume of failed batches only | none (no hourly resource) | — | per request | **$0.14 expected, bound $0.50** |
| W4 | Neptune load, deploy and smoke test (14) | Neptune, endpoints, loader task, then runtime tasks (one per role) | 20 min (Neptune) | load 1 h (loader task), deploy and smoke 1.5 h | 1 h | 30 min | 4.33 h | up to $0.66 | **$2.86** |
| W5 | Runtime elasticity and load tests (15) | runtime tasks at two per role, endpoints, Neptune; reload of the graph if Neptune was torn down after W4 | 20 min + 1 h reload | 2 h | 1 h | 30 min | 4.83 h | up to $0.805 | **$3.89** |
| W6 | EMR elasticity experiments, managed scaling (15) | EMR up to 4 nodes | in the bound | 3 runs x about 75 min | 1 repeat of one run | in the bound | 5 h at the maximum | $1.02 | **$5.10** bound (about $2.55 if scaling stays near 2 nodes) |
| W7 | Evaluation queries, offline synthesis (16) | runtime tasks (one per role), endpoints, Neptune | 20 min + 1 h reload if Neptune was torn down | 2 h | 0.5 h | 30 min | 4.33 h | up to $0.61 | **$2.64** |
| W8 | Live Bedrock synthesis for the evaluation (16), **only if separately approved** (H13-2: today offline only) | Claude Haiku 4.5: 200 queries x (4,000 input + 500 output tokens); Titan query embedding (negligible); S3 Vectors queries (1,000, negligible) | none | 200 queries | 50 % | none | — | per token | **$1.30 expected, bound $2.00** |
| W0 | Standing charges while resources exist (one month) | secret $0.40, ECR (5 images about 2 GB) $0.20, S3 storage of the base bucket and stores [U] $0.20, CloudWatch Logs storage and ingestion $0.10, Cloud Map only with ingress $0.50 | — | — | — | — | — | per month | **$0.90** (+$0.50 with ingress) |

Combining windows saves the repeated Neptune startup and graph reload: W4, W5 and W7 run back to
back in one Neptune lifetime (one 20-minute startup, no reload, the same work, retries and one
30-minute cleanup) cost about **$6.76** instead of **$9.39**, provided nothing idles between them
(each idle hour of that combined window costs about $0.61).

## 4. Totals against the $25 project limit

| Scenario | Windows | Estimate | + 20 % contingency |
|---|---|---|---|
| Minimum path (Phase 14 deploy and Phase 16 evaluation, offline synthesis, one EMR graph run) | W0, W2, W3, W4, W7 | $8.38 | **$10.06** |
| Full plan with EMR Hadoop, elasticity experiments, offline synthesis | W0-W7 | $19.25 | **$23.10** |
| Full plan plus live Bedrock synthesis | W0-W8 | $21.25 | **$25.50** |

**Reading.** The full plan with live synthesis exceeds the $25 limit **before** counting the
spend to date, and the full plan without it leaves about $1.90 for the spend to date. So:

- The human reads the spend to date first. Remaining headroom = $25 - spend to date. Every
  approval below states the window's bound and the headroom left after it.
- Recommended order of cuts if the headroom is short: W8 (live synthesis, optional under H13-2),
  then W6 (EMR elasticity at the scaling maximum: run fewer or smaller runs), then W1 (run the
  Hadoop stage locally if the work order allows), then combine W4, W5, W7.
- Each worst case assumes the retry happens; the expected cost without retries is about 30 %
  lower.

## 5. Per-window approval points (H13-11, H13-2)

Each window needs its own recorded human approval under `docs/agent-runs/` before the first
billable apply or call, naming: account (redacted in the repository, H13-7), Region us-east-2,
resources and flags, the window's cost bound from section 3, the maximum wall-clock time, the stop
time (Neptune `stop_by_utc`), and the headroom left after it.

| Window | Approval before | Stop condition and teardown inside the bound |
|---|---|---|
| W1, W2, W6 | the `emr-run` plan and apply (human); `run-bounded-pipeline.sh --cost-cap-usd` set to the window bound | step timeouts and idle termination; `emr-run` destroy afterwards (README section 6.1) |
| W3 | the `data` plan with `embedding_ingest_enabled = true` and `workflow` applied; Titan budget | ingest ends (attempt bounds, STORAGE.md section 16.4); role flag back to false |
| W4, W5, W7 | `neptune` with `neptune_enabled = true` and `stop_by_utc`; `network` with `interface_endpoints_enabled = true`; identity with `neptune_cluster_resource_id`; `runtime` with desired counts and `services_backend_ready`; deploy approval (deploy-engineer) | desired counts 0, endpoints off, `neptune_enabled = false`, each a reviewed plan and apply by the human before `stop_by_utc` |
| W8 | identity `model_invoke_enabled = true` with exact `generation_model_arns`, a services configuration with rag `mode = live` (service-engineer, human decision), and a token budget | query count reached or the budget bound; flag back to false |
| W0 | accepted with the first window; ends with `cleanup.sh` (human) and the README section 14.10 steps | — |

## 6. Not included

Data transfer out to the internet (none planned: no NAT, results fetched from S3 in small
volumes [U]); Neptune backups after deletion (`skip_final_snapshot` unless persistent); PITR (off
by default); Container Insights and the observability dashboard and alarms (off by default; about
$0.70-$3.90/month if enabled, README section 14.12); external non-AWS APIs (none in the
repository's runtime path; Voyage is not used, HD-2); any Neptune free trial (eligibility [U]).
