---
description: Route incident diagnosis and the incident record to incident-responder; destructive, data, and security actions escalate to the human.
argument-hint: "<incident summary> <environment> <detection source> <approved recovery actions or none>"
---

# /incident

Responsible agent: **incident-responder** (L2, limited to `scripts/rollback.sh` and bounded recovery).

One-run details (only from the arguments):

$ARGUMENTS

## Work order for incident-responder

Use the incident-responder agent to diagnose the incident with read-only inspection and write the incident report under `docs/incidents/**` with: incident ID, start and end time, detection source, user-visible impact, trace and run IDs, timeline, root cause, recovery action, data-integrity assessment, follow-up owner, and preventive test or control.

## Gates and escalation

- Recovery actions run only if the arguments list them as approved. Otherwise incident-responder diagnoses and reports only.
- Data destruction or repair, schema changes, security changes, IAM or KMS changes, and scale changes escalate to the human (P8).
- Rollback follows the `/rollback` rules (`scripts/rollback.sh` only).
- Never manufacture a destructive incident in a shared course account.
- Code, script, or Terraform fixes are routed by the orchestrator to the owner named in `docs/agents.md`.
