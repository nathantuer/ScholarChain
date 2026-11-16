# OpenAlex works: raw schema note

Source key `openalex`, `SourceType` `OPENALEX` (shared contract S1). Manifest entry: `datasets.openalex`. Facts and their verification status are recorded only in the manifest.

## Record structure

The snapshot is JSON Lines, one entity per line, gzip-compressed and partitioned as `data/jsonl/<entity>/updated_date=YYYY-MM-DD/part_NNNN.gz`. The API returns the same work object for `GET https://api.openalex.org/works/doi:{doi}`. The samples contain work objects as returned by the API on 2026-11-05, with `abstract_inverted_index` removed.

Fields used by ScholarChain (others are kept verbatim in the samples):

| Raw field | Type | Notes |
|---|---|---|
| `id` | string | `https://openalex.org/W<digits>` |
| `doi` | string or null | URL form `https://doi.org/10....` |
| `ids` | object | `openalex`, `doi`, sometimes `mag`, `pmid`, `pmcid` |
| `title`, `display_name` | string or null | |
| `publication_year`, `publication_date` | int, string | |
| `type` | string | for example `book-chapter` |
| `authorships[]` | ordered list | `author_position` (`first`, `middle`, `last`), `author.id` (`https://openalex.org/A...`), `author.display_name`, `author.orcid` (URL form or null), `raw_author_name`, `institutions[].id` (`https://openalex.org/I...`), `raw_affiliation_strings` |
| `primary_location.source` | object or null | venue (`https://openalex.org/S...`) |
| `topics[]`, `primary_topic` | | topic IDs `https://openalex.org/T...` |
| `updated_date`, `created_date` | string | per-record dates. The live API does not name a snapshot. |

## Linkage keys and identifiers (shared contract S2)

The raw samples keep every identifier as published (URL form). Core stores the normalized form, defined once in `modules/core/CONTRACTS.md` §2 (shared contract amendment A2). This note names the rule; it does not redefine it.

| Namespace | Raw field (as published) | Stored form in core (CONTRACTS.md §2) |
|---|---|---|
| `openalex` | `id` (work, `https://openalex.org/W…`), `authorships[].author.id` (`…/A…`), `authorships[].institutions[].id` (`…/I…`), `primary_location.source.id` (`…/S…`), `topics[].id` (`…/T…`) | the **bare ID** (`W…`, `A…`, `I…`, `S…`, `T…`): `ExternalIds.normalizeOpenAlex` strips `https://openalex.org/` and checks the entity letter |
| `doi` | `doi`, `ids.doi` (URL form `https://doi.org/10.…`) | the bare, lower-cased DOI: `ExternalIds.normalizeDoi` |
| `orcid` | `authorships[].author.orcid` (URL form); `authorships[].raw_orcid` when present (added under RELEASE 2026-04-29 per the release notes) | the bare hyphenated iD: `ExternalIds.normalizeOrcid` |

### Identifier read rules: carriers, whitespace, non-canonical forms (work order DS3, R13b M2)

