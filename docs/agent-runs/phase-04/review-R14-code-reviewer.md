# Review R14 (code-reviewer, read-only): targeted re-check of CD3 and DS3 (2026-11-13) — INCOMPLETE

**Status: FAILED (budget overrun, §8.3).** 45-minute budget; the orchestrator checked in when the timer fired. **No verdict.** No defect found in what was checked except one NIT. No files written; no commands run.

## Coverage

| Item | Result |
|---|---|
| R13a-MINOR-1 (`ClaimedWork` scaladoc) | FIXED (`PersonRecord.scala:12-19` matches CONTRACTS.md:886-891) |
| R13a-NIT-1 (§5.9, §11.11 wording) | FIXED |
| CD3 `PersonRecordSuite` `openalex` `I` test | NOT VERIFIED |
| M1 `java_strip` equals Java `Character.isWhitespace` | VERIFIED (excludes U+00A0, U+2007, U+202F, U+0085, U+180E; Java 17+) |
| M1 read paths | VERIFIED (`parsers.py:389, 602, 622, 624`; Python `strip()` only on non-identifier fields) |
| M1 tests fail on revert | VERIFIED (gap: NIT-1) |
| NIT-1 `starts_with_java_ci` | VERIFIED |
| NIT-2 carrier and whitespace tests | VERIFIED |
| M2 `parsers.py` comment block | VERIFIED |
| M2 schema-note sections and generator text match the code | NOT VERIFIED (tests only check the heading exists) |
| M3 `validate_manifest.py` normalized comparison cannot accept a wrong ID | NOT VERIFIED |
| NIT-3 `crossref.md` prefixes; `test_fetch.py` | NOT VERIFIED |
| No fixture outcome or byte changed | Not independently verified (DS3 claim; `CommittedSamplesTest` pins the non-canonical set) |

## Findings

| ID | Owner | Finding |
|---|---|---|
| R14-NIT-1 | dataset-engineer | `test_normalization.py:224` tests only part of `JAVA_WHITESPACE`; U+2001, U+2002, U+2004, U+2005, U+2009 untested. The set itself is correct (`parsers.py:156-160`). Compare against the full 25-character set. |

## Orchestrator disposition

- Overrun recorded. Third reviewer overrun at a 45-minute budget (R11, R12, R14) with the timer running on real wall-clock time (`caffeinate`), so 45 minutes is too short for these reviews: future review budgets are 90 minutes.
- Under §8.3 the human is asked before another reviewer works on the same paths (an R14b for the unverified rows).
- HP1 (hadoop-engineer, `modules/hadoop/**` only, different paths) proceeds meanwhile; R14b, if approved, runs after HP1.
