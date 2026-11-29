# Phase 14 execution plan (orchestrator, preparation only)

Prepared 2026-11-28, about 22:40 CST, at commit `985e03c`. **Nothing here is authorised.** Each
gate `[G#]` is a separate recorded human approval in this directory. The table refines
`docs/agent-runs/phase-13/phase-14-preparation.md`, so read it with that file. Costs are
COSTS.md estimates. Prices are [U] until the human checks them.

## Professor's Phase 14 gate (README "Phase 14")

Before the work starts, the human:
- verifies the plan checksum;
- confirms the account and Region;
- confirms the cost bounds;
- confirms there is no unexplained destroy or replacement;
- approves the deploy command and the apply path.

The gate is met when:
- the services are healthy and ready;
- the image digests match the commit;
- a smoke query returns an evidence-backed response from bounded fixtures or loaded sample data;
- no critical alarm is active;
- the deployment report is archived.

## Scope

**Required (the gate):**
- the packaged image from the clean commit;
- reviewed and signed plans for every root that is applied;
- human applies;
- `/deploy` with the digest check;
- `smoke-test.sh --target aws`;
- one evidence-backed collaboration query;
- the deployment report, archived;
- teardown of hourly resources.

**Reduced scope, to disclose in the Phase 14 report:**

| Reduction | Implication |
|---|---|
| Graph from the existing local Hadoop curated inputs: ER v2 and Spark run locally (option L). No EMR run in Phase 14 | Meets "loaded sample data". EMR graph evidence moves to Phase 15, Experiments A and B |
| Offline answer synthesis: no Bedrock, `model_invoke_enabled = false` | The answer is assembled from evidence with no LLM. Live synthesis moves to Phase 16 if the budget allows |
| Semantic retrieval off: no S3 Vectors ingest, no corpus rebuild (G11-9 step 5 deferred) | Graph-only retrieval in the demo. G11-9 step 5 runs before Phase 15 Experiment E |
| One task per role, no autoscaling exercise | Elasticity is Phase 15 |
| Alarms: `alarms_enabled` defaults to false. **Recommendation:** enable them for W4, which costs cents prorated [U] | Without alarms, "no critical alarm active" is true only because no alarm exists. Disclose this if they stay off |

**Needs a new decision:**
- **HD-1.** The ingress stays disabled until compatibility is verified, but `smoke-test.sh --target aws`
  needs the API Gateway URL. So `network.ingress_enabled = true` is needed for W4. That adds Cloud Map at
  $0.50 a month plus request charges [U]. The human decides at [G6].

## Lanes that can run in parallel tonight (§8.3-safe)

- **Lane H (human, no AWS):** in the fresh clone, run `scripts/check.sh --skip-sbt` (about 5 min) and
  `scripts/package.sh` (about 15-30 min). Collect the evidence in human-reported-prerequisites.md. Read
  spend to date in the Billing console and check current prices (about 10 min).
- **Lane D (local data, no AWS):** entity-resolution-engineer runs ER under er-cluster-v2, with
  adjudication disabled as in h3, on the existing Hadoop inputs, and compares the result with h3.
  Then spark-engineer runs `GraphRun` with `--master local[*]` on that ER output. The two runs are
  sequential, and each work order states "writes nothing in the repository": outputs go to a work
  directory outside the repository. code-reviewer then reviews the comparison, which is read-only.
  Estimate 1-1.5 h.
- **Lane P (read-only AWS):** infra-engineer runs `sts get-caller-identity`, the Neptune read-only
  lookups (H13-16), then `scripts/plan.sh` for foundation, identity, data (`loader_role_enabled =
  true`), network (base), neptune, runtime and observability. code-reviewer reviews the redacted
  records. Estimate 1-1.5 h.
- Lane P is the only lane that writes plan records, and those are not relevant files under §8.1.
  Lane D writes nothing in the repository, so the lanes do not collide on the test gate. Lane D
  makes no AWS calls.

## Sequence

