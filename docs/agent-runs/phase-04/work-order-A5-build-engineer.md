# Work order A5: build-engineer (Phase 4, package A: build micro-task)

**Owner:** build-engineer. **Scope:** `build.sbt`, `project/*`, `.gitignore`. You are the only agent editing files. Wall-clock budget: about 60 minutes.

Read:
- `CLAUDE.md`, `docs/agents.md`, `.claude/agents/build-engineer.md`;
- `docs/agent-runs/phase-04/A1-report-and-verification.md` and `review-A-code-reviewer.md` (findings n1 and n2).

1. **Test-only SLF4J binding for `hadoop`** (A1 note (a)). Without a binding, local-runner task exceptions are invisible.
   - Add a test-scope `slf4j-simple` to the `hadoop` project only, pinned in the version ledger (`project/Versions.scala`) at a version compatible with the SLF4J API that Hadoop 3.5.0's shaded client expects.
   - It must not reach any packaged or runtime classpath. Show the dependency tree or the classpath evidence.
   - If useful, add `modules/hadoop/src/test/resources/simplelogger.properties`; that path is hadoop-engineer's, so do **not** create it. Just name it in your report.
   - Keep `verifyBuildPolicy` passing (exact pins).
2. **n1:** run the Python checks so that the repository root is not first on `sys.path`. For example, use `python3 -B -P` (Python 3.11 or later; check the version and fail clearly if it is older), or use `-I` where that does not break the PyYAML import. Show that a planted `yaml.py` in the working directory no longer shadows PyYAML. Use a throwaway directory outside the repository, and do not leave files behind.
3. **n2:** `datasetPythonTests` must fail when the unittest summary reports any skips (`OK (skipped=N)`, N > 0). Show the negative path with a throwaway test runner outside the repository.

## Verification

Run `sbt -batch check`. Report the exit code, the per-suite counts and the `markTestRun` line. Do not stage, commit or push.

If the guard blocks a command, report it verbatim and do not rephrase, split, or script around it. If anything else blocks you, report BLOCKED-ON at once. Use the `docs/agents.md` §7 contract.
