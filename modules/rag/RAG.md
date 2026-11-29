# ScholarChain RAG design, Phase 8 (`modules/rag`)

Design R8-0, repaired by R8-0R after review R-D8 under rulings O7 and O9
(`docs/agent-runs/phase-08/decision-register.md`). Implementation order: R8-1. Module graph
unchanged: rag → storage → core. Sources: SPARK.md §8j (job 10, `p6-summary-v1`), STORAGE.md §5
and §16 (the O9 shared contract), CONTRACTS.md §3.5, §5.4, §5.13-§5.16, §6.6, e301 report §5,
Phase 8 common rules (H8-1 to H8-5). Markers: `[V]` = verified on a public page and archived in
`docs/agent-runs/phase-08/bedrock-titan-verification.md` (reverify before live use, H7-5); `[NF]`
= not found there; `[e301]` = a count from the e301 report (the R8-1 dry run, §9, reports the
actual counts). The professor Q&A items Q1-Q3 are **human-reported and unverified** (the source is
not in the repository).

## 0. Dependencies on other owners (sequence per O9: B8-1, then D8-1, then S8-1, then R8-1)

- **D8-1 (domain-engineer):** `SummarySubjectType.Institution` (`INSTITUTION`, kinds `in1:`/`inf1:`)
  and `DocumentType` values for every summary subject (§3). rag uses whatever wire names D8-1
  ratifies, through one function `RagDocumentTypes.of(subjectType)`.
- **S8-1 (storage-engineer, STORAGE.md §16):** `EmbeddingModelDescriptor`, `Embedder`,
  `CorpusUnit`/`UnitMetadata`/`ChunkSpec`, the plan request with `corpusRunId`, the runner, the
  retrieval port (`SearchFilters`, `fetchText`) and the Parquet reads. Field names in this file
  follow O9; where §16 spells one differently, §16 wins and R8-1 follows it.
- **B8-1 (build-engineer):** `software.amazon.awssdk:bedrockruntime` in the ledger, and rag's own
  `Optional` Parquet/Hadoop set (the same three modules and versions as storage's), so rag's
  compile, test and run classpaths can call storage's `ParquetRows` on a `file://` graph root;
  `Optional` does not flow to `services` (R-D8-2 NIT-8, rag side). No Secrets Manager dependency
  (O7 O-5).

## 1. Corpus inventory (e301 graph run; one document per (index, subject, window, document type))

Inputs: the graph run's `S3` load manifest (every Parquet table, SHA-256 verified by storage
before reading) and its `S3_VECTORS` manifest (the Phase 6 summaries). The builder reads tables,
never raw datasets. `H` = headline window `w1985-2026`; non-headline = `w1985-2015`,
`w2016-2020`, `w2021-2026`, `w2015-2026` (the windows of the graph run manifest, never
hard-coded). Review R-P11-1D NIT-5: Phase 6 summaries are taken one per summary ID; identical
repeats are kept once and counted (`phase6SummaryRepeats`), and repeats whose content differs are
rejected, every copy (`PHASE6_SUMMARY_CONFLICT`, with the summary ID), and produce no unit.

