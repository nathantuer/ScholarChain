# Work order ER-B1: entity-resolution-engineer, features, versioned scoring policy, outcomes

**Authorized by the human 2026-11-15** (`prompt.md` §3 items 3–6 and 11, §4 "ER-B"; decision register H1–H14, O1–O7). Owner: entity-resolution-engineer, the only editing agent running. It builds on the verified ER-A code (`ER-A-report-and-verification.md`). **Extend it; do not rewrite it.**

## Rules

- **Budget:** 75 minutes wall-clock, hard. Run `date` at the start and after every 3-4 edits. When over budget, stop and return FAILED or BLOCKED-ON, stating what is done and what is not.
- **Writes:** only `modules/entity-resolution/**`, with Edit or Write. Never write any `gold-set/labels/` path. No change to core, hadoop, `tests/**`, build files, `prompts/**` or docs outside the module.
- **Off limits:** no network, no AWS, no new library dependency. Leave no background process. Do not stage, commit or push.
- **Guard blocks:** report them verbatim and never retry. Keep Markdown and `.*` out of Bash command text.
- **No gold labels exist.** Every weight and threshold in this order is set **a priori**, with a written rationale in `ER.md`. Never claim calibration or tuning. Later tuning may use only the development split and must produce a new policy version (H9).

## Read first

- `modules/entity-resolution/ER.md` and the ER-A sources under `src/main/scala/scholarchain/er/`. These include the ER-AR repairs, which are binding:
  - K1 conflict groups block exact acceptance;
  - the comparison-state feature encoding, in which INVALID is not a negative;
  - multi-valued identifier codes;
  - explicit Hadoop-run selection in `CuratedIndex`.
- `docs/agent-runs/phase-05/review-R-ER-A.md` and `HP5-report-and-verification.md`. Real candidates exist in the HP5 run-A tree in the scratchpad. ER-B1 may use them for a non-committed smoke check; its tests must use synthetic fixtures.
- `decision-register.md` and `decision-packages.md` (DP-1 boundary convention).
- README.md lines 516-550 and 1214-1247.
- `modules/hadoop/HADOOP.md:2083-2126` (preliminary features; a feature that cannot be computed is omitted) and the curated record types in the README-job-7 table (HADOOP.md:2212-2229): `mention-teams`, `mention-authorships`, `works`, `author-mentions`, `source-mention-attributes`, `source-work-attributes`, `institutions`, `venues`.
- `modules/core/CONTRACTS.md` lines 385-394 (name equality is not identity), 1109-1140 (MatchDecision validation) and 1457-1458 (X3).

## Deliverables

1. **Index extension:** extend `CuratedIndex` so that the features below can read team, authorship, venue, affiliation and year data through core types. Missing record types are reported in coverage, not treated as errors.
2. **Feature functions**, version `er-features-v1`. Every feature:
   - is a pure function of the indexed inputs;
   - has a documented definition and range in ER.md;
   - is **omitted when its evidence is missing**, never written as 0 or a negative;
   - records each omission as a reason code `MISSING_<FEATURE>`.

   Feature names in the `MatchDecision` features map use the prefix scheme `name.*`, `order.*`, `coauthor.*`, `affiliation.*`, `exactId.*`, `title.*`, `year.*`, `venue.*`, `citation.*`, `source.*`, `work.*`. No name may assert DBLP-PID equality.

   - **Researcher (MENTION_MENTION):**
     - name similarity: Jaro-Winkler or an equivalent documented measure over the comparison form, the surname compared separately (particles; ER.md §3.4);
     - given and initials compatibility (`NameCompare`);
     - the DBLP homonym suffix relation: same, different or missing. This is source-curated distinguishing evidence; document it, and document the threat to validity that a labeler may use DBLP too;
     - author-order compatibility (positions and relative position, when both are known);
     - coauthor overlap: Jaccard and shared count over the coauthors' comparison keys, excluding the pair itself;
     - affiliation compatibility, where present;
     - ORCID and other external IDs: the ER-A comparison states;
     - year distance;
     - venue compatibility of the two mentions' works;
     - citation-neighbourhood evidence: **defined, always missing in v1 inputs**, and reported as coverage unavailable. Do not fake it;
     - source reliability: a per-source-pair prior constant in the policy, with a written rationale.
   - **Work (WORK_WORK):**
     - normalized-title equality and token Jaccard;
     - a character-level title similarity;
     - year distance;
     - venue compatibility;
     - author-sequence compatibility: ordered surname agreement and the author-count ratio;
     - exact-ID states;
     - source reliability.
