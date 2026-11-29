# Phase 14 integrity proposals (orchestrator, for human decision) — H14-6, H14-8

Nothing here is executed. Every Git action below is for the human to run.

## P-A. Approval-file and commit-SHA conflict (H14-8)

**The conflict.** The deploy script refuses a dirty tree (`git status --porcelain`) and any
`--git-sha` that is not HEAD (infra/terraform/README.md §15.3 and §15.5). Its `--approval-ref` must
be an existing file under `docs/agent-runs/` (`scripts/lib/common.sh:295-330`), and it must
contain the runtime PLAN-SHA256 and the Git SHA. The PLAN-SHA256 depends on
`image_tag = <git sha>`, so the approval file can't be in the commit it approves:
- left untracked, the tree is dirty;
- committed, HEAD moves and the image and plan no longer match it.

No ordering of commits removes this. The script has to change.

**Proposed change** (infra-engineer owns `scripts/**`; tests under `tests/**` by test-engineer or
infra's existing suites; independent code-reviewer):
1. In the source-tree check, and in the post-build "tree still clean" check, accept exactly one
   `git status --porcelain` entry: `?? <approval-ref>`. That means the approval file itself,
   **untracked**, under `docs/agent-runs/`, as already validated by `sc_check_approval`. Any other
   entry still refuses with exit 3, including a modified tracked file, a second untracked file, or
   the approval file tracked and modified.
2. Write the approval file's SHA-256, and the fact that it was untracked at deploy time, into the
   deployment record under `releases/`. Print both as a STEP line.
3. The human commits the approval file with the Phase 14 evidence afterwards. Anyone can then
   confirm that `shasum -a 256` of the committed file equals the hash in the record. This is the
   same pattern as `commit.txt`: the evidence of a commit lives in the next commit.
4. Apply the same rule to the rollback script's tree check if it has one, so a rollback during the
   window is not blocked.
5. Tests:
   - each refusal case;
   - the single allowed entry;
   - a path with spaces or a quoted path refused;
   - a symlinked approval refused (this exists already);
   - the hash recorded in the record.

**Consequence.** The deployment commit becomes **X′ = 985e03c + this script change**. That needs:
- the full `sbt -batch check`, because tests change;
- the human's commit and push of X′;
- a fresh clone at X′;
- `package.sh` at X′;
- the runtime plan with `image_tag = X′`.

The 985e03c package and validation remain valid evidence for 985e03c. They do not count as the
deployed build.

Rejected alternatives:
- `.git/info/exclude` (H14-8).
- An approval file outside `docs/agent-runs/`, which weakens the R-P12-1 n4 rule.
- Committing the approval file and deploying the parent SHA, which breaks "`--git-sha` is HEAD"
  and needs a larger change.

## P-B. Isolated workspaces (H14-6, H14-8)

| Workspace | Path | Commit | Purpose | Who writes |
|---|---|---|---|---|
| Main checkout | `~/ScholarChain` | 985e03c, then X′, then the repair commit | The P-A script change, then the ER repair; Terraform state and the human's plans and applies (state lives only here); the orchestrator's `docs/agent-runs/phase-14/` | Agents through the hooks; Git by the human |
| Deployment clone | `~/ScholarChain-deploy-<X′ short>` (new fresh clone at X′) | X′, frozen | `package.sh`, then the deploy run with the untracked approval file copied in, then the smoke test. Nothing else changes there | Human: clone and package. deploy-engineer: runs the deploy script and writes its record file there |
| Validation clone | `~/ScholarChain-phase14-validation` | 985e03c | Existing evidence; left unchanged | — |
| ER work data | `~/ScholarChain-work/phase-14/` | — | ER14-1 failure evidence (kept), the repaired v2 run, the Spark rebuild | ER and Spark agents |

Why no worktree or branch is needed tonight:
- The agents' hooks and path fences are bound to the session's project directory, `~/ScholarChain`.
- So the repair has to happen there.
- Isolation comes from **ordering**: X′ is committed and frozen in the deployment clone *before* the
  ER repair touches `modules/entity-resolution/**`.
- The deployment then runs only from the frozen clone, so the repair can't change the deployed
  bytes, the image tag or the plan checksums.

Checks the reviewer can run:
- `git diff X′ -- infra/terraform scripts` in the main checkout is empty at the time of each human
  plan. The repair touches only `modules/entity-resolution/**` and its tests.
- The plan records' commit provenance names the checkout commit, and the reviewer compares it
  with X′.
- If the human prefers full separation, an optional `git worktree add` or branch is a human action
  (H14-6). It isn't required.

Order, because only one editing agent runs at a time (§8.3):
1. St14-1 (read-only).
2. P-A script change (infra-engineer).
3. Full check.
4. Review.
5. Human commit X′.
6. Then the ER repair (entity-resolution-engineer).
7. Full check.
8. Review.
9. Human repair commit.
10. ER v2 rerun, then the Spark rebuild.

## P-C. AWS credentials (H14-8)

No agent gets full-access credentials. The decision is needed at [G7]:
- **(b, recommended under H14-8):** the human runs the deploy script and the smoke test from
  their own terminal, in the deployment clone. The README permits "deploy-engineer or the
  human". Disclose that the professor's work order names deploy-engineer.
- deploy-engineer then reviews the record and the smoke output read-only, and writes the
  deployment report under `releases/**`.
- (a) is a separately approved, short-lived session for deploy-engineer only.
