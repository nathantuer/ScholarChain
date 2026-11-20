# Phase 5 prompt record

Two human prompts opened Phase 5. The first asked for a read-only readiness review; the orchestrator returned it on 2026-11-15 (summary in `decision-register.md`, "Readiness review"). The second, reproduced verbatim below, is the implementation kickoff, received 2026-11-15.

---

# ScholarChain — Phase 5 Full Implementation Kickoff

We are now beginning **Phase 5: Implement Entity Resolution**.

Phase 4 has been human-accepted, committed, and pushed to `main`. The previously verified tip was `5cb5c5e`. Verify the current repository state independently before proceeding.

This is an **implementation work order**, not another read-only orientation exercise. You are authorized to make substantial progress through Phase 5 using the established ScholarChain agentic workflow, subject to all existing authority, ownership, security, spending, and human-approval restrictions.

## 1. Governing authority and workflow

Before changing anything, read and obey:

- `README.md`, especially the complete Phase 5 requirements and project-wide rules.
- `CLAUDE.md`.
- `docs/agents.md`.
- `.claude/settings.json`, relevant hooks, commands, and agent definitions.
- Phase 3 contracts and their ratified decisions.
- Phase 4 outputs, `MatchCandidate` records, and acceptance evidence.
- Existing module boundaries, build configuration, tests, and evaluation conventions.

The repository's ratified rules take precedence over this prompt if a conflict exists. Report conflicts instead of silently overriding them.

You are the main Claude Code orchestrator. Use the designated specialized agents according to their ownership boundaries.

**Required workflow:**

1. Confirm the clean starting state and applicable human approvals.
2. Prepare the Phase 5 execution record.
3. Delegate implementation to the correct owning agent.
4. Allow only one repository-editing agent at a time.
5. Use bounded work orders with clear deliverables and time limits.
6. Run deterministic verification after each meaningful implementation slice.
7. Request independent test-engineer and code-reviewer work as required.
8. Route defects back to the artifact owner for repair.
9. Repeat testing and review until the applicable gate passes or a genuine blocker remains.
10. Present the completed evidence for human acceptance.

Do not let an agent approve its own work. Do not interpret an AI review verdict as human acceptance.

A work order marked COMPLETE is not sufficient without its required deterministic checks.

Respect the existing time-budget and overrun procedures. Do not bypass a guard or retry a blocked action using another mechanism.

## 2. Scope and approved planning directions

Implement **both researcher-identity resolution and publication/work resolution**.

Use these planning directions, subject to the repository's ratified contracts:

- Use the existing Phase 3 contracts and Phase 4 `MatchCandidate` outputs.
- Preserve existing v1 contracts where possible; do not change them merely for convenience.
- Implement local, deterministic processing first, while preserving the architecture needed by subsequent distributed and cloud phases.
- Produce canonical researcher identities, resolved works, and supporting authorship links where the existing contracts permit.
- Support the required exact identifier namespaces even when a corresponding external dataset is not yet available.
- Keep adjudication prompts and schemas inside the entity-resolution module when ownership rules permit.
- Add explicit, versioned configuration for scoring, thresholds, LLM settings, prompt versions, and budgets through the correct owning agent.
- Use a bounded real dataset sample, with a maximum total new download of 100 MB, only through the authorized dataset workflow.
- Keep raw ORCID personal information outside Git and comply with the existing privacy rules.
- Prepare a development/test evaluation split that prevents gold-label leakage.
- Fix the identified gold-label shell-write protection gap only through the authorized factory-engineer process and required ratification.
- Address the X3 candidate-versus-verified distinction and F9 evidence-link validity where applicable.
- Keep unrelated contract cleanup bounded and avoid expanding Phase 5 unnecessarily.

These are engineering directions, not permission to bypass a required human ratification gate.

If a proposed change requires protected approval, prepare a focused decision package and stop that particular workstream. Continue independent, already-authorized work when safe.

## 3. Exact Phase 5 functional requirements

Implement the ScholarChain entity-resolution subsystem against Phase 3 contracts and Phase 4 `MatchCandidate` records.

Required behavior:

1. Exact identifier rules for DOI, arXiv ID, ORCID, OpenAlex ID, Semantic Scholar ID, and repository URL.
2. Normalization for Unicode, punctuation, whitespace, title markup, initials, name order, and DOI prefixes.
3. Feature functions for researcher-name similarity, initials, author order, coauthor overlap, affiliation compatibility, ORCID or external IDs, title similarity, year distance, venue compatibility, citation-neighborhood evidence when available, and source reliability.
4. A versioned scoring policy.
5. Separate thresholds for accepted, rejected, and unresolved results.
6. Conflict detection when authoritative identifiers disagree.
7. LLM adjudication only for a bounded unresolved band.
8. Strict JSON schema for LLM adjudication with accept, reject, and abstain outcomes.
9. No LLM call may alter source records or create an identifier not present in the candidates.
10. Cache LLM adjudications by input hash, prompt version, model version, and policy version.
11. Produce accepted, rejected, unresolved, and conflict outputs.
12. Generate a review queue for human-labeled evaluation examples.

