# INC-2026-11-30-02: Credential exposure and credential-handling incidents in the Phase 14 live window

| Field | Value |
|---|---|
| Incident ID | INC-2026-11-30-02 (four related events, C1-C4, numbered as in [`docs/threat-model.md`](../threat-model.md) §5) |
| Status | **Contained, not closed.** Open items in §9. |
| Severity | Security: one temporary session token exposed to an external service (C1); three handling breaches with no known external exposure (C2-C4). |
| Environment | Phase 14 live window W4, AWS us-east-2, 2026-11-29 evening to 2026-11-30 morning |
| Author | incident-responder, 2026-11-30, under work order IR-F (human approval F17-10) |
| Sources | Archived repository evidence only. No AWS call, no CloudTrail query, no revocation and no file deletion was performed for this record. |

**No token, access key, secret key, signature or account ID is reproduced in this record.** All times
are CST (UTC-6). "About" times are the times recorded in the decision-register rows. A time that is
not in the evidence is marked "not recorded".

## 1. Start and end time

| Event | Start | Containment or end | Evidence |
|---|---|---|---|
| C3: orchestrator AWS call against H14-13 | not recorded; disclosed in the row of about 22:25, 2026-11-29 | immediate: one call, not repeated; later tests stubbed `aws` | H14-45 |
| C4: credential-bearing DEBUG logs | not recorded (the logs were written from the batch runs that began after about 22:25); detected in the row of about 22:50, 2026-11-29 | logs set to mode 0600 at detection; wire logging suppressed for later runs from about 00:12, 2026-11-30; sanitised archive 01:46-01:51; raw logs **still on local disk** at about 13:46 | H14-46, H14-53, H14-59, `cleanup-evidence.md` |
| C2: orchestrator printed a session token into its session output | not recorded; between about 22:42 (the loader session) and the disclosure row of about 23:38, 2026-11-29 | the session expired by about 23:42 (stated in the register); later log reads filtered credential patterns | H14-50 |
| C1: human pasted a session token into an external chat service | paste time not recorded; the session was assumed at about 23:41, 2026-11-29; reported in the row of about 00:10, 2026-11-30 | session expiry by about 00:41 (at most 1 h; stated, not verified); local files holding that session's secret key deleted at about 00:12; role deleted 02:53-02:58 | H14-51, H14-53, H14-61 |
| Incident as a whole | about 22:25, 2026-11-29 (earliest disclosure) | **not closed**: open items in §9 | — |

## 2. Detection source

- **C1:** self-report by the human to the orchestrator (H14-51, "Credential exposure (human report)").
- **C2:** self-disclosure by the orchestrator (H14-50, "Disclosure").
- **C3:** self-disclosure by the orchestrator (H14-45, "Disclosure").
- **C4:** the orchestrator's read-only pattern scan of the private logs (H14-46): `p14-build-corpus.log`
  held 1,792 and `p14-load-neptune.log` 2,528 matching lines.

No automated control detected any of the four events. The guard does not see command output, and
no log scanner ran inside the batch scripts before the teardown sanitiser (inferred from H14-46 and
H14-49).

## 3. User-visible impact

- No service user was affected; the runtime never served a request (INC-2026-11-30-01).
- **Security exposure (C1):** a temporary session token of the `sc-p14-ingest` embedding-ingest role
  reached an external chat service (ChatGPT) and is treated as exposed (H14-51).
- **Model-context exposure (C2):** one session token of the loader session reached the
  orchestrator's local session output and the model context; it was written to no file (H14-50).
- **Process breach (C3):** the agreed execution rule H14-13 (the human runs every AWS command) was
  broken once by a read-only call under the human's default credentials; output not printed (H14-45).
- **Local exposure risk (C4):** private logs on the human's machine held temporary access key IDs,
  session tokens and SigV4 signatures; no secret access key and no API key (H14-46).
- Whether the exposed C1 session was used by anyone else is **unknown**: the CloudTrail check was
  not done (§9).

## 4. Relevant trace and run IDs

