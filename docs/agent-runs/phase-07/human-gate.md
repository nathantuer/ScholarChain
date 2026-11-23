# Phase 7 human gate

> **STATUS (2026-11-23): HUMAN ACCEPTED — LOCAL IMPLEMENTATION ONLY; AWS INTEGRATION DEFERRED.**
>
> Recorded by the orchestrator under the human's explicit authorization of 2026-11-23 ("If there
> are no unresolved blockers, record HUMAN ACCEPTED — LOCAL IMPLEMENTATION ONLY; AWS INTEGRATION
> DEFERRED, reflecting this authorization. Do not claim that live AWS validation occurred."). The
> orchestrator found no unresolved blocker (§8).
>
> - **No live AWS validation occurred.** No AWS resource was created, no AWS request was made, no
>   Terraform plan, apply or destroy ran, and no `RequiresAws` test ran.
> - **Gate item 6 is PARTIAL / NOT RUN**, not passed.
> - **Phase 7 commit: none yet.** The human stages, commits and pushes, then records the hash in
>   `commit.txt` and below.
>
> Legend: ☑ = done (observed by the orchestrator, or decided by the human) · ☐ = outstanding.

- **Phase:** 7, storage adapters and loading (README lines 1350-1433).
- **Base commit:** `f4123d5` (= `origin/main` at start; Phase 6 accepted).
- **Records:**
  - Work order (verbatim): `prompt.md`.
  - Decisions: `decision-register.md` (human decisions H7-1 to H7-10; rulings O1-O17).
  - Rulings review: `rulings-review-O1-O17.md`.
  - Progress: `progress-ledger.md`.
  - Staging list: `staging-manifest.md`.

## 1. README Phase 7 gate (README :1424-1431)

| Gate item | Status | Evidence |
|---|---|---|
| Long text is not stuffed into vector metadata. | **PASS (local)** | `VectorValidationSuite` (budgets at the limit and one byte over); T7 gate 1 test on Spark output (`test-report.md`); metadata holds `textS3Uri` and `textHash`, text in ordinary S3 |
| Neptune graph identifiers match Spark output identifiers. | **PASS (local)** | T7 gate 2: graph ID sets equal the Spark Parquet IDs byte for byte, except the author-mention nodes and resolves-to edges (H7-1 Option A); `NeptuneLoaderSuite` ID-equality test |
| COAUTHORED_WITH edges can be traced to supporting work evidence. | **PASS (local)** | T7 gate 3 (each edge → `CoauthorEdge` row → supporting `Work` vertices and both `AUTHORED` edges); `NeptuneCsvValidator` rejects a broken trace before any load |
| DynamoDB keys support stated access patterns. | **PASS (local)** | STORAGE.md §4 (keys and access patterns); T7 gate 4 (GetItem or Query only, never a scan); `QueryPagingSuite`; `EntityLinkCache` lookups are bounded Queries (`EntityLinkLoaderSuite`, R-P7-3 answer 2) |
| Loaders are idempotent. | **PASS (local)** | T7 gate 5 (same-run reload leaves every fake store byte-identical; other run refused for Neptune and S3 Vectors); loader suites (created = N, then unchanged = N), including `EntityLinkLoaderSuite` (created 7, then unchanged 7, byte-identical) |
| AWS integration tests are bounded and separately enabled. | **PARTIAL / NOT RUN** (H7-8) | Written and bounded (S3ObjectStoreIT, DynamoDbTableIT, NeptuneIT, S3VectorsIT), tagged `RequiresAws`, excluded by `sbt check` in every project, enabled only with explicit environment variables. **Not run:** deferred by the human; no AWS operation authorized. |
| The reviewer approves schema and failure-handling behavior. | **PASS (review)** | R-P7 APPROVE ("Schema and failure handling are approved, with the findings below"); repairs 01-03; R-P7-2 APPROVE; EntityLinkLoader follow-up: R-P7-3 APPROVE ("I approve the schema and the failure handling of the S7-5 follow-up"), repair-04, R-P7-4 APPROVE (see §3) |

