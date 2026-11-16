# DBLP XML: raw schema note

Source key `dblp`, `SourceType` `DBLP` (shared contract S1). Manifest entry: `datasets/dataset-manifest.yaml` → `datasets.dblp`. Facts (license, snapshot, size, checksum) and their verification status are recorded only in the manifest.

## Record structure

The dump is one XML document: `<?xml version="1.0" encoding="ISO-8859-1"?>`, `<!DOCTYPE dblp SYSTEM "dblp.dtd">`, then a `<dblp>` root whose children are records. Record elements: `article`, `inproceedings`, `proceedings`, `book`, `incollection`, `phdthesis`, `mastersthesis`, `www` (person and home-page records), `data`. Records do not nest.

| Raw field | Cardinality | Notes |
|---|---|---|
| `@key` | 1 | Record key, `/`-separated (for example `reference/vision/ShenGCB14`). |
| `@mdate` | 1 | Last modification date, `YYYY-MM-DD`. |
| `@publtype` | 0..1 | For example `encyclopedia` (all head-of-dump samples) or `informal`. |
| `author` | 0..n, ordered | Author mention text. Order is the author sequence. `dblp.dtd` (own date 2023-05-10) declares five optional attributes: `@aux`, `@bibtex`, `@orcid`, `@label` and `@type`, and no `@pid` (manifest `format.bulk_author_attributes`). |
| `editor` | 0..n | Proceedings and books. |
| `title` | 0..1 | Can contain inline markup (`<i>`, `<sub>`, `<sup>`). Read with all inner text. Usually ends with `.`. |
| `year` | 0..1 | Four digits. |
| `journal` / `booktitle` | 0..1 | Venue. |
| `ee` | 0..n | Electronic-edition links. DOIs appear only here, as `https://doi.org/10....`. |
| `url` | 0..1 | DBLP-internal table-of-contents path (`db/...`), or a home page in `www` records. |
| `crossref` | 0..1 | Key of the parent proceedings record. This is not the Crossref service. |

## Linkage keys and identifiers (shared contract S2)

The raw samples keep every identifier as published. Core stores the normalized form, defined once in `modules/core/CONTRACTS.md` §2 (shared contract amendment A2). This note names the rule; it does not redefine it.

| Namespace | Raw field (as published) | Stored form in core (CONTRACTS.md §2) |
|---|---|---|
| `dblp` | `@key` of any record | the record key as published (no URL prefix, case preserved): `ExternalIds.normalizeDblpKey` |
| `dblp-pid` | `@key` of a `www` person record under `homepages/`, minus the `homepages/` prefix (for example `zz/9000001` in the synthetic sample) | the PID as published: `ExternalIds.normalizeDblpPid` |
| `doi` | text of `ee` elements that are a DOI URL: one of `https://doi.org/`, `http://doi.org/`, `https://dx.doi.org/`, `http://dx.doi.org/` (case-insensitive) followed by a DOI that core §2 accepts | the bare, lower-cased DOI: `ExternalIds.normalizeDoi` |
| `orcid` | `author/@orcid` (bare `0000-0000-0000-000X` form) | the bare hyphenated iD: `ExternalIds.normalizeOrcid` |

### Identifier read rules: carriers, whitespace, non-canonical forms (work order DS3, R13b M2)

