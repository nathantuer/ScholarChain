# SSM StartSession organisation denial: assessment and alternatives (orchestrator, 2026-11-29 about 14:55 CST)

> **SUPERSEDED by H14-30 (17:45 CST).** The denial was a simulation artefact: `aws:RequestedRegion`
> was not supplied. With us-east-2 supplied, `ssm:StartSession` is allowed. The original IN14-4 SSM
> loader is reinstated, and alternatives E and B are not pursued. This file is kept as a record.

## Finding

- `ssm:StartSession` simulates as **explicitDeny** with AllowedByOrganizations=false, no matched
  identity statement and no boundary. That is an **organisation SCP denial**.
- The project cannot change it, and the human ruled that it is not to be bypassed. Approach D (SSM
  port forwarding) is therefore **not viable** unless the organisation's administrator (the
  course) allows it.
- ECS Exec also rides on SSM sessions, so it is ruled out for the same reason.

## Alternatives that do not touch organisation controls, ranked

| # | Approach | Change | SCP actions to check first (read-only simulation) | Est. agent time | Notes |
|---|---|---|---|---|---|
| **E (recommended, if allowed)** | **EC2 Instance Connect Endpoint (EICE) tunnel.** A private `aws_ec2_instance_connect_endpoint` in the app subnet. The loader host gets inbound TCP 22 **only from the EICE security group**. The laptop runs `aws ec2-instance-connect ssh --connection-type eice` (or `open-tunnel` plus `ssh -L 8182:<cluster endpoint>:8182`) with a one-time key pushed by `SendSSHPublicKey`. `/etc/hosts` maps the real cluster hostname to 127.0.0.1, the same as D | **Terraform only.** IN14-4 is reworked: the SSM endpoints come out, an EICE and its security group go in, and an SSH rule goes in from the EICE group. The instance keeps the self-stop, IMDSv2, no public IP and no key pair (EIC pushes a 60 s key). AL2023 includes the EC2 Instance Connect agent | `ec2-instance-connect:OpenTunnel`, `ec2-instance-connect:SendSSHPublicKey`, `ec2:CreateInstanceConnectEndpoint`, `ec2:DeleteInstanceConnectEndpoint` | 40-50 min (IN14-5) + re-review | Introduces one inbound rule (22 from the EICE group only), IAM-gated, with no internet path. The EICE itself has no hourly charge [U, verify]. No application code change |
| B | **Terraform one-off ECS loader task** in the runtime root, using the services image (which already contains `StorageLoadMain`), with an entryPoint override and a dedicated narrow task role | storage-engineer: a loader container-credentials mode (about 45-60 min, 6-9 tests). infra-engineer: the task definition, role and security groups (about 45 min). test-engineer: pins. The human runs `aws ecs run-task` | `ecs:RunTask`, `ecs:RegisterTaskDefinition` (through Terraform), `iam:PassRole` on the task role | about 2-2.5 h of editing + full check | No interactive access needed; relaxes H13-13 ("CLIs are profile-only") for this one command, which needs a human decision |
| C | Ask the organisation administrator (instructor) to allow `ssm:StartSession` for this account and window | None | — | 0 | Response time unknown; asking does not hurt. It is the human's call whether to ask |
| P | Fallback: live data plane only | None | — | 0 | Already planned |

Not acceptable:
- a public Neptune endpoint or public loader host;
- a NAT or internet route added for convenience;
- any IAM or SCP edit;
- a Lambda that calls the bulk loader directly. It would bypass `load-neptune`'s registry
  bookkeeping, and then `activate` would refuse the run.

## Read-only checks for the human (same simulation that found the denial)

```sh
export AWS_REGION=us-east-2 AWS_PAGER=""
R="$(aws sts get-caller-identity --query Arn --output text | sed -E 's#:sts::([0-9]+):assumed-role/([^/]+)/.*#:iam::\1:role/\2#')"
aws iam simulate-principal-policy --policy-source-arn "$R" \
  --action-names ec2-instance-connect:OpenTunnel ec2-instance-connect:SendSSHPublicKey \
                 ec2:CreateInstanceConnectEndpoint ec2:DeleteInstanceConnectEndpoint \
                 ecs:RunTask ecs:RegisterTaskDefinition iam:PassRole \
                 neptune-db:connect rds:CreateDBCluster \
  --query 'EvaluationResults[].[EvalActionName,EvalDecision,OrganizationsDecisionDetail.AllowedByOrganizations]' \
  --output table
```

The Neptune actions are included to make sure the organisation does not also deny creating the
cluster itself. Neptune is created through `rds:` actions.

## The extra (984th) graph object: identify before any load (read-only)

```sh
B=scholarchain-emr-run-5d293c4dd02bdbc760ec3dea19
aws s3 ls "s3://$B/output/graph/" --recursive | awk '{print $1" "$2" "$3" "$4}' > ~/ScholarChain-private/s3-graph-listing.txt
aws s3 ls "s3://$B/output/graph/" --recursive | awk '{print $4}' | sed 's#^output/graph/##' | sort > ~/ScholarChain-private/s3-keys.txt
(cd ~/ScholarChain-private/p6-emr-e301/graph-root && find . -type f | sed 's#^\./##' | sort) > ~/ScholarChain-private/local-keys.txt
comm -23 ~/ScholarChain-private/s3-keys.txt ~/ScholarChain-private/local-keys.txt   # in S3, not local
comm -13 ~/ScholarChain-private/s3-keys.txt ~/ScholarChain-private/local-keys.txt   # local, not in S3
grep -F "$(comm -23 ~/ScholarChain-private/s3-keys.txt ~/ScholarChain-private/local-keys.txt | head -1)" ~/ScholarChain-private/s3-graph-listing.txt
```

- Report the key name, size and date. The byte total matched, so the extra object is probably zero
  bytes, for example a `…_$folder$` placeholder or an empty prefix object.
- The local `graph-root` layout is assumed to mirror `output/graph/`. If the first `comm` lists many
  keys, the layout differs; tell the orchestrator.
- `verify` checks the manifests and the marker, which lists 982 entries. Whether an unlisted
  zero-byte object under the graph root is harmless must be confirmed against
  `S3ManifestVerifier` once the key is known. Nothing is deleted without a separate human decision.
