# Option F plan: bounded end-to-end deployment (H14-25). PROPOSED, not approved

> **REVISED CRITICAL PATH at 20:10 CST (H14-31). Supersedes the 17:45 table. PENDING approval.**
> Done: commit B `a51883b` (pushed), full check 4, R-P14-3c APPROVE. No local validation is repeated.
> Assumed (unverified): nothing for W1-W4 exists in AWS yet. **Proposed hard teardown start: 00:15
> CST (06:15Z); verified cleanup by 01:30.**
>
> | Time | Human (every AWS action behind its gate) | Parallel, no AWS |
> |---|---|---|
> | 20:15-20:40 | §0 lookups; private tfvars; set-1 plans (base, foundation, identity, data); 984th-object check | Fresh clone of `a51883b`, `scripts/package.sh` (local only, never pushes, about 30 min) |
> | 20:40-20:55 | **G-F2:** sign and apply set 1 (no hourly cost) | documentation-engineer drafts the README, architecture and runbook, if approved |
> | 20:55-21:05 | network and neptune plans; **G-F4 (W4 opens, billing starts)**; apply both (Neptune about 20-25 min) | " |
> | 21:05-21:35 | Load gate; temporary loader profile; `verify`, `load-dynamodb`, `load-entity-links`. **G-F3:** `build-corpus`, Titan `ingest`, `ingest --verify` | " |
> | 21:35-22:05 | Loader-host plan and apply; SSM tunnel, `/etc/hosts`, ListLoaderJobs probe; `load-neptune`; `activate` | " |
> | 22:05-22:30 | Identity re-plan (`neptune_cluster_resource_id`) and apply; loader-host teardown; runtime plan (image = `a51883b`, counts 0) and apply; API-key-hash secret | " |
> | 22:30-22:50 | **G-F5:** approval file, `/deploy` (deploy-engineer pushes the image and deploys) | " |
> | 22:50-23:30 | **G-F6:** smoke test; live queries (graph + vectors + Haiku synthesis), evidence, explain, unsupported claim; latency sample of 20 sequential and 5 concurrent; **screen recording** | " |
> | 23:30-23:50 | **G-F7 (Phase 15, optional):** one scale-out 1→2 and scale-in for the query service, timed | " |
> | 23:50-00:15 | `archive-evidence.sh`; inventory before; Cost Explorer | " |
> | **00:15** | **Hard teardown start (F-S8)**: counts 0, runtime, loader host if left, neptune, network endpoints; then data, identity, foundation per G-F8; inventory after; delete the temporary profile and the `/etc/hosts` line | experiment-engineer packages the raw measurements |
> | 00:15-01:30 | Verified cleanup | deploy-engineer release record; documentation-engineer fills live results from evidence only |
> | 01:30-03:30 | Narrated video from the recordings; commit C; `sbt clean check` in a fresh clone (about 40 min); tag; push | code-reviewer final review (read-only) |
> | by 03:30, or Monday morning | **Submit** (deadline: verify the Monday 20:00 CST extension; README :3006 still says Wed 11-25 23:00) | |
>
> - **Slack before the hard teardown: about 25 min.** Estimated chance of a complete live query:
>   about 55-65 %. Elasticity is the first thing cut.
> - **Stops:**
>   - F-S1 20:55: a set-1 plan shows a destroy or replace, or a lookup fails → stop and ask.
>   - F-S2 21:05: G-F4 not approved, or `package.sh` failed → W4 stays closed; option P only.
>   - F-S4 22:20: the probe or `load-neptune` fails after one diagnosis of ≤ 15 min → teardown,
>     keeping option P evidence.
>   - F-S5 23:10: services unhealthy after one diagnosis of ≤ 15 min → archive and teardown.
>   - F-S6: a live synthesis failure → record it, no code change.
>   - F-S7 23:30: elasticity not started → skip it and disclose.
>   - F-S8 00:15: hard.
>   - S7 any time: spend plus the remaining bound > $12, or an unexpected destroy or replace.
> - **Overrun exposure:** nothing stops itself except the loader host. A W4 left running bills
>   about $0.72/h, about $17 a day, which would breach the $25 budget within about a day.
>
> | Cost item (20:10 revision) | Bound |
> |---|---|
> | W4 hourly (Neptune, about 9 interface endpoints x 2 AZ, ingress, tasks), ≤ 5 h at about $0.72/h | $3.60 |
> | Titan ingest (W3 cap) | $0.50 |
> | Haiku 4.5 synthesis, ≤ 80 queries x (4k in + 0.5k out) at $1 / $5 per M tokens | $0.55 |
> | Elasticity extra task | $0.30 |
> | Loader host (≤ 2 h) and SSM | $0.05 |
> | DynamoDB, S3, S3 Vectors requests and storage; Cost Explorer | $0.20 |
> | Standing W0, prorated | $1.40 |
> | **Total** | **about $6.60; $8.25 with 25 % contingency** (spend to date about $0.00) |

