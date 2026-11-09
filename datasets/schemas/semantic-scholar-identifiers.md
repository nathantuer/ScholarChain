# Semantic Scholar identifier formats: documentation evidence (P4-3)

Owner: dataset-engineer. Source key `semantic_scholar`, `SourceType` `SEMANTIC_SCHOLAR` (shared contract S1). **Semantic Scholar is not a selected dataset**: the manifest lists it under `candidates` with `selected: false`. No Semantic Scholar dataset, API response or record was retrieved, and none is planned (decision P4-3). This note records only what the official documentation says about identifier formats, so that domain-engineer can decide whether `core` defines a `semantic_scholar` namespace. It defines no namespace and no normalization rule itself.

## Evidence status: agent verification unavailable

**No evidence record exists for any statement below.** The formats were read on 2026-11-07 with WebFetch, which returns text processed by a language model. The quotes below are what that tool returned. They are probably verbatim, but this was not checked against the bytes the server sent. The evidence record (`make_evidence.py`, as in Phase 3) needs the bytes captured with curl after a size check. Both size checks were refused with HTTP 429:

| # | Time (UTC), 2026-11-07 (WebFetch times are not logged; their order is shown) | Request | Result |
|---|---|---|---|
| 1 | before 19:35:18 | WebFetch GET `https://api.semanticscholar.org/api-docs/graph` | HTML shell with navigation only; no identifier text |
| 2 | before 19:35:18 | WebFetch GET `https://api.semanticscholar.org/graph/v1/swagger.json` (the OpenAPI document behind the documentation page) | read; 132,238 characters, of which the first 100,000 were processed |
| 3 | before 19:35:18 | WebFetch, same URL, second question (WebFetch cache, 15 minutes) | read; same range |
| 4 | 19:35:18 | `curl -sS -I --max-time 60 -H 'Accept-Encoding: identity'` (curl 8.12.1), same URL | **HTTP 429** `TooManyRequestsException`, `content-length: 0` |
| 5 | 19:51:44 | the same HEAD request, retried once | **HTTP 429** |
| 6 | after 19:51:44 | WebFetch GET `https://www.semanticscholar.org/product/api/tutorial` | tutorial text; no format definitions; it says "Accepted formats for the value of paper_id are detailed in the Path Parameters section of the documentation" |

No GET was sent with curl. The size was unknown (HEAD answered 429 with no length), and P9 requires human approval for a retrieval of unknown size, even a small one. No request carried a key, email address or account. No data endpoint (`/graph/v1/paper/...`, `/graph/v1/author/...`, the datasets API) was called. To close this gap: the human inspects the documentation page, or dataset-engineer captures the evidence once a HEAD request returns a `Content-Length` (manifest `candidates[semantic_scholar].identifier_formats`, `pending_verification`).

## Formats stated in the documentation (WebFetch read, no evidence record)

### Paper IDs accepted in single-paper lookups (`paper_id` path parameter)

Quoted from the parameter description, which begins "The following types of IDs are supported:" (HTML tags removed by the tool):

| Form | Documented meaning and example |
|---|---|
| `<sha>` | "a Semantic Scholar ID, e.g. 649def34f8be52c8b66281af98ae884c09aef38b" |
| `CorpusId:<id>` | "a Semantic Scholar numerical ID, e.g. CorpusId:215416146" |
| `DOI:<doi>` | "a Digital Object Identifier, e.g. DOI:10.18653/v1/N18-3011" |
| `ARXIV:<id>` | "arXiv.rg, e.g. ARXIV:2106.15928" (sic, "arXiv.rg") |
| `MAG:<id>` | "Microsoft Academic Graph, e.g. MAG:112218234" |
| `ACL:<id>` | "Association for Computational Linguistics, e.g. ACL:W12-3903" |
| `PMID:<id>` | "PubMed/Medline, e.g. PMID:19872477" |
| `PMCID:<id>` | "PubMed Central, e.g. PMCID:2323736" |
| `URL:<url>` | "URL from one of the sites listed below, e.g. URL:https://arxiv.org/abs/2106.15928v1" (the site list was not read) |

