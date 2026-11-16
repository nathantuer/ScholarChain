# Work order R11: code-reviewer, review of CD1 (the four D1 contracts in core)

**Read-only.** Owner: code-reviewer. **Budget: 60 minutes.** Dispatched only after the orchestrator's `sbt -batch check` for CD1 passes (hash in `CD1-report-and-verification.md`). No editing agent runs.

Inputs: `decision-package-D1.md` (the approved designs), `decision-register.md` ("D1 decisions"), `work-order-CD1-domain-engineer.md`, `CD1-report-and-verification.md`, CONTRACTS.md (§1, §2, §2.1, §3.5, §5.3, §5.6, §5.7, the new §5.8-§5.11, §6.1, §6.2, §7.1, §10.2, §11.10), `modules/hadoop/HADOOP.md` (`path-segment-v1`).

Scope: `modules/core/src/main/scala/scholarchain/core/model/{ExactIdentifierOccurrence,PersonRecord,SourceWorkTopic,SourceMentionAttributes,Enums}.scala`, `validation/Validation.scala`, `layout/CuratedLayout.scala`, the new suites (`ExactIdentifierSuite`, `PersonRecordSuite`, `SourceWorkTopicSuite`, `SourceMentionAttributesSuite`), `ContractSuite`, `HadoopConfigSuite`, `Phase4Samples`, `Contracts`, and the new frozen and negative fixtures and `field-sets.json` entries.

Check:
1. **Conformance to D1:** every approved field, type, nullability, validation rule, key and record type is implemented as approved; K1 (no group or conflict record); F1 absent.
2. **The agent's interpretations 1-4** (RECORD_ID namespace per source; WORK_ID/AUTHOR_ID rejected on person sources; ClaimedWork nullability, parallel `relationships`, work-namespace `externalIds`; Unicode space rejection in `fieldPath`): are they consistent with existing approved contracts, and could any reject a value a real OpenAlex, Crossref, DBLP or ORCID record legitimately produces?
3. **Additivity:** no existing ID formula, record, field, frozen example, validator behaviour or `vectors-v1.json` changed; existing tests not weakened (inventory count changes only).
4. **Keys and partitioning:** file keys unique per directory; the `exact-identifiers` partition helper groups every occurrence of one identifier; byte-wise order matches §6.1.
5. **Contract text:** CONTRACTS.md is consistent with code (field lists, rules, messages); the §5.6 `path-segment-v1` text matches HADOOP.md and `SourceRecords.seg`; personal-data note present.
6. **Tests:** every validation rule has a failing case with an asserted message; frozen examples round-trip; the computed `sw1:`/`am1:` in fixtures are correct.

Out of scope: Hadoop implementation (not started); the items still pending with the human.

Output: verdict APPROVE / REQUEST-CHANGES / BLOCKED-ON; findings BLOCKER / MAJOR / MINOR / NIT with `file:line` and owner; what you could not verify; the `docs/agents.md` §7 contract.