`datasets/scripts/parsers.py` returns the core §2 normal form of each DOI and ORCID iD. A value is **non-canonical** in its namespace (the parsed record's `noncanonical` field, which Hadoop counts in counter group `ScholarChain.NonCanonicalId`, one counter per `<SOURCE>:<namespace>`, for example `DBLP:doi`) when it is valid but differs from its normal form beyond the carrier the source format defines (`is_canonical_in_carrier`, `DOI_URL_CARRIERS`).

| Field | Carrier (canonical as written) | Whitespace | Non-canonical when |
|---|---|---|---|
| `ee` text (namespace `doi`) | exactly one of `https://doi.org/`, `http://doi.org/`, `https://dx.doi.org/`, `http://dx.doi.org/` (lower-case) followed by the normal form | Java `String.strip` only (`java_strip`: the Java `Character.isWhitespace` set). U+00A0, U+2007, U+202F and U+0085 are not stripped, so an `ee` that carries them is not a DOI URL and yields no DOI, as core rejects such a DOI (§2.0) | surrounding whitespace was stripped, the carrier is not lower-case, or the DOI has an upper-case letter |
| `author/@orcid` (namespace `orcid`) | none: the bare hyphenated normal form | not stripped (attribute value as written) | the value differs from its normal form (a URL prefix, the compact form, a lower-case `x`) |

An `ee` that is not a DOI URL after stripping is a non-DOI electronic edition: it is kept in `ee` and yields no DOI; it is not malformed. Exceptions where a value core §2 accepts is malformed here: an `@orcid` with surrounding whitespace (core applies `String.strip`; the validator strips nothing from attributes), and values whose acceptance depends on Unicode NFC (the parsers apply none). Carrier prefixes are matched case-insensitively as Java `regionMatches(true, …)` does (U+0131 and U+0130 also match `i`, U+017F matches `s`).

Core's functions are in `modules/core/src/main/scala/scholarchain/core/ids/Namespaces.scala` (domain-engineer). Bibliographic linkage fields: title (all inner text), ordered `author` texts, `year`, venue (`journal` or `booktitle`).

### Where a DBLP person PID comes from (review 01 L9; scoped to the bulk XML)

Scope: everything in this section is about the **bulk XML dump** (`dblp.xml` / `dblp.xml.gz`, validated by `dblp.dtd`), the only DBLP format Phase 3 supports. It is not a statement about every DBLP XML format.

- **In the bulk XML, a publication mention carries no PID.** `dblp.dtd`, which states "Date of this DTD file: May 10, 2023", declares the `author` attributes `aux`, `bibtex`, `orcid`, `label` and `type`, all optional, and no `pid` (human-inspected 2026-11-06, worksheet row 7; agent evidence `evidence/dblp/dtd-author-attributes.json`, 2026-11-06). An `author` element inside `article`, `inproceedings` and the other publication records therefore holds the name string (plus `@orcid` where DBLP has one), and nothing in a bulk publication record names the person's PID. `datasets/scripts/parsers.py` never reads an `author/@pid`, so an undeclared `pid` attribute in bulk input is never emitted as a PID (test `test_bulk_author_pid_is_never_emitted_as_a_pid`).
- **In the bulk XML, a PID is read only from a person record's key.** Person records here are `www` records whose `@key` starts with `homepages/`; the PID is the rest of the key (`www/@key` is required by the DTD). The DTD also declares a separate `person` element with a required `key` (human-inspected 2026-11-06, worksheet row 7; agent evidence `evidence/dblp/dtd-person-key.json`). Whether the bulk dump contains `person` elements is not verified in Phase 3; `parsers.py` does not parse them and reports one as unparsed content, never as a PID (same test). Whether every `homepages/` record is a single person is also not verified (deferred item X2, `docs/agent-runs/phase-03/audit-report-05.md`). Their `author` element or elements give the DBLP name of the person, including any four-digit disambiguation suffix (for example `Irene Cheng 0001`).
- **Out of scope: the person-page export.** `https://dblp.org/pid/<pid>.xml` (for example `https://dblp.org/pid/00/1.xml`) is a different format: it carries `author/@pid`, also inside its publication records, and a `person` element keyed `homepages/<pid>` (human-inspected 2026-11-06, worksheet rows 8 and 10; agent verification unavailable: the page answered HTTP 202 with a bot challenge on 2026-11-06). Phase 3 does not parse it. An explicit `author/@pid` in that format would be source-supplied PID evidence; supporting it needs a contract amendment (CONTRACTS.md, domain-engineer).
- **Name-string equality is candidate name evidence, not an identity link.** In the bulk XML, the only connection between a publication mention and a person record is that the mention's `author` text equals a name on that person record, character for character after entity decoding, suffix included. That equality is candidate name evidence. It is not PID evidence, and on its own it does not establish that the mention and the person record are the same person. `Irene Cheng` and `Irene Cheng 0001` are different strings and must never be treated as equal; suffixes are never stripped and alternate names are never treated as equivalent. Whether a person record lists more than one name (aliases) is not verified on real data in Phase 3: the head of the dump has no person records, so the only person records here are synthetic.
- **Who decides that a mention belongs to a person, and on what evidence,** is a stable-ID and entity-resolution decision (CONTRACTS.md §3.6 and §10; entity-resolution-engineer and the human), not a dataset rule. This note only records what the raw data offers. An `@orcid` on a mention is a separate, direct identifier.

## Nullability and known quirks

- **Homonym suffixes.** DBLP disambiguates people with the same name by a four-digit suffix: `Gaurav Srivastava 0004`, `Irene Cheng 0001` (real sample). The suffix is part of the DBLP name and is absent from other sources. A matching name is never identity evidence on its own.
- **Character entities.** Text uses named entities declared in `dblp.dtd` (the real sample contains `&ouml;`, `&eacute;`, `&uuml;` and others). A parser without the DTD fails on them. `datasets/scripts/parsers.py` maps HTML/ISO-8859-1 entity names to numeric references and reports any undefined entity as a malformed record.
- **Encoding.** The dump declares ISO-8859-1. Samples keep the original bytes and declaration.
- **Records without authors.** 21 of the first 40 records have no `author` (encyclopedia entries).
- **Several or no DOIs.** `ee` can be absent, can link to non-DOI resources, or can repeat.
- **Head of dump.** The samples come from the first 64 KiB of the gzip stream. They are 2014 encyclopedia chapters and not representative of the corpus.
- **Truncated prefix.** The last record in a byte-range prefix is incomplete. `fetch_sample.py` reports it and drops it. A parser reports every other unparsed fragment as a problem.

## Mapping to the Provenance minimum (shared contract S4)

| Provenance field | Taken from |
|---|---|
| `sourceType` | constant `DBLP` |
| `snapshot` | the S3a label: the ISO date of the pinned monthly release (candidate `2026-11-01`, from DOI 10.4230/dblp.xml.2026-11-01; not pinned in Phase 3). The two real samples come from the rolling dump and carry the label `rolling-2026-11-05` (manifest `snapshot_labels`, sidecar `snapshot.label`); their sidecars also record the ETag, Last-Modified and publisher MD5 of the version read. |
| `sourceRecordIds` | raw field `@key` of each input record, stored as published (`SourceRecordIds.normalize` for `DBLP`, rule `dblp`; CONTRACTS.md §2.1, amendment A2, which rejects URL forms rather than stripping them) |
| `runId` | assigned by the producing run (hadoop module); not in the raw data |
| `schemaVersion` | the record's schema version as defined by core; the raw DTD identity is recorded in manifest `schema_version` |

## Samples

- `samples/dblp/dblp-head.real.xml` (real, CC0): the first 40 records in dump order.
- `samples/dblp/dblp-head-multi-author-doi.real.xml` (real, CC0): the first 25 records with at least 2 authors and a DOI. Its first five DOIs are also in the Crossref and OpenAlex samples.
- `samples/dblp/dblp-persons.synthetic.xml` (synthetic): person records with homonym suffixes and one publication that links to the synthetic ORCID records.
- `samples/dblp/malformed/dblp.synthetic.malformed.xml`: five invalid records, each of which must be reported.
- `samples/dblp/phase4/` (synthetic, Phase 4): four adversarial fixtures (all record types and edge cases, a 1,000-author team, a common-name cluster, a record-boundary stress file) and a malformed fixture with eleven cases. Generated by `scripts/make_phase4_fixtures.py`; contents and exact expected counts in `phase4-fixtures.md`. Synthetic coverage, not real-data validation.
