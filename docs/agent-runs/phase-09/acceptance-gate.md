# Phase 9 final human acceptance report

Phase 9: runtime collaboration-analysis agents. **Local, offline implementation.** No live AWS, Bedrock,
Neptune, DynamoDB or S3 runtime validation has been run or passed. No Git staging or commit has been
performed. Phase 10 has not been started. AWS and paid-model spend in Phase 9: $0.

**Status: ACCEPTED by the human on 2026-11-26 (G9-16)** as a local implementation with the recorded
correctness limitations (§5) and deferred AWS integration (§7). The human completed the file-name
security check (§6) and the working-tree status review; both pass. That satisfies the only outstanding
condition of R-P9-6, whose reviewer stated it would APPROVE under L9-4..L9-7, NIT-1 and NIT-2 once the
check was recorded. The Phase 10 entry requirements and all deferred repairs (`deferred-backlog.md`)
remain binding.

Records: decisions `decision-register.md` (G9-1..G9-15, authoritative); events `progress-ledger.md`;
deferred items and Phase 10 entry requirements `deferred-backlog.md`; work orders `work-orders/`; agent
reports `agent-reports/`; reviews `reviews/`.

## 1. Sequence executed

Implementation: D9-1 → S9-1 → R-C9 (REQUEST-CHANGES) → D9-2 → S9-2 → R-C9-2 (APPROVE) → R9 → T9 → R9-2 →
R-P9 (REQUEST-CHANGES) → R9-3 → D9-3 → T9-2 → R9-4 → R-P9-2 (APPROVE) → R9-5 → R-P9-3 (APPROVE).

Closing sequence (G9-1..G9-9): D9-4 → check → R9-6 → T9-3 → R9-7 → T9-4 → check → R-P9-4 (REQUEST-CHANGES)
→ R9-8 → D9-5 → T9-5 (FAILED) → R9-9 → G9-10 → R9-10 → T9-6 → check → R-P9-5 (REQUEST-CHANGES, stop rule) →
G9-11..G9-15 → R-P9-6 (final verdict, §4).

One editing agent at a time throughout. Every COMPLETE was accepted only after the orchestrator's own
`sbt -batch check` (§8.2). No source, test, prompt or contract file has changed since the final check.

## 2. Actual test results (final orchestrator check)

`sbt -batch check`: **exit 0**, 1,680 s, 2026-11-25 22:11-22:38 local. `markTestRun` inputs-sha256 =
`c3e4d85c5f7e5b727d9044375521409f896b52309dffd722bc0a1e0c449f9f65` (671 files). The test marker still
holds this hash (read 2026-11-26; timestamp 2026-11-26T04:38:52Z).

| Project | Passed | Failed | Ignored |
|---|---|---|---|
| core | 558 | 0 | 0 |
| storage | 578 | 0 | 4 |
| rag | 237 | 0 | 3 (Phase 8 live ITs) |
| tests (cross-module, incl. 177 Phase 9 runtime tests) | 243 | 0 | 0 |
| other projects, unchanged in Phase 9 | 654 + 257 + 147 | 0 | 1 |
| **Total** | **2,674** | **0** | **8** |

Python dataset tests: 378 OK. Log: session scratchpad `check-final3.log` (not archived in the repository).

## 3. Benchmark results (independent test-engineer oracle, H9-3)

- Questions: **36 / 36 passed**, all 11 categories.
- Deterministic graph retrieval: **356 / 356** checks. Semantic retrieval: **21 / 21** checks (stub
  retriever; descriptive context never cited as a metric).
- Cross-module runtime tests: **177 / 177**.
- These results cover the benchmark wordings and the tested wordings only. They do **not** show that
  arbitrary natural-language ranking questions are answered correctly (§5, L9-4 and L9-5).

## 4. Independent reviewer verdict

