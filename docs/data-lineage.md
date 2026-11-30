# ScholarChain data lineage

Every stage records its inputs: source dataset, snapshot, run ID and record IDs (CLAUDE.md rule 6).
This page traces the one lineage that reached a distributed run, graph run e301, through the Phase 14
live loads. `H14-NN` rows are in [`phase-14/decision-register.md`](agent-runs/phase-14/decision-register.md).

## 1. Sources

| Dataset | Manifest entry | Samples and evidence in Git | License |
|---|---|---|---|
| DBLP XML dump | `datasets/dataset-manifest.yaml` (`name: DBLP computer science bibliography (XML dump)`) | `datasets/samples/dblp/`, `datasets/evidence/dblp/` | CC0 1.0, secondary ODC-BY 1.0 |
| OpenAlex works and authors | same file | `datasets/samples/openalex/`, `datasets/evidence/openalex/` | CC0 1.0 |
| Crossref metadata | same file | `datasets/samples/crossref/`, `datasets/evidence/crossref/` | facts; CC0 for Crossref data; abstracts publisher-owned |
| ORCID public data file | same file | `datasets/samples/orcid/`, `datasets/evidence/orcid/` | CC0 1.0 |

Schemas: `datasets/schemas/*.md`. The manifest's fact convention requires every license, snapshot,
size, checksum and schema version to cite evidence (`dataset-manifest.yaml`:6). Phase 5 evaluation
retrievals are recorded with their commands, for example
`python3 -B -P datasets/scripts/fetch_phase5_eval.py dblp --compressed-bytes 36000000 --retrieval-date 2026-11-16 --license-checked-on 2026-11-05`
(`dataset-manifest.yaml`:1180).

## 2. Stage chain for graph run e301

```text
datasets (snapshots in the manifest)
  └─ Hadoop run run1:…-000000000005 (local, 12 jobs; 78 files used as Spark input)
       curated/<type>/source=<src>/snapshot=S/run=R/      rejects/<job>/run=R/   reports/hadoop/run=R/
  └─ entity-resolution run run1:…-0000000000e1 (h3; 16 files used as Spark input; policy er-v1)
  └─ Spark GraphRun run1:5a1e3c00-0000-4000-8000-00000000e301 (EMR, 2026-11-23)
       output/graph/graph/<family>/type=<type>/window=<w>/run=run-5a1e3c00-…-00000000e301/
       output/graph/graph/run=run-5a1e3c00-…-00000000e301/  (run manifest, reports/, _RUN_COMPLETE.json)
         load manifests: Neptune 80 files / 29,300 records; DynamoDB 40 / 5,483;
                         S3 Vectors 61 / 2,761; S3 628 / 145,019
  └─ Phase 8 corpus (local dry run over a copy of e301): 7,403 vectors planned
  └─ Live loads, Phase 14 (real AWS, all from the e301 load manifests):
       DynamoDB: 5,483 records, 40/40 files verified, 0 rejected (H14-43)
       Neptune bulk load: 255,699 records, LOADED; load run run1:a0be6523… (H14-50)
       entity links: result unknown, not in the logs read (H14-50)
       activation: e301 ACTIVE in Neptune and DynamoDB; 628/628 S3 files verified (H14-54)
       Titan ingest: attempt run1:f13892d6… FAIL_FAST, 841 vectors (H14-51);
                     reduced ingest, 6 shards, 432 vectors, verified (H14-54)
       all destroyed at teardown except the base bucket (cleanup-evidence.md)
  └─ Local dry run over the real e301 graph, shard 0/96, offline lexical embedder:
       69 units; run ID run1:00000000-0000-4000-8000-0000000d0001
       (local-e2e-validation.md, path B)
```

Sources: Hadoop paths [`phase-04-acceptance-evidence.md`](agent-runs/phase-04/phase-04-acceptance-evidence.md)
§3; parent runs, output paths and load-manifest counts
[`emr-run-report-e301.md`](agent-runs/phase-06/emr-run-report-e301.md) §1 and §5; corpus
[`phase-08/human-gate.md`](agent-runs/phase-08/human-gate.md) §3 and
[`e301-dry-run-corpus-report.json`](agent-runs/phase-08/e301-dry-run-corpus-report.json).

## 3. Integrity checks recorded along the chain

| Check | Result | Source |
|---|---|---|
| Hadoop determinism (same run ID twice) | 610 of 614 files byte-identical; the 4 others differ only in the embedded root path | `phase-04-acceptance-evidence.md` §2 |
| e301 completion marker | 982 files listed, every size and SHA-256 re-verified, 0 mismatches; parents h3 and Hadoop run 5; 6 policy versions | `emr-run-report-e301.md` §4 |
| EMR against local run 5 | 118 folders content-identical; all 330 counters identical; remaining differences are run IDs, URIs, timing, plan text or Parquet bytes | `emr-run-report-e301.md` §4 |
| Bucket inventory on 2026-11-29 (human, read-only) | 984 objects (983 historically; the extra one is the zero-byte `output/graph/_work/` folder marker), 70,677,599 bytes (matches), marker SHA-256 matches. **Not a per-object checksum verification** | H14-27, H14-32 in [`decision-register.md`](agent-runs/phase-14/decision-register.md) |
| Real Spark Parquet decoded by the storage reader | clean locally on e301 (St14-2) | `decision-register.md`, orchestrator event 23:52 CST |
| Neptune IDs against Spark IDs | equal byte for byte (author-mention nodes excepted, H7-1 Option A) | [`phase-07/human-gate.md`](agent-runs/phase-07/human-gate.md) §1 |

## 4. Labelling of the graph that was loaded

e301 was built from ER v1 (h3). Decision H14-7 allows it to be loaded only as explicitly labelled
*historical ER v1 sample data*, never relabelled as v2; it is the graph loaded and activated in
Phase 14 (H14-50, H14-54). The ER v2 run failed (ER14-1), so no v2
lineage exists ([`human-gate.md`](agent-runs/phase-14/human-gate.md)).

## 5. Runtime provenance (as designed)

Every answer claim cites evidence IDs that resolve to stored records; the evidence bundle, evidence
index and audit record are persisted (error codes `BUNDLE_NOT_PERSISTED`,
`EVIDENCE_INDEX_NOT_PERSISTED`, `AUDIT_NOT_PERSISTED` in the OpenAPI `x-error-catalog`,
[`scholarchain-v1.yaml`](../modules/services/src/main/resources/openapi/scholarchain-v1.yaml)). Trace IDs
have the form `run1:<uuid>` (`scripts/smoke-test.sh` header). **Live query provenance does not
exist:** no deployed query was ever answered (H14-58, H14-59). Query provenance was produced only on
**placeholder** data by the local run (graph run `run1:9a0b…f901`, evidence IDs that resolve;
[`local-e2e-validation.md`](agent-runs/phase-14/local-e2e-validation.md), path A).
