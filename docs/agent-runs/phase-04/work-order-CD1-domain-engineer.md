# Work order CD1: domain-engineer, the four D1 contracts in core

**Authorized by the human 2026-11-12** (decision register, "D1 decisions"; `decision-package-D1.md`). Owner: domain-engineer. Only editing agent. **Wall-clock budget: 150 minutes, hard.** Run `date` at start and after every 3-4 edits; stop immediately when over budget and return FAILED or BLOCKED-ON with the item table.

File changes only with the Edit or Write tools (no scripted edits). Write only `modules/core/**`. Preserve all uncommitted work (no `git checkout`, `restore`, `stash`, `reset`). **Do not change any existing stable-ID formula, existing record type, existing field, frozen example or `vectors-v1.json`.** Everything here is additive, schema version 1. If an item needs anything beyond the approved designs below (a new ID formula, a changed approved rule, F1), stop that item and report BLOCKED-ON human with the exact proposal.

Model each new type on `SourceWorkAttributes` (P4-l, §5.7): case class and codec, a §7.1 validator, a `RecordKeys` entry (§6.1), a `CuratedLayout` record type (§6.2, source-normalized), one frozen positive example under `src/test/resources/contracts/v1/` plus negative fixtures under `negative/`, `field-sets.json` entries, and `ContractSuite` and suite tests. Update CONTRACTS.md (the §5 table rows, §6.1 order list, §6.2 record-type list, §7.1 rules, §10.2 decision record "D1, approved 2026-11-12").

## Items, in order

1. **`ExactIdentifierOccurrence` with K1** (exact fields, validation, key and layout as in `decision-package-D1.md` section (a)):
   - new enum `IdentifierRelation` = `RECORD_ID | WORK_ID | RELATED_WORK_ID | AUTHOR_ID | CLAIMED_WORK_ID`;
   - record type `exact-identifiers`; key `<namespace>:<value> <sourceRecordId> <fieldPath>`;
   - the one added §6.1 sentence: this type is partitioned by its `<namespace>:<value>` prefix (every occurrence of one identifier in one directory is in one part file); provide a core helper for that partition prefix so Hadoop does not reimplement it;
   - K1: **no** conflict or group record type.
2. **`PersonRecord`** (section (b)): `source = ORCID` only in v1; key `sourceRecordId` (valid ORCID iD); `ClaimedWork(title, year, externalIds, relationships)`; record type `person-records`. **F1 deferred**: no `src1:orcid:` form, no change to `src1:` or `MatchCandidateKind`. Document the personal-data note (names and employers only; samples synthetic).
3. **`SourceWorkTopic`** (section (c)): record type `work-topics`; key `<sourceWorkId> <fieldPath>`; `sourceWorkId` must equal the `sw1:` of (`source`, `sourceRecordId`); `topicId` nullable; `label` required, non-blank; `sourceScore` nullable and finite, documented as the source's own value.
4. **`SourceMentionAttributes`** (section (g)): record type `source-mention-attributes`; key `mentionId`; `mentionId` must equal the `am1:` of (`source`, `sourceRecordId`, `position`).
5. **CONTRACTS.md §5.6:** cite `path-segment-v1` for `fieldPath` encoding (R7-MINOR-4, approved), pointing to `modules/hadoop/HADOOP.md` or, better, stating the rule in core: in key-derived path segments, whitespace, control characters, `%`, `.`, `[` and `]` become `%XX` per UTF-8 byte. Read HADOOP.md for the exact definition; text only, no behaviour change to existing validators unless a test shows they already enforce it.
6. **R8-MINOR-6:** `src/test/resources/config/hadoop-local-example.conf:17`: replace the placeholder `example-oversize-block-policy` with `chunk-sorted-v1` (Hadoop will soon also accept `refine-then-chunk-v1`; do not add policy-name validation to core).

## Tests

- For each new type: codec round trip of the frozen example; each validation rule has a negative fixture that fails with the expected message; key and layout rendering; `field-sets.json` agreement.
- `vectors-v1.json` and every existing frozen example unchanged (existing tests must pass untouched).

## Constraints

- No network, AWS or downloads; no whole-disk `find`; leave no background process. Do not wait on background notifications; run sbt in the foreground (`testOnly` subsets first; the full check last).
- No stage, commit or push.
- Report guard blocks verbatim; do not retry a blocked command in any reworded or narrowed form. Keep Markdown, `.*` regexes and the test-marker path out of Bash command text. macOS has no `timeout`.

## Validate and report

- `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`: exit code, per-module counts, `markTestRun` hash.
- An item table with test names; files created and modified; any deviation from `decision-package-D1.md` with the reason; the `docs/agents.md` §7 contract.
