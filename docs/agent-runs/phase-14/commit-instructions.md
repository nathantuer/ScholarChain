# Phase 14 commit: commands for the human (supersedes x-prime-commit-draft.md)

Under H14-21 there is no deployment, so this is an ordinary phase commit and no deployment clone is
needed. Git is human-only, and the message carries no AI trailers (CLAUDE.md rule 10). Run from
`~/ScholarChain`.

## 1. Pre-checks (read-only)

```sh
cd ~/ScholarChain
git rev-parse HEAD                 # expect 985e03ca867842c0152436ea7ac64e7b302a5c64
git status --porcelain=v1          # expect exactly the 15 entries below
```

The expected `git status`:
- 8 modified:
  - `infra/terraform/README.md`
  - `modules/storage/STORAGE.md`
  - `modules/storage/src/main/scala/scholarchain/storage/cli/StorageLoadMain.scala`
  - `modules/storage/src/main/scala/scholarchain/storage/runtime/LiveGraphRun.scala`
  - `modules/storage/src/test/scala/scholarchain/storage/cli/StorageLoadMainSuite.scala`
  - `scripts/deploy.sh`
  - `scripts/lib/common.sh`
  - `tests/src/test/scala/scholarchain/tests/infra/GuardedScriptsStaticSuite.scala`
- 7 untracked:
  - `docs/agent-runs/phase-14/`
  - `docs/autograder-repair-backlog.md` (**do not add**; kept untracked by decision)
  - `modules/storage/src/main/scala/scholarchain/storage/runtime/GraphRunActivation.scala`
  - `modules/storage/src/test/scala/scholarchain/storage/fixtures/ActivationFixtures.scala`
  - `modules/storage/src/test/scala/scholarchain/storage/parquet/LocalPhase6ParquetSuite.scala`
  - `modules/storage/src/test/scala/scholarchain/storage/runtime/GraphRunActivationSuite.scala`
  - `tests/src/test/scala/scholarchain/tests/infra/ApprovalTreeCheckSuite.scala`

If any Scala, test or script file differs from this list, full check 2 (inputs `d3779240…`) no
longer covers the commit. Stop and tell the orchestrator.

## 2. Stage explicit paths only

```sh
git add -- \
  infra/terraform/README.md \
  scripts/deploy.sh scripts/lib/common.sh \
  modules/storage/STORAGE.md \
  modules/storage/src/main/scala/scholarchain/storage/cli/StorageLoadMain.scala \
  modules/storage/src/main/scala/scholarchain/storage/runtime/LiveGraphRun.scala \
  modules/storage/src/main/scala/scholarchain/storage/runtime/GraphRunActivation.scala \
  modules/storage/src/test/scala/scholarchain/storage/cli/StorageLoadMainSuite.scala \
  modules/storage/src/test/scala/scholarchain/storage/fixtures/ActivationFixtures.scala \
  modules/storage/src/test/scala/scholarchain/storage/parquet/LocalPhase6ParquetSuite.scala \
  modules/storage/src/test/scala/scholarchain/storage/runtime/GraphRunActivationSuite.scala \
  tests/src/test/scala/scholarchain/tests/infra/GuardedScriptsStaticSuite.scala \
  tests/src/test/scala/scholarchain/tests/infra/ApprovalTreeCheckSuite.scala \
  docs/agent-runs/phase-14
git status --porcelain=v1        # expect only: ?? docs/autograder-repair-backlog.md
git diff --cached --stat | tail -1
git diff --cached --name-only | wc -l
```

The expected staged set is the 8 modified files, the 6 new source and test files, and every file
under `docs/agent-runs/phase-14/`. The number of Phase 14 documents grows as work continues. Check that the staged count equals
`13 + $(find docs/agent-runs/phase-14 -type f | wc -l)`. That is 8 modified plus 5 new
non-documentation files; an earlier "14" was a miscount.

**Under H14-22 this is "commit A":** the accepted repairs and their evidence. It is not the
deployment commit. The deployment commit B follows the mi2 repair (live-deployment-plan.md).
The closure files written for H14-21 stay as historical records.

## 3. Staged security checks (read-only; each should print nothing)

```sh
git diff --cached --name-only | grep -Ei '(^|/)\.env|tfstate|tfvars$|\.pem$|\.key$|credentials|secrets/' 
git diff --cached -U0 | grep -E '^\+' | grep -E 'AKIA[0-9A-Z]{16}|ASIA[0-9A-Z]{16}|aws_secret_access_key|BEGIN [A-Z ]*PRIVATE KEY|sk-ant-|xox[bp]-'
git diff --cached -U0 | grep -E '^\+' | grep -Eo '\b[0-9]{12}\b' | sort -u
git diff --cached -U0 | grep -E '^\+' | grep -Eo '[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[a-z]{2,}' | sort -u
git diff --cached -U0 | grep -E '^\+' | grep -Ei 'arn:aws:[a-z0-9-]+:[a-z0-9-]*:[0-9]{12}'
```

- The third check (12-digit numbers) and the fourth (email addresses) can produce harmless matches,
  such as fixture values or `noreply` addresses. Review every match by eye.
- The checks are targeted, not exhaustive.
- The staged evidence mentions the role name `AccountFullAccessRole` (decision register H14-2). That
  is a role name, not a credential. Remove it if you consider it sensitive.
- Check that no AI trailer is staged in any file you intend as a message:
  `git diff --cached | grep -ci 'co-authored-by'`. Expect 0, or only quoted rule text.

## 4. Commit (suggested message, README commit form, no trailers)

```sh
git commit -F - <<'MSG'
phase-14 storage-engineer, infra-engineer, test-engineer: activation CLI and deploy approval repair

Phase 14 repairs accepted locally (H14-20). Live deployment not yet performed;
bounded attempt in preparation (H14-22, supersedes H14-21, which is kept as a record).

- storage-engineer: StorageLoadMain activate subcommand (GraphRunActivation) with
  fail-closed run confirmation; positive and negative tests; gated local Phase 6
  Parquet check; STORAGE.md corrections
- infra-engineer: deploy accepts exactly one untracked approval file; whole-string
  validation of approval path, plan checksum, Git SHA and environment (newline bypass
  M1 fixed); approval binding rechecked after the build; README 15.3 and 15.5
- test-engineer: ApprovalTreeCheckSuite in real git repositories; updated static pins
- docs/agent-runs/phase-14: prompts, decisions H14-1..H14-21, work orders, reports,
  reviews R-P14-1 (REQUEST-CHANGES) and R-P14-2 (APPROVE, conditional, met), full
  check 1 (failed) and full check 2 (EXIT=0, 4537 tests, inputs d3779240), closure

Open and disclosed: ER v2 regeneration (ER14-1 failed; repair not started), live
deployment, semantic retrieval and synthesis, elasticity; R-P14-2 mi1-mi4, nt1-nt4;
m5. The live smoke test must not be run with real credentials while mi2 is open.
MSG
```

## 5. After the commit (read-only, then push at your choice)

```sh
git rev-parse HEAD
git show --stat --format='%H%n%an%n%s' HEAD | tail -3
git log -1 --format=%B | grep -ci 'co-authored-by'   # expect 0
git status --porcelain=v1                               # expect only the backlog
git push origin main                                    # human only; private repository
```

Report the SHA to the orchestrator. It will write commit.txt read-only. Like Phase 13, commit.txt is
not part of the commit.