Mocks and fakes are not AWS:

- Items 1-5 pass only on in-memory fakes that model documented behaviour.
- The AWS behaviours the design relies on but the documentation does not state are listed in
  STORAGE.md §14. Only the `RequiresAws` suites check them, and those have not run.

**Required runs (README :1420):**

- ☑ **`sbt check`**, run by the orchestrator on the final tree (2026-11-23, after S7-6, which changed
  Markdown only): exit 0.
  - Projects: 654, 147 (1 ignored), 44, 486, 257, 457 (4 ignored).
  - Totals: **2,045 passed, 0 failed**.
  - `inputs-sha256=a5f21b1c2595dc454e1ef248237c6e6ea93b7cde1af1e613e47e63b21727513b` over 563
    relevant files. This is identical to the check after repair-04, so the result is valid for the
    current source tree.
- ☑ **Bounded local storage integration suite** (T7): 10 of 10. The EntityLinkLoader is covered by
  the module's 30-test `EntityLinkLoaderSuite`.
- ☐ **Bounded AWS storage integration suite:** deferred (H7-8), NOT RUN.

## 2. What was reviewed

- **Design reviews:** R-D7 (REQUEST-CHANGES), then R-D7-2 (APPROVE).
- **Implementation reviews:**
  - R-P7 (APPROVE, 6 MINOR, 5 NIT), repairs 01-03, then re-review R-P7-2.
  - S7-5 follow-up: R-P7-3 (APPROVE), repair-04, then R-P7-4 (APPROVE).
- **Agent reports:** `agent-report-*.md`. **Tests:** `test-report.md`.
- **AWS facts:** `aws-docs-verification.md`, the public documentation read under O8.
  - Accepted for the local implementation (H7-5).
  - Must be reverified before live deployment.

## 3. Review status

| Review | Verdict |
|---|---|
| R-D7 (design) | REQUEST-CHANGES: 3 MAJOR, 10 MINOR, 6 NIT; fixed in S7-0R2 |
| R-D7-2 (design) | APPROVE: 2 MINOR, 3 NIT; folded into S7-1 |
| R-P7 (implementation) | APPROVE: 6 MINOR, 5 NIT; repaired in repair-01 and repair-02 |
| repair-03 | a defect found during repair-01 (AWS error codes made load reports invalid), fixed |
| R-P7-2 (focused re-review) | APPROVE: 0 BLOCKER, 0 MAJOR, 0 MINOR, 3 NIT (`review-R-P7-2.md`) |
| R-P7-3 (S7-5 EntityLinkLoader) | APPROVE: 0 BLOCKER, 0 MAJOR, 3 MINOR, 7 NIT (`review-R-P7-3.md`); repaired in repair-04 except MINOR-2 (decided by H7-4, documented in S7-6) and NIT-4, 6, 7 |
| R-P7-4 (final re-review of the final code) | **APPROVE: 0 BLOCKER, 0 MAJOR, 0 MINOR, 2 NIT** (`review-R-P7-4.md`) |

- **Latest verdicts:** the latest review of every code area is APPROVE with no outstanding BLOCKER
  or MAJOR finding. That is R-P7-2 for the repairs 01-03 areas and R-P7-4 for the EntityLinkLoader.
- **No code changed after R-P7-4.** S7-6 changed STORAGE.md wording only (§4.2, §15.2), recording
  H7-4. The test-input hash is unchanged.

## 4. Human decisions (all recorded verbatim in `decision-register.md`)

1. ☑ **H7-1 AuthorMention and `RESOLVES_TO`:** Option A, confirmed.
   - They stay in S3/Parquet, not in Neptune, for Phase 7.
   - Option C is reconsidered before the first full-scale Neptune load in Phase 14.
2. ☑ **H7-2 Graph-model gaps:** deferral confirmed. TextChunk is revisited in Phase 8.
3. ☑ **H7-3 EntityLinkLoader:** accepted, with its independent review.
4. ☑ **H7-4 Mention violations:** strict failure approved; loader unchanged.
   - The distinction from Phase 6's tolerated integrity violations is documented in STORAGE.md §4.2
     and §15.2 (S7-6) and in the register.
