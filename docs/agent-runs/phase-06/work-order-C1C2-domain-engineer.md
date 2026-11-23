# Work order C1C2: domain-engineer, Phase 6 core contracts (DP-4 inputs and DP-6 outputs)

**Authority:** G6-0, DP-4 and DP-6 (`docs/agent-runs/phase-06/decision-register.md`, 2026-11-21). Read it first, then README.md :1249-1348 (Phase 6), :640-668 (graph model), :2247-2295 (Spark layout), and `modules/core/CONTRACTS.md` (§3 stable IDs, §4 pairs, §4.4 undated works, §5, §6, §9.1 change policy).

**Offline only. Owner:** domain-engineer, the only editing agent running. Writes only `modules/core/**`.

Every addition is a core contract: code, validator, JSON codec, tests, and a `CONTRACTS.md` section marked "approved 2026-11-21 (G6-0, DP-4/DP-6)", except the two new ID formulas, which are marked "proposed, pending independent review (G6-0)". Add a change-log entry (§11). Do not change any existing formula, record or field set except `ResearcherMetrics`, which gets a schema version 2 (item 7) under §9.1.

## Part C1: DP-4 (inputs Phase 6 reads)

1. **`ResolutionLayout`** (version `er-layout-v1`, D4-2). It renders the existing entity-resolution layout, unchanged: `{root}/derived/entity-resolution/run=run-<uuid>/` for run ID `run1:<uuid>`, and the subfolders `match-decisions/`, `resolved-decisions/`, `canonical-researchers/`, `authorships/`, `resolved-works/`, plus the file names `run-manifest.json`, `summary.json`, `coverage.json`, `conflict-groups.json`, `cluster-report.json` and `_RUN_COMPLETE.json`. Check the existing layout against `modules/entity-resolution/ER.md` §11.2 and §13.5 and the writer code in `modules/entity-resolution` (read only). Validate the root with the same rules as `CuratedLayout.validateRoot`.
2. **Reading rule** (D4-3), in `CONTRACTS.md` §6: a reader of a JSON Lines record folder (curated or entity-resolution) requires `_SUCCESS` and reads every non-hidden regular file whose name ends in `.jsonl.gz`. Names starting with `_` or `.` are not data. No part-file name is required. Add a pure helper that selects data files from a listing of names, with tests.
3. **Run completion marker** `RunComplete` (format `run-complete-v1`, file `_RUN_COMPLETE.json`, D4-4). Fields:
   - `format`, `runId`, `stage`, `parentRunIds` (sorted), `policyVersions` (map), `codeVersion`;
   - `files`: entries `RunCompleteFile(path, bytes, sha256, records: Option[Long])`, where `path` is relative to the run folder, uses `/`, is sorted byte-wise, and covers every file of the run except the marker itself. `records` is the line count for JSON Lines files and `None` otherwise.
   - **No timestamps**, so equal outputs give equal markers.
   - Pure functions: build a marker from a file listing; verify a listing against a marker, returning every mismatch (missing, extra, size, hash, count). Rules for writers, in `CONTRACTS.md`: the marker is written last, after every `_SUCCESS`; on a local filesystem by a temporary file plus rename; on S3 as the last object. A reader refuses a run folder without a valid marker.
   - Canonical JSON (`Json.canonicalLine`), one line plus `\n`.
4. **`ResolvedWork` v1** (D4-6): promote the entity-resolution record `er-resolved-works-v1` (ER.md §13.2) into core **with the same wire format and meaning**: `sourceWorkId`, `schemaVersion`, `recordWorkId`, `resolvedWorkId`, `clusterSourceWorkIds`, `matchDecisionIds`, `policyVersion`, `runId`. Add a validator equivalent to the schema checks of `scholarchain.er.resolve.ResolvedWorks.errors` (read the ER code; do not edit it), a frozen example, and the `field-sets.json` entry. Add a test that a line in the existing entity-resolution format parses with the core codec and re-encodes to the same canonical bytes. Write that line by hand in the test, from the ER.md schema; do not read real run outputs.
5. **Discovery rule** (D4-5), in `CONTRACTS.md`: Phase 6 takes explicit roots and run IDs, never "latest", and checks, before reading:
   - `_SUCCESS` in every input folder;
   - that the entity-resolution run manifest records the given Hadoop run ID (name the manifest field: read the ER writer);
   - the expected policy versions;
   - the `_RUN_COMPLETE.json` marker.
   - Any failure stops the run and writes no output. This is a documented contract; the Spark code implements it.

