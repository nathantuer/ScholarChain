# Phase 9 decision register

Recorded by the orchestrator from the human's messages on 2026-11-24. Decisions are the human's;
the orchestrator only transcribes them.

| ID | Decision | Notes |
|---|---|---|
| H9-1 | APPROVED: configurable Claude Haiku 4.5 Bedrock Converse implementation only | Model availability unverified. No live or paid invocation authorized. Keep a configurable provider boundary and the offline deterministic implementation. |
| H9-2 | APPROVED: align `VerificationStatus` with VERIFIED, PARTIALLY_SUPPORTED, UNSUPPORTED, CONFLICTING (README:1546) | Update dependent contracts, serializers, schemas and tests; no unrelated accepted contract changes. |
| H9-3 | DECLINED: optional human review of all 36 benchmark questions | Independent test-engineer oracle and code-reviewer validation retained. |
| S1 | APPROVED: merged sequential schedule | R9-0, R9-1, R9-2 folded into R9; R-C9 contract review retained; G1-4 (§8.3) and §8.2 unchanged. If R9 hits context or execution limits, split at the bundle-builder boundary. |
| S2 | APPROVED: defer I9-1 runtime IAM to AWS-window preparation with AG-10 | Outstanding dependency, not a completed requirement. Production configuration and integration boundaries preserved. |
| S3 | APPROVED WITH CONDITIONS: Option A | Topic, venue and institution filters select eligible researchers; metrics are exact whole-window values. Eligibility filters must be distinguished from filter-restricted metrics; whole-window counts never presented as topic-restricted; questions that require topic-restricted metrics get a qualified partial answer or abstain; topic-restricted metric computation recorded as an outstanding limitation; Phase 6 not reopened, no Spark or EMR run without separate approval. |
| S4 | DECLINED: parallel editing | Sequential editing kept. No change to the agent constitution, hooks or session configuration. |

## Implementation authorization

Sequence: D9-1, S9-1, R-C9, R9, T9, R-P9, repairs with final full validation and benchmark run.
Continue autonomously between routine work orders. Stop only for a genuine human decision, a safety,
budget or authorization boundary, an unresolvable blocker, or readiness for acceptance.

Correctness safeguards (from the revised scheduling proposal, retained by the human):
1. Exact filtered rankings; never filter a globally truncated top-K.
2. Verification of the final answer prose; verification checks subject, predicate, value and
   evidence relationships, not mere presence. Prefer rendering verified typed assertions.
3. Correct author versus coauthor metric definitions.
4. Meaningful abstention; no silent fallback to an unsupported answer.

Standing constraints: $25 project budget; no AWS calls, paid model calls, deployment or Terraform
plan/apply/destroy; no Git staging, commits, pushes, tags or history mutation; no hook bypass; no
unrelated autograder repairs; independent testing and review; preserve
`docs/autograder-repair-backlog.md`; AG-15 reporting; no claim of live AWS validation; do not begin
Phase 10.

## Outstanding limitations recorded at decision time

- L9-1 (S3): topic-, venue- and institution-restricted collaboration metrics are not computed;
  Phase 6 metrics are per time window only.
- L9-2 (S2): runtime IAM role for Bedrock invocation and the audit table (I9-1) deferred to the
  AWS-window preparation with AG-10.

## Closing decisions (human, 2026-11-25)

Transcribed from the human's closing authorization after the read-only gate inspection.

| ID | Decision | Notes |
|---|---|---|
| G9-1 | CONDITIONAL ACCEPTANCE of Phase 9 as a local, offline implementation | Pending R9-6, the N3 vector, T9-3, the full `sbt -batch check`, the 36-question benchmark and a final independent review. AWS integration and live model validation remain deferred. |
| G9-2 (M4) | RATIFIED option (a) | v1 `AnswerClaim.assertions`, `AnswerResponse.reasonCodes` and `abstained` required on read, no reader defaults. Explicit, narrowly scoped human-approved exception to CONTRACTS.md §9.1, based on the reported absence of durable v1 runtime data and Phase 10 not started. Not a general relaxation of the versioning policy. |
| G9-3 (N3) | APPROVED: RANKING content-addressed `sourceUri` as an input to the existing `ev1:` formula | domain-engineer pins a literal vector (canonical payload, expected SHA-256, `sourceUri`, evidence ID) and corrects the documentation. No new stable-ID formula; no existing ID changes. Serialization dependencies and canonicalization limitations documented accurately. |
| G9-4 | APPROVED: five new claim predicates and the evidence-type policy | Subject to independent confirmation of the complete allowed-evidence table. Core structural validation stays distinct from rag's subject, predicate, value, window and evidence binding. Evidence type alone never establishes factual support; descriptive TEXT_CHUNK never verifies deterministic metrics or graph relationships. |
| G9-5 | RATIFIED: H9-2 status values, frozen `query-plan.json` parameter change, plan parameter allowlist, `maxHops` 1..3 | Recorded explicitly; existing stable IDs preserved. |
| G9-6 | REPAIR NOW (R9-6): MINOR-A, MINOR-B, empty stored `eligibilityFilters`, NIT-A, NIT-B | MINOR-A: planner names and filter values must occur in the normalized question on token boundaries; fixed safe text otherwise; raw plan kept only in `QueryAuditRecord.plan` as untrusted data; rejected model text never reaches prose, uncertainty, outcome or failure messages. MINOR-B: eligibility must match the assertion's window, subject and applied filter. Empty filters: reject unsupported omissions when the subject was selected under an applied filter in the same window; WHOLE_WINDOW semantics preserved; typed assertions, rendered eligibility statements and audit evidence consistent. T9-3 independent regression testing authorized (oracle = requirements and failure scenarios, not the implementation). |
| G9-7 | ACCEPTED as open limitations: MINOR-2, MINOR-3 | Current conservative abstention policy kept. Document the misleading IDENTITY_NOT_FOUND reason code for undecided identities, its implications for Phase 10 API consumers, and the about 111 of 2,105 affected researchers. Open limitations, not resolved findings. No weakening of identity resolution; no change to ranking completeness semantics. |
| G9-8 (N8) | DEFERRED | The two observed guard over-blocks are recorded in `deferred-backlog.md` (this folder). No hook, constitutional or settings change, no bypass, no restart. |
| G9-9 | Git staging, commit and push remain human-only | — |

