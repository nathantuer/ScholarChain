# Phase 2 work order (verbatim)

- Base commit: `158b4a69481c3d39eb90ca210c684af6d0e738be`
- Session started: 2026-11-03, at the repository root, after the Phase 1 restart.
- Assembled by the orchestrator under D3 (`docs/agent-runs/**`).

## 1. Human work order given to the orchestrator (verbatim)

```text
Execute Phase 2 of ScholarChain using the exact Phase 2 work order and gate in README.md (lines approximately 986–1049), together with CLAUDE.md and docs/agents.md.

You are the orchestrator. Delegate build implementation to build-engineer; do not implement specialist-owned artifacts yourself. Follow the repository ownership, security, and human-gate rules. Do not bypass hooks, permissions, or tests.

Human decision P6: Include tests/** as a separate sbt tests project integrated into the check workflow, with only AWS-free contract tests executed locally. Preserve test-engineer ownership of test source files.

Implement the complete Scala 3 multi-project build and empty repository skeleton specified in the README. Include all seven required projects, pinned dependencies and plugins, one JSON library, one testing library, Scala 3 scalafmt, appropriate dependency scopes, markTestRun using the hash-marker v1 inputs-sha256 contract in docs/agents.md section 8.1, and the fmt, check, packageJobs, and dockerLocal aliases. Respect CLAUDE.md module boundaries. Create the required build files, source roots, and empty directories without adding application logic. Use only documented environment inputs and no secrets, deployment, or cloud mutations.

Run sbt Test/compile and sbt check. If checks fail, route fixes to the correct owning agent and rerun. Invoke code-reviewer for an independent read-only review; route findings back to build-engineer. Check Phase 1 carry-over risks MED-6 and the SubagentStop refusal cap where feasible, without bypassing safety controls.

Work autonomously through routine implementation, troubleshooting, and permitted local checks. Do not pause for routine progress confirmations. Stop only for genuine human approval, permission, security, cost, or ownership blockers. Do not commit or push Git changes.

Preserve the exact work order, agent report, verification output, reviewer verdict, risks, and human-gate material under docs/agent-runs/phase-02/ through the documentation owner or other approved repository workflow. Report observed outcomes accurately, never claim an unrun check passed. At completion, give me a concise summary of files created, tests passed or failed, reviewer verdict, unresolved issues, and what I must approve before committing.
```

## 2. README Phase 2 work order and gate (README.md lines 986-1049, verbatim)

````text
## Phase 2: create the build and repository skeleton

Purpose:

Create a deterministic Scala 3 multi-project build and empty owned directories.

Why:

The build is executable policy. It determines language versions, dependency boundaries, test scope, packaging, formatting, and the command that every agent and source-controlled validation script uses to decide whether the repository is healthy.

Use this work order:

```text
Use the build-engineer agent to create the ScholarChain sbt multi-project build and repository skeleton from scratch.

Required projects:
- core
- hadoop
- entityResolution
- sparkAnalytics
- storage
- rag
- services

Required principles:
- Scala 3 everywhere.
- Use Hadoop and Spark Java or DataFrame APIs where that avoids unsupported Scala binary assumptions.
- Pin every dependency and plugin version in a single version ledger.
- No floating or latest versions.
- Select one JSON library for the entire Scala codebase. Prefer uPickle unless a documented compatibility problem requires another choice.
- Select ScalaTest or MUnit and use it consistently.
- Keep Hadoop and Spark dependencies Provided when the runtime supplies them.
- Keep test-only libraries in Test scope.
- Keep logging implementation in Runtime scope.
- Use scalafmt with the Scala 3 dialect.
- Create a markTestRun task that updates .claude/.last-test-run only after tests pass.
- Define aliases: fmt, check, packageJobs, and dockerLocal.
- check must run format checking, compilation, tests, contract tests that do not need AWS, and markTestRun.
- Container images must use a pinned Java runtime, a non-root user, and percentage-based memory limits.
- Build behavior may depend only on explicitly documented environment variables.
- No secrets, cloud endpoints, or deployment procedures in the build definition.

Create:
- build.sbt
- project/build.properties
- project/plugins.sbt
- .scalafmt.conf
- .gitignore
- local compose file for emulators or test dependencies only when justified
- empty module source roots
- empty required top-level directories from the approved ownership map

Verify on a clean repository state with sbt Test/compile and then sbt check once the marker test exists.
Report the complete version ledger, module dependency graph, environment input surface, packaging choices, and any compatibility risk involving Scala 3, Hadoop, or Spark.
```

Gate:

- No application logic is present.
- `sbt Test/compile` succeeds.
- `sbt check` has a stable definition.
- The module graph does not create cycles.
- Dependency versions appear in one ledger.
- Code review returns APPROVE.
````