## Part C2: DP-6 (Phase 6 outputs)

6. **`TimeWindow`** value type: `label`, `startYear`, `endYear`, both inclusive, with start ≤ end. The label is exactly `w<start>-<end>` with 4-digit years. The label `all` is reserved for tables that are not windowed. Document the D6-4 defaults:
   - comparison windows `w<minYear>-2015`, `w2016-2020`, `w2021-<maxYear>` (1985 and 2026 on the sample);
   - the headline window `w<minYear>-<maxYear>`;
   - the optional query window `w2015-<maxYear>`.
   - The outer bounds come from the dated works of the input and are recorded in the run manifest. A comparison window that would be empty or inverted is omitted and reported.
   - Approved §4.4: undated works are excluded from every window and counted.
7. **`ResearcherMetrics` schema version 2** (§9.1: a new version, a frozen example directory, a `field-sets.json` entry; the v1 codec is kept and the reader dispatches on `schemaVersion`). It is v1 plus:
   - `windowLabel`;
   - `maxTeamWorkIds` (sorted, distinct, at most 20);
   - `maxTeamWorkIdsComplete`;
   - `maxTeamWorksRef: Option[String]` (absolute URI, required when not complete);
   - `ambiguousCoauthorLinks: Long`;
   - `bridgeMeasure: Option[BridgeMeasure]`;
   - `identityStatus: IdentityStatus`.
   - **Hard validator rules:**
     - P_r ≥ 1; C_r ≤ W_r; T_r ≥ 0; M_r ≥ 0; A_r = T_r / P_r (relative tolerance 1e-9); A_r ≤ M_r;
     - `maxTeamWorkIds` is non-empty and its entries are valid work IDs;
     - `windowLabel` matches the window years;
     - coreness ≥ 0 when present;
     - `ambiguousCoauthorLinks` ≥ 0.
   - **Not a validator rule:** `W_r - ambiguousCoauthorLinks <= T_r` (a counted diagnostic, D6-2).
8. **Metric definitions** (D6-2), written into `CONTRACTS.md` exactly, with windows w = [s, e] and works(r, w) = the dated resolved works with a year in w on which r has an authorship:
   - `teamSize(work)` = the maximum `authorCount` over the work's source records (`MentionAuthorship.authorCount`): author positions, resolved or not;
   - N_r = the researchers joined to r by a `COAUTHORED_WITH` edge of window w. Edges come only from Hadoop mention pairs inside one source record, mapped to researchers through authorships, with self-pairs dropped and aggregated per `PairConsolidation` (§4.3, §4.5);
   - P_r = |works(r, w)|; C_r = |N_r|; T_r = Σ over works(r, w) of (teamSize − 1); A_r = T_r / P_r; M_r = max over works(r, w) of (teamSize − 1), with `maxTeamWorkIds` = the works attaining it; W_r = Σ over x in N_r of jointPublicationCount(r, x, w); `excludedUndatedWorkCount` = r's undated works.
9. **Duplicated author slots** (D6-3), written into `CONTRACTS.md`:
   - A slot is (resolved work, author position). For researcher r and work k, take r's coauthor links on k, group the partners by the slots they hold on k, and count (group size − 1) for every group larger than 1.
   - `ambiguousCoauthorLinks(r, w)` = the sum over works(r, w).
   - Each `COAUTHORED_WITH` edge also carries `ambiguousWorkCount`: its works on which either side's partner slot is shared.
   - Nothing is merged or dropped. Each duplicated slot gives one `IntegrityViolation` with code `DUPLICATE_SLOT_SPLIT_IDENTITY`.
   - **Do not change `CoauthorEdge` v1.** Put `ambiguousWorkCount` in the graph edge record of item 10, as a property.
