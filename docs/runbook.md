# ScholarChain runbook: bounded live deployment and teardown

**Every step here is run by the human** unless it names deploy-engineer. Agents run no AWS mutation,
no `terraform apply` or destroy, and no cleanup (D2, [`docs/agents.md`](agents.md) §5). This runbook
transcribes the approved option F sequence. What actually happened in the 2026-11-29/30 window, the
defects found and the manual workarounds used are in §8; the evidence is the register
[`phase-14/decision-register.md`](agent-runs/phase-14/decision-register.md) (rows `H14-NN`) and
[`cleanup-evidence.md`](agent-runs/phase-14/cleanup-evidence.md).

Sources: [`option-f-plan.md`](agent-runs/phase-14/option-f-plan.md) (20:10 revision, approved by
H14-32), [`human-commands-f.md`](agent-runs/phase-14/human-commands-f.md),
[`infra/terraform/README.md`](../infra/terraform/README.md) §14.5, §14.10, §14.11, and the script
headers. Account-bearing values (ARNs, account IDs) go only in private files outside the repository
and are never pasted into evidence.

## 0. Preconditions

- Commit `a51883b` checked out, clean tree; full check 4 passed and R-P14-3c approved
  ([`full-check-4.md`](agent-runs/phase-14/verification/full-check-4.md)).
- Budget: bound $8.25 including contingency; stop if spend to date plus the remaining bound exceeds
  $12; $25 project limit (H14-32).
- Session Manager plugin installed (`session-manager-plugin --version`; 1.2.896.0 reported, H14-27).
- Read-only lookups (human-commands-f.md §0), from `~/ScholarChain`:

```sh
export AWS_REGION=us-east-2 AWS_PAGER=""
aws neptune describe-db-engine-versions --engine neptune --query 'DBEngineVersions[].[EngineVersion,DBParameterGroupFamily]' --output text | tail -5
aws bedrock get-inference-profile --inference-profile-identifier us.anthropic.claude-haiku-4-5-20251001-v1:0 --query 'models[].modelArn' --output text
```

- A private window variable file, for example `~/ScholarChain-private/phase14-f.tfvars`, with
  `model_invoke_enabled`, `query_embedding_enabled`, `generation_model_arns`, `loader_role_enabled`,
  `embedding_ingest_enabled`, `interface_endpoints_enabled`, `interface_endpoint_services` (nine
  services), `ingress_enabled`, `loader_host_enabled`, `neptune_enabled`, `stop_by_utc`,
  `engine_version`, `instance_class` (human-commands-f.md §1). `stop_by_utc` is a tag and plan
  precondition only; **it stops nothing** (H14-26).

## 1. Plan and apply set 1 (no hourly cost; gate G-F2)

```sh
cd ~/ScholarChain
P=~/ScholarChain-private/plans/phase-14; mkdir -p "$P"
C=<private course var file>; F=~/ScholarChain-private/phase14-f.tfvars
for r in base foundation; do scripts/plan.sh --root $r --plans-dir "$P" --var-file "$C"; done
for r in identity data; do scripts/plan.sh --root $r --plans-dir "$P" --var-file "$C" --var-file "$F"; done
```

For each root record the `STEP plan OK` line, `Plan: N to add, M to change, D to destroy`,
PLAN-SHA256, and every change, replace or destroy address. Expected: 0 destroy or replace anywhere
(stop S7 otherwise); `base` shows No changes. Then the human applies the signed plan files.

## 2. Open the billable window W4 (gate G-F4)

```sh
scripts/plan.sh --root network --plans-dir "$P" --var-file "$C" --var-file "$F"
scripts/plan.sh --root neptune --plans-dir "$P" --var-file "$C" --var-file "$F"
```

Apply both after G-F4 (Neptune takes about 20-25 min). **Billing starts here** (about $0.72/h).

## 3. Load data (gate G-F3 for Titan)

1. Temporary loader credentials only after the `data` apply and the load gate; they go into a
   temporary named profile and are deleted after the window (human-commands-f.md §4).
2. Storage CLI `verify`, `load-dynamodb`, `load-entity-links`.
3. `build-corpus`, Titan `ingest`, `ingest --verify` (W3 cap $0.50;
   [`infra/terraform/README.md`](../infra/terraform/README.md) §11.4).
