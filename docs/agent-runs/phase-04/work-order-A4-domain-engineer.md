# Work order A4: domain-engineer (Phase 4, package A: repairs and the identifier namespace)

**Owner:** domain-engineer. **Scope:** `modules/core/**` only. No other agent is editing files.

Read:
- `CLAUDE.md`, `docs/agents.md`, `.claude/agents/domain-engineer.md`;
- `docs/agent-runs/phase-04/prompt.md`, `decision-register.md` (P4-2, P4-3), `A2-report-and-verification.md`, `A3-report-and-verification.md`, `review-A-code-reviewer.md`;
- `datasets/schemas/semantic-scholar-identifiers.md` (read-only);
- `datasets/schemas/phase4-fixtures.md` (read-only).

## 1. Review repairs (each needs a test)

- **m1:** `BlockingKeys.titlePrefix` must return `Left` (never a key with an empty value) when no usable title word remains after folding. Add adversarial Unicode tests: a title made only of combining marks, only format characters, only short words, and only punctuation.
- **m2:** `AbstractRefs` must reject `.` and `..` path segments (and their percent-encoded forms, if the URI rules allow them) in the input URI and in the reference. Test: `file:///in/../etc/x` must not count as under `file:///in`.
- **n3:** make the OpenAlex abstract field name consistent between CONTRACTS.md:607 and AbstractRefs.scala:28.
- **n4:** add a test that runs normalization and blocking under a non-ROOT default locale (for example `tr` and `az`). Restore the default locale in a `finally`.
- **n5 (P4-2 boundary):** in MatchCandidate validation, reject feature names that would carry entity-resolution decisions. At minimum reject names equal to, or ending in, `score`, `decision`, `threshold`, `confidence`, `probability` or `match`, using whatever precise rule you document. Document it in CONTRACTS.md and test it.

## 2. P4-3: the Semantic Scholar namespace

The A3 evidence is **unverified**: the formats were read with WebFetch, and no evidence record exists because both size checks got HTTP 429.

- **Do not** add Semantic Scholar-specific recognition or normalization based on unverified formats.
- Check whether `core` can already **preserve and report unsupported identifiers**, meaning an external identifier whose namespace is unknown or unsupported (for example `CorpusId:…`, a 40-hex S2 paper ID, an unknown `ids` key). The identifier must be kept as an opaque, labelled value with its raw namespace and raw value, never discarded silently, and never turned into a stable-ID input or a match key.
- If `core` lacks this, add the smallest additive contract:
  - for example, a documented `UnsupportedIdentifier` shape, or a reject/report reason code, usable by Hadoop job 2 (external normalization) and job 3 (identifier extraction);
  - include tests and an example fixture.
- Document in CONTRACTS.md that Semantic Scholar recognition is deferred until the human verifies the formats (a human decision item).
- Give no stable-ID formula for this.

## 3. Not in scope

- No changes to accepted Phase 3 semantics, IDs, vectors or fixtures.
- No new stable-ID formula.
- No edits outside `modules/core/**`.

## Verification

Run `sbt -batch core/scalafmtAll`, then `sbt -batch check`. Report:
- the exit code, the per-suite counts and the `markTestRun` line;
- the accepted-fixture diff, which must leave existing files unchanged.

Do not stage, commit or push. Report with the `docs/agents.md` §7 contract. If blocked, report BLOCKED-ON at once; do not wait.