| Step | Action | Who | Duration | Cost | Gate | Rollback / stop rule |
|---|---|---|---|---|---|---|
| 1 | Lane H | Human | 30-45 min | 0 | — (already authorised) | package.sh failure: stop and route to build-engineer |
| 2 | Lane D | ER, then Spark engineer, then reviewer | 1-1.5 h | 0 | **[G2]** | A cluster delta against h3 that is not explained: stop, human decides |
| 3 | Lane P | infra-engineer, reviewer | 1-1.5 h | Read-only calls, about 0 | **[G2]** (same gate) | Any unexplained destroy or replace: do not apply |
| 4 | Sign the plan checksums; confirm account, Region and cost | Human | 15 min | 0 | **[G3]** | — |
| 5 | Apply set 1 (no hourly charge): foundation, identity, data with the loader role, network base; set the API-key-hash secret | Human | 20 min | W0 about $0.90/month | **[G4]** | Reapply with the previous plan; nothing is billed hourly |
| 6 | Upload the graph outputs to `output/graph`; register the run (StorageLoadMain) | Human, storage-engineer | 15 min | cents | **[G5]** | `abandon-load`; the S3 objects stay |
| 7 | **Open W4**, with a fixed `stop_by_utc` no more than 4.5 h after the start: network endpoints and ingress on; neptune on (about 20 min to create); identity re-plan with `neptune_cluster_resource_id`; loader task; mark the run ACTIVE | Human, storage-engineer | 1-1.5 h | about $0.61/h | **[G6]** (including HD-1 and alarms) | Load failure: `abandon-load`, then teardown (step 12) |
| 8 | Runtime plan and apply: `image_tag = <sha>`, `services_backend_ready = true`, counts 0; deploy approval file with the PLAN-SHA256 and the Git SHA | Human | 20 min | in W4 | **[G7]** | Reapply with counts 0 |
| 9 | `/deploy`: `deploy.sh … --runtime-plan-sha256 <sha256>`, ECR push, digest check, scale to 1 per role, wait for stable | deploy-engineer | 20-30 min | in W4 | under [G7] | `rollback.sh` with a recorded approval. On a first deploy there is no previous revision, so rollback means counts 0 |
| 10 | `smoke-test.sh --target aws --base-url <api url>`, then one collaboration query: `POST /v1/query`, `GET /v1/jobs/{id}`, `GET /v1/evidence/{id}` | deploy-engineer; human or experiment-engineer | 20-30 min | in W4, cents | **[G8]** | Smoke failure: collect evidence, rollback, teardown |
| 11 | Screen recording of steps 9-10. `archive-evidence.sh` into `docs/agent-runs/phase-14/` | Human records; deploy-engineer and orchestrator archive | 15-20 min | 0 | — | — |
| 12 | **Teardown before `stop_by_utc`:** runtime counts 0, `neptune_enabled = false`, endpoints off, ingress decided (off unless Phase 15 starts soon) | Human | 30 min | ends the hourly charges | **[G9]** | If it is not done by `stop_by_utc`, it takes priority over everything else |
| 13 | Billing check the next day; `cleanup.sh` scope (keep the W0 stores for Phases 15-16) | Human | 10 min | — | **[G10]** | — |