The batch endpoint's `ids` property has no description. Its item example is `649def34f8be52c8b66281af98ae884c09aef38b`, and the endpoint description says "For a list of supported IDs reference the \"Details about a paper\" endpoint."

### Fields of paper and author objects

| Field | Documented description | Documented example |
|---|---|---|
| `paperId` | "Semantic Scholar’s primary unique identifier for a paper." | `"5c5751d45e298cea054f32b392c12c61027d2fe7"` |
| `corpusId` | "Semantic Scholar’s secondary unique identifier for a paper." | `215416146` (a JSON number) |
| paper `externalIds` | "An object that contains the paper’s unique identifiers in external sources. The external sources are limited to: ArXiv, MAG, ACL, PubMed, Medline, PubMedCentral, DBLP, and DOI." | `{"MAG": "3015453090", "DBLP": "conf/acl/LoWNKW20", "ACL": "2020.acl-main.447", "DOI": "10.18653/V1/2020.ACL-MAIN.447", "CorpusId": 215416146}` (`CorpusId` is in the example but not in the list) |
| `authorId` | "Semantic Scholar’s unique ID for the author." | `"1741101"` (a string) |
| author `externalIds` | "An object that contains the ORCID/DBLP IDs for the author, if known." | `{"DBLP": [123]}` |

The `author_id` path parameter has no description in the document.

## What the documentation does not state (do not infer)

- No regular expression, length or character set for `<sha>`, `paperId` or `authorId`. All examples of the paper ID are 40 lower-case hexadecimal characters, and all examples of the author ID are strings of decimal digits. Those are observations about examples, not documented rules.
- Whether the prefixes (`CorpusId:`, `DOI:`, ...) are case-sensitive, and whether leading zeros, signs or whitespace are accepted.
- Whether a `CorpusId` and a `<sha>` of the same paper are permanent, and whether either can be reassigned or merged.
- The key used for an ORCID iD in author `externalIds`. It is named in the description but absent from the example.
- The list of sites accepted by `URL:<url>`, which was not read.

## Observations relevant to ScholarChain (not decisions)

- Several prefixed forms carry identifiers in namespaces that `core` already defines: `DOI:` (rule `doi`), `ARXIV:` (rule `arxiv`), and paper `externalIds.DBLP`, whose example `conf/acl/LoWNKW20` has the form of a DBLP record key (rule `dblp`). The DOI in the `externalIds` example is upper-case (`10.18653/V1/2020.ACL-MAIN.447`), and `core`'s `normalizeDoi` lower-cases it.
- `MAG:`, `ACL:`, `PMID:`, `PMCID:` and `URL:` are not `core` namespaces today (shared contract S2). Under P4-3 they are preserved and reported as unsupported, never dropped.
- A Semantic Scholar-native ID can appear in three documented forms: `<sha>` (40 hex in the examples), `CorpusId:<digits>` (in a lookup), and the bare number in `corpusId` or `externalIds.CorpusId`. Any `core` namespace must say which form it stores. That decision is domain-engineer's, under human sign-off. CONTRACTS.md §2.1 currently rejects every `SEMANTIC_SCHOLAR` value.

## Use in the Phase 4 fixtures

The synthetic fixtures (`phase4-fixtures.md`) use only the documented shapes, `CorpusId:<digits>` and a 40-character hexadecimal string, with invented values (`CorpusId:9999999990NN`, `ffff…`). They appear only where real sources can carry foreign identifiers (Crossref `alternative-id`, ORCID `external-id-type` `other-id`) or in a synthetic-only OpenAlex `ids` key, so that unsupported-identifier handling can be tested. The values are not real Semantic Scholar identifiers and must never be resolved.
