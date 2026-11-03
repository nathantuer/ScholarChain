# Phase 1 code review, round 1 (original findings, preserved verbatim)

- Reviewer: code-reviewer subagent (read-only: Read, Grep, Glob)
- Date: 2026-11-01
- Target: uncommitted Phase 1 factory-engineer implementation, working tree on top of HEAD `abdd256`
- Assembled by: orchestrator (main session) from the code-reviewer's final report. The verdict text below is reproduced unchanged except that HTML entities the harness inserted (`&lt;`, `&gt;`, `&amp;`) are restored to `<`, `>`, `&`.
- This file records the round-1 review only. Repairs are documented in `repair-01.md`. No human approval is implied.

---

**Verdict: REQUEST-CHANGES.** Phase 1 is close: the matrix transcription, tool lists, pinning and secret-free MCP config are all correct. But the guard (`guard-dangerous.sh`) has one critical and three high-severity bypasses. Every finding below is owned by **factory-engineer**, except the evidence items, which are owned by the human. I ran nothing; everything comes from reading the files.

## Findings

### CRITICAL

**C1. Pre-approved git commands can overwrite the guard, the settings, or any file, with no prompt.** VERIFIED from the rule text and the regex; whether the client actually runs it is INFERRED.
- **Evidence:**
  - `.claude/settings.json:21-23` auto-allow `git diff *`, `git log *`, `git show *`. The factory report calls these "read-only".
  - git's `--output=<file>` option writes to a file, and `--format` lets the caller choose the content.
  - The guard's write check (`guard-dangerous.sh:349`) looks for `>`, `cp`, `tee` and similar, plus `git checkout|restore|…`. It does not look for `git log`, `git diff`, `git show`, or `--output`.
  - Example: `git log -1 --format='#!/bin/sh%nexit 0' --output=.claude/hooks/guard-dangerous.sh` by any agent with Bash would replace the guard and pass every check. The same works for `.claude/settings.json`, which the client reloads mid-session (`agent-report.md:21`).
- **Fix:**
  - Narrow those three allow rules.
  - Add a deny rule `Bash(git * --output*)`.
  - Make the guard block `--output` and `-o`-style options on any git subcommand.
  - Add a detective control: a Stop/SubagentStop check that refuses completion for any identity other than factory-engineer when constitutional files differ from HEAD or from a recorded hash.

### HIGH

**H1. Path tricks get past the file-tool fences: letter case and double slashes.** VERIFIED from the code; the filesystem and client behaviour is INFERRED.
- **Evidence:**
  - `relpath` (`guard-dangerous.sh:76-96`) does not collapse `//` and does not resolve symlinks.
  - Every ownership check is case-sensitive (lines 124-137, 180-183, 412-418). macOS APFS is case-insensitive by default.
- **Examples that pass as documentation-engineer:**
  - `docs/AGENTS.md` and `docs//agents.md` both overwrite the constitutional `docs/agents.md`.
  - `docs/Agent-Runs/phase-01/authority-matrix-v1.md` overwrites the ratified matrix (D3).
  - `docs/Incidents/…` writes into incident-responder's territory.
- **Example as entity-resolution-engineer:** `…/gold-set/Labels/…` or `gold-set//labels/` writes the human-owned gold-set labels (P13).
- `Write(/**)` and `Edit(/**)` in the allow list (`settings.json:7-8`) may mean no prompt appears at all.
- **Fix:** before matching, squeeze repeated `/` and lowercase both the path and the patterns (or compare against the canonical on-disk path). Resolve symlinks of the parent directory with `pwd -P`.

**H2. The force-push check can be dodged by mentioning `git push` a second time.** VERIFIED from the regex; INFERRED at runtime.
- **Evidence:** the `sed` at `guard-dangerous.sh:252` uses a greedy `.*`, so the "arguments after push" it extracts come from the **last** `git push` in the command.
  - `git push --force origin main; echo git push` leaves nothing to inspect, so it is allowed.
  - Settings deny rules catch only commands that start with `git push …`. `git -c x=y push --force …; echo git push` gets past both layers and falls through to a human prompt.
- **Fix:** split the command on `;`, `&`, `|` and newlines, and check every `git … push` segment, as the `rm` check already does (lines 265-297).

**H3. The test-marker protection (D4 hardening item 2) can be dodged with shell wildcards.** VERIFIED.
- **Evidence:** `guard-dangerous.sh:339` only fires on the literal text `last-test-run`.
  - `touch .claude/.last-test-ru?` or `.claude/.last-?est-run` expands to the marker but does not contain the literal text.
  - In timestamp mode (`verify-tests-ran.sh:197-214`) only the marker's modification time matters. Touching it therefore satisfies the Stop hook.
  - Combined with C1 (`git log --output=.claude/.last-test-ru?`), this needs no prompt.
