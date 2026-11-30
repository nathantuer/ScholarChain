# Phase 14 cleanup evidence (D20)

Assembled by the orchestrator on 2026-11-30 (about 13:46 CST) from the human's private batch logs and inventory files in `~/ScholarChain-private/`, which are not committed. In this summary, account IDs are masked (`<acct>`), and credentials and endpoints are left out. Every count below was copied from the log lines; none was re-run.

## Sequence

| Step | When (CST, 2026-11-30) | Source (private) | Result |
|---|---|---|---|
| Batch 5: diagnostics, archive, inventory before, ECR | 01:46-01:51 | `batch-5.log`, `inventory-before-20261130T074649Z.txt` | Evidence archived (42 files, manifest sha256 `23302d13…3ff6`); ECR: 2 image IDs deleted; `cleanup.sh` list run FAILED at `foundation` ("no Plan: line"). See H14-59. |
| Batch 12: saved destroy plans | about 02:30 | `batch-12.log` | runtime: `Apply complete! … 21 destroyed`. neptune: interrupted by `ExpiredToken` while waiting for the deletion of instance `scholarchain-course-neptune-1`. See H14-60. |
| Batch 13: resume | 02:53-02:58 | `batch-13.log` | Neptune status at 02:53: the cluster was still `available`. Fresh neptune destroy plan (gated, delete-only): **5 destroyed** (the other 3 of the approved 8 had gone in batch 12). Saved plans: identity **19**, data **16**, network **60** destroyed. Plan checksums are recorded in the log. |
| Batch 6: inventory after, cost, local hygiene | 03:03 | `batch-6.log`, `inventory-after-20261130T090312Z.txt` | See the next two sections. |

Deviation: the human applied the saved and fresh destroy plans directly instead of using the `cleanup.sh` delete route (H14-59, H14-60). Each plan was gated: delete-only, the approved count, us-east-2, account-consistent ARNs, and a checksum re-checked just before the apply.

## Inventory before (01:46) and after (03:03)

Direct service checks, the authoritative part of the inventory:

| Check | Before | After |
|---|---|---|
| Neptune clusters | 1 (`available`) | none |
| Interface VPC endpoints | 9 | 0 |
| ECS clusters (ACTIVE) | 1 (6 services) | 0 |
| DynamoDB tables | 6 | 0 |
| S3 Vectors buckets | not checked directly (6 in the tag listing) | 0 |
| HTTP APIs | not checked directly (3 apigateway in the tag listing) | 0 |
| NAT gateways / load balancers | 0 / 0 | 0 / 0 |
| EC2 instances (loader host tag) | none | none |

Resource Groups Tagging API listing (counts by type):

```text
before 01:46                          after 03:03
  3 apigateway:                         -
  6 dynamodb:table                      -
  1 ec2:instance                        1 ec2:instance
  1 ec2:internet-gateway                1 ec2:internet-gateway
  5 ec2:network-interface               -
  2 ec2:route-table                     1 ec2:route-table
  8 ec2:security-group                  2 ec2:security-group
 13 ec2:security-group-rule            13 ec2:security-group-rule
  5 ec2:subnet                          1 ec2:subnet
  1 ec2:vpc                             1 ec2:vpc
 12 ec2:vpc-endpoint                   12 ec2:vpc-endpoint
  1 ecr:repository                      -
  1 ecs:cluster                         1 ecs:cluster
  6 ecs:service                         6 ecs:service
140 ecs:task                           47 ecs:task
  6 ecs:task-definition                 6 ecs:task-definition
  1 elasticmapreduce:cluster            1 elasticmapreduce:cluster
  7 logs:log-group                      -
  2 rds:cluster                         -
  1 rds:cluster-pg                      -
  1 rds:cluster-snapshot                -
  1 rds:db                              -
  1 rds:pg                              -
  1 rds:subgrp                          -
  1 s3:<base EMR run bucket>            1 s3:<base EMR run bucket>
  6 s3vectors:bucket                    -
  1 secretsmanager:secret               1 secretsmanager:secret
  1 servicediscovery:namespace          -
  5 servicediscovery:service            -
```

## Retained state and explanation

**Base, retained** (scope proposed as G-F8 in H14-49; not ratified before the teardown; outcome and scope ratified retrospectively by the human on 2026-11-30 at 14:18 CST, F17-15): the VPC, internet gateway, public route table, subnet and default security groups, plus the e301 EMR run bucket that holds the graph output.
- None of these is a charged resource (S3 storage of the graph output aside).
- The bucket name appears in earlier committed evidence. It is replaced here because the bucket still exists.

The remaining tagged rows are listed by the Tagging API even though the direct checks above show 0 for those services. **Inferred, not verified:** the listing still returns deleted or terminated resources for a while after deletion. Specifically:
- **ECS cluster, services, tasks and task definitions:** the direct check shows 0 ACTIVE clusters. Task definitions are kept INACTIVE by design (O13-4) and are free.
- **`ec2:instance`:** the loader host, terminated in batch 1 (the direct check shows none).
- **`elasticmapreduce:cluster`:** the terminated e301 EMR cluster record (Phase 6). Terminated clusters are not billed.
- **`secretsmanager:secret`:** the API-key secret, deleted by the identity destroy. Inferred to be in its scheduled-deletion window; a secret scheduled for deletion is not billed.
- **`ec2:vpc-endpoint` (12):** the direct check shows 0 interface endpoints. Whether any gateway endpoints (free) remain was not checked directly.
- **`rds:cluster-snapshot`:** listed before and gone after. The cluster used `skip_final_snapshot = true`, so this was **inferred** to be the automated backup, removed with the cluster (not verified).

**Open check (human, read-only, optional):** re-run the tag listing a day later to confirm that only base remains.

## Cost (provisional)

- **Cost Explorer, month to date (unblended) at 03:03 CST:** `-0.0000000001 USD`. Cost Explorer lags by hours and up to about a day, so this number does **not** show the Phase 14 spend.
- **Orchestrator estimate from the run plan and durations: about USD 6-7** (option F bound USD 8.25; stop USD 12; budget USD 25). This is an estimate, not a billed figure.

## Local secret hygiene (batch 6)

- **Deleted:** the temporary credential files and the auth header file. The `/etc/hosts` cluster line was removed (0 lines left).
- **No longer present at 13:44:** the local API key file.
- **Remaining, private and outside the repository:**
  - one expired credential file, `p14-creds-r`;
  - raw DEBUG logs (mode 0600) that contain expired session tokens.

  Both are listed for the human to delete.
