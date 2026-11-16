# Review R16 (code-reviewer, read-only, six slices): HP1, HP1b, DS4 and the R14b remainder (2026-11-13)

Work order: `work-order-R16-sliced-reviews.md`. Each slice 60 minutes hard. No files written; no commands run by reviewers. Test evidence: the orchestrator's §8.2 run for DS4 (marker `252b2b02…4f0e82`).

## Summary

All six slices reported **inside budget** (about 3-5 minutes each), confirming that small scopes fix the overrun pattern. **No BLOCKER.** One MAJOR (S3: job 3 reject and merge paths untested). Verdicts: S1 APPROVE, S2 APPROVE, S3/S4/S5/S6 REQUEST-CHANGES (MINOR and NIT apart from S3-MAJOR-1).

Routing: hadoop-engineer fix order HX2 (S1-1..4, S2-MINOR-1..3, S3-MAJOR-1, S3-MINOR-1/2, S4-1..5, S4-7, S5-MINOR-1..4, and the NITs); dataset-engineer DS5 (S6-MINOR-1/2, S6-NIT-1..3, S4-6); domain-engineer S6-NIT-5 (cosmetic test path, deferred to the next core order). Routine decision on S1-3b: a `RECORD_PATH_MISMATCH` reject is keyed by its file location, not by the iD in its `common:path`, so a corrupt record cannot knock out the valid record of another iD; `NAME_NOT_PUBLIC` and `MALFORMED_DOI` keep the iD key (a real duplicate of the same iD stays a duplicate conflict, as `source-duplicate-key-v1`). S3-NIT-1 (`ids.openalex` occurrence): emit it, consistent with the human-approved "one line per occurrence" reading already applied to `ids.doi`.

## S1: ORCID normalizer — APPROVE (4 MINOR, 3 NIT, hadoop-engineer)

Mapping matches §5.9; check order; malformed cases once each; new reject codes documented; relationships; excerpt masking; XML safety (DTD and external entities off); split safety.

| ID | Finding |
|---|---|
| S1-1 | Records under another prefix or a default namespace yield zero records silently (scanner matches literal `<record:record`); HADOOP.md:1023-1025 claims they are not silently lost. Correct the text; add a zero-record counter/check for ORCID inputs. |
| S1-2 | Reject `reason` text is not masked: StAX messages can quote name fragments; `TextNormalization.name` errors quote the raw name; core messages. Use fixed reasons or document. |
| S1-3 | Untested: the job writes the masked excerpt; an iD-keyed reject with the same iD as a valid record (a `RECORD_PATH_MISMATCH` can knock out the valid record of the iD in its path). |
| S1-4 | Untested: DS4 fixture records accepted with `DOI`/`Doi` IDs and the summary-level DOI not read; ORCID `SCHEMA_FAILURE` and `OVERSIZE_RECORD`. |
| S1-5..7 | Mask keeps colon-containing tag-like text in malformed records; an XML factory per record; `keyGuess` regex not anchored. |

## S2: DBLP scanner generalization — APPROVE (3 MINOR, 4 NIT, hadoop-engineer)

Split safety of the new `recordTypes`/`rootName` parameters holds by reading (record-start detection is local; look-ahead bounded; no swallowed starts); DBLP defaults unchanged; occurrence emission (RECORD_ID, every valid DOI/arXiv `ee` as WORK_ID, AUTHOR_ID from normalized mention ORCIDs, validation, sort, non-canonical rule) matches the documented behaviour.

| ID | Finding |
|---|---|
| S2-MINOR-1 | `DblpRecordScannerSuite` never tests the new parameters; the only test (`OrcidNormalizerSuite.scala:356-381`) uses one fixture and every 97th split size. Untested: unclosed last record with no root, a 14-byte name, a custom root, the full split range. |
| S2-MINOR-2 | New DBLP reject path: an occurrence build/validation failure rejects the publication as `SCHEMA_FAILURE` (`DblpRecordParser.scala:491-505`); probably unreachable but undocumented and untested. Document as fail-closed or keep with a diagnostic; test. |
| S2-MINOR-3 | Not pinned: WORK_ID for non-first `ee` entries; the strip branch (`:330`); invalid DOI `ee` gives no occurrence; no parser-level unit test of occurrences/non-canonical. |
| S2-NIT-1..4 | Scanner class comment still DBLP-only; `rootName` length unbounded vs the "16 bytes" doc; end-tag bytes recomputed from the name without a consistency/non-empty check; `eeRaw` silent fallback. |

