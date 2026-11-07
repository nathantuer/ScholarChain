# ScholarChain core contracts (schema version 1)

**Status: proposed, awaiting human sign-off.** Every stable-ID formula, encoding, normalization
rule, and the pair canonicalization rule in this file need human sign-off (authority matrix gate,
`docs/agents.md` §6). Until then, downstream modules may build against them, but no data produced
with them is considered durable.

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

## 1. Enums and wire values

All enums are written as fixed, case-sensitive strings. Any other string is rejected on read.

| Enum | Wire values |
|---|---|
| `SourceType` | `DBLP`, `OPENALEX`, `ORCID`, `CROSSREF`, `SEMANTIC_SCHOLAR`, `ARXIV`, `OPENCITATIONS` (S1, with manifest keys `dblp`, `openalex`, `orcid`, `crossref`, `semantic_scholar`, `arxiv`, `opencitations`), plus core-only `SCHOLARCHAIN` (records derived by a ScholarChain run; manifest key `scholarchain` is never used in the dataset manifest) |
| `MatchOutcome` | `ACCEPTED`, `REJECTED`, `UNRESOLVED` (includes abstention), `CONFLICT` (README "Entity linkage policy") |
| `EvidenceType` | `WORK_METADATA` (bibliographic work record), `AUTHORSHIP` (work-to-researcher link), `COAUTHOR_EDGE` (aggregated edge), `GRAPH_PATH` (path through the graph), `TEXT_CHUNK` (retrieved text or profile), `METRIC` (researcher metric record), `MATCH_DECISION` (entity-resolution decision), `AFFILIATION`, `TOPIC_ASSIGNMENT` |
| `CollaborationMetric` | `PUBLICATION_COUNT`, `DISTINCT_COAUTHOR_COUNT` (coauthor breadth), `TOTAL_COAUTHOR_OCCURRENCES`, `AVERAGE_COAUTHORS_PER_PAPER`, `MAXIMUM_COAUTHORS_ON_ONE_PAPER` (maximum team size), `WEIGHTED_DEGREE`, `JOINT_PUBLICATION_COUNT` (direct collaboration), `SHORTEST_PATH_LENGTH`, `COMPONENT_ID`, `COMMUNITY_ID`, `BRIDGE_SCORE`, `CORENESS` |
| `QueryOperation` | `RESEARCHER_LOOKUP`, `COAUTHOR_BREADTH`, `MAXIMUM_TEAM_SIZE`, `DIRECT_COLLABORATION`, `SHORTEST_PATH`, `CONNECTED_COMPONENT`, `COMMUNITY`, `BRIDGE_RESEARCHERS`, `TEMPORAL_CHANGE`, `TOPIC_PROFILE`, `INSTITUTION_PROFILE`, `EVIDENCE_LOOKUP` (README research questions, line 465) |
| `VerificationStatus` | `SUPPORTED` (all of the claim supported by cited evidence), `PARTIALLY_SUPPORTED`, `CONTRADICTED` (cited evidence contradicts it), `UNSUPPORTED` (evidence checked, does not support), `UNVERIFIABLE` (no stored record can verify it; labeled per CLAUDE.md rule 6). The first three require at least one evidence ID. |
| `GraphNodeType` | `Researcher`, `AuthorMention`, `Work`, `Venue`, `Institution`, `Topic`, `TextChunk`, `DatasetSnapshot` (README spelling) |
| `GraphEdgeType` | `AUTHORED`, `RESOLVES_TO`, `COAUTHORED_WITH` (the only undirected type), `PUBLISHED_IN`, `AFFILIATED_WITH`, `HAS_TOPIC`, `DERIVED_FROM`, `SUPPORTED_BY` |
| `DocumentType` (added; chunk/profile ID input) | `WORK_ABSTRACT`, `WORK_METADATA`, `RESEARCHER_PROFILE`, `COLLABORATION_SUMMARY` |
| `VenueType` (added) | `CONFERENCE`, `JOURNAL`, `WORKSHOP`, `BOOK`, `REPOSITORY`, `OTHER` |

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
| Chunk or profile | `ch1:` | `H(scholarchain/ch1; entityId, sourceVersion, documentType, optional ordinal, textHash)`; ordinal is absent for one-unit documents such as a researcher profile, otherwise the 0-based chunk index |
| Graph edge | `ge1:` | `H(scholarchain/ge1; edgeType, from, to, policyVersion, list(sourceEvidence))`. Undirected types (`COAUTHORED_WITH`) use canonical (from, to); directed types keep order and reject self-loops. **Source evidence** = the sorted (byte-wise UTF-8), deduplicated, non-empty list of stable IDs of the records the edge is derived from: for `COAUTHORED_WITH` the `ce1:` coauthor edge ID (which carries window and policy); for `AUTHORED` the `au1:` authorship ID; for `RESOLVES_TO` the `md1:` match decision ID; otherwise the IDs of the deriving records. `graphEdge` and the GraphEdge validator apply one rule (`StableIds.sourceEvidenceError`): every entry must be a ScholarChain stable ID that validates, and for `COAUTHORED_WITH` a `ce1:` ID. |
| Evidence | `ev1:` | `H(scholarchain/ev1; evidenceType, sourceUri, optional workId, optional chunkId, optional list(graphPath))`. Score, text and provenance are **not** inputs, so the same evidence retrieved by different runs has one ID that resolves to one stored record. Graph path (`StableIds.evidenceGraphPath`, review 01 N4): `COAUTHOR_EDGE` evidence names one undirected edge, so its path, when present, must be exactly two endpoints and is hashed in canonical pair order (§4); the ID does not depend on direction, and a stored reversed path is rejected. `GRAPH_PATH` evidence keeps path order **by design**: it is the ordered answer from a query's start node to its end node, and a claim cites the path as presented; the reversed walk is a different evidence record. |
| Match decision | `md1:` | `H(scholarchain/md1; sourceId, targetId, policyVersion, runId)`; `sourceId` and `targetId` must be ScholarChain stable IDs (for example a mention `am1:` and a researcher), never raw source record IDs |
| Evidence bundle | `eb1:` | `H(scholarchain/eb1; queryId, list(sorted distinct evidence IDs))` |
| Query plan | `qp1:` | `H(scholarchain/qp1; runId of the runtime request, question)` |
| Claim | `cl1:` | `H(scholarchain/cl1; queryId, 0-based ordinal, text)` |
| Answer | `an1:` | `H(scholarchain/an1; queryId, evidenceBundleId, answerText)` |
| Dataset snapshot node | `ds1:` | `ds1:<manifest key>:<snapshot>` (not hashed) |
| Source record reference | `src1:` | `src1:<ns>:<normalized source record ID>` (not hashed), `ns` = `dblp` only, body = the §2.1 DBLP record key (`StableIds.sourceRecord`). Used in `SCHOLARCHAIN` provenance to cite a source record (§2.1, §3.6). A DBLP person record of PID `p` is `src1:dblp:homepages/<p>` (`StableIds.dblpPersonRecord`); `StableIds.dblpPidOfPersonRecord` gives the PID back and rejects any reference that is not under `homepages/`. Other namespaces are rejected until a form is added (additive). Added in review 03 R3-L1; proposed, needs sign-off (§10 item 11). |
| Run | `run1:` | `run1:<lowercase UUID version 4>`, §3.7 |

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