**R-P9-6 (final, code-reviewer, read-only): BLOCKED-ON the human for one check only, the file-name secret
check, which the guard blocked for both the reviewer and the orchestrator. The reviewer would APPROVE Phase
9 under limitations L9-4..L9-7, NIT-1 and NIT-2 once you record that check.** Its findings:
- The recorded limitations match R-P9-5. No wording claims arbitrary ranking questions are supported.
  Minor missing details were added to `deferred-backlog.md`.
- No source changed since R-P9-5. Ownership: PASS.
- `runtime.example.conf` contains placeholders only. No env-type file is among the Phase 9 paths.
- New **MINOR-A** (recorded, not repaired, G9-15): RAG.md:726-728 and comments at QueryPlanner.scala:530
  and :727 overstate the guarantee ("no question word is ever dropped"). L9-4 and L9-5 contradict that
  claim. Until it is corrected, `deferred-backlog.md` item 5 and the decision register govern.

Earlier verdicts: R-C9 and R-P9 REQUEST-CHANGES (repaired); R-C9-2, R-P9-2 and R-P9-3 APPROVE; R-P9-4
REQUEST-CHANGES (repaired); R-P9-5 REQUEST-CHANGES (decided in G9-11..G9-14). R-P9-5 also confirmed:
- the allowed-evidence table is pinned by a literal 28-row test;
- the injection-test revision is not a safety weakening;
- no regression.

## 5. Unresolved limitations

**Correctness limitations: ranking questions are not fully supported.**
- **L9-4 (R-P9-5 MAJOR-1, G9-11):** qualifiers made only of structural words are absorbed. Examples:
  "Which researchers in the largest community / in the largest connected component / with only one paper /
  who are among the top 10 by publications have the most distinct coauthors?" and "…? Show only those in
  the largest community." Each can return an **unfiltered ranking marked VERIFIED**. This was found by
  reading the code; no test exercises it.
- **L9-5 (R-P9-5 MAJOR-2, G9-11):** quoted or bracketed qualifiers are not read, including curly brackets
  and the pre-nominal position. Examples: 'Which "graph mining" researchers …' and "[graph mining only]"
  return an unfiltered ranking marked VERIFIED.
- **Phase 10 entry requirement (G9-11):** the affected ranking queries must be restricted before the
  runtime is exposed through Phase 10.
- **L9-6 (R-P9-4 MINOR-3, G9-13):** this is a deferred correctness repair. The intended ranking metric is
  the one named after "by", but today the first metric mentioned wins. Examples: "most prolific … by
  distinct coauthors" ranks by publication count; "researchers with the largest teams" and "researchers
  with the most papers" also pick up the wrong key. Ambiguous or conflicting metric requests are **not**
  reliably supported.
- **L9-7 (R-P9-5 MINOR-1, G9-14):** two residue gaps exist on the LLM planner path, which is disabled
  (H9-1). They must be repaired and independently validated before the live planner is enabled.

**Other recorded limitations**
- **L9-1:** topic-restricted metrics are not computed. Filters select eligibility only, over the whole
  window.
- **L9-3 (G9-7):** undecided identities carry IDENTITY_NOT_FOUND, which will mislead Phase 10 API
  consumers. About 111 of 2,105 e301 researchers cannot be asked about by name but do appear in rankings.
- **m7:** the 5,000-candidate cap makes full-dataset filtered rankings incomplete, so no rank is stated
  for them.
- **Over-refusal (G9-10):** this costs availability, not correctness. Legitimate wordings that are refused:
  - "researchers who publish on graph mining …";
  - "researchers (graph mining only) …";
  - "researchers who are employed at Eastlake Institute …";
  - the matching LLM plan;
  - ranking questions with appended injection text;
  - unusual adjectives ("senior", "European").
- **Open nits (G9-15):**
  - NIT-1: RAG.md:1126-1129 is stale on the injection cases.
  - NIT-2: pin `UNSUPPORTED_OPERATION` at T9AdversarialSuite.scala:201-212.
  - R-P9-6 MINOR-A (above).
- **Validation scope:** only storage fakes and the deterministic synthesizer were used. Not exercised: the
  Neptune templates, the Parquet reader, DynamoDB reads and Bedrock Converse. The LLM planner was tested
  only with scripted replies.

