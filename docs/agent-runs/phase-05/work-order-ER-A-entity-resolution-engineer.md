# Work order ER-A: entity-resolution-engineer, normalization, exact identifiers, conflicts

**Authorized by the human 2026-11-15** (`prompt.md` §4 "ER-A"; decision register H1–H14, O1–O6). Owner: entity-resolution-engineer, the only editing agent running.

## Rules

- **Budget:** 75 minutes wall-clock, hard. Run `date` at the start and after every 3-4 edits. When over budget, stop and return FAILED or BLOCKED-ON, stating what is done and what is not.
- **Writes:** only `modules/entity-resolution/**`, with Edit or Write. Never write any `gold-set/labels/` path. No change to core, hadoop, `tests/**`, build files, `prompts/**` or docs outside the module.
- **Off limits:** no network, no AWS, no new library dependency. Leave no background process. Do not stage, commit or push.
- **Guard blocks:** report them verbatim and never retry. Keep Markdown and `.*` out of Bash command text (known over-block B10).
- **Reading:** use the Read and Grep tools.

## Read first

- `CLAUDE.md`, `docs/agents.md` §3.4.
- `docs/agent-runs/phase-05/decision-register.md` (H1–H14, O1–O7).
- README.md lines 516-550 (linkage policy) and 1200-1248 (Phase 5).
- `modules/core/CONTRACTS.md`:
  - §2 identifier normalizers: `ids/Namespaces.scala`;
  - §2.2–2.3 text and blocking normalizers: `normalize/TextNormalization.scala`;
  - §3 stable IDs, including lines 296-421 and 385-394 (name equality is not identity; DBLP-PID equality is banned for mentions);
  - §5.3 `MatchCandidate`;
  - `MatchDecision`: line 542, validation 1109-1140;
  - §5.8 `ExactIdentifierOccurrence` (K1: entity resolution groups by `<namespace>:<value>` and decides conflicts);
  - §5.9 `PersonRecord`.
- Code: `model/Records.scala` (`MatchDecision` :252, `Provenance` :27, `CanonicalResearcher` :109), `model/Enums.scala` (`MatchOutcome` :48), `ids/StableIds.scala` (md1 :491), `validation/Validation.scala` (MatchDecision :740), `layout/CuratedLayout.scala` (`JsonLinesFiles`).
- `modules/hadoop/HADOOP.md:2083-2126`: candidate kinds and features `hadoop-preliminary-features-v1`.

## Deliverables

1. **`modules/entity-resolution/ER.md`** (module design document; the start of the D07 package):
   - versions;
   - conventions O1, O3 and O5, stated as rules;
   - the authority class of each namespace;
   - how a missing value differs from a negative value;
   - the conflict rule.
   - Keep it factual. ER-B to ER-E will extend it.
2. **Comparison normalization**, version label `er-compare-norm-v1`, entity-resolution-local per O2:
   - Unicode NFKC, case folding and diacritic folding.
   - A small, documented confusable map (for example Cyrillic and Greek look-alikes of Latin letters).
   - Punctuation and whitespace.
   - Title markup: reuse core `title-norm-v1`; do not duplicate it.
   - Names:
     - "Last, First" versus "First Last" order;
     - initials, including dotted and run-together forms;
     - hyphenated given names;
     - the DBLP numeric disambiguation suffix (for example `" 0001"`), which is removed for comparison only.
   - DOI: reuse core `normalizeDoi`, which already handles prefixes.
   - Output a structured parsed name (given tokens, family tokens, initials), not just one string.
