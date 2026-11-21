# Phase 5 decision register

This register lists human decisions, orchestrator interpretations (routine choices, which the human may override) and pending decision packages that need human approval. It does not ratify anything.

## Readiness review (2026-11-15)

The orchestrator returned a read-only readiness review with twelve open decisions (D1–D12). Nothing was edited.

## Human directions: implementation kickoff (2026-11-15, `prompt.md`)

These are the human's own words, summarized with section references.

- **H1 (§2):** implement both researcher-identity resolution and work resolution.
- **H2 (§2):** keep the v1 contracts where possible, and do not change them merely for convenience.
- **H3 (§2):** process locally and deterministically first. Keep the architecture ready for the later distributed and cloud phases.
- **H4 (§2):** produce canonical researchers, resolved works and authorship links, where the existing contracts permit.
- **H5 (§2):** support all six required exact-identifier namespaces even without a source dataset. Report source coverage separately (§3).
- **H6 (§2):** keep adjudication prompts and schemas inside the entity-resolution module.
- **H7 (§2):** explicit, versioned configuration for scoring, thresholds, LLM settings, prompt versions and budgets, made by the correct owner. Contract changes need human sign-off (§12).
- **H8 (§2, §5):** a bounded real sample from DBLP, OpenAlex and Crossref through dataset-engineer, with at most **100 MB of new downloads in total**. Raw ORCID personal data stays outside Git.
- **H9 (§2, §7):** a development/test split of the gold set that prevents label leakage. Thresholds are never tuned on the held-out set.
- **H10 (§2):** fix the gold-label shell-write gap only through factory-engineer and human ratification.
- **H11 (§2):** address X3 (candidate versus verified) and F9 (validity of evidence links) where applicable.
- **H12 (§6):**
  - No live Bedrock calls, AWS deployment or IAM change without specific authorization.
  - An AWS SDK dependency goes through build-engineer and dependency approval.
  - The orchestrator prepares a separate live-test proposal.
  - Model ID, Region, prompt version, request limits and token budgets must be configurable.
  - The human reports that Claude Haiku 4.5 worked in the Bedrock Playground in `us-east-2`; programmatic access is unverified.
- **H13 (§7):**
  - Labels come only from genuine human review: MATCH, NON_MATCH or UNSURE.
  - Agents may prepare the queue, the instructions and empty templates.
  - With no labels, the gold-set evaluation is reported as BLOCKED ON HUMAN LABELING.
- **H14 (§11):**
  - Commits use only the human's Git identity (`nathantuer`), with no Claude or AI co-author trailer.
  - The human pushes.
  - Already-published history is never rewritten.
  - The full commit message is shown to the human before any approved commit.
- **H15 (2026-11-16, after the ER-B1R2 overrun):** the human approved continuing the ER-B1 repair, split into two bounded orders that run one after the other:
  - **R3a:** the generic-title probabilistic gap, the per-feature tests, and tests for the untested fixes;
  - **R3b:** the ER.md corrections, the remaining review items, and the real-data trial run.
  - Conservative interim O9 applies **to this repair only**, pending the human's final policy review.
  - Stop at the time limit rather than overrun. ER-B2 waits until the repaired ER-B1 has independent code-review approval.
  - **Not approved:** additional downloads, live Bedrock calls, AWS spending, or gold-label guard changes.
- **H16 (2026-11-17, after the ER-D1R overrun, §8.3):** the human approved dispatching the prepared ER-D1R2 repair:
  - **Budget:** a 30-minute editing budget; stop editing at the limit.
  - **The orchestrator monitors the final full check separately,** rather than letting the agent overrun. Implemented this way: the agent runs only `entityResolution/test` and reports; the orchestrator runs the full `sbt -batch check` (§8.2).
  - **R-ER-D1-2 Q1:** keep prompt version v1 until the first recorded ER-D2 run, then freeze its content and hash.
  - **R-ER-D1-2 Q2:** every model response (ACCEPT, REJECT, ABSTAIN) on a pair that violates an authoritative-ID restriction is rejected outright (a Left), reported as a routing or integrity error. This supersedes the O15 P2 interim for that branch.
  - **R-ER-D1-2 Q3:** ER-D2 must persist and verify the model-decision provenance before writing any adjudicated decision.
  - **Gate:** complete the repair, verify it, and obtain independent code-review approval before proceeding.
  - **Not approved:** live model calls, AWS spending, additional dataset downloads, gold-label guard changes, or automatic resolution of DP-5. DP-5 stays pending.
