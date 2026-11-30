# ScholarChain architecture

Repository state: commit `a51883b`. Sources are cited per section; `H14-NN` rows are in
[`phase-14/decision-register.md`](agent-runs/phase-14/decision-register.md). **Deployed state: none.**
The runtime was deployed once, in the Phase 14 live window (2026-11-29/30), and never became healthy:
every ECS task exited with code 2 (H14-59). The environment was then destroyed, except the retained
`base` root ([`cleanup-evidence.md`](agent-runs/phase-14/cleanup-evidence.md)). The diagrams below
show the design; each section says what actually ran.

## 1. Build-time (batch) architecture

```mermaid
flowchart LR
  subgraph Sources["datasets/ (bounded samples, manifest)"]
    DBLP[DBLP XML]
    OA[OpenAlex]
    CR[Crossref]
    OR[ORCID]
  end
  subgraph Hadoop["modules/hadoop: 12 MapReduce jobs"]
    H1[dblp-extract / source-normalize / source-rekey / orcid-normalize]
    H2[mention-teams / mention-pairs]
    H3[exact-identifiers / candidate-blocking / candidate-refine]
    H4[candidate-member-join / candidate-pair-features / match-candidates]
  end
  subgraph ER["modules/entity-resolution"]
    E1[scoring, thresholds, conflicts er-v1]
    E2[bounded LLM adjudication, Bedrock, cached]
    E3[identity decisions and clusters]
  end
  subgraph Spark["modules/spark: GraphRun on EMR or local"]
    S1[coauthorship edges per window]
    S2[metrics P C T A M W]
    S3[components, communities, k-core, bridges, paths]
    S4[load manifests: Neptune CSV, DynamoDB, S3 Vectors, S3]
  end
  Sources --> H1 --> H2 --> H3 --> H4
  H4 -- "curated zone: MatchCandidate (no score)" --> E1 --> E2 --> E3
  H2 -- "curated zone: mentions and pairs" --> S1
  E3 -- "derived: identity decisions" --> S1
  S1 --> S2 --> S3 --> S4
```

- Stages exchange data only through files described by `core` contracts; Spark never re-parses raw
  datasets and never imports `hadoop` (CLAUDE.md, "Module boundaries").
- Job list and order: [`phase-04-acceptance-evidence.md`](agent-runs/phase-04/phase-04-acceptance-evidence.md) §3.
- Responsibility split between Hadoop, entity resolution and core: [`docs/agents.md`](agents.md) §3.4.
- Spark on EMR: run e301, emr-spark-8.2.0 (Spark 4.1.3), YARN client mode, 1 primary + 1 core
  m5.xlarge ([`emr-run-report-e301.md`](agent-runs/phase-06/emr-run-report-e301.md) §1, §3).
- Hadoop ran locally in bounded mode; the EMR Hadoop stage exists in the `emr-run` root but no EMR
  Hadoop run is recorded.

## 2. Runtime architecture (as designed; deployed once, never healthy)

```mermaid
flowchart TB
  Client[Client with Bearer API key] --> APIGW[API Gateway HTTP API]
  APIGW -- VPC link, Cloud Map --> QA[query-api]
  APIGW --> JA[jobs-api]
  APIGW --> EA[evidence-api]
  APIGW --> GA[graph-api]
  APIGW --> XA[explain-api]
  QA -- async jobs --> QW[query-worker]
  subgraph Runtime["modules/rag runtime workflow"]
    P[grammar planner] --> R1[graph retrieval]
    P --> R2[semantic retrieval]
    R1 --> F[fusion]
    R2 --> F
    F --> SY[synthesis: Bedrock Claude Haiku 4.5 or offline]
    SY --> V[claim verification against evidence IDs]
  end
  QA --> P
  QW --> P
  R1 --> NEP[(Neptune: coauthorship graph)]
  R2 --> S3V[(S3 Vectors: semantic context)]
  R2 --> TITAN[Bedrock Titan Text Embeddings V2: query embedding]
  V --> DDB[(DynamoDB: runs, sessions, evidence index, audit)]
  EA --> DDB
  EA --> S3[(S3: source records and evidence text)]
  GA --> NEP
  XA --> DDB
```

- Six roles from one jar, selected by `SCHOLARCHAIN_SERVICE_ROLE`
  (`modules/services/src/main/scala/scholarchain/services/Main.scala:21-50`); one ECS service per role
  ([`infra/terraform/README.md`](../infra/terraform/README.md) §14.7).
- Ingress: API Gateway HTTP API, VPC link and Cloud Map; ops endpoints (`/healthz`, `/readyz`,
  `/metrics`) are not routed publicly ([`infra/terraform/README.md`](../infra/terraform/README.md)
  §13.5; `scripts/smoke-test.sh` header, "ops-endpoints").
- Tasks reach AWS services through VPC interface endpoints (`ecr.api`, `ecr.dkr`, `logs`,
  `secretsmanager`, `s3vectors`, `bedrock-runtime`, plus `ssm`, `ssmmessages`, `ec2messages` for the
  loader host) ([`human-commands-f.md`](agent-runs/phase-14/human-commands-f.md) §1).
