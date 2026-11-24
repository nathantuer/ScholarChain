# Phase 8 human gate: embeddings and S3 Vectors

**Status: HUMAN ACCEPTED — LOCAL IMPLEMENTATION ONLY; AWS INTEGRATION AND LIVE INGESTION DEFERRED.**

The human approved the local implementation on 2026-11-24, on condition that the authorized
closing changes were completed and validated (`decision-register.md`, "Closing decisions"). Those
conditions are met (§6). No live ingestion or live retrieval has been demonstrated. Nothing in
Phase 8 called AWS, Bedrock, Voyage or any paid service. No Terraform plan, apply or destroy was
run. The README's live-ingestion requirement (:1471-1472) and the professor Q&A condition
"demonstrate functioning ingestion and retrieval" remain **open**.

Base commit `ae046ce`. Commit hash: pending (the human commits; see `commit.txt`).

## 1. Gate items (README :1476-1482)

| Gate | Local status | Evidence | Live status |
|---|---|---|---|
| G1 same key cannot silently refer to different text | Met on fakes | content-derived keys (`ss1:`/`ch1:`); `KEY_TEXT_CONFLICT`, `DUPLICATE_KEY_CONFLICT`, `SUMMARY_DOC_CONFLICT`; T8 G1a-c | Not run |
| G2 embedding model version stored | Met on fakes | filterable `embeddingModel`; index binding; `INDEX_MODEL_MISMATCH`, `STALE_MODEL`, `MODEL_MISMATCH`; T8 G2a-c | Not run |
| G3 text fetchable through the S3 pointer | Met on fakes | `fetchText` checks the hash and recomputes `ss1:`/`ch1:`; T8 G3 | Not run |
| G4 retrieval smoke tests pass | Met locally with the lexical offline embedder (cross-window check weakened) | `RetrievalSmokeSuite`, T8, e301 dry-run queries | `RetrievalLiveIT` not run |
| G5 exact metrics never from vectors | Met | no metric fields; `DESCRIPTIVE_CONTEXT`/`UNTRUSTED_SOURCE_TEXT`; T8 G5a-c | — |
| G6 cost and object counts reported | Local counts; costs are estimates | `costAndObjects`; `e301-dry-run-corpus-report.json`; `aws-integration-plan.md` | Real cost unknown |

## 2. Decisions

- H8-1 to H8-7 and rulings O1-O11: `decision-register.md`.
- H8-5 (the AWS window) is deferred.
- The professor Q&A allowances Q1-Q3 are recorded as reported by the human and not independently
  verified. The human will provide the source. No citation or individual instructor approval is
  claimed.

## 3. Results

- **Corpus** (actual, from the local copy of e301): **7,403 meaningful vectors**.
  - researcher-profile: 5,483
  - community: 502
  - paper-abstract: 542 (compact paper summaries)
  - path: 50
  - topic-institution: 826
  - No filler was added, and exclusions are counted. This is below 10,000, under the Q1 allowance
    as reported by the human.
- **Primary provider:** Titan Text Embeddings V2, `amazon.titan-embed-text-v2:0`, 1,024
  dimensions, normalized, cosine.
  - Version string: `emb1;bedrock;amazon.titan-embed-text-v2:0;d1024;l2;cosine;in=identity`.
  - The Voyage `voyage-4-lite` adapter is built. Neither provider was called.
- **Tests:** final orchestrator check: **exit 0, 2,258 passed, 0 failed, 8 ignored** (all
  `RequiresAws`), `cb160459…2814` (`test-report.md`).
- **Reviews:** R-D8 → R-D8-2 APPROVE; R-P8 → R-P8-2 → R-P8-3 APPROVE; closing review R-C8 APPROVE
  (`review-report.md`).

## 4. Requirements status

- **Satisfied locally:**
  - storage behaviours 1-20 and rag behaviours 1-18;
  - the five indexes and the Phase 9 retrieval interface;
  - local tests and reviews;
  - Terraform (validated only), with the Phase 7 loader's production-index writes removed (H8-7);
  - an explicit opt-in run path for the AWS suites (H8-6, never run).
- **Require AWS (deferred, H8-5):**
  - live ingestion, live retrieval and latency samples;
  - the real cost;
  - the Phase 7 and Phase 8 `RequiresAws` suites;
  - every `[U]` service behaviour (STORAGE.md §14).
- **Outstanding beyond Phase 8:**
  - SQS-backed embedding workers (Experiment C, H8-3);
  - the S3 exact-search fallback (O4);
  - the Neptune `TextChunk` vertex (H8-4);
  - the community dominant topic (O7);
  - OpenAlex abstracts;
  - run-level `sourceDatasets` fallback and paper `source` omitted for every e301 unit.

## 5. Open items before the AWS window (none blocks local acceptance)

- R-C8 MINOR-1..3 and NIT-1..2: zero-test success, alias assertion, parse tests, runbook notes.
- R-P8-3 NITs: N-NIT-5, NIT-B..E.
- Documented limits:
  - `SLOT_KEY_CHANGED` across shards checks only the newest manifest;
  - planner heap at 100,000 units is unmeasured;
  - credential detection has been verified only with synthetic exceptions.
- Facts to check at the window: the Titan price, Bedrock model access, and the derived plan counts
  (21/0/0, 9/1/0).

## 6. Closing verification (conditions of acceptance)

- **Authorized changes done:**
  - B8-2: opt-in `awsIntegrationTest`;
  - I8-2 and I8-3: loader grants removed and runbook updated;
  - S8-7: the private directory redacted.
- **Final orchestrator `sbt -batch check`** after all code changes: exit 0, 2,258 passed, 0 failed,
  8 ignored.
  - `inputs-sha256=cb16045910c2d10939eca572f419e8f73cb108e97f1131cfcee01a6d43372814` over 612 files.
  - `verifyBuildPolicy` OK, including "RequiresAws excluded by default, and the awsIntegrationTest
    opt-in gate OK".
  - Only Markdown changed afterwards.
- **Terraform:** `fmt -check` exit 0 and `validate` Success, with credentials unset and no plan.
- **Closing review R-C8:** APPROVE.
- **Hygiene:**
  - `git diff --check` exit 0.
  - The scans for secrets, private paths, account ARNs and AI trailers over every changed or new
    path are clean.
  - The `.terraform/plugin_path` files hold local paths but are ignored (`.gitignore:72`, confirmed
    with `git check-ignore`).
- **Staging list:** `staging-manifest.md`.
