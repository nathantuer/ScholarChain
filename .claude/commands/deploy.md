---
description: Route an approved ScholarChain deployment to deploy-engineer, with the D2 and P12 human gates.
argument-hint: "<approved commit> <environment> <plan checksum> <approval reference>"
---

# /deploy

Responsible agent: **deploy-engineer** (L2). The orchestrator routes; it does not deploy inline.

One-run details (only from the arguments, never persisted to role or project files):

$ARGUMENTS

## Gates before routing (orchestrator checks, human confirms)

1. The human has verified the Terraform plan checksum, the target AWS account and Region, cost bounds, and that there is no unexplained destroy or replacement (README Phase 14).
2. The human has executed `terraform apply` for the approved plan, or confirms no apply is needed. **No agent runs terraform apply (D2). deploy-engineer never runs the apply step (P12).**
3. The arguments name the approved commit, environment, plan checksum, and a recorded human approval for this run. If any is missing, stop and ask the human; do not invoke deploy-engineer.
4. Any capacity or scale change beyond the approved manifest needs a separate human approval (P8).

## Work order for deploy-engineer

Use the deploy-engineer agent to deploy the approved commit to the approved environment using only committed scripts under `scripts/` named in the approval:
- Refuse a dirty working tree; confirm `git rev-parse HEAD` equals the approved commit.
- Run the approved deployment script, then the smoke-test script. Each script run requires the human to approve the permission prompt.
- On smoke-test failure, run `scripts/rollback.sh` as approved, then stop.
- Write the execution report and release record under `releases/**`.
- Return the full report contract.

## After the run

Route any script or Terraform defect to infra-engineer. Route review to code-reviewer when the phase requires it. The human records the gate decision under `docs/agent-runs/`.