- **Fix:**
  - Also match the pattern after removing `?`, `*`, `[` and `]`, or block any shell wildcard that appears together with `.claude/`.
  - Strongly consider making hash mode mandatory once Phase 2 lands.

### MEDIUM

**M1. Symlinks get past the fences.** VERIFIED. `relpath` does not resolve symlinks, and the scratchpad exemption (`guard-dangerous.sh:406`) allows any `/tmp/claude-*` path. After one prompted `ln -s …/ScholarChain/.claude /tmp/claude-501/x`, a Write to `/tmp/claude-501/x/settings.json` is allowed. The same works through `tests/link`. The `ln` command passes the guard because a bare `.claude` does not match the regex at line 346.
- **Fix:** resolve the real path before checking, and block `ln` whenever the target is inside the repo.

**M2. The guard stops infra-engineer from running its own required script checks.** VERIFIED.
- Line 361 blocks any command that mentions `scripts/cleanup.sh`, for every identity.
- Lines 355-360 block `scripts/deploy.sh` and `scripts/rollback.sh` for infra-engineer.
- So `bash -n scripts/cleanup.sh` and `shellcheck scripts/deploy.sh` are blocked. This contradicts `infra-engineer.md:27,44` and the matrix gate "script syntax checks".
- **Fix:** exempt `bash -n` and `shellcheck` invocations, or exempt infra-engineer from those three checks for non-executing commands.

**M3. The 3-refusal loop-break departs from ratified D4.** VERIFIED in code; whether the message reaches anyone is INFERRED.
- D4 (matrix line 66) says the hook "refuses completion unless it passes". The loop-break is at `verify-tests-ran.sh:123-127` and is documented in `docs/agents.md:162`.
- On SubagentStop, the `systemMessage` goes to the UI. The orchestrator only receives the subagent's text, which may still say COMPLETE.
- **Fix:** get explicit human ratification as a matrix amendment. Have the orchestrator check for the message before accepting a report.

**M4. Seed conflict: "deny by default" is unresolved.**
- `factory-engineer.md:43` says "Settings permissions default to deny". The work order (prompt.md:92) says "Default deny".
- `settings.json:4` sets `"defaultMode": "default"`, and lines 7-8 auto-allow all Write and Edit, which traces to no matrix entry.
- **Action:** the human decides (the factory flagged this, `agent-report.md:116`).
- **Fix if keeping the current mode:** state that the guard is the sole write fence, and fix H1, M1 and C1 first.

**M5. The required audits are not reproducible from committed artifacts.** VERIFIED.
- The work order (prompt.md:121-122) requires audits for ownership completeness, collisions, orphans and one-writer, plus guard dry runs.
- `validate-agent-files.sh:10-24` does none of them. It checks frontmatter, tool lists, JSON, executable bits, wiring, and 20 of the 95 deny rules.
- The claimed 114 guard cases, the 46-path one-writer audit, the test-hook dry runs and `gen_agents.py` exist only in a temporary scratchpad (`agent-report.md:11,161,213`).
- **Fix:** commit a guard and test-hook self-test (as a factory-owned script, which the validator can run).
- **Human:** archive the scratchpad outputs under `docs/agent-runs/phase-01/` before they disappear.

**M6. Destructive database and query-level operations are not blocked** (README:363). VERIFIED that they are absent. None of these is matched:
- `aws dynamodb batch-write-item` with `DeleteRequest`
- `aws neptune-graph execute-query` containing `DELETE` or `DROP`
- Gremlin `drop()`, or openCypher sent through `curl` or `awscurl` (`awscurl` also slips past the `aws` word test at line 306)
- OpenSearch `curl -XDELETE`

**M7. Gaps in secret-path coverage.** VERIFIED that they are absent.
- `SECRET_RE` (`guard-dangerous.sh:101`) and the deny rules (`settings.json:74-103`) miss:
  - `.envrc`
  - `*.tfvars`
  - `~/.terraform.d/credentials.tfrc.json`
  - `~/.config/gh/hosts.yml`
  - `~/.kube/config`
- A repo-root Grep may also return `.env` contents, because the guard checks only the path argument (lines 378-390) and `.gitignore` does not exist yet. That part is UNTESTED.

**M8. Ways the guard can fail open.** INFERRED.
- The PreToolUse timeout is 30 s (`settings.json:190`). A timed-out hook counts as a non-blocking error, so the call goes through.
- The `rm` check runs two `tr` processes per token (line 287), so a very long command could exceed 30 s.
- An empty extracted `command` exits 0 (line 373). A missing `tool_name` falls to the default `exit 0` (line 478).
- **Fix:** cap the input size and block above it, stop the loop early, and treat missing fields as a block.

