# Phase 11 human acceptance gate report

Phase 11: adversarial testing and full repository review (README.md:1660-1747, authoritative). Prepared
by the orchestrator on 2026-11-26 from commit `1b7fd3a` plus the uncommitted working tree; updated
2026-11-27. **Status: ACCEPTED LOCALLY by the human (G11-3, 2026-11-27); the G11-7 repair it required
is done, validated (`sbt -batch check` EXIT=0, 4,177 passed) and independently reviewed (R-P11-3
APPROVE). AWS validation has not been performed.** **Committed and pushed by the human:
`4afde7ea46dfdf1003775d70523877308032dca1`** (`HEAD` = `main` = `origin/main` = `origin/HEAD`, verified
read-only); see `commit.txt` and `human-gate.md`. Final local validation: 4,177 Scala tests and 387 Python
tests passing, 0 failures, 8 ignored; final independent reviews R-P11-2 and R-P11-3 APPROVE.

Evidence (this directory): `decision-register.md`, `progress-ledger.md`, `repair-record.md`,
`work-orders/`, `agent-reports/` (verbatim), `reviews/` (verbatim), `human-gate.md`.

All results are **local**: offline tests, storage fakes, scripted model answers and localhost HTTP. No
AWS integration test, AWS API call, paid model call, Terraform operation or deployment was made. Cost $0.

## 1. Professor's gate (README.md:1740-1746)

| Gate item | Status | Evidence |
|---|---|---|
| No critical or major verified finding remains | Met: the only MAJOR (R-P11-1C MAJOR-1) is repaired; final review R-P11-2 APPROVE with no CRITICAL/MAJOR | `reviews/R-P11-2.md`; `repair-record.md` |
| Every production behavior has a relevant test | Met for the 21 required categories and every repair (matrix §2); residual uncovered paths listed in §9 | `agent-reports/T11-2.md` matrix |
| All tests pass under their declared profiles | Met: final `sbt -batch check` EXIT=0, 4,177 passed, 0 failed, 8 ignored (credential-gated AWS ITs and one Spark local-cluster test, declared); datasets 387 OK. RequiresAws profile not run (not authorized) | progress ledger, integration-check row |
| No reviewer wrote production code | Met: code-reviewer used Read/Grep/Glob only in all six reviews; test-engineer wrote only `tests/**` | each review and T11 report |
| Repair records identify owners and rerun evidence | Met | `repair-record.md` |

## 2. The 21 required adversarial categories

Full matrix with file and test names: `agent-reports/T11-2.md` (final) and `agent-reports/T11-1.md`.