The gates differ from the earlier [A#] numbering:
- [G2] combines A2 and A5-L.
- [G3] = A3, [G4] = A4, [G6] = A6, [G7] = A7, [G8] = A8, [G9] = A9, [G10] = A10.
- [G5] is the upload and register step.

## Critical path and time

The critical path is Lane D, then step 6, then W4 (steps 7-12). Lane P has to finish before step 5,
and it runs in parallel with Lane D.

With nothing failing:
- G2 at 22:50;
- Lanes D and P finish around 00:20;
- steps 4-6 finish around 01:15;
- W4 runs from 01:15 to about 04:30 CST on Sunday 2026-11-29.

**Recommendation.** If step 6 is not done by about 01:30, stop there. Set 1 bills nothing by the
hour. Open W4 on Sunday morning instead. That still leaves Sunday afternoon and Monday for Phases
15-17 before Monday 20:00. Do not open a billable window you cannot watch to the end.

## Budget

- Phase 14: W4 $2.86 + W0 $0.90 + ingress $0.50 + option L a few cents ≈ **$4.30**.
- Remaining against $25: $25 − spend to date (unknown; read at step 1) − $4.30.
- Phase 15-16 needs, from COSTS.md: W1 $1.88 + W2 $1.48 (EMR), W5 $3.89, plus W3 and W7 from the
  $10.06 path.
- Stop rule: if spend to date plus the planned Phase 14-16 windows exceeds $25, stop and decide
  before [G6].

## Fallbacks

- No Docker build: stop, with build-engineer on the BuildKit issue. W4 stays closed.
- Lane D fails: use the Phase 6 graph only as labelled historical evidence. G11-9 forbids
  relabelling it as v2, so this needs a human decision.

## Addendum after G2(a) (H14-1..H14-4), 2026-11-28 about 23:00 CST

### AWS authentication: human-only commands (G2(b) prerequisite)

Only `AccountFullAccessRole` is known, and no read-only role is verified, so **no agent receives AWS
credentials for planning.** Recommended for tonight:
- The human runs `plan.sh` personally, from the main checkout.
- infra-engineer and code-reviewer review only the redacted plan records and the plan logs that
  the human hands over.

A read-only IAM role would be an IAM change. That means Terraform, a security review and a human
apply, which is too slow for tonight. It is deferred.

```bash
aws --version
aws configure list-profiles
aws configure list --profile <profile>        # source and Region; keys are masked
aws sso login --profile <profile>             # only if the profile is SSO-based
export AWS_PROFILE=<profile> AWS_REGION=us-east-2 AWS_DEFAULT_REGION=us-east-2
aws sts get-caller-identity --query '{Account:Account,Arn:Arn}' --output table
```

The Arn must show the expected role and the account must be the course account. Confirm the
account with step 1 of the planning wave: the `base` plan must show **No changes**. If it shows
creates, it is the wrong account or the wrong state, and you stop. Don't paste the account ID into
the conversation. The redacted plan records are enough.

### Plans: what can run now and what is blocked (infra/terraform/PLANNING.md §1, §3)

The plans must run in the **main checkout** (`~/ScholarChain`). That is where the live `base`
state lives, and every root reads `../base/terraform.tfstate`. A fresh clone has no state, and
state is never copied.

| Wave | Roots | Plannable | Notes |
|---|---|---|---|
| 1 (now, after G2(b)) | `base` (drift check, expect No changes); `foundation` (outputs only); `network` (defaults, 25 to add; variant with `interface_endpoints_enabled` and `ingress_enabled` +6 and +23, saved for W4); `identity` (19 to add); `data` (12 to add, +loader role) | Yes | The Phase 12 identity and data checksums are stale (Phase 13 code changes), so new plans are needed |
| 2 (after the human's set 1: network, data, identity) | `neptune` (needs network and data state, plus the H13-16 read-only lookups; plan the `neptune_enabled = true` variant and save it for W4); `observability` (needs network) | Blocked on dependency outputs | The W4 changes are pre-reviewed, so the billable time starts at execution, not at review |
| 3 (inside W4) | `identity` with `neptune_cluster_resource_id` (3 to change); `runtime` (needs network, identity and neptune with the endpoint; `image_tag = 985e03c…`, counts 0) | Blocked on the Neptune cluster | Plan, review, sign and execute inside the window |
| Optional | `workflow` (needs identity); `storage-it`, `neptune-it`, `emr-run` | — | Not on the Phase 14 path |

### Clean-tree blocker found during preparation (decision needed before [G7])

The deploy script refuses a tree where `git status --porcelain` is not empty, and a `--git-sha`
that is not HEAD. Its `--approval-ref` has to be a file under `docs/agent-runs/`, and that file must
contain the runtime PLAN-SHA256 and the Git SHA.
- An uncommitted approval file makes the tree dirty.
- Committing it moves HEAD away from the SHA the image and the runtime plan are bound to.

So the documented path (infra/terraform/README.md §15.5) cannot pass as written. The backlog file
and the Phase 14 working files also make the main checkout dirty.

Option A needs no source change and nothing written to Git history:
```bash
printf '%s\n' docs/autograder-repair-backlog.md 'docs/agent-runs/phase-14/' >> .git/info/exclude
git status --porcelain     # must be empty
```
- The exclusion is local and is never committed.
- It hides only documentation, which is not relevant under §8.1, so it cannot hide untested
  source.
- The Phase 14 documents are committed at the end of the phase.
- The deployment record under `releases/**` is written after the source-tree check.
- Record the option chosen at [G7].

Option B: infra-engineer changes the script so that it accepts an approval file that is not
tracked. That is a source change and needs a review and a full check, which is too slow for
tonight. Not recommended.

### AWS credentials for `/deploy` (decision at [G7])

deploy-engineer needs credentials that can push to ECR and update ECS. The only role available
is `AccountFullAccessRole`. The choices:
- (a) The human exports a short-lived session for that role into the Claude session for the
  deployment only. The guard and the script bound what the agent runs.
- (b) The human runs the deploy script from their own terminal. infra/terraform/README.md allows
  "deploy-engineer or the human". The professor's work order names deploy-engineer, so disclose it.

Recommendation: (a), with the session ended right after the smoke test.

### Path kept open for the deferred features (H14-3)

| Feature | How it stays reachable |
|---|---|
| Semantic retrieval | `data` creates the vector bucket and indexes in wave 1. Later: G11-9 step 5 (corpus rebuild, local), `embedding_ingest_enabled` (W3), identity `query_embedding_enabled` |
| Model synthesis | identity `model_invoke_enabled` with exact model ARNs (HD-2, verified first). A few queries cost cents [U]. Separate approval |
| Elasticity and EMR | W1 and W2 (EMR), then W5 combined with W7 in one Neptune lifetime in Phases 15-16, so the graph is reloaded only once |

Budget held back for this: about $7-10 (COSTS.md W1, W2, W3, W5, W7), out of $25 minus spend to
date minus Phase 14's $4.30. Spend to date is still needed.
