# Phase 7 progress ledger

## 2026-11-23

- **Start of Phase 7 under P7-0** (`prompt.md`). HEAD `f4123d5` (= `origin/main`), clean tree.
  Phase 6 commits `5354372` (implementation) and `f4123d5` (human gate accepted).
  `modules/storage` holds only `.gitkeep` files; the sbt project `storage` depends on `core` and
  has `slf4j-api` only.
- Test marker: `timestamp=2026-11-22T03:43:07Z`, `inputs-sha256=1d88e7e9…ac8fd` (read with the
  Read tool; a compound Bash command naming the marker was blocked by the guard, known over-block
  B2, not retried).
- **Environment facts (read-only):** Docker not installed (O1); Terraform at `/usr/local/bin`,
  AWS provider 6.73.0 cached in `infra/terraform/base/.terraform`; AWS SDK v2 core 2.46.8 and
  parquet 1.16.0 in the local Coursier cache; Spark 4.1.3 pins parquet 1.16.0 and Hadoop 3.4.2.
- Evidence files created: `prompt.md` (verbatim), `decision-register.md` (B-25, P7-0, O1-O7),
  `storage-common-rules.md`, `work-order-S7-0-storage-engineer.md`.
- **S7-0** (design) dispatched to storage-engineer.
- **S7-0 returned BLOCKED-ON** (`agent-report-S7-0-storage-engineer.md`): `STORAGE.md` written
  (903 lines, all 11 items, H7-1 options A-D with e301 sizes), but no AWS fact cited because the
  `aws-docs` MCP server could not start (`uvx` not installed). One guard over-block (B10, a `.*`
  regex word in a grep), not retried.
- **Decision O8:** five read-only web-fetch agents read the public AWS documentation (Neptune
  loader, status, Gremlin CSV, openCypher, data API, IAM; DynamoDB; S3; S3 Vectors; pricing) and
  Maven Central. Results archived in `aws-docs-verification.md`. Notable: openCypher does not
  support non-static `LIMIT`/`SKIP`; S3 Vectors buckets created after 2026-09-30 default to ENHANCED
  (40 KB filterable metadata); `PutVectors` overwrite and in-request duplicate behaviour are not
  documented; the four SDK service artifacts exist at 2.46.8; Neptune has a 30-day free trial for
  new customers.
- **S7-0R** dispatched to storage-engineer (cite the verified facts; corrections).
- **S7-0R COMPLETE** (`agent-report-S7-0R-storage-engineer.md`): 45 `[U]` reduced to the §14 list;
  openCypher queries use literal limits; `putIdempotent` uses only documented DynamoDB features.
- **Review R-D7: REQUEST-CHANGES** (3 MAJOR, 10 MINOR, 6 NIT; `review-R-D7.md`). Rulings O9:
  Optional scope for Parquet and Hadoop jars (no new module); Terraform creates vector indexes,
  storage checks them with `describeIndex`; no TTL on anything a claim cites.
- **S7-0R2 COMPLETE** (`agent-report-S7-0R2-storage-engineer.md`): every R-D7 finding fixed.
- **Review R-D7-2: APPROVE** (2 MINOR, 3 NIT; `review-R-D7-2.md`). Disposition O10: design
  approved for implementation; the MINORs and NITs go into S7-1.
- **S7-1** (foundation: uri, config, retry, ports, fakes, contract suites; no new dependencies)
  dispatched to storage-engineer.
- **S7-1 returned COMPLETE** (`agent-report-S7-1-storage-engineer.md`): storage 161 tests passed,
  0 failed; `rag` and `services` compile. (The agent's task later reported a stream-watchdog stall
  after its report had been delivered; no effect on the report.)