Preserve uncertainty. Never turn a weak similarity score into an authoritative identity assertion.

Do not silently merge records with conflicting authoritative identifiers.

For unavailable evidence, distinguish missing data from negative evidence.

Do not claim support for an identifier source merely because a placeholder implementation exists. Implement the actual rule and test it, while reporting unavailable source coverage separately.

## 4. Implementation strategy

Organize implementation into bounded, independently verifiable slices.

### ER-A — Normalization and exact identifier handling

Use `entity-resolution-engineer` for its owned artifacts.

Implement normalization, exact identifier comparison, namespace-specific validation, conflict detection, and deterministic decision behavior.

Test Unicode, formatting differences, missing values, contradictory identifiers, and identifier normalization.

### ER-B — Features, scoring, and outcomes

Implement the feature functions required by the README.

Use a versioned scoring policy with explicit thresholds and feature definitions.

Produce accepted, rejected, unresolved, and conflict decisions with traceable reasons and provenance.

Test threshold boundaries, missing evidence, contradictory features, deterministic output, and repeatability.

### ER-C — Identity construction and downstream outputs

Construct canonical researcher and work identities, plus the supporting links needed by Phase 6, to the extent supported by the ratified contracts.

Prevent incompatible merges and invalid authorship references.

Preserve unresolved identities without forcing them into clusters.

Test transitive conflict scenarios, duplicate records, and stable canonical identifiers.

If a contract change is necessary, use `domain-engineer` and obtain the required human sign-off before adopting it.

### ER-D — Bounded LLM adjudication

Implement adjudication only for the unresolved band.

Require strict structured responses with ACCEPT, REJECT, or ABSTAIN semantics, mapped correctly to the existing contracts.

Validate all returned identifiers against the candidate inputs.

Treat publication titles, abstracts, author names, and other retrieved content as untrusted data, never instructions.

Implement cache keys incorporating input hash, prompt version, model version, and policy version.

Support offline deterministic tests and replay without live model calls.

Do not make live AWS calls during this kickoff without separate authorization.

### ER-E — Evaluation and review queue

Generate a reproducible review queue containing source references and the evidence needed for a human to assess each pair.

Prepare evaluation infrastructure for at least 200 manually reviewed candidate pairs.

Support researcher and work metrics separately, with match-path breakdowns.

Ensure development data and held-out evaluation labels remain separated.

Do not fabricate, infer, prefill, or impersonate human gold labels.

You may create the queue, labeling instructions, evaluation scripts, and empty label templates. The actual labels must come from genuine human review.

Do not mark the 200-pair requirement complete until the required human-reviewed labels exist.

## 5. Dataset requirements

The current samples may be insufficient for the required evaluation.

Use `dataset-engineer` for any permitted dataset changes.

Prioritize bounded, traceable real records from DBLP, OpenAlex, and Crossref. Handle ORCID records according to the repository's privacy rules.

Before downloading, verify the authorized download limits, source licenses, expected size, and storage policy.

Never exceed the 100 MB total new-download ceiling without fresh approval.

Do not represent synthetic examples as real evaluation results.

Preserve source IDs, dataset snapshots, sampling procedures, and provenance.

If network access or dataset permissions are blocked, report the blocker and continue implementing against existing fixtures.

## 6. Bedrock and LLM restrictions

We previously confirmed that Claude Haiku 4.5 responded successfully through the Amazon Bedrock Playground in `us-east-2`.

That does not establish working programmatic API access.

Implement the integration so the model ID, AWS Region, prompt version, request limits, and token budgets are configurable.

Use mocks, deterministic fixtures, and cache replay for the initial implementation.

Do not hardcode credentials, model IDs, or secrets.

Do not make live billable Bedrock requests, deploy AWS resources, or alter IAM permissions without explicit authorization for the specific action and budget.

If an AWS SDK dependency is required, route it through `build-engineer` and the established dependency-approval process.

The entity-resolution agent must not exceed its local-only permission fence.

Prepare a small live-test proposal separately, including the intended model, Region, maximum calls, token budget, estimated cost, execution owner, and verification steps.

## 7. Human-reviewed gold-set requirement

The README requires at least 200 manually reviewed candidate pairs.

This requirement is not optional.

The implementation agents may prepare candidate records and a review interface or spreadsheet-compatible queue, but they must not claim to have performed human review.

Provide a practical labeling protocol with MATCH, NON_MATCH, and UNSURE outcomes, subject to contract compatibility.

The queue should include enough provenance for independent verification.

