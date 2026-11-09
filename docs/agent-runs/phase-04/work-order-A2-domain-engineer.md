# Work order A2: domain-engineer (Phase 4, package A)

**Owner:** domain-engineer. **Scope:** `modules/core/**` only. No other agent is running.

Read: `CLAUDE.md`, `docs/agents.md`, README "Phase 4" (lines 1107-1198), and README Phase 5 and 6 (lines 1200-1300), which consume these records: Phase 5 "against … Phase 4 MatchCandidate records"; Phase 6 "Hadoop author-paper outputs", "Map Hadoop pair candidates onto canonical researcher IDs". Also read `docs/agent-runs/phase-04/prompt.md` and `decision-register.md`, `modules/core/CONTRACTS.md`, and `docs/agent-runs/phase-03/human-gate.md` (§5a; R3-N1 under F7).

**Hard rules:**
- Every change is **additive**. Do not change the fields, meaning, IDs or validation of any accepted v1 record (CONTRACTS.md §9.1: the pre-acceptance exception has ended).
- New stable-ID formulas are marked **"proposed, awaiting human sign-off"** (matrix gate). Add them to a new §10 sign-off block (for example §10.2, "Phase 4 proposals"), and to vectors that the independent Python vector script also computes.
- No new libraries. Existing `ScholarChainConfig` loading must keep working unchanged for existing configuration files.

## 1. P4-1: pre-entity-resolution records (new, `schemaVersion` 1, with field sets pinned in `field-sets.json`)

Phase 4 runs before any researcher exists, so these records are keyed on author mentions (`am1:`) and works. Proposed shapes follow; refine them, but keep the README semantics.

- **Mention-level publication team** (README :1150): one per retained work, with the work ID, the **ordered** author-mention IDs (by position), the author count, the year (optional), and provenance.
- **Mention-level authorship ("author-paper")** (README :1151, "keyed by author mention and work ID"): mention ID, work ID, 1-based position, year, provenance.
- **Mention-level coauthor pair candidate** (README :1152-1154): the two `am1:` IDs in canonical order (reuse `Pairs`, the one canonicalization rule); both author positions; work ID; year; the **team size**, so later phases can filter large teams without re-reading teams (P4-9); provenance.
  - One record per unordered pair per work: a team of n authors gives exactly n(n−1)/2 records before consolidation.
  - Define consolidation (if any) without dropping information. Phase 6 maps these onto researchers.
- **`MatchCandidate`** (README :1147; consumed in Phase 5):
  - a candidate kind (at least mention-to-mention for researcher identity, and work-to-work);
  - the two compared record IDs, in canonical order where the kind is symmetric;
  - the sorted, distinct block keys that produced the candidate;
  - a deterministic feature map;
  - a **feature-set version**;
  - provenance;
  - **no decision, score or threshold**: those belong to Phase 5 (P4-2).
- **IDs:** a stable ID for each new record that needs one (for example the pair and the match candidate). Define each as a versioned hash per §3.1, documented, validated, vectored, and marked proposed.
- **Validation:** provenance, canonical pair order (reject a self-pair or a wrong order; never swap), `teamSize` ≥ 2 for pairs, positions inside 1..teamSize, unique and ordered mention lists, and no NaN or infinite feature values.
- **Frozen positive and negative fixtures**, as in Phase 3.

## 2. P4-2: shared normalization in `core`

Jobs 1, 2 and 4 must produce `WorkRecord.normalizedTitle`, `AuthorMention.normalizedName` and blocking keys, but `core` validates only that these are non-blank and defines no rule. Define them once, deterministically and documented in CONTRACTS.md:

- **Title normalization:** NFC; markup stripped; case-folded with `Locale.ROOT`; punctuation and whitespace collapsed. State exactly what is removed.
- **Name normalization:** NFC; case-folding; whitespace collapsed. **DBLP disambiguation suffixes (for example `0001`) are preserved, never stripped**: Phase 3 human evidence, "suffixes and alternate names must not be casually stripped or treated as equivalent". Diacritics are kept in the normalized name. If a diacritic-folded or initials form is needed for blocking, it is a **separate, named blocking-key function**, never `normalizedName`.
- **Blocking-key primitives** for job 4: for example a surname plus first-initial key, and a normalized-title prefix or token key. Pure, deterministic, versioned (a key-function version string). Hadoop decides how to use and bound them.
- Tests: Unicode (NFC and NFD inputs give equal output), DTD-entity-decoded text, markup, suffix preservation, empty or blank input rejected.

## 3. P4-6 and P4-8: curated output layout and the JSON Lines envelope

- **Layout:** a pure path renderer that works with any Hadoop FileSystem root URI (`file:///…` locally; `s3a://bucket` later). Shape: `{root}/curated/{record-type}/source={source_key}/snapshot={label}/run=run-<uuid>/`.
  - Source-normalized records use the source and its snapshot label.
  - Derived records (teams, pairs, match candidates) use `source=scholarchain` and `snapshot=run-<uuid>`, per the Phase 3 S3a rule.
  - Colon-free. The same inputs always render the same path.
  - Reconcile this with README :2269 (`works/snapshot=…/run_id=…/`) and the shared-contract S3 layout, and document why.
  - Keep `StorageConfig.prefix`/`runPrefix` unchanged; add new functions.
- **Envelope:** one record per line, in a **single-line canonical JSON** (sorted keys, no insignificant whitespace, UTF-8; define, for example, `Json.canonicalLine`) whose parse round-trips to the same record. Also define:
  - the part-file naming (`part-r-NNNNN.jsonl.gz`), gzip compression, and that line order within a part is sorted by the record's stable ID or key;
  - a `_SUCCESS` marker;
  - a run manifest written per run (reuse `RunManifest` if suitable, or document what Hadoop must write).

  Document these in CONTRACTS.md so Spark (Phase 6) can read them.

## 4. P4-9: configuration (additive)

- Add a separate, additive configuration section for the Hadoop stage, loaded by a new loader (existing configuration files without it keep loading). Include:
  - the oversize-team threshold (detection only: it **flags and counts**, never drops);
  - the maximum block size and the policy name for oversize blocks;
  - the reduce-task or partition count per job, or one default (an explicit partition strategy, README :1162);
  - the output root URI.
- No hard-coded thresholds in code. Use the Phase 3 rules: required keys, environment overrides with the `SCHOLARCHAIN_` mapping, validation errors. Provide a test example config under test resources.

## 5. P4-5: abstract references

- Document exactly what `WorkRecord.abstractTextRef` contains: a reference to the abstract field of the **actual input source record that the run read** (for example the input URI plus record locator plus field path). It is set only when that input record carries an abstract, is never the text, and is null otherwise.
- Add a validator for its syntax.
- State that permission to *use* the abstract follows the source license in the dataset manifest (Crossref abstracts may be under publisher or author copyright), and that no raw archive is implied beyond the input actually read.

## 6. R3-N1

Define which record wins when the ingest version and the entity-resolution-linked version of one `am1:` mention coexist. For example: zone and provenance `sourceType` distinguish them, and the linked version supersedes it in resolved outputs. Document only, unless a validator is clearly needed.

## 7. Verification and report

Run `sbt -batch core/scalafmtAll`, then `sbt -batch check`. `check` now also runs the Python dataset suite, after A1. Report the exit code, per-suite counts and the `markTestRun` line. Report with the `docs/agents.md` §7 contract, plus: each new record and its fields; each proposed ID formula; the layout and envelope; the config keys and their environment variables; the abstract-reference format; and the downstream impact. Do not stage, commit or push. If anything blocks you, report BLOCKED-ON with the exact message; do not wait indefinitely.
