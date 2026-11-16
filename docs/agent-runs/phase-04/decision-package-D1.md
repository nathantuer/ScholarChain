# Decision package D1: remaining Phase 4 contract-dependent work (2026-11-12)

Prepared by the orchestrator for the human. Sources: `CP-contract-gap-proposal-domain-engineer.md`, CONTRACTS.md §2, §2.3, §3.5, §5.3, §5.6, §5.7, §6.1, §6.2, `datasets/schemas/phase4-fixtures.md`, `review-R8-code-reviewer.md` (MINOR-4). **Nothing here is approved until the human says so. No editing agent is dispatched before approval.**

## Common to the four contracts

- All four are **additive**, schema version 1, new record types. No existing record, field, frozen example or ID formula changes. `vectors-v1.json` stays unchanged.
- **No new stable-ID formula.** Every key reuses an approved ID (`am1:`, `sw1:`, `tp1:`/`tpf1:`, §2 normal forms) or a natural key. The optional F1 (`src1:orcid:`) is the only ID item, and the recommendation is to defer it.
- Each new type gets the same treatment as `SourceWorkAttributes` (P4-l): a core case class and codec, a §7.1 validator, a `RecordKeys` entry (§6.1 order), a `CuratedLayout` record type (§6.2, source-normalized: `source=<dataset>`, `snapshot=<label>`), a frozen positive example plus negative fixtures, `field-sets.json` entries, and `ContractSuite` tests.
- Owner: domain-engineer (core). Hadoop then emits them.

## (a) `ExactIdentifierOccurrence` with K1 (README job 3)

Purpose: one line per identifier occurrence, so entity resolution can group exact keys (DOI, arXiv, ORCID, OpenAlex, DBLP) across sources without Hadoop deciding anything.

| Field | Type | Rule |
|---|---|---|
| `schemaVersion` | Int | 1 |
| `namespace` | §2 key | one of the supported namespaces |
| `value` | String | §2 normal form: `normalize(namespace, value) == value` |
| `relation` | new enum `IdentifierRelation` | `RECORD_ID`, `WORK_ID`, `RELATED_WORK_ID`, `AUTHOR_ID`, `CLAIMED_WORK_ID` |
| `source`, `sourceRecordId` | as §5 | §2.1 normal form |
| `sourceWorkId` | `sw1:` or null | null **exactly** for person records (ORCID) |
| `position`, `mentionId` | Int, `am1:` | set **exactly** for `AUTHOR_ID` |
| `fieldPath` | String | §5.6 convention (`path-segment-v1`) |
| `provenance` | as §5 | source-normalized |

Validation (§7.1 additions):
- `RECORD_ID` value equals the record's own ID (`sourceRecordId`).
- `AUTHOR_ID` only for `orcid`, `openalex` (letter `A`), `dblp-pid`.
- `WORK_ID`, `RELATED_WORK_ID` and `CLAIMED_WORK_ID` only for `doi`, `arxiv`, `dblp`, `openalex` (letter `W`).
- `CLAIMED_WORK_ID` only on person-record sources.
- No score, verdict or conflict field.

Key and layout:
- Record type `exact-identifiers`. Key `<namespace>:<value> <sourceRecordId> <fieldPath>`.
- One added §6.1 sentence: Hadoop partitions this type by the `<namespace>:<value>` prefix, so every occurrence of one identifier in one directory is in one part file.
- Crossref `relation` and ORCID non-`self` relationships become `RELATED_WORK_ID`, never `WorkRecord.arxivId` (gap h).

**K1: no per-key conflict record.** Hadoop writes counters and a `reports/` file (duplicate keys, conflicting keys) for humans. Entity resolution groups occurrences by `(namespace, value)` and decides conflicts (P4-2). The rejected alternative K2 (`ExactIdentifierGroup`) needs F1 and has unbounded provenance.

**Recommend: approve A1 with K1.** The alternatives lose information (A2: extra DBLP DOIs, related and claimed IDs) or are quadratic (A3: `doiEqual` candidates for prolific ORCIDs).

## (b) `PersonRecord` (ORCID record summaries)

v1 is restricted to `source = ORCID`. DBLP person records stay deferred (X2).

