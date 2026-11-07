# Integrated verification 01 (orchestrator, §8.2), 2026-11-05

Run after dispatches 01, 02 and 03 had all returned, with no other sbt process running. Logs are in the session scratchpad (`p3-validate.log`, `p3-pytests.log`, `p3-check-integrated.log`).

| # | Command | Observed | Result |
|---|---|---|---|
| 1 | `python3 -B datasets/scripts/validate_manifest.py` | exit 0; `manifest OK: .../datasets/dataset-manifest.yaml (4 selected datasets, 5 candidates)`; per-source notes: dblp 8 files 35,882 B, openalex 4 files 54,441 B, orcid 7 files 16,126 B, crossref 4 files 16,826 B | PASS |
| 2 | `python3 -B -m unittest discover -s datasets/tests -v` | exit 0; `Ran 100 tests in 5.841s` / `OK`; 100 lines ending `... ok` | PASS: 100 run, 100 passed, 0 failed, 0 skipped |
| 3 | `sbt -batch check` | exit 0; `verifyBuildPolicy: module graph, 12 pinned dependencies, ... OK`; `Passed: Total 114, Failed 0, Errors 0, Passed 114`; `markTestRun: wrote .claude/.last-test-run (inputs-sha256=8e0a2ddb28b86e6f91c8588fce4814f26817b3ab12b19282bb9b101bab88d77c over 109 relevant files)` | PASS: 114 run, 114 passed, 0 failed, 0 skipped. The hash equals the one dataset-engineer reported |
| 4 | `find datasets -name __pycache__ -o -name '*.pyc'` | no output | PASS |
| 5 | Ownership inventory (`git status --short`; untracked files grouped by directory) | Modified: `build.sbt`, `project/Versions.scala` (build-engineer). Untracked: `datasets/**` (dataset-engineer), `modules/core/**` (domain-engineer), `docs/agent-runs/phase-03/**` (orchestrator). Nothing else | PASS |

**Test totals:** 214 automated tests executed: 114 Scala tests (core) inside `sbt check`, and 100 Python dataset tests outside `sbt check`. The Python tests are not part of the repository definition of done; see the risks in `human-gate.md`.
