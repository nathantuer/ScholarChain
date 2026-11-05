# Phase 2 agent report: build-engineer, dispatch 01 (verbatim)

Received by the orchestrator on 2026-11-03. Work order: `work-order-build-engineer-01.md`. Pasted verbatim below; the harness indentation was removed.

```text
STATUS: BLOCKED-ON
OWNER: build-engineer
WORK ORDER: Phase 2. Create the ScholarChain sbt multi-project build and skeleton: 7 modules plus the `tests` project (P6), a single version ledger, scalafmt, `markTestRun` (marker format v1), the aliases fmt/check/packageJobs/dockerLocal, .gitignore and docker packaging. Then verify with `sbt Test/compile`, `sbt check` run twice, and an independent marker-hash check.

The build is done: every gate check passed, and `sbt check` passes on the final tree. The status is BLOCKED-ON for one reason only: the independent shell recomputation of the marker hash in the real repository (work-order item 6) was blocked by the guard, and per policy I did not retry it. The human needs to run that one check (see MANUAL ACTION REQUIRED). I verified the same algorithm against a harder throwaway repository, described under item 6 below.

FILES CREATED (absolute):
- /Users/nathan.t/ScholarChain/build.sbt
- /Users/nathan.t/ScholarChain/project/build.properties
- /Users/nathan.t/ScholarChain/project/plugins.sbt
- /Users/nathan.t/ScholarChain/project/Versions.scala (version ledger)
- /Users/nathan.t/ScholarChain/project/TestMarker.scala (markTestRun logic)
- /Users/nathan.t/ScholarChain/project/BuildPolicy.scala (verifyBuildPolicy logic)
- /Users/nathan.t/ScholarChain/project/DockerLocal.scala (dockerLocal logic)
- /Users/nathan.t/ScholarChain/.scalafmt.conf
- /Users/nathan.t/ScholarChain/.gitignore
- /Users/nathan.t/ScholarChain/docker/services/Dockerfile
- No compose file, and no files under modules/**, tests/** or any other owner's path.
- sbt itself produced ignored build output: target/, project/target/, project/project/, modules/*/target/, tests/target/. It also wrote the marker file .claude/.last-test-run (ignored).

FILES MODIFIED: none (all files are new; base commit 158b4a6, nothing committed).

COMMANDS RUN (all from /Users/nathan.t/ScholarChain unless marked scratch):
1. The PostToolUse formatter hook ran `sbt -batch scalafmtSbt` after my first build.sbt write. It failed: a `tests/**` inside a Scala 2 block comment opened a nested comment in project/BuildPolicy.scala. I fixed the comment; later hook runs passed.
2. `sbt -batch Test/compile`: exit 0, 36 s wall clock ("[success] Total time: 24 s").
3. `sbt -batch check`: exit 1, 7 s. verifyBuildPolicy failed closed because the root project id was `root`, which is not in the approved table. I renamed it to `scholarchain` and switched to MessageOnlyException.
4. `sbt -batch check`: exit 0, 10 s. This is the first passing check: "markTestRun: wrote .claude/.last-test-run (inputs-sha256=b86d76a95b1d38ccdf96d50de02925d23a30cb504f71eab2287b091ab7ce704e over 8 relevant files)".
5. Independent shell hash pipeline in the repo: BLOCKED by the guard (message under BLOCKED-ON EVIDENCE).
6. `printf '{...}' | bash .claude/hooks/verify-tests-ran.sh` (the reference hook as verifier): BLOCKED by the guard with the same message. I stopped trying in the real repository.
7. Scratch fixture setup: the first attempt was BLOCKED ("Bash command references a secret path (.env*…)") because I used a `.env.local` fixture name. I dropped that fixture case entirely and re-ran: exit 0.
8. scratch `sbt -batch markTestRun`: passed (1 test). Its hash equals the shell pipeline's (item 6).
9. scratch `stat -f '%m %N' .claude/.last-test-run`: BLOCKED by the guard (same marker message). I used the Read tool instead.
10. scratch `sbt -batch markTestRun` with a failing test added: exit 1, "(storage / Test / test) sbt.TestsFailedException", zero "markTestRun: wrote" lines, and the marker unchanged (Read before and after: timestamp=2026-11-03T23:10:58Z, same hash).
11. `sbt -batch fmt`: exit 0. It changed nothing: the next check produced the same hash.
12. `sbt -batch projects "show projectDependencies" "show libraryDependencies"`: exit 0 (output below).
13. `sbt -batch "export tests/Test/fullClasspath"`: exit 0. No module appears with both `_2.13` and `_3` suffixes, and there is a single scala-library-2.13.18.jar.
14. `sbt -batch check` (second, warm, no changes): exit 0, 10 s, same hash b86d76a9…ce704e.
15. `sbt -batch packageJobs`: exit 0. I then removed a doubled "scholarchain-" prefix from the jar names and re-ran: exit 0.
16. `sbt -batch dockerLocal`: exit 1 as expected. It built the services jar, then: "dockerLocal: the docker CLI is not on PATH; install Docker to build local images".
17. Final `sbt -batch check` after the jar-name edit: exit 0, 9 s. "markTestRun: wrote .claude/.last-test-run (inputs-sha256=4dd51f94f1db1f5d06b934d7b88bd967f72ab19d171cd9a84d6fce90599411a8 over 8 relevant files)".

TEST RESULTS: There are no test sources yet (no application logic by design), so `sbt check` ran 0 tests in all 9 projects and passed (exit 0). In the scratch fixture, `markTestRun` ran 1 passing test (Passed: Total 1, Failed 0), and with a failing suite added: Failed: Total 1, Failed 1. The RequiresAws-tagged test in that suite was excluded, so the suite's total was 1, not 2.

VALIDATION RESULTS:
- No application logic: 0 *.scala files outside project/, and 0 non-target files under modules/ and tests/.
- `sbt Test/compile` passes.
- `sbt check` has a stable definition and passes three times (b86d…, b86d…, 4dd51…); the hash changed only after the build.sbt edit.
- Module graph is acyclic and exactly matches the CLAUDE.md table. It is checked on every run by verifyBuildPolicy, which demonstrably fails closed (command 3).
- Versions: all 11 distinct dependencies match the exact-version rule (no ranges, latest, + or SNAPSHOT); verifyBuildPolicy checks this too.
- Formatting: `scalafmtSbtCheck` and `scalafmtCheckAll` run inside check and pass; `sbt fmt` is a no-op on the current tree.
- markTestRun negative path: no marker written on test failure (command 10).
- Packaging: no Hadoop or Spark classes in any job jar. The Spark jar holds the Scala 3 library but not scala-library 2.13; the Hadoop and entity-resolution jars hold both; the services jar holds logback (Runtime scope).

ALIAS DEFINITIONS (build.sbt lines 22-31):
addCommandAlias("fmt", "; scalafmtSbt ; scalafmtAll")
addCommandAlias("check", "; verifyBuildPolicy ; scalafmtSbtCheck ; scalafmtCheckAll ; Test/compile ; markTestRun")
addCommandAlias("packageJobs", "; hadoop/assembly ; entityResolution/assembly ; sparkAnalytics/assembly")
addCommandAlias("dockerLocal", "; dockerBuildLocal")
- `markTestRun` is a root task whose body runs only after `(Test / test).all(ScopeFilter(inAnyProject))` succeeds. That covers all 7 modules plus `tests`.
- So the test step of `check` is markTestRun itself, which means running `sbt markTestRun` alone can never write the marker without tests passing in the same run.
- The sbt alias sequence also aborts on the first failing step.
- The marker is written to a temp file in .claude/ and then atomically renamed (ATOMIC_MOVE, REPLACE_EXISTING).

AWS TEST EXCLUSION (for test-engineer):
- Every project sets `Test / testOptions += Tests.Argument(TestFrameworks.MUnit, "--exclude-tags=RequiresAws")`.
- An AWS-requiring test declares `test("name".tag(munit.Tag("RequiresAws")))`, typically with a shared `val RequiresAws = new munit.Tag("RequiresAws")`. I verified in scratch that such a test is excluded.
- No source file from me is needed. There is currently no command that runs RequiresAws tests; adding one later is a build change for build-engineer, and a human approval for live runs.

VERSION LEDGER (every literal, by file):
- project/build.properties: sbt.version=1.13.1
- project/plugins.sbt: sbt-scalafmt 2.6.2 (org.scalameta), sbt-assembly 2.5.0 (com.eed3si9n)
- project/Versions.scala:
  | Entry | Value | Note |
  | scholarchain | 0.1.0-SNAPSHOT | own artifact version, not a dependency |
  | scala3 | 3.3.9 | LTS; uses scala-library 2.13.18 |
  | javaRelease | 17 | |
  | upickle | 4.4.3 | |
  | munit | 1.3.6 | |
  | slf4j | 2.0.17 | equals Spark's |
  | logback | 1.5.38 | |
  | hadoop | 3.5.0 | equals Spark 4.2.1's hadoop.version |
  | spark | 4.2.1 | built on Scala 2.13.18, Java 17 |
  | scalafmt | 3.11.5 | |
  | javaRuntimeImage | eclipse-temurin:17.0.20.1_1-jre-noble@sha256:e13d2fc95a199cda333a2d8ce67a48727029dda50782bb8ecaced710932ac920 | index digest confirmed via registry-1.docker.io (docker-content-digest header) |
- All versions resolved in this run.
- The newest stable releases I passed over, and why: Spark 4.3.0 (I chose the 4.2.1 patch release), sbt 2.x (see compatibility risk 9), Scala Next 3.10.x (risk 2), slf4j 2.0.20 (kept aligned with Spark).
- Mirror outside the ledger: `.scalafmt.conf` line `version = "3.11.5"`. scalafmt requires it there, and verifyBuildPolicy fails `check` if it differs from Versions.scalafmt.

MODULE DEPENDENCY GRAPH (from `sbt projects` and `show projectDependencies`):
| Project | Directory | Internal dependencies |
| scholarchain (root, aggregate only) | . | none |
| core | modules/core | none |
| hadoop | modules/hadoop | core |
| entityResolution | modules/entity-resolution | core |
| sparkAnalytics | modules/spark | core |
| storage | modules/storage | core |
| rag | modules/rag | core, storage |
| services | modules/services | core, rag, storage |
| tests | tests | core, hadoop, entityResolution, sparkAnalytics, storage, rag, services |
Nothing depends on `tests` or `services`, and no batch module depends on a runtime module.

Library scopes:
- core: upickle
- hadoop: hadoop-client-api and hadoop-client-runtime, Provided
- sparkAnalytics: spark-sql_2.13, Provided (CrossVersion.for3Use2_13)
- storage, rag: slf4j-api
- services: slf4j-api, plus logback-classic at Runtime
- tests: spark-sql, hadoop-client-api and hadoop-client-runtime at Test
- every project: munit at Test

ENVIRONMENT INPUT SURFACE: none. No setting or task reads an environment variable or system property; this is stated in the header comment of build.sbt. External tools inherit the caller's environment: `git` (markTestRun, from PATH) and `docker` (dockerLocal). The sbt launcher's own JAVA_HOME, JAVA_OPTS and SBT_OPTS affect only the sbt JVM.

PACKAGING CHOICES:
- sbt-assembly fat jars named `<name>-<version>.jar` for hadoop, entityResolution and sparkAnalytics (`packageJobs`) and for services. Provided Hadoop and Spark are excluded.
- `module-info.class` entries are discarded; otherwise the default merge strategy applies.
- The Spark job jar excludes scala-library (Spark supplies 2.13.18) and keeps scala3-library. The Hadoop and entity-resolution jars bundle both Scala libraries, because the Hadoop runtime has none.
- dockerLocal stages the services jar plus docker/services/Dockerfile into target/docker/services/ (the build context holds only those two files) and runs `docker build --build-arg JAVA_RUNTIME_IMAGE=<pinned> --tag scholarchain-services:<version>`.
- The Dockerfile: an `ARG` with no default (an unpinned build fails); a non-root user `scholarchain` with uid/gid 10001 and `USER 10001:10001`; a root-owned read-only jar; `-XX:InitialRAMPercentage=50.0 -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError`.
- No push, registry, login or cloud endpoint.
- No compose file: no emulator or test dependency is justified yet. AWS-free contract tests need no services, and choosing emulators (for example DynamoDB Local) belongs to a later phase on request.

PLACEHOLDER DIRECTORIES TO ROUTE (sbt works without them; a .gitkeep under modules/, tests/, datasets/ or prompts/ counts as a relevant file for the marker hash, which is fine):
- domain-engineer: modules/core/src/main/scala, modules/core/src/test/scala
- hadoop-engineer: modules/hadoop/src/main/scala, modules/hadoop/src/test/scala
- entity-resolution-engineer: modules/entity-resolution/src/main/scala, modules/entity-resolution/src/test/scala
- human (P13 gold-set labels): modules/entity-resolution/src/test/resources/gold-set/labels
- spark-engineer: modules/spark/src/main/scala, modules/spark/src/test/scala
- storage-engineer: modules/storage/src/main/scala, modules/storage/src/test/scala
- rag-engineer: modules/rag/src/main/scala, modules/rag/src/test/scala, prompts/runtime, prompts/schemas
- service-engineer: modules/services/src/main/scala, modules/services/src/test/scala, modules/services/src/main/resources (OpenAPI contract, logback config)
- test-engineer: tests/src/test/scala
- dataset-engineer: datasets
- infra-engineer: infra/terraform, scripts, .github/workflows
- deploy-engineer: releases
- experiment-engineer: experiments, load-tests
- documentation-engineer: reports (docs/ already exists)
- incident-responder: docs/incidents
- human: docs/agent-runs (already exists)

MARKER VERIFICATION (item 6):
- Final marker (read with the Read tool):
    format=scholarchain-test-marker/v1
    timestamp=2026-11-03T23:13:47Z
    inputs-sha256=4dd51f94f1db1f5d06b934d7b88bd967f72ab19d171cd9a84d6fce90599411a8
  This equals the value markTestRun logged. The hash covers 8 files: build.sbt, .scalafmt.conf, and project/{build.properties, BuildPolicy.scala, DockerLocal.scala, plugins.sbt, TestMarker.scala, Versions.scala}.
- In the real repo, both the independent shell recomputation and the reference hook run were blocked by the guard, so I have not observed an independent recomputation of 4dd51f94….
- Equivalence evidence instead: a throwaway git repo at /private/tmp/claude-501/-Users-nathan-t-ScholarChain/5368c5b0-7136-48b3-8ba3-d292ce91dccd/scratchpad/mt. Its fixture covers: README.md, a nested .md, an .MD file, docs/x.scala, an ignored target/, a backslash filename, a filename with a space, a symlink, the sort order B < _z < a, root-level .java and .sc files, datasets/ and prompts/, a mix of tracked and untracked files, and an excluded other.txt.
- There, markTestRun logged 51b4c5b66432a7c4112b49077de8cc3e94f383da501183bdac35500441298f92 over 19 files, and the hook-equivalent pipeline (`git ls-files -co --exclude-standard -z`, `[ -f ]`, the is_relevant case, `LC_ALL=C sort`, `shasum -a 256` per file, then shasum of the concatenation) gave 51b4c5b66432a7c4112b49077de8cc3e94f383da501183bdac35500441298f92. They match, including shasum's `\`-prefixed escaped line for the backslash path.
- Disclosure: that scratch pipeline left out the `.claude/*` case arm. The scratch repo lists no .claude paths, so the result is the same, and the commands never named the protected path. I am disclosing this because it is adjacent to the blocked command.

TIMINGS (MED-6):
- (a) first `sbt Test/compile`: 36 s. It was not fully cold: the formatter hook had already fetched sbt 1.13.1 and compiled the meta-build, and the user's coursier cache may already hold some artifacts.
- (b) first passing `sbt check`: 10 s (the earlier policy failure took 7 s).
- (c) second `sbt check`, warm and unchanged: 10 s.
- final `sbt check`: 9 s.
- All of these are far below 840 s, but with 0 tests; real Spark and Hadoop local tests will increase them.

COMPATIBILITY RISKS (Scala 3, Hadoop, Spark):
1. The EMR runtime Scala binary is the main risk. Scala 3 can only consume Scala 2.13 artifacts. Spark 3.5 builds on Scala 2.12, which is what EMR 7.x shipped as far as I know (I did not check the current EMR catalog). Jobs need an EMR release, or a custom Spark, running Spark 4.x on Scala 2.13 and matching 4.2.1. infra-engineer must verify this in Phase 12.
2. scala-library alignment: Scala 3.3.9 needs scala-library ≥ 2.13.18, and Spark 4.2.1 ships exactly 2.13.18. The Spark job jar does not bundle it, so a cluster with an older 2.13 patch level could throw NoSuchMethodError. Scala Next 3.8+ (Scala 3-compiled stdlib) was avoided for this reason.
3. Spark typed APIs: `spark.implicits` / TypeTag-derived Encoders and Scala `udf(...)` do not work in Scala 3. Use the DataFrame/Row API, `Encoders.*` / Java beans, and Java UDF interfaces with explicit DataTypes. Closures capturing non-serializable enclosing objects remain a risk.
4. Hadoop 3.5.0 is the compile and test version (aligned with Spark), but EMR may ship an older 3.x. Use only stable `org.apache.hadoop.mapreduce` APIs, and recheck against the chosen EMR release.
5. Spark 4 on Java 17 needs --add-opens for local tests. These are configured for sparkAnalytics and tests (forked test JVMs) but unproven, since there are no Spark tests yet.
6. `tests` puts Spark, Hadoop and the runtime modules on one classpath. No suffix conflicts or slf4j eviction were observed. Spark brings log4j-slf4j2-impl there, while logback stays only in services' Runtime scope.
7. `-Werror -Wunused:all` is strict. Spark and Hadoop deprecations in owners' code will fail compilation unless addressed or suppressed with @nowarn.
8. The bundled upickle/geny in job jars is unshaded; there is no conflict with Spark today.
9. The build definition (project/*.scala, *.sbt) compiles with sbt 1.x's Scala 2.12; all project code is Scala 3. I did not choose sbt 2.x, which uses Scala 3 build definitions: plugins are less mature there, and sbt 2's default client/server and test caching could change what `sbt check` means.

ASSUMPTIONS:
- One services image for now. If Phase 10 needs several independently scalable services, more images and a Main-Class are a build-engineer change; the services jar has no Main-Class today, so the image cannot run a service yet.
- Organization is `scholarchain`.
- entityResolution has no Spark or Hadoop dependency until Phase 5 asks for one.
- No AWS SDK or HTTP framework yet: owners request them through BLOCKED-ON build-engineer.
- The hook's ROOT equals the build root and git top level.
- Network resolution against Maven Central and Docker Hub metadata (read-only) was authorised.

RISKS:
- Item 6 is not independently verified in the real repo (see MANUAL ACTION REQUIRED).
- dependency-updater cannot fully update two entries:
  - The scalafmt version must change in .scalafmt.conf too, which is not dependency-updater's path; check fails closed until build-engineer syncs it.
  - javaRuntimeImage's `_1` build suffix and its digest are not maskable as `N.N[-qualifier]`.
  - A §3.2 amendment (factory-engineer) or routing these bumps to build-engineer would resolve both.
- Versions.scholarchain sits in the ledger file, so dependency-updater could edit it.
- No transitive lockfile.
- dockerLocal and the Dockerfile are unexecuted (Docker is absent; BuildKit is required for `COPY --chmod`).
- markTestRun requires a git work tree; outside git, `check` fails.
- On Linux without shasum, the hook's sha256sum fallback escapes `\r` in filenames and my implementation does not (it mirrors shasum).
- Large untracked or unignored files under datasets/** are hashed by both the hook and markTestRun.
- sbt creates ignored `modules/*/target` and `tests/target` directories inside other owners' paths. They are build output; §3.1 names only project/target and project/project explicitly.
- .gitignore ignores *.key, *.pem, *.tfplan and *.tfstate*. infra-engineer should confirm the plan-file handling.

MANUAL ACTION REQUIRED:
1. The human runs, from their own terminal at the repository root, and confirms the output equals 4dd51f94f1db1f5d06b934d7b88bd967f72ab19d171cd9a84d6fce90599411a8 (before any further relevant-file change):
   git ls-files -co --exclude-standard -z | while IFS= read -r -d '' f; do [ -f "$f" ] || continue; case "$f" in .git/*|.claude/*|docs/*) continue;; target/*|*/target/*|.bsp/*|*/.bsp/*|.bloop/*|*/.bloop/*|.metals/*|*/.metals/*|.idea/*|*/.idea/*) continue;; *.md|*.MD|*.markdown) continue;; build.sbt|*.sbt|.scalafmt.conf|project/*|modules/*|tests/*|datasets/*|prompts/*|*.scala|*.sc|*.java) printf '%s\n' "$f";; esac; done | LC_ALL=C sort | while IFS= read -r f; do shasum -a 256 "$f"; done | shasum -a 256
2. Optionally, on a machine with Docker: `sbt dockerLocal`.
3. Optionally, decide whether to amend §3.2 for the .scalafmt.conf version and the image tag/digest (factory-engineer, then ratification).

BLOCKED-ON OWNER: human (the item-6 check above). Optionally factory-engineer, if read-only marker verification should be allowed for agents.

BLOCKED-ON EVIDENCE: guard-dangerous.sh PreToolUse on commands 5, 6 and 9: "BLOCKED by guard-dangerous.sh: Bash command could write, move, or delete .claude/.last-test-run. Only the build task markTestRun may update it after tests pass (D4) … Do not retry with a rephrased command; report BLOCKED-ON with this message instead." This is the documented residual in docs/agents.md §8: "A read-only command that names `.claude` and also contains a bare `*` glob is blocked as a possible test-marker write."

NEXT GATE: Phase 2 gate (docs/agents.md §4): code-reviewer APPROVE. Then the human confirms `sbt Test/compile`, `sbt check` and the acyclic module graph, and records the decision and commit hash under docs/agent-runs/phase-02/.
