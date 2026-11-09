# Crossref works: raw schema note

Source key `crossref`, `SourceType` `CROSSREF` (shared contract S1). Manifest entry: `datasets.crossref`. Facts and their verification status are recorded only in the manifest.

## Record structure

`GET https://api.crossref.org/works/{doi}` returns an envelope `{"status": "ok", "message-type": "work", "message-version": "1.0.0", "message": {...}}`. Samples store only the `message` object, one per line, sorted by lower-cased DOI, with `abstract` and `reference` removed. The public data file is JSON Lines of work objects in the same shape. That shape was not verified against the file itself.

| Raw field | Type | Notes |
|---|---|---|
| `DOI` | string | bare form, for example `10.1007/978-0-387-31439-6_283` |
| `type` | string | for example `book-chapter`, `journal-article` |
| `title` | list of strings | usually one element |
| `author[]` | ordered list | `given`, `family`, `name` (organisations), `sequence` (`first` or `additional`), `ORCID` (URL form), `authenticated-orcid`, `affiliation[]` |
| `container-title` | list of strings | venue |
| `issued`, `published`, `published-print`, `published-online` | `{"date-parts": [[Y, M, D]]}` | partial dates |
| `ISBN`, `ISSN` | lists | |
| `indexed`, `deposited`, `created` | `{"date-time": ...}` | Crossref timestamps; the live API names no snapshot |
| `reference-count`, `is-referenced-by-count` | int | |

## Linkage keys and identifiers (shared contract S2)

The raw samples keep every identifier as deposited. Core stores the normalized form, defined once in `modules/core/CONTRACTS.md` §2 (shared contract amendment A2). This note names the rule; it does not redefine it.

| Namespace | Raw field (as published) | Stored form in core (CONTRACTS.md §2) |
|---|---|---|
| `doi` | `DOI` (bare form, case as deposited, for example `10.1007/978-0-387-31439-6_283`) | the DOI normalized by `ExternalIds.normalizeDoi`: any `https://doi.org/` or `doi:` prefix stripped and lower-cased with `Locale.ROOT` |
| `orcid` | `author[].ORCID` (URL form `…orcid.org/<iD>`; no sample record carries one, so the scheme used in practice is unverified), trusted more when `authenticated-orcid` is true | the bare hyphenated iD: `ExternalIds.normalizeOrcid` |

The DOI syntax check in `datasets/scripts/parsers.py` (`doi_syntax_ok`) uses core's pattern, including the sub-registrant form `10.1000.10/x`; it checks syntax only and does not normalize.

Core's functions are in `modules/core/src/main/scala/scholarchain/core/ids/Namespaces.scala`. Bibliographic linkage fields: `title[0]`, author sequence (`family`, `given`), `issued.date-parts[0][0]` (year), `container-title[0]`.

## Nullability and known quirks

- **Partial dates.** `date-parts` can hold `[[Y]]`, `[[Y, M]]` or `[[Y, M, D]]`. All five samples have only the year (`[[2014]]`). Prefer `issued` for the publication year.
- **Lists for scalars.** `title` and `container-title` are lists. They can be empty or missing.
- **Author completeness.** Authors, affiliations and ORCIDs are only as complete as the publisher's deposit. None of the five sample works has an author ORCID, and every `affiliation` list in them is empty. `author` can be missing entirely.
- **Personal data in the sample.** The sample is not minimized: it keeps the full message object except `abstract` and `reference`, including the given and family names of 16 authors (manifest `datasets.crossref.privacy`).
- **Abstracts.** These are JATS XML strings when present and may be under copyright, so samples remove them.
- **References.** The `reference` list is facts, but it is large. Samples remove it to stay small; `reference-count` stays.
- **`score`.** A relevance score from the API. It is not bibliographic data.

## Mapping to the Provenance minimum (shared contract S4)

| Provenance field | Taken from |
|---|---|
| `sourceType` | constant `CROSSREF` |
| `snapshot` | the S3a label: a slug of the public data file's name (`2026-public-data-file` for the 2026 file; not pinned in Phase 3). The API sample's label is `api-2026-11-05` (manifest `snapshot_labels`, sidecar `snapshot.label`); the sidecar also records the URL and `message-version`. |
| `sourceRecordIds` | raw field `DOI` of each work; stored as the normalized DOI (`SourceRecordIds.normalize` for `CROSSREF`, rule `doi`: lower-cased, no URL prefix; CONTRACTS.md §2.1, amendment A2). The sidecar `record_ids` list the raw values. |
| `runId` | assigned by the producing run |
| `schemaVersion` | as defined by core. The raw API reports `message-version` (manifest `schema_version`). |

## Samples

- `samples/crossref/crossref-works.real.jsonl` (real; metadata treated as facts): five works that share their DOIs with the DBLP and OpenAlex samples.
- `samples/crossref/malformed/crossref-works.synthetic.malformed.jsonl`: five invalid records.
- `samples/crossref/phase4/` (synthetic, Phase 4): seven works (shared and conflicting DOIs, affiliations, subjects, synthetic JATS abstracts, a Semantic Scholar-style `alternative-id`) and a malformed fixture with seven cases; see `phase4-fixtures.md`.
