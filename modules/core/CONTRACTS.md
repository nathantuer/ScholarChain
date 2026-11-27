# ScholarChain core contracts (schema version 1)

**Status: every stable-ID formula, the `hash-v1` encoding, the normalization rules and the pair
canonicalization rule in this file are signed off by the human** (authority matrix gate,
`docs/agents.md` §6). The approvals are listed below and in §10; each cites its recorded decision:

- §10 items 1-11 (`hash-v1` encoding, normalization, every Phase 3 formula of §3.5 including
  `src1:`, run IDs, namespaces, pair order and consolidation, §9.1 change policy): D1 and D1a,
  2026-11-07 (`docs/agent-runs/phase-03/human-gate.md`). The §9.1 pre-acceptance exception ended
  with that sign-off.
- `sw1:`, `mp1:`, `mc1:`, title and name normalization and blocking keys (§2.2, §2.3): G2-1 and
  G2-4, 2026-11-08; `SourceWorkAttributes`: P4-l, 2026-11-08; the four D1 records: D1, 2026-11-12
  (`docs/agent-runs/phase-04/decision-register.md`; §10.2).
- `pe1:` and `ss1:`: human sign-off 2026-11-21 (Phase 6 decision register, round 2; §10.3); the
  Phase 6 contracts: G6-0, DP-4/DP-6 and DR6-1, 2026-11-21.
- `SummarySubjectType.INSTITUTION`: H8-4 (`docs/agent-runs/phase-08/decision-register.md`).
- Phase 9 runtime contracts: H9-2 and G9-2 to G9-5, 2026-11-25 (§10.4); Phase 9 accepted (G9-16).
- Phase 10 API contracts (§5.18, §7.4): Phase 10 accepted for local implementation (G10-3,
  2026-11-26); `idempotencyKeySha256` ratified as a persisted key formula, not a stable entity ID,
  and the lenient `ApiQueryRequest` reader exception to §6 ratified (G10-9, 2026-11-26;
  `docs/agent-runs/phase-10/decision-register.md`).

**Not separately signed off, or still pending:**

- The four `DocumentType` values appended in Phase 8 for `ch1:` (§1, §3.5) rest on orchestrator
  ruling O3, "recorded for the human's review; reversible before acceptance". No separate human
  decision on O3 is recorded; the human accepted the Phase 8 local implementation, which contains
  them, on 2026-11-24 (same register, "Closing decisions"). The `ch1:` formula itself is unchanged.
- P4-k: the Semantic Scholar identifier verification is pending; core has no namespace, rule or
  formula for it (§10.2).
- §10.1 X1-X3 are deferred; X1 would need a new sign-off when it is done.

Any change to a signed-off formula, encoding or rule is a new version and needs a new human
sign-off (§3.4, §9.1). The stable-ID vector files keep their original file names and `status`
fields (for example "proposed, awaiting human sign-off" in `vectors-p4-proposed.json`), because
frozen vector files stay byte-identical (§9, §11.7); that field is historical text, not the current
status.

**Phase 3 acceptance and Phase 4 proposals.** The human approved §10 items 1-11 on 2026-11-07
(`docs/agent-runs/phase-03/human-gate.md`, decisions D1 and D1a). The Phase 4 additions (§2.2,
§2.3, the `sw1:`, `mp1:` and `mc1:` rows of §3.5, §4.5, §5.3-§5.6, §6.1, §6.2, §7.1, §8.1) were
decided by the human at gate G2 on 2026-11-08 (`docs/agent-runs/phase-04/decision-register.md`);
§10.2 records each decision (P4-a to P4-k). The `SourceWorkAttributes` record (§5.7, item P4-l) was
added after G2 and was **approved 2026-11-08 (P4-l)** by the human's P4-l sign-off
(`docs/agent-runs/phase-04/decision-register.md`, "P4-l sign-off"). The four D1 records
(`ExactIdentifierOccurrence` with K1, `PersonRecord`, `SourceWorkTopic`, `SourceMentionAttributes`;
§5.8-§5.11), the `IdentifierRelation` enum and the `path-segment-v1` citation in §5.6 were
**approved 2026-11-12 (D1)** (same register, "D1 decisions"; §10.2 D1). All are additive: no
accepted v1 record, field, meaning, validation rule or ID changed (§11.5-§11.8, §11.10).

**Phase 6 (work order C1C2).** The DP-4 input contracts (§5.12, §6.3-§6.5) and the DP-6 output
contracts (§5.13-§5.16, §6.6-§6.8, `ResearcherMetrics` schema version 2) are **approved
2026-11-21 (G6-0, DP-4/DP-6)** (`docs/agent-runs/phase-06/decision-register.md`), except the two
new ID formulas `pe1:` and `ss1:` (§3.5), which are **approved by independent review R-C1C2-2
(2026-11-21) under G6-0 and signed off by the human on 2026-11-21 (Phase 6 decision register,
round 2)** (§10.3). The `TemporalMembershipChange` record and its `TemporalMembershipMeasure` enum
(§5.15) were added under the human's decision **DR6-1 option A (approved 2026-11-21**, same
register, round 2). All additive: no existing formula, record or field set changed (§11.12).

**Phase 8 (work order D8-1).** `SummarySubjectType.INSTITUTION` (human decision **H8-4**,
`docs/agent-runs/phase-08/decision-register.md`) and four `DocumentType` values for `ch1:` chunk IDs
of every summary subject (orchestrator ruling **O3**, same register; recorded for the human's
review, reversible before acceptance). Additive: no formula, tag, field order, existing wire value
or ordinal, record, frozen example or vector changes, and **no existing stable ID changes** (§11.13).

**Phase 9 (work order D9-1).** Runtime contracts (§5.17, §7.3): `VerificationStatus` aligned with
the README values (human decision **H9-2**, a breaking wire change), metric scope and eligibility
filters (human decision **S3**), typed claim assertions, researcher resolution, abstention reason
codes, the query audit record and the plan-parameter allowlist. No new stable-ID formula, and no
existing stable ID changes (§11.14).
Repair D9-2 (review R-C9): the three Phase 9 keys are required on read (M4 option (a)), the exact
ranking record and `RANKING` evidence, rank and path binding, answer-against-bundle and reason-code
rules, five new predicates and `maxHops` 1..3; still no new stable-ID formula (§11.15).
**Human closing decisions of 2026-11-25** (`docs/agent-runs/phase-09/decision-register.md`,
"Closing decisions"; recorded in §10.4 and §11.16 by work order D9-4): Phase 9 is conditionally
accepted as a local, offline implementation (G9-1); M4 option (a) is ratified as a narrow §9.1
exception (G9-2); the `RANKING` content-addressed `sourceUri` as an `ev1:` input is approved with a
pinned vector (G9-3); the five new predicates and the evidence-type policy are approved (G9-4);
H9-2, the frozen `query-plan.json` change, the plan parameter allowlist and `maxHops` 1..3 are
ratified (G9-5); undecided identities are an accepted open limitation (G9-7, L9-3).

Owner: domain-engineer (`modules/core/**`). Shared interface: `docs/agent-runs/phase-03/shared-contract.md`
(S1-S5, with amendments A1 in S3a and A2 in S4), which this file follows and does not change.
Changes made in repair 01 (after code review 01) and repair 02 (after code review 02) are listed
in §11.

Sources (package `scholarchain.core`):

| Area | File |
|---|---|
| ID byte encoding, hashing, byte order | `src/main/scala/scholarchain/core/ids/IdEncoding.scala` |
| Namespace normalization (S2) | `src/main/scala/scholarchain/core/ids/Namespaces.scala` |
| Normalized source record IDs (S4, A2) | `src/main/scala/scholarchain/core/ids/SourceRecordIds.scala` |
| Stable IDs, kinds, validators, identity anchors | `src/main/scala/scholarchain/core/ids/StableIds.scala` |
| Pair canonicalization | `src/main/scala/scholarchain/core/ids/Pairs.scala` |
| Run IDs | `src/main/scala/scholarchain/core/ids/RunIds.scala` |
| Enums | `src/main/scala/scholarchain/core/model/Enums.scala` |
| Records | `src/main/scala/scholarchain/core/model/Records.scala` |
| Pair consolidation | `src/main/scala/scholarchain/core/model/PairConsolidation.scala` |
| Validation | `src/main/scala/scholarchain/core/validation/Validation.scala` |
| JSON | `src/main/scala/scholarchain/core/json/Json.scala` |
| Configuration | `src/main/scala/scholarchain/core/config/ScholarChainConfig.scala`, `src/main/resources/reference.conf` |
| Pre-entity-resolution records (Phase 4) | `src/main/scala/scholarchain/core/model/PreResolutionRecords.scala` |
| Mention pair expansion and consolidation (Phase 4) | `src/main/scala/scholarchain/core/model/MentionPairs.scala` |
| Title and name normalization, blocking keys (Phase 4) | `src/main/scala/scholarchain/core/normalize/TextNormalization.scala` |
| Abstract references (Phase 4) | `src/main/scala/scholarchain/core/ids/AbstractRefs.scala` |
| Curated layout, JSON Lines files, record keys (Phase 4) | `src/main/scala/scholarchain/core/layout/CuratedLayout.scala` |
| Hadoop configuration (Phase 4) | `src/main/scala/scholarchain/core/config/HadoopConfig.scala` |
| Unsupported identifiers (Phase 4, P4-3) | `src/main/scala/scholarchain/core/model/UnsupportedIdentifier.scala` |
| Source work attributes (Phase 4, P4-l; approved 2026-11-08 (P4-l)) | `src/main/scala/scholarchain/core/model/SourceWorkAttributes.scala` |
| Exact identifier occurrences (Phase 4, D1 (a) with K1; approved 2026-11-12 (D1)) | `src/main/scala/scholarchain/core/model/ExactIdentifierOccurrence.scala` |
| Person records (Phase 4, D1 (b), ORCID only; approved 2026-11-12 (D1)) | `src/main/scala/scholarchain/core/model/PersonRecord.scala` |
| Work-topic links (Phase 4, D1 (c); approved 2026-11-12 (D1)) | `src/main/scala/scholarchain/core/model/SourceWorkTopic.scala` |
| Source mention attributes (Phase 4, D1 (g); approved 2026-11-12 (D1)) | `src/main/scala/scholarchain/core/model/SourceMentionAttributes.scala` |
| Phase 6 records (approved 2026-11-21 (G6-0, DP-4/DP-6)) | `src/main/scala/scholarchain/core/model/GraphRecords.scala`, `GraphEnums.scala`, `TimeWindow.scala`, `GraphContracts.scala` |
| Phase 6 validation | `src/main/scala/scholarchain/core/validation/GraphValidators.scala` |
| Phase 6 layouts and run completion marker | `src/main/scala/scholarchain/core/layout/Phase6Layouts.scala`, `RunCompletion.scala` |
| `ResearcherMetrics` reader (v1 and v2) | `src/main/scala/scholarchain/core/json/ResearcherMetricsReader.scala` |
| Phase 9 runtime contracts (D9-1; D9-2) | `src/main/scala/scholarchain/core/model/RuntimeContracts.scala`, `validation/RuntimeValidators.scala`, `json/AnswerHash.scala`, `json/RankingEvidence.scala` |
| Phase 10 API contracts (D10-1) | `src/main/scala/scholarchain/core/model/ApiContracts.scala`, `validation/ApiValidators.scala`, `json/ApiHashes.scala` |

## 1. Enums and wire values

All enums are written as fixed, case-sensitive strings. Any other string is rejected on read.

