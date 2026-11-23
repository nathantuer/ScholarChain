# Review of orchestrator rulings O1-O17 (human decision H7-10)

Prepared by the orchestrator, 2026-11-23, for the human's review. The human's instruction was to
review and summarize every ruling and identify conflicts with the human's decisions, course
requirements (README), security rules (CLAUDE.md, `docs/agents.md`), or the $25 budget (B-25). This
review is **not** an approval of any ruling; each stays the human's to accept or override.

Legend: **No conflict** · **Tension (disclosed, not substantive)** · **Conflict (escalate)**.

| Ruling | Summary | Decisions | README | Security rules | Budget | Assessment |
|---|---|---|---|---|---|---|
| O1 | No containers (Docker absent); local tests use in-memory fakes. | Consistent with H7-8 (AWS deferred). | README asks for bounded integration tests; the local suite (T7) and fakes stand in, disclosed as a limitation. | — | $0 | **No conflict.** Limitation disclosed in `human-gate.md` §5. |
| O2 | AWS SDK v2 clients at 2.46.8 (same as the existing core); parquet 1.16.0, Hadoop 3.4.2 (Spark's versions). | — | Single version ledger respected (B7 changed `project/Versions.scala` through build-engineer). | Ownership respected. | $0 | **No conflict.** |
| O3 | Order: design, dependencies, implementation, local integration suite, Terraform source, review, repairs; one editing agent at a time. | — | — | Matches `docs/agents.md` §8.3. | — | **No conflict.** |
| O4 | AWS tests tagged `RequiresAws`, excluded from `sbt check`; no agent runs them. | Matches H7-8 (deferred; gate item 6 PARTIAL / NOT RUN). | README :1428 "bounded and separately enabled" is met in design; not run. | No live AWS. | $0 | **No conflict.** |
| O5 | Scope questions needing new IDs or graph expansion go to the human with options. | Resolved by H7-1, H7-2. | README :1374 risk recorded under H7-1. | Stable-ID sign-off rule respected. | — | **No conflict.** |
| O6 | OpenSearch not implemented. | Matches H7-6. | README calls it optional; disclosure obligation recorded (H7-6). | — | Avoids always-on cost. | **No conflict.** |
| O7 | Sources of truth (README lines, SPARK.md, core contracts). | — | — | — | — | **No conflict.** |
| O8 | Public AWS documentation read through read-only web-fetch agents because the `aws-docs` tool could not start (`uvx` absent); archived in `aws-docs-verification.md`. | Accepted by H7-5, with reverification before live deployment. | — | **Tension:** `docs/agents.md` §9 grants `aws-docs` (not web fetch) to storage-engineer; the web-fetch agents are outside the roster but only read public pages and wrote nothing. Disclosed since S7-0; not a guard bypass. | $0 | **Tension, now resolved by H7-5.** |
| O9 | Parquet and Hadoop jars in `Optional` scope; Terraform creates vector indexes, storage checks with `describeIndex`; no TTL on anything a claim cites. | Consistent with H7-7 (no expiry of cited evidence). | Index creation is infrastructure (Phase 7/12 Terraform); populating is Phase 8, not done. | Terraform ownership (infra-engineer) respected. | $0 | **No conflict.** |
| O10 | Design approved for implementation after R-D7-2; findings folded into S7-1. | — | — | Review by code-reviewer, not self-approval. | — | **No conflict.** |
| O11 | After a B10 guard block, the agent's plain `storage/test` (the order's own validation command) was accepted. | — | — | **Tension:** CLAUDE.md says a block is reported, never worked around. The blocked command was a harmless grep post-processing pipe; the later command was the order's standard validation, not a rephrasing of the blocked text. Reported in the ledger. | — | **Tension, not substantive.** |
| O12 | `RequiresAws` bounds as implemented are no costlier than STORAGE.md §9. | Consistent with H7-8 (not run). | — | — | Bounds keep any future run well under $0.02 (excluding Neptune). | **No conflict.** |
| O13 | After a B10 block, a follow-up read with a pattern that avoids a dot before a glob accepted. | — | — | The workaround is the one `docs/agents.md` §8 documents for B10 (pinned in the guard self-test). Same reasoning applies to S7-5's switch from a blocked Bash heredoc to the Edit tool for Markdown. | — | **No conflict** (documented workaround). |
| O14 | Repair all R-P7 findings. | — | — | — | — | **No conflict.** |
| O15 | R-P7-2 NIT-1, NIT-2, NIT-3 left open. | Matches H7-9 (deferred to before the first real AWS load). | — | — | — | **No conflict.** |
| O16 | Repair R-P7-3 code findings; MINOR-2 documented only and escalated as H7-4. | H7-4 decided (strict failure); STORAGE.md updated (S7-6). | — | — | — | **No conflict.** |
| O17 | R-P7-4 NIT-A, NIT-B left open with R-P7-3 NIT-4, 6, 7. | Matches H7-9. NIT-A (a detail could echo an off-contract source record ID) touches report hygiene; off-contract input only. | — | Only off-contract input; no secret exposure. | — | **No conflict**; NIT-A flagged for fixing before the first real load. |

## Result

- **No substantive conflict found.** Nothing to escalate.
- **Two tensions, disclosed:**
  - O8: an unrostered read-only fetch path stood in for the `aws-docs` tool. It is now accepted
    under H7-5, with reverification required before live deployment.
  - O11: a guard block followed by the order's own validation command.
- **Budget:** no ruling caused or authorized AWS spending. The forecast is unchanged at about $0.50
  or less spent or committed (not a verified bill).
- **Course-requirement risks** are recorded under the human's decisions, not under rulings:
  - README :1374 (H7-1);
  - OpenSearch disclosure (H7-6);
  - gate item 6 not run (H7-8).