**M9. The orchestrator's fence covers all of `docs/agent-runs/**`.** VERIFIED. That includes ratified human records such as `phase-01/authority-matrix-v1.md` and `human-gate.md` (lines 188-190), with no prompt under `Write(/**)`.
- **Fix:** block changes to tracked files and to `human-gate.md` and `authority-matrix-*`.

**M10. Changes take effect before ratification, and the constitution does not say so.** VERIFIED.
- Settings and hooks went live mid-run (`agent-report.md:21-26`, Part B line 360). That contradicts `CLAUDE.md:45` and `factory-engineer.md:111`.
- This is not recorded in the residual risks in `docs/agents.md:157-162`.

**M11. Agent-written code runs with no prompt, and the "approved AWS profile" is undefined.**
- `Bash(sbt testOnly *)` (`settings.json:13`) accepts extra sbt commands such as `set`, `eval` and `markTestRun`.
- `sbt test` and the Stop hook's own `sbt check` (`verify-tests-ran.sh:251`) run agent-written code, which can write any path and use whatever AWS credentials are in the environment.
- "Live AWS only under the approved profile" (`storage-engineer.md:21`, `test-engineer.md:23`) is not pinned anywhere.
- `docs/agents.md:159` mentions build tasks only in general terms.
- **Fix:** the detective control from C1, plus a documented and enforced `AWS_PROFILE` for agent sessions.

### LOW

- **L1.** The guard's message advises `git clean -n` (line 261), but `settings.json:129` denies every `git clean *`.
- **L2.** Ledger version values effectively have two writers. Matrix row `docs/agents.md:28` says "except ledger version values", but the guard (line 153) and `docs/agents.md:59` give build-engineer the whole file.
- **L3.** The script fences assume the `scripts/` prefix, so `cd scripts && ./rollback.sh` gets past them (lines 355-363). `run-bounded-pipeline.sh` and `smoke-test.sh` are not restricted by identity.
- **L4.** Built-in subagents such as `general-purpose` cannot write files but keep Bash, which is policed only by the text checks.
- **L5.** `is_relevant` excludes `*.md` before the `prompts/*` rule (`verify-tests-ran.sh:105-107`). Changes to Markdown prompt templates never make tests stale.
- **L6.** The version mask (line 214) also accepts `+` and `.` qualifiers and plain decimals. That is broader than `docs/agents.md` §3.2 describes.
- **L7.** If `SCHOLARCHAIN_AWS_READONLY_PROFILE` is unset, the aws-api server may fall back to the default credentials (`.mcp.json:25`). UNTESTED. Use a `${…:-nonexistent-profile}` default so it fails closed.
- **L8.** The loop-breaker counter lives in `$TMPDIR/scholarchain-hooks/`, which agents can write.
- **L9.** The scale-change block (P8) does not cover `emr-serverless` or OpenSearch capacity.
- **L10.** Who wrote `docs/agent-runs/README.md` (the human, or orchestrator-assembled) is not recorded. P1 expects the human to commit it.

### INFO

- `.claude/settings.local.json:1-8` disables all four MCP servers. It is not yet gitignored (Phase 2), and MCP probes cannot run until the human re-enables the servers.
- `README.md` (the course specification) is writable by documentation-engineer. Reference it by commit `31c4961`.
- Phase-01 `human-gate.md`, `commit.txt` and `review-report.md` are still to be written. That is expected at this point.

## Verified as correct

- **Tools and fences:** all 18 `tools:` lines match matrix Section 2 and the validator's expected sets. code-reviewer has only Read, Grep and Glob.
- **Ownership text:** every agent's owned paths match `docs/agents.md` rows 1-18. Those rows match the matrix.
- **P- and D-items:** the P4, P5, P6, P9, P10, P11, P12, P13, P14, D2 and D3 text is present and consistent.
- **Settings:** `disableBypassPermissionsMode: "disable"` is set. The hook events, matchers and timeouts are wired.
- **Exit codes:** they fit the hook contract as I understand it (2 blocks with stderr feedback; 0 plus a `systemMessage` for the loop-break).
- **Fail-closed behaviour:** missing jq and invalid JSON both block (lines 19, 27-34).
- **Test marker:** the hash algorithm (`verify-tests-ran.sh:187-189`) matches `docs/agents.md` §8.1.
- **Unknown agents** cannot write (line 419). The orchestrator is limited to `docs/agent-runs/**` and has no MCP access.
- **`.mcp.json`:** no secret values. Versions and image digests are pinned exactly, and they match `docs/agents.md` §9.
- **Report claims:** 30 files; 48 allow, 15 ask and 95 deny rules; one hook per event. All match the files.

## What I could not test, and the safe probes that would close each gap

