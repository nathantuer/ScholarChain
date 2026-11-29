# Phase 14 human gate

Recorded by the orchestrator on 2026-11-29 from the human's messages. Decisions H14-1..H14-21 are in
`decision-register.md`; the human's messages are verbatim in `prompt.md`.

## What was reviewed

- The Phase 14 execution plan and its addendum (execution-plan.md), the integrity proposals P-A, P-B
  and P-C (integrity-proposals.md), and the human-reported prerequisites
  (human-reported-prerequisites.md).
- ER14-1 (entity-resolution-engineer): the first real `er-cluster-v2` run **failed** (exit 1,
  426 F9 decision-reference errors). No output was published.
- St14-1 (storage-engineer, read-only): the historical Phase 6 graph e301 was located and its
  checksums verified. The missing activation CLI was found.
- St14-2 (storage-engineer): the `activate` subcommand and the gated local real-Parquet check.
- IN14-1 and IN14-2 (infra-engineer): the deploy approval-file and commit-SHA repair, and the M1 fix
  (whole-string validation), m2 (binding rechecked after the build), m3 (README residual risk), n1.
- T14-1 and T14-2 (test-engineer): ApprovalTreeCheckSuite and the updated static pins. **Neither run
  handed back a report** (agent-reports/T14-2.md; decision register).
- St14-3 (storage-engineer): STORAGE.md documentation fixes m1, m4, n2.
- Reviews: R-P14-1 REQUEST-CHANGES; R-P14-2 **APPROVE, conditional** (reviews/).
- Full checks: full check 1 **FAILED** (EXIT=1, inputs `9c0b58bb…`); full check 2 **PASSED** (EXIT=0,
  inputs `d3779240…`) (verification/).

## Human verification

- `/usr/local/bin/bash -n scripts/deploy.sh` in `~/ScholarChain`: **EXIT=0** (H14-20). Agents are
  guard-blocked from this check and no test parses the script.
- Earlier human-reported fresh-checkout results at 985e03c (human-reported-prerequisites.md).

## Accepted

- Full check 2: `sbt -batch check` EXIT=0, 2244 s, 4,537 tests: 4,535 passed, 0 failed, 2 skipped,
  8 ignored. inputs-sha256 `d3779240e2c5c7d45e358dd078a5a627c4bc8e158c55dc611bd2c4e18e7d061d` over 800
  files, test marker written (verification/full-check-2.md).
- R-P14-2 APPROVE, with both conditions met (full check 2 and the human syntax check).
- The St14-2, IN14-1/IN14-2, T14-1/T14-2 and St14-3 changes, **for the local submission scope**
  (H14-20).

## Rejected or not accepted

- Option A (`.git/info/exclude` for the approval file) was rejected (H14-8).
- Full check 1 was not accepted. Its evidence is preserved.
- No ER v2 output is accepted: the run failed and the repair was never started.

## Manual changes

- None to repository source by the human in Phase 14. The human ran the syntax check, the earlier
  fresh-checkout validation at 985e03c, and will do all Git operations.
- The orchestrator wrote only `docs/agent-runs/phase-14/**`.

## Remaining risk (disclosed)

- **Professor's Phase 14 gate not satisfied.** No Terraform apply, no deployment, no smoke test, no
  image-digest check and no deployment report. W4 stays closed (H14-21).
- ER v2 regeneration is outstanding (ER14-1 failure; H14-5/H14-6 repair not started). The Spark v2
  rebuild was never run. Only the historical ER v1 graph e301 is verified, and only locally.
- R-P14-2 minor mi1-mi4 and nits nt1-nt4 accepted with disclosure; m5 open. **The live smoke-test
  script must not be used with real credentials while mi2 is open** (H14-20).
- The services do not check Neptune's ACTIVE run; `activate` needs `--neptune-cluster-id` (St14-3).
- Two test-engineer runs left no report; their guard incidents are unknown.
- Stop-hook `sbt check` runs overlapped the orchestrator's runs, and they cannot be prevented without
  disabling the hook. Full check 2 passed despite one overlap.
- AWS identity (G2(b)) never verified; spend to date unknown.

## Accepted commit hash

- Pending: the human's Phase 14 commit (commit-instructions.md). The orchestrator records it in
  commit.txt after a read-only check.
