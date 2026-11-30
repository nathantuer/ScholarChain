# Incident records

Owner: incident-responder (`docs/incidents/**`, [`docs/agents.md`](../agents.md) §3). Each record
carries the fields required by [`docs/assignment.md`](../assignment.md) ("Incident and rollback
requirements"): incident ID, start and end time, detection source, user-visible impact, relevant
trace and run IDs, timeline, root cause, recovery action, data-integrity assessment, follow-up owner,
and preventive test or control.

Both records describe real events in the Phase 14 live window. Neither is a manufactured exercise.
They were written from archived repository evidence only, with no AWS call (work order IR-F, human
approval F17-10). Inferences are labelled as inferred; times missing from the evidence are marked
"not recorded".

| Incident ID | Title | Status | Follow-up owner | Record |
|---|---|---|---|---|
| INC-2026-11-30-01 | Phase 14 ECS deployment never became stable: every task exited with code 2, "the configuration file cannot be read"; contributing deploy-path defects (OCI index not scannable, `deploy.sh` scan-status pagination, `cleanup.sh` foundation "no Plan: line" and the direct-destroy deviation, ExpiredToken during teardown) | Closed by teardown; not repaired; root cause inferred, not verified | build-engineer, with service-engineer; infra-engineer for the deploy-path defects | [INC-2026-11-30-01](INC-2026-11-30-01-ecs-deploy-config-read-failure.md) |
| INC-2026-11-30-02 | Credential exposure and handling: session token pasted into an external chat service (C1); session token printed into the orchestrator's output (C2); one orchestrator AWS call against H14-13 (C3); credential-bearing DEBUG logs (C4) | Contained, not closed: CloudTrail check not done; no formal revocation beyond expiry and role deletion; raw logs and an expired credential file await the human's removal | human (security decisions, local file removal); factory-engineer and infra-engineer for controls | [INC-2026-11-30-02](INC-2026-11-30-02-credential-exposure-and-handling.md) |

Related: [`docs/threat-model.md`](../threat-model.md) §5, [`docs/runbook.md`](../runbook.md) §8,
[`reports/final-report.md`](../../reports/final-report.md) §21,
[`docs/agent-runs/phase-14/cleanup-evidence.md`](../agent-runs/phase-14/cleanup-evidence.md).
