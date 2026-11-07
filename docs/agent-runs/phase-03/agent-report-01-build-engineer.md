# Dispatch 01 report: build-engineer (verbatim fields, condensed command output)

STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: Phase 3 dispatch 01. Add one ledger entry for com.typesafe:config (newest 1.4.x that resolves from Maven Central) to project/Versions.scala and add it as a Compile dependency of `core` in build.sbt. Report the transitive dependencies. Run `sbt -batch check`.
FILES CREATED: none
FILES MODIFIED: project/Versions.scala (`final val typesafeConfig = "1.4.9"` with a comment); build.sbt (`lazy val typesafeConfig = "com.typesafe" % "config" % Versions.typesafeConfig`; `core` now `libraryDependencies ++= Seq(upickle, typesafeConfig)`). project/BuildPolicy.scala not changed (no allow-list or fixed count).
COMMANDS RUN:
1. `curl -s https://repo1.maven.org/maven2/com/typesafe/config/maven-metadata.xml`: exit 0; `<latest>1.4.9</latest>`, `<release>1.4.9</release>`; 1.4.x versions 1.4.0 to 1.4.9.
2. `curl -s https://repo1.maven.org/maven2/com/typesafe/config/1.4.9/config-1.4.9.pom`: exit 0; license Apache-2.0; dependencies test scope only.
3. `sbt -batch "core/update" "show core/Compile/dependencyClasspath" "core/dependencyTree"`: `[success]` (exit code hidden by a pipe; repeated in 4). Tree: `+-com.typesafe:config:1.4.9`, no children.
4. `sbt -batch "show core/Compile/dependencyClasspath"`: EXIT=0; classpath includes `config-1.4.9.jar`.
5. `sbt -batch check`: EXIT=0; `verifyBuildPolicy: module graph, 12 pinned dependencies, ...OK`; `markTestRun: wrote .claude/.last-test-run (inputs-sha256=ff9813355a2bf0a3ebd8eb54d6048c14671f14c54e1887178c3203004f2730a8 over 27 relevant files)`.
6. `git status --short`: ` M build.sbt`, ` M project/Versions.scala`, `?? docs/agent-runs/phase-03/`.
TEST RESULTS: `sbt -batch check` exit 0; 0 tests (no test sources yet).
VALIDATION RESULTS: version shown to resolve; plain N.N.N literal; verifyBuildPolicy OK (12 deps); format, Test/compile and markTestRun passed; no compile or runtime transitive dependencies; nothing staged.
ASSUMPTIONS: "newest 1.4.x" = newest stable in maven-metadata.xml (1.4.9).
RISKS: not yet exercised by tests; Java 17 / Scala 3 compatibility shown only by resolution; on `core`'s Compile classpath, so it reaches batch job jars, and a clash with a copy shipped by Spark or Hadoop on EMR is unverified.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer review; orchestrator `sbt -batch check` (§8.2); domain-engineer config loader.

## Orchestrator verification (§8.2)

`git diff -- build.sbt project/`: exactly the two changes above. `sbt -batch check` (log `scratchpad/p3-check-after-01.log`): **EXIT=0**, `verifyBuildPolicy: module graph, 12 pinned dependencies, 0 pinned overrides, ... OK`, `markTestRun: wrote .claude/.last-test-run (inputs-sha256=ff9813355a2bf0a3ebd8eb54d6048c14671f14c54e1887178c3203004f2730a8 over 27 relevant files)`, build load 2026-11-05T19:12:10Z. Accepted.
