# ScholarChain final report

- **Author:** Nathan Tueres, ntuer2@uic.edu. Individual project; no team contribution table is needed unless the instructor declares
  the project team-based (assignment :2949, [`docs/assignment.md`](../docs/assignment.md)).
- **Repository state described:** source at commit `a51883b` (Phase 14 commit B), plus the Phase 14
  live window (2026-11-29 21:35 CST to 2026-11-30 03:03 CST) and the Phase 17 records. First drafted
  under work order D14-1; revised by documentation-engineer under work order DOC-F on 2026-11-30, after
  the environment was destroyed.
- **Demonstration video:** https://youtu.be/rnr-Bo1Cr6Y (narrated, 6 min 32 s, Unlisted; recorded after
  the environment was destroyed; human-confirmed playable, F17-31). **Final tag:** `v1.0-final` on the
  submission commit.
- **Convention.** Every number cites its source path under `docs/agent-runs/` or the repository.
  `H14-NN` is a row of [`phase-14/decision-register.md`](../docs/agent-runs/phase-14/decision-register.md);
  `F17-N` is a row of [`phase-17/decision-register.md`](../docs/agent-runs/phase-17/decision-register.md).
  *Measured* paragraphs report archived results; *Interpretation* paragraphs are the author's reading
  of them. Statements that could not be verified from the repository are labelled **[unverified]**.
- **Four categories, kept separate throughout:** (1) **real AWS execution**; (2) **local application
  execution on PLACEHOLDER data**; (3) **real-data offline retrieval** with a lexical, non-semantic
  embedder; (4) **incomplete or not demonstrated**.

## Summary of results

| Category | Result | Evidence |
|---|---|---|
| 1. Real AWS execution | DynamoDB load, 5,483 records, 0 rejected | H14-43 |
| 1. Real AWS execution | Neptune bulk load, 255,699 records, LOADED | H14-48, H14-50 |
| 1. Real AWS execution | Graph run e301 activated: ACTIVE in Neptune and DynamoDB; 628 of 628 S3 files verified | H14-54 |
| 1. Real AWS execution | Reduced Titan ingest: 432 vectors, 6 of 6 shards ingested and verified | H14-54 |
| 1. Real AWS execution | Terraform: foundation, identity, data, network, neptune, loader host, identity re-plan and runtime applied by the human | H14-37, H14-39, H14-41, H14-50, H14-55 |
| 1. Real AWS execution | Services image built, ECR-scanned, scan gate passed; digest `sha256:5c3f820d…c53a` | H14-57, H14-58 |
| 1. Real AWS execution | `deploy.sh` executed (it failed; see category 4) | H14-55..H14-58 |
| 1. Real AWS execution (earlier) | Spark graph run e301 on EMR (Phase 6); live ER adjudication PARTIAL, 11 of 17 (Phase 5) | [`emr-run-report-e301.md`](../docs/agent-runs/phase-06/emr-run-report-e301.md); [`phase-05-live-verification-record.md`](../docs/agent-runs/phase-05/phase-05-live-verification-record.md) |
| 2. Local, PLACEHOLDER data | services `local` role, `local-fixture` backend: coauthor and path queries VERIFIED, evidence IDs resolve | path A, [`local-e2e-validation.md`](../docs/agent-runs/phase-14/local-e2e-validation.md); H14-63 |
| 3. Real data, offline retrieval | rag dry run over the real e301 graph, shard 0/96, offline lexical embedder: 5 of 5 smoke retrievals at rank 1 | path B, same record |
| 4. Not demonstrated | ECS tasks exit with code 2 ("the configuration file cannot be read"; cause inferred, not verified) | H14-59 |
| 4. Not demonstrated | No live real-data end-to-end query; no live Bedrock synthesis | H14-58 |
| 4. Not demonstrated | No elasticity; Phase 15 not executed; `experiments/` empty | F17-8 |
| 4. Not demonstrated | No Terraform security-scan results; no release smoke test; no rollback; no performance evaluation; no EMR Hadoop run | §14, §15, §17, §21 below |

## Classification of the work (assignment :2808-2813)

Categories from [`docs/agent-runs/README.md`](../docs/agent-runs/README.md) "Manual-edit disclosure
categories".

