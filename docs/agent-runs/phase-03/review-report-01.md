# Review report 01: code-reviewer, Phase 3 dispatch 04 (as returned)

VERDICT: **REQUEST-CHANGES** (one HIGH; gate item 6 not met). Read-only review; no commands run by the reviewer. The reviewer deliberately avoided writing the uppercase approval token next to the full DBLP dump URL (see H1).

## HIGH

- **H1 (dataset-engineer).** The P9 human-approval gate is bypassable and over-permissive. `fetch_sample.py:507` has a hidden, working `--approvals-root` option, passed through at `:431` to `dslib.check_size_policy`; `dslib.py:328` lets it replace `docs/agent-runs/`. `dslib.py:340,342` accept any file containing the URL as a substring and the approval word as a substring. Scenarios: (1) an agent writes an approval file under `datasets/` and points `--approvals-root` at it, and a 1,116,572,505-byte download proceeds with no human; (2) "NOT <token>: dblp.xml.gz.md5 …" passes, because it contains the token and the `.md5` URL contains the dump URL; (3) the orchestrator can write a passing record under `docs/agent-runs/**`; (4) one approval works forever (no date, size or single use). `test_fetch.py:369` uses `--approvals-root`; no test refuses the bypass. Fix: drop the CLI option and inject the root only in tests; require a structured record with an exact-match parse; ask the human what counts as an approval.

## MEDIUM

- **M1 (domain-engineer; schema follow-up dataset-engineer).** Source-record-ID inputs to stable IDs are not normalized: `StableIds.scala:237-245` (am1) and `:164-171` (wf1, vnf1, inf1, tpf1) hash the raw `sourceRecordId`. `schemas/openalex.md:49` maps `sourceRecordIds` to the URL-form `id` (`parsers.py:451`), while core samples use bare IDs (`Samples.scala:215`). The same mention gets different am1 IDs for `https://openalex.org/W…` and `W…`; Crossref DOIs in mixed case likewise; `PairConsolidation.mergeProvenance` unions both forms.
- **M2 (dataset-engineer, domain-engineer; shared contract).** Snapshot labels disagree. Core requires `^[A-Za-z0-9][A-Za-z0-9._:-]*$` and rejects `unresolved` (`StableIds.scala:425-429`, CONTRACTS.md:258-260), and says dataset-engineer maps release names, but no mapping exists. `schemas/orcid.md:44` ("ORCID Public Data File 2026") and `crossref.md:44` fail the pattern. Every real sample has `snapshot: null` (`dataset-manifest.yaml:208-214,401-404,696-699`), so no valid Provenance can be built for committed real samples.
- **M3 (domain-engineer; human sign-off item 5).** Derived records use `snapshot = runId` (`run1:<uuid>`; `Validation.scala:205-209`, CONTRACTS.md:248-249), and `ScholarChainConfig.scala:33-34` renders `snapshot=$snapshot`, giving a `:` in S3 and Hadoop path segments. From the reviewer's memory, not verified: Spark escapes `:` as `%3A`, and Hadoop `Path` mishandles colons in relative elements.
- **M4 (domain-engineer).** `PairConsolidation.scala:78` groups by raw `(researcherA, researcherB)` without `Pairs.check`; `:101-140` (`toEdge`) does not check that the years lie inside the window. A (B, A) candidate or a self-pair forms a separate group, and two edges with one ce1 ID can result; an out-of-window candidate gives `Right(edge)` that later fails validation. PairSuite does not test non-canonical or self-pair input to `consolidate`.
- **M5 (dataset-engineer, build-engineer; human).** Full retrievals land in an untracked, un-ignored `datasets/raw/` (`dataset-manifest.yaml:91`; `dslib.py:86-99`), while `.gitignore:2,20` records the decision never to ignore `datasets/` paths and §8.1 hashes every `datasets/**` file. A 1.1 GB file would be hashed on every check and could be committed by accident.
- **M6 (dataset-engineer).** Resume without a remote-change check: `dslib.py:296-302` sends `Range: bytes=N-` without `If-Range` or an ETag check; `fetch_sample.py:443-451` resumes any `.part`. The rolling DBLP file changes daily; without `--expected-md5` (optional, `:460`), a spliced file is accepted and its SHA-256 recorded.
- **M7 (dataset-engineer; human).** "Verified" facts cite only a live URL and `checked_on: 2026-11-05`; no evidence copy or hash is kept except LICENSE.txt and manifest.json (`dataset-manifest.yaml:270-271,316`). The reviewer could not verify any external fact, so gate item 6 is not met.

## LOW

