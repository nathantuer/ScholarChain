# Phase 12 closure evidence and human Git handback (H12-G1)

> **Committed and pushed by the human (H12-G2): `4826cd2e19c7ac23ac94f26ede7d1ebd3197625d`**, 137
> files; see `commit.txt` and `human-gate.md`. The outstanding requirements in section 2 remain open.

Date 2026-11-28. Start commit `ec051a6`. Prepared by the orchestrator; Git is human-only (CLAUDE.md
rule 10). No AWS call, Terraform execution, deployment, model invocation, state migration or Git
mutation was made for this closure.

## 1. What is accepted (H12-G1)

- Local implementation: 12 Terraform roots plus `modules/naming`, the six operational scripts and
  `scripts/lib/common.sh`, documentation (README §12-§16, PLANNING.md, REMOTE-STATE.md).
- Testing: the infra suites (151 tests) inside `sbt -batch check`; see section 3.
- Independent review: R-P12-1 (REQUEST-CHANGES, resolved), R-P12-2 APPROVE, R-P12-3 APPROVE,
  R-P12-4 APPROVE (actual plans).
- Human validation: `bash -n` SYNTAX-OK for deploy.sh, rollback.sh, cleanup.sh, lib/common.sh;
  `-rwxr-xr-x` on all ten `scripts/*.sh` (H12-F1).
- Six AWS-backed plans, checksums signed against the `.tfplan.sha256` files (H12-G1; re-hash
  2026-11-28 matches all six):

| Root | Plan | Signed SHA-256 |
|---|---|---|
| base | No changes | e19bb84dbe119a36b12ed544ec9fc32fb9e83799113ea0a1fec7198a4dc53019 |
| foundation | outputs only | 47e9e2ddfa54b763b8d3165ffd54e84374ae7af4ab1596790fa92f510c7a7d2c |
| network | 25 add | f4d57355e94b22be5f634382225642b5c65dcc551d182b5718e15f3bac71c1f4 |
| identity | 19 add | 21be6e188bb07199694b595faba5162e06af71a487c732405ecce06a6fc4e9d9 |
| storage-it | 12 add | 8a061baaf2870dbae0a577eef37816a69dca0a245a2c54507346379655ed7bd3 |
| data | 12 add | 04203a7bdb0489e7837d37f50a9028da5206694234a94327dbdc6bc9d357b12c |

Plan acceptance only: nothing is provisioned, and no apply is authorized.

## 2. Outstanding acceptance requirements and dependency limitations

- **Not plannable yet** (expected counts are provisional evidence only, never plans):
  `neptune-it` (after storage-it is applied), `emr-run` (an approved run), `neptune` (network and
  data applied), `runtime` (network and identity applied, an image_tag), `workflow` (identity
  applied), `observability` (network applied). Each needs a real, independently reviewed plan before
  its eventual execution. The full professor acceptance gate is **not** claimed as satisfied.
- Phase 13 carry-overs (accepted): SWO-9 (m-C rollback and task-definition deregistration), SWO-10
  (n-E, n-F, n-G documentation), SWO-11 (R-P12-4 m1-m4, n1-n4; Neptune engine family vs
  `parameter_group_family` and `neptune_query_timeout` placement verified before the first neptune
  plan). README:2190 still carries the superseded "$20" wording (SWO-11 m3; the decision register is
  corrected).
- Costs are unverified estimates (README §14.12), not guaranteed prices. Budget: the existing
  $25 MONTHLY AWS budget; total project limit $25 including external APIs.
- Signed plans go stale once any state changes; recompute the hash and compare with the
  `.tfplan.sha256` file immediately before any apply.
- Live checks still pending: rendered "(known after apply)" policies (identity task_execution,
  storage-it loader/runtime), the O-1 404-vs-403 behaviour, interface endpoint and ingress windows.
- Incident (progress-ledger, 2026-11-28): an orchestrator scan read the ignored base state file
  locally; nothing left the machine or entered the repository.

## 3. Test-marker currency

`verification/full-check-4.md`: `sbt -batch check` exit 0 on 2026-11-28, 4,328 Scala tests passed,
0 failed, 8 ignored; 387 Python tests passed; marker written with
inputs-sha256 `755d7f701c22dbb23498529620455b9615619cb3860f2e826ab1b5c78cc74408` over 777 relevant files
(same as full-check-3). Only `docs/agent-runs/**` changed since, which is not relevant (§8.1), so the
marker is current for the commit.

## 4. Sensitive-file exclusions (verified with `git status --ignored`)

Never stage or commit:

- `infra/terraform/base/terraform.tfstate`, `infra/terraform/emr-run/terraform.tfstate`,
  `infra/terraform/emr-run/terraform.tfstate.backup` (ignored).
- `infra/terraform/emr-run/run.auto.tfvars` (ignored) and any private `*.tfvars`.
- Every `infra/terraform/*/.terraform/` directory (ignored).
- Outside the repository, never copied in: `~/.scholarchain/` (private var files, including the
  trusted principal ARN) and `~/scholarchain-plans/` (unredacted plans, logs and console captures
  containing the account number).
- `docs/autograder-repair-backlog.md` stays untracked.
- `.claude/.last-test-run` and `.claude/settings.local.json` (ignored).

The Phase 12 evidence under `docs/agent-runs/phase-12/` contains no full account number and no
e-mail address (orchestrator scan, 2026-11-28); it names the account only by its last four digits
and the role name `AccountFullAccessRole`.

## 5. Exact files to stage (137 paths)

8 modified tracked files, 76 new files under `infra/`, `scripts/` and `tests/`, and 53 new files under
`docs/agent-runs/phase-12/` (including this file and `verification/full-check-4.md`). New
`.terraform.lock.hcl` files are staged, as for the existing roots (base, emr-run, neptune-it,
storage-it already track theirs).

```sh
cd ~/ScholarChain
git add .gitignore \
  infra/terraform/README.md infra/terraform/PLANNING.md infra/terraform/REMOTE-STATE.md \
  infra/terraform/emr-run/main.tf infra/terraform/emr-run/outputs.tf \
  infra/terraform/emr-run/variables.tf infra/terraform/emr-run/versions.tf \
  infra/terraform/neptune-it/versions.tf infra/terraform/storage-it/versions.tf \
  infra/terraform/environments/course.tfvars.example \
  infra/terraform/modules/naming/main.tf \
  infra/terraform/foundation infra/terraform/network infra/terraform/identity \
  infra/terraform/data infra/terraform/neptune infra/terraform/runtime \
  infra/terraform/workflow infra/terraform/observability \
  scripts/plan.sh scripts/deploy.sh scripts/rollback.sh scripts/smoke-test.sh \
  scripts/run-bounded-pipeline.sh scripts/cleanup.sh scripts/lib/common.sh \
  tests/src/test/scala/scholarchain/tests/infra \
  docs/agent-runs/phase-12
git status --short                    # only ?? docs/autograder-repair-backlog.md may remain
git diff --cached --name-only | wc -l # expect 137
git diff --cached --name-only | grep -E 'tfstate|\.tfvars$|/\.terraform/|autograder-repair-backlog' \
  && echo STOP-SENSITIVE || echo OK-NO-SENSITIVE
git diff --cached --summary scripts | grep 'mode 100755' | wc -l   # expect 6 (lib/common.sh is sourced, mode 644)
git commit -m "Phase 12: Terraform infrastructure, operational scripts, tests and reviewed plans"
git push
```

No `Co-Authored-By` or other AI trailer. As in earlier phases, the human may then record the gate
and commit hash in a second commit ("Phase 12: record human gate and commit evidence").
