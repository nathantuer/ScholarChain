# Review R-P7-3: code-reviewer, focused review of S7-5 (EntityLinkLoader)

Archived by the orchestrator (condensed; verdict, answers and every finding with its evidence kept).
Work order: `work-order-R-P7-3-code-reviewer.md`. Read-only (Read, Grep, Glob); no commands run.

**VERDICT: APPROVE** (0 BLOCKER, 0 MAJOR, 3 MINOR, 7 NIT). "I approve the schema and the failure
handling of the S7-5 follow-up (STORAGE.md §12 gate 'Reviewer approves schema and failure
handling')." The reviewer relied on the orchestrator's `sbt -batch check` (exit 0, 2,039 passed,
`2bd4abfd…20a8`) and did not observe it.

## Answers

1. **Decisions honoured.** H7-1 A: nothing in storage main code puts AuthorMention or
   `RESOLVES_TO` into Neptune (only loader/reader/cache comments and the unchanged exclusion at
   `graph/NeptuneFileSets.scala:14-15`). H7-2: none of the four types used. Nothing outside
   `modules/storage/**` (agent's claim; not diffable because the module is untracked).
2. **Schema.** `evidenceIdsOmitted: Long = 0L` (`EntityLinkCache.scala:42`) is omitted from
   canonical JSON at 0, so existing items' JSON and `contentSha256` are unchanged (tested
   `RuntimeRepoSuites.scala:209-210`, `EntityLinkLoaderSuite.scala:252-255`); `N` attribute only
   when > 0 (:93-97); negative rejected (:66). Keys match §4.2 (:83). Reads are bounded Queries
   (:113); writes `putIdempotent`; no Scan.
3. **Ambiguity.** Grouping by (lookupKey, researcherId) (`EntityLinkLoader.scala:513`); status and
   display name from the researcher node (539-548); loader never chooses; `ambiguousKeys` and
   `keysOverResultBound` correct and tested incl. `SINGLETON_UNDECIDED` (Suite:148-173).
4. **Provenance.** Mention evidence = `ge1:` + `sourceEvidenceIds` + provenance `sourceRecordIds`
   (475); name/orcid evidence = researcher provenance (489), matching Phase 6
   (`SPARK.md:197-204`, `CanonicalGraphJob.scala:497, 661-666`). IDs checked as stable IDs;
   source-reference test (Suite:196-214). Bound omissions counted on item and report with a WARNING
   (531-538, 578-585; tested 218-256). Size about 225 KB for 1,000 IDs, under 300,000 (tested
   258-294); larger is `ITEM_TOO_LARGE` before any write (296-306).
5. **Idempotency.** created 7 → unchanged 7, byte-identical (Suite:96-125); `CONTENT_CONFLICT` not
   overwritten (444-467); other runs coexist (127-144). Registry partition
   `DYNAMODB#<prefix>-entity-link-cache` (`StorageLoadMain.scala:396`) separate from the metric
   cache's (:362). `ACTIVE` untouched. No occupant claim is sound (run in every `sk`; MetricCacheLoader
   precedent).
6. **Failure handling.** All validation before registration and writes (468-469, 558-559; RUN# at
   177-193). Every item-4 rejection tested (:322, :336, :350, :362, :375; `assertRejected` checks
   empty table, absent RUN#, FAILED ledger). Item-6 failures write valid reports (:404, :414, :430,
   AWS codes via IssueCodes :490, mid-write failure and same-run retry :469-488). No name text in
   reports (hashed keys 664-670; scrubbed details 673-675; `assertReportClean`).
7. **CLI.** `load-entity-links` in `Writing` (101-102); refusal before any client (192-197);
   tested (`StorageLoadMainSuite.scala:166-209`).
8. **Agent's risk.** `IDENTITY_STATUS_MISMATCH` matches Phase 6 semantics (statuses come from one
   dataset; a mismatch is a real inconsistency). `BLANK_ORCID` cannot reject valid Phase 6 data.
   Rejected-record order is deterministic but unsorted (NIT-3).

## Findings (owner: storage-engineer)

- **MINOR-1 `orcid:` key format not checked or documented.** `EntityLinkLoader.scala:390` checks
  only blank; :498-500 builds `orcid:` + raw property; STORAGE.md :799, :841 do not say the key is
  the core-normalized hyphenated ORCID (`ExternalIds.normalizeOrcid`). Scenario: a caller looks up a
  URL-form or unhyphenated ORCID and gets nothing; a non-normalized Phase 6 value would be stored
  unreachable. Fix: validate `normalizeOrcid(o) == Right(o)`; document that callers normalize.
- **MINOR-2 Phase-6-tolerated mention violations block the whole load; undocumented.** Phase 6
  writes every mention node (`CanonicalGraphJob.scala:582-613`) but `RESOLVES_TO` only per
  authorship (:650-670), recording `MENTION_WITHOUT_WORK` / `MENTION_WITHOUT_RESEARCHER` as
  integrity violations without failing the run (`SPARK.md:271-273, 286-287`); the loader rejects
  the load with `MENTION_WITHOUT_RESOLVES_TO` (449-450). Scenario: one such violation at full scale
  makes `load-entity-links` fail, so no runtime lookup works for that run. Follows work order item 4
  (not a code defect): document in §4.2/§15.2 and flag for a human decision before Phase 14.
- **MINOR-3 untested validation paths (CLAUDE.md rule 5).** No test feeds `BLANK_ORCID`; the
  edge-level `IDENTITY_STATUS_MISMATCH` branch (431-435) and loader-level `INVALID_ENTITY_LINK`
  (551) are not reached.
- **NIT-1** At the evidence bound the researcher-node group is dropped first (`am1:` sorts before
  researcher IDs; 645, 484, 494); put the node group first.
- **NIT-2** §4.2 attribute list (804-806) omits `evidenceIdsOmitted`; §3.9 heading (636) still says
  "not decided here"; `NeptuneFileSets.scala:14-15` still says "H7-1 open".
- **NIT-3** Rejected-record order follows HashMap iteration (354, 379, 401, 420, 445, 515); sort by
  (reason, recordId).
- **NIT-4** "One reason per root cause" (STORAGE.md:874-875) not always true: edge decode errors
  discarded (334), so an undecodable `RESOLVES_TO` row also yields `MENTION_WITHOUT_RESOLVES_TO`;
  mentions rejected for `MISSING_PROPERTY`/`BLANK_NAME` are still edge-counted (445-466).
- **NIT-5** Unreachable branch at 521; test title at Suite:526 says "another graph run" but tests
  `MANIFEST_NOT_FOUND`/`TARGET_MISMATCH`.
- **NIT-6** Item `schemaVersion` stays 1 although a field was added (`EntityLinkCache.scala:85`).
- **NIT-7** `status` cannot show the entity-link `RUN#` state (`StorageLoadMain.scala:325`), which
  §4.2:886-887 requires the runtime to check.

Reviewer's risks: fakes only; the GraphNode/GraphEdge decoders never read Spark- or EMR-written
files (test schemas mark fields optional, Spark writes non-nullable, `OutputRows.scala:98-121`);
e301 volumes and evidence-bound frequency not measured. Manual action: the human decides MINOR-2
before any real load.
