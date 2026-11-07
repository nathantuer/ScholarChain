# Work order: domain-engineer, Phase 3 dispatch 03

**Owner:** domain-engineer. **Level:** L1. **Scope:** `modules/core/**` only.

Read first: `CLAUDE.md`, `docs/agents.md`, README "Entity linkage policy", "Core data model" and "Research graph model" (README lines 516-668), README Phase 3 including "Required stable ID principles" (lines 1051-1105), the Phase 3 prompt (`docs/agent-runs/phase-03/prompt.md` §6-§8), and **the shared contract `docs/agent-runs/phase-03/shared-contract.md`**, which you must follow. dataset-engineer builds `datasets/**` in parallel against the same shared contract. Do not edit outside `modules/core/**`. If the shared contract must change, return BLOCKED-ON orchestrator.

Build state: `core` depends on uPickle (`Versions.upickle`) and, after dispatch 01, on `com.typesafe:config` (`Versions.typesafeConfig`, HOCON). Tests use MUnit. Scalac runs with `-Wunused:all -Werror`, and scalafmt is checked in `sbt check`. Use only these libraries. If you need another one, return BLOCKED-ON build-engineer; do not work around it.

## 1. Domain records (immutable, Scala 3)

Create immutable records (final case classes, or opaque types where they help) for: WorkRecord, AuthorMention, CanonicalResearcher, AuthorshipRecord, PublicationTeam, CoauthorPairCandidate, CoauthorEdge, ResearcherMetrics, Venue, Institution, Topic, Provenance, MatchDecision, GraphNode, GraphEdge, EvidenceItem, EvidenceBundle, QueryPlan, AnswerClaim, AnswerResponse. Also add a **RunManifest** record, because the README's run-ID principle requires an immutable run manifest.

- Start from the README's field lists (lines 556-636). "The exact fields may differ, but identifiers, versioning, provenance, uncertainty, time windows, and serialization tests are mandatory" (README line 638). Every README field must be present, or its replacement documented. Fields you add must be documented.
- MatchDecision must preserve every item in README lines 539-550 (source record ID, candidate target ID, features, rules fired, model or prompt version when applicable, confidence, decision, reason codes, timestamp, run ID).
- CoauthorEdge must carry the graph window and policy version needed by its ID, plus `jointPublicationCount`, `firstCollaborationYear`, `lastCollaborationYear`, and supporting work IDs or a stable pointer to them (README line 664).
- ResearcherMetrics and other windowed records expose the time window (README line 666).
- AnswerClaim's `verificationStatus` is the enum, not a free string, and AnswerClaim keeps `uncertainty`.
- Every record carries a `schemaVersion` and either is, or carries, a `Provenance` meeting shared contract S4. Where a record does not obviously need provenance (QueryPlan, AnswerResponse), give it provenance anyway, or document how it is traced (for example through the run ID and evidence IDs). Do not leave it implicit.
- Graph node classes and edge types from README lines 642-662 are enums (`Researcher`, `AuthorMention`, `Work`, `Venue`, `Institution`, `Topic`, `TextChunk`, `DatasetSnapshot`; `AUTHORED`, `RESOLVES_TO`, `COAUTHORED_WITH`, `PUBLISHED_IN`, `AFFILIATED_WITH`, `HAS_TOPIC`, `DERIVED_FROM`, `SUPPORTED_BY`).

## 2. Enums

SourceType (shared contract S1 wire values), MatchOutcome (`ACCEPTED`, `REJECTED`, `UNRESOLVED`, `CONFLICT`, exactly as README line 530), EvidenceType, CollaborationMetric, QueryOperation, VerificationStatus. Choose the members of EvidenceType, CollaborationMetric, QueryOperation and VerificationStatus from the README's research questions and runtime sections (for example coauthor breadth, maximum team size, direct collaboration, shortest paths, components, communities, bridge researchers, temporal change, topics, institutions; README line 465). Document each member. JSON wire values are fixed strings; unknown values are rejected on read.

## 3. Stable IDs

Implement one function per ID kind, each deterministic, documented and tested: work, researcher, coauthor edge, chunk or profile, graph edge, evidence, run. Follow README lines 1089-1096 exactly:

- **Work ID:** namespace plus authoritative source ID when available (shared contract S2 namespaces, with your documented per-namespace normalization: for example DOI lower-casing and prefix stripping). Document the fallback when no authoritative ID exists, and version it.
- **Researcher ID:** canonical external identifier when validated (ORCID with a correct ISO 7064 MOD 11-2 check digit), otherwise a versioned ScholarChain identity ID. Document exactly what the versioned identity is derived from, and its stability limits.
- **Coauthor edge ID:** hash of the canonical ordered researcher IDs plus graph window plus policy version.
- **Chunk or profile ID:** hash of entity ID, source version, document type, ordinal when needed, and text hash.
- **Graph edge ID:** hash of edge type, canonical endpoints (canonical order for undirected edge types such as `COAUTHORED_WITH`), policy version, and source evidence (define what "source evidence" means as a hash input, for example the sorted, deduplicated evidence or work IDs).
- **Evidence ID:** define it (README Phase 3 line 1076 lists evidence IDs) from the evidence item's identifying inputs.
- **Run ID:** timestamp-independent and unique (for example a random UUID v4 rendered with a fixed prefix), stored with an immutable RunManifest. The generator must be injectable so tests are deterministic.

