# Phase 2 repair-02

- Findings: code-reviewer round 2 (`review-report-02.md`, verdict APPROVE): R2-L2, R2-L1, R2-L4, R2-N1, R2-N3.
- Routed owner: build-engineer, fresh context (dispatch 19 in `dispatch-log.md`).
- Not routed: R2-L3 (pending a human decision), R2-N2 (later phase), R2-N4 (recorded only), and the round-1 carry-overs L3, L5, L6, L8, L9, N2.
- Files modified: `build.sbt`, `project/TestMarker.scala`, `project/BuildPolicy.scala`, `.gitignore` (comment only).

## 1. Work order (summary; the binding text quoted each finding from `review-report-02.md`)

R2-L2: add `AWS_BEARER_TOKEN_BEDROCK` -> "" to awsIsolationEnv, and comment why AWS_REGION and AWS_ENDPOINT_URL* stay inherited. R2-L1: hash at build load and require load == before == after, failing closed. R2-L4: one consistent, fail-closed approach to extra *.sbt and project/project/ meta-build inputs. R2-N1: fix the stale doc comment and reduce the marker writer's public surface. R2-N3: exclude one of commons-logging or jcl-over-slf4j in `tests`, with before/after export evidence. Same rules as repair-01. Verify with Test/compile, check twice, the classpath export, scratch demonstrations for R2-L1, R2-L4 and R2-L2 (fake values only), and a final check.

## 2. Repair report (build-engineer, verbatim; harness indentation removed)