| Identifier | Value | Evidence |
|---|---|---|
| Exposed role (C1) | `sc-p14-ingest` (embedding-ingest role, `identity` root) | H14-51 |
| Ingest attempt using that session (C1) | `run1:f13892d6…`, 23:41-23:55 | H14-51 |
| Local file that held the C1 session's secret key | `p14-creds-ingest` (mode 0600; deleted) | H14-51, H14-53 |
| Log being read during C2 | `p14-status-neptune.log` (private) | H14-50 |
| Logs with credential lines (C4) | `p14-build-corpus.log`, `p14-load-neptune.log` (private, mode 0600) | H14-46 |
| Fresh credential file after C1 | `p14-creds-r` (expired; still present at about 13:46) | H14-53, `cleanup-evidence.md` |
| Logging control | private `p14-logback.xml` | H14-53 |
| Sanitised evidence archive | `evidence-20261130T074818Z-a51883b2acb3-p14-window`, 42 files, manifest sha256 `23302d13…3ff6`; 20 sanitised logs | H14-59 |

No AWS request ID or CloudTrail event ID is available: no CloudTrail query was run.

## 5. Timeline

| Time (CST) | Event | Evidence |
|---|---|---|
| 2026-11-28 | Rule H14-13: the human runs every approved AWS command; no agent receives full-access AWS credentials. | H14-13 |
| about 22:05, 11-29 | Restricted role assumptions L1 and L2 succeeded; the credentials file is mode 0600. | H14-42 |
| not recorded (disclosed about 22:25, 11-29) | **C3.** An orchestrator self-test sourced `common.sh`, which ran `aws sts get-caller-identity` (read-only) from the orchestrator's shell under the human's default credentials. Output not printed. Later tests stubbed `aws`; not repeated. | H14-45 |
| about 22:42, 11-29 | Loader session obtained for batch 1 (the session later printed in C2). | H14-50 |
| about 22:50, 11-29 | **C4 detected.** Orchestrator scan: 1,792 and 2,528 credential-pattern lines (temporary access key IDs, `X-Amz-Security-Token` values, SigV4 signatures; no secret access key, no API key). The orchestrator set all private logs to mode 0600 (local chmod). Rule recorded: these logs must not be archived as they are. | H14-46 |
| about 23:10, 11-29 | Teardown prepared with a sanitised-copy step and a credential re-scan that must be clean before archiving. | H14-49 |
| not recorded (disclosed about 23:38, 11-29) | **C2.** While reading `p14-status-neptune.log`, an orchestrator command printed one `x-amz-security-token` value of the loader session into the local session output. Not repeated in any file. All later log reads filter credential patterns. | H14-50 |
| about 23:41, 11-29 | Embedding-ingest role session (`sc-p14-ingest`) assumed for ingest attempt `run1:f13892d6…`. | H14-51 |
| not recorded (between about 23:41 and about 00:10) | **C1.** A temporary session token of that session, printed in the human's terminal, was pasted into an external chat service (ChatGPT). | H14-51 |
| about 00:10, 11-30 | C1 reported by the human. Orchestrator scan: 0 `aws_secret_access_key` / `SecretAccessKey` matches in the logs; the secret key exists only in `p14-creds-ingest` (mode 0600). Inferred low risk, not proof. Teardown sanitiser hardened: all DEBUG lines dropped, lower-case `x-amz-security-token` and `authorization` lines dropped, case-insensitive re-scan including the session-token prefix; a local test left 0 residual patterns. Read-only CloudTrail check recommended. | H14-51 |
| about 00:12, 11-30 | Human approval H14-53 requires fresh credentials, addressing the exposed session and suppressing credential-containing debug output. The orchestrator **deleted the local files `p14-creds` and `p14-creds-ingest`** (the latter held the exposed session's secret key). Fresh sessions go to `p14-creds-r`. **Formal revocation ("revoke older sessions") not done**: an IAM change outside Terraform needs a human security decision. `p14-logback.xml` (AWS SDK and HTTP client at WARN) passed to every later CLI run; DEBUG wire and header logging suppressed. | H14-53 |
| by about 00:41, 11-30 | The C1 session expires (at most 1 h after about 23:41). Stated in the register; the expiry was not observed. | H14-51 |
| 01:00, 11-30 | Related handling: a human-pasted diagnostic output contained the account ID; it is kept out of every file. | H14-56 |
| 01:46-01:51, 11-30 | Batch 5: only sanitised logs archived (20 sanitised logs in a 42-file redacted archive; nothing uploaded). Copies that still matched after sanitisation are removed from the archive set and reported. | H14-58, H14-59 |
| 02:53-02:58, 11-30 | Batch 13: the identity destroy (19) removed the roles, including the exposed embedding-ingest role. CloudTrail check still recommended. | H14-61 |
| 03:03, 11-30 | Batch 6: temporary credential files and the auth header file deleted; `/etc/hosts` line removed. | H14-62, `cleanup-evidence.md` |
| about 13:44-13:46, 11-30 | Local hygiene state recorded: the local API key file no longer present; **remaining, private and outside the repository: one expired credential file `p14-creds-r`, and raw DEBUG logs (mode 0600) with expired session tokens**, both listed for the human to delete. | `cleanup-evidence.md` "Local secret hygiene" |
| not recorded (Phase 17, 11-30) | Independent hygiene review F17-B: no secret, full account ID or forbidden file tracked or in the commit set; SHOULD-FIX items listed for the human (F17-5). | `docs/threat-model.md` §5 |

## 6. Root cause

- **C1:** a human handling error: terminal output that contained a live session token was copied
  into an external service. Contributing (inferred): the session token was printed to the terminal
  at all, because the CLIs ran with DEBUG wire logging until H14-53, and the pasted output was not
  filtered first.
- **C2:** an orchestrator handling error: a log read did not filter credential patterns, although C4
  had already shown at about 22:50 that the private logs contained session tokens (H14-46, H14-50).
- **C3:** an orchestrator process error: a local self-test sourced a batch library whose
  initialisation calls AWS, without stubbing `aws` first, so the call ran under the human's default
  credentials (H14-45). Contributing (inferred): `common.sh` makes a live call at source time.
- **C4:** a configuration gap: the CLI runs logged the AWS SDK and HTTP client at DEBUG, which writes
  request headers, including session tokens and signatures, to the log (H14-46). No logging
  configuration that suppresses wire logging was in place until H14-53.

Common factor (inferred): credential-bearing output existed in plain text on the operator's machine,
and controls were manual and applied after detection.

## 7. Recovery action

Recorded as it happened. No action below was taken by incident-responder.

| Event | Action taken | By | Evidence |
|---|---|---|---|
| C1 | Local files holding the exposed session's secret key deleted (local files only) | orchestrator, about 00:12 | H14-53 |
| C1 | Fresh sessions into a new file for the remaining batches | human | H14-53 |
| C1 | Session expiry relied on (by about 00:41) | — | H14-51 |
| C1 | Role `sc-p14-ingest` deleted with the identity root | human, 02:53-02:58 | H14-61 |
| C1 | **Not done:** formal revocation ("revoke older sessions"), a human security decision; **not done:** read-only CloudTrail check of the session | — | H14-53, H14-61 |
| C2 | All later log reads filter credential patterns; the value is not repeated in any file | orchestrator | H14-50 |
| C3 | Later tests stubbed `aws`; not repeated; disclosed | orchestrator | H14-45 |
| C4 | Logs set to mode 0600 and kept private; never archived raw; sanitiser hardened and tested; only sanitised copies archived; wire logging suppressed for later runs | orchestrator (chmod, scripts), human (runs) | H14-46, H14-51, H14-53, H14-59 |
| All | Temporary credential and header files deleted in batch 6 | human, 03:03 | H14-62 |

The register states that requests with the C1 session's credentials fail after the role is deleted
(H14-51). Incident-responder did not verify this.

## 8. Data-integrity assessment

- **No evidence of unauthorised access or modification** exists in the repository record, but this
  is **not verified**: the CloudTrail check of the exposed session was not done.
- Inferred low risk for C1: a session token without its secret access key cannot sign requests, and
  the orchestrator's scan found 0 secret-access-key matches in the logs (H14-51). The secret key file
  stayed local (mode 0600) and was deleted at about 00:12 (H14-53). This is inference, not proof.
- The C1 role's scope was the embedding ingest (Bedrock Titan and S3 Vectors writes, inferred from
  its name and use in H14-51). The ingest outputs it could reach (vector buckets in the `data` root)
  were destroyed in the teardown (H14-61, H14-62), so any change through that session would no longer
  affect a retained data store. The retained base bucket's access by that role is not recorded.
