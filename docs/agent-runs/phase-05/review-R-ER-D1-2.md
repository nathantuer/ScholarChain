# Review R-ER-D1-2 (code-reviewer, read-only re-review, offline scope), 2026-11-17

**Verdict: REQUEST-CHANGES.** 0 BLOCKER, 0 MAJOR, 1 MINOR (new, not a regression), 4 NIT. This is an AI verdict, not human acceptance. The reviewer ran nothing and relied on the orchestrator's check (exit 0, ER 336, `2762c18f…a939`). 47 tests, matching the +19 count.

## Resolved from R-ER-D1

| Finding | Status | Key evidence |
|---|---|---|
| MAJOR-1 | resolved | `Adjudication.scala:187-231`. Escape-decoding, iterative, fail-closed. No duplicate gets through, and no valid answer is rejected. |
| MINOR-1 | resolved | `:575-577`; O8 is still safe (`:589-591`). See Q2. |
| MINOR-2 | resolved | Code-point cut (`:474-476`), `truncatedFields`, `limitsVersion`. ASCII canonical JSON, so hashing is lossless. |
| MINOR-3 | resolved | `:434-446`. The reviewer found no remaining way for untrusted text to leave the data block. |
| MINOR-4 | resolved | `Suite:146-164,313-326,399-412` |
| MINOR-5 | resolved under O15 | `AdjudicationProvenance` (`:365-380`). Core MatchDecision has no proper field (`Records.scala:259-274`). |
| NIT-2..5 | resolved | The non-case class closes `fromProduct`. The `requestSha256` binding is tested. |
| NIT-1 | **recurs** | see NIT-A |
| Scope | met | no wiring, no core or build change |

## New findings (owner: entity-resolution-engineer)

- **MINOR-A: `adjudicate` does not tie `candidate` and `ctx` to `prior`** (`Adjudication.scala:576-587`).
  - A mismatched candidate produces a valid decision about the wrong pair.
  - If `ctx.runId != prior.runId`, the md1 differs from the prior's. The decision then escapes the O15 P1 one-decision-per-md1 rule and contradicts ER.md:1442-1443.
  - Fix: return a Left on a pair or run-ID mismatch, or assert that `decisionId == prior.decisionId`, and test it.
- **NIT-A:** the ER.md escapes text is lost again at 1370-1371 and 1386. ER.md:1449-1451 contradicts :1452-1457 and the code (an AUTH_DIFF prior with ACCEPT gives a Right).
- **NIT-B:** `adjudicate` does not check `templateSha256`, `promptVersion` or `candidateKind` against the loaded template and the candidate. `AdjudicationRequest` is a public case class.
- **NIT-C:** missing tests for a `\u`-escaped surrogate-pair key against a raw emoji key, and for about 8k nesting depth. Invisible test literals should be written as `\u` escapes.
- **NIT-D:** `jsonTrim` runs before the length check. Trivial.

## Policy questions for the human

- **Q1:** the prompt template's sha changed under the same v1 label (`aaf453b2…3f8f`). This is consistent with the ER-AR and ER-C2 precedents, but it has no §1 amendment note. Acknowledge it, and freeze v1 from ER-D2's first recorded run?
- **Q2:** O8 asymmetry. An AUTH_DIFF prior with ACCEPT gives an UNRESOLVED Right; REJECT or ABSTAIN gives a Left. The branch is unreachable from the pipeline. Should every answer give a Left?
- **Q3:** persisting the provenance sidecar is a gate for ER-D2 (CLAUDE.md rule 6).
- P1, P3 and P4 are still pending under O15.
