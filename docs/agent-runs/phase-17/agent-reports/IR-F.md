# Agent report IR-F (incident-responder), returned about 14:10 CST on 2026-11-30

The orchestrator transcribed this report's content.

The agent wrote both incident records and their index under `docs/incidents/`, using only archived repository evidence. It made no AWS calls, ran no rollback, script or recovery action, and made no Git changes.

**STATUS:** COMPLETE

**OWNER:** incident-responder

**WORK ORDER:** IR-F (Phase 17, approval F17-10). The brief is in the orchestrator's dispatch prompt, summarised in register row F17-7 and F17-10:
- INC-2026-11-30-01: ECS deploy exit 2, plus the deploy-path defects that contributed to it.
- INC-2026-11-30-02: credential incidents C1-C4.
- An index file.

**FILES CREATED:**
- `docs/incidents/INC-2026-11-30-01-ecs-deploy-config-read-failure.md`
- `docs/incidents/INC-2026-11-30-02-credential-exposure-and-handling.md`
- `docs/incidents/README.md`

**FILES MODIFIED:** none

**COMMANDS RUN:** read-only only.
- `grep`, `sed`, `cat` and `ls` over the phase-14 register, `cleanup-evidence.md`, `docs/threat-model.md`, `docs/runbook.md`, `reports/final-report.md`, `Main.scala`, `docker/services/Dockerfile` and `infra/terraform` variables.
- A scan of the new records for credential and account-ID patterns: exit 1, no matches, which is the intended result.
- Link-target checks: 8 of 8 ok.

**TEST RESULTS:** not run. Only documentation under `docs/**` changed; §8.1 rule 3 treats it as not relevant source.

**VALIDATION RESULTS:**
- **Assignment fields** (assignment :3120-3132) present in both records: incident ID, start and end time, detection source, user-visible impact, trace and run IDs, timeline, root cause, recovery action, data-integrity assessment, follow-up owner, and a preventive test or control.
- **No credential, key or account ID** in either record.
- **Links:** all resolve.
- **Writes:** only under `docs/incidents/**`.

**ASSUMPTIONS:**
- **Times** are CST. 07:27Z is taken as 01:27 CST. That the wait-stable step ran from 01:27 to 01:42 is labelled inferred.
- **Service end time:** the services ended with the runtime destroy in batch 12. The exact time is not recorded.
- **No rollback was possible**, because this was the first runtime deploy. Labelled inferred.
- **Role scope** of `sc-p14-ingest` is inferred from its name and use.
- **cleanup.sh fix owner:** infra-engineer, taken from the ownership map.

**RISKS:**
- **INC-01 §6 has new source-review leads, labelled inferred and untested:**
  - The Dockerfile copies the config file as root:root, mode 0444, into a `/app/config` directory that `COPY` creates implicitly. The service runs as uid 10001. If that directory's mode does not let uid 10001 enter it, the read fails.
  - A `docker cp` check runs with daemon privileges, so it cannot prove that uid 10001 can read the file.
  - `Main.scala:99-101` discards the exception, so the log cannot tell "permission denied" from "no such file".

  These are leads for build-engineer and service-engineer, not findings.
- **Private files not re-checked:** the status of the private credential file and the raw logs comes from `cleanup-evidence.md`.
- **Private logs not read:** their facts come through the register.
- **Role-deletion effect:** that requests with the session fail after the role was deleted is quoted from H14-51, not verified.
- **Possible misuse of the exposed session** stays unknown until the CloudTrail check is done.

**MANUAL ACTION REQUIRED (human):**
- The CloudTrail check of the exposed session.
- A decision on whether further revocation is needed.
- Deleting the local credential file and the raw logs, after the archive is confirmed.
- Optional: rerun the read-only tag listing.
- Routing the follow-ups:
  - build-engineer and service-engineer: a container-start test, the exit-2 fix, and logging the reason when the config read fails;
  - infra-engineer: the `deploy.sh` pagination defect, OCI-index detection, the `cleanup.sh` no-change root, stopped-task diagnostics in wait-stable, and a log sanitiser;
  - factory-engineer: filtered log reads for the orchestrator;
  - a human ownership decision on the default logging configuration of the CLIs.

**BLOCKED-ON OWNER:** none

**BLOCKED-ON EVIDENCE:** none

**NEXT GATE:** a code-reviewer review of `docs/incidents/**`, then the human's review. The orchestrator's §8.2 check applies first.
