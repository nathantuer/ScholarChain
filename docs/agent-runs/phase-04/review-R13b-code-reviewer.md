# Review R13-b (code-reviewer, read-only): DS2 (2026-11-13)

**Verdict: REQUEST-CHANGES.** 0 BLOCKER, 0 MAJOR, 3 MINOR, 3 NIT, all dataset-engineer. Inside budget. No files written; no commands run.

`normalize_orcid` and `normalize_doi` match core §2 (`parsers.py:134-190` vs `Namespaces.scala:57-108`); every ORCID/DOI read path uses them; the carrier rule is sound; version bump and 0925/0926 split correct; tests meaningful (gaps NIT-2).

| ID | Finding |
|---|---|
| M1 | The stated "no strip" exclusion is false at three read paths that call Python `str.strip()` (`parsers.py:535, 554, 326`): Python's whitespace set includes U+00A0, U+2007, U+202F, U+0085, which core does not strip and rejects (CONTRACTS.md §2.0; the note at :102-103 requires Python producers to reject exactly this set). Example: a DOI ending in NBSP passes the validator but fails core. Surrounding whitespace in XML text is also never flagged non-canonical. Fix: strip only Java `isWhitespace` (or nothing) per path, stated, with tests. |
| M2 | The URL-carrier non-canonical rule is documented only in code (`parsers.py:118-126`); HP1 needs a schema note to cite. `orcid.md:59` overstates ("applies the full core §2 rules"); `crossref.md:30` omits author ORCID; `parsers.py:112-114` claims valid-after-normalization values are never malformed (false for whitespace and the OpenAlex bare-DOI case). |
| M3 | `source_record_id` now returns normalized IDs for Crossref and ORCID (`parsers.py:424, 447, 537, 569`), but `fetch_sample.py:361, 386, 415` writes raw DOIs into real-sample sidecars and `validate_manifest.py:648-651` compares them; a future real Crossref fetch with an upper-case DOI would fail validation. Latent. |
| NIT-1 | Prefix matching stricter than Java `regionMatches(true, …)` for U+0131 and U+017F (theoretical; validator stricter). |
| NIT-2 | Untested: surrounding-whitespace exclusion; `http://` and `dx.doi.org` carriers canonical in DBLP `ee`/OpenAlex `doi`. |
| NIT-3 | `crossref.md:27` "any `https://doi.org/` or `doi:` prefix" vs core's exactly one of five prefixes. |

Disposition: routed to DS3 (dataset-engineer) after CD3 (domain-engineer text fix for R13-a); one short targeted re-check covers both; then HP1. The OpenAlex bare-DOI point stays open for the human.