```text
STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: Phase 2 repair-02: fix code-review round 2 findings R2-L2, R2-L1, R2-L4, R2-N1 and R2-N3 in the build, touching build-engineer paths only, and verify with Test/compile, check twice, the tests classpath export, scratch demonstrations, and a final check.
FILES CREATED: none in the repository. The scratch work is only under /private/tmp/claude-501/-Users-nathan-t-ScholarChain/5368c5b0-7136-48b3-8ba3-d292ce91dccd/scratchpad/ (r2/, r2demo/, r2nogit/).
FILES MODIFIED: build.sbt, project/TestMarker.scala, project/BuildPolicy.scala, .gitignore (comment only).
COMMANDS RUN:
1. `sbt -batch Test/compile`: exit 0. Output: "[success] Total time: 5 s"; wall time 20.4 s, including the meta-build recompile.
2. `sbt -batch check`: exit 0, wall time 11.8 s.
3. `sbt -batch check` on the unchanged tree: exit 0, wall time 10.5 s.
4. Independent shell recompute: `git ls-files -co --exclude-standard | grep (exclusions) | grep (inclusions) | [ -f ] | LC_ALL=C sort | shasum -a 256 per file | shasum -a 256`. Result: 27 lines, 6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2. This equals the marker value.
5. `sbt -batch "export tests/Test/fullClasspath"`: exit 0.
6. Scratch repository r2demo (a fresh copy of the build, `git init`, no commits):
   - `sbt -batch "export tests/Test/fullClasspath"` with the commons-logging exclusion removed (the "before" state for R2-N3): exit 0.
   - `sbt -batch scalafmtAll`: exit 0.
   - `SCHOLARCHAIN_ENV_PROBE=inherited AWS_BEARER_TOKEN_BEDROCK=scratch-dummy sbt -batch markTestRun`: exit 0.
   - The same environment with the Bedrock entry removed from the scratch build.sbt, `sbt -batch core/test`: exit 1 (negative control).
   - R2-L1 demonstration (exact command below): exit 1.
   - `sbt -batch verifyBuildPolicy`: control exit 0; with project/extra.sbt exit 1; with modules/core/build.sbt exit 1; with project/project/metals.sbt exit 1.
7. Scratch r2nogit (outside any git repository), `sbt -batch verifyBuildPolicy markTestRun`: exit 1. The build loaded and verifyBuildPolicy passed; markTestRun refused. The cold meta-build compile took about 7 minutes in the background.
8. Final `sbt -batch check` on the real repository: exit 0, wall time 13.6 s. This was the last relevant action.
Guard blocks: none in this run.

TEST RESULTS:
- Real repository: no test sources exist, so `check` ran 0 tests (exit 0).
- Scratch markTestRun with the fake parent value: "Passed: Total 1, Failed 0, Errors 0, Passed 1".
- Scratch negative control: "Failed: Total 1, Failed 1, Errors 0, Passed 0". The assertion showed value = "scratch-dummy".

VALIDATION RESULTS:
1. Test/compile: exit 0.
2. First check: exit 0. Hash lines:
   "[info] markTestRun: inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 over 27 files before tests; at build load (2026-11-04T00:04:26Z): inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 over 27 files"
   "[info] markTestRun: wrote .claude/.last-test-run (inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 over 27 relevant files)"
3. Second check on the unchanged tree: exit 0, the same hash 6b0de6c3…91d2 over 27 files.
4. R2-N3 export: see the per-finding section.
5. Scratch demonstrations: see the per-finding sections.
6. Final check: exit 0, the same hash 6b0de6c3…91d2 over 27 files, load time 00:16:21Z. Marker read with the Read tool: format=scholarchain-test-marker/v1, timestamp=2026-11-04T00:16:29Z, inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2.
- This value supersedes 4c06a9f1…, because the build files changed.
- Version ledger is unchanged:
  - Versions.scala and build.properties are byte-identical to the repair-01 scratch copies.
  - plugins.sbt differs from that copy only by the repair-01 L7 negative-test lines, which exist only in the scratch copy.
  - All three ledger files keep their 17:05 mtime.
- Module graph is unchanged; verifyBuildPolicy passed it.

PER FINDING

R2-L2 (Bedrock API-key credential):
- Change:
  - build.sbt:102 adds "AWS_BEARER_TOKEN_BEDROCK" -> "" to awsIsolationEnv.
  - build.sbt:86-90 is a comment. It says AWS_REGION, AWS_DEFAULT_REGION and AWS_ENDPOINT_URL / AWS_ENDPOINT_URL_<SERVICE> stay inherited on purpose, because they are not credentials and cannot authenticate a request when every credential source is blanked and instance metadata is disabled.
  - checkTestIsolation now requires the entry in all 8 test projects automatically, because it reads awsIsolationEnv.
- Evidence:
  - The parent shell set AWS_BEARER_TOKEN_BEDROCK=scratch-dummy and SCHOLARCHAIN_ENV_PROBE=inherited.
  - The forked scratch test asserted the probe was Some("inherited") and the token was Some(""), and it passed (1/1).
  - Negative control: with the entry removed, the same test failed with value = "scratch-dummy". So the test does detect leakage, and the override is what blanks the token.
  - Only the fake value was used.
- Residual:
  - That AWS SDKs treat an empty AWS_BEARER_TOKEN_BEDROCK as unset is unverified, because no SDK is on the classpath.
  - Credential variables from other vendors are still inherited.

R2-L1 (build definition outside the hash window):
- Change: project/TestMarker.scala.
  - `markTestRunLoadInputs` (setting, line 236, defined at 308) computes the §8.1 hash when sbt evaluates settings (load or `reload`) and stores it as LoadedInputs(computedAt, Either).
  - markTestRun (rootSettings, lines 307-332) logs both hashes and fails before tests unless load == before (requireLoaded).
  - writeIfUnchanged (line 281) then requires after == before and after == load.
  - Any mismatch throws "… The marker .claude/.last-test-run was NOT written." with a reload hint. Nothing is written.
  - The hash algorithm (`inputsSha256`, isRelevant, shasum lines) is untouched, so it stays byte-identical to the hook. The independent shell recompute equals the marker.
  - Fail-closed design for a missing git work tree: the load-time computation catches the exception and stores Left(reason), so sbt still loads (shown in r2nogit). markTestRun then refuses: there the before-hash git error fires first (exit 1, nothing written). In general, requireLoaded rejects a Left at load.
  - Evidence that the value is computed at load: on the real repository, the load timestamp (00:04:26Z) comes before the marker write (00:04:44Z).
- Evidence. Induction method: in one sbt process, after the build had loaded, `eval` appended a comment to build.sbt and then markTestRun ran:
  - Command: `sbt -batch 'eval java.nio.file.Files.write(java.nio.file.Paths.get("build.sbt"), "\n// scratch edit after load\n".getBytes("UTF-8"), java.nio.file.StandardOpenOption.APPEND)' markTestRun`. Exit 1.
  - verifyBuildPolicy and both scalafmt checks passed, then: "[error] markTestRun: relevant inputs changed after sbt loaded the build (at load 2026-11-04T00:07:08Z: inputs-sha256=9b40fdad…a850 over 9 files; before tests: inputs-sha256=2651297e…0bad over 9 files)… The marker .claude/.last-test-run was NOT written."
  - Before this fix, before and after would both have been 2651297e…, so the marker would have certified a build.sbt this sbt never loaded.
  - Marker read with the Read tool before and after: unchanged, 2026-11-04T00:06:34Z / 9b40fdad….
- Residual:
  1. An edit made while sbt is itself reading and compiling the build definition is still not seen. That window lies between sbt reading the files and the settings being evaluated, normally a few seconds inside a single load.
  2. A change that is reverted before the load-time hash is not seen. This is the same class as the "change then revert" residual from M2.
  3. Usability: in a long-lived sbt shell or `sbt --client` server, editing any relevant file now requires `reload` before markTestRun can pass. This fails closed with a clear message. Batch use (`sbt -batch check`, and the Stop hook) is unaffected.
  4. Every load now runs `git ls-files` and hashes the relevant files. That takes milliseconds today, but grows with datasets/** size.

R2-L4 (meta-build inputs outside policy and hash):
- Approach: verifyBuildPolicy checks the file system. I did not choose to narrow .gitignore.
  - Justification: a file-system check is independent of .gitignore, global excludes and .git/info/exclude, so no ignore rule can hide a meta-build input. Making such files visible to git would only hash them; it would not policy-check their contents.
  - Files are kept ignored so they are never committed, and they are rejected so a marker is never written while one exists. That is consistent and fails closed.
- Change:
  - project/BuildPolicy.scala:200 `checkMetaBuildFiles(root, projectBases)`, with helpers just above it. Rules:
    - The root and every project base directory may hold no *.sbt except ./build.sbt.
    - project/ at any depth, except sbt's project/target/, may hold no *.sbt except plugins.sbt.
    - project/project/ may hold nothing except `target/` and nested `project/` directories, recursively. Symlinks are not followed.
  - Wired at build.sbt:298 (`baseDirectory.all(inAnyProject)`) and build.sbt:315.
  - The key moved to BuildPolicy.scala:27, and build.sbt:51 imports it.
  - .gitignore: only a comment was added above the IDE entries. No pattern changed.
- Evidence (scratch r2demo, `sbt -batch verifyBuildPolicy`):
  - Control on the unchanged tree: exit 0. Only project/project/target exists.
  - project/extra.sbt: exit 1, "[error] verifyBuildPolicy: project/extra.sbt: only ./build.sbt and project/plugins.sbt may define the build".
  - modules/core/build.sbt: exit 1, the same message for modules/core/build.sbt.
  - project/project/metals.sbt: exit 1, "project/project/metals.sbt: project/project/ may contain only sbt build output …". git listed project/project/ as ignored (`!!`), which shows the check does not depend on git.
  - The real repository passes, with sbt's project/target and project/project/target present.
- Residual:
  - Files outside these locations that sbt does not load (for example modules/*/project/, or a non-.sbt file under project/ subdirectories other than target/) are not policy-checked. Any git-visible one under project/** is still hashed.
  - ~/.sbt global plugins and settings stay outside the build, as already documented in the build.sbt header.
  - A Metals user must disable Metals' sbt plugin injection, or delete metals.sbt, before `check` can pass.

R2-N1 (stale doc comment, public writer):
- Change:
  - The TestMarker.scala doc comment (lines 26-38) now describes the three hash points (load, before, after) and the access model.
  - writeIfUnchanged (line 281) and write (line 335) are `private`.
  - Both keys and the only definition of markTestRun live in `TestMarker.rootSettings` (line 307). That task itself depends on BuildPolicy.verifyBuildPolicy, the scalafmt checks and every `Test / test`; a caller cannot pass in substitute preconditions.
  - build.sbt:331 only installs `TestMarker.rootSettings`.
  - Public surface that remains: MarkerRelativePath, Format, isRelevant, inputsSha256 and LoadedInputs (all read-only), plus the keys and rootSettings.
- Evidence: while I was editing, the old build.sbt line `TestMarker.writeIfUnchanged(...)` failed to compile with "method writeIfUnchanged in object TestMarker cannot be accessed in object TestMarker". This is the compiler enforcing the boundary.
- Residual: sbt `eval`, `consoleProject`, or any build code can still write the file directly with java.nio, or run markTestRun after overriding settings in a session. This is the "build tasks" residual in docs/agents.md §8, controlled by review of build code.

R2-N3 (duplicate commons-logging classes):
- Change: build.sbt:267-275 adds ExclusionRule("commons-logging", "commons-logging") in `tests` only. Justification:
  - commons-logging-1.3.0 arrives only through hadoop-client-runtime-3.5.0.pom (runtime scope).
  - Every Spark POM on this classpath excludes commons-logging (spark-core, spark-launcher) and declares jcl-over-slf4j (spark-sql, spark-common-utils, spark-common-utils-java). Keeping jcl-over-slf4j follows Spark's own dependency policy and routes JCL through SLF4J to the single log4j2 provider.
  - jcl-over-slf4j already came first on the classpath (entry 31, against 184), so it was the copy actually loaded. Behaviour for the duplicated classes is unchanged.
- Evidence:
  - Before (scratch export without the rule): 198 entries; entry 31 jcl-over-slf4j-2.0.17.jar, entry 184 commons-logging-1.3.0.jar.
  - After (real repository `export tests/Test/fullClasspath`): 197 entries. Logging jars are slf4j-api, jul-to-slf4j, jcl-over-slf4j, log4j-slf4j2-impl, log4j-api, log4j-core, log4j-1.2-api and log4j-layout-template-json; there is no commons-logging.
  - Basename diff between the two lists: "184d183 < commons-logging-1.3.0.jar". Nothing else changed.
- Residual: classes that exist only in commons-logging (for example impl.LogFactoryImpl and impl.Log4JLogger) are gone from the `tests` classpath. Code that names them directly would fail; that is unverified, because no tests exist. Hadoop's shaded client uses only the Log/LogFactory API (my understanding, not checked by inspecting the jar). Modules with Provided Hadoop are unaffected.

ASSUMPTIONS:
- sbt evaluates every setting of the loaded build eagerly at load and at `reload`. This is supported by the load timestamps coming before task execution in every run.
- The `eval`-based edit is a faithful model of an edit between load and markTestRun: a parallel agent, a formatter, or a long-lived shell.
- An empty AWS_BEARER_TOKEN_BEDROCK is treated as unset by AWS SDKs (unverified).
- Rejecting Metals' metals.sbt is acceptable fail-closed behaviour.

RISKS:
- Every real-repository run still executes 0 tests. The env isolation, the R2-L1 refusal and the R2-L4 rejections are shown only in scratch copies of this exact build.
- The residual R2-L1 window inside a single load (see above).
- A long-lived sbt shell needs `reload` after any relevant edit before markTestRun passes.
- Load time grows with the size of the relevant files.
- R2-L3, R2-N2, R2-N4, L3, L5, L6, L8, L9 and N2 are untouched, as instructed. R2-N4 (checkTestIsolation circularity) still applies; the negative control above shows it: removing the entry from awsIsolationEnv also removes it from the requirement.
- L3: the human recomputation must now target 6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 (27 files). 4c06a9f1… is superseded.

MANUAL ACTION REQUIRED:
- L3: recompute the §8.1 hash from your own terminal and compare it with 6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 (27 files).
- Decide R2-L3, which is still pending.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer re-review of repair-02 (R2-L1, R2-L2, R2-L4, R2-N1, R2-N3), then the Phase 2 human gate (docs/agents.md §4): `sbt Test/compile`, `sbt check`, acyclic module graph.

Relevant files:
- /Users/nathan.t/ScholarChain/build.sbt
- /Users/nathan.t/ScholarChain/project/TestMarker.scala
- /Users/nathan.t/ScholarChain/project/BuildPolicy.scala
- /Users/nathan.t/ScholarChain/.gitignore
- Logs, all in /private/tmp/claude-501/-Users-nathan-t-ScholarChain/5368c5b0-7136-48b3-8ba3-d292ce91dccd/scratchpad/r2/:
  - Real repository: v1.log (Test/compile), v2.log and v3.log (check twice), v4.log (export), v6.log (final check)
  - R2-N3 classpath lists: cp-before.txt and cp-after.txt
  - Scratch: s1.log (R2-L2), s2.log (R2-L2 negative control), s3.log (R2-L1), s4.log to s7.log (R2-L4), s8.log (outside git)
- Scratch repositories: /private/tmp/claude-501/-Users-nathan-t-ScholarChain/5368c5b0-7136-48b3-8ba3-d292ce91dccd/scratchpad/r2demo and /private/tmp/claude-501/-Users-nathan-t-ScholarChain/5368c5b0-7136-48b3-8ba3-d292ce91dccd/scratchpad/r2nogit
```

## 3. Orchestrator re-validation (observed output)

Logs: `verification/sbt-test-compile-post-repair-02.{log,exit}`, `verification/sbt-check-post-repair-02.{log,exit}`; hash recomputation: `verification/hash-recompute.md`.

```text
Test/compile exit=0 wall=7s
check exit=0 wall=11s
[info] verifyBuildPolicy: module graph, 11 pinned dependencies, 0 pinned overrides, plugin and sbt pins, meta-build files, image digest, scalafmt mirror, and forked AWS-isolated tests OK
[info] markTestRun: inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 over 27 files before tests; at build load (2026-11-04T00:17:56Z): inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 over 27 files
[info] markTestRun: wrote .claude/.last-test-run (inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 over 27 relevant files)
Independent recomputation: 27 files, 6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 (match)
```

Scratch demonstrations (R2-L1, R2-L2, R2-L4, R2-N3 "before") are agent-reported; the orchestrator did not re-run them.
