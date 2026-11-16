# Work order DS1: dataset-engineer, ORCID fixture corrections (D1 item 5) and R4-MINOR-4

**Authorized by the human 2026-11-12** (decision register, "D1 decisions", item 5; `decision-package-D1.md`, "ORCID fixture conflict"). Owner: dataset-engineer. Only editing agent. **Wall-clock budget: 90 minutes, hard.** Run `date` at start and after every 3-4 edits; stop immediately when over budget and return FAILED or BLOCKED-ON with the item table.

File changes only with the Edit or Write tools, or by rerunning the existing fixture generator if that is how the fixtures are produced (`datasets/scripts/make_phase4_fixtures.py`; edit it with Edit, then run it; report exactly which files it rewrote). Write only `datasets/**`. **No network, no download of any size.** Preserve all uncommitted work (no `git checkout`, `restore`, `stash`, `reset`). Keep every fixture synthetic and labelled synthetic.

**Rule (approved):** core CONTRACTS.md §2 is normative. A lower-case `x` ORCID check character and a `doi:`-prefixed DOI are **valid after normalization** (`orcid`: upper-case; `doi`: strip one leading `doi:`). A fixture must not list either as malformed.

## Items, in order

1. `datasets/samples/orcid/phase4/malformed/orcid-records-phase4.synthetic.malformed.xml` (and its `.provenance.json`, `datasets/schemas/phase4-fixtures.md`, `datasets/schemas/orcid.md`):
   - move the "lower-case x check character" and "prefixed work DOI" cases out of the malformed fixture into a valid, non-canonical case: either a new synthetic file under `samples/orcid/phase4/` (for example `…synthetic.noncanonical.xml`) or added records in the existing valid synthetic file, documented as "valid after normalization; Hadoop counts it as non-canonical";
   - keep the malformed fixture's remaining cases (bad check character, missing `common:path`, path disagrees with the iD, broken XML) truly malformed under core §2; if a case count drops below what the docs promise, add another genuinely malformed case (for example a DOI that fails the §2 pattern after `doi:` is stripped);
   - every record still has exactly one defect, named in the provenance and the docs.
   - Check the older `samples/orcid/malformed/orcid-records.synthetic.malformed.xml` for the same two patterns and treat it the same way if present.
2. **R4-MINOR-4:** the malformed OpenAlex and Crossref fixtures whose invalid-ORCID records also carry a second defect: add (or adjust, if they are generated) one record per source whose **only** defect is an invalid author ORCID, so the "keep the work, report the ORCID" path is shown by a fixture. Do not change records other tests rely on without updating the manifest and docs consistently; prefer adding.
3. Update the dataset manifest and every `.provenance.json`/sidecar the manifest validator requires (it fails on any unlisted file under `datasets/samples/`), checksums included.

## Tests

- The dataset validation tests (Python, inside `sbt check`) pass, including manifest and checksum validation.
- Add or update a Python test that asserts: the malformed ORCID fixture contains no lower-case-`x` iD and no `doi:`-prefixed DOI; each malformed record has exactly one listed defect; the new non-canonical cases are present.
- Hadoop and core tests that read these fixtures may break if counts change. **Do not edit `modules/**`.** If a module test breaks, report the exact test, assertion and new expected value as BLOCKED-ON hadoop-engineer (or domain-engineer); that is expected and will be routed.

## Constraints

- No network, AWS or downloads; no whole-disk `find`; leave no background process. Run sbt in the foreground; do not wait on background notifications.
- No stage, commit or push.
- Report guard blocks verbatim; do not retry a blocked command in any reworded or narrowed form. Keep Markdown, `.*` regexes and the test-marker path out of Bash command text. macOS has no `timeout`.

## Validate and report

- `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`: exit code, per-module counts, `markTestRun` hash (or the exact failing module tests, if any, for routing).
- An item table; files created and modified; the `docs/agents.md` §7 contract.