| Field | Type | Rule |
|---|---|---|
| `schemaVersion` | Int | 1 |
| `source` | `ORCID` only in v1 | |
| `sourceRecordId` | ORCID iD | §2 normal form, valid check character; the record key |
| `givenNames`, `familyName` | String or null | as given by the source |
| `rawName` | String | Hadoop's documented composition of the two |
| `normalizedName` | String | core `name-norm-v1` of `rawName` |
| `employmentOrganizations` | Vector[String] | organization names, document order; organization IDs (ROR, Ringgold, GRID) go to `UnsupportedIdentifier` |
| `claimedWorks` | Vector[`ClaimedWork(title, year, externalIds, relationships)`] | document order; `externalIds` in §2 normal form; also emitted as `CLAIMED_WORK_ID` occurrences in (a) |
| `provenance` | as §5 | source-normalized |

- Record type `person-records`; key `sourceRecordId`. No ID formula.
- **Personal data:** names and employers. Committed samples stay synthetic (`datasets/schemas/orcid.md`), and no biography, email, address or other free text is carried.
- **F1 (`src1:orcid:<iD>`):** a change to an approved ID kind that needs stable-ID sign-off. Only needed if Phase 5 wants `MENTION_PERSON_RECORD` candidates against ORCID records. Exact ORCID matching already works through (a).

**Recommend: approve (b) as above; defer F1** (it can be added later without breaking anything).

## (c) `SourceWorkTopic` (work-topic links)

| Field | Type | Rule |
|---|---|---|
| `sourceWorkId` | `sw1:` | must equal the `sw1:` of (`source`, `sourceRecordId`) |
| `schemaVersion` | Int | 1 |
| `source`, `sourceRecordId`, `workId` | as §5 | `workId` `w1:`/`wf1:` |
| `fieldPath` | String | §5.6 convention; locates the link (for example `topics[2]`, `primary_topic`, `subject[0]`) |
| `topicId` | `tp1:`/`tpf1:` or null | null keeps a Crossref `subject` label that has no topic ID |
| `label` | String | non-blank source label |
| `sourceScore` | Double or null | the source's own relevance value (OpenAlex `score`), finite; not a ScholarChain score |
| `provenance` | as §5 | source-normalized |

- Record type `work-topics`; key `<sourceWorkId> <fieldPath>`. No ID formula. At least one of `topicId` or `label` must identify the topic (`label` is always required).
- Gives Spark the README "topic" files (README Phase 4 job 7).

**Recommend: approve.**

## (g) `SourceMentionAttributes` (mention-level source fields; mirrors P4-l)

| Field | Type | Rule |
|---|---|---|
| `mentionId` | `am1:` | must equal the `am1:` of (`source`, `sourceRecordId`, `position`) |
| `schemaVersion` | Int | 1 |
| `source`, `sourceRecordId`, `position`, `workId` | as §5 | position >= 1 |
| `givenName`, `familyName` | String or null | source split |
| `sourceDisplayName` | String or null | the second OpenAlex display name (`raw_author_name` vs `author.display_name`) |
| `positionLabel` | String or null | OpenAlex `author_position`, Crossref `sequence`, verbatim |
| `affiliationTexts` | Vector[String] | source order; affiliation strings that have no ID |
| `orcidAuthenticated` | Boolean or null | Crossref `authenticated-orcid` |
| `provenance` | as §5 | source-normalized |

- Record type `source-mention-attributes`; key `mentionId`. No ID formula.
- Without it these fields are lost or only counted (README job 2: "preserve author identifiers, affiliations").
- The alternative, `MentionAffiliation` only, loses the given/family split.

**Recommend: approve.**

## Compatibility impact (all four)

- Existing curated outputs, frozen examples, readers and IDs are unchanged. New record types live in new directories.
- Phase 5 and Spark gain inputs; nothing they already read changes.
- The `field-sets.json` contract inventory grows, and `ContractSuite` gains tests. Hadoop's run manifest and retention lists gain the new types.

## ORCID fixture conflict

- **Fact:** `datasets/samples/orcid/phase4/malformed/orcid-records-phase4.synthetic.malformed.xml` lists, as malformed, a lower-case `x` check character (`0000-0000-0001-004x`) and a work DOI written `doi:10.5555/…`.
- **Conflict:** core §2 (approved) accepts both. ORCID upper-cases `x`. DOI strips a leading `doi:`. The core validator rejects any value that normalizes, so Hadoop cannot report them as `INVALID_FOR_NAMESPACE` without contradicting core.
- **Options:**
  1. Fix the fixture (dataset-engineer): reclassify the two cases as "valid after normalization", and have Hadoop accept them, normalize them, and count `NONCANONICAL_ID` per namespace.
  2. Treat a non-canonical ORCID record path as a reject by Hadoop policy, which overrides core for one source.
