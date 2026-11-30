# Phase 14 prompts (human work orders, verbatim)

Extracted by the orchestrator from the session transcript (the human's pasted messages), in order.
Timestamps are UTC from the transcript. Only the paste markers were removed; the text is unchanged.

## Phase 14 start (preparation request) (2026-11-29T04:38:39.407Z)

```text
Begin Phase 14 preparation.

Human prerequisite updates:
- Phase 13 provisionally accepted, committed and pushed at 985e03ca867842c0152436ea7ac64e7b302a5c64.
- Docker Desktop 4.100.1 installed and running.
- Docker client, engine, Buildx and hello-world container execution verified successfully on amd64.
- Fresh checkout created at ~/ScholarChain-phase14-validation at the exact closure commit with a clean working tree.
- Initial fresh-checkout validation encountered a missing PyYAML dependency under Python 3.14.2.
- Corrected the terminal PATH to use existing Anaconda Python 3.13.5 with PyYAML 6.0.2. No installation or source changes required.
- Fresh-checkout sbt -batch check completed successfully at approximately 10:30 PM CST on November 28.
- Human-reported results: 4,500 Scala tests passed, 387 Python tests passed, zero failures or errors, eight expected gated tests ignored, and 36/36 API benchmark matches.
- Preserve these results as human-reported evidence and identify any additional evidence needed to substantiate them.
- Do not repeat the full validation unnecessarily while relevant inputs remain unchanged.

Read the professor's exact Phase 14 requirements, Phase 13 handback, closure, decision register and Phase 14 preparation records.

Prepare the shortest viable deployment sequence, prioritizing:

1. Reproducible application packaging and Docker image builds.
2. ER v2 regeneration and required graph/data preparation.
3. Current AWS spending and cost-bound verification.
4. Updated Terraform plans and dependency ordering.
5. Actual deployment and service readiness.
6. Successful evidence-backed collaboration query.
7. Demonstration recording and evidence archival.
8. Safe cleanup of billable resources.

The total project budget remains $25, including prior AWS spending and external API costs.

The submission deadline is Monday, November 30, at 8 PM CST. It is currently approximately 10:35 PM CST on Saturday, November 28. Prioritize completing the live deployment tonight and preserving sufficient time and budget for Phases 15–17.

Identify opportunities to parallelize independent preparation tasks safely. Avoid unnecessary repeated validation, redundant agent work and expensive idle cloud resources.

Identify exact commands, estimated durations, prerequisites, approval boundaries, cost exposure and rollback procedures. Distinguish required functionality from optional functionality and disclose any reduced deployment scope and its implications for the professor's requirements.

Follow the established agent ownership, independent review, evidence reporting and human approval requirements.

Preparation only. No AWS calls, paid API calls, Terraform apply/destroy, Git mutations, source modifications or deployment execution without separate human approval.

Do not fabricate evidence or represent local validation as successful live AWS validation.

Return an actionable execution plan, critical path, estimated completion time and the first human approval gate.
```

## G2(a) approval, H14-1..H14-4 (2026-11-29T04:43:00.932Z)

```text
Human approval G2(a): APPROVED.

Authorize the local data lane using entity-resolution-engineer, spark-engineer and independent code-reviewer, in the proposed sequence.

Requirements:
- Local execution only.
- Use existing Hadoop inputs and regenerate ER v2 outputs.
- Compare against historical h3 results without modifying historical evidence.
- Rebuild the Spark graph and validate its outputs.
- Keep generated data outside the repository.
- No paid model calls or AWS operations.
- Preserve actual run evidence and report failures accurately.

G2(b) remains pending until AWS authentication is verified.

The previously used AWS role was AccountFullAccessRole, not a verified read-only IAM role. Do not assume a read-only profile exists. The intended Region remains us-east-2.

Identify the exact human authentication and identity verification commands. Distinguish immediately executable Terraform plans from plans blocked on unapplied dependency outputs.

The proposed reduced deployment scope is accepted for planning purposes only, not as final acceptance of all professor requirements. Preserve a path toward live semantic retrieval, model synthesis and elasticity experiments within the remaining budget.

Account for the two Phase 14 documentation files already created and preserve clean-checkout deployment requirements.

Begin the approved local data lane now while the human completes prerequisite evidence verification and local packaging.

No AWS calls, Git mutations, Terraform apply/destroy, paid API calls or billable deployment until separately approved.
```

## ER14-1 decisions, H14-5..H14-8 (2026-11-29T05:05:53.471Z)

```text
Human decisions for ER14-1:

Approve Option H + R conditionally, to preserve the possibility of completing the initial live deployment tonight while repairing the ER v2 issue.

H14-5 — ER policy repair:
- Preserve the cannot-link safety rule and the F9 own-sides reference invariant.
- Prefer representing cross-member cannot-link causes as explicit cluster-level provenance rather than weakening F9 globally.
- Have entity-resolution-engineer inspect the existing contracts and determine the smallest compatible repair.
- Preserve the er-cluster-v2 label only if justified by the existing versioning contracts.
- Add regression tests covering cross-member cannot-link conflicts, valid provenance, invalid references and fail-closed behavior.

H14-6 — Repair authorization:
- Authorize the entity-resolution-engineer repair, focused regression tests, independent code review, full validation and subsequent ER v2 regeneration.
- Preserve the failed ER14-1 evidence and all historical h3 evidence.
- Do not fabricate successful results.
- Before modifying source, propose an isolated repair workspace so that the deployment commit, image tags, plan checksums and validation evidence remain consistent.
- Any Git worktree, branch, commit or other Git mutation requires separate human execution and approval.

H14-7 — Historical demonstration data:
- Conditionally approve using the existing Phase 6 graph as explicitly labelled historical ER v1 sample data for the initial Phase 14 demonstration.
- This is a narrow exception to G11-9 for loading existing historical sample data, not authorization to perform new graph processing using obsolete ER outputs.
- Locate the actual historical graph artifacts, verify their checksums, provenance and compatibility with the current loader before proceeding.
- Never relabel historical data as ER v2.
- The repaired ER v2 graph remains required for subsequent current-data evaluation.

H14-8 — Deployment integrity:
- Do not modify .git/info/exclude or hide Phase 14 documents to satisfy the clean-tree gate.
- Propose a reproducible, independently reviewable solution to the approval-file and commit-SHA conflict.
- Keep deployment and repair artifacts clearly separated.
- Do not grant agents full-access AWS credentials without separate explicit approval.

Continue independent local preparation and historical graph discovery while resolving these blockers.

G2(b) remains pending human AWS authentication verification.

No AWS calls, Terraform apply/destroy, paid model calls, Git mutations or billable deployment are authorized by this message.

Return the immediate human actions, revised critical path and any additional decisions required. Prioritize a working, accurately documented deployment tonight without compromising security or evidence integrity.
```

## Revised execution plan, H14-9..H14-14 (2026-11-29T05:39:34.907Z)

```text
Human decisions for the revised Phase 14 execution plan:

H14-9 — St14-2 APPROVED:
- Authorize storage-engineer to implement the missing graph activation CLI.
- Include the local real-Parquet compatibility check using the verified Phase 6 artifacts.
- Preserve fail-closed behavior, explicit run confirmation, existing registry invariants and authentication requirements.
- Activation must not allow incomplete or invalid graph runs to become ACTIVE.
- Include meaningful positive and negative regression tests.
- No actual AWS activation or other AWS calls.

H14-10 — IN14-1 APPROVED:
- Authorize infra-engineer to repair the deployment approval-file and commit-SHA conflict.
- Preserve clean-tree enforcement, exact commit binding, plan checksum verification and explicit human approval.
- Do not weaken or bypass deployment safeguards.
- Include regression tests for missing, invalid, mismatched and valid approval records.
- The repaired and reviewed commit X-prime will become the proposed deployment commit.

H14-11 — Validation:
- Run focused tests after each repair.
- Run one comprehensive sbt -batch check covering both completed repairs, with independent code review.
- Avoid unnecessary duplicate full-suite execution.
- Preserve actual results and disclose unresolved findings.

H14-12 — Workspace layout:
- Approve the proposed separate deployment clone and original repair workspace in principle.
- Human performs all Git mutations.
- Keep the deployment commit immutable once approved.
- Ensure every Terraform plan and deployment record is bound to the correct source commit.
- Do not copy or migrate Terraform state.
- Do not hide untracked documentation or weaken clean-tree checks.

H14-13 — AWS execution ownership:
- Approve the human-only planning and deployment approach in principle.
- The human will run approved AWS commands, plans, applies, deployment and smoke tests.
- Agents may prepare commands and independently review redacted evidence.
- Disclose the human execution arrangement accurately relative to the professor's deploy-engineer work order.
- No agent receives full-access AWS credentials.
- G2(b) remains pending authentication verification.

H14-14 — Scheduling:
- Do not automatically move W4 to Sunday morning. The human has limited availability on Sunday.
- Prioritize completing both deployment-critical repairs tonight.
- Reassess W4 timing after validation, packaging, cost verification and plan approval.
- Do not start a billable window unless the human can supervise it through verified cleanup.

Begin St14-2 immediately, followed by IN14-1, respecting single-editor ownership.

Preserve the historical graph evidence and the ER14-1 failure evidence. The ER v2 repair remains outstanding and must not be represented as complete.

Return exact human actions and updated critical-path estimates as work progresses.

No AWS calls, paid model calls, Git mutations, Terraform apply/destroy or billable deployment are authorized by this message.
```

## Repair round, H14-15..H14-19 (2026-11-29T14:21:56.277Z)

```text
Human decisions for the Phase 14 repair round:

H14-15 — Deployment safety repair APPROVED:
- Authorize infra-engineer to repair M1 using strict whole-string validation for plan checksums, Git SHAs and approval paths.
- Reject embedded newlines and malformed values.
- Address approval-file verification and hashing consistency.
- Preserve all existing deployment safeguards and regression tests.
- Document the tracked-clean residual risk.

H14-16 — Test-engineer continuation APPROVED:
- Authorize the bounded continuation of T14-1.
- Run focused regression tests after the infrastructure repair.
- Preserve the two regression tests that exposed M1.
- Return the complete required agent report, including actual test counts, commands, results and guard incidents.
- Do not weaken assertions to obtain passing results.

H14-17 — Storage documentation APPROVED:
- Authorize storage-engineer to correct the documentation findings only.
- Preserve the validated activation implementation.

H14-18 — Comprehensive validation:
- Complete the repairs using established single-editor ownership.
- Run one comprehensive sbt -batch check after the repairs.
- Avoid overlapping comprehensive test processes wherever possible.
- Obtain an independent re-review.
- Do not disable hooks, modify test markers, suppress failures or bypass validation requirements.
- Preserve the failed full-check evidence and successful isolated API suite rerun.
- Do not claim that the API failures were conclusively caused by resource contention until comprehensive validation succeeds.

H14-19 — Scheduling:
- It is now approximately 8:21 AM CST on Sunday, November 29.
- The submission deadline is Monday, November 30, at 8 PM CST.
- Approximately 35 hours and 39 minutes remain.
- Prioritize the shortest viable path to a working deployment, meaningful evaluation, demonstration and final submission.
- The human has limited Sunday availability.
- Do not open W4 until the human explicitly confirms availability to supervise deployment through verified cleanup.

Begin the approved repair round immediately.

Preserve the existing $25 total project budget and all previous security, evidence, ownership and human approval requirements.

No AWS calls, paid model calls, Git mutations, Terraform apply/destroy or billable deployment are authorized by this message.

Return the actual validation results, independent review verdict, exact remaining blockers and immediate human actions.
```

## Local acceptance and submission scope, H14-20..H14-21 (2026-11-29T19:25:04.375Z)

```text
Human verification: I ran `/usr/local/bin/bash -n scripts/deploy.sh` in ~/ScholarChain and received EXIT=0.

H14-20 — Local repair acceptance:
- Accept the successful full check 2 and the independent R-P14-2 review, with its human syntax verification condition now satisfied.
- Accept the remaining minor findings and nits for the current local submission scope, with explicit disclosure.
- Do not use the live smoke-test script with real credentials given the outstanding URL-validation finding.
- Preserve the missing test-engineer hand-back and all guard incidents accurately.
- Do not initiate another implementation or repair round.

H14-21 — Submission scope:
- The human has reached the Sunday afternoon development cutoff and intends to submit today.
- W4 will remain closed. No further live AWS deployment is authorized.
- Close Phase 14 as locally validated but incomplete against the full deployment gate.
- Explicitly disclose the outstanding ER v2 regeneration, live deployment, semantic retrieval and other unverified functionality.

Prepare the Phase 14 closure documentation, decision register, handback and progress ledger.

Provide the exact human Git staging commands, expected changed files, staged security checks and proposed commit message.

After this commit, we will transition directly to final submission preparation, consolidating existing Phase 15 and 16 evidence and prioritizing Phase 17 deliverables.

Read the professor's exact final submission requirements and prepare a prioritized submission checklist. Distinguish mandatory deliverables from optional improvements.

Do not begin additional implementation, repeat the successful full test suite unnecessarily, or claim unfinished requirements are satisfied.

No Git mutations, AWS calls, Terraform apply/destroy or paid API calls are authorized.

Prioritize a viable, reproducible and accurately documented submission today.
```

> Gap, disclosed by the orchestrator at 20:10 CST on 2026-11-29: the human messages H14-22..H14-30
> are not transcribed verbatim here. They are summarised in decision-register.md, and the session
> transcript holds the exact text. The message below (H14-31) is verbatim.

```text
Commit B has been committed and pushed to origin/main at a51883b.

Both credential-pattern and email-pattern matches were verified as harmless documentation and regression-test content. The autograder repair backlog remains untracked intentionally.

We are proceeding toward full Option F deployment.

Given the current time, immediately provide an updated critical path for completing Phase 14 tonight, followed by Phases 15–17 and submission.

Prioritize the live evidence-backed collaboration query, Neptune, DynamoDB, S3 Vectors, live LLM synthesis, microservices and recording the required demonstration evidence.

Provide revised cost estimates, a proposed new hard teardown time, and the exact next human terminal commands for the first deployment gate.

Do not repeat completed local validation unnecessarily.

The $25 total project budget remains unchanged. No billable provisioning or Terraform apply is authorized until the revised schedule, cost bounds and relevant plans are explicitly approved.

W4 remains closed pending human approval.
```