| # | Category | Result | Key evidence (existing + Phase 11) | Remaining limitation |
|---|---|---|---|---|
| 1 | Malformed and truncated DBLP XML | pass | HadoopAdversarialSuite TE1 xml; DblpRecordScannerSuite; DblpRecordParserSuite | CDATA entity rewrite (NIT, cosmetic) |
| 2 | Unicode normalization and confusables | pass | HadoopAdversarialSuite TE1 unicode; NormalizationSuite; CompareNormalizationSuite; P11SourceHygieneSuite; P11DisplayTextScreeningSuite | NFC-only by design; remaining raw spaces in other owners' tests |
| 3 | Duplicate and conflicting DOI records | pass | HadoopAdversarialSuite duplicates; ExactIdentifierSuite; ExactPolicySuite; ClusterSuite K1 | — |
| 4 | Common names and reordered author lists | pass after repair | BlockingSuite; PipelineRulesSuite; ClusterSuite; P11ClusterRejectedPairSuite 4/4 | real-data effect of cannot-link unmeasured |
| 5 | Very large blocking groups | pass | BlockingSuite; RefineSuite | — |
| 6 | Unresolved/conflicting endpoints | pass | CanonicalGraphJobSuite; CoauthorshipSuite; EntityLinkLoaderSuite; P11EmptyGraphSuite | — |
| 7 | Empty and disconnected graphs | pass (gap filled) | ComponentsSuite; KcoreSuite; PathsSuite; P11EmptyGraphSuite | communities/paths/temporal on empty window untested |
| 8 | Known-graph metrics | pass | ComponentsSuite; KcoreSuite; PathsSuite; CommunitiesSuite; T9BenchmarkSuite 39/39 | — |
| 9 | Large-team pairs, common-name resolution | pass | HadoopAdversarialSuite giant team; PreResolutionSuite; P11 ER suites | 5,000-author works not run |
| 10 | Missing metadata | pass (gap filled) | TemplatesSuite; P11MissingMetadataSuite | — |
| 11 | Duplicate vector keys, stale models | pass | VectorLoaderSuite; EmbeddingIngestRunnerSuite; SemanticRetrievalSuite; T8 | — |
| 12 | Prompt injection in title/abstract/chunks | pass after repair | T9InjectionSuite; P11RenderedTextInjectionSuite 3/3; P11DisplayTextScreeningSuite 15/15 | N-1 (inline fake text without control characters) |
| 13 | LLM malformed JSON, fabricated IDs | pass after repair | T9VerificationSuite; AdjudicationSuite; P11LlmWeakAcceptCharacterizationSuite 9/9 | real-model abstain rate unmeasured |
| 14 | Unsupported answer claims | pass after repair | T9VerificationSuite; VerifierSuites; P11EvidenceIdContentSuite; P11ListingEdgeEvidenceSuite | — |
| 15 | Neptune timeout | pass (local fake; gap filled at workflow level) | NeptuneDataAdaptersSuite; FakeGraphSuite; P11StoreFaultSuite | live Neptune unverified |
| 16 | DynamoDB conditional-write conflict | pass (local fake) | DynamoDbTableSuite; JobsSuite; T10AuditConflictSuite | real atomicity unverified |
| 17 | S3 Vectors throttling/transient | pass (local fake) | S3VectorsStoreSuite; FakeVectorStoreSuite; P11StoreFaultSuite | live S3 Vectors unverified |
| 18 | Replayed workflow and idempotency | pass | T7 gate 5; IdempotencySuite; P11IdempotencyKeyWireSuite; P11DuplicateHeaderSuite | self-replay after retried put documented, untested |
| 19 | API auth, authz, malformed bodies, timeouts | pass after repair | T10ApiSecuritySuite; T10ApiRequiredSuite; P11DuplicateHeaderSuite | repeated Content-Length framing unverified |
| 20 | Logging redaction | pass | T10ApiSecuritySuite S1/S7; P11StoreFaultSuite | batch CLI print statements not covered |
| 21 | Configuration omissions | pass after repair | ConfigSuite; CompositionSuite; P11ServiceKeysEnvSuite; P11KeysEnvFailClosedSuite | wrong-typed `auth.keys-secret-arn` ignored |

## 3. The 12 review categories

Reviews: R-P11-1A (items 1-6), R-P11-1B (7-12), R-P11-1C (batch completion), R-P11-1D (runtime
completion), R-P11-2 (final, complete diff, APPROVE).

| # | Review category | Findings | Outcome |
|---|---|---|---|
| 1 | Correctness and data loss | F3 unbounded benchmark read (MINOR); F6 max-hops unbounded (NIT); D MINOR-2 evidence ID two contents | repaired |
| 2 | Contract and schema drift | F2 CONTRACTS.md false status (MINOR); ER version consumers (follow-up) | repaired |
| 3 | Artifact ownership | none in code; F7 backlog file authorship (NIT) | human item |
| 4 | Security, secrets, IAM, injection | F1/AG-05 raw bidi (MINOR); F4 guard self-test gap (MINOR); D MINOR-1 title injection; D MINOR-3 keys fallback; F5 invisible characters (NIT) | repaired except F4 (hooks out of bounds) and F5 remainder |
| 5 | Hadoop and Spark distribution | no defect; AG-07 all collects bounded except F3 | repaired |
| 6 | ER over-merging, unreported uncertainty | C MAJOR-1 (MAJOR); C MINOR-1 | repaired under G11-1, G11-2 |
| 7 | Storage idempotency and provenance | no defect; D NIT-3 token counts | repaired |
| 8 | RAG grounding | no defect in verifier; D NIT-4, NIT-5 silent drops | repaired |
| 9 | API behaviour and failure handling | B NIT-2 repeated headers; D NIT-6 config | repaired |
| 10 | Tests that pass when broken | B MINOR-1; D MINOR-4; D NIT-1, NIT-2; B NIT-3 | repaired |
| 11 | Documentation claims | B NIT-1 retry docs; B MINOR-2 Phase 10 report format (AG-15) | NIT-1 repaired; MINOR-2 human item |
| 12 | Cost and cleanup | no new defect; accepted TTL and Neptune no-auto-stop risks | later phase |