| Category | What falls in it | Evidence |
|---|---|---|
| Agent-generated and accepted without code change | The seed `factory-engineer.md` (Phase 0: "not manually edited", blob identical); most implementation work orders whose review returned APPROVE on the first round, for example St14-2 and St14-3 in Phase 14 | `phase-00/human-gate.md`:30-32; `phase-14/agent-reports/`, `reviews/R-P14-2.md` |
| Agent-generated and repaired by another agent | Every REQUEST-CHANGES and BLOCKED-ON loop: Phase 1 repairs 01-04; Phase 2 repairs 01-03; Phase 3 repair rounds; Phase 7 repairs 01-04; Phase 11 repair record (for example R-P11-1C MAJOR-1 repaired by entity-resolution-engineer in ER11-1); Phase 14 IN14-1 to IN14-2 after R-P14-1 M1, then T14-1/T14-2 test pins, Sv14-1 to Sv14-2 after R-P14-3b MA1 | `phase-01/repair-0*.md`, `phase-02/repair-0*.md`, `phase-07/repair-0*.md`, `phase-11/repair-record.md`, `phase-14/decision-register.md` |
| Agent-generated and manually edited | None to repository source is recorded. Phase 2 states "There were no manual edits"; Phase 14 states "None to repository source by the human". Phases whose gate record has no manual-change section are **[unverified]** for this category | `phase-02/human-gate.md`:36; `phase-14/human-gate.md`:46-50 |
| Human-authored | Phase prompts (`prompt.md`), every decision (H-, G-, D- registers), the 360 gold-set labels (`labels-t360.csv`, sha256 `d7e41618…17fa`), ratifications, plan signatures, AWS commands and live steps, Git commits | `phase-05/phase-05-gate-record-DRAFT.md`; `phase-NN/decision-register.md` |
| Orchestrator-assembled evidence | Gate records, ledgers, evidence index, plans and command sheets under `docs/agent-runs/**`. One history rewrite of unpushed Phase 4 commits (local paths redacted) was done by the orchestrator under explicit human authorization, before CLAUDE.md rule 10 existed | `phase-04/history-redaction-record.md` |

## 1. Problem and motivation

ScholarChain asks which researchers have the broadest and most diverse coauthor sets, how strongly
researchers are connected through direct and indirect coauthorship, and which researchers bridge
otherwise separate communities (assignment :23-41). Publication count alone confuses productivity
with breadth: a researcher with a hundred papers and three collaborators differs structurally from
one with thirty papers and eighty collaborators (assignment :33). Answering these questions needs
cross-dataset identity resolution, a temporal weighted graph, distributed analytics and an
evidence-backed answer path, so that every claim can be traced to source records.

## 2. The three research questions and required metrics

The questions are (1) breadth and team size, (2) connectivity through coauthors, (3) bridges between
communities (assignment :31-41). Per researcher the system computes P_r, C_r, T_r, A_r, M_r and W_r;
per edge the joint publication count, first and last collaboration year and representative works;
for connectivity d(u,v), component ID and size; and a community assignment, a bridge measure and
k-core, all per time window (assignment :66-102).

*Measured* (Spark run e301, headline window w1985-2026,
[`emr-run-report-e301.md`](../docs/agent-runs/phase-06/emr-run-report-e301.md) §5): C_r p50 4, p90 12,
max 42; W_r p50 5, max 50; M_r max 28. 383 components, the largest holding 54 researchers (2.6 % of
2,105); 419 communities; max coreness 28; participation coefficient max 0.737, p99 0.5, mean 0.036.

*Interpretation.* The bounded sample is small and fragmented (the largest component holds 2.6 % of
researchers), so path and bridge results describe a sample, not the DBLP population.

## 3. Dataset selection and licenses

Four datasets are in the manifest ([`datasets/dataset-manifest.yaml`](../datasets/dataset-manifest.yaml)):

| Dataset | License recorded in the manifest | Status |
|---|---|---|
| DBLP XML dump | CC0 1.0 (secondary license ODC-BY 1.0) | verified, checked 2026-11-05 |
| OpenAlex (works and authors) | CC0 1.0 Universal | verified, 2026-11-05 |
| ORCID public data file | CC0 1.0 | verified, 2026-11-05 |
| Crossref metadata | facts not subject to copyright; Crossref-generated data CC0; abstracts held by publisher or author | verified, 2026-11-05 |

The human inspected the official license sources and the reviewer found no invented license,
identifier or source ([`phase-03/human-gate.md`](../docs/agent-runs/phase-03/human-gate.md):25).
Only bounded samples are in Git; full downloads above 100 MB need human approval (P9).

## 4. Agentic software factory architecture