> **REVISED CRITICAL PATH at 17:45 CST (H14-30: the original IN14-4 SSM loader is reinstated).**
> This supersedes the 17:25 table below. Implemented locally: IN14-3, IN14-4 (SSM design, R-P14-3a
> APPROVE), Sv14-1, Sv14-2 (MA1 and m1), T14-3. T14-4 is running: the MA1 pin plus the SSM pins
> T14-3 skipped. Full check 3 PASSED (`42b9cf1e…`).
>
> | Time | Agents (one editor at a time) | Human (every AWS action, each behind its gate) |
> |---|---|---|
> | 17:45-18:15 | T14-4 (test-engineer) | Neptune engine lookups (H13-16, read-only). Set-1 plans: base, foundation, identity, data. Network plan (from the reviewed tree, H14-27 rule). Neptune plan |
> | 18:15-19:00 | Full check 4 + R-P14-3c (read-only) | **G-F2:** sign and apply base, foundation, identity, data (no hourly cost) |
> | 18:25-19:00 | " | Load gate, then temporary loader-role credentials; `verify`, `load-dynamodb`, `load-entity-links` |
> | **18:30** | " | **G-F4, W4 opens, billing starts:** apply network (endpoints + SSM + ingress + loader_host) and neptune (about 20-25 min) |
> | 19:00-19:15 | documentation-engineer may start (no other editor) | Commit B (after full check 4 and R-P14-3c), fresh clone, `package.sh` (about 30 min, runs alongside the next rows). Loader-host plan + apply |
> | 19:00-19:40 | " | **G-F3:** `build-corpus` + Titan `ingest` (writes the index binding) + `ingest --verify` |
> | 19:40-20:05 | " | SSM tunnel, `/etc/hosts`, ListLoaderJobs probe; `load-neptune`; `activate --neptune-cluster-id` |
> | 20:05-20:30 | " | Identity re-plan (`neptune_cluster_resource_id`); loader-host teardown; runtime plan (image = commit B, counts 0, `services_backend_ready`) + apply; image push to ECR; API-key-hash secret value |
> | 20:30-20:55 | " | **G-F5:** approval file + `deploy.sh` |
> | 20:55-21:15 | " | **G-F6:** repaired smoke test, then live queries, evidence and explain, an unsupported-claim test, a latency sample (for example 10 sequential queries), **recording** |
> | **21:15** | " | **Hard teardown start**, unchanged: archive, inventory, counts 0, teardown of runtime, neptune and network endpoints, then data, identity and foundation per G-F8; inventory after |
> | 21:15-22:30 | documentation-engineer continues; experiment-engineer packages the measurements | Verified cleanup |
> | 22:30-23:15 | deploy-engineer release record; code-reviewer final review | Narrated demo video (from the recordings) |
> | 23:15-00:45 | — | Commit C (docs + evidence), `sbt clean check` in a fresh clone, tag, push, submit |
>
> - **Slack before 21:15: about 0-10 min. Odds of a complete query: about 35-45 %.** Elasticity does
>   not fit.
> - **Biggest risks:**
>   - first-time live behaviour: Neptune creation time, the SigV4 and `/etc/hosts` tunnel, loader CSV
>     acceptance, Bedrock routing and IAM, SEMANTIC_NOT_READY at startup;
>   - the image build;
>   - the serial human workload.
> - **Stops:**
>   - F-S3 19:00: full check 4 or R-P14-3c fails → no commit B; tear down Neptune and endpoints.
>   - F-S4 20:05: the probe or the load fails after one diagnosis of ≤ 15 min → teardown, keeping
>     option P evidence.
>   - F-S5 20:55: services unhealthy after one diagnosis of ≤ 10 min → archive and teardown.
>   - F-S6: a live synthesis failure → record it, no code change.
>   - F-S8 21:15: hard.
>   - S7 (budget or unexpected destroy): any time.
> - **The option P steps are the first half of this path.** If option F stops anywhere, the live data
>   plane evidence is already captured.