- **H17 (2026-11-18, after the ER-E1R overrun, §8.3):** the human approved ER-E1R2:
  - **Budget:** a 30-minute editing budget; stop editing at the limit. The orchestrator runs the full repository check separately.
  - **Scope:** the three review findings (MINOR-A, B, C), the listed documentation corrections, and the associated tests. All existing safety and gold-label protections are kept.
  - **Gate:** after verification, obtain independent code-review approval before proceeding to ER-E2.
  - **Not approved:** AWS spending, live model calls, additional downloads, or changes to protected gold-set labels. DP-5 and the other pending policy decisions stay open; the O22 interim answers apply.
- **H18 (2026-11-18, ER-E2a resume after the pause, §8.3 rule 3):** re-dispatch ER-E2a, keeping `Evaluation.scala`. For that order only, the editing budget counts awake time; a host sleep verified by `pmset -g log` does not count against it.
- **H19 (2026-11-18, R-ER-E2a Q1–Q4):** the human approved the narrowly scoped repair ER-E2aR:
  - **Q1 (estimator):** option (ii).
    - The queue generator records sampling counts by stratum and score band, and `fill` no longer counts the quota strata's leftovers twice.
    - The harness uses the corresponding inclusion weights.
    - Remaining assumptions and limitations are documented. The documentation does not claim an unbiased population estimate without sufficient justification.
  - **Q2 (undecided items):** labels without a matching eligible decision are excluded, and the minimum count is applied after the join.
    - The human also asked to verify a "professor-approved 168-pair balanced gold-set exception" before a fixed 200-row requirement is enforced.
    - **Orchestrator verification: not found.** No record exists in `docs/agent-runs/**`, README.md, ER.md, LABELING.md or `datasets/eval/**`.
    - README.md:464 and :1230 require at least 200 manually reviewed pairs.
    - Until the human supplies a record of the exception, the threshold stays 200. ER-E2aR keeps it in one named constant and documents the README source.
  - **Q3:** a label manifest is required for a FULL report. A missing or invalid manifest fails closed.
  - **Q4:** `EvaluateRun` requires a separately recorded sha256 of the sealed `queue-manifest.json` and verifies it before it reads anything else. A hash stored only inside the manifest is not sufficient.
  - **Gate:** the established time-budget, testing and independent-review rules. ER-E2b waits until ER-E2aR passes verification and independent review.
  - **Not approved:** AWS, live model calls, additional downloads, or changes to protected gold-set labels. All other pending policy decisions stay open.
- **H20 (2026-11-18, R-ER-E2a-2 Q1–Q3; approval of ER-E2aR2 and conditional continuation to ER-E2b):**
  - **Q1 (weighting):** option (a). Fill items are assigned back to their primary stratum and score band. The weighting cell is (primary stratum, band); queue item IDs, order, quotas and split assignments do not change. A generator-driven test checks the estimator against a known population result under its documented assumptions.
  - **Q2:** candidates without an eligible decision are reported as NOT EVALUABLE, with separate counts, and are excluded from the weighted statistics.
  - **Q3:** a valid label manifest is required for FULL **and** PARTIAL reports. Missing or invalid manifests fail closed.
  - Fix the remaining documented findings (MINOR-1, MINOR-2 `assume` → `assert`, NITs 1–4). Keep the repair narrow.
  - **168-pair exception.** The human states that the professor approved a balanced 168-pair human-reviewed gold set with documented limitations, and asked the orchestrator to search the records and not to ask again.
    - **Orchestrator search (2026-11-18): not found.** Searched the whole working tree (excluding build output), every commit in git history (`git log -G`), the project memory directory and all 11 session transcripts. The only hits are the H19 request itself and the code and ER.md notes citing H19. README.md:464 and :1230 require at least 200 manually reviewed pairs; README.md:467 says a smaller final scale requires instructor approval **and a written explanation of the limiting factor**.
    - **Discrepancy recorded.** The threshold stays 200 (`MinTestRows`, one constant) temporarily. Work that does not depend on the threshold continues. If the human places the professor's written approval in the records (for example under `docs/agent-runs/phase-05/`), changing the threshold is a one-line change plus the README-467 explanation.
  - **Review gate:** after ER-E2aR2, the orchestrator's full check and an independent review. Remaining findings are classified by severity and by whether they block Phase 5 acceptance. No mandatory gate or unresolved MAJOR is waived.
  - **Continuation:** if ER-E2aR2 passes the check and review, the orchestrator proceeds to ER-E2b under the established rules without another approval, unless a human decision or project rule requires one.
  - **Not approved:** AWS, live model calls, additional downloads, or changes to protected gold labels.