- C2, C3 and C4 involved no external transmission recorded in the evidence. C3 was a read-only
  identity call.
- Repository integrity: the F17-B review found no secret or full account ID tracked or in the commit
  set (`docs/threat-model.md` §5). Incident-responder did not repeat that review.

## 9. Follow-up owner and open items

| Open item | Owner | Evidence |
|---|---|---|
| Read-only CloudTrail check of the exposed `sc-p14-ingest` session (from about 23:41 to its expiry): any call from a source other than the human's ingest run | **human** (security decision; may route a read-only inspection to an approved agent) | H14-51, H14-61; **not done** |
| Decide whether any further revocation or account-level action is needed beyond expiry and role deletion | **human** (security review) | H14-53; **not done** |
| Delete the remaining private files: expired credential file `p14-creds-r` and the raw DEBUG logs with expired tokens | **human** | `cleanup-evidence.md`; **pending**; not re-checked by incident-responder |
| SHOULD-FIX hygiene items from F17-B (real resource IDs in Phase 6 evidence, a session-name UUID, a partial account reference) | human | F17-5, `docs/threat-model.md` §5 |
| Make the wire-logging suppression part of the repository's CLI logging defaults rather than a private file | owner unclear (CLI logging configuration); orchestrator to route for a human ownership decision | H14-53 |
| Orchestrator log-reading and self-test controls (C2, C3) | factory-engineer (agent-system controls), human ratification | H14-45, H14-50 |