> **Recalculated at 17:25 CST (H14-28), from actual progress.**
> - Done: commit A; IN14-3; IN14-4 (SSM design); Sv14-1; T14-3; full check 3 PASSED (`42b9cf1e…`);
>   R-P14-3a APPROVE; R-P14-3b REQUEST-CHANGES (MA1).
> - The organisation denies `ssm:StartSession`, so loader access waits on the human's simulation and
>   approval.
>
> | Time | Agents (one editor at a time) | Human |
> |---|---|---|
> | 17:25-17:40 | Sv14-2 (MA1/m1, service-engineer) | set-1 plans (base, foundation, identity, data); simulation results |
> | 17:40-18:25 | IN14-5 (EICE rework, infra-engineer), **if approved** | G-F2: sign and apply set 1 (no hourly cost) |
> | 18:25-18:50 | T14-4 (MA1 pin + EICE pins, test-engineer); R-P14-3c of IN14-5 in parallel | temporary loader profile (after the data apply and the load gate); `verify`, `load-dynamodb`, `load-entity-links` |
> | 18:50-19:35 | Full check 4 + R-P14-3d in parallel | G-F3: `build-corpus` + Titan `ingest` (writes the index binding); network, EICE and loader-host, and neptune plans from the reviewed tree (H14-27 binding rule) |
> | 19:00-19:30 | — | **G-F4: billing starts.** Network endpoints, EICE, loader host, Neptune applies (Neptune about 20-25 min) |
> | 19:35-20:10 | documentation-engineer may start | Commit B, clone, `package.sh`, image push. 19:30-20:00: tunnel probe, `load-neptune`, `activate` |
> | 20:10-20:35 | " | Identity re-plan; runtime plan + apply (counts 0) |
> | 20:35-20:55 | " | G-F5: `deploy.sh` |
> | 20:55-21:15 | " | Smoke test; one live query; evidence and explain; unsupported-claim test; recording |
> | **21:15** | " | **Hard teardown start** (unchanged). Verified cleanup by midnight |
>
> - **Slack: about 0 min.** Any single slip loses the live query before 21:15. These are the image
>   build, Neptune creation, a load error, a startup failure (SEMANTIC_NOT_READY, Bedrock access) or a
>   full-check failure.
> - **Estimated chance of a successful end-to-end query before 21:15: about 25-35 %.** Elasticity
>   does not fit.
> - Without IN14-5 (loader denied, or not approved), the full runtime path is not possible today.
> - Option P (set 1, the DynamoDB loads, Titan ingest with live S3 Vectors queries) runs in the human
>   track anyway and finishes by about 19:30 with verified cleanup.
> - Stops F-S3..F-S7 shift with this table. **F-S8 (21:15) does not move.**

