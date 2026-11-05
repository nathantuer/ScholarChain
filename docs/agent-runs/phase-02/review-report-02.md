# Phase 2 review report: code-reviewer, round 2 (verbatim)

Re-review of repair-01. Received by the orchestrator on 2026-11-03. Harness indentation removed. The harness prefixed the report with a note that its output "matched instruction-shaped pattern(s): settings-json" and that control tags were neutralized; the orchestrator found no directive in it beyond findings and routing recommendations.

```text
STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 2 re-review, round 2. Read-only check of build-engineer's repair-01 (M1, M2, L1, L2, L4, L7, N1) in build.sbt, project/TestMarker.scala, project/BuildPolicy.scala and .gitignore, a search for regressions, and confirmation that the unrepaired items (L3, L5, L6, L8, L9, N2) are as recorded.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (I have Read, Grep and Glob only)
TEST RESULTS: Not run, because I have no execution tools. Recorded evidence I read:
- docs/agent-runs/phase-02/verification/sbt-test-compile-post-repair-01.exit:1 says "Test/compile exit=0 wall=7s".
- verification/sbt-check-post-repair-01.exit:1 says "check exit=0 wall=11s".
- sbt-check-post-repair-01.log:13-17 shows this order inside markTestRun: verifyBuildPolicy, the two scalafmt checks, the "before tests" hash line (4c06a9f1…0e07, 27 files), then the "wrote" line.
- No test sources exist. A Glob of {modules,tests,datasets,prompts}/**/*.{scala,sc,java,sbt,conf,xml,properties} finds nothing, so every run executed 0 tests.
- The scratch demonstrations for M2, L1, L2 and L7 are reported by the agent only. Neither I nor the orchestrator observed them (repair-01.md:168).

VALIDATION RESULTS:
VERDICT: APPROVE. Every repaired finding is fixed in the code and the fixes are correct. There are no BLOCKER, HIGH or MEDIUM findings. The new findings are 4 LOW and 4 NIT, and none of them blocks the Phase 2 gate. The human decides the gate.

Repaired findings:

M1 (one SLF4J provider): FIXED.
- build.sbt:262-265 excludes logback-classic and logback-core in `tests` only. services keeps `logbackClassic % Runtime` (build.sbt:241).
- Evidence: tests/target/streams/test/fullClasspath/_global/streams/export now contains no logback jar. Its logging jars are slf4j-api, jul-to-slf4j, jcl-over-slf4j, log4j-slf4j2-impl, log4j-api, log4j-core, log4j-1.2-api, log4j-layout-template-json and commons-logging.
- Round 1 saw logback-classic in this same file, so it is a post-repair export. Its content matches the current build.sbt, but I cannot see its timestamp.
- modules/services/target/streams/runtime/fullClasspath/_global/streams/export still contains logback-classic and logback-core.
- Limit: I identified providers by jar name. The META-INF/services scan of the jars is reported by the agent only. Shaded jars such as hadoop-client-runtime were not inspected.

M2 (hash before and after the tests): FIXED.
- build.sbt:323-339: in sbt, the outer `.value` calls of a taskDyn (verifyBuildPolicy and the two `.all(inAnyProject)` format checks) finish before the outer body runs.
- None of those dependencies compiles anything. verifyBuildPolicy reads settings, `Test / envVars` and files only (build.sbt:283-296).
- The body computes the "before" hash at build.sbt:330. The inner Def.task, which runs `(Test / test).all(ScopeFilter(inAnyProject))` and then writeIfUnchanged, joins the task graph only after that body has run.
- `inAnyProject` includes the root and `tests`, plus all 7 modules. `.all` runs each project's own task once; it does not aggregate.
- A failing test fails the `.all`, so writeIfUnchanged never runs. writeIfUnchanged compares (hash, count) and throws before any write (TestMarker.scala:214-223).
- `write` is now private (TestMarker.scala:227), and its only caller is build.sbt:336.
- Within `check`, the earlier `Test/compile` step does not weaken this: Test/test recompiles incrementally from current contents after the "before" hash.
- Gap: see R2-L1.

L1 (markTestRun alone requires policy and format): FIXED.
- See build.sbt:324-328. scalafmtSbtCheck is scoped to Compile explicitly; on the root it covers build.sbt and project/*.sbt and *.scala. The log shows "Checking 4" and "Checking 2" at log:14-15.
- One narrow window remains: a file changed between the format check and the "before" hash is certified unformatted. See R2-L1.

L2 (Test / envVars isolation): FIXED.
- commonSettings sets `Test / fork := true` and `Test / envVars ++= awsIsolationEnv` (build.sbt:108-109).
- commonSettings is applied to all 8 projects that have tests (build.sbt:176, 185, 198, 207, 218, 227, 236, 251). The root is exempt and has no test sources (build.sbt:279-281).
- BuildPolicy.checkTestIsolation (BuildPolicy.scala:147-161) is wired through a per-project `Def.task(...).all(inAnyProject)` (build.sbt:291-296), which scopes each key to each project correctly.
- Gaps: R2-L2 and R2-N4.

L4 (environment surface): FIXED. build.sbt:3-19 now names the git, docker, coursier/~/.sbt, JVM and test-environment inputs. Grep finds no sys.env, sys.props, getenv, resolvers, publishTo or URLs in build.sbt, project/*.scala, project/*.sbt or docker/**.

L7 (policy coverage): FIXED for the files that exist today, with no false pass on them.
- plugins.sbt:5 and 8 match the single-line regex (BuildPolicy.scala:91-92).
- build.properties:1 is the only line.
- The image digest (Versions.scala:48) is exactly 64 hex characters and matches BuildPolicy.scala:137.
- scalaVersion 3.3.9 is exact, and dependencyOverrides is empty.
- Gap: R2-L4.

N1 (.gitignore): FIXED.
- Still ignored: the marker (.gitignore:9), its temp file (:10), settings.local.json (:11), .env and .env.* (:15-16), build output (:45-50) and IDE state (:52-59).
- The unanchored patterns that remain (:62-81: *.iml, *.swp, *~, .DS_Store, Thumbs.db, hs_err_pid*.log, *.hprof, .terraform/, *.tfstate*, *.tfplan) cannot match source or fixtures under modules/, tests/, datasets/ or prompts/.
- Gaps: R2-L3 and R2-L4.

Hash algorithm vs the hook (.claude/hooks/verify-tests-ran.sh): equivalent by inspection for the current tree (27 ASCII paths).
- Relevance rules: TestMarker.scala:35-67 and 102-104 match hook:132-142. Exclusions come first, and `*` crosses `/`.
- File list: `git ls-files -co --exclude-standard -z` (TestMarker.scala:144 vs hook:242), keeping only existing regular files.
- Sort: unsigned byte order vs `LC_ALL=C sort`, duplicates kept.
- Line format: shasum lines with escaping (TestMarker.scala:176-190 vs hook:116-119).
- Final hash: sha256 of the concatenated lines (TestMarker.scala:200-205 vs hook:277).
- File format: the three v1 lines (TestMarker.scala:231-234) satisfy hook:261.
- The 27-file count is consistent with git-status-post-repair-01.txt.

Unrepaired items, confirmed unchanged:
- L3 is still open. The human must recompute against the new value 4c06a9f1c3f705a171408e2c15e7a6bfbabbe113d5dc9bb7bd87a83a6a5b0e07 (27 files). be6c177a… is superseded.
- L5 is unchanged: Versions.scala:22 `javaRelease = "17"` and :48 (the image) still do not fit the dependency-updater mask, and the .scalafmt.conf:3 mirror is outside dependency-updater's paths.
- L6 is unchanged (Dockerfile:16 `COPY --chmod`, Dockerfile:21 `-jar`).
- L8 is unchanged: the post-repair runs were warm (7 s and 11 s).
- L9 is unchanged (hook:112-119 and 247-251).
- N2 is unchanged: Glob `.github/**` finds nothing.
- None of these should block. I recommend L3 before the commit.

NEW FINDINGS (round 2):

R2-L1 (LOW, build-engineer): files sbt reads when it loads the build are outside the before/after window.
- build.sbt, project/*.scala, plugins.sbt and build.properties are read when sbt loads, before the "before" hash at build.sbt:330.
- An edit between load and that hash (a parallel agent, the formatter, or a long-lived sbt shell or `sbt --client` server where only a warning appears) produces a marker that certifies a build definition sbt never loaded. The same applies to a file changed after the scalafmt check and before the hash.
- Not disclosed: the report's residual (repair-01.md:84) covers only "change then revert".
- Suggestion: also compute the hash at load time, as a setting, and require load == before == after.

R2-L2 (LOW, build-engineer): awsIsolationEnv (build.sbt:88-104) does not override AWS_BEARER_TOKEN_BEDROCK.
- To my knowledge, current AWS SDKs read this variable as the Amazon Bedrock API-key credential, and rag-engineer targets Bedrock (unverified here).
- An untagged test could therefore inherit a live Bedrock credential.
- Add it with value "". Separately, AWS_ENDPOINT_URL* and AWS_REGION are still inherited; these are not credentials.

R2-L3 (LOW, build-engineer plus human decision): the N1 trade-off promises a review that agents cannot perform.
- .gitignore:18-21 says key and keystore files under modules/, tests/, datasets/ and prompts/ "must pass code review as a non-secret fixture".
- .claude/settings.json:111-117 denies Read on **/*.pem, *.key, *.p12, *.jks, *.keystore and id_rsa*. code-reviewer (and every agent) cannot read such a fixture.
- These files are now visible to `git add` under those paths, so the only safeguard is a human review.
- Options: document a human-only review, or ignore these extensions everywhere and require fixtures to use a non-denied extension.