Closing sequence: D9-4 (domain-engineer: N3 vector, documentation of G9-2, G9-5, G9-7) →
orchestrator check → R9-6 (rag-engineer) → orchestrator check → T9-3 (test-engineer) → full
orchestrator `sbt -batch check` including all 36 benchmark questions → R-P9-4 (code-reviewer,
read-only final verdict: repairs, N3 vector, evidence-binding rules, full allowed-evidence table,
regressions) → updated acceptance report. One editing agent at a time; §8.2 unchanged; no test
weakened.

| ID | Decision | Notes |
|---|---|---|
| G9-10 | FAIL CLOSED FULLY for ranking questions (human answer, 2026-11-25, to the post-nominal qualifier finding of T9-5) | Third variant of the safeguard-1 planner gap (T9-3; R-P9-4 MAJOR-1; T9-5 scenario 4: "researchers from graph mining / from industry / working at universities" gave unfiltered VERIFIED rankings). Chosen option: a ranking question is answered only when every content word is consumed by a known element (metric, window, limit, a recognised filter form, a population noun); any leftover word is applied as a filter if it reads as one, otherwise the question is refused. Accepts more refusals of legitimate rankings. One more round: R9-10, T9-6, full check, R-P9-5. Alternatives not chosen: targeted post-nominal forms; accept as limitation. |

## Final gate decisions (human, 2026-11-26), after R-P9-5

Transcribed from the human's authorization following R-P9-5 (REQUEST-CHANGES for a human decision under
the stop rule). No further implementation repair cycle is authorized in Phase 9.

| ID | Decision | Notes |
|---|---|---|
| G9-11 | R-P9-5 MAJOR-1 and MAJOR-2 RECORDED AS UNRESOLVED CORRECTNESS LIMITATIONS (L9-4, L9-5) | Not repaired in Phase 9. Arbitrary natural-language ranking questions are not claimed to be fully supported or verified correctly. **Phase 10 entry requirement:** before the runtime is exposed through Phase 10, the affected ranking queries must be restricted (see `deferred-backlog.md`, "Phase 10 entry requirements"). |
| G9-12 | RATIFIED: the two ranking-base `T9InjectionSuite` revisions (T9-6 item 6) under G9-10 | Basis: R-P9-5 item 3 confirmed that "refused, or exactly unchanged, and never echoed" is not a safety weakening. R-P9-5 NIT-2 (pin `UNSUPPORTED_OPERATION` in the refused branch) remains open. |
| G9-13 | MINOR-3: the explicit metric following "by" is the intended ranking metric | Current behaviour (first metric mentioned, e.g. "most prolific … by distinct coauthors" ranks by publication count) is a DEFERRED CORRECTNESS REPAIR (L9-6). Ambiguous or conflicting metric requests must not be presented as reliably supported. |
| G9-14 | R-P9-5 MINOR-1 ACCEPTED as a documented limitation of the disabled LLM planner (L9-7) | Must be repaired and independently validated before the live LLM planner is enabled (H9-1 keeps it disabled). |
| G9-15 | No further implementation repair cycle; obtain the independent reviewer's final verdict under the documented limitations (R-P9-6) | Phase 9 acceptance remains conditional on that verdict and on the human's repository checks. All existing safeguards and tests are preserved; no hook change, no AWS or paid service, no Git mutation, Phase 10 not started. R-P9-5 NIT-1 (stale RAG.md sentence) and NIT-2 stay open with no repair round. |

## Final human acceptance (2026-11-26)

| ID | Decision | Notes |
|---|---|---|
| G9-16 | **PHASE 9 ACCEPTED** as a local implementation with the recorded correctness limitations (L9-1, L9-3..L9-7, R-P9-6 MINOR-A, NIT-1, NIT-2) and deferred AWS integration (L9-2 / S2 and the items in acceptance-gate.md §7) | The human reports completing the file-name security check and the working-tree status review; both pass. This satisfies the single outstanding condition of R-P9-6 (BLOCKED-ON the human file-name check; the reviewer stated it would APPROVE under L9-4..L9-7, NIT-1 and NIT-2 once the check was recorded). The Phase 10 entry requirements and all deferred repairs in `deferred-backlog.md` remain binding. No agent dispatched, no test rerun, no Git mutation, Phase 10 not started. Commit: human-run, hash to be recorded by the human. |
