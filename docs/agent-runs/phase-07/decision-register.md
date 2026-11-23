# Phase 7 decision register

Assembled by the orchestrator. Human decisions are quoted from the human's messages in the session.
The orchestrator's interpretations are listed separately; the human may override any of them.

## Human decisions

- **B-25. AWS budget ceiling (human, 2026-11-23; standing, all phases).** Verbatim:
  > "AWS BUDGET CONSTRAINT: The human's project spending ceiling is $25 total. The last observed AWS
  > Billing figure was $0.05, but billing is delayed and the current actual total is not verified.
  > Before proposing or performing any billable AWS action, inventory existing costs, estimate
  > incremental and ongoing costs, account for billing lag, and present a conservative total-budget
  > forecast. Do not create, deploy, or leave running Neptune, EC2, EMR, OpenSearch, or other
  > billable services without my separate explicit approval. Prioritize local implementation and
  > tests. If projected total spending might exceed $25, stop and escalate to me. Treat $25 as a
  > human-controlled budget limit, not an AWS-enforced spending cap."
  - Restated in the Phase 7 work order (`prompt.md` §2): the $25 includes all prior spending.
  - Forecast at the start of Phase 7 (orchestrator, 2026-11-23, no AWS calls): at most about $0.50
    spent or committed (Billing showed $0.05; EMR run e301 estimated at about $0.12), plus under
    $0.01 per month for the retained S3 bucket and `base`. Not a verified bill.
- **P7-0. Authorization (human, 2026-11-23, `prompt.md`).**
  - **Allowed:** Phase 7 local implementation through the owning agents; local tests; reviews and
    repairs; Terraform source, `fmt` and static `validate`; AWS documentation lookups through the
    approved documentation tools; evidence under `docs/agent-runs/phase-07/`.
  - **Not allowed tonight:** any AWS resource creation, change, load or deletion; any live AWS
    request that could incur charges (including `terraform plan`, which the work order lists as an
    "unapproved live plan"); EMR, EC2, Neptune or OpenSearch; Terraform apply or destroy; paid LLM
    or embedding calls; executing the AWS integration tests; Git writes; human-only approvals;
    Phase 8 work (embedding generation, index population).
- **Phase 6 carry-over:** Neptune scope for AuthorMention vertices and `RESOLVES_TO` edges is
  decided in Phase 7 (Phase 6 register, round 2). The human asked for options, tradeoffs and a
  recommendation, and no silent scope expansion (`prompt.md` §5). **Decided: H7-1 below.**
- **H7-1. AuthorMention and `RESOLVES_TO` in Neptune (human, 2026-11-23).** Verbatim:
  > "I approve **H7-1 Option A** for the current Phase 7 implementation: keep AuthorMention
  > vertices and RESOLVES_TO edges in the durable S3/Parquet exports, without adding them to
  > Neptune at this stage.
  >
  > This is a scoped deferral, not permanent removal. Record the README compliance risk, and
  > require reconsideration of Option C before the first full-scale Neptune load in Phase 14."
  - **README compliance risk (recorded as required).** README :1374 lists `RESOLVES_TO` among
    the Neptune relationships to load, qualified by "as required by the implemented graph model".
    Option A relies on that qualifier; a strict reading of the requirement could count the
    omission against the project. Mitigation: mentions and `RESOLVES_TO` stay in the Phase 6
    Parquet exports (`nodes/type=author-mention`, `edges/type=resolves-to`) and are served at
    runtime through the DynamoDB `EntityLinkCache` (STORAGE.md §4.2), loaded by
    `EntityLinkLoader` (H7-3).
  - **Carry-forward obligation:** reconsider Option C (mentions of `SINGLETON_UNDECIDED`
    researchers and their `RESOLVES_TO` edges) **before the first full-scale Neptune load in
    Phase 14.** Switching later needs a Neptune CSV export for both types (spark-engineer, or core
    header constants by domain-engineer) and a fresh graph load.
- **H7-2. Other graph-model gaps (human, 2026-11-23).** Verbatim: "I also approve deferring
  DatasetSnapshot, DERIVED_FROM, SUPPORTED_BY, and TextChunk graph-model additions. TextChunk
  should be revisited in Phase 8." Carry-forward: TextChunk revisited in Phase 8.
- **H7-3. EntityLinkLoader now (human, 2026-11-23).** Verbatim: "Build EntityLinkLoader now, as a
  Phase 7 follow-up, using storage-engineer under its normal file ownership. Include tests for
  idempotency, ambiguous researcher identities, source references, and failure handling. Then run
  `sbt -batch check`, obtain independent code-reviewer approval for the follow-up, and update the
  Phase 7 evidence, decision register, and human-gate draft." Restrictions unchanged: no AWS
  operations, paid resources, or Terraform apply/destroy; no Git staging, commits, pushes or tags;
  budget $25 total; Phase 7 not marked accepted without the human's explicit approval. Work
  order S7-5.