For each hashed ID, document and test: the exact byte encoding of the inputs, which must be unambiguous (for example length-prefixed UTF-8 fields, so that `("ab","c")` and `("a","bc")` differ); Unicode normalization (for example NFC) and whitespace rules; the hash (SHA-256 from the JDK) and its rendering (lowercase hex, with any truncation and the collision assumption stated); the ID's prefix and version tag (for example `ce1:`), so that a formula change produces a new version tag rather than silently changing IDs; and a validator (regular expression or parser) that rejects malformed IDs.

Write all formulas, encodings, normalization rules, versioning, collision assumptions and determinism guarantees in **`modules/core/CONTRACTS.md`**. These formulas need **human sign-off** (matrix gate). Mark them "proposed, awaiting human sign-off".

## 4. Undirected pair canonicalization (define once)

One function, used by CoauthorPairCandidate, CoauthorEdge, the coauthor edge ID and undirected graph edge IDs. Order by a documented total order on researcher IDs (for example unsigned byte-wise UTF-8 comparison, which is locale-independent). A self-pair (equal IDs) is rejected. Validation **rejects** a record whose stored pair is not in canonical order; it does not silently swap it. Provide a documented consolidation rule for duplicate pairs (for example a pure function that merges candidates for the same canonical pair: counts add, first year is the minimum, last year is the maximum, work IDs are unioned and sorted) and test it.

## 5. Validation

Pure validation returning accumulated errors (no exceptions for invalid input; no new libraries). Reject at least: missing provenance, or provenance missing an S4 field; a confidence outside [0, 1], or NaN or infinite; an unsupported schema version; a malformed stable ID; an undirected pair in the wrong order, and self-pairs; any window or record whose start year exceeds its end year (including `firstCollaborationYear > lastCollaborationYear` and a `ResearcherMetrics` window). Add sensible checks for required non-empty fields, identifier syntax (DOI, ORCID check digit, OpenAlex ID forms), counts that must not be negative, and internal consistency (for example `jointPublicationCount` of at least 1, and no more than the number of supporting works when they are listed in full). Document every rule.

## 6. JSON serialization

Use uPickle only. Define ReadWriters for every record and enum. Fix and document the wire conventions: camelCase field names; how `None` is written (state what uPickle 4.4.3 actually does for `Option` fields and freeze it); how defaults are written; enums as strings; and maps with string keys. Freeze representative versioned JSON wire examples as files under `modules/core/src/test/resources/contracts/` (at least one per record type), and test each one three ways: parse, then validate (valid examples must pass); re-serialize to the exact frozen bytes, using a canonical rendering you choose and document; and round-trip equality. Add negative fixtures: an unknown enum value, an unsupported schema version, missing provenance, and a wrong pair order.

## 7. Configuration loader

Versioned HOCON through Typesafe Config.

- `modules/core/src/main/resources/reference.conf` holds `scholarchain.config-version` and safe **local** defaults only where justified: for example a local run mode, or log level. **No** bucket names, endpoints, thresholds, model IDs, AWS account IDs, graph windows or bridge-algorithm parameters as defaults in code or in `reference.conf`. These are required keys, supplied by an environment configuration file or an environment variable. A missing required key gives a clear error naming the key and its environment variable.
- Typed config records cover at least: storage (raw, curated and derived bucket names; shared contract S3 key `scholarchain.storage.raw-bucket`), graph (window start and end year, policy version), entity resolution (thresholds), bridge algorithm (parameters), runtime (model IDs and endpoints). Validate the values: start year not greater than end year; thresholds in [0, 1]; non-empty names; a supported config version. Reject an unknown or unsupported `config-version`.
- Environment-variable overrides: a documented, explicit mapping (for example `SCHOLARCHAIN_STORAGE_RAW_BUCKET` to `scholarchain.storage.raw-bucket`), with a written precedence order, for example: explicit environment variable > `-Dconfig.file` or another explicitly given file > `reference.conf` defaults. The loader takes the environment as an injected `Map[String, String]`, so tests never read the real environment. No secrets in configuration; secrets are referenced by ARN only, and none are needed in Phase 3.
- Add an example environment configuration under test resources (for example `local-example.conf`) with obviously non-real placeholder values.

## 8. Tests (MUnit, under `modules/core/src/test/scala`)

Meaningful tests, not placeholders. Cover: record validation; provenance requirements; stable-ID determinism (the same inputs give the same ID, across repeated calls, and with frozen expected values); stable-ID versioning (a version change gives a different ID, and old-version IDs are still recognized by the validator, or are rejected with a clear message, as documented); encoding ambiguity (the length-prefix case); Unicode normalization; pair canonicalization with reversed input order, self-pairs and duplicate-pair consolidation; invalid year windows; confidence boundaries (0, 1, -epsilon, 1+epsilon, NaN, infinity); unsupported schema versions; JSON serialization, deserialization and round trips; the frozen contract examples; configuration defaults, precedence (environment over file over reference) and invalid configuration (missing required key, bad version, inverted window, threshold out of range). Use property-style loops over generated inputs only with a fixed seed.

## 9. Verification and report

- Run `sbt -batch check` and paste the exit code, the per-suite test counts from the MUnit output, and the `markTestRun` line. **Compilation alone is not success.** Report the exact number of tests run, passed, failed and skipped.
- dataset-engineer may run sbt near the end of its run. If sbt fails because another instance holds the lock, wait and rerun once, and report it.
- The orchestrator reruns everything itself (`docs/agents.md` §8.2); your report is treated as unverified.
- Do not stage, commit or push.
- In your report (contract `docs/agents.md` §7), also include: the list of records and their schema versions; every stable-ID formula; the pair canonicalization rule; the configuration precedence and the environment variable mapping; two or three representative frozen JSON examples, pasted verbatim; the downstream modules affected; and the formulas needing human sign-off.
