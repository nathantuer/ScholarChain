# Review report 02: code-reviewer, Phase 3 dispatch 08 (as returned, condensed)

VERDICT: **BLOCKED-ON (human)**. No HIGH or MEDIUM findings. Every review 01 finding is FIXED or DEFERRED-TO-HUMAN. APPROVE is withheld only because README gate item 6 requires the reviewer to verify that nothing is invented, and the reviewer has no network access. The committed evidence makes the facts checkable and is internally consistent. Once the human records a spot-check, the reviewer's verdict on this change set is APPROVE, with the LOW and NIT items as follow-ups. Read-only; no commands run by the reviewer; relies on `verification-integrated-02.md`.

## Review 01 findings

H1 FIXED (`dslib.py:541-606`, `fetch_sample.py:450,590-596`, tests `test_fetch.py:445-532`; no live approval exists in docs/). M1 FIXED (`SourceRecordIds.scala:32-49`, `StableIds.scala:168-175,247-253`, `Validation.scala:208-212`; the schema notes cite core). M2 FIXED (the same regex on both sides, `StableIds.scala:468-476`, `dslib.py:90`; every manifest label matches; real samples are labelled and match their sidecars). M3 FIXED (`RunIds.scala:48-62`, `ConfigSuite.scala:277-311`). M4 FIXED (`PairConsolidation.scala:119-211`, `PairSuite.scala:145-248`). M5 FIXED, fails closed (staging DEFERRED-TO-HUMAN). M6 FIXED. M7 FIXED for every verified fact: the excerpts were checked in detail and support the values (DBLP license sentences, dump HEAD length/ETag/Last-Modified, MD5 46 B, DTD listing, the release DOI and title; OpenAlex works size, record count and date, with body size and hash matching; the API key rules; Crossref 208 GB, 180 million, the license table, message-version, with the API body hash matching the sample sidecar; ORCID CC0, the release link, the XSD). External truth DEFERRED-TO-HUMAN. L1-L9 FIXED (L7 and the minimization in L2 need human sign-off). L10 DEFERRED-TO-HUMAN (P6). N1-N6 FIXED (N6 documented).

## New findings

LOW:
- **NEW-L1 (dataset-engineer; human decision).** Any committed file under docs/agent-runs/** can act as a P9 approval (`dslib.py:508,528-538,569-577`). An orchestrator log that quotes a filled-in record, committed in bulk, becomes a live approval. Options: a dedicated approvals path, a whole-file exact format, or checking the commit author.
- **NEW-L2 (dataset-engineer).** The test-only parameters `repo_root`/`approvals_root` can be reached from `python3 -c "…main([...], repo_root=<nested repo>)"` with a nested git repository (`fetch_sample.py:590-607`; `dslib.py:568-569`). Fix: refuse a `repo_root` other than the real REPO_ROOT unless a test-only flag is set.
- **NEW-L3 (dataset-engineer).** The git queries honour replace refs and the global config (`dslib.py:250-267,588`). Hardening: `--no-replace-objects`, `--literal-pathspecs`, `-c core.attributesFile=/dev/null`.
- **NEW-L4 (dataset-engineer; human).** The staging check honours `.git/info/exclude` and global excludes (`dslib.py:277`), so it can pass without a repository `.gitignore` rule. Fix: check the repository's own `.gitignore` rules only, for example `-c core.excludesFile=/dev/null` and rejecting info/exclude matches.
- **NEW-L5 (dataset-engineer).** The first full-retrieval GET sends no validator (`fetch_sample.py:512-518`), so a same-size change between HEAD and GET records the wrong ETag. Fix: `If-Match: <validator>` on the first GET.
- **NEW-L6 (dataset-engineer).** Manifest prose with external observations that have no evidence record is not labelled "no evidence record", against the manifest's own convention (lines 14-16): the DROPS DC.Date and Publication Date 2026-09-14 (`:99-101`), the ORCID 2025 DOI and October schedule (`:543-545`), ORCID "eleven compressed files" (`:575`), and the OpenAlex author and part-file counts (`:410-411`).
- **NEW-L7 (domain-engineer).** `contracts/v1/work-record.json:48-53` shows a DBLP-ingest mention carrying a `dblp-pid`, which contradicts CONTRACTS.md:202-204 (only an entity-resolution link from a person record may add a PID).
- **NEW-L8 (test-engineer).** No test ties the two S3a regexes together (`StableIds.scala:468`, `dslib.py:90`), and nothing runs the committed sample labels and raw record IDs through core's `isSnapshotLabel` and `SourceRecordIds.normalize`.
- **NEW-L9 (dataset-engineer).** `--manifest` (`fetch_sample.py:586`, used at `:457`) can swap the `full_urls` allow-list for any https URL under 100 MB.

NIT:
- NEW-N1 (dataset-engineer): `DOI_RE` and `DOI_URL_RE` end in `$`, which matches before a trailing newline (`parsers.py:52-53`); use `re.fullmatch` or `\Z`.
- NEW-N2 (domain-engineer, dataset-engineer): the whitespace sets differ (Java `isWhitespace` plus U+00A0 in `Namespaces.scala:34`, versus Python `\s`, which also covers U+2007 and U+202F).
- NEW-N3 (domain-engineer): CONTRACTS.md:315 calls MatchDecision `sourceId` a "source record ID", but §3.5 and `Validation.scala:552` require a stable ID.
- NEW-N4 (dataset-engineer): the ORCID label basis says "figshare title" (manifest `:555-558`), but the title was taken from the URL path (the page answered 403).
- NEW-N5 (domain-engineer): the tpf1 vector hashes a work ID and the inf1 vector an ORCID iD (`stable_id_vectors.py:87-88`); kind-consistent inputs would read better.

Ownership is clean. No secrets, no bucket names.

## Gate (reviewer's assessment)

1 MET. 2 MET (orchestrator evidence). 3 MET (orchestrator evidence; outside `sbt check`). 4 MET (residuals NEW-L1 to L5). 5 MET. **6: checkable and internally consistent, not verified by the reviewer.** Human spot-check list: https://dblp.org/xml/README.txt (CC0 and ODC-BY sentences); https://drops.dagstuhl.de/entities/collection/10.4230/dblp.xml (November 2026 release DOI; 2026-09-14 date conflict); https://help.openalex.org/api/authentication/ (no-key and key rules, 10 requests per second); https://openalex.s3.amazonaws.com/data/jsonl/manifest.json (works byte and record counts); https://www.crossref.org/blog/2026-public-data-file-now-available/ (208 GB, nearly 180 million, 2026 March 17); https://info.orcid.org/what-is-orcid/services/annual-data-files/ (CC0); dblp.dtd (`author` has no PID attribute). Check the excerpt text, not the hashes, which change when a page changes.

## Human questions

1. Accept a human spot-check for gate 6, recorded under docs/agent-runs/phase-03/? 2. What counts as a P9 approval (NEW-L1)? 3. Staging location and who adds the ignore rule (M5, NEW-L4). 4. S3a label sign-off (DBLP `2026-11-01` vs the page's 2026-09-14; ORCID and Crossref slugs; `run-<uuid>`; which releases to pin). 5. Stable-ID sign-off, CONTRACTS.md §10 items 1-10. 6. P6 and PyYAML pinning. 7. Minimize the OpenAlex and Crossref samples? 8. Accept a 4 MiB client cap as P9-compliant for pages that declare no size? 9. Keep the synthetic ORCID iDs in the ISNI range?