## 6. Secret-scan results

- **Orchestrator content scan (2026-11-26):** a read-only grep over the 145 Phase 9 changed and new files
  printed file names only, never matched text. It found **0 files** for each of:
  - AWS access-key-ID shapes;
  - private-key headers;
  - AWS secret and session key names;
  - GitHub, Anthropic, Slack and Google token shapes;
  - ARNs carrying a 12-digit account ID;
  - quoted password, secret, token or API-key literals.
- **Reviewer (R-P9-6):**
  - `modules/rag/src/main/resources/scholarchain/rag/runtime.example.conf` contains only placeholders
    (`<BEDROCK_MODEL_ID>`, `<AWS_REGION>`, …), `mode = "offline"` and `llm-enabled = false`.
  - The config-type files among the Phase 9 paths are all `*.example.conf` or `reference.conf`.
  - No env-type file is present.
- **File-name check: not completed by any agent.** The guard blocked it for both the orchestrator and the
  reviewer ("references a secret path"; route: the human). Neither retried. Both blocks are logged in
  `progress-ledger.md` and `deferred-backlog.md` (N8 item 5).
- **Human file-name check: completed and passed (human, 2026-11-26, G9-16).** Requested check: no
  credential, key, env-type or Terraform-state file name among the paths in §8. The §8 list was
  checked against `git status --porcelain --untracked-files=all -- modules prompts tests` on 2026-11-26 and
  matches exactly: 19 modified, 63 new, no other entries.

## 7. Deferred AWS validation (outstanding)

- **L9-2 / S2:** runtime IAM for the query path is deferred to the AWS-window preparation together with
  AG-10. It covers Neptune read, the DynamoDB metric cache, QuerySession `AUDIT#` keys, the S3 Phase 6
  tables, S3 Vectors and Bedrock Converse.
- NeptuneIT for the new runtime templates; the ACTIVE graph run is not yet set.
- A live Bedrock Converse call (Claude Haiku 4.5, H9-1), only under the approved profile and budget and
  with a human-approved run. This waits on the L9-7 repair.
- Live retrieval and groundedness evaluation against loaded data.

## 8. Changed-file inventory

Modified (tracked), 19:
- modules/core/CONTRACTS.md
- modules/core/src/main/scala/scholarchain/core/model/Enums.scala
- modules/core/src/main/scala/scholarchain/core/model/Records.scala
- modules/core/src/main/scala/scholarchain/core/validation/Validation.scala
- modules/core/src/test/resources/contracts/v1/answer-claim.json
- modules/core/src/test/resources/contracts/v1/answer-response.json
- modules/core/src/test/resources/contracts/v1/field-sets.json
- modules/core/src/test/resources/contracts/v1/query-plan.json
- modules/core/src/test/scala/scholarchain/core/Contracts.scala
- modules/core/src/test/scala/scholarchain/core/ContractSuite.scala
- modules/core/src/test/scala/scholarchain/core/JsonSuite.scala
- modules/core/src/test/scala/scholarchain/core/Samples.scala
- modules/core/src/test/scala/scholarchain/core/ValidationSuite.scala
- modules/rag/RAG.md
- modules/storage/STORAGE.md
- modules/storage/src/main/scala/scholarchain/storage/repo/ResearcherMetricCache.scala
- modules/storage/src/main/scala/scholarchain/storage/testkit/FakeCypher.scala
- modules/storage/src/main/scala/scholarchain/storage/testkit/FakeGraph.scala
- modules/storage/src/test/scala/scholarchain/storage/fixtures/StorageFixtures.scala

