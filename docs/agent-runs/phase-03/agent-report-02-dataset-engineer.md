# Dispatch 02 report: dataset-engineer (as returned, condensed; verified in `verification-integrated-01.md`)

STATUS: COMPLETE
OWNER: dataset-engineer
WORK ORDER: Phase 3 dispatch 02. Create datasets/dataset-manifest.yaml for DBLP, OpenAlex, ORCID and Crossref (others listed as selected: false), bounded idempotent scripts, legal small samples (ORCID synthetic), malformed fixtures, schema notes and network-free validation tests; run the validator, the tests and sbt -batch check once.
FILES CREATED: datasets/dataset-manifest.yaml; datasets/scripts/{dslib,parsers,fetch_sample,make_synthetic_samples,validate_manifest}.py; datasets/schemas/{dblp,openalex,crossref,orcid}.md; datasets/tests/{support,test_manifest,test_fetch,test_samples}.py; samples: dblp/dblp-head.real.xml, dblp/dblp-head-multi-author-doi.real.xml, dblp/dblp-persons.synthetic.xml, dblp/malformed/dblp.synthetic.malformed.xml, crossref/crossref-works.real.jsonl, crossref/malformed/crossref-works.synthetic.malformed.jsonl, openalex/openalex-works.real.jsonl, openalex/malformed/openalex-works.synthetic.malformed.jsonl, orcid/orcid-synthetic.provenance.json, orcid/synthetic/{015,023,031,04X}/0000-0000-0001-{0015,0023,0031,004X}-summary.synthetic.xml, orcid/malformed/orcid-records.synthetic.malformed.xml, each with a `.provenance.json` sidecar where listed.
FILES MODIFIED: none
COMMANDS RUN:
1. `python3 -B datasets/scripts/fetch_sample.py dblp --select all --max-records 40 --out datasets/samples/dblp/dblp-head.real.xml --retrieval-date 2026-11-05`: exit 0.
2. `... dblp --select multi-author-doi --max-records 25 --out datasets/samples/dblp/dblp-head-multi-author-doi.real.xml ...`: exit 0.
3. Rerun of 1: exit 0, "up to date (checksum matches, no network)".
4. `... crossref --dois-from-dblp datasets/samples/dblp/dblp-head-multi-author-doi.real.xml --max-records 5 ...`: exit 0. A `--force` rerun after adding message-version capture: exit 0, SHA-256 unchanged.
5. `... openalex --dois-from-dblp ... --max-records 5 ...`: exit 0.
6. `python3 -B datasets/scripts/make_synthetic_samples.py`: exit 0. Rerun: all 15 files "unchanged".
7. `python3 -B datasets/scripts/validate_manifest.py`: exit 0.
8. `python3 -B -m unittest discover -s datasets/tests -v`: exit 0.
9. `sbt -batch check`: exit 0 on the first attempt, no lock contention.
TEST RESULTS: unittest "Ran 100 tests in 5.838s / OK" (network-free: urlopen is patched to fail, and a stub fetcher serves responses). `sbt -batch check`: Passed: Total 114 (core only); `markTestRun: wrote .claude/.last-test-run (inputs-sha256=8e0a2ddb28b86e6f91c8588fce4814f26817b3ab12b19282bb9b101bab88d77c over 109 relevant files)`.
VALIDATION RESULTS: the validator passes and its rejection tests cover a missing field, a bad status, an unresolved fact with a value, a verified fact without evidence, a pending fact without a plan, a literal bucket, a prefix that does not match the template, an http URL, a checksum mismatch, an unknown source key, an unselected S1 key, a wrong source_type, an unknown namespace, a missing or unlisted sample, a missing synthetic label, a malformed record in a valid sample, the per-file limit, a real sample without a verified license, a wrong malformed-problem count, a missing manifest_version, missing PyYAML (exit 2), a missing manifest and invalid YAML. Largest file 49,745 B; largest source openalex at 54,441 B. DOIs 10.1007/978-0-387-31439-6_{283,456,655,776,793} appear in DBLP, Crossref and OpenAlex (multi-author, 2-5 authors; OpenAlex gives 10 ORCIDs for 16 authors). Malformed fixtures: 5 bad records per source, each reported individually.
ASSUMPTIONS: the 100 MB cap is decimal; the Crossref and OpenAlex single-work APIs send no Content-Length, so a client-side cap (256 KiB default, 1 MiB hard maximum; refused, not truncated) is the P9 size determination; S2ORC and Papers with Code use `source_key: null` under candidates; the approval convention is a file under docs/agent-runs/ naming the exact URL with the word APPROVED; Crossref `abstract` and `reference` and OpenAlex `abstract_inverted_index` are dropped from samples (recorded per record); license `checked_on` dates are 2026-11-05.
RISKS: dataset tests are not part of `sbt check`; `__pycache__` is not gitignored (run with -B); the DBLP samples are the head of the dump (2014 encyclopedia chapters, not representative), and record pages and the search API return a bot challenge (HTTP 202), which was not bypassed; the synthetic ORCID XML was not validated against the XSD, and whether the synthetic iD block is outside ORCID's issuing ranges is unverified (403); the DBLP MD5 matches only the rolling file version; the DROPS page dates are inconsistent; one unplanned bounded range GET of the DBLP README (3,601 B) happened before its size was read; `full` mode was tested only against a stub.
MANUAL ACTION REQUIRED: pin snapshots and approve retrievals over 100 MB (DBLP 1,116,572,505 B); choose the Crossref route (torrent, Requester Pays at about 18 USD, or bounded API); decide whether abstracts may be committed; decide a git-ignored staging area for approved full retrievals (human and build-engineer), whether to ignore `__pycache__`, and whether to wire the dataset tests into `sbt check`.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer manifest review (no invented license, identifier or source); orchestrator rerun under §8.2.

