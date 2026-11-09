# Package A3: dataset-engineer report (condensed) and orchestrator verification

## Report (as returned): STATUS COMPLETE

**P4-4 synthetic fixtures**
- Generator `datasets/scripts/make_phase4_fixtures.py`: seed 20261107, `--help`, and `--out-root` restricted to `datasets/`.
- 14 fixture files and 11 sidecars under `datasets/samples/{dblp,openalex,crossref,orcid}/phase4/`. All are committed and none is generated at test time. The largest file is 216,599 B, and `samples/dblp/` totals 405,290 B, both within the limits.
- A second generator run reported all 26 files unchanged, and the tree hash was identical. A test regenerates every fixture into a temporary root and compares bytes.
- Expected counts (from the fixture sidecars and `datasets/schemas/phase4-fixtures.md`):
  - DBLP records: 27 records covering all 9 record types (21 publications and 6 www records). Team sizes 0:2, 1:6, 2:7, 3:3, 4:1, 10:1, 50:1. 93 mentions and 1,292 pairs. Duplicate key DupExact24 appears twice with identical content; DupConflict24 appears twice with different content. The same DOI, p4-0019, is on 2 keys.
  - Giant team: teams of 2, 1,000 and 3, giving 499,504 pairs.
  - Common name: 60 records, giving 60 pairs. One name block holds 60 mentions and one title-prefix block holds 60 records.
  - Split stress: 141 records, 2,659 mentions and 43,312 pairs; the largest team has 150 authors. Records straddling a split boundary: 127 at 1 KiB, 51 at 4 KiB, 13 at 16 KiB and 3 at 64 KiB. Byte offsets are in the sidecar.
  - OpenAlex 7, Crossref 7, ORCID 4. Malformed cases: DBLP 11, OpenAlex 6, Crossref 7, ORCID 6.
  - Also covered: shared and conflicting DOIs, one ORCID on two names, NFC versus NFD forms, synthetic-only abstracts, and unsupported or CorpusId-style IDs.
- The manifest has a new `fixture_sets.phase4` section with validator checks. Negative tests cover an undeclared set, a real sample placed in a fixture set, a count mismatch, and tampering.

**F1 (D2) approval format, now v2**
- An approval must be the whole file `docs/agent-runs/approvals/p9-<slug>.md`: exactly five lines in a fixed order, with nothing else in the file.
- All earlier protections are kept.
- New rules:
  - no symbolic links;
  - a regular, non-executable file at HEAD;
  - added in exactly one commit and never changed afterwards;
  - the commit's git author must equal `approved-by`;
  - single use: one file per URL.
- Tests cover a quoted record (7 locations), extra content (13 variants), reordered fields (4 orders), and the earlier negative cases.
- No approvals directory exists in the repository, so full mode still fails closed.

**P4-3 (Semantic Scholar)**
- Formats read with WebFetch from `api.semanticscholar.org/graph/v1/swagger.json` (the first 100,000 of 132,238 characters).
- Both size checks returned HTTP 429. No evidence record was created, and the 429s were recorded rather than worked around. The formats are documented in `datasets/schemas/semantic-scholar-identifiers.md` and marked "agent verification unavailable". The candidate stays `selected: false`.

**Decisions the agent made itself (for human review)**
- Single use as "one file per URL", with no ledger of consumed approvals.
- The approver-versus-committer check compares self-asserted git metadata, so it is not authentication.
- The format version was bumped to v2.
- Today's date counts as a valid approval date ("not in the future").

**Other risks**
- Synthetic IDs could collide with real ones.
- The OpenAlex fixture uses two `ids` keys that are labelled synthetic-only.

**Permission denial**
- One scratch-directory Bash command that contained `rm -rf` and `git commit` was denied by permissions.
- The agent did not retry it and used the throwaway test-support repository instead.

## Orchestrator verification (§8.2)

`sbt -batch check` (2026-11-07 14:13-14:15 CST):
- all tasks reported `[success]`; the final line was `Total time: 110 s`.
- `datasetManifestValidation: OK (exit 0)` (4 selected datasets, 5 candidates; evidence 26/26).
- core `Passed: Total 289`; tests `Passed: Total 16`.
- `datasetPythonTests: OK: Ran 275 Python tests (exit 0)`.
- `markTestRun: wrote .claude/.last-test-run (inputs-sha256=7ff12188a521ab666e4a6a640849af072688149ba677492520aa71b0a805526b over 202 relevant files)`. This equals the agent's value.

**Exit-code caveat:** my `echo ${PIPESTATUS[0]}` printed empty, because the shell is zsh. The exit status is therefore inferred from the last `[success]` line and from `markTestRun` writing the marker, which happens only after every test passes.

**Status:** accepted pending the package A review. The Semantic Scholar namespace (A4) has only unverified formats, so it needs a decision before domain-engineer encodes anything.
