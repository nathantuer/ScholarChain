# Work orders CD3 (domain-engineer) and DS3 (dataset-engineer): R13 fixes

Authorized by the human 2026-11-13 (fix orders before the main Hadoop work). Run one after the other; each is the only editing agent while it runs. Edit/Write only (DS3 may rerun the existing generators after editing them with Edit). Preserve all uncommitted work. No network, AWS, downloads, commit or push. Run sbt in the foreground; do not wait on background notifications; do not edit while a check runs. Report guard blocks verbatim; never retry a blocked command. Keep Markdown, `.*` regexes and the test-marker path out of Bash text. macOS has no `timeout`. Finish with `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"` and the `docs/agents.md` §7 contract.

## CD3: domain-engineer (`modules/core/**` only), 30 minutes hard

Input: `review-R13a-code-reviewer.md`. Text and one test; no behaviour, ID, fixture or vectors change.
1. R13a-MINOR-1: `PersonRecord.scala:12-15` scaladoc for `ClaimedWork.externalIds`: any core §2 namespace in normal form; only work-namespace IDs (`doi`, `arxiv`, `dblp`, `openalex` W) become `CLAIMED_WORK_ID`/`RELATED_WORK_ID` occurrences; others stay on the person record. Check every other scaladoc and comment in core for the old wording.
2. R13a-NIT-1: CONTRACTS.md:889 and §11.11 (:1765): "openalex with a letter other than W"; add one claimed `openalex` `I` case to `PersonRecordSuite`.

## DS3: dataset-engineer (`datasets/**` only), 60 minutes hard

Input: `review-R13b-code-reviewer.md`. Do not change which fixture records are valid or malformed; if one would change, stop and report.
1. M1: at every read path, strip only Java `Character.isWhitespace` characters (or nothing), matching core's `String.strip` + §2.0 rejection; values with NBSP-class characters must be rejected as core does. Flag surrounding whitespace as non-canonical where it is stripped. State the rule per path. Tests (NBSP, U+2007, U+202F, U+0085, ASCII space around ORCID path, ORCID work DOI and DBLP `ee`).
2. M2: write the URL-carrier non-canonical rule into the schema notes HP1 will cite (`orcid.md`, `crossref.md`, `openalex.md`, `dblp.md`, and the generated `phase4-fixtures.md` via the generator); correct `orcid.md:59` and `parsers.py:112-114` so they are true (name the exceptions: surrounding whitespace, the OpenAlex `doi` URL requirement).
3. M3: keep `source_record_id` and sidecar `record_ids` consistent: either compare normalized against normalized in `validate_manifest.py`, or make `fetch_sample.py` write the normalized form, and update `crossref.md:50`; test with an upper-case DOI.
4. NIT-1 (match Java `regionMatches(true, …)` folding for the prefixes, or document the stricter behaviour), NIT-2 (tests for `http://`/`dx.doi.org` carriers being canonical in DBLP `ee` and OpenAlex `doi`), NIT-3 (`crossref.md:27`: exactly one of the five core prefixes).
