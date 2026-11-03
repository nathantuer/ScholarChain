# Phase 1 code review, round 3: final review of repair round 4 (preserved verbatim)

- Reviewer: code-reviewer subagent (read-only: Read, Grep, Glob), fresh context
- Date: 2026-11-02
- Target: working tree after `repair-04.md` (uncommitted, on top of HEAD `abdd256`)
- Assembled by: orchestrator, from the code-reviewer's final report. The text below is reproduced unchanged.
- This review does not constitute human ratification. No human approval is implied.

---

## Phase 1 round-4 review: verdict APPROVE

All five mandatory fixes are satisfied and I found no regressions. Two low findings and one informational note, none blocking. M4 precedence is still an open gate.

**Per-fix results**

| Fix | Result | Evidence |
|---|---|---|
| (i) `bash -n` allow narrowed | SATISFIED | VERIFIED (code) / INFERRED (bash semantics, reported output) |
| (ii) non-ASCII write-path block | SATISFIED | VERIFIED |
| HIGH-1 backslash-newline join | SATISFIED | VERIFIED |
| MED-5 missing-marker refusal | SATISFIED | VERIFIED |
| HIGH-4 internal errors refuse | SATISFIED (one low gap, below) | VERIFIED |
| HIGH-2 force-via-xargs claim | SOUND | VERIFIED |

**(i) narrowed `bash -n` allow rules.**
- `.claude/settings.json:56-57` now contains only `Bash(bash -n .claude/hooks/*)` and `Bash(bash -n scripts/*)`. The diff (`70-round4-only.patch:367-370`) removes `Bash(bash -n *)`.
- In both rules the word after `-n` must start with `.claude/hooks/` or `scripts/`, so it is never an option. In bash, the first non-option argument is the script name, and every word after it is a positional parameter. So `+n`, `+o noexec`, `-c`, and `-i` written after the path cannot turn execution back on.
- `30-bashn-inert.txt:2-11` and `:16-25` show every admitted form with `executed=no` under bash 5.3 and 3.2. The controls at `:13-14` show the old pattern did execute code.
- Selftest case S01 checks the rule set exactly (`guard-selftest.sh` round-4 block; `83-*:215` ok, and it fails against `pre/`, `42-*:218`).
- Whether the permission matcher also prompts for command substitution inside these rules is a runtime question (see "Could not verify").

**(ii) non-ASCII write paths.**
- `guard-dangerous.sh:681-683` blocks any canonical repository-relative path (`REL`) that has a byte outside 0x00-0x7F (`LC_ALL=C tr -d '\000-\177'`).
- It runs for every identity, including factory-engineer. It comes after the outside-repo and scratchpad handling (`:668-676`) and before the protected-path, gold-set, and ownership checks (`:685-711`).
- It covers Write, Edit, MultiEdit, and NotebookEdit (`:654-656`).
- `60-*:50-55` shows every alias fixture going from exit 0 to exit 2. The ASCII controls (`:57-60`) are unchanged, and U01 passes (`83-*:4`; fails against `pre/`, `42-*:6`).
- Basis: README:387, D3, P13.

**HIGH-1 line-continuation join.**
- `guard-dangerous.sh:408-409` deletes every backslash-newline pair from `raw` at the top of `check_command_text`. Everything else is derived from that joined text: the lowercased `n` (`:412`), the quote-stripped `sq` (`:413`), the segment splitting, `git_push_scan "$t"` (`:461`), `is_secret_path` (`:585`), the marker check (`:594`), and the constitutional heuristic (`:601`).
- `check_command_text` is the only text policy for both Bash (`:631-634`) and aws-api MCP input (`:751`). The length check at `:633` happens before the join and does not depend on it.
- Joining inside single quotes can only cause over-blocking.
- `60-*:33-36`: the push, force, terraform, and marker fixtures all go from exit 0 to exit 2. The multi-line controls still allow (`:47-48`, `85-*:4,10`).
- Basis: README:381-382, floors 5 and 7, D4 hardening 2.

