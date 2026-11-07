# Integrated verification 03 (orchestrator, §8.2), 2026-11-05

Run after round-2 dispatches 09, 10 and 11 had all returned, with no agent running. Logs are in the session scratchpad (`p3-validate-03.log`, `p3-pytests-03.log`, `p3-check-03.log`).

| # | Command | Observed | Result |
|---|---|---|---|
| 1 | `python3 -B datasets/scripts/validate_manifest.py` | exit 0; `evidence/: 21 files, 21 referenced`; `manifest OK: .../datasets/dataset-manifest.yaml (4 selected datasets, 5 candidates)` | PASS |
| 2 | `python3 -B -m unittest discover -s datasets/tests -v` | exit 0; `Ran 215 tests in 58.235s` / `OK`; 215 `... ok`; 0 FAIL, ERROR or skipped | PASS: 215/215 |
| 3 | `sbt -batch check` | exit 0. core: `Passed: Total 169, Failed 0, Errors 0, Passed 169`, from ConfigSuite 18, ContractSuite 35, ValidationSuite 27, JsonSuite 14, PairSuite 17, StableIdSuite 32 and StableIdVectorSuite 26, all with 0 failed. tests: `Passed: Total 16, Failed 0, Errors 0, Passed 16`, from DatasetSourceRecordIdContractSuite 5, SnapshotLabelRegexDriftSuite 5 and DatasetSnapshotLabelContractSuite 6. `markTestRun: wrote .claude/.last-test-run (inputs-sha256=52637102835b9b93e07272c37a31d443cfa8d24380588c7240c9222e62a8faba over 144 relevant files)` | PASS: 185/185, 0 failed, 0 skipped. The hash equals dataset-engineer's dispatch 09 value |
| 4 | `find datasets modules tests -name __pycache__ -o -name '*.pyc'` | no output | PASS |
| 5 | Ownership inventory | Modified: `build.sbt`, `project/Versions.scala` (build-engineer). Untracked: `datasets/**` (61: manifest 1, evidence 21, samples 23, schemas 4, scripts 6, tests 6; dataset-engineer), `modules/core/**` (57; domain-engineer), `tests/src/**` (4; test-engineer), `docs/agent-runs/phase-03/**` (orchestrator) | PASS |

**Test totals:** 400 automated tests: 185 inside `sbt check` (169 core, 16 cross-module) and 215 Python dataset tests outside `sbt check`.

**Blocks and denials during round 2 (reported by the agents; none worked around):**
- test-engineer: a compound `sbt -batch check > …; grep … markTestRun …` was blocked by the guard (test-marker heuristic, B2). The agent ran plain `sbt -batch check`, which is the route the guard names.
- dataset-engineer: a Bash `git check-ignore -v` experiment in a scratchpad repo was denied by the permission system and not retried. Its later edits to its own files used `python3 -I -B -` scripts, which were not blocked.
