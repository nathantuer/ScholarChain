# Review R-ER-D1-3 (code-reviewer, read-only re-review, offline scope), 2026-11-17

**Verdict: REQUEST-CHANGES.** 0 BLOCKER, 0 MAJOR, 1 MINOR (new), 3 NIT. This is an AI verdict, not human acceptance. The reviewer ran nothing and relied on the orchestrator's check (exit 0, ER 344, `425b1c46…eb20`), corroborated by the test report XML (55 tests, 0 failures).

## Resolved from R-ER-D1-2

| Finding | Status | Evidence |
|---|---|---|
| MINOR-A | resolved | `Adjudication.scala:635-637,673-677`. All md1 inputs are tied to the prior. |
| H16 Q2 | resolved for codes; see MINOR-B | `:629-634`. The pipeline always emits an `AUTHORITATIVE_DIFFERENT*` code for an authoritative DIFFERENT. `LLM_O8_REFUSED` is retired. |
| NIT-A | resolved | ER.md:1372-1390, 1464-1485 and 692-699 are consistent with the code. |
| NIT-B | resolved | `:586-603`. Template caching is safe and fails closed. |
| NIT-C | resolved | no non-ASCII bytes; the `cp()` helper is exact; the duplicate scan is iterative. |
| NIT-D | resolved | `:258-259` |
| Scope | met | |

## New findings (owner: entity-resolution-engineer)

- **MINOR-B:** the `authoritativeViolation` feature branch (`:576-579`) treats any `exactId.* = -1` as authoritative.
  - Work features include the supporting `repo-url` namespace (`Features.scala:320,444`; `ExactIds.scala:70-71`), so a legitimate LLM_ELIGIBLE work pair with differing repository URLs becomes unsendable, with a false routing-integrity error.
  - This contradicts H16 ("authoritative-ID restriction"), ER.md §4.2 and ER.md:1333-1334 and 1468-1469.
  - Fix: count only authoritative namespaces, failing closed on an unknown key; test it; update the docs.
- **NIT-E:** `EXACT_DIFFERENT_<NS>` (authoritative only) is not a signal for the predicate. A directly built shape passes; the pipeline cannot produce it.
- **NIT-F:** `adjudicate` does not check that `candidate.candidateId` is in `prior.provenance.sourceRecordIds`.
- **NIT-G:**
  - the 8k `deepAnswer` assertion is vacuous (the extra key already forces a Left);
  - `buildRequest` accepts any template, while `adjudicate` accepts only the loaded one.

## Policy questions for the human

- **Q1:** `er-adjudication-map-v1` changed without a version bump. Interim answer: O16, frozen at the first ER-D2 run, like the prompt.
- **Q2:** should a supporting-namespace DIFFERENT block LLM routing? Interim answer: O16, no; authoritative only, and unknown namespaces fail closed.
- **Q3:** O15 P2 needed annotating as superseded by H16. Done in the decision register.
