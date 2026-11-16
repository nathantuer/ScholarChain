# Work orders HX2 (hadoop-engineer) and DS5 (dataset-engineer): R16 fixes

Authorized by the human 2026-11-13 ("Fix, then sliced reviews"; "Hadoop's ORCID rule is the reference"). Run one after the other; each is the only editing agent while it runs. **Edit and Write tools only for every file change** (no `sed`, `awk`, `perl` or script edits; DS5 may rerun the existing generators after editing them with Edit). Preserve all uncommitted work. No network, AWS, downloads, commit or push. No core, contract or stable-ID change. Run sbt in the foreground (`testOnly` first, full check last); do not wait on background notifications; do not edit while a check runs. Keep the full check under 500 s. Report guard blocks verbatim; never retry a blocked command. Keep Markdown, `.*` regexes and the test-marker path out of Bash text. macOS has no `timeout`. Finish with `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"` and the `docs/agents.md` §7 contract with an item table and test names.

Input: `review-R16-sliced.md` (findings and the orchestrator's routing notes).

## HX2: hadoop-engineer (`modules/hadoop/**`), 120 minutes hard

In this order (most important first; stop at the budget with the item table):
1. **S3-MAJOR-1:** crafted local-runner test of job 3's mapper `SCHEMA_FAILURE`, identical-copy merge and differing-copy `RECORD_CONFLICT` paths (rejects, counters, output).
2. **S4-1:** DBLP `ee` carrier match with Java `regionMatches(true, …)` semantics (as core's `stripPrefixIgnoreCase`); test with `httpſ://doi.org/…`.
3. **S1-3b routing:** key `RECORD_PATH_MISMATCH` rejects by file location; test that it cannot knock out a valid record of the iD in its path; test the masked excerpt is what the job writes (S1-3a).
4. **S3-MINOR-1:** read Crossref `relation` IDs as job 2 does (non-string values); test. **S3-NIT-1:** emit an `ids.openalex` occurrence equal to the record ID (one line per occurrence); test. **S3-NIT-2:** the unreachable `ids.doi` fallback returns an error instead of a wrong path.
5. **S4-2:** counter bounds from named lists including `IDENTIFIER_OCCURRENCE_LINES` (job 2 total 111; verify and pin job 1's bound too); HADOOP.md.
6. **Tests:** S2-MINOR-1 (scanner parameters: unclosed last record with no root, 14-byte name, custom root, full split range on the ORCID fixtures), S2-MINOR-3 (non-first `ee` WORK_ID, strip branch, invalid DOI `ee`), S3-MINOR-2 (curated-agreement gaps), S4-3 (non-canonical branches and negative controls), S1-4 (DS4 fixture through `orcid-normalize`; ORCID `SCHEMA_FAILURE` and `OVERSIZE_RECORD`), S5-MINOR-2 (ORCID and job 3 retention and reject counts), S5-MINOR-3 (manifest entries on the shared Phase 4 run).
7. **Docs and small code:** S1-1 (correct the prefix text; zero-record counter for ORCID inputs), S1-2 (fixed reason texts for ORCID parse and name errors, or documented residual), S2-MINOR-2 (document or test the DBLP occurrence fail-closed path), S4-4/S4-5/S6-NIT-4 (stated differences; stale `Identifiers.scala:37-41`; the scaladoc "doi and orcid" claim vs code), S4-7 (numeric JSON ORCID: diagnose or count), S5-MINOR-1/4 and S5-NIT-1..5 (HADOOP.md and Scaladoc: non-canonical section, job graph, run order, report lists, partition section, `reject-v1` text, policy-label constant, test comment), S2-NIT-1..4, S1-5..7, S3-NIT-3/4.

## DS5: dataset-engineer (`datasets/**`), 60 minutes hard

1. **S6-MINOR-1:** check non-canonical forms for every core namespace of ORCID group-level external IDs, as Hadoop does (`OrcidNormalizer.scala`, read only); update `orcid.md`; tests (for example an `arXiv:`-prefixed arxiv value).
2. **S6-MINOR-2:** skip a blank or missing group-level external-ID value, as Hadoop does; tests; `orcid.md`.
3. **S6-NIT-1/2:** read only the first `activities-summary`/`works`/`external-ids` container, and strip exactly one leading `/` from the ORCID path, as Hadoop does; tests. **S6-NIT-3:** type-check sidecar `record_ids`; an end-to-end test of the mismatch error.
4. **S4-6:** schema notes name the real counter (group `ScholarChain.NonCanonicalId`, names `<SOURCE>:<namespace>`).
Do not change which fixture records are valid or malformed; if one would change, stop and report.