**MED-5 missing marker.**
- With no marker, `verify-tests-ran.sh:286-296` merges the `git status` candidates with `git ls-files -co`, run without `--exclude-standard` (`:238-252`, `:290`). Tracked, untracked, ignored, and excluded files therefore all count.
- If any relevant file exists, the hook marks the tests stale. With no `build.sbt` it refuses and names `sbt check` (`:328-335`, D4(c)). With a build it runs the bounded `sbt -batch check` (840 s) and refuses unless it passes (`:340-389`, D4(b)).
- The pre-repair code allowed when the change list was empty, even with no marker (`pre/verify-tests-ran.sh:227` came before `:229`).
- `50-*:28-32`: the committed, stashed, and excluded cases go from exit 0 to exit 2, and the build case runs sbt once (exit 2 on failure, exit 0 on pass).
- **No Phase 1 deadlock.** I searched the repository for relevant files (`*.sbt`, `.scalafmt.conf`, `project/`, `modules/`, `tests/`, `datasets/`, `prompts/`, and `**/*.{scala,sc,java,sbt}`) and found none. `is_relevant` (`:132-142`) drops `.claude/*`, `docs/*`, `.git/*`, and Markdown, so the hook allows at `:293-295`. The reported mirror run agrees (`50-*:34-35`, exit 0 with 0 sbt calls) and so does T-P1 (`83-*:219`).

**HIGH-4 internal errors.**
- `internal_error` (`:99-102`) always exits 2. The EXIT trap (`:66`) turns any status other than 0 or 2 into 2.
- Each listed failure goes through `internal_error`:
  - unusable state directory: `:105-107`
  - `mktemp` failure: `new_tmp` at `:126-130`, called at `:199`, `:241`, `:267`
  - `git status` failure: `:200-203`
  - `git ls-files` failure: `:242-245`
  - hashing failure: `:270-273`, `:277`, plus the sha256 format check at `:279`
  - unreadable file time: `:304`, `:308`
- These calls run in the main shell, not inside `$(...)`, so `internal_error` really ends the hook.
- `allow` is reached only from the case (a) branches (`:294`, `:299`, `:319`) or after `sbt check` passes (`:389`).
- `50-*:21-27`: all seven failure cases go from exit 0 to exit 2. T-H4 passes (`83-*:218`).

**HIGH-2 force via xargs.** The claim holds.
- `echo --force | xargs git push origin main` splits on `|` into segments.
- The force check (`force_re`, `:444`, `:452`) does not fire, because the flag sits in the `echo` segment.
- `git_push_scan` does fire on the `xargs git push origin main` segment: `git` sets state 1 (`:380`), then `push` matches at `:365`, and the command is blocked at `:461-462` with the generic "invokes git push" message.
- `20-high2-verify-pre.txt:1-4` and `60-*:38-39` show exit 2 for both forms, before and after the repair, for both the orchestrator and test-engineer.
- docs/agents.md §8 describes this accurately: the force flag is blocked "because `git push` is visible".

**Regression check: none found.**
- The round-4 diff (`70-round4-only.patch`) only adds code in `guard-dangerous.sh`. The only removals there are comment lines (`:7-8`, `:35`), replaced with corrected wording. No existing check was weakened.
- In `verify-tests-ran.sh`, the missing-marker test moved into its own branch that runs before the "nothing changed, allow" step. That is stricter than before. The timestamp branch and the hash algorithm (`<sha256>  <path>` lines, sorted with `LC_ALL=C`, `--exclude-standard`) are equivalent to the pre-repair versions.
- Deny and ask lists are unchanged; the allow list changed only by the 1→2 bash -n replacement.
- The selftest passes 216/216 under bash 5.3 and 3.2 (`83-*:220`, `84-*:220`). Against `pre/`, exactly the five new cases fail and the T-P1 control passes (`42-*:223`).
- The validator reports 0 failures and 2 notes (`82-*:60`).

**Findings (none blocking; owner factory-engineer for both lows)**
- **LOW-1, `verify-tests-ran.sh:227`.** When the hook is not in a git work tree, it lists files with `find ... 2>/dev/null` and never checks find's exit status. Relevant files in an unreadable directory would be skipped silently. This fallback predates round 4 and is reachable only when `git rev-parse` fails. It is not in the HIGH-4 list at `:58-61`.
- **LOW-2, `guard-dangerous.sh:681`.** If `tr` itself failed, the non-ASCII test would treat the path as ASCII. The remaining protected-path and ownership checks still apply, so this is not an allow by itself.
- **INFO.** HIGH-2 force-via-xargs is blocked by the generic push path, not the force-specific one, so the message does not mention force. The block still holds.

