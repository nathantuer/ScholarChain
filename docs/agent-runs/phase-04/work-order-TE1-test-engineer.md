# Work order TE1: test-engineer, Phase 4 adversarial cases

**Authorized by the human 2026-11-12** (D1 approval: "continue toward satisfying all Phase 4 README requirements, including the remaining jobs, integration tests…"). README Phase 4 gate: "Test engineer adds adversarial XML, Unicode, missing-field, duplicate-ID, common-name, and giant-team cases."

- **Owner:** test-engineer, the only editing agent.
- **Wall-clock budget:** 120 minutes, hard. Run `date` at the start and after every 3-4 edits. When over budget, stop and return FAILED or BLOCKED-ON with what is done.
- **Writes:** only under `tests/**` (P6), using Edit or Write only. Never edit `modules/**`, `datasets/**` or build files. A production defect you find is reported as BLOCKED-ON hadoop-engineer (or domain-engineer for `core`), with a failing test as evidence. Do not work around the defect.
- **Fixtures:** build adversarial inputs inside the tests, as synthetic strings or temp files under the test's own temp directory. Add no files to `datasets/`. Committed samples may be read.
- **Runtime:** the full `sbt -batch check` must stay under 600 s, the orchestrator's working target; the Stop-hook budget is 840 s. It took 457 s by sbt at HX5. Report the total time. Keep the new tests small, use the local Hadoop runner, and prefer one shared small pipeline run over many runs.

## Read first

- `modules/hadoop/HADOOP.md`: job graph, reject codes, counters, oversize policies, `refine-then-chunk-v1`, teams.
- `modules/core/CONTRACTS.md`: the record contracts and §2 identifier normalization.
- The existing `tests/` module (its build wiring and suites).
- `docs/agent-runs/phase-04/HX4-report-and-verification.md`: current behaviour and figures.

## Cases (each one a black-box test through the public Hadoop entry points: the job or pipeline API, or `HadoopDriver`)

1. **Adversarial XML:**
   - a record split at an input split boundary;
   - nested and unknown elements;
   - CDATA, comments and processing instructions;
   - entities, including undefined ones;
   - an unclosed record;
   - an oversize record;
   - a truncated file;
   - a BOM;
   - CRLF line endings.

   Expect: the right records are accepted, and each failure goes to the documented reject code with its counter. No record is lost or duplicated across splits.
2. **Unicode:**
   - NFC and NFD forms of the same name;
   - combining marks;
   - supplementary characters;
   - zero-width and bidirectional controls;
   - mixed scripts;
   - full-width digits in years and IDs.

   Expect: normalization agrees with core; keys are §2.3-valid; output is deterministic.
3. **Missing fields:** works without a title, authors, year or key, and source JSON missing each required field. Expect: the documented reject codes and counters, and no partial curated records.
4. **Duplicate IDs:**
   - the same DBLP key twice with equal and with conflicting content;
   - the same OpenAlex or Crossref ID across files and snapshots;
   - the same ORCID iD across records.

   Expect: the documented duplicate and conflict counters and outcomes (merge, or `DUPLICATE_KEY_CONFLICT`).
5. **Common name:** a large block for one common name, above `max-block-size`. Expect, under the default `refine-then-chunk-v1` and under `chunk-sorted-v1`:
   - no block over max;
   - the loss identities and counters hold;
   - no self-pairs;
   - a deterministic rerun.
6. **Giant team:** a work above the oversize-team threshold. Expect:
   - it is flagged, counted and reported, never dropped;
   - pairs = n(n-1)/2;
   - work ID, year, position and provenance are on every pair.

   Also pin the hand-checkable pair counts for teams of 1, 2, 3 and a larger size (README gate).

Also check, in at least one test, that two runs with the same input give equivalent logical output, and that sample records carry provenance (run ID, snapshot, source record IDs).

## Constraints

- No network, AWS or downloads. Leave no background process. Run sbt in the foreground: `testOnly` first, the full check last.
- No stage, commit or push.
- Report guard blocks verbatim and never retry them in any form.
- Keep Markdown, `.*` regexes and the test-marker path out of Bash command text.

## Report

- Each case with its test name and result.
- The exact pass and fail counts.
- Any production defect found, as BLOCKED-ON with the failing test.
- The full check result: exit status, counts, time and hash.
- The `docs/agents.md` §7 contract.
