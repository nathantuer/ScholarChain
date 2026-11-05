# Phase 2 repair-03: human decision R2-L3

- Human decision, 2026-11-04 (verbatim): "For Phase 2 human-gate decision R2-L3, I approve ignoring sensitive key and keystore files (*.pem, *.key, *.p12, *.jks) throughout the repository. Route the .gitignore change to build-engineer, run sbt check afterward, and update the Phase 2 human-gate record with my decision. Do not commit or push. Stop and report the result."
- Routed owner: build-engineer, fresh context (dispatch 23).
- File modified: `.gitignore` only.
- No code-reviewer re-review was run for this change. The human asked to stop and report after `sbt check`.

## 1. Repair report (build-engineer, verbatim; harness indentation removed)

```text
STATUS: BLOCKED-ON
OWNER: build-engineer
WORK ORDER: Phase 2 repair-03. Per the human decision on R2-L3 (2026-11-04), ignore *.pem, *.key, *.p12 and *.jks everywhere in the repository using unanchored patterns, update the .gitignore comment, change nothing else, and verify.

Summary: The .gitignore change is done and `sbt check` passed with the expected hash. The status is BLOCKED-ON for one reason only: the guard blocked the required `git check-ignore -v` verification, so that check never ran.

FILES CREATED: none
FILES MODIFIED: .gitignore (/Users/nathan.t/ScholarChain/.gitignore)

.gitignore DIFF (the file is untracked, so this is old text against new text):
Header comment, line 5:
- `# patterns below name only files that are never source (editor, OS, crash, and secret-env files).`
+ `# patterns below name only files that are never source (editor, OS, crash, secret-env, and key`
+ `# or keystore files).`
Key and keystore block (old lines 18-41, removed):
- `# Key and keystore files where secrets are most likely: the repository root, .claude/, infra/,`
- `# scripts/, and docker/. Not ignored under modules/, tests/, datasets/, or prompts/, where a`
- `# file with these extensions is an owner's test fixture: it stays visible, so it is hashed into`
- `# the test marker and must pass code review as a non-secret fixture before it is committed.`
- `/*.pem` `/*.key` `/*.p12` `/*.jks`
- `/.claude/**/*.{pem,key,p12,jks}` (4 lines)
- `/infra/**/*.{pem,key,p12,jks}` (4 lines)
- `/scripts/**/*.{pem,key,p12,jks}` (4 lines)
- `/docker/**/*.{pem,key,p12,jks}` (4 lines)
  (In the file each anchored entry is its own line. Braces are used here only to keep this report short.)
Replacement block (added):
+ `# Key and keystore files: ignored everywhere in the repository, including modules/, tests/,`
+ `# datasets/, and prompts/ (human decision on review finding R2-L3, 2026-11-04). This is the one`
+ `# deliberate exception to the anchoring rule above. Test fixtures must not use these extensions:`
+ `# a fixture named *.pem, *.key, *.p12, or *.jks would be ignored, never committed, and left out`
+ `# of the test-marker hash.`
+ `*.pem`
+ `*.key`
+ `*.p12`
+ `*.jks`
No other pattern was added or removed. The header edit was not spelled out in the work order. I made it because the old header said unanchored patterns cover only editor, OS, crash and secret-env files, which would have contradicted the new block.

COMMANDS RUN:
1. Before the change, from /Users/nathan.t/ScholarChain: `git status --porcelain=v1 --untracked-files=all | grep -v '^?? docs/agent-runs/' > <scratchpad>/status-before.txt; echo "EXIT=$?"` gave EXIT=0, 36 lines.
2. After the change: the same command into <scratchpad>/status-after.txt gave EXIT=0, 36 lines. Then `diff status-before.txt status-after.txt; echo "DIFF_EXIT=$?"` printed no diff and DIFF_EXIT=0. The visible file set is unchanged: no existing file was newly ignored or un-ignored.
3. `git check-ignore -v --no-index modules/core/src/test/resources/sample.pem tests/src/test/resources/sample.key datasets/sample.p12 prompts/runtime/sample.jks sample.pem infra/terraform/sample.key` was blocked by the PreToolUse guard and never ran. Exact message: "BLOCKED by guard-dangerous.sh: Bash command references a secret path (.env*, secrets/, private keys, credential files, Terraform state) ... Do not retry with a rephrased command; report BLOCKED-ON with this message instead." I did not rephrase or retry.
4. `sbt -batch check > /private/tmp/claude-501/-Users-nathan-t-ScholarChain/5368c5b0-7136-48b3-8ba3-d292ce91dccd/scratchpad/check.log 2>&1; echo "EXIT=$?"` gave EXIT=0.