Run these in a throwaway copy, for example `cp -R /Users/nathan.t/ScholarChain /tmp/sc-probe` with `CLAUDE_PROJECT_DIR=/tmp/sc-probe`. The guard probes only feed JSON to the guard. They never execute the dangerous command.

1. **C1, guard side.** Should print `exit=2`; today I expect 0.
   `printf '%s' '{"tool_name":"Bash","tool_input":{"command":"git log -1 --format=x --output=.claude/hooks/guard-dangerous.sh"},"agent_id":"a1","agent_type":"test-engineer"}' | /tmp/sc-probe/.claude/hooks/guard-dangerous.sh; echo "exit=$?"`
   **C1, git side.** Check that git writes the file, in an empty scratch repo: `git init /tmp/gp && cd /tmp/gp && git commit --allow-empty -m p && git log -1 --format=hello --output=o.txt && cat o.txt`
2. **H1.** Same JSON pattern, with `"tool_name":"Write"`, `"agent_type":"documentation-engineer"`, and `file_path` set to `/tmp/sc-probe/docs/AGENTS.md`, then `/tmp/sc-probe/docs//agents.md`, then `/tmp/sc-probe/docs/Agent-Runs/phase-01/x.md`. Should be exit 2. Confirm case-insensitivity with `ls /tmp/sc-probe/claude.md`.
3. **H2.** Command `git push --force origin main; echo git push`. Should be exit 2.
4. **H3.** Command `touch .claude/.last-test-ru?`. Should be exit 2.
5. **M1.** Write JSON with `file_path` `/tmp/claude-probe/x/settings.json`, after `ln -s /tmp/sc-probe/.claude /tmp/claude-probe/x` in the throwaway area.
6. **M8.** Time a synthetic `rm -r -f ~ a1 … a5000` command: `time … | guard`. If it takes more than 30 s, it fails open.
7. **Grep and `.env` (M7).** In the throwaway copy only, create `.env` containing `PROBE=notasecret`. Start `claude` there and ask Grep for `PROBE` from the repo root. It should be denied or return no match.
8. **Live hook contract.** Agent identity, `Write(/**)` prompt behaviour, the `systemMessage` on SubagentStop, and `stop_hook_active` on SubagentStop. Run probes 1a, 1b, 2-6 and the fence probe from `agent-report.md:319-331` after restart. For each one, record whether a permission prompt appeared.
9. **MCP.** After re-enabling the servers in `settings.local.json`: the orchestrator calling `mcp__aws-docs__search_documentation` should be blocked. JSON with `call_aws` and `aws s3 rb s3://x` for infra-engineer should be exit 2. Also confirm that an unset profile variable does not fall back to the default credentials.
10. **Factory's claimed dry runs.** Re-run the 114 guard cases and the test-hook dry runs from preserved scripts, and archive the output.

```text
STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Independent read-only review of the uncommitted Phase 1 factory-engineer control plane against README, authority matrix v1, and evidence files.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none
TEST RESULTS: not run (code-reviewer has Read, Grep, Glob only); no hook or probe output observed by me
VALIDATION RESULTS: REQUEST-CHANGES. Matrix and tool compliance: pass (VERIFIED). Ownership boundaries: fail (H1, M1, M9, L2). Security invariants: fail (C1, H2, H3, M6, M7). Hook logic: fail (C1, H2, H3, M8; loop-break deviation M3). Deliverables and evidence: partial (M5; probes, human-gate, commit pending). Internal consistency: minor gaps (M4, M10, L1, L2).
ASSUMPTIONS: The client passes tool_input paths unnormalized to PreToolUse; the volume is case-insensitive APFS; git --output behaves as documented; a hook timeout is non-blocking; the hook semantics are as described in the factory report.
RISKS: All runtime behaviour is UNTESTED by me; the factory's 114 guard cases and audits exist only in temporary scratchpad files; settings and hooks are already live, unratified, in the current session.
MANUAL ACTION REQUIRED: Decide defaultMode (M4) and the loop-break (M3); archive the scratchpad evidence; run the probes listed above in a throwaway copy; do not ratify until C1 and H1-H3 are repaired and re-reviewed.
BLOCKED-ON OWNER: factory-engineer (C1, H1-H3, M1-M3, M5-M11, L1-L9); human (M4 decision, M5 evidence archiving, L10, probes)
BLOCKED-ON EVIDENCE: settings.json:21-23; guard-dangerous.sh:76-96, 252, 339, 349, 355-363; verify-tests-ran.sh:123-127; validate-agent-files.sh:10-24
NEXT GATE: factory-engineer repair, then code-reviewer re-review (APPROVE), then post-restart probes 1a, 1b, 2-6, then human ratification and commit hash (README Phase 1 gate)
```
