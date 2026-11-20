# Decisions brief (H22): labeling defaults, merge policy, LLM path, 2026-11-19

Assembled by the orchestrator. Each item gives the exact proposal, a recommendation and its consequence. Nothing here takes effect until the human approves it.

## A. Labeling defaults (LABELING.md; currently PROPOSED)

1. **The label set: MATCH, NON_MATCH, UNSURE.** Recommend: keep. These are the README's three outcomes.
2. **UNSURE needs a note; an UNSURE without one refuses the whole label set.** Recommend: keep (fail closed). The consequence is that one missing note blocks evaluation until it is fixed, which is a quick edit. The alternative, a warning only, risks unexplained UNSURE labels.
3. **Different ORCID iDs are strong evidence, not conclusive.** If you suspect a duplicate ORCID record, label UNSURE with the note `orcid-duplicate?`. Recommend: keep. Each such UNSURE uses margin, but these cases should be rare.
4. **DBLP homonym suffixes are never decisive on their own.** Decide from the works, coauthors, affiliations and identifiers. Recommend: keep. This avoids grading the pipeline against DBLP's own decision. The DBLP-suffix stratum (30 items) may produce more UNSURE labels.
5. **Preprint versus published.** MATCH when the authors and the contribution are the same, even if the title, DOI, year or venue differ. NON_MATCH for an extended journal version, or for a merged or split work. UNSURE when you cannot tell. Recommend: approve. The `preprint-rule-proposed` note requirement is then dropped.
6. **Allowed evidence:** the item's fields and the public pages it links (DBLP, DOI, OpenAlex, ORCID, arXiv) plus pages one hop from them. Never `sealed/`, the pipeline outputs, scores, or someone else's labels. Recommend: keep.
7. **The label manifest:** `labels-manifest.json` = `{"files": {"<name>.csv": "<sha256>"}}`, written by you after labeling and required for FULL and PARTIAL reports. Recommend: keep.
8. **The hand-out hash:** you record the sha256 of the t360 `sealed/queue-manifest.json` in your gate record before you label. ER-F3 reports this value. Recommend: keep, as H19 Q4 requires.
9. **Hand out only `labeler/`.** Recommend: keep.
10. **Threats to validity:** a single labeler, blinding by protocol only, and the strata described in reports you have read. Recommend: accept, with each stated in the evaluation report.
11. **Work per-path figures:** the work cells hold 1–5 items, so the intervals will be very wide. Recommend: accept, with the limitation stated.

## B. Remaining merge-policy decisions (DP-5 b, R-ER-F1 Q1–Q5)

1. **Does an OpenAlex author ID count as "verified" for merging?** Proposed: yes, unless the exact policy disputes it (a K1 conflict group). Recommend: yes. H21 named it, and K1 blocks disputed IDs. This affected no merge on the real run. If the answer is no, an OpenAlex-only collision fails the run closed.
2. **When one cluster in a merge group conflicts, refuse the whole group.** Proposed: yes, refuse the whole group. Recommend: yes; it is conservative and deterministic. Any such case stops the run and comes to you.
3. **The version label stays `er-cluster-v1`, with the merge rule recorded as `policyVersions.cluster-merge`.** Recommend: keep. No successful real run predates the merge.
4. **Merge provenance lives in `cluster-report.json` and the run manifest, not in the researcher or work records.** Recommend: accept for Phase 5. Changing the records is a core schema change (DP-4 territory). Phase 6 must read `cluster-report.json` to explain an authorship that a merge alone joined (no decision ID, confidence 1.0).
5. **Does a REJECTED pairwise decision between two clusters block a merge?** Proposed: no. Only a CONFLICT decision, or a refused edge, blocks it. Recommend: no. A verified shared identifier is stronger evidence than a low probabilistic score. The orchestrator will have the next review count whether any of the 6 real merges had a REJECTED decision between them.

## C. The LLM-adjudicated path: is a live run required, and what is the minimum?

**What the README requires.** README:1232 lists "Metrics by match path: exact ID, deterministic bibliographic, probabilistic, and LLM-adjudicated". README:1222-1225 require bounded LLM adjudication with a strict schema, abstention, no new identifiers, and caching. The machinery is built and tested offline with fake and replay adjudicators. **No LLM-adjudicated decision exists, so that path's metrics cannot be produced.** A strict reading requires at least a bounded live run. Without one, the deliverable has a documented gap in the rubric's 1.5-point entity-resolution item. That is a judgement about grading, not a certainty.

**Prerequisites for any live call (DP-3; none exist yet):**
1. A Bedrock client dependency: build-engineer adds the entry, and you approve it (DP-3 option a, the pinned Anthropic Java SDK with its Bedrock backend; or option b, the AWS SDK v2 `bedrockruntime`).
2. A live `Adjudicator` implementation (entity-resolution-engineer), tested offline.
3. You enable model access for Claude Haiku 4.5 in `us-east-2`, read the exact model or inference-profile ID, and run one prepared command from your own terminal with your AWS profile. No agent touches credentials.

**Options:**

| Option | Calls | Estimated cost* | Compliance | Extra work |
|---|---|---|---|---|
| **L0: no live run** | 0 | $0 | Gap: no LLM-path metrics; documented as a deviation | None |
| **L1: targeted (recommended)** | 3 smoke calls plus the queue's LLM-band items (17 in t300; t360 reported by ER-F3), each with at most one retry: **≤ 40 calls** | ≈ **$0.15–0.25** | LLM-path metrics exist, but from about 12–15 test items, so the intervals are wide | Prerequisites 1–3, plus an "adjudicate only these items" option, because the runner caps by `decisionId` order and a plain cap would miss the queue items |
| **L2: the full band** | 5,288 calls, up to about 10,600 with retries | ≈ **$21**, up to about $42 in the worst case | Full: Phase 6 also gets adjudicated identities | Prerequisites 1–3; a longer run (rate limits) |

\* The estimate assumes about 2,000 input tokens and 400 output tokens per call (DP-3 sizing, **unverified**; the actual request size can be measured offline first), at Anthropic first-party Haiku 4.5 rates of $1 / $5 per million tokens. **Amazon Bedrock prices must be checked on the AWS pricing page before approval.**

**Recommendation: L1.** It meets the README's per-path requirement with a strictly bounded spend (≤ 40 calls, enforced in code by the budget guard). It also exercises abstention on real data. The Bedrock client is reused later by the Phase 9 runtime agents (rag-engineer).

**Open technical point to verify before L1:** EvaluateRun may check that the resolution run matches the queue's recorded `resolvedDecisionsSha256`. An adjudicated run is a new run, so the agent must confirm how the harness joins it. One option is to evaluate the adjudicated decisions against the same sealed queue under a documented rule.

**What needs your approval, in order:**
1. L0, L1 or L2.
2. If L1 or L2: the DP-3 dependency option and a build-engineer order.
3. Then, separately, the live run itself: budget caps, Region, the model ID you read, and that you execute it.
