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
| `doi` | `DOI` (bare form, case as deposited, for example `10.1007/978-0-387-31439-6_283`) | the DOI normalized by `ExternalIds.normalizeDoi`: exactly one leading prefix of the five in core §2 (`https://doi.org/`, `http://doi.org/`, `https://dx.doi.org/`, `http://dx.doi.org/`, `doi:`; case-insensitive) stripped, then lower-cased with `Locale.ROOT` |
| `orcid` | `author[].ORCID` (URL form `…orcid.org/<iD>`; no sample record carries one, so the scheme used in practice is unverified), trusted more when `authenticated-orcid` is true | the bare hyphenated iD: `ExternalIds.normalizeOrcid` |

The DOI syntax check in `datasets/scripts/parsers.py` (`doi_syntax_ok`) uses core's pattern, including the sub-registrant form `10.1000.10/x`; the parser first applies the core §2 `doi` rule (`normalize_doi`: one leading prefix stripped, then lower-cased) and returns the normal form, listing `doi` in the record's `noncanonical` field when the raw value differs (work order DS2). Each `author[].ORCID` is checked with the core §2 `orcid` rule (`normalize_orcid`) and returned as the bare hyphenated iD; an invalid one makes the record malformed.

### Identifier read rules: carriers, whitespace, non-canonical forms (work order DS3, R13b M2)

A value is **non-canonical** in its namespace (the parsed record's `noncanonical` field, which Hadoop counts in counter group `ScholarChain.NonCanonicalId`, one counter per `<SOURCE>:<namespace>`, for example `CROSSREF:doi`) when it is valid under core §2 but differs from its normal form beyond the carrier the source format defines. Implemented in `datasets/scripts/parsers.py` (`is_canonical_in_carrier`, `DOI_URL_CARRIERS`, `ORCID_URL_CARRIERS`).

| Field | Carrier (canonical as written) | Whitespace | Non-canonical when |
|---|---|---|---|
| `DOI` (namespace `doi`) | none: the bare normal form | not stripped (JSON string) | the value differs from its normal form (any prefix, any upper-case letter) |
| `author[].ORCID` (namespace `orcid`) | exactly `https://orcid.org/` or `http://orcid.org/` (lower-case) followed by the hyphenated iD | not stripped (JSON string) | the value is not one carrier followed by exactly the normal form (for example `HTTPS://ORCID.ORG/…`, `orcid.org/…`, a bare iD, the compact form, a lower-case `x`) |

Exceptions where a value core §2 accepts is malformed here: surrounding whitespace in either field (core applies `String.strip`; the dataset validator strips nothing from JSON strings, so any surrounding whitespace, including the non-breaking spaces of §2.0, makes the record malformed), and values whose acceptance depends on Unicode NFC (the parsers apply none). Prefixes are matched case-insensitively exactly as Java `regionMatches(true, …)` does, which also accepts U+0131 and U+0130 for `i` and U+017F for `s`.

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
| `sourceRecordIds` | raw field `DOI` of each work; stored as the normalized DOI (`SourceRecordIds.normalize` for `CROSSREF`, rule `doi`: lower-cased, no URL prefix; CONTRACTS.md §2.1, amendment A2). The sidecar `record_ids` list the raw values as deposited (case kept); `validate_manifest.py` (`sidecar_record_ids_agree`) compares them with the parsed records after applying the same `doi` rule to both sides, so an upper-case DOI in a real sample validates (work order DS3, R13b M3). |
| `runId` | assigned by the producing run |
| `schemaVersion` | as defined by core. The raw API reports `message-version` (manifest `schema_version`). |

## Samples

- `samples/crossref/crossref-works.real.jsonl` (real; metadata treated as facts): five works that share their DOIs with the DBLP and OpenAlex samples.
- `samples/crossref/malformed/crossref-works.synthetic.malformed.jsonl`: five invalid records. The prefixed-DOI case is `doi:11.5555/…`: core §2 strips one leading `doi:` (D1 item 5), so the defect is the body that fails the DOI pattern, not the prefix.
- `samples/crossref/phase4/` (synthetic, Phase 4): seven works (shared and conflicting DOIs, affiliations, subjects, synthetic JATS abstracts, a Semantic Scholar-style `alternative-id`) and a malformed fixture with eight cases, the last a complete work whose only defect is an invalid author ORCID (R4-MINOR-4); see `phase4-fixtures.md`.
