# Review R-DS1 (code-reviewer, read-only): REQUEST-CHANGES

Archived by the orchestrator from the reviewer's hand-back on 2026-11-16, condensed. The findings keep the reviewer's severities and file references. There were **no BLOCKER** findings. The reviewer ran no commands.

**Coverage:** the work order, the DS1 report, the role file, all of `fetch_phase5_eval.py`, `test_phase5_eval.py` and `support.py`, `validate_manifest.py:842-1022`, `dataset-manifest.yaml:1165-1323`, the ledger, the evidence files and the sidecars; targeted greps of the data files.

## Findings

| ID | Severity | Owner | Finding |
|---|---|---|---|
| F1 | MAJOR (unverified gate) | hadoop-engineer | The Hadoop DBLP parser has never read `dblp-phase5-eval.real.xml`. The file uses many more element and attribute variants than the committed real samples (`<author orcid=…>`, `<publisher>`, `<series>`, `<isbn>`, `ee type=`). A local Hadoop run is required. |
| F2 | MAJOR (validity) | dataset-engineer | Within-group sampling (`fetch_phase5_eval.py:284-294`) picks about one record per distinct author string, in code-point order (202–409 strings per group). So ambiguous groups contribute almost no same-person DBLP pairs and few same-full-name, different-person pairs; the gold set would under-represent hard cases. Ranking groups by size (`:267-270`) makes them the largest Chinese and Korean surname-plus-initial groups. **Fixes that add no leakage:** (a) pick base full names that have at least two DBLP-suffixed variants, ranked by sha256, and take k records per variant; (b) rank ambiguous groups by sha256, optionally within size bands. Also state that the rule selects on DBLP homonym suffixes, which would be circular if those suffixes became weak labels. |
| F3 | MINOR | dataset-engineer | Download accounting is incomplete. The requests answered with 202 are not counted. The out-of-script probes have byte counts only, with no URL, tool or User-Agent, so "no mailto" cannot be verified for them. The cap itself is clearly respected. |
| F4 | MINOR | dataset-engineer | `support.copied_datasets_tree` now copies `eval/` (`support.py:233`) into about 60 mutation tests, and the cache is keyed by path (`validate_manifest.py:861`), so it misses on every copy. This is a plausible cause of the Python slowdown; it needs measuring and fixing. |
| F5 | MINOR | dataset-engineer | The OpenAlex evidence records the snapshot-bucket CC0 license, not the terms of the `api.openalex.org` API that was actually used. The Crossref terms evidence is adequate. |
| F6 | MINOR | dataset-engineer | No test asserts the absence of forbidden keys (`abstract_inverted_index`, `abstract`, `reference`, or keys outside the sample schema); they are absent today. Also untested: the mid-stream byte-cap refusal, resume, and cohort order-independence. |
| F7 | MINOR | dataset-engineer | The one "e-mail" redaction is a false positive inside an OAI-PMH identifier (`pmh:oai:[e-mail removed]:237663`, OpenAlex jsonl line 134), so an identifier was edited. |
| F8 | NIT | dataset-engineer | `dslib.now_utc` is dead code (`:182`); `bytes_received` is set from `cbytes` (`:365`); resume works per stage only; a `URLError` gives a traceback instead of exit status 1; per-record byte offsets are not stored. |

## Checks that passed

- Download and committed-size limits are enforced in code.
- Every request uses a generic User-Agent, and requests carrying a mailto, email, key or token are rejected.
- Only dblp.org, api.openalex.org and api.crossref.org were contacted. No ORCID host.
- Abstracts and references are absent.
- Sidecars carry complete provenance, and the validator cross-checks them.
- The DBLP records are selected verbatim.
- No Scala test reads `datasets/eval`.
- All changes are inside `datasets/**`.

## Orchestrator routing

- **F1:** work order HP5 (hadoop-engineer), already written.
- **F2:** needs a **human decision**. A cohort v2 means another bounded download of about 47 MB (cumulative about 94 MB of the 100 MB Phase 5 cap) and replaces the uncommitted v1 files.
- **F3–F8:** a dataset-engineer repair order, combined with F2 if v2 is approved.