New (untracked), 63:
- modules/core/src/main/scala/scholarchain/core/json/AnswerHash.scala
- modules/core/src/main/scala/scholarchain/core/json/RankingEvidence.scala
- modules/core/src/main/scala/scholarchain/core/model/RuntimeContracts.scala
- modules/core/src/main/scala/scholarchain/core/validation/RuntimeValidators.scala
- modules/core/src/test/python/stable_id_vectors_p9_ranking.py
- modules/core/src/test/resources/contracts/v1/query-audit-record.json
- modules/core/src/test/resources/contracts/v1/ranking-record.json
- modules/core/src/test/resources/stable-ids/vectors-p9-ranking.json
- modules/core/src/test/scala/scholarchain/core/Phase9ContractSuite.scala
- modules/core/src/test/scala/scholarchain/core/Phase9RankingSuite.scala
- modules/core/src/test/scala/scholarchain/core/Phase9Samples.scala
- modules/storage/src/main/scala/scholarchain/storage/graph/RuntimeCypher.scala
- modules/storage/src/main/scala/scholarchain/storage/parquet/ParquetGraphTables.scala
- modules/storage/src/main/scala/scholarchain/storage/repo/QueryAudits.scala
- modules/storage/src/main/scala/scholarchain/storage/runtime/ExactRankings.scala
- modules/storage/src/main/scala/scholarchain/storage/runtime/GraphAnalyticsReads.scala
- modules/storage/src/main/scala/scholarchain/storage/runtime/GraphTables.scala
- modules/storage/src/main/scala/scholarchain/storage/testkit/RuntimeFixture.scala
- modules/storage/src/test/scala/scholarchain/storage/runtime/RuntimeReadsSuites.scala
- modules/rag/src/main/resources/scholarchain/rag/runtime.example.conf
- modules/rag/src/main/resources/scholarchain/rag/runtime/answer-draft-v1.json
- modules/rag/src/main/resources/scholarchain/rag/runtime/answer-synthesis-v1.md
- modules/rag/src/main/resources/scholarchain/rag/runtime/query-plan-v1.json
- modules/rag/src/main/resources/scholarchain/rag/runtime/query-planner-v1.md
- modules/rag/src/main/scala/scholarchain/rag/runtime/BenchmarkRunner.scala
- modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimRenderer.scala
- modules/rag/src/main/scala/scholarchain/rag/runtime/ClaimVerifier.scala
- modules/rag/src/main/scala/scholarchain/rag/runtime/Evidence.scala
- modules/rag/src/main/scala/scholarchain/rag/runtime/JsonSchemaLite.scala
- modules/rag/src/main/scala/scholarchain/rag/runtime/OfflineRuntime.scala
- modules/rag/src/main/scala/scholarchain/rag/runtime/QueryPlanner.scala
- modules/rag/src/main/scala/scholarchain/rag/runtime/RuntimeArtifacts.scala
- modules/rag/src/main/scala/scholarchain/rag/runtime/RuntimeModel.scala
- modules/rag/src/main/scala/scholarchain/rag/runtime/RuntimeSettings.scala
- modules/rag/src/main/scala/scholarchain/rag/runtime/RuntimeWorkflow.scala
- modules/rag/src/main/scala/scholarchain/rag/runtime/Stages.scala
- modules/rag/src/main/scala/scholarchain/rag/runtime/Synthesis.scala
- modules/rag/src/test/scala/scholarchain/rag/runtime/PlannerSuites.scala
- modules/rag/src/test/scala/scholarchain/rag/runtime/PopulationQualifierSuites.scala
- modules/rag/src/test/scala/scholarchain/rag/runtime/PreNominalFilterSuites.scala
- modules/rag/src/test/scala/scholarchain/rag/runtime/Repair2Suites.scala
- modules/rag/src/test/scala/scholarchain/rag/runtime/Repair3Suites.scala
- modules/rag/src/test/scala/scholarchain/rag/runtime/RepairSuites.scala
- modules/rag/src/test/scala/scholarchain/rag/runtime/ResidueSuites.scala
- modules/rag/src/test/scala/scholarchain/rag/runtime/RuntimeTestFixture.scala
- modules/rag/src/test/scala/scholarchain/rag/runtime/RuntimeTestSupport.scala
- modules/rag/src/test/scala/scholarchain/rag/runtime/StageSuites.scala
- modules/rag/src/test/scala/scholarchain/rag/runtime/VerifierSuites.scala
- modules/rag/src/test/scala/scholarchain/rag/runtime/WorkflowSuites.scala
- prompts/runtime/answer-synthesis-v1.md
- prompts/runtime/query-planner-v1.md
- prompts/schemas/answer-draft-v1.json
- prompts/schemas/query-plan-v1.json
- tests/src/test/resources/t9/benchmark-questions.jsonl
- tests/src/test/scala/scholarchain/tests/runtime/T9AdversarialSuite.scala
- tests/src/test/scala/scholarchain/tests/runtime/T9BenchmarkSuite.scala
- tests/src/test/scala/scholarchain/tests/runtime/T9Checks.scala
- tests/src/test/scala/scholarchain/tests/runtime/T9ClosingRepairSuite.scala
- tests/src/test/scala/scholarchain/tests/runtime/T9Fixture.scala
- tests/src/test/scala/scholarchain/tests/runtime/T9Oracle.scala
- tests/src/test/scala/scholarchain/tests/runtime/T9PopulationNounSuite.scala
- tests/src/test/scala/scholarchain/tests/runtime/T9PreNominalFilterSuite.scala
- tests/src/test/scala/scholarchain/tests/runtime/T9RepairSuite.scala