4. Loader host (plain Terraform; `plan.sh` does not list it), from `infra/terraform/loader-host`:
   `terraform init -input=false`, then a saved plan with `-var 'stop_by_utc=<now + ≤ 6 h>'` and
   `-var 'neptune_cluster_endpoint=<from neptune output>'`, `shasum -a 256` of the plan file, then the
   human applies it. The instance terminates itself 120 min after boot (human-commands-f.md §3).
5. SSM port forward (keep the terminal open), `/etc/hosts` line mapping the real cluster name to
   127.0.0.1, ListLoaderJobs probe, `load-neptune`, then `activate` with `--neptune-cluster-id`
   ([`infra/terraform/README.md`](../infra/terraform/README.md) §14.5, option D).
6. Stop F-S4: if the probe or the load fails after one diagnosis of at most 15 min, tear down and keep
   option P evidence.

## 4. Runtime and deployment (gates G-F5, G-F6)

1. Re-plan `identity` with `neptune_cluster_resource_id`; apply. Tear down the loader host.
2. `scripts/package.sh` from a fresh clone of `a51883b` (local only, never pushes).
3. Plan `runtime` with `image_tag = a51883b…` (full 40-hex SHA) and desired counts 0; apply; set the
   API-key-hash secret value (human).
4. G-F5: approval file under `docs/agent-runs/` naming the runtime PLAN-SHA256 and the full SHA, then
   `/deploy`; deploy-engineer runs `scripts/deploy.sh --environment course --git-sha <sha>
   --desired-counts query-api=1,query-worker=1,jobs-api=1,evidence-api=1,graph-api=1,explain-api=1
   --approval-ref <file> --runtime-plan-sha256 <sha256>` (`scripts/deploy.sh` header lines 10-25).
5. G-F6: smoke test, live queries, evidence and explain, one unsupported-claim test, a latency sample
   of 20 sequential and 5 concurrent queries, and a screen recording. **R-P14-2 mi2:** the smoke script
   must not be run with real credentials while mi2 is open (H14-20); the human decides how this step is
   done. Stop F-S5: services unhealthy after one diagnosis of at most 15 min → archive and teardown.
   Stop F-S6: a live synthesis failure is recorded, with no code change.
6. G-F7 (optional): one scale-out 1→2 and scale-in of the query service, timed. Stop F-S7: not started
   by 23:30 → skip and disclose.

## 5. Archive and teardown (planned hard start 00:15 CST, verified cleanup by 01:30; F-S8)

As run: the hard start was moved to 02:15 CST with verified cleanup by 03:15 (H14-53); teardown began
at 01:46 and the final inventory was at 03:03 (H14-59, H14-62). See §8.

1. `scripts/archive-evidence.sh --dest-root <folder> …`; inventory before; Cost Explorer.
2. Stop the billable parts, each a reviewed plan and apply: `runtime` desired counts 0, then the
   `runtime` teardown; loader host if left; `neptune` (`neptune_enabled = false` or destroy); `network`
   interface endpoints and ingress off.
3. Then `data`, `identity`, `foundation`. Base retained: scope proposed as G-F8 in H14-49, not
   ratified before the teardown; outcome and scope ratified retrospectively by the human on
   2026-11-30 at 14:18 CST (F17-15 in
   [`phase-17/decision-register.md`](agent-runs/phase-17/decision-register.md)). `data` destroy
   deletes tables and vectors (data deletion, human only).
4. The scripted human-only path is `scripts/cleanup.sh`, list run first, then the delete run confirmed
   by the list-run checksum (`scripts/cleanup.sh` header lines 18-28). The ECR repository and the base
   bucket must be emptied by the human first if those roots are destroyed (`force_delete` and
   `force_destroy` are false).
5. Read-only checks afterwards ([`infra/terraform/README.md`](../infra/terraform/README.md) §14.10 step 4):

```sh
aws ecs list-clusters
aws neptune describe-db-clusters
aws ec2 describe-vpc-endpoints --filters Name=tag:project,Values=scholarchain
aws dynamodb list-tables
aws s3vectors list-vector-buckets
aws ecr describe-repositories
```

6. Inventory after; delete the temporary credentials profile and the `/etc/hosts` line.
7. Retained task-definition revisions (`skip_destroy = true` in `runtime`) are deregistered only by the
   human, after approval ([`infra/terraform/README.md`](../infra/terraform/README.md) §14.10 step 5).

## 6. Stop conditions (option F, 20:10 revision)

