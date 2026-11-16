# Review R12b (code-reviewer, read-only): DS1 and HX1 remaining checks (2026-11-13)

**Verdict: APPROVE for the R12b scope.** 0 BLOCKER, 0 MAJOR, 1 MINOR, 2 NIT, plus new evidence on R12-NIT-1. Inside budget. No files written; no commands run.

## Coverage

| # | Check | Result |
|---|---|---|
| 5a | Manifest entries | PASS (4 changed, 1 new; `test_manifest_entries_equal_the_generator` compares every key including `sha256`) |
| 5b | Sidecars and checksums | PASS through byte-reproduction tests (Phase 4: 28 files; Phase 3) and the orchestrator log (Python 282 OK; marker `128d8bd5…2a8738`) |
| 5c | Phase 4 generator reproduces bytes | PASS (deterministic; ORCID check characters recomputed by hand) |
| 5d | Phase 3 generator | PASS (only Crossref line 4 changed) |
| 5e | `test_phase4_fixtures.py` | PASS (covers the DS1 test list) |
| 5f | Schema docs | PASS with MINOR-A |
| 5g | Synthetic labelling | PASS |
| 6 | HX1 against the old text | PASS: line-number shifts are fully explained by additions; old assertions still present; every new count derived independently from the generator models; gzip test still exact |

## Findings

| ID | Owner | Finding |
|---|---|---|
| MINOR-A | dataset-engineer (wording) / next hadoop order | Docs and sidecar say, in the present tense, that Hadoop counts the non-canonical cases (`NONCANONICAL_ID`) (`orcid.md:59`, `phase4-fixtures.md:185`, the noncanonical sidecar, generator `:672, 685, 691, 845`). Not implemented yet (HX1 deferred it). Mark as planned, or implement it with a test that reads this fixture in the next hadoop order. |
| NIT-A | dataset-engineer | `GENERATOR_VERSION` still 1 although output bytes changed. |
| NIT-B | dataset-engineer | DOI number 0925 used in both a malformed and a valid non-canonical case. |
| R12-NIT-1 (evidence) | hadoop-engineer | Institution sits in 9 authorships of 7 works; the comment at `SourcePipelineSuite.scala:234` says 6 (wrong before DS1 too). Comment only. |

Open point for the human (from DS1): the Phase 3 OpenAlex malformed case `10.5555/no-url-prefix` is valid under core §2 but kept as a source-format defect.

## Orchestrator disposition

- Together with R12 (checks 1, 3, 4 pass; 2 partial), **DS1 and HX1 are approved**. MINOR-A is resolved by implementing non-canonical counting in the next hadoop order (HP1), which will read this fixture; R12-MINOR-1/2, NIT-A, NIT-B go to a short dataset-engineer order; R12-NIT-1/2 to HP1.
