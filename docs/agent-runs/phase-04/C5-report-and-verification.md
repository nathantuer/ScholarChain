# C5 (hadoop-engineer): R6 corrections and the no-silent-loss backstop, report and verification (2026-11-11)

**Agent status:** COMPLETE. 11:55:07 to 12:37:28 EST (about 42 of 120 min). Work order: `work-order-C5-hadoop-engineer.md`. Every file change was made with Edit or Write. No core, contract or stable-ID change.

## Files

- Created: `source/UnroutedIdentifiers.scala`, `SourceC5Suite.scala` (11 tests).
- Modified: `SourceRecords.scala`, `OpenAlexNormalizer.scala`, `CrossrefNormalizer.scala`, `Common.scala`, `SourceNormalizeJob.scala`, `HADOOP.md`; pinned expectations in `SourceR4Suite`, `SourceR5Suite` and `SourceJobPolicySuite` (counter-name count 29 → 34; `volume.id` added).

## Items

| Item | Done | Tests (`SourceC5Suite`) |
|---|---|---|
| 1 Backstop | See below. | 6 tests: the real-sample hit set is exactly the documented one; the Phase 4 fixtures give no hits; an injected depth-3 member is reported; shapes, keys, exclusions and consumed fields; the per-record bound; the counter bound under 120 |
| 2 R6-MAJOR-1 | OpenAlex `volume.id` → `RELATED_WORK_ID_NOT_PRESERVED`; `best_oa_location` read like `locations[]`; top-level `institutions[]`. Crossref `update-policy` **counted as not preserved** (agent's choice); `assertion[]`, `funder[].award[]`, `reference[].ISSN`/`ISBN`, `clinical-trial-number[]`. 34 IdNotPreserved names. | 2 tests |
| 3 R6-MINOR-1 | `J.year` renders `J.json(other).take(80)` (stripped and bounded) | 1 test (OpenAlex, Crossref nested `Abstract`, non-list `date-parts`) |
| 4 NIT-1 | `path-segment-v1`: whitespace, controls, `%`, `.`, `[`, `]` become `%XX` per UTF-8 byte in key-derived path segments; no `SCHEMA_FAILURE` | 1 test |
| 5 NIT-2, NIT-3 | Doc wording (Unicode case folding); a nested list in a Crossref affiliation `id` becomes `UNEXPECTED_SHAPE` | 2 tests |

**How the backstop works (item 1):**
- It walks every input member at any depth, after the abstract strip, in sorted key order.
- An unconsumed string or number leaf is a hit when its value is identifier-shaped (a core doi, orcid or arxiv; a resolver URL; an ISSN or ISBN shape) or its key is identifier-like (an exact list, or ending in `_id`, `_ids`, `-id` or `-ids`).
- Each hit becomes a `UNROUTED_IDENTIFIER_FIELD` diagnostic, one per pattern. Values are a JSON array of at most 64 entries, cut at 1000 characters. At most 16 patterns per record; the rest go into one `*` diagnostic.
- Counters go in the group `ScholarChain.UnroutedIdentifier`, a fixed set of 22 names including `EXCLUDED`.
- Exclusions are an explicit list with a reason per entry, in code and in HADOOP.md ("Generic backstop"). Excluded hits are counted, not reported, and never counted as preserved.

## Backstop hit set (tested exactly)

- **OpenAlex real (5 works):** no reported hits; excluded `keywords[].id` × 21.
- **Crossref real (5 works):** no reported hits; excluded `member` × 5, `prefix` × 5, `isbn-type[].value` × 10.
- **Phase 4 fixtures:** none.

## Sample run (agent, `LocalSampleRun` twice with the same run ID, exit 0)

- **`source-normalize`:** INPUT 37, ACCEPTED 22, REJECTED 15, CONFLICT 2, unchanged.
- **Diagnostics:** FIELD_DIAGNOSTICS 22 (RELATED_WORK_ID_NOT_PRESERVED 16, SUPPORTED_ID_NOT_PRESERVED 6).
- **IdNotPreserved:** adds `volume.id` 5 and `update-policy` 5.
- **UnroutedIdentifier:** OPENALEX:EXCLUDED 21, CROSSREF:EXCLUDED 20.
- **Determinism:** both runs gave identical decompressed part files (96 each) and identical counters.
- **Counter bound:** at most 104 counters, under the limit of 120 (tested).

## Guard blocks (agent, verbatim excerpts; not retried; Read tool used instead)

1. `sed … | grep -nE "…Test run .* finished"` on the check log: `BLOCKED by guard-dangerous.sh: Bash command could write, move, or delete .claude/.last-test-run …` (B10, `.*`).
2. A `jq '… to_entries … from_entries'` extraction: `BLOCKED by guard-dangerous.sh: Bash command references a secret path (.env*, secrets/, private keys, credential files, Terraform state) …`. Likely a text over-block, because `to_entries`/`from_entries` contain `.env`-like text? Unconfirmed.

## Agent's test results

`sbt -batch check` exit 0: hadoop 113, tests 16, core 328, Python 275. The pre-test fingerprint was `2f8edb18…d34f96d` over 255 files. The agent could not read the final `wrote` line because of guard block 1.

## Open items (human)

- R5-NIT-4: should the mapping versions be bumped?
- The exclusion list and the `update-policy` choice.
- R6-MINOR-2: the C4 Python-edit deviation.
- Residual: the backstop cannot see an identifier inside a consumed text field, or an unshaped value under a non-identifier key.

## Orchestrator verification (§8.2)

- Timer stopped. No sbt or java process left; no change outside `modules/hadoop`, `modules/core` (unchanged set) and `docs/agent-runs`.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-c5.log 2>&1`: **exit 0** (observed, finished about 13:15 EST). tests 16, core 328, hadoop 113, Python 275, all passed. markTestRun `wrote … inputs-sha256=2f8edb182becda8cea3c3f99797aa4588cfd2db1e6f72c69825b25a34d34f96d over 255 relevant files`, equal to the agent's pre-test fingerprint.
