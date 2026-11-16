# ScholarChain core contracts (schema version 1)

**Status: proposed, awaiting human sign-off.** Every stable-ID formula, encoding, normalization
rule, and the pair canonicalization rule in this file need human sign-off (authority matrix gate,
`docs/agents.md` §6). Until then, downstream modules may build against them, but no data produced
with them is considered durable.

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
| `MatchCandidateKind` (Phase 4, approved 2026-11-08, G2-2) | `MENTION_MENTION` (two `am1:` mentions; symmetric), `WORK_WORK` (two `sw1:` source works; symmetric), `MENTION_PERSON_RECORD` (an `am1:` mention, left, and a DBLP person record `src1:dblp:homepages/<pid>`, right; directed) |
| `UnsupportedIdentifierReason` (Phase 4, approved 2026-11-08, G2-10; §5.6) | `UNSUPPORTED_NAMESPACE`, `INVALID_FOR_NAMESPACE` |
| `IdentifierRelation` (Phase 4, approved 2026-11-12, D1 (a); §5.8) | `RECORD_ID` (the record's own ID), `WORK_ID` (another ID of the carrying work), `RELATED_WORK_ID` (the ID of a different, related work), `AUTHOR_ID` (an author ID at one author position), `CLAIMED_WORK_ID` (a work ID a person record claims) |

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
| Source work record (Phase 4, **approved 2026-11-08, G2-1**) | `sw1:` | `H(scholarchain/sw1; sourceType, normalized sourceRecordId)` (§2.1, normalize-first). Names one work record as read from one source: a DBLP record and a Crossref record that share a DOI have one work ID `w1:doi:` and two `sw1:` IDs. Same inputs as `wf1:`, different tag, so the two never collide. `SCHOLARCHAIN` is rejected. Keys `MentionTeam` and is a side of a `WORK_WORK` candidate (§5.3). |
| Mention pair (Phase 4, **approved 2026-11-08, G2-1**) | `mp1:` | `H(scholarchain/mp1; A, B)` with (A, B) the canonical order (§4) of two `am1:` IDs; self-pairs rejected. The work is not an input, because an `am1:` ID already names one position of one source work. |
| Match candidate (Phase 4, **approved 2026-11-08, G2-1**) | `mc1:` | `H(scholarchain/mc1; candidateKind, leftId, rightId, featureSetVersion)`. For the symmetric kinds `MENTION_MENTION` and `WORK_WORK`, (left, right) is the canonical order (§4); `MENTION_PERSON_RECORD` is directed (left `am1:`, right `src1:dblp:homepages/<pid>`). Block keys, features, run and provenance are **not** inputs: the same compared pair under the same feature-set version has one ID in every run and from whichever blocks produced it (`StableIds.matchCandidate`, `matchCandidateSidesError`). |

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
| `AnswerClaim` | 1 | README fields; `verificationStatus` is the enum; added `queryId`, `ordinal` (ID inputs) |
| `AnswerResponse` | 1 | Fields: `answerId` (`an1:`), `queryId`, `answerText`, `claims`, `evidenceBundleId`, `verificationStatus`, `uncertainty`, `modelVersion` |
| `RunManifest` | 1 | Fields: `runId`, `stage`, `codeVersion`, `startedAt`, `inputs: Vector[RunInput(sourceType, snapshot, uri)]` (non-empty), `parentRunIds`, `policyVersions`, `parameters` |

Phase 4 adds the pre-entity-resolution records of §5.3 and `UnsupportedIdentifier` (§5.6), and D1
adds `ExactIdentifierOccurrence`, `PersonRecord`, `SourceWorkTopic` and `SourceMentionAttributes`
(§5.8-§5.11).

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
  whitespace, trailing `/`, `:` in the path, or empty/`.`/`..` segment; never rewritten. Examples:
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

Phase 4 (additive, proposed): four positive examples, `mention-team.json`,
`mention-authorship.json`, `mention-pair-candidate.json` and `match-candidate.json` (25 positive
files in total; `field-sets.json` gains their four entries and no existing entry changes), and six
negatives: `mention-pair-wrong-order.json`, `mention-pair-position-outside-team.json`,
`mention-pair-team-size-one.json`, `mention-team-duplicate-mention.json`,
`match-candidate-unsorted-block-keys.json`, `match-candidate-self-pair.json`.

Phase 4 A4 (additive, proposed): one positive example, `unsupported-identifier.json` (26 positive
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

The proposed Phase 4 kinds have their own script and file, so `vectors-v1.json` stays
byte-identical: `src/test/python/stable_id_vectors_p4.py` writes
`src/test/resources/stable-ids/vectors-p4-proposed.json` (status field "proposed, awaiting human
sign-off"; 12 vectors of `sw1`, `mp1` and `mc1`). To regenerate:
`python3 -I modules/core/src/test/python/stable_id_vectors_p4.py modules/core/src/test/resources/stable-ids/vectors-p4-proposed.json`.
`StableIdVectorSuite` checks both files; hashed-kind coverage is over their union.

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

