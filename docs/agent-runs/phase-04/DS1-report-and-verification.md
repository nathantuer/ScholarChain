# DS1 (dataset-engineer): ORCID fixture corrections and R4-MINOR-4, report (2026-11-12)

**Agent status:** BLOCKED-ON hadoop-engineer (expected by the work order): dataset work done; 5 Hadoop tests assert the old fixture counts. Writes only under `datasets/**`; generators rewrote exactly the listed files. No network, no downloads, no guard blocks. Timer stopped at 19:09 EST; no sbt or java process left; no `modules/**` source changed (orchestrator checked).

## Items

| # | Item | Result |
|---|---|---|
| 1a | Lower-case `x` and `doi:` cases moved out of the ORCID Phase 4 malformed fixture | New valid fixture `samples/orcid/phase4/noncanonical/orcid-records-phase4.synthetic.noncanonical.xml` (2 records: `…119x`, and a `doi:`-prefixed work DOI), documented "valid after normalization; Hadoop counts it as non-canonical", own sidecar |
| 1b | Malformed fixture keeps 6 truly malformed cases | Two replacements: `0000-0000-0001-193x` (wrong check character after upper-casing) and `doi:11.5555/…` (fails the DOI pattern after stripping) |
| 1c | One defect per record | Sidecar names each; a new test parses each record alone and gets exactly 1 problem |
| 1d | Older ORCID malformed fixture | Neither pattern; unchanged. **Same rule applied to** the Phase 3 Crossref malformed `doi:10.5555/…-9004` → `doi:11.5555/…-9004` (count unchanged) |
| 2 | R4-MINOR-4 | Added OpenAlex malformed line 7 (`W99990000000907`) and Crossref malformed line 8 (`10.5555/scholarchain-synthetic-p4-0918`), each with only an invalid author ORCID; Hadoop keeps both works |
| 3 | Manifest and sidecars | 4 entries updated, 1 added; `manifest OK` |
| Tests | Python | `OrcidNormalizationFixtureTest` (5), `OnlyInvalidOrcidFixtureTest` (2); regeneration count 26 → 28 |

`parsers.py` (dataset validator) now applies the core §2 steps (upper-case final `x` in ORCID paths; strip one `doi:`/doi.org prefix for ORCID work DOIs and the Crossref `DOI` field) and records a `noncanonical` list.

## Agent's test results

`sbt -batch check` exit 1: core 381 passed; **hadoop 153, 5 failed**; tests 16 passed; Python 282 OK. Marker not updated (pre-test hash `f4ec5f2f…6a0021` over 290 files).

Failing Hadoop tests (for hadoop-engineer):
1. `SourceNormalizerSuite.scala:224` OpenAlex malformed cases: a 7th element `None` (line 7 kept).
2. `SourceNormalizerSuite.scala:325` Crossref malformed cases: an 8th element `None`.
3. `SourcePipelineSuite.scala:91` job 2 counters: `Input` 29 (expected 27); derived OPENALEX 13→14, CROSSREF 14→15, Accepted 12→14, Rejected 15 unchanged.
4. `SourcePipelineSuite.scala:162` curated output: OpenAlex works 8 (expected 7); derived Crossref 5→6.
5. `SourcePipelineSuite.scala:323` gzip determinism: `works(a, …)` now includes `W99990000000907` from the malformed file; compare only works from the valid file.

## Risks and open points (agent)

- The dataset parser normalizes ORCID only in ORCID record paths; DBLP `orcid` and OpenAlex/Crossref ORCID URLs in the dataset validator still accept only upper-case `X` (no fixture exercises them).
- **For the human:** the Phase 3 OpenAlex malformed case "doi without URL prefix" (`10.5555/no-url-prefix`) is valid under core §2, but it is a source-format rule (OpenAlex always gives a URL), not one of the two approved forms; left unchanged.
- The Phase 3 invalid-ORCID records (Crossref 9005, OpenAlex W…005) still carry second defects (only the Phase 4 path was required).

## HX1 (hadoop-engineer, `work-order-HX1-hadoop-engineer.md`): the 5 tests, COMPLETE

19:09:51 to 19:19:58 EST (about 10 of 60 min); no guard blocks. Changed only `SourceNormalizerSuite.scala` and `SourcePipelineSuite.scala`, with observed values: OpenAlex malformed reasons gain a 7th `None` and Crossref an 8th, with new assertions that the kept works carry an `INVALID_FOR_NAMESPACE` `orcid` `UnsupportedIdentifier` and no mention ORCID (R4-MINOR-4 shown on fixtures); job 2 Input 27 → 29, OPENALEX 13 → 14, CROSSREF 14 → 15, Accepted 12 → 14 (Rejected 15 unchanged); works, mentions and attributes +1 per source; rekey mentions 19 → 21; gzip determinism compares only the valid file's 7 works. No other Hadoop test changed.

## Orchestrator verification (§8.2, DS1 and HX1 together)

- Timers stopped; no sbt or java process left; no change outside `modules/hadoop`, `modules/core`, `datasets` and `docs/agent-runs`.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-hx1.log 2>&1`: **exit 0** (observed, 19:24:48 to 19:31:22 EST; 383 s). core 381, hadoop 153, tests 16, Python 282, all passed. markTestRun `wrote … inputs-sha256=128d8bd52d68287fa34ef2c80515899aa0a16db67e879cfab967e75f972a8738 over 290 relevant files`, equal to HX1's hash.
- DS1 and HX1 accepted as verified, pending review R12 (`work-order-R12-code-reviewer.md`).

## Orchestrator disposition

- Routed to hadoop-engineer (work order HX1: update the 5 tests, plus the non-canonical ORCID counting). DS1 is verified together with HX1 by one `sbt -batch check`, then reviewed.