## Per-source status (as reported)

| Source | License | Snapshot | Size | Checksum | Sample |
|---|---|---|---|---|---|
| dblp | CC0 1.0, ODC-BY 1.0 secondary (verified, dblp.org/xml/README.txt) | null, unresolved (latest release seen: DOI 10.4230/dblp.xml.2026-11-01, verified) | 1,116,572,505 B expected (HEAD, verified); observed unresolved | MD5 d60b6398…e51 of the rolling file (verified); SHA-256 pending | real (2) + synthetic persons + malformed |
| openalex | CC0 1.0 (verified, bucket LICENSE.txt) | null, unresolved (latest release 2026-10-14, verified) | works 675,298,563,638 B in the 2026-10-14 manifest (verified) | none published (pending) | real + malformed |
| orcid | CC0 1.0 (verified, annual-data-files page) | null, unresolved ("ORCID Public Data File 2026" listed) | unresolved (figshare 403) | unresolved | synthetic (4) + malformed |
| crossref | metadata treated as facts; abstracts keep their own license (verified) | null, unresolved (2026 file announced 2026-03-17) | "208 GB" compressed (publisher statement, verified) | none published (pending) | real + malformed |

## External requests (as reported)

curl HEAD and small GETs to dblp.org (dblp.xml.gz HEAD; .md5 46 B; README 3,601 B; dblp.dtd 13,134 B; one 65,536 B Range read), OpenAlex bucket files (LICENSE 7,047 B; RELEASE_NOTES 14,211 B; jsonl/manifest.json 671,964 B, the largest retrieval), 5 Crossref and 5 OpenAlex single-work API GETs (about 4-15 KB each), plus failed requests (DBLP record pages 202, figshare 400 and 403, doi.org 404 for synthetic DOIs). WebFetch for documentation pages only. No email, account or key was sent.

## Unresolved questions (as reported)

1. Which DBLP monthly release to pin. 2. Staging area for approved full retrievals. 3. OpenAlex subset and part-file plan (works alone are 675 GB). 4. ORCID file sizes, checksums and release date; synthetic iD ranges. 5. Crossref route; anonymous API rate limits. 6. Whether abstracts may be committed. 7. `source_key: null` for S2ORC and Papers with Code. 8. Whether dataset tests run inside `sbt check`. 9. Integrated-run DBLP subset rule (100,000 or more works). 10. A more representative real DBLP sample.