`datasets/scripts/parsers.py` checks the work `doi` and each `authorships[].author.orcid` with the core §2 rules and returns the normal form. A value is **non-canonical** in its namespace (the parsed record's `noncanonical` field, which Hadoop counts in counter group `ScholarChain.NonCanonicalId`, one counter per `<SOURCE>:<namespace>`, for example `OPENALEX:doi`) when it is valid but differs from its normal form beyond the carrier the source format defines (`is_canonical_in_carrier`, `DOI_URL_CARRIERS`, `ORCID_URL_CARRIERS`).

| Field | Carrier (canonical as written) | Whitespace | Non-canonical when |
|---|---|---|---|
| `doi` (namespace `doi`) | exactly one of `https://doi.org/`, `http://doi.org/`, `https://dx.doi.org/`, `http://dx.doi.org/` (lower-case) followed by the normal form | not stripped (JSON string) | the carrier is not lower-case (for example `HTTPS://DOI.ORG/…`) or the DOI has an upper-case letter |
| `authorships[].author.orcid` (namespace `orcid`) | exactly `https://orcid.org/` or `http://orcid.org/` (lower-case) followed by the hyphenated iD | not stripped (JSON string) | the value is not one carrier followed by exactly the normal form (an upper-case carrier, `orcid.org/…`, a bare iD, the compact form, a lower-case `x`) |

Exceptions where a value core §2 accepts is malformed here: (1) a `doi` that is not a DOI URL, such as a bare `10.…` or `doi:10.…`, because the source format defines the field as a DOI URL (open point for the human, review R13b); (2) surrounding whitespace in either field (core applies `String.strip`; the validator strips nothing from JSON strings, so any surrounding whitespace, including the non-breaking spaces of §2.0, makes the record malformed); (3) values whose acceptance depends on Unicode NFC (the parsers apply none). Carrier prefixes are matched case-insensitively as Java `regionMatches(true, …)` does (U+0131 and U+0130 also match `i`, U+017F matches `s`). The OpenAlex `id` fields are checked as written (`https://openalex.org/W…`, `…/A…`).

Core's functions are in `modules/core/src/main/scala/scholarchain/core/ids/Namespaces.scala`. Bibliographic linkage fields: `title`, `publication_year`, the order of `authorships`, and the source (venue).

## Nullability and known quirks

- **Inverted-index abstracts.** `abstract_inverted_index` maps each word to its positions (`{"word": [0, 7], ...}`), not to text. To reconstruct the text, sort the words by position. ScholarChain samples remove the field: whether publishers' abstracts may be redistributed in a repository is a conservative call left open for human review.
- **Algorithmic authors.** `author.id` is an OpenAlex cluster. The release notes report splits of over-merged profiles and ORCID-collision merges, so an ID is a candidate, not identity evidence.
- **Personal data in the sample.** The sample is not minimized: its 16 authorships keep `raw_author_name`, 17 `raw_affiliation_strings` and 10 real ORCID iDs (manifest `datasets.openalex.privacy`).
- **Name variants.** Sample: DBLP `Kaleem Siddiqi`, OpenAlex `Kaleem Siddiqi A`; DBLP `Gaurav Srivastava 0004`, OpenAlex `Gaurav Kumar Srivastava`.
- **ORCID coverage differs from Crossref.** In the five sample works, OpenAlex has ORCIDs for 10 of 16 authors. Crossref has none.
- **Nulls.** `doi`, `author.orcid`, `primary_location.source` and `publication_date` can be null.
- **Keyless API limits.** Cursor paging past the first page needs a key, and keyless use is limited to 10 requests per second (manifest `datasets.openalex.api_access`, verified), so bulk retrieval uses the snapshot.

## Mapping to the Provenance minimum (shared contract S4)

| Provenance field | Taken from |
|---|---|
| `sourceType` | constant `OPENALEX` |
| `snapshot` | the S3a label: the ISO release date of the pinned snapshot (the `RELEASE YYYY-MM-DD` line, for example `2026-10-14`; not pinned in Phase 3). The API sample's label is `api-2026-11-05` (manifest `snapshot_labels`, sidecar `snapshot.label`). |
| `sourceRecordIds` | raw field `id` of each work (`https://openalex.org/W…`); stored as the **bare ID** `W…` (`SourceRecordIds.normalize` for `OPENALEX`, rule `openalex`; CONTRACTS.md §2.1, amendment A2), never the URL form. The sidecar `record_ids` list the raw values. |
| `runId` | assigned by the producing run |
| `schemaVersion` | as defined by core. OpenAlex publishes no schema version (manifest `schema_version` unresolved). |

## Samples

- `samples/openalex/openalex-works.real.jsonl` (real, CC0): five works, one per line, sorted by DOI. They share their DOIs with the DBLP and Crossref samples.
- `samples/openalex/malformed/openalex-works.synthetic.malformed.jsonl`: five invalid records.
- `samples/openalex/phase4/` (synthetic, Phase 4): seven works (shared and conflicting DOIs, institutions, topics, synthetic `abstract_inverted_index`, unsupported IDs) and a malformed fixture with seven cases, the last a complete work whose only defect is an invalid author ORCID (R4-MINOR-4); see `phase4-fixtures.md`.