## 10. Preventive test or control

1. **Wire logging off by default (C1, C4):** a test that the CLIs' default logging configuration sets
   the AWS SDK and HTTP client loggers to WARN or above, so a run never writes request headers.
   Owner to be assigned (see §9).
2. **Log sanitiser test (C4):** the hardened sanitiser rules (drop DEBUG lines, case-insensitive
   token and authorization headers, session-token prefix re-scan) moved into a repository script with
   a test over synthetic credential-shaped strings; the H14-51 local test is the model. Owner:
   infra-engineer (`scripts/**`).
3. **Self-tests stub `aws` before sourcing (C3):** the batch library refuses to run a live AWS call
   unless an explicit operator flag is set, and its tests run with a stub. Owner: infra-engineer for
   any repository script; the Phase 14 batch scripts are private.
4. **Filtered reads of private logs (C2):** an orchestrator rule that private logs are read only
   through a credential filter. Owner: factory-engineer, human ratification.
5. **Human handling (C1):** never paste terminal output from a credentialed session into an external
   service; filter it first. Shorter session durations for operator roles. Owner: human.
6. **Revocation runbook:** a documented, Terraform-routed or human-approved path for revoking role
   sessions, decided before the next live window. Owner: human, with infra-engineer.

None of these controls exists in the repository today except as described in the register for the
private Phase 14 scripts.

## 11. Evidence

- [`docs/agent-runs/phase-14/decision-register.md`](../agent-runs/phase-14/decision-register.md), rows
  H14-13, H14-42, H14-45, H14-46, H14-49, H14-50, H14-51, H14-53, H14-56, H14-59, H14-61, H14-62.
- [`docs/agent-runs/phase-14/cleanup-evidence.md`](../agent-runs/phase-14/cleanup-evidence.md), "Local
  secret hygiene (batch 6)".
- [`docs/threat-model.md`](../threat-model.md) §5 (C1-C4).
- [`docs/runbook.md`](../runbook.md) §8, row "Logs".
- [`reports/final-report.md`](../../reports/final-report.md) §21, item 8.
- [`docs/agent-runs/phase-17/decision-register.md`](../agent-runs/phase-17/decision-register.md), F17-5,
  F17-7, F17-10.
