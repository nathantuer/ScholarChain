# Phase 7 morning handoff (2026-11-23)

> **Superseded status (later on 2026-11-23):** **HUMAN ACCEPTED — LOCAL IMPLEMENTATION ONLY; AWS
> INTEGRATION DEFERRED** (`human-gate.md` §7). The status line and sections below are the original
> morning text. The current record is `human-gate.md`, and the files to stage are in
> `staging-manifest.md`.

**LOCAL IMPLEMENTATION COMPLETE** · **AWS INTEGRATION PENDING** · **HUMAN ACCEPTANCE PENDING**

Everything below is local. No AWS resource was created, no live request was made, no Terraform
plan, apply or destroy ran, and nothing was committed. Start with `human-gate.md`.

## 1. Requirements addressed (README :1362-1421)

Ordinary S3, Neptune, DynamoDB (5 required tables plus a justified ResearcherMetricCache), S3
Vectors (5 required indexes), OpenSearch decision (excluded), the required tests, `sbt check`, the
bounded local integration suite, and the requested report (schemas, keys, indexes, metadata, batch
sizes, retry policy, idempotency, service limits, cleanup) in `modules/storage/STORAGE.md`.

## 2-4. Implemented, partial, blocked

- **Fully implemented (local, tested on fakes):** S3 `putIfAbsent` with hash compare and manifest
  verification; `s3a://` → `s3://` translation; the Neptune CSV validator, load plan, bulk loader
  (occupant claim, holder re-check, reconciliation of ambiguous submissions, status polling,
  element-count check) and parameterized openCypher queries with literal limits; the six DynamoDB
  repositories with conditional writes; S3 Vectors index specs, metadata validation (no long text),
  batching, duplicate detection, rejected-vector records and loader; the Parquet reader (proven on
  Spark-written files); `StorageLoadMain` CLI with `--profile` / `--confirm-run` refusals; AWS SDK
  adapters with request-construction tests; error-code mapping so reports are always written.
- **Partial:** the `RequiresAws` integration suites are written and bounded but not run; Terraform
  source exists (`storage-it`, `neptune-it`), validated but never planned or applied.
- **Not done or blocked on you:** AuthorMention and `RESOLVES_TO` in Neptune (H7-1; option A in
  force); `EntityLinkLoader` (depends on H7-1); `DatasetSnapshot`, `DERIVED_FROM`, `SUPPORTED_BY`,
  `TextChunk` (contract gaps); nothing sets the runtime `ACTIVE` entry; Neptune in-VPC client (TODO);
  Phase 8 work (embeddings, index population) deliberately not started.

## 5. Files

- `build.sbt`, `project/Versions.scala` (B7: AWS SDK 2.46.8 clients; parquet 1.16.0 and Hadoop in
  Optional scope).
- `modules/storage/**`: `STORAGE.md`, 49 main files, 42 test files, example config; the two
  `.gitkeep` files deleted.
- `tests/src/test/scala/scholarchain/tests/storage/` (2 files, T7).
- `infra/terraform/storage-it/` and `neptune-it/` (8 files each, including lock files);
  `infra/terraform/README.md` (§9, §10).
- `docs/agent-runs/phase-07/` (40 evidence files).

## 6-9. Designs (details in STORAGE.md)

- **S3:** zone prefixes raw, curated, graph (Phase 6 layouts unchanged), semantic-context, reports,
  logs; run-scoped keys never overwritten; SHA-256 metadata; per-load run manifests (§2).
- **Neptune:** Gremlin CSV from the Phase 6 export, one loader request per file, vertices before
  edges, `mode NEW`, `updateSingleCardinalityProperties TRUE`, one graph run per graph; IDs passed
  through byte for byte; coauthor edges carry the window, counts, years, supporting works and the
  `ce1:` evidence pointer; metrics served from DynamoDB; read-only role `neptune-db:ReadDataViaQuery`
  (§3).
- **DynamoDB:** generic `pk`/`sk` keys per table with every access pattern served by GetItem or
  Query; conditional `PutItem`/`UpdateItem` only; on demand; no secondary index; no TTL (nothing a
  claim cites expires) (§4).
- **S3 Vectors:** five indexes, dimension set by Phase 8, cosine by default; metadata fits the
  stricter CLASSIC limits (2 KB filterable, 40 KB total, 50 keys); text in S3 with `textS3Uri` and
  `textHash`; batches of at most 500; in-run duplicates rejected; `describeIndex` checked against the
  spec before any write (§5).

## 10. Tests

Orchestrator `sbt -batch check` after the last relevant change: **exit 0, 2,011 passed, 0 failed**
(storage 423 passed, 4 `RequiresAws` suites ignored; tests project 44 including T7's 10).

## 11-12. Reviews and repairs

Design: R-D7 REQUEST-CHANGES (3 MAJOR) → fixed → R-D7-2 APPROVE. Implementation: R-P7 APPROVE
(6 MINOR, 5 NIT) → repair-01, repair-02, repair-03 (a real defect found during repair: AWS error
codes made load reports invalid) → R-P7-2 APPROVE (3 NIT left open).

## 13-14. AWS integration and cost

Pending your separate approval (B-25): S3, DynamoDB and S3 Vectors windows estimated under $0.02
together; Neptune last, about $0 with the 30-day free trial (eligibility unknown) or under $0.35 per
hour, about $8 per day if forgotten. Estimates use N. Virginia example prices. Prerequisites: name
your role in `trusted_principal_arns`; choose the in-VPC Neptune client; set a stop time.

## 15-16. Decisions needed

H7-1; the graph-model gaps; the O8 documentation substitute (or install `uv` for the aws-docs
tool); OpenSearch exclusion; QuerySession retention; the AWS integration run; rulings O1-O15.

## 17-18. Git and commit

Working tree: 3 modified, 2 deleted, the rest untracked (`git status --short`); `git diff --check`
clean. The exact list of files to stage, and the suggested human-only commands, are in
`staging-manifest.md`.

## Addendum (2026-11-23, after the human's H7 decisions)

H7-1 Option A (scoped deferral; README compliance risk recorded; Option C reconsidered before
Phase 14) and H7-2 (gaps deferred; TextChunk in Phase 8) recorded. `EntityLinkLoader` built (S7-5),
reviewed (R-P7-3 APPROVE), repaired (repair-04) and re-reviewed (R-P7-4 APPROVE). Orchestrator
`sbt -batch check`: exit 0, 2,045 passed, 0 failed (`a5f21b1c…513b`). New open human decision H7-4
(mention violations: strict failure or skip and report). Sections above describe the state before
this follow-up; `human-gate.md` is current.

## 19. Before Phase 7 acceptance

Your decisions above; optionally the three R-P7-2 NITs; the bounded AWS integration run if you
require gate item 6 in full (otherwise accept the local implementation with AWS integration
pending); then your commit and the acceptance statement in `human-gate.md`.
