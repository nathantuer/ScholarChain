# Closeout review (code-reviewer, dispatch 25), verbatim except for formatting

Scope: the factory-engineer changes from dispatch 24 (`.claude/hooks/guard-dangerous.sh`, `.claude/hooks/guard-selftest.sh`, `docs/agents.md`) against `158b4a6`.

```text
STATUS: COMPLETE
OWNER: code-reviewer
VERDICT: APPROVE. There are no BLOCKING or MEDIUM findings. There are 4 LOW and 4 NIT findings below. All of them belong to factory-engineer and none blocks ratification.

(a) Check-ignore exemption: it holds on every vector checked.
- LC_ALL=C tr set plus the sentinel. Tab, CR, newline and every non-ASCII byte are left over, so the command is disqualified.
- `-` comes last in the set, so it is literal.
- No allowed character is special to bash: no second command, redirection, substitution, glob, brace or tilde expansion, history expansion, comment, or assignment prefix.
- The command is split on spaces only.
- The backslash-newline join runs before the check, and the same raw text feeds every check.
- An exact, case-sensitive `git check-ignore` prefix is required.
- Option matching is exact. `--stdin`, abbreviations, `-z` and bundled options all disqualify.
- Pathspec magic needs `:` or `(`, and both are disallowed.
- `ci_names_only` gates only the secret check. The env and secret-variable, marker, constitutional, script, push and other rules still run.
- Bash source only. aws-api MCP and Read/Grep/Glob are unchanged.
- No allow rule matches, so the command still prompts.
- Residual: `-v` prints one ignore-pattern line (documented).
(b) The backtick change is correct and closes a real gap (G15, G38 and G39 fail on the baseline). It introduces one new over-block (LOW-2).
(c) The self-test cases test what they claim, including the @NL@ and G35 backslash-newline handling. Expected decisions G40-G45 and G50-G55 were traced through the code.
(d) The documentation is accurate against the code and the evidence, apart from LOW-1, NIT-2 and NIT-3. The client cap matches Phase 1 human-gate:50. SubagentStop matches carryover-checks.md:31-42, single-trial caveat included. §8.2 meets 18(c).
(e) Ownership is respected: only factory-engineer paths changed. .claude/settings.json is not modified.

Findings (owner: factory-engineer):
- LOW-1 provenance: docs/agents.md:170 states as fact that the B4 block came from `cd <dir> && stat …`. The evidence (agent-report.md:37) records only the bare stat. This is an inference and should be labelled as one. closeout-factory-01.md:37 has the same issue.
- LOW-2 undocumented new over-block: Markdown-quoted `.env`, `.env.local` or `secrets/` in Bash or aws-api text (for example a grep or a commit message) is now blocked. This is not documented in §8 or in the privilege delta. Workaround: the Grep tool.
- LOW-3 test gaps: no cases for a tab, CR or non-ASCII byte inside a plain check-ignore, or for the allowed `-- -x.pem` and `+` path forms.
- LOW-4: the self-test, validator and sbt results were not observed by the reviewer (no Bash). Run them again after ratification and the restart.
- NIT-1: guard-selftest.sh:378 labels G50-G56 "marker and constitutional"; G56 is the B8 push-scan block.
- NIT-2: docs/agents.md:169 "Other unquoted `*` words": basename matches count whether the word is quoted or not (guard-dangerous.sh:325-326).
- NIT-3: §1 (docs/agents.md:11) says "every COMPLETE"; §8.2 item 2 limits the rule to work that touches §8.1-relevant files. Align the scope.
- NIT-4: hardcoded /private/tmp/claude-501/… in non-executed cases. Cosmetic.
- Pre-existing, out of scope: `.e``nv` and `.e$()nv` split the secret keyword (covered by the "no substitution expansion" residual). docs/agents.md:177 still calls `!` handling "unverified", although Phase 1 row 16 verified it.

MANUAL ACTION REQUIRED: the human ratifies or rejects the three files and restarts. After the restart, run guard-selftest.sh (both shells), validate-agent-files.sh and `sbt -batch check`. Accept or reject the `-v` residual.
NEXT GATE: human constitutional ratification, restart, then the Phase 2 human gate.
```