10. **Graph node and edge tables.** Reuse `GraphNode` and `GraphEdge` v1 unchanged where they fit, and document the property keys used per node and edge type:
    - nodes: researcher (with `identityStatus`), work, topic, venue, institution, author mention;
    - edges: `AUTHORED`, `RESOLVES_TO`, `HAS_TOPIC`, `PUBLISHED_IN`, `AFFILIATED_WITH`, `COAUTHORED_WITH` (with `jointPublicationCount`, first and last year, `supportingWorkIds` or `supportingWorksRef` as §5.2 already requires, `windowLabel`, `ambiguousWorkCount`).
    - Graph edge IDs use the existing `ge1:` formula.
11. **New records, schema version 1**, each with `schemaVersion`, `policyVersion`, `provenance`, a validator, a frozen example and a `field-sets.json` entry:
    - `ComponentMembership(researcherId, windowLabel, componentId, componentSize, isLargest)`: `componentId` = the smallest member researcher ID, byte-wise.
    - `ComponentSummary(windowLabel, researchers, components, largestComponentSize, largestComponentFraction, singletons)`.
    - `CommunityMembership(researcherId, windowLabel, communityId, communitySize, algorithm, iterations, converged)`: `communityId` = the final label, a member researcher ID.
    - `CrossCommunityEdge(edgeId (ce1), windowLabel, communityA, communityB, jointPublicationCount)`: communityA < communityB.
    - `BridgeMetric(researcherId, windowLabel, measure: BridgeMeasure, value, parameters: Map[String,String], definitionRef)`, with `BridgeMeasure` = `CROSS_COMMUNITY_DEGREE`, `COMMUNITIES_CONNECTED`, `PARTICIPATION_COEFFICIENT`. Definitions in `CONTRACTS.md`:
      - cross-community degree = the number of r's neighbours in another community;
      - communities connected = the number of distinct communities among r's neighbours, excluding r's own;
      - participation coefficient = 1 − Σ_c (k_rc / k_r)², over unweighted neighbour counts k_rc per community c, with k_r = the degree; 0 when k_r = 0.
      - Limits: these depend on the community method, and they are not betweenness.
    - `Coreness(researcherId, windowLabel, coreness, algorithm)`.
    - `PathEvidence(pathId (pe1), windowLabel, sourceResearcherId, targetResearcherId, status: PathStatus, hops: Option[Int], researcherIds, edgeIds (ge1 or ce1, one per hop), shortestPathCount: Option[Long], maxHops, tieBreak)`, with `PathStatus` = `FOUND`, `NO_PATH_DIFFERENT_COMPONENT`, `NOT_FOUND_WITHIN_H`, `SAME_RESEARCHER`, `UNKNOWN_RESEARCHER`. Consistency rules per status (for example `FOUND` ⇒ hops = |researcherIds| − 1 ≥ 1, ending at source and target).
    - `PathLengthEstimate(windowLabel, componentId, componentSize, sampledSources, seed, maxHops, averagePathLength, effectiveDiameter90, hopHistogram: Map[Int,Long] or a sorted vector of pairs, truncated)`.
    - `TemporalChange(researcherId, fromWindow, toWindow, metric, fromValue: Option[Double], toValue: Option[Double], delta: Option[Double], comparabilityNote)`.
    - `SemanticSummary(summaryId (ss1), windowLabel, subjectType: SummarySubjectType, subjectId, text, textRef: Option[String], evidenceIds, metricsUsed: Map[String,String], templateVersion)`, with `SummarySubjectType` = `RESEARCHER`, `COMMUNITY`, `PATH`, `WORK`, `TOPIC`.
    - `IntegrityViolation(code, windowLabel, entityIds, detail)`: document the initial codes (`DUPLICATE_SLOT_SPLIT_IDENTITY`, `MENTION_WITHOUT_WORK`, `EDGE_ENDPOINT_MISSING`, `UNDATED_WORK_EXCLUDED`, `WEIGHTED_DEGREE_EXCEEDS_POSITIONAL`); the set is open.
    - `LoadManifest(target: LoadTarget, format, runId, files: Vector[LoadFile(path, sha256, bytes, records)], schemaVersions: Map[String,Int])`, with `LoadTarget` = `NEPTUNE`, `DYNAMODB`, `S3_VECTORS`, `S3`.
    - Add the enums `IdentityStatus` (`CLUSTERED`, `SINGLETON_UNDECIDED`, `SINGLETON`, defined per D4-7: two or more mentions; a lone mention with an UNRESOLVED or CONFLICT decision; otherwise), `BridgeMeasure`, `PathStatus`, `SummarySubjectType` and `LoadTarget`, with wire codecs like the existing enums.
