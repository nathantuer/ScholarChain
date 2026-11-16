# DS4 (dataset-engineer): align the validator with Hadoop's ORCID external-ID rule, report and verification (2026-11-13)

**Agent status:** COMPLETE. 18:49:19Z to 19:04:53Z (about 16 of 60 min). Work order: `work-order-DS4-dataset-engineer.md`. Writes only under `datasets/**`; Edit/Write plus a generator rerun. No network, no guard blocks. No Hadoop test broke (the cross-check passed unchanged).

| # | Result |
|---|---|
| 1 | `parsers.py`: ORCID work external IDs read at group level only (`ORCID_GROUP_EXTERNAL_ID_PATH`), type stripped with `java_strip` and matched case-insensitively (`orcid_external_id_type_is_doi`, equivalent to Hadoop's `toLowerCase(Locale.ROOT)`); value rules and non-canonical flagging unchanged; `orcid.md` subsection "Which external IDs are read"; `phase4-fixtures.md` regenerated |
| 2 | New fixture `samples/orcid/phase4/external-id-rule/orcid-records-phase4.synthetic.external-id-rule.xml` (2 records, sidecar, manifest entry; generator version unchanged, no existing bytes changed): `…-1210` has a DOI only inside `work:work-summary` (now read by neither side); `…-1229` has group-level types `DOI` and `Doi` (now read as `doi` by both) |
| 3 | R14-NIT-1: `JavaWhitespaceSetTest` checks all 25 characters, both-end stripping, inner retention, and no other BMP code point |
| 4 | `OrcidExternalIdRuleTest` (10), schema-note test, fixture tests (old rule disagrees on each record), regeneration count 28 → 30; manifest OK |

Agent check: `sbt -batch check` exit 0 (434 s): Python 339, core 384, hadoop 175, tests 16; markTestRun `inputs-sha256=252b2b020b392650d3344abd1569b72147f04f47b92521c4a891db8b0e4f0e82 over 301 relevant files`.

Remaining differences and follow-ups (agent):
- Hadoop omits a blank group-level `doi` external ID; the validator reports it as a malformed work DOI (documented in `orcid.md`; no fixture). For the S4/S6 reviewers and HP2.
- `Identifiers.scala` (about lines 37-41) still says the validator differs and the test will be re-pinned: stale doc for hadoop-engineer (HP2).

## Orchestrator verification (§8.2)

- Timer stopped.
- No sbt or java left; no change outside `modules/hadoop`, `modules/core`, `datasets`, `docs/agent-runs`; no `modules/**` file newer than the work order.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-ds4.log 2>&1`: **exit 0** (observed, 14:05:40 to 14:13:13 EST; 442 s). Python 339, tests 16, hadoop 175, core 384. markTestRun `inputs-sha256=252b2b020b392650d3344abd1569b72147f04f47b92521c4a891db8b0e4f0e82 over 301 relevant files`, equal to the agent's hash.
- DS4 accepted as verified COMPLETE, pending the R16 sliced reviews.
