# Phase 14 bounded live deployment plan (H14-22, H14-23). Preparation only

> **REVISION at 13:50 CST after S14-4 (agent-reports/S14-4.md).** The full runtime path below
> (Neptune → runtime → smoke test) is **blocked**. No in-VPC way to run `load-neptune` exists in any
> Terraform root, and no loader task exists. Building one means new Terraform (a loader host) or new
> code (a loader task with container credentials), plus a security review and a full check. That is
> estimated at 2.5-3 h before the graph is loaded, which passes the 18:15 teardown stop (S6). See
> "Options after S14-4" at the end. The original plan is kept below as a record.

Written 2026-11-29 at about 13:45 CST. All times are CST. Nothing here is authorised to run until
the human approves each gate. The read-only survey S14-4 (code paths for embeddings, Neptune load,
ER v1 acceptance and offline synthesis) is running; **its answers can change this plan** and are
gate D1.

## Feasibility assessment (honest)

- About 5 h 15 min remain to the 19:00 deadline for verified cleanup. The sequence below needs
  about 4 h 45 min, leaving **about 30 min of slack** if nothing fails.
- **Achievable only if** the first-hour checks pass:
  - AWS identity and spend;
  - the e301 S3 bucket is intact;
  - no code blocker in the embedding or query path (S14-4);
  - the mi2 repair passes on its first full check.
- Neptune creation, the image build and push, and the Neptune bulk load are the slow, uncertain
  steps.
- Realistic odds: an end-to-end evidence-backed query by about 17:30 is **possible but not likely
  without at least one surprise.** The time stops below decide; there are no prolonged repair
  cycles.
- **Not feasible today:** ER v2 regeneration (repair never started; it needs code, tests, a full
  check, the regeneration and an EMR or local Spark rebuild, so several hours). Use the verified
  historical ER v1 graph e301, labelled as such (H14-7). The current-data v2 evaluation stays
  disclosed as missing.

## Mandatory prerequisites (deployment cannot proceed without them)

| # | Item | Owner | Time | Depends on |
|---|---|---|---|---|
| M1 | Commit A: the existing Phase 14 repairs (commit-instructions.md), then push | Human | 15 min | — |
| M2 | G2(b): `aws sts get-caller-identity` in us-east-2. Record a redacted ARN and a role suitable for plan and apply | Human | 5 min | — |
| M3 | Spend to date (Billing or Cost Explorer). Headroom = $25 − spend must be **at least $7** (bound below + contingency) | Human | 5 min | M2 |
| M4 | e301 bucket check (read-only): `head-bucket`, the object count of 983, 70,677,599 bytes, the marker SHA `b53e254c…` | Human | 10 min | M2 |
| M5 | S14-4 survey: no code blocker in embeddings, load or query | Orchestrator (read-only agent) | running | — |
| M6 | mi2 repair (IN14-3 infra, T14-3 tests, full check 3, R-P14-3) | infra-engineer, test-engineer, orchestrator, code-reviewer | about 1 h 40 min | M1 approval |
| M7 | Commit B = **deployment commit** (mi2 repair plus its evidence), push, fresh clone, `package.sh`, image | Human | 45-60 min | M6 |
| M8 | Plans (human, `scripts/plan.sh` in `~/ScholarChain`): base (expect no changes), foundation, network (`interface_endpoints_enabled`, `ingress_enabled = true`, HD-1), identity, data (loader role; embedding ingest flag per S14-4), workflow (if S14-4 says ingest needs it), neptune (`neptune_enabled`, `stop_by_utc = 2026-11-30T00:45:00Z`) | Human; the orchestrator reviews the redacted summaries | 45 min | M2, M3 |
| M9 | Applies, wave 1 then Neptune, after the human signs each plan checksum | Human | 30 min + Neptune about 20 min | M8 |
| M10 | Data load in this order: `verify` → `load-dynamodb` → `load-entity-links` → `load-neptune` → embedding ingest (W3, **paid Titan calls: separate approval, bound $0.50**) → `activate --neptune-cluster-id … --confirm-run …` | Human | 40-60 min | M9, M7 if a loader task image is needed |
| M11 | Identity re-plan with `neptune_cluster_resource_id`; runtime plan with image tag = commit B, counts 0, then apply | Human | 25 min | M9, M7 |
| M12 | Deploy approval file (PLAN-SHA256 + commit B SHA), untracked under `docs/agent-runs/phase-14/`; `deploy.sh` run by the human (H14-13; disclosed against the deploy-engineer work order) | Human | 25 min | M11 |
| M13 | Smoke test with the **repaired** script; then queries, evidence, explain, an unsupported-claim test and demo recording | Human records; the orchestrator prepares commands | 30 min | M12 |
| M14 | `archive-evidence.sh`, then inventory before cleanup | Human | 15 min | M13 |
| M15 | Teardown: counts 0, then a destroy plan for each root and apply (human), Neptune deletion; inventory after; retained-resource explanation | Human | 40 min | M14 |

