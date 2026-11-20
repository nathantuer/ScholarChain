# Work order ER-AR: entity-resolution-engineer, ER-A repairs from review R-ER-A

**Authorized by the human 2026-11-15** (`prompt.md` §1 step 8: route defects back to the owner). Owner: entity-resolution-engineer, the only editing agent running. It repairs the existing ER-A code. **Extend and fix it; do not rewrite it.**

## Rules

- **Budget:** 60 minutes wall-clock, hard. Run `date` at the start and after every 3-4 edits. When over budget, stop and return FAILED or BLOCKED-ON, stating what is done and what is not.
- **Writes:** only `modules/entity-resolution/**`, with Edit or Write. Never write any `gold-set/labels/` path.
- **Off limits:** no network, no AWS, no new dependency. Leave no background process. Do not stage, commit or push. Report guard blocks verbatim and never retry them. Keep Markdown and `.*` out of Bash command text.
- **Machine note:** the full check currently takes about 1500 s, because the machine is slow for reasons outside the code. Run it once, at the end, in the foreground.

## Read first

- `docs/agent-runs/phase-05/review-R-ER-A.md` (the findings, with file:line references).
- `work-order-ER-A-entity-resolution-engineer.md` §4.
- `modules/entity-resolution/ER.md`.

## Items

1. **MAJOR-1: K1 conflict groups must block exact acceptance.**
   - `ExactDecisions` and `ExactPolicy` take the K1 `ConflictReport`, or an equivalent set of blocked group keys, as an input.
   - When a pair's *shared* authoritative value lies in a K1 conflict group, the pair is never ACCEPTED on the exact path. Choose one rule, document it in ER.md §5.1 and test it:
     - **CONFLICT**, with reason codes `EXACT_ID_CONFLICT_GROUP` and the group key; or
     - **no exact decision**, with reason `EXACT_SAME_IN_CONFLICT_GROUP`.
     - The orchestrator recommends CONFLICT, so that the evidence surfaces for review and in outputs.
   - Required test: the a/b/c scenario from the review (works sharing DOI X; a has arXiv P1, c has P2, b has none). Neither (a,b) nor (b,c) may be ACCEPTED, and (a,c) stays CONFLICT. Add the researcher-level analogue (shared ORCID; OpenAlex A disagreeing in the group).
2. **MINOR-2: confusables.**
   - Apply the confusable mapping **before** case folding, with a map that covers capital look-alikes (Cyrillic А В Е К М Н О Р С Т Х and the lowercase forms, Greek capitals).
   - Remove `ν → v`, or map Greek capital Ν to N before folding, so that "Νick" equals "Nick" and never "Vick".
   - Keep the rule that a wholly non-Latin token is unchanged.
   - Tests: "Νick" equals "Nick" and differs from "Vick"; Cyrillic capitals inside a Latin token; a wholly Cyrillic name unchanged.
3. **MINOR-3: INVALID encoding.**
   - Do not put INVALID on the negative scale.
   - Either encode the comparison states categorically in features (for example `exactId.<ns>.state` plus separate indicator features), or keep SAME = 1, DIFFERENT = -1, MISSING = 0 and **omit** the feature for INVALID, adding the reason code `EXACT_INVALID_<NS>`.
   - Document the encoding in ER.md as binding for ER-B, and test it.
4. **MINOR-4: multi-valued identifiers.**
   - Researcher-level authoritative namespaces (ORCID, OpenAlex A, Semantic Scholar author) and OpenAlex W: when one entity carries two or more distinct values, add the reason code `EXACT_MULTI_VALUED_<NS>`, and **do not ACCEPT on the exact path** on the strength of that namespace alone. Document this; DOI and arXiv may stay multi-valued.
   - Tests.
5. **MINOR-5: evidence in the decision.**
   - Record the matching normalized values, for example as reason codes `EXACT_SAME_<NS>:<value>` or a documented equivalent. A value is public scholarly identifier data, not personal data beyond the ID.
   - Record the source records that supplied them: cite the supplying `am1:`/`sw1:` and the occurrence or source record references in `provenance.sourceRecordIds`, as far as core validation allows. Otherwise document a sidecar plan for ER-B2.
   - Tests.
6. **MINOR-6: run selection.**
   - `CuratedIndex.load` takes an explicit Hadoop run (`run=<run>` / snapshot) and reads only that run's directories. It reports the other runs it found and did not read.
   - Duplicate candidate IDs: either an error, or reported with counts; never dropped silently.
   - Report blank-line counts.
   - Tests.
7. **MINOR-7: missing tests.**
   - Index building from `AuthorMention` (`orcid`, `sourceAuthorIds` OpenAlex A) and from `WorkRecord` (`doi`, `arxivId`, OpenAlex W).
   - INVALID with one valid side.
   - A K1 member missing the other namespace is not a disagreement.
   - `levelOf(MentionPersonRecord)`.
   - A repository SAME beside an authoritative SAME (the repository adds a supporting code only).
   - Determinism under permuted inputs (shuffled identifier values and shuffled candidate and occurrence order give byte-identical output).
8. **NITs 8–10:** fix them where cheap (`.git` before `/tree/…`; old GitLab paths), otherwise document them in ER.md §3.4 and §4.1.
   - Semantic Scholar paper versus corpus disagreement: document it as a latent false-CONFLICT risk, and do not make it a conflict pair; `s2-paper` and `s2-corpus` DIFFERENT must not count against each other.
   - "JP DOE", `Jr.` and the four-digit trailing token: document.

## Validate

1. `sbt -batch "entityResolution/test"`.
2. Run once, in the foreground:

   ```
   sbt -batch check > <scratchpad>/er-ar-check.log 2>&1; echo "sbt exit=$?"
   ```

## Report

The §7 contract, plus:
- the item table: finding → change → test names;
- every new version label (a behaviour change to `er-exact-policy-v1` or `er-compare-norm-v1` before first use may keep the label if documented; state your choice);
- the exact test counts;
- the check result: exit status, time and hash.