## Orchestrator interpretations (routine; the human may override)

- **O1. No containers.** Docker is not installed on this machine (`which docker`: not found). Local
  tests use in-memory fakes behind the storage ports; test containers (DynamoDB Local, MinIO) are
  not used. Recorded as a limitation.
- **O2. Dependency alignment.** The AWS SDK for Java 2.x core is already on the build at 2.46.8
  (through `anthropic-java-bedrock`). New service clients (S3, DynamoDB, S3 Vectors, Neptune data)
  are proposed at that same version, so the build sees one SDK version. Parquet reading, if needed
  by the loaders, is proposed at parquet 1.16.0 and Hadoop 3.4.2, the versions Spark 4.1.3 uses
  (`spark-parent_2.13` 4.1.3 POM: `parquet.version` 1.16.0, `hadoop.version` 3.4.2). Build changes
  are build-engineer's (structure) after storage-engineer's design names the need.
- **O3. Order.** Design first (storage-engineer writes `modules/storage/STORAGE.md`, Markdown only,
  with AWS limits from the documentation tools); then build-engineer adds dependencies; then
  storage-engineer implements in steps; then a cross-module local integration suite (test-engineer,
  `tests/**`) runs a Phase 6 `GraphRun` fixture into the storage loaders and fakes, for gates 2
  and 3; then infra-engineer writes Terraform source (fmt and validate only); then code review and
  repairs. One editing agent at a time (`docs/agents.md` §8.3).
- **O4. AWS integration tests.** Tests that need AWS carry the existing MUnit tag `RequiresAws`,
  which `sbt check` excludes in every project (`build.sbt`). A run path may be prepared, guarded by
  an explicit profile, but no agent runs it. Running it needs a separate human approval with a
  cost forecast (B-25).
- **O5. Scope questions needing new stable-ID formulas or graph-scope expansion** (AuthorMention
  and `RESOLVES_TO` in Neptune; `DatasetSnapshot` vertices with `DERIVED_FROM`; `SUPPORTED_BY`;
  `TextChunk`) are documented with options and a recommendation and left to the human. New stable-ID
  formulas also need the human's sign-off (`docs/agents.md` §4, Phase 3 gate). Unaffected work
  continues.
- **O6. OpenSearch** is not implemented. STORAGE.md records why (README :2328-2349, B-25).
- **O7. Sources of truth.** README :1350-1433 (Phase 7), :640-668 (graph model), :2295-2349 (S3
  Vectors and OpenSearch design), :1434 onward (Phase 8 boundary); `modules/spark/SPARK.md` §8k-§8l;
  `modules/core` contracts (`GraphRecords`, `Records`, `NeptuneCsv`, `LoadManifest`).
- **O8. AWS documentation without the aws-docs MCP server.** S7-0 returned BLOCKED-ON: `uvx` is
  not installed (`which uvx uv`: not found), so the `aws-docs` server (`.mcp.json`, started by
  `uvx`) never started, and no agent had the documentation tools. Installing `uv` is the human's
  prerequisite (`docs/agents.md` §9) and is not done by agents. Instead, the orchestrator reads the
  public AWS documentation pages and Maven Central listings with read-only web-fetch agents (no AWS
  account access, no cost), and archives what each page says, with its URL and fetch date, in
  `aws-docs-verification.md`. storage-engineer then cites that file in STORAGE.md. This is a
  substitute for the approved tool, not the tool; the human may require a recheck with `aws-docs`.
- **O9. Design-review rulings (R-D7).** Parquet and shaded Hadoop jars in `Optional` scope on the
  storage project (no new module); Terraform creates the vector indexes and storage only checks them
  with `describeIndex`; no TTL on anything a claim cites. (Recorded in `progress-ledger.md`.)
- **O10. Design approved for implementation** after R-D7-2 APPROVE; its MINOR and NIT findings were
  folded into S7-1.
- **O11. S7-2 guard block (B10).** After a blocked grep/sed post-processing pipe, the agent ran the
  work order's own plain `storage/test` command; ruled acceptable because it is the order's
  validation command, not a rephrasing of the blocked text.
- **O12. `RequiresAws` bounds as implemented** (8 objects under 10 bytes; run-ledger table plus one
  registry claim test) are no larger in cost than STORAGE.md §9; S7-4 aligned §9 with the code.
- **O13. S7-3 guard block (B10).** The follow-up read with a pattern without a dot before a glob is
  the workaround `docs/agents.md` §8 documents for B10; acceptable.
- **O14. R-P7 findings:** repair all (repair-01, repair-02, repair-03).
- **O15. R-P7-2 NITs** (NIT-1 `serviceCode` cleaning bypassed in `StoreError.message`; NIT-2 no
  negative tests for the adoption filter; NIT-3 load adopted when no `sourceUri` is returned) left
  open for before the first `RequiresAws` window.