## Optional (not today unless the human approves; each costs time)

- Live Bedrock synthesis (W8). The deployed configuration fixes `mode = "offline"`
  (`application.aws.conf:72`), so live mode needs a service-engineer configuration change, identity
  `model_invoke_enabled` and `generation_model_arns`, and a token budget. It could join the M6 round
  under the same single full check, at **about +25 min** and about $0.10. **Recommendation: no.**
  Offline synthesis with evidence IDs and the verifier, if S14-4 confirms it, demonstrates criteria
  8 and 9 only partly. Disclose that.
- Alarms and observability root (`alarms_enabled`), about 10 min. Recommended only if time allows;
  the professor's gate mentions "no critical alarm".
- R-P14-2 mi1, mi3, nits; ER v2; elasticity (W5), which would need more Neptune time.

## Timeline (if every gate passes)

| Window | Track A: agents and orchestrator (local) | Track B: human |
|---|---|---|
| 13:45-14:15 | S14-4 survey | M1 commit A + push; M2, M3, M4 |
| 14:15 | **Gate D1, go/no-go** | |
| 14:15-14:40 | IN14-3 (infra-engineer) | M8 plans, wave 1 + neptune |
| 14:40-15:00 | T14-3 (test-engineer) | plan review with the orchestrator; sign checksums |
| 15:00-15:40 | Full check 3 + R-P14-3 | M9 wave-1 applies (15:00-15:30) |
| 15:40 | **Gate D2** | M9 Neptune apply (**billing starts**, about 20 min) |
| 15:45-16:30 | — | M7 commit B, clone, package, push image |
| 16:05-16:50 | — | M10 data load and ingest |
| 16:50-17:15 | — | M11 identity + runtime plan and apply |
| 17:15-17:40 | — | M12 deploy |
| 17:40-18:10 | — | M13 smoke test, queries, recording |
| 18:10-18:20 | — | M14 archive + inventory |
| 18:20-19:00 | — | M15 teardown, verified |

## Stop conditions (time-based and state-based)

| Stop | When | Condition | Action |
|---|---|---|---|
| S1 | 14:30 | Any of M2-M5 fails or is unknown (wrong account, headroom < $7, e301 bucket missing or changed, a code blocker in S14-4) | **No-go.** Return to the H14-21 local submission. Nothing billable has started. |
| S2 | 15:50 | Full check 3 not EXIT=0 or R-P14-3 not APPROVE | No smoke test with real credentials. Do not create Neptune. Destroy any wave-1 resources not needed (human). |
| S3 | 16:35 | Neptune not available, or the image not in ECR | Tear down Neptune and wave 1 (M15). |
| S4 | 17:15 | Data not loaded and activated (any loader refusal) | Capture the refusal as evidence, then teardown. No ad-hoc repairs. |
| S5 | 17:50 | Services not healthy, or the smoke test fails after one approved rollback attempt | Archive the evidence, then teardown. |
| S6 | **18:15, hard** | Whatever the state | Start M14/M15. Neptune `stop_by_utc` is 00:45Z (18:45). |
| S7 | Any time | Spend to date + the remaining bound > $25, or any unexpected destroy or replace in a plan | Stop. Ask the human. |

## Cost bound for today (COSTS.md §3, no EMR)

- W4: Neptune, endpoints, loader and runtime tasks, ≤ 4.3 h at up to $0.66/h ≈ **$2.86**.
- W3: Titan ingest **$0.50 bound**.
- Standing charges: W0 $0.90 plus $0.50 ingress (month, prorated).
- Total bound about **$4.80, or $5.75 with 20 % contingency.** Required headroom **≥ $7** (S1).

