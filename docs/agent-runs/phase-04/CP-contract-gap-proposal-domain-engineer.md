# CP (domain-engineer, proposal only): Package C contract gaps (2026-11-11)

**Agent status:** COMPLETE, about 5 min, no file written (the orchestrator verified that no file under `modules`, `datasets`, `project`, `tests` or `build.sbt` is newer than `B3R-report-and-verification.md`). No guard blocks. **Every proposal below needs human sign-off; none is approved.**

## Coverage (README jobs 2 and 3)

Covered by approved contracts:
- OpenAlex and Crossref `WorkRecord` and `AuthorMention`: the OpenAlex A-ID goes in `sourceAuthorIds`; `institutionIds` hold `in1:openalex:I…`.
- `Venue`, `Institution`, `Topic`: `parentTopicId` null; non-`T` topic hierarchy IDs go to `UnsupportedIdentifier`.
- `SourceWorkAttributes` (§5.7, source-generic), `abstractTextRef` (§5.4), `UnsupportedIdentifier` (§5.6).
- Hadoop-owned rejects, the duplicate/conflict policy and counters.

Gaps:

| Gap | What has no contract |
|---|---|
| (a) | Job 3 exact-identifier key output, readable by Phase 5 |
| (b) | ORCID record summaries (person profile) |
| (c) | Work-topic links (OpenAlex `topics[]`/`primary_topic`, Crossref `subject[]`) |
| (g) | Mention-level source fields: affiliation text without an ID, given/family split, `author_position`/`sequence`, Crossref `authenticated-orcid`, the second OpenAlex display name |
| (h) | Related-work identifiers (Crossref `relation`, ORCID non-`self` relationships). They must **not** become `WorkRecord.arxivId`; handled inside (a) |
| (e) | A layout record type for each new record |
| (f) | **No new stable-ID formula is needed** for the recommended designs |

## Proposals (additive, schema version 1, each needs human sign-off)

**(a) `ExactIdentifierOccurrence`** (recommended A1). Layout type `exact-identifiers`. One line per identifier occurrence, with source-normalized provenance.
- Fields:
  - `schemaVersion`;
  - `namespace` (a §2 key);
  - `value` (§2 normal form);
  - `relation`: new enum `IdentifierRelation` = `RECORD_ID` | `WORK_ID` | `RELATED_WORK_ID` | `AUTHOR_ID` | `CLAIMED_WORK_ID`;
  - `source` and `sourceRecordId`;
  - `sourceWorkId` (`sw1:`; null exactly for person records);
  - `position` and `mentionId` (`am1:`; set exactly for `AUTHOR_ID`);
  - `fieldPath` (§5.6 convention);
  - `provenance`.
- Validation:
  - `normalize(namespace, value) == value`;
  - `RECORD_ID` matches `sourceRecordId`;
  - `AUTHOR_ID` allows only `orcid`, `openalex` A, or `dblp-pid`;
  - work relations allow only `doi`, `arxiv`, `dblp`, or `openalex` W;
  - `CLAIMED_WORK_ID` only on person-record sources;
  - no score, verdict or conflict flag.
- File key `<namespace>:<value> <sourceRecordId> <fieldPath>`, with one added §6.1 sentence: partition this type by its `<namespace>:<value>` prefix.
- No ID formula.
- Alternatives:
  - A2: no record; entity resolution derives keys from `WorkRecord`/`AuthorMention`. Loses extra DBLP DOIs and related or claimed IDs.
  - A3: `MatchCandidate` with `doiEqual` features. Quadratic for prolific ORCIDs, and it merges job 3 into job 5.

**(a2) Per-key conflict record.** Recommend **K1**: none. Counters and a hadoop `reports/` file are for humans; entity resolution groups (a) by `(namespace, value)` and detects conflicts itself (P4-2). The alternative K2 (`ExactIdentifierGroup`) needs F1 and has unbounded provenance.

**(b) `PersonRecord`.** v1 restricted to `source = ORCID`; DBLP homepages stays deferred (X2). Layout type `person-records`. Key: `sourceRecordId` (the iD).
- Fields:
  - `schemaVersion`, `source`, `sourceRecordId`;
  - `givenNames`, `familyName`;
  - `rawName` (Hadoop's documented composition);
  - `normalizedName` (`name-norm-v1`);
  - `employmentOrganizations` (document order);
  - `claimedWorks: Vector[ClaimedWork(title, year, externalIds, relationships)]`;
  - `provenance`.
- No ID formula.
- Optional later item **F1**: `src1:orcid:<iD>`, a change to an approved ID kind that needs stable-ID sign-off. Only needed if Phase 5 wants `MENTION_PERSON_RECORD` candidates against ORCID; not needed for Package C.

**(c) `SourceWorkTopic`.** Layout type `work-topics`. Key `<sourceWorkId> <fieldPath>`. Fields: `sourceWorkId`, `schemaVersion`, `source`, `sourceRecordId`, `workId`, `fieldPath`, `topicId` (`tp1:`/`tpf1:`, nullable so Crossref subjects are kept), `label`, `sourceScore` (nullable), `provenance`. No ID formula.

**(g) `SourceMentionAttributes`** (mirrors P4-l). Layout type `source-mention-attributes`. Key: `mentionId` (`am1:`). Fields: `mentionId`, `schemaVersion`, `source`, `sourceRecordId`, `position`, `workId`, `givenName`, `familyName`, `sourceDisplayName`, `positionLabel`, `affiliationTexts` (source order), `orcidAuthenticated: Option[Boolean]`, `provenance`. No ID formula. Alternative: only `MentionAffiliation(mentionId, ordinal, text)`, which loses the given/family split.

## Implementable now with no new contract

- **OpenAlex and Crossref normalizers:** works, mentions, venues, institutions, topics, abstract refs, `SourceWorkAttributes`, `UnsupportedIdentifier`, rejects, counters. Crossref relation arXiv is **not** `arxivId`.
- **Job 3 key extraction:** with core's `ExternalIds`, plus counters and a hadoop report. Output stays hadoop-owned (`_work/`, `reports/`), and entity resolution must not consume it until (a) is decided.
- **ORCID:** parsing, rejects and `UnsupportedIdentifier` only; no curated person output until (b) is decided.

## Risks raised

1. **Fixture versus core mismatch:** the ORCID malformed fixture counts a lower-case `x` check character and a `doi:`-prefixed work DOI as malformed, but core §2 accepts both. Hadoop cannot report them as `INVALID_FOR_NAMESPACE`, because the validator rejects a value that normalizes. Needs a human or dataset-engineer decision before the ORCID normalizer.
2. The `AuthorMention` `openalex` `sourceAuthorIds` entity letter is not validated by core; Hadoop must enforce A.
3. `PersonRecord` carries personal data (names, employers); samples stay synthetic.
4. Real ORCID summaries were not XSD-validated.
