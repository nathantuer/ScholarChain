# Work order: dataset-engineer, Phase 3 dispatch 02

**Owner:** dataset-engineer. **Level:** L1, downloads capped at 100 MB per retrieval (P9). **Scope:** `datasets/**` only.

Read first: `CLAUDE.md`, `docs/agents.md`, README sections "Dataset portfolio", "Required dataset scope", "Dataset manifest" and "Entity linkage policy" (README lines 435-551), README Phase 3 (lines 1051-1105), the Phase 3 prompt (`docs/agent-runs/phase-03/prompt.md` §5 and §8), and **the shared contract `docs/agent-runs/phase-03/shared-contract.md`**, which you must follow. domain-engineer is building `modules/core/**` in parallel against the same shared contract. Do not edit any file outside `datasets/**`. If you need a change to the shared contract, return BLOCKED-ON orchestrator.

## Selected datasets

DBLP (mandatory seed) plus OpenAlex, ORCID and Crossref: the README's recommended minimum portfolio (README line 451), with Crossref chosen over Semantic Scholar. Semantic Scholar's datasets API needs an API key, which this project does not have. Record Semantic Scholar, arXiv, OpenCitations, S2ORC and Papers with Code in the manifest as `selected: false` candidates, with a one-line reason. Do not research them in depth.

## Deliverables

1. **`datasets/dataset-manifest.yaml`.** One entry per selected dataset, with every field from the README's "Dataset manifest" list: name and purpose; official source and documentation links; license or reuse terms; snapshot or retrieval date; retrieval command or script; file format and compression; expected and observed size; S3 raw prefix (shared contract S3 template, with the `{raw_bucket}` placeholder); SHA-256 checksum, ETag policy or equivalent integrity record; schema version; selected subset rule; incremental update strategy; linkage fields; personal data and privacy considerations; known omissions or quality limitations; validation commands; owning agent.
   - Add a manifest-level `manifest_version` and a per-entry status for each fact. Every license, snapshot, size and checksum value must be tagged `verified` (you read it from the publisher's page or the artifact on the date you record, with the URL), `pending_verification` (planned, not yet confirmed), or `unresolved` (could not be confirmed, with the reason). Never guess a value. An unknown value is `null` with status `unresolved`.
   - Full-corpus checksums: record a publisher-supplied checksum only if you actually read it (for example a published `.md5` file or a documented manifest). Otherwise record the integrity plan, such as "compute SHA-256 after retrieval; compare with S3 ETag policy", with status `pending_verification`.
2. **Bounded scripts under `datasets/scripts/`.** At least:
   - a manifest validator, which checks the schema of `dataset-manifest.yaml` (required fields, allowed status values, shared-contract source keys, the S3 prefix template contains `{raw_bucket}` and no literal bucket name, URLs are https, sample files listed in the manifest exist and their recorded SHA-256 matches);
   - a bounded retrieval or sample-generation script for each selected source, or one script with a per-source mode.
   - Every script: has `--help`; is idempotent (a rerun with the same inputs produces byte-identical outputs and does not re-download what it already has with a matching checksum); has explicit record and byte limits with safe defaults; never downloads a full corpus by default. A full or large retrieval must need an explicit flag **and** a size check that refuses above 100 MB unless an approval flag names a recorded human approval. Checks its inputs; reports malformed or missing records clearly and does not skip them silently; writes only under `datasets/`; produces deterministic output (stable ordering, no timestamps in sample content).
   - Language: Python 3 standard library, plus PyYAML for YAML parsing (available locally as PyYAML 6.0.2 in an Anaconda Python 3.13.5; it is not project-pinned). If PyYAML is missing, the validator must exit non-zero with a clear message. Do not use `pip install`. Shell is acceptable for thin wrappers.
   - Never put an email address, account or API key in a request. If a publisher's "polite pool" asks for an email, do not use it, and record that the scripts use the anonymous pool.
3. **Samples under `datasets/samples/<source_key>/`** (shared contract S5).
   - Real records only when the license permits redistribution and you verified that license. Retrieve them with small, size-checked requests, such as single-record API or record-page URLs. Record URL, retrieval date, license and SHA-256 for each real sample in the manifest or a sidecar.
   - ORCID: use **synthetic** records only, because ORCID records are personal profiles. Mark them `synthetic` in the file name and in the content or a sidecar.
   - Any other synthetic record must be clearly labeled the same way. Synthetic identifiers must not collide with real ones where avoidable; for ORCID, use iDs that are syntactically valid with a correct check digit, and state that they are synthetic.
   - Include a few deliberately malformed records, clearly marked as such, for the malformed-input tests. Keep these in a separate `invalid`/`malformed` file and never mix them into a valid sample.
   - Size limits: at most 256 KiB per file and 1 MiB per source.
   - Make the samples useful to the next phases: include at least one shared DOI across DBLP, Crossref and OpenAlex where the real data allows it, and multi-author works, so that linkage and coauthor-pair logic can be exercised later.
4. **Schema notes under `datasets/schemas/`.** One note per selected source: record structure; the raw field for each linkage key and identifier (shared contract S2; cite core's normalization instead of redefining it); nullability and known quirks (for example DBLP homonym disambiguation suffixes such as `0001`, HTML entities in DBLP XML, OpenAlex inverted-index abstracts, Crossref partial dates); and the mapping from raw fields to the shared-contract `Provenance` minimum (S4).
5. **Dataset validation tests**, runnable with one command such as `python3 -m unittest discover -s datasets/tests -v`. Cover at least: manifest validation passes on the real manifest; the validator rejects a broken manifest (missing field, bad status, literal bucket, http URL, checksum mismatch, unknown source key); bounded sample generation respects record and byte limits; idempotency (two runs, byte-identical output); malformed input is reported and not silently skipped; scripts refuse a large retrieval without the explicit flags. **Tests must not touch the network.** Use local fixtures or a stubbed fetcher.

## Network and size rules

- WebFetch is for documentation, license pages and listings. Before any `curl` retrieval, determine the size (`curl -sI` for `Content-Length`, or the publisher's listing). Each retrieval must be at most 100 MB; in practice samples should be kilobytes. Never retrieve a full dump.
- Record every external request you made (URL, purpose, size) in your report.

## Verification

- Run the validator against the real manifest and the full unittest suite. Paste exact outputs and exit codes, and the test counts.
- Then run `sbt -batch check` **once**, at the end. `datasets/**` is a §8.1-relevant path, so the test marker must be refreshed. Another agent (build-engineer, then domain-engineer) may be running sbt. If sbt fails because another sbt instance holds the server lock, wait and rerun once, and report it. Do not loop.
- The orchestrator reruns everything itself (`docs/agents.md` §8.2); your report is treated as unverified.

## Constraints

Do not stage, commit or push. No paid or authenticated APIs. No full-corpus downloads. Do not modify `modules/**`, the build, or any constitutional file.

## Report

Use the report contract (`docs/agents.md` §7). In addition, include a table with one row per selected source: license (status), snapshot (status), size (status), checksum (status), and sample type (real or synthetic). List every unresolved question.
