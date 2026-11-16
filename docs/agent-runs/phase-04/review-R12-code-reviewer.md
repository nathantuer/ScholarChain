# Review R12 (code-reviewer, read-only): DS1 and HX1 (2026-11-12/13) — INCOMPLETE

**Status: FAILED (budget overrun, §8.3).** 45-minute budget; the orchestrator checked in when the timer fired and the reviewer returned a partial report. **No verdict** (APPROVE withheld because check 5 is unverified). No blocking defect found in what was checked. No files written; no commands run.

## Coverage

| # | Check | Result |
|---|---|---|
| 1 | No §2-valid value listed as malformed; one defect per malformed record; non-canonical fixture valid after normalization | **Pass** (check characters recomputed by hand; Phase 3 Crossref record now correctly malformed) |
| 2 | `parsers.py` normalization matches core §2 exactly | **Partial**: correct for all current fixtures, narrower than §2 (MINOR-1, MINOR-2) |
| 3 | R4-MINOR-4 records have only an invalid ORCID; Hadoop keeps the work | **Pass** (`SourceNormalizerSuite.scala:223-243, 342-356`; `SourcePipelineSuite.scala:167-168, 251-271`) |
| 4 | HX1 changes explained by the new records; gzip test not weakened | **Pass on reading** (arithmetic consistent; gzip still exact, filtered to the valid file's 7 IDs); not compared line by line with the old text |
| 5 | Synthetic labels; manifest and sidecars; generator reproduction | **Mostly not verified** (only the two ORCID Phase 4 sidecars and XML headers checked) |

## Findings

| ID | Owner | Finding |
|---|---|---|
| MINOR-1 | dataset-engineer | Dataset validator ORCID handling is narrower than core §2: `normalize_bare_orcid` (`parsers.py:126-132`) only folds a final `x` (no URL-prefix strip, no 16-character compact form); author ORCID URLs (`parsers.py:84, 336`) accept only upper-case `X` and a case-sensitive `https?://orcid.org/`. No current fixture affected. |
| MINOR-2 | dataset-engineer | DOI not lower-cased after prefix stripping (`parsers.py:348, 475-481`; CONTRACTS.md:82). Validation unaffected; stored values can differ from core normal form; upper-case DOI not flagged non-canonical. |
| NIT-1 | hadoop-engineer | `SourcePipelineSuite.scala:234` comment ("9 authorships of 6 works") probably stale after OpenAlex line 7. |
| NIT-2 | hadoop-engineer | Kept R4-MINOR-4 works not checked for an empty `issues` list (`SourceNormalizerSuite.scala:228-243, 346-356`). |

## Orchestrator disposition

- Overrun recorded. Second reviewer overrun in a row (R11, R12). Contributing causes: review scopes too large for 45-60 minutes, and machine sleep (R11's wall clock was about 7.6 h).
- The human is asked (§8.3) to approve finishing R11 and R12 with narrower continuation reviews and larger budgets.
- MINOR-1 and MINOR-2 are routine dataset-validator conformance fixes to core §2 (already approved as normative, D1 item 5); recommended for a short dataset-engineer follow-up together with the R11 findings for domain-engineer.
