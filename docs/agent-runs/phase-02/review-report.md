# Phase 2 review report: code-reviewer, round 1 (verbatim)

Received by the orchestrator on 2026-11-03. Dispatch 16 in `dispatch-log.md`. Harness indentation removed. The harness prefixed the report with a note that its output "matched instruction-shaped pattern(s): settings-json" and that control tags were neutralized; the orchestrator found no directive in the report beyond its findings and routing recommendations.

```text
STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Read-only Phase 2 gate review of the uncommitted working tree against base 158b4a6. Scope: build-engineer's build files, the owners' `.gitkeep` placeholders, and build-engineer's report claims. Checked against README 986-1049, prompt.md (P6), work-order-build-engineer-01.md, CLAUDE.md, docs/agents.md §3, §3.1-3.3 and §8.1, and the reference hook .claude/hooks/verify-tests-ran.sh.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (I have Read, Grep and Glob only)
TEST RESULTS: Not run, because I have no execution tools. The recorded evidence I read:
- docs/agent-runs/phase-02/verification/sbt-test-compile.exit:1 says "Test/compile exit=0 wall=7s".
- verification/sbt-check.exit:1 says "check exit=0 wall=12s".
- verification/sbt-check.log:13 says "markTestRun: wrote … 4dd51f94… over 8 relevant files".
- The last owner run, placeholder-reports.md:514, says "inputs-sha256=be6c177a… over 27 relevant files" (dataset-engineer, EXIT=0).
- No test sources exist, so every run executed 0 tests.

VALIDATION RESULTS:
VERDICT: APPROVE. There are no BLOCKER or HIGH findings, and every README gate item checks out against the code and the recorded logs. I recommend routing the two MEDIUM findings (M1, M2) to build-engineer before the first Spark or Hadoop tests land in Phase 3 or 4. The human decides the gate.

Gate items:
- G1. No application logic: PASS. Glob of `**/*.{scala,java,sc,sbt,...}` finds Scala only in project/*.scala and build files. Under modules/, tests/, datasets/ and prompts/ there are only zero-byte `.gitkeep` files plus ignored `target/`.
- G2. `sbt Test/compile` succeeds: PASS (recorded). See sbt-test-compile.exit:1 and sbt-test-compile.log:6. Also, every later `check` runs Test/compile (build.sbt:25), and the last one, over all 27 relevant files, exited 0 (placeholder-reports.md:506).
- G3. `check` has a stable definition: PASS. build.sbt:23-26 is `; verifyBuildPolicy ; scalafmtSbtCheck ; scalafmtCheckAll ; Test/compile ; markTestRun`.
  - The sbt sequence aborts on the first failure.
  - markTestRun (build.sbt:252-256) depends on `(Test / test).all(ScopeFilter(inAnyProject))`, which covers all 7 modules plus `tests`. The task body (TestMarker.write) cannot run unless every test task succeeds in the same invocation.
  - I found no path that writes the marker without that dependency. The only writer is TestMarker.scala:217-228 (temp file, then ATOMIC_MOVE).
  - Hash or git failures throw before the write (TestMarker.scala:156-160, 210).
- G4. Module graph acyclic and exactly the CLAUDE.md table: PASS.
  - build.sbt:130-217 declares: core none; hadoop, entityResolution, sparkAnalytics, storage each core; rag core and storage; services core, rag and storage; tests all seven.
  - Nothing depends on `tests` or `services`, and no batch module depends on a runtime module.
  - BuildPolicy.scala:20-51 enforces the exact table on every `check` and fails closed (agent-report.md:31).
- G5. One version ledger: PASS.
  - build.sbt has no version literals; it uses Versions.* (build.sbt:45-58, 65, 95-103).
  - Versions.scala:15-48, plugins.sbt:5 and 8, and build.properties:1 hold every literal.
  - Grep finds no floating versions. BuildPolicy.scala:54-65 rejects ranges, `latest`, `+` and SNAPSHOT.
  - Only mirror outside the ledger: .scalafmt.conf:3, which BuildPolicy.scala:69-85 enforces.
  - Docker image: passed in as a build argument (DockerLocal.scala:38-39). The Dockerfile has no default (Dockerfile:6-7).

Specific review points:
- P2 `check` covers format (sbt files, project/*.scala, and all module sources), compile, all tests and markTestRun. AWS-free contract tests run inside the `tests` project with the RequiresAws tag excluded (build.sbt:62-68). See also L1 and L2.
- P3 TestMarker vs the hook. I compared them line by line:
  - Relevance rules: TestMarker.scala:35-67 vs verify-tests-ran.sh:132-142. Exclusions come first, matching is case-sensitive, `*` crosses `/`, and the pattern lists are identical.
  - File enumeration: `git ls-files -co --exclude-standard -z` (TestMarker.scala:144 vs hook:242). Only existing regular files are kept, with symlinks followed (`Files.isRegularFile` vs `[ -f ]`).
  - Sort: unsigned byte order vs `LC_ALL=C sort`.
  - Line format: `<hex>␠␠<path>\n`, with shasum's `\` prefix and escaping for backslash and newline (TestMarker.scala:176-190 vs hook:116-119).
  - Final hash: sha256 of the concatenated lines (hook:277).
  - Marker file: the three v1 lines (TestMarker.scala:213-216) match the hook's greps (hook:261).
  - For the current tree (27 ASCII paths, none under .claude/ or docs/ that would match the relevant patterns), the two are equivalent by inspection.
  - The empirical cross-check in the real repository was blocked by the guard (agent-report.md:151) and is still a human manual action. Only a scratch fixture was compared (scratchpad/mt exists).
- P4 Scopes:
  - Hadoop: hadoop-client-api and hadoop-client-runtime Provided (build.sbt:146-147).
  - Spark: spark-sql Provided, using for3Use2_13 (167, 103).
  - Test libraries: munit at Test only (65).
  - Logging: logback Runtime (198).
  - One JSON library: upickle in core only (135).
  - One test library: MUnit.
  - Caveat: see M1.
- P5 (P6 decision):
  - The `tests` project is defined at build.sbt:204-217 and is in the root aggregate (219-225).
  - Spark and Hadoop are added there at Test scope, because Provided dependencies are not transitive.
  - The only file under tests/** is tests/src/test/scala/.gitkeep, created by test-engineer (placeholder-reports.md:450).
- P6 Environment surface: no sys.env, sys.props, getenv, resolvers, publishTo, endpoints or credentials. Grep found only the comment at build.sbt:11. See L4.
- P7 Packaging:
  - packageJobs (build.sbt:27-30) and dockerLocal (31, 257-264, DockerLocal.scala) push nowhere and contact no registry or endpoint.
  - Process arguments are passed as an array; `sh -c` runs only a constant string (DockerLocal.scala:26).
  - Dockerfile: pinned image by tag and digest (Versions.scala:47-48), non-root uid 10001 (Dockerfile:10-18), RAM percentages (Dockerfile:21). See L6.
- P8 .gitignore:
  - Includes .claude/.last-test-run, the marker temp file, .claude/settings.local.json, .env and .env.*, target/, .bsp/, .bloop/, .metals/, .idea/, project/target/ and project/project/ (.gitignore:6-29).
  - No pattern names modules/, tests/, datasets/ or prompts/. See N1.
- P9 Ownership: every file is in its creator's owned path.
  - build-engineer: build.sbt, project/*, .scalafmt.conf, .gitignore, docker/**.
  - The placeholder owners match docs/agents.md §3 (placeholder-reports.md:7-176).
  - The human-owned gold-set labels directory was not created, which is correct.
  - No unowned files.

FINDINGS (severity, evidence, owner):

M1 (MEDIUM, owner build-engineer): two SLF4J providers on the `tests` Test classpath, and the report claims otherwise.
- tests/target/streams/test/fullClasspath/_global/streams/export:1 contains both `logback-classic-1.5.38.jar`, which leaks transitively from services' Runtime scope (build.sbt:198, 206), and `log4j-slf4j2-impl-2.25.4.jar` from Spark (build.sbt:212).
- logback comes first on the classpath, so SLF4J 2 will probably bind it.
- With no configuration file, logback logs at DEBUG to the console. Spark and Hadoop local tests in `tests` would then be very verbose and slower, which bears on the MED-6 840 s bound.
- agent-report.md:169 says "logback stays only in services' Runtime scope". That is inaccurate.
- Fix suggestion: exclude one provider in `tests`, for example `excludeDependencies` for logback-classic in `tests` or the log4j-slf4j2-impl binding. Then re-export the classpath.
- Unverified at runtime, because no tests exist yet.

M2 (MEDIUM, owner build-engineer): the marker hash is computed after the tests run, from the tree as it is at that moment.
- See build.sbt:252-254 and TestMarker.scala:210.
- If a relevant file changes between compile/test and hashing (a parallel agent, or the PostToolUse formatter), the marker certifies inputs that were never tested.
- The hook cannot detect this: the hash matches, so it allows.
- Fix suggestion: compute inputs-sha256 before Test/test, recompute after, and write only if the two values are equal. Otherwise fail.
- The orchestrator's one-at-a-time dispatch (dispatch-log.md:9) shows the concurrency is real.

L1 (LOW, owner build-engineer): `sbt markTestRun` on its own writes a valid marker without verifyBuildPolicy or the scalafmt checks (build.sbt:252-256).
- The Stop hook then accepts the tree as "tests current" even though `sbt check`, the definition of done, would fail on format or policy.
- This meets the README wording ("only after tests pass"), but making markTestRun also depend on the policy and format checks would make marker equal to `check` passed.

L2 (LOW, owner build-engineer; convention for test-engineer): AWS exclusion is opt-in tagging only (build.sbt:62-67).
- Forked test JVMs (build.sbt:66) inherit the caller's AWS_* environment, so an untagged AWS-calling test would run in `check` with whatever credentials are present.
- Consider defence-in-depth through Test/envVars, for example AWS_EC2_METADATA_DISABLED=true, a dummy AWS_PROFILE, or AWS_CONFIG_FILE/AWS_SHARED_CREDENTIALS_FILE pointing to non-existent paths.
- test-engineer flagged the same thing (placeholder-reports.md:480-481).
- There is also no run path for RequiresAws tests yet.

L3 (LOW, owner human): the work-order item 6 independent hash recomputation in the real repository has not been observed (agent-report.md:151, 198-199). My code-level comparison supports equivalence (P3 above). The human should run the pipeline in agent-report.md:199 against the current marker value, be6c177a… (27 files), not the stale 4dd51f94… quoted in the report.

L4 (LOW, owner build-engineer): the environment surface statement (build.sbt:3-6) leaves out inputs that do change build behaviour:
- GIT_DIR, GIT_WORK_TREE and GIT_INDEX_FILE, and global excludes, change the marker's file set (TestMarker.scala:144). The hook shares them, so the two stay consistent.
- DOCKER_HOST and DOCKER_CONTEXT can send the build context to a remote daemon (DockerLocal.scala:35-45).
- COURSIER_REPOSITORIES and ~/.sbt global plugins change resolution.
- Name them in the header comment.

L5 (LOW, owner human decision, then factory-engineer or build-engineer): the ledger cannot be maintained entirely by dependency-updater.
- The .scalafmt.conf:3 mirror is outside dependency-updater's path.
- `javaRelease = "17"` (Versions.scala:22) and the image tag and digest (Versions.scala:47-48) do not fit the `N.N[.N...][-qualifier]` mask.
- The report discloses this (agent-report.md:184-187). It needs a §3.2 decision.

L6 (LOW, owner build-engineer): dockerLocal and the Dockerfile have never been executed because Docker is absent (agent-report.md:44).
- `COPY --chmod` needs BuildKit (Dockerfile:16).
- `ENTRYPOINT … -jar` (Dockerfile:21) cannot start, because the services jar has no Main-Class (agent-report.md:175).
- Acceptable for Phase 2 if recorded as unverified.

L7 (LOW, owner build-engineer): verifyBuildPolicy checks only `libraryDependencies` (build.sbt:237; BuildPolicy.scala:56-59).
- Plugin versions, dependencyOverrides and version ranges in transitive POMs are not checked, and there is no lockfile (agent-report.md:189).

L8 (LOW, owner human for reruns): verification was not on a clean or cold state, as README:1038 asks.
- Caches and target/ already existed. The first Test/compile was "not fully cold" (agent-report.md:157), and the orchestrator's run took 7 s.
- MED-6 cold timing is therefore unmeasured. Suggest a fresh-clone run before the commit.

L9 (LOW, owner factory-engineer, informational): when a host has no shasum, the hook falls back to sha256sum (verify-tests-ran.sh:112-119).
- sha256sum escapes `\r`; TestMarker mirrors shasum (TestMarker.scala:177).
- Filenames containing a newline make the hook refuse, because RELEVANT_ALL is newline-joined (hook:247-251), while TestMarker hashes them.
- Both cases fail closed or only cause a rerun; neither causes a false allow.

N1 (NIT, owner build-engineer): unanchored .gitignore patterns `target/`, `*.key`, `*.pem`, `*.jks` and `metals.sbt` (.gitignore:13-26) would hide a Scala package directory named `target` or key or keystore test fixtures under owners' paths. The same files would also drop out of the hash. Consider anchoring them, or documenting the convention.

N2 (NIT, owner infra-engineer): `.github/workflows/` has no placeholder. It is optional.

Compatibility risks (confirmed, plus additions):
- Confirmed: build-engineer's risks 1-9 (agent-report.md:163-172).
- The main one is EMR: as far as I know, EMR 7.x ships Spark 3.5 on Scala 2.12, which Scala 3 cannot use. Phase 12 must choose a runtime with Spark 4.x on Scala 2.13 and scala-library 2.13.18 or later, for example a newer EMR release or a custom image on EMR on EKS. Unverified against the current EMR catalog.
- Added: the job jar targets Java 17 (`-release 17`, build.sbt:50-51); the EMR JVM must be 17 or later.
- Added: the `tests` classpath combines Spark's netty 4.2.13 and Jackson 2.21 with whatever AWS SDK or HTTP stack Phases 7-10 add. Version conflicts are likely there first.
- Added: M1's logging conflict.

ASSUMPTIONS:
- The logs and owner reports under docs/agent-runs/phase-02/ faithfully record observed output. I could not re-run anything.
- The `tests/target/.../fullClasspath` export reflects the current build definition.
- Claims about logback's default configuration level and SLF4J provider selection order come from library behaviour I know, not from a run here.

RISKS:
- Marker and hook equivalence in the real repository is not empirically verified (L3).
- dockerLocal, the Dockerfile and the RequiresAws exclusion are unexecuted in this repository (the exclusion was shown only in scratch).
- All passing runs executed 0 tests, so test execution paths (forking, Spark --add-opens, logging) are unproven.
- Versions such as Spark 4.2.1 and Hadoop 3.5.0 resolved according to the logs, but runtime compatibility on EMR is unverified.

MANUAL ACTION REQUIRED:
1. Run the agent-report.md:199 hash pipeline from your own terminal and confirm it equals the current marker value (be6c177a…, 27 files) before any further relevant change.
2. Optionally run `sbt Test/compile` and `sbt check` from a fresh clone to get a clean, cold verification and MED-6 timing.
3. Decide on L5 (the §3.2 ledger scope for the scalafmt mirror, javaRelease, and the image tag and digest).
4. Decide whether M1 and M2 are fixed before the Phase 2 commit or at the start of Phase 3.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Phase 2 human gate (docs/agents.md §4): the human confirms `sbt Test/compile`, `sbt check` and the acyclic module graph, performs the MANUAL ACTION items, and records the decision and commit hash under docs/agent-runs/phase-02/. Then Phase 3.

VERDICT: APPROVE. Route M1, M2 and L1-L7 to build-engineer, L9 to factory-engineer and N2 to infra-engineer. None of these block the gate.

Relevant files:
- /Users/nathan.t/ScholarChain/build.sbt
- /Users/nathan.t/ScholarChain/project/TestMarker.scala
- /Users/nathan.t/ScholarChain/project/BuildPolicy.scala
- /Users/nathan.t/ScholarChain/project/DockerLocal.scala
- /Users/nathan.t/ScholarChain/project/Versions.scala
- /Users/nathan.t/ScholarChain/project/plugins.sbt
- /Users/nathan.t/ScholarChain/project/build.properties
- /Users/nathan.t/ScholarChain/.scalafmt.conf
- /Users/nathan.t/ScholarChain/.gitignore
- /Users/nathan.t/ScholarChain/docker/services/Dockerfile
- /Users/nathan.t/ScholarChain/.claude/hooks/verify-tests-ran.sh
- /Users/nathan.t/ScholarChain/tests/target/streams/test/fullClasspath/_global/streams/export
- /Users/nathan.t/ScholarChain/docs/agent-runs/phase-02/agent-report.md
- /Users/nathan.t/ScholarChain/docs/agent-runs/phase-02/placeholder-reports.md
```