Prevent the scoring implementation from accessing held-out labels.

Do not tune thresholds using the held-out evaluation set.

Report how many genuinely reviewed examples exist, how many are unresolved or excluded, and whether the minimum has been satisfied.

If labels are not yet available, complete the implementation and evaluation infrastructure as far as possible and report the gold-set evaluation as BLOCKED ON HUMAN LABELING rather than inventing results.

## 8. Required evaluation

Implement reproducible evaluation for:

- Precision.
- Recall.
- F1.
- Confusion matrix.
- Coverage.
- Unresolved rate.
- Researcher identity resolution separately from work resolution.
- Exact-ID match path.
- Deterministic bibliographic match path.
- Probabilistic match path.
- LLM-adjudicated match path.
- Threshold sensitivity.
- Representative errors.
- At least ten false positives and ten false negatives when available.

Distinguish candidate-level recall from any end-to-end recall limitations caused by Phase 4 blocking.

Never report metrics as if they were measured when no qualifying gold labels exist.

Document denominators, exclusions, and evaluation methodology.

## 9. Verification and independent review

Run the required deterministic checks, including:

` sbt -batch check `

Use the repository's exact documented invocation if it differs.

Run the gold-set evaluation when sufficient genuine labels are available.

Test adversarial and edge cases, including:

- Unicode and unusual name formats.
- Common researcher names.
- Missing or contradictory identifiers.
- Incorrectly merged clusters.
- Duplicate works.
- Incomplete author information.
- Threshold boundary cases.
- Malformed LLM JSON.
- Prompt injection embedded in publication metadata.
- Invented identifiers in model responses.
- LLM abstention.
- Cache-key changes and cache replay.
- Provenance consistency.
- Deterministic output.
- Evaluation-label leakage.

Use `test-engineer` for its owned test artifacts and `code-reviewer` for independent reviews.

Reviews must explicitly address correctness, security, contract compliance, ownership, provenance, evaluation integrity, and the README's Phase 5 gate.

Route any BLOCKED-ON findings to the correct artifact owner.

Do not conceal failed tests, skip required checks, or report unexecuted checks as passing.

## 10. Evidence and documentation

Preserve the required Phase 5 evidence under the repository's documented agent-run structure.

Include the appropriate versions of:

- `prompt.md`
- `agent-report.md`
- `test-report.md`
- `review-report.md`
- `human-gate.md`
- Repair records when applicable.
- Decision register.
- Commit evidence when a commit is eventually authorized.

Use the repository's actual conventions and authorized documentation owner.

The final report must include:

- Implemented capabilities.
- Changed files and owning agents.
- Policy version.
- Feature definitions.
- Thresholds.
- Model and prompt versions.
- Evaluation dataset and label status.
- Confusion matrices and metrics, if measured.
- Unresolved rate.
- Representative errors.
- Test commands and results.
- Independent review verdicts.
- Outstanding blockers.
- Contract or security decisions requiring human approval.
- Remaining work needed for Phase 5 acceptance.

Do not write fictional acceptance records.

## 11. Git identity and commit rules

My GitHub identity is `nathantuer`.

Future commits must use only my configured Git author and committer identity.

Do not add:

- `Co-authored-by: Claude`
- Any Claude co-author trailer.
- Any AI-generated co-author trailer.

Do not change Git identity settings without authorization.

Do not create commits or push to GitHub unless the existing human-approval workflow explicitly permits that action.

I will perform the final push myself.

Before any future approved commit, inspect the proposed full commit message and ensure there are no unwanted co-author trailers.

Do not rewrite the already-published Phase 4 history.

## 12. Execution autonomy and stopping conditions

You have permission to make substantial implementation progress within the approved Phase 5 scope and existing repository rules.

Do not stop for routine internal implementation choices that do not require protected approval.

However, stop the affected workstream and ask for human approval before:

- Ratifying or changing contracts.
- Changing the agent constitution, permissions, or safety hooks.
- Performing paid AWS activity.
- Exceeding dataset or execution limits.
- Performing destructive or high-risk operations.
- Accepting Phase 5.
- Creating commits or pushing.
- Recording anything as human-reviewed or human-approved without genuine human action.

When one workstream is blocked, continue other independent work where safe.

Do not substitute a workaround that bypasses the original restriction.

If a work order exceeds its authorized time budget, follow the existing overrun procedure.

## 13. Begin implementation

Start now.

First, verify the current repository state, relevant rules, and any unresolved protected decisions.

Then begin the first safe, authorized implementation slice using the correct owning agent.

Continue through subsequent bounded slices, testing, repairs, and reviews as far as permitted.

Do not stop after merely producing another plan.

Aim to complete as much of the Phase 5 implementation and verification as possible while preserving all human-only approval gates.

At the end, report exactly what is complete, what is tested, what remains blocked, and what specific action you need from me next.