3. **Exact-identifier rules**, version `er-exact-id-v1`. Each one validates, normalizes and compares, and returns a typed result:
   - **Namespaces:**
     - DOI, arXiv, ORCID (with checksum) and OpenAlex (W and A): reuse the core normalizers.
     - **Semantic Scholar**, entity-resolution-local:
       - paper ID: 40-character hexadecimal;
       - `CorpusId:<n>` / corpus integer;
       - author ID: digits;
       - `semanticscholar.org/paper/...` and `/author/...` URL forms.
     - **Repository URL**, entity-resolution-local:
       - scheme normalized to `https`; host lower-cased; `www.` stripped;
       - trailing `/`, `.git`, query and fragment removed;
       - for known forges (github.com, gitlab.com, bitbucket.org), canonical `host/owner/repo`, case-folded where the forge is case-insensitive;
       - other hosts: the path case is kept.
     - Document every rule with an example.
   - **Authority classes:**
     - Work-level authoritative: DOI, arXiv, OpenAlex W, Semantic Scholar paper.
     - Researcher-level authoritative: ORCID, OpenAlex A, Semantic Scholar author.
     - Repository URL is *supporting*, not authoritative, because many papers share one repository. It can never produce ACCEPTED or CONFLICT on its own.
   - **Per-namespace comparison result for a pair:**
     - `SAME`;
     - `DIFFERENT`: both present, and the normalized value sets are disjoint;
     - `MISSING`: absent on either side. This is **not** negative evidence;
     - `INVALID`: a value that fails validation. It is reported and never treated as a match.
   - Report which namespaces have no source data in the current curated inputs as "coverage unavailable" (H5). Do not pretend.
4. **Conflict detection and exact path**, version `er-exact-policy-v1`:
   - **CONFLICT:** at least one authoritative namespace is SAME and at least one other authoritative namespace (of the same entity level) is DIFFERENT. Reason codes name the namespaces.
   - **ACCEPTED, path `exact-id`:** at least one authoritative SAME, no authoritative DIFFERENT, and the pair is not otherwise blocked by a conflict.
   - **Everything else:** no exact decision. It goes on to scoring in ER-B.
   - Authoritative DIFFERENT alone is strong negative evidence for ER-B, not an automatic REJECT. Document the DOI-versions caveat: a preprint and the published version have different DOIs.
   - **K1 grouping over `ExactIdentifierOccurrence`:** group by `<namespace>:<value>`. A group is a conflict group when its members disagree in another authoritative namespace. Produce a deterministic, sorted conflict report type.
5. **Decision construction (O1):** build v1 `MatchDecision` records:
   - md1 via core `StableIds`;
   - `rulesFired` holds `path:exact-id` and the rule IDs;
   - `mc1:` cited in `provenance.sourceRecordIds`;
   - `policyVersion` from the policy;
   - `runId` and `decidedAt` injected, never read from the clock inside the logic;
   - every built decision checked with the core validator in tests.
6. **Input indexing:** a reader that builds deterministic in-memory indexes from a local curated root: candidates; mention, work and person identifiers; exact-identifier occurrences. Use core types and `JsonLinesFiles` only; there is no dependency on hadoop. Keep it small; ER-B will extend it.

## Tests (MUnit, module-local; at least 40 meaningful tests, none of them non-null-only)

- **Unicode:** NFKC (full-width), combining versus precomposed characters, confusables, case.
- **Name order and initials:** "Doe, J." = "J. Doe"; "J.-P." versus "Jean-Pierre"; DBLP suffix; particles left unchanged and documented.
- **Every namespace:** valid and invalid forms, URL forms, case, whitespace, prefixes; ORCID with a bad checksum; Semantic Scholar 39 and 41 hex characters; a repository URL with and without `.git`.
- **Missing versus different:** each state.
- **Conflict matrix:** DOI SAME with arXiv DIFFERENT gives CONFLICT; ORCID SAME with OpenAlex-A DIFFERENT gives CONFLICT; repository URL alone gives neither; a cross-level combination gives no conflict.
- **K1 conflict groups:** deterministic order.
- **Decisions:** MatchDecision validity, md1 stability, determinism (the same input twice gives byte-identical serialized output).
- **No DBLP-PID-equality tokens** in any feature, rule or reason code (CONTRACTS.md:393).

## Validate

1. `sbt -batch "entityResolution/test"` (use the actual sbt project name from build.sbt).
2. The full check, in the foreground:

   ```
   sbt -batch check > <scratchpad>/er-a-check.log 2>&1; echo "sbt exit=$?"
   ```

   It must stay under 600 s; it was 543–555 s at HX8. Keep the tests fast, with no large fixtures. If it goes over 600 s, report it; do not trim other tests.

## Report

The §7 contract, plus:
- the deliverable table with file paths and test names;
- the versions introduced;
- any assumption about the contracts;
- anything that needs another owner (BLOCKED-ON with evidence);
- the exact test counts and the check result: exit status, time, and the markTestRun hash.
