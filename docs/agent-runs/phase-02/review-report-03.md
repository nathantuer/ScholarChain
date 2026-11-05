# Phase 2 review report: code-reviewer, round 3 (verbatim)

Re-review of repair-02. Received by the orchestrator on 2026-11-04. Dispatch 20. Harness indentation removed.

```text
STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 2 re-review, round 3. Read-only check of build-engineer's repair-02 (R2-L2, R2-L1, R2-L4, R2-N1, R2-N3) in build.sbt, project/TestMarker.scala, project/BuildPolicy.scala and .gitignore. Also: a search for regressions, a check of the orchestrator's §8.1 hash recomputation, and confirmation of the deferred items.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (I have Read, Grep and Glob only)
TEST RESULTS: Not run, because I have no execution tools. Recorded evidence I read:
- verification/sbt-test-compile-post-repair-02.log:6 shows "[success]". The .exit file was not opened; repair-02.md:176 records "Test/compile exit=0 wall=7s".
- verification/sbt-check-post-repair-02.log:6-18 shows this order: verifyBuildPolicy OK (the summary now includes "meta-build files"), the format checks, then markTestRun. markTestRun re-ran verifyBuildPolicy and the format checks (log:13-15), logged the load-time and before hashes as equal (6b0de6c3…91d2 over 27 files, load at 00:17:56Z, log:16), then wrote the marker (log:17).
- 0 tests ran. hash-recompute-relevant-files.txt:1-27 shows that only .gitkeep files exist under modules/, tests/, datasets/ and prompts/.
- The scratch demonstrations for R2-L1, R2-L2, R2-L4 and the R2-N3 "before" state are reported by the agent only. Neither I nor the orchestrator observed them (repair-02.md:184).

VALIDATION RESULTS:
VERDICT: APPROVE. All five repair-02 findings are fixed in the code, and the fixes are correct. There are no BLOCKER, HIGH or MEDIUM findings. I found 1 new LOW and 3 NITs; none of them blocks the Phase 2 gate. The human decides the gate.

Repaired findings:

R2-L2: FIXED.
- build.sbt:102 sets `"AWS_BEARER_TOKEN_BEDROCK" -> ""`.
- build.sbt:86-90 documents why AWS_REGION, AWS_DEFAULT_REGION and AWS_ENDPOINT_URL* stay inherited. That reasoning is sound: with every credential source blanked (build.sbt:93-108) and instance metadata disabled, none of them can authenticate.
- checkTestIsolation (BuildPolicy.scala:154-168) reads the same map (build.sbt:318), so all 8 test projects must now set the entry.
- Still unverified: that SDKs treat "" as unset.

R2-L1: FIXED, with one residual (R3-L1 below).
- Evaluated at load: `markTestRunLoadInputs` is a settingKey (TestMarker.scala:241). It is defined at :308 in rootSettings, which build.sbt:331 installs on the root. sbt evaluates every setting eagerly when the build loads or reloads, not on first use.
- The observed log agrees: the load time 00:17:56Z (log:16) is before verifyBuildPolicy finished at 6:17:57 PM local, which is 00:17:57Z (log:6-7), in the same invocation.
- load == before == after is enforced before any write:
  - `requireLoaded(loaded, "before tests", before)` (:325) runs in the taskDyn body, before the inner task that runs the tests exists.
  - writeIfUnchanged (:287-293) checks after == before, then requireLoaded on `after`.
  - `write` (:294) is reached only after both checks.
  - `fail` throws MessageOnlyException (:251-254), so nothing is written on a mismatch.
- A Left fails closed. When git is missing, loadInputs stores Left (:232-239), and requireLoaded rejects any Left (:259-263). In practice the `before` inputsSha256 (:317) throws first when git is missing (:170-174). Both paths happen before any write.
- sbt does not fail to load in any normal situation:
  - loadInputs catches every NonFatal, which covers git spawn IOException, a non-zero git exit and unreadable files.
  - git stdin is closed (:167), and stderr is inherited, so the process cannot deadlock on a full pipe.
  - Costs: outside git, sbt prints git's "fatal: not a git repository" at load, which is cosmetic. Every load, including IDE/BSP imports, now hashes all relevant files (disclosed at repair-02.md:92).
  - An interrupt (InterruptedException is excluded from NonFatal) aborts the load, which is expected.

R2-L4: FIXED, and it fails closed.
- Wiring: checkMetaBuildFiles (BuildPolicy.scala:200-229) is called from build.sbt:315 with `baseDirectory.all(ScopeFilter(inAnyProject))` (:298).
- Today's tree passes, observed: log:6 and log:13 include "meta-build files ... OK", with sbt's project/target and project/project/target present. Glob finds only build.sbt and project/plugins.sbt as *.sbt.
- No false pass:
  - project/*.sbt other than plugins.sbt is caught by walkProject (:212-213).
  - Any *.sbt in the root or a project base other than ./build.sbt is caught by inBases (:203-206). isSbtFile follows links, so a symlinked or dangling x.sbt is flagged too.
  - Any non-output entry in project/project/ (a .scala file, metals.sbt, anything else) is caught by walkMetaMeta (:216-227). It uses NOFOLLOW_LINKS, so a symlinked `target` or `project` is flagged, not followed. That is conservative and correct.
- It does not reject legitimate sbt output: project/target and project/project are skipped by walkProject (:210), and target/ and nested project/ are allowed by walkMetaMeta (:219-220). Edge cases are in NIT R3-N1.

R2-N1: FIXED within Scala and sbt limits.
- writeIfUnchanged (TestMarker.scala:281) and write (:335) are `private`. Their only caller chain is the markTestRun body in rootSettings (:307-332).
- The doc comment (:30-41) is accurate.
- The keys and rootSettings are still public, so `set markTestRunLoadInputs := …`, eval and consoleProject remain possible. This is the documented "build tasks" residual (docs/agents.md §8; repair-02.md:125).

R2-N3: FIXED.
- build.sbt:274 excludes commons-logging in `tests` only.
- The tests export (tests/target/streams/test/fullClasspath/_global/streams/export) now contains jcl-over-slf4j-2.0.17.jar and no commons-logging or logback jar, checked by an -o grep for jar names.
- I cannot see the export file's timestamp, but its content matches the current build.

Hash equivalence with the hook: still byte-identical.
- Repair-02 did not touch the hashing code: isRelevant and globMatches (:49-118), gitLsFiles (:157-187), shasumLine (:190-204) and inputsSha256 (:207-220).
- These still mirror hook :132-142 (case arms, exclusions first), :242 (`git ls-files -co --exclude-standard -z`), :248 (`[ -f ]` plus is_relevant), :251 (LC_ALL=C sort, duplicates kept) and :270-277 (shasum lines, then a sha256 of their concatenation).
- The orchestrator's recomputation (hash-recompute.md:8) is a fair equivalent for the current tree:
  - Its exclude regexes match hook :134-136.
  - Its include regex matches :137-139.
  - It uses `[ -f ]`, `LC_ALL=C sort`, per-file `shasum -a 256`, then a final shasum.
  - Line-based reads without -z are equivalent only because all 27 paths are plain ASCII (hash-recompute-relevant-files.txt:1-27).
- The result, 6b0de6c3…91d2 over 27 files, equals the marker value at log:17. L3 is therefore satisfied by an orchestrator observation. The human's own-terminal replay stays optional.

Regressions: none found.
- Ownership: repair-02 changed only build.sbt, project/TestMarker.scala, project/BuildPolicy.scala and .gitignore, all build-engineer paths. No new git-visible files exist outside them (hash file list).
- Version ledger: unchanged. Versions.scala:22, 43 and 47 match round 2. No version literal was added in build.sbt; the exclusions are coordinates only.
- Secrets and cloud endpoints: none added. The awsIsolationEnv values are non-secret.
- `check` alias: unchanged (build.sbt:38-41).
- Module graph: still enforced (BuildPolicy.scala:36-54, build.sbt:309).
- Application logic: none. Only .gitkeep files exist.

NEW FINDINGS (round 3):

R3-L1 (LOW, build-engineer): `set`, `++` and `session` recompute the "load-time" hash without reloading the build definition.
- In sbt, `set …`, `++ <version>` and session commands re-apply and re-evaluate every setting (Load.reapply), including markTestRunLoadInputs (TestMarker.scala:308). They do not recompile build.sbt or project/*.scala.
- Scenario in a long-lived shell or `sbt --client` server:
  1. The build loads.
  2. build.sbt or project/*.scala is edited.
  3. Any `set` runs.
  4. markTestRun then finds load == before == after.
  5. It certifies a build definition this sbt never compiled. This is exactly the R2-L1 case, and it is not among the residuals at repair-02.md:89-92.
- Not affected: batch `sbt -batch check`, which is what the Stop hook runs (hook:358), and the Phase 2 gate commands.
- Suggested fix (either one):
  - Set `Global / onChangedBuildSource := ReloadOnSourceChanges`, so sbt reloads before running a command after build sources change.
  - Or document the residual. This needs my sbt knowledge to be confirmed by a scratch run (`set` followed by markTestRun after a build.sbt edit).

R3-N1 (NIT, build-engineer): checkMetaBuildFiles edge cases. All of them fail closed.
- walkMetaMeta rejects every entry other than target/ and project/ (BuildPolicy.scala:221-226). A macOS `.DS_Store` in project/project/ would therefore fail `check` spuriously, and this is a darwin workstation.
- walkProject follows directory symlinks (Files.isDirectory without NOFOLLOW, :209-211). A symlink loop under project/ would end in StackOverflowError, which fails the task.
- The .gitignore:51-54 comment mentions only target/, but the code also allows nested project/.

R3-N2 (NIT, build-engineer): unmanaged meta-build jars (project/lib/*.jar) bypass the plugin ledger policy. They are on the meta-build classpath, and checkMetaBuildFiles checks only *.sbt (:212). They are not gitignored and fall under `project/*`, so they are hashed and visible in review. No such file exists.

R3-N3 (NIT, documentation of the repair): repair-02.md:81 says markTestRun refuses through requireLoaded's Left branch outside git. In fact the `before` hash at TestMarker.scala:317 throws first. That outcome is also fail-closed, and the report does say so.

Deferred items: confirmed unchanged. None should block the gate.
- R2-L3: pending a human decision. .gitignore:18-21 is unchanged. Decide before key-like fixtures land in Phase 3.
- R2-N2: test working directory. Phase 3 or later.
- R2-N4: checkTestIsolation is still circular (build.sbt:318 passes awsIsolationEnv as `required`). The agent's own negative control shows this (repair-02.md:149).
- L3: now an observed match (see above).
- L5: Versions.scala:22 `javaRelease = "17"` and :47 (the image) are unchanged, and so is the .scalafmt.conf mirror.
- L6: Dockerfile:16 `COPY --chmod` and :21 `-jar` are unchanged.
- L8: the post-repair-02 runs were warm (7 s and 11 s). A cold run is unverified, apart from the agent-reported ~7-minute meta-build compile in r2nogit (repair-02.md:33).
- L9: hook :112-119 and :242-251 are unchanged.
- N2: Glob `.github/**` finds nothing.

ASSUMPTIONS:
- The logs under docs/agent-runs/phase-02/verification/ faithfully record observed output.
- These behaviours come from my sbt knowledge, not from a run: settings are evaluated eagerly at load, and `set`/`++` re-evaluate all settings (R3-L1).
- The tests classpath export reflects the current build. Its content matches; I cannot see its timestamp.

RISKS:
- Every passing run executed 0 tests. The R2-L1 refusal, the R2-L4 rejections, the R2-L2 isolation and Spark logging are shown only in agent-reported scratch runs.
- R3-L1 applies to interactive and server sessions only.
- Load time grows with the size of git-visible datasets/** files.
- An empty AWS_* value being treated as unset by SDKs is unverified.
- Transitive POM version ranges are not checked, and there is no lockfile.

MANUAL ACTION REQUIRED:
1. Decide R2-L3.
2. Decide whether R3-L1 is routed to build-engineer before the Phase 2 commit or early in Phase 3. It does not affect `sbt -batch check`.
3. Optional: replay the §8.1 hash from your own terminal (L3), and a cold run from a fresh clone (L8).
4. Record the gate decision and commit hash under docs/agent-runs/phase-02/.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Phase 2 human gate (docs/agents.md §4): `sbt Test/compile`, `sbt check`, the acyclic module graph, and this APPROVE. Then Phase 3.

VERDICT: APPROVE. Route R3-L1 and R3-N1 to R3-N3 to build-engineer at the human's discretion, and R2-L3 to the human. None of them blocks the gate.

Relevant files:
- /Users/nathan.t/ScholarChain/build.sbt
- /Users/nathan.t/ScholarChain/project/TestMarker.scala
- /Users/nathan.t/ScholarChain/project/BuildPolicy.scala
- /Users/nathan.t/ScholarChain/.gitignore
- /Users/nathan.t/ScholarChain/.claude/hooks/verify-tests-ran.sh
- /Users/nathan.t/ScholarChain/docs/agent-runs/phase-02/repair-02.md
- /Users/nathan.t/ScholarChain/docs/agent-runs/phase-02/verification/sbt-check-post-repair-02.log
- /Users/nathan.t/ScholarChain/docs/agent-runs/phase-02/verification/hash-recompute.md
- /Users/nathan.t/ScholarChain/docs/agent-runs/phase-02/verification/hash-recompute-relevant-files.txt
- /Users/nathan.t/ScholarChain/tests/target/streams/test/fullClasspath/_global/streams/export
```
