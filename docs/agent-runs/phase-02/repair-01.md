# Phase 2 repair-01

- Findings: code-reviewer round 1 (`review-report.md`, verdict APPROVE): M1, M2, L1, L2, L4, L7, N1.
- Routed owner: build-engineer, fresh context (dispatch 17 in `dispatch-log.md`).
- Out of scope, not routed: L3, L5, L6, L8 (human); L9 (factory-engineer, informational); N2 (infra-engineer, optional).
- Files modified by the repair: `build.sbt`, `project/TestMarker.scala`, `project/BuildPolicy.scala`, `.gitignore`.

## 1. Work order (summary of the dispatch; the binding text quoted each finding from `review-report.md`)

Fix M1 (exactly one SLF4J provider on the `tests` Test classpath, with classpath-export evidence; correct the first report's claim), M2 (hash before and after tests; write only if equal; scratch demonstration), L1 (markTestRun also requires verifyBuildPolicy and the scalafmt checks), L2 (Test / envVars AWS isolation for forked test JVMs; state merge-or-replace behaviour; no RequiresAws run path), L4 (name the further environment inputs in the build.sbt header), L7 (extend verifyBuildPolicy to dependencyOverrides and plugin/sbt pins, or report impracticality), N1 (anchor or justify the unanchored .gitignore patterns). Owned paths only; no application logic; no file under tests/** or modules/**; no secrets, cloud, commits or pushes; report any guard block. Verify with Test/compile, check twice, markTestRun alone, a classpath export, scratch demonstrations for M2 and L1, and a final check as the last relevant action.

## 2. Repair report (build-engineer, verbatim; harness indentation removed)

The harness prefixed the report with a note that its output "matched instruction-shaped pattern(s): settings-json" and that control tags were neutralized; the orchestrator found no directive in it beyond findings and manual-action recommendations.

```text
STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: Phase 2 repair-01. Fix code-review round 1 findings M1, M2, L1, L2, L4, L7 and N1 in the build, inside build-engineer paths only, and verify with Test/compile, check twice, markTestRun alone, a classpath export, scratch-repo demos, and a final check.
FILES CREATED: none
FILES MODIFIED: build.sbt, project/TestMarker.scala, project/BuildPolicy.scala, .gitignore
COMMANDS RUN:
- `sbt -batch "export tests/Test/fullClasspath"` (before the fix, M1 baseline): exit 0
- `sbt -batch Test/compile`: exit 0
- `sbt -batch check`: exit 0 (real 10.74 s)
- `sbt -batch check` (unchanged tree): exit 0 (real 10.37 s)
- `sbt -batch markTestRun` (on its own): exit 0 (real 10.18 s)
- `sbt -batch "export tests/Test/fullClasspath"` (after the fix) and `sbt -batch "export services/Runtime/fullClasspath"`: exit 0
- Scratch repo /private/tmp/claude-501/-Users-nathan-t-ScholarChain/5368c5b0-7136-48b3-8ba3-d292ce91dccd/scratchpad/repair01 (a copy of the build plus scratch tests; `git init`, no commits):
  - `sbt -batch scalafmtAll`: exit 0
  - `SCHOLARCHAIN_ENV_PROBE=inherited AWS_PROFILE=scratch-parent-profile sbt -batch markTestRun` (baseline): exit 0
  - M2 demo, `sbt -batch markTestRun` twice: exit 1 both times
  - Re-baseline `sbt -batch markTestRun`: exit 0
  - L1 demo `sbt -batch markTestRun`: exit 1
  - L7 negative case `sbt -batch verifyBuildPolicy`: exit 1
- Final `sbt -batch check` on the real repository: exit 0 (real 10.36 s). This was the last relevant action.
- Guard blocks, not retried and not worked around:
  - (a) `rm -rf "$R"` on the scratch directory: "Bash command is a recursive rm on a broad, wildcard, variable, or top-level path". I used a new directory instead; nothing was deleted.
  - (b) `git check-ignore --no-index` over sample paths such as `key.pem` and `modules/spark/.env`: "Bash command references a secret path". That per-path check is therefore unverified (see N1).

TEST RESULTS:
- Real repository: no test sources exist, so every `check` and `markTestRun` ran 0 tests (exit 0).
- Scratch baseline: "Passed: Total 1, Failed 0, Errors 0, Passed 1".
- Scratch M2 runs: "Passed: Total 2, Failed 0, Errors 0, Passed 2", and then markTestRun failed as designed.

VALIDATION RESULTS:
1. Test/compile: exit 0, "[success] Total time: 4 s".
2. check, first run: exit 0. Output:
   "[info] markTestRun: inputs-sha256=4c06a9f1c3f705a171408e2c15e7a6bfbabbe113d5dc9bb7bd87a83a6a5b0e07 over 27 relevant files before tests"
   "[info] markTestRun: wrote .claude/.last-test-run (inputs-sha256=4c06a9f1…0e07 over 27 relevant files)"
3. check, second run on the unchanged tree: exit 0, the same hash 4c06a9f1…0e07 over 27 files.
4. markTestRun alone: exit 0. Its log shows that verifyBuildPolicy ("…forked AWS-isolated tests OK") and the scalafmt checks ("Checking 4 Scala sources", "Checking 2 Scala sources") ran before the "before tests" hash line and the "wrote" line.
5. M1 evidence, `export tests/Test/fullClasspath`:
   - Before, logging jars on the classpath: slf4j-api, logback-classic-1.5.38, logback-core-1.5.38, jul-to-slf4j, jcl-over-slf4j, log4j-slf4j2-impl-2.25.4, log4j-api, log4j-core, log4j-1.2-api, log4j-layout-template-json.
   - Before, jars containing META-INF/services/org.slf4j.spi.SLF4JServiceProvider: logback-classic-1.5.38.jar and log4j-slf4j2-impl-2.25.4.jar.
   - After: the same list minus logback-classic and logback-core. The only provider jar is log4j-slf4j2-impl-2.25.4.jar.
   - `export services/Runtime/fullClasspath` still contains logback-classic-1.5.38.jar and logback-core-1.5.38.jar.
6. Scratch demos. Each marker read was done with the Read tool on …/scratchpad/repair01/.claude/.last-test-run.
   - Baseline marker: timestamp=2026-11-03T23:47:20Z, inputs-sha256=d6a37111…4ca1.
   - M2: a test writes modules/core/mutated.txt while it runs. All tests passed, then: "[error] markTestRun: relevant inputs changed while tests ran (before: inputs-sha256=d4550c78…b9cb over 10 files; after: inputs-sha256=df9f74fd…4db4 over 11 files). The marker .claude/.last-test-run was NOT written." Exit 1.
   - A second M2 run covered a content-only change (11 files to 11 files, df9f74fd… to cbab72da…). Exit 1.
   - Marker read after both M2 runs: still 23:47:20Z / d6a37111…, so nothing was written.
   - Re-baseline after removing the mutating test: marker 23:48:15Z / d6a37111….
   - L1: I added an unformatted modules/core/src/main/scala/Badly.scala and ran markTestRun alone. "[error] (core / Compile / scalafmtCheck) scalafmt: 1 files must be formatted". No "before tests" hash line appeared, so hashing and tests never started. Exit 1. Marker read afterwards: still 23:48:15Z / d6a37111….
   - L7: verifyBuildPolicy failed (exit 1) with: "dependencyOverrides org.slf4j:slf4j-api has non-exact version '[2.0,3.0)'" and "project/plugins.sbt:10: only single-line addSbtPlugin(org % name % "N.N.N") entries are allowed".
   - L2: the scratch EnvIsolationTest passed inside the forked JVM. It asserted:
     - SCHOLARCHAIN_ENV_PROBE=="inherited" (set in the parent, so the environment is merged, not replaced)
     - AWS_PROFILE=="scholarchain-no-aws" (the parent set scratch-parent-profile, so the parent value is overridden)
     - AWS_EC2_METADATA_DISABLED=="true"
     - AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY and AWS_SESSION_TOKEN each present and equal to ""
     - the AWS_CONFIG_FILE and AWS_SHARED_CREDENTIALS_FILE paths do not exist
     No real credential or environment value was read or printed.
7. Final check: exit 0. Output: "markTestRun: wrote .claude/.last-test-run (inputs-sha256=4c06a9f1c3f705a171408e2c15e7a6bfbabbe113d5dc9bb7bd87a83a6a5b0e07 over 27 relevant files)". Read of the real marker: format=scholarchain-test-marker/v1, timestamp=2026-11-03T23:49:12Z, inputs-sha256=4c06a9f1…0e07.
- Ignored set (`git status --short --ignored`) after the .gitignore change: .claude/.last-test-run, .claude/settings.local.json, modules/{core,entity-resolution,hadoop,rag,services,spark,storage}/target/, project/project/, project/target/, target/, tests/target/. That is the same build-output set as before, and no file newly appears or disappears in untracked status.

PER FINDING:
- M1 (build.sbt:259-265, in the `tests` project): `excludeDependencies` drops ch.qos.logback:logback-classic and logback-core, keeping Spark's log4j-slf4j2-impl. I chose log4j2 because Spark 4's logging initialisation and log-level control assume the log4j2 backend; removing Spark's binding instead would fight Spark's own defaults. logback stays at Runtime in services only (build.sbt services block).
  - Correction to my first report: agent-report.md:169 said "logback stays only in services' Runtime scope". That was wrong for the original build. logback-classic leaked onto the `tests` Test classpath through `tests.dependsOn(services)`, alongside Spark's provider. It is true only after this repair, and only in the sense that logback is no longer on the `tests` classpath.
  - Residual: Spark's log4j2 defaults log at INFO in local tests. test-engineer can add a log4j2 test configuration under tests/** if output is too noisy (unverified, because no tests exist yet).
- M2:
  - build.sbt:316-339: markTestRun is now `Def.taskDyn`. The outer body computes `TestMarker.inputsSha256` after the policy and format checks and before any compile or test. The inner task runs `(Test / test).all(inAnyProject)` and then `TestMarker.writeIfUnchanged`.
  - project/TestMarker.scala:208-226: `writeIfUnchanged` recomputes the hash and throws a MessageOnlyException, writing nothing, if the hash or the file count differs. The write is still atomic (temp file plus ATOMIC_MOVE).
  - The hash algorithm (`inputsSha256`, `isRelevant`, the shasum line format) is unchanged, so it stays byte-identical to the hook as reviewed. The real-repository value is stable across runs (4c06a9f1…).
  - Residual: a change made after compile reads a file and then reverted before the second hash is not detected. Fixing that would require content snapshots.
- L1 (build.sbt:323-328): the markTestRun outer task depends on verifyBuildPolicy, `(Compile / scalafmtSbtCheck).all(inAnyProject)` and `scalafmtCheckAll.all(inAnyProject)`, all in the same invocation. Note that sbt-scalafmt scopes scalafmtSbtCheck to Compile; the alias resolves this implicitly. So a written marker implies that policy, format, compile and tests passed.
  - The `check` alias is unchanged, so it stays stable. The policy and format checks therefore run twice inside `check`, costing about 1 to 2 s (the total stayed about 10.4 s).
- L2 (build.sbt:73-110): `awsIsolationEnv` is applied as `Test / envVars ++=` in commonSettings, so it reaches every forked test JVM. It sets:
  - AWS_EC2_METADATA_DISABLED=true
  - AWS_CONFIG_FILE and AWS_SHARED_CREDENTIALS_FILE under /dev/null/scholarchain-no-aws/…, which cannot exist
  - AWS_PROFILE and AWS_DEFAULT_PROFILE = scholarchain-no-aws
  - "" for AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY, AWS_SESSION_TOKEN, AWS_SECURITY_TOKEN, AWS_WEB_IDENTITY_TOKEN_FILE, AWS_ROLE_ARN, and AWS_CONTAINER_CREDENTIALS_RELATIVE_URI/_FULL_URI/_AUTHORIZATION_TOKEN/_AUTHORIZATION_TOKEN_FILE.
  - What actually happens: sbt merges these entries into the inherited environment through ProcessBuilder.environment().put. The scratch test demonstrated this: the parent probe was inherited and the parent AWS_PROFILE was overridden. A variable cannot be removed, only overridden, so the credential variables are present and empty rather than absent.
  - BuildPolicy.checkTestIsolation (BuildPolicy.scala:143-161, wired at build.sbt:292-306) fails `check` if any non-root project does not fork its tests or lacks any isolation entry.
  - Residual: that AWS SDKs treat an empty credential variable as unset is unverified, because no SDK is on the classpath yet. Variables I did not list (for example AWS_ENDPOINT_URL or other vendors' credentials) are still inherited. Unforked code (sbt itself, the meta-build) is not covered.
  - There is no RequiresAws run path; adding one needs a human-approved work order (comment at build.sbt:78).
- L4 (build.sbt:3-19): the header now names GIT_DIR, GIT_WORK_TREE, GIT_INDEX_FILE, core.excludesFile and .git/info/exclude (the marker file set, shared with the hook); DOCKER_HOST and DOCKER_CONTEXT (the dockerLocal daemon); COURSIER_* and ~/.sbt global settings and plugins and ~/.ivy2/proxy (resolution); JAVA_HOME, SBT_OPTS, JAVA_OPTS and .jvmopts/.sbtopts; and the Test envVars merge behaviour.
- L7 (BuildPolicy.scala; wired at build.sbt:286-312): verifyBuildPolicy now also rejects:
  - non-exact dependencyOverrides in all projects
  - a non-exact scalaVersion
  - any project/plugins.sbt line that is not a single-line `addSbtPlugin(org % name % exact)`
  - a project/build.properties without exactly one exact `sbt.version` line, or with any other line
  - Versions.javaRuntimeImage not in `name:tag@sha256:<64 hex>` form
  - Impractical, and not implemented: version ranges in transitive POMs and the meta-build's own transitive dependencies. Doing that properly needs a lockfile plugin (for example sbt-dependency-lock), which would be a new ledger entry and a human decision. ScholarChain's own version, 0.1.0-SNAPSHOT, is not a dependency and is not checked.
- N1 (.gitignore, whole file rewritten):
  - Build output is anchored: /target/, /project/target/, /project/project/, /modules/*/target/, /modules/*/project/target/, /tests/target/.
  - IDE and tool state is anchored to the root: /.bsp/, /.bloop/, /.metals/, /.idea/, /.vscode/, /.scala-build/, /project/metals.sbt, /project/project/metals.sbt.
  - *.pem, *.key, *.p12 and *.jks are ignored only at the root and under /.claude/**, /infra/**, /scripts/** and /docker/**. Under modules/, tests/, datasets/ and prompts/ such files stay visible, so they are hashed and must pass review as non-secret fixtures.
  - /infra/**/crash*.log is anchored.
  - Left unanchored, as never-source: .env and .env.* (secret-denied everywhere), *.iml, *.swp, *~, .DS_Store, Thumbs.db, hs_err_pid*.log, *.hprof, .terraform/, and *.tfstate/*.tfplan (state is never a fixture).
  - The marker and settings.local.json entries are anchored to /.claude/.
  - Residual: the per-path `git check-ignore` demonstration was blocked by the guard (see COMMANDS RUN), so the secret-pattern anchoring is verified only by the unchanged ignored set, not path by path.
  - Residual (factory-engineer, informational): the hook's is_relevant excludes `*/target/*`, so a source package directory named `target` would still be left out of the marker hash even though git now shows it. TestMarker mirrors the hook, so the two stay consistent.

VERSION LEDGER: unchanged. project/Versions.scala: scholarchain 0.1.0-SNAPSHOT, scala3 3.3.9, javaRelease 17, upickle 4.4.3, munit 1.3.6, slf4j 2.0.17, logback 1.5.38, hadoop 3.5.0, spark 4.2.1, scalafmt 3.11.5, javaRuntimeImage eclipse-temurin:17.0.20.1_1-jre-noble@sha256:e13d2fc9…ac920. project/plugins.sbt: sbt-scalafmt 2.6.2, sbt-assembly 2.5.0. project/build.properties: sbt.version=1.13.1. No new version literal was added anywhere.

ALIAS DEFINITIONS (unchanged text, build.sbt:37-46):
- fmt = "; scalafmtSbt ; scalafmtAll"
- check = "; verifyBuildPolicy ; scalafmtSbtCheck ; scalafmtCheckAll ; Test/compile ; markTestRun"
- packageJobs = "; hadoop/assembly ; entityResolution/assembly ; sparkAnalytics/assembly"
- dockerLocal = "; dockerBuildLocal"
- markTestRun (task, root) = policy and format checks, then hash before, then Test/test in all projects, then hash after, then write only if the two hashes are equal.

ASSUMPTIONS:
- Choosing log4j2 over logback for `tests` is acceptable.
- Running the policy and format checks twice inside `check` is acceptable in exchange for keeping the alias text stable.
- /dev/null subpaths count as "non-existent" on the Unix hosts this repository targets.
- Scratch copies of the build are representative of the real build: identical files, copied at the time of the demos.

RISKS:
- Every run in the real repository executed 0 tests, so the provider choice, forked envVars, and Spark logging are proven only in scratch or by classpath inspection.
- That AWS SDKs treat empty credential variables as unset is unverified.
- Transitive POM ranges are not checked and there is no lockfile.
- L3 (human hash recomputation) is still open. The current marker value is 4c06a9f1c3f705a171408e2c15e7a6bfbabbe113d5dc9bb7bd87a83a6a5b0e07 over 27 files, which supersedes be6c177a….
- L6 (Docker unexecuted, no Main-Class) and L8 (cold run) are unchanged, as instructed.
- The dynamic task depends on sbt's taskDyn ordering: outer dependencies, then outer body, then inner task. This was observed in the logs, where the "before tests" line comes after the format checks and before test output.

MANUAL ACTION REQUIRED:
- Recompute the marker hash from your own terminal and compare it to 4c06a9f1…0e07 (L3).
- Optionally run `git check-ignore --no-index -v` on sample key, fixture and target paths to confirm the N1 anchoring, which the guard blocked for me.
- Decide whether a dependency lockfile (L7 residual) is wanted.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none. The two guard blocks are recorded under COMMANDS RUN; neither prevented a required deliverable.
NEXT GATE: code-reviewer re-review of repair-01 (M1, M2, L1, L2, L4, L7, N1), then the Phase 2 human gate (docs/agents.md §4): `sbt Test/compile`, `sbt check`, acyclic module graph.

Relevant files:
- /Users/nathan.t/ScholarChain/build.sbt
- /Users/nathan.t/ScholarChain/project/TestMarker.scala
- /Users/nathan.t/ScholarChain/project/BuildPolicy.scala
- /Users/nathan.t/ScholarChain/.gitignore
- Scratch evidence logs: /private/tmp/claude-501/-Users-nathan-t-ScholarChain/5368c5b0-7136-48b3-8ba3-d292ce91dccd/scratchpad/cp-before.log, /private/tmp/claude-501/-Users-nathan-t-ScholarChain/5368c5b0-7136-48b3-8ba3-d292ce91dccd/scratchpad/cp-after.log, /private/tmp/claude-501/-Users-nathan-t-ScholarChain/5368c5b0-7136-48b3-8ba3-d292ce91dccd/scratchpad/v1.log through v7.log (no v5 or v6: the step-5 export output is cp-after.log), s0.log through s6.log in the same directory
- Scratch repo: /private/tmp/claude-501/-Users-nathan-t-ScholarChain/5368c5b0-7136-48b3-8ba3-d292ce91dccd/scratchpad/repair01
```

## 3. Orchestrator re-validation (observed output)

Run by the orchestrator at the repository root after the repair report. Logs: `verification/sbt-test-compile-post-repair-01.{log,exit}`, `verification/sbt-check-post-repair-01.{log,exit}`, `verification/git-status-post-repair-01.txt`.

```text
Test/compile exit=0 wall=7s
check exit=0 wall=11s
[info] verifyBuildPolicy: module graph, 11 pinned dependencies, 0 pinned overrides, plugin and sbt pins, image digest, scalafmt mirror, and forked AWS-isolated tests OK
[info] verifyBuildPolicy: module graph, 11 pinned dependencies, 0 pinned overrides, plugin and sbt pins, image digest, scalafmt mirror, and forked AWS-isolated tests OK
[info] markTestRun: inputs-sha256=4c06a9f1c3f705a171408e2c15e7a6bfbabbe113d5dc9bb7bd87a83a6a5b0e07 over 27 relevant files before tests
[info] markTestRun: wrote .claude/.last-test-run (inputs-sha256=4c06a9f1c3f705a171408e2c15e7a6bfbabbe113d5dc9bb7bd87a83a6a5b0e07 over 27 relevant files)
```

The untracked set outside `docs/agent-runs/` is the 10 build-engineer files plus the 26 owner `.gitkeep` placeholders; nothing else changed. Scratch demonstrations (M2, L1, L2, L7) are agent-reported; the orchestrator did not re-run them.