5. ☑ **H7-5 AWS documentation substitute:** accepted for the local implementation. Reverify before
   live deployment.
6. ☑ **H7-6 OpenSearch:** excluded from Phase 7 under B-25. The future-phase disclosure obligation
   is recorded in the register.
7. ☑ **H7-7 QuerySession retention:** deferred to Phase 10. Nothing that answers cite expires in the
   meantime.
8. ☑ **H7-8 AWS integration:** deferred. Gate item 6 is PARTIAL / NOT RUN, and no AWS operation is
   authorized.
9. ☑ **H7-9 Review NITs:** deferred until before the first real AWS load (§5a).
10. ☑ **H7-10 Rulings O1-O17:** reviewed in `rulings-review-O1-O17.md`.
    - No substantive conflict was found.
    - Two disclosed tensions: O8 (now resolved by H7-5) and O11.
    - Not a blanket approval: the rulings remain open to your override.

## 5. Remaining risks (accepted with the local-only scope)

- **AWS behaviours unverified.** Everything AWS-specific stays unverified until the `RequiresAws`
  suites run (STORAGE.md §14, 29 items). This includes:
  - Neptune reload semantics;
  - `PutVectors` overwrite behaviour;
  - DynamoDB conditional-write details;
  - several IAM behaviours.
- **Neptune client.** The Neptune path needs an in-VPC client that is not designed yet (README
  `infra/terraform` §10.3).
- **`ACTIVE` entry.** Nothing can set the runtime's `ACTIVE` registry entry in Phase 7 (STORAGE.md
  §15.2).
- **README compliance risk (H7-1).**
  - README :1374 lists `RESOLVES_TO` among the Neptune relationships, qualified by "as required by
    the implemented graph model".
  - Option A relies on that qualifier, so a strict reading could count the omission.
  - Mentions stay in S3 Parquet and are served through `EntityLinkCache`.
- **OpenSearch disclosure (H7-6).** If OpenSearch is not built in a later phase, the final report
  must disclose the omission and the reason.
- **EntityLinkLoader limits.**
  - Tested on fakes only. Its GraphNode/GraphEdge decoders have never read Spark- or EMR-written
    files.
  - It builds `mention:`, `name:` and `orcid:` keys only. `dblp-pid:` and `openalex:` need
    curated-zone records.
  - Under H7-4, a Phase 6 run with any tolerated mention violation cannot have its entity links
    loaded until the data is fixed upstream.
- **Vector index sources.** The `paper-abstract-v1` index has almost no Phase 6 source (4 work
  summaries), and `topic-institution-summary-v1` has no institution summaries. Community "dominant
  topic" is a gap.
- **No test containers.** Docker is not installed, so all local tests use fakes.
- **Agent stalls and test collisions.** Agent sessions stalled repeatedly, and two `sbt check` runs
  were lost: the agent's runs were killed in the background, and one orchestrator run hung on a
  vanished test JVM. Every acceptance rests on the orchestrator's own completed quiet-tree check.
- **Guard over-blocks.** Agents hit over-blocks several times (B10 and one secret-path over-block).
  None was retried. The documented workarounds are noted in rulings O11 and O13.

### 5a. Deferred review NITs (H7-9): to fix before the first real AWS load

