# Phase 8 staging manifest (for the human's Git checkpoint; final, after the closing changes)

Prepared by the orchestrator on 2026-11-24 from read-only `git diff --name-status`,
`git ls-files -o --exclude-standard` and `git status --short --ignored`. No agent staged, committed
or pushed anything.

**Totals: 124 paths.** 35 modified tracked files, 0 deletions, and 89 new files. The 89 new files
are 51 outside `docs/` and 38 in `docs/agent-runs/phase-08/`, this manifest included.

## 1. Modified tracked files (35)

| Area | Files | Order |
|---|---|---|
| build (3) | `build.sbt`, `project/Versions.scala` (comments), `project/BuildPolicy.scala` | B8-1, B8-2 |
| core (5) | `CONTRACTS.md`, `ids/StableIds.scala`, `model/Enums.scala`, `model/GraphEnums.scala`, `src/test/.../Phase6ContractSuite.scala` | D8-1 |
| storage (22) | `STORAGE.md` (includes the S8-7 redaction), 12 main sources, 9 test sources | S8-1, repair-01/04/06, S8-7 |
| infra (5) | `infra/terraform/README.md`, `storage-it/iam.tf`, `outputs.tf`, `variables.tf`, `vectors.tf` | I8-1, repair-03, I8-2, I8-3 |

## 2. New files outside `docs/` (51)

| Path | Files |
|---|---|
| `project/AwsIntegrationTest.scala` | 1 (opt-in AWS test command, H8-6) |
| `modules/storage/src/main/scala/scholarchain/storage/` | 12 |
| `modules/storage/src/test/scala/scholarchain/storage/` | 7 |
| `modules/rag/` | 25 (`RAG.md`, placeholder-only `rag-ingest.example.conf`, 14 main and 9 test sources) |
| `modules/core/src/test/` | 2 |
| `tests/src/test/scala/scholarchain/tests/semantic/` | 2 |
| `prompts/schemas/semantic-context-v1.json` | 1 |
| `infra/terraform/storage-it/embedding.tf` | 1 |

## 3. New evidence (38)

All of `docs/agent-runs/phase-08/`.

## 4. Must NOT be staged

- The ignored `.terraform/` directories, including `plugin_path`, which holds local paths.
- `terraform.tfstate*` and `run.auto.tfvars` under `infra/terraform/`.
- `target/`, `.claude/.last-test-run` and `.claude/settings.local.json`.
- The private backup directory, which is outside the repository.

The existing `.gitkeep` files are unchanged.

## 5. Human-only commands

```bash
git add build.sbt project/Versions.scala project/BuildPolicy.scala project/AwsIntegrationTest.scala \
  modules/core modules/storage modules/rag \
  tests/src/test/scala/scholarchain/tests/semantic \
  prompts/schemas/semantic-context-v1.json \
  infra/terraform/README.md infra/terraform/storage-it \
  docs/agent-runs/phase-08
git status --short                                   # nothing ignored or unrelated staged
git diff --cached --name-status | wc -l              # expect 124
git diff --cached --name-status | grep -c '^A'       # expect 89
git diff --cached --name-status | grep -c '^M'       # expect 35
git diff --cached --check
git commit -m "Phase 8: embeddings and S3 Vectors (local implementation accepted; AWS integration and live ingestion deferred)"
git push origin main
```

After the commit, record the hash in `commit.txt` and in `human-gate.md`.