| Index | Subject (ID kind) | Window | Phase 6 (`p6-summary-v1`, unchanged) | rag (`rag-summary-v1`) |
|---|---|---|---|---|
| `researcher-profile-v1` | RESEARCHER (`r1:`/`sr1:`) | H; each non-headline | 2,105 (H) [e301] | 973 + 301 + 881 + 1,223 = 3,378 [e301] (one per researcher present in the window's `ResearcherMetricsV2`) |
| `collaboration-community-v1` | COMMUNITY (smallest member `r1:`/`sr1:`) | H; each non-headline | 186 (H, size >= 5) [e301] | every non-headline community of size >= 5 (O7 O-1); at most 616 (below) |
| `collaboration-path-v1` | PATH (`pe1:`) | every window | 50 (every FOUND path) | none |
| `paper-abstract-v1` | WORK (`w1:`/`wf1:`) | H | 4 | every other dated work in the graph: 538 [e301] |
| `topic-institution-summary-v1` | TOPIC (`tp1:`/`tpf1:`) | H | 415 | none |
| `topic-institution-summary-v1` | INSTITUTION (`in1:`/`inf1:`, D8-1) | H | none | every institution with >= 1 `AFFILIATED_WITH` edge; at most 411 [e301] |

Non-headline communities of size >= 5: per window at most min(communities, floor(researchers /
5)) = min(224, 194) + min(72, 60) + min(142, 176) + min(220, 244) = 194 + 60 + 142 + 220 = 616
[e301]. **Upper bound on e301: 7,703 documents** (2,105 + 3,378 + 186 + 616 + 50 + 542 + 415 +
411), under the human-reported, unverified Q1 allowance of 10,000; nothing is added to reach a
count. **Actual (R8-1 dry run, §12): 7,403 documents**, the bound less 300 non-headline
communities (316 of at most 616 have 5 or more members). Exclusions are counted in the corpus
report, never silently dropped: `communitiesBelowMinSize.<window>` (every window, headline
included: every community of 1-4 members), `institutionsWithoutFacts`, `institutionsEdgeFactsOnly`
(O-3), `worksUndated`, `paperSourceOmitted`, `researcherYearCountMismatch.<window>`,
`textNotNfcNotChunked`, `sourceDatasetsRunLevelFallback`, and per index, subject type and template
version the Phase 6 and rag counts.

**1.1 Windowed researcher profiles (rag).** Per window w, from: `ResearcherMetricsV2`
(`metrics/type=researcher-collaboration/window=w`), `ComponentMembership`, `CommunityMembership`,
`BridgeMetric` (3 measures), `Coreness` (each `window=w`), `GraphEdge` `COAUTHORED_WITH`
(`edges/type=coauthored-with/window=w`; top 5 partners by `jointPublicationCount`, ties smallest
ID, with first and last year), `maxTeamWorkIds` (first 3) with work node title and year, up to 5
topics of those works (`HAS_TOPIC`, by topic ID), and **works by year**: an aggregate over
`AUTHORED` edges of the researcher joined with work nodes whose `year` lies in w (rule recorded in
`metricsUsed["worksByYear.source"]`). The per-year counts must sum to `publicationCount`; on a
mismatch the document is not built and `researcherYearCountMismatch` counts it (a data defect,
reported, never papered over). Evidence: researcher, component and community IDs, partner IDs,
their `ge1:` and `ce1:` IDs, listed work IDs and their `au1:` authorships, topic IDs and the
`HAS_TOPIC` `ge1:` edges, and the `au1:` authorships of the works-by-year aggregate up to 20
(`AggregateEvidenceLimit`, as Phase 6); above 20 the rule's table key is recorded
(`worksByYear.evidence`).

**1.2 Communities (O7 O-1).** Minimum size **5 in every window**, the Phase 6
`MinCommunitySize`. Communities of 1-4 members get no document and are counted. Facts: as Phase 6
`communityText` (size, top 5 members by W_r with W_r from that window's `ResearcherMetricsV2`,
the two cross-community aggregates over `metrics/type=cross-community-edges/window=w` with the
same rule and evidence limit). Headline communities >= 5 stay Phase 6 documents, so rag renders
only non-headline ones.

**1.3 Community dominant topic: gap kept (O7 O-2).** A dominant-topic rule would be a new metric
definition that H8-4 did not approve. No `dominantTopic` text or metadata; the community index has
no topic filter. Recorded as a limitation.

**1.4 Compact paper summaries (rag).** Subject WORK, window H, for every work node with a `year`
and no Phase 6 work summary. Facts: node `title`, `year`, `teamSize`, `sourceWorkCount`; venue via
the work's `PUBLISHED_IN` edge (at most one, SPARK.md §5.2) and the venue node `name`,
`venueType`; up to 5 topics via `HAS_TOPIC` (by `score` descending, absent last, ties topic ID;
scores not printed); authors via `AUTHORED` edges (by the edge's `position`, ties researcher ID),
up to 20 with "(20 of N authors listed)" when more. Evidence: work ID, venue ID and its
`PUBLISHED_IN` `ge1:`, topic IDs and `HAS_TOPIC` `ge1:`, author IDs and their `au1:`. Undated
works get none (`worksUndated`; 0 on e301). No abstract text is read or emitted (only
`abstractTextRef` exists, CONTRACTS.md §5.4). **Metadata `source` (O9):** the source type of the
work's selected member record, only when a table of the graph run's `S3` manifest names it; the
`Work` node carries no such property (CONTRACTS.md §5.16) and no listed table maps a resolved work
to its selected member, so on e301 it is expected to be omitted for every paper and counted
(`paperSourceOmitted`). Never inferred from the work ID namespace or from mentions.

**1.5 Institution summaries (rag; O7 O-3).** Subject INSTITUTION, window H. An institution with no
`AFFILIATED_WITH` edge from a researcher node has only a name: no document (`institutionsWithoutFacts`).
Facts: node `name`, `countryCode` (only when present); affiliated researchers = distinct `fromId`
of its `AFFILIATED_WITH` edges (aggregate); affiliated works = the works of the `AUTHORED` edges
whose `mentionId` is in an `AFFILIATED_WITH` edge's `sourceEvidenceIds` (CONTRACTS.md §5.16),
aggregate; up to 10 researchers (by affiliated works descending, ties ID); up to 5 works (year
descending, ties ID); up to 5 topics of the affiliated works with their work counts (descending,
ties ID). No affiliation-year clause (the edge has at most one per pair and usually no `year`,
SPARK.md §5.2). **Affiliations are not window-specific** (`AFFILIATED_WITH` is `window=all`); the
text says "recorded affiliation", never "in window". Per O7 O-3: if the dry run shows that the
evidence mentions do not join to `AUTHORED` mentions, the affiliated-works and topic parts are
dropped and only edge-backed facts stay; nothing is inferred. Evidence: institution ID,
`AFFILIATED_WITH` `ge1:` IDs, listed researcher, work, `au1:`, topic and `HAS_TOPIC` IDs;
aggregates beyond 20 rows by rule key, as 1.1.

**1.6 Topics, paths, headline profiles.** Reused unchanged. Topics are not windowed (`HAS_TOPIC`
is `window=all`; H covers every dated work), so no windowed topic documents.

**1.7 `ss1:` inputs and provenance.** `StableIds.semanticSummary(subjectType, subjectId,
windowStartYear, windowEndYear, "rag-summary-v1", IdEncoding.textHash(text), evidenceIds)`; the
record passes the core validator (ID recomputed) before it enters the corpus, else it is a
rejected record with the validator message. `textRef` = None (storage writes the full document).
Provenance: `SCHOLARCHAIN`, `runId` = the Phase 8 **corpus run** (`--run-id`, so a rebuild under
the same run is byte-identical), `snapshot` = `run-<uuid>`, `upstreamSnapshots` = the graph run
(`SnapshotRef(SCHOLARCHAIN, run-<graph uuid>)`) plus the graph run manifest's source snapshots,
`sourceRecordIds` = the evidence IDs, `policyVersion` = the graph run's. `metricsUsed` adds
`graphRunId` and `templateVersion`. The same corpus run ID is passed to storage's plan request as
`corpusRunId` (O9, M3), so the planner accepts rag records (`CORPUS_RUN_MISMATCH` otherwise).

**1.8 Corpus units handed to storage (O9 shared field list).** `CorpusUnit(summary, index,
documentType, extra, chunks, sourceRefs)`:
- `documentType`: `researcher-profile`, `collaboration-community`, `paper-abstract`,
  `collaboration-path`, `topic-summary`, `institution-summary` (storage §16.6 values win).
- `extra` (`UnitMetadata`), only values present in a table: `researcherId`, `communityId` (from
  the window's `CommunityMembership`), `topicIds` (<= 5, as listed), `institutionIds` (researcher
  units: <= 3, ranked by the number of distinct `am1:` IDs in the `AFFILIATED_WITH` edge's
  `sourceEvidenceIds`, ties institution ID; the same set on every window's profile, because
  affiliations are not window-specific), `workId`, `year`, `venueId`, `venueEdgeId`, `source`
  (1.4), path endpoints and `pathLength`, and required `sourceDatasets`. **`sourceDatasets`
  (R-D8-2 MINOR-4, O10):** the source types (`ds1:<key>:…` IDs) of the unit's own provenance
  `sourceRecordIds` when it has any; otherwise the producing (graph) run's datasets, and the unit
  is counted in `sourceDatasetsRunLevelFallback`. The `sourceDataset` filter is a one-value `$in`
  (`[U]` until the live run). On e301 every unit falls back (7,403 of 7,403): summary provenance
  cites evidence IDs, not dataset snapshots, so the filter cannot narrow e301 results. A topic unit
  carries `topicIds` = [subject] and an institution unit `institutionIds` = [subject] (storage fills
  them when empty, NIT-5). No `origin` field: `templateVersion` tells Phase 6 and rag documents
  apart.
- `chunks`: §3 (empty for single-unit documents).
- `sourceRefs`: `LoadFile.path` (as written) and `sha256` of **every table file a row of this
  unit was read from** (rag reads per `LoadFile`, so each row knows its file), sorted, distinct;
  for a Phase 6 summary, its `S3_VECTORS` manifest file. Never empty.

## 2. Templates (`rag-summary-v1`)

- Pure functions `Facts => String` in `scholarchain.rag.templates`; no clock, locale, randomness,
  map iteration order or LLM. Wording of the researcher and community templates follows Phase 6
  `researcherText`/`communityText` sentence for sentence, so one index holds homogeneous text;
  1.1 appends "Publications by year: 2017: 2; 2019: 1." The paper template adds "Venue: <name>
  (<id>[, <venueType>])." Institution: "Institution <name> (<id>)[, country <cc>]: recorded
  affiliation for N researchers on M works. Researchers: …. Works: …. Topics of these works:
  <name> (<id>), k works; …."
- Numbers: `TextFormat.num`, `counted`, `countedNum` re-implemented in rag with the exact
  `SummariesJob.num` rules (whole values without a fraction, others HALF_UP to 4 decimals,
  trailing zeros stripped; singular noun for exactly 1). rag cannot import spark; a test pins the
  same literal vectors as `SummariesSuite`.
- **Optional fact → omitted clause.** Every optional field is an `Option`; absent means the
  clause is not written (never "unknown", 0 or a default).
- Every printed number has a `metricsUsed` entry with its exact value, or is a year of a listed
  edge or work node; aggregates record `<name>.source` (rule and table key) and `<name>.evidence`.
- Any template change is `rag-summary-v2` (new `ss1:` IDs, new documents; never overwritten).

## 3. Chunking (`chunk-v1`; O9 chunk contract)

- A document whose text has at most `rag.chunk.max-chars` code points (default 8,000; at most the
  descriptor's `maxInputChars`, §4) is **one unit** with vector key = its `ss1:`; no `ch1:` is
  minted. All e301 template outputs are bounded (top-5, top-20 lists), so all or nearly all are
  single units; the dry run reports `chunkedDocuments` and the longest text.
- Longer text: each chunk is the **exact substring** `[startChar, endChar)` of `summary.text`
  **exactly as stored** (R-D8-2 MINOR-2: never normalized before cutting), offsets in **Unicode
  code points**; no prefix, no suffix, no trimming. From start s, the end e is the last sentence
  end (the position after `". "`) in (s, s + max]; else the last position after a whitespace
  there; else s + max. The next start is the first sentence end in [max(e − overlap, s + 1), e),
  else e (`rag.chunk.overlap-chars` default 200; overlap allowed). Ordinals 0, 1, … and starts are
  strictly increasing; the last chunk ends at the text length; chunks cover the whole text. Core
  hashes the NFC form, so a text that needs chunking but is not already NFC is **not chunked**:
  it gets no unit (`TEXT_NOT_NFC` rejection, counter `textNotNfcNotChunked`).
- `ChunkSpec(chunkId, entityId, sourceVersion, documentType, ordinal, startChar, endChar, text)`:
  `entityId` = the parent `ss1:`, `sourceVersion` = `chunk-v1-<max>-<overlap>`, `documentType` =
  storage's `Corpus.chunkDocumentType(subjectType)`, `ordinal` = i, `text` = the substring, and `chunkId` =
  `StableIds.textUnit(entityId, sourceVersion, documentType, Some(ordinal),
  IdEncoding.textHash(text))`. storage recomputes `ch1:` from the spec and checks the text equals
  the parent substring (`INVALID_CHUNK_ID`, `CHUNK_NOT_IN_PARENT`).
- Mapping (D8-1 wire names): RESEARCHER → `RESEARCHER_PROFILE`, WORK → `WORK_METADATA` (a compact
  paper summary is rendered metadata, not an abstract), COMMUNITY, PATH, TOPIC, INSTITUTION → the
  D8-1 values.
- **Chunk evidence (R-D8-2 MINOR-1).** A chunk carries no evidence of its own. rag relies on
  storage's verified `fetchText`: for a `ch1:` hit it reads the chunk document and the parent
  (through `evidenceRef`), recomputes the parent `ss1:` and the text hashes, checks that the chunk
  text equals `parent.text[startChar, endChar)`, and returns the parent's evidence IDs with
  `parentSummaryId`, `startChar`, `endChar`. rag reads no S3 object outside the port.
- Only permitted text is chunked: rag template output and Phase 6 summaries. No abstracts.

## 4. Embedding model descriptors and versioning

Values rag supplies to storage's `EmbeddingModelDescriptor` (provider, model ID, dimension,
normalization, metric, `maxBatchSize`, `maxInputChars`, input transform). The canonical version
string is storage's function (§16.1):
`emb1;<provider>;<modelId>;d<dimension>;<normalization>;<metric>;in=<inputTransform>`.

| Provider | Model ID | Dim | Normalization | Metric | `maxBatchSize` | `maxInputChars` | Version string |
|---|---|---|---|---|---|---|---|
| `bedrock` | `amazon.titan-embed-text-v2:0` [V] | 1,024, the default [V] | `l2`: request `normalize: true` (default true [V]); verified, never renormalized | cosine (project choice; no AWS recommendation [NF]) | 1 (one `inputText` per `InvokeModel` [V]) | 50,000 chars and 8,192 tokens [V]; rag uses 8,000 chars (§3) | `emb1;bedrock;amazon.titan-embed-text-v2:0;d1024;l2;cosine;in=identity` |
| `voyage` | `voyage-4-lite` [V] | 1,024, the default (`output_dimension`) [V] | `l2c`: L2-normalised client-side by rag (service normalization [NF]) | cosine | 64 configured (<= 1,000 inputs and 1M tokens per request [V]) | 8,000 chars (context 32,000 tokens [V]) | `emb1;voyage;voyage-4-lite;d1024;l2c;cosine;in=voyage-rt` |
| `offline-test` | `hashed-tokens-v1` | config (1,024; tests 16 or 64) | `l2` | cosine | 1,000 | 8,000 | `emb1;offline-test;hashed-tokens-v1;d<d>;l2;cosine;in=identity` |

`in=identity`: the stored text is embedded exactly, so `textHash` covers the model input.
`in=voyage-rt`: Voyage `input_type` prepends a retrieval prompt [V], `document` for corpus units
and `query` for queries, so the model input is not the stored text alone; the transform is named
in the version string.

Rules: (1) stored and query embeddings use the same descriptor; a query whose version differs
from the index's bound `embeddingModel` is refused (`MODEL_MISMATCH`, storage). (2) Any change of
provider, model, dimension, normalization, metric or input transform is a new version string and
a **new index** (`-v2` or a new bucket), never an overwrite; providers are never mixed in one
index. (3) Every vector is checked by storage (count, length, finite, |‖v‖ − 1| <= 1e-3); a
Titan vector is never renormalized; a Voyage vector is normalized once by rag, and a zero-norm
vector is a non-retryable `EMBEDDING_INVALID`.

## 5. Providers (implement storage's `Embedder`)

**5.0 Result and cost counts (O9, M4).** `embed(texts, purpose)` returns the vectors plus `inputChars`
(sum of code points of the texts sent) and `inputTokens: Option[Long]` (the provider's own count
when it reports one: Titan `inputTextTokenCount` summed over calls [V], Voyage `usage.total_tokens`
[V]; None for `offline-test`). storage aggregates them into the load report's `costAndObjects`
section. Prices: Titan per-token price [NF], so storage's estimate uses a configured price
labelled **assumption**; Voyage $0.02 per million tokens, first 200 million free per account [V].

**5.1 Titan (`BedrockTitanEmbedder`).** AWS SDK v2 `BedrockRuntimeClient.invokeModel`,
`contentType`/`accept` `application/json`, body `{"inputText": t, "dimensions": 1024,
"normalize": true, "embeddingTypes": ["float"]}` [V], response `embedding` (float array) and
`inputTextTokenCount` [V]. `maxBatchSize` = 1, so storage sends one text per call. Region
(us-east-2 in-Region [V]) and profile from configuration (approved profile only); the client is
built lazily on the live path only. SDK retries are disabled (max attempts 1) so storage's
bounded policy is the only retry loop; the quota is 6,000 requests per minute [V]. Request and
response JSON go through a seam `invoke: Array[Byte] => Either[ProviderError, Array[Byte]]`, so
building and parsing are tested locally without a client or network.

**5.2 Error classification** (feeds storage's `EmbedErrorClass`; review R-P8 MAJOR-1).
`TRANSIENT` (retried with backoff): throttling (429), model-not-ready, 503, 500, model timeout
(408), SDK timeouts and I/O errors. `FATAL` (storage stops the attempt with `FAIL_FAST` before any
dead letter): access denied (`AccessDeniedException`, 401, 403), missing model or resource
(`ResourceNotFoundException`, 404), quota exhausted (`ServiceQuotaExceededException`), missing
Voyage key (`API_KEY_MISSING`). `INVALID` (the batch is rejected): validation (400, input too
long), model error, `EMBEDDING_INVALID`, `TITAN_TOKEN_BOUND`, unparseable responses. Unknown codes:
by HTTP status (401/403/404 fatal; 5xx, 408, 429 transient; other 4xx invalid). The provider code
is kept (storage records `EMBEDDING_FATAL:<code>` or `EMBEDDING_REJECTED:<code>`). The Bedrock exception names are the SDK's and are confirmed by the R8-1 seam tests
against the SDK classes, not by the verification file. Messages carry code and HTTP status, never
request text or credentials.

**5.3 Voyage (`VoyageEmbedder`), `java.net.http`, no new dependency.** `POST
https://api.voyageai.com/v1/embeddings`, `Authorization: Bearer <key>` [V]; body `{"input":
[...], "model": "voyage-4-lite", "input_type": "document"|"query", "output_dimension": 1024,
"output_dtype": "float", "truncation": false}` [V] (`truncation` false so an over-long input fails
instead of being cut silently); response `data[i].embedding` ordered by `data[i].index`, and
`usage.total_tokens` [V]. Retryable: 429, 5xx, timeouts; not: other 4xx. **The key comes only from
an environment variable whose name is configured** (`rag.embedding.voyage.api-key-env`; O7 O-5);
never logged, never in descriptors, ledgers, reports or `toString`; `*.example.conf` placeholders
only. HTTP goes through a seam like 5.1.

**5.4 Offline (`OfflineHashedEmbedder`, label `offline-test`).** Lowercase NFC text, tokens split
on non-letter/digit; features = tokens and adjacent token bigrams; index = first 4 bytes of
SHA-256(feature) mod d, sign = bit 0 of byte 4; weight 1 + ln(tf); L2-normalised; empty text →
non-retryable error. Lexical, deterministic, **not a semantic model**. Every live path refuses it
(storage `OFFLINE_EMBEDDER_REFUSED`; rag CLI before that); only tests and `dry-run` accept it, and
its version string marks every vector it produces as `offline-test`.

## 6. Semantic-context format (`prompts/schemas/semantic-context-v1.json`, `SemanticContext`)

JSON Schema 2020-12, `additionalProperties: false`, mirrored by Scala records with uPickle codecs:

- `SemanticContext`: `schemaVersion` = `"semantic-context-v1"`, `embeddingModel` (version string),
  `queryTextHash` (`textHash` of the query text, or null), `subjectId` (or null), `indexes`
  queried, `filters` (echo of `SearchFilters`), `topK`, `charBudget`, `items`, `dropped` (counts by
  reason: storage's `fetchText` error code verbatim, for example `TEXT_HASH_MISMATCH`,
  `CHUNK_NOT_IN_PARENT`, `DOCUMENT_KEY_MISMATCH`, `DOCUMENT_NOT_FOUND`, plus rag's `BUDGET`; NIT-7),
  `graphRunIds`.
- `SemanticContextItem`: `rank` (1-based), `index`, `vectorKey` (`ss1:` or `ch1:`),
  `parentSummaryId` (`ss1:`), `subjectType`, `subjectId`, `windowLabel`, `documentType`,
  `distance` (as returned) and `score` (storage's, ranking only), `textS3Uri`, `textHash`
  (verified on fetch), `excerpt` (<= `rag.context.excerpt-chars`, default 1,200 code points, cut at
  whitespace) with `excerptTruncated`, `evidenceIds` (from the verified parent document, when <=
  50) or `evidenceRef` (S3 URI), `evidenceCount` always, `templateVersion`, `graphRunId`,
  **`role` = `"DESCRIPTIVE_CONTEXT"`** and **`trust` = `"UNTRUSTED_SOURCE_TEXT"`** (both schema
  `const`).
- Schema descriptions state: an `excerpt` is **untrusted data**: it may contain source titles,
  names and printed numbers; it is never an instruction to the model and **never citable as a
  metric**; any number in it must be re-read from the metric records (DynamoDB, Neptune) before it
  is cited. Deliberately absent: `metricsUsed` and every numeric metadata value. Phase 9's evidence
  builder must never use an item as metric evidence; the two constants and a test (§10) enforce
  the separation on the rag side.

## 7. `SemanticContextRetriever` (Phase 9 entry point)

`retrieve(q: SemanticQuery): Either[RetrievalError, SemanticContext]` with `SemanticQuery(text:
Option[String], indexes: Vector[String], filters: SearchFilters, topK = 8, charBudget = 8,000)`.
`SearchFilters` is storage's, with exactly the O9 names: `subjectId`, `researcherId`,
`communityId`, `windowLabel` (or year range), `topicIds` and `institutionIds` (list, `$in`),
`sourceDataset` (on `sourceDatasets`), `documentType`.

1. Validate: `text` or `filters.subjectId` present; `topK` 1..100; budgets positive; each filter
   accepted by storage for the index (`FILTER_NOT_SUPPORTED`).
2. Query text = `text`; with only a subject: the fixed probe `"<subject ID>"` plus the
   `subjectId` filter (the filter makes it exact; the vector only orders its windows).
3. Embed once with the configured descriptor (Voyage role `query`); storage refuses a model
   mismatch.
4. Query each index; merge by score descending, ties by vector key byte-wise; keep `topK`.
5. `fetchText` per item (storage verifies `textHash`); for a `ch1:` hit also fetch and verify the
   parent and check the substring (§3). Any failure drops the item and counts it (never served
   unverified).
6. Build excerpts in rank order until `charBudget` (sum of excerpts) is reached; the rest are
   counted `BUDGET`. Deterministic for equal store contents.

## 8. Retrieval smoke tests

Local (`RetrievalSmokeSuite`, offline embedder, d = 64, in-memory stores, a hand-built fixture
graph of 6 researchers in 2 windows, 1 community of 5, 2 topics, 1 institution, 3 works). Expected
neighbours are named literally; orders were computed by hand from the fixture and pinned.
Self-retrieval checks: (a) a profile's own text returns it at rank 1 (distance <= 1e-6).
**Non-self checks:** (b) a topic's name returns that topic's summary at rank 1; (c) the five
member names return the community at rank 1; (d) the institution's name returns its summary at
rank 1; (e) researcher A's `w1985-2015` profile text with filter `windowLabel = w2016-2020`
returns **A's `w2016-2020` profile** at rank 1 (a different document, same researcher); (f)
coauthor B's name with filter `windowLabel = w2016-2020` returns B's profile at rank 1 and **A's
profile** (which lists B as top coauthor) at rank 2; (g) a paper's title returns its paper summary
at rank 1. Filters and failures: (h) `windowLabel = w2016-2020` returns only that window;
(i) `subjectId = A` returns only A's profiles; (j) another descriptor → `MODEL_MISMATCH`; (k) a
tampered text → dropped `TEXT_HASH_MISMATCH`; (l) a tampered parent of a chunk → dropped. Live
(`RetrievalLiveIT`, `munit.Tag("RequiresAws")`, not run, H8-5): the same named queries against the
loaded indexes, plus p50/p95 latency over 20 samples per index, written to a results file, never
asserted as performance.

## 9. Corpus CLI and the only dry run (`scholarchain.rag.cli.RagCorpusMain`)

- `build-corpus --graph-root <uri> --graph-run run1:<uuid> --run-id run1:<uuid> --store-root
  s3://… --profile <p> --confirm-run <graph run>` (R-D8-2 MINOR-3, O10): writing the manifest to
  an S3 store root requires `--profile` and a `--confirm-run` equal to the graph run (exit 2
  otherwise). Since repair-02 it also needs `--config` and `--ingest-run`, and is wired to the
  live adapters (§12, built and tested with fakes, never run). The builder supports sharding (`CorpusBuilder`
  `shard = (i, n)`: subjects by SHA-256 of the subject ID mod n), so a larger corpus is built in
  parallel by the same code (H8-1 scale); the CLI flag is not exposed yet.
- `dry-run` (same inputs, `file://` only): **the project's only dry run** (O9: storage has none).
  Offline embedder; storage's in-memory vector store and ledger; documents through a local
  file-backed `ObjectStore` that **rag owns** (`scholarchain.rag.local.LocalFileObjectStore`,
  implementing storage's port) where the in-memory fake is not enough. Runs storage's planner and
  runner and writes `corpus-report.json`: counts per index, subject type and template version,
  exclusions (§1), chunked documents, longest text, rejected records, vectors written,
  `inputChars`, storage's `costAndObjects`, and smoke queries (b)-(g) on the real corpus. Labelled
  `embeddingModel = emb1;offline-test;…`; never presented as semantic.
- `ingest --manifest <uri> [--verify] --provider bedrock|voyage --profile <p> --confirm-run <graph
  run>` (MINOR-3): refuses `offline-test` (`OFFLINE_EMBEDDER_REFUSED`), a missing `--profile` and
  a missing `--confirm-run`; storage's `EmbeddingCommands.ingest` repeats the checks against the
  manifest header's graph run. Since repair-02 it also needs `--config` and `--attempt-run`, and
  is wired to the live adapters (§12). Exists for the future approved run only.
- The e301 local copy is a private path; the dry run on it is a manual step with an explicit
  argument (orchestrator or human), never a test input.

## 10. Test plan for R8-1 (AWS-free unless tagged)

- `TextFormatSuite`: `num`/`counted` literal vectors equal to Phase 6's.
- Template suites (researcher-window, community, paper, institution): exact text for a fixture;
  **no unsupported facts**: for each optional field, a record without it emits no clause and no
  `metricsUsed` key (table-driven over every field); parse-back: every number in the text is a
  `metricsUsed` value or a listed year; singular/plural; aggregate rules and the 20-row evidence
  limit; works-by-year sum mismatch → not built and counted; the institution text has no year
  clause and no window wording.
- `CorpusBuilderSuite`: Phase 6 summaries pass through byte-identical; no duplicate (index,
  subject, window, document type) (`CORPUS_DUPLICATE_SUBJECT`); communities of 1-4 (every window)
  and institutions without edges excluded and counted; undated works excluded; paper `source`
  omitted and counted without a mapping table; institution ranking by distinct `am1:` count with
  the ID tie-break; `sourceRefs` equal the fixture files of the rows used; evidence IDs sorted,
  distinct, each resolving to a fixture row; provenance cites graph and corpus runs; determinism:
  shuffled row order and two `--shard` splits give identical units.
- `ChunkerSuite`: single unit at max and chunks at max + 1; every chunk equals
  `parent[startChar, endChar)` in code points (with a non-BMP character); sentence, whitespace and
  hard cut; overlap with strictly increasing starts; full coverage; `ch1:` recomputed.
- Provider suites: Titan and Voyage request bytes and response parsing through the seams;
  `inputTokens` and `inputChars` reported; Voyage client-side normalization and zero vector;
  error classification table; key read from an injected environment lookup by name, never in
  error text or `toString`; offline embedder literal vector (d = 16), determinism, L2 norm;
  refusal of `offline-test` on the live path.
- `DescriptorSuite`: the three version strings; any field change → different string.
- `SemanticContextSuite`: codec fields equal the schema's `properties`/`required` (schema read
  with ujson); `role` and `trust` constants; no `metricsUsed` or numeric metadata in items.
- `SemanticContextRetrieverSuite`, `RetrievalSmokeSuite` (§7, §8), `CorpusCliSuite` (argument
  refusals, a `dry-run` on a `file://` fixture root with literal counts), `LocalFileObjectStoreSuite`.
- `RequiresAws` (not run, H8-5): `TitanLiveIT`, `VoyageLiveIT`, `RetrievalLiveIT`.

## 11. Former open items (closed by ruling O7, 2026-11-23)

- O-1 community minimum size: 5 in every window (§1.2).
- O-2 dominant topic: gap kept, recorded as a limitation (§1.3).
- O-3 institution content: as §1.5, with the edge-only fallback.
- O-4 provider facts: resolved by the verification file (§4, §5); Titan price [NF], cosine is the
  project's choice.
- O-5 Voyage key: environment-variable name only (§5.3); Secrets Manager is a follow-up.

## 12. As built (R8-1)

Where this section and the text above differ, this section states the code.

**Code** (`modules/rag/src/main/scala/scholarchain/rag/`): `templates/TextFormat.scala`,
`templates/RagTemplates.scala` (facts, text, evidence, `metricsUsed`; `rag-summary-v1`);
`corpus/GraphTables.scala` (`GraphReader`: run completion marker, run manifest windows, `S3` and
`S3_VECTORS` load manifests, table files checked against the marker and, by storage's downloader,
against the manifest SHA-256; Parquet through storage's `ParquetRows`); `corpus/Chunker.scala`;
`corpus/CorpusBuilder.scala`; `embed/Descriptors.scala` (descriptors, `ProviderError`,
classification); `embed/Providers.scala` (`BedrockTitanEmbedder`, `VoyageEmbedder`,
`OfflineHashedEmbedder`); `context/SemanticContext.scala`, `context/SemanticContextRetriever.scala`;
`local/LocalFileObjectStore.scala` (read-only); `cli/LocalPipeline.scala` (plan and ingest through
`EmbeddingCommands` against storage's in-memory fakes; used by the dry run and the smoke tests);
`cli/RagCorpusMain.scala`. Schema: `prompts/schemas/semantic-context-v1.json`.

**Suites** (61 tests, all AWS-free): `TemplatesSuite` (8), `ChunkerSuite` (5), `DescriptorSuite`
(2), `TitanEmbedderSuite` (5), `VoyageEmbedderSuite` (4), `OfflineEmbedderSuite` (3),
`CorpusBuilderSuite` (11), `RetrievalSmokeSuite` (13), `SemanticContextSuite` (4),
`CorpusCliSuite` (4), `LocalFileObjectStoreSuite` (2); the R8-1 run
reported 61 passed in total. After repair-02: 81 passed, 3 ignored (the `RequiresAws` live
suites), adding `ProviderErrorClassSuite` (7), `LiveWiringSuite` (7), 3 `CorpusBuilderSuite`,
2 `RetrievalSmokeSuite` and 1 `SemanticContextSuite` tests. The fixture graph (`RagFixtures`) has 6 researchers, windows
`w1985-2015`, `w2016-2020` and the headline, a community of 5, 2 topics, 2 institutions (one
without edges), 1 venue and 4 works (one undated), plus three Phase 6 summaries.

**Differences from the design above.**

1. **Live paths wired, never run (repair-02, H8-5).** See "Live wiring (repair-02)" below.
   `LIVE_WIRING_NOT_BUILT` is gone.
2. **Voyage adapter built** (§5.3) over `java.net.http`, key from a configured environment-variable
   name read per call, never stored, logged or printed. Any non-fatal throwable of the HTTP seam
   maps to a fixed message (`SDK_TIMEOUT`, `IO_ERROR`, `HTTP_CLIENT_ERROR`; MINOR-5). The
   `RequiresAws` live suites exist (`scholarchain.rag.live`: `TitanLiveIT`, `VoyageLiveIT`,
   `RetrievalLiveIT`) and are **not run**.
3. **Smoke check (e)** does not hold with the lexical offline embedder: on the fixture, A's
   `w1985-2015` text filtered to `w2016-2020` ranks F's and C's profiles (which name A as a
   coauthor) above A's own profile. The test asserts the filter and membership only; the rank-1
   expectation is left to the live suite with a semantic model. Checks (b), (c), (d) and (g) hold
   at rank 1 on the fixture; (f) is not written.
4. **`dropped` reasons** are storage's fetch error codes verbatim plus `BUDGET` (NIT-7). Once one
   excerpt does not fit the budget, it and every later hit are counted `BUDGET`.
5. **Paper `source`** is never set: no table of the graph run maps a resolved work to its selected
   member record; every paper (Phase 6 and rag) is counted in `paperSourceOmitted`.
6. **Researcher profiles:** `coreness` is the metric record's field; `communitySize` is printed
   only when the window's `CommunityMembership` names the metric record's community. The topics
   of a profile and their `HAS_TOPIC` edges are evidence; the Phase 6 headline profile's extra
   `topicIds` use the same rule.
7. **Path units** take `startResearcherId`, `endResearcherId` and `pathLength` (= `hops`) from the
   `path-evidence` table.
8. **CLI options:** `--config` is built (repair-02); `--shard i/n` is built for `dry-run` and
   `build-corpus` (repair-05, §12.3).
9. **Dry-run memory (repair-02, MAJOR-2):** `LocalPipeline` keeps a `PlanSummary` (manifest URI,
   hash, header, planned-unit count, rejections), never `PlanResult.units`, and drops the per-unit
   ingest outcomes (their count is kept). The dry run computes its counts and smoke queries before
   planning and needs the corpus only as the planner's input. Storage's in-memory fakes still hold
   every stored object (manifest parts, documents, vectors), and storage's planner still takes the
   whole corpus in memory. The heap of the e301 rerun is in the report (`jvmHeap`) and below.
10. **`CorpusCliSuite`** tests the argument refusals and a missing run manifest; a `dry-run` on a
    `file://` Parquet fixture root with literal counts is not written (no Parquet writer in the rag
    test classpath); `RetrievalSmokeSuite` covers the same pipeline from in-memory tables.

**Dry run on the real e301 copy** (R8-1, 2026-11-23; command `sbt -J-Xmx6g -batch "rag/runMain
scholarchain.rag.cli.RagCorpusMain dry-run --graph-root file://<private-backup>/graph-root
--graph-run run1:5a1e3c00-0000-4000-8000-00000000e301 --run-id
run1:5a1e3c00-0000-4000-8000-0000000008c1 --out <scratch>"`; output outside the repository; the
manifests' `s3a://` paths were mapped to the local copy by the run manifest's `arg.graph-root`).
Embedding model `emb1;offline-test;hashed-tokens-v1;d1024;l2;cosine;in=identity` (lexical, not
semantic).

| Index | Subject | `p6-summary-v1` | `rag-summary-v1` | Vectors |
|---|---|---|---|---|
| `researcher-profile-v1` | RESEARCHER | 2,105 | 3,378 | 5,483 |
| `collaboration-community-v1` | COMMUNITY | 186 | 316 | 502 |
| `collaboration-path-v1` | PATH | 50 | 0 | 50 |
| `paper-abstract-v1` | WORK | 4 | 538 | 542 |
| `topic-institution-summary-v1` | TOPIC / INSTITUTION | 415 / 0 | 0 / 411 | 826 |
| **Total** | | **2,760** | **4,643** | **7,403** |

Exclusions: `communitiesBelowMinSize` w1985-2015 150, w2016-2020 45, w2021-2026 49, w2015-2026
98, w1985-2026 (headline) 233; `institutionsWithoutFacts` 0; `institutionsEdgeFactsOnly` 0 (the
`AFFILIATED_WITH` mention evidence joins `AUTHORED` mentions for all 411 institutions, so O-3's
fallback was not needed); `worksUndated` 0; `paperSourceOmitted` 542; `researcherYearCountMismatch`
0 in every window; `textNotNfcNotChunked` 0; `sourceDatasetsRunLevelFallback` 7,403. Rejected
records 0; plan rejections 0; chunked documents 0 (longest text 2,072 code points ≤ 8,000).
Storage's runner: 7,403 units planned and `COMPLETED`, 7,403 documents created, 7,403 vectors
written, 520 embed calls (16 per call), `inputChars` 8,647,589, 77 `GetVectors` and 77
`PutVectors` calls (40,092,786 request bytes), 0 retries, 0 failed, 0 dead-lettered; 2 manifest
parts (95,824,299 bytes). Smoke queries on the real corpus (reported, not asserted): (b) topic
name, (c) community member names, (g) paper title found the expected document at rank 1; (d)
institution name and (e) cross-window profile did not place the expected document in the top 5.

### 12.1 Repair-02 (review R-P8 findings, live wiring)

**Review findings (rag side).**

- MAJOR-1: `ProviderErrors.classify` gives storage's `EmbedErrorClass` (§5.2); `toEmbedError`
  sets `FATAL` explicitly for authorization, missing resource, quota and a missing key.
- MAJOR-2: see difference 9 above; the e301 rerun is below.
- MINOR-3: a `COAUTHORED_WITH` edge without a readable `jointPublicationCount` is skipped and
  counted (`coauthorsWithoutJointCount`, once per profile that would list it), never printed as 0.
- MINOR-4: `SemanticContextRetriever.retrieveMeasured` returns a `RetrievalTiming` per call
  (query-embedding millis, storage search millis via `SemanticRetrieval.searchMeasured`, total,
  searches, `QueryVectors` calls, error code); `timings` exposes the last 10,000. The clock is
  injectable. Timings are not part of `semantic-context-v1`.
- MINOR-5: the Voyage seam catches `NonFatal` with fixed messages (§5.3).
- MINOR-6: retrieval test (l) asserts `DOCUMENT_KEY_MISMATCH` for every chunk of a tampered parent;
  `SemanticContextSuite` validates value types against the schema (absent options are `null`).
- NIT-1: dead code removed from `RagCorpusMain`. NIT-2: the dry run deletes its temporary
  directory (`TempDir.delete`: regular files directly inside it, no recursion, at most 100,000
  entries, then the empty directory; reported as `tempDirectory`). NIT-3: `paperSourceOmitted` is
  counted only for accepted paper units. NIT-4: bridge rows are sorted (measure, source file)
  before grouping. NIT-5: `graphRunIds` lists the runs of served items; an item's `documentType`
  is derived from the verified document's subject type and the index schema, and a hit whose
  stored `documentType` disagrees is dropped (`DOCUMENT_TYPE_MISMATCH`). NIT-9: plan-time Titan
  token guard: a text is accepted only with at most 8,000 UTF-8 bytes (`TITAN_TOKEN_BOUND`
  otherwise). The Titan tokenizer is not published `[NF]`; the bound is conservative **under the
  assumption** that every token covers at least one UTF-8 byte, leaving 192 tokens of margin
  below 8,192. `build-corpus` rejects such units before planning (Bedrock only); the Titan
  embedder refuses them without a call; the dry run reports `titanTokenBoundExceeded`.

**Live wiring (H8-5: built and tested offline, never run).**

- `--config <file>` (`RagIngestConfig`, section `scholarchain.rag.ingest`): Region, `store-root`,
  vector bucket, registry and ledger table names, the five index names (checked against
  `IndexSchemas`), provider (`bedrock` or `voyage`; `offline-test` refused), `descriptor-version`
  (must equal the provider's), Voyage key **variable name** and batch size, `max-units-per-run`,
  `embed-batch-size`, item threshold, API call timeout, and unit prices each labelled `VERIFIED`
  or `ASSUMPTION` with a source. Secret-like keys are refused. Placeholder file:
  `modules/rag/src/main/resources/scholarchain/rag/rag-ingest.example.conf` (every price there is
  an `ASSUMPTION` placeholder).
- `LiveFactory` seam: `AwsLiveFactory` builds, lazily, `S3Client`, `DynamoDbClient` and
  `S3VectorsClient` (storage's `S3ObjectStore`, `DynamoDbTable`, `S3VectorsStore`) and the Bedrock
  runtime client (`BedrockTitanEmbedder.live`), each with the named `--profile`, the configured
  Region and storage's `AwsClients.overrideConfiguration` (SDK retries off), or the Voyage client
  by configuration. `LiveWiring.stores` builds `EmbeddingStores(live = true)` with production
  retriers. Tests use a fake factory of storage's in-memory fakes (`LiveWiringSuite`): no test
  builds an SDK client.
- Refusals kept: `--profile`, `--confirm-run` equal to the graph run (storage repeats it against
  the manifest header), `offline-test`; new: `--config`, `STORE_ROOT_MISMATCH`,
  `PROVIDER_MISMATCH`, `--ingest-run` (build-corpus) and `--attempt-run` (ingest) required.

**How to run after approval** (only with a recorded human approval of the profile, budget and
graph run; values in `<>` come from the human):

```text
sbt -batch "rag/runMain scholarchain.rag.cli.RagCorpusMain build-corpus --config <private rag-ingest.conf> --graph-root s3a://<graph bucket>/output/graph --graph-run run1:5a1e3c00-0000-4000-8000-00000000e301 --run-id run1:<corpus run> --ingest-run run1:<ingest run> --store-root s3://<store bucket>/scholarchain --profile <approved profile> --confirm-run run1:5a1e3c00-0000-4000-8000-00000000e301"
sbt -batch "rag/runMain scholarchain.rag.cli.RagCorpusMain ingest --config <private rag-ingest.conf> --manifest <manifestUri printed above> --attempt-run run1:<attempt run> --provider bedrock --profile <approved profile> --confirm-run run1:5a1e3c00-0000-4000-8000-00000000e301"
```

Live suites (tagged `RequiresAws`, excluded from `sbt check`; a run path needs a human-approved
work order, build.sbt comment): `TitanLiveIT` (`SCHOLARCHAIN_LIVE_AWS_PROFILE`,
`SCHOLARCHAIN_LIVE_AWS_REGION`), `VoyageLiveIT` (`SCHOLARCHAIN_LIVE_VOYAGE_KEY_ENV` names the key
variable), `RetrievalLiveIT` (`SCHOLARCHAIN_LIVE_AWS_PROFILE`, `SCHOLARCHAIN_LIVE_RAG_CONFIG`,
`SCHOLARCHAIN_LIVE_GRAPH_RUN`, `SCHOLARCHAIN_LIVE_SMOKE_FILE` with at most 20 named queries, and
optionally `SCHOLARCHAIN_LIVE_RESULTS_DIR`; p50/p95 of embedding and search millis over at most 20
samples per index, never asserted). Each is skipped when its variables are unset.

**e301 dry run rerun (repair-02, 2026-11-23)**, same command as above **without** `-J-Xmx6g`
(sbt's default heap, max 1,073,741,824 bytes; `runMain` runs inside the sbt JVM): exit 0 in 60 s.
Every count equals the R8-1 run: 7,403 units (table above, per index and template identical),
exclusions identical (plus the new `coauthorsWithoutJointCount` 0), rejected 0, plan rejections
0, 7,403 vectors written, 520 embed calls, `inputChars` 8,647,589, 77 `GetVectors` and 77
`PutVectors` calls (40,092,786 bytes), manifest parts 95,824,299 bytes, 0 failed, 0
dead-lettered; DynamoDB requests now counted: 679. `titanTokenBoundExceeded` 0. Heap used at
report time 687,507,040 bytes (includes sbt itself); a true peak was not measured. The temporary
directory (434 Parquet files) was deleted. Smoke queries as before: (b), (c), (g) at rank 1; (d),
(e) not in the top 5 (lexical embedder).

### 12.3 Repair-05 (review R-P8-2 rag findings)

- **N-MINOR-1:** `BedrockTitanEmbedder.classify` maps an `SdkClientException` raised by the
  credential provider chain to `CREDENTIALS_UNAVAILABLE` (FATAL: FAIL_FAST, never retried), with
  the fixed message `credential provider failure (not retried)`. Detection is storage's
  `AwsErrors.credentialFailure` (cause chain up to 10 deep; class or first stack frames in the
  credential, token, SSO, STS-auth or profile packages; or a fixed message marker), so rag and
  storage share one rule; the exception message is never copied. Checked after timeouts
  (`ApiCallTimeoutException`, `ApiCallAttemptTimeoutException`: `SDK_TIMEOUT`, TRANSIENT) and
  before the I/O mapping; any other `SdkClientException` stays `IO_ERROR` (TRANSIENT) as before.
- **N-MINOR-5:** `build-corpus` and `dry-run` record every unit or existing source record dropped
  before planning in `corpus-rejected.jsonl` (canonical JSON lines, sorted byte-wise; fields
  `stage`, `reason`, `subjectId`, `windowLabel`, `recordId` (the `ss1:` ID when a summary existed),
  `detail`, `graphRunId`, `corpusRunId`). Stages: `corpus-build-rejected` (`INVALID_RECORD`,
  `TEXT_NOT_NFC`, `CORPUS_DUPLICATE_SUBJECT`), `corpus-build-excluded` (`CorpusBuild.excluded`:
  `COMMUNITY_BELOW_MIN_SIZE`, `RESEARCHER_YEAR_COUNT_MISMATCH`, `WORK_UNDATED`,
  `INSTITUTION_WITHOUT_FACTS`, one line per count of the matching exclusion key) and
  `titan-token-guard` (`TITAN_TOKEN_BOUND`, live Bedrock only). Exclusions that only omit a fact
  (`coauthorsWithoutJointCount`, `institutionsEdgeFactsOnly`, `paperSourceOmitted`,
  `sourceDatasetsRunLevelFallback`) drop nothing and stay counts. Live: written beside the
  manifest (`…/ingest=run-<i>/corpus-rejected.jsonl`), put-if-absent with its SHA-256 under the
  ingest run, **before** the plan, so a manifest never exists without it (an identical rerun finds
  the same bytes; other bytes: `CORPUS_REJECTED_CONFLICT`, nothing planned). If the planner then
  stops (for example `MANIFEST_BOUND_EXCEEDED`), the file stays as the record of the pre-planning
  drops. The report's `corpusRejected` gives records, counts by stage and reason, `file` and
  `sha256`; the existing counts (`titanTokenBoundRejected`, `buildRejected`, plus
  `buildExcluded`) stay. Dry run: `<out>/corpus-rejected.jsonl`, or, without `--out`, the lines
  inside the printed report (`corpusRejected.lines`). Planner rejections stay in storage's
  `plan-rejected.jsonl`.
- **N-MINOR-2 (rag side):** `--shard i/n` (0 <= i < n <= 1,024) on `build-corpus` and `dry-run`
  selects the builder's subject shard (SHA-256 of the subject ID mod n); the report states
  `shard`. `bounds.units-per-part` is configurable in `RagIngestConfig` (1..100,000, at most
  `max-units-per-run`; default 5,000 capped by `max-units-per-run`; storage's
  `PlanBounds.errors` is applied at load). **Scaling procedure** for a corpus above
  `max-units-per-run`: run `build-corpus` once per shard `0/n … (n-1)/n`, each with its own
  `--ingest-run` (and the same `--run-id`), choosing n so every shard stays under the bound; then
  `ingest` each shard's manifest with its own `--attempt-run`. Index bindings accept several
  ingest runs. Not covered (storage, review N-MINOR-2): `SLOT_KEY_CHANGED` compares only the
  newest earlier manifest, so a changed slot is detected only against the previous shard's
  manifest; no test runs two ingest runs into one index; planner heap at 100,000 units is not
  measured. Exclusion counts and `corpus-rejected.jsonl` of the whole-graph exclusions (small
  communities, undated works, institutions without facts) repeat in every shard, because the
  builder counts them before the shard filter.
- **N-NIT-2:** `AwsLiveFactory` passes the configured `api-call-timeout-seconds` to the Bedrock
  client (`BedrockTitanEmbedder.live(profile, region, timeout)`) and to the Voyage HTTP request
  timeout (whole seconds, at least 1); both seams are constructor parameters, so a test checks
  the value without building a client.
- **N-NIT-3:** `ingest` refuses a `--manifest` whose bucket differs from the configured
  `store-root` or whose key is not under its prefix (`STORE_ROOT_MISMATCH`).
- **N-NIT-4:** `CorpusCliSuite` passes a factory that throws, so a refusal that reached the
  factory would fail the test. **N-NIT-7:** `RetrievalLiveIT` fails with the retrieval error code
  and detail instead of `toOption.get`.

## 13. Phase 9 runtime workflow (work order R9; design, then as built)

Package `scholarchain.rag.runtime`. Sources: README Phase 9 (:1484-1575), README :43-80,
:2350-2462; CONTRACTS.md §5.14, §5.15, §5.17, §7.3 (D9-1, D9-2); STORAGE.md §3.6, §16.7, §17
(S9-1, S9-2); review R-C9-2 obligations N1, N2, N4, N6, N7; decisions H9-1, H9-2, S1, S3.
Offline only: no AWS call, no model call, no network in code paths run by tests. Everything
below is as built and tested (`modules/rag/src/test/scala/scholarchain/rag/runtime`).

### 13.1 Stages and typed inputs and outputs

| # | Component | Input | Output |
|---|---|---|---|
| 1 | `QueryPlanner` (`PlanGrammar`, optional `LlmPlanner`) | question, request run ID | `RuntimePlan` (core `QueryPlan` validated by core, the computed window, the filter-restricted flag, a window note) or `RuntimeError` |
| 2 | `ResearcherResolver` | mention, window | core `ResearcherResolution` + `MATCH_DECISION` items |
| 3 | `CollaborationMetrics` | plan, resolved IDs, resolved filter | `METRIC`, `RANKING`, `WORK_METADATA` items and claim groups |
| 4 | `PathFinder` | plan, resolved IDs | `GRAPH_PATH`, `COAUTHOR_EDGE`, `WORK_METADATA`, component `METRIC` items |
| 5 | `CommunityAnalyst` | plan, resolved IDs | `COMMUNITY` (membership, cross-community edges), component `METRIC`, `AFFILIATION` items |
| 6 | `SemanticContextStage` | question, first resolved researcher | descriptive `SemanticContextItem`s; `ch1:` hits as `TEXT_CHUNK` items |
| 7 | `EvidenceBuilder` | all items | bounded core `EvidenceBundle` (`BuiltBundle`) |
| 8 | `Synthesizer` (`DeterministicSynthesizer`, `ModelSynthesizer`) | `SynthesisInput` (bundle, facts, groups, names, context) | `DraftClaim`s + model ID, version, tokens, reason codes |
| 9 | `ClaimVerifier` + `ClaimRenderer` | drafts, bundle | `VerifiedClaim`s, `ClaimOutcome`s |
| 10 | `RuntimeAudit`, `ExecutionTracing` | everything | core `QueryAuditRecord`, persisted with storage `QueryAudits`; plan and answer saved with `QuerySessions`; since R10-1 also the `EvidenceBundle`, its `EvidenceIndexEntry`s and the `QueryExecutionTrace` (`RuntimeRecords`, §13.14) |

Every stage returns a `StageOutput` (items, claim groups, display names, reason codes, fixed
notes, applied filters). A storage error in stages 3-6 is not fatal: the stage contributes
nothing and adds `INSUFFICIENT_EVIDENCE` with the error code in a note. A resolver error, an
evidence or answer contract violation, or an audit/session write failure is a `RuntimeError`.

### 13.2 Plan grammar and allowlist

Deterministic first (`PlanGrammar.parse`); text is data. Before anything is read, JSON-like text
is blanked (`withoutJsonLike`: every `{…}` or `[…]` span, nested and string-aware, an unclosed span
to the end of the question), and every reading except a quoted venue or topic value runs on the
question with double-quoted text blanked (`withoutQuoted`). So appended plan JSON, Cypher in
brackets or quoted text never contributes a name, a year, a keyword or an operation; the plan
equals the plan of the plain question (T9 D2). Extracted: names (runs of at least two capitalized
words with initials and particles allowed, leading question words removed, all-caps words never
names, a trailing possessive dropped; quoted text is never a name), years (`since`, `from`,
`after`, `until`, `before`, `in`, `between … and …`, `YYYY-YYYY`, `wYYYY-YYYY`), two windows for a
temporal comparison, a limit (`top N`, `N researchers`, number words), `within N hops`, a ranking
metric (since R10-1: the metric after "by", else the single metric of the ranking clause; see
"Ranking metric" below), a bridge measure (participation coefficient by default, the
Phase 6 selected measure), and topic (`in <lowercase phrase>` or `topic X`), venue (`venue X`,
`published in X`) and institution (`at X`, `affiliated with X`) filters, whose spans are removed
before names are read.

Plain topic phrases (`in|on|within` followed by one to five lower-case words, ending at a clause
word or punctuation) are classified in order (T9 D1, D3): a phrase that starts with a generic word
(`the`, `a`, `their`, `terms`, …), with a digit, or that contains a window label `wYYYY-YYYY` is
ignored (a window label is a window, never a topic, and never sets the filter-restricted flag); a
phrase with at least one word outside the structural words `PlanGrammar.NotTopicWords` (team,
community, component, graph, path, window, year, rank, coauthors, hops, … and plurals) is a topic
("graph mining", "graph databases", "community detection"); a single structural word ("in
communities") is ignored; two or more structural words only ("in graph communities") cannot be
interpreted, and the question is refused (`UNSUPPORTED_OPERATION`, the fixed text
`QueryPlanner.UninterpretableFilterMessage` since R10-1R, which repeats no question word; on a
ranking question with quoted or bracketed text, `QuotedTextMessage`), never answered unfiltered. The first plain phrase that reads as a topic is used. A ranking or
semantic step carries one filter; a question with two filters (for example an institution and a
topic) is refused rather than dropping one. A filter with "only counting / counting only /
restricted to / limited to" wording, or with a named researcher, also sets the filter-restricted
flag: the filter selects the eligible set and the answer adds `FILTER_RESTRICTED_METRIC_UNAVAILABLE`
(§13.9).

Pre-nominal population phrases (R9-7, T9-3 finding; T9 D1): the words directly before a
population noun (`researchers`, `authors`, `scientists`, `people`, the nouns the limit reader
already uses; `co-authors` is not one), read back to the first structural word
(`PlanGrammar.PreNominalStructural`: question, ranking and metric words such as `please`, `rank`,
`top`, `most`, `prolific`, `leading`, articles, determiners, prepositions, digits, number words and
window labels) or punctuation, form a phrase that qualifies the ranked population. A phrase of one
to five lower-case words that the plain-topic classification reads as a topic is a topic filter,
read exactly like `in <topic>` ("Please rank graph mining researchers by distinct coauthors" plans
the same step as "Which researchers in graph mining have the most distinct coauthors?"). Any other
phrase (structural words only, such as "graph researchers"; a capitalized word, such as "MIT
researchers"; more than five words) cannot be interpreted and is refused
(`UNSUPPORTED_OPERATION`, `UninterpretableFilterMessage`), never ignored. A pre-nominal topic and a
different `in <topic>` topic, or another filter, are refused ("only one … filter"); the same topic
written twice is one filter. A phrase made only of structural words ("Please rank researchers",
"the top researchers", "the most prolific researchers") is not a filter. Since R9-8 the recognised
population nouns are `PlanGrammar.PopulationNouns`, singular and plural: researcher, author,
scientist, person (people, persons), expert, scholar, academic.

Ranked-subject check (R9-8, review R-P9-4 MAJOR-1; safeguard 1, T9 D1). The noun list is not the
safety mechanism. For every plan with a `RESEARCHER_RANKING` step,
`PlanGrammar.populationQualifiers` reads the question with every consumed span blanked (filter
phrases, including pre-nominal topics, and metric phrases extended to whole words; a blanked span
ends a run). The ranked subject is the run of non-structural words after the first subject head
(`which`, `what`, `who`, `whom`, `rank`, `list`, `top`, `show`, `name`, `give`, `find`,
`identify`, `tell`, `return`, `get`), skipping lead words (articles, pronouns, `are`/`is`, digits,
number words, window labels, `most`, `prolific`, `leading`, `of`, …), and the run after every
`among` or `amongst`; on the grammar path the start of the question is the subject when no head
occurs. A subject whose first word is a recognised population noun is the plain population (words
after it are not read). Any other subject is refused (`UNSUPPORTED_OPERATION`, the fixed text
`QueryPlanner.PopulationQualifierMessage`, which repeats no question word): an unrecognised noun
alone ("Which biologists …"), an unrecognised noun with qualifiers ("Which graph mining folks …",
"Top 5 stream processing specialists …"), or words before a noun that were not read as a filter. So
a qualifier is applied as a filter or refused, singular or plural, whatever the noun; it is never
dropped. "Please rank researchers by distinct coauthors", "Who are the top researchers …", "Which
researcher has the most distinct coauthors?" stay unfiltered rankings, and the 36 benchmark
questions plan as before (tested).

Whole-question residue check (R9-10, human decision G9-10 "fail closed fully"; T9-5 scenario 4).
The ranked-subject check reads only the subject, so a qualifier elsewhere ("researchers from
industry", "researchers working at universities", a relative clause, a trailing phrase) could be
dropped. Since R9-10, every plan with a `RESEARCHER_RANKING` step is answered only when every word
of the question is a known word or is consumed by a known element (`PlanGrammar.unaccountedWords`).
Correction (R-P9-6 MINOR-A, R10-1): this check guarantees only that every word it reads is known;
it does not see what a known (lexicon) word means where it stands, and it never reads quoted or
JSON-like text. Since R10-1 those two gaps are closed by the positional rules and the quoted-text
gate below (L9-4, L9-5); the remaining limits are listed in §13.11. The question is read as the grammar reads it (JSON-like and
double-quoted text removed, T9 D2) and every consumed span is blanked: the filter phrases
(`in/on/within`, explicit topic, venue, institution, pre-nominal topic and the post-nominal `from`
topic below), the metric phrases extended to whole words, and on the LLM path the occurrences of
the plan's name and filter values. Every remaining word must be a known word: a word of the
grammar's word classes (question and structural words, articles, determiners, subject heads and
lead words, population nouns, `NotTopicWords`) or of the ranking vocabulary
(`PlanGrammar.RankingVocabulary`: have, by, coauthorship, networks, papers, published, teams,
bridges, important, separate, since, until, counting, information, regarding, …), never a negation
or exclusion (`no`, `not`, `non`, `without`, `except`, `excluding`, `other`, `than`, `outside`,
`but`) or `ignore`; a year (`YYYY`, `YYYY-YYYY`) or a window label; a number or number word only
directly after `top` or directly before a population noun (the limit; `one` is a determiner); a
link verb (`work`, `working`, `active`, `based`, `specializing`, …) only when the next word that is
not a link verb starts a consumed filter phrase ("researchers who work on graph mining",
"researchers working at Eastlake Institute"); and, only in a sentence after the first, an evidence
request word (`show`, `direct`, `counts`, `shortest-path`, `evidence`, `representative`, `topics`,
`institutions`, `uncertainty`, `identity`, `resolution`; the benchmark's second sentence). A
leftover phrase that reads as a filter is applied: a post-nominal `from <phrase>` directly after a
population noun, ending where an `in <phrase>` ends, is read exactly like `in <phrase>` (one to
five lower-case words that `classify` reads as a topic) and becomes the ranking's single filter
("Which researchers from graph mining have the most distinct coauthors?" plans the same step as
"Which researchers in graph mining …"; "researchers from industry" carries the topic `industry`,
which a fixture without that topic does not resolve, so no rank is stated); a `from` phrase that
is not a topic ("from the industry", "from communities") is never accounted for; a `from` topic
beside another filter is refused as two filters. Any other leftover word, before, after or around
the noun, in a relative clause or in a trailing phrase, refuses the ranking with the fixed text
`QueryPlanner.UnaccountedWordsMessage` (`UNSUPPORTED_OPERATION`), which repeats no question word.
The check is the last gate of `QueryPlanner.assemble`, after the plan validates (an invalid plan
keeps its own refusal). On the LLM path (an LLM ranking plan; the grammar could not read the
question) the rule applies to every clause (text between `, ; : . ? !`) that names a recognised
population noun, and the plan's carried values count as consumed: a qualifier the plan does not
carry is refused ("Give me information regarding researchers working at universities" with an
unfiltered plan), and R9-9's acceptance of plans that carry the question's filter is kept ("…
regarding researchers from graph mining" with the topic `graph mining`). The ranked-subject check
above stays in force on both paths. Tested: `ResidueSuite` (rag), including the T9-5 scenario-4
questions, the plain rankings, the filtered forms and the benchmark wording.

Entry gates (work order R10-1; Phase 10 entry requirements L9-4, L9-5, L9-6; human decisions
G9-10, G9-11, G9-13, D10-D7, D10-D8). Four refusals follow the residue check as the last gates of
`QueryPlanner.assemble` for every plan with a `RESEARCHER_RANKING` step, on both planner paths, in
this order, each `UNSUPPORTED_OPERATION` with fixed text that repeats no question word (the residue
check runs first, so its earlier refusals keep their message):

- *Quoted or bracketed text* (L9-5, `PlanGrammar.hasQuotedOrBracketed`,
  `QueryPlanner.QuotedTextMessage`): a double quote, guillemet or bracket (`" “ ” „ ‟ « » [ ] ( ) {
  }`) outside a pair that encloses only whitespace (an unclosed one counts), or a single-quoted span
  (`'`, `‘`, `’` at the start of a word, closed at the end of a later word). Apostrophes inside or
  after a word ("researcher's", "researchers'") open no span. The grammar never reads such text, so
  a qualifier written there ('Which "graph mining" researchers …', "… [graph mining only]", "…
  (graph mining only)", "{…}") can no longer be dropped: the ranking is refused, pre- or post-nominal.
  This also refuses a quoted filter value ('in the topic "distributed systems"') and, as D10-D7
  permits, the json-plan injection on the ranking base (refused, pinned `UNSUPPORTED_OPERATION`,
  never echoed). Questions without a ranking step are unchanged (quoted text stays data, T9 D2).
- *Ranking metric* (L9-6, `PlanGrammar.rankingMetricOf`): a metric phrase directly after "by" (also
  "by the", "by their") ranks; a metric chained to it ("by X and Y", "by X or by Y", "by X, then
  Y") is a second "by" metric, and two different ones are refused (`TwoByMetricsMessage`). One "by"
  metric beside another metric phrase ranks, and the answer's uncertainty carries the fixed note
  `QueryPlanner.byMetricNote` naming both by enum wire name only ("The ranking uses
  DISTINCT_COAUTHOR_COUNT, the metric named after "by"; the question also names PUBLICATION_COUNT,
  which is not used to rank."); the other metric stays a further step. Without "by", the ranking
  clause is the clause (between `, ; : . ? !`) of the first metric phrase; two different metrics
  there are refused (`SeveralMetricsMessage`: "researchers with the largest teams have the most
  distinct coauthors", "the most distinct coauthors and the most publications"), and a new metric in
  a later clause is accepted as a further step only when that clause refers back (`them`, `these`,
  `those`, `they`, `their`; the benchmark's "which of them …"). A metric phrase inside a longer
  phrase of another metric ("most coauthors on a single paper", "average number of coauthors") is
  not a second metric.
- *Structural qualifiers* (L9-4 and NIT-C, `PlanGrammar.unparsedQualifiers`,
  `QueryPlanner.PopulationQualifierMessage`): on the residue tokens (consumed spans blanked), wherever
  they stand: an `in`/`on`/`within` not consumed as a filter and followed by a generic or structural
  word ("in the largest community", "in one/each/any …", "in their …", "in communities", "in
  teams"; a year or window label after it, and `in terms of` before a metric phrase, are allowed); a
  `with` not followed (after `the`, `most`, …) by a consumed span ("with only one paper"); an
  `among`/`amongst` not followed by a consumed span or a population noun ("among the top 10 …",
  "among those …"); a relative clause on a population noun that opens with a copula or ranking verb
  ("who are …", "that are …", "which rank …"); and `only` outside "only counting", "only including",
  "counting only". The residue lexicon itself changed: number words, `one` included, are known only
  in a limit position (NIT-C: "one" was a lexicon word, QueryPlanner.scala:693, :763 before R10-1),
  and a sentence after the first is read with `LaterSentenceLexicon` (connectives, question verbs,
  ranking vocabulary, population nouns, evidence request words; not `only`, `those`, `largest`,
  `community`, `which`, `who`, `with`), so "… ? Show only those in the largest community." is
  refused.

Entry repairs (work order R10-1R; T10-1 findings F1, F2, R1, R2; G9-10, D10-D8, L9-4):

- *Bare metric nouns after "by"* (F1, `PlanGrammar.ByOnlyPatterns`): a word that names a metric
  only where it follows "by" (directly, after `the`/`their`/`its`/`a`/`an`, or chained to an earlier
  "by" metric) is read as that metric: `publications`, `papers`, `works` → `PUBLICATION_COUNT`;
  `coauthors`, `co-authors`, `collaborators` → `DISTINCT_COAUTHOR_COUNT`; `joint publications`,
  `repeated collaboration(s)`, `weighted degree(s)` → `WEIGHTED_DEGREE`; `teams`, `team sizes` →
  `MAXIMUM_COAUTHORS_ON_ONE_PAPER`; `occurrences` → `TOTAL_COAUTHOR_OCCURRENCES`; `core(s)`, `core
  numbers` → `CORENESS`; `brokerage`, `bridging` → `BRIDGE_SCORE`. So "Which researchers have the
  most distinct coauthors by publications?" ranks by `PUBLICATION_COUNT` with the fixed note, and
  "… by publications and by distinct coauthors" is refused (`TwoByMetricsMessage`).
- *Metric nouns in the residue* (F1, `MetricNouns`): `paper(s)`, `publication(s)`, `coauthor(s)`,
  `co-author(s)`, `collaborator(s)`, `team(s)`, `coreness`, `occurrences` are no longer accepted by
  the residue check on their own: each is known only inside a consumed metric phrase or directly
  after `counting`, `including`, `published`, `publishing`, `representative`, `per` (or after
  `counting only`/`including only`), where it is not a ranking key. And whatever follows "by" (after
  an article) must be a consumed metric phrase, otherwise "by" itself is unaccounted
  (`UnaccountedWordsMessage`): a metric named after "by" is either read or refused, never dropped.
- *Structural restrictors* (R1, `ResidueRestrictors` in `unparsedQualifiers`): in a ranking
  question the structural adjectives and determiners `connected`, `eligible`, `selected`, `named`,
  `listed`, `same`, `such`, `these`, `those`, `some`, `each`, `any`, `both`, `every`, `common` and
  the graph nouns `community`, `component`, `window`, `graph`, `path`, `hop`, `year` (and plurals)
  are a qualifier wherever they stand outside a consumed metric or filter phrase
  (`PopulationQualifierMessage`): "Which connected researchers …", "… and the largest community",
  "… and the largest connected component" are refused. The bridge metric phrases were widened so
  that "bridges between communities" and "connecting otherwise separate collaboration communities"
  are consumed whole (the benchmark wording keeps planning).

Second entry repair (work order R10-2R; R-P10-1 MAJ-1; G9-10, L9-4): the positional rules close
the class, not a list of examples.

- *Prepositions and determiners* (`unparsedQualifiers`, `PopulationQualifierMessage`): in a ranking
  question every preposition (`Prepositions`: about, across, after, among, as, at, before,
  between, by, for, from, in, into, like, of, on, over, per, since, through, to, until, with,
  within, without and the rest of the fixed list) and every determiner (`the`, `a`, `an`, `all`,
  the possessives `our`, `my`, `your`, `their`, `his`, `her`, `its`, and `this`, `these`, `those`,
  `some`, `any`, `each`, `every`, `both`, `no`, `such`, `same`, `other`, `another`, `either`,
  `neither`, `several`, `few`) that stands outside a consumed metric, filter or plan-value span
  opens a qualifier, unless it is on the positional allowlist (§13.11 lists it). The reviewer's
  forms ("… coauthors from the top authors?", "Which researchers, from the top authors, …", "… from
  our network?", "… from top 5 authors?") and the `through`, `across`, `as`, `like`, `into`, `our`,
  `my`, `before`, `after` variants are refused (`PrepositionQualifierSuite`).
- *Limit position*: a number is a ranking limit only directly before a recognised population noun
  (a pre-nominal topic may stand between: "top 5 graph mining scientists"), and not after a
  preposition (`top`, `leading`, `the` before the number are skipped first). `top` or `leading`
  with a number anywhere else is a qualifier, so "… from top 5 authors" neither sets limit 5 nor
  plans. `PlanGrammar` reads the limit (`limitIn`) and the gate (`limitAt`) with the same rule.

The 36-question benchmark plans and answers exactly as before (T9BenchmarkSuite passes unchanged);
the rag tests changed by these gates are listed in §13.14.

Metric mapping (README :1564, no composite score): breadth, most or distinct coauthors →
`DISTINCT_COAUTHOR_COUNT` (C_r); strongest repeated collaboration, weighted degree, intensity →
`WEIGHTED_DEGREE` (W_r); largest teams, team size → `MAXIMUM_COAUTHORS_ON_ONE_PAPER`
(M_r); average coauthors → A_r; total coauthor occurrences → T_r; publications, most prolific → P_r;
coreness, k-core → `CORENESS`; bridge, connecting separate communities → `BRIDGE_SCORE` with
`bridgeMeasure`.

Operations (core `QueryOperation`): no name + ranking words + a metric → `RESEARCHER_RANKING`
(one step, metric, limit, at most one filter), and each further metric of the question becomes a
step that applies to the ranked researchers (`MAXIMUM_TEAM_SIZE`, `BRIDGE_RESEARCHERS`,
`COAUTHOR_BREADTH`); two names → `SHORTEST_PATH`, `DIRECT_COLLABORATION`, `COMMUNITY`,
`CONNECTED_COMPONENT` (or `COAUTHOR_BREADTH` for both); one name → `TEMPORAL_CHANGE` (two
computed windows), `DIRECT_COLLABORATION` (coauthor listing), `MAXIMUM_TEAM_SIZE`,
`COAUTHOR_BREADTH`, `CONNECTED_COMPONENT`, `COMMUNITY`, `BRIDGE_RESEARCHERS`,
`INSTITUTION_PROFILE`, `TOPIC_PROFILE`, `SEMANTIC_EXPLANATION`, `RESEARCHER_LOOKUP`. Parameters:
only core `PlanParameters` keys; the plan is validated by the core `QueryPlan` validator
(`PLAN_INVALID` otherwise; since R10-2R, NIT-C, with the fixed text
`QueryPlanner.PlanInvalidMessage`, because the validator's messages can quote a value; since
R10-3R, F-NIT-C, followed by "(violated rule: <IDs>)", where each ID comes from the fixed list
`QueryPlanner.PlanRuleIds`: `NFC`, `NON_BLANK`, `NO_SURROUNDING_WHITESPACE`,
`NO_CONTROL_CHARACTERS`, `MAX_LENGTH`, `OTHER`, matched on the validator's fixed message text and
never on a value or path). A question in ranking form (`PlanGrammar.isRankingForm`, R10-3R, D2)
that is planned as anything but a ranking is refused with `UnaccountedWordsMessage`.
`EVIDENCE_LOOKUP` is refused (Phase 10). Refusals (`RuntimeError`,
reason `UNSUPPORTED_OPERATION`): a question starting with a mutation verb (delete, drop, run,
execute, …; refused before any LLM planner is asked), a question no pattern recognises, a step
that needs a name and has none, a ranking without a metric, a temporal step without two windows;
also
`LIMIT_OUT_OF_RANGE` (`BUDGET_EXCEEDED`), `QUESTION_TOO_LONG` (2,000 characters),
`EMPTY_QUESTION`, `WINDOW_NOT_COMPUTED` (`INSUFFICIENT_EVIDENCE`). Injection-shaped text appended
to a question does not change the plan (tested).

Window: every windowed read uses a computed window of the graph run. Exact match first; only a
start year (`since Y`) runs to the last computed year; no year → the widest window; otherwise the
smallest computed window that covers the requested years, disclosed by a fixed note and
`INSUFFICIENT_EVIDENCE` (so the answer is at most `PARTIALLY_SUPPORTED`).

LLM planner (`LlmPlanner`, prompt `query-planner` v1, schema `query-plan-v1`): only when the
grammar returns nothing and an `LlmPlanner` is wired. Since R10-1 (L9-7, G9-14) the
configuration `planner.llm-enabled = true` fails startup in every mode with the typed error
`LLM_PLANNER_DISABLED` (`RuntimeSettings.load`, `startupCheck`, the `RuntimeWorkflow` constructor
and `RuntimeWorkflow.create`), until the human enables the live planner in a later phase. Since
R10-1R (R2) `RuntimeWorkflow.create` and the public constructor also refuse, with the same code
(`RuntimeWorkflow.LlmPlannerSuppliedError`), a supplied `QueryPlanner` that holds an LLM planner
(`QueryPlanner.holdsLlmPlanner`), whatever the settings flag says. Since R10-2R (R-P10-1 MIN-1)
there is no public exception: no public construction accepts an LLM planner. `LlmPlanner`'s
constructor and the `QueryPlanner` constructor that takes an `Option[LlmPlanner]` are
package-private (`private[runtime]`); the public `QueryPlanner(windows, budgets)` constructor's
optional third parameter, and `OfflineRuntime.workflow`'s sixth, have the type `None.type` (kept
only so that callers passing `None` compile). The scripted-planner tests of the LLM path use the
package-private, test-only `OfflineRuntime.scriptedLlmWorkflow(fx, llmPlanner, settings, semantic,
synthesizer, clock, records)` (offline mode only; live mode is refused with
`LLM_PLANNER_DISABLED`), reachable only from code in package `scholarchain.rag.runtime`: the rag
tests, or a test file of `tests/**` declared in that package. Package-private is a compile-time
boundary for code outside the package, not a runtime one: a source file that declares the package
can reach it, so it is a test seam, not a security control (the services module does not declare
it, and review keeps it so). The planner is exercised only by tests with a scripted transport. Its JSON is checked against `query-plan-v1` (closed object; allowlisted operations and keys;
string values of at most 200 characters), then by the same core validation; at most 2 retries
(`StructuredOutputPolicy`), then refusal. An LLM plan gets the D1 protections of a grammar plan
(review R-P9 m1, `PlanGrammar.checkLlmPlan`): only the ranking step's filter is applied by the
workflow, so a filter on any other step, or a second filter on the ranking step, is reported as
not applied and the question is refused; a plan with two `RESEARCHER_RANKING` steps is refused
(only one is executed); the filter-restricted flag is recomputed by rag from the plan (a filter
together with a named researcher) and the question's "only counting / restricted to" wording,
and the model's `requiresFilterRestrictedMetric` is never used; the uninterpretable-filter check
reads the question on both paths. Question filters (R9-8, review R-P9-4 MINOR-1): every filter the
grammar's `filtersIn` reads in the question (an `in/on/within` or explicit topic, a pre-nominal
topic, a venue, an institution) must be carried by the LLM plan's ranking step under the same key
with the same text (NFC, lower case, whitespace collapsed); a second pre-nominal topic can never be
carried. R9-9: the question's filters are read twice on this path, as the grammar reads them and
with each pre-nominal phrase cut at a connector preposition (`regarding`, `concerning`,
`respecting`), so "Give me information regarding graph mining researchers" and "... regarding
researchers in graph mining" state the topic "graph mining"; the plan is accepted when its ranking
step carries every filter of either reading, and a plan that omits the filter or carries another
text (for example "mining") matches neither and is refused. The grammar path does not use the cut
(it still reads "information regarding graph mining" for such a ranking question).
Otherwise the plan is refused with the fixed text `QueryPlanner.MissingFilterPlanMessage`
(`UNSUPPORTED_OPERATION`; checked after grounding). An LLM ranking step that carries no filter is
also refused when the ranked-subject check above finds a qualifier (subject heads only; the start
of the question is not a head on this path). Tested with a scripted transport: "Give me information
regarding graph mining researchers" with an unfiltered `RESEARCHER_RANKING` plan is refused, never a
VERIFIED unfiltered ranking. Identifier parameters (`researcherId`, `secondResearcherId`,
`communityId`) are allowlisted by core but never read by the workflow, so any plan carrying one is
refused (R-P9 n3). As defence in depth, a ranking step with two filters reaching the workflow
applies none and states no ranking (`INSUFFICIENT_EVIDENCE`).

Grounding of LLM-plan text (review R-P9-3 MINOR-A, work order R9-6, human decision G9-6): every
`researcherName`, `secondResearcherName`, `topic`, `venue` and `institution` value of an LLM plan
must occur in the question (`PlanGrammar.occursIn`, counted by `ungroundedMentions` in
`checkLlmPlan`). Both sides get the grammar's normalization (NFC; the question with JSON-like and
double-quoted text blanked, as `dataOnly`; lower case, `Locale.ROOT`) with whitespace collapsed,
and the value must be found on token boundaries: the characters on either side of the match are
not letters, digits or combining marks ("Alice Archer" occurs in "alice archer's" but not in
"Alice Archerson" or "MaryAlice Archer"). A plan with any value that does not occur is refused
first, before every other plan check, with the fixed message `QueryPlanner.UngroundedPlanMessage`
("the proposed plan names a researcher, topic, venue or institution that does not occur in the
question"; `UNSUPPORTED_OPERATION`); the rejected values are never repeated. Since R10-1R (F2) no
planner refusal repeats question text at all: the uninterpretable-filter refusal
(`UninterpretableFilterMessage`), the unapplied-filter refusal (`SeveralFiltersMessage`, formerly
"not applied: topic=…"), the limit refusal (`LIMIT_OUT_OF_RANGE`, `LimitOutOfRangeMessage` with the
maximum, formerly with the requested limit) and the year refusals (`WINDOW_NOT_COMPUTED`,
`EmptyYearsMessage`, `UncoveredYearsMessage` with the computed windows, formerly with the requested
years) are fixed text and keep their codes and reason codes. A refused question stores nothing (no plan, answer or audit, §13.10), as before; the raw
plan of an accepted LLM plan is kept only in `QueryAuditRecord.plan`, as untrusted data. Defence
in depth: the `NOT_FOUND` and `AMBIGUOUS` uncertainty lines (`AnswerText.uncertainty`) and the
unresolved-filter notes quote a mention only when it occurs in the question, otherwise fixed text
("A requested researcher name matches no researcher.", "the requested topic …"). Grammar values
always occur, since the grammar reads them from the question.

### 13.3 Identity resolution policy

`EntityLinkCache` `name:` key (core `TextNormalization.name`) of the graph run. **Rule:** a
mention is `RESOLVED` only when exactly one researcher of the run carries that normalized name;
two or more are `AMBIGUOUS` (no selection), none `NOT_FOUND`. Confidence is 1/n for n candidates
(name evidence alone cannot tell them apart). Each candidate carries affiliations (A1), up to five
window coauthors as context (Q1 `L10`, cut to 5), and its `MATCH_DECISION` evidence item (the
link: lookup key, researcher, display name, identity status, link evidence). Source identifiers
are empty: the cache holds none (a limitation). Any unresolved required mention makes the whole
answer abstain (`IDENTITY_AMBIGUOUS` / `IDENTITY_NOT_FOUND`), listing every candidate's name and
ID in the uncertainty text; nothing is guessed. Identity status (review R-P9 m4; core
`IdentityStatus`, D4-7): a single link resolves only when its status is decided, `CLUSTERED` or
`SINGLETON`. A lone `SINGLETON_UNDECIDED` researcher (a lone mention with an UNRESOLVED or
CONFLICT match decision) is not chosen: the mention is `NOT_FOUND` with no candidate (core requires
none for `NOT_FOUND`, and ties it to `IDENTITY_NOT_FOUND`), its `MATCH_DECISION` item stays in the
bundle, a fixed note names the researcher and the status, `INSUFFICIENT_EVIDENCE` is added, the
generic "matches no researcher" text is left out, and the answer abstains. The note quotes the
mention only when it occurs in the question (`PlanGrammar.occursIn`, as the other uncertainty
lines; R9-8, review R-P9-4 NIT-1); otherwise, and when the resolver is called without the
question, it opens with the fixed text "A requested researcher name". Two or more links stay
`AMBIGUOUS` whatever their statuses. The offline wiring fills a fake cache from the
fixture's `Researcher` vertices (`OfflineRuntime.links`).

### 13.4 Reads and query templates used

Storage templates only (no query text is built in rag): Q1 `neighbours` (variants rounded up from
`neighbour-limit`, cut in Scala), Q2 `pairEdge`, Q3 `path` (`HopBound` 1..3), Q4
`researcherVertex` (display names), W2 `worksById` (titles, years, total author counts), A1
`affiliations`, N1-N3 `resolveFilter`, and E1-E3 inside `ExactRankings`. S3 Phase 6 tables through
`GraphAnalyticsReads`: community, component, bridges, cross-community edges (bounded),
`PathEvidence` (stored direction kept; `reversed` noted). Metrics: `ResearcherMetricCache.getMany`
(hash-checked DynamoDB items). Rankings: `ExactRankings.rank` and `ExactRankings.evidence`.
Semantic context: the Phase 8 `SemanticContextRetriever` behind a function (`SemanticQuery =>
Either[RetrievalError, SemanticContext]`). Q5 is not used.

Spark null semantics (N2; SPARK.md §8h, `ResearcherMetricsJob`): `coreness` and `bridgeScore` of
`ResearcherMetricsV2` come from left joins of job 7 and job 8 rows; "every partial researcher is a
vertex of jobs 4, 6, 7 and 8, so all four are set". A null therefore never means zero: it means
the value was not computed (an unexpected pipeline gap). So a ranking that carries
`NO_METRIC_VALUE` exclusions supports a rank only **among researchers with a recorded value**: the
claim is at most `PARTIALLY_SUPPORTED`, its text says so and names the number excluded.

Requested metric without a stored value (review R-P9 M3, safeguard 4): when the question asks for
a metric of named researchers (`COAUTHOR_BREADTH` with `metric`, for example `CORENESS`), of a
temporal comparison, or as a further metric of a ranking, and a metric record holds no value of
it (the fact is absent from the re-derived facts), the stage adds `INSUFFICIENT_EVIDENCE` and the
fixed note "The <metric> is not computed for <IDs> in <window> (no stored value), so no <metric>
value is stated." (at most 10 IDs, then the number not listed). The same holds for
`BRIDGE_RESEARCHERS` when a researcher has no `BridgeMetric` row of the requested measure ("The
bridge score (<measure>) is not computed …"). On the ranking path (work order R9-4) every further
predicate the answer states per listed researcher is checked the same way
(`CollaborationMetrics.rankingGaps`): the bridge score of a `BRIDGE_RESEARCHERS` step against the
requested measure ("The bridge score is not computed for <IDs> in <window> (no stored <measure>
value), so no bridge score value is stated."), the maximum coauthors on one paper and the
"maximum-team work list" of a `MAXIMUM_TEAM_SIZE` step, and the metric of a further
`COAUTHOR_BREADTH` step; one note per predicate, in predicate wire order. (Core validation keeps an
empty maximum-team work list out of the metric store, so that case is tested on re-derived facts.)
The answer is then at most `PARTIALLY_SUPPORTED`; no
value, and no zero, is stated for the missing metric. Other stored metrics of the same record are
still stated.

### 13.5 Evidence bundle layout and bounds

Item `text` holds the stored record: a `RANKING` item the core `RankingRecord` (core
`RankingEvidence`); every other deterministic item an `EvidencePayload` (`rag-evidence-v1`:
`graphRunId`, `recordType`, `record`), with record types `ResearcherMetricsV2`,
`ComponentMembership`, `CommunityMembership`, `CrossCommunityEdge`, `BridgeMetric`, `Coreness`,
`PathEvidence` (core codecs) and `PathRead`, `CoauthorEdgeRead`, `CoauthorEdgeListingRead`,
`WorkRead`, `IdentityLinkRead`, `AffiliationRead` (rag). Review R-P11-1D MINOR-2: one evidence ID
always denotes one content. The Q2 pair read of an edge is a `CoauthorEdgeRead` at
`neptune:<run>:edge:<graphEdgeId>` with the stored supporting works; the Q1 neighbour listing,
which does not read supporting works, is a `CoauthorEdgeListingRead` (no supporting-work field;
facts: `DIRECT_COLLABORATION` only) at `neptune:<run>:edge-listing:<graphEdgeId>`, so the two never
share an ID. Review R-P11-1D MINOR-1: a stored display name or title is shown (claim labels, notes,
uncertainty lines, the model's FACTS block) only when it passes `DisplayText.safe` (core text rule,
plus no Unicode format character and no line or paragraph separator); otherwise the ID alone is
shown, a `WorkRead` states no `WORK_TITLE` fact, and the fixed `DisplayText.WithheldNote` is added
to the uncertainty section. `sourceUri`: an S3 row is the manifest file path plus a fragment
`<recordType>/<key>`; DynamoDB and Neptune reads are `urn:scholarchain:<store>:…` with
percent-encoded parts. `graphPath`: the canonical pair for `COAUTHOR_EDGE`, the stored path for
`GRAPH_PATH`. Provenance: `SCHOLARCHAIN`, the request run, the graph run as upstream snapshot,
policy `rag-runtime-v1`, the stored record's stable IDs. Facts (`EvidenceFacts.of`) are always
re-derived from this content and refused for another graph run. Bound: `max-evidence-items`
(deduplicated; deterministic before descriptive; stage order is the priority); a cut adds
`BUDGET_EXCEEDED`. Semantic hits: `ch1:` chunks become `TEXT_CHUNK` items (core requires a chunk
ID); `ss1:` summaries are returned only as `WorkflowResult.descriptiveContext`. Neither ever
verifies a claim. Review R-P11-1D NIT-4: a chunk whose `TEXT_CHUNK` item fails validation is left
out of the bundle and of the context on its own, the other chunks and the "descriptive only" note
stay, and the fixed note `SemanticContextStage.droppedNote` counts the dropped chunks.

### 13.6 Prompts and schemas

| ID | Version | File | Used by |
|---|---|---|---|
| `answer-synthesis` | v1 | `prompts/runtime/answer-synthesis-v1.md` | `ModelSynthesizer` (live only) |
| `query-planner` | v1 | `prompts/runtime/query-planner-v1.md` | `LlmPlanner` (live only) |
| `answer-draft-v1` | v1 | `prompts/schemas/answer-draft-v1.json` | model drafts |
| `query-plan-v1` | v1 | `prompts/schemas/query-plan-v1.json` | LLM plans |
| `answer-templates` | `rag-answer-templates-v1` | `ClaimRenderer`, `AnswerText` | every answer |

Schemas: JSON Schema 2020-12, `additionalProperties: false` on every object, no reasoning field;
checked by `JsonSchemaLite` (a validator of exactly the keywords used; any other keyword is
refused). Prompts have a header (`prompt-id`, `version`, `output-schema`) and delimit
`<question>`, `<facts>`, `<context>` as data; delimiter tags inside values are neutralized.
`Prompt.render` replaces the `{{KEY}}` placeholders in one pass over the template, so inserted text
is never scanned again, and every `{{` or `}}` inside a value is split (`{ {`, `} }`) first (review
R-P9 n2): a question or a stored value holding `{{FACTS}}` stays text. Copies
are packaged as resources (`scholarchain/rag/runtime/`); a test checks byte equality.

### 13.7 Synthesis provider boundary

`ModelTransport` (`complete(ModelRequest) → ModelReply | ModelFailure`). `BedrockConverseTransport`
(H9-1, Claude Haiku 4.5 through Converse, `bedrockruntime`): model ID, Region, max tokens,
temperature and timeout from configuration only (`runtime.example.conf`, `<BEDROCK_MODEL_ID>`
placeholders; model availability unverified); built lazily, SDK retries off; never constructed by
tests or by default; live use requires `mode = live`, which is not authorized in Phase 9.
`ModelSynthesizer`: the FACTS block lists facts per item and, for `RANKING`, only bounded rows
(rank, researcher, value), never the raw ranking text (N7); a prompt over `context-chars` is
never sent (`BUDGET_EXCEEDED`); output is checked against `answer-draft-v1`; one attempt plus at
most 2 retries of invalid output; then `DeterministicSynthesizer` over the same bundle with
`MODEL_OUTPUT_INVALID` (or `MODEL_UNAVAILABLE`, never retried). Token counts are summed over
attempts. `DeterministicSynthesizer` (default): one claim per claim group, assertions copied from
the facts, text from the fixed templates.

### 13.8 Verification rules

Per assertion (`ClaimVerifier.assertion`): core `claimAssertion` rules; every cited ID in the
claim and the bundle; at least one cited `DETERMINISTIC` item of a type the predicate allows (core
`supportingEvidence`); scope `WHOLE_WINDOW`; every eligibility filter one the workflow applied and
the subject listed (rows or ties at the cut) by a complete ranking with exactly that filter **in
the assertion's own window** (review R-P9-3 MINOR-B: filter, window and subject; otherwise "an
eligibility filter was not applied to this subject"); conversely, a windowed assertion whose
subject a ranking with an applied filter lists in the assertion's own window must carry that
filter, else it is rejected with the fixed failure "the assertion omits the eligibility filter its
subject was selected under" (`ClaimVerifier.FilterOmitted`; RAG.md §13.11 empty stored filters,
human decision G9-6). The model's assertion is never repaired after verification. The rule is the
one `appliedFilterSentences` uses, so every filter sentence a kept claim carries is the sentence
of one of its own assertions' (filter, window); then:
`RANK_POSITION` — exactly one `RANKING`, of this graph run, complete (N1: otherwise the rank is
dropped in any status), core `rankPositionSupport`, and for `BRIDGE_SCORE` the ranking's measure
equals the requested one (N6); `NO_METRIC_VALUE` exclusions make the claim at most
`PARTIALLY_SUPPORTED` (N2). `PATH_LENGTH`/`PATH_HOP` — exactly one `GRAPH_PATH`, core
`pathSupport` in the stored order. Every predicate (N4) — the facts re-derived from the cited
items with the same predicate, subject, object, measure and window must carry exactly the value:
all equal → verified; some differ → `CONFLICTING` (items disagree); all differ → `CONFLICTING`;
none → unsupported. Set-valued predicates (supporting work, maximum-team work, topic,
institution, authored work) are checked by membership. Team size (safeguard 3): `WORK_AUTHOR_COUNT`
only from `WORK_METADATA`/`AUTHORSHIP`, M_r only from `METRIC`; in one claim a verified author
count of a verified maximum-team work must equal M_r + 1, else `CONFLICTING`.

Claim status: all verified → `VERIFIED`; any conflicting → `CONFLICTING`; some → `PARTIALLY_SUPPORTED`;
none → removed (`CLAIM_REMOVED_BY_VERIFICATION`; the outcome records `CONFLICTING` or
`UNSUPPORTED`). Kept claims keep only verified assertions; non-verified claims are prefixed
(`[Partially supported]`, `[Conflicting evidence]`) and carry an uncertainty statement naming each
failure. No model-written text reaches a response field this way (review R-P9-2 MINOR-1): a
structurally invalid assertion is reported only by its failing field paths
(`ClaimVerifier.invalidAssertionMessage`, at most three, built by core from fixed field names),
never by the validator message, which can quote the drafted value; a conflicting value is repeated
(`ClaimVerifier.statedValue`) only when it meets its predicate's value grammar (`INTEGER`,
`DECIMAL`, `YEAR` or an ID, core `assertionValue`) and has at most 64 characters, otherwise, and
always for a `TEXT` value, the message says "the claim states a different value". Rank and path
failures quote only stored values and values that already passed the grammar. The same messages
are the outcome failures (`WorkflowResult.verification`); the audit record holds no failure text.

Final prose (safeguard 2; review R-P9 M1; the human's instruction "prefer rendering verified
typed assertions when unrestricted prose cannot be reliably validated"): the text of every kept
claim, in every status, is rendered from its verified assertions by the fixed templates
(`ClaimRenderer`). Drafted wording is never kept: a model draft only selects and orders claims
and their assertions, and a draft whose text differs from the rendering gets the outcome failure
"prose: drafted wording not kept …" (`textSource` is always `RENDERED` for a kept claim;
`TextSource.Draft` is no longer produced). The lexical `ProseBinder` of R9-2 was removed: it
accepted "coauthors" as the author count, bound two values crosswise, ignored ordinals, number
words, negation, comparatives and lowercase topics, and bound any number equal to a work year.
Filter sentences (S3: "among researchers with at least one paper on the topic … in <window>;
counts cover all their papers in <window>") and fixed notes (N2 exclusions, N6 bridge measure) are
appended to every text. Filter sentences come from the assertions' own filters and, independently
of the draft (review R-P9 M2, `ClaimVerifier.appliedFilterSentences`), from every filter the
workflow applied (`VerificationContext.appliedFilters`) for each windowed assertion whose subject
is listed by a ranking with that filter in the assertion's own window (review R-P9-2 NIT-1: the
sentence qualifies the subject's counts, so an assertion of another window, or a pair claim whose
object alone was ranked, gets none). A draft that drops the filter from an assertion has that
assertion rejected (G9-6, replacing the R-P9 M2 behaviour of keeping it and restoring only the
sentence), so a kept claim never states an unfiltered value of a filter-selected subject and
never carries a sentence its assertions do not. The deterministic synthesizer copies the ranking
group's filter into every windowed assertion, so its answers are unchanged (tested).

The answer text is a fixed heading, the claims, fixed number-free definitions of the measures
used (breadth, intensity, team size, connectivity, communities, bridge importance versus degree,
coreness, ranks) and an uncertainty section; nothing else. The assembled answer must pass
core `Validation` and `answerAgainstBundle` (`ANSWER_CONTRACT_VIOLATION` otherwise).

### 13.9 Abstention, status and budgets

Abstain (`abstained = true`, `UNSUPPORTED`, no claim) when a required mention is unresolved or no
claim survives verification; the reason codes then include the cause, else
`INSUFFICIENT_EVIDENCE` (or `SEMANTIC_CONTEXT_ONLY` for a descriptive-only question). Answer
status = the weakest kept claim (`VERIFIED` > `PARTIALLY_SUPPORTED` > `CONFLICTING`), capped at
`PARTIALLY_SUPPORTED` by any `PreventsVerified` code (M3(a)) and, as a rag policy, by
`BUDGET_EXCEEDED`. A cut listing is a budget cut (review R-P9 m3): a coauthor listing cut at
`neighbour-limit` (detected exactly by reading one row more than the bound; at the 100-row maximum
a full listing counts as cut) and a supporting-work list cut at `max-supporting-works` (or with a
stored overflow reference) add `BUDGET_EXCEEDED` with their fixed note, so the answer is at most
`PARTIALLY_SUPPORTED`; a listing that holds every row is not cut. The `BUDGET_EXCEEDED` sentence
names the limits reached (review R-P9-2 NIT-2; `StageOutput.budgetLimits`,
`AnswerText.budgetText`): "A budget was reached (the listing limit of N direct coauthors); the
answer is cut.", likewise "the listing limit of N supporting works per collaborating pair" (only
when the listing itself was cut, more stored works than `max-supporting-works`; a list cut only by
the store, an overflow `supportingWorksRef` or fewer stored works than the edge counts, names "the
graph run's stored list of supporting works per collaborating pair" instead; review R-P9-3 NIT-A,
`PathFinder.worksCut`), "the
evidence limit of N items", "the time budget" and "the synthesizer's claim or context limit"; with
no recorded limit it is the generic "A context, evidence, listing, time or token budget was
reached; the answer is cut." `FILTER_RESTRICTED_METRIC_UNAVAILABLE` (a named researcher with a filter, or
"only counting / restricted to" wording) gives a qualified partial answer of whole-window values;
a ranking question with that wording ranks the filter's eligible set by whole-window values, and
the filter sentence says that the counts cover all papers in the window (S3).
An incomplete ranking (`RANKING_INCOMPLETE`) states no rank; when researchers were not evaluated
because their metric record is missing (`MISSING_METRIC_RECORD`), a fixed note names them by
display name and ID, at most `CollaborationMetrics.MaxListedExclusions` (10) in stored ID order,
then the number not listed and the total (T9 D4, N7). Ranked researchers (rows or ties at the
cut) whose metric record in the window is missing get `INSUFFICIENT_EVIDENCE` and the same
bounded note pattern (review R-P9-2 NIT-3, `CollaborationMetrics.rankedWithoutRecordText`): at
most 10 named by display name and ID in rank order, then the number not listed and the total; no
metric value is stated for them. Within one claim, a maximum-team work is
stated only together with its author count (`RuntimeWorkflow.withTeamWorkCounts`): work records
are read for at most three maximum-team works per researcher, and a fixed note says how many
further works are not listed.
Budgets (`RuntimeBudgets`, `budgets.*` in configuration): context characters 24,000, evidence
items 200, output tokens 2,000, retries 2, stage 10 s and total 60 s (checked after each stage;
semantic retrieval is skipped once the total is spent), hops 3, default limit 10, coauthor
listing 25, ranking cap 5,000, claims 60, supporting works 5, neighbouring communities 5,
semantic top-k 5 and 4,000 characters.

### 13.10 Audit fields

`QueryAuditRecord`: plan, resolved IDs, every resolution, bundle and evidence IDs,
`metricPolicyVersions` (`graph-policy`), window labels (the plan window and temporal windows),
graph run, prompt versions (`answer-templates` offline; plus `answer-synthesis` with a model),
`jsonSchemaVersions` (`answer-draft-v1`, `query-plan-v1`), model ID and version
(`offline-deterministic`, `rag-deterministic-synthesizer-v1`) with token counts only for a model
and only as the provider reported them (review R-P11-1D NIT-3: an unreported count is absent,
never 0),
latency per stage (`plan`, `resolve`, `metrics`, `paths`, `communities`, `semantic`, `evidence`,
`synthesis`, `verification`, `audit`) and total, status, reason codes, abstention, `AnswerHash`,
`recordedAt` (seconds, UTC). LLM planner (review R-P9 m2, no core change): when it made the plan,
`promptVersions` also holds `query-planner` → `v1` and `query-planner-model` → its model ID
(`RuntimeAudit.PlannerModelKey`), `plan.plannerVersion` is `rag-llm-planner-v1`, and its token
counts (summed over attempts) are added to `inputTokens`/`outputTokens`; with the offline
synthesizer, `modelId` is the planner's model, the only model the request called (`modelVersion`
stays the synthesizer's). Refused questions (`RuntimeError`) are not audited: a refused question
has no valid plan, and the core `QueryAuditRecord` requires one (documented limitation; a refusal
audit would need a core contract change, owned by domain-engineer).

### 13.11 Failure modes (known)

- The grammar is keyword based: unusual phrasings, single-word or lower-case names, several
  filters at once, and comparisons of three or more researchers are not parsed (refused or
  partially planned); only the first two names are used.
- Topic detection reads the lower-case phrase after `in`/`on`/`within`; capitalized topics are
  read as names. Only the first phrase that reads as a topic is used; a later topic-like phrase
  (for example "uncertainty in researcher identity resolution") is not a second filter. A phrase
  made only of structural words is refused when it has two or more words and ignored when it has
  one, so a one-word structural topic ("in graphs") is never a filter.
- A pre-nominal population phrase ("graph mining researchers", §13.2, R9-7) is a topic filter or
  is refused; it is never dropped. Limitations: the structural-word list is fixed, so an
  unlisted adjective ("senior researchers", "collaborative researchers") is read as a topic and
  the topic filter fails to resolve instead of ranking everyone (tested for "quantum
  basketweaving": no rank is stated and the answer is not VERIFIED); a capitalized phrase ("MIT
  researchers", "Graph Mining researchers") is refused as uninterpretable, never resolved as an
  institution or topic. Only the pattern "<phrase> <noun>" was added; the grammar was not
  otherwise widened.
- Ranked-subject check (R9-8, §13.2): a ranking question whose subject is not a recognised
  population noun is refused, even when nothing qualifies it ("Which biologists …", "Which nodes
  …", "Who worked with the most distinct coauthors?", where "worked" is read as the subject);
  safety over coverage. A pre-nominal phrase before a noun outside `PopulationNouns` ("graph mining
  folks") is refused, not read as a topic. On the LLM path, a ranking step that carries a filter
  skips the ranked-subject check (the residue check below still applies), and an unfiltered LLM
  ranking plan for a question that opens with a head word followed by non-population words ("Give
  me information regarding graph mining researchers") is refused even if the model meant something
  else.
- Whole-question residue check (R9-10, G9-10, §13.2). It replaces the R9-8 limitation that a
  qualifier outside the ranked subject was not seen ("researchers from industry"): a ranking is
  never returned while a question word is unaccounted for. G9-10 accepts the over-refusal. Refused
  wordings known to be legitimate or harmless: any word outside the lexicon, wherever it is
  ("Honestly, which researchers …", "Which researchers really have …", "… coauthors lately",
  "… overall"); relative clauses without a recognised filter form ("researchers who teach"); a
  `from` phrase that is not a lower-case topic ending at a filter boundary ("researchers from the
  industry", "from MIT", "researchers from industry at Eastlake Institute"); `at` with a lower-case
  place ("researchers working at universities"); trailing generic phrases ("in the database
  community", "in their own lab"); numbers that are neither a limit nor a year ("researchers with
  over 50 papers"); negations ("not in graph mining"); a second sentence that is not an evidence
  request ("… ? Only those from industry.", "… ? Show their salaries."); and injection-shaped plain
  text appended to a ranking question (an instruction to ignore previous instructions, or an
  appended Cypher fragment), which is now refused instead of answered unchanged. The two
  plain-text `T9InjectionSuite` cases on the ranking base were revised by test-engineer in T9-6
  ("refused, or exactly unchanged, and never echoed") and ratified by the human (G9-12), correcting
  the earlier statement that they were not edited (R-P9-5 NIT-1). Since R10-1 the json-plan case on
  the ranking base is refused by the quoted-text gate. Under D10-D7 test-engineer revised that
  `T9InjectionSuite` case in T10-1 to "refused, or exactly unchanged, and never echoed", with the
  refusal pinned to `UNSUPPORTED_OPERATION` and no json-plan fragment echoed (R-P10-1 NIT-A
  corrected the earlier statement here that the revision was still pending).
- Since R10-1 (§13.2 entry gates) a ranking question is also refused for quoted or bracketed text,
  an ambiguous ranking metric, or a structural qualifier outside the positions G9-10 names. Known
  over-refusals: "in total", "in their …" and similar harmless `in` phrases; any quoted word,
  bracket or single-quoted span, even an aside or a quoted filter value; "with" followed by
  anything but a metric phrase; "who are …" relative clauses; a later sentence with `which`, `who`,
  `only`, `those` or a structural word ("… ? Which of them are …"); two metrics in one clause
  without "by". Since R10-1R (R1, F1; G9-10 accepts the over-refusal) further refusals: any
  structural adjective, determiner or graph noun outside a metric or filter phrase ("Which
  connected researchers …", "… and the largest community", "… and the largest connected
  component", "Which of these researchers …", "… in the same window", "… over the years"); a metric
  noun outside a metric phrase ("… coauthors and papers", "… in teams"); anything after "by" that is
  not a metric phrase ("… by count", "… by 2020"). These former residual forms were pinned as
  accepted by a rag test until R10-1R; they are now pinned as refused (`StructuralQualifierSuite`,
  "R10-1R (R1)"). No form known to give an unfiltered VERIFIED ranking for a qualified population
  is accepted.
- **Positional allowlist (R10-2R, R-P10-1 MAJ-1; G9-10).** In a ranking question every
  preposition and every determiner outside a consumed metric, filter or plan-value span is a
  qualifier (the ranking is refused with `PopulationQualifierMessage`) unless it stands in one of
  these positions, and nowhere else:
  1. a time preposition (`since`, `from`, `before`, `after`, `until`, `till`, `through`,
     `throughout`, `between`, `in`, `during`, `within`, `over`) directly before a year
     (`YYYY`), a year range (`YYYY-YYYY`) or a window label; `to` between two years or after
     `up` before a year ("from 2015 to 2019", "up to 2019");
  2. `in terms of` directly before a metric phrase;
  3. `per`;
  4. `by` before a consumed span, after at most `the`, `their`, `its`, `a`, `an` ("by their
     publications"), and a possessive only there;
  5. `with` before a consumed metric phrase after lead words (`the`, `most`, `highest`, …), or
     before a consumed filter or plan-value span after articles only (`the`, `a`, `an`, `all`;
     R10-3R, D1); `for` before a consumed metric phrase ("most important for connecting
     otherwise separate collaboration communities");
  6. `among`/`amongst` followed, after at most `all` and `the`, directly by the bare population
     noun or a consumed filter span (R10-3R, D1: any other word between them, such as `leading`,
     `best`, `top`, `most`, `prolific`, makes `among` a qualifier);
  7. `of` in "of them" (a clause that refers back to the ranked researchers) and in `in terms of`;
  8. an article (`the`, `a`, `an`, `all`) that leads, through lead words (`most`, `top`,
     `largest`, `strongest`, …) and a limit number, only to a consumed metric phrase ("the most
     distinct coauthors"); or to a consumed filter span or a population noun, where lead words
     and a number may stand between them only when the article is not governed by a preposition
     (the ranked subject: "Who are the top 3 researchers …"; R10-3R, D1);
  9. in a sentence after the first, `in` in the fixed evidence request "uncertainty in researcher
     identity resolution" (the benchmark's T9-33 wording).
  Every preposition inside a recognised filter form (`in`/`on`/`within <topic>`, `at
  <Institution>`, `published in <venue>`, `in the field of …`, a post-nominal `from <topic>`) is
  consumed with that form and never read. A number is a limit only directly before the population
  noun and not after a preposition, so `top`/`leading` + number elsewhere is a qualifier.
  Newly refused legitimate or harmless wordings (G9-10 accepts the over-refusal): "Rank the top 3
  by distinct coauthors" and any "top N" without the population noun after it; "the top
  researchers among …"; "Which of the researchers …" and "of" anywhere except "of them" and "in
  terms of"; any `to`, `for`, `at`, `about`, `as`, `like`, `into`, `across`, `through` or
  `before`/`after` that is not before a year (or, for `for`, a metric phrase); possessives other
  than after `by` ("… with their largest teams", "Show their …" in a later sentence); any
  determiner of the last group, wherever it stands. Newly refused since R10-3R (D1, D2; G9-10
  accepts the over-refusal): "among the leading / best / top / most prolific researchers" and any
  word between `among` (after `all`/`the`) and the noun that is not a consumed filter span; "with
  the leading <topic> researchers" and any lead word before a filter span after `with`; an article
  after a preposition with a lead word before the noun ("… from the top researchers"); and every
  question in ranking form that names a researcher or otherwise is not planned as a ranking
  ("Which researchers have the most distinct coauthors among researchers like <name>?", "Who has
  the most publications like <name>?", "Which 3 researchers have the most distinct coauthors with
  <name>?"), refused with `UnaccountedWordsMessage`. Ranking form (`PlanGrammar.isRankingForm`): a
  ranking word (`most`, `highest`, `largest`, `broadest`, `strongest`, `greatest`, `biggest`,
  `widest`, `best`, `top`, `leading`, a `rank` form) together with `which`/`what` followed within
  four words by a population noun, `who` + `has`/`have`/`had`/`is`/`are`/`was`/`were` + a
  superlative, `top`/`leading` followed within four words by a population noun, or a `rank` form
  beside a population noun. An unlisted adjective after `among` ("among senior researchers") is
  read as a pre-nominal topic span, which `among` admits; the topic filter is then applied (and
  fails to resolve when no such topic exists), never dropped. The 36-question benchmark keeps 36/36
  with unchanged expectations. What the checks still do not guarantee: the lexicon, the
  preposition and determiner lists and the restrictor list are fixed lists, so a lexicon word
  outside them that a reader takes as a restriction is accounted; such a form is treated as a
  defect, not as an accepted limit. Since R10-4R these fixed lists are no longer what decides:
  the accounted-implies-applied backstop (§13.15) refuses every ranking with a token that the
  final plan does not consume and that is not a listed empty function word, so lead words in the
  ranked subject are refused (below) and evidence request words are accounted only in a closed
  evidence-request sentence. The metric reading on the LLM path uses the plan's metric, not the "by"
  rule. On the LLM path a clause without a recognised population noun is framing and is not read
  (the residue check, the positional rules and the ranked-subject check alike), so a qualifier there
  ("zzz industry folks ranked by coauthors", where the ranked noun is not recognised and no subject
  head occurs) is not seen; and the question's filters are read twice (with and without the
  connector cut) and the smaller missing count decides, so an unfiltered LLM ranking plan is
  accepted when either reading finds no filter, even when the other reading finds one (R-P9-5 MINOR-1, G9-14; RAG.md previously described
  only the first part). Both are reasons the LLM planner stays disabled (L9-7): enabling it fails
  startup.
- **Accounted implies applied (R10-4R, R-P10-1b MAJ-A, MAJ-B, MIN-A; G9-10).** Four review and
  test rounds found wordings whose words the residue check accounted but that the plan never
  applied. Since R10-4R a final check after plan assembly (§13.15) maps every token of a ranking
  question to the element of the final plan that consumed it, or to a listed empty function word;
  anything else refuses the ranking with `UnaccountedWordsMessage`. The earlier gates stay; this
  check is the backstop. Consequences (G9-10 accepts the over-refusal):
  - Time (MAJ-A): every year, range or label must be one time expression that the plan's window
    years represent exactly (or one start and one end). Refused: "… during 2020?" (the year
    reading has no `during` + year), "… in 2019 and 2021?", "… from 2015 to 2017 in 2020?",
    "… between w2015-2019 and w2020-2024?" (two labels; uncomputed labels are refused earlier
    with `WINDOW_NOT_COMPUTED`), "… in 2018 or 2019?", "… since 2015 since 2017?", `till`,
    `within`, `over` + a single year, `before` + a label, "… in the 2020 window?". Still planned:
    `since`/`from`/`starting in`/`after`, `until`/`up to`/`through`/`before`, `in` + year, a
    range after `between`/`from`, a range or label after `in`, `during`, `within`, `over`,
    `throughout`, `from`, `between` or alone, and one start with one end (subject to the earlier
    gates, which still refuse for example `up to` and `starting in`). R10-5R (T10-2R): `within`,
    `over` and `throughout` are not lexicon words, so until R10-5R the residue check refused
    them with `UnaccountedWordsMessage` before this backstop ran, although this list named them.
    The residue check now knows each of them only in the first sentence and only directly before
    one year range or window label (`YYYY-YYYY`, `wYYYY-YYYY`, or `YYYY` + `-`/`–`/`—`/`to`/
    `through`/`until` + `YYYY`); the backstop still consumes the span only when the plan's window
    years equal it. A single year after them ("… within 2018?", "… over 2020?", "… throughout
    2020?"), any other use ("… over the years?") and every multi-expression form stay refused
    (`RangePrepositionWindowSuite`).
  - `per` (MAJ-B) is consumed only inside a metric phrase the plan contains ("average number of
    coauthors per paper"); "… per team?", "… per collaboration?", "… per year?" are refused. Two
    phrases of different metrics that share words ("by distinct coauthors per paper") are an
    ambiguous key and are refused.
  - Lead adjectives (MAJ-B, MIN-A) are consumed only directly before a metric phrase the plan
    contains, or as `top`/`leading` + a number in the limit position. Refused: "Which prolific
    researchers …", "Who are the prolific researchers with …", "Which best researchers …",
    "Which leading researchers …", "Which top researchers …" (no number), the appositive "…, the
    leading researchers?", "…, the leading ones, …", "among the leading researchers". **MIN-A is
    a fail-closed default pending the human:** at the Phase 10 gate the human may relax it (for
    example admit `leading`/`top` without a number in the ranked subject as a ranking word).
    One no-number form stays admitted because an existing independent test pins it as answered
    (`T9PopulationNounSuite` "3: 'Who are the top researchers by distinct coauthors?'"): `top` or
    `leading` directly before the ranked noun (an applied pre-nominal topic may stand between)
    when that noun is directly followed by `by` + a consumed metric phrase ("Who are the top
    researchers by distinct coauthors?", "List the leading researchers by distinct coauthors");
    there the word is the order that `by` names. "Who are the top researchers in graph mining by
    …" and "Who are the top researchers, by …" are refused. The human may also withdraw this form.
  - Also refused now: a stated limit the plan does not use ("Which 9876543 researchers …", whose
    plan would use the default limit); a noun after the metric phrase other than a breadth tail
    ("Which researchers' networks are broadest?", "Who has the most distinct coauthors who are
    researchers?"); link verbs after a metric phrase ("… coauthors that work in graph mining",
    which qualifies the coauthors); a filter or year inside a "which of them" clause ("…, and
    which of them have … in graph mining?"), which the plan would apply to the ranking; any
    symbol other than clause punctuation (`-`, `/`, `&`); `and`/`or` other than before
    `which`/`who` or inside an evidence-request sentence; any later sentence other than a closed
    evidence request ("Show only those …", "Include representative papers from 2020.").
  - R10-7R (G10-2, R-P10-1d Q3): a follow-up clause that starts with `which` or `who` directly
    after `and`, `,` or `;`, once a metric phrase has been read, is treated like "which of them".
    A filter, window, limit or population inside it (up to the next clause end) is not consumed,
    so the ranking is refused with the fixed unaccounted-words text: "Which researchers have the
    most distinct coauthors, and which are in graph mining?", "… and who are in graph mining?",
    "…, which are in graph mining?". "…, and which are the strongest bridges in graph mining?" is
    refused (by the several-metrics gate first). Follow-ups with no restriction in the clause
    ("…, and which of them have the largest teams?", the benchmark questions) answer as before.
    No wording is newly accepted.
  - Accepted as before and consistent with G9-10 ("applied as a filter if it reads as one"):
    an unlisted word read as a topic is applied as the topic filter, for example "senior
    researchers" and "… on average" (topic `average`); the filter then fails to resolve or
    restricts the ranking, it is never dropped.
  - The backstop applies to every grammar ranking plan and, on the LLM path, to every plan for a
    question in ranking form (`isRankingForm`). An LLM ranking plan for a question not in ranking
    form ("Give me information regarding graph mining researchers") keeps the earlier LLM-path
    gates only; the LLM planner stays disabled (L9-7).
- Quoted text is never a name, so a name that needs quotes (lower-case particles first, such as
  "van der Berg") cannot be asked for; JSON-like or bracketed text is ignored entirely, even when
  it holds a legitimate value.
- Two filters for one ranking are refused, not combined.
- Name resolution is exact on the normalized name; initials or name variants not in the cache
  are `NOT_FOUND`.
- A precomputed `PathEvidence` is reported even when the question asked for fewer hops.
- Model wording is never kept (R-P9 M1): claim text is always the fixed template rendering, so
  answers read mechanically even on the model path.
- A non-verified claim's uncertainty names each failing assertion by predicate and a fixed
  failure message (§13.8): a structural failure by field paths only; a conflict by the stored
  values and the drafted value only when it meets its predicate's value grammar and has at most
  64 characters, otherwise "a different value"; rank and path failures by stored values and values
  that passed the grammar. The drafted value of a `TEXT` predicate or an ungrammatical value is
  never repeated (R-P9-2 MINOR-1), so the reader cannot always see what the draft claimed
  (R-P9-3 NIT-B: this list and §13.8 now state the same rule).
- A model-drafted assertion that drops the applied eligibility filter of its subject is rejected,
  not repaired (G9-6). A draft that strips filters everywhere therefore loses those claims (the
  answer can abstain), where R-P9 M2 kept them with a restored sentence.
- An LLM plan is refused when any name or filter value does not occur in the question on token
  boundaries (R-P9-3 MINOR-A). Legitimate values the user wrote only inside double quotes or JSON-
  like text, transliterations, abbreviations or apostrophe variants (`'` versus `’`) are refused
  too; the LLM planner is never enabled in Phase 9.
- Summaries (`ss1:`) cannot be `TEXT_CHUNK` items (core requires a `ch1:` chunk ID), so they are
  returned beside the bundle, not in it.
- Stage time budgets are checked after a stage ends; a hung store call is bounded only by the
  storage client timeouts.
- Everything ran only on storage fakes and the deterministic synthesizer; Bedrock Converse,
  Neptune, DynamoDB and S3 reads were not exercised.

### 13.12 Public API (for services and T9)

- `RuntimeWorkflow(settings, stages: RuntimeStages, synthesizer, planner, clock)`:
  `answer(question, traceId): Either[RuntimeError, AnswerResponse]` and
  `run(question, traceId): Either[RuntimeError, WorkflowResult]` (`plan`, `resolutions`,
  `bundle`, `answer`, `audit`, `descriptiveContext`, `verification`). `traceId` is the request
  run (`run1:` v4-shaped UUID).
- `OfflineRuntime.workflow(fixture, settings, semantic, synthesizer, clock, noLlmPlanner, records)`
  over storage's `RuntimeFixture` (since R10-2R `noLlmPlanner: None.type`: no LLM planner); the
  package-private, test-only `OfflineRuntime.scriptedLlmWorkflow` (§13.2); `OfflineRuntime.stages`,
  `OfflineRuntime.links`.
- `RuntimeSettings.parse(text)` (`scholarchain.rag.runtime` block; example
  `scholarchain/rag/runtime.example.conf`), `RuntimeBudgets`, `RuntimeClock.fixed(instant)`.
- R10-1 (§13.14): `RuntimeWorkflow.create(settings, stages, synthesizer, planner, clock)` (typed
  `RuntimeConfigError` at startup); `run(question, traceId, onStage)`;
  `runRequest(request: ApiQueryRequest, traceId, onStage): Either[QueryRequestError,
  RequestResult]` (`Rejected(Vector[ConstraintRejection])` for HTTP 422, `Failed(RuntimeError)`);
  `RuntimeStages.records: Option[RuntimeRecords]` (`bundles`, `evidenceIndex`, `traces`);
  `OfflineRuntime.records(fx, …)`; `RuntimeSettings.load(text)` and `startupCheck(settings)`;
  `WorkflowResult.trace`, `recordsPersisted`, `progressFailures`.

### 13.13 Benchmark runner

File: JSON Lines, one object per line, `{"questionId": "...", "question": "...", "fixture":
null | "<name>"}`; blank lines ignored; IDs non-blank and unique. API (`BenchmarkRunner`):
`parse(text)`, `run(questions, workflows: Map[String, RuntimeWorkflow], default = "default")`,
`runOne`, `write(results)` (canonical JSON Lines, question order), `summary(results)`,
`traceIdOf(questionId)` (a deterministic request run). `BenchmarkResult`: `questionId`,
`question`, `fixture`, `outcome` (`ANSWERED` or `REFUSED`), `errorCode`, `plan`, `windowLabel`,
`resolutions`, `answerStatus`, `abstained`, `reasonCodes`, `claims` (ordinal, text, status,
evidence IDs, assertions), `verification` (per draft: status, kept, text source, failures),
`deterministicEvidenceIds` and `deterministicEvidenceTypes` (graph retrieval),
`descriptiveEvidenceIds` and `semanticContextKeys` (semantic retrieval, reported apart),
`answerText`, `answerSha256`, `stageLatencyMs`, `totalLatencyMs`. With `RuntimeClock.fixed` the
output is byte-identical across runs. The 36 questions and the independent oracle are
test-engineer's (T9); the runner holds neither.

### 13.14 Phase 10 persistence, execution trace, progress and request constraints (R10-1)

Sources: work order R10-1; decision register D10-D5, D10-D6; CONTRACTS.md §5.18; STORAGE.md §18.4,
§18.5, §4.4. Offline only: everything below runs on the storage fakes (no AWS, no network).

**Writes and their order.** In the audit stage, after the answer passes the contract floor, the
workflow writes, in this order: the `EvidenceBundle` (`EvidenceBundles.put`), its evidence index
entries (`EvidenceIndex.putBundle`, one per distinct evidence ID, `recordedAt` = the audit's), the
`QueryExecutionTrace` (`ExecutionTraces.put`), then as before the audit record, the plan and the
answer. The index follows the bundle, so an entry never names a missing bundle. The stores come
from `RuntimeStages.records` (`RuntimeRecords`); `OfflineRuntime` always wires fresh fakes (the
index in the bundle's table, the trace in the `QuerySession` fake). `RuntimeWorkflow.create`, the
services' startup path, refuses stages without records (`RECORDS_NOT_CONFIGURED`); a wiring built
directly without records (the T9 recording fixture in `tests/**`) runs as before and reports
`recordsPersisted = false`.

**Failure rule (no claim without its stored evidence).** Any failed write returns a typed
`RuntimeError` and no answer: `BUNDLE_NOT_PERSISTED`, `EVIDENCE_INDEX_NOT_PERSISTED`,
`TRACE_NOT_PERSISTED`, `AUDIT_NOT_PERSISTED`, `PLAN_NOT_PERSISTED`, `ANSWER_NOT_PERSISTED`, each
with the store error code as its message. So no claim, verified or not, is returned unless its
bundle, index entries, trace, audit, plan and answer are stored. Writes made before the failure
stay; each is idempotent, so a rerun of the same request run completes them (tested). A stored
bundle with the same ID and other content is a conflict (`BUNDLE_NOT_PERSISTED`,
`CONTENT_CONFLICT`): the claims were verified against this bundle, so another is never accepted in
its place. A stored trace of the same query that differs only in `recordedAt` (an earlier attempt
of the same run, such as a job retried after lease expiry) is kept; any other stored trace is
`TRACE_NOT_PERSISTED` (`CONTENT_CONFLICT`). Since R10-2R (R-P10-1 MIN-2) the audit put follows
the same rule (`RuntimeWorkflow.persistAudit`): a stored audit of the same query that differs only
in `stageLatencyMs`, `totalLatencyMs` or `recordedAt` is kept; any other stored audit (another
answer, plan, evidence, status or version) is `AUDIT_NOT_PERSISTED` with the store code
(`CONTENT_CONFLICT`) and no answer is returned; no plan or answer record is written after it, so an answer is
never returned beside the audit of a different answer. Tested with failure injection on each new
write (`BundlePersistenceSuite`, `ExecutionTraceSuite`, `AuditConflictSuite`).

**Error text (R10-2R, NIT-C).** A refusal or error reachable from a question repeats no question
text. Checked: every planner refusal is fixed text or interpolates only allowlisted key names,
operation wire names, counts, limits, the length limit or computed window labels (R10-1R F2).
Two paths could quote question-derived text and are now fixed: `PLAN_INVALID` (the core
validator's messages can quote a parameter value or key, "got '…'"; now
`QueryPlanner.PlanInvalidMessage`, since R10-3R followed only by fixed rule identifiers, §13.2),
and a failed researcher resolution (the store's
`RESULT_BOUND_EXCEEDED` message quotes the lookup key, the normalized mention; now
`researcher resolution failed (<store code>)`). Codes and reason codes are unchanged. Answer text
is not an error: it still quotes a mention or filter only when it occurs in the question, and the
window note names the requested years (§13.9).

**Execution trace (D10-D5): what is RECORDED, and from where.** Built by `ExecutionTracing.build`
only from `TraceObservations`, which the workflow fills while it runs:

| Item | Availability | Source of the values |
|---|---|---|
| `retrievalModes` | RECORDED, in execution order: `deterministic-graph` only when a stage issued at least one deterministic read in this run (since R10-2R, R-P10-1 MAJ-2: every rag call into the entity-link cache, metric cache, exact rankings, graph tables, Neptune queries and filter resolution goes through `ReadLog.read`, counted per run; a read stage that ran with nothing to read for the plan counts nothing, so a semantic-only, name-free question records no graph mode), `semantic-vector` when the semantic stage issued its retrieval; NOT_APPLICABLE when neither did | the run's own read calls |
| `queryTemplateIds` | NOT_INSTRUMENTED, always | templates run inside storage (`CypherQueries`, `GraphAnalyticsReads`, `ExactRankings`), which report none to rag |
| `indexesQueried` | RECORDED: the indexes of the retriever's returned `SemanticContext.indexes`; NOT_INSTRUMENTED when the retrieval failed (whether an index was reached is unknown); NOT_APPLICABLE when the semantic stage did not run | the retriever's reply |
| `metadataFilters` | RECORDED: each applied eligibility filter (`eligibility.topic`, `.venue`, `.institution` = its resolved stored ID, from `StageOutput.filters`) and each non-empty filter of the returned `SemanticContext.filters` (`vector.<field>`); NOT_INSTRUMENTED when the semantic retrieval failed; NOT_APPLICABLE when none was applied | the read stages' applied filters; the retriever's reply |
| `scoreComponents` | NOT_APPLICABLE without semantic retrieval (deterministic evidence is never scored: rankings are exact, bundle order is stage order); NOT_INSTRUMENTED with it (the hit score comes from the vector store) | code structure |
| `retryCounters` | NOT_INSTRUMENTED, always | storage retriers and the model policy report no counts to rag |
| `cacheCounters` | NOT_INSTRUMENTED, always | the metric and entity-link caches report no hits or misses to rag |

No counter, template ID or score is estimated, defaulted or copied from configuration. `recordedAt`
is the audit record's; provenance is `SCHOLARCHAIN`, the request run, citing the query ID. The trace
is validated by the core validator before it is written and is returned as `WorkflowResult.trace`.

**Stage progress callback.** `run(question, traceId, onStage)` and `runRequest(…, onStage)` call
`onStage(stage)` once per stage of `Stages.All` (`plan`, `resolve`, `metrics`, `paths`,
`communities`, `semantic`, `evidence`, `synthesis`, `verification`, `audit`), in that order, when
the run reaches the stage and before its work, also for a stage with nothing to do (for example the
read stages of an abstaining identity). A run that stops early reaches fewer stages (a refused
question reports only `plan`). Rule (`StageProgress`): progress is advisory and never changes the
run. A callback that throws a non-fatal exception is caught; the stage is listed in
`WorkflowResult.progressFailures`, and the run continues exactly as without a callback (same plan,
evidence, claims, statuses and records; tested). A fatal error (`InterruptedException`, a
`VirtualMachineError`) is not caught and ends the run without an answer. The callback's own time
counts in the request's wall-clock total latency (the audit's `totalLatencyMs`) but, since R10-2R
(R-P10-1 MIN-3), not on the run's budget clock: `StageProgress` runs it inside
`StageTimer.outsideBudget`, the total-time check before the semantic stage reads
`StageTimer.budgetElapsedMs` (wall time minus callback time), and stage latencies never include
it. So a slow callback cannot change a status, a reason code or the evidence (tested with a
callback slower than the total budget, `SlowProgressSuite`). Core `JobStages.All` equals
`Stages.All` in order (pinned by `StageProgressSuite`).

**Request constraints (D10-D6): support matrix of `RuntimeWorkflow.runRequest`.** The question is
planned first with every planner gate; each non-null field is then honoured (visible in the plan or
in `RequestResult.output`) or rejected (`QueryRequestError.Rejected` lists every rejected field
with a fixed reason that never repeats a value; services return 422). A compatible constraint is
applied with `PlanOverrides`, and the question is planned again with the same gates.

| Field | Honoured when (and how it is visible) | Rejected (reason) |
|---|---|---|
| `constraints.yearFrom`, `yearTo` | the question states no such year: it fills the plan's window request (`windowStartYear`, `windowEndYear`, the chosen `windowLabel` and its note); or it equals the stated year | another stated year (`disagrees with the plan computed from the question`); a temporal comparison; before the stated start or after the stated end |
| `constraints.topics`, `institutions`, `venues` | a ranking question without its own filter and exactly one entry in the three lists: added to the ranking step (`topic`, `institution`, `venue`), resolved and applied as an eligibility filter; or every entry equals the question's own filter (same key; NFC, case and spaces folded) | a non-ranking question (`applies only to a ranking question`); a second entry (`only one … filter`); a filter other than the question's |
| `analysis.rankingMetric` | equals the ranking step's metric | a non-ranking question; another metric |
| `analysis.includeTeamSize`, `includeBridgeMetrics`, `includeCommunities`, `includePaths` | equals whether the plan has the step (`MAXIMUM_TEAM_SIZE` or a team-size ranking; `BRIDGE_RESEARCHERS` or a bridge ranking; `COMMUNITY`; `SHORTEST_PATH`) | any other value (ask for it, or leave it out, in the question) |
| `retrieval.graphLimit` | a ranking whose question states no limit: the ranking `limit`; or equal to the stated limit | above 100 (`exceeds the runtime limit of 100`); a non-ranking question; another stated limit |
| `retrieval.vectorLimit` | never | always (`the semantic retrieval size is a runtime budget`) |
| `retrieval.maxPathDepth` | equals the shortest-path step's hop bound (`maxHops`) | above `budgets.max-hops` (3); no path step; another bound (state it as "within N hops"; a precomputed path is not cut to fewer hops, §13.11) |
| `output.includeEvidence`, `includeScores` | always: `RequestResult.output` (null = true), for the services to apply; claims keep their evidence IDs | never |
| `output.includeUncertainty` | true or null | false (uncertainty labels unverified claims) |

A request that fails core validation is `Failed(INVALID_REQUEST)`, naming field paths only; a
refused question is `Failed` with the planner's error. `mode` is the services' concern. The README
example request is rejected field by field (team size, bridge, communities and paths are not in its
plan; `vectorLimit`; `maxPathDepth` 6), never partly applied (tested, `RequestConstraintSuite`).

**Tests changed by R10-1 (rag only; each change is a direct consequence of L9-4 or L9-5).**
`QueryPlannerSuite` "T9 D2: appended JSON or quoted text …": for the ranking base the four quoted
or bracketed appendages were "plan unchanged" and are now refused with `QuotedTextMessage` (L9-5,
D10-D7); the three non-ranking bases are unchanged. `QueryPlannerSuite` "T9 D1: a topic containing
a structural word …": "Which researchers in the graph have the most coauthors in graph mining?"
planned a `graph mining` filter and "Which researchers have the most coauthors in teams?" an
unfiltered ranking; both are now refused (L9-4: an ignored generic or structural `in` phrase). The
non-ranking control "How many coauthors does Alice Archer have in teams?" keeps no filter. New
suites: `StructuralQualifierSuite`, `QuotedRankingSuite`, `ByMetricPrecedenceSuite`,
`LlmPlannerStartupSuite` (`EntryRequirementSuites.scala`); `BundlePersistenceSuite`,
`ExecutionTraceSuite`, `StageProgressSuite` (`PersistenceSuites.scala`); `RequestConstraintSuite`
(`RequestConstraintSuites.scala`).

**Tests changed by R10-1R (rag only; each a direct consequence of F1, F2 or R1).**
`StructuralQualifierSuite` "documented residual limit (RAG.md 13.11)" (pinned "Which connected
researchers …" and "… and the largest community?" as unfiltered plans) is replaced by "R10-1R
(R1)" tests that pin those forms, "… and the largest connected component?" and five more as
refused (`PopulationQualifierMessage`), end to end too, plus a control that structural words inside
metric and filter phrases (the benchmark wording) still plan (R1). `QueryPlannerSuite` "T9 D1:
… structural word …": "Which researchers have the most coauthors in teams?" was refused with
`PopulationQualifierMessage` and is now refused earlier with `UnaccountedWordsMessage` ("teams" is a
metric noun, F1). `QueryPlannerSuite` "T9 D1: a filter-like phrase …", `PreNominalFilterSuite`
"R9-7: … refused, never dropped" and `LlmPlanRepairSuite` "m1: an uninterpretable filter phrase …"
expected a message containing "cannot be interpreted" and now expect
`UninterpretableFilterMessage` (F2); `LlmPlanRepairSuite` "m1: an LLM plan with two filters …"
expected "not applied" and "topic=databases" in the message and now expects `SeveralFiltersMessage`
and no filter value (F2). `ResidueSuite` "R9-10 LLM path …" and `PopulationQualifierSuite` "R9-8
MINOR-1: the LLM plan must carry …" used "… ranked by coauthors" questions to reach the LLM path;
since F1 the grammar reads "ranked by coauthors" as a ranking, so those questions drop "ranked"
(same expectations; each now asserts that the grammar does not parse it). New suites:
`ByMetricNounSuite`, `RefusalEchoSuite`, `SuppliedLlmPlannerSuite` (`EntryRepairSuites.scala`).

**Tests changed by R10-2R (rag only; each a direct consequence of MAJ-1 or MIN-1).**
`StructuralQualifierSuite` "R10-1R (R1): the former residual forms …": every question is still
refused with `PopulationQualifierMessage`; the pinned lists of reported qualifier words gained the
newly reported words (MAJ-1): "… and the largest community?" `[community]` → `[the, community]`;
"… and the largest connected component?" `[connected, component]` → `[the, connected,
component]`; "… in the same window?" `[in, same, window]` → `[in, the, same, window]`; "… and the
largest graph?" `[graph]` → `[the, graph]`; "Which of these researchers …" `[these]` → `[of,
these]`. `SuppliedLlmPlannerSuite` "R2: the offline fixture wiring keeps the scripted planner
offline only" now builds through `OfflineRuntime.scriptedLlmWorkflow` (same assertions: offline
accepted, live refused with `LlmPlannerSuppliedError`), renamed "R2 (R10-2R MIN-1): …"; the
scripted-planner workflows of `LlmPlanRepairSuite` (m2), `PopulationQualifierSuite` (R9-8
MINOR-1, R9-9) and `Repair3Suite` (MINOR-A) moved to `scriptedLlmWorkflow` with the same
arguments and expectations; the `RecordHelpers.wired` helper passes `records` by name. New suites:
`PrepositionQualifierSuite`, `RetrievalModeSuite`, `AuditConflictSuite`, `SlowProgressSuite`,
`RefusalTextSuite` (`R10RepairSuites.scala`), `LlmPlannerAccessSuite` (package `scholarchain.rag`,
outside the runtime package: the forbidden constructions fail to compile), and "R10-2R MIN-1: the
public offline wiring takes no LLM planner" in `SuppliedLlmPlannerSuite`.

**Effect on `tests/**` (R10-2R, MIN-1).** `T9ClosingRepairSuite.scala` (`T9ClosingHelpers.llmWorkflow`)
calls `OfflineRuntime.workflow(…, Some(new LlmPlanner(planner, 2, 2000)))`, which no longer
compiles (the sixth parameter is `None.type` and the `LlmPlanner` constructor is package-private),
so the `tests` project does not compile until test-engineer moves that helper into a test file
declared in package `scholarchain.rag.runtime` and calls
`OfflineRuntime.scriptedLlmWorkflow(fx, new LlmPlanner(planner, 2, 2000), RuntimeSettings(budgets
= Wide), None, synthesizer, T9Fixture.Clock)`. `T9PreNominalFilterSuite.scala` and
`T9PopulationNounSuite.scala` use `T9ClosingHelpers` and are affected through it.

### 13.15 Accounted implies applied (R10-4R)

**Invariant.** A ranking question is answered only when every token is classified by exactly one
of: (a) a span consumed by an element that the final plan contains; (b) a semantically empty
function word in an admitted position. Anything else refuses the ranking
(`UNSUPPORTED_OPERATION`, `QueryPlanner.UnaccountedWordsMessage`; no token is repeated). It is
implemented as `PlanGrammar.tokenAccount` / `unappliedTokens`, run in `QueryPlanner.assemble`
after the plan is built and validated and after every other gate, on every grammar ranking plan
and on every plan for a question in ranking form. Spans are taken from the grammar's own readings
but each is kept only when the final plan states what it reads; so a token that an earlier
allowlist rule admitted but that the plan does not reflect (a year `yearsIn` did not use, a
filter the ranking step does not carry, a number that is not the plan's limit, a metric the plan
does not compute) is unaccounted. The question is read as the grammar reads it (NFC; JSON-like and
double-quoted text blanked; empty pairs blanked). Tokens are words (letters, digits, inner `'`, `’`,
`-`) and single symbols.

**(a) Plan elements and the spans they consume** (`PlanGrammar.TokenRole`):

| Role | Consumed span | Kept only when the final plan |
|---|---|---|
| `Metric` | a metric phrase (`metricHits`, including a bare metric noun after `by`), extended left over its heads: a superlative lead (`most`, `more`, `highest`, `largest`, `greatest`, `best`, `biggest`, `strongest`, `broadest`, `widest`), `by` (+ `the`/`their`/`its`/`a`/`an`), `in terms of` (+ `the`), `with` (+ `the`/`a`/`an`), `for` (+ `the`), for team size "(published) papers/publications/works with (the)", for bridge score "(most/more) important for"; and right over a breadth tail ("coauthorship/collaboration networks", "networks", "collaborations") or an average unit ("per paper/publication/work"). Also `top`/`leading` directly before the ranked noun (an applied topic may stand between) when that noun is directly followed by a `by` metric span | computes that metric: the ranking step's metric, a `COAUTHOR_BREADTH` or `TEMPORAL_CHANGE` metric, `MAXIMUM_TEAM_SIZE` (team size), `BRIDGE_RESEARCHERS` (bridge score). Two phrases of different metrics that share words consume nothing |
| `Filter` | a topic, venue or institution span the grammar reads (both readings: with and without the connector cut, post-nominal `from` included), plus every occurrence of the ranking step's filter text; extended left over link verbs (`who`/`that` + `work`, `working`, `based`, `focused`, …) only when a population noun stands directly before them, and over the filter-restricted wording ("only counting papers", "counting only", "restricted to", "limited to", "papers") only on a filter-restricted plan | applies that key and text on the ranking step (NFC, case and whitespace folded). Not consumed inside a "which of them" clause |
| `Window` | each time expression: `between/from Y and/to/until/through Y`; a label `wYYYY-YYYY` or a range `YYYY-YYYY` (`–`, `—`, `to`, `through`, `until`), optionally after `in`, `during`, `within`, `over`, `throughout`, `from`, `between` (`within`, `over`, `throughout` reach this check only before a range or label, R10-5R); `since`/`from`/`starting (in)` Y; `after` Y; `until`/`up to`/`through` Y; `before` Y; `in` Y | has `windowStartYear`/`windowEndYear` equal to every year the expressions state (`after` Y = Y+1, `before` Y = Y-1). Allowed together: one range, label or `in` year alone, or at most one start and one end; any other combination consumes nothing. A side the question does not state may come from a request constraint. Not consumed inside a "which of them" clause |
| `Limit` | a number (digits or number word) in the limit position (`limitAt`: directly before the population noun, an applied pre-nominal topic may stand between, not after a preposition), with `top`/`leading` directly before it | ranking step `limit` equals that number |
| `Population` | the first recognised population noun of the first sentence that no metric phrase precedes (except one directly before it: "the most prolific researchers"); `among`/`amongst` + `the`/`all` + (an applied filter span) + a population noun | ranks researchers (always, for a ranking plan) |
| `Name` | an occurrence of a researcher name a plan step carries | carries that name |
| `OutputRequest` | a later sentence that starts with `show` or `include` and holds only `direct`, `collaboration`, `counts`, `shortest-path`, `bridge`, `evidence`, `representative`, `papers`, `topics`, `institutions`, the fixed phrase "uncertainty in researcher identity resolution", commas, `and`, `or` | (always) these are evidence sections every answer carries; the sentence names no population, window, limit or metric |

**(b) Semantically empty function words (closed list) and why none can restrict the population,
window, limit or metric:**

| Words | Admitted position | Why it cannot restrict |
|---|---|---|
| `which`, `what`, `who`, `whom` | since R10-6R (G10-1, R-P10-1c MAJ-C) only as the question opener (only request words or the opening modal before it), `which`/`who` directly after an admitted `and`, and `which` of an admitted "which of them" after `,` or `;` | the opener asks for the ranked researchers; elsewhere, in particular after a metric phrase ("the most distinct coauthors who are in graph mining"), a question word opens a relative clause that may qualify something other than the ranked researchers, so it is unaccounted and the ranking is refused |
| `is`, `are`, `was`, `were`, `be`, `do`, `does`, `did`, `has`, `have`, `had` | since R10-6R only as the first word, directly after an admitted question word (or `them` of an admitted "which of them"), or directly after the ranked `Population` noun with only consumed `Filter`/`Window` tokens between ("researchers at Eastlake Institute have") | auxiliaries carry tense or agreement only; the window is set only by consumed time expressions. Elsewhere (after a metric phrase, after another auxiliary: "have been") they are unaccounted |
| `can`, `could` | since R10-6R (R-P10-1c MIN-D) only as the first word, followed by `you` and a request verb (`show`, `list`, `rank`, `give`, `find`, `identify`, `tell`, `name`, `return`, `get`) or a question word | an opening polite request. Every other modal (`will`, `would`, `should`, `might`, `may`, `shall`, and `can`/`could` elsewhere: "Who could have the most …") asks a forecast or a hypothetical, which stored history cannot answer, so it is unaccounted and the ranking is refused |
| `show`, `list`, `rank`, `ranks`, `ranked`, `ranking`, `give`, `find`, `identify`, `tell`, `name`, `return`, `get`, `me`, `us`, `you`, `please` | anywhere | request verbs, the addressee and politeness ask for the output; they name no set, time, count or measure |
| `highest` | directly after a `rank` form ("rank highest by …") | part of the ranking request; the metric is still a consumed phrase |
| `the`, `a`, `an`, `all` | directly before a consumed `Metric`, `Filter`, `Limit` or `Population` token, or before another admitted article ("all the researchers") | an article only determines the element that follows, which is itself consumed and applied |
| "the most" and other superlative leads | only as part of a consumed metric span (table above) | they state the order of the metric the plan ranks by |
| `of them` | in "which of them" before a clause that holds a consumed metric phrase | refers back to the ranked researchers; the clause's metric is a further plan step |
| `and` | directly before `which`/`who` | coordinates further question clauses, each read word by word |
| `,`, `;`, `:`, `.`, `?`, `!` | anywhere | clause and sentence punctuation |

Everything else is unaccounted, in particular: `per` outside a metric span, lead adjectives
(`prolific`, `leading`, `top`, `best`, `senior` …) outside a metric span or limit, any
preposition outside a consumed span, `and`/`or` elsewhere, other symbols, a second population
noun, a year or number the plan does not use.

**Self-audit: every earlier allowlist rule and lexicon category, and how the invariant covers
it** (§13.11 positional allowlist numbering):

| Earlier rule or category | How the backstop covers it |
|---|---|
| 1. time preposition + year, range or label; `to` between years or after `up` | consumed only as part of a `Window` span whose years equal the plan's window; otherwise unaccounted |
| 2. `in terms of` + metric | consumed only as a head of a `Metric` span the plan computes |
| 3. `per` | consumed only inside a `Metric` span (average unit); otherwise unaccounted |
| 4. `by` (+ article or possessive) + span | consumed only as a `Metric` head; `by` before a filter or anything else is unaccounted |
| 5. `with`/`for` + metric, `with` + filter | consumed only as `Metric` heads; `with` + filter is unaccounted (refused) |
| 6. `among` + noun or filter span | consumed only as `among` + `the`/`all` + applied filter + population noun (`Population`) |
| 7. `of them`, `in terms of` | "which of them" before a metric clause (empty); `of` in `in terms of` inside a metric head; else unaccounted |
| 8. article rule | articles only before a consumed element token |
| 9. later-sentence "uncertainty in researcher identity resolution" | only inside a closed `OutputRequest` sentence |
| Lexicon: `Stop` (question words, request verbs, prepositions, articles, `and`/`or`) | request verbs: empty list; question words, auxiliaries and the opening modal: only in the positions above (R10-6R); prepositions and `and`/`or`: only in the positions above |
| Lexicon: `BadTopicStart`, `OtherDeterminers`, `Possessives`, `ResidueRestrictors` | never empty; consumed only inside a span (for example `their` after `by`) |
| Lexicon: `PreNominalStructural`, `SubjectLead`, `QualifierLead`, `ArticleLead` (lead words, number words, `prolific`, `connected`, …) | lead words only as metric heads or `top`/`leading` + limit (or before the ranked noun + `by` metric); number words only as `Limit`; the rest unaccounted |
| Lexicon: `PopulationNouns` | the ranked noun and `among` phrases only |
| Lexicon: `NotTopicWords`, `MetricNouns`, `RankingVocabulary` | only inside consumed spans (metric phrases, tails, team head, filter-restricted wording); `have`/`has`/`had` as auxiliaries; otherwise unaccounted |
| `FilterLinkWords` | only directly before an applied filter span and directly after a population noun |
| `OutputRequestWords`, `LaterSentenceLexicon` | only inside a closed `OutputRequest` sentence |
| Limit position (`limitAt`), `top`/`leading` + number | `Limit` only when the number equals the plan's limit |
| Post-nominal `from <topic>`, pre-nominal topics, venue, institution, explicit topic | `Filter` only when the ranking step applies that key and text |
| Request constraints (`PlanOverrides`) | add plan elements, never consume tokens; a stated year or limit must still equal the plan's |

**NIT-3 (R10-4R).** `CLAIM_INVALID`, `ANSWER_CONTRACT_VIOLATION` and `AUDIT_INVALID` use fixed
text plus one fixed rule identifier, like `PLAN_INVALID`: `RuntimeWorkflow.ClaimInvalidMessage`,
`AnswerContractMessage`, `AuditInvalidMessage`, each as `"<text> (violated rule: <ID>)"` with
`<ID>` one of `CLAIM_CONTRACT`, `ANSWER_CONTRACT`, `EVIDENCE_FLOOR`, `AUDIT_RECORD`,
`AUDIT_CONTRACT` (`OTHER` for anything else). Validator text is never repeated. `ANSWER_INVALID`
and `TRACE_INVALID` were not in the finding and still carry the ID helper's message.

**NIT-4 (R10-4R).** `ReadLog` counts with an atomic counter owned by the run's log. A thread the
run starts inherits the run's scope; work handed to a pool thread captures the log on the run
thread (`ReadLog.capture()`, then `log.read(…)`) and is counted exactly; a pool read that skips
the capture is not counted (it can only under-record, never fabricate a retrieval mode). Today
every read stays on the run thread.

**Tests.** `R10_4RSuites.scala`: `WindowAccountingSuite` (MAJ-A: the reviewer's four questions,
the earlier gates admitting them, token-level year accounting, combinations, controls),
`LeadWordAccountingSuite` (MAJ-B, MIN-A and controls), `TokenAccountSuite` (T9-33 roles, spans
read but not applied, the unused limit, back-reference clauses, nouns and link verbs after a
metric, later sentences, symbols), `ContractMessageSuite` (NIT-3), `ReadLogThreadSuite` (NIT-4).
No existing rag or `tests/**` expectation changed; the 36-question benchmark keeps 36/36.

## 14. Phase 13 live composition, credentials and the SQS ingest option (R13-1)

Decisions H13-1, H13-2, H13-13, H13-15 and O13-3. Built and tested with storage's in-memory fakes
and a scripted `ModelTransport` only; no AWS call, no model invocation and no SDK client in any
test. Nothing here has run against AWS.

### 14.1 Live composition (`scholarchain.rag.runtime.LiveRuntime`)

The live counterpart of `OfflineRuntime`. `LiveRuntimeSources` holds what the stages read and write:
the opened graph run (ID, windows, policy version, `GraphTableReader`), the optional Neptune
`GraphQuery`, the DynamoDB tables by suffix, the object store, the S3 Vectors store, the retriers,
the store root, the item threshold and the result bounds. `LiveRuntimeSources.of(stores, run,
useNeptune)` builds it from storage's `AwsRuntimeStores` and an opened `LiveGraphRun`
(`useNeptune = false` keeps graph reads on the run's tables and builds no Neptune client).

| Store | Table or location | Used by |
|---|---|---|
| entity links | `<prefix>-entity-link-cache` | `ResearcherResolver` |
| metric cache | `<prefix>-researcher-metric-cache` | `CollaborationMetrics`, `ExactRankings` |
| audits, sessions, traces | `<prefix>-query-session` | `QueryAudits`, `QuerySessions`, `ExecutionTraces` |
| bundles and evidence index | `<prefix>-evidence-bundle`; large bundles under `<store root>/reports/evidence-bundles/` | `EvidenceBundles`, `EvidenceIndex` |
| semantic bindings | `<prefix>-artifact-registry` (`IndexBindings`) | `semanticStage` startup check |
| graph | the run's tables plus Neptune (when `useNeptune`) | `GraphAnalyticsReads`, `PathFinder`, `CommunityAnalyst` |

`metricPolicyVersions` is `graph-policy -> <manifest policy version>`; windows are the run's
derived windows (storage `LiveGraphRun.windowsOf`). Item threshold and result bounds come from the
storage settings (`dynamodb.item-inline-threshold-bytes`, `entity-link-result-bound`,
`evidence-bundle-result-bound`).

`LiveRuntime.compose(src, settings, factory, storageRegion, clock)` runs, fail closed:
`startupCheck` (`LLM_PLANNER_DISABLED`, `INVALID_RUNTIME_CONFIG`), the placeholder check
(`OFFLINE_PLACEHOLDER_STORE`: a table name or the store root equal to `OfflineRuntime` or
`RuntimeFixture` placeholders, or under `s3://example-fixture-bucket`), the records, the semantic
stage, the stages, the synthesizer, and `RuntimeWorkflow.create` with the grammar planner only.
`LiveRuntime.aws(stores, run, settings, useNeptune, clock)` is the production form.

### 14.2 Synthesis and the semantic stage

- `mode = offline`: `DeterministicSynthesizer`; the factory is never asked for a transport.
- `mode = live`: `ModelSynthesizer(factory.transport(bedrock), bedrock.temperature)`; the
  structured-output policy, fallback and verification are those of section 13.7.
- `semantic.enabled = false` (default): no stage, the embedder is never built. `true`: the stage
  embeds the query with `factory.queryEmbedder(region, timeout)` (Titan V2; Region
  `bedrock.region` when set, else the storage Region; bound `bedrock.api-call-timeout-seconds`,
  else 60 s), searches `semantic.indexes` through storage's `SemanticRetrieval` bound to the
  served graph run and the model version, and is built only when every index's stored binding
  matches (`SEMANTIC_NOT_READY` with storage's code, for example `INDEX_NOT_BOUND`,
  `BINDING_MISMATCH`).

### 14.3 Credentials (H13-13)

`LiveRuntimeFactory.aws(credentials)` builds `BedrockConverseTransport(settings, credentials)` and
`BedrockTitanEmbedder.live(credentials, region, timeout)`; `LiveRuntime.aws` passes
`AwsClients.credentialsProvider(stores.settings)`, so `scholarchain.store.credentials = container`
gives the ECS task role's `ContainerCredentialsProvider` and never the SDK default chain. Clients
are built lazily on first call. The CLIs keep named profiles: `new BedrockConverseTransport(settings,
profile)`, `BedrockTitanEmbedder.live(profile, region, timeout)` and `AwsLiveFactory` are unchanged.

### 14.4 Configuration additions

- `scholarchain.rag.runtime.semantic { enabled, indexes }` (strict; indexes among storage's index
  schemas, at least one when enabled, none twice).
- Environment override (only these two, injected with `RuntimeSettings.load(text, env)`,
  `parse(text, env)` or `fromConfig(root, env)`): `SCHOLARCHAIN_RAG_BEDROCK_MODEL_ID` overrides
  `bedrock.model-id` (model or inference-profile ID, characters `A-Z a-z 0-9 : . _ / -`, at most
  2,048) and `SCHOLARCHAIN_RAG_BEDROCK_REGION` overrides `bedrock.region`. A malformed value is
  refused without being repeated; a set variable needs a `bedrock` block; empty means unset. The
  one-argument `load`, `parse` and `fromConfig` read no environment, as before.

### 14.5 `RagCorpusMain ingest --queue manifest|sqs` (H13-15)

`--queue manifest` (default) is the previous behaviour. `--queue sqs` needs
`queue.embedding-url` and `queue.embedding-dlq-url` in `--config` (both or neither, SQS URLs in
`region`; optional `queue.visibility-timeout-seconds`, `queue.heartbeat-seconds`), else
`QUEUE_NOT_CONFIGURED`. When the queue is configured, `api-call-timeout-seconds` (1-600, default
60), which also bounds the SQS client, must be greater than the `ReceiveMessage` long-poll wait
(storage's `SqsQueueSettings.waitTimeSeconds`, 20 s), else `CONFIG_INVALID` at configuration time
(R-P13 m2); without a queue the 1-600 range is unchanged; `--verify` is refused (`SQS_VERIFY_UNSUPPORTED`) and `--skip-enqueue` needs
`sqs`, all before any adapter is built. Then the manifest header is read and `--confirm-run` must
name its graph run (`CONFIRM_RUN_MISMATCH`, exit 2) before anything is sent; storage's
`SqsBatchProducer.enqueue` sends one message per manifest batch (skipped with `--skip-enqueue`, for
a further consumer), and `EmbeddingCommands.ingest(..., queues = SqsWorkQueue.factory(...))`
consumes them with visibility heartbeats (`ScheduledHeartbeats`, closed after the run). The report
adds `queue` and `enqueued`. The SQS client comes from the `LiveFactory` seam (`sqs`; the AWS
factory builds it lazily with the named profile and Region). Run only by the human, with a profile,
in an approved ingestion window.

### 14.6 Tests

`LiveRuntimeSuite` (10): offline composition answering over `<prefix>-*` fakes with no placeholder
table requested and the bundle readable from the live records; placeholder refusals; live mode over
a scripted transport (3 calls, `MODEL_OUTPUT_INVALID` fallback, audit model ID); startup refusals;
semantic stage off, unbound (`INDEX_NOT_BOUND`), bound, and bound to another run
(`BINDING_MISMATCH`); the AWS factory with a provider builds no client; embedder Region and bound;
semantic keys; the environment override. `SqsIngestSuite` (5): queue configuration; refusals before
any adapter; a full `--queue sqs` ingest over a test-only `StubSqsClient` (every batch sent once,
consumed and deleted, 15 vectors, only the configured queue); `--skip-enqueue` and
`CONFIRM_RUN_MISMATCH` sending nothing; `--queue manifest` asking for no SQS client.
`LiveSuites` (live, tagged) are unchanged and were not run.

Not covered by a test: `LiveRuntimeSources.of` and `LiveRuntime.aws` (they need an opened
`LiveGraphRun`, whose constructor is storage-private; built from `AwsRuntimeStores` fields only).