## S3: job 3 — REQUEST-CHANGES (1 MAJOR, 2 MINOR, 4 NIT, hadoop-engineer)

Partition contiguity, file order, reject grouping, double validation, K1, tracking cap, report caps, `doi`/`ids.doi`, author alignment, determinism and counter reconciliation consistent by reading (R15b MINOR-2/3/4 fixed).

| ID | Finding |
|---|---|
| S3-MAJOR-1 | Job 3's mapper `SCHEMA_FAILURE` reject, duplicate merge (`DUPLICATE_RECORDS`) and conflicting-copies reject (`RECORD_CONFLICT`) paths (`ExactIdentifiersJob.scala:215-224, 264-268, 277-300`) have no test (CLAUDE.md rule 5); they drop or reject lines. Add a crafted local-runner test (invalid line; identical copies; differing copies) checking rejects, counters and output. |
| S3-MINOR-1 | Crossref `relation.*[i].id`: job 2 reads non-string values (`J.raw`, `CrossrefNormalizer.scala:267-272`), `SourceOccurrences.scala:144` reads strings only; job 3 under-reports. Align and test. |
| S3-MINOR-2 | Curated-agreement test gaps (`ExactIdentifierSuite.scala:210-261`): OpenAlex A and `dblp-pid` AUTHOR_IDs vs `sourceAuthorIds`; reverse direction for WORK_ID; ORCID non-self RELATED_WORK_IDs; CLAIMED_WORK_ID expected set omits `openalex` W. |
| S3-NIT-1..4 | `ids.openalex` equal to the record ID gets no occurrence (§5.8 "one line per occurrence" — interpretation question); unreachable `ids.doi` fallback path should error; tracked-record key omits the snapshot (document); `recordIdsTruncated` with a cap ≤ 20 (document). |

## S4: non-canonical counting — REQUEST-CHANGES (3 MINOR, 4 NIT)

Carrier lists and canonical tests match the validator; field modes as documented; counting once per accepted value before the duplicate policy; bounded names; no regression in jobs 1 and 2 by reading.

| ID | Owner | Finding |
|---|---|---|
| S4-1 | hadoop-engineer | DBLP `ee` carrier match uses `toLowerCase.startsWith` (`DblpRecordParser.scala:97-104`), not Java `regionMatches(true, …)` as documented (`dblp.md:43`) and as core and the validator do; `httpſ://doi.org/…` is a DOI for core and the validator but not for Hadoop (work ID falls back to `w1:dblp:`). Match like core; test. |
| S4-2 | hadoop-engineer | Job 2 counter-bound pin omits `ScholarChain.Output`/`IDENTIFIER_OCCURRENCE_LINES`: real total 111, pinned 110 (`SourceC5Suite.scala:219-225`, `SourceR5Suite.scala:566-574`, HADOOP.md:862). Re-pin from a named list. |
| S4-3 | hadoop-engineer | Untested branches: stripped `ee`; non-canonical DBLP `@orcid`; upper-case carriers; canonical `http://dx.doi.org/` and `http://orcid.org/` negative controls; OpenAlex `doi` bare or `doi:`; Crossref `DOI` with `doi:`; surrounding whitespace in JSON fields. |
| S4-4..7 | hadoop-engineer (4, 5, 7), dataset-engineer (6) | Stated-differences list omits the OpenAlex bare/`doi:` DOI case; stale `Identifiers.scala:37-41`; schema notes name a `NONCANONICAL_ID` counter that does not exist (real: group `ScholarChain.NonCanonicalId`, names `<SOURCE>:<namespace>`); a numeric JSON ORCID is kept but never counted. Job 1 counter bound not verified. |

## S6: dataset validator (DS4, R14b remainder) — REQUEST-CHANGES (2 MINOR, 6 NIT)

