# Review report 03: code-reviewer, Phase 3 dispatch 12 (as returned, condensed)

VERDICT: **BLOCKED-ON (human), for gate item 6 only.** No HIGH or MEDIUM findings. **The reviewer's verdict on this change set is APPROVE once the human records the gate 6 spot-check under docs/agent-runs/phase-03/**, with the LOW and NIT items below as follow-ups. Read-only; no commands run by the reviewer; relies on `verification-integrated-03.md`.

## Round-2 findings

NEW-L1 DEFERRED-TO-HUMAN. NEW-L2 FIXED (`dslib.py:286-306`; enforced at `:386,721,764` and `fetch_sample.py:465,624`; only `support.py:154-160,182` enables the flag; tests `test_hardening.py:93-171`). NEW-L3 FIXED (`dslib.py:317-335`; the replace-ref forgery test at `test_hardening.py:194-209` works). NEW-L4 FIXED (`dslib.py:376-419`; tests `:234-287`). NEW-L5 FIXED (`fetch_sample.py:504,539,543`; `dslib.py:609-630`; residual: no precondition when only Last-Modified exists). NEW-L6 FIXED (manifest `:102,110-111,423-424,557-560,597-598,603,615`; test `:508-549`). **NEW-L7 PARTIALLY FIXED** (see R3-L1). NEW-L8 FIXED (sound repository-root discovery; reads the right files; the tests can fail). NEW-L9 FIXED (`fetch_sample.py:437-451,471`). NEW-N1 to N5 FIXED.

No regressions found in dslib/fetch_sample, test_hardening, the core fixtures (field sets and am1/sr1/md1 values unchanged), Namespaces.scala (only U+2007 and U+202F are newly rejected) or vectors-v1.json (only inf1 and tpf1 changed). Ownership is clean; no secrets and no bucket names.

## New findings

LOW:
- **R3-L1 (domain-engineer).** The match decision behind the linked PID still contradicts §3.6: `match-decision.json:6-9,32-36` (`Samples.scala:265-280`) records `dblpPidEqual: 1`, `exact-dblp-pid` and `DBLP_PID_MATCH` for a mention that carries no PID (`work-record.json:48`), and no provenance cites the DBLP person record (for example `homepages/00/0001`) that CONTRACTS.md:218-222 names as the PID's source. Later phases copying the example would emit PID-equality decisions for PID-less mentions, or lose the trace of the PID to its input record. Fix: show a person-record match, and decide how a SCHOLARCHAIN record cites a DBLP person record.

NIT:
- R3-N1 (domain-engineer): one am1 ID names two records (the ingest version and the linked version) with no supersession rule.
- R3-N2 (domain-engineer): `author-mention.json` and `canonical-researcher.json` list OPENALEX 2026-09-30 in `upstreamSnapshots`, although all their inputs are DBLP.
- R3-N3 (dataset-engineer): the negation branch `dslib.py:414-415` is not exercised; the earlier `-q` check already satisfies `test_negated_rule_is_refused`.
- R3-N4 (dataset-engineer): `run_full` does not compare the GET ETag with the HEAD ETag (defence in depth).
- R3-N5 (dataset-engineer): `test_hardening.py:434-435,468` use literal special-space characters without a precondition guard (the BMP sweep covers the risk).
- R3-N6 (test-engineer): `DatasetSourceRecordIdContractSuite.scala:118-125` passes vacuously if no URL-form OpenAlex ID exists; the Crossref oracle `:45-47` strips more than one prefix.
- R3-N7 (test-engineer or dataset-engineer): no test compares Java's real `isDoiRejectedWhitespace` with `parsers.DOI_REJECTED_CHARS`.
- R3-N8 (dataset-engineer): the ORCID wording differs between `schemas/orcid.md:9` and manifest `:597`.
- R3-N9 (dataset-engineer): `GIT_CONFIG_GLOBAL` needs git 2.32 or later.

## Gate (reviewer's assessment)

1 MET. 2 MET (169 + 16, orchestrator evidence). 3 MET (orchestrator evidence; outside `sbt check`). 4 MET (only NEW-L1 remains; full mode also needs a committed manifest, so it fails closed until the Phase 3 commit). 5 MET. **6: checkable and internally consistent, not verified by the reviewer.** The spot-check list in `review-report-02.md` is unchanged.

## Human questions (revised)

1. Accept a human spot-check for gate 6? 2. NEW-L1. 3. Staging and the ignore rule; also, should a committed nested `datasets/.gitignore` (dataset-engineer's path) count, or only the root `.gitignore` (build-engineer's)? 4. S3a labels. 5. Stable-ID sign-off (§10 items 1-10, §2.0, the inf1 and tpf1 vectors). 6. P6 and PyYAML. 7. Sample minimization. 8. The 4 MiB cap. 9. Synthetic ORCID iDs. 10. Should validation reject a DBLP-provenance mention carrying a `dblp-pid`, and should R3-L1 be fixed in Phase 3 or deferred to the Phase 5 match policy?
