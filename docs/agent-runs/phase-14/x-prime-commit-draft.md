# SUPERSEDED by commit-instructions.md (H14-21: no deployment, so no X′ deployment clone). Kept as a record.

# Draft for the human: proposed deployment commit X′ (no AI trailers, CLAUDE.md rule 10)

Prepared by the orchestrator after full check 2 (EXIT=0, inputs `d3779240…`) and R-P14-2 (APPROVE,
conditional). The orchestrator runs no Git mutation. Every command below is for the human.

## 0. Before committing

```sh
cd ~/ScholarChain
/usr/local/bin/bash -n scripts/deploy.sh; echo "EXIT=$?"      # R-P14-2 condition (b); expect EXIT=0
/usr/local/bin/bash -n scripts/lib/common.sh; echo "EXIT=$?"  # expect EXIT=0
git status --porcelain=v1                                      # expect the 15 entries in full-check-2.md
```

If anything relevant (Scala, tests, scripts) changes after 10:06 CST, full check 2 no longer covers it.

## 1. Stage exactly these paths (do NOT add docs/autograder-repair-backlog.md)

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
git status --porcelain=v1   # expect only: ?? docs/autograder-repair-backlog.md
git diff --cached --stat
```

`docs/agent-runs/phase-14` is committed so that the fresh deployment clone is clean apart from the
future approval file (H14-8: nothing hidden). The deployment approval itself is written **after**
X′ exists, because it must name X′'s SHA and the runtime plan checksum.

## 2. Commit message (suggested)

```text
Phase 14: graph activation CLI and deploy approval-binding repair

- storage: StorageLoadMain activate subcommand (GraphRunActivation), fail-closed run
  confirmation, registry invariants kept; positive and negative tests; gated local
  Phase 6 Parquet check
- scripts: deploy accepts exactly one untracked approval file (sc_tree_check), whole-string
  validation of approval path, plan checksum, Git SHA and environment (newline bypass
  fixed), approval binding rechecked after the build; README 15.3 and 15.5 updated
- tests: ApprovalTreeCheckSuite (real git repositories) and updated static pins
- docs/agent-runs/phase-14: decisions H14-1..H14-19, work orders, reports, reviews
  R-P14-1 and R-P14-2, full checks 1 (failed) and 2 (passed, inputs d3779240)

Open, disclosed: ER v2 repair not done (ER14-1 failure); R-P14-2 mi1-mi4 and nits;
m5 gated-suite assertions.
```

## 3. After committing

```sh
git rev-parse HEAD        # this is X′; report it to the orchestrator
git status --porcelain=v1 # expect only: ?? docs/autograder-repair-backlog.md
# push when you choose (private repository); the deployment clone below can clone locally instead
git clone --no-local ~/ScholarChain ~/ScholarChain-deploy-<first 12 of X′>
git -C ~/ScholarChain-deploy-<first 12 of X′> status --porcelain=v1   # expect empty
```

Packaging in the clone (`scripts/package.sh`) and everything AWS stay separate gates (G2(b), plans).