## 4. Exact test counts

| | core | entity-resolution | hadoop-side suite | storage | rag | spark | services | tests | Total |
|---|---|---|---|---|---|---|---|---|---|
| Baseline (Phase 10 final) | 598 | 654 | 257 | 638 (4 ign.) | 394 (3 ign.) | 147 (1 ign.) | 119 | 1,214 | **4,021 passed, 8 ignored** |
| At acceptance review (2026-11-26) | 598 | 684 | 257 | 638 (4 ign.) | 414 (3 ign.) | 152 (1 ign.) | 132 | 1,286 | **4,161 passed, 0 failed, 8 ignored** |
| Final, after G11-7 (2026-11-27) | 598 | 693 | 257 | 638 (4 ign.) | 414 (3 ign.) | 152 (1 ign.) | 132 | 1,293 | **4,177 passed, 0 failed, 8 ignored** |

Check at acceptance review: inputs-sha256 `24f72587149c5a66830b4f50e9be0ca553893ff520d16c4ce681214eec5edf79`
(770 files). **Final check:** `sbt -batch check` EXIT=0, `markTestRun: wrote .claude/.last-test-run (inputs-sha256=ece934c05a4ac4cefe4e470145ee9e542338724cbe2462d3af34e2eef551fdc7 over 770 relevant files)`; datasetPythonTests "Ran 387 tests" OK.
Dataset Python tests inside the check: "Ran 387 tests" OK (378 before DS11-1). Benchmarks: T9BenchmarkSuite
39/39 (36/36 questions) and T10ApiBenchmarkSuite 38/38 (36 questions through HTTP), unchanged
expectations. (The 257 suite is the unchanged batch module counted separately in every check.)

## 5. Verified defects and repairs

See `repair-record.md` for every finding. Summary of repairs (each passed its pinned test and the
integration check):

- **ER11-1** (G11-1, G11-2): cannot-link on both clustering paths (er-cluster-v2); weak LLM ACCEPT is
  abstain (er-adjudication-map-v2, initially a 9-code list). **Superseded within the same label by
  ER11-2 (G11-7):** COAUTHORS_DISJOINT removed, so the current weak set is 8 codes; the label stays
  er-adjudication-map-v2 because no run ever wrote v2 output (ER.md §1 amendment ER11-2).
- **ER11-2, T11-3** (G11-7): COAUTHORS_DISJOINT alone no longer causes abstention; with any remaining
  weak code it still does (G11PolicySuite; P11CoauthorsDisjointG117Suite 7 tests).
- **R11-1**: display names and titles screened before rendering; listing edges are a distinct evidence
  kind; unreported token counts absent; invalid chunks dropped individually with a note; conflicting
  Phase 6 summaries rejected.
- **SV11-1**: keys-env fail closed; one config error per key, `http.host` checked; retry docs corrected;
  DUPLICATE_HEADER for repeated Authorization or Idempotency-Key; schema-aware OpenAPI shape check.
- **SP11-1**: 8 MiB cap before reading the benchmark file; max-hops ≤ 50; Spark requires er-cluster-v2.
- **D11-1**: CONTRACTS.md and scaladoc status text corrected (comments only); test escapes.
- **DS11-1**: publisher MD5 mandatory for DBLP full retrieval, checked before any request; escapes.
- **T11-1, T11-2**: 21-category matrix; 65 new phase11 tests plus tightened T10 tests; AG-05 escapes.

## 6. Final independent review verdict

**R-P11-2: APPROVE** — no CRITICAL or MAJOR finding remains; G11-1 and G11-2 verified in code; no new
defect at MINOR or above; changed expectations all authorized or stricter (`reviews/R-P11-2.md`).