**Open gate.** M4 precedence is BLOCKED-ON the post-restart probe P2, by the human's decision. It does not withhold this approval.

**Could not verify (each with the probe that closes it)**
1. Whether Claude Code still prompts when one of the narrowed `bash -n` rules is combined with command substitution or a redirect, for example `bash -n .claude/hooks/x.sh $(echo hi)`. Closes with a post-restart safe probe: propose that command and confirm a permission prompt appears (decline it).
2. That the restarted session actually runs the round-4 hooks. Closes with README probes 3 and 5 (`final-report.md` §10).
3. That the installed files match the reported sha256 values. I cannot hash files. I read the installed files directly, and their content matches `70-round4-only.patch`. The orchestrator re-checks the hashes (`repair-04.md:11-19`).
4. M4 precedence: probe P2.
5. The hash-mode hashing-failure branch was checked by reading the code only (`repair-04.md:31`). Closes in Phase 2 once `markTestRun` writes v1 markers.

```text
STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 1 code-review gate; independent read-only final review of repair round 4 (fixes (i), (ii), HIGH-1, MED-5, HIGH-4; HIGH-2 verification; regression check).
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none (Read, Grep, Glob only)
TEST RESULTS: not run (code-reviewer cannot run tests). Reported: guard-selftest.sh 216 passed, 0 failed, 0 skipped under bash 5.3 (docs/agent-runs/phase-01/repair-04-evidence/evidence/83-selftest-installed-bash5.txt:220) and bash 3.2 (84-selftest-installed-bash32.txt:220); against pre/: 211 passed, 5 failed (42-selftest-newcases-vs-pre.txt:223); validate-agent-files.sh 0 failures, 2 notes (82-validate-installed.txt:60).
VALIDATION RESULTS: APPROVE (round 4). (i) SATISFIED [VERIFIED code settings.json:56-57; INFERRED bash semantics plus 30-bashn-inert.txt]. (ii) SATISFIED [VERIFIED guard-dangerous.sh:681-683; 60-*:50-55]. HIGH-1 SATISFIED [VERIFIED guard-dangerous.sh:408-409, :631-634, :751; 60-*:33-36]. MED-5 SATISFIED [VERIFIED verify-tests-ran.sh:238-252, :286-296, :328-389; 50-*:28-32]; Phase 1 no-deadlock VERIFIED (no relevant files found by Glob; is_relevant :132-142; allow :293-295). HIGH-4 SATISFIED [VERIFIED :66, :99-107, :126-130, :199-203, :242-245, :270-279, :304, :308; 50-*:21-27], with LOW-1. HIGH-2 claim SOUND [VERIFIED guard-dangerous.sh:365, :380, :461-462; 20-*:1-4]. Regression: none found (70-round4-only.patch; pre/). Findings: LOW-1 verify-tests-ran.sh:227 (factory-engineer); LOW-2 guard-dangerous.sh:681 (factory-engineer); INFO HIGH-2 is blocked via the generic push path.
ASSUMPTIONS: The installed files I read are the ones the evidence was produced against (content matches the round-4 patch; hashes not computed by me). Claude Code permission-matcher behavior for compound commands, substitution, and redirection is outside what I can verify by reading. Evidence outputs are as reported by factory-engineer and re-verified by the orchestrator.
RISKS: LOW-1 and LOW-2 above. The runtime permission-matcher behavior for the narrowed bash -n rules is unverified. Accepted residuals (HIGH-3, plain push through xargs, MED-6, hard links, .git/hooks, remote-https/annex, repo-root anchoring, timestamp-marker residual) are not reopened; none was found to violate a mandatory README or matrix item. Round 4 is not ratified or committed.
MANUAL ACTION REQUIRED: Human ratification decision and acceptance of residuals (final-report.md §9, human-gate.md); commit; restart; run probes 1a/1b and 2-6, plus P2 for M4; record results and the commit hash under docs/agent-runs/phase-01/.
BLOCKED-ON OWNER: none for round 4. M4 precedence: human (post-restart probe P2).
BLOCKED-ON EVIDENCE: none for round 4. M4: repair-04.md:42.
NEXT GATE: Phase 1 human gate (README:975-984): constitutional ratification, probes pass after restart (including P2 for M4), ratification statement and commit hash recorded, restart before Phase 2.
```