- **L1 (dataset-engineer).** `parsers.py:46` DOI regex `^10\.\d{4,9}/\S+$` is stricter than core (`Namespaces.scala:36` accepts `10.1000.10/x`, tested at `StableIdSuite.scala:259`).
- **L2 (dataset-engineer).** The privacy text (`dataset-manifest.yaml:365-369,663-666`) says only linkage fields are kept, but the real OpenAlex and Crossref samples keep everything except abstracts and references (`schemas/openalex.md:11`), including raw affiliation strings and 10 real ORCIDs. Redistributable (CC0 or facts), but the policy and the files disagree.
- **L3 (dataset-engineer).** The documented OpenAlex full command uses a part-file URL (`dataset-manifest.yaml:292-295`), but `full_urls` lists only manifest.json (`:296-297`), and `fetch_sample.py:418-420` refuses unlisted URLs.
- **L4 (dataset-engineer).** `fetch_sample.py dblp` with defaults (`--select multi-author-doi`, `--out .../dblp-head.real.xml`; `:485-486`) overwrites the committed 40-record sample.
- **L5 (dataset-engineer).** Redirects are not re-checked (`dslib.py:257,275`); a redirect to http or another host is followed.
- **L6 (domain-engineer).** `StableIds.graphEdge` (`:336-341`) accepts any trimmed token as source evidence, but the validator requires stable IDs (`Validation.scala:600-606`); the COAUTHORED_WITH `supportingWorkIds` property is not parsed or checked against `jointPublicationCount` (`:566-570`).
- **L7 (domain-engineer; human).** `CoauthorPairCandidate.firstYear` and `lastYear` are `Int` (`Records.scala:151-152`), but `WorkRecord.year` is optional (`:89`); undated joint works would be dropped silently.
- **L8 (domain-engineer).** CONTRACTS.md:433 allows additive fields without a version bump, but `:287-288` make every key required, so a newer v1 reader fails on stored v1 data.
- **L9 (domain-engineer, dataset-engineer).** The sr1 anchor rank 0 is a DBLP person PID (`StableIds.scala:74-75`, CONTRACTS.md:148), but DBLP publication mentions carry no PID (`schemas/dblp.md:34`); who resolves name to PID, on what evidence, is unspecified.
- **L10 (human P6; build-engineer).** The dataset tests and manifest validation are not in `sbt check`; PyYAML is unpinned and outside the ledger (`dslib.py:152-161`).

## NIT

- N1 (build-engineer): `Versions.scala:27-28` says "with environment-variable substitution", but the loader uses `noSystem` (`ScholarChainConfig.scala:210`).
- N2 (domain-engineer): `StableIdSuite.scala:16-17` claims an independent Python recomputation, but no script or vector file is committed; `ContractSuite.scala:93` (`AnyNodeKinds.nonEmpty`) cannot fail.
- N3 (dataset-engineer): the DBLP license is written three ways (`dataset-manifest.yaml:57,204`, sidecar); `fetch_sample.py:218,369` hardcode `checked_on="2026-11-05"`.
- N4 (domain-engineer): the edge-evidence ev1 ID depends on graph-path order (`Samples.scala:314`).
- N5 (domain-engineer): pair order uses raw bytes, but hashing uses NFC (`IdEncoding.scala:103` vs `:42`).
- N6 (dataset-engineer): the synthetic ORCIDs `0000-0000-0001-xxxx` have valid check digits but lie in the ISNI range, where real identifiers may exist (`dataset-manifest.yaml:514`).

## Checks that passed (code reading only)

The stable IDs follow README lines 1089-1096. The encoding is unambiguous (length-prefixed, tagged optionals and lists, fixed arity, versioned domain tag; `IdEncoding.scala:57-75`). Validators reject unsupported versions and leading zeros. MatchDecision covers README lines 539-550. COAUTHORED_WITH properties are checked. All 20 records plus RunManifest carry provenance (ValidationSuite:78-100). Config has no deployment values in `reference.conf`, every deployment value is required, and there are no secrets. Ownership is clean. The dataset files are internally consistent (the five shared DOIs, author and ORCID counts, valid check digits, the OpenAlex release-day rule). Sample modes are bounded, and full mode needs `--full-retrieval`.

## README Phase 3 gate (reviewer's assessment)

1. Provenance: MET for core; caveat M2.
2. Wire-format contract tests pass: MET on orchestrator evidence (not observed by the reviewer).
3. Manifest validation passes: MET on orchestrator evidence; outside `sbt check`.
4. Sample scripts do not silently fetch large files: PARTIALLY MET (H1, M5, M6).
5. Pair-order and time-window tests pass: MET on orchestrator evidence; gap M4.
6. No dataset license, identifier or source invented: **NOT MET** (no network; M7).

## Human questions (as raised)

1. How is gate item 6 satisfied: a human spot-check of the cited URLs, or saved evidence? (DBLP DROPS release dates, DBLP secondary ODC-BY, OpenAlex keyless limits, Crossref 208 GB / about 180M.)
2. What counts as a valid P9 approval record?
3. Where do approved full retrievals go?
4. The snapshot-label convention, and whether derived records carry the run ID as their snapshot.
5. Stable-ID sign-off (CONTRACTS.md §10), including L9 and L7.
6. P6: Python dataset tests in `sbt check`; unpinned PyYAML.
7. Reduce the committed OpenAlex and Crossref samples to linkage fields?
