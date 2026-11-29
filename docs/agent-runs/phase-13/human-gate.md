# Phase 13 human gate

Recorded by the orchestrator on 2026-11-28 from the human's message after the Phase 13 handback.
Decisions H13-17..H13-23 in `decision-register.md`.

## Human verification (H13-17)

- `scripts/check.sh`, `scripts/package.sh`, `scripts/run-experiment.sh`, `scripts/archive-evidence.sh`:
  `-rwxr-xr-x` (also observed by the orchestrator before the §8.2 check).
- GNU Bash syntax checks, run individually by the human: **SYNTAX-OK** for `scripts/deploy.sh`,
  `scripts/rollback.sh`, `scripts/cleanup.sh`. These are the first syntax checks of the three guarded
  scripts in Phase 13 (agents are blocked from them).

## Gate status

- **Provisionally accepted within the locally validated scope** (H13-23).
- §8.2 `sbt -batch check`: exit 0, inputs-sha256
  `d00504ac77c3db806eac3bb34ee696f3188aed9755e8bbf7f272de5d60416ea2` (verification/full-check.md).
  Only `docs/agent-runs/**` changed afterwards (not relevant under §8.1), so no rerun.
- Reviewer verdict preserved: **R-P13 REQUEST-CHANGES; R-P13-2 REQUEST-CHANGES, no critical or major
  finding.** Not an APPROVE.
- Accepted limitations: mA, mB, nC, nD (H13-18); m3, m4, m5, m7, n3, n4 (H13-19); Neptune coupling m6
  retained (H13-20); guard incidents acknowledged, guard unchanged (H13-22).
- **Not satisfied:** the professor's full acceptance gate (cloud deployment and smoke tests, reviewed
  plans for the changed roots, image build, clean-checkout validation).
- Budget path: $10.06 minimum (H13-21), each billable window separately approved.
- Commit: `ace0710924497a3489ae5efdb0c4f594f6fd18a9`, committed and pushed by the human on
  2026-11-28 (136 files, 12,993 insertions, 414 deletions); human pre-commit targeted security checks
  passed (commit.txt). Closure: closure.md.