**R-P11-3 (G11-7 scope): APPROVE** — COAUTHORS_DISJOINT removed with the other eight codes and every
other protection unchanged; keeping the v2 label justified and consistent with its consumers; the
independent tests fail on either regression (`reviews/R-P11-3.md`).

## 7. Autograder backlog investigation

| AG | Result |
|---|---|
| AG-01 | unchanged; human evidence reconciliation (later) |
| AG-02 | CLAIMS_NOT_DONE unresolved (human); RAG claims verified false positive; Phase 10 report format confirmed process gap (R-P11-1B MINOR-2) |
| AG-03 | verified false positive (test literal; tfvars evidence holds no credential) — human to confirm |
| AG-04 | verified false positive (justified constants) — human to confirm |
| AG-05 | confirmed defect, repaired (T11-1) |
| AG-06 | structural guard coverage verified by reading; self-test case missing (F4), not repaired (safety-control files out of bounds) |
| AG-07 | every Spark collect classified; no whole-graph collect; one unbounded driver read found and repaired (F3) |
| AG-08..AG-12, AG-14 | later-phase requirements; no document claims them done |
| AG-13 | O02 verified false positive |
| AG-15 | applied in Phase 11 (verbatim archives); Phase 10 gap recorded |

## 8. Process deviations and guard blocks

- Guard blocks (all reported, none retried or bypassed): orchestrator B2/B3 on a compound `ls` naming
  `.claude/hooks`; test-engineer B10 on four grep/sed patterns (T11-1 ×2, T11-2 ×2); one auto-mode
  classifier denial of a python3 heredoc (SV11-1), not retried.
- Tool behaviour: the Write and Edit tools decoded six-character `\u` escape text into raw characters for
  several agents and once for the orchestrator (T11-1 work order). Each occurrence was caught by a byte
  scan and corrected; agents switched to code-point constructions. All Phase 11 archives are scanned clean;
  where an agent's delivered report contained raw characters, the archive writes them as `[raw U+XXXX]`
  with a disclosure.
- Edits through shell tools inside owned paths: ER11-1 one `sed -i` on ER.md; DS11-1 a python3 script
  (AST-verified identical values).
- Several subagent "stalled" notices arrived after their hand-backs (stale).
- Phase 10 reports were archived as condensations, not verbatim (disclosed; Phase 11 archives are verbatim;
  G11-5 retrospective note written).
- Orchestrator slip, corrected before the gate: while archiving R-P11-3 the orchestrator first mistyped
  the last line ("docs/agent-runs §8.2" for "docs/agents.md §8.2") and added a confusing note; both were
  corrected to the delivered text in the same session.

## 9. Remaining limitations and later-phase prerequisites

Carried findings (nonblocking under the gate): F4 guard self-test gap (needs factory-engineer and human
ratification); F5 remaining invisible characters in entity-resolution, storage and core tests; F7 backlog
file authorship; C NIT-1/NIT-2 (hadoop); N-1 inline fake text in a title without control characters
(rag); N-2 MD5 format drift (datasets); B MINOR-2 Phase 10 report format.

Policy items: P-1 retained by G11-8 as a documented limitation (CONFLICT is not a cannot-link in
union-find); P-2 settled by G11-7 (COAUTHORS_DISJOINT removed).

Later phases (unchanged from Phase 10 plus Phase 11 additions): existing er-cluster-v1 ER runs must be
regenerated under er-cluster-v2 before any graph run (Spark refuses v1); real-data effect of cannot-link
and of the weak-ACCEPT rule unmeasured; no test chains real ER output into Spark;
`paths.estimate-max-hops` unbounded; AWS backend integration; live storage validation (DynamoDB,
Neptune openCypher, S3 Vectors); IAM key prefixes; TTL; `neptune_query_timeout`; readiness and replay
fixes (R-P10-2 MINOR-1/2); secret injection; deployment; AG-08..AG-12, AG-14. Review coverage: some
files were read only by search in the completion passes (lists in R-P11-1C and R-P11-1D RISKS).

## 10. Human decisions (recorded 2026-11-27, `decision-register.md` G11-3..G11-11)