| Review | NIT | Reference | Owner |
|---|---|---|---|
| R-P7-2 | NIT-1: serviceCode `clean` limit bypassed; raw service code unsanitised in `StoreError.message` | `IssueCodes.scala:31-38`; `AwsErrors.scala:103`; `S3VectorsStore.scala:59` (`review-R-P7-2.md` line 39) | storage-engineer |
| R-P7-2 | NIT-2: no test pins the adoption filter's negative cases at `priorLoads` level | `review-R-P7-2.md` line 40 | storage-engineer |
| R-P7-2 | NIT-3: `adoptOrSubmit` adopts when Neptune returns no sourceUri (`forall`) | `NeptuneLoader.scala:450` | storage-engineer |
| R-P7-3 | NIT-4: edge decode errors discarded; a mention can be rejected for two reasons | `EntityLinkLoader.scala` (`mutable.Set.empty`, R-P7-4: line 338); STORAGE.md "one reason per root cause" | storage-engineer |
| R-P7-3 | NIT-6: item `schemaVersion` stays 1 after `evidenceIdsOmitted` was added | `EntityLinkCache.scala:85` | storage-engineer |
| R-P7-3 | NIT-7: `status` cannot show the entity-link `RUN#` state | `StorageLoadMain.scala:325`; STORAGE.md §4.2 | storage-engineer |
| R-P7-4 | NIT-A: `INVALID_ENTITY_LINK` detail can echo an off-contract source record ID | `EntityLinkCache.scala:65`; `EntityLinkLoader.scala:680-682`; Suite:523 | storage-engineer |
| R-P7-4 | NIT-B: retitled test does not assert "nothing written" for `MANIFEST_NOT_FOUND` | `EntityLinkLoaderSuite.scala:650-658` | storage-engineer |

Line numbers are the reviewers' at review time; the code has not changed since R-P7-4.

## 6. Cost and future AWS integration (B-25; not authorized)

- **Forecast.** About $0.50 or less spent or committed. Billing last showed $0.05, which is not a
  verified bill. No Phase 7 action added AWS cost.
- **A future bounded run needs a separate human approval.** Its plan, estimated from N. Virginia
  example prices (`aws-docs-verification.md` V10):
  - S3: under $0.01.
  - DynamoDB: under $0.01.
  - S3 Vectors: under $0.001.
  - Neptune: last, with its own approval. About $0 with the free trial (eligibility unknown), or
    under $0.35 per hour. A forgotten cluster costs about $8 per day.
- **Prerequisites before that run:**
  - name your role in `trusted_principal_arns`;
  - choose the Neptune client inside the VPC;
  - set a stop time;
  - reverify the documentation assumptions (H7-5);
  - fix the §5a NITs.

## 7. Acceptance record

> **HUMAN ACCEPTED — LOCAL IMPLEMENTATION ONLY; AWS INTEGRATION DEFERRED.**
>
> - **Authorization:** the human's message of 2026-11-23, "ScholarChain — Phase 7 Human Decisions
>   and Local Acceptance".
> - **Decisions:** H7-1 A; graph-model gaps deferred; H7-4 strict failure; O8 documentation
>   substitute accepted for local work; OpenSearch excluded; QuerySession retention deferred to
>   Phase 10; AWS integration deferred (gate item 6 PARTIAL / NOT RUN); NITs deferred; rulings
>   reviewed.
> - **Not claimed:** no live AWS validation occurred.

- Reviewer (authorizing human): the repository's human owner (sole Git author, CLAUDE.md rule 10).
- Date: 2026-11-23.
- Accepted commit hash: **pending the human's commit**; record it here and in `commit.txt`.

## 8. Blocker check (orchestrator, 2026-11-23)

| Check | Result |
|---|---|
| Latest full test run valid for the current tree | ☑ exit 0, 2,045 passed, 0 failed; current hash equals the tested hash (`a5f21b1c…513b`) |
| Final code independently reviewed, no BLOCKER or MAJOR open | ☑ R-P7-4 APPROVE (0/0/0/2 NIT); R-P7-2 APPROVE (0/0/0/3 NIT) |
| Human decisions recorded | ☑ H7-1 to H7-10 |
| Working tree hygiene | ☑ `git diff --check` exit 0; no file over 150 KB; `.terraform/` directories ignored; no Terraform state or variable-value files among the new files |
| Credentials and sensitive configuration | ☑ none found (access-key, token, private-key, account-ARN and hardcoded-password patterns all empty); the example config holds placeholders only (`000000000000` account) |
| Grading-agent or reviewer-directed instructions | ☑ none found in any changed or new file |
| AI attribution trailers | ☑ none (`Co-Authored-By` appears only in your verbatim prohibition and in a scan note) |
| Unresolved blockers | **None** |
