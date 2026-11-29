# Final submission checklist (prepared 2026-11-29, after the Phase 14 closure)

**Sources (the professor's text, read in full):** README.md
- "Agent submission and reproducibility requirements" (:800-841);
- Phase 14-17 (:1956-2191);
- "Required deliverables" D01-D20 (:2759-2785);
- "Agent-generated deliverable evidence" (:2786-2815);
- "Baseline submission" (:2817-2839) and "Minimum acceptance criteria" (:2841-2858);
- "Final report structure" (:2860-2890) and "Demonstration requirements" (:2892-2919);
- "Git logistics" (:2953-2976), "README requirements" (:2978-3002) and "Submission logistics"
  (:3004-3023);
- the rubric and deductions (:3025-3086), and the incident and cleanup requirements (:3111-3152).

Repository state, observed read-only:
- `docs/` holds only `agents.md`, `agent-runs/` and an empty `incidents/`.
- `reports/`, `releases/`, `experiments/` and `load-tests/` hold only `.gitkeep`.
- No Git tags.
- **There is no Phase 15 or Phase 16 evidence in the repository.** The evaluation evidence that does
  exist comes from earlier phases (see section C).

## A. Facts the human must settle first (they change the plan)

1. **Deadline.** README :3006 and :3023 say **Wednesday 2026-11-25, 11 PM CST**. The working deadline
   in this project has been Monday 2026-11-30, 8 PM CST. If an extension was granted, record it as an
   "instructor-approved deviation" (:3021) with its source, such as an email or announcement.
   Otherwise the grading rule at :3023 applies.
2. **The root README is currently the professor's assignment text.** The submission README must
   contain the student identity, problem statement, agent catalog, `Reproducing the agentic
   workflow`, commands, limitations and the deliverable index (:818-838, :2978-3002). Decide where
   the assignment text goes, for example kept verbatim under a heading or moved to
   `docs/assignment.md`, and whether documentation-engineer may restructure README.md.
3. **Your name and university email for the README** (:2949, :2983). Agents must not guess them.
4. **The AWS resource inventory.** The submission requires a "Resource inventory and planned cleanup
   date" (:3020) and D20. Earlier phases created billable or retained resources: the Phase 6 EMR run
   bucket, and possibly applied Phase 12 roots. H14-21 authorises no AWS calls, so either:
   - you authorise a **read-only** inventory run by you (commands below); or
   - the submission states that the inventory is from Phase 6/12 records and is unverified.

## B. Mandatory, in priority order (each is a graded requirement; low cost, no AWS)

| # | Item | Requirement | Owner | Effort | Status today |
|---|---|---|---|---|---|
| 1 | Phase 14 commit and push | D01, D03; one phase per commit | Human | 10 min | Ready (commit-instructions.md) |
| 2 | Instructor and TA access to the private repository | D01, :2959 | Human | 5 min | Unknown |
| 3 | Root README rewrite: identity, problem, architecture summary, agentic summary, **agent catalog (19 rows: name, purpose, owned paths, tool fence, prerequisites, example `Use the <agent> agent to …`, verification command, report fields)**, **`Reproducing the agentic workflow`** (the 11 steps, project-specific), **one bounded reproduction exercise**, exact commands (fmt, compile, test, package, bounded local sample, Terraform fmt, validate and plan, scripts), environment variable names, API examples, cleanup, **known limitations**, **deliverable index D01-D20 with honest status** | :818-838, :2978-3002, :3014; rubric 3.0 + 1.0; deductions up to 2 + 2 | documentation-engineer (after A2, A3) | 2-3 h | Missing |
| 4 | `reports/final-report.md`, all 25 sections (:2864-2888). Measured facts kept separate from interpretation. Costs, failures and limitations stated. Agent-generated, repaired, manually edited and human-authored work classified (:2810-2813). Contribution table if team-based | D18 | documentation-engineer | 2-3 h | Missing |
| 5 | Evidence index for `docs/agent-runs/`: for each phase, map the required `prompt.md`, `agent-report.md`, `review-report.md`, `test-report.md`, `human-gate.md`, `repair-01.md` and `commit.txt` to the files that exist. Gaps are named: phases 03-06 and 09 lack some standard names; phase 09 has no commit.txt; phase 14 has none until the commit | D03, :2788-2806 | Orchestrator (docs/agent-runs) | 45 min | Missing |
| 6 | Updated tool-version record: Claude Code version, model, JVM, sbt, Scala, Terraform, AWS CLI, Docker, Python | :816 | Orchestrator collects, human confirms | 15 min | Phase 1 record only |
| 7 | Required docs, each honest about what was not deployed: `docs/architecture.md` (build-time and runtime diagrams), `docs/data-lineage.md`, `docs/threat-model.md`, `docs/service-limits.md`, `docs/runbook.md`, `docs/evaluation.md`, `docs/demo-script.md`, an API reference linking the OpenAPI contract | D17, Phase 17 | documentation-engineer | 3-4 h | Missing |
| 8 | Release manifest in `releases/`: commit SHA, test counts, artifact checksums, dataset snapshots, run IDs, prompt and model versions. **Image digests and plan checksum stated as "not deployed"** | Phase 17 :2178, D14 | deploy-engineer (records only, no execution) | 30 min | Missing |
| 9 | Resource inventory and planned cleanup date (D20, :3020, :3136-3152). Retained resources explained; evidence not deleted | D20 | Human (read-only AWS) or a disclosed record | 30 min | Missing; see A4 |
| 10 | Final read-only code-reviewer pass over the documentation and the submission state | Phase 17 gate | code-reviewer | 30-45 min | — |
| 11 | `sbt clean check` from a **fresh clone of the final tag**, run by the human | Baseline :2821; final gate :2183 | Human | 40-70 min | Done at 985e03c only |
| 12 | Tag the final commit before the deadline, then submit the URL, tag and SHA, with links to the report, video and archived results | :2962, :3010-3021 | Human | 10 min | — |
| 13 | Demonstration video (D19). Must show the 22 items at :2894-2917 where they exist. The local-only items are 1-8 and 16-17; 9-10 come from the Phase 6 EMR evidence; 18 is the Phase 12 plans; 21 uses a local failure example. **Items 11-15, 19-20 and 22 cannot be shown live and must be stated as not delivered** | D19, rubric 1.0 | Human records; documentation-engineer writes the script (item 7) | 1-2 h | Missing |

Suggested order today: 1, 2, A1-A4, 5, 6, then documentation-engineer runs serially (3, 7, 4, 8),
then 10, the human does 11 and 13 in parallel, and finally 12. Documentation is not a §8.1 relevant
file, so no new full check is needed **unless code changes**. Item 11 is the human's clean-clone run.

## C. Existing evaluation evidence to consolidate (no new runs)

These records exist and should be cited, not re-run:
- **Entity resolution:** the Phase 5 gold-set evaluation, its reviews and the partial live Bedrock
  record (`phase-05/phase-05-live-verification-record.md`: 11 of 17 targeted LLM items valid, PARTIAL).
- **Hadoop and Spark distributed execution:** Phase 6 EMR run e301
  (`phase-06/emr-run-report-e301.md`: 1,288 stages, 11,009 tasks, 0 failures; final cost "PENDING
  BILLING UPDATE").
- **Storage:** Phase 7 local gate (Neptune IDs match the Spark output; idempotent loaders). **AWS ITs
  were not run.**
- **Embeddings:** Phase 8 local retrieval smoke tests with the offline embedder. **No live ingestion.**
- **Runtime agents:** the Phase 9 local evaluation and verification gates, and their REQUEST-CHANGES
  record.
- **Adversarial testing:** Phase 11 tests, and the repair record.
- **Factory metrics** (Phase 16 group 6) can be counted from the ledgers: BLOCKED-ON events, reviewer
  findings, repair iterations, guard blocks, overruns and missing reports.
- **Reproducibility:** clean-checkout build at 985e03c (human-reported) and full check 2.

## D. Central requirements NOT met (must be stated plainly in the README, report and video)

Minimum acceptance criteria (:2843-2858) that are not demonstrated:
- 5: the graph is not loaded into Neptune;
- 6: no DynamoDB state in AWS;
- 7: no S3 Vectors embeddings;
- 8: no deployed graph-plus-vector RAG;
- 9: only partly met, through the Phase 5 live adjudication; runtime synthesis is offline;
- 11: scripts exist, but deployment and experiments were never executed;
- 12: no elasticity measured.

Baseline items not met: Neptune, DynamoDB and S3 Vectors queries; the live runtime query; Terraform
creating the environment; and the scale-out and scale-in event. Also open: ER v2 regeneration, and
R-P14-2 mi1-mi4.

**Risk:** README :2843 and :3050 say "the core grade is zero when the central application is absent or
nonfunctional." Accurate disclosure cannot remove that risk. It is the human's decision whether to
seek an instructor-approved deviation or subset (:2833, :3021) before submitting.

## E. Optional improvements (only if time remains, and each needs separate approval)

- ER v2 repair (H14-5/H14-6), then the Spark v2 rebuild. Code change plus a full check.
- R-P14-2 mi1 (environment test), mi2 (`--base-url` whole-string check; it unblocks the live smoke
  test) and mi3 (README note). Code change plus a full check.
- Live W4 deployment, smoke test and query, then Phase 15 elasticity experiments. AWS cost, and it
  needs supervision through cleanup. Closed by H14-21.
- A local incident record in `docs/incidents/` (incident-responder), for example the M1 deployment
  safety defect found in review and fixed before any deployment. The professor's requirement (:3113)
  names a "safe incident exercise"; a review-found defect is weaker evidence, so disclose it as such.
- Optional OpenSearch tier, CI workflow evidence.

## F. Read-only AWS inventory commands (only if the human authorises A4; human-run)

```sh
export AWS_REGION=us-east-2
aws sts get-caller-identity --query '{Account:Account,Arn:Arn}' --output table
aws resourcegroupstaggingapi get-resources --query 'ResourceTagMappingList[].ResourceARN' --output text
aws s3api list-buckets --query 'Buckets[].Name' --output text
aws emr list-clusters --active --query 'Clusters[].[Id,Name,Status.State]' --output table
aws ecs list-clusters --output text; aws neptune describe-db-clusters --query 'DBClusters[].DBClusterIdentifier' --output text
aws ce get-cost-and-usage --time-period Start=2026-11-01,End=2026-11-30 --granularity MONTHLY --metrics UnblendedCost
```

Redact the account ID before you paste the output into any evidence file.