1. **G11-3:** Phase 11 accepted locally; AWS validation not performed.
2. **G11-4 (AG-06, F4):** a narrowly scoped factory-engineer guard self-test amendment for S3 Vectors
   destructive operations may be planned in a later phase; any safety-control change needs separate
   human ratification; nothing modified now.
3. **G11-5 (AG-15, B MINOR-2):** dated retrospective note written:
   `docs/agent-runs/phase-10/retrospective-note-2026-11-27-agent-report-format.md`.
4. **G11-6 (F7):** `docs/autograder-repair-backlog.md` was produced by documentation-engineer at the
   orchestrator's direction; internal working document kept locally with human knowledge and approval;
   preserved in place and left unstaged.
5. **G11-7 (P-2):** COAUTHORS_DISJOINT removed from the weak set (repaired ER11-2, tested T11-3,
   reviewed R-P11-3 APPROVE).
6. **G11-8 (P-1):** CONFLICT policy retained; in union-find a CONFLICT is not a cannot-link (documented
   limitation).
7. **G11-9:** er-cluster-v1 output must be regenerated before subsequent graph processing: reuse the
   Hadoop inputs → rerun ER locally under v2 with adjudication disabled as in h3 → compare clusters with
   h3 → regenerate the Spark graph → rebuild the embedding corpus → use the regenerated artifacts for
   live loading and ingestion. Phase 5, 6 and 8 outputs preserved as historical evidence; nothing
   relabelled; no regeneration performed or authorized; planned with the deployment and experiment
   phases.
8. **G11-10 (AG-03, AG-04):** accepted as likely false positives on the reviewer's evidence; final
   security and hard-coding verification required before release; deductions not claimed removed.
9. **G11-11:** Phase 8 ruling O3 ratified (additive DocumentType values; existing ID formulas and values
   unchanged; regression tests pass).

Open for the human (optional): R-P11-3 notes that keeping the `er-adjudication-map-v2` label after
G11-7 rests on no run having written v2 output (checked in the repository only; gitignored and external
locations not checked).

## 11. Changed-file inventory

Outside `docs/agent-runs/phase-11/` (all new evidence) and the preserved untracked
`docs/autograder-repair-backlog.md`: **63 modified, 14 new** (`git status --short -uall`, 2026-11-27;
`git diff --stat`: 63 files changed, 1,531 insertions, 348 deletions). The 14 new files are the 13 listed
below plus `docs/agent-runs/phase-10/retrospective-note-2026-11-27-agent-report-format.md` (G11-5).
ER11-2 and T11-3 modified only files already in the list (Adjudication.scala, G11PolicySuite.scala,
ER.md, P11EntityResolutionSuites.scala).

Modified (63): `datasets/scripts/{fetch_sample,parsers}.py`, `datasets/tests/{test_fetch,test_hardening,test_normalization}.py`;
`modules/core/CONTRACTS.md`, `modules/core/src/main/scala/scholarchain/core/config/ScholarChainConfig.scala`,
`modules/core/src/main/scala/scholarchain/core/ids/{IdEncoding,Namespaces,Pairs,RunIds,SourceRecordIds,StableIds}.scala`,
`modules/core/src/main/scala/scholarchain/core/model/{PairConsolidation,PreResolutionRecords}.scala`,
`modules/core/src/main/scala/scholarchain/core/normalize/TextNormalization.scala`,
`modules/core/src/test/scala/scholarchain/core/{NormalizationSuite,Phase4Samples,PreResolutionSuite,StableIdVectorSuite,UnsupportedIdentifierSuite}.scala`;
`modules/entity-resolution/ER.md`, `modules/entity-resolution/src/main/scala/scholarchain/er/adjudication/{Adjudication,AdjudicationRun}.scala`,
`modules/entity-resolution/src/main/scala/scholarchain/er/cluster/{Clusters,SharedIdMerge}.scala`,
`modules/entity-resolution/src/test/scala/scholarchain/er/{AdjudicationSuite,CanonicalResearcherSuite,ResolveRunSuite,SharedIdMergeSuite}.scala`;
`modules/rag/RAG.md`, `modules/rag/src/main/scala/scholarchain/rag/corpus/CorpusBuilder.scala`,
`modules/rag/src/main/scala/scholarchain/rag/runtime/{ClaimRenderer,Evidence,RuntimeWorkflow,Stages,Synthesis}.scala`;
`modules/services/SERVICES.md`, `modules/services/src/main/resources/openapi/scholarchain-v1.yaml`,
`modules/services/src/main/resources/scholarchain/services/application.example.conf`,
`modules/services/src/main/scala/scholarchain/services/app/QueryApi.scala`,
`modules/services/src/main/scala/scholarchain/services/compose/ServiceConfig.scala`,
`modules/services/src/main/scala/scholarchain/services/http/{ApiError,ApiServer,Routing}.scala`,
`modules/services/src/test/scala/scholarchain/services/OpenApiContractSuite.scala`;
`modules/spark/SPARK.md`, `modules/spark/src/main/scala/scholarchain/spark/{Files,GraphRun,GraphRunArgs,InputDiscovery,PathsJob}.scala`,
`modules/spark/src/test/scala/scholarchain/spark/{GraphFixtures,GraphRunSuite}.scala`;
`tests/src/test/scala/scholarchain/tests/hadoop/{AdversarialFixtures,HadoopAdversarialSuite}.scala`,
`tests/src/test/scala/scholarchain/tests/runtime/{T10EntrySuites,T10RepairSuites}.scala`,
`tests/src/test/scala/scholarchain/tests/services/{T10ApiBenchmarkSuite,T10ApiContractSuite,T10ApiRequiredSuite,T10ApiSecuritySuite}.scala`,
`tests/src/test/scala/scholarchain/tests/storage/T7GraphFixtures.scala`.