> **Corrections at 14:21 CST (human clarifications, decision register H14-26).**
> 1. **Hard teardown start is 21:15**, not 21:25.
> 2. **No automatic shutdown exists for Neptune.** Verified at `neptune/main.tf:54` and
>    `neptune.tf:109-111`: `stop_by_utc` is only a required tag (`cost-guard-stop-by`) and a plan
>    precondition. It stops nothing, and an existing cluster keeps billing (also COSTS.md:56).
>    Endpoints and tasks have no automatic stop either. The earlier "Neptune stops itself at 23:30"
>    is **withdrawn**. The only real stop is the human teardown.
>    - IN14-4 adds a **real** self-stop for the loader host:
>      `instance_initiated_shutdown_behavior = "terminate"`, plus user-data that runs
>      `shutdown -h +120`, so the instance terminates itself 2 h after boot.
>    - Optional: an EventBridge Scheduler one-shot `StopDBCluster` at the approved stop time, about
>      +20 min of infra-engineer work. This is a human decision; a stopped cluster still bills for
>      storage.
> 3. **Session Manager plugin:** not found on the orchestrator shell's PATH. The human must verify
>    `session-manager-plugin --version`, and install it if missing, **before** any billable
>    resource. This is now a G-F4 precondition.
> 4. **Temporary loader credentials are created only after** the data loader role exists (data
>    apply) **and** the load gate is approved. They are not part of the 14:30 checks.
> 5. Commit A stages **13** non-documentation files, not 14: 8 modified plus 5 new. The earlier 14
>    was an orchestrator miscount.

Written at about 14:30 CST from S14-4, S14-5a and S14-5b (agent-reports/) plus the orchestrator's
checks. All times are CST. Nothing runs before the gate named for it. Option P (the live data plane
only) is the fallback at every stop.

## 1. Recommended Neptune loader solution: SSM port forwarding (S14-5a option D)

- A temporary **SSM-only EC2 instance**:
  - AL2023, no Java, no public IP, IMDSv2;
  - in a private app subnet, in a new `loader_host` security group plus `neptune_client`;
  - instance profile with only AmazonSSMManagedInstanceCore;
  - a `stop_by_utc` precondition.
- The laptop runs `aws ssm start-session --document-name AWS-StartPortForwardingSessionToRemoteHost`,
  forwarding local 8182 to `<neptune cluster endpoint>:8182`.
- The laptop's `/etc/hosts` maps the **real cluster hostname** to 127.0.0.1. TLS hostname checks and
  the SigV4 Host header then match. This is inferred, so it is probed first with ListLoaderJobs.
- **No application code change. No Neptune exposure.** Neptune keeps IAM auth, and port 8182 stays
  open only from `neptune_client`.
- Destroyed right after the load.

### Credentials without the STS module (human-side, no code change)

The JVM CLI cannot resolve assume-role or SSO profiles (S14-5b). The human therefore:
1. Assumes the narrow **data loader role** with the AWS CLI. That role already holds S3 graph read,
   the DynamoDB writes and the Neptune data grant.
2. Writes the temporary key, secret and session token into a temporary named profile in
   `~/.aws/credentials`, which the SDK reads without STS.
3. Deletes the profile after the window.

This keeps least privilege. The credentials never reach an agent or the repository. The same profile
serves `verify`, `load-dynamodb`, `load-entity-links`, `activate` and the ingest commands.

### Minimum changes (one owner each)