12. **Stable IDs** (new kinds, `hash-v1`, §3.1, version 1 only; add them to `IdKind` and the validators):
    - `pe1:` = `H(scholarchain/pe1; windowStartYear, windowEndYear, policyVersion, sourceResearcherId, targetResearcherId, status wire value, list(researcherIds))`. Path order is kept: a path from s to t is not the reversed path.
    - `ss1:` = `H(scholarchain/ss1; subjectType wire value, subjectId, windowStartYear, windowEndYear, templateVersion, textHash)`, where `textHash` is §3.2's text hash, as in `ch1:`.
    - Add tests: equal inputs give equal IDs, every input changes the ID, and invalid inputs are rejected.
    - Mark both "proposed, pending independent review (G6-0)".
13. **`GraphLayout`** (version `graph-layout-v1`): `{root}/graph/<family>/type=<type>/window=<label>/run=run-<uuid>/`, with family in `nodes`, `edges`, `metrics`, `path-evidence`, `semantic-summaries`, `integrity-violations`, `load-manifests`, `exports`.
    - Types: `researcher`, `work`, `topic`, `venue`, `institution`, `author-mention`, `authored`, `resolves-to`, `coauthored-with`, `has-topic`, `published-in`, `affiliated-with`, `researcher-collaboration`, `components`, `component-summary`, `communities`, `cross-community-edges`, `bridges`, `kcore`, `path-length`, `temporal`, `neptune-csv`, and so on.
    - Plus `run-manifests` and `_RUN_COMPLETE.json` at `{root}/graph/run=run-<uuid>/`.
    - Colon-free, rendered and validated like `CuratedLayout`. Document the reconciliation with README :2279-2293 (`run=` versus `run_id=`, and the colon-free convention).
14. **Parquet mapping**, in `CONTRACTS.md`. Phase 6 writes these records as Parquet:
    - column names = JSON field names;
    - Int → int32, Long → int64, Double → double, Boolean → boolean, String and enums (wire value) → string;
    - `Option` → nullable; `Vector` → array; `Map` → map of string to string, unless the record says otherwise;
    - `Provenance` → a struct with its JSON fields.
15. **Neptune CSV** (Gremlin bulk-load format), in `CONTRACTS.md`:
    - vertex files with `~id,~label` plus typed property columns (`name:String`, `publicationCount:Long` and so on);
    - edge files with `~id,~from,~to,~label` plus typed columns;
    - `~id` = the node's stable ID or the `ge1:` edge ID; `~label` = the `GraphNodeType` or `GraphEdgeType` wire value;
    - one header row; RFC 4180 quoting; UTF-8.
    - List the exact columns for the Researcher and Work vertices and the `COAUTHORED_WITH` and `AUTHORED` edges. Others may follow the same rule.

## Tests and validation

- Tests for every new codec (round trip, frozen example), validator (one positive case, and one negative case per rule), ID, layout and the marker build and verify functions. Use generated inputs with a fixed seed where the existing suites do.
- Run `sbt -batch "core/scalafmt; core/Test/scalafmt"` once at the end. Then run `sbt -batch "core/test" > <scratchpad>/c1c2-test.log 2>&1; echo "sbt exit=$?"`, at most 3 times. Check with `ps` that no other sbt JVM is running before each run.
- Do **not** run `sbt check`; the orchestrator runs it. Note that other modules compile against core: run `sbt -batch "entityResolution/compile; hadoop/compile; sparkAnalytics/compile; tests/Test/compile"` once at the end and report it.

## Rules

- **No labels:** never open `gold-set/labels/` or the private queue root.
- **Off limits:** every module other than core, build files, staging or committing, `pkill`, `timeout`.
- **Budget: 90 minutes of editing, hard.** Run `date` at the start and after every 5 edits. At the budget, stop and return a partial report: what is done, what is not, and the state of the tests.
- **Guard blocks:** report verbatim; never retry them.
- **Report:** the report contract in `docs/agents.md` §7, and a list of every `CONTRACTS.md` section added or changed.