- With the `aws` backend, a service whose stores or ACTIVE graph run are not usable serves only the
  ops endpoints and stays not ready (`Main.scala:46-50`).
- The live configuration sets `mode = "live"`, a Bedrock block and semantic retrieval over
  `researcher-profile-v1` (Sv14-1, [`option-f-plan.md`](agent-runs/phase-14/option-f-plan.md) §1; file
  `modules/services/src/main/resources/scholarchain/services/application.aws.conf`).
- **What actually ran (real AWS, Phase 14):** the ingress, endpoints, Cloud Map and ECS resources
  were applied (H14-39, H14-55), and the image was scanned and accepted by the scan gate (H14-58).
  No task ever reached RUNNING: every task exited with code 2, `the configuration file cannot be
  read` (H14-58, H14-59; cause inferred, not verified). So no part of this runtime diagram was ever
  exercised live. The workflow inside the `Runtime` box ran only locally, with the `local` role on
  placeholder data ([`local-e2e-validation.md`](agent-runs/phase-14/local-e2e-validation.md), path A).

## 3. Neptune loading path (Phase 14, option D)

```mermaid
flowchart LR
  Laptop[human laptop: storage CLI load-neptune / activate] -- "localhost:8182, /etc/hosts maps the cluster name" --> SSM[SSM port-forwarding session]
  SSM --> LH[loader-host EC2: no inbound, IMDSv2, self-terminates 120 min after boot]
  LH -- 8182 TLS + SigV4 --> NEP[(Neptune cluster, IAM auth)]
  S3G[(S3 graph output e301: Neptune CSV)] -- bulk loader --> NEP
```

Source: [`option-f-plan.md`](agent-runs/phase-14/option-f-plan.md) §1;
[`infra/terraform/README.md`](../infra/terraform/README.md) §14.5 "Option D". The `/etc/hosts` and TLS
behaviour was probed with ListLoaderJobs, which returned 200 OK through the tunnel (H14-46). **This
path ran live:** the loader host was applied, the bulk load of 255,699 records succeeded, and the host
was destroyed afterwards (H14-50).

## 4. Agentic control plane

```mermaid
flowchart TB
  Human[Human architect: prompts, ratification, plans, applies, Git] --> Orch[Orchestrator: main Claude Code session]
  Orch -- work order --> Agents[18 subagents, one owner per path]
  Agents -- "§7 report, BLOCKED-ON" --> Orch
  Guard[guard-dangerous.sh: PreToolUse] -.blocks.-> Agents
  Guard -.blocks.-> Orch
  Stop[verify-tests-ran.sh: Stop and SubagentStop] -.refuses completion.-> Agents
  Orch -- "sbt -batch check (§8.2)" --> Build[sbt check + markTestRun]
  Orch --> Evidence[docs/agent-runs/phase-NN/]
```

Source: [`docs/agents.md`](agents.md) §1, §8.

## 5. Why each major technology is used

| Technology | Reason in this design | Source |
|---|---|---|
| Hadoop MapReduce | Pair expansion is quadratic in team size (a 1000-author paper gives 499,500 pairs); blocking and pair generation partition cleanly by key, with counters and reject outputs per job | assignment :102; `phase-04-acceptance-evidence.md` §3 |
| Spark | Iterative graph algorithms (components, label propagation, k-core, BFS) over the Hadoop outputs without collecting the graph to the driver | `phase-06/human-gate.md` §1; `SPARK.md` |
| Neptune | Neighborhood and path queries at runtime over the stored graph; IDs equal the Spark output IDs | `phase-07/human-gate.md` §1 |
| DynamoDB | Keyed run, session, evidence-index and audit records with GetItem or Query access only | `phase-07/human-gate.md` §1; `STORAGE.md` §4 |
| S3 Vectors | Semantic context retrieval with model-version binding; long text kept in S3 behind a hashed pointer | `phase-08/human-gate.md` §1 |
| S3 | Source records, graph outputs, evidence text; the only input zone between stages | CLAUDE.md "Architecture invariants" |
| Bedrock | Titan V2 for embeddings; Claude Haiku 4.5 for bounded ER adjudication and answer synthesis | `phase-05-live-verification-record.md`; H14-27 |
| ECS Fargate + API Gateway | Independently scalable services in private subnets, one public HTTP API | `infra/terraform/README.md` §13.5, §14.7 |
| Terraform | Every resource reviewed as a plan and applied by the human (D2) | `infra/terraform/PLANNING.md` |

The rows describe the design. Live, Neptune, DynamoDB, S3 Vectors and Bedrock Titan were used for
loading and ingest only (H14-43, H14-50, H14-54); ECS Fargate and API Gateway were applied but no task
ever served a request (H14-59); Bedrock Claude Haiku 4.5 was used live only for Phase 5 ER
adjudication, never for answer synthesis.