| Enum | Wire values |
|---|---|
| `SourceType` | `DBLP`, `OPENALEX`, `ORCID`, `CROSSREF`, `SEMANTIC_SCHOLAR`, `ARXIV`, `OPENCITATIONS` (S1, with manifest keys `dblp`, `openalex`, `orcid`, `crossref`, `semantic_scholar`, `arxiv`, `opencitations`), plus core-only `SCHOLARCHAIN` (records derived by a ScholarChain run; manifest key `scholarchain` is never used in the dataset manifest) |
| `MatchOutcome` | `ACCEPTED`, `REJECTED`, `UNRESOLVED` (includes abstention), `CONFLICT` (README "Entity linkage policy") |
| `EvidenceType` | `WORK_METADATA` (bibliographic work record), `AUTHORSHIP` (work-to-researcher link), `COAUTHOR_EDGE` (aggregated edge), `GRAPH_PATH` (path through the graph), `TEXT_CHUNK` (retrieved text or profile), `METRIC` (researcher metric record), `MATCH_DECISION` (entity-resolution decision), `AFFILIATION`, `TOPIC_ASSIGNMENT`; appended in Phase 9 (D9-1; §5.17): `COMMUNITY` (membership, size, cross-community edges), `RANKING` (an exact ranking computation). Classification `EvidenceType.evidenceClass`: `TEXT_CHUNK` is `DESCRIPTIVE`, every other value `DETERMINISTIC` |
| `CollaborationMetric` | `PUBLICATION_COUNT`, `DISTINCT_COAUTHOR_COUNT` (coauthor breadth), `TOTAL_COAUTHOR_OCCURRENCES`, `AVERAGE_COAUTHORS_PER_PAPER`, `MAXIMUM_COAUTHORS_ON_ONE_PAPER` (maximum team size), `WEIGHTED_DEGREE`, `JOINT_PUBLICATION_COUNT` (direct collaboration), `SHORTEST_PATH_LENGTH`, `COMPONENT_ID`, `COMMUNITY_ID`, `BRIDGE_SCORE`, `CORENESS` |
| `QueryOperation` | `RESEARCHER_LOOKUP`, `COAUTHOR_BREADTH`, `MAXIMUM_TEAM_SIZE`, `DIRECT_COLLABORATION`, `SHORTEST_PATH`, `CONNECTED_COMPONENT`, `COMMUNITY`, `BRIDGE_RESEARCHERS`, `TEMPORAL_CHANGE`, `TOPIC_PROFILE`, `INSTITUTION_PROFILE`, `EVIDENCE_LOOKUP` (README research questions, line 465); appended in Phase 9 (D9-1; §5.17): `RESEARCHER_RANKING` (rank researchers by a requested metric), `SEMANTIC_EXPLANATION` (descriptive context only). Topic, venue and institution are plan filters, not operations |
| `VerificationStatus` (Phase 9, human decision H9-2; README:1546) | `VERIFIED` (every part of the claim supported by the cited evidence), `PARTIALLY_SUPPORTED` (some, not all), `UNSUPPORTED` (no cited evidence supports it, including none cited; it must be labeled per CLAUDE.md rule 6), `CONFLICTING` (the cited evidence contradicts the claim, or cited evidence items disagree). `VERIFIED`, `PARTIALLY_SUPPORTED` and `CONFLICTING` require at least one evidence ID; `UNSUPPORTED` requires none. The pre-Phase-9 values `SUPPORTED`, `CONTRADICTED` and `UNVERIFIABLE` are removed and rejected on read (§11.14) |
| `EvidenceClass` (Phase 9, D9-1; not on the wire of any record) | `DETERMINISTIC`, `DESCRIPTIVE` |
| `ClaimPredicate` (Phase 9, D9-1; §5.17) | `PUBLICATION_COUNT`, `DISTINCT_COAUTHOR_COUNT`, `TOTAL_COAUTHOR_OCCURRENCES`, `AVERAGE_COAUTHORS_PER_PAPER`, `MAXIMUM_COAUTHORS_ON_ONE_PAPER`, `MAXIMUM_TEAM_WORK`, `WORK_AUTHOR_COUNT`, `WEIGHTED_DEGREE`, `COMPONENT_MEMBERSHIP`, `COMPONENT_SIZE`, `COMMUNITY_MEMBERSHIP`, `COMMUNITY_SIZE`, `BRIDGE_SCORE`, `CORENESS`, `DIRECT_COLLABORATION`, `PATH_LENGTH`, `PATH_HOP`, `RANK_POSITION`, `IDENTITY_RESOLUTION`, `WORK_TITLE`, `WORK_YEAR`, `TOPIC`, `INSTITUTION`; appended by D9-2 (m1): `AUTHORED_WORK`, `WORK_VENUE`, `CROSS_COMMUNITY_EDGE`, `SUPPORTING_WORK`, `IDENTITY_MATCH_CONFIDENCE` |
| `RankingExclusionReason` (Phase 9, D9-2; §5.17) | `MISSING_METRIC_RECORD` (eligible, no metric record: the ranking is incomplete), `NO_METRIC_VALUE` (evaluated, no value for the metric: not rankable, carried) |
| `MetricScope` (Phase 9, human decision S3; §5.17) | `WHOLE_WINDOW` (the only computed scope), `FILTER_RESTRICTED` (not computed; rejected by validation, limitation L9-1) |
| `FilterKind` (Phase 9, S3; §5.17) | `TOPIC`, `VENUE`, `INSTITUTION` |
| `ResolutionStatus` (Phase 9, D9-1; §5.17) | `RESOLVED`, `AMBIGUOUS`, `NOT_FOUND` |
| `AnswerReasonCode` (Phase 9, D9-1; §5.17) | `IDENTITY_AMBIGUOUS`, `IDENTITY_NOT_FOUND`, `INSUFFICIENT_EVIDENCE`, `UNSUPPORTED_OPERATION`, `FILTER_RESTRICTED_METRIC_UNAVAILABLE`, `RANKING_INCOMPLETE` (candidate cap reached), `BUDGET_EXCEEDED`, `MODEL_OUTPUT_INVALID`, `MODEL_UNAVAILABLE` (offline fallback used), `CLAIM_REMOVED_BY_VERIFICATION`, `SEMANTIC_CONTEXT_ONLY` (no deterministic evidence) |
| `GraphNodeType` | `Researcher`, `AuthorMention`, `Work`, `Venue`, `Institution`, `Topic`, `TextChunk`, `DatasetSnapshot` (README spelling) |
| `GraphEdgeType` | `AUTHORED`, `RESOLVES_TO`, `COAUTHORED_WITH` (the only undirected type), `PUBLISHED_IN`, `AFFILIATED_WITH`, `HAS_TOPIC`, `DERIVED_FROM`, `SUPPORTED_BY` |
| `DocumentType` (added; chunk/profile ID input) | `WORK_ABSTRACT`, `WORK_METADATA`, `RESEARCHER_PROFILE`, `COLLABORATION_SUMMARY`; appended in Phase 8 (ruling O3, D8-1; §3.5): `COMMUNITY_PROFILE`, `COLLABORATION_PATH`, `TOPIC_SUMMARY`, `INSTITUTION_SUMMARY` |
| `VenueType` (added) | `CONFERENCE`, `JOURNAL`, `WORKSHOP`, `BOOK`, `REPOSITORY`, `OTHER` |
| `MatchCandidateKind` (Phase 4, approved 2026-11-08, G2-2) | `MENTION_MENTION` (two `am1:` mentions; symmetric), `WORK_WORK` (two `sw1:` source works; symmetric), `MENTION_PERSON_RECORD` (an `am1:` mention, left, and a DBLP person record `src1:dblp:homepages/<pid>`, right; directed) |
| `UnsupportedIdentifierReason` (Phase 4, approved 2026-11-08, G2-10; §5.6) | `UNSUPPORTED_NAMESPACE`, `INVALID_FOR_NAMESPACE` |
| `IdentifierRelation` (Phase 4, approved 2026-11-12, D1 (a); §5.8) | `RECORD_ID` (the record's own ID), `WORK_ID` (another ID of the carrying work), `RELATED_WORK_ID` (the ID of a different, related work), `AUTHOR_ID` (an author ID at one author position), `CLAIMED_WORK_ID` (a work ID a person record claims) |
| `IdentityStatus` (Phase 6, approved 2026-11-21 (G6-0, DP-4/DP-6), D4-7; §5.15) | `CLUSTERED` (two or more mentions), `SINGLETON_UNDECIDED` (a lone mention with an UNRESOLVED or CONFLICT decision), `SINGLETON` (otherwise) |
| `BridgeMeasure` (Phase 6, approved 2026-11-21; §5.15) | `CROSS_COMMUNITY_DEGREE`, `COMMUNITIES_CONNECTED`, `PARTICIPATION_COEFFICIENT` |
| `PathStatus` (Phase 6, approved 2026-11-21; §5.15) | `FOUND`, `NO_PATH_DIFFERENT_COMPONENT`, `NOT_FOUND_WITHIN_H`, `SAME_RESEARCHER`, `UNKNOWN_RESEARCHER` |
| `SummarySubjectType` (Phase 6, approved 2026-11-21; §5.15; `ss1:` input) | `RESEARCHER`, `COMMUNITY`, `PATH`, `WORK`, `TOPIC`; appended in Phase 8 (H8-4, D8-1): `INSTITUTION` |
| `LoadTarget` (Phase 6, approved 2026-11-21; §5.15) | `NEPTUNE`, `DYNAMODB`, `S3_VECTORS`, `S3` |
| `TemporalMembershipMeasure` (Phase 6, DR6-1 option A, approved 2026-11-21; §5.15; `model/GraphEnums.scala`) | `COMPONENT_SIZE`, `COMMUNITY_SIZE`, `COMMUNITY_MEMBERSHIP_JACCARD`, `COMMUNITIES_CONNECTED` (separate from `CollaborationMetric`, which is unchanged) |
| `ExecutionMode` (Phase 10, D10-1; §5.18) | `synchronous`, `asynchronous` (lower case, as in the README responses) |
| `JobState` (Phase 10, D10-1; §5.18) | `QUEUED`, `RUNNING`, `SUCCEEDED` (final), `FAILED` (final) |
| `TraceAvailability` (Phase 10, D10-D5; §5.18) | `RECORDED`, `NOT_APPLICABLE`, `NOT_INSTRUMENTED` |

## 2. External identifier normalization (shared contract S2)

Every normalizer first applies Unicode NFC and strips leading and trailing whitespace
(`String.strip`). Each is idempotent. Dataset-engineer's schema notes cite these rules rather than
redefine them.

| Namespace | Rule |
|---|---|
| `doi` | Strip one leading `https://doi.org/`, `http://doi.org/`, `https://dx.doi.org/`, `http://dx.doi.org/` or `doi:` (case-insensitive). Lower-case with `Locale.ROOT`. Must contain no character of the **DOI whitespace rejection set** (§2.0) and must match `^10\.[0-9]{4,9}(\.[0-9]+)*/[^\s]+$`. |
| `orcid` | Strip one leading `https://orcid.org/`, `http://orcid.org/` or `orcid.org/` (case-insensitive). Upper-case (so a final `x` becomes `X`). Accept `0000-0000-0000-000X` or the 16-character compact form; render hyphenated. The 16th character must equal the ISO 7064 MOD 11-2 check character of the first 15 digits: `total = fold(0)((t, d) => (t + d) * 2)`, `r = (12 - total % 11) % 11`, check = `X` if `r == 10`, else `r`. |
| `openalex` | Strip one leading `https://openalex.org/` (case-insensitive). Upper-case the first character. Must match `^[WAIST][1-9][0-9]*$`. Where an entity is implied, the letter must match: W work, A author, I institution, S source (venue), T topic. |
| `dblp` | Record key, also used for DBLP venue stream keys (for example `conf/abc`). Case preserved. At least two non-empty `/`-separated segments of printable ASCII (0x21-0x7E). |
| `dblp-pid` | DBLP person PID (for example `00/0000`). Same rule as `dblp`. |
| `arxiv` | Strip one leading `https://arxiv.org/abs/`, `http://arxiv.org/abs/` or `arXiv:` (case-insensitive). New form `^[0-9]{4}\.[0-9]{4,5}$` or old form `^[a-z]+(-[a-z]+)*(\.[A-Z]{2})?/[0-9]{7}$`, each with an optional `vN` suffix that is **dropped** (a work ID names the paper, not a version). |

### 2.0 DOI whitespace rejection set (review 02 NEW-N2)

After NFC, `String.strip` and prefix stripping, a DOI is rejected with `malformed DOI '<raw>':
contains whitespace` if any UTF-16 code unit `c` satisfies one of
(`ExternalIds.isDoiRejectedWhitespace`):

1. Java `Character.isWhitespace(c)` (for example space, tab, line feed, U+001C-U+001F, U+2003,
   U+2028; this set by definition excludes the non-breaking spaces below);
2. Java `Character.isISOControl(c)`: U+0000-U+001F and U+007F-U+009F (includes U+0085);
3. one of the three non-breaking spaces `ExternalIds.DoiExtraWhitespace`: U+00A0 NO-BREAK SPACE,
   U+2007 FIGURE SPACE, U+202F NARROW NO-BREAK SPACE.

`String.strip` removes only class 1 characters at the ends, so a leading or trailing class 2 or
class 3 character is rejected, not stripped. Producers of DOI values in other languages (for example
dataset-engineer's Python parsers) must reject exactly this set; it is stated here once and cited,
not redefined. Tested in `StableIdSuite` (U+00A0, U+2007 and U+202F inside, leading and trailing;
class 1 and class 2 samples).

### 2.1 Normalized source record IDs (shared contract S4, amendment A2)

Every `Provenance.sourceRecordIds` entry and every `WorkRecord.sourceRecordId` is stored in exactly
one normalized form per source (`SourceRecordIds.normalize`). Raw dataset samples stay as published;
dataset-engineer's schema notes name the raw field and cite this table.

| `sourceType` | Normalized form | Rule (§2) | Example raw form and its normal form |
|---|---|---|---|
| `DBLP` | the record key as published | `dblp` (case preserved; URL forms such as `https://dblp.org/rec/...` are **rejected**, not stripped) | `conf/abc/Name24` stays `conf/abc/Name24` |
| `OPENALEX` | the bare ID (`W…`, `A…`, `I…`, `S…`, `T…`) | `openalex` | `https://openalex.org/W123` and `w123` become `W123` |
| `CROSSREF` | the DOI | `doi` (prefix stripped, lower case with `Locale.ROOT`) | `https://doi.org/10.5555/ABC` becomes `10.5555/abc` |
| `ORCID` | the bare hyphenated iD | `orcid` (URL prefix stripped, check character verified) | `https://orcid.org/0000-0002-1694-233x` becomes `0000-0002-1694-233X` |
| `ARXIV` | the arXiv ID | `arxiv` (version suffix dropped) | `arXiv:2401.01234v2` becomes `2401.01234` |
| `SCHOLARCHAIN` | a ScholarChain stable ID that validates (§3.8), including a source record reference `src1:` (§3.5) | no rewriting | `w1:doi:10.5555/12345678`, `ds1:dblp:2026-10-01`, `src1:dblp:homepages/00/0001` |
| `SEMANTIC_SCHOLAR`, `OPENCITATIONS` | **none defined yet** (not selected in Phase 3) | every value is rejected until a form is added (an additive change) | - |

**Identifiers outside these namespaces (Phase 4, P4-3).** An identifier that a selected source
carries but that has no §2 namespace (for example OpenAlex `ids.mag`, ORCID `other-id`, a
Semantic Scholar `CorpusId:…` or 40-hex paper ID, an unknown `ids` key), or whose value fails its
namespace rule, is never discarded silently and never becomes an `ExternalId`, a stable-ID input
or a match key: it is preserved and reported as an `UnsupportedIdentifier` record (§5.6).
**Semantic Scholar recognition is deferred.** Core defines no `semantic_scholar` namespace, no
normalization rule and no stable-ID formula for it, because the documented formats
(`datasets/schemas/semantic-scholar-identifiers.md`) were read without an evidence record and are
unverified. Adding one is a human decision item (§10.2 P4-k) after the human verifies the formats.

Two uses, one rule:

- **ID functions normalize first.** `am1`, `wf1`, `vnf1`, `inf1` and `tpf1` reject an empty value or
  surrounding whitespace (never trimmed, §3.2), then map the value to its normal form or reject it,
  and hash only the normal form. `https://openalex.org/W1` and `W1`, or `10.5555/ABC` and
  `10.5555/abc`, therefore give one ID. `md1` hashes no source record IDs: its source and target
  must be ScholarChain stable IDs (§3.5).
- **Validation rejects.** A stored value that is not already in normal form is rejected with
  `<SOURCE> source record ID '<value>' is not in normalized form (expected '<normal form>')`. Stored
  data is never rewritten.
- **A derived record cites a source record by reference (review 03 R3-L1).** A `SCHOLARCHAIN`
  provenance accepts stable IDs only, so the bare DBLP key `homepages/00/0001` is rejected there.
  A derived record that uses a source record directly (for example the DBLP person record behind
  a linked PID) cites it as `src1:<namespace>:<normal form of this table>`, for example
  `src1:dblp:homepages/00/0001` (§3.5). The body is exactly the normal form above, so the
  reference names the same record as the source's own provenance would.

### 2.2 Title and name normalization (Phase 4, P4-2; approved 2026-11-08 (G2))

`WorkRecord.normalizedTitle` and `AuthorMention.normalizedName` are produced by
`TextNormalization.title` and `TextNormalization.name` in every job and every language; other
implementations cite this section rather than redefine it. Both are pure, locale-independent
(`Locale.ROOT`), idempotent, and reject blank input and input that normalizes to the empty string.
The record validators are unchanged: they still check only that both fields are non-blank (§7), so
accepted v1 data keeps validating.

**Title, rule `title-norm-v1`**, in order:

1. Unicode NFC.
2. **Markup removed, text kept.** A tag is `<name>`, `</name>` or `<name/>`, where name is an XML
   name (letters, digits, `_ - . :`; for example `i`, `sub`, `jats:italic`, `mml:mi`) with only
   `name="value"` or `name='value'` attributes. Tags are deleted without a space, so
   `H<sub>2</sub>O` gives `h2o`. Text such as `a<b and c>d` is not a tag.
3. **Entities decoded once.** The five predefined XML entities (`&amp; &lt; &gt; &quot; &apos;`)
   and numeric references (`&#233;`, `&#xE9;`; a reference to 0, a surrogate or beyond U+10FFFF
   stays text) are decoded in one pass; the decoded text is not scanned again (`&amp;lt;` gives the
   text `&lt;`, which step 5 turns into `lt`). DTD entities (for example DBLP `&uuml;`) are decoded
   by the XML parser before this rule.
4. NFC, then lower case with `String.toLowerCase(Locale.ROOT)`. This is not full case folding:
   `ß` stays `ß`.
5. **Removed:** format characters (`Cf`, for example U+00AD soft hyphen, U+200B zero-width space)
   are deleted. **Replaced by a space:** every code point that is not a letter (`L*`), mark (`M*`)
   or number (`N*`), that is all punctuation (`P*`), symbols (`S*`), separators (`Z*`), controls
   (`Cc`), private-use, surrogate and unassigned code points. Runs of spaces collapse to one space;
   leading and trailing spaces are removed.
6. NFC.

Diacritics are kept (`Café` gives `café`). Examples (tested in `NormalizationSuite`):
`A Synthetic Study of Coauthorship Contracts` gives `a synthetic study of coauthorship contracts`;
`Graphs:\tA\u00a0Survey—(2nd ed.) C++ & © 2020!` gives `graphs a survey 2nd ed c 2020`.

**Name, rule `name-norm-v1`:**

1. Unicode NFC.
2. Whitespace (Java `Character.isWhitespace`), space separators (`Z*`, including U+00A0) and
   controls (`Cc`) become a space; runs collapse to one space; the ends are stripped. Format
   characters (`Cf`, for example U+200C and U+200D, which some scripts need) are kept.
3. Lower case with `Locale.ROOT`, then NFC.

Nothing else changes. **DBLP disambiguation suffixes are preserved, never stripped**
(`Irene Cheng 0001` gives `irene cheng 0001`, which differs from `irene cheng`). Punctuation
(hyphens, apostrophes, periods, commas), diacritics and name order are kept. A diacritic-folded,
initials or suffix-free form is a separate, named blocking-key function (§2.3), never
`normalizedName`.

### 2.3 Blocking-key primitives (Phase 4, P4-2; approved 2026-11-08 (G2))

`BlockingKeys` (key-function set version `blocking-keys-v1`) gives pure, deterministic keys for
Hadoop job 4. Hadoop decides which keys to emit and how to bound blocks (§8.1); entity resolution
decides what a candidate means.

- **Syntax** (`BlockingKeys.syntaxError`): `<function>:<value>`. The function name matches
  `[a-z][a-z0-9-]*-v[0-9]+` and carries the key function's version; the value is non-empty, has no
  leading or trailing whitespace and no control character. The Hadoop stage may define further
  functions (coauthor context, venue, year, affiliation, source) under the same syntax.
- **Blocking fold** (`BlockingKeys.fold`, for keys only): NFD, every mark (`M*`) removed, lower case
  (`Locale.ROOT`), then the table `ł`→`l`, `ø`→`o`, `đ`→`d`, `ð`→`d`, `þ`→`th`, `æ`→`ae`, `œ`→`oe`,
  `ß`→`ss`, `ı`→`i`, `ħ`→`h`, then NFC.
- **`name-surname-initial-v1:<surname>[ <initial>]`** (`surnameInitial`): the §2.2 name, folded.
  A trailing DBLP suffix (a final space-separated four-digit token with text before it) is
  **ignored by this key only**, so `Irene Cheng` and `Irene Cheng 0001` share a block; the suffix
  stays in `normalizedName`, where it remains a distinguishing feature, and the key does not claim
  the names are equal. With a comma, the part before the first comma holds the surname and the
  rest the given names; otherwise the last token is the surname. The surname is the last token of
  its part; the initial is the first letter or digit of the first given token; tokens keep only
  letters and digits (`O'Brien` gives `obrien`). `Jan van der Berg` and `van der Berg, Jan` both
  give `name-surname-initial-v1:berg j`; a single-token name gives the surname alone.
- **`title-prefix<n>-v1:<words>`** (`titlePrefix(title, n)`): the first `n` space-separated words
  of the folded §2.2 title (all words when fewer); `n` >= 1 comes from configuration. A title with
  no word left after folding (for example only combining marks, which §2.2 keeps and the fold
  removes) is rejected (`Left`); a key with an empty value is never returned, and every returned
  key passes the syntax check (review A m1). Short words count as words here: the minimum length
  applies to title-token keys only.
- **`title-token-v1:<word>`** (`titleTokens(title, minLength)`): one key per distinct folded title
  word of at least `minLength` code points, sorted byte-wise and distinct; `minLength` >= 1 comes
  from configuration. The result may be empty (no word long enough, or only combining marks); it
  never contains a key with an empty value.
- **Locale independence:** every function above lower-cases with `Locale.ROOT`; results do not
  depend on the JVM default locale (tested under `tr` and `az`, review A n4).

## 3. Stable IDs

### 3.1 Byte encoding (formula family `hash-v1`)

The SHA-256 input of every hashed ID is the concatenation of:

1. the **domain tag** `scholarchain/<code><version>` (for example `scholarchain/ce1`) as a string field;
2. the kind's inputs, in the order given in §3.5, each encoded as one field.

Field encodings:

| Field | Bytes |
|---|---|
| string | 4-byte unsigned big-endian length of the UTF-8 bytes, then the UTF-8 bytes of the **NFC-normalized** string |
| integer | its decimal rendering (`Integer.toString`: no leading zeros, `-` for negatives), as a string field |
| optional | one byte `0x00` when absent; `0x01` followed by the encoded value when present |
| list | 4-byte unsigned big-endian element count, then each element as a string field |

Every field carries its own length and every kind has a fixed arity and order, so distinct input
tuples give distinct byte strings: `("ab","c")` and `("a","bc")` differ, and an absent optional,
an empty present optional and an empty list all differ (tested in `StableIdSuite`).

Worked example (`ce1`): tag `scholarchain/ce1` is encoded `00 00 00 10` + 16 ASCII bytes; then
researcher A, researcher B, `"2020"`, `"2025"`, policy version, each length-prefixed.

### 3.2 Normalization and whitespace

- Every string input is NFC-normalized before encoding (composed and decomposed forms give one ID).
- No other folding: case is preserved and whitespace is significant.
- Identifier-like inputs (IDs, source record IDs, policy versions, source versions) with leading or
  trailing whitespace, or empty, are **rejected** by the ID function (it never trims silently).
  Namespaced external identifiers are normalized by §2 first; source record IDs by §2.1.
- Free text (question, claim text, answer text, chunk text) is used exactly as given after NFC.
- Text hash (chunk/profile input): `sha256(UTF-8(NFC(text)))` as 64 lowercase hex characters.

### 3.3 Hash, rendering, collision assumption

- SHA-256 from the JDK (`java.security.MessageDigest`), rendered as 64 lowercase hex characters,
  **no truncation**.
- Collision assumption: SHA-256 collision resistance (about 2^128 work for a generic collision). A
  collision between kinds is excluded by the domain tag. No collision handling exists or is needed
  at ScholarChain scale.
- Determinism: an ID depends only on its documented inputs. It does not depend on time, locale,
  JVM default charset, hash-map iteration order or input order of sets (sets are sorted first).

### 3.4 Versioning

- Every ID renders as `<code><version>:<body>`. This code produces version 1 only.
- A formula change (inputs, order, encoding, normalization) **must** introduce a new version number,
  which changes both the prefix (`ce2:`) and the domain tag (`scholarchain/ce2`), so new IDs never
  collide with or silently replace v1 IDs.
- The validator accepts the versions in `IdKind.supportedVersions` (today `{1}`). An ID with any other
  version is rejected with `unsupported <Kind> ID version N in '<id>' (supported: 1)`. When v2 is
  introduced, v1 stays in the supported set for as long as v1 IDs remain in storage; removing it is
  a breaking change needing human sign-off. Leading zeros in the version (`ce01:`) are rejected.

### 3.5 Formulas

`H(tag; f1, ..., fn)` is `sha256(encode(tag, f1..fn))` in lowercase hex (§3.1). Enum inputs use their
wire value. "Canonical (A, B)" is §4.

| Kind | Prefix | Formula |
|---|---|---|
| Work (authoritative) | `w1:` | `w1:<ns>:<normalized source ID>`, `ns` in `doi`, `arxiv`, `dblp`, `openalex` (`W` only). Default precedence when several exist: doi, arxiv, dblp, openalex (`StableIds.preferredWorkNamespaces`); which one a merged work uses is entity-resolution policy. |
| Work (fallback) | `wf1:` | `H(scholarchain/wf1; sourceType, normalized sourceRecordId)` (§2.1) - used only when the record has no ID in an authoritative namespace. Stable while the source keeps its record ID. |
| Venue | `vn1:` / `vnf1:` | `vn1:dblp:<venue key>` or `vn1:openalex:S<digits>`; fallback `H(scholarchain/vnf1; sourceType, normalized sourceRecordId)` |
| Institution | `in1:` / `inf1:` | `in1:openalex:I<digits>`; fallback `H(scholarchain/inf1; sourceType, normalized sourceRecordId)` |
| Topic | `tp1:` / `tpf1:` | `tp1:openalex:T<digits>`; fallback `H(scholarchain/tpf1; sourceType, normalized sourceRecordId)` |
| Researcher (validated external) | `r1:` | `r1:orcid:<ORCID>` with a correct check character (§2). "Validated" also means entity resolution accepted the ORCID for the cluster. |
| Researcher (ScholarChain identity) | `sr1:` | `H(scholarchain/sr1; anchorKind, anchorValue)`, see §3.6 |
| Author mention | `am1:` | `H(scholarchain/am1; sourceType, work's normalized sourceRecordId in that source (§2.1), position)`, position 1-based |
| Authorship | `au1:` | `H(scholarchain/au1; workId, mentionId, researcherId)` |
| Coauthor edge | `ce1:` | `H(scholarchain/ce1; A, B, windowStartYear, windowEndYear, policyVersion)` with canonical (A, B); self-pairs and start > end rejected |
| Chunk or profile | `ch1:` | `H(scholarchain/ch1; entityId, sourceVersion, documentType, optional ordinal, textHash)`; ordinal is absent for one-unit documents such as a researcher profile, otherwise the 0-based chunk index. Document type per source (Phase 8, ruling O3; formula unchanged): `WORK_ABSTRACT` work abstract text; `WORK_METADATA` bibliographic metadata, also compact paper summaries (`WORK` summary subject); `RESEARCHER_PROFILE` researcher profiles (`RESEARCHER` subject); `COLLABORATION_SUMMARY` one pair's collaboration; `COMMUNITY_PROFILE` `COMMUNITY` summaries; `COLLABORATION_PATH` `PATH` summaries; `TOPIC_SUMMARY` `TOPIC` summaries; `INSTITUTION_SUMMARY` `INSTITUTION` summaries. Wire values are appended, never reordered, so no existing `ch1:` ID changes |
| Graph edge | `ge1:` | `H(scholarchain/ge1; edgeType, from, to, policyVersion, list(sourceEvidence))`. Undirected types (`COAUTHORED_WITH`) use canonical (from, to); directed types keep order and reject self-loops. **Source evidence** = the sorted (byte-wise UTF-8), deduplicated, non-empty list of stable IDs of the records the edge is derived from: for `COAUTHORED_WITH` the `ce1:` coauthor edge ID (which carries window and policy); for `AUTHORED` the `au1:` authorship ID; for `RESOLVES_TO` the `md1:` match decision ID; otherwise the IDs of the deriving records. `graphEdge` and the GraphEdge validator apply one rule (`StableIds.sourceEvidenceError`): every entry must be a ScholarChain stable ID that validates, and for `COAUTHORED_WITH` a `ce1:` ID. |
| Evidence | `ev1:` | `H(scholarchain/ev1; evidenceType, sourceUri, optional workId, optional chunkId, optional list(graphPath))`. Score, text and provenance are **not** inputs, so the same evidence retrieved by different runs has one ID that resolves to one stored record. Graph path (`StableIds.evidenceGraphPath`, review 01 N4): `COAUTHOR_EDGE` evidence names one undirected edge, so its path, when present, must be exactly two endpoints and is hashed in canonical pair order (§4); the ID does not depend on direction, and a stored reversed path is rejected. `GRAPH_PATH` evidence keeps path order **by design**: it is the ordered answer from a query's start node to its end node, and a claim cites the path as presented; the reversed walk is a different evidence record. |
| Match decision | `md1:` | `H(scholarchain/md1; sourceId, targetId, policyVersion, runId)`; `sourceId` and `targetId` must be ScholarChain stable IDs (for example a mention `am1:` and a researcher), never raw source record IDs |
| Evidence bundle | `eb1:` | `H(scholarchain/eb1; queryId, list(sorted distinct evidence IDs))` |
| Query plan | `qp1:` | `H(scholarchain/qp1; runId of the runtime request, question)` |
| Claim | `cl1:` | `H(scholarchain/cl1; queryId, 0-based ordinal, text)` |
| Answer | `an1:` | `H(scholarchain/an1; queryId, evidenceBundleId, answerText)` |
| Dataset snapshot node | `ds1:` | `ds1:<manifest key>:<snapshot>` (not hashed) |
| Source record reference | `src1:` | `src1:<ns>:<normalized source record ID>` (not hashed), `ns` = `dblp` only, body = the §2.1 DBLP record key (`StableIds.sourceRecord`). Used in `SCHOLARCHAIN` provenance to cite a source record (§2.1, §3.6). A DBLP person record of PID `p` is `src1:dblp:homepages/<p>` (`StableIds.dblpPersonRecord`); `StableIds.dblpPidOfPersonRecord` gives the PID back and rejects any reference that is not under `homepages/`. Other namespaces are rejected until a form is added (additive). Added in review 03 R3-L1; approved by the human 2026-11-07 (D1a, §10 item 11). |
| Run | `run1:` | `run1:<lowercase UUID version 4>`, §3.7 |
| Source work record (Phase 4, **approved 2026-11-08, G2-1**) | `sw1:` | `H(scholarchain/sw1; sourceType, normalized sourceRecordId)` (§2.1, normalize-first). Names one work record as read from one source: a DBLP record and a Crossref record that share a DOI have one work ID `w1:doi:` and two `sw1:` IDs. Same inputs as `wf1:`, different tag, so the two never collide. `SCHOLARCHAIN` is rejected. Keys `MentionTeam` and is a side of a `WORK_WORK` candidate (§5.3). |
| Mention pair (Phase 4, **approved 2026-11-08, G2-1**) | `mp1:` | `H(scholarchain/mp1; A, B)` with (A, B) the canonical order (§4) of two `am1:` IDs; self-pairs rejected. The work is not an input, because an `am1:` ID already names one position of one source work. |
| Match candidate (Phase 4, **approved 2026-11-08, G2-1**) | `mc1:` | `H(scholarchain/mc1; candidateKind, leftId, rightId, featureSetVersion)`. For the symmetric kinds `MENTION_MENTION` and `WORK_WORK`, (left, right) is the canonical order (§4); `MENTION_PERSON_RECORD` is directed (left `am1:`, right `src1:dblp:homepages/<pid>`). Block keys, features, run and provenance are **not** inputs: the same compared pair under the same feature-set version has one ID in every run and from whichever blocks produced it (`StableIds.matchCandidate`, `matchCandidateSidesError`). |
| Path evidence (Phase 6, **approved by independent review R-C1C2-2 (2026-11-21) under G6-0; signed off by the human on 2026-11-21 (Phase 6 decision register, round 2)**) | `pe1:` | `H(scholarchain/pe1; windowStartYear, windowEndYear, policyVersion, maxHops, sourceResearcherId, targetResearcherId, status wire value, list(researcherIds))` (repaired after review R-C1C2, ruling O3 F2: `maxHops` added after `policyVersion`). `maxHops` is the integer hop bound H of the query (>= 1), encoded like the years, so `NOT_FOUND_WITHIN_H` for H = 3 and for H = 6 are different IDs; the validator recomputes the ID with the record's `maxHops`. Path order is kept: a path from s to t is not the reversed path (the list is hashed as given, never sorted). Years are four-digit with start <= end; researcher IDs are `r1:` or `sr1:`; the list may be empty (statuses without a path). `StableIds.pathEvidence`. |
| Semantic summary (Phase 6, **approved by independent review R-C1C2-2 (2026-11-21) under G6-0; signed off by the human on 2026-11-21 (Phase 6 decision register, round 2)**) | `ss1:` | `H(scholarchain/ss1; subjectType wire value, subjectId, windowStartYear, windowEndYear, templateVersion, textHash, list(sorted distinct evidenceIds))` (repaired after review R-C1C2, rulings O3 F3 and F9: evidence IDs added as the last input). `textHash` is the §3.2 text hash of the **full** summary text, as in `ch1:`; the record's `text` always holds the full text, and `textRef` is only an optional pointer to a copy and is not hashed. The evidence IDs (at least one, each a ScholarChain stable ID) are made distinct and sorted byte-wise (UTF-8, after NFC) by the formula, so input order and repeats do not change the ID. The validator recomputes the ID from the record (`text`, `evidenceIds` and the other inputs). `subjectId` must be of the subject type's kind (`StableIds.summarySubjectKinds`: researcher and community `r1:`/`sr1:`, path `pe1:`, work `w1:`/`wf1:`, topic `tp1:`/`tpf1:`, and, from Phase 8 (H8-4, D8-1), institution `in1:`/`inf1:`). The `INSTITUTION` subject type only widens the input domain: the formula, tag and field order are unchanged, so every existing `ss1:` ID is unchanged. `StableIds.semanticSummary`. |

### 3.6 ScholarChain researcher identity (`sr1:`)

Used when no validated ORCID exists for the researcher cluster. The hash input is one **identity
anchor** chosen from the cluster's member mentions by `IdentityAnchor.select`:

1. rank 0: a DBLP person PID (`dblp-pid`, normalized per §2) - DBLP is the mandatory seed (where
   the PID comes from: see "Where the rank-0 anchor comes from" below);
2. rank 1: an OpenAlex author ID (`openalex`, `A<digits>`);
3. rank 2: an author-mention ID (`mention`, `am1:`).

Lowest rank wins; within a rank, the smallest value in byte-wise UTF-8 order. The chosen anchor is
stored in `CanonicalResearcher.identityAnchor`, and validation recomputes the ID from it.

Stability limits (stated, not hidden):

- The ID is stable across entity-resolution policy versions as long as the selected anchor stays in
  the cluster; the policy version is deliberately not an input.
- It changes if the selected anchor leaves the cluster (a split), if a smaller or higher-ranked
  anchor joins (a merge, or a DBLP PID newly assigned to a mention-anchored cluster), or if DBLP
  re-assigns or merges PIDs. Such changes must be recorded by entity resolution as identity
  lineage; core does not track lineage.
- A researcher who gains a validated ORCID moves from `sr1:` to `r1:orcid:`; that is an identity
  change, not a silent one.
- Mention anchors depend on the source record ID and author position of one work.

**Where the rank-0 anchor comes from (review 01 L9; scoped to the bulk format in repair round 4).**

- **Supported format.** Phase 3 supports only the DBLP bulk XML, `dblp.xml(.gz)`, under
  `https://dblp.org/xml/dblp.dtd`. The DTD the human inspected (dated 2023-05-10;
  `docs/agent-runs/phase-03/prompt-final-audit.md` §4, Source A) declares the `author` attributes
  `aux`, `bibtex`, `orcid`, `label` and `type`, and **no `pid`**. It gives person records a
  required `key`. So a publication mention read from the bulk XML carries **no source-supplied
  PID** (dataset schema note `datasets/schemas/dblp.md`). This is a statement about that format,
  not about every DBLP format.
- **Out-of-scope format.** The DBLP person-page export (`https://dblp.org/pid/<pid>.xml`) does carry
  PIDs. The human observed `<author pid="00/1">` elements, including inside publication records,
  and `<person key="homepages/00/1">` (same file, Source B). Core does not support that format in
  Phase 3, and supporting it needs a contract amendment (deferred item X1, §10.1).
- **Two kinds of `dblp-pid`.**
  - *Source-supplied:* a `dblp-pid` under the source's own provenance (`sourceType` = the source).
    No supported Phase 3 format supplies one for a mention.
  - *Entity-resolution-attached:* a `dblp-pid` under `SCHOLARCHAIN` provenance. Its provenance
    `sourceRecordIds` cite the `md1:` match decision that attached it and the DBLP person record
    `src1:dblp:homepages/<pid>` that yields it. Validation enforces both citations (§7).
- **How a PID enters a cluster.** With the bulk format, a DBLP person PID can enter a cluster only
  from a **DBLP person record** (a `www` record whose key is `homepages/<pid>`; whether every such
  record is a single person is not established, deferred item X2). The entity-resolution stage
  links that record to the cluster's mentions under its match policy, and the link is evidenced by
  a recorded `MatchDecision` (`md1:`). Core does not resolve names to PIDs, and neither does the
  Hadoop parser. Core does not rely on a person record listing other names for the same person,
  which has not been verified, and alternate names are never treated as equal to one another.
- **The frozen examples (§9).** The mentions inside `work-record.json` are DBLP-ingest records and
  carry no PID. `author-mention.json` shows the same mention after the link, as a `SCHOLARCHAIN`
  record of the entity-resolution policy whose provenance `sourceRecordIds` cite the ingest
  mention, the `md1:` match decision and the person record. `canonical-researcher.json` cites the
  same three IDs (review 02 NEW-L7, review 03 R3-L1).

**How the person record is cited, and what the decision may assert (review 03 R3-L1).**

- Every `SCHOLARCHAIN` record that carries an entity-resolution-attached PID cites the `md1:`
  decision and the person record `src1:dblp:homepages/<pid>` (§2.1, §3.5) in its provenance
  `sourceRecordIds`. In the examples these are the linked author mention and the canonical
  researcher. The match decision itself cites the person record as one of its inputs. The cited
  reference must yield the PID the record carries (`homepages/00/0001` gives `00/0001`).
- **Name equality is candidate name evidence.** With the bulk format, the only connection between
  a mention and a person record is that the mention's exact name string, disambiguation suffix
  included, equals a name on the record (dataset schema note `datasets/schemas/dblp.md`). That is
  **candidate name evidence**. It is not PID evidence, and it is not by itself proof of identity.
  Whether it suffices to accept a link is Phase 5 match policy and a human decision (deferred item
  X3). Suffixes are never stripped (`Irene Cheng` and `Irene Cheng 0001` are different names), and
  alternate names are never treated as equal. The decision's provenance cites both inputs: the
  ingest mention `am1:` and the person record `src1:`.
- A decision whose source or target is an author mention must not assert DBLP-PID equality. The
  supported format supplies no author PID, so PID equality cannot be evidence for a mention.
  Validation enforces this (§7). The rule cannot see the source format (deferred item X1).
- The frozen example (`match-decision.json`) uses the feature `dblpPersonNameExact` = 1, the rule
  `exact-dblp-person-name` and the reason code `DBLP_PERSON_NAME_EXACT`. These names are
  **illustrative** of the Phase 5 match policy, not the policy itself; entity-resolution-engineer
  owns the policy and its vocabulary. The person record `homepages/00/0001`, its name and the match
  are synthetic placeholders. No real DBLP person record or real-world match is claimed.
- **The example's outcome is a placeholder (audit 05 finding 3).** Its `decision` `ACCEPTED` and
  `confidence` 0.98 are an **illustrative placeholder** for a Phase 5 policy outcome, not a claim
  that name equality proves identity. The PID on the linked mention (`author-mention.json`) was
  attached by this name-based decision, not supplied by the source. The canonical researcher's PID
  anchor names the person record (the PID is that record's key, which is source-backed), while the
  mention's membership in the cluster is name-based. Changing the outcome is a human decision, so
  the values are unchanged.

Stability consequences:

- A cluster gets a PID-anchored `sr1:` ID only after entity resolution links a DBLP person record.
  Before that, or if the link is rejected or unresolved, the cluster is anchored on an OpenAlex
  author ID or a mention. Gaining the PID later changes the ID (a recorded identity change, as
  above).
- The ID is only as stable as that link. An entity-resolution policy change that adds, removes or
  moves a person-record link changes the anchor, and so the ID, even though the policy version is
  not a hash input.
- DBLP disambiguation (splitting or merging person records, reassigning PIDs) changes the anchor in
  a later snapshot. Entity resolution records the lineage; core does not.

This is a stable-ID sign-off item (§10).

### 3.7 Run IDs and the run manifest

`run1:` + `java.util.UUID.randomUUID()` (version 4, from a cryptographically strong source),
lowercase canonical form. No timestamp or host data is included; uniqueness rests on 122 random
bits. The generator is injected (`RunIdGenerator`); tests use `RunIdGenerator.seeded(seed)`, which
derives the 128 bits from `java.util.Random(seed)` and sets the version and variant bits (never for
production). Each run writes one immutable `RunManifest` (write-once; never rewritten); its start
time is recorded there, not in the ID.

### 3.8 Validators

`StableIds.validate(kind, id)` parses `^([a-z]+)([0-9]+):(.*)$`, checks the code and version (§3.4),
then the body: hashed kinds require exactly 64 lowercase hex characters; namespaced kinds require an
allowed namespace and a source ID already in normalized form (re-normalization must be the identity);
`run1:` requires `[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}`; `ds1:` requires
a known manifest key and a valid snapshot label (§5.1). `validateAny` accepts any of a set of kinds
(for example work = `w1:` or `wf1:`; researcher = `r1:` or `sr1:`). Syntax validation cannot verify a
hash; record validation recomputes every ID whose inputs are in the record (§7).

## 4. Undirected pair canonicalization (defined once: `Pairs`)

- **Total order:** unsigned byte-wise comparison of the UTF-8 encodings of the **NFC forms**
  (`IdEncoding.compareUtf8`); a proper prefix sorts first. Locale-independent; differs from
  `String.compareTo` for supplementary characters (tested). Hashing also encodes the NFC form
  (§3.1), so ordering and hashing agree for non-NFC input (review 01 N5). Two values that differ only
  in Unicode normalization compare equal, so a pair of them is a self-pair, and
  `IdEncoding.sortedDistinct` NFC-normalizes, deduplicates and sorts. Every valid stable ID is
  already NFC: hashed IDs are hex, and a namespaced ID must equal its re-normalization, which applies
  NFC.
- **Canonical pair:** `(smaller, larger)`. Input order does not matter.
- **Self-pair** (equal IDs): rejected.
- **Validation never swaps:** a stored pair with `A > B` is rejected with `pair is not in canonical
  order`; a stored self-pair with `self-pair is not allowed`.
- Used by `CoauthorPairCandidate`, `CoauthorEdge`, the `ce1:` ID, and the `ge1:` ID of
  `COAUTHORED_WITH`.

### 4.3 Duplicate-pair consolidation (`PairConsolidation`)

- `candidate(x, y, workId, year: Option[Int], provenance)` builds a single-work candidate in
  canonical order; an undated work (`None`) goes to `undatedWorkIds` (§4.4).
- `merge(c1, c2)` for the same canonical pair: `workIds` = sorted, distinct union (a work counted
  twice counts once); `undatedWorkIds` = sorted, distinct union minus every work dated in either
  input; `firstYear` = min and `lastYear` = max of the present years; provenance `sourceRecordIds` and
  `upstreamSnapshots` = sorted union; every other provenance field must be equal, otherwise the merge
  is rejected. Commutative, associative and idempotent, so the result is independent of input order
  and of how a distributed job partitions or combines inputs (tested with shuffled generated input,
  fixed seed).
- `consolidate(cs)`: every candidate is first checked with `Pairs.check`. A candidate stored as
  (B, A), or a self-pair, is an **error**, and all such candidates are reported by input index. It
  is never swapped and never grouped separately (review 01 M4). Then one candidate per canonical
  pair, sorted by (A, B) byte-wise.
- `toEdge(c, window, policy, maxListedWorks, ref, provenance)` rejects a non-canonical candidate, a
  candidate with no dated work, and a candidate whose `firstYear..lastYear` is not inside the window
  (bounds inclusive). The caller builds the candidate from the window's dated works plus the pair's
  undated works. `jointPublicationCount` = number of distinct dated works; `representativeWorkIds` =
  the first `maxListedWorks` in byte order; `workIdsComplete` = whether all are listed; a stable
  pointer `supportingWorksRef` is required when truncated; `excludedUndatedWorkCount` = number of
  undated works. The result is checked with the CoauthorEdge validator before it is returned, so a
  `Right` always validates (tested over generated inputs).

### 4.4 Undated works (review 01 L7; approved 2026-11-21 (G6-0, DP-6))

**Approved 2026-11-21 (G6-0, DP-6):** undated works are excluded from every dated window and their
counts are reported (`docs/agent-runs/phase-06/decision-register.md`; §5.13). The rule text below is
unchanged.

`WorkRecord.year` is optional, so a joint work may have no year. Rule:

1. An undated joint work is **never dropped silently**. It is kept in the pair's
   `CoauthorPairCandidate.undatedWorkIds`, a stored, mergeable aggregate.
2. It is **excluded from every windowed edge**, because no window can be shown to contain it.
   `jointPublicationCount`, `firstCollaborationYear`, `lastCollaborationYear` and
   `representativeWorkIds` count dated works only.
3. The exclusion is **visible**. `CoauthorEdge.excludedUndatedWorkCount` records how many joint works
   of the pair were excluded, and `ResearcherMetrics.excludedUndatedWorkCount` records the same for a
   researcher's windowed metrics.
4. A pair whose joint works are all undated gets **no** windowed edge: `toEdge` returns an error that
   states the count. Its candidate, with the undated work IDs, stays in the stored candidate output.
5. A work that is dated in any input counts as dated: merge removes it from `undatedWorkIds`.

Alternatives the human may prefer (not implemented): assign undated works to a window by a
source-provided date proxy, or reject undated works at ingestion.

### 4.5 Mention-level pair expansion and consolidation (Phase 4; approved 2026-11-08 (G2))

`MentionPairs` is the reference semantics that Hadoop job 6 must reproduce.

- **Expansion** (`MentionPairs.expand(team, provenance)`): a team of n authors gives exactly
  n(n-1)/2 `MentionPairCandidate` records (`pairCount`), one per unordered pair of positions, each
  in canonical mention order (§4) with the positions of `mentionA` and `mentionB`, `teamSize` = n,
  and the team's source work, work ID and year. A team of 0 or 1 gives none. Results are sorted by
  `pairId`. **No pair is dropped**: an oversize team (§8.1) is flagged and counted, and all of its
  pairs are still emitted. An invalid team gives every error, never a partial result.
- **Consolidation** (`merge`, `consolidate`): an `am1:` ID names one position of one source work,
  so pairs are already one per unordered pair per source work record. Records with the same
  `pairId` can only come from reading one source record twice. They must be equal in every field
  except provenance `sourceRecordIds` and `upstreamSnapshots`, which are unioned and sorted (the
  §4.3 provenance merge); any other difference is a conflict error, never a silent choice. The
  merge is commutative, associative and idempotent. Pairs of different works are never merged.
- **Phase 6 mapping** (spark-engineer): map each mention to its researcher, drop self-pairs created
  by identity resolution, then build `PairConsolidation.candidate(researcherOf(mentionA),
  researcherOf(mentionB), workId, year, provenance)` and merge by §4.3. Duplicate works across
  sources (one `w1:` work ID, several `sw1:` records) collapse there through the work-ID union.
  `teamSize` lets Phase 6 filter large teams without re-reading teams.

## 5. Records (schema version 1)

Every record has `schemaVersion: Int` (current 1, supported `{1}`) and a `provenance: Provenance`.

| Record | Schema version | Changes from README fields (README lines 556-636) |
|---|---|---|
| `Provenance` | 1 | S4 fields `sourceType`, `snapshot`, `sourceRecordIds`, `runId`, `schemaVersion` (the carrying record's version); added `upstreamSnapshots: Vector[SnapshotRef]`, `policyVersion: Option[String]` |
| `AuthorMention` | 1 | README has no field list. Fields: `mentionId` (`am1:`), `workId`, `position` (1-based), `rawName`, `normalizedName`, `orcid` (as asserted by the source, normalized; not proof of identity), `sourceAuthorIds: Vector[ExternalId]` (a `dblp-pid` here is either source-supplied, under the source's provenance, or entity-resolution-attached, under `SCHOLARCHAIN` provenance citing `md1:` and `src1:dblp:homepages/<pid>`; the supported bulk DBLP XML supplies none, §3.6), `institutionIds` |
| `WorkRecord` | 1 | All README fields; `source: String` replaced by `source: SourceType` |
| `CanonicalResearcher` | 1 | Fields: `researcherId`, `displayName`, `nameVariants`, `orcid`, `identityAnchor: ExternalId`, `externalIds`, `mentionIds`, `institutionIds`, `policyVersion` |
| `AuthorshipRecord` | 1 | Fields: `authorshipId` (`au1:`), `workId`, `mentionId`, `researcherId`, `position`, `matchDecisionId`, `confidence` |
| `PublicationTeam` | 1 | Fields: `workId`, `year`, `researcherIds` (sorted, distinct), `authorCount` (all positions, resolved or not) |
| `CoauthorPairCandidate` | 1 | Fields: canonical `researcherA`, `researcherB`, `workIds` (dated works, sorted, distinct), `undatedWorkIds` (sorted, distinct, disjoint from `workIds`), `firstYear`, `lastYear` (`Option[Int]`, null exactly when `workIds` is empty). A mergeable partial aggregate (§4.4). |
| `CoauthorEdge` | 1 | All README fields; added `edgeId` (`ce1:`), `windowStartYear`, `windowEndYear`, `policyVersion` (ID inputs), `workIdsComplete`, `supportingWorksRef` (stable pointer), `excludedUndatedWorkCount` (§4.4); `representativeWorkIds` holds supporting work IDs (all of them when `workIdsComplete`) |
| `ResearcherMetrics` | 1 | All README fields; added `policyVersion`, `provenance`, `excludedUndatedWorkCount` (§4.4); the time window is `windowStartYear`/`windowEndYear` |
| `Venue` | 1 | Fields: `venueId`, `name`, `venueType`, `externalIds` |
| `Institution` | 1 | Fields: `institutionId`, `name`, `countryCode` (ISO 3166-1 alpha-2), `externalIds` |
| `Topic` | 1 | Fields: `topicId`, `name`, `parentTopicId`, `externalIds` |
| `MatchDecision` | 1 | README fields plus every "Entity linkage policy" item: `sourceId` (the ScholarChain stable ID of the entity being linked, for example an author mention `am1:`; never a raw source record ID, §3.5), `targetId` (the ScholarChain stable ID of the candidate target, for example a researcher), `features` (features used), `rulesFired`, `modelVersion` (model or prompt version when applicable), `confidence`, `decision`, `reasonCodes`, `decidedAt` (timestamp, ISO-8601 UTC), `runId`; added `decisionId` (`md1:`) |
| `GraphNode` | 1 | Fields: `nodeId` (the entity's stable ID, of the kind its type requires), `nodeType`, `label`, `properties` |
| `GraphEdge` | 1 | README fields; `edgeType: String` replaced by `GraphEdgeType`; added `policyVersion`, `sourceEvidenceIds` (ID inputs) |
| `EvidenceItem` | 1 | README fields; `workId: String` made `Option` (graph-path and metric evidence need not name one work); added `evidenceType` |
| `EvidenceBundle` | 1 | Fields: `bundleId` (`eb1:`), `queryId`, `items` |
| `QueryPlan` | 1 | Fields: `queryId` (`qp1:`), `question`, `steps: Vector[QueryStep(operation, parameters)]`, `researcherIds`, `windowStartYear`, `windowEndYear`, `plannerVersion` |
| `AnswerClaim` | 1 | README fields; `verificationStatus` is the enum; added `queryId`, `ordinal` (ID inputs); Phase 9 (D9-1): `assertions: Vector[ClaimAssertion]` (last field, required on read like every key, §5.17, §9.1) |
| `AnswerResponse` | 1 | Fields: `answerId` (`an1:`), `queryId`, `answerText`, `claims`, `evidenceBundleId`, `verificationStatus`, `uncertainty`, `modelVersion`; Phase 9 (D9-1): `reasonCodes: Vector[AnswerReasonCode]` and `abstained: Boolean`, last, required on read like every key (§5.17, §9.1) |
| `RunManifest` | 1 | Fields: `runId`, `stage`, `codeVersion`, `startedAt`, `inputs: Vector[RunInput(sourceType, snapshot, uri)]` (non-empty), `parentRunIds`, `policyVersions`, `parameters` |

Phase 4 adds the pre-entity-resolution records of §5.3 and `UnsupportedIdentifier` (§5.6), and D1
adds `ExactIdentifierOccurrence`, `PersonRecord`, `SourceWorkTopic` and `SourceMentionAttributes`
(§5.8-§5.11). Phase 6 adds `ResolvedWork` (§5.12), `TimeWindow` (§5.13), `ResearcherMetrics`
schema version 2 (§5.14) and the graph analytics records (§5.15), approved 2026-11-21 (G6-0,
DP-4/DP-6). Phase 9 (D9-1) adds `QueryAuditRecord` (§5.17).

Helper value types (components, not top-level records; covered by their parent's version):
`SnapshotRef(sourceType, snapshot)`, `ExternalId(namespace, id)`, `QueryStep`, `RunInput`; Phase 9:
`ClaimAssertion` and `EligibilityFilter` (in `AnswerClaim`), `ResearcherResolution` and
`ResolutionCandidate` (in `QueryAuditRecord`); D9-2: `RankingRecord` (its own `schemaVersion` 1,
carried in the `text` of a `RANKING` `EvidenceItem`, whose provenance covers it), with `RankingRow`,
`RankingSourceRef` and `RankingExclusion`.

### 5.1 Provenance rules

- Source records: `sourceType` is the S1 source; `snapshot` is the S3a snapshot label;
  `sourceRecordIds` are the IDs of the input records in the normalized form of §2.1.
- Derived records (`sourceType = SCHOLARCHAIN`): `snapshot` is `run-<uuid>`, where `<uuid>` is the
  UUID of the producing run ID `run1:<uuid>` (`RunIds.snapshotLabel`; the derived zone is keyed by
  run; shared contract S3a). `upstreamSnapshots` must list the source snapshots used (non-empty).
  `sourceRecordIds` are the ScholarChain stable IDs of the inputs. A source record used directly
  as an input is cited by its `src1:` reference (§2.1, §3.5), never by its bare record ID.
- Runtime records (`QueryPlan`, `EvidenceBundle`, `AnswerClaim`, `AnswerResponse`) carry provenance
  too: `SCHOLARCHAIN`, the runtime request's run ID as `runId` and its `run-<uuid>` as `snapshot`, the
  batch run they read as `upstreamSnapshots` (`SnapshotRef(SCHOLARCHAIN, run-<batch uuid>)`), and
  `sourceRecordIds` = the
  stable IDs they were built from (researcher IDs for a plan; evidence IDs for a bundle or claim; the
  bundle ID for an answer). They are also traced through `queryId` and evidence IDs.
- A `RunManifest` is a `SCHOLARCHAIN` record whose provenance `runId` equals its own `runId`. Its
  `sourceRecordIds` are the sorted, distinct dataset-snapshot IDs (`ds1:<manifest key>:<snapshot>`)
  of its inputs. These are stable IDs, so the SCHOLARCHAIN rule of §2.1 holds; the input URIs stay in
  `inputs`.
- **Snapshot label (shared contract S3a, amendment A1):** must match `^[A-Za-z0-9][A-Za-z0-9._-]*$`
  (**no `:`**, space or `/`, so it is safe as an S3 key segment and as a Hadoop or Spark partition
  value without escaping; S3 object keys may contain `:`, so excluding it is a ScholarChain
  interoperability convention, not a storage-system prohibition, §6.2) and must not be `unresolved` (any case): a record exists only for a
  retrieved snapshot. Every `SCHOLARCHAIN` snapshot (in provenance, `upstreamSnapshots` and
  `RunInput`) must be exactly `run-<lowercase UUID v4>`. dataset-engineer maps publisher releases to
  labels per S3a: an ISO date; a lower-case slug of a release name; `rolling-<retrieval date>`;
  `api-<retrieval date>`.

### 5.2 Graph edge endpoints

| Edge type | from | to |
|---|---|---|
| `AUTHORED` | researcher | work |
| `RESOLVES_TO` | author mention | researcher |
| `COAUTHORED_WITH` | researcher | researcher (canonical order) |
| `PUBLISHED_IN` | work | venue |
| `AFFILIATED_WITH` | researcher or author mention | institution |
| `HAS_TOPIC` | work or researcher | topic |
| `DERIVED_FROM` | any node ID | dataset snapshot (`ds1:`) |
| `SUPPORTED_BY` | any node ID | any node ID |

`COAUTHORED_WITH` properties must include `jointPublicationCount` (integer >= 1),
`firstCollaborationYear` and `lastCollaborationYear` (integers, first <= last), and either
`supportingWorkIds` (sorted work IDs separated by a single space; IDs never contain whitespace) or
`supportingWorksRef` (stable pointer, an absolute URI). Its `sourceEvidenceIds` must be `ce1:` IDs.
`supportingWorkIds` is parsed and checked under the CoauthorEdge rule (review 01 L6): every entry is a
valid work ID, sorted and distinct, with no empty entries. Listing exactly `jointPublicationCount`
IDs means the list is complete; listing fewer requires `supportingWorksRef`; listing more is an
error.

### 5.3 Pre-entity-resolution records (Phase 4, P4-1; schema version 1; approved 2026-11-08 (G2); the `SourceWorkAttributes` row approved 2026-11-08 (P4-l))

Phase 4 runs before any researcher exists, so these records are keyed on author mentions (`am1:`)
and source work records (`sw1:`). Each is a derived (`SCHOLARCHAIN`) record of the Hadoop run that
wrote it (§5.1): `snapshot` = `run-<uuid>`, `upstreamSnapshots` lists the source snapshots read.
Field sets are pinned in `field-sets.json` (§9). The existing `PublicationTeam`, `AuthorshipRecord`
and `CoauthorPairCandidate` are researcher-level, post-resolution records and are unchanged.

| Record | Key | Fields |
|---|---|---|
| `MentionTeam` (README job 6, team) | `sourceWorkId` | `sourceWorkId` (`sw1:`), `schemaVersion`, `source` (dataset source), `sourceRecordId` (§2.1 normal form), `workId` (`w1:`/`wf1:`), `year` (nullable), `mentionIds` (the `am1:` IDs of positions 1..n, **in position order**), `authorCount` (n; 0 records a retained work without author positions, so there is one team per retained work), `provenance` |
| `MentionAuthorship` (README job 6, author-paper) | `mentionId` | `mentionId` (`am1:`), `schemaVersion`, `sourceWorkId`, `source`, `sourceRecordId`, `workId`, `position` (1-based), `authorCount` (team size, for Phase 6 team-size statistics), `year`, `provenance` |
| `MentionPairCandidate` (README job 6, pairs) | `pairId` | `pairId` (`mp1:`), `schemaVersion`, `mentionA`, `mentionB` (canonical order, §4), `positionA`, `positionB` (positions of `mentionA`/`mentionB`; `positionA` may exceed `positionB`), `teamSize`, `sourceWorkId`, `source`, `sourceRecordId`, `workId`, `year`, `provenance` |
| `MatchCandidate` (README job 5; consumed by Phase 5) | `candidateId` | `candidateId` (`mc1:`), `schemaVersion`, `candidateKind` (§1), `leftId`, `rightId` (canonical order for symmetric kinds), `blockKeys` (sorted, distinct, non-empty, §2.3 syntax), `features` (`Map[String, Double]`, non-empty, finite), `featureSetVersion`, `provenance` |
| `SourceWorkAttributes` (README Phase 4 job 1; **P4-l, approved 2026-11-08 (P4-l)**; §5.7) | `sourceWorkId` | `sourceWorkId` (`sw1:`), `schemaVersion`, `source`, `sourceRecordId` (§2.1 normal form), `workId` (`w1:`/`wf1:`), `recordType`, `links` (ordered), `url`, `venueText`, `crossrefKey`, `publtype`, `sourceModified` (the last five nullable), `provenance`. Unlike the four rows above, it is **source-normalized**: it carries the source's own provenance, like `WorkRecord` (§5.7). |
| `ExactIdentifierOccurrence` (README Phase 4 job 3; **D1 (a) with K1, approved 2026-11-12 (D1)**; §5.8) | `<namespace>:<value> <sourceRecordId> <fieldPath>`, partitioned by `<namespace>:<value>` (§6.1) | `schemaVersion`, `namespace`, `value`, `relation` (`IdentifierRelation`), `source`, `sourceRecordId`, `sourceWorkId` (`sw1:`; null exactly for person records), `position`, `mentionId` (`am1:`; set exactly for `AUTHOR_ID`), `fieldPath`, `provenance`. Source-normalized. |
| `PersonRecord` (ORCID record summaries; **D1 (b), approved 2026-11-12 (D1)**; §5.9) | `sourceRecordId` (the ORCID iD) | `schemaVersion`, `source` (`ORCID` only in v1), `sourceRecordId`, `givenNames`, `familyName` (nullable), `rawName`, `normalizedName`, `employmentOrganizations`, `claimedWorks` (`ClaimedWork(title, year, externalIds, relationships)`), `provenance`. Source-normalized. |
| `SourceWorkTopic` (README Phase 4 job 7 topic files; **D1 (c), approved 2026-11-12 (D1)**; §5.10) | `<sourceWorkId> <fieldPath>` | `sourceWorkId` (`sw1:`), `schemaVersion`, `source`, `sourceRecordId`, `workId`, `fieldPath`, `topicId` (`tp1:`/`tpf1:`, nullable), `label`, `sourceScore` (nullable), `provenance`. Source-normalized. |
| `SourceMentionAttributes` (README Phase 4 job 2; **D1 (g), approved 2026-11-12 (D1)**; §5.11) | `mentionId` | `mentionId` (`am1:`), `schemaVersion`, `source`, `sourceRecordId`, `position`, `workId`, `givenName`, `familyName`, `sourceDisplayName`, `positionLabel` (the last four nullable), `affiliationTexts`, `orcidAuthenticated` (nullable), `provenance`. Source-normalized. |

`MatchCandidate` carries **no decision, score, confidence or threshold** (P4-2): those belong to
entity resolution (Phase 5), which reads candidates and writes `MatchDecision` records. Feature
names and the feature-set vocabulary are owned by the Hadoop stage; the names in the frozen example
(`nameExact`, `titleTokenJaccard`, `yearDistance`, `example-feature-set-1`) are illustrative.

### 5.4 `WorkRecord.abstractTextRef` (Phase 4, P4-5; format approved 2026-11-08 (G2); validator wiring rejected, G2-7b)

`abstractTextRef` holds a **reference to the abstract field of the actual input source record that
the run read**, never the abstract text. It is set only when that input record carries an abstract
and is null otherwise. Form, version `abstract-ref-v1` (`AbstractRefs.render`, `parse`):

```text
<input URI>#abstract-ref-v1;source=<SOURCE wire>;record=<pct(normalized source record ID)>;field=<pct(field path)>
```

- `<input URI>`: absolute, no fragment, no whitespace: the file the run read. It must equal one of
  the run's `RunManifest.inputs` URIs or lie under one of them (`AbstractRefs.inputError`).
- **No dot segments (review A m2).** Neither the input URI nor a run input URI may contain a `.` or
  `..` path segment, also percent-encoded (`%2E`, `%2e`, `.%2E`, `%2E%2E`), or an encoded path
  separator (`%2F`, `%2f`, `%5C`, `%5c`) before any `?` or `#` (`AbstractRefs.dotSegmentError`).
  URIs are never normalized: `file:///in/../etc/x` is rejected and is not under `file:///in`, and
  a run input with such a segment matches nothing.
- `source`: a dataset source (never `SCHOLARCHAIN`); `record`: the §2.1 normal form of the record's
  ID, which locates the record in the input; `field`: the abstract field's path as the source names
  it: the source's field names joined with `.`, no leading `/` (rejected), for example `abstract`
  for Crossref and `abstract_inverted_index` for OpenAlex (review A n3; the same convention as
  `UnsupportedIdentifier.fieldPath`, §5.6).
- `pct`: percent-encoding of the UTF-8 bytes keeping only `A-Z a-z 0-9 - . _ ~`, other bytes as
  upper-case `%XX`. Canonical: a stored value must re-encode to itself.
- `AbstractRefs.recordError(ref, source, sourceRecordId)` checks that the reference names the
  work's own record.

A reference implies nothing beyond the input actually read: **no raw archive is claimed**.
Permission to *use* the abstract follows the source license recorded in the dataset manifest
(Crossref abstracts, for example, may be under publisher or author copyright).

The accepted v1 `WorkRecord` validator is **unchanged** (it checks only that the value is an
absolute URI, §7). The new syntax and record checks are separate functions that producers (Hadoop)
and consumers call. Wiring them into the v1 validator would tighten an accepted rule; the human
**rejected** that on 2026-11-08 (G2-7b, §10.2 item P4-g), so they stay unwired and the accepted v1
`WorkRecord` validator must not be tightened.

### 5.5 Ingest and linked versions of one author mention (R3-N1; approved 2026-11-08 (G2))

One `am1:` ID can name two records: the **ingest version** (under its source's provenance, for
example `DBLP`, written by the Hadoop stage to `curated/author-mentions/source=dblp/…`) and the
**linked version** (under `SCHOLARCHAIN` provenance with the entity-resolution `policyVersion`,
written by entity resolution). Rule:

1. The two are distinguished by provenance `sourceType` (and by layout zone, §6.2), never by
   timestamp.
2. In resolved outputs (Phase 5 onward), the linked version **supersedes** the ingest version. When
   several linked versions exist, the consumer uses the one from the entity-resolution run named in
   its own `RunManifest.parentRunIds`, never "the latest".
3. The ingest version stays the source of record for source fields and is never rewritten.
4. A linked version must equal the ingest version in `mentionId`, `schemaVersion`, `workId`,
   `position`, `rawName`, `normalizedName`, `orcid` and `institutionIds`; it keeps every ingest
   `sourceAuthorIds` entry and may only add (an entity-resolution-attached `dblp-pid`, §3.6); its
   provenance cites the ingest mention. `Validators.linkedMentionErrors(ingest, linked)` checks
   this; the frozen `author-mention.json` passes it against the ingest mention in `work-record.json`.

### 5.6 Unsupported identifiers (Phase 4, P4-3; schema version 1; approved 2026-11-08 (G2))

`UnsupportedIdentifier` preserves an external identifier that a record of a selected source carries
but that core cannot accept as an `ExternalId`. It is written by Hadoop job 1 (DBLP extraction),
job 2 (external source normalization) and job 3 (identifier extraction) (README job numbering) to
`curated/unsupported-identifiers/…` (§6.2, source-normalized), next to the records they keep. It is
**not a reject**: the carrying record is still normalized and written; only the identifier is set
aside, labelled, and counted.

- **Job 1 (DBLP, human decision on review R1 MINOR-4, 2026-11-08; R2-MINOR-1).** An `@orcid` on a
  DBLP `author` that core's ORCID rule (§2) rejects is set aside as one `UnsupportedIdentifier`:
  `source` `DBLP`, `sourceRecordId` the DBLP record key, `fieldPath` `author[i].orcid` (`i` 0-based
  among the record's `author` elements), `rawNamespace` `orcid`, `rawValue` the attribute value as
  read, `reason` `INVALID_FOR_NAMESPACE`, `coreNamespace` `orcid`, and the work's own DBLP
  provenance. The publication is kept and that `AuthorMention.orcid` is null. The record is written
  only when the publication is kept; a rejected publication writes none. A blank `@orcid` is not
  an identifier (`rawValue` must be non-blank): Hadoop leaves it out and reports it as a
  hadoop-owned field diagnostic, not as an `UnsupportedIdentifier` (`modules/hadoop/HADOOP.md`).

| Field | Meaning |
|---|---|
| `schemaVersion` | 1 |
| `source` | dataset source of the carrying record (never `SCHOLARCHAIN`) |
| `sourceRecordId` | the carrying record's ID in the §2.1 normal form (so `SEMANTIC_SCHOLAR` and `OPENCITATIONS` records cannot appear: they have no normal form) |
| `fieldPath` | where the value sits: the source's field names joined with `.`, a 0-based `[i]` per array element (`ids.mag`, `alternative-id[1]`, `external-ids.external-id[2].external-id-value`); locates exactly one value; no whitespace, no control character, no leading `/`. A segment taken from a source key is encoded with `path-segment-v1` (below) |
| `rawNamespace` | the namespace label exactly as the source gives it (`mag`, `other-id`, `pmc`, `CorpusId`); when the source gives none, the name of the field that holds the value (`alternative-id`); non-blank |
| `rawValue` | the value exactly as read, never normalized (a JSON number as its JSON text); non-blank |
| `reason` | `UNSUPPORTED_NAMESPACE`: the label maps to no §2 namespace. `INVALID_FOR_NAMESPACE`: the label maps to a §2 namespace but the value fails its rule |
| `coreNamespace` | for `INVALID_FOR_NAMESPACE` the §2 namespace key; null for `UNSUPPORTED_NAMESPACE` |
| `provenance` | the source's own provenance (like `WorkRecord`): `sourceType` = `source`, `sourceRecordIds` contains `sourceRecordId` |

Rules:

- **Opaque.** The value is never normalized, never an input of any stable ID, never a block key,
  match key or `MatchCandidate` feature, and never resolved against an external service. The record
  has **no stable ID** and no ID formula is proposed.
- **File key** (`RecordKeys.unsupportedIdentifier`): `<sourceRecordId> <fieldPath>` (one space;
  neither part has whitespace). It is unique within one source snapshot because the field path
  locates one value. It orders lines (§6.1) and is not a match key; the raw value is not in it.
- **No diversion of supported identifiers.** `UNSUPPORTED_NAMESPACE` is rejected when the label,
  stripped and lower-cased (`Locale.ROOT`), is a §2 namespace key (for example `DOI`), and
  `INVALID_FOR_NAMESPACE` is rejected when the raw value does normalize under `coreNamespace`.
  Which source labels map to which namespace is defined by the Hadoop stage per source.
- **Semantic Scholar** values (`CorpusId:…`, 40-hex paper IDs, `externalIds.CorpusId`) are reported
  as `UNSUPPORTED_NAMESPACE` with their raw label; core does not recognise them (§2.1 note, §10.2
  P4-k).
- **Path segments, `path-segment-v1` (R7-MINOR-4; approved 2026-11-12 (D1)).** When a JSON member
  name (a source key, for example the key of OpenAlex `ids`, Crossref `relation`, or a backstop
  field) becomes a `fieldPath` segment, each whitespace character (Java `Character.isWhitespace` or
  `Character.isSpaceChar`), ISO control character, `%`, `.`, `[` and `]` in it is replaced by `%XX`
  for each of its UTF-8 bytes (upper-case hex); every other character is kept. So the key `pm id`
  gives the segment `pm%20id` (`ids.pm%20id`) and the key `a.b` gives `a%2Eb`. The encoding is
  injective and leaves no whitespace in a field path, so file keys stay unique; decoding replaces
  each `%XX` sequence by its byte. Field names defined by the source's schema and the `[i]` indices
  are written as they are. The producer is the Hadoop stage (`modules/hadoop/HADOOP.md`, "Path
  segments `path-segment-v1`"); this convention applies to every `fieldPath`, that is, of the
  record types that have one: §5.6, §5.8 and §5.10 (`PersonRecord`, §5.9, and
  `SourceMentionAttributes`, §5.11, have no `fieldPath`).
  This is text only: no validator changed. The `UnsupportedIdentifier` validator still rejects Java
  whitespace and ISO control characters (it does not check `isSpaceChar`, which the encoding
  covers); the D1 validators reject both (§7.1).

Frozen example: `unsupported-identifier.json` (a synthetic `CorpusId:999999999001` in a Crossref
`alternative-id`). Negative: `negative/unsupported-identifier-supported-namespace.json` (label
`DOI` reported as unsupported).

### 5.7 Source work attributes (Phase 4, P4-l; schema version 1; approved 2026-11-08 (P4-l))

`SourceWorkAttributes` carries the source fields of one work record that no other core record
holds. For DBLP these are the fields Hadoop job 1 parses and could not store
(`modules/hadoop/HADOOP.md`, job 1; README Phase 4 job 1): the `ee` links beyond the first DOI and
arXiv ID, `url`, the record type, `journal`/`booktitle` text, `crossref`, `publtype` and `mdate`.
It is a pre-entity-resolution, **source-normalized** record: one per source work record, written
next to the source's `WorkRecord` (layout record type `source-work-attributes`, §6.2). Hadoop's use
of it is a later hadoop-engineer task.

| Field | Meaning |
|---|---|
| `sourceWorkId` | key: the `sw1:` ID of (`source`, `sourceRecordId`) (§3.5, approved G2-1); recomputed by validation. **No new stable-ID formula** |
| `schemaVersion` | 1 |
| `source` | dataset source of the record (never `SCHOLARCHAIN`) |
| `sourceRecordId` | the record's ID in the §2.1 normal form of `source` (the `WorkRecord.sourceRecordId` of the same record) |
| `workId` | the work ID (`w1:`/`wf1:`) of the source's `WorkRecord` for the same record |
| `recordType` | the source's own record type, as a string, not an enum (DBLP: the record element, for example `article`, `inproceedings`) |
| `links` | every electronic-edition link in document order (DBLP: each `ee`), trimmed and otherwise unmodified; duplicates kept; may be empty. It includes the links whose DOI or arXiv ID the `WorkRecord` already holds, so no link is lost. A list of strings: no link-kind rule is defined, because classifying links (DOI, arXiv, publisher) would be a new interpretation rule |
| `url` | the source's own location of the record (DBLP: `url`, which may be a relative path), as given; null when absent |
| `venueText` | the venue name text as given (DBLP: `journal`, or `booktitle` when there is no `journal`); null when absent. Never a venue ID |
| `crossrefKey` | the record this one is part of (DBLP: `crossref`): in its §2.1 DBLP normal form when it is a DBLP key, otherwise as given; null when absent. Not a stable ID and not a match key |
| `publtype` | the source's publication subtype (DBLP: `@publtype`), as given; null when absent |
| `sourceModified` | the source's last-modified date of the record (DBLP: `@mdate`), ISO-8601 `YYYY-MM-DD`; null when absent |
| `provenance` | the source's own provenance (like `WorkRecord`): `sourceType` = `source`, `sourceRecordIds` contains `sourceRecordId` |

Rules:

- **No identity rule.** The record introduces no stable-ID formula and changes none. `venueText`
  is never turned into a venue ID: no rule derives `vn1:dblp:<venue key>` (a new identity rule,
  left for a separate human decision), and `WorkRecord.venueId` stays null for DBLP. `crossrefKey`
  is not resolved to a work.
- **No copyrighted text.** The record has no abstract field and no other free-text field beyond
  the venue name. Abstracts are only referenced (`WorkRecord.abstractTextRef`, §5.4).
- **Out of scope.** DBLP `www`/`homepages` person records are not works and get no record here
  (deferred X2, §10.1). Semantic Scholar is not covered (§10.2 P4-k).
- **File key** (`RecordKeys.sourceWorkAttributes`): `sourceWorkId`, unique in one source snapshot.
- **Source-generic.** Field meanings are given for DBLP, the one source that supplies them now;
  another source fills the fields that have a meaning for it and leaves the others null. No field
  is added that no current source supplies.

Frozen example: `source-work-attributes.json` (the synthetic DBLP sample work
`conf/example/CarberryS24`; links, url, venue text, crossref key and date are invented
placeholders). Negatives: `negative/source-work-attributes-wrong-source-work-id.json`,
`negative/source-work-attributes-link-with-whitespace.json`,
`negative/source-work-attributes-empty-record-type.json`.

### 5.8 Exact identifier occurrences (Phase 4, D1 (a) with K1; schema version 1; approved 2026-11-12 (D1))

`ExactIdentifierOccurrence` is one line per occurrence of a supported identifier (§2) in one source
record (README Phase 4 job 3). Entity resolution groups the exact keys (DOI, arXiv, ORCID, OpenAlex,
DBLP) across sources from it; the Hadoop stage decides nothing. Layout record type
`exact-identifiers` (§6.2), source-normalized.

| Field | Meaning |
|---|---|
| `schemaVersion` | 1 |
| `namespace` | a §2 namespace key (`doi`, `arxiv`, `dblp`, `dblp-pid`, `openalex`, `orcid`) |
| `value` | the identifier in its §2 normal form: `normalize(namespace, value) == value` |
| `relation` | `IdentifierRelation` (§1) |
| `source`, `sourceRecordId` | dataset source of the carrying record (never `SCHOLARCHAIN`) and its §2.1 normal form |
| `sourceWorkId` | the `sw1:` ID of (`source`, `sourceRecordId`), recomputed; **null exactly for person records** (v1: `ORCID`, §5.9) |
| `position`, `mentionId` | 1-based author position and the `am1:` ID of (`source`, `sourceRecordId`, `position`), recomputed; **set exactly for `AUTHOR_ID`**, null otherwise |
| `fieldPath` | where the value sits (§5.6 convention, segments in `path-segment-v1`) |
| `provenance` | the source's own provenance: `sourceType` = `source`, `sourceRecordIds` contains `sourceRecordId` |

Relations:

- `RECORD_ID`: the record's own ID. `value` equals `sourceRecordId`, and `namespace` is the
  namespace of the source's §2.1 form (`DBLP` `dblp`, `OPENALEX` `openalex`, `CROSSREF` `doi`,
  `ORCID` `orcid`, `ARXIV` `arxiv`).
- `WORK_ID`: another ID of the carrying work (for example a DBLP `ee` DOI or an OpenAlex
  `ids.doi`). Work records only.
- `RELATED_WORK_ID`: the ID of a different, related work. Crossref `relation` entries and ORCID
  non-`self` relationships are `RELATED_WORK_ID`, never `WorkRecord.arxivId` (gap h).
- `AUTHOR_ID`: an author ID at one author position of the carrying work; namespaces `orcid`,
  `openalex` (entity letter `A`) and `dblp-pid` only. Work records only.
- `CLAIMED_WORK_ID`: a work ID that a person record claims (ORCID works with relationship `self`);
  person-record sources only.
- `WORK_ID`, `RELATED_WORK_ID` and `CLAIMED_WORK_ID` allow `doi`, `arxiv`, `dblp` and `openalex`
  (entity letter `W`) only.

Rules:

- **K1: no per-key group or conflict record.** The record has no score, verdict, conflict or group
  field, and core defines no group record type. The Hadoop stage reports duplicate and conflicting
  keys as counters and a hadoop-owned `reports/` file for humans; entity resolution groups
  occurrences by (`namespace`, `value`) and decides conflicts (P4-2).
- **No stable-ID formula.** `sourceWorkId` and `mentionId` are the approved `sw1:` and `am1:` IDs.
- **Out of scope.** DBLP `www`/`homepages` person records are not person records in v1 (deferred
  X2, §10.1; `PersonRecordSources` is {`ORCID`}), so they produce no `exact-identifiers` occurrence
  in v1, as they produce no `SourceWorkAttributes` (§5.7).
- **File key** (`RecordKeys.exactIdentifier`): `<namespace>:<value> <sourceRecordId> <fieldPath>`
  (single spaces; no part contains whitespace). The field path locates one value of one record, so
  the key is unique in one source snapshot. **Partition key** (`RecordKeys.exactIdentifierPartition`,
  and `exactIdentifierPartitionOfKey` for a rendered key): `<namespace>:<value>` (§6.1). It is a
  grouping key only, never a stable ID and never a match decision.

Frozen example: `exact-identifier-occurrence.json` (the ORCID iD at `author[0].orcid` of the
synthetic DBLP sample work, `AUTHOR_ID`, position 1). Negatives:
`negative/exact-identifier-occurrence-author-id-wrong-namespace.json`,
`negative/exact-identifier-occurrence-claimed-on-work-source.json`,
`negative/exact-identifier-occurrence-non-normalized-value.json`,
`negative/exact-identifier-occurrence-record-id-mismatch.json`,
`negative/exact-identifier-occurrence-person-with-source-work-id.json`,
`negative/exact-identifier-occurrence-position-without-author-id.json`.

### 5.9 Person records (Phase 4, D1 (b); schema version 1; approved 2026-11-12 (D1))

`PersonRecord` is the summary of one ORCID record. v1 accepts **`source = ORCID` only**; DBLP
person records (`www`/`homepages`) stay deferred (X2, §10.1). Layout record type `person-records`
(§6.2), source-normalized.

| Field | Meaning |
|---|---|
| `schemaVersion` | 1 |
| `source` | `ORCID` |
| `sourceRecordId` | the ORCID iD in its §2.1 normal form (valid check character); the file key (`RecordKeys.personRecord`) |
| `givenNames`, `familyName` | as the source gives them; null when absent; non-blank when present |
| `rawName` | the display name the Hadoop stage composes from the two (its documented composition); non-blank |
| `normalizedName` | `name-norm-v1` of `rawName` (§2.2); recomputed by validation |
| `employmentOrganizations` | employer organization names, document order; organization IDs (ROR, Ringgold, GRID) go to `UnsupportedIdentifier` (§5.6) |
| `claimedWorks` | `ClaimedWork(title, year, externalIds, relationships)`, document order |
| `provenance` | the source's own provenance, citing the iD |

`ClaimedWork`: `title` (nullable, non-blank when present), `year` (nullable, 1000..9999),
`externalIds` (`ExternalId`s in any §2 namespace and in its §2 normal form, as D1 states;
document order; identifiers without a supported namespace go to `UnsupportedIdentifier`),
`relationships` (the ORCID `external-id-relationship` of each external ID, verbatim, for example
`self`, `part-of`, `version-of`; `relationships(i)` belongs to `externalIds(i)`, so both have the
same length; each a token without whitespace). An external ID in a work namespace (`doi`, `arxiv`,
`dblp`, `openalex` with entity letter `W`) is also emitted as an exact identifier occurrence
(§5.8): `CLAIMED_WORK_ID` for `self`, `RELATED_WORK_ID` otherwise. **A claimed ID in any other
namespace** (`orcid`, `dblp-pid`, `openalex` with an entity letter other than `W`) **is carried
on the `PersonRecord` only and never becomes an occurrence**: the §5.8 occurrence rule is unchanged
and allows only work namespaces for `CLAIMED_WORK_ID` and `RELATED_WORK_ID` (CD2, R11-MINOR-1).

Rules:

- **No stable-ID formula.** The key is the iD itself. **F1 (`src1:orcid:<iD>`) is deferred**: `src1:`
  still accepts `dblp` only, and `MatchCandidateKind` is unchanged. Exact ORCID matching works
  through §5.8.
- **Personal data.** The record carries names and employer names only. It has no biography, email,
  address, keyword or other free-text field. Committed samples are synthetic
  (`datasets/schemas/orcid.md`); the frozen example uses ORCID's documented example iD for the
  fictional researcher Josiah Carberry and an invented employer.
- An ORCID record whose name is not public has no `rawName`, so it cannot be written as a
  `PersonRecord` (`rawName` is required); how the Hadoop stage reports it is hadoop-owned.

Frozen example: `person-record.json`. Negatives: `negative/person-record-non-orcid-source.json`,
`negative/person-record-wrong-normalized-name.json`, `negative/person-record-relationship-count.json`.

### 5.10 Work-topic links (Phase 4, D1 (c); schema version 1; approved 2026-11-12 (D1))

`SourceWorkTopic` is one topic link of one source work record: OpenAlex `topics[]` and
`primary_topic`, Crossref `subject[]`. It gives Spark the README "topic" files (README Phase 4 job
7). Layout record type `work-topics` (§6.2), source-normalized.

| Field | Meaning |
|---|---|
| `sourceWorkId` | the `sw1:` ID of (`source`, `sourceRecordId`), recomputed |
| `schemaVersion` | 1 |
| `source`, `sourceRecordId`, `workId` | as §5.7 (`workId` `w1:`/`wf1:`) |
| `fieldPath` | where the link sits (§5.6 convention), for example `topics[2]`, `primary_topic`, `subject[0]` |
| `topicId` | `tp1:` or `tpf1:`; null when the source gives a label without a topic ID (Crossref `subject`) |
| `label` | the source's topic label; always required, non-blank |
| `sourceScore` | the source's own relevance value (OpenAlex `score`), finite; null when absent. **Not a ScholarChain score**: no threshold or decision is derived from it in core |
| `provenance` | the source's own provenance, citing the record |

File key (`RecordKeys.sourceWorkTopic`): `<sourceWorkId> <fieldPath>` (one space). No stable-ID
formula. Frozen example: `source-work-topic.json` (the synthetic OpenAlex work `W1000000001`, topic
`T10001`; label and score invented). Negatives: `negative/source-work-topic-wrong-source-work-id.json`,
`negative/source-work-topic-blank-label.json`, `negative/source-work-topic-topic-id-not-topic.json`.

### 5.11 Source mention attributes (Phase 4, D1 (g); schema version 1; approved 2026-11-12 (D1))

`SourceMentionAttributes` carries the source fields of one author position that `AuthorMention`
does not hold (mirrors P4-l, §5.7; README Phase 4 job 2: "preserve author identifiers,
affiliations"). Layout record type `source-mention-attributes` (§6.2), source-normalized.

| Field | Meaning |
|---|---|
| `mentionId` | the `am1:` ID of (`source`, `sourceRecordId`, `position`), recomputed; the file key (`RecordKeys.sourceMentionAttributes`) |
| `schemaVersion` | 1 |
| `source`, `sourceRecordId`, `workId` | as §5.7 |
| `position` | 1-based author position (>= 1) |
| `givenName`, `familyName` | the source's name split; null when absent |
| `sourceDisplayName` | a second display name the source gives (OpenAlex `author.display_name` beside `raw_author_name`); null when absent |
| `positionLabel` | the source's position label, verbatim (OpenAlex `author_position`, Crossref `sequence`); null when absent |
| `affiliationTexts` | affiliation strings without an ID, source order (duplicates kept); may be empty |
| `orcidAuthenticated` | Crossref `authenticated-orcid`; null when absent |
| `provenance` | the source's own provenance, citing the work record |

No stable-ID formula. Optional text fields are non-blank when present. Frozen example:
`source-mention-attributes.json` (the first author of the synthetic Crossref work
`10.5555/12345678`; affiliation text invented). Negatives:
`negative/source-mention-attributes-wrong-mention-id.json`,
`negative/source-mention-attributes-blank-affiliation.json`,
`negative/source-mention-attributes-position-zero.json`.

### 5.12 Resolved works (`ResolvedWork` v1; Phase 6, D4-6; approved 2026-11-21 (G6-0, DP-4/DP-6))

The entity-resolution record `er-resolved-works-v1` (`modules/entity-resolution/ER.md` §13.2) is
promoted into core **with the same wire format and meaning** (`model/GraphRecords.scala`). A line
written by the entity-resolution runner parses with the core codec and re-encodes to the same
canonical bytes (tested on a hand-written line). One record per source work (`sw1:`); record key
`sourceWorkId`.

| Field | Meaning |
|---|---|
| `sourceWorkId` | the `sw1:` of the source work |
| `schemaVersion` | 1 |
| `recordWorkId` | the `workId` (`w1:` or `wf1:`) of that source's `WorkRecord`, as written by Hadoop |
| `resolvedWorkId` | the representative work ID of the work cluster (`w1:` precedence doi > arxiv > dblp > openalex, then `wf1:`, ties by the smallest ID byte-wise) |
| `clusterSourceWorkIds` | every `sw1:` of the cluster, sorted (byte-wise UTF-8), distinct, containing `sourceWorkId` |
| `matchDecisionIds` | the `md1:` of every ACCEPTED work decision with both sides in the cluster, sorted, distinct; empty for a singleton |
| `policyVersion` | exactly `er-resolved-works-v1` (`ResolvedWork.PolicyVersion`) |
| `runId` | the entity-resolution run (`run1:`) |

It has no `provenance` field (unchanged from the entity-resolution record): `runId` and
`policyVersion` locate the producing run, and `matchDecisionIds` the evidence. The validator (§7.2)
is equivalent to the schema checks of `scholarchain.er.resolve.ResolvedWorks.errors`, with full ID
syntax checks where the entity-resolution code checks only prefixes.

#### 5.12.1 Year of a resolved work (`ResolvedWorkYear`; Phase 6, orchestrator ruling O3 F4, 2026-11-21)

A resolved work can have several member source works whose records carry different years. Every
Phase 6 job uses this one rule (`ResolvedWorkYear.of`, `model/ResolvedWorkYear.scala`, pure), so
every job places a resolved work in the same windows (§5.13).

- **Inputs:** the `ResolvedWork` (§5.12) and a map from source work ID (`sw1:`) to
  `MemberWorkYear(recordWorkId, year: Option[Int])`, where `year` is the `MentionTeam` or
  `WorkRecord` year of that source work. Only members listed in `clusterSourceWorkIds` count; a
  member missing from the map counts as undated.
- **Year:**
  1. among the members whose `recordWorkId` equals the `resolvedWorkId` (the representatives),
     the smallest dated year;
  2. if none of them is dated, the smallest dated year among all members;
  3. otherwise the resolved work is undated (§4.4: excluded from every window and counted).
- **Disagreement:** when the members' dated years are not all equal, `disagreement` is true. It is
  a counted diagnostic, recorded as an `IntegrityViolation` with code
  `RESOLVED_WORK_YEAR_DISAGREEMENT` (§5.15), and never fails a run.
- **Year dependency (review R-C1C2-2 finding 5; work order C1C2R2).** The rule relies on upstream
  validation of four-digit years (1000..9999, §7: the core validators of `MentionTeam` and
  `WorkRecord` reject any other year). As a guard, a member year outside 1000..9999 is ignored
  (that member counts as undated) and `ResolvedYear.invalidYearIgnored` is set
  (`ResolvedWorkYear.isValidYear`). This flag is a counted diagnostic like `disagreement` and never
  fails a run; it defaults to false, so the return type stays `ResolvedYear` and existing
  two-argument constructions are unchanged. Ignored years do not take part in `disagreement`.

### 5.13 Time windows (`TimeWindow`; Phase 6, D6-4; approved 2026-11-21 (G6-0, DP-4/DP-6))

`TimeWindow(label, startYear, endYear)` (`model/TimeWindow.scala`): both years inclusive, four-digit
(1000..9999), `startYear <= endYear`, and `label` is exactly `w<startYear>-<endYear>` (for example
`w2016-2020`). The label `all` is reserved for tables that are not windowed; it is never a window.

D6-4 defaults (`TimeWindow.defaults(minYear, maxYear)`), where `minYear` and `maxYear` are the outer
bounds of the **dated** works of the input, recorded in the Phase 6 run manifest:

- comparison windows `w<minYear>-2015`, `w2016-2020`, `w2021-<maxYear>` (on the sample data
  `w1985-2015`, `w2016-2020`, `w2021-2026`);
- the headline window `w<minYear>-<maxYear>`;
- the optional query window `w2015-<maxYear>` (absent when 2015 > `maxYear`).
- A comparison window that would be inverted (start > end) or empty (no year inside
  `minYear..maxYear`) is omitted and reported (`WindowPlan.omitted`, with the reason), never
  stretched or renamed.
- **Undated works (§4.4, approved 2026-11-21):** excluded from every window and counted
  (`excludedUndatedWorkCount` on edges and metrics; `UNDATED_WORK_EXCLUDED` integrity records).
- Community IDs are never compared across windows; temporal comparisons use the researcher measures
  of `TemporalChange` (§5.15) and the membership measures of `TemporalMembershipChange` (§5.15:
  component size, community size, the Jaccard overlap of the researcher's community member sets,
  and communities connected). Only member sets, sizes and counts are compared, never community IDs.

### 5.14 Researcher metrics, schema version 2 (`ResearcherMetricsV2`; Phase 6, D6-1, D6-2, D6-3; approved 2026-11-21 (G6-0, DP-4/DP-6))

A new schema version under §9.1: a new record type `ResearcherMetricsV2` (`schemaVersion` 2,
provenance `schemaVersion` 2), a frozen example in its own directory
(`src/test/resources/contracts/v2/researcher-metrics.json`) with its own `field-sets.json`, and a
reader that dispatches on `schemaVersion` (`json/ResearcherMetricsReader.scala`: 1 gives the v1
record with the unchanged v1 codec and validator, 2 gives v2; any other version is an error). The
v1 record, its codec, frozen example and field set are unchanged.

v2 = every v1 field plus:

| Field | Meaning |
|---|---|
| `windowLabel` | the label of `windowStartYear`..`windowEndYear` (§5.13) |
| `maxTeamWorkIds` | the works attaining M_r, sorted, distinct, non-empty, at most 20 (`ResearcherMetricsV2.MaxListedWorks`) |
| `maxTeamWorkIdsComplete` | true when `maxTeamWorkIds` lists every work attaining M_r |
| `maxTeamWorksRef` | `Option[String]`, an absolute URI to the full list; required when not complete |
| `ambiguousCoauthorLinks` | `Long`, the D6-3 count below |
| `bridgeMeasure` | `Option[BridgeMeasure]`: the measure `bridgeScore` holds; set exactly when `bridgeScore` is set |
| `identityStatus` | `IdentityStatus` of the researcher (§5.15) |

**Metric definitions (D6-2).** For a window w = [s, e] and a researcher r, works(r, w) = the dated
resolved works with a year in w on which r has an authorship.

(The year of a resolved work, and whether it is dated, is decided by the §5.12.1 rule
`ResolvedWorkYear`; this note references that rule and does not change the D6-2 text.)

- `teamSize(work)` = the maximum `authorCount` over the work's source records
  (`MentionAuthorship.authorCount`): author positions, resolved or not.
- N_r = the researchers joined to r by a `COAUTHORED_WITH` edge of window w. Edges come only from
  Hadoop mention pairs inside one source record, mapped to researchers through authorships, with
  self-pairs dropped and aggregated per `PairConsolidation` (§4.3, §4.5).
- P_r = |works(r, w)| (`publicationCount`).
- C_r = |N_r| (`distinctCoauthorCount`).
- T_r = Σ over works(r, w) of (teamSize − 1) (`totalCoauthorOccurrences`).
- A_r = T_r / P_r (`averageCoauthorsPerPaper`).
- M_r = max over works(r, w) of (teamSize − 1) (`maximumCoauthorsOnOnePaper`), with
  `maxTeamWorkIds` = the works attaining it.
- W_r = Σ over x in N_r of jointPublicationCount(r, x, w) (`weightedDegree`).
- `excludedUndatedWorkCount` = r's undated works.

The measures are kept separate: none is derived from another except A_r.

**Duplicated author slots (D6-3).**

- A slot is (resolved work, author position). For researcher r and work k, take r's coauthor links
  on k, group the partners by the slots they hold on k, and count (group size − 1) for every group
  larger than 1.
- `ambiguousCoauthorLinks(r, w)` = the sum over works(r, w).
- Each `COAUTHORED_WITH` edge also carries `ambiguousWorkCount`: its works on which either side's
  partner slot is shared (a property of the graph edge record, §5.16; `CoauthorEdge` v1 is
  unchanged).
- Nothing is merged or dropped: Phase 5 identities and the Hadoop-derived edges are kept. Each
  duplicated slot gives one `IntegrityViolation` with code `DUPLICATE_SLOT_SPLIT_IDENTITY`.

**Limits of the D6-3 slot (ruling O3 F8; the approved definition above is unchanged).**

- A slot is keyed by author position on the resolved work. When the member source records order
  their authors differently, one position can name different people in different sources, so the
  count can flag different people (or miss a real split identity).
- A partner who holds several positions on one work counts once per group it falls in.
- So that the evidence can be read, a `DUPLICATE_SLOT_SPLIT_IDENTITY` violation lists in
  `entityIds` the researcher IDs and the author mention IDs (`am1:`) involved (at least two of
  each, nothing else), and its `detail` names the source records (`sw1:`) and their `authorCount`.
  **What the validator checks (§5.15; work order C1C2R2):** `entityIds` holds only researcher IDs
  (`r1:`, `sr1:`) and `am1:` IDs, at least two of each; and `detail` contains at least one `sw1:`
  token (`sw1:` followed by 64 lowercase hex characters, not inside a longer word, and a valid
  source work ID) and the substring `authorCount`. The check is textual: it does not verify that
  the named `sw1:` IDs are the records holding the slot, that every such record is named, or that
  each has its own `authorCount`; the writer is responsible for that.

**Hard validator rules (v2):** P_r >= 1; C_r <= W_r; T_r >= 0; M_r >= 0; M_r <= T_r; A_r = T_r /
P_r (relative tolerance 1e-9, `GraphValidators.RelativeTolerance`); A_r <= M_r; `componentId` and
`communityId` (when set) are researcher IDs (`r1:` or `sr1:`); `maxTeamWorkIds` non-empty, valid
work IDs, sorted, distinct, at most 20; `maxTeamWorksRef` required when not complete; `windowLabel`
matches the window years; coreness >= 0 when present; `ambiguousCoauthorLinks` >= 0;
`bridgeScore` and `bridgeMeasure` both set or both null; plus the v1 field rules (non-negative
counts, finite doubles, window, policy version, provenance with schema version 2). M_r <= T_r
follows from the D6-2 definitions: every term teamSize − 1 is at least 0, so the largest term is at
most the sum (restored after review R-C1C2, ruling O3 F5). The v1 rule `distinctCoauthorCount <=
totalCoauthorOccurrences` is **not** a v2 rule (C_r can exceed T_r when slots are duplicated).

**Not a validator rule:** `W_r - ambiguousCoauthorLinks <= T_r` is a counted diagnostic (D6-2):
`GraphValidators.positionalBoundHolds`; a breach is counted, reported and recorded as an
`IntegrityViolation` with code `WEIGHTED_DEGREE_EXCEEDS_POSITIONAL`, and never fails a run.

### 5.15 Graph analytics records (Phase 6, D6-1; schema version 1; approved 2026-11-21 (G6-0, DP-4/DP-6))

Every record below (`model/GraphRecords.scala`) has `schemaVersion` (1), `policyVersion` and a
`SCHOLARCHAIN` `provenance` (§5.1), a validator (§7.2), a frozen example and a `field-sets.json`
entry. Window labels are §5.13 labels; `IntegrityViolation` also accepts `all`.

| Record | Fields (besides `schemaVersion`, `policyVersion`, `provenance`) | Rules |
|---|---|---|
| `ComponentMembership` | `researcherId`, `windowLabel`, `componentId`, `componentSize: Long`, `isLargest` | `componentId` = the smallest member researcher ID, byte-wise (so never above `researcherId`); size >= 1; a singleton is named by its member |
| `ComponentSummary` | `windowLabel`, `researchers`, `components`, `largestComponentSize`, `largestComponentFraction: Double`, `singletons` | counts >= 0; components <= researchers, 0 exactly when researchers is 0; largest in 1..researchers; singletons <= components; fraction = largest / researchers (0 when empty) |
| `CommunityMembership` | `researcherId`, `windowLabel`, `communityId`, `communitySize: Long`, `algorithm`, `iterations: Int`, `converged` | A community is one connected part of a final-label group (method `lpa-weighted-sync-selfvote-v1`, ruling O12); `communityId` = the smallest member researcher ID of the community, byte-wise (so never above `researcherId`); size >= 1; a community of one is named by its member; iterations >= 0 |
| `CrossCommunityEdge` | `windowLabel`, `communityA`, `communityB`, `jointPublicationCount: Long` | no ID of its own: the record key is (`windowLabel`, `communityA`, `communityB`, `policyVersion`); communityA < communityB (§4, never swapped); both are researcher IDs (community labels); count >= 1. It is not a `COAUTHORED_WITH` edge and is never path or claim evidence |
| `BridgeMetric` | `researcherId`, `windowLabel`, `measure: BridgeMeasure`, `value: Double`, `parameters: Map[String,String]`, `definitionRef` | value finite, >= 0; the two count measures are whole numbers; the participation coefficient lies in [0, 1] |
| `Coreness` | `researcherId`, `windowLabel`, `coreness: Int`, `algorithm` | coreness >= 0 |
| `PathEvidence` | `pathId` (`pe1:`), `windowLabel`, `sourceResearcherId`, `targetResearcherId`, `status: PathStatus`, `hops: Option[Int]`, `researcherIds`, `edgeIds` (`ge1:` only, one per hop), `shortestPathCount: Option[Long]`, `maxHops: Int`, `tieBreak` | per status, below; `pathId` recomputed (with `maxHops`); maxHops >= 1; edge IDs are `ge1:` graph edge IDs (a `ce1:` ID is rejected) |
| `PathLengthEstimate` | `windowLabel`, `componentId`, `componentSize`, `sampledSources`, `seed: Long`, `maxHops`, `averagePathLength: Option[Double]`, `effectiveDiameter90: Option[Double]`, `hopHistogram: Vector[HopCount(hops, pairs)]`, `truncated: Boolean` | histogram sorted by hops, distinct, hops in 1..maxHops, pairs >= 1; `averagePathLength` = the histogram mean; both doubles null for an empty histogram; sampledSources in 0..componentSize; diameter <= maxHops. The histogram is a sorted vector, not a map (§6: non-string map keys) |
| `TemporalChange` | `researcherId`, `fromWindow`, `toWindow`, `metric: CollaborationMetric`, `fromValue`, `toValue`, `delta` (all `Option[Double]`), `comparabilityNote` | windows differ; metric is a researcher measure (`COMPONENT_ID`, `COMMUNITY_ID`, `SHORTEST_PATH_LENGTH`, `JOINT_PUBLICATION_COUNT` rejected); delta = to − from when both are set, else null |
| `TemporalMembershipChange` (DR6-1 option A, approved 2026-11-21) | `researcherId`, `fromWindow`, `toWindow`, `measure: TemporalMembershipMeasure`, `fromValue`, `toValue`, `delta`, `overlap` (all `Option[Double]`), `comparabilityNote` | semantics and rules below |
| `SemanticSummary` | `summaryId` (`ss1:`), `windowLabel`, `subjectType: SummarySubjectType`, `subjectId`, `text`, `textRef: Option[String]`, `evidenceIds`, `metricsUsed: Map[String,String]`, `templateVersion` | subject ID of the type's kind (researcher; community = a researcher label; path = `pe1:`; work; topic; institution = `in1:`/`inf1:`, Phase 8, H8-4); evidence IDs non-empty, stable IDs, sorted, distinct; `text` holds the full summary and `textRef` (optional absolute URI) only points to a copy; `summaryId` recomputed from the record (full `text`, `evidenceIds`, subject, window, template) |
| `IntegrityViolation` | `code`, `windowLabel` (or `all`), `entityIds`, `detail` | code `[A-Z][A-Z0-9_]*`; entity IDs non-empty stable IDs, sorted, distinct; for `DUPLICATE_SLOT_SPLIT_IDENTITY`, `entityIds` hold only researcher IDs and author mention IDs, at least two of each, and `detail` contains at least one `sw1:` source work ID token and the substring `authorCount` (exact check in §5.14) |
| `LoadManifest` | `target: LoadTarget`, `format`, `runId`, `files: Vector[LoadFile(path, sha256, bytes, records)]`, `schemaVersions: Map[String,Int]` | `runId` = provenance run; files non-empty, `path` an absolute URI, sorted, distinct; sha256 hex; counts >= 0; schema versions >= 1 |

**`PathEvidence` per-status rules.** `FOUND`: source ≠ target, hops = |researcherIds| − 1 >= 1, the
path starts at the source and ends at the target, has no repeated researcher, hops <= maxHops, one
edge ID per hop, `shortestPathCount` >= 1 when set. `SAME_RESEARCHER`: source = target, hops = 0,
researcherIds = [source], no edge, `shortestPathCount` 1 when set. `NO_PATH_DIFFERENT_COMPONENT` and
`NOT_FOUND_WITHIN_H`: source ≠ target, hops null, no researcher, no edge, `shortestPathCount` null.
`UNKNOWN_RESEARCHER`: hops null, no researcher, no edge, `shortestPathCount` null (source and target
are still syntactically valid researcher IDs).

**`TemporalMembershipChange` (DR6-1 option A, approved by the human 2026-11-21; schema version
1).** One row compares one membership measure of one researcher between `fromWindow` and
`toWindow` (§5.13 labels). It is additive beside `TemporalChange`, whose record, rules and
`CollaborationMetric` stay unchanged. A researcher is *present* in a window when it is a researcher
of that window's graph (it then has a component and a community in that window); otherwise it is
*absent*. General rule for every measure: `fromValue` (`toValue`) is the measure in `fromWindow`
(`toWindow`), null when the researcher is absent from that window; `delta` = `toValue` −
`fromValue` when both are set, otherwise null.

- `COMPONENT_SIZE`: the size of the researcher's connected component in each window
  (`ComponentMembership.componentSize`). `overlap` is null.
- `COMMUNITY_SIZE`: the same, for the researcher's community after the connected split
  (`CommunityMembership.communitySize`). `overlap` is null.
- `COMMUNITIES_CONNECTED`: the same, for the bridge measure "communities connected" (the number of
  distinct other communities directly connected to the researcher; `BridgeMetric` with measure
  `COMMUNITIES_CONNECTED`). `overlap` is null.
- `COMMUNITY_MEMBERSHIP_JACCARD`: let A be the set of researcher IDs in the researcher's community
  in `fromWindow`, and B the set in `toWindow`. `overlap` = |A ∩ B| / |A ∪ B|; it is set only when
  the researcher is present in both windows, otherwise it is null. `fromValue` and `toValue` are
  the sizes |A| and |B| (null when absent), and `delta` follows the general rule. **Community IDs
  are never compared, only member sets**: two communities with the same ID in two windows are not
  assumed to be the same community, and two with different IDs are not assumed to differ.
  `TemporalMembership.jaccard(researcherId, a, b)` is the reference; it returns an error (`Left`)
  when either member set does not hold the researcher.

Rules (§7.2; `GraphValidators`):

- the §5.15 common rules (schema version 1, `SCHOLARCHAIN` provenance, non-blank
  `policyVersion`), a researcher ID, and two §5.13 window labels that differ;
- the measure is one of the four wire values (an unknown value, including any `CollaborationMetric`
  value, is rejected on read by the enum codec);
- `fromValue` and `toValue` are not both null (a researcher absent from both windows has no row);
- each set value is finite and a whole number; at least 1 for `COMPONENT_SIZE`, `COMMUNITY_SIZE`
  and `COMMUNITY_MEMBERSHIP_JACCARD` (sizes), at least 0 for `COMMUNITIES_CONNECTED`;
- `delta` = `toValue` − `fromValue` (relative tolerance 1e-9) when both are set, else null;
- `overlap` is null for every measure except `COMMUNITY_MEMBERSHIP_JACCARD`; for that measure it is
  set exactly when both values are set, lies in [0, 1], and is possible for the two sizes: since
  the researcher is in both sets, 1/(|A| + |B| − 1) ≤ `overlap` ≤ min(|A|, |B|) / max(|A|, |B|);
- `comparabilityNote` is not blank.

**Integrity codes (initial, open set):** `DUPLICATE_SLOT_SPLIT_IDENTITY` (D6-3),
`MENTION_WITHOUT_WORK` (a mention without a resolved work), `EDGE_ENDPOINT_MISSING` (an edge whose
endpoint has no node), `UNDATED_WORK_EXCLUDED` (§4.4), `WEIGHTED_DEGREE_EXCEEDS_POSITIONAL` (the
D6-2 diagnostic), `RESOLVED_WORK_YEAR_DISAGREEMENT` (members of a resolved work with different
dated years, §5.12.1). Other codes may be added without a contract change.

**Bridge measures (D6-1; `BridgeMeasures.compute` is the reference).** Neighbour counts are
unweighted (each distinct neighbour once):

- cross-community degree = the number of r's neighbours in another community;
- communities connected = the number of distinct communities among r's neighbours, excluding r's
  own;
- participation coefficient = 1 − Σ_c (k_rc / k_r)², over unweighted neighbour counts k_rc per
  community c, with k_r = the degree; 0 when k_r = 0.
- Limits: these measures depend on the community method (its labels, parameters and convergence),
  and they are **not** betweenness.

**Identity status (D4-7):** `CLUSTERED` = two or more mentions; `SINGLETON_UNDECIDED` = a lone
mention with an UNRESOLVED or CONFLICT decision; `SINGLETON` = otherwise
(`IdentityStatus.classify`). Unresolved mentions, singletons and identity uncertainty are kept.

### 5.16 Graph node and edge property keys (Phase 6, D6-1; approved 2026-11-21 (G6-0, DP-4/DP-6))

Phase 6 reuses `GraphNode` and `GraphEdge` v1 **unchanged**; the properties map holds strings.
Optional keys are omitted when the value is absent. Constants: `GraphProperties`.

| Node type (`nodeType`) | `nodeId` | `label` | Property keys |
|---|---|---|---|
| `Researcher` | `r1:`/`sr1:` | display name | `displayName`, `identityStatus` (wire value), `mentionCount`, `orcid` (optional) |
| `Work` | `w1:`/`wf1:` (resolved) | title | `title`, `year` (optional: absent for undated works), `teamSize`, `sourceWorkCount` |
| `Topic` | `tp1:`/`tpf1:` | name | `name` |
| `Venue` | `vn1:`/`vnf1:` | name | `name`, `venueType` |
| `Institution` | `in1:`/`inf1:` | name | `name`, `countryCode` (optional) |
| `AuthorMention` | `am1:` | raw name | `rawName`, `position`, `sourceType`, `sourceWorkId`, `identityStatus` (of its researcher) |

| Edge type | Source evidence (`ge1:` input) | Property keys |
|---|---|---|
| `AUTHORED` | `au1:` | `authorshipId`, `mentionId`, `position`, `confidence` |
| `RESOLVES_TO` | `md1:` of the linking decision; for a mention without one (a singleton), its `au1:` authorship | `confidence`, `identityStatus` |
| `HAS_TOPIC` | the deriving record IDs | `score` (optional) |
| `PUBLISHED_IN` | the deriving record IDs | none |
| `AFFILIATED_WITH` | the deriving mention IDs | `year` (optional) |
| `COAUTHORED_WITH` | the window's `ce1:` | `jointPublicationCount`, `firstCollaborationYear`, `lastCollaborationYear`, `supportingWorkIds` or `supportingWorksRef` (as §5.2 requires), `windowLabel`, `ambiguousWorkCount` (§5.14), `excludedUndatedWorkCount` |

Graph edge IDs use the existing `ge1:` formula. `GraphValidators.coauthoredWithPhase6Errors` checks
the two Phase 6 `COAUTHORED_WITH` keys (`windowLabel` a window label; `ambiguousWorkCount` an integer
in 0..`jointPublicationCount`); the v1 `GraphEdge` validator is unchanged and accepts the extra keys.

### 5.17 Runtime contracts (Phase 9, work order D9-1; human decisions H9-2 and S3; ratified 2026-11-25, G9-2 to G9-5, §10.4)

Shared by storage, rag, `tests/**` and (Phase 10) services. Types used only inside rag stay in rag.
Sources: `model/RuntimeContracts.scala` (types), `validation/RuntimeValidators.scala` (rules, §7.3),
`json/AnswerHash.scala`. **No new stable-ID formula**: claims (`cl1:`), answers (`an1:`), plans
(`qp1:`), bundles (`eb1:`) and evidence (`ev1:`) keep their formulas; the audit record is keyed by
the existing query and answer IDs. The `ev1:` formula hashes the `EvidenceType` wire value, so the two
appended values only widen its input domain; no existing ID changes.

**Verification status (H9-2).** `VERIFIED`, `PARTIALLY_SUPPORTED`, `UNSUPPORTED`, `CONFLICTING`
(§1). `CONFLICTING` means the cited evidence contradicts the claim or the cited items disagree, and
needs evidence; `UNSUPPORTED` needs none. Every status other than `VERIFIED` needs an uncertainty
statement.

**Evidence classification.** `EvidenceType.evidenceClass` is `DESCRIPTIVE` for `TEXT_CHUNK` and
`DETERMINISTIC` for every other type, so code keeps graph evidence apart from semantic context
(README Phase 9). Vector similarity is never proof of an edge or a metric. `COMMUNITY` evidence
points to community records (`CommunityMembership`, `CrossCommunityEdge`, §5.15) and has the
common `EvidenceItem` rules (§7). `RANKING` evidence carries one exact ranking record (below,
"Exact rankings"), with the type-specific rules of §7.3.

**Plan operations and parameters.** `RESEARCHER_RANKING` and `SEMANTIC_EXPLANATION` are appended to
`QueryOperation`. `QueryStep.parameters` keys must be in the allowlist below (`PlanParameters`);
any other key is rejected, and every value is data in the key's format, never code (no query text,
Cypher, Gremlin or AWS operation is taken from a value). Text values follow the `TEXT` rule below,
with at most 200 characters.

| Key | Value |
|---|---|
| `researcherName`, `secondResearcherName` | text (a mention to resolve) |
| `researcherId`, `secondResearcherId` | researcher ID (`r1:`, `sr1:`) |
| `metric` | a `CollaborationMetric` wire value; in a `RESEARCHER_RANKING` step, a rankable one (`Rankings.RankableMetrics`, below; D9-2) |
| `bridgeMeasure` | a `BridgeMeasure` wire value |
| `limit` | integer 1..100 |
| `windowStartYear`, `windowEndYear` | four-digit year |
| `fromWindow`, `toWindow` | §5.13 window label (temporal comparison) |
| `topic`, `venue`, `institution` | text (an eligibility filter, never a metric restriction) |
| `communityId` | community ID (a researcher ID, §5.15) |
| `maxHops` | integer 1..3 (the Phase 6 path bound and the storage path templates; D9-2, m3) |

**Typed claim assertions.** `AnswerClaim.assertions: Vector[ClaimAssertion]` states what the claim
asserts, so the verifier checks subject, predicate, value and evidence relationships rather than the
presence of names and numbers. `ClaimAssertion` fields: `subjectId`, `predicate: ClaimPredicate`,
`value` (canonical string), `objectId: Option`, `measure: Option`, `windowLabel: Option`,
`metricScope: Option[MetricScope]`, `eligibilityFilters: Vector[EligibilityFilter]`, `evidenceIds`.

Value formats (`ClaimValues` renders them):

- `INTEGER`: `0` or `[1-9][0-9]*` (at most 18 digits, no sign, no leading zero), at least the
  predicate's minimum.
- `DECIMAL`: exactly 4 fraction digits; rendered as `java.math.BigDecimal.valueOf(d)` (the shortest
  decimal string of the double) rounded HALF_UP to scale 4, plain (`4.6` gives `4.6000`, 55/12 gives
  `4.5833`). Non-negative and finite.
- `YEAR`: four digits, 1000..9999.
- `ID`: a stable ID of the predicate's value role.
- `TEXT`: non-blank, no surrounding whitespace, NFC, no ISO control character, at most 1000
  characters.

Roles: researcher (`r1:`, `sr1:`), work (`w1:`, `wf1:`), community and component (researcher IDs,
the smallest member, §5.15), topic (`tp1:`, `tpf1:`), institution (`in1:`, `inf1:`), venue (`vn1:`,
`vnf1:`; D9-2).

| Predicate | Subject | Object | Value | Windowed | Measure | Meaning |
|---|---|---|---|---|---|---|
| `PUBLICATION_COUNT` | researcher | – | INTEGER | yes | – | P_r |
| `DISTINCT_COAUTHOR_COUNT` | researcher | – | INTEGER | yes | – | C_r |
| `TOTAL_COAUTHOR_OCCURRENCES` | researcher | – | INTEGER | yes | – | T_r |
| `AVERAGE_COAUTHORS_PER_PAPER` | researcher | – | DECIMAL | yes | – | A_r |
| `MAXIMUM_COAUTHORS_ON_ONE_PAPER` | researcher | – | INTEGER | yes | – | M_r: coauthors = authors − 1 |
| `MAXIMUM_TEAM_WORK` | researcher | – | ID (work) | yes | – | one work that attains M_r (one assertion per work) |
| `WORK_AUTHOR_COUNT` | work | – | INTEGER >= 1 | no | – | total authors of the work (not M_r) |
| `WEIGHTED_DEGREE` | researcher | – | INTEGER | yes | – | W_r (a sum of integer counts; `ClaimValues.wholeNumber`) |
| `COMPONENT_MEMBERSHIP` | researcher | – | ID (component) | yes | – | component of the researcher |
| `COMPONENT_SIZE` | component | – | INTEGER >= 1 | yes | – | researchers in the component |
| `COMMUNITY_MEMBERSHIP` | researcher | – | ID (community) | yes | – | community of the researcher |
| `COMMUNITY_SIZE` | community | – | INTEGER >= 1 | yes | – | researchers in the community |
| `BRIDGE_SCORE` | researcher | – | DECIMAL | yes | a `BridgeMeasure` | bridge score under that measure; integer measures render as DECIMAL too (n3) |
| `CORENESS` | researcher | – | INTEGER | yes | – | k-core number |
| `DIRECT_COLLABORATION` | researcher | researcher | INTEGER | yes | – | joint-publication count of the pair; subject < object (§4, never swapped) |
| `PATH_LENGTH` | researcher | researcher | INTEGER >= 1 | yes | – | shortest-path hops from subject (source) to object (target), in the cited path's direction (m2, below) |
| `PATH_HOP` | researcher | researcher | INTEGER >= 1 | yes | – | hop `i` (value, 1-based) of the cited path: subject = `graphPath(i-1)`, object = `graphPath(i)` (m2, below) |
| `RANK_POSITION` | researcher | – | INTEGER >= 1 | yes | a rankable `CollaborationMetric` | competition rank in one exact ranking (M2, below); at most one eligibility filter |
| `IDENTITY_RESOLUTION` | researcher | – | TEXT | no | – | the mention resolves to the researcher |
| `WORK_TITLE` | work | – | TEXT | no | – | title of the work |
| `WORK_YEAR` | work | – | YEAR | no | – | publication year |
| `TOPIC` | researcher or work | – | ID (topic) | no | – | a topic of the subject |
| `INSTITUTION` | researcher | – | ID (institution) | no | – | an institution of the researcher |
| `AUTHORED_WORK` (D9-2) | researcher | – | ID (work) | no | – | the researcher is an author of the work |
| `WORK_VENUE` (D9-2) | work | – | ID (venue) | no | – | the venue of the work |
| `CROSS_COMMUNITY_EDGE` (D9-2) | community | community | INTEGER >= 1 | yes | – | joint-publication count between the two communities in the window (a `CrossCommunityEdge`, §5.15); subject < object (§4, never swapped) |
| `SUPPORTING_WORK` (D9-2) | researcher | researcher | ID (work) | no | – | a work both researchers authored: a supporting work of their collaboration or of one path hop between them; the pair is undirected, subject < object (§4), also for a hop |
| `IDENTITY_MATCH_CONFIDENCE` (D9-2) | researcher | – | DECIMAL 0.0000..1.0000 | no | – | confidence of the cited match decision linking a source record to the researcher |

The object is required exactly when the table names one, and differs from the subject. `measure` is
null unless the table names one. A windowed predicate requires `windowLabel` (§5.13) and
`metricScope`; a predicate that is not windowed has both null. The five D9-2 predicates are appended
after `INSTITUTION`, so existing ordinals are unchanged.

**Author and coauthor counts (m4; runtime reading of accepted definitions).** M_r
(`MAXIMUM_COAUTHORS_ON_ONE_PAPER`) is the most **coauthors** on one paper: max over the
researcher's works of (`teamSize` − 1), where the Spark `teamSize` is the **total author count** of
the work. A_r = T_r / P_r, where T_r counts coauthors (authors − 1 per work), not authors. The
accepted `CollaborationMetric.MAXIMUM_COAUTHORS_ON_ONE_PAPER` doc wording ("Maximum team size") is
unchanged (accepted contract, §1); the values have always been coauthor counts end to end, and a
runtime answer that states an author count uses `WORK_AUTHOR_COUNT` (subject = the work), never M_r.

**Value rendering of bridge measures (n3).** `BRIDGE_SCORE` values are always `DECIMAL`, including
the integer-valued measures `CROSS_COMMUNITY_DEGREE` and `COMMUNITIES_CONNECTED` (3 renders as
`3.0000`), so one predicate has one value format.

**Evidence that can verify each predicate (M3(b), D9-2).** A `VERIFIED` assertion (an assertion of
a `VERIFIED` claim) cites at least one `DETERMINISTIC` bundle item of a type its predicate allows
(`ClaimPredicate.supportingEvidence`); `TEXT_CHUNK` (descriptive) never verifies.

| Predicates | Allowed evidence types |
|---|---|
| `PUBLICATION_COUNT`, `DISTINCT_COAUTHOR_COUNT`, `TOTAL_COAUTHOR_OCCURRENCES`, `AVERAGE_COAUTHORS_PER_PAPER`, `MAXIMUM_COAUTHORS_ON_ONE_PAPER`, `MAXIMUM_TEAM_WORK`, `WEIGHTED_DEGREE`, `COMPONENT_MEMBERSHIP`, `COMPONENT_SIZE`, `BRIDGE_SCORE`, `CORENESS` | `METRIC` (metric and graph analytics records: `ResearcherMetricsV2`, `ComponentMembership`, `ComponentSummary`, `BridgeMetric`, `Coreness`) |
| `COMMUNITY_MEMBERSHIP`, `COMMUNITY_SIZE`, `CROSS_COMMUNITY_EDGE` | `COMMUNITY` |
| `WORK_AUTHOR_COUNT` | `WORK_METADATA`, `AUTHORSHIP` |
| `DIRECT_COLLABORATION` | `COAUTHOR_EDGE` |
| `PATH_LENGTH`, `PATH_HOP` | `GRAPH_PATH` (exactly one, below) |
| `RANK_POSITION` | `RANKING` (exactly one, below) |
| `IDENTITY_RESOLUTION` | `MATCH_DECISION`, `AUTHORSHIP` |
| `IDENTITY_MATCH_CONFIDENCE` | `MATCH_DECISION` |
| `WORK_TITLE`, `WORK_YEAR`, `WORK_VENUE` | `WORK_METADATA` |
| `TOPIC` | `TOPIC_ASSIGNMENT` |
| `INSTITUTION` | `AFFILIATION` |
| `AUTHORED_WORK` | `AUTHORSHIP` |
| `SUPPORTING_WORK` | `COAUTHOR_EDGE` (its representative works), `AUTHORSHIP` |

**Approval and scope (G9-4, human, 2026-11-25).** The five D9-2 predicates (`AUTHORED_WORK`,
`WORK_VENUE`, `CROSS_COMMUNITY_EDGE`, `SUPPORTING_WORK`, `IDENTITY_MATCH_CONFIDENCE`) and the
allowed-evidence table above are approved, subject to the independent confirmation of the complete
table in the final Phase 9 review. What core checks and what it does not:

- Core validation is **structural and type-level**: value formats, roles, measure rules, and that a
  `VERIFIED` assertion cites at least one `DETERMINISTIC` item of an allowed type
  (`assertionAgainstEvidence`); for `PATH_LENGTH`, `PATH_HOP` and `RANK_POSITION` it also checks
  the path and rank binding above.
- **rag binds** each assertion's subject, predicate, value, window and evidence to the content of
  the cited records (its verifier, RAG.md); core does not read the records behind most evidence
  types.
- **Evidence type alone never establishes support**: an item of an allowed type that does not state
  the asserted fact does not support it.
- **`TEXT_CHUNK` never verifies** a deterministic metric or graph relationship; it is descriptive
  context only.

**Path direction and binding (m2, D9-2).** A `PATH_LENGTH` or `PATH_HOP` assertion of a claim whose
status needs evidence (`VERIFIED`, `PARTIALLY_SUPPORTED`, `CONFLICTING`) cites **exactly one**
`GRAPH_PATH` item. Its `graphPath` is ordered source to target, and that order is canonical: for
`PATH_LENGTH`, subject = `graphPath(0)`, object = the last element, value = length − 1; for
`PATH_HOP` with value `i` (1..length − 1), subject = `graphPath(i-1)` and object = `graphPath(i)`.
When `VERIFIED`, these equalities are checked (`RuntimeValidators.pathSupport`). A path for the
reversed question is a different path item; a reader never reverses a path to fit an assertion.
Both predicates count researcher-to-researcher hops, so the cited `graphPath` must be
**researcher-only** (review R-C9-2 N5, work order D9-3): `pathSupport` rejects, under the
assertion's `evidenceIds`, every node that is not a researcher ID (`r1:` or `sr1:`), one error
per node, and rejects an empty path; the equalities above are then not evaluated. A `GRAPH_PATH`
item through a work, venue or other node stays a valid evidence item (§7.3 accepts any node kind),
but it never supports a `VERIFIED` `PATH_LENGTH` or `PATH_HOP`.

**Exact rankings (M2, D9-2).** A ranking is a `RankingRecord` (schema version 1; mirrors storage's
`ExactRanking`, STORAGE.md §17.2), carried by a `RANKING` `EvidenceItem`.

| Field | Meaning |
|---|---|
| `schemaVersion` | 1 |
| `metric` | the ranking key, one of `Rankings.RankableMetrics`: `PUBLICATION_COUNT`, `DISTINCT_COAUTHOR_COUNT`, `TOTAL_COAUTHOR_OCCURRENCES`, `AVERAGE_COAUTHORS_PER_PAPER`, `MAXIMUM_COAUTHORS_ON_ONE_PAPER`, `WEIGHTED_DEGREE`, `BRIDGE_SCORE`, `CORENESS` |
| `bridgeMeasure` | the `BridgeMeasure` of the ranked bridge scores; set exactly when `metric` is `BRIDGE_SCORE` |
| `windowLabel`, `graphRunId` | §5.13 label; the graph run read (`run1:`) |
| `metricPolicyVersion` | token shared by the evaluated metric records; required when there are rows |
| `metricScope` | `WHOLE_WINDOW` (S3) |
| `eligibilityFilter` | the one filter that selected the eligible set, with `resolvedId` set; null when unfiltered |
| `source` | token naming how the set and values were read (storage `S3_WINDOW_TABLE` or `NEPTUNE_ELIGIBILITY_DYNAMODB_METRICS`) |
| `candidateCap`, `limit` | >= 1; 1..100 |
| `eligibleSetSize`, `evaluated` | complete eligible-set size when known; metric records read (including `NO_METRIC_VALUE` exclusions) |
| `complete`, `incompleteReason` | true only when every eligible researcher was evaluated; the reason token is set exactly when false (for example `CANDIDATE_CAP_EXCEEDED`) |
| `rows` | `RankingRow(position, rank, researcherId, valueText, source: RankingSourceRef, sourceRecordIds)`: the first `limit` researchers |
| `tiesAtCut` | rows beyond `limit` whose value equals the last row's |
| `excluded` | `RankingExclusion(researcherId, reason)`, sorted by researcher ID, distinct |

Exactly one name per ranking: a `BridgeMeasure` is never a ranking key, and the bridge ranking is
`BRIDGE_SCORE` with its measure in `bridgeMeasure` (`PARTICIPATION_COEFFICIENT` is not a second name
for it). `CROSS_COMMUNITY_DEGREE` and `COMMUNITIES_CONNECTED` are not rankable (storage ranks only
per-researcher values of `ResearcherMetricsV2`).

Values and ties: `valueText` is `Rankings.render(metric, value)`: `DECIMAL` (`ClaimValues.decimal`)
for `AVERAGE_COAUTHORS_PER_PAPER` and `BRIDGE_SCORE`, `INTEGER` (`ClaimValues.wholeNumber`) otherwise.
Order, ties and ranks are decided on this canonical value, never on the raw double: total order =
canonical value descending, then researcher ID ascending (byte-wise UTF-8, §4); `position` = 1-based
place in that order (rows, then `tiesAtCut`, consecutive); `rank` = **competition rank** = 1 + the
number of researchers with a strictly greater canonical value, so equal values share a rank and the
next rank skips (values 7, 5, 5, 4 have ranks 1, 2, 2, 4). `tiesAtCut` is non-empty only when the
rows fill `limit`; its rows carry the last row's value and rank.

Completeness: `complete = true` requires `eligibleSetSize` set, `evaluated = eligibleSetSize <=
candidateCap`, no `MISSING_METRIC_RECORD` exclusion, and exactly min(`limit`, `evaluated` − number
of `NO_METRIC_VALUE` exclusions) rows. `MISSING_METRIC_RECORD` (an eligible researcher with no
metric record) always makes the ranking incomplete. `NO_METRIC_VALUE` (a record without a value for
the metric, for example no coreness) is a carried "not rankable" exclusion and is allowed in a
complete ranking. `complete = false` has no rows and no ties: an incomplete ranking is never
presented as a ranking, and it never supports `VERIFIED` (the answer carries `RANKING_INCOMPLETE`).

`RANKING` evidence (`json.RankingEvidence`; **no new stable-ID formula** and no new ID kind): the
item's `text` is `Json.canonicalLine(record)`; its `sourceUri` is
`urn:scholarchain:ranking:sha256:<hex>`, the SHA-256 (64 lowercase hex) of the UTF-8 bytes of
`text`; `workId`, `chunkId` and `graphPath` are null. The `ev1:` formula (§3.5) is unchanged and
hashes `sourceUri`, so two different rankings never share an evidence ID and any change to the
payload is detected. `RankingEvidence.item(record, provenance)` builds the item;
`RankingEvidence.record(item)` reads it back.

**The `RANKING` `sourceUri` is an identity input (review R-C9-2 N3; approved by the human,
G9-3, 2026-11-25).** The content address is not a new ID kind and adds no stable-ID formula, but,
unlike `answerSha256` (a content hash recorded in the audit record and never an input of any ID),
it is the `sourceUri` input of the existing `ev1:` formula: a `RANKING` item's evidence ID is
`ev1:` of (`RANKING`, `sourceUri`, absent `workId`, absent `chunkId`, absent `graphPath`), so the
evidence ID is a function of the payload bytes. The human approved this use of the content address
on 2026-11-25 (G9-3), with no new formula and no change to any existing ID.

**Serialization dependencies and canonicalization limitations (N3, G9-3).** The payload bytes, and
therefore the `sourceUri` and the evidence ID, are defined by the implementation, not by a
tool-independent specification:

- they are the output of uPickle 4.4.3 (`writeJs`) followed by `Json.canonicalLine`, which sorts
  every object's keys by Java `String` order (UTF-16 code units; all keys are ASCII) and writes no
  insignificant whitespace and no line terminator;
- they depend on uPickle's encoding choices: `None` is written as `null` (the key is present), enum
  values as their wire strings, sequences as arrays, non-ASCII text as UTF-8 (not escaped), control
  characters escaped; integer fields (`Int`, `Long`) pass through the `ujson.Value` tree as a
  `Double` and are rendered without a fractional part (`5`, not `5.0`), and a `Long` whose
  magnitude exceeds 2^53 becomes a JSON string there (ujson 4.4.3 `JsVisitor.visitInt64`, read
  from the library bytecode; no ranking count comes near that bound). A `RankingRecord` has no
  floating-point field (metric values travel as `valueText`, rendered by `Rankings.render`), so
  number rendering affects only these integers;
- there is no RFC 8785 (JCS) or other tool-independent canonical form; another JSON library, a
  uPickle upgrade or a codec change (for example omitting `null` keys, a different number or escape
  rendering, a renamed field or enum wire value) could change the payload bytes of an equal record
  and therefore its `sourceUri` and evidence ID, without any formula change;
- the pinned vector below detects such a change; a failure of that test is a stable-ID change that
  needs human sign-off (§3.4), not a test to update silently.

**Pinned vector (D9-4).** `src/test/python/stable_id_vectors_p9_ranking.py` recomputes, with the
Python standard library only and no ScholarChain code, the canonical line of the frozen sample
`contracts/v1/ranking-record.json` (`json.dumps(sort_keys=True, separators=(',', ':'),
ensure_ascii=False)`; the script refuses any value other than printable-ASCII text, integers,
booleans and null, on which Python and uPickle could differ), its SHA-256, the `sourceUri` and the
`ev1:` ID (after recomputing every `ev1` vector of `vectors-v1.json` as a self-check), and writes
`src/test/resources/stable-ids/vectors-p9-ranking.json`. Expected values:

| Field | Value |
|---|---|
| payload SHA-256 | `e9d4a31841d6ce4f02fc0c28f53efdd72015234a646e563f2b2db0eac45beb8d` |
| `sourceUri` | `urn:scholarchain:ranking:sha256:e9d4a31841d6ce4f02fc0c28f53efdd72015234a646e563f2b2db0eac45beb8d` |
| `evidenceId` | `ev1:af238bd67f4bbd686f7210a2e1f6582558d6990fddf36766d8cd0fd1ae5e100f` |

The literal payload (1,862 bytes) is in the vector file. `Phase9RankingSuite` ("N3: the pinned
RANKING vector ...") checks that Scala's payload equals it byte for byte, that its SHA-256,
`sourceUri` and evidence ID equal the vector, and that `RankingEvidence.item` produces exactly that
item.

`RANK_POSITION`: value = the subject's competition rank in the one cited `RANKING` item (exactly one
whenever the claim's status needs evidence). The assertion identifies the ranking by `measure` (=
`metric`), `windowLabel`, `metricScope` and `eligibilityFilters` (at most one, equal to the ranking's
`eligibilityFilter`; none for an unfiltered ranking). When `VERIFIED`,
`RuntimeValidators.rankPositionSupport` must pass: the ranking is complete, the identity fields are
equal, and the subject is among `rows` or `tiesAtCut` with `rank` equal to the value. A researcher
beyond the cut that is not a tie has no supported rank.

**Metric scope and eligibility filters (S3).** `MetricScope` `WHOLE_WINDOW` = the metric over every
work of the subject in the window (the only scope Phase 6 computes). `FILTER_RESTRICTED` = computed
only within filtered publications; it is **not computed** (limitation L9-1), so validation rejects
it until a contract change lifts the rule. A topic, venue or institution filter that selected the
subject is recorded in `eligibilityFilters` (`EligibilityFilter(kind: FilterKind, value: TEXT,
resolvedId: Option)`, `resolvedId` of the kind's ID kinds: `tp1:`/`tpf1:`, `vn1:`/`vnf1:`,
`in1:`/`inf1:`), never in the scope. A whole-window count of a topic-selected researcher therefore
always reads `WHOLE_WINDOW` with a `TOPIC` eligibility filter, and can never be presented as a
topic-restricted count. A question that needs a restricted metric gets a qualified partial answer or
abstains with `FILTER_RESTRICTED_METRIC_UNAVAILABLE`.

**Researcher resolution.** `ResearcherResolution(mention, status: ResolutionStatus, candidates,
selectedResearcherId)`; `ResolutionCandidate(researcherId, displayName, sourceIdentifiers:
Vector[ExternalId], affiliationInstitutionIds, coauthorContextIds, confidence, evidenceIds)`.
`RESOLVED`: at least one candidate and a selection that is one of them. `AMBIGUOUS`: at least two
candidates and no selection (the resolver abstains, never guesses). `NOT_FOUND`: no candidate and no
selection. Candidates are ordered by confidence descending, then researcher ID byte-wise ascending,
with distinct researcher IDs.

**Open limitation L9-3: undecided identities read as "not found" (review R-P9-2 MINOR-2 and
MINOR-3; accepted by the human as open limitations, G9-7, 2026-11-25; not resolved).** A name that
matches exactly one researcher whose `IdentityStatus` is `SINGLETON_UNDECIDED` (§5.15) is recorded
by the runtime as a `NOT_FOUND` resolution, so the audit record and the answer carry
`IDENTITY_NOT_FOUND` (with `INSUFFICIENT_EVIDENCE`) under the m5 rule. The code says "no researcher
matched", which is not what happened: one researcher matched, and the runtime declined to use an
undecided identity. Consequences:

- Machine consumers misread it: Phase 10 API clients and audit analytics that branch on
  `reasonCodes` cannot tell an undecided identity from an unknown name, and may report or retry it
  as a missing researcher. Until a contract change, consumers must treat `IDENTITY_NOT_FOUND` as
  "not found or not usable (possibly undecided)", never as proof that no researcher has the name.
- Coverage: about 111 of the 2,105 researchers of graph run e301 are `SINGLETON_UNDECIDED`
  (reported in review R-P9-2 from SPARK.md; not recounted here). They cannot be asked about by name,
  yet they still appear, by ID and possibly `VERIFIED`, in rankings, which resolve by ID.

The conservative abstention policy is kept (G9-7): no weakening of identity resolution, no change to
ranking completeness semantics, and no contract change now. A distinct resolution status or reason
code would be an additive core contract change that needs a new work order and human approval.

**Abstention.** `AnswerResponse.reasonCodes: Vector[AnswerReasonCode]` (distinct) and `abstained`.
An abstained answer has status `UNSUPPORTED`, at least one reason code, an uncertainty statement,
and no `VERIFIED` claim. A non-abstained partial answer may also carry reason codes. **M3(a)
(D9-2):** an answer (or audit record) that carries any of `RANKING_INCOMPLETE`,
`INSUFFICIENT_EVIDENCE`, `IDENTITY_AMBIGUOUS`, `IDENTITY_NOT_FOUND`,
`FILTER_RESTRICTED_METRIC_UNAVAILABLE`, `SEMANTIC_CONTEXT_ONLY` or `CLAIM_REMOVED_BY_VERIFICATION`
(`AnswerReasonCode.PreventsVerified`) is never `VERIFIED`: it is at most `PARTIALLY_SUPPORTED`, or
abstains. `UNSUPPORTED_OPERATION`, `BUDGET_EXCEEDED`, `MODEL_OUTPUT_INVALID` and
`MODEL_UNAVAILABLE` describe the run, not missing support, and do not restrict the status.

**Answer against its bundle (M3(b), D9-2).** `RuntimeValidators.answerAgainstBundle(answer,
bundle)` checks the relationship (validate each on its own as well): `evidenceBundleId` and
`queryId` equal the bundle's; every claim and assertion evidence ID is an item of the bundle; every
assertion passes `assertionAgainstEvidence` for its claim's status (the evidence-type table, path
binding and rank binding above).

**Audit record (`QueryAuditRecord`, schema version 1; README Phase 9 audit stage).**

| Field | Meaning |
|---|---|
| `queryId`, `answerId` | the existing `qp1:` and `an1:` IDs (the record key) |
| `plan` | the full `QueryPlan` (its `queryId` equals `queryId`; its provenance `runId` equals the audit's) |
| `resolvedResearcherIds` | researcher IDs used, sorted, distinct; holds every `RESOLVED` selection |
| `resolutions` | `ResearcherResolution` per mention |
| `evidenceBundleId`, `evidenceIds` | `eb1:`; the `ev1:` IDs, sorted, distinct |
| `metricPolicyVersions` | policy name to version (tokens) |
| `windowLabels` | §5.13 labels used, sorted, distinct |
| `graphRunId` | the batch graph run read (`run1:`); provenance `upstreamSnapshots` lists `SCHOLARCHAIN run-<uuid>` of it |
| `promptVersions`, `jsonSchemaVersions` | ID to version (tokens); `jsonSchemaVersions` non-empty |
| `modelId`, `modelVersion` | tokens; `modelId` `offline-deterministic` for the offline path |
| `inputTokens`, `outputTokens` | `Option[Long]`, >= 0 when set; both null for `offline-deterministic` |
| `stageLatencyMs`, `totalLatencyMs` | per-stage and total milliseconds, >= 0; each stage <= total |
| `verificationStatus`, `reasonCodes`, `abstained` | as on the answer; same abstention and M3(a) rules. m5 (D9-2): every `AMBIGUOUS` resolution requires `IDENTITY_AMBIGUOUS`, every `NOT_FOUND` resolution requires `IDENTITY_NOT_FOUND`, and either makes the status non-`VERIFIED`. `resolutions` lists exactly the mentions the answer required; a mention the planner did not need is not recorded (this is the documented case of an unresolved subject that was not required) |
| `answerSha256` | 64 lowercase hex: SHA-256 of the UTF-8 bytes of `Json.canonicalLine(answer)` (§6.1 line form: every object's keys sorted, no insignificant whitespace, no line terminator). A content hash, not a stable ID (`AnswerHash`) |
| `recordedAt` | ISO-8601 UTC instant ending in `Z` |
| `provenance` | `SCHOLARCHAIN` runtime provenance (§5.1); `sourceRecordIds` = the answer ID |

### 5.18 API contracts (Phase 10, work order D10-1; human decisions D10-D3 to D10-D6; accepted 2026-11-26, G10-3; `idempotencyKeySha256` ratified, G10-9)

Shared by services, storage, rag and `tests/**`. Sources: `model/ApiContracts.scala` (types),
`validation/ApiValidators.scala` (rules, §7.4), `json/ApiHashes.scala`. **No new stable-ID formula
and no new ID kind**: a job is identified by the existing `run1:` request run ID (D10-D3), its query
by the existing `qp1:` of that run ID and the question, and the other records are keyed by existing
IDs (`ev1:`, `eb1:`, `an1:`) or by content hashes that are not ID kinds (below). No existing record,
field, wire value, stable ID or frozen example changes.

**Query request (`ApiQueryRequest`; README `POST /v1/query`, D10-D6).** A helper value type,
versioned by the `/v1/` path, with no `schemaVersion` of its own; inside a `JobRecord` it is covered
by the job's schema version.

| Field | Meaning |
|---|---|
| `question` | required; `TEXT` rule of §5.17 (non-blank, no surrounding whitespace, NFC, no control characters), at most 1000 characters |
| `constraints` | `yearFrom`, `yearTo` (four-digit years, `yearFrom <= yearTo`; null when absent); `topics`, `institutions`, `venues` (at most 10 entries each, each `TEXT` of at most 200, distinct; empty when absent) |
| `analysis` | `rankingMetric` (a `CollaborationMetric` wire value, or null), `includeTeamSize`, `includeBridgeMetrics`, `includeCommunities`, `includePaths` (booleans, or null) |
| `retrieval` | `graphLimit` 1..1000, `vectorLimit` 1..1000, `maxPathDepth` 1..10 (or null) |
| `output` | `includeEvidence`, `includeScores`, `includeUncertainty` (booleans, or null) |
| `mode` | `synchronous` (default) or `asynchronous` |

The bounds are **contract sanity bounds, not runtime capabilities**. Whether the runtime can honour
a value (for example `maxPathDepth` 6 against the Phase 9 path bound of 3, a non-rankable
`rankingMetric`, or an institution constraint) is decided by services and rag, which return a typed
422 and never discard the value silently (D10-D6). A null boolean or limit means "not requested":
the runtime default applies.

*Request reading (a deliberate exception to §6, for this client wire form only).* `Json.parse`
reads the client form: a missing or `null` section is the empty section; a missing or `null`
optional field is null (lists: empty); a missing or `null` `mode` is `synchronous`; `question` is
required. **Unknown keys are rejected at every level** (`unknown key 'x' (allowed: ...)`), and
**duplicate keys are rejected at every level** (`duplicate key 'x'`), so a misspelled or repeated
constraint can never be silently dropped. Integers must be JSON integers within `Int` range; types
are checked; an unknown metric or mode is a read error. Writing follows §6: every key is always
written. So the README example, which has no `mode`, reads as a synchronous request, and every
client form that reads to the same value has one canonical form. The stored records of this section
follow §6 unchanged (every key required on read).

*Request hash (`ApiHashes.requestSha256`).* SHA-256 (64 lowercase hex) of the UTF-8 bytes of
`Json.canonicalLine(request)` (§6.1; the same canonicalization as `answerSha256`, with the uPickle
4.4.3 dependency stated in §5.17, "Serialization dependencies"). Key order, whitespace and omitted
keys do not change it; `mode` does. A content hash, not a stable ID. Frozen value for
`api-query-request.json`: `8ee1b949fb15aa568456ab4ab44a90dcb33b26f417014ccd7a1783b830a0b969`
(recomputed independently with the Python standard library, §9).

**Idempotency (`ApiIdempotencyRecord`, schema version 1).**

| Field | Meaning |
|---|---|
| `keySha256` | `ApiHashes.idempotencyKeySha256(callerScope, key)`: SHA-256 of the §3.1 field encoding of the tag `scholarchain/api-idempotency-key-v1`, `callerScope` and `key` (two length-prefixed string fields). `callerScope` is the non-secret identity of the caller (for example the API key ID or principal), never the raw API key; `key` is the `Idempotency-Key` header, 1..255 visible ASCII characters (`ApiIdempotencyRecord.isValidKey`). **The raw key is never stored.** A content hash with a domain tag, not an ID kind |
| `requestSha256` | the request hash; a repeated key with a different hash is an idempotency conflict (409, services) |
| `runId`, `queryId` | the request run (`run1:`) and its `qp1:` |
| `mode`, `createdAt` | the request mode; ISO-8601 UTC `Z` |
| `httpStatus`, `answerId`, `jobId`, `errorCode` | the outcome needed to replay the response. Asynchronous: `jobId` = `runId`, `httpStatus` 202, the other two null. Synchronous in progress: all four null. Synchronous answered: 200 and `answerId` (`an1:`). Synchronous failed: 400..599 and `errorCode` (an upper-case token, the typed API error code) |
| `provenance` | `SCHOLARCHAIN`, `runId` = the record's `runId`, `sourceRecordIds` contains `queryId` |

No secret material is stored. Expiry of idempotency records is not part of this contract.

**Jobs (`JobState`, `JobRecord`, schema version 1; D10-D3, D10-D4).**

| Field | Meaning |
|---|---|
| `jobId` | the request run ID (`run1:`); equals `provenance.runId` |
| `queryId` | `qp1:` of (`jobId`, `request.question`), recomputed by validation |
| `request`, `requestSha256` | the request (its `mode` is `asynchronous`) and its recomputed hash |
| `state` | `JobState` |
| `stage` | null while `QUEUED`; otherwise optional, one of `JobStages.All` = `plan`, `resolve`, `metrics`, `paths`, `communities`, `semantic`, `evidence`, `synthesis`, `verification`, `audit` (mirrors rag `Stages.All`, the `stageLatencyMs` keys; the two lists must change together) |
| `createdAt`, `updatedAt` | ISO-8601 UTC `Z`; `updatedAt >= createdAt` |
| `attempts` | claims so far, 0..`JobRecord.MaxAttempts` (3); below 3 when `QUEUED`; at least 1 in every other state |
| `leaseOwner`, `leaseExpiresAt` | present **exactly when `RUNNING`**; owner a token; expiry after `updatedAt` |
| `answerId` | `an1:`, present **exactly when `SUCCEEDED`** |
| `error` | `JobError(code, message, retryable)`, present **exactly when `FAILED`**; `code` `[A-Z][A-Z0-9_]*`; `message` `TEXT` of at most 500. The message is fixed text chosen by the failing code, **never user input** (question, constraint values, downstream messages); validation cannot detect that, so it is a producer obligation |
| `version` | 1 when created, plus one on every write: the conditional-update token |
| `provenance` | `SCHOLARCHAIN`, `runId` = `jobId`, `sourceRecordIds` contains `queryId` |

*Job state changes (`ApiValidators.jobUpdate(prev, next)`).* Storage writes `next` with the
condition `version = prev.version`, so two workers can never both win. `jobId`, `schemaVersion`,
`queryId`, `request`, `requestSha256` and `createdAt` never change; `next.version = prev.version +
1`; `updatedAt` never decreases. Allowed changes (`JobState.Allowed`):

- `QUEUED` to `RUNNING` (a claim): `attempts` + 1, with a new lease.
- `RUNNING` to `RUNNING` (stage progress or lease renewal): same `leaseOwner`, same `attempts`, and
  only before the lease expires (`next.updatedAt < prev.leaseExpiresAt`).
- `RUNNING` to `SUCCEEDED` or `FAILED`: same `attempts`.
- `RUNNING` to `QUEUED`: **lease-expiry recovery only**: `next.updatedAt >= prev.leaseExpiresAt`,
  `prev.attempts < MaxAttempts`, same `attempts`. A job whose lease expired after its last allowed
  attempt is recovered to `FAILED` with code `ATTEMPTS_EXHAUSTED` (`JobRecord.AttemptsExhaustedCode`).
- `SUCCEEDED` and `FAILED` are final: no change is allowed.

Recovery finds abandoned jobs with a bounded `Query` (storage, D10-D4); this contract does not fix
the storage key layout.

**Execution trace (`QueryExecutionTrace`, schema version 1; D10-D5).** Keyed by `queryId` (`qp1:`),
with `runId` (`run1:`), `recordedAt` and `SCHOLARCHAIN` provenance (`runId` equal, `sourceRecordIds`
contains `queryId`). Each README explain item that is not already in the plan or the audit record
is a `Traced` value `{availability, values}`:

| Item | Values |
|---|---|
| `retrievalModes` | tokens, in execution order, distinct |
| `queryTemplateIds` | parameterized query-template IDs executed, tokens, distinct |
| `indexesQueried` | tokens, distinct |
| `metadataFilters` | `MetadataFilter(key token, value TEXT of at most 500)`, distinct |
| `scoreComponents` | `ScoreComponent(name, weight)`, sorted by name, distinct; weight finite |
| `retryCounters` | `RetryCounter(dependency, retries >= 0)`, sorted, distinct |
| `cacheCounters` | `CacheCounter(cache, hits >= 0, misses >= 0)`, sorted, distinct |

Tokens are non-empty, without surrounding whitespace or control characters, at most 200
characters. `RECORDED` requires at least one value; `NOT_APPLICABLE` (the activity did not happen)
and `NOT_INSTRUMENTED` (the runtime cannot observe it) require none. So "nothing observed" can only
be expressed by a marker, never by an empty or invented list. **Every value must come from the
actual execution**: never estimated, defaulted, or copied from configuration. Validation checks the
shape. It cannot check that a recorded value happened: that is the producer's (rag's) obligation,
reviewed against the runtime code. Latency, prompt and model versions, evidence IDs and
verification outcomes are read from the plan and `QueryAuditRecord` (§5.17), not duplicated here.

**Evidence index (`EvidenceIndexEntry`, schema version 1).** `evidenceId` (`ev1:`) to `queryId`
(`qp1:`), `bundleId` (`eb1:`), `recordedAt`, and `SCHOLARCHAIN` provenance whose `sourceRecordIds`
contains `bundleId`. `ApiValidators.evidenceIndexAgainstBundle(entry, bundle)` checks that the
bundle and query match and that the evidence ID is an item of the bundle.

*One `ev1:` ID in several bundles.* The `ev1:` formula (§3.5) hashes only `evidenceType`,
`sourceUri`, `workId`, `chunkId` and `graphPath`; score, text and provenance are not inputs.
Identical IDs therefore imply identical **identity** fields, but **not identical content**:

- `score` is query-dependent, and `provenance` (the request run) differs per query;
- `text` is pinned only where an identity input fixes it: `TEXT_CHUNK` (the `ch1:` chunk ID hashes
  the text hash) and `RANKING` (`sourceUri` is the content address of the text, §5.17); for other
  types the text is not hashed and may differ.

First-writer-wins (an index keyed by `evidenceId` alone, written with `attribute_not_exists`) is
sound **for resolution**: an evidence ID resolves to one immutable stored item, the copy in the
first bundle, and that copy has the same identity as every other copy, so every claim that cites
the ID cites the same underlying source record. It is **not** sound for "the score or provenance of
this evidence in query Q". The Evidence API must present the first bundle's item as that bundle's
(with its `queryId` and `bundleId`); the per-query copy is always available through the query's own
bundle. A layout keyed by (`evidenceId`, `queryId`) records every occurrence instead. The record
supports both layouts; the choice belongs to storage.

## 6. JSON wire conventions (uPickle 4.4.3)

Observed and frozen by `JsonSuite` and the contract fixtures:

- Field names are the Scala field names (camelCase). Compact output (`Json.compact`) keeps
  declaration order.
- Every field is always written. Records declare no default values, so nothing is omitted. (The
  D9-1 defaults of `AnswerClaim.assertions`, `AnswerResponse.reasonCodes` and
  `AnswerResponse.abstained`, and their `serializeDefaults` exception, were removed by D9-2, review
  R-C9 M4 option (a): these keys are required on read like every other key; §9.1.)
- `None` is written as `null`; `Some(x)` as `x`. An `Option` field is still a **required key**: a
  missing key is a read error; `null` reads as `None`. Readers never default a missing key to `None`
  (§9.1).
- Enums are their wire strings (§1); unknown strings are rejected on read.
- `Map[String, V]` is a JSON object with string keys.
- `Vector` is a JSON array. Integers are JSON numbers. A `Long` beyond ±2^53 is written as a JSON
  string (uPickle behaviour) and read back from a string or a number.
- A whole `Double` renders without a fraction (`3.0` as `3`) and reads back as `3.0`. NaN and
  infinities are rejected by validation wherever doubles appear.
- Unknown keys are ignored on read. This is not an evolution mechanism by itself: it lets a v1
  reader parse a newer record far enough to reject it with `unsupported schema version N` (§9.1).
- **Canonical rendering** (`Json.canonical`, used for frozen bytes): uPickle's JSON tree with every
  object's keys sorted by Java `String` order (all ScholarChain keys are ASCII), two-space indentation,
  `ujson` number and string rendering, and a final newline. Equal values give identical bytes,
  independent of map iteration order.
- `Json.parse` never throws: errors carry the JSON path (for example
  `JSON error at $.verificationStatus: ...`). `Json.parseValidated` parses then validates.

### 6.1 Curated JSON Lines envelope (Phase 4, P4-8; approved 2026-11-08 (G2))

- **Line form** (`Json.canonicalLine`): the §6 canonical tree (every object's keys sorted) written
  with no insignificant whitespace and no line terminator; the writer appends exactly one `\n`
  after every record, including the last. UTF-8 without a byte-order mark; non-ASCII text is not
  escaped; `ujson` escapes every control character, so a record never contains a raw line break.
  Parsing a line with `Json.parse` gives back an equal value (tested for every frozen example).
- **Files** (`JsonLinesFiles`): part files `part-r-NNNNN.jsonl.gz` (five-digit zero-padded
  partition number, 0..99999), gzip, one gzip stream per file (Hadoop `GzipCodec` compatible). An
  empty partition is an empty part file or no file; readers accept both.
- **Order**: inside one part file, lines are sorted byte-wise (UTF-8) by the record key
  (`RecordKeys`: `WorkRecord` `sourceRecordId`; `AuthorMention` and `MentionAuthorship`
  `mentionId`; `MentionTeam` `sourceWorkId`; `MentionPairCandidate` `pairId`; `MatchCandidate`
  `candidateId`; `Venue`, `Institution`, `Topic` their IDs; `UnsupportedIdentifier`
  `<sourceRecordId> <fieldPath>`, §5.6; `SourceWorkAttributes` `sourceWorkId`, §5.7, P4-l,
  approved 2026-11-08 (P4-l); and, approved 2026-11-12 (D1): `ExactIdentifierOccurrence`
  `<namespace>:<value> <sourceRecordId> <fieldPath>`, §5.8; `PersonRecord` `sourceRecordId`, §5.9;
  `SourceWorkTopic` `<sourceWorkId> <fieldPath>`, §5.10; `SourceMentionAttributes` `mentionId`,
  §5.11). A key is unique in one output directory
  and never spans two part files (Hadoop partitions by it).
  **`exact-identifiers` is partitioned by its `<namespace>:<value>` prefix**
  (`RecordKeys.exactIdentifierPartition`), not by the whole key, so every occurrence of one
  identifier in one output directory is in one part file (D1, approved 2026-11-12); because a space
  sorts before every character a key part can hold, those lines are also contiguous in the file.
- **Completion**: an empty `_SUCCESS` file is written last in every output directory (the job's
  output committer). A directory without it is incomplete and must not be read. Names starting with
  `_` or `.` are not data.
- **Run manifest**: each run writes one `RunManifest` (§3.7, reused unchanged; `stage` for example
  `hadoop-ingest`) as one canonical JSON line plus `\n`, uncompressed, at
  `CuratedLayout.runManifest(root, runId)` (§6.2), once, never rewritten. Its `inputs` are the
  source snapshots and URIs read; its `parameters` carry the §8.1 values used.
- **Spark (Phase 6)**: read a directory with the JSON reader (gzip is detected by extension), only
  after `_SUCCESS` exists; the Hive-style segments `source=`, `snapshot=`, `run=` become partition
  columns. Parse with the core codecs (or an equivalent schema) and validate; never re-parse raw
  datasets.

### 6.2 Curated output layout (Phase 4, P4-6; approved 2026-11-08 (G2), with conditions G2-5(a) and G2-5(b))

`CuratedLayout` (version `curated-layout-v1`) renders, for any Hadoop FileSystem root URI:

```text
{root}/curated/{record-type}/source={source_key}/snapshot={label}/run=run-<uuid>/
```

- Source-normalized records (`works`, `author-mentions`, `venues`, `institutions`, `topics`,
  `unsupported-identifiers`, `source-work-attributes` (§5.7, P4-l, approved 2026-11-08 (P4-l)),
  and, approved 2026-11-12 (D1), `exact-identifiers` (§5.8), `person-records` (§5.9),
  `work-topics` (§5.10) and `source-mention-attributes` (§5.11)):
  `source` = the dataset manifest key, `snapshot` = its S3a label (`sourceNormalized`; `SCHOLARCHAIN`
  rejected).
- Derived records (`mention-teams`, `mention-authorships`, `mention-pair-candidates`,
  `match-candidates`, `run-manifests`): `source=scholarchain`, `snapshot=run-<uuid>` (S3a), equal to
  the `run=` segment (`derived`).
- Root (`validateRoot`): absolute hierarchical URI, lower-case scheme, no query, fragment,
  whitespace, trailing `/`, `:` in the path, or empty/`.`/`..` segment, also when the dots are
  percent-encoded (`%2E`, any case: `%2E%2E`, `.%2E`, `%2E`), and no encoded path separator
  (`%2F`, `%5C`), the same check as `AbstractRefs.dotSegmentError` (C1C2R3); other
  percent-encodings, such as `%20` or `%25`, stay legal; never rewritten. Examples:
  `file:///tmp/out`, `s3a://bucket`, `hdfs://namenode:8020/x`. Record types match `[a-z][a-z0-9-]*`.
- Every segment the renderer adds is colon-free, and equal inputs render equal paths (tested).
  Colon-free paths are a ScholarChain interoperability convention, not a storage-system rule: S3
  object keys may contain `:` (see "Reconciliation" below).
- `StorageConfig.prefix` and `runPrefix` (§8) are unchanged.
- Not part of this layout: the `rejects/`, `reports/` and `_work/` directories beside `curated/`
  and their formats (`reject-v1`, `field-diagnostic-v1` and the other hadoop report formats and
  policies) are hadoop-owned (`modules/hadoop/HADOOP.md`, "Hadoop-owned directories"), are not core
  contracts, and are not Spark inputs.

**Reconciliation.** README line 2269 recommends `s3://scholarchain-curated/works/snapshot=…/run_id=…/`
and shared contract S3 gives `s3://{bucket}/{zone}/{source_key}/snapshot={snapshot}/`. This layout
keeps S3's zone segment, source key and `snapshot=` label, and the README's record-type-first
grouping, with three deliberate differences: (1) `run=run-<uuid>` instead of `run_id=`, because a
run ID `run1:<uuid>` contains `:`, and ScholarChain's colon-free path convention (shared contract
S3a for labels, plus this renderer for every segment it adds) keeps `:` out of every path segment.
S3 object keys may contain `:`, and S3A does not categorically forbid it; the convention is kept
for interoperability (Hadoop `Path` parsing, which can read a `:` in a relative segment as a URI
scheme separator; partition discovery; command-line and other tooling), not because a storage
system prohibits it (G2-5(b), 2026-11-08); (2) an explicit `source=`
segment, because two sources can share a snapshot label (for example the same ISO date); (3) the
record type comes before the source, so Spark reads one record type across sources and snapshots
with partition discovery. The zone root comes from configuration (§8.1), so the curated bucket of
S3 (`scholarchain.storage.curated-bucket`) maps to `{root}` = `s3a://<curated bucket>`. These are
refinements of S3 for the Hadoop curated output, listed for sign-off (§10.2).

### 6.3 Reading rule for JSON Lines record folders (Phase 6, D4-3; approved 2026-11-21 (G6-0, DP-4/DP-6))

A reader of a JSON Lines record folder, curated (§6.2) or entity-resolution (§6.5):

- requires `_SUCCESS` in the folder; a folder without it is incomplete and is not read;
- reads **every** non-hidden regular file whose name ends in `.jsonl.gz`; names starting with `_`
  or `.` are not data;
- requires **no** particular part-file name: `part-r-NNNNN.jsonl.gz` (Hadoop),
  `part-00000.jsonl.gz` and `resolved-works.jsonl.gz` (entity resolution) are all data files.

Pure helpers (`JsonLinesFiles`): `isDataFile(name)`, `dataFiles(names)` (sorted byte-wise,
distinct) and `readableDataFiles(names)` (Left without `_SUCCESS`). The caller lists the folder
and passes the names of its regular files.

### 6.4 Run completion marker (`RunComplete`, format `run-complete-v1`; Phase 6, D4-4; approved 2026-11-21 (G6-0, DP-4/DP-6))

`_RUN_COMPLETE.json` (`RunCompletion.FileName`) marks a finished run folder
(`layout/RunCompletion.scala`, record in `model/GraphRecords.scala`). Fields:

| Field | Meaning |
|---|---|
| `format` | exactly `run-complete-v1` |
| `runId` | the run (`run1:`) |
| `stage` | the producing stage, `[a-z][a-z0-9-]*` (for example `entity-resolution`, `graph`) |
| `parentRunIds` | the runs read, sorted (byte-wise UTF-8), distinct, never the run itself |
| `policyVersions` | `Map[String, String]` of the policy versions applied |
| `codeVersion` | the producing code version (non-blank) |
| `files` | `RunCompleteFile(path, bytes, sha256, records: Option[Long])`, one per file of the run except the marker itself |

- `path` is relative to the run folder, uses `/`, has no empty, `.` or `..` segment, and the
  `files` list is sorted by `path` byte-wise, distinct. `sha256` is the file's SHA-256 in lowercase
  hex. `records` is the line count for JSON Lines files (`.jsonl`, `.jsonl.gz`, counted after
  decompression) and `None` (null) for every other file. `_SUCCESS` files are listed.
- **Line count (review R-E1 finding 2; work order C1C2R2).** The `records` count of a JSON Lines
  file is the number of `\n`-terminated lines of its decompressed content, plus 1 if that content
  is non-empty and does not end in `\n`. Empty content counts 0; `\r` is not a line end (a CRLF
  line counts once, by its `\n`); blank lines count. `RunCompletion.countLines(bytes)` (pure, on
  decompressed bytes) is the one definition every writer uses.
- **No timestamps**, so equal outputs give byte-identical markers.
- Wire form: canonical JSON (`Json.canonicalLine`), one line plus `\n` (`RunCompletion.render`;
  `RunCompletion.parse` requires exactly that).
- Pure functions: `RunCompletion.build(runId, stage, parentRunIds, policyVersions, codeVersion,
  listing, markerPath)` sorts and validates (the marker's own entry is dropped);
  `RunCompletion.verify(marker, listing, markerPath)` returns every mismatch (`Missing`, `Extra`,
  `Size`, `Hash`, `Count`), sorted by path; empty means the listing verifies.
- **Writer rules.** The marker is written **last**, after every `_SUCCESS`. On a local file system
  it is written to a temporary file in the run folder and renamed into place; on S3 it is the last
  object written. A run folder is never changed after its marker exists.
- **Reader rule.** A reader refuses a run folder without a valid marker, or whose listing does not
  verify against it (any mismatch).
- For the graph layout (§6.6) the marker lives at `{root}/graph/run=run-<uuid>/_RUN_COMPLETE.json`
  and its paths are relative to `{root}/graph/` (`GraphLayout.markerBase`): it lists every file of
  the run, that is every file under a folder with the segment `run=run-<uuid>`;
  `markerPath` = `run=run-<uuid>/_RUN_COMPLETE.json` (`GraphLayout.markerRelativePath`).

### 6.5 Entity-resolution layout (`ResolutionLayout`, version `er-layout-v1`; D4-2) and the Phase 6 discovery rule (D4-5); approved 2026-11-21 (G6-0, DP-4/DP-6)

`ResolutionLayout` renders the layout the entity-resolution runner already writes
(`modules/entity-resolution/ER.md` §11.2 and §13.5; `ResolveRun.DerivedDir` and the file-name
constants), unchanged:

```text
{root}/derived/entity-resolution/run=run-<uuid>/          (run ID run1:<uuid>)
  match-decisions/  resolved-decisions/  canonical-researchers/  authorships/  resolved-works/
  run-manifest.json  summary.json  coverage.json  conflict-groups.json  cluster-report.json
  _RUN_COMPLETE.json
```

Each record folder holds JSON Lines data files (today `part-00000.jsonl.gz`, and
`resolved-works.jsonl.gz` in `resolved-works/`) and `_SUCCESS`; §6.3 reads them by rule, not by
name. The root is validated like `CuratedLayout.validateRoot` (§6.2). Phase 6 reads
`canonical-researchers/`, `authorships/` and `resolved-works/` (D4-1), never clusters again, and
reads the Hadoop curated output (§6.2) for mention pairs and teams.

**Discovery rule (D4-5).** Phase 6 takes explicit roots and run IDs (the Hadoop curated root and run,
the entity-resolution root and run), never "latest", and checks before reading anything:

1. `_SUCCESS` in every input folder (§6.1, §6.3);
2. that the entity-resolution run manifest (`run-manifest.json`, a core `RunManifest` with stage
   `entity-resolution`) records the given Hadoop run ID in **`parentRunIds`** (the entity-resolution
   writer sets `parentRunIds = Vector(hadoopRunId)`; the `parameters` entry `arg.hadoop-run` holds the
   argument as typed and is not the check);
3. the expected policy versions in the manifest's `policyVersions` (for example `resolved-works` =
   `er-resolved-works-v1`, `authorship`, `cluster`);
4. the `_RUN_COMPLETE.json` marker: valid, of the given run, and verifying against the folder
   listing (§6.4).

Any failure stops the run and writes no output. `GraphValidators.discoveryErrors` decides checks 2
and 3 and the marker's validity from the records; `_SUCCESS` and `RunCompletion.verify` need the file
listing and are applied by the Spark code, which implements this rule.

### 6.6 Graph layout (`GraphLayout`, version `graph-layout-v1`; Phase 6, D6-1; approved 2026-11-21 (G6-0, DP-4/DP-6))

```text
{root}/graph/<family>/type=<type>/window=<label>/run=run-<uuid>/
{root}/graph/run=run-<uuid>/run-manifest.json
{root}/graph/run=run-<uuid>/_RUN_COMPLETE.json
```

- `<family>`: `nodes`, `edges`, `metrics`, `path-evidence`, `semantic-summaries`,
  `integrity-violations`, `load-manifests`, `exports`.
- `<type>`: `[a-z][a-z0-9-]*`; documented types `researcher`, `work`, `topic`, `venue`,
  `institution`, `author-mention`, `authored`, `resolves-to`, `coauthored-with`, `has-topic`,
  `published-in`, `affiliated-with`, `researcher-collaboration`, `components`, `component-summary`,
  `communities`, `cross-community-edges`, `bridges`, `kcore`, `path-length`, `temporal`,
  `temporal-membership`, `neptune-csv` (`GraphLayout.Types`; the set is open).
- `TemporalChange` rows go to `metrics/type=temporal/window=<toWindow>/` and
  `TemporalMembershipChange` rows (DR6-1 option A) to
  `metrics/type=temporal-membership/window=<toWindow>/`: the window segment of both is the row's
  `toWindow`.
- `<label>`: a §5.13 window label, or `all` for a table that is not windowed (nodes and the
  unwindowed edge types).
- Rendered and validated like `CuratedLayout`: the root by `validateRoot`, every added segment
  colon-free, equal inputs give equal paths (tested).

**Reconciliation with README :2279-2293.** The README sketches `s3://scholarchain-graph/` with
`nodes/type=researcher/run_id=.../`, `metrics/type=researcher_collaboration/window=.../run_id=.../`
and `path-evidence/window=.../run_id=.../`. This layout keeps the families, the `type=` and
`window=` segments and their order, with three deliberate differences: (1) `run=run-<uuid>` instead
of `run_id=`, because a run ID `run1:<uuid>` contains `:` and the colon-free path convention of §6.2
keeps `:` out of every segment (a convention for interoperability, not a storage rule); (2) type
values use `-` (`researcher-collaboration`, `coauthored-with`), as record types do in §6.2;
(3) every folder has `type=` and `window=` (`path-evidence/type=path-evidence/window=…`,
`window=all` for unwindowed tables), so one partition scheme fits every family. The graph bucket
maps to `{root}` = `s3a://<graph bucket>`.

### 6.7 Parquet mapping (Phase 6, D6-1; approved 2026-11-21 (G6-0, DP-4/DP-6))

Phase 6 writes the §5.12-§5.16 records (and the core records it reuses) as Parquet:

- column names = the JSON field names (§6);
- `Int` → int32, `Long` → int64, `Double` → double, `Boolean` → boolean, `String` → string, enums →
  string holding the wire value (§1);
- `Option[X]` → nullable column of X's type. Non-`Option` fields are required **in content**: the
  core validator (§7.2) checks every record, so no such field is null, before the record is
  written. The Spark Parquet writer marks every column nullable in the physical schema, so readers
  must not rely on the physical nullability flag (review R-S1 F4);
- `Vector[X]` → array (list) of X;
- `Map[String, V]` → map of string to V (`Map[String, String]` → map<string, string>,
  `Map[String, Int]` → map<string, int32>), unless the record says otherwise;
- nested case classes (`Provenance`, `SnapshotRef`, `RunCompleteFile`, `HopCount`, `LoadFile`) →
  struct with their JSON fields, mapped by the same rules.

A Parquet row and the JSON record of the same value carry the same information; readers that need
the JSON form re-encode with the core codec.

`TemporalMembershipChange` (DR6-1 option A), by the rules above, in field order:

| Column | Parquet type | Null in content |
|---|---|---|
| `researcherId` | string | never |
| `schemaVersion` | int32 | never (1) |
| `fromWindow`, `toWindow` | string | never |
| `measure` | string (wire value of `TemporalMembershipMeasure`) | never |
| `fromValue`, `toValue` | double | when the researcher is absent from that window (never both) |
| `delta` | double | unless both `fromValue` and `toValue` are set |
| `overlap` | double | always, except for `COMMUNITY_MEMBERSHIP_JACCARD` with both values set |
| `comparabilityNote` | string | never |
| `policyVersion` | string | never |
| `provenance` | struct (`Provenance`, §5.1) | never |

### 6.8 Neptune CSV (Gremlin bulk-load format; Phase 6, D6-1; approved 2026-11-21 (G6-0, DP-4/DP-6))

- Vertex files: columns `~id,~label` plus typed property columns `<name>:<Type>(single)`; edge
  files: `~id,~from,~to,~label` plus typed columns `<name>:<Type>`. Types used: `String`, `Int`,
  `Long`, `Double`.
- **Cardinality (ruling O3 F7):** every vertex property column declares `(single)` cardinality, as
  in `name:String(single)`, so reloading a vertex does not add a second value to the default `set`.
  Edge property columns carry no cardinality suffix (edge properties are always single in the
  Gremlin bulk-load format).
- **Reload limits (review R-C1C2-2 finding 2; for Phase 7).** Whether a reload **replaces** an
  existing single-cardinality value depends on the bulk loader's `updateSingleCardinalityProperties`
  request parameter, which Phase 7 sets; this is to be verified against AWS documentation by
  Phase 7. An empty cell cannot clear a value that is already loaded (an empty cell writes nothing),
  so Phase 7 must load each run into a fresh graph or clear stale properties before loading.
- `~id` = the node's stable ID, or the edge's `ge1:` ID; `~label` = the `GraphNodeType` or
  `GraphEdgeType` wire value (`Researcher`, `Work`, `COAUTHORED_WITH`, `AUTHORED`, …); `~from` and
  `~to` = the endpoint node IDs (`COAUTHORED_WITH` in canonical order, §4).
- One header row; RFC 4180 quoting (a field with a comma, a double quote, CR or LF, or leading or
  trailing space is quoted, embedded quotes doubled; `NeptuneCsv.field`, `NeptuneCsv.row`); rows end
  in CRLF; UTF-8 without a byte-order mark. An empty cell means the property is absent (no value
  is written for it; an empty string is never a property value).
- Exact columns (`NeptuneCsv`):

| File | Columns |
|---|---|
| Researcher vertices | `~id,~label,displayName:String(single),identityStatus:String(single),mentionCount:Long(single),orcid:String(single),policyVersion:String(single),runId:String(single)` |
| Work vertices | `~id,~label,title:String(single),year:Int(single),teamSize:Int(single),sourceWorkCount:Int(single),policyVersion:String(single),runId:String(single)` |
| `COAUTHORED_WITH` edges | `~id,~from,~to,~label,windowLabel:String,jointPublicationCount:Long,firstCollaborationYear:Int,lastCollaborationYear:Int,supportingWorkIds:String,supportingWorksRef:String,ambiguousWorkCount:Long,excludedUndatedWorkCount:Long,coauthorEdgeId:String,policyVersion:String,runId:String` |
| `AUTHORED` edges | `~id,~from,~to,~label,authorshipId:String,mentionId:String,position:Int,confidence:Double,policyVersion:String,runId:String` |

Other vertex and edge files follow the same rule with the §5.16 property keys. `supportingWorkIds`
keeps the §5.2 form (work IDs separated by one space). The export goes to
`{root}/graph/exports/type=neptune-csv/window=<label>/run=run-<uuid>/` and is listed in a
`LoadManifest` with target `NEPTUNE`.

## 7. Validation rules

`Validation.validate(record)` returns `Right(record)` or `Left(all errors)`; each error has a JSON path
and message. No exceptions for invalid input; errors accumulate.

Common to every record:

- `schemaVersion` supported (`{1}`); provenance meets §5.1: snapshot label valid, `sourceRecordIds`
  non-empty with every entry in the normalized form of §2.1, `runId` a valid `run1:` ID, provenance
  `schemaVersion` supported **and equal** to the record's, `upstreamSnapshots` labels valid,
  `policyVersion` non-blank when present, the `SCHOLARCHAIN` rules.
- Missing provenance is a JSON read error (`provenance` is a required key).
- Every stored ID has the right kind and syntax (§3.8); every ID whose inputs are in the record is
  **recomputed** and must match (`edgeId`, `authorshipId`, `decisionId`, `evidenceId`, `bundleId`,
  `queryId`, `claimId`, `answerId`, author `mentionId`s inside a `WorkRecord`, `sr1:` researcher IDs
  from their anchor).
- Unicode: sorted-and-distinct lists and pair order compare NFC forms (§4).
- Confidence: finite and within [0, 1] (0 and 1 allowed; NaN and infinities rejected).
- Years: 1000..9999; every window and year pair: start <= end.
- Required strings non-blank; tokens (IDs, codes) non-empty without surrounding whitespace; map keys
  non-empty tokens; URIs absolute; timestamps ISO-8601 UTC ending in `Z`.

Per record:

- `WorkRecord`: `sourceRecordId` in the normalized form of `source` (§2.1); DOI and arXiv ID in
  normalized form; a `w1:doi:` work ID requires the same `doi`;
  author positions are exactly 1..n in order; each author's `workId` equals the work's; provenance
  `sourceType` equals `source`, and `sourceRecordIds` contains `sourceRecordId`.
- `AuthorMention`: position >= 1; ORCID normalized with a valid check character; external IDs in a
  known namespace and normalized.
- `CanonicalResearcher`: `r1:orcid:` IDs must have an `orcid` anchor and `orcid` field equal to the
  ID's ORCID; `sr1:` IDs must equal the hash of their anchor; `mentionIds` non-empty, sorted, distinct.
- `AuthorshipRecord`: position >= 1; confidence in [0, 1].
- `PublicationTeam`: researcher IDs sorted and distinct; `authorCount` >= 1 and >= resolved count.
- `CoauthorPairCandidate`: canonical pair, no self-pair; `workIds` and `undatedWorkIds` each sorted,
  distinct and valid work IDs, disjoint, and not both empty; `firstYear` and `lastYear` are both set
  (years 1000..9999, `firstYear <= lastYear`) exactly when `workIds` is non-empty, and both null
  otherwise.
- `CoauthorEdge`: canonical pair; window start <= end; `jointPublicationCount` >= 1;
  `firstCollaborationYear <= lastCollaborationYear`, both inside the window; listed works non-empty,
  sorted, distinct; when `workIdsComplete`, count equals the number listed; otherwise count exceeds it
  and `supportingWorksRef` is required; `excludedUndatedWorkCount` >= 0.
- `ResearcherMetrics`: counts >= 0; doubles finite and >= 0 (bridge score finite); distinct coauthors
  and maximum team size <= total occurrences; no publications implies zero occurrences and average;
  otherwise average = total / publications (relative tolerance 1e-9); coreness >= 0; window start <=
  end; component ID non-blank; `excludedUndatedWorkCount` >= 0.
- `Institution`: country code `^[A-Z]{2}$`. `Topic`: not its own parent.
- `MatchDecision`: source and target are ScholarChain stable IDs and differ; features finite; `reasonCodes` non-empty; `runId`
  equals provenance `runId`. **DBLP-PID equality (review 03 R3-L1):** when the source or the
  target is an author mention (`am1:`), no feature key, rule or reason code may assert DBLP-PID
  equality (§3.6). A token asserts it when its letters and digits, lower-cased with `Locale.ROOT`,
  contain `dblppid` (`Validators.assertsDblpPidEquality`; for example `dblpPidEqual`,
  `exact-dblp-pid`, `DBLP_PID_MATCH`). Each offending token is reported at its path
  (`$.features.<key>`, `$.rulesFired[i]`, `$.reasonCodes[i]`) with
  `'<token>' asserts DBLP-PID equality, but '<am1 ID>' is an author mention, and the supported
  DBLP mention source, the bulk XML (dblp.xml under dblp.dtd), supplies no author PID, so PID
  equality cannot be evidence for it (CONTRACTS.md section 3.6); name equality is separate
  evidence, not PID evidence; cite the DBLP person record as src1:dblp:homepages/<pid>`. The rule
  does not prescribe how a mention is linked. Between two researchers the rule does not apply,
  because whether both carry the PID is not visible in the decision alone. The rule cannot see the
  source format, because `am1:` hashes `sourceType`, not the format (deferred item X1).
- **Entity-resolution-attached PID citation (audit 05 finding 6;
  `Validators.attachedPidCitationErrors`).** Applies to `AuthorMention` (`sourceAuthorIds`),
  `CanonicalResearcher` (`identityAnchor`, `externalIds`), and `Venue`, `Institution` and `Topic`
  (`externalIds`), including mentions inside a `WorkRecord`. When the record's provenance is
  `SCHOLARCHAIN` and it carries a `dblp-pid`, its provenance `sourceRecordIds` must contain an
  `md1:` ID. For each distinct carried PID, they must also contain a `src1:dblp:homepages/<pid>`
  reference whose `StableIds.dblpPidOfPersonRecord` equals that PID. Errors are reported at
  `$.provenance.sourceRecordIds`, with these messages:
  - `a SCHOLARCHAIN record that carries a dblp-pid (at <paths>) carries an
    entity-resolution-attached PID, so its provenance sourceRecordIds must cite the md1: match
    decision that attached it (CONTRACTS.md section 3.6)`
  - `a SCHOLARCHAIN record that carries dblp-pid '<pid>' (at <paths>) must cite the DBLP person
    record src1:dblp:homepages/<pid> in its provenance sourceRecordIds (CONTRACTS.md section 3.6);
    cited person records yield: <PIDs or none>`

  A `dblp-pid` under any other provenance is source-supplied and is not checked by this rule. The
  rule checks that the citations are present and agree with the PID. It cannot check that the
  cited `md1:` decision exists or concerns this record, which needs the decision record.
- `GraphNode`: `nodeId` kind matches `nodeType`.
- `GraphEdge`: endpoint kinds per §5.2; undirected endpoints canonical; directed edges no self-loop;
  `sourceEvidenceIds` non-empty, sorted, distinct, each accepted by `StableIds.sourceEvidenceError`
  (the rule `graphEdge` also applies); `COAUTHORED_WITH` properties per §5.2, including the parsed
  `supportingWorkIds`.
- `EvidenceItem`: score finite; `TEXT_CHUNK` needs `chunkId` and `text`; `GRAPH_PATH` needs a
  non-empty `graphPath`; `WORK_METADATA` and `AUTHORSHIP` need `workId`; a `COAUTHOR_EDGE` `graphPath`,
  when present, is exactly two endpoints in canonical order (never swapped); a `RANKING` item
  carries a valid ranking record (§5.17, §7.3; D9-2).
- `EvidenceBundle`: evidence IDs distinct; items valid.
- `QueryPlan`: steps non-empty; window both set or both null, start <= end; every step parameter key
  allowlisted and every value in its key's format (Phase 9, §5.17, §7.3).
- `AnswerClaim` and `AnswerResponse` (H9-2): `VERIFIED`, `PARTIALLY_SUPPORTED` and `CONFLICTING`
  need evidence; every status other than `VERIFIED` needs an `uncertainty` statement; an answer is
  `VERIFIED` only with at least one claim and every claim `VERIFIED`; claim ordinals 0..n-1 and
  `queryId` equal to the answer's. Phase 9 additions in §7.3 (assertions, abstention).
- `RunManifest`: `stage` matches `^[a-z][a-z0-9-]*$`; inputs non-empty, with valid snapshots (a
  `SCHOLARCHAIN` input is `run-<uuid>`) and absolute URIs; no run is its own parent; provenance is
  `SCHOLARCHAIN` with the same run ID, and its `sourceRecordIds` are the sorted, distinct `ds1:` IDs
  of the inputs.

### 7.1 Validation of the Phase 4 records (approved 2026-11-08 (G2); the `SourceWorkAttributes` rule approved 2026-11-08 (P4-l))

Common rules (§7) apply. In addition:

- `MentionTeam`, `MentionAuthorship`, `MentionPairCandidate`: `source` is a dataset source (not
  `SCHOLARCHAIN`); `sourceRecordId` is in §2.1 normal form; `sourceWorkId` is recomputed; `workId`
  is a work ID; years 1000..9999; provenance is `SCHOLARCHAIN`, its `sourceRecordIds` contain the
  `sourceWorkId`, and its `upstreamSnapshots` list a snapshot of `source`.
- `MentionTeam`: `authorCount` >= 0 and equal to the number of `mentionIds`; mention IDs distinct;
  `mentionIds[i]` recomputed as `am1(source, sourceRecordId, i + 1)` (so order and uniqueness are
  checked).
- `MentionAuthorship`: `authorCount` >= 1; `position` in 1..`authorCount`; `mentionId` recomputed
  from (`source`, `sourceRecordId`, `position`).
- `MentionPairCandidate`: `teamSize` >= 2; both positions in 1..`teamSize` and different; canonical
  pair (a self-pair or wrong order is rejected, never swapped); each mention recomputed from its
  position; `pairId` recomputed.
- `MatchCandidate`: side kinds per `candidateKind` (§1), canonical order for symmetric kinds, no
  self-pair, a person-record reference on the right of `MENTION_PERSON_RECORD`; `blockKeys`
  non-empty, each valid (§2.3), sorted and distinct; `features` non-empty, keys non-empty tokens,
  values finite (NaN and infinities rejected); `featureSetVersion` a token; provenance
  `SCHOLARCHAIN` citing both `leftId` and `rightId`; `candidateId` recomputed. When a side is an
  `am1:` mention, a feature key that asserts DBLP-PID equality (the §7 `dblppid` token rule) is
  rejected.
- `MatchCandidate` **decision-word rule** (P4-2 boundary; review A n5;
  `Validators.decisionLikeFeatureName`): the reserved words are `score`, `decision`, `threshold`,
  `confidence`, `probability`, `match` and their plurals (`Validators.DecisionWords`). A feature
  name is rejected when (1) any of its words is reserved, where words are split at every character
  that is not a letter or digit and at camel-case boundaries (lower-case or digit followed by
  upper-case; and before the last capital of a capital run followed by a lower-case letter), then
  lower-cased with `Locale.ROOT` (`featureNameWords`); or (2) its letters and digits, lower-cased,
  end in a reserved word. So `score`, `matchScore`, `name_match`, `isMatch`, `scoreDelta`,
  `MATCH_PROBABILITY`, `matchscore` and `NAMEMATCH` are rejected; `nameExact`,
  `titleTokenJaccard`, `yearDistance`, `doiEqual` pass. Rule (2) knowingly over-rejects names such
  as `yearMismatch` or `underscore`; the Hadoop stage picks another name. Scores, thresholds and
  decisions belong to entity resolution (`MatchDecision`), which this rule does not touch.
- `UnsupportedIdentifier` (§5.6): `source` a dataset source; `sourceRecordId` in §2.1 normal
  form; `fieldPath` non-empty, no whitespace or control character, no leading `/`; `rawNamespace`
  and `rawValue` non-blank; `UNSUPPORTED_NAMESPACE` needs a null `coreNamespace` and a label that
  is not a §2 key (case-insensitive, after `strip`); `INVALID_FOR_NAMESPACE` needs a known
  `coreNamespace` under which `rawValue` fails to normalize; provenance `sourceType` equals
  `source` and its `sourceRecordIds` contain `sourceRecordId`.
- `SourceWorkAttributes` (§5.7; **P4-l, approved 2026-11-08 (P4-l)**): `source` a dataset
  source; `sourceRecordId` in §2.1 normal form; `sourceWorkId` recomputed as `sw1(source,
  sourceRecordId)` (so the key is consistent with `source` and `sourceRecordId`); `workId` a work
  ID; `recordType` non-empty without whitespace or control characters; every `links` entry and
  `url` (when present) non-empty without whitespace (Java whitespace or a Unicode space separator,
  including U+00A0) or control characters; `venueText` non-blank when present; `crossrefKey` a
  token when present (a DBLP key without surrounding whitespace is its own §2.1 normal form);
  `publtype` a token when present; `sourceModified` an ISO-8601 calendar date `YYYY-MM-DD` when
  present (`2026-02-30` rejected); provenance `sourceType` equals `source` and its
  `sourceRecordIds` contain `sourceRecordId`. The record has no abstract or other copyrighted text
  field; its field set is pinned in `field-sets.json`. No other validator changed.

The D1 rules (**approved 2026-11-12 (D1)**). Each of the four records is source-normalized:
`source` is a dataset source (not `SCHOLARCHAIN`); `sourceRecordId` is in its §2.1 normal form;
provenance `sourceType` equals `source` and its `sourceRecordIds` contain `sourceRecordId`
(message `<what>: provenance must be <SOURCE>`, where `<what>` is `an identifier occurrence is
read from its source`, `a person record is read from its source`, `a work-topic link is read from
its source` or `source mention attributes are read from their source`; and `must contain the
record '<sourceRecordId>'`). A `fieldPath` (§5.6
convention, `path-segment-v1`) is non-empty, without whitespace (Java whitespace or a Unicode
space separator) or control characters, and does not start with `/`. No other validator changed.

- `ExactIdentifierOccurrence` (§5.8): `namespace` a §2 key; `value` normalizes to itself under it
  (else `not in normalized form (expected '<normal form>')`); `RECORD_ID`: `namespace` is the
  source's §2.1 namespace and `value` equals `sourceRecordId`; `AUTHOR_ID`: `orcid`, `openalex`
  (letter `A`) or `dblp-pid`; `WORK_ID`, `RELATED_WORK_ID`, `CLAIMED_WORK_ID`: `doi`, `arxiv`,
  `dblp` or `openalex` (letter `W`); `CLAIMED_WORK_ID` only when `source` is a person-record source
  (v1: `ORCID`); `WORK_ID` and `AUTHOR_ID` not on a person-record source; `sourceWorkId` null for
  a person-record source, otherwise set and recomputed as `sw1(source, sourceRecordId)`;
  `position` and `mentionId` both set for `AUTHOR_ID` (`position` >= 1, `mentionId` recomputed as
  `am1(source, sourceRecordId, position)`) and both null for every other relation.
- `PersonRecord` (§5.9): `source` is `ORCID` (`person records support source ORCID only in v1`);
  `sourceRecordId` a valid ORCID iD in normal form; `givenNames` and `familyName` non-blank when
  present; `rawName` non-blank; `normalizedName` equals `TextNormalization.name(rawName)`
  (`name-norm-v1`); every employment organization non-blank; each claimed work: `title` non-blank
  when present, `year` 1000..9999 when present, every external ID in a known §2 namespace (any of
  them) and in its normal form, exactly one relationship per external ID, each non-empty and
  without whitespace or control characters. Only the work-namespace IDs become occurrences (§5.9).
- `SourceWorkTopic` (§5.10): `sourceWorkId` recomputed as `sw1(source, sourceRecordId)`; `workId`
  a work ID; `topicId` a `tp1:` or `tpf1:` ID when present; `label` non-blank; `sourceScore` finite
  when present (NaN and infinities rejected).
- `SourceMentionAttributes` (§5.11): `position` >= 1; `mentionId` recomputed as `am1(source,
  sourceRecordId, position)`; `workId` a work ID; `givenName`, `familyName`, `sourceDisplayName`
  and `positionLabel` non-blank when present; every `affiliationTexts` entry non-blank.

### 7.2 Validation of the Phase 6 records (approved 2026-11-21 (G6-0, DP-4/DP-6))

`validation/GraphValidators.scala` holds the validators of every §5.12-§5.15 record and of
`RunComplete` (§6.4); import `GraphValidators.given` beside `Validators.given`. The rules are listed
with each record (§5.12, §5.14, §5.15, §6.4). Common to the §5.15 records: schema version 1,
provenance per §7 with `sourceType` `SCHOLARCHAIN`, a non-blank `policyVersion`, window labels per
§5.13, researcher IDs `r1:` or `sr1:`, and every ID with inputs in the record recomputed (`pe1:`
with `maxHops`, `ss1:` from the full `text` and `evidenceIds`; `CrossCommunityEdge` has no ID).
`ResearcherMetricsV2` uses
`Validators.versionedProvenance` with supported versions {2}; `Validators.provenance` and every v1
rule are unchanged (the refactor only threads the supported set through). Every rule has a failing
case asserting its path and message in `Phase6ContractSuite` or `Phase6LayoutSuite`. The
`TemporalMembershipChange` cases (DR6-1 option A) assert the complete error list literally, and
each rejection fires on its own.

### 7.3 Validation of the Phase 9 runtime contracts (work order D9-1; ratified 2026-11-25, G9-2 to G9-5, §10.4)

`validation/RuntimeValidators.scala`. The `AnswerClaim`, `AnswerResponse` and `QueryPlan` validators
of `Validators` call these rules, so `Validators.given` alone applies them; import
`RuntimeValidators.given` for `QueryAuditRecord`, `ResearcherResolution`, `ResolutionCandidate`,
`ClaimAssertion` and `RankingRecord`. Every rule has a failing case in `Phase9ContractSuite` or (D9-2)
`Phase9RankingSuite` that asserts its path and message fragment.

- `ClaimAssertion` (§5.17 table): subject of the predicate's role; value in the predicate's format
  and at least its minimum; object required exactly when the predicate has one, of its role, and not
  equal to the subject; `DIRECT_COLLABORATION` subject and object in canonical pair order (§4);
  `measure` per the predicate (bridge measure, ranking key, else null); windowed predicates need a
  §5.13 `windowLabel` and a `metricScope`, and `FILTER_RESTRICTED` is rejected (S3, L9-1); other
  predicates have both null; eligibility filters distinct, `value` `TEXT` (at most 200), `resolvedId`
  of the filter kind's IDs; `evidenceIds` non-empty, `ev1:`, sorted, distinct.
- D9-2 additions to `ClaimAssertion`: `DIRECT_COLLABORATION`, `CROSS_COMMUNITY_EDGE` and
  `SUPPORTING_WORK` subject and object in canonical pair order (`ClaimPredicate.canonicalPair`);
  `IDENTITY_MATCH_CONFIDENCE` at most `1.0000`; `RANK_POSITION` `measure` a rankable metric
  (`requires a ranking key (a rankable CollaborationMetric: ...)`) and at most one eligibility
  filter.
- `AnswerClaim`: every assertion valid; each assertion evidence ID is one of the claim's
  `evidenceIds` (reported at `$.assertions[i].evidenceIds[j]`); a `VERIFIED` claim has at least one
  assertion.
- `AnswerResponse`: `reasonCodes` distinct; no `VERIFIED` status with a reason code of
  `AnswerReasonCode.PreventsVerified` (`$.verificationStatus`, D9-2 M3(a)); when `abstained`: status
  `UNSUPPORTED`, at least one reason code, an uncertainty statement, and no claim `VERIFIED`.
- `QueryStep.parameters`: keys allowlisted (`'<key>' is not an allowlisted plan parameter key`),
  values per §5.17 (`maxHops` 1..3); a `RESEARCHER_RANKING` step's `metric` is rankable
  (`RuntimeValidators.planStep`, D9-2).
- `RankingRecord` (D9-2; `rankingRecord`): schema version 1; metric rankable; `bridgeMeasure` set
  exactly for `BRIDGE_SCORE`; window label, `run1:` graph run, policy token (required with rows);
  scope `WHOLE_WINDOW`; filter valid and resolved; `source` token; `candidateCap` >= 1; `limit`
  1..100; `evaluated` >= 0 and <= `eligibleSetSize`; the completeness, row-count, order, position,
  competition-rank and tie rules of §5.17; value text in the metric's format; source references
  (`store` `S3` or `DYNAMODB`, location and key tokens, 64-hex hash) and non-empty, distinct
  `sourceRecordIds`; exclusions of researcher IDs, sorted, distinct, never also a row or tie.
- `EvidenceItem` of type `RANKING` (`rankingEvidence`): `text` present, parses as a
  `RankingRecord`, is valid (errors under `$.text`), and equals its canonical line JSON; `sourceUri`
  equals `urn:scholarchain:ranking:sha256:<sha256 of text>`; `workId`, `chunkId` and `graphPath`
  null.
- Support rules usable by the verifier (D9-2; empty means supported): `rankPositionSupport(path,
  assertion, ranking)`, `pathSupport(path, assertion, graphPath)` (researcher-only path, D9-3),
  `assertionAgainstEvidence(path, status, assertion, citedItems)`, and
  `answerAgainstBundle(answer, bundle)` (paths from `$`, the answer), as specified in §5.17.
- `ResolutionCandidate`: researcher ID; display name non-blank; source identifiers valid and
  distinct (§2); institution and coauthor-context IDs of their kinds, sorted, distinct; context
  never the candidate itself; confidence in [0, 1]; `evidenceIds` non-empty, `ev1:`, sorted,
  distinct.
- `ResearcherResolution`: mention `TEXT` (at most 200); candidates valid, distinct, ordered; the
  status rules of §5.17.
- `QueryAuditRecord`: the common §7 rules with `SCHOLARCHAIN` provenance; `queryId` `qp1:` equal to
  the plan's; plan valid and from the same runtime run; `answerId` `an1:`; resolved researcher IDs
  sorted, distinct, containing every `RESOLVED` selection; resolutions valid; `eb1:` bundle;
  evidence IDs sorted, distinct; window labels valid, sorted, distinct; `graphRunId` `run1:` and its
  snapshot in provenance `upstreamSnapshots`; map keys and values tokens; `jsonSchemaVersions`
  non-empty; model ID and version tokens; token counts >= 0 and null for `offline-deterministic`;
  stage latencies >= 0 and <= `totalLatencyMs` >= 0; reason codes distinct; the abstention rule;
  the M3(a) rule; (m5, D9-2) an `AMBIGUOUS` or `NOT_FOUND` resolution requires its `IDENTITY_*`
  reason code and a non-`VERIFIED` status (reported at `$.resolutions[i].status`);
  `answerSha256` 64 lowercase hex; `recordedAt` UTC instant. The hash cannot be recomputed from the
  audit record alone: the auditor recomputes it from the stored answer with `AnswerHash.sha256`.

### 7.4 Validation of the Phase 10 API contracts (work order D10-1; accepted 2026-11-26, G10-3)

`validation/ApiValidators.scala`; import `ApiValidators.given`. Every rule has a failing case in
`Phase10ContractSuite` that asserts its path and message fragment.

- `ApiQueryRequest`: the field rules of §5.18 (question `TEXT` at most 1000; years four-digit and
  ordered; lists at most 10 distinct `TEXT` entries of at most 200; limits 1..1000, 1..1000, 1..10).
  The reading rules of §5.18 (unknown and duplicate keys, types, enum values, required `question`)
  are read errors, not validation errors.
- `JobRecord`: the common §7 rules with `SCHOLARCHAIN` provenance (`runId` = `jobId`, cites
  `queryId`); `jobId` `run1:`; request valid (errors under `$.request`) and asynchronous; `queryId`
  and `requestSha256` recomputed; stage in `JobStages.All` and null while `QUEUED`; UTC times with
  `updatedAt >= createdAt`; attempts 0..3, below 3 when `QUEUED`, at least 1 otherwise; lease
  exactly when `RUNNING`, expiry after `updatedAt`; `answerId` (`an1:`) exactly when `SUCCEEDED`;
  `error` exactly when `FAILED`, code token, message `TEXT` at most 500; `version >= 1`.
- `jobUpdate(prev, next)` (paths from `$`, `next`): the change rules of §5.18.
- `ApiIdempotencyRecord`: common rules with `SCHOLARCHAIN` provenance (`runId` equal, cites
  `queryId`); both hashes 64 lowercase hex; `run1:`, `qp1:`, optional `an1:`; error code token;
  `createdAt` UTC; the outcome rules of §5.18 per mode.
- `QueryExecutionTrace`: common rules with `SCHOLARCHAIN` provenance (`runId` equal, cites
  `queryId`); `qp1:`, `run1:`; per item the availability rule and the value rules of §5.18;
  `recordedAt` UTC.
- `EvidenceIndexEntry`: common rules with `SCHOLARCHAIN` provenance citing `bundleId`; `ev1:`,
  `qp1:`, `eb1:`; `recordedAt` UTC. `evidenceIndexAgainstBundle` as in §5.18.

## 8. Configuration (`ConfigLoader`)

HOCON through Typesafe Config 1.4.9. `scholarchain.config-version` must be in `{1}`; any other value
is rejected.

**Precedence, highest first:**

1. an environment variable from the explicit mapping below, taken from an **injected**
   `Map[String, String]` (the loader never reads the process environment);
2. the explicitly given environment configuration file (`ConfigSource.File`, for example the path the
   application read from `-Dconfig.file`; or a classpath resource or HOCON text);
3. `reference.conf`.

The loader never calls `ConfigFactory.load`, never reads system properties, and resolves with
`ConfigResolveOptions.noSystem()`, so `${?VAR}` in a file never reads the process environment.
Environment variables that are not in the mapping are ignored.

`reference.conf` sets only `config-version = 1`, `run-mode = "local"` and `log-level = "INFO"`. All
other keys are **required** and have no default. A missing key gives
`missing required key <key>; set it in the environment configuration file or with environment
variable <VAR>`.

Environment variable rule: `SCHOLARCHAIN_` + the path after `scholarchain.`, upper case, `.` and `-`
replaced by `_`.

| Key | Environment variable | Validation |
|---|---|---|
| `scholarchain.config-version` | `SCHOLARCHAIN_CONFIG_VERSION` | integer in `{1}` (default 1) |
| `scholarchain.run-mode` | `SCHOLARCHAIN_RUN_MODE` | `local` or `aws` (default `local`) |
| `scholarchain.log-level` | `SCHOLARCHAIN_LOG_LEVEL` | `TRACE`, `DEBUG`, `INFO`, `WARN`, `ERROR` (default `INFO`) |
| `scholarchain.storage.raw-bucket` | `SCHOLARCHAIN_STORAGE_RAW_BUCKET` | S3 bucket name syntax (S3 key of shared contract S3) |
| `scholarchain.storage.curated-bucket` | `SCHOLARCHAIN_STORAGE_CURATED_BUCKET` | S3 bucket name syntax |
| `scholarchain.storage.derived-bucket` | `SCHOLARCHAIN_STORAGE_DERIVED_BUCKET` | S3 bucket name syntax |
| `scholarchain.graph.window-start-year` | `SCHOLARCHAIN_GRAPH_WINDOW_START_YEAR` | year 1000..9999, <= end |
| `scholarchain.graph.window-end-year` | `SCHOLARCHAIN_GRAPH_WINDOW_END_YEAR` | year 1000..9999 |
| `scholarchain.graph.policy-version` | `SCHOLARCHAIN_GRAPH_POLICY_VERSION` | non-blank |
| `scholarchain.entity-resolution.accept-threshold` | `SCHOLARCHAIN_ENTITY_RESOLUTION_ACCEPT_THRESHOLD` | finite, [0, 1] |
| `scholarchain.entity-resolution.review-threshold` | `SCHOLARCHAIN_ENTITY_RESOLUTION_REVIEW_THRESHOLD` | finite, [0, 1], <= accept |
| `scholarchain.entity-resolution.policy-version` | `SCHOLARCHAIN_ENTITY_RESOLUTION_POLICY_VERSION` | non-blank |
| `scholarchain.bridge.algorithm` | `SCHOLARCHAIN_BRIDGE_ALGORITHM` | non-blank |
| `scholarchain.bridge.sample-fraction` | `SCHOLARCHAIN_BRIDGE_SAMPLE_FRACTION` | finite, (0, 1] |
| `scholarchain.bridge.top-k` | `SCHOLARCHAIN_BRIDGE_TOP_K` | integer >= 1 |
| `scholarchain.bridge.seed` | `SCHOLARCHAIN_BRIDGE_SEED` | long |
| `scholarchain.runtime.answer-model-id` | `SCHOLARCHAIN_RUNTIME_ANSWER_MODEL_ID` | non-blank |
| `scholarchain.runtime.embedding-model-id` | `SCHOLARCHAIN_RUNTIME_EMBEDDING_MODEL_ID` | non-blank |
| `scholarchain.runtime.graph-endpoint` | `SCHOLARCHAIN_RUNTIME_GRAPH_ENDPOINT` | absolute URI with a host |
| `scholarchain.runtime.vector-index-name` | `SCHOLARCHAIN_RUNTIME_VECTOR_INDEX_NAME` | non-blank |

Secrets: none are needed in Phase 3. Any key under `scholarchain` whose last segment contains
`password`, `secret`, `token`, `access-key` or `private-key` is rejected unless it ends in `-arn`
(secrets are referenced by Secrets Manager ARN only). Errors accumulate across keys.

`StorageConfig.prefix(zone, source, snapshot): Either[String, String]` renders shared contract S3:
`s3://{bucket}/{raw|curated|derived}/{source_key}/snapshot={snapshot}/`. It rejects a snapshot that
is not a valid S3a label, so no rendered segment after `s3://` contains `:`, and it rejects a
`SCHOLARCHAIN` snapshot that is not `run-<uuid>`. Keeping `:` out of these segments is the
ScholarChain colon-free path convention (S3a), kept for interoperability; S3 object keys
themselves may contain `:` (§6.2, "Reconciliation"). `StorageConfig.runPrefix(zone, runId)` renders a
run's prefix, for example `s3://<bucket>/derived/scholarchain/snapshot=run-<uuid>/`.

Example environment file (placeholders only): `src/test/resources/config/local-example.conf`.

### 8.1 Hadoop configuration (`HadoopConfigLoader`; Phase 4, P4-9; approved 2026-11-08 (G2))

An additive section `scholarchain.hadoop`, loaded by its own loader with the §8 rules (injected
environment map, explicit mapping, file, `reference.conf`, no system access, errors accumulate,
secret-like keys rejected). `ConfigLoader` ignores the section, so existing files load unchanged
with or without it (tested). `reference.conf` gains no key: every key below is **required**.

| Key | Environment variable | Validation |
|---|---|---|
| `scholarchain.config-version` | `SCHOLARCHAIN_CONFIG_VERSION` | integer in `{1}` (default 1) |
| `scholarchain.hadoop.output-root` | `SCHOLARCHAIN_HADOOP_OUTPUT_ROOT` | `CuratedLayout.validateRoot` (§6.2) |
| `scholarchain.hadoop.oversize-team-threshold` | `SCHOLARCHAIN_HADOOP_OVERSIZE_TEAM_THRESHOLD` | integer >= 2. A team with more authors is **flagged and counted only**; never dropped (`HadoopConfig.isOversizeTeam`) |
| `scholarchain.hadoop.max-block-size` | `SCHOLARCHAIN_HADOOP_MAX_BLOCK_SIZE` | integer >= 2 |
| `scholarchain.hadoop.oversize-block-policy` | `SCHOLARCHAIN_HADOOP_OVERSIZE_BLOCK_POLICY` | matches `[a-z][a-z0-9-]*`. Core checks syntax only; the Hadoop stage defines the policy names it implements, rejects any other at job setup, and reports every candidate a policy does not emit (P4-9) |
| `scholarchain.hadoop.reduce-tasks` | `SCHOLARCHAIN_HADOOP_REDUCE_TASKS` | integer in 1..100000 (part-file numbers are five digits); default of every job |
| `scholarchain.hadoop.job-reduce-tasks.<job>` | none (file only; optional) | object of job name (`[a-z][a-z0-9-]*`) to an integer in 1..100000 (`HadoopConfig.reduceTasksFor`) |
| `scholarchain.hadoop.blocking.title-prefix-words` | `SCHOLARCHAIN_HADOOP_BLOCKING_TITLE_PREFIX_WORDS` | integer >= 1 (`BlockingKeys.titlePrefix`) |
| `scholarchain.hadoop.blocking.title-word-min-length` | `SCHOLARCHAIN_HADOOP_BLOCKING_TITLE_WORD_MIN_LENGTH` | integer >= 1 (`BlockingKeys.titleTokens`) |

The blocking keys say "words", not "tokens", because the §8 secret-key rule rejects any key whose
last segment contains `token`. Example (placeholders): `src/test/resources/config/hadoop-local-example.conf`.
Its `oversize-block-policy` is `chunk-sorted-v1`, a policy name the Hadoop stage implements
(R8-MINOR-6, 2026-11-12; before: the placeholder `example-oversize-block-policy`). Core still
checks the syntax only and validates no policy name.

## 9. Frozen wire examples

`src/test/resources/contracts/v1/` holds one canonical example per record type (21 files, all
synthetic; identifiers are syntax-only placeholders: Crossref's example DOI prefix `10.5555`, ORCID's
documented example ID `0000-0002-1825-0097` for the fictional researcher Josiah Carberry, invented
DBLP keys, OpenAlex IDs and placeholder bucket names). `ContractSuite` checks each three ways: parse
then validate (must pass, and must equal the sample in `Samples.scala`); re-serialize with
`Json.canonical` to the exact frozen bytes; round trip through compact and canonical renderings.

Negative fixtures (`negative/`): unknown enum value, unsupported schema version, missing provenance,
provenance with empty `sourceRecordIds`, wrong pair order, inverted collaboration years, confidence
out of range, a snapshot label containing `:`, a URL-form (non-normalized) source record ID, and
the pre-R3-L1 match decision that asserts DBLP-PID equality for a mention with no source-supplied
PID
(`match-decision-pid-equality-without-pid.json`, rejected under §7).

`contracts/v1/field-sets.json` pins the sorted top-level key set of every v1 record type.
`ContractSuite` checks that each frozen file and each Scala record has exactly that set.

Phase 4 (additive; approved 2026-11-08, G2-2): four positive examples, `mention-team.json`,
`mention-authorship.json`, `mention-pair-candidate.json` and `match-candidate.json` (25 positive
files in total; `field-sets.json` gains their four entries and no existing entry changes), and six
negatives: `mention-pair-wrong-order.json`, `mention-pair-position-outside-team.json`,
`mention-pair-team-size-one.json`, `mention-team-duplicate-mention.json`,
`match-candidate-unsorted-block-keys.json`, `match-candidate-self-pair.json`.

Phase 4 A4 (additive; approved 2026-11-08, G2-10): one positive example, `unsupported-identifier.json` (26 positive
files in total; `field-sets.json` gains its entry and no existing entry changes), and one negative,
`unsupported-identifier-supported-namespace.json`.

Phase 4 C0 (additive; P4-l, approved 2026-11-08 (P4-l)): one positive example,
`source-work-attributes.json` (27 positive files in total; `field-sets.json` gains its entry and no
existing entry changes), and three negatives: `source-work-attributes-wrong-source-work-id.json`,
`source-work-attributes-link-with-whitespace.json`, `source-work-attributes-empty-record-type.json`.

Phase 4 CD1 (additive; D1, approved 2026-11-12 (D1)): four positive examples,
`exact-identifier-occurrence.json`, `person-record.json`, `source-work-topic.json` and
`source-mention-attributes.json` (31 positive files in total; `field-sets.json` gains their four
entries and no existing entry changes), and fifteen negatives (§5.8-§5.11). Every D1 rule of §7.1
(beyond the common §7 rules) has at least one failing case that asserts its expected path and
message in `ExactIdentifierSuite`, `PersonRecordSuite`, `SourceWorkTopicSuite` and
`SourceMentionAttributesSuite`. CD2 closed the gaps that review R11b-1 found (MINOR-A to C) and
R11b2-MINOR-1: the Unicode space separator rule for `fieldPath` (interpretation 4, in
`ExactIdentifierSuite` and `SourceWorkTopicSuite`), the messages of the `workId`, `topicId` and
`mentionId` cases, the `rawName` that normalizes to empty and the empty relationship token
(`PersonRecordSuite`), and `RECORD_ID` for `OPENALEX` and `ARXIV`, including a versioned arXiv
value (`ExactIdentifierSuite`). One negative fixture
(`exact-identifier-occurrence-position-without-author-id.json`) is one logical defect reported at
two paths (`position` and `mentionId`).

Independent stable-ID vectors (review 01 N2): `src/test/python/stable_id_vectors.py` re-implements
the §3.1 encoding with the Python standard library only (no ScholarChain code) and writes
`src/test/resources/stable-ids/vectors-v1.json`. To regenerate:
`python3 -I modules/core/src/test/python/stable_id_vectors.py modules/core/src/test/resources/stable-ids/vectors-v1.json`.
`StableIdVectorSuite` checks every vector against the Scala functions, requires a vector for every
hashed kind, and checks that the frozen sample IDs appear among the vectors.

The Phase 4 kinds (approved 2026-11-08, G2-1; the file keeps its original status text) have their own script and file, so `vectors-v1.json` stays
byte-identical: `src/test/python/stable_id_vectors_p4.py` writes
`src/test/resources/stable-ids/vectors-p4-proposed.json` (status field "proposed, awaiting human
sign-off"; 12 vectors of `sw1`, `mp1` and `mc1`). To regenerate:
`python3 -I modules/core/src/test/python/stable_id_vectors_p4.py modules/core/src/test/resources/stable-ids/vectors-p4-proposed.json`.
`StableIdVectorSuite` checks both files; hashed-kind coverage is over their union.

Phase 6 C1/C2 (additive; approved 2026-11-21 (G6-0, DP-4/DP-6)): thirteen positive v1 examples,
`resolved-work.json`, `component-membership.json`, `component-summary.json`,
`community-membership.json`, `cross-community-edge.json`, `bridge-metric.json`, `coreness.json`,
`path-evidence.json`, `path-length-estimate.json`, `temporal-change.json`, `semantic-summary.json`,
`integrity-violation.json`, `load-manifest.json` (44 positive v1 files in total; `field-sets.json`
gains their thirteen entries and no existing entry changes). Schema version 2 has its own directory:
`contracts/v2/researcher-metrics.json` and `contracts/v2/field-sets.json`. The run completion marker
example is `contracts/markers/run-complete.json` (one canonical line plus `\n`). The proposed
Phase 6 IDs have their own vector script and file, so `vectors-v1.json` and
`vectors-p4-proposed.json` stay byte-identical: `src/test/python/stable_id_vectors_p6.py` writes
`src/test/resources/stable-ids/vectors-p6-proposed.json` (status "proposed, pending independent
review (G6-0)"; 17 vectors: 8 of `pe1`, 6 of `ss1` whose inputs carry the raw summary text, so
Scala's text hash is checked too, and 3 `text` vectors, one with a decomposed (NFD) input hashed in
Python after NFC). To regenerate:
`python3 -I modules/core/src/test/python/stable_id_vectors_p6.py modules/core/src/test/resources/stable-ids/vectors-p6-proposed.json`.
The file and its status field keep their original name and text after the human sign-off of
2026-11-21, so that the vectors stay byte-identical.

Phase 6 DR6-1 option A (additive; approved 2026-11-21): one positive v1 example,
`temporal-membership-change.json` (a hand-computed Jaccard row: member sets of sizes 2 and 3
sharing one researcher, overlap 1/4; 45 positive v1 files in total; `field-sets.json` gains its
entry and no existing entry changes).

Phase 9 D9-1 (ratified 2026-11-25, G9-2 and G9-5): one positive v1 example, `query-audit-record.json` (46 positive v1 files
in total; `field-sets.json` gains its entry). Three frozen v1 files change, recorded under §9.1:
`answer-claim.json` (status `VERIFIED`, one `DIRECT_COLLABORATION` assertion; key `assertions`
added), `answer-response.json` (status `VERIFIED`, its claim as above; keys `reasonCodes` and
`abstained` added) and `query-plan.json` (the `RESEARCHER_LOOKUP` step's parameter `names` with a
`|`-joined value becomes the allowlisted `researcherName` and `secondResearcherName`). Every ID in
them is unchanged (`cl1:`, `an1:`, `qp1:`, `eb1:` and `ev1:` inputs are untouched). The
`answerSha256` of `query-audit-record.json` was recomputed independently with Python
(`json.dumps(sort_keys=True, separators=(',', ':'))` of `answer-response.json`, then SHA-256) and
matches. The negative fixture `unknown-enum-value.json` is unchanged and still rejected.

Phase 9 D9-2 (ratified 2026-11-25, G9-2 and G9-3): one positive v1 example, `ranking-record.json` (the helper payload of
`RANKING` evidence, with its own `schemaVersion` 1: a complete, topic-filtered
`DISTINCT_COAUTHOR_COUNT` ranking with limit 2 and one tie at the cut; 47 positive v1 files in total;
`field-sets.json` gains its entry and no existing entry changes). No existing frozen file changes:
removing the reader defaults (M4 (a)) changes no written byte, because the writer always wrote the
three keys.

Phase 9 D9-4 (G9-3): one vector file, `src/test/resources/stable-ids/vectors-p9-ranking.json`,
written by `src/test/python/stable_id_vectors_p9_ranking.py` from the frozen `ranking-record.json`
(the literal canonical payload, its SHA-256, the `sourceUri` and one `ev1` vector of kind `RANKING`;
§5.17, "Pinned vector"). To regenerate:
`python3 -I modules/core/src/test/python/stable_id_vectors_p9_ranking.py modules/core/src/test/resources/contracts/v1/ranking-record.json modules/core/src/test/resources/stable-ids/vectors-p9-ranking.json`.
`Phase9RankingSuite` checks it; `StableIdVectorSuite` does not read it (its coverage rule is
unchanged). No frozen example changes, and `vectors-v1.json`, `vectors-p4-proposed.json` and
`vectors-p6-proposed.json` stay byte-identical.

Phase 10 D10-1 (additive; accepted 2026-11-26, G10-3): four positive v1 examples, `job-record.json` (a `RUNNING`
job), `api-idempotency-record.json` (an asynchronous outcome), `query-execution-trace.json` (every
availability marker) and `evidence-index-entry.json` (51 positive v1 files in `ContractSuite`;
`field-sets.json` gains their four entries and no existing entry changes). There is one more file,
`api-query-request.json`: the README request in its canonical written form, with `mode`
`asynchronous`. The request has no `schemaVersion`, so it is outside `Contracts.all` and
`field-sets.json`; `Phase10ContractSuite` checks it the same three ways and pins its key sets. The
request hash, the idempotency key hash and the job's `qp1:` were recomputed independently with the
Python standard library (`json.dumps(sort_keys=True, separators=(',', ':'), ensure_ascii=False)`,
then SHA-256; the §3.1 field encoding) and are pinned in `Phase10ContractSuite`. No existing frozen
file, vector file or stable ID changes.

### 9.1 Change policy (review 01 L8)

One rule, consistent with the reader: **any change to a record's field set, including adding an
optional field, is a new schema version of that record.**

- A v1 reader ignores unknown keys, so it parses a v2 record and validation rejects it with
  `unsupported schema version 2 (supported: 1)`. The failure is explicit, never a silent misread.
- A reader never defaults a missing key, `Option` or not. A v1 record without one of its v1 keys is
  a read error that names the key. A reader that supports several versions dispatches on
  `schemaVersion` and keeps a codec for each.
- The v1 field sets are pinned by `field-sets.json`. Changing one requires a new version, a new
  frozen example directory, and human approval. Changing values in a frozen v1 file without a field
  change is also a contract change and needs a reviewed note here.
- Pre-acceptance exception: until the human signs off this contract, v1 is a proposal and no v1 data
  is durable, so repair 01 changed v1 field sets in place (§11). This exception ends at sign-off.

- Phase 6 applies this rule to `ResearcherMetrics`: schema version 2 is the new record type
  `ResearcherMetricsV2` (§5.14) with its own frozen example directory (`contracts/v2/`) and
  `field-sets.json`; the v1 record, codec, validator, frozen example and field set are kept, and
  `ResearcherMetricsReader` dispatches on `schemaVersion` with one codec per version (approved
  2026-11-21 (G6-0, DP-4/DP-6)).

- **Phase 9 note (D9-1; for review R-C9 and the human's ratification).** H9-2 removes the wire
  values `SUPPORTED`, `CONTRADICTED` and `UNVERIFIABLE`, so v1 `AnswerClaim` and `AnswerResponse`
  JSON that uses them no longer reads; no runtime record has been produced outside tests (the
  runtime is built in Phase 9, and storage AWS integration is deferred), so no durable data is
  affected. Work order D9-1 added `assertions`, `reasonCodes` and `abstained` to these two v1
  records in place, with reader defaults. **D9-2 (review R-C9 M4, option (a); ratified by the
  human as G9-2, next item)** removed the defaults and the `serializeDefaults` exception: the three
  keys are required on read like every other key, and a v1 record without one is a read error that
  names the key ("a reader never defaults a missing key" holds again). **The remaining deviation is
  only the in-place v1 field-set change** of `AnswerClaim` and `AnswerResponse` (pinned in
  `field-sets.json`), instead of a new schema version; it rests on the absence of durable v1 runtime
  data and is the exception ratified in G9-2 below. Option (b), `AnswerClaim` and `AnswerResponse`
  schema version 2 with their own frozen directory, was not taken. The value changes of the three
  frozen files are listed in §9.
- **Phase 9 exception, ratified (G9-2, human, 2026-11-25).** The human ratified option (a): v1
  `AnswerClaim.assertions`, `AnswerResponse.reasonCodes` and `AnswerResponse.abstained` are required
  on read, with no reader defaults, and the in-place change of these two v1 field sets is an
  **explicit, narrowly scoped, human-approved exception to this section**. Its basis is the reported
  absence of durable v1 runtime data and that Phase 10 has not started. It covers only these three
  keys of these two records, and it is **not a general relaxation of the versioning policy**: every
  other field-set change, and any change to these records after durable runtime data exists or
  Phase 10 starts, needs a new schema version as stated above. Option (b) is not taken. The H9-2
  status values and the frozen `query-plan.json` parameter change (both above and in §9) were
  ratified on the same day (G9-5); every stable ID in the changed frozen files is unchanged.


## 10. Items needing human sign-off

Status: items 1-11 are signed off (D1 and D1a, 2026-11-07, `docs/agent-runs/phase-03/human-gate.md`).
The list is kept as the record of what was signed off.

1. The `hash-v1` encoding (§3.1), normalization and whitespace rules (§3.2), hash and rendering
   (§3.3), and versioning policy (§3.4).
2. Every formula in §3.5, in particular: work ID namespaces and precedence and the `wf1:` fallback;
   the `sr1:` anchor selection and its stability limits (§3.6); the definition of graph-edge source
   evidence; the evidence-ID inputs (score, text and provenance excluded); run IDs as UUID v4.
3. Namespace normalization (§2), including dropping arXiv version suffixes.
4. Pair order (byte-wise UTF-8), self-pair rejection, and the consolidation rule (§4).
5. Snapshot label syntax (S3a: no `:`) and the derived-record convention `snapshot = run-<uuid>`
   (§5.1), including `ds1:` IDs as `RunManifest` provenance `sourceRecordIds`.
6. The normalized source record ID forms (§2.1), including normalize-first in ID functions, the
   rejection of DBLP URL forms, and the rejection of `SEMANTIC_SCHOLAR` and `OPENCITATIONS` values
   until forms exist.
7. The undated-work rule (§4.4).
8. The source of the `sr1:` rank-0 anchor and its stability consequences (§3.6).
9. Direction rules of evidence IDs: canonical `COAUTHOR_EDGE` paths, ordered `GRAPH_PATH` paths
   (§3.5).
10. NFC-based pair order (§4) and the change policy (§9.1).
11. The source record reference kind `src1:` (§3.5; review 03 R3-L1): its form
    `src1:dblp:<§2.1 DBLP record key>`, its use in `SCHOLARCHAIN` provenance (§2.1, §5.1), the DBLP
    person-record form `src1:dblp:homepages/<pid>` and its PID round trip, and the citation rule of
    §3.6 (match decision, linked mention and canonical researcher cite the person record). Also the
    §7 rule that a decision involving an author mention cannot assert DBLP-PID equality, and its
    token rule (`dblppid`). Repair round 4 (§11.4) made these changes:
    - the "no PID" statements are scoped to the supported bulk `dblp.xml(.gz)` under `dblp.dtd`
      (DTD dated 2023-05-10, human-inspected);
    - the person-page export is named as a PID-bearing format outside Phase 3;
    - exact-name equality is candidate name evidence, not PID evidence and not by itself identity;
    - the two kinds of `dblp-pid` (source-supplied and entity-resolution-attached) are defined, and
      §7 checks the citations of the latter;
    - the D11 example outcome (`ACCEPTED`, 0.98) is labelled an illustrative placeholder. Changing
      it is a human decision.

### 10.1 Deferred open items (recorded, not implemented; audit 05)

- **X1.** Refine the §7 DBLP-PID rule for PID-bearing formats (for example the person-page export)
  in the phase that adds one. Provenance does not record the source format and `am1:` hashes
  `sourceType`, not the format. So this needs a format marker or a new `src1:` form, and human
  sign-off.
- **X2.** Check on real DBLP person records whether every `homepages/` `www` record is a single
  person. The reviewer's unverified knowledge is that DBLP also has disambiguation profiles under
  `homepages/`. `src1:dblp:homepages/<pid>` and `dblpPidOfPersonRecord` assume a single person.
  Phase 4 or 5.
- **X3.** Distinguish candidate from verified matches in the Phase 5 match policy. `MatchOutcome`
  has no candidate state today, and no wire change is made now.

### 10.2 Phase 4 proposals and the human's G2 decisions (matrix gate G2)

The human decided items P4-a to P4-k at gate G2 on 2026-11-08
(`docs/agent-runs/phase-04/decision-register.md`, G2 table; the human's wording governs). Each item
is additive. P4-l was added after G2 and was approved 2026-11-08 (P4-l) by a separate sign-off
(same register, section "P4-l sign-off (2026-11-08, after C0)").

- **P4-a. Approved 2026-11-08 (G2-1).** ID formulas (§3.5): `sw1:` = `H(scholarchain/sw1;
  sourceType, normalized sourceRecordId)`; `mp1:` = `H(scholarchain/mp1; A, B)` over canonical
  `am1:` pairs; `mc1:` = `H(scholarchain/mc1; candidateKind, leftId, rightId, featureSetVersion)`
  with canonical order for symmetric kinds and block keys, features, run and provenance excluded.
  Independent vectors: `vectors-p4-proposed.json` (file name kept, §11.7).
- **P4-b. Approved 2026-11-08 (G2-2).** The four records and their fields (§5.3),
  `MatchCandidateKind` (§1), and the §7.1 validation rules, including teams of 0 authors and the
  `dblppid` rule applied to candidate features.
- **P4-c. Approved 2026-11-08 (G2-3).** Expansion and consolidation (§4.5).
- **P4-d. Approved 2026-11-08 (G2-4).** Title and name normalization (§2.2; suffixes preserved,
  diacritics kept, entities decoded once, no full case folding) and blocking keys (§2.3; the
  suffix-ignoring surname key).
- **P4-e. Approved with conditions 2026-11-08 (G2-5).** Layout (§6.2), including the three
  differences from README line 2269 and shared contract S3. Conditions:
  - (a) G2-5(a) is **done**: hadoop-engineer documented the Hadoop-owned `rejects/`, `reports/`
    and temporary `_work/` directories, their retention and cleanup policy, and how they differ
    from curated outputs (`modules/hadoop/HADOOP.md`, "Hadoop-owned directories"), and the human
    approved the human-controlled retention policy on 2026-11-08 (R2 follow-up decision 3): no
    automatic deletion of `rejects/`, `reports/` or `_work/`; cleanup only with explicit human
    authorization.
  - (b) G2-5(b) is **done** (§11.7): §5.1, §6.2, §8 and the `CuratedLayout` Scaladoc can no longer
    be read as saying that S3A categorically forbids `:` in object keys; the approved colon-free
    path convention is kept for interoperability.
- **P4-f. Approved 2026-11-08 (G2-6).** JSON Lines envelope, part-file naming, line order,
  `_SUCCESS`, run manifest (§6.1).
- **P4-g.** The abstract-reference format (§5.4) is **approved** (G2-7a, 2026-11-08). Wiring the
  syntax check into the accepted v1 `WorkRecord` validator is **rejected** (G2-7b, 2026-11-08: "do
  not tighten the previously accepted v1 WorkRecord validator"): the check stays unwired, and that
  validator must not be tightened.
- **P4-h. Approved 2026-11-08 (G2-8).** The R3-N1 supersession rule (§5.5).
- **P4-i. Approved 2026-11-08 (G2-9).** The Hadoop configuration keys (§8.1).
- **P4-j. Approved 2026-11-08 (G2-10, G2-11).** The `UnsupportedIdentifier` record,
  `UnsupportedIdentifierReason`, its file key and layout record type (§5.6; G2-10), and the
  `MatchCandidate` decision-word rule (§7.1; G2-11).
- **P4-k. Option C approved 2026-11-08 (G2-12).** A bounded, documentation-only verification of the
  Semantic Scholar identifier formats is **pending** (dataset-engineer first). Until there is
  evidence, the identifiers stay unsupported: core has no `semantic_scholar` namespace,
  normalization or stable-ID formula, and such values are preserved as `UNSUPPORTED_NAMESPACE`
  (§5.6). Normalization is added later only for forms supported by captured evidence.
- **P4-l. Approved 2026-11-08 (P4-l).** The `SourceWorkAttributes` record (§5.7): its
  fields, its key (the approved `sw1:` source work ID; **no new and no changed stable-ID formula**),
  its §7.1 validation rule, its file key and its layout record type `source-work-attributes` (§6.1,
  §6.2), with the design as implemented in C0:
  - `ee` links preserved in source order, duplicates included (`links`);
  - `venueText` is the `journal` text when present, otherwise `booktitle`;
  - `sourceModified`, when present, is `YYYY-MM-DD`;
  - the key is the existing `sw1:` source work ID (no new formula);
  - no venue IDs and no DBLP person records (X2 stays deferred).

  Not approved here, and out of scope: a rule deriving `vn1:dblp:<venue key>` (that would be a new
  identity rule; `WorkRecord.venueId` stays null for DBLP), and a record for DBLP `www`/`homepages`
  person records (deferred X2, §10.1).
- **D1. Approved 2026-11-12 (D1)** (`docs/agent-runs/phase-04/decision-register.md`, "D1
  decisions"; design `docs/agent-runs/phase-04/decision-package-D1.md`; implemented in work order
  CD1, §11.10). All additive, schema version 1, **no new and no changed stable-ID formula**:
  - D1-1: `ExactIdentifierOccurrence` (A1, §5.8) with **K1** (no per-key group or conflict record;
    counters and a hadoop report; entity resolution decides conflicts), the `IdentifierRelation`
    enum (§1), its file key and its `<namespace>:<value>` partition rule (§6.1).
  - D1-2: `PersonRecord` (§5.9), ORCID only in v1, with the personal-data note. **F1
    (`src1:orcid:<iD>`) is deferred**: `src1:` and `MatchCandidateKind` are unchanged.
  - D1-3: `SourceWorkTopic` (§5.10).
  - D1-4: `SourceMentionAttributes` (§5.11).
  - D1-8: the `path-segment-v1` citation in §5.6 (R7-MINOR-4).
  - The layout record types `exact-identifiers`, `person-records`, `work-topics` and
    `source-mention-attributes` (§6.2, source-normalized) and the §7.1 rules.

  Not part of D1 in core: the ORCID fixture correction (D1-5, dataset-engineer), the
  `refine-then-chunk-v1` policy (D1-6, hadoop-owned; core validates no policy name), teams and
  pairs for OpenAlex and Crossref (D1-7, no contract change), and the `license_id` backstop item
  (D1-9, hadoop-owned).

### 10.3 Phase 6 items for independent review (G6-0)

1. **`pe1:` formula (approved by independent review R-C1C2-2 (2026-11-21) under G6-0; signed off
   by the human on 2026-11-21 (Phase 6 decision register, round 2)).** §3.5; inputs in path order, so
   a reversed path is a different ID; `maxHops` is an input (repaired after review R-C1C2, O3 F2).
2. **`ss1:` formula (approved by independent review R-C1C2-2 (2026-11-21) under G6-0; signed off
   by the human on 2026-11-21 (Phase 6 decision register, round 2)).** §3.5; the text hash is the
   §3.2 hash of the full text, as for `ch1:`; the sorted, distinct evidence IDs are the last input
   (repaired after review R-C1C2, O3 F3 and F9).
3. **Resolved (review R-C1C2, O3 F1):** `CrossCommunityEdge` no longer carries a `ce1:` ID, so no
   community-pair ID can collide with a `CoauthorEdge` ID. Its key is (`windowLabel`,
   `communityA`, `communityB`, `policyVersion`); no new ID kind was added.
4. **`RESOLVES_TO` source evidence for a mention without a linking decision** (§5.16): its `au1:`
   authorship ID. This is guidance within the existing `ge1:` rule ("the IDs of the deriving
   records"), not a formula change.

### 10.4 Phase 9 closing decisions (human, 2026-11-25)

Source: `docs/agent-runs/phase-09/decision-register.md`, section "Closing decisions" (the human's
wording governs). Recorded here as text by work order D9-4; no runtime rule, codec or validator
changed with this record. Phase 9 is conditionally accepted as a local, offline implementation
(G9-1), pending the remaining closing steps listed there.

- **G9-2 (M4). Ratified: option (a).** The three Phase 9 keys are required on read with no reader
  defaults; the in-place v1 field-set change of `AnswerClaim` and `AnswerResponse` is an explicit,
  narrowly scoped, human-approved exception to §9.1 (no durable v1 runtime data; Phase 10 not
  started), not a general relaxation of the versioning policy (§9.1, "Phase 9 exception").
- **G9-3 (N3). Approved:** the `RANKING` content-addressed `sourceUri`
  (`urn:scholarchain:ranking:sha256:<hex>`) as the `sourceUri` input of the existing `ev1:`
  formula. No new stable-ID formula, no new ID kind, no existing ID changes. Pinned vector and the
  serialization dependencies and limitations: §5.17 and §9.
- **G9-4. Approved:** the five new claim predicates and the evidence-type policy (§5.17 table),
  subject to independent confirmation of the complete allowed-evidence table. Core structural
  validation stays distinct from rag's subject, predicate, value, window and evidence binding;
  evidence type alone never establishes support; `TEXT_CHUNK` never verifies a deterministic metric
  or graph relationship (§5.17, "Approval and scope").
- **G9-5. Ratified:** the H9-2 `VerificationStatus` values (§1), the frozen `query-plan.json`
  parameter change (§9), the plan parameter allowlist (`PlanParameters`, §5.17) and `maxHops` 1..3.
  Existing stable IDs are preserved.
- **G9-7. Accepted as open limitations, not resolved:** MINOR-2 (an undecided identity carries
  `IDENTITY_NOT_FOUND`) and MINOR-3 (about 111 of 2,105 e301 researchers cannot be asked about by
  name). Recorded as limitation L9-3 (§5.17), with its implications for Phase 10 API consumers. No
  contract change.

## 11. Change log (Phase 3 entries accepted at the Phase 3 gate; Phase 4 entries decided at G2 and by the P4-l sign-off)

§11.1-§11.4 are the Phase 3 repairs. The human approved §10 items 1-11 (decisions D1 and D1a) and
accepted Phase 3 on 2026-11-07 (`docs/agent-runs/phase-03/human-gate.md` §4 and §7; accepted
commit `bc936e0`). §11.5-§11.7 are the Phase 4 additions: items P4-a to P4-k were decided at gate G2
and item P4-l by the P4-l sign-off, both on 2026-11-08 (§10.2;
`docs/agent-runs/phase-04/decision-register.md`). The G2 decisions include one rejection (G2-7b)
and two conditions (G2-5(a) and G2-5(b), both done; §11.9); §10.2 gives each item's decision. Phase 4 as a whole is not yet
accepted.

### 11.1 Repair 01 (after code review 01)

| Finding | Change |
|---|---|
| M1 | §2.1 added; `SourceRecordIds`; am1, wf1, vnf1, inf1 and tpf1 normalize first; validation rejects a non-normalized `sourceRecordId(s)`; md1 requires stable IDs. |
| M2, M3 | The snapshot label pattern drops `:`; the derived snapshot is `run-<uuid>`; `StorageConfig.prefix` returns `Either` and rejects bad labels; `runPrefix` added; `RunManifest` provenance `sourceRecordIds` become `ds1:` IDs. |
| M4 | `consolidate` checks every candidate with `Pairs.check`; `toEdge` checks the pair and the window, and validates its result. |
| L6 | `StableIds.sourceEvidenceError` is shared by `graphEdge` and the validator; `supportingWorkIds` is parsed and checked. |
| L7 | `CoauthorPairCandidate.undatedWorkIds` added, `firstYear` and `lastYear` made optional; `excludedUndatedWorkCount` on `CoauthorEdge` and `ResearcherMetrics`; §4.4. |
| L8 | §9.1; `field-sets.json` pin. |
| L9 | §3.6: where the anchor comes from, and stability. |
| N2 | Python vector script and `vectors-v1.json`, checked by `StableIdVectorSuite`; the always-true `AnyNodeKinds.nonEmpty` assertion replaced by an exact kind-set check. |
| N4 | `COAUTHOR_EDGE` evidence paths canonical; `GRAPH_PATH` ordered by design. |
| N5 | `compareUtf8` and `sortedDistinct` use NFC forms. |

Changed stable-ID values and fixtures: no formula changed its encoding, tag or field order. The v1
values of sr1, ce1, ge1, am1 (DBLP keys), ch1 and the text hash are unchanged. Values that changed
because their inputs changed: the frozen `wf1` vector (the old input `record-0001` is no longer a
valid Crossref record ID; it is now `10.5555/12345678`), and every sample ev1, eb1 and an1 ID whose
URI contains the derived snapshot (now `run-<uuid>`). Behaviour that changed for some inputs: am1
and the fallbacks for URL-form or mixed-case inputs (now equal to the ID of the normal form), and ev1
for reversed `COAUTHOR_EDGE` paths (now equal to the canonical one). All 21 positive and 7 existing
negative fixtures were regenerated; 2 negatives and `field-sets.json` were added.

### 11.2 Repair 02 (after code review 02)

| Finding | Change |
|---|---|
| NEW-L7 | `work-record.json` (and `Samples.authorMention2`): the DBLP-ingest mention at position 2 no longer carries a `dblp-pid` (`sourceAuthorIds` is `[]`), as §3.6 requires. `author-mention.json` now shows `Samples.linkedAuthorMention2`: the same mention (same `am1:` ID) after entity resolution linked a DBLP person record, with `SCHOLARCHAIN` provenance, `policyVersion` `er-policy-1`, and `sourceRecordIds` = the ingest mention and the `md1:` match decision. `canonical-researcher.json` provenance `sourceRecordIds` add the same `md1:` ID. §3.6 names the examples. New `ContractSuite` test: no frozen `dblp-pid` sits under DBLP provenance, and each PID carrier cites the `md1:` decision. No validation rule changed. |
| NEW-N2 | §2.0 states the DOI whitespace rejection set explicitly; code: `ExternalIds.DoiExtraWhitespace` (U+00A0, U+2007, U+202F, written as escapes) and `ExternalIds.isDoiRejectedWhitespace`. U+2007 and U+202F are now rejected (before, only U+00A0 was added to Java `isWhitespace`, so a DOI containing U+2007 or U+202F was accepted). New `StableIdSuite` test. |
| NEW-N3 | §5 `MatchDecision` row: `sourceId` and `targetId` are ScholarChain stable IDs, matching §3.5 and the validator. Documentation only. |
| NEW-N5 | `stable_id_vectors.py`: the `inf1` vector uses `OPENALEX`, `I1000000001` and the `tpf1` vector `OPENALEX`, `T10001` (before: an ORCID iD and a work ID). `vectors-v1.json` regenerated with the committed script. |

Changed stable-ID values and fixtures: no formula, tag, encoding or field order changed. Changed
frozen vector values (inputs changed, NEW-N5 only): `inf1` `0f6f9941…c383b3` became
`inf1:aab54e760070bfb24d478794d54807e1de0b55062a41bbc67cf0c770a8f92dc0`; `tpf1` `28ffe053…f45fd`
became `tpf1:7fbe649b474969e857ad7ce33cc0767e07359933c93cd4cd596f4e9235f45219`. No sample record
uses these two fallback IDs, so no other value depends on them. Changed frozen fixtures (values
only, field sets unchanged): `work-record.json`, `author-mention.json`, `canonical-researcher.json`.
No stable ID in any fixture changed (`am1:`, `sr1:`, `md1:` and all others keep their values).
Behaviour change: DOI normalization (and so `w1:doi:`, Crossref source record IDs and every ID that
normalizes a DOI) now rejects U+2007 and U+202F.

### 11.3 Repair 03 (after code review 03, human decision D11)

| Finding | Change |
|---|---|
| R3-L1 | New ID kind `src1:` (source record reference, not hashed, namespace `dblp` only; §3.5) with `StableIds.sourceRecord`, `dblpPersonRecord` and `dblpPidOfPersonRecord`. §2.1, §3.6 and §5.1 say how a `SCHOLARCHAIN` record cites a DBLP person record. The frozen match decision now asserts only a person-record name match and cites both inputs. The linked mention and the canonical researcher also cite the person record. New §7 rule: a decision involving an author mention cannot assert DBLP-PID equality. The old example is kept as `negative/match-decision-pid-equality-without-pid.json`. New tests in `ContractSuite` (chain agreement, the negative), `ValidationSuite` (the rule, `src1:` in provenance) and `StableIdSuite` (`src1:` form and PID round trip). `JsonSuite` map-rendering tests now use neutral feature keys instead of the old sample's features. |

Changed frozen values (field sets unchanged; `field-sets.json` unchanged):

| File | Field | Before | After |
|---|---|---|---|
| `match-decision.json` | `features` | `{"dblpPidEqual": 1, "nameSimilarity": 0.97}` | `{"dblpPersonNameExact": 1}` |
| `match-decision.json` | `rulesFired` | `["exact-dblp-pid"]` | `["exact-dblp-person-name"]` |
| `match-decision.json` | `reasonCodes` | `["DBLP_PID_MATCH"]` | `["DBLP_PERSON_NAME_EXACT"]` |
| `match-decision.json` | `provenance.sourceRecordIds` | `[am1:e5dcb26d…ea0889]` | `[am1:e5dcb26d…ea0889, src1:dblp:homepages/00/0001]` |
| `author-mention.json` | `provenance.sourceRecordIds` | `[am1:e5dcb26d…ea0889, md1:277e13c6…764c4a]` | adds `src1:dblp:homepages/00/0001` (third, byte order) |
| `canonical-researcher.json` | `provenance.sourceRecordIds` | `[am1:e5dcb26d…ea0889, md1:277e13c6…764c4a]` | adds `src1:dblp:homepages/00/0001` (third, byte order) |
| `negative/confidence-out-of-range.json` | features, rules, reason codes, provenance | the old match decision with confidence 1.5 | the corrected match decision with confidence 1.5, so it carries only the confidence defect |
| `negative/match-decision-pid-equality-without-pid.json` | (new file) | - | byte-identical copy of the old `match-decision.json` |

No stable ID changed: `md1:277e13c620ab398864dcfb7116781103d59c9cfecc5f9b4852e356da60764c4a` (its
inputs are source, target, policy version and run ID; none changed),
`am1:e5dcb26d242721c643149e01a03e5d5180be327b291bdd96ce64e56513ea0889`,
`sr1:acd8a31782d7458436d91d9fec9d1864393fce0e3769a8085866c8d762284d8f`, every `au1:` and all
others keep their values. No hashed formula, tag, encoding or field order changed, and
`vectors-v1.json` is unchanged (`src1:` is not hashed). Behaviour changes: `kindOf` and the
`SCHOLARCHAIN` provenance rule now accept valid `src1:` IDs, and so does graph-edge source evidence
(any stable ID); the `MatchDecision` validator rejects the PID-equality pattern above. Sign-off
item 11 (§10) is new; items 2 and 8 are affected (§3.5 formulas and the §3.6 anchor source).

### 11.4 Repair round 4 (audit 05, 2026-11-06)

Inputs: `docs/agent-runs/phase-03/audit-report-05.md` and the human's observations in
`docs/agent-runs/phase-03/prompt-final-audit.md` §3-§4 (bulk DTD `https://dblp.org/xml/dblp.dtd`
dated 2023-05-10; person-page export `https://dblp.org/pid/00/1.xml`). Scope: the bulk
`dblp.xml(.gz)` only; no person-page parsing was added.

| Finding | Change |
|---|---|
| 1 (bulk-XML scoping) | §3.6, the §5 `AuthorMention` row and the `Records.scala` `AuthorMention` doc: every "a mention carries no PID" statement is scoped to the supported bulk XML under `dblp.dtd`. That DTD (dated 2023-05-10, human-inspected) declares the `author` attributes `aux`, `bibtex`, `orcid`, `label` and `type`, and no `pid`. |
| 1 (person-page export) | §3.6 names the person-page export `https://dblp.org/pid/<pid>.xml` as a PID-bearing format (the human observed `<author pid="00/1">`) that is outside Phase 3 scope. Supporting it needs a contract amendment (X1). |
| 1 (candidate name evidence) | §3.6: exact-name equality, suffix included, is **candidate name evidence**. It is not PID evidence and not by itself proof of identity; whether it suffices is Phase 5 policy and a human decision. Suffixes are never stripped and alternate names are never treated as equal. The unverified claim that person entries list a person's name variants was removed. |
| 1 (two kinds of PID) | §3.6 and §5 define a **source-supplied** `dblp-pid` (under the source's own provenance) and an **entity-resolution-attached** `dblp-pid` (under `SCHOLARCHAIN` provenance, citing the `md1:` decision and the `src1:dblp:homepages/<pid>` person record). §10 item 11 updated. |
| 2 (§7 message rewrite) | The R3-L1 rule's behaviour is unchanged. Its message (`Validators.pidEqualityErrors`) and scaladoc no longer prescribe linking by exact name and no longer state "no PID" without scope. Old message tail: `…is an author mention, which carries no DBLP PID before entity resolution (CONTRACTS.md section 3.6); link a mention to a DBLP person record by its exact name string and cite the record (src1:dblp:homepages/<pid>)`. New message: `'<token>' asserts DBLP-PID equality, but '<am1 ID>' is an author mention, and the supported DBLP mention source, the bulk XML (dblp.xml under dblp.dtd), supplies no author PID, so PID equality cannot be evidence for it (CONTRACTS.md section 3.6); name equality is separate evidence, not PID evidence; cite the DBLP person record as src1:dblp:homepages/<pid>`. Pinned strings updated in `ContractSuite` and `ValidationSuite`; comments updated in `ContractSuite` and `Samples.scala`. The negative fixture `negative/match-decision-pid-equality-without-pid.json` is kept unchanged. |
| 3 (D11 placeholder label) | §3.6 and the `Samples.matchDecision` scaladoc label `ACCEPTED`/0.98 an illustrative placeholder for a Phase 5 policy outcome, not a claim that name equality proves identity. The linked mention's PID was attached by this name-based decision, not supplied by the source. The canonical researcher's PID anchor names the person record (its key is source-backed); the mention's cluster membership is name-based. `decision` and `confidence` are unchanged (changing them is a human decision, D13). |
| 6 (`attachedPidCitationErrors`) | New additive validation (§7): a `SCHOLARCHAIN` record carrying a `dblp-pid` (`AuthorMention.sourceAuthorIds`, including mentions in a `WorkRecord`; `CanonicalResearcher.identityAnchor` and `externalIds`; `Venue`, `Institution`, `Topic` `externalIds`) must cite an `md1:` ID and, per distinct PID, a `src1:dblp:homepages/<pid>` reference whose `dblpPidOfPersonRecord` equals it. Messages, at `$.provenance.sourceRecordIds`: `a SCHOLARCHAIN record that carries a dblp-pid (at <paths>) carries an entity-resolution-attached PID, so its provenance sourceRecordIds must cite the md1: match decision that attached it (CONTRACTS.md section 3.6)` and `a SCHOLARCHAIN record that carries dblp-pid '<pid>' (at <paths>) must cite the DBLP person record src1:dblp:homepages/<pid> in its provenance sourceRecordIds (CONTRACTS.md section 3.6); cited person records yield: <pids or none>`. Records under a source's own provenance (source-supplied PIDs) are not checked. Tests: `ValidationSuite` "finding 6" (corrected fixtures pass; `homepages/99/9999` for PID `00/0001` fails; a publication-record `src1:` fails; missing `md1:` or `src1:` fails; a second PID needs its own record; source-supplied and PID-less records pass; `Venue` follows the rule) and `ContractSuite` "finding 6" (every frozen carrier cites both). |
| 7 (nameVariant "A. Sample") | The unsourced variant "A. Sample" was dropped from `canonical-researcher.json` and `Samples.canonicalResearcher`. The remaining variant "Alex Sample" equals the cited mention's `rawName`. New `ContractSuite` test "finding 7". |
| Deferred | X1, X2 and X3 recorded in §10.1, not implemented. |
| Recovery (dispatch 19) | `ValidationSuite.scala` reformatted with `sbt -batch core/scalafmtAll` after an interrupted edit; its tests were checked for completeness against the current messages and were not weakened. This section added. |

Changed frozen values (field sets unchanged; `field-sets.json` unchanged):

| File | Field | Before | After |
|---|---|---|---|
| `canonical-researcher.json` | `nameVariants` | `["A. Sample", "Alex Sample"]` | `["Alex Sample"]` |

No other frozen file changed: positive fixtures, negative fixtures (including
`negative/match-decision-pid-equality-without-pid.json`) and `stable-ids/vectors-v1.json` are
byte-identical to their repair 03 versions (checked by `diff -r` against the previous build's
copies).

**No stable ID changed.** No formula, tag, encoding or field order changed, and `nameVariants` is not
an input of any ID. The `md1:`, `am1:`, `sr1:` and `au1:` values in the frozen fixtures are the same
set as before the round: `md1:277e13c620ab398864dcfb7116781103d59c9cfecc5f9b4852e356da60764c4a`,
`am1:e5dcb26d242721c643149e01a03e5d5180be327b291bdd96ce64e56513ea0889`,
`am1:4be473c5ee8506cd85810ce70ffb6dfb826d57d061e0f5a60e62ceb7c3b8eb23`,
`sr1:acd8a31782d7458436d91d9fec9d1864393fce0e3769a8085866c8d762284d8f` and
`au1:8cb3a41f7ed729eaf45274afccbb78a3bfff6e7ed4ee145c685d6115ea2fb863`. Behaviour change: the new
citation check rejects a `SCHOLARCHAIN` `dblp-pid` carrier without the citations above; the R3-L1
rule's message text changed. Downstream modules affected: entity-resolution (it must emit both
citations on every record it attaches a PID to), and any consumer that matches on the old R3-L1
message text. Sign-off item 11 (§10) is affected.

### 11.5 Phase 4 work package A2 (additive; proposed, awaiting human sign-off)

Added: §2.2, §2.3, three §3.5 rows (`sw1:`, `mp1:`, `mc1:`), §4.5, §5.3-§5.5, §6.1, §6.2, §7.1,
§8.1, §10.2, the `MatchCandidateKind` enum, the files listed in the source table, four positive and
six negative fixtures, four `field-sets.json` entries, and `vectors-p4-proposed.json` with its
script. Test suites added: `PreResolutionSuite`, `NormalizationSuite`, `LayoutSuite`,
`HadoopConfigSuite`; `ContractSuite` and `StableIdVectorSuite` extended.

**Unchanged:** every accepted v1 record, field, meaning, validation rule and ID; every frozen v1
fixture except the additive `field-sets.json` entries; `vectors-v1.json` (byte-identical);
`reference.conf`; `ConfigLoader` behaviour (its loading procedure was factored into a shared
`loadWith`, with identical precedence and errors); `StorageConfig.prefix` and `runPrefix`.

**Behaviour that widens (stated, not hidden):** the three new ID kinds are valid stable IDs, so
`StableIds.kindOf` recognizes them, and wherever any stable ID is accepted (`SCHOLARCHAIN`
provenance `sourceRecordIds`, `MatchDecision` source and target, graph-edge source evidence) an
`sw1:`, `mp1:` or `mc1:` ID is now accepted. This mirrors the `src1:` addition in §11.3.

### 11.6 Phase 4 work package A4 (review A repairs and P4-3; additive; proposed)

| Finding | Change |
|---|---|
| m1 | `BlockingKeys.titlePrefix` returns `Left` when no word remains after folding and checks every key it returns with `syntaxError` (§2.3). Tests: titles of only combining marks, only format characters, only short words, only punctuation (`NormalizationSuite`). |
| m2 | `AbstractRefs.dotSegmentError`: input URIs and run input URIs with a `.`/`..` segment (also percent-encoded) or an encoded separator are rejected; `file:///in/../etc/x` is not under `file:///in` (§5.4, `LayoutSuite`). |
| n3 | §5.4 and `AbstractRefs` agree: field paths are dotted source field names without a leading `/` (`abstract_inverted_index`); a leading `/` is rejected. The `LayoutSuite` OpenAlex example now uses `abstract_inverted_index`. |
| n4 | `NormalizationSuite` runs normalization, blocking keys and `pct` under the `tr` and `az` default locales, restoring every locale category in `finally`. |
| n5 | `MatchCandidate` decision-word rule (§7.1), `PreResolutionSuite`. |
| P4-3 | `UnsupportedIdentifier` (§5.6), `UnsupportedIdentifierReason` (§1), `RecordKeys.unsupportedIdentifier`, layout record type `unsupported-identifiers`; frozen positive and negative fixtures; §2.1 note that Semantic Scholar recognition is deferred (§10.2 P4-k). |

**Unchanged:** every accepted v1 record, field, meaning, validation rule, ID and frozen fixture;
`vectors-v1.json` and `vectors-p4-proposed.json`; no new ID formula. `field-sets.json` gains one
entry. **Behaviour that narrows (Phase 4 proposals only):** `titlePrefix` rejects mark-only titles
instead of emitting an empty-valued key; `AbstractRefs.render`, `parse` and `inputError` reject dot
segments, encoded separators and a leading `/` in the field path; the `MatchCandidate` validator
rejects decision-word feature names.

### 11.7 Phase 4 work order C0 (G2 follow-ups and P4-l; 2026-11-08)

| Item | Change |
|---|---|
| G2-5(b) (text only) | §5.1, §6.2 (bullet and "Reconciliation"), §8 and the `CuratedLayout` Scaladoc: the old §6.2 phrase "a run ID `run1:<uuid>` contains `:`, which S3a forbids in a segment" is replaced. S3 object keys may contain `:`; keeping `:` out of path segments is a ScholarChain convention (shared contract S3a plus the §6.2 renderer), kept for interoperability (Hadoop `Path` parsing, partition discovery, tooling), not a storage-system prohibition. Renderer, validators and tests unchanged. |
| G2 decisions (text only) | The top status note, §1 (`MatchCandidateKind`, `UnsupportedIdentifierReason`), the `sw1:`, `mp1:` and `mc1:` rows of §3.5, and the headings of §2.2, §2.3, §4.5, §5.3-§5.6, §6.1, §6.2, §7.1 and §8.1 record "approved 2026-11-08 (G2)" (with the G2-5 conditions for §6.2, and for §5.4 the G2-7b rejection). §5.4 and §10.2 P4-g: wiring the abstract-reference check into the accepted v1 `WorkRecord` validator is rejected, so it stays unwired and that validator is not tightened. §10.2 records the decision of every item P4-a to P4-k. |
| `vectors-p4-proposed.json` | **Not renamed.** `StableIdVectorSuite`, `stable_id_vectors_p4.py` (its output path and its "proposed" status field), §9, and evidence under `docs/agent-runs/` refer to the name, so renaming it would change a test resource and break those references. Its content is byte-identical. |
| P4-l (approved 2026-11-08 (P4-l), after C0; recorded in §11.8) | New record `SourceWorkAttributes` (§5.3 row, §5.7), its §7.1 validator, `RecordKeys.sourceWorkAttributes`, layout record type `source-work-attributes` (source-normalized), frozen positive `source-work-attributes.json`, three negatives, one `field-sets.json` entry, new test suite `SourceWorkAttributesSuite`, `ContractSuite` counts (26 to 27 positive files). |
| Optional | `PairConsolidation.mergeProvenance` is public (visibility only; behaviour unchanged), so other modules can reuse the §4.3/§4.5 provenance merge; tested in `PairSuite`. |

**Unchanged:** every stable-ID formula, tag, encoding and field order (no new formula: the new
record is keyed by the approved `sw1:`); every accepted v1 record, field, wire value, validator and
frozen fixture, including `WorkRecord` and its validator (G2-7b) and `WorkRecord.venueId` (null for
DBLP; no `vn1:dblp:` derivation rule); every existing `field-sets.json` entry; `vectors-v1.json`
and `vectors-p4-proposed.json` (byte-identical); every Phase 4 record and validator decided at G2.
**Behaviour that widens:** `CuratedLayout.RecordTypes.All` lists one more record type, and
`mergeProvenance` is callable outside `scholarchain.core.model`. Downstream: hadoop (job 1 may
write the new record after P4-l sign-off; it may drop its copy of `mergeProvenance`).

### 11.8 Phase 4 work order C1 (P4-l approval recorded; text only; 2026-11-08)

The P4-l sign-off (approved 2026-11-08 (P4-l)) is recorded in the top status note, the source table, §5.3, §5.7, §6.1, §6.2, §7.1, §9, §10.2 and §11.7, and the §11 heading no longer calls the contract unaccepted (R1 NIT-4); text and Scaladoc comments only, with no code, test, fixture, formula, field, wire value or validator change.

### 11.9 Phase 4 work order D1 (after review R2; text only; 2026-11-08)

R2-MINOR-1 (approved): §5.6 names job 1 (DBLP extraction) as a producer of `UnsupportedIdentifier`
for an invalid `@orcid`, as implemented by hadoop-engineer after the human's R1 MINOR-4 decision.
G2-5(a): marked done in §10.2 P4-e and in the §11 introduction (retention policy approved by the
human on 2026-11-08). §6.2 states that `rejects/`, `reports/` and `_work/` are hadoop-owned, not
core contracts and not Spark inputs. Text only: no code, test, fixture, formula, field, reason
code, wire value or validator change.

### 11.10 Phase 4 work order CD1 (D1 contracts; additive; approved 2026-11-12 (D1))

| Item | Change |
|---|---|
| D1 (a) with K1 | `ExactIdentifierOccurrence` and `IdentifierRelation` (`model/ExactIdentifierOccurrence.scala`, `model/Enums.scala`; `PersonRecordSources` = {`ORCID`}); validator; `RecordKeys.exactIdentifier`, `exactIdentifierPartition` (two overloads) and `exactIdentifierPartitionOfKey`; layout record type `exact-identifiers`; §5.8, the §6.1 partition sentence. No group or conflict record (K1). |
| D1 (b) | `PersonRecord` and `ClaimedWork` (`model/PersonRecord.scala`); validator; `RecordKeys.personRecord`; layout record type `person-records`; §5.9 with the personal-data note. F1 deferred. |
| D1 (c) | `SourceWorkTopic` (`model/SourceWorkTopic.scala`); validator; `RecordKeys.sourceWorkTopic`; layout record type `work-topics`; §5.10. |
| D1 (g) | `SourceMentionAttributes` (`model/SourceMentionAttributes.scala`); validator; `RecordKeys.sourceMentionAttributes`; layout record type `source-mention-attributes`; §5.11. |
| R7-MINOR-4 | §5.6 states `path-segment-v1` (text only). |
| R8-MINOR-6 | `src/test/resources/config/hadoop-local-example.conf`: `oversize-block-policy` is `chunk-sorted-v1` (was the placeholder `example-oversize-block-policy`); `HadoopConfigSuite` asserts the new value. No policy-name validation in core. |
| Fixtures and tests | Four positive examples and fifteen negatives (§9); four `field-sets.json` entries; new suites `ExactIdentifierSuite`, `PersonRecordSuite`, `SourceWorkTopicSuite`, `SourceMentionAttributesSuite`; `ContractSuite` inventory counts (`phase4` 6 to 10, all 27 to 31). |

**Unchanged:** every stable-ID formula, tag, encoding and field order (the new records reuse the
approved `sw1:` and `am1:` IDs and the §2 normal forms); every accepted v1 and Phase 4 record,
field, wire value, validator and frozen example; every existing `field-sets.json` entry;
`vectors-v1.json` and `vectors-p4-proposed.json` (byte-identical); `src1:` and
`MatchCandidateKind`. **Behaviour that widens:** `CuratedLayout.RecordTypes.All` lists four more
record types, and core has four more record codecs and validators. Downstream: hadoop (job 3
`exact-identifiers`, the ORCID normalizer `person-records`, `work-topics` and
`source-mention-attributes` from the OpenAlex and Crossref normalizers; run-manifest and retention
lists gain the types); entity-resolution (reads `exact-identifiers` and groups by `<namespace>:<value>`,
K1); spark (reads `work-topics`).

### 11.11 Phase 4 work order CD2 (CD1 review fixes R11, R11b-1, R11b-2; 2026-11-13)

| Item | Change |
|---|---|
| R11-MINOR-1 | The one relaxation: `ClaimedWork.externalIds` accept any §2 namespace in normal form (the D1 text; CD1 had limited them to work namespaces). §5.9 states that a non-work-namespace claimed ID is carried on the `PersonRecord` only and never becomes an occurrence; the `ExactIdentifierOccurrence` rule is unchanged (§5.8, §7.1). Tests: `PersonRecordSuite` "claimed works: non-work-namespace IDs live on the person record, never as occurrences". |
| R11b-1 MINOR-A to D, R11b2-MINOR-1 | Tests only (§9 states the coverage). |
| R11b-1 NIT-1 to NIT-3 | Test title; the `hadoop-local-example.conf` header; `CuratedLayout.RecordTypes.All` lists the four D1 types at the end (no code depends on the order; only membership is used). |
| R11-NIT-1, R11b2-NIT-1, R11b2-NIT-2 | Text: §5.6 names the record types that have a `fieldPath`; the §7.1 provenance message template; §5.8 out-of-scope note for DBLP person records. |

**Unchanged:** every stable-ID formula, record, field, wire value, frozen example, negative fixture,
`field-sets.json` entry, `vectors-v1.json` and `vectors-p4-proposed.json`. **Behaviour that
widens:** a `PersonRecord` whose claimed work carries an `orcid`, `dblp-pid` or `openalex` ID
with a letter other than `W` (for example `A` or `I`; R13a-NIT-1) now validates (it was
rejected). Downstream: hadoop (the ORCID normalizer may keep such IDs on the person record and must not emit occurrences for them); entity-resolution (may read them from
`person-records`, not from `exact-identifiers`).

### 11.12 Phase 6 work order C1C2 (DP-4 inputs and DP-6 outputs; additive; 2026-11-21)

Approved 2026-11-21 (G6-0, DP-4/DP-6), except the two new ID formulas, which were proposed, pending
independent review (G6-0), at the time of this entry; they are now approved by independent review
R-C1C2-2 (2026-11-21) under G6-0 and signed off by the human on 2026-11-21 (Phase 6 decision
register, round 2; C1C2R4 below).

| Item | Change |
|---|---|
| C1-1 (D4-2) | `ResolutionLayout` (`er-layout-v1`, `layout/Phase6Layouts.scala`): the existing entity-resolution layout, unchanged; §6.5. |
| C1-2 (D4-3) | Reading rule, §6.3; `JsonLinesFiles.isDataFile`, `dataFiles`, `readableDataFiles`. |
| C1-3 (D4-4) | `RunComplete`, `RunCompleteFile` (`model/GraphRecords.scala`), `RunCompletion.build`, `verify`, `render`, `parse`, `errors`, `RunCompleteMismatch` (`layout/RunCompletion.scala`); §6.4. |
| C1-4 (D4-6) | `ResolvedWork` v1 in core (same wire format as `er-resolved-works-v1`); validator; frozen example; `field-sets.json` entry; §5.12. |
| C1-5 (D4-5) | Discovery rule, §6.5; `GraphValidators.discoveryErrors`. |
| C2-6 (D6-4) | `TimeWindow`, `OmittedWindow`, `WindowPlan`, `TimeWindow.defaults`; §5.13. |
| C2-7 (D6-1) | `ResearcherMetricsV2` (schema version 2), `ResearcherMetricsReader`, `contracts/v2/`; §5.14, §9.1. |
| C2-8, C2-9 (D6-2, D6-3) | Metric definitions and duplicated author slots, §5.14; `GraphValidators.positionalBoundHolds`. |
| C2-10 | Node and edge property keys, §5.16; `GraphProperties`; `GraphValidators.coauthoredWithPhase6Errors`. `GraphNode`, `GraphEdge`, `CoauthorEdge` v1 unchanged. |
| C2-11 | `ComponentMembership`, `ComponentSummary`, `CommunityMembership`, `CrossCommunityEdge`, `BridgeMetric`, `Coreness`, `PathEvidence`, `HopCount`, `PathLengthEstimate`, `TemporalChange`, `SemanticSummary`, `IntegrityViolation`, `LoadFile`, `LoadManifest`; enums `IdentityStatus` (with `classify`), `BridgeMeasure`, `PathStatus`, `SummarySubjectType`, `LoadTarget` (`model/GraphEnums.scala`); `BridgeMeasures.compute`; §1, §5.15, §7.2. |
| C2-11a (DR6-1 option A, C1C2R4) | `TemporalMembershipChange`, enum `TemporalMembershipMeasure`, `TemporalMembership.jaccard`, layout type `temporal-membership`; §1, §5.13, §5.15, §6.6, §6.7, §7.2, §9. Details in the C1C2R4 entry below. |
| C2-12 | `IdKind.PathEvidence` (`pe1:`) and `IdKind.SemanticSummary` (`ss1:`), `StableIds.pathEvidence`, `semanticSummary`, `summarySubjectKinds`; §3.5 (proposed, pending independent review (G6-0)); `vectors-p6-proposed.json` (since signed off; C1C2R4). |
| C2-13 | `GraphLayout` (`graph-layout-v1`); §6.6 with the README reconciliation. |
| C2-14, C2-15 | Parquet mapping §6.7; Neptune CSV §6.8 and `NeptuneCsv`. |
| §4.4 | Heading and a note record the human's approval (G6-0, DP-6); the rule text is unchanged. |
| Validation plumbing | `Validators.schemaVersionIn` and `versionedProvenance` (new, public); `provenance` and `schemaVersion` delegate with `SchemaVersions.Supported`, so every existing rule and message is unchanged. Six `Validators` members that were `private` (`ok`, `err`, `check`, `fromEither`, `recomputed`, `common`) were widened to package-private `private[validation]`, so that `GraphValidators` in the same package can use them. This widens their visibility inside `scholarchain.core.validation` only; code outside that package still cannot see them, so the public API outside the package is unchanged (corrected wording, review R-C1C2 F13). |
| Tests | New suites `Phase6ContractSuite`, `Phase6LayoutSuite`; `Phase6Samples`; `ContractSuite` counts (`phase6` 13, all 31 to 44); `StableIdVectorSuite` reads the Phase 6 vectors; `PreResolutionSuite` expects the codes `pe`, `ss` appended to `IdKind`. |

**Unchanged:** every existing stable-ID formula, tag, encoding and field order; every existing
record, field, wire value, validator rule and message, frozen example, negative fixture and
`field-sets.json` entry; `vectors-v1.json` and `vectors-p4-proposed.json` (byte-identical);
`CuratedLayout` paths and record types. **Behaviour that widens:** `IdKind` has two more kinds (so
`StableIds.kindOf` recognizes `pe1:` and `ss1:` IDs, which were unknown before), core has fifteen
more record codecs and validators. Downstream: spark (implements the discovery rule, reads
`ResolvedWork`, writes every §5.13-§5.16 record, the graph layout, the marker, Parquet and the
Neptune CSV); entity-resolution (may write `_RUN_COMPLETE.json` and may switch to the core
`ResolvedWork`; its own record and code are untouched); storage and rag (read the graph records,
`LoadManifest`, `PathEvidence` and `SemanticSummary`); hadoop (no change; its folders already meet
§6.3).

**Repairs after review R-C1C2 (work order C1C2R; orchestrator rulings O3, 2026-11-21).** None of
the C1C2 records or formulas had been accepted, so they are changed in place; no accepted record,
formula, frozen example or field set changes.

| Finding | Change |
|---|---|
| F1 | `CrossCommunityEdge` loses `edgeId` (record, validator, frozen example `cross-community-edge.json`, and its `field-sets.json` entry changed in place). Key (`windowLabel`, `communityA`, `communityB`, `policyVersion`), A < B. The shared-`ce1:` text and its collision caveat are removed from §5.15 and §10.3. |
| F2 | `pe1:` gains `maxHops` after `policyVersion` (§3.5); `StableIds.pathEvidence` takes `maxHops`; the validator recomputes with the record's `maxHops`; vectors regenerated; frozen `path-evidence.json` `pathId` updated. |
| F3, F9 | `ss1:` gains the sorted, distinct `evidenceIds` as the last input; `text` holds the full summary, textHash is over the full text, `textRef` is only a pointer (§3.5, §5.15); `StableIds.semanticSummary` takes `evidenceIds`; the validator recomputes from the record; vectors regenerated; frozen `semantic-summary.json` `summaryId` updated. |
| F4 | `ResolvedWorkYear`, `MemberWorkYear`, `ResolvedYear` (`model/ResolvedWorkYear.scala`); §5.12.1, referenced from the D6-2 definition of works(r, w) (D6-2 text unchanged); integrity code `RESOLVED_WORK_YEAR_DISAGREEMENT`. |
| F5 | Hard v2 rule M_r <= T_r restored; §5.14 corrected. |
| F6 | `PathEvidence.edgeIds` accepts `ge1:` only. |
| F7 | Neptune vertex property columns use `(single)` cardinality; `NeptuneCsv` vertex headers and §6.8. |
| F8 | D6-3 unchanged; its limits documented in §5.14; a `DUPLICATE_SLOT_SPLIT_IDENTITY` violation lists researcher and `am1:` mention IDs (at least two of each) and its `detail` names the source records and their `authorCount` (validated); frozen `integrity-violation.json` updated. |
| F10 | `BridgeMetric` message now says "[0, 1]", matching the check `value <= 1`. |
| F11 | v2 `componentId` and `communityId` are validated as researcher IDs (`r1:` or `sr1:`). |
| F12 | `ss1` vectors carry the raw text (Scala hashes it); 3 `text` vectors, one decomposed (NFD). |
| F13 | The `private[validation]` wording above corrected. |

Downstream: spark (calls `StableIds.pathEvidence` with `maxHops` and `semanticSummary` with
`evidenceIds`; writes `CrossCommunityEdge` without `edgeId`; uses `ResolvedWorkYear` in every job;
writes `(single)` vertex headers); storage and rag (read the changed records). No other module
referenced the changed APIs at the time of the change.

**Follow-ups after review R-C1C2-2 and R-E1 (work order C1C2R2; orchestrator ruling O4,
2026-11-21).** Additive; no stable-ID formula, tag, field order, frozen example, field set or
vector changes.

| Finding | Change |
|---|---|
| R-C1C2-2 #2 | §6.8 and the `NeptuneCsv` scaladoc: replacing a single-cardinality value on reload depends on the loader parameter `updateSingleCardinalityProperties` (Phase 7 sets it; to be verified against AWS documentation by Phase 7); an empty cell cannot clear a loaded value, so Phase 7 loads each run into a fresh graph or clears stale properties. Text only; headers unchanged. |
| R-C1C2-2 #3 | The `DUPLICATE_SLOT_SPLIT_IDENTITY` `detail` check now also requires at least one `sw1:` token (a valid source work ID); §5.14 states exactly what is checked. The frozen `integrity-violation.json` already meets it. A detail with `authorCount` but no `sw1:` ID, which passed before, is now rejected (behaviour that narrows; no accepted output carries this code yet). |
| R-C1C2-2 #4 | `IdKind.PathEvidence` and `IdKind.SemanticSummary` scaladocs match §3.5 (`maxHops`; evidence IDs). Formulas and code unchanged. |
| R-C1C2-2 #5 | §5.12.1 documents the dependency on upstream four-digit year validation. Guard: a member year outside 1000..9999 is ignored and reported by `ResolvedYear.invalidYearIgnored` (new field, default false, so the return type and two-argument constructions are unchanged); `ResolvedWorkYear.MinYear`, `MaxYear`, `isValidYear`. |
| R-E1 #2 | §6.4 defines the line count; `RunCompletion.countLines(bytes: Array[Byte]): Long` on decompressed bytes. The entity-resolution `ResolveRun.lineCount` (counts `\n`, plus one when the last byte is not `\n`) gives the same result on every input and is not changed. |

Downstream: spark (should use `RunCompletion.countLines` for marker counts and handle
`invalidYearIgnored`; must keep `sw1:` IDs in duplicated-slot details); storage (Phase 7: the
Neptune reload limits). entity-resolution: no change required.

**Follow-ups after reviews R-S4, R-S1 and R-S1-2 (work order C1C2R3; orchestrator rulings O12 and
O13, 2026-11-21).** No stable-ID formula, tag, field order, frozen example, field set or vector
changes.

| Finding | Change |
|---|---|
| R-S4 F2 (O12) | `communityId` is defined as the smallest member researcher ID (byte-wise) of the community, a community being one connected part of a final-label group (`lpa-weighted-sync-selfvote-v1`); "= the final label" removed (§5.15, `CommunityMembership` scaladoc). The `CommunityMembership` validator now also requires `communityId <= researcherId` byte-wise, as for `componentId` (behaviour that narrows: a record whose community ID is above its researcher ID, which passed before, is rejected; spark `CommunitiesJob` already names each community by its smallest member, and the frozen example meets the rule). |
| R-S1 F4 | §6.7: non-`Option` fields are required in content (validated non-null before writing); the Spark Parquet writer marks every column nullable, so readers must not rely on the physical nullability flag. Text only. |
| R-S1 NIT 10 | `pe1:` and `ss1:` status changed from "proposed, pending independent review (G6-0)" to "approved by independent review R-C1C2-2 (2026-11-21) under G6-0; human stable-ID sign-off still to be recorded at the Phase 6 gate" (header, §3.5, §10.3, `StableIds` scaladocs). No formula change; the vector file `vectors-p6-proposed.json` keeps its name and content. |
| R-S1-2 observation | `CuratedLayout.validateRoot` also rejects a root that hides a `.` or `..` segment behind percent-encoding (`%2E%2E`, `.%2E`, `%2E`, any case) or contains an encoded separator (`%2F`, `%5C`), using `AbstractRefs.dotSegmentError` (§6.2). Other percent-encodings (`%20`, `%25`) stay legal, because the accepted Hadoop end-to-end test R3-NIT-1 uses a root with them. `ResolutionLayout` and `GraphLayout` reuse `validateRoot`, so they inherit the rule (tested). Behaviour that narrows for roots with encoded dots or separators. |

Downstream: spark (its community IDs must stay the smallest member, as `CommunitiesJob` already
does; roots must not use encoded dots or separators); hadoop and entity-resolution (same root rule,
no code change expected).

**DR6-1 option A, R-FINAL-06 finding 2 (core text), R-S5 finding 8 and the stable-ID sign-off (work
order C1C2R4; the human's decisions of 2026-11-21, decision register "Human decisions, round 2").**
Additive: no stable-ID formula, tag or field order, no existing record, field set, wire value,
frozen example, validator rule or message, and no vector changes. `TemporalChange` and the Phase 3
`CollaborationMetric` are unchanged.

| Item | Change |
|---|---|
| DR6-1 A (enum) | `TemporalMembershipMeasure` (`model/GraphEnums.scala`): `COMPONENT_SIZE`, `COMMUNITY_SIZE`, `COMMUNITY_MEMBERSHIP_JACCARD`, `COMMUNITIES_CONNECTED`, with the `WireEnum` codec; §1. |
| DR6-1 A (record) | `TemporalMembershipChange` v1 (`model/GraphRecords.scala`): `researcherId`, `schemaVersion`, `fromWindow`, `toWindow`, `measure`, `fromValue`, `toValue`, `delta`, `overlap`, `comparabilityNote`, `policyVersion`, `provenance`; exact semantics in §5.15; reference `TemporalMembership.jaccard` (`model/GraphContracts.scala`). |
| DR6-1 A (validator) | `GraphValidators` given `Validator[TemporalMembershipChange]`: rules in §5.15 and §7.2. |
| DR6-1 A (layout) | `GraphLayout.Types.TemporalMembership` = `temporal-membership` (family `metrics`, window = `toWindow`); §6.6. `Types.Documented` has 23 entries. |
| DR6-1 A (Parquet) | §6.7 table for the record, with content nullability. |
| DR6-1 A (tests) | Frozen `temporal-membership-change.json` and its `field-sets.json` entry; `ContractSuite` counts (`phase6` 14, all 45); `Phase6ContractSuite` cases for every rule with literal error lists, the codec, and the hand-computed Jaccard sample; `Phase6LayoutSuite` path test. |
| R-FINAL-06 #2 | §5.13 no longer refers to an undefined "documented membership overlap"; it names `TemporalMembershipChange` and states that only member sets, sizes and counts are compared. |
| R-S5 #8 | Stale "proposed, pending independent review" test comments updated (`Phase6LayoutSuite`, `PreResolutionSuite`, `StableIdVectorSuite`); the `CuratedLayout.validateRoot` scaladoc states the encoded-segment rule of §6.2 (ruling O17). Comments only. |
| Stable-ID sign-off | `pe1:` and `ss1:`: "human stable-ID sign-off still to be recorded at the Phase 6 gate" replaced by "signed off by the human on 2026-11-21 (Phase 6 decision register, round 2)" (header, §3.5, §10.3, this section, `StableIds` scaladocs). No formula change; `vectors-p6-proposed.json` keeps its name, status field and content. |

**Behaviour that widens:** core has one more record codec and validator, one more enum, and one more
documented layout type. Downstream: spark (job 9 writes `TemporalMembershipChange` rows to
`metrics/type=temporal-membership/window=<toWindow>/`, and its comparability note must no longer
claim an overlap that is not written; the hand-computed Jaccard test); storage and rag (may read the
new record; the S3 load manifest lists its files with schema version 1). hadoop and
entity-resolution: no change.

**Review R-C1C2R4 NITs (work order C1C2R5, ruling O21).** No stable-ID formula, tag, field order,
record, field set, wire value, frozen example or vector changes.

| Item | Change |
|---|---|
| NIT 1 | The `TemporalMembershipChange` overlap-bounds check runs only when both sizes are finite, whole and at least 1, so an infinite or non-whole size gives only its own size error (behaviour that narrows the error list: one duplicate overlap error is no longer emitted). Literal tests. |
| NIT 2 | `TemporalMembership.jaccard(researcherId, a, b)`: new first parameter; returns `Left` when the from-window or the to-window member set does not hold the researcher (breaking change to this reference function only; no production caller existed). §5.15 text and scaladoc updated; tests. |
| NIT 3 | `Phase6ContractSuite`: the `fromWindow = all`, `toWindow = 2021` and `researcherId = x` rejections are asserted literally with the complete error list. Tests only. |
| NIT 4 | The historical C2-12 row (§11.12) notes "(since signed off; C1C2R4)". Text only. |
| Observation | `StableIds.summarySubjectKinds` comment: a community is named by its smallest member (ruling O12). Comment only. |

Downstream: spark (S6: a Jaccard test that uses the reference must pass the researcher ID). Other
modules: no change.

### 11.13 Phase 8 work order D8-1 (INSTITUTION summary subject, chunk document types; additive)

Authority: human decision **H8-4** (`INSTITUTION` semantic-summary subject type, approved on the
conditions: existing stable IDs unchanged, contracts compatible, regression tests, documentation)
and orchestrator ruling **O3** (the `DocumentType` values that `ch1:` chunk IDs need for every
summary subject, under the same conditions; recorded for the human's review, reversible before
acceptance), both in `docs/agent-runs/phase-08/decision-register.md`.

**No existing stable ID changes.** No formula, tag, field order, existing wire value or ordinal,
record, field set, frozen example, validator message or vector file changes. The `ss1:` and `ch1:`
formulas are unchanged; only the set of accepted inputs grows. New values are appended last.

| Item | Change |
|---|---|
| H8-4 (enum) | `SummarySubjectType.Institution`, wire `INSTITUTION`, appended last (`model/GraphEnums.scala`); §1. |
| H8-4 (ID input domain) | `StableIds.summarySubjectKinds(Institution)` = `InstitutionKinds` (`in1:`, `inf1:`); the `SemanticSummary` validator uses `summarySubjectKinds`, so it accepts an institution subject and rejects any other kind under `INSTITUTION`; §3.5, §5.15. |
| O3 (enum) | `DocumentType.CommunityProfile` (`COMMUNITY_PROFILE`), `CollaborationPath` (`COLLABORATION_PATH`), `TopicSummary` (`TOPIC_SUMMARY`), `InstitutionSummary` (`INSTITUTION_SUMMARY`), appended after the original four (`model/Enums.scala`); researcher profiles keep `RESEARCHER_PROFILE` and compact paper summaries keep `WORK_METADATA`; §1, §3.5. |
| Tests | `Phase8EnumExtensionSuite`: literal `ss1:` IDs for an `INSTITUTION` subject with an `in1:` and an `inf1:` ID, literal `ch1:` IDs for each new document type (with and without ordinal), rejection of other kinds under `INSTITUTION` and of `in1:` under `TOPIC`, validator acceptance and rejection, wire and codec round trips, and ordinal pins for the old values. Expected values recomputed independently by `src/test/python/stable_id_vectors_p8.py` (standard library only; it first reproduces the frozen `ch1:` `WORK_ABSTRACT` and `inf1:` values). `Phase6ContractSuite` wire-list pin extended by `INSTITUTION`. The frozen-vector suites (`StableIdSuite`, `StableIdVectorSuite`, `Phase6LayoutSuite`) are unchanged. |

**Behaviour that widens, and downstream compile impact.** Scala 3 with `-Werror` makes a
non-exhaustive `match` on either enum a compile error. storage: `VectorMetadata` matches
`SummarySubjectType` exhaustively and needs an `Institution` case (storage-engineer, S8-1);
`IndexSchemas.forSubject` finds no index for `INSTITUTION` until an index lists it (behaviour, not
compile). The storage and `tests/**` fixture embedders match with a wildcard case and still
compile. spark: `SummariesJob` iterates `SummarySubjectType.values` for its counters, so future run
manifests gain a zero counter `summaries.INSTITUTION`; no code change. No code outside core
matches on `DocumentType`. Any consumer that lists `values` of either enum sees the appended
values.

### 11.14 Phase 9 work order D9-1 (runtime contracts; H9-2 breaking, the rest additive; ratified 2026-11-25, G9-2 and G9-5)

Authority: human decisions **H9-2** (`VerificationStatus` becomes `VERIFIED`,
`PARTIALLY_SUPPORTED`, `UNSUPPORTED`, `CONFLICTING`) and **S3** (whole-window metrics versus
filter-restricted metrics; eligibility filters kept separate), and the approved sequence S1
(`docs/agent-runs/phase-09/decision-register.md`). Pending review R-C9 and the human's gate.

**No new stable-ID formula and no existing stable ID changes.** No formula, tag, field order or
vector file changes; every frozen ID, including those in the three changed frozen files, is
unchanged. `EvidenceType` and `QueryOperation` values are appended last (ordinals of existing
values pinned in `Phase9ContractSuite`).

| Item | Change |
|---|---|
| H9-2 (breaking) | `VerificationStatus` = `VERIFIED`, `PARTIALLY_SUPPORTED`, `UNSUPPORTED`, `CONFLICTING`; `SUPPORTED`, `CONTRADICTED`, `UNVERIFIABLE` removed (rejected on read). `statusRules` and the `AnswerResponse` rules now name `VERIFIED`; §1, §7. |
| Enums (additive) | `QueryOperation.RESEARCHER_RANKING`, `SEMANTIC_EXPLANATION`; `EvidenceType.COMMUNITY`, `RANKING` with `evidenceClass`; new `EvidenceClass`, `ClaimPredicate`, `MetricScope`, `FilterKind`, `ResolutionStatus`, `AnswerReasonCode`, and the non-wire helpers `AssertionRole`, `ClaimValueFormat`, `MeasureRule`; §1, §5.17. |
| Records | `AnswerClaim.assertions`, `AnswerResponse.reasonCodes` and `abstained` (defaults; §6 exception, §9.1 note); new helper types `ClaimAssertion`, `EligibilityFilter`, `ResolutionCandidate`, `ResearcherResolution`; new record `QueryAuditRecord` (v1) with `AnswerHash`; `PlanParameters` allowlist; §5, §5.17. |
| Validation | §7 (status rules, plan parameters), §7.3 (new). `QueryPlan` now rejects any parameter key outside the allowlist (a tightening). |
| Frozen examples | `query-audit-record.json` added; `answer-claim.json`, `answer-response.json`, `query-plan.json` changed (§9, §9.1); `field-sets.json` updated for the two changed field sets and the new record. |
| Tests | `Phase9ContractSuite` (new), `Phase9Samples` (new); `Samples`, `Contracts`, `ContractSuite` (46 frozen files), `JsonSuite` (new enums), `ValidationSuite` (H9-2 status rules). |

**Downstream impact.**

- storage: `modules/storage/src/test/scala/scholarchain/storage/fixtures/StorageFixtures.scala`
  uses `VerificationStatus.Supported` (lines 179 and 190), so storage test compilation fails until
  storage-engineer updates it (S9-1). Storage main code (`QuerySessions`) handles `AnswerResponse`
  generically and compiles. Stored runtime JSON written before Phase 9 with `SUPPORTED` would no
  longer read; none exists outside tests. `STORAGE.md` mentions runtime records and may need text
  updates (storage-engineer).
- rag (R9): builds on these contracts; must emit typed assertions for `VERIFIED` claims, use
  `WHOLE_WINDOW` with eligibility filters for filtered rankings, and populate the audit record.
- tests (T9) and services (Phase 10): consume the new wire values and records.
- hadoop, entity-resolution, spark: no reference to the changed types.

### 11.15 Phase 9 repair D9-2 (review R-C9; ratified 2026-11-25, G9-2 to G9-5)

Authority: work order D9-2 (`docs/agent-runs/phase-09/work-orders/D9-2.md`) and review R-C9
(`docs/agent-runs/phase-09/reviews/R-C9.md`). M4 option (a) was the orchestrator's provisional
choice; the human ratified it on 2026-11-25 (G9-2, §9.1, §10.4).

**No new stable-ID formula, no new ID kind, and no existing stable ID changes.** No formula, tag,
field order or vector file changes; `StableIdSuite` and `StableIdVectorSuite` pass unchanged. A
`RANKING` item's `sourceUri` is a content address of its payload (`urn:scholarchain:ranking:sha256:`).
It is not an ID kind, but it is the identity input (`sourceUri`) of the item's `ev1:` ID under the
existing formula, unlike `answerSha256`, which is never an ID input (corrected by D9-4, review
R-C9-2 N3; approved by the human, G9-3; §5.17, §11.16). New `ClaimPredicate` values are appended
last; existing ordinals are pinned.

| Item | Change |
|---|---|
| M4 (a) (tightening) | `AnswerClaim.assertions`, `AnswerResponse.reasonCodes` and `abstained` lose their defaults and the `serializeDefaults` annotation: a missing key is a read error naming the key. The remaining deviation is the in-place v1 field-set change (§9.1); option (b), schema version 2, stays named. §5, §6, §9.1. |
| M2 (additive types, tightened rules) | New `RankingRecord`, `RankingRow`, `RankingSourceRef`, `RankingExclusion`, `RankingExclusionReason`, `Rankings` (rankable metrics, value format, render) and `json.RankingEvidence` (payload, content-addressed `sourceUri`, item builder and reader). `RANKING` evidence now has type-specific rules. `RANK_POSITION` value = competition rank; `measure` only a rankable `CollaborationMetric` (a `BridgeMeasure` is no longer accepted, removing the `BRIDGE_SCORE` / `PARTICIPATION_COEFFICIENT` double naming); at most one eligibility filter; `rankPositionSupport` (filter equality, complete-only). A `RESEARCHER_RANKING` step's `metric` must be rankable. §1, §5, §5.17, §7, §7.3. |
| M3 (tightening and new rules) | (a) `AnswerReasonCode.PreventsVerified`: a `VERIFIED` answer or audit record carries none of the seven codes. (b) `ClaimPredicate.supportingEvidence`, `assertionAgainstEvidence`, `answerAgainstBundle`. §5.17, §7.3. |
| m1 (additive) | `ClaimPredicate` `AUTHORED_WORK`, `WORK_VENUE`, `CROSS_COMMUNITY_EDGE`, `SUPPORTING_WORK`, `IDENTITY_MATCH_CONFIDENCE`; `AssertionRole.Venue`; helpers `canonicalPair`, `maxDecimal`. §1, §5.17. |
| m2 (new rule) | `PATH_LENGTH` / `PATH_HOP` bound to exactly one cited `GRAPH_PATH` item, in its source-to-target order (`pathSupport`). §5.17. |
| m3 (tightening) | `PlanParameters.MaxHopsLimit` 6 → 3. §5.17. |
| m4 (text only) | §5.17 states M_r = max(`teamSize` − 1) with `teamSize` the author count, and A_r = T_r / P_r over coauthors; the accepted `CollaborationMetric` wording is unchanged. |
| m5 (tightening) | `QueryAuditRecord`: `AMBIGUOUS` / `NOT_FOUND` resolutions require `IDENTITY_AMBIGUOUS` / `IDENTITY_NOT_FOUND` and a non-`VERIFIED` status; `resolutions` lists only required mentions. §5.17, §7.3. |
| n3 (text only) | `BRIDGE_SCORE` renders integer measures as `DECIMAL`. §5.17. |
| Frozen examples | `ranking-record.json` added (47 positive v1 files); `field-sets.json` gains its entry; no existing frozen file changes. §9. |
| Tests | `Phase9RankingSuite` (new); `Phase9ContractSuite` (missing-key read errors replace the default-read test; new predicates; ranking-key and `maxHops` rules); `Phase9Samples` (ranking record, `RANKING` and `GRAPH_PATH` items, ranking bundle and answer); `Contracts`, `ContractSuite` (47 files). |

**Downstream impact.**

- storage (storage-engineer): **compile break**:
  `modules/storage/src/test/scala/scholarchain/storage/fixtures/StorageFixtures.scala:197`
  constructs `AnswerResponse` without `reasonCodes` and `abstained` (observed with
  `sbt -batch storage/Test/compile`: "missing argument for parameter reasonCodes"); add
  `reasonCodes = Vector.empty, abstained = false`. `storage/compile` passes. Adaptations, not
  compile breaks: produce `RankingRecord` from `ExactRanking` (rows and ties with canonical
  `valueText`; ties and ranks on the canonical value, review m8; `missingMetrics` as
  `MISSING_METRIC_RECORD` exclusions with `complete = false`, review M1; `missingValues` as
  `NO_METRIC_VALUE` exclusions; `measure` as `bridgeMeasure`) and wrap it with
  `RankingEvidence.item`; render with `Rankings.render`; keep path evidence in source-to-target order
  (m2); cite a `COAUTHOR_EDGE` item in the fixture's `VERIFIED` `DIRECT_COLLABORATION` claim (n2),
  which `answerAgainstBundle` would otherwise reject.
- rag (R9): use `answerAgainstBundle`, `rankPositionSupport`, `pathSupport` and
  `AnswerReasonCode.PreventsVerified` in verification; emit `RANK_POSITION` with the competition
  rank and the ranking's filter; plan `maxHops` at most 3. `rag/Test/compile` passes today.
- tests (T9) and services (Phase 10): the three answer keys are now required in every JSON they
  read. `tests/Test/compile` passes today.
- hadoop, entity-resolution, spark: no reference to the changed types.

### 11.16 Phase 9 closing work order D9-4 (N3 vector; closing decisions recorded; text and tests only)

Authority: human closing decisions G9-2, G9-3, G9-4, G9-5 and G9-7 of 2026-11-25
(`docs/agent-runs/phase-09/decision-register.md`, "Closing decisions"), review R-C9-2 N3
(`docs/agent-runs/phase-09/reviews/R-C9-2.md`) and work order D9-4
(`docs/agent-runs/phase-09/work-orders/D9-4.md`).

**No runtime behavior change.** No new stable-ID formula, no new ID kind, and no existing ID,
formula, tag, field order, codec, validator, frozen example or wire value changes.
`vectors-v1.json`, `vectors-p4-proposed.json` and `vectors-p6-proposed.json` are byte-identical.

| Item | Change |
|---|---|
| N3 vector (G9-3) | New `src/test/python/stable_id_vectors_p9_ranking.py` (Python standard library only) and `src/test/resources/stable-ids/vectors-p9-ranking.json`: the literal canonical payload of the frozen `ranking-record.json`, SHA-256 `e9d4a31841d6ce4f02fc0c28f53efdd72015234a646e563f2b2db0eac45beb8d`, `sourceUri` `urn:scholarchain:ranking:sha256:e9d4a31841d6ce4f02fc0c28f53efdd72015234a646e563f2b2db0eac45beb8d`, evidence ID `ev1:af238bd67f4bbd686f7210a2e1f6582558d6990fddf36766d8cd0fd1ae5e100f`. New test in `Phase9RankingSuite`. §5.17, §9. |
| N3 documentation | §5.17 and §11.15: the `RANKING` `sourceUri` is the identity input of the existing `ev1:` formula, unlike `answerSha256` (the "same class as `answerSha256`" wording is corrected); serialization dependencies and canonicalization limitations (uPickle 4.4.3, `Json.canonicalLine`, no tool-independent specification) documented. The `RankingEvidence` Scaladoc is corrected likewise (comment only). |
| G9-2 | §9.1: option (a) recorded as a narrowly scoped, human-approved exception to §9.1; not a general relaxation. |
| G9-4 | §5.17: approval of the five predicates and the allowed-evidence table, and the division between core's structural checks and rag's binding. |
| G9-5 | §10.4, §9.1: H9-2 values, frozen `query-plan.json` change, allowlist and `maxHops` 1..3 ratified. |
| G9-7 | §5.17: open limitation L9-3 (undecided identities carry `IDENTITY_NOT_FOUND`; about 111 of 2,105 e301 researchers; Phase 10 consumer implications). No contract change. |
| Status | "proposed" replaced by the ratification of 2026-11-25 in the headings of §5.17, §7.3, §11.14, §11.15, in §9 and in the Phase 9 overview; new §10.4. |

**Downstream impact.** None in code: no type, codec, validator or ID changes. Phase 10 services and
`tests/**` should read L9-3 before they expose or assert on `IDENTITY_NOT_FOUND`. If the vector test
ever fails after a uPickle or codec change, every stored `RANKING` evidence ID would change; that
is a stable-ID change for human sign-off.

### 11.17 Phase 10 work order D10-1 (API contracts; additive; accepted 2026-11-26, G10-3; `idempotencyKeySha256` ratified, G10-9)

Authority: work order D10-1 (`docs/agent-runs/phase-10/work-orders/D10-1.md`) and human decisions
D10-D3 to D10-D6 (`docs/agent-runs/phase-10/decision-register.md`).

**No new stable-ID formula, no new ID kind, and no existing stable ID changes.** No formula, tag,
field order, existing record, field set, wire value, ordinal, codec, validator, frozen example or
vector file changes. Two content hashes are added. Neither is an ID kind, and no ID is derived from
either: `requestSha256` (SHA-256 of the canonical line JSON, like `answerSha256`) and
`idempotencyKeySha256` (SHA-256 of the §3.1 encoding with the tag
`scholarchain/api-idempotency-key-v1`). The second uses the stable-ID byte encoding with its own
domain tag, so it can never equal the hash input of an ID. It is listed here for the human, in case
it is treated as formula-class.

| Item | Change |
|---|---|
| Enums (additive) | `ExecutionMode`, `JobState`, `TraceAvailability`; §1, §5.18. |
| Types (additive) | `ApiQueryRequest` with `QueryConstraints`, `AnalysisOptions`, `RetrievalOptions`, `OutputOptions` (a client-form reader that rejects unknown and duplicate keys; §5.18, the only exception to the §6 reading rule); `JobRecord`, `JobError`, `JobStages`; `ApiIdempotencyRecord`; `QueryExecutionTrace` with `Traced`, `MetadataFilter`, `ScoreComponent`, `RetryCounter`, `CacheCounter`; `EvidenceIndexEntry`; `json.ApiHashes`. |
| Validation | §7.4 (new): `ApiValidators` givens, `jobUpdate`, `evidenceIndexAgainstBundle`. |
| Frozen examples | `job-record.json`, `api-idempotency-record.json`, `query-execution-trace.json`, `evidence-index-entry.json` (51 in `Contracts.all`), `api-query-request.json` (outside `all`); `field-sets.json` gains four entries. §9. |
| Tests | `Phase10ContractSuite`, `Phase10Samples` (new); `Contracts` (`phase10`, `apiRequest`), `ContractSuite` (counts 51). |

**Downstream impact.** All additive, so nothing outside core stops compiling.

- storage (S10-1): repositories for `JobRecord` (conditional claim and update on `version`, lease
  recovery per `jobUpdate`), `ApiIdempotencyRecord` (conditional create on `keySha256`),
  `EvidenceIndexEntry` (layout choice in §5.18) and `QueryExecutionTrace`; bounded queries only.
- rag (R10-1): writes the evidence index and the execution trace from actual execution only
  (D10-D5), and reports stages from `JobStages.All`. `JobStages.All` mirrors rag `Stages.All`;
  `tests/**` should pin that the two are equal, because core cannot import rag.
- services (SV10-1, SV10-2): read requests with `Json.parse[ApiQueryRequest]` (400 on read or
  validation errors); map unhonourable values to a typed 422 (D10-D6); hash keys with
  `idempotencyKeySha256` and never store or log the raw key; keep `JobError.message` fixed text.
  Services must bound the request body size before parsing, because the list bounds are checked
  after reading.
- tests (T10-1, T10-2): may assert on these contracts. hadoop, entity-resolution, spark: none.

### 11.18 Phase 11 work order D11-1 (review R-P11-1A F2 and F5; text and test sources only)

**Text and comments only.** No formula, tag, field order, record, field set, wire value, ordinal,
codec, validator, frozen example, vector file or stable ID changes.

| Finding | Change |
|---|---|
| F2 | The top status note no longer says that every formula awaits sign-off and that no data is durable. It lists each recorded approval (D1/D1a, G2, P4-l, D1 2026-11-12, the Phase 6 round 2 sign-off, G6-0, H8-4, H9-2 and G9-2 to G9-5, G10-3, G10-9) and names what is not separately signed off or still pending (O3 `DocumentType` values, P4-k, X1-X3). Same correction in the §3.5 `src1:` row, the §5.18, §7.4 and §11.17 headings, §9, a status line under §10, and the Scaladoc of `StableIds`, `SourceRecordIds`, `IdEncoding`, `Pairs`, `RunIds`, `Namespaces`, `ScholarChainConfig`, `PairConsolidation`, `PreResolutionRecords` and `TextNormalization`, and the comments of `UnsupportedIdentifierSuite`, `Phase4Samples` and `PreResolutionSuite`. `vectors-p4-proposed.json` (status field) and `vectors-p6-proposed.json` are **not** changed: vector files stay byte-identical (§9, §11.7) and `StableIdVectorSuite` pins both status fields; a comment there says the field is historical. Change-log headings §11.5 and §11.6 stay as written, as records of their time. |
| F5 | `NormalizationSuite` writes its zero-width and byte order mark characters as `\u` escapes instead of raw characters; the runtime strings are identical. |

**Downstream impact.** None: no type, value or behaviour changes.
