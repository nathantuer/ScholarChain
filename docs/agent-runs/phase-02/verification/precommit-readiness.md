# Pre-commit readiness (orchestrator, 2026-11-05, closeout)

These checks are read-only. Nothing was staged, committed, pushed, reset, cleaned or discarded.

| Check | Command | Result |
|---|---|---|
| Staged changes | `git diff --cached --name-only` | none (empty) |
| Tracked modifications | `git diff --name-only` | 3 files: `.claude/hooks/guard-dangerous.sh`, `.claude/hooks/guard-selftest.sh`, `docs/agents.md`. These are constitutional changes from closeout dispatch 24 and need ratification |
| Untracked, intended (outside `docs/agent-runs/`) | `git ls-files -o --exclude-standard` | 36 files, the same set as `git-status-final.txt`: 10 build-engineer files and 26 `.gitkeep` placeholders |
| Untracked evidence | `git ls-files -o --exclude-standard docs/agent-runs/phase-02` | 51 files at the time of this check (more closeout records are added afterwards) |
| Ignored entries | `git status --ignored --porcelain=v1` | `.claude/.last-test-run`, `.claude/settings.local.json`, `target/`, `project/target/`, `project/project/`, `tests/target/`, and the 7 `modules/*/target/` directories. No `.env*` or key or keystore file exists in the tree |
| Whitespace, tracked | `git diff --check` | exit 0, no output |
| Whitespace, untracked intended files | `grep -nE '[[:space:]]$'` on each non-empty file | no output |
| Files larger than 1 MB | `wc -c` over the untracked files | none |
| `git check-ignore` on sample key paths (R2-L3) | not run | The guard now allows the plain form, but this change is pending ratification, and with no allow rule the command would raise a permission prompt while the human is away. It is left to the human's checklist |

## Intended commit inventory (for the human)

1. The 36 Phase 2 files listed above.
2. `docs/agent-runs/phase-02/**`: the evidence, including the closeout records.
3. The constitutional changes (`docs/agents.md`, `.claude/hooks/guard-dangerous.sh`, `.claude/hooks/guard-selftest.sh`), **only if the human ratifies them**. Otherwise a factory-engineer revert is needed before the commit, because the hooks are already live.

Never stage: `.claude/.last-test-run`, `.claude/settings.local.json`, any `.env*`, or any `target/` directory. All of them are ignored today.