## Security rules kept

- No agent receives AWS credentials (H14-13).
- The account ID is redacted in every committed file.
- The API key comes only from Secrets Manager through the named environment variable, and is never
  printed.
- No smoke test with real credentials before mi2 is fixed (H14-20).
- The approval file binds the plan checksum and the commit B SHA.
- Clean-tree enforcement is unchanged.
- Cleanup does not delete grading evidence before its archive location is recorded.

## Options after S14-4 (decision for the human)

| Option | What runs live | Covers (criteria at README :2845-2858) | Time to verified cleanup | Cost bound | Odds by 19:00 |
|---|---|---|---|---|---|
| **P, live data plane (recommended)** | Human-applied `foundation`, `identity` and `data` (loader role, embedding ingest flag). From the laptop: `verify`, `load-dynamodb`, `load-entity-links`, `build-corpus`, `ingest --provider bedrock` (Titan, with live S3 Vectors smoke queries returning subject IDs), `ingest --verify`. No Neptune, no endpoints, no runtime | 6 (DynamoDB run and registry state), 7 (real embeddings stored and queried in S3 Vectors), real Titan calls, Terraform-created resources. **Not** 5, 8, 9 (live), 12 | About 3 h (about 14:15-17:15), with slack | ≤ $1 (Titan $0.14-0.50; DynamoDB and S3 Vectors writes cents; no hourly resource) | High, if the plans apply cleanly |
| F, full runtime | Option P **plus** a new loader host or task (infra-engineer Terraform or a storage-engineer code change, review, full check), then Neptune, the Neptune load, runtime, deploy and the smoke test | Adds 5, 8, and 9 offline | 5.5-6.5 h; passes 18:15 | about $6 | Low; not recommended |
| N, none | Nothing | — | 0 | $0 | — |

The full runtime path is blocked, so neither live LLM synthesis nor elasticity can run today: both
need the deployed runtime. Under option P, the real model calls are Titan embedding calls only.

If option P is chosen, the mi2 round (IN14-3, T14-3, full check 3) is **not on the critical path**:
there is no smoke test, image or commit B. IN14-3 finishes and its result is recorded. The human
decides whether T14-3 and full check 3 run this evening as a security fix.

### Option P sequence (CST)

| Time | Step | Who |
|---|---|---|
| 14:00-14:20 | Commit A + push; identity, spend and bucket checks; confirm the base bucket = the e301 bucket (base root output `bucket_name`, compared without printing it in evidence) | Human |
| 14:20-14:50 | Plans: base (expect no changes), foundation, identity, data (`loader_role_enabled = true`, `embedding_ingest_enabled = true`). The orchestrator reviews the redacted summaries | Human + orchestrator |
| **14:50** | **Gate P1:** W3 approval (Titan ≤ $0.50) and approval of the human-run applies, with headroom verified | Human |
| 14:50-15:15 | Human applies the signed plans | Human |
| 15:15-15:45 | Private configs (storage loader, rag ingest; `neptune.endpoint` is a syntactically valid placeholder host, never contacted). `verify`, `load-dynamodb`, `load-entity-links` | Human; the orchestrator prepares the exact commands |
| 15:45-16:30 | `build-corpus`, `ingest --provider bedrock` (records `costAndObjects`, `smokeQueries`), `ingest --verify` | Human |
| 16:30-16:50 | Evidence: the ingest JSON reports, DynamoDB registry and run records (read-only `get-item`), S3 Vectors counts. Record the demo; `archive-evidence.sh` | Human |
| 16:50-17:30 | Inventory, then the cleanup decision: remove `data`, `identity` and `foundation` with reviewed teardown plans (DynamoDB tables and vector bucket deleted), **or** retain them with an explanation and a cleanup date (a few cents a month). Inventory after | Human |

Stops:
- P-S1, 14:30: a read-only check fails.
- P-S2, 15:15: a plan is unexpected, or an apply fails → stop and inventory.
- P-S3, 16:30: ingest has not succeeded → keep what was measured, then clean up.
- P-S4: 17:30 hard cleanup start.
- S7 (budget) applies throughout.
