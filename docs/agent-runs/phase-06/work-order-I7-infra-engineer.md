# Work order I7: infra-engineer, record what run e301 verified in the Terraform README

**Authority:** `decision-register.md`, round 4 ("after the run, all permitted verification, output
validation, reviews and documentation"). Budget: 15 minutes. Documentation only.

**Allowed write:** `infra/terraform/README.md` only. Not relevant under §8.1: no sbt. No Terraform
command, no AWS call, no script run, no Git write.

**Source of truth (read, do not change):** `docs/agent-runs/phase-06/emr-run-report-e301.md`
§6 and §7. Do not invent anything; the account ID stays out.

## Changes

1. **Line 6** (R-P1-2 NIT 2): "Agents never plan, apply, …" is out of date. Rounds 3 and 4 of the
   decision register authorized infra-engineer to run read-only `plan` of `base` and `emr-run`
   (plan files in the scratchpad). Say so precisely, and keep: agents never apply, destroy, upload or
   launch.
2. **§3.4, lines 403-406:** replace "Which exact rules EMR adds in a public subnet is unverified
   here" with what run e301 observed (2026-11-23, read-only): ingress on both groups only from the
   two EMR groups themselves (TCP, UDP and ICMP, all ports), plus TCP 8443 on the primary group from
   the AWS-managed prefix list for the EMR service; no CIDR ingress. Keep the instruction to stop on
   anything else.
3. **§1.4 or the §1.3 note on S3A and the event-log folder:** one sentence each where the README
   calls an item unverified: S3A credentials on the client-mode driver worked, and EMRFS wrote the
   event log under `spark-events/eventlog_v2_<application>/` in run e301. Only change wording that
   currently says "unverified" or similar for these items.
4. **§6.1:** add one line: after a self-terminated run, the destroy plan must show exactly
   `aws_emr_cluster.graph_run` (1 to destroy) and nothing from `base`; the two `data` sources are
   not destroyed.

Report with the contract in `docs/agents.md` §7, with the diff.