- **Recommend: option 1.** It keeps core §2 the single normative rule, which is consistent with the approved contracts. Fold R4-MINOR-4 (invalid-ORCID fixtures with a second defect) into the same dataset-engineer order.

## Refined fallback keys (R8-MINOR-4; README "maximum block size, fallback keys, counters, and a policy")

- **Today:** `chunk-sorted-v1` splits an oversize block in stable-ID order, and `skip-oversize-v1` drops it. Every lost pair is counted (sample at max 50: 79 500 of 145 439 pairs), but which pairs are lost has nothing to do with similarity.
- **Proposal: a new policy, `refine-then-chunk-v1` (Hadoop-owned, §8.1).** For a block over `max-block-size`, re-block its members with one more specific Hadoop-defined key. §2.3 already allows Hadoop-defined keys: "coauthor context, venue, year, affiliation, source".
  - **Mention blocks:**
    - `name-given-surname-v1:<folded full given names + surname>`;
    - then, if still oversize, `name-coauthor-v1:<surname initial>|<coauthor surname initial>`, one key per coauthor, emitted only for teams under the oversize-team threshold.
  - **Work blocks:**
    - `title-token-year-v1:<token>|<year>`;
    - then `title-token-pair-v1:<t1>|<t2>`, the two rarest tokens of the title in sorted order.
  - A refined block still over the limit falls back to `chunk-sorted-v1`.
  - Loss is counted as today: pairs implied by the original block that no refined or chunked block emits. There are new counters per refinement level.
- **Effects:**
  - One more MapReduce pass for oversize members only.
  - `MatchCandidate.blockKeys` can include the refined keys.
  - `candidateId` does not change (block keys are not an ID input).
  - `blockKeyCount` values change. R9-MINOR-3 already documents that this feature depends on the policy, which the manifest records, so the recommendation is to keep `hadoop-preliminary-features-v1`.
  - No core change.
- **Recommend: approve `refine-then-chunk-v1` as the default**, keeping `chunk-sorted-v1` and `skip-oversize-v1` as named alternatives.

## Teams, authorships and coauthor pairs for OpenAlex and Crossref (README job 6)

- **Contracts already allow it:** `MentionTeam`, `MentionAuthorship` and `MentionPairCandidate` carry `source` and `sourceWorkId`, and `mp1:` = `H(A, B)` of two `am1:` IDs is source-independent. Positions come from OpenAlex `authorships[]` and Crossref `author[]` order.
- **Proposal:** build teams, authorships and pairs from every source's curated works and mentions, with the same oversize-team policy and counters.
- **Consequences:**
  - The same paper read from DBLP and from OpenAlex gives two teams and two sets of pairs. That is correct at the candidate level (README: "before duplicates are consolidated"). The Spark graph must count a collaboration once, after entity resolution maps `sw1:` → `w1:` and mentions → researchers; core `PairConsolidation` (approved) is the place for this.
  - A useful side effect: OpenAlex and Crossref mentions get `MentionAuthorship` years, so the job 5 `yearDistance` feature is no longer omitted for them.
  - Derived output volumes and sample-run numbers change; no schema change.
- **Recommend: approve.**

## If approved: proposed sequence (one editing agent at a time; each step verified by the orchestrator's `sbt -batch check` and reviewed by code-reviewer)

1. **domain-engineer (core):** (a) with K1, (b), (c), (g), the §6.1 partition sentence, R8-MINOR-6 (example config policy), and the R7-MINOR-4 citation of `path-segment-v1` if you approve that too.
2. **dataset-engineer:** the ORCID fixture fix and R4-MINOR-4.
3. **hadoop-engineer:**
   - README job 3 (`exact-identifiers` output);
   - the ORCID normalizer (`person-records` and its occurrences);
   - `work-topics` and `source-mention-attributes` from the OpenAlex and Crossref normalizers;
   - teams and pairs for all sources;
   - `refine-then-chunk-v1`;
   - the R10 cleanups.

   This is likely split into two or three work orders.
4. A final two-run sample run and evidence for the Phase 4 gate.

Items still open with the human and not covered here: R4-MINOR-1, R4-MINOR-2, R4-NIT-3, R5-NIT-4, the backstop exclusion items (R7-MINOR-3, R8-NIT-1, `update-policy`, unrouted `keywords`/SDG/`mesh`/`grants`), R7-MINOR-4, and the process deviations (B3R, C4).