- **O16. R-P7-3 findings (follow-up S7-5).** As with O14, the code-level findings are repaired
  (repair-04: MINOR-1, MINOR-3, NIT-1, NIT-2, NIT-3, NIT-5); MINOR-2 is documented only, because
  how a load treats Phase-6-tolerated mention violations was a policy choice for the human
  (H7-4, since decided: strict failure); NIT-4, NIT-6, NIT-7 left open.
- **O17. R-P7-4 NITs.** NIT-A and NIT-B (`review-R-P7-4.md`) left open, with R-P7-3 NIT-4, NIT-6
  and NIT-7, for storage-engineer before the first real `load-entity-links`; the reviewed code stays
  as reviewed.

## Final human decisions and local acceptance authorization (human, 2026-11-23)

Quoted from the human's message "ScholarChain — Phase 7 Human Decisions and Local Acceptance".

- **H7-1 confirmed:** "Confirm previously approved Option A. Keep AuthorMention and RESOLVES_TO in
  durable S3/Parquet exports, excluding them from Neptune for Phase 7. Reconsider Option C before
  the first full-scale Neptune load in Phase 14."
- **H7-2 confirmed:** "Confirm the previously approved deferral of DatasetSnapshot, DERIVED_FROM,
  SUPPORTED_BY, and TextChunk graph-model additions. Revisit TextChunk in Phase 8."
- **H7-3 accepted:** "Accept the completed EntityLinkLoader implementation and its successful
  independent review."
- **H7-4 decided (strict failure):** "Approve the existing strict failure behavior for malformed or
  unresolved mentions. Do not change the loader's implementation merely to adopt skip-and-report
  behavior. Document the distinction from Phase 6's tolerated integrity violations."
  - **Distinction (recorded):** Phase 6 *tolerates* `MENTION_WITHOUT_WORK` and
    `MENTION_WITHOUT_RESEARCHER`: it records them as integrity violations and still completes the
    graph run, because the researcher-level graph stays valid. The entity-link load is *strict*:
    any mention without exactly one `RESOLVES_TO` edge, or otherwise malformed, fails the whole
    load (`VALIDATION_FAILED`) before any write, so the runtime lookup table is never partial.
    Operators check the Phase 6 violation counters first; such a run needs an upstream fix (or a
    new human decision) before its entity links can be loaded. STORAGE.md §4.2 and §15.2 updated by
    storage-engineer (S7-6).
- **H7-5 AWS documentation substitute (O8) accepted:** "Accept the archived public AWS
  documentation as sufficient for the local Phase 7 implementation. Reverify relevant assumptions
  before live deployment." Carry-forward: reverify the STORAGE.md §14 items (29) and the cited
  `aws-docs-verification.md` facts before any live deployment.
- **H7-6 OpenSearch excluded:** "Approve its exclusion from Phase 7 under the $25 total AWS budget.
  Record any future-phase requirement separately; this is not permission to omit mandatory
  final-project functionality without disclosure."
  - **Future-phase requirement (recorded separately):** README calls OpenSearch optional
    throughout (:161, :199, :277, :1398-1401, :1814, :2328-2337) and lists an "OpenSearch hybrid
    hot tier with measured routing policy" at :3160 (a possible extension); the storage rubric row
    (:3036) asks for "optional OpenSearch discipline". If OpenSearch is not built in a later phase,
    the final report must disclose that it was omitted and why (budget B-25; README :2337, :2747).
- **H7-7 QuerySession retention deferred to Phase 10:** "Defer the final retention-policy decision
  to Phase 10. Do not expire evidence referenced by answers in the meantime." The current code
  refuses a TTL on any cited `PLAN#`/`ANSWER#` item and enables no TTL (STORAGE.md §4.3).
- **H7-8 AWS integration deferred:** "Defer all live AWS integration tests. Mark the corresponding
  acceptance criterion PARTIAL / NOT RUN, not PASSED. No AWS operations are authorized."
- **H7-9 Review NITs deferred:** "Accept deferral of the documented nonblocking nits until before
  the first real AWS load. Preserve their exact references and owners." (Listed in `human-gate.md`
  §5a with references and owners.)
- **H7-10 Rulings O1-O17:** "Review and summarize every ruling, identifying any that conflicts with
  these decisions, course requirements, security rules, or the $25 budget. Do not interpret this
  instruction as blanket approval of unreviewed rulings. Escalate any substantive conflict."
  Review: `rulings-review-O1-O17.md`.
- **Local acceptance authorization:** "If there are no unresolved blockers, record **HUMAN
  ACCEPTED — LOCAL IMPLEMENTATION ONLY; AWS INTEGRATION DEFERRED**, reflecting this
  authorization. Do not claim that live AWS validation occurred." Standing: no agent Git writes; no
  AWS operations; $25 budget; Phase 8 not started until the human finishes the Phase 7 Git
  checkpoint.