Evidence (new, untracked):
- `docs/agent-runs/phase-09/**`: this report, the decision register, the progress ledger, the deferred
  backlog, the work orders, the agent reports and reviews R-C9 through R-P9-6.

Preserved unchanged and not part of Phase 9:
- `docs/autograder-repair-backlog.md` (pre-existing, untracked).
- Hooks, settings and constitutional files.

## 9. Decisions (single list; full text in `decision-register.md`)

| ID | Decision |
|---|---|
| G9-1 | Conditional acceptance as a local, offline implementation |
| G9-2 | M4 option (a): a narrow, human-approved exception to CONTRACTS.md §9.1 |
| G9-3 | N3 vector pinned (sha256 `e9d4a318…beb8d`, `ev1:af238bd6…e100f`); no new formula; no changed IDs |
| G9-4 | Five claim predicates and the evidence-type policy, with the allowed-evidence table confirmed |
| G9-5 | H9-2 statuses, `query-plan.json` change, parameter allowlist and `maxHops` 1..3 ratified |
| G9-6 | R9-6 repairs (MINOR-A, MINOR-B, empty filters, NIT-A, NIT-B): done and tested |
| G9-7 | MINOR-2 and MINOR-3 of R-P9-3 accepted as L9-3 |
| G9-8 | N8 guard over-blocks deferred (`deferred-backlog.md`) |
| G9-9 | Git is human-only |
| G9-10 | Ranking questions fail closed fully |
| G9-11 | L9-4 and L9-5 are unresolved correctness limitations, with the Phase 10 restriction requirement |
| G9-12 | Both ranking-base injection-test revisions ratified |
| G9-13 | The metric after "by" is intended; L9-6 is a deferred repair |
| G9-14 | L9-7 must be repaired before the live LLM planner is enabled |
| G9-15 | No further repair cycle; final verdict under the documented limitations |
| G9-16 | **Phase 9 accepted** (local implementation, recorded limitations, deferred AWS); file-name and working-tree checks passed; R-P9-6 condition satisfied; Phase 10 entry requirements and deferred repairs binding |

**Remaining for the human:** the commit (§10) and recording its hash.

## 10. Proposed human staging commands (CLAUDE.md rule 10)

No agent or orchestrator has staged or committed. Run these from your own terminal after the §9 checks:

```text
git status --porcelain --untracked-files=all -- modules prompts tests
git add modules/core modules/storage modules/rag prompts/runtime prompts/schemas tests/src/test docs/agent-runs/phase-09
git status --short
git commit -m "Phase 9: runtime collaboration-analysis agents (local implementation accepted with recorded limitations; AWS integration deferred)"
```

The message carries no AI attribution trailer. `docs/autograder-repair-backlog.md` stays out unless you
decide otherwise.