- **H21 (2026-11-18, DP-5 and the next steps):**
  - The human acknowledged that ER-E2a and ER-E2b passed verification and independent AI review.
  - **DP-5: option (b), merge.** Records or clusters that share a **verified** identifier are merged, and the stable-ID formula is unchanged. This applies to the same `sr1:`/`r1:` anchor (an OpenAlex A ID or a verified ORCID) and to the same `w1:` record work ID (for example, an identical DOI).
    - The existing conflict checks stay enforced. **No merge happens when verified identifiers conflict.**
    - Provenance is documented and the behaviour is deterministic.
    - **Orchestrator interpretation (conservative, the human may override):** a collision whose merge the conflict checks forbid is not merged. The run then fails closed with the existing collision diagnostic, and the case is reported to the human as a blocker. A collision on an identifier that is not verified is not merged either; it is handled the same way.
  - **Proceed:** implement (b), then the real-data entity-resolution run and review-queue generation, under the established work-order, testing and independent-review rules.
  - **Before labeling begins:** the orchestrator presents the proposed labeling defaults, the queue size and the estimated labeling workload for the human's approval. No gold labels are generated or modified on the human's behalf.
  - **Not approved:** AWS spending, live model calls, additional downloads, or changes to protected gold labels. Non-blocking NITs do not stop progress.
- **H22 (2026-11-19, the R-ER-F2 follow-up):**
  - **Privacy, P3.** Every queue file that contains personal data stays outside Git. Only the cryptographic hashes and non-sensitive documentation are committed, and the existing privacy requirements (ER.md §15.4, LABELING.md, H8) are preserved.
  - **Queue target 300 → about 360, provisionally approved.** Existing selections and split assignments are preserved where feasible, and every change is verified explicitly. **Labeling does not begin yet.**
  - **Before further policy changes:** the orchestrator presents the exact proposed labeling defaults and the remaining merge-policy decisions, numbered, with recommendations and consequences. It also explains the minimum compliant LLM-adjudicated approach: whether the README requires a live run, the estimated cost, and the number of calls.
  - **Proceed:** the privacy documentation corrections and the authorized queue preparation, under the testing and review rules.
  - **Not approved:** live calls, AWS, or gold-label changes.
  - **Orchestrator choices (the human may override):**
    - The queue is regenerated to `<private queue root>/hp5-run-a-t360/`, outside the repository.
    - The 300-item queue is **moved** out of the repository to `<private queue root>/hp5-run-a-t300/`, not deleted, so that the comparison stays reproducible.

- **H23 (2026-11-19):**
  - **HQ1:** confirmed. The queue has 360 items, and the version label stays `er-review-queue-v1`.
  - **HQ2:** replace the macOS username and private absolute paths in committed documentation with a generic placeholder.
  - **HQ3:** perform the read-only B5 check: did any of the 6 real merges cross a REJECTED decision? Then present B1–B5 with final recommendations.
  - **LLM path:** targeted evaluation (L1) is approved in principle. The DP-3 implementation and offline tests may be prepared. **No AWS calls, no enabling of paid services, and no spending without a separate explicit approval.**
  - The labeling rules A1–A11 are to be presented for approval together. After approval, the orchestrator guides the simplest legitimate manual labeling workflow and prepares the files and instructions.
  - No gold labels are created, prefilled or modified by agents.
  - **Priorities:** the mandatory Phase 5 requirements, and preserving stable IDs, output compatibility, privacy and reproducibility for Phase 6. Do not stop for cosmetic findings.

- **H24 (2026-11-19):**
  1. **A1–A11 APPROVED** as presented in `decisions-brief-2026-11-19.md` §A. The labeling rules are final. A5 drops the `preprint-rule-proposed` note requirement.
  2. **B1–B5 APPROVED** as recommended (§B).
  3. **DP-3 approval 1 APPROVED:** Anthropic Java SDK 2.75.0, its Bedrock backend, and their required transitive dependencies.
  4. **Live run:** the human intends to run the targeted live evaluation of the 17 items, but **AWS calls, spending and the live command are NOT yet authorized.**
     - **HQ-A:** record actual Bedrock usage and call counts in the gate record. The local call cap is not a spending guarantee.
     - **HQ-B APPROVED:** extend the evaluation rule to accept cluster-caused changes, provided it stays deterministic, preserves stable IDs, and fails closed for unrelated changes.
  - **Proceed:** ER-G3 offline repairs, full testing, independent review. No live AWS calls.
  - **Labeling** may begin now, in parallel with the offline work, outside the repository.
  - **Priorities:** Phase 6 compatibility and the November 25 deadline. Avoid unnecessary review loops and non-blocking cosmetic changes.

- **H25 (2026-11-19), match-policy review, part 1.**
  - **The thresholds are kept unchanged:** the frozen scoring policy `er-v1` (accept 0.95, reject 0.2) and the LLM band.
  - This was decided after the FULL evaluation of h1 (ER-H1: 234 evaluated test rows; weighted P 1.000, R 0.688, F1 0.815; probabilistic-path recall 0.265).
  - The dev-only sensitivity result (higher recall at a lower accept threshold) is recorded as a finding, not adopted. No new policy version.
  - The evaluation results are preserved by the human in the private root (`er-h1-eval/`), outside Git.
  - **Not authorized:** AWS, live calls, commits and pushes.
  - **Commit attribution:** before any commit, the human reviews the Git author and the commit message, so that there is no unintended Claude Code co-author attribution.