Verified: group-level reading and case-insensitive type for schema-shaped input; R14-NIT-1 (25 characters); M2 schema-note rules match code except `orcid.md:74, 76`; M3 normalized sidecar comparison cannot accept a different ID; NIT-3 (`crossref.md` prefixes) fixed; `test_fetch.py`; the CD3 `PersonRecordSuite` test.

| ID | Owner | Finding |
|---|---|---|
| S6-MINOR-1 | dataset-engineer (orchestrator routing) | Hadoop flags non-canonical values for every core namespace of an ORCID group-level external ID (`OrcidNormalizer.scala:526, 536, 543`), the validator only for `doi` (`parsers.py:636-650`); `orcid.md:74, 76` imply agreement; Hadoop's own scaladoc (`Identifiers.scala:25-26`) says "at most doi and orcid". |
| S6-MINOR-2 | dataset-engineer | Blank/missing value under a `doi` type: Hadoop skips it, the validator reports a malformed work DOI (`parsers.py:641-646` vs `OrcidNormalizer.scala:517, 524`); documented, untested. |
| S6-NIT-1..6 | dataset-engineer (1-3), hadoop-engineer (4, 6), domain-engineer (5) | Duplicate containers read by `iterfind` vs Hadoop's first-only; `lstrip("/")` vs one-slash `stripPrefix`; `record_ids` not type-checked and no end-to-end test of the mismatch error; stale `Identifiers.scala:37-41`; CD3 test uses a per-summary `fieldPath`; the DS4 fixture is not run through Hadoop (`DOI`/`Doi` read only tested inline). |

**Orchestrator routing (routine, under the human's decision "Hadoop's ORCID rule is the reference"):** Hadoop's code is the rule. For S6-MINOR-1 the validator extends non-canonical checking to every core namespace of group-level external IDs (dataset-engineer), and hadoop-engineer corrects its stale scaladoc. For S6-MINOR-2 the validator skips a blank group-level value as Hadoop does, with tests on both sides (this replaces the HP2 item 0 plan to change Hadoop). NIT-1/2 align the validator to Hadoop (first container; one leading slash).

## S5: wiring and docs — REQUEST-CHANGES (4 MINOR, 5 NIT, hadoop-engineer)

Job order, output placement (curated, reports, `_work`, rejects), promotion safety, retention in code (nothing deleted), manifest written once, reject source/snapshot, counter bound (79) and driver ORCID support correct by reading.

| ID | Finding |
|---|---|
| S5-MINOR-1 | HADOOP.md "Non-canonical identifiers" (`:873-877, 886-891`) still says the validator differs (stale after DS4) and omits the remaining blank-`doi` difference. |
| S5-MINOR-2 | HADOOP.md (`:1557, 1569-1571`) claims retention and reject-count checks for ORCID and job 3 that no test makes (`RunLayoutSuite.scala:281-287, 385-393, 404-410`; `SourceJobPolicySuite.scala:619-629`). |
| S5-MINOR-3 | HP1's manifest contents (policy versions `orcid-mapping`, `orcid-raw-name`, `noncanonical-rule`, `exact-identifier-partitioner`, `exact-identifier-report`; reduce-task entries; ORCID inputs and upstream snapshots, `HadoopPipeline.scala:196-200, 1002-1034`) are untested. |
| S5-MINOR-4 | Job graph and path docs disagree with run order and outputs (`HADOOP.md:25-34, 115-121, 1498-1499, 1527-1528`; `HadoopPipeline.scala:122-134, 217-222`). |
| S5-NIT-1..5 | `reject-v1` definition vs masked ORCID excerpts and `byte-offset=` in ORCID (`HADOOP.md:318-321`; `Common.scala:193-195, 301, 310-326`); the DS4 fixture is never run through the pipeline (`SharedRuns.scala:37-44`, `LocalSampleRun`); `"noncanonical-carrier-v1"` is a bare literal; a test comment overstates its assertion (`SourceJobPolicySuite.scala:607-611`); the two-run comparison claim in HADOOP.md:1143-1144 vs `LocalSampleRun` (which compares nothing itself). |
