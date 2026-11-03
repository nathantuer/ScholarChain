# Phase 1 — Tool-version record

> **Evidence status: DRAFT, assembled by the orchestrator, not yet reviewed by the human architect.**
>
> - Required by README "Agent submission and reproducibility requirements" (version record) and deliverable D02.
> - Collected on 2026-11-01 on the human architect's workstation.
> - **AGENT-REPORTED:** factory-engineer collected these versions during its Phase 1 run (`agent-report.md`, Part A, item C).
> - **INDEPENDENTLY VERIFIED:** the orchestrator then re-ran each command itself, read-only, in the same session. Every value matched the agent's report. The "Verified" column below shows the orchestrator's own observed output.
> - "Model configuration" was reported by the agent only. The orchestrator did not re-check it, apart from its own model ID, which comes from its system context.

| Tool | Command | Agent-reported | Verified by orchestrator |
|---|---|---|---|
| Claude Code client | `claude --version` | 2.1.316 (Claude Code) | `2.1.316 (Claude Code)` |
| Model configuration | inspect `~/.claude/settings.json`, env | No `model` key in `~/.claude/settings.json`; `ANTHROPIC_MODEL` unset; `CLAUDE_CODE_SUBAGENT_MODEL` unset; factory-engineer ran as `claude-opus-5-5` | Not re-checked. Orchestrator session model: `claude-opus-5-5` |
| Java | `java -version` | openjdk 17.0.17 2025-10-21 (Temurin-17.0.17+10) | `openjdk version "17.0.17" 2025-10-21`; `OpenJDK Runtime Environment Temurin-17.0.17+10 (build 17.0.17+10)` |
| sbt (launcher script) | `sbt --script-version` | 2.0.11 | `2.0.11` |
| Scala CLI | `scala -version` | not installed | `command not found: scala` |
| scalafmt | `scalafmt --version` | not installed | `command not found: scalafmt` |
| Terraform | `terraform version` | v1.17.0 on darwin_amd64 (1.17.1 available) | `Terraform v1.17.0` / `on darwin_amd64` |
| AWS CLI | `aws --version` | aws-cli/2.38.4 Python/3.14.6 Darwin/25.6.0 exe/x86_64 | `aws-cli/2.38.4 Python/3.14.6 Darwin/25.6.0 exe/x86_64` |
| Node.js | `node --version` | v23.7.0 | `v23.7.0` |
| npm | `npm --version` | 10.9.2 | `10.9.2` |
| Python | `python3 --version` | Python 3.13.5 (pip 25.1, /opt/anaconda3) | `Python 3.13.5` (pip not re-checked) |
| jq | `jq --version` | jq-1.7.1 | `jq-1.7.1` |
| shellcheck | `shellcheck --version` | not installed | `command not found: shellcheck` |
| Git | `git --version` | 2.50.1 (Apple Git-155) | `git version 2.50.1 (Apple Git-155)` |
| Bash (PATH) | `bash --version` | GNU bash 5.3.20(1)-release | `GNU bash, version 5.3.20(1)-release (x86_64-apple-darwin25.6.0)` |
| Bash (system) | `/bin/bash --version` | 3.2.57(1)-release | `GNU bash, version 3.2.57(1)-release (x86_64-apple-darwin25)` |
| Docker | `docker --version` | not installed | `command not found: docker` |
| uv / uvx | `uv --version`, `uvx --version` | not installed | `command not found` (both) |
| coursier (`cs`) | `cs --version` | not installed | Not re-checked |
| `timeout` | — | not installed (macOS) | Not re-checked |
| OS | `sw_vers`; `uname -a` | macOS 26.6.2 (25G83); Darwin 25.6.0 x86_64 | `macOS 26.6.2 (25G83)`; `Darwin 25.6.0 ... RELEASE_X86_64 x86_64` (hostname omitted) |

## Implications for replay

- **MCP servers cannot start yet.** `github` and `terraform` need Docker; `aws-api` and `aws-docs` need `uv`/`uvx`. None is installed.
- **`shellcheck` is absent.** Hook validation used `bash -n` only.
- **No Scala build tooling beyond the sbt launcher.** The Scala version will be pinned by the Phase 2 build, not by a system `scala`.
- **Two bash versions are present.** The hooks were reported tested on both: 5.3 (PATH) and 3.2 (`/bin/bash`).
