# Review R15-a (code-reviewer, read-only): HP1 ORCID normalizer and non-canonical counting (2026-11-13) — INCOMPLETE

**Status: FAILED (budget overrun, §8.3).** 90-minute budget; partial report on check-in. **No verdict.** No BLOCKER or MAJOR in the files read. No files written; no commands run.

## Findings (hadoop-engineer unless noted)

| ID | Finding |
|---|---|
| MINOR-1 | Non-canonical / malformed-DOI rule equals the validator only on committed samples: the validator reads every `common:external-id` at any depth and matches the type case-sensitively (`parsers.py:617, 622`); Hadoop reads only group-level `external-ids` and lower-cases the type (`OrcidNormalizer.scala:329, 345`). They can disagree both ways (DOI only inside a work-summary; type `DOI`). `Identifiers.scala:12, 27-29` claims equality. Fix: align one side (which side is the reference is a routing decision) or document the difference with a disagreeing fixture. |
| MINOR-2 | ORCID reject excerpts (first 240 characters, `Common.scala:348-352`) can include `personal-details` names for records without their own `xmlns` declarations (fixture style); real dumps normally not. DBLP excerpts already carry author names; whether ORCID rejects must mask names is a human policy decision (CONTRACTS §5.9 "Personal data" covers only `PersonRecord`). |
| NIT-3 | The `unspecified` sentinel for a missing relationship collides with a literal source value `unspecified`; `self` matched case-sensitively (`OrcidNormalizer.scala:115, 342, 364, 369`); §5.9 says relationships are verbatim. |
| NIT-4 | `rawNamespace` and `givenNames`/`familyName` stored stripped although §5.6/§5.9 say "as the source gives it"; not stated as deviations. |

Confirmed: only names, employer names, group external IDs, claimed-work title and year read (keywords never read); DTD and external entities off; non-work claimed IDs never become occurrences; relationship mapping matches §5.8/§5.9; org IDs → UNSUPPORTED_NAMESPACE; check order matches the validator for MISSING_KEY, MALFORMED_KEY, RECORD_PATH_MISMATCH, MALFORMED_DOI.

## Not reviewed

Generalized `DblpRecordScanner` (split safety), DBLP regression (`DblpXmlInputFormat`, `DblpRecordParser`), non-canonical counting in jobs 1 and 2, new reject codes in HADOOP.md, all four test suites, end-to-end once-each rejection (KeyPolicy interaction).
