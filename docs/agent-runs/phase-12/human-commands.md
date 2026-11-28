# Phase 12: commands for the human (H12-E3 item 6)

The guard lets no agent (and not the orchestrator) run `scripts/deploy.sh`, `scripts/cleanup.sh`, or
(except deploy-engineer and incident-responder) `scripts/rollback.sh`, including `bash -n`. These
commands are for the human to run in their own terminal, from the repository root. None of them calls
AWS, Terraform or the network: `bash -n` only parses, `--help` only prints the script's comment block.
Running them through the Claude Code `!` prefix may pass through the guard hook (unverified, docs/agents.md
§8 residual risks), so use a separate terminal.

## 1. Check the bash version (the scripts need bash 4 or later; macOS `/bin/bash` is 3.2)

```sh
cd ~/ScholarChain
command -v bash
bash --version | head -n 1
```

If the first line is `/bin/bash` or the version is 3.x, use the newer bash explicitly (on this machine
the test run found `/usr/local/bin/bash`, version 5.3):

```sh
BASH4=/usr/local/bin/bash
"$BASH4" --version | head -n 1
```

## 2. Make the six Phase 12 scripts executable

```sh
chmod +x scripts/plan.sh scripts/deploy.sh scripts/rollback.sh scripts/smoke-test.sh \
  scripts/run-bounded-pipeline.sh scripts/cleanup.sh
ls -l scripts/*.sh
```

Expected: `-rwxr-xr-x` on all ten `scripts/*.sh` files (the four Phase 6 `emr-*.sh` already are).

## 3. Syntax-check the three restricted scripts (parse only, nothing runs)

```sh
for f in scripts/deploy.sh scripts/rollback.sh scripts/cleanup.sh scripts/lib/common.sh; do
  if "${BASH4:-bash}" -n "$f"; then echo "SYNTAX-OK $f"; else echo "SYNTAX-FAIL $f exit=$?"; fi
done
```

Expected: four `SYNTAX-OK` lines. Please paste the output back; any `SYNTAX-FAIL` goes to infra-engineer.

## 4. Optional: help text of the restricted scripts (prints text only)

`--help` is parsed before any other step in each script; `scripts/lib/common.sh` only checks the bash
version, creates a private temporary directory and sets exit traps before that.

```sh
"${BASH4:-bash}" scripts/deploy.sh --help | head -n 20
"${BASH4:-bash}" scripts/rollback.sh --help | head -n 20
"${BASH4:-bash}" scripts/cleanup.sh --help | head -n 20
```

Do not run any of these three scripts with other arguments: `deploy.sh` and `rollback.sh` act on ECS,
and `cleanup.sh` without `--help` starts its human-only listing, which calls Terraform and AWS.
