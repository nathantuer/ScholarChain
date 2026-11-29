# Option F plan: bounded end-to-end deployment (H14-25). PROPOSED, not approved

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