- **H26 (2026-11-19), commit attribution.**
  - Leave the four existing commits that carry a Claude co-author trailer unchanged (31c4961, 4d0db05, 31be258, 5cb5c5e): no history rewrite, no force-push.
  - **No future commit or PR** lists Claude Code as co-author, and none carries any automatic attribution trailer. This overrides the harness default.
  - The human disables attribution in their user-level Claude Code settings and reviews the full commit message and metadata before any push.
  - Nothing is committed or pushed yet. No AWS.
- **H27 (2026-11-19): match-policy review closed.**
  - The human confirms O8, O9 and O13–O22 exactly as listed in the orchestrator's summary of 2026-11-19. They are no longer interim; they are the accepted Phase 5 match policy. Together with H25 (thresholds unchanged), the match-policy review is closed.
  - **Option B:** finish the offline Phase 5 work and commit first. The live Bedrock run follows separately, as a follow-up evidence commit. Until then the LLM path is recorded as "built and tested offline; live run pending".
  - **Proceed:** offline tasks 2–5 (cleanup order, full check, final leakage review, path redaction, gate preparation). Avoid cosmetic changes and extra review loops.
  - **Not authorized:** AWS, live calls, commits and pushes. The human commits and pushes, with no Claude attribution (H26).
- **H28 (2026-11-20): optional ```json fence in live responses.**
  - The human reports that Bedrock and Claude Haiku 4.5 work. Six live responses were received, and all were marked INVALID only because valid JSON was wrapped in a ```json fence. The runner strips the fence, but `AdjudicationCache.record` validates the original text.
  - **Approved:** the smallest consistent fix. One exact optional ```json fence is accepted around otherwise strictly valid JSON, in the shared validator, so the live path, the cache record, the cache lookup and replay all agree.
  - **Preserve:** the raw response text, its sha256, provenance, and strict validation of the JSON contents. The ER.md §14.3 "no Markdown fences" rule is amended only to this extent.
  - **Not authorized:** changes to existing cache records, unrelated code changes, AWS or live calls, commits and pushes.
  - **Orchestrator note:** the run happened outside this session. `AdjudicationRun.scala` (2026-11-20 15:21 CST) and `BedrockAdjudicator.scala` (11:57 CST) were changed after the final check and review R-FINAL-05, by no recorded work order. These changes go to review with this fix.

- **H29 (2026-11-20): `BedrockBackend` ratified; R-ER-J1 repair approved.**
  - **Keep `BedrockBackend`** as a deliberate deviation from DP3-B (Mantle). Reason: it connected to Bedrock and returned real Claude Haiku 4.5 responses.
  - **Approved work order (ER-J2):**
    1. Remove the DEBUG stderr line (M1).
    2. Update the docs and comments to `BedrockBackend` (M2).
    3. Verify, or handle safely, the `AWS_BEARER_TOKEN_BEDROCK` credential precedence.
    4. Add the two regression tests (m1, m2).
    5. Full check and a focused re-review.
  - **Not authorized:** AWS calls, changes to existing cache records, commits, pushes, and changes beyond these issues.

- **H30 (2026-11-20): final live adjudication run approved (Option A, L1).**
  - The human approves the prepared live run with **max-calls 28**, run ID `…0000000000e5`, on the 17-item t360 LLM-band list.
  - The cache and provenance are a verified copy of the verification run's, so the accepted item replays without billing.
  - Project budget: 12 sends journaled (CloudWatch shows 8 invocations), so 12 + 28 ≤ 40. A fresh cache does not reset the project budget.
  - The human delegates execution of the live command to the orchestrator; ER.md §14.8 otherwise says the human runs it.
  - **Then:** the offline EvaluateRun FULL with `--base-run`, documentation, final checks, and preparation of the manual commit.
  - **Not authorized:** more than 28 attempts, commits, pushes, Phase 6.
  - **Outcome:** run 1 (orchestrator shell) failed on Java SDK credentials after 1 journaled send that never reached Bedrock; run 2 (human terminal) failed closed on `RateLimitException` after 13 sends (account quota: 10 requests per minute). 26 sends journaled in the project, 14 remain.

- **H31 (2026-11-20): one final recovery run approved, at most 9 more attempts.**
  - The human approves one final run of **at most 9** Bedrock attempts, within the 40-call project budget (26 + 9 = 35).
  - It must respect the 10 requests-per-minute quota with pacing and preserve all cached decisions and evidence.
  - **Pacing (orchestrator design, no code change):** two sub-runs on the same cache and provenance, `max-calls 4` then `max-calls 5`, at least 70 s apart; the second is skipped if the first leaves nothing unadjudicated. At most 5 sends in any minute.
  - The human approves the one-line correction of the stale `llmPathNotExercised` threat text, with tests and review (work order ER-K1).
  - The human runs the script from their authenticated terminal.
  - **If this attempt fails:** no further AWS troubleshooting. Document the limits honestly and prepare Phase 5 for commit anyway.
  - **Not authorized:** switching API providers, commits, pushes, Phase 6.
  - **Outcome:** sub-run 3a failed closed on `com.anthropic.errors.PermissionDeniedException` after 1 journaled send (04:44:11Z, item md1:16f3…). Sub-run 3b was not started. No output was written and the cache is unchanged. 27 sends are journaled in the project (counted conservatively), so 13 remain unused.

- **H32 (2026-11-20): Phase 5 closes with a documented deviation on A8.**
  - The human stops all AWS troubleshooting and authorizes no further Bedrock calls in Phase 5.
  - 6 of the 17 targeted LLM-band items stay unadjudicated live: 4 never sent, 1 throttled (H30 run 2), and 1 with an INVALID output twice that was re-sent once and denied (H31).
  - The 11 VALID cached decisions are kept. The LLM-path metrics are reported from an offline cache replay (run …e7), labeled with their coverage limits.
  - **A8 is not fully met.** Phase 5 is not claimed as fully accepted: the offline deliverable stays ACCEPTED (H27), and the live LLM evaluation is partial.
  - The cause of the permission denial was not investigated (H31: no further troubleshooting).
  - **Authorized:** documentation, final checks, and preparing the commands for the human's commit and push. **Not authorized:** commits or pushes by agents, Phase 6, provider switches.

## Orchestrator interpretations (routine; the human may override)

- **O1. MatchDecision stays v1 (H2).** Entity-resolution conventions, documented in `modules/entity-resolution/ER.md`:
  - The match path is a `rulesFired` entry `path:<exact-id|deterministic-bibliographic|probabilistic|llm-adjudicated>`.
  - The `mc1:` candidate ID is cited in `provenance.sourceRecordIds`.
  - `modelVersion` is `<model-id>@<prompt-version>` on the LLM path and empty otherwise.
  - An unresolved or conflict decision still carries a confidence in [0,1], as the v1 validator requires; its meaning is documented in ER.md.
- **O2. Normalizers used only by entity resolution live in the module.** This covers Semantic Scholar IDs, repository URLs and name comparison. `docs/agents.md` §3.4 puts only normalization shared by more than one module in core. If a second module needs one later, it moves to core through domain-engineer.
- **O3. Interim configuration (H7).** Until a core configuration contract is signed off (DP-1):
  - Thresholds, the LLM band, budgets and feature weights live in entity-resolution's own **versioned policy definition**, which is part of the scoring policy.
  - Deployment-specific LLM settings (model ID, Region) come from an explicit settings file with **no defaults**.
  - A committed `*.example.conf` uses placeholders only.
  - Nothing is added to the core `scholarchain.*` configuration contract without sign-off.
- **O4. Execution model (H3).** Entity resolution runs as a plain JVM job inside `modules/entity-resolution`. It reads the curated files through core types (it depends on core only) and writes sorted, deterministic output.
- **O5. Output location.** Until a core layout contract exists (DP-4), outputs go under a documented, entity-resolution-owned run directory (`{root}/derived/entity-resolution/run=<run>/…`). Phase 6 must not read them until DP-4 is decided.
- **O6. Gold-set location.** `modules/entity-resolution/src/test/resources/gold-set/labels/` (the `docs/agents.md` §3.1 convention, which the guard enforces).
  - The review queue and empty templates go outside `labels/`.
  - Each pair's dev or test split is assigned **before labeling**, from a hash of the pair, and recorded in the queue.
- **O7. Slice order:**
  - ER-A, ER-B, ER-C, ER-D and ER-E, one editing agent at a time.
  - The dataset-engineer sample comes after ER-B.
  - Proposal-only work by factory-engineer and build-engineer (DP-2, DP-3) happens only between editing agents.
- **O8. Researcher authoritative DIFFERENT (2026-11-16, amends the ER-B1 work order, item 4.5).** Raised by the ER-B1 agent: OpenAlex is known to split one author across several A IDs.
  - **ORCID DIFFERENT → REJECTED**, reason `AUTHORITATIVE_DIFFERENT`. An ORCID is self-asserted by the person.
  - **OpenAlex-A or Semantic Scholar author DIFFERENT → capped at UNRESOLVED**, reason `AUTHORITATIVE_DIFFERENT_SPLIT_CAVEAT`. These IDs are algorithmic disambiguation and are not proof of different people.
  - On every non-exact path, neither case ever gives ACCEPTED. The ER-C cluster re-check still refuses merges with disjoint values.
  - This is the conservative choice, because it never merges. It is flagged for the human match-policy review.
- **O9. Interim conservative answers to the R-ER-B1 policy questions (2026-11-16).**
  - These are used until the human match-policy review. Each one only removes ACCEPTED outcomes or sends them to UNRESOLVED; none adds a merge. The human may override any of them.
  - **Q3, DB-W1:** fires only when the normalized title has at least 4 non-stopword tokens and is not in a documented generic-title list ("preface", "editorial", "introduction" and so on), and both works have at least 2 authors. Otherwise the pair goes to the probabilistic path.
  - **Q4, name-only evidence:** on the probabilistic path, a researcher pair whose only positive evidence is name, suffix, source prior, venue or year — with no coauthor, affiliation or exact-ID SAME — is capped at UNRESOLVED, reason `NAME_ONLY_EVIDENCE`.
    - The pair may still be LLM_ELIGIBLE when its score is in the band.
    - This leaves the X3 sufficiency question to the human.
  - **Q8, multi-valued SAME:** the exactId feature of a namespace where either side is multi-valued is omitted, reason `MISSING_EXACT_ID_MULTI_VALUED`.
  - **Q8, capped pairs:** a pair capped by an authoritative DIFFERENT (O8) is never LLM_ELIGIBLE.
  - **Q5:** a one-sided suffix stays missing. **Q2** and **Q6** are unchanged.
  - **Versioning:** the label stays `er-v1`, because no run has been recorded or committed under it. The digest must cover these rules.
- **O10. Interim answers to R-ER-B2 (2026-11-17).** The orchestrator follows the existing contract or takes the stricter option. The human may override any of these.
  - **P1:** the manifest `inputs` list every record-type directory the run reads (CONTRACTS.md:1010-1011). This corrects the orchestrator's ER-B2 work-order omission and is not a policy change.
  - **P2:** `startedAt` is the real wall-clock start (CONTRACTS §3.7, Records.scala:376-377). `decidedAt` stays the decisions' logical time. The manifest is already root-dependent, so the decision files stay byte-identical.
  - **P3:** a selected-run directory without `_SUCCESS`, for any record type the run reads, **fails the run** (exit 1). Duplicates, differing duplicates and blank lines are counted in summary.json.
  - **P6:** the run directory is set to mode 755 after the rename, and this is documented.
  - **Deferred to the human, documented only:**
    - P4 and P5, with DP-4;
    - P7, P8, P9 and P10 (current behaviour stays).
- **O11. Interim answers to R-ER-C1 (2026-11-17).** Each answer prevents merges or fails safe. **None changes the `sr1:`/`r1:` formula.**
  - **Q3 (stable-ID formula; human sign-off required):** the formula stays exactly as signed off. A researcherId shared by two clusters **fails the run** (a Left listing the colliding clusters). Whether to fall back, merge or fail permanently stays the human's decision (DP-5, below).
  - **BLOCKER-2:** a merge is refused when the merged cluster would hold **two or more distinct values** of any single-valued authoritative namespace, whatever the overlap. The ER.md overlap rule is withdrawn.
  - **Q5:** a DB-M1 decision whose cited work link was refused is rewritten to **UNRESOLVED**, with rule `er-cluster-v1:link-refused` and reason `CLUSTER_LINK_REFUSED`, and is not an edge.
  - **Q6:** same-work co-authors are detected by `sw1:`, by `AuthorMention.workId`, **and** by membership of the same **work cluster** at different positions. The researcher check uses the work clusters, which are computed first.
  - **Q2:** the edge tie-break is the canonical (sourceId, targetId) pair, which does not depend on the run, in place of `decisionId`.
  - **MAJOR-2:** `r1:` is decided on every ACCEPTED decision with both sides in the cluster, applied or redundant.
  - **Q1:** keep `md1:` and the pairwise `policyVersion`, and amend ER.md R5. **Q4:** unchanged.
- **O12. Interim answer to R-ER-C1-2 P5 and N-MINOR-1 (2026-11-17), merge-preventing.**
  - A DB-M1 decision whose cited work link has a side outside the work universe is rewritten to UNRESOLVED (`CLUSTER_LINK_UNCHECKED`) and is not an edge.
  - Non-empty `outsideUniverse` counts are reported in the cluster report.
  - **R-ER-C2 P3 (O13, interim):** a resolvedWorkId issued to two or more work clusters is treated like DP-5. It fails the run with `RESOLVED_WORK_ID_COLLISION (DP-5 pending)` and a diagnostic. Its final handling is folded into DP-5.
  - **R-ER-C2 P4 (O13, interim, stricter):**
    - an authorship's `matchDecisionId` must be ACCEPTED, and must have the mention itself as a side;
    - its workId must equal the resolvedWorkId of its own `sw1:`;
    - decision outputs must cite only `md1:` links that exist in the run and concern the decision.
  - **If the real run hits a DP-5 researcherId collision,** ER-C2 does not work around it. It writes a diagnostic to the scratchpad (count, colliding IDs, cluster sizes and causes) and returns BLOCKED-ON DP-5.
- **O14. Interim answers to R-ER-C2-2 (2026-11-17), merge-preventing.**
  - **Q1:** a record work ID carried by two or more work clusters is treated like an O13 P3 collision. It fails the run with `RECORD_WORK_ID_COLLISION (DP-5 pending)`, reported in the same diagnostic, even when the representatives differ. Final handling folds into DP-5 and DP-4 (MentionPair remapping).
  - **MINOR-B:** an authorship's cited `sw1:` must be the mention's own source work.
  - **MINOR-A:** the stale diagnostic is removed before the run directory is published, never after.
  - **MINOR-A..C and NIT-A..E** are repaired now through the normal process, in bounded order ER-C2R2, rather than deferred. The human may still override.
  - **Q2:** DP-5 is extended to cover work IDs. The 5 DOI-identical collisions in real run g are listed in `ER-C2R-report-and-verification.md`.
- **O15. Interim answers to R-ER-D1 (2026-11-17), conservative, until the human's match-policy review.**
  - **P1 (md1 reuse):** keep replacement semantics. The LLM decision keeps the prior's md1, and **exactly one decision per md1 may ever be persisted in a run**. ER-D2 enforces this and fails on a second one.
  - **MINOR-5 (provenance):** the LLM decision must cite the template sha256, a sha256 of the canonical request, a sha256 of the raw response, and the prior's rule or reason context.
    - Use only fields the core MatchDecision contract already allows.
    - If the contract cannot hold them without a change, record them in an ER-owned sidecar (ER-D2) and report it; never change core.
  - **P2:** ~~an O8-refused decision keeps the model's confidence and carries LLM_ACCEPT plus LLM_O8_REFUSED, as built.~~ **Superseded by H16 Q2:** every answer is a Left, `LLM_ROUTING_INTEGRITY_ERROR`, and `LLM_O8_REFUSED` is retired.
- **O16. Interim reading of H16 Q2 (2026-11-17, R-ER-D1-3 Q2).** "Authoritative-ID restriction" means a DIFFERENT in an **authoritative** namespace only, as the pipeline's `outcome.different` and ER.md §4.2 define it. A DIFFERENT in a supporting namespace (for example `repo-url`) does not block LLM routing. Unknown namespaces fail closed. The human may override this toward the conservative behaviour (Q2).
  - **R-ER-D1-3 Q1:** the behaviour of `er-adjudication-map-v1` changed without a version bump; it is treated like the prompt under H16 Q1 (frozen at the first recorded ER-D2 run).
- **O17. Interim answers to R-ER-D2a (2026-11-17), conservative, pending the human's match-policy review.**
  - **MAJOR-1:** each store directory takes an exclusive lock file (atomic `CREATE_NEW`) around every read-modify-write.
    - The lock is never broken automatically. A lock left by a crash fails closed with a documented manual-recovery message.
    - Single-writer is also documented.
  - **Q1 (fake mode):** `FakeAdjudicator` may stay in main for `mode=fake`, but **only a live adjudicator may write to the cache**. Cache entries record an `adjudicatorKind`, and Replay serves only live entries. Fake output is never replayable as model output.
  - **Q2:** a decision that carries any fallback code is **not sendable within the same run**. `keepUnresolved` keeps `LLM_ELIGIBLE` for now, so a later run may retry (pending review).
  - **Q3:** a whole-run failure on a Fault, a build error or a mapping Left stays as built (fail closed), pending review.
  - **Q4:** budget exhaustion is **sticky**, as the parent order says: after the first refusal, every remaining pair is `LLM_BUDGET_EXHAUSTED`.
- **O18. Interim answers to R-ER-D2a-2 (2026-11-17), conservative, pending the human's match-policy review.**
  - **P1:** **no non-Live adjudicated decision can reach a ResolveRun output.**
    - The ResolveRun settings accept `mode` = `disabled|replay` only. `fake` stays a test-only adjudicator, not a run mode. This narrows parent deliverable 7, which listed `fake`.
    - Provenance records `adjudicatorKind`, and a `WritePermit` is refused for any kind other than Live or Replay-of-a-Live-entry.
    - The human may restore fake mode for, for example, demonstration runs, with outputs marked.
  - **P2:** sticky exhaustion that skips free cache hits is kept as built.
  - **P3:** the provenance sidecar also stores the response's decision and reason codes, and `verify` checks the decision's codes against them. The provenance schema is bumped; nothing is released.
- **O19. Interim answers to R-ER-D2b (2026-11-17), conservative, pending the human.**
  - **Q1:** the cache and provenance stores stay in manifest `parameters` (path plus manifest sha256). No core change is requested; the human may route a core `RunInput` extension to domain-engineer.
  - **Q2:** `persist` stays strict: a stored decisionId is refused even when the entry is identical. A rerun after a failure uses a fresh provenance directory, as documented.
  - **Q3:** each provenance entry records its ER `runId`. Leftover entries from a failed run are identified by cross-checking against that run's published `match-decisions`, which ER.md documents. A post-publication status write is not added.
  - **MINOR-1:** fixed now, not deferred: batch persist, then verify, then issue permits.
- **O20. Interim answers to R-ER-D2b-2 (2026-11-17), conservative.**
  - **Q1 (NIT-A):** settings errors never contain key text. Unknown and credential-like keys are reported by line number only, and the error may list the fixed known keys.
  - **Q2 (NIT-B):** add the run-level verify-failure test.
  - **Q3:** document a retention note only. Nothing is deleted automatically; no agent deletes stores.
  - These and NITs C–F go to the first bounded order of ER-E, as a preliminary item.
- **O21. Interim answers to R-ER-E1 (2026-11-17), conservative, pending the human (labeling design is the human's).**
  - **Q1:** the strata, the manifest and anything outcome-revealing go to a separate `sealed/` subdirectory of the output. The labeler receives only the `labeler/` files.
  - **Q2:** the labeler does **not** see `split`. It is removed from `queue.csv`, `queue.jsonl` and `labels-template.csv`, and kept in `sealed/`. ER-E2 recomputes it from the candidate ID (NIT-10).
  - **Q3:** the target stays at 300, pending the human. The generator prints a warning, and records it in the sealed manifest, when there are fewer than 200 test items. The human decides the target and labeling effort.
  - **Q4:** yes. ER-E2 must report per-stratum or inclusion-weighted estimates, using the `available` and `sampled` counts, and never present raw pooled precision or recall as population estimates.
  - **Q5:** NIT-B is accepted as partial for now. The test is renamed accurately, and no fault-injection seam is added. The human may require one.
  - **Q6, Q7:** human decisions. No change beyond clearer wording.
- **O22. Interim answers to R-ER-E1-2 (2026-11-17), conservative, pending the human.**
  - **Q1:** `candidateId` and `candidateSourceRecordIds` move to `sealed/`. The labeler keeps `itemId`, the per-side evidence, source record IDs and public URLs. Any remaining recomputation risk from the per-side IDs is documented.
  - **Q2:** zero candidates, or decisions present with zero joined, is a refusal (exit 1).
  - **Q3:** the 0.9 join-rate threshold stays as an interim value, pending the human.
- **ER-E1R2 is prepared but not dispatched.** It waits on the human's §8.3 decision after the ER-E1R overrun.
  - **P3, P4:** unchanged; pending the match-policy review.
  - **MINOR-3:** escape all non-ASCII characters in the data block (`\uXXXX`) rather than a deny-list. This is the conservative choice.

## Pending decision packages (need human approval; that workstream stops until decided)

- **DP-1:** a core configuration contract for entity resolution, `CONTRACTS.md` §8.2 (domain-engineer):
  - accept, reject and unresolved thresholds;
  - the LLM band;
  - model ID, Region and prompt version;
  - call and token budgets.
- **DP-2:** the gold-label shell-write guard fix (factory-engineer). Constitutional: ratification and a session restart.
- **DP-3:** the AWS SDK Bedrock dependency (build-engineer and dependency approval), together with the live Bedrock test proposal.
- **DP-4:** core layout record types and contracts for entity-resolution outputs that Phase 6 reads (domain-engineer, sign-off).
- **DP-5 (2026-11-17, R-ER-C1 Q3; stable-ID formula, human sign-off):** what happens when the same `sr1:` anchor (an OpenAlex A ID) or the same verified ORCID would be issued to two unjoined clusters.
  - **Options:**
    - (a) fall back to the `am1:` anchor for every colliding cluster (an amendment to the formula, domain-engineer for CONTRACTS §3.6);
    - (b) merge the clusters, which the cluster-conflict check may forbid;
    - (c) fail the run, the interim O11 choice.
  - **Meanwhile:** the formula is unchanged, and a collision fails the run. If ER-C2's real run hits a collision, ER-C2 is BLOCKED ON DP-5.