New (13): `modules/entity-resolution/src/test/scala/scholarchain/er/G11PolicySuite.scala`;
`modules/rag/src/main/scala/scholarchain/rag/runtime/DisplayText.scala`;
`modules/rag/src/test/scala/scholarchain/rag/corpus/Phase6SummaryRepeatSuite.scala`;
`modules/rag/src/test/scala/scholarchain/rag/runtime/R11_1Suites.scala`;
`modules/services/src/test/scala/scholarchain/services/Phase11RepairSuite.scala`;
`tests/src/test/scala/scholarchain/tests/phase11/{P11EntityResolutionSuites,P11GapSuites,P11RepairCoverageSuites,P11RuntimeSuites,P11ServiceSuites,P11SourceHygieneSuite,P11StoreFaultSuite,P11Support}.scala`.

No build file, `project/*`, `.claude/*`, `CLAUDE.md`, `docs/agents.md`, Terraform, script or Docker file
changed; nothing under `modules/hadoop` or `modules/storage` changed. Credential scan of `modules/`,
`tests/`, `datasets/` and this directory: one match, the pre-existing Phase 8 literal "Bearer
placeholder-not-a-secret" (`modules/rag/src/test/scala/scholarchain/rag/embed/ProviderSuites.scala:418`).

## 12. Manual human acceptance checklist

See `human-gate.md`. The human performed the staging review, filename security check,
`git diff --cached --check`, commit and push (2026-11-27); AWS validation, the G11-9 regeneration and the
G11-10 release-time verification remain outstanding.

## 13. Proposed human staging and commit commands (not run)

```bash
git status --short
git diff --stat
git add datasets modules/core modules/entity-resolution modules/rag modules/services modules/spark tests
git add docs/agent-runs/phase-11
git add docs/agent-runs/phase-10/retrospective-note-2026-11-27-agent-report-format.md
git status --short
git diff --cached --check
git commit -m "Phase 11: adversarial testing and full repository review" -m "Adversarial coverage of all 21 required categories, four-part full-repository review plus final re-review (APPROVE), and owner repairs: cannot-link on both clustering paths and weak LLM ACCEPT as abstain (human decisions G11-1, G11-2, G11-7), runtime display-text screening and evidence-ID uniqueness, fail-closed API key configuration and duplicate-header refusal, bounded Spark benchmark read and hop limit with the ER version pin, corrected contract status text, mandatory publisher MD5, and source hygiene. Local validation only; AWS validation deferred."
git push
```

`docs/autograder-repair-backlog.md` stays unstaged. No AI attribution trailer (CLAUDE.md rule 10). After
committing, the commit hash is recorded in `commit.txt` and `human-gate.md`.