### 4.4 Undated works (review 01 L7; proposed, needs human sign-off)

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
| `AnswerClaim` | 1 | README fields; `verificationStatus` is the enum; added `queryId`, `ordinal` (ID inputs) |
| `AnswerResponse` | 1 | Fields: `answerId` (`an1:`), `queryId`, `answerText`, `claims`, `evidenceBundleId`, `verificationStatus`, `uncertainty`, `modelVersion` |
| `RunManifest` | 1 | Fields: `runId`, `stage`, `codeVersion`, `startedAt`, `inputs: Vector[RunInput(sourceType, snapshot, uri)]` (non-empty), `parentRunIds`, `policyVersions`, `parameters` |

Helper value types (components, not top-level records; covered by their parent's version):
`SnapshotRef(sourceType, snapshot)`, `ExternalId(namespace, id)`, `QueryStep`, `RunInput`.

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
  value without escaping) and must not be `unresolved` (any case): a record exists only for a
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

## 6. JSON wire conventions (uPickle 4.4.3)

Observed and frozen by `JsonSuite` and the contract fixtures:

- Field names are the Scala field names (camelCase). Compact output (`Json.compact`) keeps
  declaration order.
- Every field is always written. Records declare no default values, so nothing is omitted.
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
  when present, is exactly two endpoints in canonical order (never swapped).
- `EvidenceBundle`: evidence IDs distinct; items valid.
- `QueryPlan`: steps non-empty; window both set or both null, start <= end.
- `AnswerClaim` and `AnswerResponse`: `SUPPORTED`, `PARTIALLY_SUPPORTED` and `CONTRADICTED` need
  evidence; every status other than `SUPPORTED` needs an `uncertainty` statement; an answer is
  `SUPPORTED` only with at least one claim and every claim `SUPPORTED`; claim ordinals 0..n-1 and
  `queryId` equal to the answer's.
- `RunManifest`: `stage` matches `^[a-z][a-z0-9-]*$`; inputs non-empty, with valid snapshots (a
  `SCHOLARCHAIN` input is `run-<uuid>`) and absolute URIs; no run is its own parent; provenance is
  `SCHOLARCHAIN` with the same run ID, and its `sourceRecordIds` are the sorted, distinct `ds1:` IDs
  of the inputs.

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
`SCHOLARCHAIN` snapshot that is not `run-<uuid>`. `StorageConfig.runPrefix(zone, runId)` renders a
run's prefix, for example `s3://<bucket>/derived/scholarchain/snapshot=run-<uuid>/`.

Example environment file (placeholders only): `src/test/resources/config/local-example.conf`.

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

Independent stable-ID vectors (review 01 N2): `src/test/python/stable_id_vectors.py` re-implements
the §3.1 encoding with the Python standard library only (no ScholarChain code) and writes
`src/test/resources/stable-ids/vectors-v1.json`. To regenerate:
`python3 -I modules/core/src/test/python/stable_id_vectors.py modules/core/src/test/resources/stable-ids/vectors-v1.json`.
`StableIdVectorSuite` checks every vector against the Scala functions, requires a vector for every
hashed kind, and checks that the frozen sample IDs appear among the vectors.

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

## 10. Items needing human sign-off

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

## 11. Change log (contract not yet accepted; still proposed, awaiting human sign-off)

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