3. **Scoring policy `er-v1`** (interim O3: a versioned definition inside the module, not core configuration):
   - **Per kind (researcher, work):** a bias plus a weight per feature, and the score `logistic(bias + Σ w·f)` over the *present* features only.
   - **Thresholds:** `accept`, `reject`, `llmBandMin` and `llmBandMax`, with the invariant `reject ≤ llmBandMin ≤ llmBandMax ≤ accept` checked at construction.
   - **Interim boundary convention** (DP-1 proposal, pending human confirmation):
     - score ≥ accept → ACCEPTED;
     - score < reject → REJECTED;
     - llmBandMin ≤ score < llmBandMax → UNRESOLVED with reason `LLM_ELIGIBLE`;
     - all others → UNRESOLVED.
   - Document every value and its a priori rationale in ER.md, and mark them "not tuned, no gold labels".
   - A pinned digest test over the policy definition: changing any value without changing the version must fail.
4. **Decision pipeline**, with deterministic ordering and paths assigned per O1 (`path:` entry in `rulesFired`):
   1. Work pairs first, then mention pairs, so that mention features can use work links.
   2. **`exact-id`:** the ER-A outcome. ACCEPTED or CONFLICT stops here.
   3. **`deterministic-bibliographic`**, rules documented with IDs:
      - **work ACCEPTED:** normalized titles equal, years equal (both present), author sequences compatible, and no authoritative DIFFERENT;
      - **mention ACCEPTED:** both mentions are on works linked by an accepted exact or deterministic work decision (or on the same `sw1:`), at compatible positions, with compatible names;
      - **mention REJECTED:** two distinct author positions on the same work (`sameWorkId`). Two co-authors of one paper are different people. Document the data-error caveat.
   4. **`probabilistic`:** the scoring policy and thresholds.
   5. **Authoritative DIFFERENT never yields ACCEPTED** on any non-exact path:
      - researcher: ORCID or OpenAlex-A DIFFERENT → REJECTED, reason `AUTHORITATIVE_DIFFERENT`;
      - work: the score is capped so the outcome is at most UNRESOLVED, with reason `AUTHORITATIVE_DIFFERENT_DOI_VERSION_CAVEAT`, because of the DOI-versions caveat.
      - Document both.
   6. **X3, candidate versus verified (H11):**
      - every decision carries exactly one `rulesFired` entry `state:verified` or `state:candidate`;
      - `verified` = an exact-id or deterministic-bibliographic ACCEPTED or REJECTED;
      - `candidate` = a probabilistic outcome, and later LLM outcomes;
      - document it in ER.md as the X3 resolution, which needs no core change.
   7. **Confidence:** the policy score on the probabilistic path. Document that it is an **uncalibrated score**, not a probability. Exact and deterministic paths keep 1.0 (ER.md R4).
   8. Decisions are built and validated through the existing `ExactDecisions` and core-validator machinery, extended rather than duplicated.
5. **Never a silent merge:** a test shows that a high non-ID score with an authoritative researcher-level DIFFERENT gives no ACCEPTED, and that any CONFLICT stays CONFLICT.

6. **Carried from review R-ER-AR** (`review-R-ER-AR.md`):
   - **MINOR-R1 (documentation part):** reword ER.md:257. The K1 block covers a single shared key only. State that the cluster-level conflict re-check in ER-C is binding: no cluster may hold disjoint authoritative values of one namespace.
   - **NIT-R3:** state in ER.md the assumption that every `WorkRecord` and `AuthorMention` identifier value has a matching `ExactIdentifierOccurrence`. If cheap, check it on the HP5 run-A tree, without committing data, and report the counts.
   - **NIT-R4:** when duplicate candidates differ in content, the copy kept must not depend on input order (for example, keep the smallest canonical JSON). It stays reported as an error.
   - **NIT-R5:** fix the broken ordered list at ER.md:184-186.
   - **NIT-R6:** add tests for `openalex:W…` and `openalex:A…` conflict-group hits.

## Tests (MUnit, module-local; at least 35 new meaningful tests)

- Each feature: present, missing (omitted plus the reason code), and edge values.
- Threshold boundaries: exactly accept, exactly reject, exactly band minimum and maximum, just below and above each.
- The policy invariant is rejected at construction; the pinned digest.
- Each path and rule, including work-before-mention ordering.
- The same-work REJECT; authoritative DIFFERENT with a high score; CONFLICT precedence.
- X3 state entries.
- Determinism: shuffled input order gives byte-identical serialized decisions.
- Every decision passes the core validator; no DBLP-PID tokens.

## Validate

1. `sbt -batch "entityResolution/test"`.
2. The full check, in the foreground:

   ```
   sbt -batch check > <scratchpad>/er-b1-check.log 2>&1; echo "sbt exit=$?"
   ```

   It must stay under 600 s (it was 532 s after ER-A). Keep the tests fast.

## Report

The §7 contract, plus:
- the deliverable table with test names;
- the feature table (name, definition, range, missing behaviour);
- the policy values;
- the exact test counts;
- the check result: exit status, time and hash.