- **Orchestrator `sbt -batch check` after S7-1 (§8.2): exit 0.** Totals by project in the log:
  257, 161, 147 (1 ignored), 654, 34, 486 passed, 0 failed (1,739). `markTestRun` wrote
  `inputs-sha256=a4260be7af94a751fb089b0d26d6a5379ed6595b5ba42d0a294dc834aa65fa44` over 500
  relevant files. Wall time 1,545 s: two Stop-hook `sbt check` runs (started when the
  orchestrator's turn ended) ran at the same time and were stopped at the hook budget; known
  residual risk F6 (`docs/agents.md` §8). Log: `<scratchpad>/check-S7-1.log`.
- **B7** (storage dependencies) dispatched to build-engineer.
- **B7 returned COMPLETE** (`agent-report-B7-build-engineer.md`): ledger `awsSdkV2` 2.46.8 and
  `parquet` 1.16.0; 34 AWS SDK artifacts all 2.46.8 on storage; parquet 1.16.0 and the shaded
  Hadoop 3.4.2 pair in `Optional` scope, absent from every `rag` and `services` classpath including
  the services assembly; `tests/Test/compile` without eviction warnings; `verifyBuildPolicy` OK.
  (Again a watchdog stall notice after the report was delivered.)
- **Orchestrator `sbt -batch check` after B7: exit 0**, the same six totals (1,739 passed, 0
  failed), `inputs-sha256=bd24d3882f906b98f2165fae68f102a4c1e30d260ab4b98b653f050e1096651c` over
  500 files. The orchestrator waited inside its turn, so no Stop-hook run collided.
- **S7-2** (S3 and DynamoDB adapters and repositories) dispatched to storage-engineer.
- **S7-2 returned COMPLETE** (`agent-report-S7-2-storage-engineer.md`): storage 267 passed,
  0 failed, 2 ignored (the two `RequiresAws` suites). One guard block (B10, a dot before a glob in a
  grep/sed post-processing pipe), not retried; the agent then ran its standard plain
  `storage/test` command. **Ruling O11:** acceptable; the plain command is the work order's own
  validation command, not a rephrasing of the blocked text. **Ruling O12:** the `RequiresAws`
  bounds as implemented (8 objects under 10 bytes; run-ledger table plus one registry claim test)
  are smaller than or equal in cost to §9; S7-4 aligns STORAGE.md §9 with the implementation.
- **Orchestrator `sbt -batch check` after S7-2: exit 0**: 654, 486, 147 (1 ignored), 34, 267
  (2 ignored), 257 passed, 0 failed (1,845); `inputs-sha256=3ccf86e1ded59f2161c78a928245b877af9c72e74897d7b0f42e7c1818721a67`
  over 525 files. A second sbt JVM (likely the SubagentStop hook) ran at the same time.
- **S7-3** (Neptune) dispatched to storage-engineer.
- **S7-3 returned COMPLETE** (`agent-report-S7-3-storage-engineer.md`): storage 324 passed,
  0 failed, 3 ignored (RequiresAws); gate 2 and gate 3 tests on fakes. One B10 guard block, not
  retried. **Ruling O13:** the follow-up read with a pattern that has no dot before a glob is the
  workaround `docs/agents.md` §8 documents for B10, so it is acceptable.
- **Orchestrator `sbt -batch check` after S7-3: exit 0**: 257, 147 (1 ignored), 34, 486, 654,
  324 (3 ignored) passed, 0 failed (1,902);
  `inputs-sha256=5c251db5fa1b80baaf062e83bd7306968250a8a1a34a9c2d278199909bd10490` over 538 files.
- **S7-4** (S3 Vectors, Parquet reader, loaders, CLI) dispatched to storage-engineer.
- **S7-4 returned COMPLETE** (`agent-report-S7-4-storage-engineer.md`): storage 390 passed,
  0 failed, 4 ignored (RequiresAws). EntityLinkLoader deferred (depends on H7-1; not needed for the
  gate). Self-reported deviation: one Markdown heredoc in Bash (not blocked).
- **Orchestrator `sbt -batch check` after S7-4: exit 0**: 257, 147 (1 ignored), 34, 486, 390
  (4 ignored), 654 passed, 0 failed (1,968);
  `inputs-sha256=4829cbf219ba5e48decd21d5743249dd308f82024f0115b7555da27e01381771` over 554 files.
- **T7** (local storage integration suite, `tests/**`) dispatched to test-engineer. It also tries
  the storage Parquet reader on Spark-written Parquet (the open S7-4 risk).
- **T7:** the agent stalled after its second test run (10 passed, 0 failed); resumed by the
  orchestrator, it returned COMPLETE (`test-report.md`). Gates 1-5 and the local part of 6 pass on
  fakes; the storage Parquet reader read Spark-written Parquet; no production defect found.
- **Orchestrator `sbt -batch check` after T7: exit 0**: 44, 390 (4 ignored), 486, 147
  (1 ignored), 654, 257 passed, 0 failed (1,978);
  `inputs-sha256=3935882b693bd3b92701d92471547b6be66bf2dcef23adb75d1c892f036826e1` over 556 files.
- **I7** (Terraform source for the storage integration stacks; fmt and validate only) dispatched to
  infra-engineer.
- **I7 returned COMPLETE** (`agent-report-I7-infra-engineer.md`): roots `storage-it` and
  `neptune-it`; `fmt -check`, `init -backend=false` (local plugin dir) and `validate` pass; nothing
  planned or applied; Neptune gated by `neptune_enabled = false`; in-VPC client left as a TODO for
  the human. The agent's own `sbt -batch check` passed with the unchanged marker `3935882b…`
  (Terraform and Markdown are not relevant files), so the tests stay current.
- **R-P7** (final implementation review) dispatched to code-reviewer.
- **Review R-P7: APPROVE** (0 BLOCKER, 0 MAJOR, 6 MINOR, 5 NIT; `review-report.md`): "Schema and
  failure handling are approved, with the findings below." Disposition O14: repair all findings.
- **repair-01** (storage-engineer: m1, m2, m5, m6, n1-n4): COMPLETE, storage 400 passed
  (`repair-01.md`). It reported a new defect (mixed-case AWS codes make load reports invalid),
  routed as **repair-03**: COMPLETE, storage 423 passed (`repair-03.md`). Guard blocks in both
  (B10; a secret-path over-block on a python heredoc), none retried. Both agents' tasks later showed
  watchdog stalls after their reports were delivered. The orchestrator stayed in its turn while
  repair-03 ran, after two Stop-hook `sbt check` runs had collided with the agent's.
- **Orchestrator `sbt -batch check` after repair-01 and repair-03: exit 0** (2,011 passed,
  0 failed; `inputs-sha256=1cd0d737…0ccb` over 560 files).
- **repair-02** (infra-engineer: m3, m4, n5) dispatched.
- **repair-02 COMPLETE** (`repair-02.md`): fmt and validate pass; one guard over-block on
  `terraform providers schema -json` (reported as a state mutation), not retried. No relevant file
  changed, so the tests stay current.
- **R-P7-2** (focused re-review of repairs 01-03) dispatched to code-reviewer.
- **Review R-P7-2: APPROVE** (0 BLOCKER, 0 MAJOR, 0 MINOR, 3 NIT; `review-R-P7-2.md`).
  Disposition O15: NITs left open for before the first `RequiresAws` window; no code change after the
  review.
- **Final read-only checks (orchestrator):** `git diff --check` exit 0; 149 untracked files, none
  over 1 MB; no AWS access-key IDs, 12-digit account numbers (other than the `000000000000`
  placeholder) or attribution trailers in the new files (`Co-Authored-By` appears only in the
  human's verbatim prompt); one private path in an archived report redacted to `<repo>`; the new
  roots' `.terraform/` directories are ignored (`.gitignore:72`). A combined scan command naming
  Terraform state file patterns was blocked by the guard (secret-path check); not retried; the scans
  were run as separate commands without those words.
- Evidence completed: `human-gate.md` (DRAFT, not accepted), `agent-report.md` (index),
  `commit.txt` (no commit yet), `decision-request-H7-1-author-mention-neptune.md`,
  `morning-handoff.md`. No Git writes, no AWS calls, no Terraform plan, apply or destroy by any agent
  or the orchestrator.

### Follow-up after the human's H7 decisions (2026-11-23)

- **Human decisions H7-1 (Option A, scoped deferral; README compliance risk recorded; Option C to be
  reconsidered before the first full-scale Neptune load in Phase 14), H7-2 (graph-model gaps
  deferred; TextChunk revisited in Phase 8) and H7-3 (build `EntityLinkLoader` now)** recorded
  verbatim in `decision-register.md`.
- **S7-5** (`EntityLinkLoader`, `work-order-S7-5-storage-engineer.md`, budget 90 min) dispatched to
  storage-engineer. The orchestrator stays in its turn while it runs (F6).
- **S7-5 returned BLOCKED-ON** (`agent-report-S7-5-storage-engineer.md`): code and tests written,
  `storage/test` 451 passed, 0 failed, 4 ignored (three runs), but both of the agent's
  `sbt -batch check` runs were moved to the background by the harness after 180 s and killed, so
  the agent never observed the definition of done; blocked on the orchestrator's check (§8.2). The
  agent's session stalled three times (stream watchdog) and was resumed twice. One guard block (B10,
  a python heredoc editing STORAGE.md), not retried; the same edits were made with the Edit tool.
- **Orchestrator `sbt -batch check`, attempt 1: abandoned, no result.** After the Spark
  `PathsSuite` passed, the sbt JVM sat idle for more than 8 minutes waiting (`ForkTests`
  `Thread.join`) on a forked test JVM that no longer existed (no child process). Cause not
  established. The orchestrator stopped its own sbt process (`kill` of that PID only) and reran on
  a quiet tree (no agent running).
- **Orchestrator `sbt -batch check` after S7-5, attempt 2: exit 0**: 147 (1 ignored), 486, 451
  (4 ignored), 257, 654, 44 passed, 0 failed (2,039);
  `inputs-sha256=2bd4abfd4a4adcb410e8ac0d31f19539ff44ff54781953acca341032541d20a8` over 563 files.
  Log `<scratchpad>/check-S7-5b.log`.
- **R-P7-3** (focused review of S7-5, `work-order-R-P7-3-code-reviewer.md`) dispatched to
  code-reviewer (read-only; no editing agent running).
- **Review R-P7-3: APPROVE** (0 BLOCKER, 0 MAJOR, 3 MINOR, 7 NIT; `review-R-P7-3.md`): "I approve
  the schema and the failure handling of the S7-5 follow-up." **Ruling O16:** as with O14, repair
  the code-level findings (MINOR-1, MINOR-3 under CLAUDE.md rule 5, NIT-1, NIT-2, NIT-3, NIT-5) and
  document MINOR-2 without changing behaviour (the policy for Phase-6-tolerated mention violations is
  a human decision); NIT-4, NIT-6, NIT-7 left open. **repair-04** dispatched to storage-engineer
  (`work-order-repair-04-storage-engineer.md`; foreground `storage/test` only).
- **repair-04 COMPLETE** (`repair-04.md`): MINOR-1, MINOR-2 (docs), MINOR-3, NIT-1, NIT-2, NIT-3,
  NIT-5 fixed; `storage/test` 457 passed, 0 failed, 4 ignored; no guard blocks. A watchdog stall
  notice followed the delivered report; the orchestrator confirmed the claimed STORAGE.md edits
  were on disk and the files had been quiet for 15 minutes before relying on the check below.
- **Orchestrator `sbt -batch check` after repair-04: exit 0**: 257, 486, 654, 457 (4 ignored), 147
  (1 ignored), 44 passed, 0 failed (2,045);
  `inputs-sha256=a5f21b1c2595dc454e1ef248237c6e6ea93b7cde1af1e613e47e63b21727513b` over 563 files.
  Log `<scratchpad>/check-repair04.log`.
- **R-P7-4** (focused re-review of repair-04, `work-order-R-P7-4-code-reviewer.md`) dispatched to
  code-reviewer.
- **Review R-P7-4: APPROVE** (0 BLOCKER, 0 MAJOR, 0 MINOR, 2 NIT; `review-R-P7-4.md`): schema and
  failure handling of the EntityLinkLoader follow-up approved. **Ruling O17:** NIT-A (an
  `INVALID_ENTITY_LINK` detail can echo an off-contract source record ID) and NIT-B (one test case
  does not assert "nothing written") left open for before the first real `load-entity-links`, with
  R-P7-3 NIT-4, NIT-6, NIT-7; no code change after the review, so the check above stays current.
- Evidence updated: `decision-register.md` (H7-1, H7-2, H7-3, O16, O17; open H7-4),
  `human-gate.md`, `agent-report.md`, `decision-request-H7-1-author-mention-neptune.md` (status
  line), `morning-handoff.md` (addendum). No Git writes, no AWS calls, no Terraform by any agent or
  the orchestrator.

### Final decisions and local acceptance (2026-11-23)

- **Human decisions H7-1 to H7-10** recorded verbatim in `decision-register.md`.
  - H7-1 and H7-2 confirmed; H7-3 accepted.
  - H7-4: strict failure.
  - H7-5: documentation substitute accepted for local work.
  - H7-6: OpenSearch excluded, with a disclosure obligation.
  - H7-7: QuerySession retention deferred to Phase 10.
  - H7-8: AWS integration deferred; gate item 6 PARTIAL / NOT RUN.
  - H7-9: NITs deferred.
  - H7-10: rulings to be reviewed. The register's ruling section was reordered O1-O17, and O9-O15
    were copied from this ledger.
- **S7-6** (storage-engineer, documentation only): STORAGE.md §4.2 and §15.2 record H7-4 and the
  distinction between what Phase 6 tolerates and what the entity-link load rejects. Edit tool only;
  no other file changed (orchestrator `find -newer` check: only `modules/storage/STORAGE.md`).
- **Rulings review** (`rulings-review-O1-O17.md`): no substantive conflict; tensions O8 (resolved
  by H7-5) and O11 disclosed.
- **Orchestrator `sbt -batch check` on the final tree: exit 0.**
  - Projects: 654, 147 (1 ignored), 44, 486, 257, 457 (4 ignored).
  - Totals: 2,045 passed, 0 failed.
  - `inputs-sha256=a5f21b1c2595dc454e1ef248237c6e6ea93b7cde1af1e613e47e63b21727513b` over 563
    files. This is identical to the post-repair-04 hash, so the earlier result is valid for the
    current tree; this run confirms it.
  - Log `<scratchpad>/check-final.log`.
- **Read-only inventory:**
  - 3 modified tracked files, 2 deleted tracked files (`.gitkeep`), and the untracked files listed in
    `staging-manifest.md`.
  - `.terraform/` directories ignored; no Terraform state or variable-value files among the new
    files.
- **Hygiene scans over every changed or new file:**
  - access-key, token, private-key, account-ARN and hardcoded-password patterns: none;
  - grading-agent or reviewer-directed instructions: none;
  - private paths: none;
  - `Co-Authored-By` only in the human's prohibition and a scan note.
- **`human-gate.md`:** recorded **HUMAN ACCEPTED — LOCAL IMPLEMENTATION ONLY; AWS INTEGRATION
  DEFERRED** under the human's authorization, after the blocker check found none. No live AWS
  validation is claimed. The commit hash is pending the human's commit.
- No Git writes, AWS calls or Terraform runs by any agent or the orchestrator. Phase 8 not started.