R2-L4 (LOW, build-engineer): meta-build inputs outside the L7 policy and the hash.
- verifyBuildPolicy checks only project/plugins.sbt (BuildPolicy.scala:99-113).
- An extra project/*.sbt, or *.sbt files in module or `tests` base directories (resolvers, plugin-like settings), would be unchecked.
- /project/metals.sbt and /project/project/ are gitignored (.gitignore:47, 58-59) but are meta-build sources: Metals' metals.sbt adds a plugin with a version. They are invisible to both the hash and the policy.
- No such file exists today (Glob project/*, **/*.sbt, project/project/*), so there is no false pass now.
- Suggestion: reject any *.sbt other than build.sbt and project/plugins.sbt, and narrow `/project/project/` to its target/ and project/ outputs.

R2-N1 (NIT, build-engineer): stale doc comment and a public writer.
- TestMarker.scala:26-27 says the object is called "only ... after every test task ... has passed". inputsSha256 is now called before the tests.
- writeIfUnchanged is public, so `sbt eval` or consoleProject could write a marker without tests. This falls under the "build tasks" residual risk in docs/agents.md §8.

R2-N2 (NIT, build-engineer or test-engineer later): a test that writes a file relative to its working directory will fail markTestRun, safely.
- Forked tests run with the project base under modules/** or tests/** as their working directory, so such a file changes the relevant-file hash and markTestRun refuses (this fails closed).
- Consider pointing temporary output, Spark's warehouse directory and java.io.tmpdir at target/ before the Spark and Hadoop tests land.

R2-N3 (NIT, build-engineer): the `tests` classpath carries both commons-logging-1.3.0 and jcl-over-slf4j-2.0.17 (tests export). These are duplicate org.apache.commons.logging classes. This is not an SLF4J provider conflict.

R2-N4 (NIT, build-engineer): checkTestIsolation is circular.
- It compares each project against the same awsIsolationEnv map (build.sbt:306), and it checks only `Test / fork`, not testGrouping or a narrower fork override.
- So it enforces that the isolation is applied uniformly, not what the isolation contains.

Ownership: the repair touched only build-engineer paths (build.sbt, project/*, .gitignore). Under modules/, tests/, datasets/ and prompts/ only .gitkeep files exist (git-status-post-repair-01.txt:23-37, 44-45, 49). The version ledger is unchanged (Versions.scala:15-48, plugins.sbt:5 and 8, build.properties:1). No secrets or cloud endpoints were added; the awsIsolationEnv values are non-secret.

ASSUMPTIONS:
- The logs under docs/agent-runs/phase-02/verification/ faithfully record observed output.
- The tests/ and services/ classpath exports reflect the current build. They match it by content, but I cannot see timestamps.
- The sbt taskDyn ordering, the default fork working directory, the ProcessBuilder environment merge, and the AWS_BEARER_TOKEN_BEDROCK behaviour come from my knowledge of sbt and the AWS SDKs, not from a run here.

RISKS:
- All passing runs executed 0 tests. The provider binding, forked environment isolation, Spark logging and the M2 failure path are proven only in agent-reported scratch runs.
- Equivalence between the marker hash and the hook hash in the real repository is unverified (L3).
- Whether AWS SDKs treat empty credential variables as unset is unverified.
- Transitive POM version ranges are not checked, and there is no lockfile.
- The N1 secret-file visibility trade-off (R2-L3).

MANUAL ACTION REQUIRED:
1. L3: from your own terminal, recompute the §8.1 hash and compare it with 4c06a9f1c3f705a171408e2c15e7a6bfbabbe113d5dc9bb7bd87a83a6a5b0e07 (27 files) before any further relevant change.
2. Optional: run `git check-ignore --no-index -v` on sample key, fixture and target paths. The guard blocked the agent from doing this (repair-01.md:39).
3. Decide R2-L3: how key-like fixtures are reviewed, or whether they are ignored everywhere.
4. Decide whether R2-L1, R2-L2 and R2-L4 are routed to build-engineer before the Phase 2 commit or early in Phase 3. Decide L5 and the lockfile question.
5. Optional (L8): a cold run from a fresh clone.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Phase 2 human gate (docs/agents.md §4): `sbt Test/compile`, `sbt check`, the acyclic module graph, and this APPROVE. The human records the decision and commit hash under docs/agent-runs/phase-02/. Then Phase 3.

VERDICT: APPROVE. Route R2-L1, R2-L2, R2-L4 and R2-N1 to R2-N4 to build-engineer, and R2-L3 to the human for a decision, then build-engineer. None of them blocks the gate.

Relevant files:
- /Users/nathan.t/ScholarChain/build.sbt
- /Users/nathan.t/ScholarChain/project/TestMarker.scala
- /Users/nathan.t/ScholarChain/project/BuildPolicy.scala
- /Users/nathan.t/ScholarChain/.gitignore
- /Users/nathan.t/ScholarChain/.claude/hooks/verify-tests-ran.sh
- /Users/nathan.t/ScholarChain/.claude/settings.json
- /Users/nathan.t/ScholarChain/tests/target/streams/test/fullClasspath/_global/streams/export
- /Users/nathan.t/ScholarChain/modules/services/target/streams/runtime/fullClasspath/_global/streams/export
- /Users/nathan.t/ScholarChain/docs/agent-runs/phase-02/repair-01.md
- /Users/nathan.t/ScholarChain/docs/agent-runs/phase-02/verification/sbt-check-post-repair-01.log
```