| Stop | When | Action |
|---|---|---|
| F-S1 | 20:55 | a set-1 plan shows a destroy or replace, or a lookup fails → stop and ask |
| F-S2 | 21:05 | G-F4 not approved or `package.sh` failed → W4 stays closed; option P only |
| F-S4 | 22:20 | probe or `load-neptune` fails after one diagnosis ≤ 15 min → teardown |
| F-S5 | 23:10 | services unhealthy after one diagnosis ≤ 15 min → archive and teardown |
| F-S6 | any | live synthesis failure → record, no code change |
| F-S7 | 23:30 | elasticity not started → skip, disclose |
| F-S8 | 00:15 | hard teardown start |
| S7 | any | spend plus remaining bound > $12, or an unexpected destroy or replace |

Overrun exposure: nothing stops itself except the loader host; W4 left running bills about $0.72/h,
about $17 a day (option-f-plan.md, 20:10 revision).

## 7. Rollback

`scripts/rollback.sh` is authored by infra-engineer and run only by deploy-engineer or
incident-responder after a recorded approval (`/rollback`; [`docs/agents.md`](agents.md) §3.3). No
rollback has been executed.

## 8. What happened live, known defects and the workarounds used

The sequence above is the plan. The live window deviated from it as follows. None of the defects is
repaired in source at `a51883b`; every workaround was run by the human.

| Step | What happened | Workaround used | Evidence |
|---|---|---|---|
| Plan review | Set 1, network and neptune plans were reviewed in chat and applied; from the loader host on, an automated conformance check (`conform`, `bind_plan`, content checks) replaced chat review | approved by the human | H14-35..H14-45 |
| Batch cutoffs | Titan batch 2 stopped at its 23:00 cutoff before any Titan call; batch 1 hit its 23:05 semantic stop and skipped activation | new batches with later deadlines | H14-48..H14-50 |
| Titan ingest | HTTP 429 throttling at about 3.4 calls/s; FAIL_FAST after 841 vectors; `researcher-profile-v1` had 0 vectors | 6 subject shards ingested one after another with a 75 s cooldown; 432 vectors verified; no retry on failure | H14-51..H14-54 |
| Runtime plan check | the content check could not read image tags from a plan whose task definitions stay unknown until the ECR repository exists | check extended to the all-unknown case; still fails closed | H14-54 |
| Image scan (1) | buildx pushed an OCI image index; ECR basic scanning does not scan it; `deploy.sh` exit 6 | delete only that tag; rebuild with `BUILDX_NO_DEFAULT_ATTESTATIONS=1` | H14-55..H14-57 |
| Image scan (2) | `deploy.sh` compares the whole paginated output (`COMPLETE`, then `None`) with `COMPLETE`; exit 6 | an independent `--no-paginate` scan check, and a private PATH wrapper adding `--no-paginate` to that one call; `deploy.sh` ran unchanged | H14-57, H14-58 |
| Deploy | scan gate passed; `wait-stable` failed after 900 s; tasks exit code 2, `the configuration file cannot be read` | **none**; no fix fit the window; diagnostics captured in batch 5 | H14-58, H14-59 |
| Cleanup list run | `cleanup.sh` failed at `foundation` ("no Plan: line") | saved destroy plans applied directly, each gated delete-only (a recorded deviation) | H14-59 |
| Neptune destroy | interrupted by `ExpiredToken` | re-authenticate; fresh gated destroy plan from the current state (batch 13) | H14-60, H14-61 |
| Teardown time | planned start 02:15, verified cleanup by 03:15; final inventory at 03:03 | `P14_TEARDOWN=1` lets the teardown scripts run past the start deadline | H14-59, H14-62 |
| Logs | DEBUG logs contained session tokens and SigV4 signatures | logs kept at mode 0600 and private; only sanitised copies archived; a logback file that suppresses wire logging | H14-46, H14-51, H14-53 |

Follow-up owners named in the register: build-engineer for the exit-2 container start (H14-59),
infra-engineer for the `deploy.sh` pagination defect (H14-57), and rag-engineer or storage-engineer
for Titan pacing (H14-51). The register names no owner for the `cleanup.sh` foundation case;
`scripts/**` belongs to infra-engineer under the ownership map.

Before repeating the cloud route, a local container-start test of the services image is the first
check to add. Inference, not tested: without a fix for the exit-2 failure, a redeploy of the same
image would fail the same way.
