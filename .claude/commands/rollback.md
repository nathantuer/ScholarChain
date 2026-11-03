---
description: Route a rollback to deploy-engineer (during a deployment) or incident-responder (during an incident), limited to scripts/rollback.sh.
argument-hint: "<deployment|incident> <environment> <target revision> <approval reference>"
---

# /rollback

Responsible agent:
- **deploy-engineer** when the rollback belongs to a deployment (for example a failed smoke test).
- **incident-responder** when the rollback is part of an incident response.

Both may execute only the committed `scripts/rollback.sh` (authored by infra-engineer, P13). The guard blocks every other agent from running it.

One-run details (only from the arguments):

$ARGUMENTS

## Limits on autonomous action

- Allowed: `scripts/rollback.sh` with the target revision named in the arguments, after the human approves the permission prompt, and read-only inspection.
- Not allowed: `terraform apply` or `destroy` (D2), hand-editing cloud resources, deleting data, schema changes, scale changes (P8), or authoring or editing scripts.
- If the rollback script is missing, fails, or would destroy data, stop and return BLOCKED-ON: infra-engineer for script defects, the human for data or security decisions.

## Gates

1. The arguments state the context (deployment or incident), environment, target revision, and a recorded human approval. Otherwise stop and ask the human.
2. After rollback, smoke tests are re-run and the result is reported.
3. deploy-engineer records the rollback under `releases/**`; incident-responder records it under `docs/incidents/**`.
