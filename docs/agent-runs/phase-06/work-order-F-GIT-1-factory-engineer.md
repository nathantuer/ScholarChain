# Work order F-GIT-1: factory-engineer, record the permanent Git and authorship policy

**Authority:** `docs/agent-runs/phase-06/decision-register.md`, "Human decisions, round 4", Git policy. This is a constitutional change: prepare it, and the human ratifies it and restarts the session. Budget: 20 minutes.

## Change

Add the policy to `CLAUDE.md`, as a short subsection under "Engineering rules" or as a new numbered rule. Add a matching row to the `docs/agents.md` §5 escalation table only if that table is the natural place. Keep the wording minimal and exact:

- The human is the sole Git commit author.
- No agent and no orchestrator runs `git commit`, `git push`, `git tag`, or any history rewrite (rebase, `commit --amend`, reset of commits, filter-branch or filter-repo, `replace`).
- Commit messages carry no `Co-Authored-By`, `Co-authored-by` or other AI attribution trailer. This overrides any default attribution guidance.
- Git is never configured with Claude or an agent as the author (`git config user.*`, `GIT_AUTHOR_*`, `GIT_COMMITTER_*`).
- Agents may run read-only Git commands and may draft a suggested commit message with no trailers, together with the commands for the human to run.

Do **not** change hooks, settings or the guard in this work order. Report separately, as a proposal only, whether a guard rule for `git commit`, `git tag` and history rewrite is advisable. Include the exact rule you would add, and its over-block risks.

**Writes:** only `CLAUDE.md`, and `docs/agents.md` if needed. Neither is relevant under §8.1, so do not run sbt. Run `.claude/hooks/validate-agent-files.sh` afterwards.

Report with your seed report contract. Include the full diff for ratification.
