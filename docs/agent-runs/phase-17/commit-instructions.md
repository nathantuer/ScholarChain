# Phase 17: human commit, push and tag instructions (prepared by the orchestrator)

The human runs every command here in their own terminal (CLAUDE.md rule 10). Agents and the orchestrator run no Git mutation. Commit messages carry **no** AI attribution trailer.

Prerequisites:
- the focused re-check R-P17-F2 is APPROVE;
- the orchestrator's working-tree `sbt -batch check` passed (`verification/final-tree-check.md`);
- your own review of the diff.

## 0. Fill in your own items first (optional, but they are HUMAN TODO markers)

- University email: `README.md` line 11 and `reports/final-report.md` line 3.
- Video link (if recorded before the commit): `README.md` line 15. If the video is recorded later, the README keeps the TODO; submit the link through the course channel.

## 1. Commit C: the submission content

```sh
cd ~/ScholarChain
git status --short                       # docs/autograder-repair-backlog.md must stay untracked (Phase 13 decision)
git add README.md reports releases docs/incidents docs/agent-runs \
  docs/api.md docs/architecture.md docs/assignment.md docs/data-lineage.md docs/demo-script.md \
  docs/evaluation.md docs/runbook.md docs/service-limits.md docs/threat-model.md
git status --short                       # expect: only "?? docs/autograder-repair-backlog.md" left unstaged
git diff --cached --stat | tail -3
```

Staged-diff secret scan (from `phase-14/commit-instructions.md:72`). Expect no output:

```sh
git diff --cached | grep -nE '(AKIA|ASIA)[A-Z0-9]{16}|aws_secret_access_key *=|[^0-9][0-9]{12}[^0-9]|BEGIN (RSA|OPENSSH|EC) PRIVATE KEY' | grep -vE '000000000000|123456789012'
```

The orchestrator dry-ran this scan over the same files at 14:30 CST. It printed exactly **2 expected lines**, both containing the run-ID fragment `000000000005`:
- the data-lineage line `run1:…-000000000005`;
- the review that discusses it.

These are not account IDs. If the scan prints anything else, stop and show the orchestrator the file:line only (not the value).

```sh
git commit -m "phase-17 documentation-engineer, incident-responder, deploy-engineer, code-reviewer: final documentation, incident and release records, Phase 14 live-window and cleanup evidence"
git rev-parse HEAD                       # give this hash to the orchestrator
```

## 2. Commit D: Phase 17 gate record

The orchestrator then writes `docs/agent-runs/phase-17/commit.txt` (commit C) and a `human-gate.md` draft with your decision fields left blank. You fill in the decision, then:

```sh
git add docs/agent-runs/phase-17/commit.txt docs/agent-runs/phase-17/human-gate.md
git commit -m "phase-17: record human gate and commit evidence"
```

## 3. Push and tag (before 20:00 CST)

```sh
git push origin main
git tag -a v1.0-final -m "ScholarChain final submission"
git push origin v1.0-final
git ls-remote origin refs/heads/main refs/tags/v1.0-final    # both must show the final commit (the tag via ^{})
```

Submit the tag name `v1.0-final` and the commit SHA. If you prefer another tag name, use it consistently in the submission.
