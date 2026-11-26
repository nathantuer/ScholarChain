# R-C9 review (code-reviewer, read-only): verdict REQUEST-CHANGES

Archived by the orchestrator from the reviewer's hand-back. Findings verbatim in substance; full
text retained below.

STATUS: COMPLETE
OWNER: code-reviewer
VERDICT: REQUEST-CHANGES (4 MAJOR, 8 MINOR, 3 NIT, no BLOCKER). Files modified: none. Commands: none.

## MAJOR
- **M1 (storage-engineer)** `ExactRankings.ranked`: eligible researchers with missing metric items
  (`missingMetrics`) or missing values (`missingValues`) are dropped while `complete = true`
  (ExactRankings.scala:247, :274-276, :306-311), contrary to ExactRankings.scala:53-55 and
  STORAGE.md:2757-2759. Test RuntimeReadsSuites.scala:133-149 pins the defect (0 of 3 evaluated,
  complete). Fix: `complete = false` with a reason when `missingMetrics` is non-empty; for
  `missingValues` the same or an explicit, carried "not rankable" exclusion.
- **M2 (domain-engineer; storage follow-up)** RANK_POSITION only "1-based rank position"
  (RuntimeContracts.scala:307-318; CONTRACTS.md:1361) while storage returns `position` and
  competition `rank` (ExactRankings.scala:24-27). Ranking `measure` accepts unrankable keys
  (RuntimeValidators.scala:141-146; ExactRankings.scala:347-349; Phase9ContractSuite.scala:340);
  BRIDGE_SCORE and PARTICIPATION_COEFFICIENT name the same ranking (STORAGE.md:2774). RANKING
  evidence has no typed payload or referent (CONTRACTS.md:1298-1300; Records.scala:306-317;
  Validation.scala:960; ExactRanking never persisted). A VERIFIED RANK_POSITION could cite an
  incomplete or differently filtered ranking; nothing ties the assertion's eligibility filter to the
  ranking's. Fix: define the value precisely; restrict measures; require filter equality; a typed
  ranking record that RANKING evidence resolves to, only a complete ranking supports VERIFIED; a new
  ID kind would need human sign-off.
- **M3 (domain-engineer)** (a) a non-abstained VERIFIED answer may carry reason codes admitting
  missing support (RANKING_INCOMPLETE, INSUFFICIENT_EVIDENCE, IDENTITY_AMBIGUOUS,
  IDENTITY_NOT_FOUND, FILTER_RESTRICTED_METRIC_UNAVAILABLE, SEMANTIC_CONTEXT_ONLY,
  CLAIM_REMOVED_BY_VERIFICATION) (RuntimeValidators.scala:205-234; Validation.scala:1042-1049);
  (b) no answer-against-bundle validator (claim evidence IDs in bundle, bundle ID match, VERIFIED
  assertion cites at least one DETERMINISTIC item; `EvidenceClass` unused, Enums.scala:120-121).
  StorageFixtures.scala:183-194 passes VERIFIED DIRECT_COLLABORATION citing only WORK_METADATA.
- **M4 (domain-engineer; human decision)** the §9.1 deviation (Records.scala:353-388;
  CONTRACTS.md:1423-1426, :2170-2181; Phase9ContractSuite.scala:118-142). Defaults protect no data
  and `abstained` defaults to the unsafe value. Recommended (a): keep v1, remove defaults and
  `serializeDefaults`, keys required on read (still an in-place v1 field-set change: human
  ratification). Alternative (b): schema version 2 types.

## MINOR
- m1 (domain) predicates missing: researcher authored work (README:59, :2386), venue of a work,
  cross-community edges / neighbouring communities (README:1524), supporting works of a
  collaboration or hop (README:1520), identity-match confidence (README:61, :64).
- m2 (domain; storage) PATH_LENGTH / PATH_HOP lack canonical direction and path binding
  (RuntimeContracts.scala:281-305); storage `pathEvidence` silently returns the reversed pair
  (GraphAnalyticsReads.scala:160-185).
- m3 (domain) plan `maxHops` 1..6 (RuntimeContracts.scala:654) vs storage and Phase 6 max 3.
- m4 (domain; wording only) accepted `CollaborationMetric.MaximumCoauthorsOnOnePaper` doc says
  "Maximum team size" (Enums.scala:162; CONTRACTS.md:89) while SPARK `teamSize` = author count;
  values consistent end to end (SPARK.md:255, :660-662). Clarify in §5.17; do not edit the accepted
  contract without human approval.
- m5 (domain) `QueryAuditRecord` does not require IDENTITY_* reason codes or non-VERIFIED status
  when a resolution is AMBIGUOUS / NOT_FOUND (RuntimeValidators.scala:388-398, :445-456).
- m6 (storage) E1-E3 do not filter `runId` on Topic/Venue/Institution vertices
  (RuntimeCypher.scala:85-107); the test only checks the substring (RuntimeReadsSuites.scala:204-210).
- m7 (storage) candidate cap at most 5,000: full-dataset unfiltered and broad rankings would be
  incomplete; record as a limitation.
- m8 (storage) ties on raw doubles (ExactRankings.scala:277-281, :299-301) while values render at 4
  decimals; rank on the canonical BigDecimal.

## NIT
- n1 (storage) GraphAnalyticsReads.scala:142 uses `MaxResearcherWorks` for cross-community limit.
- n2 (storage) StorageFixtures.scala:183-194 should cite a COAUTHOR_EDGE item.
- n3 (domain) BRIDGE_SCORE renders integer measures as DECIMAL; document in §5.17.

## Passed
H9-2 (four values, `requiresEvidence` consistent); S3 (FILTER_RESTRICTED rejected; eligibility
separate; storage WHOLE_WINDOW); filtered rankings over the complete eligible set, cap → no rows,
total order; template security (constants, parameters, literal LIMIT, injection test, no Scan,
audit key put-if-absent); ownership; audit provenance.

MANUAL ACTION REQUIRED (reviewer): human chooses M4 (a) or (b); human ratifies H9-2 frozen-value
changes and the query-plan.json change (CONTRACTS.md §9, §11.14).
NEXT GATE: repairs, orchestrator `sbt -batch check`, R-C9 follow-up re-review, then R9.
