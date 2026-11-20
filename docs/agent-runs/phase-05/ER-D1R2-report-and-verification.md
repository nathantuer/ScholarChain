# ER-D1R2: repair of review R-ER-D1-2 under H16 (report and verification)

Assembled by the orchestrator. This is not human acceptance.

## Agent report (summary)

**Status: COMPLETE**, on the gate H16 narrowed: `entityResolution/test` only.

**Timing:** editing ran 21:46:15 to 21:54:46 UTC (about 8.5 of the 30 minutes). No overrun.

**Files modified:**
- `Adjudication.scala`
- `AdjudicationSuite.scala`, 47 → 55 tests (3 removed, 11 added)
- `ER.md` §10.5 and §14

The prompt template, schema resource, core and build are untouched.

| Finding | Change |
|---|---|
| MINOR-A | `adjudicate` returns a Left on a run-ID mismatch with the prior, and on a candidate pair mismatch. A post-build check returns a Left if `decisionId != prior.decisionId`. |
| H16 Q2 | `authoritativeViolation(prior)`: any `AUTHORITATIVE_DIFFERENT*` code, or an `exactId.*` feature equal to -1. All 3 answers get a Left prefixed `LLM_ROUTING_INTEGRITY_ERROR:`. The UNRESOLVED/`LLM_O8_REFUSED` Right is removed; `LLM_O8_REFUSED` is retired and reserved. Tested on the directly built shape (3 codes x 3 answers), the pipeline shapes (4 x 3), and an exactId feature without a code. |
| NIT-B | The request's promptVersion, templateSha256, candidateKind, schema version and limits version are checked against the loaded template, the candidate and the constants. |
| NIT-A | The ER.md escape table is spelled out in hex code points; §14.4 now matches the code. |
| NIT-C | Tests for a surrogate-pair escaped key against a raw emoji key, and for 8000-deep nesting. Invisible literals are rewritten with a `cp(0x...)` helper. |
| NIT-D | The length check runs before `jsonTrim`. |

**Agent assumptions:**
- the routing-integrity check runs before base ineligibility;
- an `exactId` DIFFERENT feature counts as an authoritative violation;
- the "loaded template" is `PromptTemplate.load()`.

**Deviations:**
- **The Edit and Write tools turn a typed backslash-u escape into the literal character** (the agent's observation; there was a tool error message). So:
  - the tests use `cp(0x...)` rather than `\u` literals, which departs from the letter of NIT-C;
  - ER.md spells the escapes in hex.

  This is worth recording for future work orders.
- One compile-failure rerun of `entityResolution/test`: an unused import under -Werror.

**Harness note:** after the agent's report was delivered, a "stalled" notification arrived for it. The modification times of all 3 files (15:53:45 to 15:54:44 CST) predate the start of my check, so no edit was lost or made afterwards.

## Orchestrator verification (§8.2, monitored per H16)

- **Path check:** exactly the 3 reported files changed. No gold-set path. No sbt process left.
- **Full check:** `sbt -batch check > <scratchpad>/orch-er-d1r2-check.log 2>&1`, 15:55:28 to 16:06:09 CST (629 s). **sbt exit=0.**

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | entity-resolution | 344 (was 336) | 0 |
  | hadoop | 257 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=425b1c462f9c9ebbdfaa61daebbede75d691c79f2c053b1dc6c8d7cd3d7eeb20` over 364 files. The hash at build load was the same.
- **Stop-hook refusal:** while this check was running, the Stop hook refused one turn. Its own `sbt check` started late, after waiting for the hook's lock, and timed out; it wrote no failure record. My check, now complete, makes the marker current.

## Next

- Re-review R-ER-D1-3 (read-only). This is the H16 gate before ER-D2.
