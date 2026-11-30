# Phase 14: local end-to-end validation (2026-11-30, about 08:20-08:35 CST)

The orchestrator ran this from the human's request ("verify whether ScholarChain can complete a local end-to-end evidence-backed collaboration query using our existing real-data artifacts", 20-minute limit).

- No AWS calls, no paid APIs, no source changes and no Git mutations.
- Both runs used `env -i` (no AWS variables) and a scratch HOME (no `~/.aws`).
- Jar: the clean clone's `~/sc-b-a51883b/modules/services/target/scala-3.3.9/scholarchain-services-0.1.0-SNAPSHOT.jar`, built at commit a51883b.

## Result

| Path | Data | What actually ran | Outcome |
|---|---|---|---|
| A. `local` role, `local-fixture` backend | **Placeholder** (8 fictional researchers, `LocalFixture.scala`; graph run `run1:9a0b…f901`) | The real HTTP server and worker, the runtime workflow (grammar planner, resolver, metrics, path finder), the deterministic synthesizer, claim verification, evidence bundles, `/v1/evidence` and `/v1/explain`. Stores are in-memory fakes. | PASS. Coauthor query: VERIFIED, 2 claims, 2 evidence IDs, both resolve (200). Path query (Bob Baker to Dan Diaz): VERIFIED, 2 hops. |
| B. `RagCorpusMain dry-run` | **Real** EMR graph run `run1:5a1e3c00-…-e301` (local copy, `FETCH.txt` sha `b53e…52ef`), shard 0/96 | Corpus build from the real graph, the planner and ingest runner into in-memory fakes, and 5 smoke retrievals. The embedder is the **offline lexical hash, not a semantic model**. | PASS (rc 0, 18 s). 69 units planned and ingested; 5/5 smoke queries returned the expected document at rank 1; 575 communities rejected (below minimum size). |

**Not demonstrated locally:** a collaboration query over the **real** graph through the services.
- The `aws` backing reads DynamoDB (graph, metric and registry tables) and optionally Neptune.
- No file-backed backing exists for the services: `LocalFileObjectStore` is used only by the rag dry run.
- Making that work would need new code, owned by service-engineer and storage-engineer. Not started.

Cloud evidence recorded earlier (H14 batches) is separate. It covers the Neptune load, the DynamoDB load, the 432 Titan vectors and activation. The ECS services never became stable, so **no live query was demonstrated**.

## Reproduction (for the video)

```sh
JAR=~/sc-b-a51883b/modules/services/target/scala-3.3.9/scholarchain-services-0.1.0-SNAPSHOT.jar
W=$(mktemp -d); cd "$W"; mkdir home
KEY=local-demo-$(openssl rand -hex 16); printf %s "$KEY" > key.txt
H=$(printf %s "$KEY" | shasum -a 256 | cut -d' ' -f1)
sed -e 's/role = "query-api"/role = "local"/' -e 's/host = "0.0.0.0"/host = "127.0.0.1"/' \
    -e 's/port = 8080/port = 18080/' -e 's/<KEY_ID>/local-demo/' -e "s/<SHA256_HEX_OF_API_KEY>/$H/" \
    -e 's/scopes = \["query", "read"\]/scopes = ["query", "read", "audit"]/' \
    -e 's/^ *keys-secret-arn = .*$//' \
    ~/ScholarChain/modules/services/src/main/resources/scholarchain/services/application.example.conf > local.conf
env -i PATH="$PATH" HOME="$W/home" java -jar "$JAR" local.conf > svc.log 2>&1 &
curl -s http://127.0.0.1:18080/readyz                                   # expect 200
curl -s -H "Authorization: Bearer $(cat key.txt)" -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-1' \
  -d '{"question":"How many coauthors does Alice Archer have?","mode":"synchronous"}' \
  http://127.0.0.1:18080/v1/query > q1.json; python3 -m json.tool q1.json
# then GET /v1/evidence/<evidenceId> and /v1/explain/<queryId> with the same header
curl -s -H "Authorization: Bearer $(cat key.txt)" -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-2' \
  -d '{"question":"What is the shortest collaboration path between Bob Baker and Dan Diaz?","mode":"synchronous"}' \
  http://127.0.0.1:18080/v1/query > q2.json; python3 -m json.tool q2.json
kill %1

# Path B (real graph, offline embedder)
env -i PATH="$PATH" HOME="$W/home" java -Xmx4g -cp "$JAR" scholarchain.rag.cli.RagCorpusMain dry-run \
  --graph-root "file://$HOME/ScholarChain-private/p6-emr-e301/graph-root/" \
  --graph-run run1:5a1e3c00-0000-4000-8000-00000000e301 \
  --run-id run1:00000000-0000-4000-8000-0000000d0001 --shard 0/96 --out "$W/dry"
```

Notes:
- `--graph-root` must be the folder **above** `graph/`. Pointing at `graph/` itself fails with `RUN_MANIFEST_NOT_FOUND`.
- The example configuration's placeholder `keys-secret-arn` makes startup fail (exit 2), so the reproduction removes it.

## Process notes

- A guard block on a piped `python3 -m json.tool` was not retried in the same form. The guard's documented route was used instead: one file argument, output to stdout.
- The scratch outputs were left in the session scratchpad (`local-e2e/`), together with the throwaway local key. That key is not used by any real system.