| Owner | Change | Est. |
|---|---|---|
| infra-engineer (IN14-4) | `network/variables.tf:94`: allow ssm, ssmmessages and ec2messages. `network/security-groups.tf`: a `loader_host` group (no inbound; outbound 443 to `endpoints`), and inbound 443 on `endpoints` from `loader_host`. A new bounded `loader-host` root: instance, role and profile, `stop_by_utc`, outputs (instance ID). README §14.5 option D documented. fmt and validate | 60-75 min |
| service-engineer (Sv14-1) | `application.aws.conf`: `mode = "live"`, a bedrock block (model ID from the human's read-only check, us-east-2, bounded tokens and timeout), `semantic { enabled = true, indexes = ["researcher-profile-v1"] }`, header comments. `AwsBackingSuite:71-73` updated | 25-30 min |
| test-engineer (T14-3, extended) | IN14-3 smoke-test adversarial cases and pin; `P13TerraformSuite:75-86` and `P13AwsCompositionSuite:144-156` updated for the live configuration; pins for the SSM endpoint allow-list and the loader-host root (no inbound, IMDSv2, stop precondition). No assertion weakened | 40-45 min |
| Orchestrator | **One** full check 3 covering IN14-3, IN14-4, Sv14-1 and T14-3 | 40-70 min |
| code-reviewer | R-P14-3a: security review of IN14-4, read-only, while Sv14-1 edits (**needs a §8.3 exception**). R-P14-3b: Sv14-1 and T14-3, in parallel with full check 3 | 25 + 25 min |

No storage, rag or build change. S14-5b's storage container mode is **not needed** with D.

## 2. Critical path (if every gate passes)

| Time | Agents (one editor at a time) | Human (all AWS actions) |
|---|---|---|
| 14:30-14:50 | — | **G-F0** approval; commit A + push; read-only checks; temp loader profile |
| 14:50-15:55 | IN14-4 infra-engineer | Plans: base (expect no changes), foundation, identity (`model_invoke_enabled`, `generation_model_arns`, `query_embedding_enabled`; operator in the trust list), data (`loader_role_enabled`, `embedding_ingest_enabled`). **G-F2** sign. Applies 15:30-15:50 (no hourly cost) |
| 15:55-16:25 | Sv14-1 service-engineer ∥ R-P14-3a review of IN14-4 | 15:50-16:30 laptop: `verify`, `load-dynamodb`, `load-entity-links` |
| 16:25-17:10 | T14-3 test-engineer | **G-F3** Titan; 16:30-17:15 `build-corpus`, `ingest --provider bedrock` (writes the index bindings), `ingest --verify`. After R-P14-3a APPROVE: plans for network (interface endpoints + SSM + ingress), loader-host and neptune (`stop_by_utc = 2026-11-30T05:30:00Z`) |
| 17:10-17:55 | Full check 3 ∥ R-P14-3b | **G-F4, the W4 window opens (billing starts):** network, loader-host, neptune applies 17:15-17:45 |
| 17:55-18:30 | experiment-engineer (latency and elasticity manifest, `experiments/**`), then documentation-engineer from 18:30 | Commit B (repairs + config) + push; fresh clone; `package.sh`; push the image. 17:45-18:15 port-forward probe, `load-neptune`, `activate --neptune-cluster-id` |
| 18:30-19:00 | documentation-engineer (README, docs, report drafts) | Identity re-plan (`neptune_cluster_resource_id`); loader-host teardown; runtime plan (image = commit B, counts 0, `services_backend_ready`) → apply |
| 19:00-19:30 | " | **G-F5:** approval file + `deploy.sh` |
| 19:30-20:00 | " | Repaired smoke test (an e301 question); live queries; evidence and explain; unsupported-claim test; **recording** |
| 20:00-20:45 | " | **G-F6/G-F7:** latency sample (for example 20 sequential and 5 concurrent queries); one scale-out and scale-in, if on time |
| 20:45-21:15 | " | `archive-evidence.sh`; inventory before |
| 21:15-22:45 | " | Teardown: counts 0, then runtime, neptune and network endpoints, plus data, identity and foundation per decision; inventory after; temporary profile and `/etc/hosts` line removed |
| 22:45-24:00 | documentation-engineer continues | Buffer; cleanup verified by midnight |

## 3. Stop conditions and fallbacks

| Stop | Time | Condition | Action |
|---|---|---|---|
| F-S1 | 14:50 | A read-only check fails: identity, bucket MATCH, marker, headroom < $10, Haiku/Titan not available in us-east-2, or the temporary profile cannot be made | Option N, or P if only Bedrock synthesis is unavailable |
| F-S2 | 16:30 | R-P14-3a not APPROVE | No loader host → option P (finish the data plane, clean up) |
| F-S3 | 17:55 | Full check 3 not EXIT=0 | No commit B, no runtime. Option P evidence; tear down Neptune and endpoints at once |
| F-S4 | 18:30 | Port-forward probe or `load-neptune` fails after one diagnosis of ≤ 20 min | Option P evidence; teardown |
| F-S5 | 19:40 | Services unhealthy after one approved rollback or diagnosis of ≤ 20 min | Archive, then teardown |
| F-S6 | 20:00 | Live synthesis fails (Bedrock access, parsing, timeouts) | **No code changes.** Record the failure. Demonstrate the graph, evidence and verifier endpoints that work; disclose. Continue to measurements only if the services are healthy |
| F-S7 | 20:30 | Elasticity not started | Skip it; disclose |
| F-S8 | **21:15, hard** | Whatever the state | Archive, then teardown. Neptune `stop_by_utc` 23:30 CST |
| S7 | Any time | Spend plus remaining bound > $25, or an unexpected destroy or replacement in a plan | Stop and ask the human |

## 4. Cost bound for option F

| Item | Bound |
|---|---|
| Neptune + interface endpoints (about 9 services x 2 AZ) + runtime tasks, about 5.5 h at about $0.72/h | $4.00 |
| Titan ingest (W3) | $0.50 |
| Bedrock Haiku 4.5 synthesis, ≤ 60 queries x (4k in + 0.5k out) | $0.40 |
| Elasticity extra tasks | $0.30 |
| EC2 loader host (t3.micro or similar, ≤ 2 h) and SSM | $0.05 |
| DynamoDB, S3, S3 Vectors requests and storage; Cost Explorer queries | $0.20 |
| Standing charges W0 (ECR, secret, logs, ingress Cloud Map), prorated | $1.40 |
| **Total** | **about $6.85; $8.20 with 20 % contingency** |

**Required headroom: at least $10** ($25 − spend to date).

## 5. Approval gates

- **G-F0:**
  - option F with loader D;
  - IN14-4, Sv14-1, T14-3 (extended), full check 3, R-P14-3a/b;
  - the **§8.3 exception** for R-P14-3a: one read-only reviewer while one editor runs, on different
    files;
  - the **L9-7 ruling**: it does not apply to live synthesis with the grammar planner. Recommended,
    with disclosure;
  - the **plan-binding rule** for network and loader-host. They are planned from the reviewed
    working tree before commit B, and after commit B `git diff <commit B> -- infra/terraform` must
    be empty. Alternatively, wait for commit B, which costs about 1 h.
- **G-F1:** the model ID (the Haiku 4.5 inference profile ID from read-only check 6), before Sv14-1.
- **G-F2:** set-1 plan checksums and applies.
- **G-F3:** W3 Titan, ≤ $0.50.
- **G-F4:** the W4 window opens. The human confirms supervision through verified cleanup. Network,
  loader-host and neptune plans and applies.
- **G-F5:** the runtime plan and the deploy approval file.
- **G-F6:** the live query budget (≤ 60 queries, ≤ $0.40).
- **G-F7:** the elasticity manifest and run.
- **G-F8:** the teardown plans and the retained-resource decision.

## 6. Documentation in parallel (§8.3)

- documentation-engineer counts as an editing agent, so it starts once the last implementation
  editor and full check 3 are done: about **17:55, or 18:30 after experiment-engineer.** From then
  on every live step is run by the human and no other agent edits, so it can work through the whole
  deployment.
- The orchestrator's evidence index under `docs/agent-runs/` can be written at any time, starting now.
