# Phase 7 staging manifest (for the human's Git checkpoint)

Prepared by the orchestrator on 2026-11-23 from read-only Git commands:
`git diff --name-status`, `git ls-files -o --exclude-standard`, and `git status --short --ignored`
on the new Terraform roots. No agent staged, committed or pushed anything.

**Totals: 171 paths.** 3 modified tracked files, 2 intentional deletions, and 166 new files
(including this manifest).

## 1. Modified tracked files (3)

| File | Change | Owner / order |
|---|---|---|
| `build.sbt` | storage project: AWS SDK v2 clients (s3, dynamodb, s3vectors, neptunedata, apache-client); parquet-hadoop and the shaded Hadoop 3.4.2 jars in `Optional` scope | build-engineer, B7 |
| `project/Versions.scala` | ledger entries `awsSdkV2 = "2.46.8"`, `parquet = "1.16.0"` | build-engineer, B7 |
| `infra/terraform/README.md` | §9 and §10 (storage-it and neptune-it integration stacks) | infra-engineer, I7 / repair-02 |

## 2. Intentional deletions (2)

These placeholder files are replaced by real sources in the same directories.

- `modules/storage/src/main/scala/.gitkeep`
- `modules/storage/src/test/scala/.gitkeep`

## 3. New files (166)

| Directory | Files | Content |
|---|---|---|
| `modules/storage/STORAGE.md` | 1 | storage design and status (storage-engineer) |
| `modules/storage/src/main/scala/scholarchain/storage/` | 49 | ports, fakes, AWS adapters, loaders (including `EntityLinkLoader`), repositories, CLI |
| `modules/storage/src/main/resources/scholarchain/storage/storage.example.conf` | 1 | placeholder-only example configuration (account `000000000000`) |
| `modules/storage/src/test/scala/scholarchain/storage/` | 44 | module tests, including the four `RequiresAws` suites (`AwsIntegration.scala` holds `S3ObjectStoreIT` and `DynamoDbTableIT`; `NeptuneIT.scala`; `S3VectorsIT.scala`), excluded from `sbt check` |
| `tests/src/test/scala/scholarchain/tests/storage/` | 2 | T7 local storage integration suite and fixtures (test-engineer) |
| `infra/terraform/storage-it/` | 8 | `.terraform.lock.hcl`, `dynamodb.tf`, `iam.tf`, `main.tf`, `outputs.tf`, `variables.tf`, `vectors.tf`, `versions.tf` |
| `infra/terraform/neptune-it/` | 8 | `.terraform.lock.hcl`, `iam.tf`, `main.tf`, `neptune.tf`, `network.tf`, `outputs.tf`, `variables.tf`, `versions.tf` |
| `docs/agent-runs/phase-07/` | 53 | evidence: prompt, decision register, work orders, agent reports, reviews, repairs, test report, human gate, rulings review, ledger, handoff, `commit.txt`, this manifest |

The full per-file list is the output of `git ls-files -o --exclude-standard` (§5, step 2). It must
show exactly the 166 new files above.

## 4. Must NOT be staged

- `infra/terraform/storage-it/.terraform/` and `infra/terraform/neptune-it/.terraform/`: provider
  plugin directories. They are ignored by `.gitignore`, and `git status --ignored` shows them as
  `!!`.
- Terraform state files, variable-value files, `.env*` files, and anything under
  `.claude/.last-test-run` or `.claude/settings.local.json`. None of these is among the new files.
- `target/` build output (ignored).

**Keep** the two `.terraform.lock.hcl` files. They pin provider checksums and are meant to be
committed.

## 5. Suggested human-only commands

Run these from the repository root, in your own terminal, after review:

```bash
# 1. stage exactly the Phase 7 paths (this also stages the two .gitkeep deletions)
git add build.sbt project/Versions.scala infra/terraform/README.md \
  infra/terraform/storage-it infra/terraform/neptune-it \
  modules/storage \
  tests/src/test/scala/scholarchain/tests/storage \
  docs/agent-runs/phase-07

# 2. verify: expect 171 staged paths (3 M, 2 D, 166 A), and no state, variable-value or .terraform/ entries
git status --short
git diff --cached --name-status | wc -l
git diff --cached --name-status | grep -c '^A'
git diff --cached --name-status | grep '^D'
git diff --cached --check

# 3. commit (no AI attribution trailer, CLAUDE.md rule 10) and push
git commit -m "Phase 7: storage adapters and loading (local implementation accepted; AWS integration deferred)"
git push origin main
```

After the commit, record the hash in `docs/agent-runs/phase-07/commit.txt` and in `human-gate.md`
§7, as a follow-up commit or however you prefer.