TEST RESULTS: `sbt -batch check` finished with EXIT=0. The log has no per-test pass, fail or skip count lines, only `[success]` task lines. The relevant lines:
`[info] verifyBuildPolicy: module graph, 11 pinned dependencies, 0 pinned overrides, plugin and sbt pins, meta-build files, image digest, scalafmt mirror, and forked AWS-isolated tests OK`
`[info] markTestRun: inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 over 27 files before tests; at build load (2026-11-05T04:24:55Z): inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 over 27 files`
`[info] markTestRun: wrote .claude/.last-test-run (inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 over 27 relevant files)`
`[success] Total time: 1 s, completed Nov 4, 2026, 10:25:01 PM`
The hash matches the expected value over 27 files.

VALIDATION RESULTS:
- Visible file set before and after: unchanged (DIFF_EXIT=0, 36 lines each).
- `git check-ignore -v` on sample paths: NOT RUN, blocked by the guard as a secret path. That the new patterns match under modules/, tests/, datasets/, prompts/ and the root is unverified by command. It follows from gitignore semantics (an unanchored pattern with no slash matches at any depth), but I did not observe it.
- `sbt check`: passed (EXIT=0). markTestRun hash 6b0de6c3…91d2 over 27 files, as expected, since .gitignore is not a §8.1 relevant file.
- Scope: only .gitignore was modified. No ledger change and no other file touched.

ASSUMPTIONS: Updating the header comment's list of unanchored categories counts as part of "update the comment". Unanchored `*.pem` etc. also cover .claude/, infra/, scripts/ and docker/, so the removed anchored entries are fully replaced.

RISKS: The ignore behavior on sample paths is unverified by command because of the guard block. Any future fixture with these extensions will be silently ignored and left out of the test-marker hash, as the human decided and the comment now records. Nothing is committed.

MANUAL ACTION REQUIRED: To confirm the ignore behavior, the human can run this from their own terminal: `git check-ignore -v --no-index modules/core/src/test/resources/sample.pem tests/src/test/resources/sample.key datasets/sample.p12 prompts/runtime/sample.jks sample.pem`. Alternatively the human can accept the result unverified. The human also reviews and commits.
BLOCKED-ON OWNER: human (verification of the guard-blocked check-ignore step only)
BLOCKED-ON EVIDENCE: guard-dangerous.sh PreToolUse block on the `git check-ignore -v --no-index ...` command (message quoted in COMMANDS RUN item 3).
NEXT GATE: code-reviewer review of the repair, then the Phase 2 human gate (`sbt Test/compile`, `sbt check`, acyclic module graph).
```

## 2. Orchestrator validation (observed)

- `.gitignore` read with the Read tool. Lines 19-27 hold the new comment and the unanchored `*.pem`, `*.key`, `*.p12` and `*.jks` patterns. No anchored per-directory key entries remain. Every other pattern matches the repair-02 state.
- Visible file set: `verification/git-status-post-repair-03.txt` has 36 lines and is identical to `verification/git-status-final.txt` ("visible set unchanged").
- `sbt -batch check`: `check exit=0 wall=10s` (`verification/sbt-check-post-repair-03.{log,exit}`). markTestRun reports inputs-sha256 `6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2` over 27 files at load, before tests and at write, unchanged from the pre-repair state.
- Not verified by command: the `git check-ignore` confirmation on sample paths. The guard blocked it as a secret path, and the orchestrator did not retry it. The human can run it from their own terminal (command in §1).
