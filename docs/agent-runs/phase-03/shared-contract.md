# Phase 3 shared contract interface (orchestrator, 2026-11-05)

This is the minimal interface that dataset-engineer (`datasets/**`) and domain-engineer (`modules/core/**`) both build against. Neither agent edits the other's files. If either one needs a change to this interface, it returns BLOCKED-ON to the orchestrator, which amends this file and informs the other.

## S1. Source keys

| Manifest key (`datasets/dataset-manifest.yaml`) | `SourceType` wire value (core) | Selected in Phase 3 |
|---|---|---|
| `dblp` | `DBLP` | yes (mandatory seed) |
| `openalex` | `OPENALEX` | yes |
| `orcid` | `ORCID` | yes |
| `crossref` | `CROSSREF` | yes |
| `semantic_scholar` | `SEMANTIC_SCHOLAR` | no (enum value only) |
| `arxiv` | `ARXIV` | no (enum value only) |
| `opencitations` | `OPENCITATIONS` | no (enum value only) |

Core may define further `SourceType` values (for example a value for ScholarChain-derived records). The manifest must not use a key outside this table without amending it.

## S2. External identifier namespaces (used in stable IDs and linkage keys)

| Namespace | Example of the source ID form (syntax only, not a real record) | Authority |
|---|---|---|
| `dblp` | DBLP record key, for example `conf/abc/Name24` (path segments separated by `/`) | DBLP |
| `dblp-pid` | DBLP person PID, for example `00/0000` | DBLP |
| `doi` | DOI starting with `10.`, compared case-insensitively | DOI registration agencies (Crossref and others) |
| `openalex` | OpenAlex ID such as `W…`, `A…`, `I…`, `S…`, `T…` followed by digits | OpenAlex |
| `orcid` | `0000-0000-0000-000X` form, with an ISO 7064 MOD 11-2 check digit | ORCID |
| `arxiv` | arXiv identifier | arXiv |

Domain-engineer defines the exact normalization of each namespace's source ID in core (for example lower-casing DOIs, stripping URL prefixes such as `https://doi.org/` and `https://orcid.org/`). Dataset-engineer's schema notes name the raw field that carries each identifier, and they cite core's normalization rather than redefine it.

## S3. Snapshot and S3 prefix convention

- `snapshot` is a string that identifies the publisher's release: an ISO date `YYYY-MM-DD` when the publisher dates its releases, otherwise the publisher's release name. A snapshot that has not been retrieved is recorded as unresolved, never guessed.
- Raw prefix template: `s3://{raw_bucket}/raw/{source_key}/snapshot={snapshot}/`. `{raw_bucket}` is a configuration value and is never hardcoded (core config key `scholarchain.storage.raw-bucket`, environment override documented by domain-engineer). The manifest records the template with the placeholder, not a bucket name.
- Curated and derived zones follow the same pattern with `curated` and `derived` in place of `raw`. They are named here so that both sides agree; no Phase 3 code writes to S3.

### S3a. Snapshot labels (amendment A1, 2026-11-05, after review 01 M2 and M3; proposed, for human decision)

- A snapshot label matches `^[A-Za-z0-9][A-Za-z0-9._-]*$`. **No `:`**, so a label is safe as an S3 key segment and a Hadoop or Spark partition value without escaping. Spaces and `/` are not allowed. `unresolved` is not a label.
- Mapping from publisher releases to labels (dataset-engineer records the mapping per dataset in the manifest, with the publisher's own release name beside it):
  - a dated release: the ISO date, for example `2026-10-14`;
  - a named release without a date: a lower-case slug of the name, for example `orcid-public-data-file-2026`;
  - a rolling file without a release identity (for example the DBLP rolling `dblp.xml.gz`): `rolling-<retrieval date>`, for example `rolling-2026-11-05`;
  - single-record API retrievals: `api-<retrieval date>`, for example `api-2026-11-05`.
- Every committed real sample records the label of what it was taken from, so a valid `Provenance` can be built for it.
- Derived records (produced by a ScholarChain run): the snapshot label is `run-<uuid>`, where `<uuid>` is the UUID of the run ID (`run1:<uuid>`). It is not the run ID itself, which contains `:`.

## S4. Provenance minimum (every record)

Every domain record either is, or carries, a `Provenance` with at least:

- `sourceType` (an S1 value)
- `snapshot` (S3)
- `sourceRecordIds` (non-empty: the IDs of the input records in their source namespace)
- `runId` (the run that produced the record)
- `schemaVersion` (the record's schema version)

Domain-engineer may add fields (for example a derived-from list or a policy version).

**Amendment A2 (2026-11-05, after review 01 M1): normalized source record IDs.** Every `sourceRecordId` and every `sourceRecordIds` entry is stored in one normalized form per source, defined once in core (CONTRACTS.md §2). The forms are: DBLP the record key as published (no URL prefix); OpenAlex the bare ID (`W…`, `A…`, …, without `https://openalex.org/`); Crossref the DOI normalized by core's DOI rule (no `https://doi.org/` prefix, case-folded as core specifies); ORCID the bare iD (`0000-0000-0000-000X`, no URL prefix). Core rejects a non-normalized form in validation, and the stable-ID functions normalize or reject before hashing. Dataset schema notes name the raw field and cite core's normalizer; the raw samples themselves stay as published. Dataset samples must contain, for each sample record, the raw field from which `sourceRecordIds` would be taken, and the manifest records each sample's snapshot and retrieval date.

## S5. Samples

- Location: `datasets/samples/<source_key>/`.
- Each sample states whether it is `real` (retrieved from the publisher, with URL, retrieval date, license and SHA-256) or `synthetic` (with `synthetic` in the file name and a header or sidecar record that says so).
- Samples must be small: at most 256 KiB per file and 1 MiB per source.