A main Claude Code session is the orchestrator. 18 subagents in `.claude/agents/` own disjoint path
sets ([`docs/agents.md`](../docs/agents.md) §3). Five hooks implement policy: the dangerous-command
and path-fence guard, the test-stop hook, the formatter, the agent-file validator and the guard
self-test ([`docs/agents.md`](../docs/agents.md) §8). The factory was built in Phase 1 by
factory-engineer from authority matrix v1, ratified by the human
([`phase-01/authority-matrix-v1.md`](../docs/agent-runs/phase-01/authority-matrix-v1.md)). The
README agent catalog lists every agent with its fence and gate ([`README.md`](../README.md#agent-catalog)).

*Interpretation.* The hub-and-spoke model made every hand-off visible as a file: a work order in,
a §7 report out. The cost is orchestration overhead: Phase 4 alone has 71 `work-order-*.md` files
(`ls docs/agent-runs/phase-04/work-order-* | wc -l`, this run).

## 5. Authority and ownership design

Every path has one writer, with one documented exception (the dependency ledger, split by structure
and version values; [`docs/agents.md`](../docs/agents.md) §3.2). The guard enforces the fence for
file tools per agent; Bash writes are covered heuristically (§8, residual risks). Responsibility
inside paths was refined once by human decision P4-2: blocking and candidate generation in
`hadoop`, scoring and decisions in `entity-resolution`, shared normalization in `core` (§3.4).
Unmapped paths have no owner and are blocked for everyone.

## 6. Human gates and repair loops

Each phase ends in a human gate record listing what was reviewed, accepted, rejected and left at
risk ([`evidence-index.md`](../docs/agent-runs/evidence-index.md)). Before accepting any COMPLETE the
orchestrator runs `sbt -batch check` itself (§8.2), because the client caps Stop-hook refusals
(Phase 1 probe 5: 9 refusals, then the turn ended,
[`post-restart-probes.md`](../docs/agent-runs/phase-01/post-restart-probes.md):30) and SubagentStop
did not withhold a report in one Phase 2 trial ([`docs/agents.md`](../docs/agents.md) §8). Phase 14
example: R-P14-1 found M1, a newline bypass of the plan-checksum binding (REQUEST-CHANGES);
full check 1 failed with 2 `ApprovalTreeCheckSuite` failures confirming M1; IN14-2 repaired it;
full check 2 passed with 4,537 tests and R-P14-2 approved
([`decision-register.md`](../docs/agent-runs/phase-14/decision-register.md)).

## 7. Hadoop pipeline

*Measured* ([`phase-04-acceptance-evidence.md`](../docs/agent-runs/phase-04/phase-04-acceptance-evidence.md)):
12 jobs from `dblp-extract` to `match-candidates`; 2 reduce tasks per job in the sample run; rejected
records dblp-extract 26, source-normalize 15, orcid-normalize 11; maximum team size DBLP 1000
(499,500 pairs); two runs with the same run ID produced 610 of 614 files byte-identical, the other 4
differing only in the embedded root path; hadoop suite 257 tests. The runs were local and bounded;
no EMR Hadoop run is recorded.

*Interpretation.* Hadoop is used for the pair-expansion and blocking stages because a 1000-author
paper alone yields about half a million pairs (assignment :102); the job contracts keep that work
partitioned and auditable through counters and versioned reject outputs.

## 8. Entity-resolution method and evaluation

Policy `er-v1` scores Phase 4 `MatchCandidate` records, applies thresholds and conflict rules, and
optionally sends a bounded set of borderline items to an LLM adjudicator with a strict schema and
abstention ([`ER.md`](../modules/entity-resolution/ER.md)).

*Measured* ([`phase-05-gate-record-DRAFT.md`](../docs/agent-runs/phase-05/phase-05-gate-record-DRAFT.md)):
360 human-labelled pairs, 234 evaluated test pairs; weighted precision 1.000 [0.885-1.000], recall
0.688 [0.546-0.802], F1 0.815; 0 false positives, 64 false negatives; 2,105 researchers and 1,421
source works in 542 clusters. Live LLM adjudication: PARTIAL, 11 of 17 targeted items valid; 27 of
the 40-call cap used; stopped by a 10 requests-per-minute quota and then a `PermissionDeniedException`
whose cause was not investigated
([`phase-05-live-verification-record.md`](../docs/agent-runs/phase-05/phase-05-live-verification-record.md)).
The replayed cached decisions give pooled P 1.000, R 0.725, F1 0.841, which the record calls
indicative only. **ER v2** (`er-cluster-v2`, from the Phase 11 cannot-link repair) failed on its
first real run with 426 F9 decision-reference errors; the repair was never started
([`agent-reports/ER14-1.md`](../docs/agent-runs/phase-14/agent-reports/ER14-1.md), H14-21).

*Interpretation.* The policy is conservative: no false positives, at the cost of recall. Threats
recorded in the gate: one labeller, wide intervals for small cells, recall measured only on emitted
candidates, and a cohort bias in oversize blocks.

## 9. Spark coauthorship graph, metrics, paths, communities, bridges and temporal analytics

*Measured* (run e301 on EMR, emr-spark-8.2.0, 1 primary + 1 core m5.xlarge,
[`emr-run-report-e301.md`](../docs/agent-runs/phase-06/emr-run-report-e301.md)): 1,288 stages and 11,009
tasks, 0 failed; Spark application 418.8 s; 2,105 researchers, 542 works, 16,403 `COAUTHORED_WITH`
export edges; five windows (w1985-2015, w2016-2020, w2021-2026, headline w1985-2026, query
w2015-2026); weighted label propagation communities, k-core, participation coefficient; 63 path
benchmark pairs with 0 asymmetric distances. Outputs are content-identical to local run 5 in 118
folders, and every remaining difference is a run ID, URI, timing or Parquet byte encoding; all 330
counters identical. Bridge definitions and limitations: [`SPARK.md`](../modules/spark/SPARK.md) §8f.

*Interpretation.* Participation coefficient is computable per node from community labels and edge
lists, which fits the gate rule that no complete graph is collected to the driver
(`phase-06/human-gate.md` §1). The design reasons recorded by spark-engineer are in SPARK.md §8f;
this sentence is the author's reading, not a quotation.

## 10. Storage architecture

Neptune holds the graph, DynamoDB run, audit and query state, S3 Vectors semantic context, S3 source
records and evidence (CLAUDE.md; [`STORAGE.md`](../modules/storage/STORAGE.md)). *Measured locally*
([`phase-07/human-gate.md`](../docs/agent-runs/phase-07/human-gate.md)): Neptune IDs equal the Spark
Parquet IDs; every `COAUTHORED_WITH` edge traces to supporting works; DynamoDB access is GetItem or
Query only; loaders are idempotent. AWS integration tests are written but **not run**. Phase 14
added an `activate` CLI that sets a graph run ACTIVE, fail-closed (St14-2).

*Measured live (real AWS, Phase 14).* The DynamoDB load succeeded at 04:11:49Z on 2026-11-30: 5,483
records created, 40 of 40 files and 2,458,317 bytes verified, 0 rejected (H14-43). The Neptune bulk
load, through an SSM port-forwarding tunnel and the loader host, succeeded between 22:42 and 22:48 CST:
255,699 total records, status `LOADED` (H14-48, H14-50). `activate` then set e301 ACTIVE for both the
Neptune cluster and the DynamoDB tables, with 628 of 628 S3 files verified (H14-54). The entity-link
load result is not in the logs the orchestrator read, so it is **unknown** (H14-50). The Spark load
manifest counts 29,300 Neptune records (`emr-run-report-e301.md` §5); the loader reported 255,699
total records. The two counts measure different things, and the reason is **[unverified]** in the
repository. No runtime query ever read these stores (§13).

## 11. S3 Vectors and optional OpenSearch design

*Measured locally* ([`phase-08/human-gate.md`](../docs/agent-runs/phase-08/human-gate.md)): a corpus of
7,403 vectors from e301 (researcher-profile 5,483, community 502, paper-abstract 542, path 50,
topic-institution 826); content-derived keys, model version stored and checked, text kept in S3 and
fetched through a hashed pointer, exact metrics never taken from vectors. Retrieval smoke tests pass
with a lexical offline embedder only. OpenSearch: not implemented.

*Measured live (real AWS, Phase 14).* The first full Titan ingest attempt (`run1:f13892d6…`) stopped
with `FAIL_FAST` after 841 vectors: Bedrock returned HTTP 429 ThrottlingException at about 3.4 calls
per second, and three consecutive batches failed (H14-51). Those 841 vectors went only to indexes the
deployed configuration does not query; `researcher-profile-v1` had 0 vectors (H14-52). A reduced
ingest of 6 subject shards, paced with a 75 s cooldown, wrote **432 vectors, 6 of 6 shards ingested
and verified** (H14-53, H14-54). These vectors were **stored, never queried by the application**:
the services never started (§13). Everything was destroyed with the `data` root (H14-61).

*Measured offline on real data (category 3).* The rag dry run over the real e301 graph, shard 0/96,
planned and ingested 69 units into in-memory fakes, and 5 of 5 smoke queries returned the expected
document at rank 1. The embedder was the offline lexical hash, **not a semantic model**
([`local-e2e-validation.md`](../docs/agent-runs/phase-14/local-e2e-validation.md), path B).

## 12. Runtime collaboration-analysis agents

The runtime plans with a grammar planner (the LLM planner is refused at startup, L9-7), retrieves
graph facts and semantic context, fuses them, synthesizes and verifies claims against evidence
([`RAG.md`](../modules/rag/RAG.md)). *Measured offline*
([`phase-09/acceptance-gate.md`](../docs/agent-runs/phase-09/acceptance-gate.md)): 36 of 36 benchmark
questions over 11 categories; 356 of 356 graph retrieval checks; 21 of 21 semantic checks with a stub
retriever. These cover the benchmark wordings only; arbitrary ranking questions are not shown to be
answered correctly (L9-4, L9-5). **Live Bedrock answer synthesis was not executed**: the deployed
services never started (H14-58, H14-59). The configured key `bedrock.max-tokens` is not read by the
synthesizer (R-P14-3b MA1).

*Measured locally on PLACEHOLDER data (category 2).* The services `local` role with the
`local-fixture` backend (8 fictional researchers) ran the real HTTP server, the grammar planner,
resolver, metrics, path finder, the deterministic synthesizer and claim verification. The coauthor
query returned VERIFIED with 2 claims and 2 evidence IDs that both resolve (HTTP 200); the path query
Bob Baker to Dan Diaz returned VERIFIED with 2 hops
([`local-e2e-validation.md`](../docs/agent-runs/phase-14/local-e2e-validation.md), path A). This is
placeholder data and says nothing about answers over the real graph.

## 13. Microservice architecture and API

One jar serves six roles selected at startup (query-api, query-worker, jobs-api, evidence-api,
graph-api, explain-api). **By design**, each role is its own ECS service so that the roles can scale
independently ([`SERVICES.md`](../modules/services/SERVICES.md); contract
[`scholarchain-v1.yaml`](../modules/services/src/main/resources/openapi/scholarchain-v1.yaml); summary
[`docs/api.md`](../docs/api.md)). Independent scaling was **never demonstrated**: no task ever ran and
no scale event was measured (§17). *Measured locally*
([`phase-10/human-gate.md`](../docs/agent-runs/phase-10/human-gate.md)): 94 of 97 documented example
pairs observed by contract tests; benchmark 36 of 36 directly and through the API.

*Measured live (real AWS, Phase 14): deployment failed.* The runtime root was applied (H14-55). The
first deploy pushed an OCI image index that ECR basic scanning does not scan, and stopped at exit 6
(H14-55, H14-56). The rebuilt single-manifest image `sha256:5c3f820d…c53a` was scanned, but
`deploy.sh` misread the paginated scan status and stopped at exit 6 again (H14-57). The third run,
with a private `--no-paginate` wrapper, passed the scan gate and updated the six services, then failed
`wait-stable` after 900 s: every service showed desired 1, running 0 (H14-58). Diagnostics showed that
every task stopped with `EssentialContainerExited`, exit code 2, and the query-api and graph-api logs
repeat `the configuration file cannot be read` (H14-59). The file exists in the image; the inferred
cause is file permissions, ownership or a path mismatch, **not verified**. **No deployed latency and
no deployed response exist.**

## 14. Terraform architecture

13 roots with explicit dependency order, all billable features off by default, local state, plans
only through `scripts/plan.sh`, applies only by the human
([`infra/terraform/README.md`](../infra/terraform/README.md), [`PLANNING.md`](../infra/terraform/PLANNING.md)).
Phase 12 produced six reviewed plans (base no changes; network 25, identity 19, storage-it 12, data
12 to add; 0 change, 0 destroy; [`phase-12/human-gate.md`](../docs/agent-runs/phase-12/human-gate.md)).
`base` is live since Phase 6. Phase 14 added the `loader-host` root (an SSM-only EC2 host that
terminates itself 120 min after boot) for the Neptune bulk load. No automated security scan
(tfsec, checkov) was installed, so **no security-scan results exist**.

*Measured live (Phase 14; every apply was run by the human).* Set 1 applied after review: foundation
0/0/0, identity 19 added, data 16 added (H14-35..H14-37). The network apply added 60 (9 interface
endpoints; no NAT, internet gateway or load balancer created) and opened the billable window at
03:35:47Z (H14-38, H14-39). Neptune added 8: one `db.t4g.medium` instance on engine 1.4.8.1 with IAM
authentication (H14-40, H14-41). The loader host added 4 and was destroyed after the load (H14-50).
The identity re-plan changed 3 task policies, each only gaining `neptune-db:ReadDataViaQuery`
(H14-45, H14-50). The runtime root was applied (H14-55). Plans were bound to commit `a51883b`, Region
and account by an automated conformance check that replaced chat review once the human approved it
(H14-44, H14-45).

## 15. Build, deployment, experiment and reproduction automation

`sbt check` is the definition of done; `scripts/` holds check, package, plan, deploy, smoke-test,
rollback, bounded pipeline, experiment, archive and cleanup scripts, each with `--help` and
`STEP` markers. The deploy script refuses a dirty tree or a commit other than HEAD and needs an
approval file bound to the plan checksum and the commit (H14-4, IN14-1, IN14-2). *Measured:* last
full check EXIT=0, 4,585 tests, 0 failed
([`full-check-4.md`](../docs/agent-runs/phase-14/verification/full-check-4.md)). The fresh-clone
`sbt -batch clean check` of `a51883b` (F17-2) exited 0 in 2297 s: 4,585 tests, 4,583 passed,
2 skipped, 8 ignored, 0 failed, the same `inputs-sha256` as full check 4
([`fresh-clone-check.md`](../docs/agent-runs/phase-17/verification/fresh-clone-check.md)).

*Executed live (Phase 14):* `package.sh` exit 0 in the clean clone (human-reported, H14-36);
`deploy.sh` three times, all failed (§13); `archive-evidence.sh` in teardown, 42 files, manifest
sha256 `23302d13…3ff6`, redacted and kept private (H14-59); the `cleanup.sh` list run, which failed
(§21). **Not executed:** `smoke-test.sh`, `run-experiment.sh`, `rollback.sh`, and any EMR Hadoop run.
There is no CI workflow.

## 16. Security and threat model

See [`docs/threat-model.md`](../docs/threat-model.md). **Design highlights (designed and reviewed in
plans, not live-verified by any security test):** API keys stored only as SHA-256 hashes, services in
private subnets behind an HTTP API, Neptune with IAM authentication, the loader tunnel through SSM with
TLS and SigV4 kept, and least-privilege roles. Plan review did confirm some of these properties in the
applied plans: no 0.0.0.0/0 or CIDR rule, no NAT or internet gateway created (H14-38); Neptune IAM
authentication on and not publicly accessible (H14-40). Agent-side controls (guard, deny rules, path
fences) are exercised by the guard self-test, 293 passed, 0 failed on the clean clone (F17-3).
The independent hygiene review F17-B found no secret, full account ID or forbidden file tracked
(F17-5). **The live window had credential incidents**, listed in §21 and in the threat model §5.
The organisation's policy simulation first
showed `explicitDeny` for SSM and other actions; a corrected simulation with `aws:RequestedRegion`
allowed all 11 actions, and resource-level permissions remain unverified (H14-29, H14-30).

## 17. Elasticity experiments

**Not demonstrated.** No elasticity event was measured and no CloudWatch elasticity dashboard was
deployed. The plan was one scale-out 1→2 and scale-in of the query service (G-F7,
[`option-f-plan.md`](../docs/agent-runs/phase-14/option-f-plan.md)). The human ruled that elasticity
is an assignment requirement and must be reported as NOT DEMONSTRATED unless completed (H14-37,
H14-49). It could not run because no service task ever started (H14-58). Phase 15, the pipeline and
elasticity experiments, was not executed: there was no approved manifest or cost cap, and
`experiments/` and `load-tests/` hold only `.gitkeep` (F17-8). Minimum acceptance criterion 12 is
therefore **not met**.

## 18. Retrieval and answer evaluation

Offline results are in sections 8, 11 and 12 and consolidated in
[`docs/evaluation.md`](../docs/evaluation.md). Live retrieval quality, groundedness of live
synthesized answers and the unsupported-claim test against the deployed API were **not executed**:
the services never started (H14-58). Phase 16 evaluation exists only as these offline evaluations
(F17-8). The only end-to-end answers ever produced are from the placeholder `local` run (§12), and the
only real-data retrieval used the lexical offline embedder (§11).

## 19. Agentic factory evaluation

*Measured from the Phase 14 records* ([`decision-register.md`](../docs/agent-runs/phase-14/decision-register.md)):
four full checks (1 failed, 2-4 passed); reviews R-P14-1 and R-P14-3b REQUEST-CHANGES, R-P14-2,
R-P14-3a and R-P14-3c APPROVE (conditional where stated); BLOCKED-ON returns ER14-1, St14-1, IN14-1,
IN14-2, IN14-4, T14-3, T14-4; two test-engineer runs (T14-1, T14-2) stalled without a report, and one
overran its budget (57 of 40 min). Several guard blocks were recorded and none was retried. Stop-hook
`sbt check` runs overlapped the orchestrator's full checks 2, 3 and 4 and were stopped at their
budget. Factory metrics for earlier phases are countable from their ledgers but were not counted in
this report. During the live window the orchestrator prepared human-run batch scripts (16 files in
`docs/agent-runs/phase-14/batches/`) with automated plan-conformance checks, and recorded
several guard blocks that it did not retry in the blocked form (H14-38, H14-54, H14-56). On the clean
clone of `a51883b`, `validate-agent-files.sh` reported 0 failures and 2 notes, and
`guard-selftest.sh` 293 passed, 0 failed, 0 skipped (F17-3).

*Interpretation.* The gates caught a real deployment-safety defect (M1) before any deployment. The
main weaknesses were stalled test-engineer runs and the §8.1 relevance gap (R-P14-3a F1), under
which a "current" marker can coexist with a failing `sbt check`.

## 20. Cost analysis

*Measured or human-reported:*
- Phase 6 EMR run e301: estimate about **$0.12** (2 nodes x 0.242 h at $0.2554 per node-hour), not a
  bill; the final billed cost is **unknown** (the Phase 6 record leaves it open for a billing update
  that was never recorded)
  ([`emr-run-report-e301.md`](../docs/agent-runs/phase-06/emr-run-report-e301.md) §2;
  [`phase-06/human-gate.md`](../docs/agent-runs/phase-06/human-gate.md)).
- Cost Explorer, human-reported on 2026-11-29: about **$0.00** net unblended for October and November,
  with billing lag and credits as caveats (H14-27).
- Phase 5 live Bedrock: 27 calls journaled; CloudWatch tokens for run 2 were 11,092 in and 3,056 out;
  no dollar figure is recorded.

*Bound for the live window:* about $6.60, **$8.25** with 25 % contingency, approved by the human
(H14-32); stop if spend to date plus the remaining bound exceeds $12; $25 total project limit
([`option-f-plan.md`](../docs/agent-runs/phase-14/option-f-plan.md); [`COSTS.md`](../infra/terraform/COSTS.md)).
Largest planned driver: the W4 hourly window (Neptune, about 9 interface endpoints in 2 AZ, ingress,
tasks), about $0.72/h, bounded at $3.60. The Titan budget was raised from $0.50 to $3.00 (H14-47), and
the window was extended twice, finally to a 02:15 CST teardown start (H14-32, H14-53).

*Actual live-window spend: **provisional, unknown as a billed figure**.* Cost Explorer showed
`-0.0000000001 USD` month to date at 03:03 CST on 2026-11-30, but it lags by hours to about a day, so
it does not yet show the Phase 14 spend. The orchestrator's estimate from the plan and the durations
is **about USD 6-7**, an estimate and not a bill
([`cleanup-evidence.md`](../docs/agent-runs/phase-14/cleanup-evidence.md) "Cost (provisional)";
H14-62). Measured Titan usage: the failed attempt consumed 227,798 input tokens, about $0.005 at
$0.02 per million tokens **[unverified price]** (H14-51). The billable window ran from 03:35:47Z
(H14-39) until the network destroy in batch 13 (02:53-02:58 CST, H14-61), about 5 h 20 min, longer
than the planned 00:15 and then 02:15 teardown starts.

## 21. Failures and incident analysis

- **R-P14-1 M1** (deployment safety): a newline could bypass the plan-checksum binding; found in
  review, confirmed by two failing tests in full check 1, fixed in IN14-2, before any deployment.
- **ER14-1**: the ER v2 run failed (426 F9 errors); nothing was published.
- **Phase 5 live adjudication**: throttled by a 10 RPM quota, then denied; fails closed with no output.
- **Phase 3**: two background agents produced no output for about 7 hours (cause not established),
  which led to the §8.3 one-editor rule ([`docs/agents.md`](../docs/agents.md) §8.3).
- **Policy simulation artefact**: the first SCP simulation omitted `aws:RequestedRegion` and showed
  false denials (H14-30).

**Phase 14 live window (real AWS).** All from
[`phase-14/decision-register.md`](../docs/agent-runs/phase-14/decision-register.md) and
[`cleanup-evidence.md`](../docs/agent-runs/phase-14/cleanup-evidence.md).

1. **ECS startup failure, exit code 2 (not recovered).** After the scan gate passed, all six services
   stayed at running 0 for 900 s; every task stopped with `EssentialContainerExited`, exit code 2, and
   the logs repeat `the configuration file cannot be read` (H14-58, H14-59). `deploy.sh` had found
   `/app/config/application.conf` in the image, so the file exists. The cause is **inferred, not
   verified**: file permissions or ownership for the container user, or a path mismatch. Follow-up:
   build-engineer (`docker/**`), with a container-start test. No fix was attempted in the window.
2. **Titan 429 FAIL_FAST and the reduced ingest.** The first ingest hit Bedrock ThrottlingException
   (HTTP 429) at about 3.4 calls per second; 1,803 retries; after 841 vectors, 3 consecutive failed
   batches triggered FAIL_FAST, designed fail-closed behaviour (H14-51). An earlier batch had already
   stopped at its own 23:00 cutoff before any Titan call (H14-48). Recovery: 6 paced shards, 432
   vectors, all verified (H14-53, H14-54). A rate limiter or quota increase remains future work.
3. **OCI image index not scanned.** Docker buildx's default attestations made the pushed tag an OCI
   image index; ECR basic scanning gave `ScanNotFoundException`, and `deploy.sh` stopped at exit 6
   (H14-55, H14-56). Recovery: delete only that tag and rebuild with
   `BUILDX_NO_DEFAULT_ATTESTATIONS=1` (H14-56, H14-57).
4. **`deploy.sh` pagination parsing defect.** The paginated `describe-image-scan-findings` printed
   `COMPLETE` then `None`; `deploy.sh` compares the whole capture with `COMPLETE` and timed out at
   exit 6 although the scan had completed (H14-57). Workaround: an independent `--no-paginate` scan
   check and a private PATH wrapper adding `--no-paginate` to that one call; `deploy.sh` ran unchanged
   and still enforced 0 CRITICAL. Not repaired in source; follow-up infra-engineer.
5. **`cleanup.sh` foundation defect and the direct-destroy deviation.** The `cleanup.sh` list run
   failed at `foundation` ("no Plan: line"): an outputs-only state has nothing to destroy and prints
   no Plan line, so no delete run was possible (H14-59). The human instead applied the saved destroy
   plans directly, each gated delete-only with the approved count and a checksum re-check. This is a
   **recorded deviation** from the scripted cleanup route (H14-59, `cleanup-evidence.md`).
6. **ExpiredToken interruption of the teardown.** The neptune destroy started 02:30:01 and was
   interrupted by `ExpiredToken` while waiting for instance deletion, leaving partially updated state
   (H14-60). Recovery: re-authentication, then batch 13 made a fresh gated neptune destroy plan
   (5 destroyed; 3 had gone already) and destroyed identity 19, data 16 and network 60 (H14-61).
7. **Teardown timing.** The hard teardown start was 02:15 CST with verified cleanup by 03:15
   (H14-53). Batch 5 started at 01:46, before the hard start; the destroys ran after 02:15 because of
   the ExpiredToken interruption (H14-60); cleanup was verified at **03:03 CST**, within the 03:15
   target (H14-59, H14-62). The window billed until the destroys finished. The retained `base` scope
   was proposed as G-F8 in H14-49 and not ratified before the teardown; the human executed every
   teardown batch and ratified the outcome and retained scope retrospectively on 2026-11-30 at
   14:18 CST (F17-15 in
   [`phase-17/decision-register.md`](../docs/agent-runs/phase-17/decision-register.md)).
8. **Credential incidents.**
   - **Session token pasted into an external chat service (H14-51).** A temporary session token of
     the embedding-ingest role, printed in the human's terminal, was pasted into ChatGPT and is
     treated as exposed. Its secret access key was in no log (orchestrator scan: 0 matches), which
     makes the risk low by inference, not proof. The credential files were deleted, but formal
     revocation was **not** done (an IAM change outside Terraform needs a human security decision);
     the session expired by about 00:41 and its role was destroyed at teardown (H14-53, H14-61). A
     read-only CloudTrail check of that role session is recommended and **not recorded as done**.
   - **The orchestrator printed a session token into its own session output (H14-50).** While
     reading a private status log, one `x-amz-security-token` value (a loader session expiring by
     about 23:42) was printed into the local session output and so into the model context. It is in no
     file. Later log reads filtered credential patterns.
   - **The orchestrator ran an AWS call against rule H14-13 (H14-45).** A self-test sourced
     `common.sh`, which ran `aws sts get-caller-identity` (read-only) under the human's default
     credentials, breaking the rule that the human runs every AWS command. Output not printed; later
     tests stubbed `aws`.
   - **Credential-bearing DEBUG logs kept private (H14-46, H14-51, H14-53).** Two private logs held
     1,792 and 2,528 lines with temporary access key IDs, session tokens and SigV4 signatures (no
     secret access key, no API key). They were set to mode 0600, never archived unsanitised, and the
     teardown sanitiser drops all DEBUG and credential lines; later runs used a logback configuration
     that suppresses wire logging. Raw logs with expired tokens remain private and are listed for the
     human to delete (`cleanup-evidence.md`, "Local secret hygiene").

Incident records (incident-responder, F17-12):
[`INC-2026-11-30-01-ecs-deploy-config-read-failure.md`](../docs/incidents/INC-2026-11-30-01-ecs-deploy-config-read-failure.md)
and
[`INC-2026-11-30-02-credential-exposure-and-handling.md`](../docs/incidents/INC-2026-11-30-02-credential-exposure-and-handling.md);
index: [`docs/incidents/README.md`](../docs/incidents/README.md). Release record (deploy-engineer,
F17-13): [`release-record.md`](../releases/2026-11-30-a51883b-phase14/release-record.md), status
FAILED / NOT RELEASED, smoke tests not run, rollback not performed.

## 22. Threats to validity

The data is a bounded sample, so graph statistics do not generalize. The gold set has one labeller
and candidate-level recall only. Offline runtime benchmarks test fixed wordings. Retrieval was tested
with a lexical offline embedder; the 432 Titan vectors were stored but never retrieved by a query.
The graph loaded into Neptune was the historical ER v1 graph e301, not ER v2. The only end-to-end
query answers come from placeholder data. Cost figures are estimates or human-reported, and the
live-window cost is provisional. Many live results are human-relayed and verified by the orchestrator
from private logs that are not in the repository (the register rows say which). Test counts depend on
the §8.1 marker rules, which have a known relevance gap (R-P14-3a F1).

## 23. Limitations

See [`README.md` Known limitations](../README.md#known-limitations). In short: of the minimum
acceptance criteria, 5 (Neptune) and 6 (DynamoDB) are met; 7 is stored but never queried; 8
(deployed graph-plus-vector RAG) and 12 (elasticity) are not met; 9 and 11 only partly. ER v2 is not
done; the deployed services exit with code 2; the marker gap and the dead `bedrock.max-tokens` key
are open; R-P14-2 mi1-mi4 are open, and mi2 forbids a live smoke test with real credentials. The
independent F17-A audit rates D14, D15 and D19 INCOMPLETE and 11 deliverables PARTIAL (F17-5). The D19 video was recorded after that audit (F17-31) and has not
been re-audited.

## 24. Lessons learned

*Interpretation.* (1) Deterministic gates that the orchestrator re-runs itself were more reliable
than hook-enforced completion. (2) Serial, single-editor dispatch avoided sbt collisions but made
schedules tight. (3) Read-only cloud checks found blockers (no in-VPC Neptune loader path, S14-4)
only late in the project; doing them in the infrastructure phase would have saved time.
(4) The live plan's time-boxed stop conditions and spend stop kept the cost within the approved
bound (estimated about USD 6-7 against the $12 stop; provisional), but they did **not** keep the
schedule cleanly: batch 5 started at 01:46, but an ExpiredToken interruption pushed the destroys
past the 02:15 hard start; cleanup was verified at 03:03, within the 03:15 target (§21). (5) Readiness checks that need a running container, such as the configuration
read at startup, should run locally before a billable window; the exit-2 failure was found only
after deployment.

## 25. Reproduction and cleanup instructions

Reproduction: [`README.md` Reproducing the agentic workflow](../README.md#reproducing-the-agentic-workflow)
and the [bounded reproduction exercise](../README.md#bounded-reproduction-exercise). Local
application runs (placeholder end-to-end and real-data dry run):
[`README.md` Running the application locally](../README.md#running-the-application-locally-no-aws).
Deployment and teardown, with the defects and workarounds: [`docs/runbook.md`](../docs/runbook.md).
Cleanup inventory before (01:46 CST) and after (03:03 CST), with the retained `base` root explained:
[`cleanup-evidence.md`](../docs/agent-runs/phase-14/cleanup-evidence.md).
