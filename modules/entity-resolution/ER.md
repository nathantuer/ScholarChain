# Entity resolution: module design (D07 package, part ER-A)

Owner: entity-resolution-engineer. This document covers work order ER-A: comparison
normalization, exact-identifier rules, conflict detection, exact-path decisions and input indexing.
Later work orders (ER-B to ER-E) extend it. Nothing here changes a core contract (H2).

## 1. Versions

| Version label | What it names | Code |
|---|---|---|
| `er-compare-norm-v1` | Comparison normalization of text, titles and names | `scholarchain.er.normalize.CompareNormalization` |
| `er-exact-id-v1` | Validation, normalization and comparison of exact identifiers | `scholarchain.er.exact.ExactIdRules`, `ExactNamespace`, `SemanticScholarIds`, `RepositoryUrls` |
| `er-exact-policy-v1` | The exact-path decision policy and K1 conflict groups | `scholarchain.er.exact.ExactPolicy`, `ConflictGroups` |
| `er-features-v1` | Scoring-policy features (§8.2) | `scholarchain.er.features.Features` |
| `er-v1` | Scoring policy: weights, priors, thresholds (§8.3, §10.7); `policyVersion` of every deterministic-bibliographic and probabilistic decision | `scholarchain.er.scoring.ScoringPolicy.V1` |
| `er-deterministic-v1` | The deterministic-bibliographic rule set (§10.2); prefix of its rule IDs | `scholarchain.er.decision.Pipeline.Rules` |
| `er-pipeline-v1` | Pipeline rule parameters that change outcomes without being weights or thresholds (§10.8). Every line, by key (review R-ER-B2 NIT-5): `pipeline.version`; `pipeline.dbW1.features`, `pipeline.dbW1.conditions`, `pipeline.dbW1.minTitleTokens`, `pipeline.dbW1.minAuthors`, `pipeline.dbW1.titleStopwords`, `pipeline.dbW1.genericTitleWords`; `pipeline.dbM1.features`, `pipeline.dbM1.blockingFeatures`, `pipeline.dbM1.conditions`; `pipeline.dbM2.conditions`; `pipeline.mentionPersonRecord`; `pipeline.features.sharedCoauthorCap`, `pipeline.features.yearDistanceCap`, `pipeline.features.affiliationStopwords`; `pipeline.cap.splitNamespaces`, `pipeline.cap.workAuthoritativeDifferent`, `pipeline.cap.llmEligible`, `pipeline.cap.genericWork`, `pipeline.cap.genericWork.llmEligible`; `pipeline.nameOnly.nonNameEvidence`; `pipeline.insufficient.researcher`, `pipeline.insufficient.work`; `pipeline.dbA1`; `pipeline.exactId.multiValued` (25 lines); written into `rulesFired` after the path entry of every deterministic-bibliographic and probabilistic decision and of the `MENTION_PERSON_RECORD` deferral, but **not** of exact-path ACCEPTED or CONFLICT decisions (which carry `er-exact-policy-v1`); part of the `er-v1` digest | `scholarchain.er.scoring.PipelineRules` |
| `er-cluster-v2` | Cluster construction, edge order, the binding cluster-conflict check including the G11-1 cannot-link rule (§12.3, §12.7), and canonical researchers (§12); `policyVersion` of every `CanonicalResearcher`; rules `er-cluster-v2:cluster-conflict`, `er-cluster-v2:link-refused`, `er-cluster-v2:link-unchecked`, `er-cluster-v2:merge-shared-verified-id` | `scholarchain.er.cluster.ClusterPolicy`, `Clusters`, `SharedIdMerge`, `CanonicalResearchers` |
| `er-cluster-v1` (superseded) | `er-cluster-v2` without the cannot-link rule: a REJECTED decision did not block a merge (open question Q5). No longer written | `ClusterPolicy.PreviousVersion` (label only) |
| `er-resolved-works-v1` | The representative work ID of each work cluster and the `resolved-works` record (§13.2) | `scholarchain.er.resolve.ResolvedWorks` |
| `er-authorship-v1` | `AuthorshipRecord` construction (§13.3); `provenance.policyVersion` of every authorship | `scholarchain.er.resolve.Authorships` |
| `er-adjudication-prompt-v1` | LLM adjudication prompt template and request (§14.1, §14.2); the prompt part of `modelVersion` | `scholarchain.er.adjudication.PromptTemplate`, `Adjudication.buildRequest`; resource `src/main/resources/scholarchain/er/adjudication/er-adjudication-prompt-v1.txt` |
| `er-adjudication-response-v1` | The strict response schema and validator (§14.3) | `scholarchain.er.adjudication.AdjudicationResponse.validate` |
| `er-adjudication-map-v2` | Mapping of a validated response to a v1 `MatchDecision`, with the O8 binding (§14.4) and its provenance (§14.5), and since v2 the G11-2 rule as amended by G11-7 (an ACCEPT with a weak-evidence code is an abstain; `COAUTHORS_DISJOINT` is not a weak-evidence code); a `rulesFired` entry of every LLM decision | `scholarchain.er.adjudication.Adjudication.adjudicate`, `toDecision`, `AdjudicationVocabulary.mapping` |
| `er-adjudication-map-v1` (superseded) | `er-adjudication-map-v2` without the G11-2 rule: every ACCEPT was ACCEPTED. No longer written | (label only) |
| `er-adjudication-limits-v1` | Request text and list caps (500 code points, 50 entries), response length and error-echo bounds (§14.2, §14.3); recorded in every request | `scholarchain.er.adjudication.AdjudicationLimits` |

**Amendment ER-C2, label `er-cluster-v1` kept.** ER-C2 adds the rule `er-cluster-v1:link-unchecked`
(O12, §13.1). No run had written `er-cluster-v1` output before ER-C2 (ER-C1 was not wired into the
runner), so the label is kept and the rule is part of its v1 definition.

**Phase 11, labels `er-cluster-v2` and `er-adjudication-map-v2` (human decisions G11-1 and G11-2,
review R-P11-1C MAJOR-1 and MINOR-1).** `er-cluster-v1` output has been recorded by real runs
(ER-F2 run h1, §12.7), so the cannot-link rule needs a new label: `er-cluster-v2` = `er-cluster-v1`
plus the cannot-link rule (§12.3, §12.7). Every rule name derived from the label moves with it
(`er-cluster-v2:cluster-conflict`, `:link-refused`, `:link-unchecked`,
`:merge-shared-verified-id`). The G11-2 weak-ACCEPT rule changes the LLM mapping, so its label is
`er-adjudication-map-v2` (§14.4). Mentions of `er-cluster-v1` and `er-adjudication-map-v1` below
that describe earlier work orders, approvals or runs are kept as history.

**Amendment ER11-2 (human decision G11-7, amending G11-2), label `er-adjudication-map-v2` kept.**
G11-7 removes `COAUTHORS_DISJOINT` from the weak-evidence set (§14.4). No run has written
`er-adjudication-map-v2` output: no live model has been called (every adjudication so far is
scripted, in tests), and the G11-9 regeneration under the Phase 11 labels has not been performed.
Phase 11 is not finally accepted (G11-3) until this repair is validated. Following the ER-C2 and
ER-AR precedent (a label is kept when no recorded run used it), the amended rule is part of the v2
definition, and the consumer pin (Spark `InputDiscovery.ExpectedErPolicyVersionsIfPresent`,
`er-adjudication-map-v2`) needs no change. Any change after the first recorded v2 run needs a new
label.

A change to any rule is a new version label. `er-exact-policy-v1` is the `policyVersion` of
every exact-path `MatchDecision`, and therefore an input of its `md1:` ID.

**Amendment ER-AR (review R-ER-A), labels kept.** The repairs of work order ER-AR change
`er-compare-norm-v1` (§3.1 step order and confusable map), `er-exact-id-v1` (§4.3 feature
encoding, §4.1 repository URL rules 3 to 5) and `er-exact-policy-v1` (§5.1 K1 blocking,
multi-valued identifiers, Semantic Scholar siblings, value reason codes; §6 evidence). No run has
used or written any of these labels yet (ER-A built records in memory only, §2 O5), so the labels
are kept and this amendment is part of their v1 definition. Any change after the first recorded
run needs a new label.

Reused core rules (not duplicated): `title-norm-v1` (`TextNormalization.title`), the core DOI,
arXiv, ORCID and OpenAlex normalizers (`ExternalIds`), the core fold table
(`BlockingKeys.fold`), `StableIds.matchDecision` (`md1:`), the core validators, `Json` and the
curated layout (`CuratedLayout`, `JsonLinesFiles`, `RecordKeys`).

## 2. Conventions (decisions O1, O3, O5), stated as rules

**O1. `MatchDecision` stays v1.**

- R1. Every decision has exactly one `rulesFired` entry `path:<p>`, where `<p>` is one of
  `exact-id`, `deterministic-bibliographic`, `probabilistic`, `llm-adjudicated`. ER-A writes only
  `path:exact-id`.
- R2. The `mc1:` ID of the candidate the decision answers is listed in
  `provenance.sourceRecordIds`, together with the two compared IDs (`sourceId` = candidate
  `leftId`, `targetId` = candidate `rightId`) and the stable IDs of the records that supplied the
  deciding identifier values (§6). The list is sorted and distinct.
- R3. `modelVersion` is `<model-id>@<prompt-version>` on the LLM path and null on every other path.
- R4. Every decision carries a `confidence` in [0, 1], as the v1 validator requires. On the exact
  path it is `1.0` for both `ACCEPTED` and `CONFLICT` and means "this outcome follows
  deterministically from the compared identifiers". It is **not** a match probability. The meaning
  of confidence on other paths is defined by ER-B onward.
- R5. `policyVersion` and `provenance.policyVersion` are the version of the pairwise policy that
  decided the pair. **Amendment (O11 Q1, review R-ER-C1 MINOR-2):** a decision rewritten by the
  cluster policy (§12.3: CONFLICT, or UNRESOLVED after a refused work link) keeps the pairwise
  `policyVersion`, so its `md1:` ID is unchanged; the cluster policy that changed the outcome is
  named in `rulesFired` (`er-cluster-v2:cluster-conflict` or `er-cluster-v2:link-refused`; under
  the superseded label, `er-cluster-v1:…`).
- R6. `runId` and `decidedAt` are injected by the caller (`DecisionContext`). The logic never reads
  a clock or generates a run ID. A malformed run ID or a non-UTC timestamp is rejected.
- R7. Every built decision is checked with the core `MatchDecision` validator before it is
  returned; a failure is an error, never a silently written record.

**O3. Interim configuration.** Until a core configuration contract is signed off (DP-1),
thresholds, bands, budgets and weights live in this module's versioned policy definition.
ER-A has no tunable value: the exact policy is rule-based. Nothing is added to the core
`scholarchain.*` configuration.

**O5. Output location.** Until a core layout contract exists (DP-4), outputs go under
`{root}/derived/entity-resolution/run=<run>/…`. Phase 6 must not read them until DP-4 is decided.
ER-A wrote no output files; the ER-B2 runner `ResolveRun` writes them (§11). **Decided (Phase 6,
G6-0):** D4-2 adopts this layout unchanged as core `ResolutionLayout`, version `er-layout-v1`
(CONTRACTS.md §6.5); D4-4 adds the run completion marker `_RUN_COMPLETE.json` (§11.2); D4-6
promotes `resolved-works` to core `ResolvedWork` v1 (§13.2). Phase 6 reads a run only by the D4-5
discovery rule (explicit roots and run IDs, `_SUCCESS`, manifest `parentRunIds` and
`policyVersions`, and a verifying marker).

## 3. Comparison normalization `er-compare-norm-v1`

Comparison forms only. They never rewrite a stored record and never replace `name-norm-v1` or
`title-norm-v1`.

### 3.1 Text

1. Unicode NFKC (full-width `Ｊｏｈｎ` gives `John`; ligatures expand).
2. Confusables, **before** any case folding: inside a run of letters, marks and numbers that
   also contains a Latin letter, Cyrillic and Greek look-alikes map to the Latin letter they
   imitate, capitals to capitals:
   - Cyrillic capitals `А В Е К М Н О Р С Т Х У Ѕ І Ј` give `A B E K M H O P C T X Y S I J`;
   - Cyrillic small `а е о р с у х к і ј ѕ ԁ һ ӏ` give `a e o p c y x k i j s d h l`;
   - Greek capitals `Α Β Ε Ζ Η Ι Κ Μ Ν Ο Ρ Τ Υ Χ` give `A B E Z H I K M N O P T Y X`;
   - Greek small `ο α ι κ ρ` give `o a i k p`. Small `ν` is **not** mapped (it is not `v`).

   So `Νick` (Greek capital Nu) equals `Nick` and differs from `Vick`, and `JОHN` with a
   Cyrillic `О` equals `John`. A run written wholly in Cyrillic or Greek is unchanged, so genuine
   non-Latin names are not rewritten. Small Cyrillic `в м н т` are not mapped: they imitate Latin
   small capitals, not lower-case letters. (ER-A applied the map after case folding, which missed
   capital-only look-alikes and turned `Ν` into `v`; review R-ER-A MINOR-2.)
3. Case folding: upper-case then lower-case with `Locale.ROOT` (`ß` gives `ss`, `ς` gives `σ`).
4. Diacritic folding: core `BlockingKeys.fold` (NFD, marks removed, the core fold table: `ł` l,
   `ø` o, `æ` ae, and so on). Combining and precomposed forms compare equal.
5. Every code point that is not a letter or number becomes a space; format characters (`Cf`) are
   removed; spaces collapse.

### 3.2 Titles

Core `title-norm-v1` (markup removal, entity decoding), then §3.1.
`H<sub>2</sub>O &amp; Café` gives `h2o cafe`.

### 3.3 DOI

Core `ExternalIds.normalizeDoi`, unchanged (`https://doi.org/`, `doi:` and case handled there).

### 3.4 Names

`parseName` returns a `ParsedName`: given parts (initial plus optional full name), family tokens,
the DBLP suffix, and the source order. `form` drops order and suffix.

1. NFKC; Unicode hyphens become `-`, apostrophe variants `'`; whitespace collapses.
2. **DBLP suffix:** a final token of exactly four digits after another token (`Irene Cheng 0001`)
   is removed for comparison only and kept in `dblpSuffix`. The stored `normalizedName` keeps it
   (CONTRACTS.md §2.2, §3.6). The suffix remains available as distinguishing evidence for ER-B.
3. **Order:** with a comma, "Last, First"; without, "First Last" (last token is the family
   name); one token is a family name alone. `Doe, J.` and `J. Doe` have equal forms.
4. **Given names:** `-` splits hyphenated names (`Jean-Pierre` gives `jean`, `pierre`); `.`
   splits dotted initials (`J.P.` gives `j`, `p`); a one-letter piece is an initial; two or three
   upper-case letters without dots (`JP`) are run-together initials unless the whole name is
   upper case (`LI WEI` keeps `li`).
5. **Family tokens** keep an inner hyphen (`smith-jones`) and drop apostrophes and dots
   (`O'Brien` gives `obrien`).
6. **Particles** (`van`, `de`, `von`, …) are not recognised and are left unchanged: they stay where
   the order rule puts them. So `Jan van der Berg` has family `berg` and given `jan van der`, while
   `van der Berg, Jan` has family `van der berg`. Both have `surname` `berg`. ER-B features must
   compare surnames, not whole family-token lists, when particles may be present.
7. Name pieces get the confusable map of §3.1 step 2 before folding.

**Known limits (review R-ER-A NIT-10), documented, not changed:**

- `JP DOE` (whole name upper case) keeps `jp` as one full given name, because rule 4 does not
  split run-together initials in an all-capitals name. Its form is therefore not equal to that
  of `J.P. Doe` (initials `j`, `p`). `givenCompatible` still holds, because only the first
  position is compared (full name `jp` against initial `j`); ER-B must not read that as two
  matching initials.
- Generational suffixes (`Jr.`, `Sr.`, `II`, `III`) are not recognised. In "First Last" order
  `John Doe Jr.` has family `jr` and given `john`, `doe`; in "Last, First" order the suffix stays
  in the given names. ER-B must strip or compare such suffixes explicitly.
- Any final token of exactly four digits after another token is taken as the DBLP
  disambiguation suffix, also for names from non-DBLP sources (for example a year written after
  a name). It is removed for comparison only and kept in `dblpSuffix`, so ER-B can still see it.

`NameCompare.givenCompatible` holds when, position by position over the shorter given list, the
initials are equal and full names are equal where both are written (`J.-P.` and `Jean-Pierre`
are compatible; `Jean` and `John` are not). These are inputs to ER-B; no decision is made from a
name in ER-A. Name equality is never identity (CONTRACTS.md §3.6).

## 4. Exact identifiers `er-exact-id-v1`

### 4.1 Namespaces and normalization rules

| Key | Level | Authority | Rule | Example |
|---|---|---|---|---|
| `doi` | work | authoritative | core `normalizeDoi` | `https://doi.org/10.1145/ABC` gives `10.1145/abc` |
| `arxiv` | work | authoritative | core `normalizeArxiv` (version dropped) | `arXiv:2101.00001v3` gives `2101.00001` |
| `openalex-w` | work | authoritative | core `normalizeOpenAlex`, entity letter `W` | `https://openalex.org/w123` gives `W123` |
| `s2-paper` | work | authoritative | 40 hexadecimal characters, lower case; bare or `[http(s)://][www.]semanticscholar.org/paper/[<slug>/]<id>`, query and fragment ignored. 39 or 41 characters are invalid | `https://www.semanticscholar.org/paper/Title/0123…ABCD` gives `0123…abcd` |
| `s2-corpus` | work | authoritative | `CorpusId:<n>` (prefix in any case) or bare digits; positive, leading zeros removed | `CORPUSID: 00042` gives `42` |
| `repo-url` | work | **supporting** | see below | `HTTP://WWW.GitHub.com/Owner/Repo.git/` gives `https://github.com/owner/repo` |
| `orcid` | researcher | authoritative | core `normalizeOrcid` (check character required) | `0000000218250097` gives `0000-0002-1825-0097` |
| `openalex-a` | researcher | authoritative | core `normalizeOpenAlex`, entity letter `A` | `a5023888391` gives `A5023888391` |
| `s2-author` | researcher | authoritative | digits, positive, leading zeros removed; bare or `semanticscholar.org/author/[<slug>/]<id>` | `https://www.semanticscholar.org/author/J-Doe/1741101` gives `1741101` |

The two Semantic Scholar paper forms are separate namespaces, because a paper ID and a corpus ID
cannot be compared with each other. They are **siblings**: two forms of one identifier of one
paper. A merged or stale record can carry a paper ID and a corpus ID from different papers, so a
`s2-paper` SAME beside a `s2-corpus` DIFFERENT (or the reverse) is a latent false CONFLICT
(review R-ER-A NIT-8). The policy therefore never makes that combination a conflict pair, and
never accepts it either (§5.1). Coverage is unavailable today (§4.4), so the case is latent.

**Repository URL** (`RepositoryUrls.normalize`), each rule with an example:

1. A missing scheme is read as `https://`; only `http` and `https` are accepted; the result uses
   `https`. `github.com/o/r` gives `https://github.com/o/r`; `ftp://github.com/o/r` is invalid.
2. User information is dropped; the host is lower-cased and `www.` removed; ports 80 and 443 are
   dropped, others kept. `https://code.example.org:443/Lab/X` gives
   `https://code.example.org/Lab/X`; `:8443` is kept.
3. Query, fragment, trailing `/` and a final `.git` are removed.
   `https://github.com/o/r.git/?x=1#y` gives `https://github.com/o/r`.
4. `github.com` and `bitbucket.org`: `https://<host>/<owner>/<repo>`, deeper segments dropped,
   a `.git` on `<repo>` removed even when deeper segments follow, case-folded (both forges
   resolve names case-insensitively). `…/Owner/Repo.git/tree/main` gives `…/owner/repo`. A URL
   without `<owner>/<repo>` is invalid.
5. `gitlab.com`: every group segment up to a `/-/` marker is kept (GitLab has subgroups). Without
   a marker (old GitLab URLs), the path ends before the first segment after `<group>/<project>`
   that is a legacy route name (`tree`, `blob`, `raw`, `commits`, `commit`, `issues`,
   `merge_requests`, `wikis`, `tags`). A `.git` on the last kept segment is removed; the result is
   case-folded. `https://gitlab.com/Group/Sub/Repo/-/tree/main` and
   `https://gitlab.com/Group/Sub/Repo/blob/main/x` give `https://gitlab.com/group/sub/repo`.
   A subgroup or project named like a legacy route is cut short (documented limit).
6. Other hosts: the path keeps its case. `http://code.example.org/Lab/ToolKit.git` gives
   `https://code.example.org/Lab/ToolKit`.

Not done (review R-ER-A NIT-9, documented): percent-encoding is not normalized, so
`https://code.example.org/a%20b` and a decoded form differ; on other hosts only a `.git` on the
last path segment is removed.

Not compared in `er-exact-id-v1`: `dblp` (a DBLP record key names one source record, not a work
shared across sources) and `dblp-pid` (DBLP-PID equality is banned as evidence for a mention,
CONTRACTS.md §3.6 and §7). No feature, rule or reason code names DBLP-PID equality (tested).

### 4.2 Authority classes

- Work-level authoritative: DOI, arXiv, OpenAlex W, Semantic Scholar paper (`s2-paper`,
  `s2-corpus`).
- Researcher-level authoritative: ORCID, OpenAlex A, Semantic Scholar author.
- Supporting: repository URL. Many papers share one repository, so a repository URL can never
  produce `ACCEPTED` or `CONFLICT`, alone or together with other namespaces. A SAME is reported as
  `SUPPORTING_SAME_REPO_URL`.

### 4.3 Missing versus negative

For one namespace of one pair, each side's raw values are validated and normalized:

| State | Condition | Meaning | Feature `exactId.<ns>` |
|---|---|---|---|
| `SAME` | both sides have a valid value and the normalized sets share one | positive exact evidence | 1 |
| `DIFFERENT` | both sides have a valid value and the normalized sets are disjoint | negative exact evidence | -1 |
| `MISSING` | a side has no value at all | **no evidence**; never negative | 0 |
| `INVALID` | no SAME or DIFFERENT could be established and a side has a value that fails validation | reported; never a match | **omitted**; reason code `EXACT_INVALID_<NS>` |

**Binding encoding for ER-B (review R-ER-A MINOR-3).** `exactId.<ns>` takes only the values 1,
-1 and 0. INVALID is not on that scale: the feature is absent and the decision carries
`EXACT_INVALID_<NS>`. A consumer must read an absent `exactId.<ns>` together with the reason
codes, never as 0 or as a negative value. ER-A encoded INVALID as -2, which a linear model would
have read as stronger negative evidence than DIFFERENT. The code is `ComparisonState.featureCode`.

A missing value is absence of evidence: a source that does not record an ORCID says nothing about
the researcher. A DIFFERENT value is evidence against identity. Invalid raw values are always
listed in `invalidLeft`/`invalidRight`, even when a valid SAME or DIFFERENT exists beside them.

### 4.4 Source coverage (H5)

`CuratedIndex.coverage` reports, per namespace, the number of values in the loaded input:
`available`, `no-values-in-input`, or `coverage-unavailable`. Semantic Scholar (`s2-paper`,
`s2-corpus`, `s2-author`) and repository URLs are **coverage unavailable**: core has no
namespace key for them (CONTRACTS.md §2), so no curated record type can carry them. Their rules
are implemented and tested, but no current input exercises them.

## 5. Exact policy `er-exact-policy-v1`

### 5.1 Conflict rule

Only authoritative namespaces of the pair's entity level count (`MENTION_MENTION` and
`MENTION_PERSON_RECORD`: researcher; `WORK_WORK`: work). Namespaces of the other level are
ignored, so a cross-level combination (for example work DOI SAME with researcher ORCID DIFFERENT)
never makes a conflict.

`ExactPolicy.decide(level, comparisons, conflictGroupKeys)` takes the K1 conflict-group keys
(`ConflictReport.groupKeys`, §5.3) as a **required** input, and `ExactDecisions.decide` takes the
`ConflictReport`, so no caller can accept a pair without consulting K1. The rules, in order:

- **CONFLICT** when either holds:
  - *pairwise:* an authoritative namespace is SAME and another authoritative namespace is
    DIFFERENT, except that `s2-paper` and `s2-corpus` never count against each other (§4.1).
    Rule `er-exact-policy-v1:authoritative-conflict`, reason code `EXACT_ID_CONFLICT`;
  - *conflict group (review R-ER-A MAJOR-1):* a **shared** value of an authoritative SAME
    namespace is the key of a K1 conflict group (`<core namespace>:<value>`, for example
    `doi:10.1000/x`). Rule `er-exact-policy-v1:conflict-group`, reason codes
    `EXACT_ID_CONFLICT_GROUP` and `EXACT_ID_CONFLICT_GROUP:<group key>` for each group hit.

  Rules fired: `path:exact-id`, then the conflict rules that hold. CONFLICT was chosen over "no
  exact decision" so that the disputed group surfaces in outputs and for review. Example: works a,
  b and c share DOI X, a has arXiv P1, c has P2 and b has none. K1 flags `doi:X`, so (a,b), (b,c)
  and (a,c) are all CONFLICT (tested). **Limit (review R-ER-AR MINOR-R1):** the K1 block covers a
  single shared key only. A chain across two keys (a and b share DOI X, b and c share OpenAlex W
  Y, a has arXiv P1 and c has P2) still gives two exact ACCEPTs that clustering would join. The
  cluster-level conflict re-check in ER-C is therefore **binding**: no cluster may hold two or more
  distinct values of one single-valued authoritative namespace, whatever their overlap (O11,
  review R-ER-C1 BLOCKER-2; §12.3).
- **ACCEPTED, path `exact-id`:** at least one authoritative SAME in a namespace that is not
  multi-valued (below), no authoritative DIFFERENT, and no conflict-group hit. Rules:
  `path:exact-id`, `er-exact-policy-v1:authoritative-same`. Reason codes: `EXACT_ID_SAME`, then
  the per-namespace codes. An INVALID value in another namespace beside the SAME is reported
  (`EXACT_INVALID_<NS>`) and does not block acceptance (review R-ER-B2 NIT-4). An INVALID value in
  the same namespace as the SAME gets no reason code of its own: open point P7 (§11.4).
- **No exact decision** otherwise. The first reason code says why:
  `EXACT_SAME_WITH_SIBLING_DIFFERENT` (a SAME whose only DIFFERENT is its Semantic Scholar
  sibling), `EXACT_SAME_ONLY_MULTI_VALUED` (every SAME namespace is multi-valued), or
  `EXACT_NO_AUTHORITATIVE_SAME`. The pair goes on to scoring in ER-B.

**Multi-valued identifiers (review R-ER-A MINOR-4).** ORCID, OpenAlex A, Semantic Scholar author
and OpenAlex W name exactly one entity (`ExactPolicy.SingleValued`). When one side carries two or
more distinct valid values in such a namespace, the outcome carries `EXACT_MULTI_VALUED_<NS>`, and
a SAME in that namespace never accepts on its own: ORCIDs {A, B} against {A} is no exact decision.
A SAME in another, single-valued namespace can still accept (flagged). A multi-valued SAME still
counts for CONFLICT. DOI and arXiv may be multi-valued (versions, related records).

**Per-namespace reason codes**, after the outcome codes, in this order: `EXACT_SAME_<NS>`;
`EXACT_SAME_<NS>:<value>` for every shared normalized value (review R-ER-A MINOR-5; the value is
a public scholarly identifier); `EXACT_DIFFERENT_<NS>`; `EXACT_INVALID_<NS>`;
`EXACT_MULTI_VALUED_<NS>`; `SUPPORTING_SAME_<NS>`. A supporting SAME beside an authoritative SAME
adds only its `SUPPORTING_SAME_<NS>` code (tested).

### 5.2 Authoritative DIFFERENT alone

An authoritative DIFFERENT without any SAME is strong negative evidence for ER-B, not an automatic
REJECT. **DOI-versions caveat:** a preprint and its published version usually have different DOIs
(and an arXiv preprint has an arXiv ID that the published DOI does not share), and some records
carry the DOI of a related version. Different DOIs therefore do not prove different works.

### 5.3 K1 conflict groups

Over `ExactIdentifierOccurrence` (CONTRACTS.md §5.8, K1): occurrences are classified as

- `RECORD_ID` / `WORK_ID` in `doi`, `arxiv`, `openalex` (`W`): work level, entity `sw1:`;
- `AUTHOR_ID` in `orcid`, `openalex` (`A`): researcher level, entity `am1:`;
- all others (`dblp`, `dblp-pid`, `RELATED_WORK_ID`, `CLAIMED_WORK_ID`): not used.

Occurrences are grouped by `<namespace>:<value>` (`RecordKeys.exactIdentifierPartition`). A group
is a **conflict group** when it has at least two members and two of them both carry values in
another authoritative namespace of the same level, with disjoint value sets. A member that has no
value in the other namespace is not a disagreement (tested). Conflict groups block exact
acceptance (§5.1). `ConflictReport`
lists conflict groups sorted by group key (byte-wise UTF-8), members sorted, disagreements in
namespace order, with counts of groups examined and multi-member groups. The result does not
depend on input order (tested).

## 6. Exact-path decisions

`ExactDecisions.decide(candidate, left, right, conflicts, ctx)` (`conflicts`: the K1 report over
the same input) compares the two identifier sets at the candidate's level, applies §5.1 and, for
ACCEPTED or CONFLICT, builds a v1 `MatchDecision`:

- `decisionId`: core `StableIds.matchDecision(leftId, rightId, er-exact-policy-v1, runId)`;
- `features`: `exactId.<namespace key>` to the feature code of §4.3, for every namespace of the
  level; INVALID namespaces have no feature;
- `rulesFired`, `reasonCodes`: §5.1; `modelVersion` null; `confidence` 1.0 (rule R4);
- provenance `SCHOLARCHAIN`, snapshot `run-<uuid>` of the run, `upstreamSnapshots` = the
  candidate's upstream snapshots plus the Hadoop run snapshot that produced the candidate, sorted;
- `sourceRecordIds` = sorted and distinct {`mc1:`, `leftId`, `rightId`} plus the **supplying
  records** of the deciding values (review R-ER-A MINOR-5): for every authoritative SAME or
  DIFFERENT and every supporting SAME namespace, the origins of the shared values (SAME) or of all
  valid values (DIFFERENT). Origins are recorded by `CuratedIndex` per raw value
  (`IdentifierSet.origins`): an `ExactIdentifierOccurrence` cites its `sw1:` work, its `am1:`
  mention (author IDs) and, for DBLP, `src1:dblp:<record key>`; an `AuthorMention` cites its
  `am1:` and its DBLP source records as `src1:dblp:`; a `WorkRecord` cites its `sw1:` and, for
  DBLP, `src1:dblp:`. Only ScholarChain stable IDs pass the core provenance validator for a
  `SCHOLARCHAIN` record, so an occurrence's own record key and field path (not stable IDs) and
  non-DBLP source keys (OpenAlex) are not cited directly; the `sw1:` and `am1:` IDs resolve to
  them. **Sidecar plan for ER-B2:** an evidence sidecar keyed by `md1:` that lists, per deciding
  value, the occurrence keys (`RecordKeys.exactIdentifier`) and source record IDs.

The example decision (tested): works a and b share DOI `10.1000/x` with no conflict group; the
decision carries `EXACT_SAME_DOI:10.1000/x` and cites `src1:dblp:<a>` and `src1:dblp:<b>` but
not the third work that also carries the DOI.

## 7. Input indexing

`CuratedIndex.load(root, hadoopRun)` reads **one Hadoop run** of a local curated root
(`<root>/curated/<record-type>/…/run=<label>/part-r-NNNNN.jsonl.gz`) for `match-candidates`,
`author-mentions`, `works`, `exact-identifiers` and `person-records` (review R-ER-A MINOR-6).
`hadoopRun` is the run ID `run1:<uuid>` or its label `run-<uuid>`; anything else is an error.
Only directories whose `run=` segment is that label are read, so two runs under one root never
mix. The labels of the other runs found are listed in `unreadRuns`; directories without a `run=`
segment, and directories of the run without `_SUCCESS`, are listed in `skippedDirectories`. Every
non-blank line is parsed and validated with the core codec and validator; failures are listed in
`errors` as `<file>:<line>: <message>`. Blank lines are counted per part file (`blankLines`,
`blankLineCount`). Duplicate candidate IDs are reported in `duplicateCandidates` with their
counts; one copy is kept, and copies with different content are also an error.
Indexes: candidates sorted by `candidateId`; `am1:` to researcher identifiers (ORCID and OpenAlex
A from mentions and `AUTHOR_ID` occurrences); `sw1:` to work identifiers (DOI, arXiv, OpenAlex W
from works and `RECORD_ID`/`WORK_ID` occurrences); person records by iD; occurrences sorted by
record key. Two loads of one root give equal indexes, and building from shuffled candidates and
occurrences gives an equal index (tested). Decisions built from shuffled occurrences and shuffled
identifier values are byte-identical in canonical JSON (tested). The module depends on core only.

**Assumption (review R-ER-AR NIT-R3).** K1 groups are built from `ExactIdentifierOccurrence`
records only, while identifier sets also take values from `WorkRecord` (`doi`, `arxivId`) and
`AuthorMention` (`orcid`, OpenAlex A) fields. K1 is complete only if every such field value has a
matching occurrence. ER-B1R checked it on the HP5 run-A tree (Hadoop run
`run1:5a1e3c00-0000-4000-8000-000000000005`, scratchpad only, nothing committed) with
`InspectRun` (§10.6): every field value had a matching occurrence of the same entity
(DOI 1339/1339, OpenAlex W 439/439, ORCID 2786/2786, OpenAlex A 1781/1781; arXiv 0 values). The
assumption therefore held on that run; it is still not enforced, and other runs are unchecked.

**Duplicates (review R-ER-AR NIT-R4).** Of duplicate candidates with different content, the copy
with the smallest canonical JSON (byte-wise UTF-8) is kept, so the choice does not depend on input
order; the difference is still reported in `errors` (tested). The same rule picks one record per
key in the bibliographic context (§8.1).

## 8. ER-B1: features and scoring policy

ER-B1 delivered the index extension (§8.1), the feature functions `er-features-v1` (§8.2), the
scoring policy `er-v1` with the thresholds invariant, the boundary convention and a pinned digest
(§8.3), and the X3 state entry in the shared decision builder (§8.4). ER-B1R completed the
decision pipeline (§10), the remaining tests and the per-value rationale table (§10.7). No value
of `er-v1` changed in ER-B1R.

**Repairs of review R-ER-B1 (ER-B1R2, ER-B1R3a, ER-B1R3b), label kept.** No weight, prior or
threshold changed. ER-B1R2 added the `er-pipeline-v1` rule set (§10.8) to the digest (MINOR-3),
the DB-W1 guard (§10.2, MAJOR-1) and the NAME_ONLY_EVIDENCE cap (§10.3, MAJOR-2). ER-B1R3a added
the generic-work cap (`GENERIC_OR_SHORT_WORK_EVIDENCE`, rule `<policy>:generic-work-cap`, §10.3).
The label stays `er-v1` because no run has been recorded or committed under it (decision O9,
"Versioning"). Pinned digest history (test `policy digest is pinned` in `ScoringFeatureSuite`):

| After | Digest of `er-v1` |
|---|---|
| ER-B1, ER-B1R | `dbeda2e7…bad0` |
| ER-B1R2 (pipeline rules in the digest) | `aec03d0f72a2a75061cddf68225c5e83087aa5fc55184670891a83716ac995ee` |
| ER-B1R3a (generic-work cap) | `2e7f618b62a58c1df021b43a55b17e159a7bf82dc1e76d3744aef89d06918942` |
| ER-B1R4 (review R-ER-B1-2 MINOR-E: DB-W1, DB-M1 and DB-M2 conditions, the person-record deferral, the feature caps and affiliation stopwords added to the digest lines) | `8979fd0a1a32b63b0be90d733a1375f77ace8125cc058bad7a836ca562adb716` |
| ER-B2 (review R-ER-B1-3 NIT-C: the `pipeline.exactId.multiValued` descriptor now states that it counts normalized valid values, in every namespace), current | `47477ab6730df09c465f266a59b0e362d3cdcf2a17cea7c0710ee5ee48c70320` |

ER-B1R3b changed no policy value, so the digest is unchanged. ER-B1R4 changed no weight, prior or
threshold, and added canonical lines. **Correction (review R-ER-B1-3 MINOR-F):** ER-B1R4 did change
feature values, and so possibly outcomes. Its MINOR-C fix aligned the multi-valued feature omission
with `ExactPolicy` (§8.2): two spellings of one ID, or one valid plus one invalid value, are now
single-valued, so their `exactId.*` SAME or DIFFERENT feature is kept instead of omitted. On the
probabilistic researcher path a single-valued SAME cannot occur (it ends on the exact path,
tested in `PipelineRulesSuite`, "MINOR-G: …"), so the restored values are DIFFERENT (-1), which only
lower scores. Probabilistic outcomes can therefore move between REJECTED, UNRESOLVED and the LLM
band, but never to ACCEPTED. The earlier statement that ER-B1R4 "changed no rule outcome" was
wrong. ER-B2 changed only the text of the multi-valued descriptor line (no behaviour).

**Every O9 rule, introduced as interim, is approved (H27)** (decision O9, H15): the DB-W1 guard,
the generic-work cap, the name-only cap, the multi-valued omission and the rule that a
split-capped pair is never `LLM_ELIGIBLE`. Each only removes ACCEPTED outcomes; none adds a merge.

### 8.1 Index extension

`CuratedIndex.load` also reads `mention-teams`, `mention-authorships`,
`source-mention-attributes`, `source-work-attributes`, `venues` and `institutions` of the selected
run into `Bibliography` (`am1:` and `sw1:` keyed maps). `recordCoverage` reports per record type
`available` or `no-records-in-input`, and `citations` as coverage unavailable. A missing record
type is never an error; the features that need it are omitted.

**Mention population (MINOR-8).** `Bibliography.mentions` holds author-mention records and the
mentions inside `WorkRecord.authors`. The researcher identifier index (`mentionIdentifiers`) reads
the same population, so an ORCID carried only on a work's author list still reaches DB-A1 (tested
in `RepairCoverageSuite`). Copies of one key with different content are no longer resolved
silently: one copy is kept by the smallest-canonical rule (§7), and `differingDuplicates` counts,
per record type, the keys whose copies differ; `InspectRun` prints it (§10.6).

**Assumption (MINOR-4): the source-work fallback.** A mention's source work (`sw1:`) is the
`MentionAuthorship.sourceWorkId` when an authorship record exists. Without one, it is
`StableIds.sourceWork(provenance.sourceType, provenance.sourceRecordIds.head)`. This **assumes**
that the first provenance record ID of an `AuthorMention` is the source record key of its work.
The Hadoop contract does not state this; it is unverified. An invalid key gives no source work and
the features that need it are omitted. DB-M1 and DB-M2 are tested both with authorships loaded
(no fallback) and without (`RepairCoverageSuite`, `PipelineSuite`).

### 8.2 Features `er-features-v1` (`scholarchain.er.features.Features`)

A feature whose evidence is missing is omitted and recorded as `MISSING_<FEATURE>` (camel case
split, for example `MISSING_COAUTHOR_JACCARD`). `exactId.*` keep the binding ER-A encoding (§4.3).

| Feature | Kind | Definition | Range | Missing when |
|---|---|---|---|---|
| `name.formJaroWinkler` | researcher | Jaro-Winkler of the order-free name text (given parts, then family tokens) | [0,1] | a name does not parse |
| `name.surnameJaroWinkler` | researcher | Jaro-Winkler of the surnames (§3.4, particles) | [0,1] | as above |
| `name.givenCompatible` | researcher | 1 when `NameCompare.givenCompatible`, else -1 | {-1,1} | a side has no given part |
| `name.givenFullEqual` | researcher | 1 when the first full given names are equal, else 0 | {0,1} | a side wrote only an initial |
| `name.dblpSuffixRelation` | researcher | DBLP homonym suffix: same 1, different -1 | {-1,1} | a side has no suffix |
| `order.positionEqual` | researcher | equal author positions | {0,1} | a position unknown |
| `order.relativePositionDistance` | researcher | difference of (position-1)/(n-1); a team of one counts as 0 | [0,1] | a team size unknown, or a position outside 1..n (NIT-4: inconsistent evidence is omitted, so the range holds) |
| `coauthor.jaccard` | researcher | Jaccard of coauthor keys (surname and first initial), the pair excluded | [0,1] | a team unknown or no coauthor |
| `coauthor.sharedCount` | researcher | shared coauthor keys, capped at 5 | 0..5 | as above |
| `affiliation.institutionJaccard` | researcher | Jaccard of institution IDs | [0,1] | a side has none |
| `affiliation.textTokenJaccard` | researcher | Jaccard of affiliation words without generic words | [0,1] | a side has none |
| `year.distance` | both | absolute year difference, capped at 30 | 0..30 | a year unknown |
| `venue.idEqual` | both | equal venue IDs | {0,1} | a venue ID unknown |
| `venue.nameTokenJaccard` | both | Jaccard of venue name words | [0,1] | a venue name unknown |
| `citation.neighbourhoodJaccard` | researcher | defined; **always missing**: no v1 record type carries citations | — | always |
| `source.pairPrior` | both | per-source-pair constant of the policy (unlisted pair 0) | policy | a source unknown |
| `title.normalizedEqual` | work | equal comparison titles | {0,1} | a title missing |
| `title.tokenJaccard` | work | Jaccard of title words | [0,1] | as above |
| `title.levenshteinSimilarity` | work | 1 - edit distance / longer length | [0,1] | as above |
| `work.authorSurnameAgreement` | work | positions with equal surnames / longer author list | [0,1] | a team unknown |
| `work.authorCountRatio` | work | shorter / longer author count | (0,1] | as above |

**Multi-valued identifiers (MINOR-1, O9 Q8, interim).** An `exactId.<namespace>` feature is
omitted when either side holds more than one distinct normalized valid value of that namespace
(for example ORCID {A, B} against {A}); the reason code is `MISSING_EXACT_ID_MULTI_VALUED`. As in
`ExactPolicy`, the count is over normalized valid values (review R-ER-B1-2 MINOR-C): two spellings
of one ID, or one valid plus one invalid value, are single-valued and keep their SAME or DIFFERENT
feature (tested in `PipelineRulesSuite`, "MINOR-C: …"). Unlike `ExactPolicy`, the omission applies
to every namespace, including DOI and arXiv. A multi-valued SAME is therefore
not the full single-valued evidence and does not count as non-name evidence for the name-only cap
(§10.3). Tested in `RepairCoverageSuite`.

**Unparsable names.** A name that does not parse omits the `name.*` features of the pair. In
`work.authorSurnameAgreement`, an unparsable work-author name counts as a surname disagreement (0)
at its position, not as missing (flagged for the human policy review, ER-B1R3a).

**Feature sources (MINOR-5), choice.** `FeatureVector.sources` lists the stable IDs through which
every record the features read resolves: for a researcher pair the two `am1:` IDs and their `sw1:`
IDs; for a work pair the two `sw1:` IDs. The pipeline adds them to `provenance.sourceRecordIds`
of every deterministic and probabilistic decision (CLAUDE.md rule 6). Chosen over citing each
record key (venue, institution, attribute record) because only ScholarChain stable IDs pass the
core provenance validator for a `SCHOLARCHAIN` record (§6), and the `am1:` and `sw1:` IDs resolve
to those records. Tested in `RepairCoverageSuite`.

**Threat to validity:** the DBLP suffix is DBLP-curated evidence; a human labeler who consults DBLP
uses the same evidence, so agreement on such pairs overstates independent accuracy.

### 8.3 Scoring policy `er-v1` (`scholarchain.er.scoring.ScoringPolicy.V1`)

Score `logistic(bias + Σ w·f)` over present features; an **uncalibrated score, not a
probability**. All values are **a priori, not tuned, no gold labels**; the per-value rationale
is in §10.7. Thresholds per kind: accept 0.95, reject 0.2, LLM band
[0.5, 0.95); the invariant `reject <= llmBandMin <= llmBandMax <= accept` is checked at
construction. Interim boundary convention (DP-1 proposal, pending confirmation): score >= accept
ACCEPTED; score < reject REJECTED; band minimum <= score < band maximum UNRESOLVED `LLM_ELIGIBLE`;
otherwise UNRESOLVED. The digest (SHA-256 of the sorted canonical lines of every value, including
every `er-pipeline-v1` line of §10.8) is pinned by a test together with the version; current value
`47477ab6730df09c465f266a59b0e362d3cdcf2a17cea7c0710ee5ee48c70320` (§8; re-pinned in ER-B2 for
review R-ER-B1-3 NIT-C, was `8979fd0a1a32b63b0be90d733a1375f77ace8125cc058bad7a836ca562adb716`).

### 8.4 X3 state entry

`ExactDecisions.buildRecord` (the shared builder) appends exactly one `state:verified` (ACCEPTED
or REJECTED on `exact-id` or `deterministic-bibliographic`) or `state:candidate` (everything else,
including CONFLICT and UNRESOLVED) to `rulesFired`. Exact-path decisions now carry
`state:verified` (ACCEPTED) or `state:candidate` (CONFLICT, and the deferred
`MENTION_PERSON_RECORD` UNRESOLVED of §10.1).

## 9. Open points for the human

- Particles are not recognised (§3.4). A particle list is a policy change for a later version.
- The forge case-folding assumption (§4.1, rule 4 and 5) is based on the forges' documented
  case-insensitive name resolution; it is not verified against live services (no network).
- `MENTION_PERSON_RECORD` candidates are deferred by the Hadoop stage (X2); the exact policy maps
  them to the researcher level, but no person-record identifiers exist for them in v1.
- **Match-policy review (O8):** researcher ORCID DIFFERENT is a deterministic REJECT; OpenAlex-A
  and Semantic Scholar author DIFFERENT only cap at UNRESOLVED (§10.5). Conservative: never merges.
- **Rule DB-A1 is on the `deterministic-bibliographic` path** although it is identifier-based:
  O1 allows only four paths, and the exact policy (§5) decides only ACCEPTED or CONFLICT for an
  identifier comparison. The `exact-id` path also writes UNRESOLVED, but only for a deferred
  `MENTION_PERSON_RECORD` candidate without an exact decision (§10.1, MINOR-7); it never writes
  REJECTED. A separate path label for DB-A1 would need an O1 amendment.
- **`INSUFFICIENT_EVIDENCE` (§10.3)** is an `er-pipeline-v1` rule (§10.8), part of the digest:
  without name (researcher) or title (work) evidence the score is the bias alone, which would
  REJECT. Proposed for the human review.
- **O9 rules, introduced as interim, approved (H27)** (H15): the DB-W1 guard and its
  generic-title list and 4-token minimum (§10.2, Q3); the generic-work cap (§10.3, Q3 extended);
  the name-only cap (§10.3, Q4; the X3 sufficiency question stays with the human); the
  multi-valued omission (§8.2, Q8); a split-capped pair is never `LLM_ELIGIBLE` (§10.5, Q8); a
  one-sided DBLP suffix stays missing (Q5); unparsable work-author names count as surname
  disagreement (§8.2).
- **Every `er-v1` value is a priori** (§10.7). Calibration and precision/recall need human gold
  labels; none exist, so none are reported.

## 10. Decision pipeline (ER-B1R)

### 10.1 Entry point and order

`Pipeline.decideAll(index, conflicts, policy, ctx): Either[String, Vector[MatchDecision]]` is the
single entry point (for the ER-B2 runner). `conflicts` is `ConflictGroups.detect` over the same
input. Order:

1. Every `WORK_WORK` candidate, in `candidateId` order. Then every mention candidate
   (`MENTION_MENTION`, `MENTION_PERSON_RECORD`), in `candidateId` order. Mention rules can
   therefore use work links whatever the IDs' sort order (tested: DB-M1 through a DB-W1 link).
2. Per pair: `exact-id` (§6) first. An ACCEPTED or CONFLICT stops there. **A CONFLICT is never
   re-decided by a later path** (tested with a pair conflict and a K1 conflict-group hit, both
   with a high score).
3. Then `deterministic-bibliographic` (§10.2), then `probabilistic` (§8.3).

Every candidate gets exactly one decision. The result is sorted by `decisionId` (byte-wise UTF-8)
and does not depend on input order (tested: shuffled papers, candidates and occurrences give
byte-identical canonical JSON). Every decision is built by the shared
`ExactDecisions.buildRecord` and checked by the core validator. A candidate whose decision fails
to build makes the whole call a Left that lists every failing `mc1:`; nothing invalid is
returned. `policyVersion` is `er-exact-policy-v1` on `exact-id` and the scoring policy version
(`er-v1`) on the two other paths. `features` on the non-exact paths are the `er-features-v1`
values (including `exactId.*`); `reasonCodes` hold the path codes, the exact-path detail codes
(for example `EXACT_DIFFERENT_ORCID`) and every `MISSING_<FEATURE>`.

`MENTION_PERSON_RECORD` (deferred, X2): exact path only; without an exact decision it is
UNRESOLVED on `path:exact-id` with `MENTION_PERSON_RECORD_DEFERRED`, confidence 1.0 (R4), policy
version `er-exact-policy-v1`, rules `path:exact-id` and `er-pipeline-v1`, and exactly one
`state:candidate` entry (X3, tested; MINOR-6). So the exact path writes ACCEPTED, CONFLICT, and
this UNRESOLVED (MINOR-7).

### 10.2 Deterministic-bibliographic rules `er-deterministic-v1`

| Rule ID (`rulesFired`) | Kind | Outcome | Condition |
|---|---|---|---|
| `er-deterministic-v1:DB-W1-work-bibliographic-equal` | work | ACCEPTED | `title.normalizedEqual` = 1, `year.distance` = 0 (both years present), `work.authorSurnameAgreement` = 1 (equal team sizes and equal surnames at every position), no authoritative DIFFERENT at work level, and the **DB-W1 guard** (MAJOR-1, O9 Q3, interim): the comparison title has at least 4 non-stopword tokens and its first non-stopword token is not a generic-title word, and both works have at least 2 authors |
| `er-deterministic-v1:DB-M2-same-work-distinct-positions` | mention | REJECTED | both mentions are on the same `sw1:` at two different known positions. Two co-authors of one paper are two people. **Data-error caveat:** a source that lists one person twice on a paper makes this a false REJECT; an exact ACCEPTED (shared ORCID) is decided first and wins (tested). |
| `er-deterministic-v1:DB-A1-orcid-different` | mention | REJECTED | researcher ORCID DIFFERENT (O8, §10.5) |
| `er-deterministic-v1:DB-M1-mention-on-linked-work` | mention | ACCEPTED | the two mentions' works are linked by a **verified** work ACCEPTED (`exact-id` or DB-W1; never a probabilistic one), `order.positionEqual` = 1, `name.surnameJaroWinkler` = 1, `name.givenCompatible` = 1, `name.dblpSuffixRelation` not -1, and no authoritative researcher DIFFERENT. The linking `md1:` is cited in provenance. |

DB-M2 and DB-A1 are evaluated before DB-M1; when both reject rules hold, both are listed. DB-W1
compares surnames only, so two works with one given-name difference can still link; DB-M1 then
refuses the pair whose given names are incompatible (tested). DB-M1 conditions are tested one at a
time (MINOR-6): a pair that differs **only** in position (same name, same verified link) is not
DB-M1, with an equal-position control on the same works; a pair whose DBLP suffixes differ
(`name.dblpSuffixRelation` = -1) is not DB-M1, with an equal-suffix control.

**NIT-5: no "same `sw1:`" branch.** DB-M1 links mentions across two **different** works. Two
mentions on the same `sw1:` at the same position are the same `am1:` (the `am1:` ID is a hash of
the source, the work's source record ID and the position, `StableIds.authorMention`), so no
candidate can pair them; on the same `sw1:` at different positions DB-M2 rejects. A same-work
branch of DB-M1 would therefore never fire, and none is implemented.

**DB-W1 guard (MAJOR-1; O9 Q3, interim, pending the human policy review).** Parameters in
`PipelineRules` and in the digest (§10.8): `MinTitleTokens` = 4 non-stopword tokens,
`MinAuthors` = 2 on both works, a stopword list (English, French and German articles and
prepositions) and a generic-title word list (front matter, editorials, errata and similar:
"preface", "editorial", "introduction", "erratum", "proceedings", "keynote" and others). A title
is generic when its first non-stopword token is in that list. When every other DB-W1 condition
holds but a guard fails, the pair goes to the probabilistic path with
`DETERMINISTIC_WORK_GUARD_TITLE` and/or `DETERMINISTIC_WORK_GUARD_AUTHOR_COUNT` (the "guard
misses"), and there the generic-work cap applies (§10.3). Example (tested): two single-author
"Preface" records of one year by two different authors surnamed Wang give no DB-W1, no DB-M1, and
no ACCEPTED on any path.

### 10.3 Reason codes added by the pipeline

| Code | Meaning |
|---|---|
| `DETERMINISTIC_WORK_BIBLIOGRAPHIC_EQUAL` | DB-W1 fired |
| `DETERMINISTIC_MENTION_LINKED_WORK` | DB-M1 fired |
| `DETERMINISTIC_SAME_WORK_COAUTHORS` | DB-M2 fired |
| `AUTHORITATIVE_DIFFERENT` | researcher ORCID DIFFERENT, REJECTED (DB-A1) |
| `AUTHORITATIVE_DIFFERENT_SPLIT_CAVEAT` | researcher OpenAlex-A or Semantic Scholar author DIFFERENT; outcome at most UNRESOLVED |
| `AUTHORITATIVE_DIFFERENT_DOI_VERSION_CAVEAT` | work-level authoritative DIFFERENT; outcome at most UNRESOLVED |
| `SCORE_ACCEPT`, `SCORE_REJECT`, `SCORE_UNRESOLVED`, `LLM_ELIGIBLE` | boundary convention (§8.3); `LLM_ELIGIBLE` stays UNRESOLVED |
| `SCORE_ACCEPT_CAPPED` | the score crossed accept, but a cap made the outcome UNRESOLVED (MINOR-2); written instead of `SCORE_ACCEPT` |
| `SCORE_LLM_BAND_CAPPED` | the score is in the LLM band, but an authoritative-DIFFERENT cap (O8) holds, so the pair is **not** `LLM_ELIGIBLE` (O9 Q8, interim); written instead of `LLM_ELIGIBLE` |
| `NAME_ONLY_EVIDENCE` | researcher pair on the probabilistic path whose only positive evidence is name, suffix, order, source prior, venue or year: no `coauthor.*` or `affiliation.*` value above 0 and no single-valued `exactId.*` SAME (MAJOR-2; O9 Q4, interim). An ACCEPTED score becomes UNRESOLVED; an in-band score stays `LLM_ELIGIBLE` |
| `GENERIC_OR_SHORT_WORK_EVIDENCE` | work pair on the probabilistic path where either title fails the DB-W1 title guard (or is missing), or either work has fewer than 2 authors (or an unknown author list) (ER-B1R3a; O9 Q3 extended, interim). An ACCEPTED score becomes UNRESOLVED; an in-band score stays `LLM_ELIGIBLE` |
| `DETERMINISTIC_WORK_GUARD_TITLE`, `DETERMINISTIC_WORK_GUARD_AUTHOR_COUNT` | DB-W1 held except the title guard or the author-count guard (§10.2); informational, the pair continues on the probabilistic path |
| `MISSING_EXACT_ID_MULTI_VALUED` | an `exactId.*` feature omitted because a side is multi-valued (§8.2) |
| `INSUFFICIENT_EVIDENCE` | probabilistic path without name (researcher) or title (work) evidence: UNRESOLVED instead of a REJECT on the bias alone |
| `MENTION_PERSON_RECORD_DEFERRED` | §10.1 |

Probabilistic rule entries: `path:probabilistic`, `er-pipeline-v1`, then `er-v1:researcher-score`
or `er-v1:work-score`, plus one entry per cap that turned an ACCEPTED score into UNRESOLVED:
`er-v1:authoritative-different-cap` (O8), `er-v1:name-only-cap` (O9 Q4) or
`er-v1:generic-work-cap` (O9 Q3 extended). A capped ACCEPTED carries `SCORE_ACCEPT_CAPPED`, never
`SCORE_ACCEPT` (MINOR-2). Every non-REJECTED outcome carries the reason code of each cap that
applies; a REJECTED score stays REJECTED (caps limit only upward). A soft cap (name-only, generic
work) is not applied when the pair is already `INSUFFICIENT_EVIDENCE`. Deterministic rule entries:
`path:deterministic-bibliographic`, `er-pipeline-v1`, then the rule ID.

**Name-only threshold (review R-ER-B1-2 MINOR-A; pending the human's decision, policy question
1).** `PipelineRules.hasNonNameEvidence` treats **any value above 0** of `coauthor.jaccard`,
`coauthor.sharedCount`, `affiliation.institutionJaccard` or `affiliation.textTokenJaccard`, or any
`exactId.*` value of exactly 1 (a single-valued SAME), as evidence beyond the name. One shared
affiliation word is therefore enough to lift the `NAME_ONLY_EVIDENCE` cap, after which name
evidence can drive an ACCEPTED. Values of 0.0, an `exactId.*` of 0 or -1, and the name, suffix,
order, year, venue and source-prior features never lift it. This behaviour is pinned, not
endorsed, by `PipelineRulesSuite` ("MINOR-A: …"); a minimum strength is a policy change that
needs the human's decision and a new version.

### 10.4 X3 state and confidence

X3 resolution, no core change: every decision carries exactly one `state:verified` or
`state:candidate` entry (§8.4). `verified` = ACCEPTED or REJECTED on `exact-id` or
`deterministic-bibliographic`; `candidate` = everything else (every probabilistic outcome, every
UNRESOLVED and CONFLICT, later LLM outcomes). Tested on every path.

Confidence: on `probabilistic` it is the `er-v1` score `logistic(bias + Σ w·f)`, an
**uncalibrated score, not a probability** (no gold labels); on `exact-id` and
`deterministic-bibliographic` it is 1.0 (R4: the outcome follows deterministically from the rule).

### 10.5 Authoritative DIFFERENT (decision O8)

On every non-exact path an authoritative DIFFERENT never yields ACCEPTED:

- researcher **ORCID** DIFFERENT: REJECTED, `AUTHORITATIVE_DIFFERENT` (DB-A1). An ORCID iD is
  asserted by the person.
- researcher **OpenAlex-A or Semantic Scholar author** DIFFERENT: at most UNRESOLVED,
  `AUTHORITATIVE_DIFFERENT_SPLIT_CAVEAT`. These IDs are algorithmic disambiguation; OpenAlex is
  known to split one author across several A IDs, so a difference is not proof of two people.
- **work** (DOI, arXiv, OpenAlex W, Semantic Scholar paper or corpus) DIFFERENT: at most
  UNRESOLVED, `AUTHORITATIVE_DIFFERENT_DOI_VERSION_CAVEAT` (§5.2 DOI-versions caveat). DB-W1
  does not fire.

A REJECTED score is kept as REJECTED (the cap limits only upward). Each case is tested with a
high non-ID score, including a policy whose bias alone would accept. The ER-C cluster re-check
stays binding: no cluster may hold disjoint authoritative values of one namespace.

A capped ACCEPTED score is written `SCORE_ACCEPT_CAPPED` with rule `er-v1:authoritative-different-cap`.
A capped score inside the LLM band is written `SCORE_LLM_BAND_CAPPED` and is **never**
`LLM_ELIGIBLE` (O9 Q8, interim): such pairs are not sent to the LLM.

**O8 binds the LLM path (MINOR-2).** The `llm-adjudicated` path (ER-D) must never write ACCEPTED
for a pair that carries `AUTHORITATIVE_DIFFERENT`, `AUTHORITATIVE_DIFFERENT_SPLIT_CAVEAT` or
`AUTHORITATIVE_DIFFERENT_DOI_VERSION_CAVEAT`. Under the current rules such pairs never reach it
(they are REJECTED or `SCORE_LLM_BAND_CAPPED`, never `LLM_ELIGIBLE`); ER-D must also refuse them
itself, so that a later rule change cannot open the path. It does so twice: such a pair is not
sendable (§14.1), and any model answer on it, ACCEPT, REJECT or ABSTAIN, is refused as a
`LLM_ROUTING_INTEGRITY_ERROR` and never persisted (§14.4, H16 Q2). Only **authoritative**
namespaces count (O16): an `EXACT_DIFFERENT_<NS>` code or an `exactId.<ns>` feature at -1 blocks
the LLM path only when `<NS>` or `<ns>` is authoritative (§4.2); a supporting namespace
(`repo-url`) does not, and an unknown namespace fails closed and counts. Pairs capped only by
`NAME_ONLY_EVIDENCE` or `GENERIC_OR_SHORT_WORK_EVIDENCE` may be `LLM_ELIGIBLE` (§10.3).

### 10.6 Read-only inspection (`scholarchain.er.tools.InspectRun`)

`sbt "entityResolution/runMain scholarchain.er.tools.InspectRun <root> <hadoop run>"` loads one
run, prints index counts, record coverage, the NIT-R3 counts (§7) and a smoke run of
`decideAll` under `er-v1` (decisions per path and outcome). It also prints the
`differingDuplicates` count per record type (only types with at least one such key, MINOR-8) and
the counts of the reason codes `LLM_ELIGIBLE`, `INSUFFICIENT_EVIDENCE`, `NAME_ONLY_EVIDENCE`,
`GENERIC_OR_SHORT_WORK_EVIDENCE`, `SCORE_ACCEPT_CAPPED`, `SCORE_LLM_BAND_CAPPED`, the DB-W1 guard
misses, the DB-W1 and DB-M1 codes, `MISSING_EXACT_ID_MULTI_VALUED` and every `AUTHORITATIVE*`
code. It writes nothing. Not a decision run: the run ID is a fixed seeded ID and the time a fixed
instant.

### 10.7 Per-value rationale of `er-v1`

Every value is **a priori, not tuned, no gold labels** (H9, H13). No value was fitted on any
data; no evaluation split exists. Scale: the logistic of 0 is 0.5; +3 is about 0.95; -5 about
0.007.

| Value | Setting | Rationale |
|---|---|---|
| researcher `bias` | -5.0 | Most blocked mention pairs share only a surname key and are different people; with no evidence the score is about 0.007. |
| `name.formJaroWinkler` | 2.0 | Whole-name similarity is the strongest non-ID signal, but name equality is not identity (CONTRACTS.md §3.6). The name features alone give -5 + 2 + 1 + 1.5 + 1 = 0.5, score about 0.62. **Correction (MAJOR-2):** the weights alone do not keep name evidence below accept: an equal DBLP suffix (+1.5), the `DBLP\|DBLP` prior (+0.5) and an equal venue (+0.5) reach z = 3.0, score 0.9526 ≥ 0.95. What prevents an ACCEPTED on such evidence is the `NAME_ONLY_EVIDENCE` cap (§10.3; O9 Q4, interim), not the weights; the work-level counterpart is `GENERIC_OR_SHORT_WORK_EVIDENCE` (§10.3). |
| `name.surnameJaroWinkler` | 1.0 | Partly redundant with the form similarity; blocking already selects similar surnames. |
| `name.givenCompatible` | 1.5 | Range {-1, 1}: an incompatible given name is strong negative evidence, a compatible one moderate support. |
| `name.givenFullEqual` | 1.0 | Full given names equal is more specific than initials compatible. |
| `name.dblpSuffixRelation` | 1.5 | {-1, 1}: DBLP's curated homonym suffix separates people with the same name; source-curated, so threat to validity (§8.2). |
| `order.positionEqual` | 0.25 | Weak: the same person often has different positions on different papers. |
| `order.relativePositionDistance` | -0.25 | Weak negative: a role change (first versus last author) is common. |
| `coauthor.jaccard` | 3.0 | Shared collaborators are the strongest bibliographic evidence for one person beyond the name. |
| `coauthor.sharedCount` | 0.6 | Up to +3.0 at the cap of 5; rewards several shared coauthors over one. |
| `affiliation.institutionJaccard` | 1.5 | Same institution ID supports identity; people move, so moderate. |
| `affiliation.textTokenJaccard` | 1.0 | Noisier than IDs; generic words are removed. |
| `year.distance` | -0.03 | About -0.9 at the 30-year cap: careers are long, so time is weak evidence. |
| `venue.idEqual` | 0.5 | Researchers publish repeatedly in the same venues; weak. |
| `venue.nameTokenJaccard` | 0.5 | As above, from text. |
| `citation.neighbourhoodJaccard` | 0.0 | Always missing in v1 inputs; a zero weight keeps the definition without effect. |
| `source.pairPrior` | 1.0 | A multiplier of the per-source-pair prior below. |
| `exactId.orcid` | 4.0 | SAME (1) is near-proof; DIFFERENT (-1) decides REJECTED before scoring (DB-A1), so -4 only matters if the rule changes. |
| `exactId.openalex-a` | 3.0 | Strong but algorithmic (splits, O8). |
| `exactId.s2-author` | 2.0 | Algorithmic; weaker than OpenAlex because no curated record carries it (coverage unavailable). |
| researcher `accept` / work `accept` | 0.95 | High bar: a false merge corrupts the graph more than a missed merge; about z ≥ 2.94. |
| researcher `reject` / work `reject` | 0.2 | Below 0.2 the evidence leans clearly against; about z < -1.39. |
| `llmBandMin` | 0.5 | Pairs with at least even odds that are not accepted go to the LLM band. |
| `llmBandMax` | 0.95 | Equal to accept, so the band is [0.5, 0.95); 0.2 to 0.5 stays UNRESOLVED without the LLM (budget). |
| researcher prior `DBLP\|DBLP` | 0.5 | Within DBLP, curated disambiguation makes same-source pairs with a matching name slightly more likely the same person. |
| researcher prior `CROSSREF\|CROSSREF` | -0.25 | Crossref author strings are uncurated; slight penalty. |
| other researcher pairs | 0 | No a priori reason to prefer a cross-source pair. |
| work `bias` | -6.0 | Most blocked work pairs share only a title prefix. |
| `title.normalizedEqual` | 3.0 | Equal comparison titles are strong evidence; short generic titles are the risk, hence not decisive alone. Short, generic or single-author work pairs are additionally capped by `GENERIC_OR_SHORT_WORK_EVIDENCE` (§10.3; interim) and excluded from DB-W1 by its guard (§10.2; interim). |
| `title.tokenJaccard` | 2.0 | Word overlap. |
| `title.levenshteinSimilarity` | 2.0 | Character-level similarity catches typos and punctuation. |
| work `year.distance` | -1.0 | Versions of one work are usually within a year or two; each year of distance costs 1. |
| work `venue.idEqual` | 0.5 | Preprint and published versions often differ in venue; weak. |
| work `venue.nameTokenJaccard` | 0.5 | As above. |
| `work.authorSurnameAgreement` | 2.0 | The same author sequence is strong evidence of one work. |
| `work.authorCountRatio` | 1.0 | Equal team sizes support, but versions add or drop authors. |
| work `source.pairPrior` | 1.0 | Multiplier of the priors below. |
| work prior `DBLP\|DBLP`, `OPENALEX\|OPENALEX`, `CROSSREF\|CROSSREF` | -0.5 each | A source rarely holds two records of one work; a same-source pair is more likely two works with similar titles. |
| `exactId.doi` | 2.0 | SAME decides on the exact path; DIFFERENT (-2) is a penalty, not proof (DOI versions). |
| `exactId.arxiv` | 2.0 | As DOI. |
| `exactId.openalex-w` | 2.0 | As DOI. |
| `exactId.s2-paper`, `exactId.s2-corpus` | 1.5 each | Two forms of one ID; each weaker so that both together do not dominate. |
| `exactId.repo-url` | 0.5 | Supporting only (§4.2). |

### 10.8 Pipeline rule set `er-pipeline-v1` (`scholarchain.er.scoring.PipelineRules`)

The rules that change outcomes without being weights or thresholds (review R-ER-B1 MINOR-3). The
label `er-pipeline-v1` is written into `rulesFired`, after the path entry, of every
deterministic-bibliographic and probabilistic decision and of the `MENTION_PERSON_RECORD`
deferral (path `exact-id`). Exact-path ACCEPTED and CONFLICT decisions do not carry it: they are
final before any pipeline rule runs, and their rule set is `er-exact-policy-v1` (review
R-ER-B1-2 NIT-A). Every parameter is one canonical line; `PipelineRules.canonicalLines` returns them sorted
and distinct (byte-wise UTF-8), and `ScoringPolicy.canonicalText` adds them to the `er-v1` lines,
so the `er-v1` digest (§8, §8.3) covers them. Canonical lines (set values are sorted and joined
with commas):

| Canonical line | Rule |
|---|---|
| `pipeline.version=er-pipeline-v1` | the label |
| `pipeline.dbW1.features=title.normalizedEqual=1.0,work.authorSurnameAgreement=1.0,year.distance=0.0` | DB-W1 feature conditions, the data `Pipeline.decideWork` tests (`PipelineRules.DbW1Features`) |
| `pipeline.dbW1.conditions=features-equal,no-authoritative-different,title-specific,both-works-minAuthors` | DB-W1 condition descriptor (§10.2) |
| `pipeline.dbM1.features=name.givenCompatible=1.0,name.surnameJaroWinkler=1.0,order.positionEqual=1.0` | DB-M1 feature conditions (`PipelineRules.DbM1Features`) |
| `pipeline.dbM1.blockingFeatures=name.dblpSuffixRelation=-1.0` | DB-M1 blocking value (`PipelineRules.DbM1Blocking`) |
| `pipeline.dbM1.conditions=no-dbM2-or-dbA1-reject,no-authoritative-different,features-equal,no-blocking-feature,verified-work-link(exact-id-or-dbW1-accepted)` | DB-M1 condition descriptor (§10.2) |
| `pipeline.dbM2.conditions=same-source-work,both-positions-known,positions-differ` | DB-M2 condition descriptor (§10.2) |
| `pipeline.mentionPersonRecord=exact-path-only,otherwise-unresolved-deferred` | the `MENTION_PERSON_RECORD` deferral (§10.1, X2) |
| `pipeline.features.sharedCoauthorCap=5` | cap of `coauthor.sharedCount` (`Features.SharedCoauthorCap`) |
| `pipeline.features.yearDistanceCap=30` | cap of `year.distance` (`Features.YearDistanceCap`) |
| `pipeline.features.affiliationStopwords=<the full list>` | words removed before `affiliation.textTokenJaccard` (`Features.AffiliationStopwords`) |
| `pipeline.dbW1.minTitleTokens=4` | DB-W1 guard: non-stopword title tokens (§10.2; O9 Q3, interim) |
| `pipeline.dbW1.minAuthors=2` | DB-W1 guard and generic-work cap: authors on both works (interim) |
| `pipeline.dbW1.titleStopwords=<26 words>` | words not counted as title tokens |
| `pipeline.dbW1.genericTitleWords=<35 words>` | generic-title list; a title whose first non-stopword token is listed is generic (interim) |
| `pipeline.cap.splitNamespaces=openalex-a,s2-author` | researcher namespaces whose DIFFERENT only caps (O8) |
| `pipeline.cap.workAuthoritativeDifferent=all-work-namespaces` | every work-level DIFFERENT caps (O8, DOI versions) |
| `pipeline.cap.llmEligible=never` | an authoritative-DIFFERENT-capped pair is never `LLM_ELIGIBLE` (O9 Q8, interim) |
| `pipeline.cap.genericWork=either-title-fails-dbW1-guard-or-either-work-below-minAuthors` | the generic-work cap (§10.3; ER-B1R3a, interim) |
| `pipeline.cap.genericWork.llmEligible=allowed` | a generic-work-capped pair may be `LLM_ELIGIBLE` (interim) |
| `pipeline.nameOnly.nonNameEvidence=affiliation.institutionJaccard,affiliation.textTokenJaccard,coauthor.jaccard,coauthor.sharedCount,exactId.*=1` | features that count as evidence beyond the name (value above 0; any single-valued exact-ID SAME) (O9 Q4, interim) |
| `pipeline.insufficient.researcher=name.formJaroWinkler` | without it, a researcher pair is `INSUFFICIENT_EVIDENCE` |
| `pipeline.insufficient.work=title.normalizedEqual` | without it, a work pair is `INSUFFICIENT_EVIDENCE` |
| `pipeline.dbA1=orcid-different-reject` | DB-A1 (O8) |
| `pipeline.exactId.multiValued=omit-when-either-side-has-more-than-one-distinct-normalized-valid-value,all-namespaces` | the multi-valued omission (§8.2; O9 Q8, interim). Was `pipeline.exactId.multiValued=omit` until ER-B2 (NIT-C), which did not say that the count is over normalized valid values (MINOR-C) |

A change to any of these lines changes the digest, and the pinned test fails until the version is
reconsidered. Lines that hold data the code reads (`*.features`, `*.blockingFeatures`, the caps,
the word lists, the counts) change automatically with the code. Lines that end in `conditions`,
`mentionPersonRecord`, `cap.*` descriptors, `nameOnly.*`, `pipeline.dbA1` and
`pipeline.exactId.multiValued` (review R-ER-B1-3 NIT-C) are **descriptors maintained by
hand**: a logic change behind them leaves the digest unchanged unless the descriptor is edited
too, so any change to that logic must edit its descriptor (review R-ER-B1-2 MINOR-E; residual
risk). Rows marked interim are the conservative O9 answers, **approved (H27)**; each only
removes ACCEPTED outcomes.

## 11. ER-B2: the resolution run (`scholarchain.er.ResolveRun`)

### 11.1 Command

Six arguments, all required, no defaults (usage text in the Scaladoc):

```text
sbt -batch "entityResolution/runMain scholarchain.er.ResolveRun <curated root> <hadoop run> <output root> <er run ID> <decidedAt> <policy version>"
```

- `hadoop run`: `run1:<uuid>` or `run-<uuid>`, read as in §7 (one run only);
- `er run ID`: `run1:<uuid>`, different from the Hadoop run;
- `decidedAt`: ISO-8601 UTC ending in `Z`; the logical time of every decision (and an input of
  each `md1:` ID). The manifest `startedAt` is the real wall-clock start of the run, read once from
  an injected `java.time.Clock` (`Clock.systemUTC()` in `main`; fixed in tests) (review R-ER-B2
  MINOR-1, O10 P2);
- `policy version`: a known version (`ResolveRun.KnownPolicies`; only `er-v1`, the interim O9
  policy).

Exit status: 0 success; 1 run failure, always with an `error:` message on standard error (load
error, any invalid input line, a corrupt or truncated gzip part, any I/O exception of load, walk,
directory creation or write (review R-ER-B2 MINOR-2), a selected-run directory without `_SUCCESS`
for any record type the run reads, empty directories included (MINOR-3, O10 P3), no
`match-candidates` directory for the run (checked on the record-type path segment, NIT-2), an
existing output directory, a pipeline or validation error); 2 usage error (wrong argument count, malformed run ID or label, non-UTC
`decidedAt`, unknown policy, ER run equal to the Hadoop run). Tested in `ResolveRunSuite`.

### 11.2 Outputs (O5, interim)

Under `<output root>/derived/entity-resolution/run=run-<uuid>/`:

| File | Content |
|---|---|
| `match-decisions/part-00000.jsonl.gz` | every decision (ACCEPTED, REJECTED, UNRESOLVED, CONFLICT) of `Pipeline.decideAll`, sorted by `decisionId` (byte-wise UTF-8), one `Json.canonicalLine` plus `\n` each, one gzip stream; each re-checked with the core validator before writing |
| `match-decisions/_SUCCESS` | empty, written after the part file |
| `conflict-groups.json` | fields (NIT-6): `runId` (this ER run), `hadoopRunId` (the run read), `policyVersion` (`er-exact-policy-v1`), `groupsExamined`, `multiMemberGroups`, `conflictGroupCount`, and `conflictGroups`, each with `groupKey` (`<core namespace>:<value>`), `namespace`, `level` (declared wire values `Researcher` or `Work`, `ResolveRun.levelWire`; the ER-B2 spelling is kept), `members` and `disagreements` (`namespace`, then per `member` its `values`). The K1 `ConflictReport` (canonical JSON), built with `ConflictGroups.detect(index.occurrences)` from the same `CuratedIndex` that is resolved (review R-ER-AR NIT-R2; no main code uses the empty report, tested) |
| `coverage.json` | namespace coverage (§4.4), record-type coverage (§8.1), `citationCoverage` = coverage unavailable, and per candidate kind the count of decisions carrying each feature and each `MISSING_*` code |
| `summary.json` | counts by kind × outcome × path × state (the path is the `path:` entry of `rulesFired`, NIT-1), unresolved rate per kind, `LLM_ELIGIBLE` count per kind, `MISSING_*` counts, candidate, decision, input-error and conflict-group counts, unread runs; input hygiene (MINOR-3): `blankLines` (total), `duplicateCandidates` (`ids`, `copies`), `differingDuplicates` (per bibliographic record type, keys whose copies differ) and `skippedDirectories` (the list, relative to the curated root: directories without a `run=` segment; an incomplete selected-run directory fails the run instead) |
| `_RUN_COMPLETE.json` | core `RunComplete`, format `run-complete-v1` (D4-4; CONTRACTS.md §6.4; work order E1), one canonical line plus `\n`, written **last**: `stage` = `entity-resolution`, `parentRunIds` = the Hadoop run, `policyVersions` and `codeVersion` = the manifest's, and `files` = every other file of the run directory (relative path, size, SHA-256, and the decompressed line count of each `.jsonl.gz`; `null` otherwise), `_SUCCESS` files included, the marker itself excluded. No timestamp |
| `run-manifest.json` | core `RunManifest`, one canonical line plus `\n`: stage `entity-resolution`; `parentRunIds` = the Hadoop run; `policyVersions` = every label of §1 (`compare-normalization`, `exact-id`, `exact-policy`, `features`, `scoring`, `deterministic`, `pipeline`); `parameters` = the six arguments (`arg.*`), the thresholds per kind (`threshold.<kind>.*`) and `policy.digest`; `inputs` = every selected-run directory of every record type `CuratedIndex.load` reads (review R-ER-B2 MAJOR-1, O10 P1; CONTRACTS.md:1010-1011): `match-candidates`, `author-mentions`, `works`, `exact-identifiers`, `person-records`, `mention-teams`, `mention-authorships`, `source-mention-attributes`, `source-work-attributes`, `venues`, `institutions`, taken from the one list `CuratedIndex.ReadRecordTypes` (`ResolveRun.InputRecordTypes` is that list, so the two cannot drift; tested); `provenance.sourceRecordIds` (the `ds1:` IDs) and `upstreamSnapshots` are derived from those inputs; `startedAt` = the wall-clock start (§11.1); validated with the core validator |

Everything is written to a temporary directory `_tmp-run=<label>-*` beside the target and moved
into place with one atomic rename. **Marker (D4-4, E1):** after every output file and every
`_SUCCESS` is in the temporary directory, `ResolveRun.writeRunComplete` lists that directory
(`ResolveRun.listing`), builds the marker with core `RunCompletion.build` (marker path
`ResolutionLayout.Files.RunComplete`), writes it to a temporary file `_tmp-run-complete-<random>.json`
inside the temporary directory (mode 644) and moves it into place as `_RUN_COMPLETE.json`; then
the mode is set and the directory is renamed. A failure to build or write the marker deletes the
temporary directory, publishes nothing and exits 1 (tested with a `private[er]` `markerWriter`
hook). A published run verifies with core `RunCompletion.verify` against its own listing
(tested). A failed write, including a failure after a partial write,
deletes the temporary directory (tested), and a load or input failure happens before any output
directory is created. An existing target is a run failure (write-once).

- **Mode (MINOR-4, O10 P6; repaired in ER-C1 for review R-ER-B2-2 MINOR-N1):** the temporary
  directory is created with mode 700 and set to **755** (`ResolveRun.RunDirPermissions`) **before**
  the rename, inside the same `Try` as the writes. So the published directory is never 700, and a
  failure to set the mode (for example on a filesystem without POSIX permissions) deletes the
  temporary directory, publishes nothing and exits 1 with an `error:` message; a rerun is then
  possible (tested: the mode is observed on the temporary directory before the rename). Files
  inside keep the process umask. Policy questions Q1 (fatal or skipped without POSIX permissions)
  and Q2 (755 regardless of umask) stay with the human; current behaviour: fatal, 755.
- **Test hook (NIT-N2):** the `beforeMove` hook is on a `private[er]` overload of `run`; the public
  `run(args)` and `run(args, clock)` have no hook.
- **Arguments (NIT-N6):** path parsing is inside `parseArgs`' error handling, so a malformed path
  (for example one with a NUL character) is a usage error, exit 2 (tested).
- **NIT-N1:** `CuratedIndex.ReadRecordTypes` is built with `toList`, without a cast.
- **NIT-N3 (documented only):** the runner (`ResolveRun.runInputs`, for the manifest inputs and the
  `_SUCCESS` check) and the loader (`CuratedIndex.load`) select run directories separately. Under
  the core layout they agree; the "cannot drift" guarantee covers the record-type list only
  (`InputRecordTypes` is `ReadRecordTypes`), not the directory selection.
- **NIT-N5 (documented only):** `inputErrors` in `summary.json` is always 0 in a successful run,
  because any invalid input line fails the run (exit 1) before output exists. The field is kept as
  a stable shape.
- **Leftovers and the time-of-check gap (NIT-3):** a process killed between creating the
  temporary directory and the rename (or a failed delete) can leave a `_tmp-run=<label>-<random>`
  directory beside the target. Such a directory is never read as a run; it is removed by hand.
  Write-once is checked with `Files.exists` before the run; a second run that creates the target
  between that check and the rename makes the rename fail (exit 1) when that target already holds
  files (a non-empty directory cannot be replaced by `ATOMIC_MOVE`); the check itself is not
  atomic. The file name `part-00000.jsonl.gz` follows the work order;
it is not the core curated `part-r-NNNNN` name, and the directory is not under `curated/`.

**Root- and time-dependent file:** `run-manifest.json` carries `arg.output-root` (and
`arg.curated-root`, and the input URIs) and the wall-clock `startedAt` (MINOR-1), so it differs
between output roots and between runs. `_RUN_COMPLETE.json` lists the manifest's size and SHA-256,
so it differs in that one entry only (E1, tested). Every other file is byte-identical for the same inputs,
arguments and policy, whatever the output root and the time (tested byte for byte in
`ResolveRunSuite`, and on the HP5 data below).

`CodeVersion` (`scholarchain-entity-resolution/er-b2` at ER-B2; `er-d2` at §14.7, R-ER-D2b-2
NIT-D; now `er-e1`, Phase 6 work order E1) is a hand-maintained literal (NIT-7), pending open point P8.

Not delivered in ER-B2: the evidence sidecar planned in §6.

### 11.3 Run on the HP5 data (scratchpad only, nothing committed)

Input: HP5 run A (`<scratchpad>/p5-real-run-a`, Hadoop run
`run1:5a1e3c00-0000-4000-8000-000000000005`). Two runs, ER run
`run1:5a1e3c00-0000-4000-8000-0000000000e1`, `decidedAt` `2026-11-16T00:00:00Z`, policy `er-v1`
(digest `47477ab6…0320`), output roots `p5-er-run-a` and `p5-er-run-b`:

```text
sbt -batch "entityResolution/runMain scholarchain.er.ResolveRun <scratchpad>/p5-real-run-a run1:5a1e3c00-0000-4000-8000-000000000005 <scratchpad>/p5-er-run-a run1:5a1e3c00-0000-4000-8000-0000000000e1 2026-11-16T00:00:00Z er-v1"
```

(the second run differs only in `p5-er-run-b`). Both exited 0 with 58 578 decisions (equal to the
candidate count; 0 input errors). `conflict-groups.json`, `coverage.json`, `summary.json`, the
part file (sha256 `16391204…d5c3`) and `_SUCCESS` were byte-identical; `run-manifest.json` differed
only in `arg.output-root`. Wall clock about 62 s and 64 s per sbt invocation (including sbt
start-up), peak resident set of the sbt process about 1.5 GB (`/usr/bin/time -l`). Every outcome
is from a priori values (§10.7); no gold labels exist, so no precision, recall or calibration is
reported.

ER-B2R (review R-ER-B2 repairs) reran the same command with output roots `p5-er-run-c` and
`p5-er-run-d`; the results are in the ER-B2R agent report. The repairs change no policy, feature
or decision, so the part file must keep sha256 `16391204…d5c3`; `summary.json`,
`conflict-groups.json` and `run-manifest.json` change shape (§11.2).

### 11.4 Open points from review R-ER-B2 (deferred to the human, current behaviour kept)

- **P4 (with DP-4):** no top-level completion marker for the run directory; completeness rests on
  the local atomic rename, which S3 does not offer. **Closed by D4-4 (E1):** `_RUN_COMPLETE.json`
  (§11.2); on S3 it is the last object written (CONTRACTS.md §6.4).
- **P5 (with DP-4):** the part file is `part-00000.jsonl.gz`, not the core `part-r-NNNNN` name.
  **Closed by D4-2/D4-3:** `er-layout-v1` keeps the names, and the core reading rule reads every
  `.jsonl.gz` data file by rule, not by name (CONTRACTS.md §6.3).
- **P7:** an INVALID value in the same namespace as an authoritative SAME gets no reason code
  (§5.1).
- **P8:** `codeVersion` is a hand-maintained literal, not the git commit or build version.
- **P9:** a failed run leaves no manifest (and no output).
- **P10:** `unresolvedRate` counts UNRESOLVED only, not CONFLICT.

## 12. ER-C1: clusters, the binding cluster-conflict check, canonical researchers

Code: `scholarchain.er.cluster.ClusterPolicy`, `Clusters`, `CanonicalResearchers`. Version label
`er-cluster-v2` since Phase 11 (G11-1, cannot-link; `er-cluster-v1` before). Wired into
`ResolveRun` by ER-C2 (§13). No core contract changed: only
`MatchDecision`, `CanonicalResearcher`, `StableIds` and `IdentityAnchor` of core v1 are used.

### 12.1 Input and levels

`Clusters.run(index, conflicts, decisions)` takes the `CuratedIndex`, the K1 `ConflictReport` of
the same index and the `Vector[MatchDecision]` of `Pipeline.decideAll`. Works and researchers are
clustered separately, works first:

- **Work level:** universe = every `sw1:` of `Bibliography.works`; edges = decisions whose two
  sides are `sw1:`.
- **Researcher level:** universe = every `am1:` of `Bibliography.mentions` (author-mention records
  and `WorkRecord.authors`, §8.1); edges = decisions whose two sides are `am1:`.
- A decision with any other side (a `MENTION_PERSON_RECORD` target `src1:dblp:homepages/…`) is no
  edge in `er-cluster-v2`: person-record links, and with them the rank-0 DBLP-PID anchor, are
  deferred (X2, DP-4). Under the current rules such a decision is never ACCEPTED (§10.1).
- An edge with a side outside the universe is not applied and is listed in `outsideUniverse`.

### 12.2 Algorithm and edge order

Union-find over **ACCEPTED** decisions only (REJECTED, UNRESOLVED and CONFLICT are never edges;
since `er-cluster-v2` a REJECTED decision is a cannot-link, §12.3).
Edges are processed in one total order (`ClusterPolicy.edgeOrder`):

1. verified before candidate (X3: `state:verified` in `rulesFired`, §10.4);
2. then descending `confidence`;
3. then the canonical (sourceId, targetId) pair (the two sides in byte-wise UTF-8 order),
   compared byte-wise UTF-8 (O11 Q2, review R-ER-C1 MAJOR-4). The pair does not contain the run
   ID, unlike `decisionId` (`md1:` hashes the run ID), so the order does not depend on the run;
4. then `decisionId`, only between two decisions on one pair. The two are adjacent in the order
   and see the same two clusters: if the first is applied or redundant, the second is redundant;
   if the first is refused, the second is refused by the same check (review R-ER-C1-2 N-NIT-1). So
   cluster membership does not depend on this last key.

Copies of one `decisionId` are reduced to one (the smallest canonical JSON, §7), in `Clusters.run`
before clustering, so each decision is returned once (NIT-1). An edge whose two
sides are already in one cluster is `redundant`. Before an edge joins two clusters, the conflict
check (§12.3) runs on the two clusters as they are at that point; a refused edge is not applied
and the clusters stay apart. Order dependence is resolved only by this edge order: the result does
not depend on the order of decisions, candidates or occurrences in the input (tested with
shuffles). Every entity of the universe is in exactly one cluster; entities without an applied
edge are singletons. Clusters are output with sorted members, sorted by first member.

### 12.3 Binding cluster-level conflict check (review R-ER-AR MINOR-R1)

An edge is **not applied** when the merged cluster would contain any of:

| Rule | Reason code | Cited causes |
|---|---|---|
| Two or more distinct values in the merged cluster, whatever their overlap (O11, review R-ER-C1 BLOCKER-2), in a single-valued authoritative namespace: researcher ORCID, OpenAlex A, Semantic Scholar author; work arXiv, OpenAlex W, Semantic Scholar paper, Semantic Scholar corpus | `CLUSTER_CONFLICT_<NS>` (`ORCID`, `OPENALEX_A`, `S2_AUTHOR`, `ARXIV`, `OPENALEX_W`, `S2_PAPER`, `S2_CORPUS`) | the members of both sides that carry a value in that namespace |
| Two distinct mentions of one work, unless both positions are known and equal (co-authors; O11 Q6, review R-ER-C1 MAJOR-3). One work is: the same source work `sw1:`; the same `AuthorMention.workId`; or the same **work cluster** (work clustering runs first, §12.2), which catches a DBLP record P and an OpenAlex record P' of one paper | `CLUSTER_CONFLICT_SAME_WORK` | the mentions of both sides on that work |
| A member of a K1 conflict group together with a member whose values disagree with it in that group (the pair has disjoint values in a disagreement namespace of the group, §5.3) | `CLUSTER_CONFLICT_<NS>` of the disagreement namespace and `CLUSTER_CONFLICT_GROUP:<group key>` | the two disagreeing members |
| **Cannot-link (`er-cluster-v2`, human decision G11-1, review R-P11-1C MAJOR-1):** a member of one side and a member of the other side connected by a pairwise decision stored as **REJECTED**, whatever produced it (a probabilistic score REJECT, an LLM REJECT, or a deterministic or exact-path REJECTED) | `CLUSTER_CONFLICT_REJECTED_DECISION` | the `md1:` ID of every such REJECTED decision and both of its sides |

- Values are normalized valid values. **The earlier overlap rule is withdrawn (O11):** a merge
  that leaves two or more distinct values in the cluster is refused even when the two sides
  overlap. Examples (tested): OpenAlex A {A1, A2} (one member that really carries both) against
  {A2} is refused; m1 {X}, m2 {X, Y}, m3 {Y} never yields a cluster with X and Y (tested in three
  edge orders, not all six; review R-ER-C1-2 N-NIT-4. The general claim rests on the induction
  that every merge leaves at most one value per namespace, not on exhaustive tests). A member
  that itself carries two values of one namespace therefore stays a singleton.
- **DOI rule:** DOI is **not** a single-valued namespace for clusters. A preprint DOI and the
  published DOI of one work are both legitimate (DOI-versions caveat, §5.2), so two different DOIs
  alone never block a work merge (tested control). A DOI disagreement blocks a merge only through
  the K1 rule, when the two works disagree inside a K1 conflict group (tested: OpenAlex W group,
  DOIs disagree, `CLUSTER_CONFLICT_DOI` and `CLUSTER_CONFLICT_GROUP:openalex:W…`).
- Reason codes, in order: `CLUSTER_CONFLICT`; the namespace codes in namespace declaration order;
  `CLUSTER_CONFLICT_SAME_WORK`; the group codes sorted; `CLUSTER_CONFLICT_REJECTED_DECISION`.
- The causes cited are the members named above (and, for the cannot-link rule, the REJECTED
  `md1:` IDs), sorted and distinct, without the edge's own two sides when other causes exist.
- **Cannot-link rule (G11-1), fail closed.** Before an edge joins clusters A and B, every REJECTED
  decision of the same level (both sides `am1:`, or both `sw1:`; copies of one `decisionId` count
  once) with one side in A and the other in B refuses the edge. Only REJECTED is a cannot-link:
  UNRESOLVED and CONFLICT decisions keep their earlier meaning in union-find (tested controls);
  a REJECTED decision with a side outside the universe blocks nothing. Because every merge is
  checked, no cluster ever contains both sides of a REJECTED decision, so a REJECTED pair can no
  longer sit silently inside one cluster (the R-P11-1C three-mention scenario: a-b and b-c
  ACCEPTED, a-c REJECTED gives {a, b}, {c}; b-c is refused and rewritten to CONFLICT; tested for
  a score REJECT and an LLM REJECT, at both levels, and under input shuffles). Which edge is
  refused follows the edge order (§12.2): the first applied edge wins, the later one is refused.
- **Rewrite choice (G11-1).** The refused ACCEPTED edge is rewritten to CONFLICT by the existing
  convention below (`er-cluster-v2:cluster-conflict`, the cannot-link code first after
  `CLUSTER_CONFLICT`, the REJECTED `md1:` cited in provenance), because every refused edge is
  rewritten that way and a refused ACCEPTED left as ACCEPTED would contradict the clusters. The
  **REJECTED decision itself is not rewritten**: it already states the outcome the clusters now
  respect, and its `md1:` is what the refusal cites.

**Rewrite of a refused edge.** Its pairwise decision is rewritten to **CONFLICT** before output
(`Clusters.rewrite`):

- `decision` CONFLICT; `confidence` 1.0 (R4: the outcome follows deterministically from the
  cluster rule; not a probability);
- `rulesFired`: the original path entry and pairwise rules, then `er-cluster-v2:cluster-conflict`,
  then exactly one `state:candidate` (the original `state:verified` is removed; X3: CONFLICT is
  candidate);
- `reasonCodes`: the cluster codes above, then the original codes (so the original path evidence,
  for example `EXACT_SAME_DOI:…`, stays visible), then `ORIGINAL_SCORE:<confidence before the
  rewrite>`;
- **MINOR-3 (documented):** the rewritten CONFLICT keeps the original path entry and reason codes
  (for example the `exact-id` rules and codes of an exact ACCEPTED), although the CONFLICT comes
  from the cluster rule; the cluster rule is the `er-cluster-v2:cluster-conflict` entry. The
  probabilistic confidence is replaced by 1.0 and is kept only as the `ORIGINAL_SCORE:<v>` code;
- `provenance.sourceRecordIds`: the original IDs plus the causing members, sorted and distinct;
- `sourceId`, `targetId`, `features`, `policyVersion`, `provenance.policyVersion`, `runId`,
  `decidedAt` and `decisionId` are **unchanged**.
- The result is checked with the core validator; a failure makes `Clusters.run` a Left.

**`md1:` semantics.** `md1:` is `H(sourceId, targetId, policyVersion, runId)`. None of these
inputs changes, so the `md1:` ID is unchanged: there is still exactly one decision per candidate,
and every citation of the ID (for example the work link a DB-M1 decision cites) still resolves.
The cost is that `policyVersion` keeps naming the pairwise policy that produced the evidence, while
the CONFLICT outcome comes from `er-cluster-v2`, named only in `rulesFired`. Writing
`er-cluster-v2` as `policyVersion` would change the `md1:` ID and break those citations. This
choice is an open point for the human (§12.6).

**Rewrite of a DB-M1 decision whose work link was refused (O11 Q5, review R-ER-C1 MAJOR-1).**
Work clustering runs first. Every ACCEPTED DB-M1 decision (`er-deterministic-v1:DB-M1-…`) whose
`provenance.sourceRecordIds` cite a work-link `md1:` that the work-level check refused is
rewritten (`Clusters.rewriteLinkRefused`) before researcher clustering: `decision` UNRESOLVED;
`rulesFired` the original entries without the state, then `er-cluster-v2:link-refused`, then
`state:candidate`; `reasonCodes` `CLUSTER_LINK_REFUSED`, then the original codes; the refused
link(s) cited in provenance; `confidence` 1.0; `md1:`, `policyVersion` and the other kept fields as
above. It is not an edge. Tested: the chain scenario below plus an "Ann Lee" mention pair across b
and c (the b-c link is the refused one) ends UNRESOLVED and b and c are not merged.

**Required scenario (tested through the real pipeline).** a and b share DOI X, b and c share
OpenAlex W Y, a has arXiv P1 and c has P2. K1 finds no conflict group, and the pipeline gives two
exact ACCEPTs. Both are verified with confidence 1.0, so the smaller canonical pair is applied first;
the second is refused with `CLUSTER_CONFLICT`, `CLUSTER_CONFLICT_ARXIV`, rewritten to CONFLICT, and
no cluster holds both a and c. The single-key transitive case (ORCID A, none, ORCID B) is also
tested.

### 12.4 Canonical researchers (`CanonicalResearcher` v1)

`CanonicalResearchers.build(index, clusterRun, ctx)` gives one record per researcher cluster, so
every author mention belongs to exactly one canonical researcher, and unmatched mentions are
singletons (tested). Records are sorted by `researcherId` and each is checked with the core
validator.

**IDs (CONTRACTS.md §3.5, §3.6):**

- `r1:orcid:<iD>` **only** when the cluster holds exactly one normalized ORCID and an ACCEPTED
  decision with both sides in the cluster, **applied or redundant** (review R-ER-C1 MAJOR-2;
  `CanonicalResearchers.clusterEdges`), verifies it: ACCEPTED, first rule `path:exact-id`, `state:verified`, and the
  reason code `EXACT_SAME_ORCID:<iD>` (`CanonicalResearchers.verifiesOrcid`). Then `orcid` is that
  iD and `identityAnchor` is `orcid:<iD>`.
- Otherwise `sr1:` = `StableIds.scholarChainResearcher` of `IdentityAnchor.select` over the
  members' normalized OpenAlex author IDs (rank 1) and `am1:` IDs (rank 2); `identityAnchor` is the
  chosen anchor (`openalex` or `mention`), and `orcid` is None. So an ORCID asserted on a singleton,
  or supported only by a probabilistic or deterministic-bibliographic edge, gives `sr1:` (tested).
- **Collision (DP-5 decided by H21, option b; §12.7):** the formula is unchanged. Clusters that
  would be issued one `researcherId` on a verified anchor are merged in `Clusters.run` when the
  merged cluster passes every §12.3 check (for example two unjoined clusters each with a verified
  ORCID X now give one `r1:orcid:X` researcher, tested). A collision that remains is unmergeable:
  `build` returns a Left that starts `RESEARCHER_ID_COLLISION_UNMERGEABLE:` and lists each
  colliding ID with every cluster (its first mention) and anchor (for example two unjoined
  clusters sharing OpenAlex A100 whose members assert two different ORCIDs, tested). The run
  fails; nothing is returned. (Before H21 every collision failed with the prefix
  `RESEARCHER_ID_COLLISION (DP-5 pending):`, interim O11 Q3.)
- The rank-0 DBLP PID is never used in `er-cluster-v2`: no supported format supplies it for a
  mention, and the entity-resolution-attached form needs a person-record link with `md1:` and
  `src1:` citations (§3.6), which is deferred (X2, DP-4).

**Fields:**

| Field | Rule |
|---|---|
| `displayName` | the most frequent stripped raw name of the members; ties: the smallest in byte-wise UTF-8 |
| `nameVariants` | the distinct stripped raw names, sorted |
| `externalIds` | every normalized OpenAlex author ID (`openalex`) and ORCID (`orcid`) the members carry, **as asserted by the sources, verified or not**, sorted by namespace then ID; Semantic Scholar author IDs have no core namespace and are omitted |
| `mentionIds` | the members, sorted |
| `institutionIds` | the union of the members' institution IDs, sorted and distinct |
| `policyVersion` | `er-cluster-v2` |
| provenance | `SCHOLARCHAIN`, the ER run; `sourceRecordIds` = the member `am1:` IDs and the `md1:` IDs of every ACCEPTED decision inside the cluster, applied or redundant (NIT-5); `upstreamSnapshots` = the members' own snapshots and their upstream snapshots; `policyVersion` `er-cluster-v2` |

**Stability.** With the same decisions and index, the clusters, the rewritten decisions and the
researcher records are byte-identical whatever the input order (tested). **Across run IDs**
(review R-ER-C1 MAJOR-4): the edge order no longer uses `decisionId` as its tie-break (§12.2), so
the same inputs decided under two different run IDs give identical cluster membership and
identical researcher IDs (tested over 20 run IDs); `md1:` IDs, `runId` and the provenance snapshot
label still differ by run, as designed. The earlier claim of stability did not disclose that the
`decisionId` tie-break made membership and `sr1:` run-dependent. Across inputs, an `sr1:`
ID is stable as long as its anchor stays in the cluster (CONTRACTS.md §3.6): it changes when the
anchor's mention leaves the cluster (a split), when a smaller mention or any OpenAlex author ID
joins (a merge), and when a cluster gains a verified ORCID (it moves to `r1:`). An `r1:` ID is
stable while one verified ORCID stays in the cluster. A policy change that adds or removes an edge
can therefore change IDs although the policy version is not a hash input. Identity lineage between
runs is not recorded yet (ER-C2 or DP-4).

### 12.5 Limits

- **Same-work rule and the source-work fallback (MAJOR-3, documented dependence).** The `sw1:`
  and work-cluster slots come from `Views.mention(...).sourceWorkId`, which takes
  `MentionAuthorship.sourceWorkId` and otherwise falls back to a lookup through the work record;
  that fallback is unverified against the Hadoop contract (§8.1). If the fallback gives no
  `sw1:`, the mention has no `sw1:` or work-cluster slot, and only the `AuthorMention.workId` slot
  remains: co-authors on two different source records of one paper are then not caught. A wrong
  fallback `sw1:` could refuse a legitimate merge (fail-safe direction). To be checked on real
  data in ER-C2.
- A work slot with an unknown position (`WorkSlot(k, None)`) is treated as a co-author of every
  other mention on that work (fail-safe; it never merges with them). **This branch is unreachable
  through `Clusters.members`** (review R-ER-C1-2 N-MINOR-3): every universe member has an
  author-mention record, so every slot gets a position. It is tested directly on
  `Clusters.cluster` with hand-built members (`ResolvedSuite`, "WorkSlot(k, None)").
- (Resolved, MAJOR-1) A refused work edge now demotes every DB-M1 ACCEPTED that cites it (§12.3).
- (Resolved, R-P11-1C MAJOR-1, G11-1) A REJECTED decision between two clusters now blocks their
  merge on both paths (§12.3, §12.7). Limits of the rule: (1) it is fail closed, so a wrong
  REJECTED (for example a low probabilistic score on a true match) now also splits a researcher
  who would otherwise have been joined through other mentions, and at the shared-ID merge it turns
  a mergeable collision into an unmergeable one, which fails the run (§12.7); the effect on real
  data has not been measured (no real run under `er-cluster-v2` yet). (2) Which of two
  competing ACCEPTED edges is refused depends on the edge order (§12.2), not on the evidence of
  the REJECTED decision. (3) The rule does not change the pairwise evaluation (§16): precision and
  recall are measured over pairwise decisions, which the rule never changes except for the refused
  ACCEPTED edges rewritten to CONFLICT.
- NIT-2 (documented, not changed): cluster member lists are concatenated on each merge, O(n^2) in
  the largest cluster size; acceptable at gold-set and sample scale, to be revisited for the full
  run.
- Cluster causes cite member IDs, not the `md1:` IDs of the edges that brought them into the
  cluster.

### 12.6 Open points for the human (DP-4 and policy review)

- `md1:` and `policyVersion` of a rewritten decision are kept (§12.3; decided interim by O11 Q1,
  R5 amended).
- DP-5: decided by H21 (option b, merge; §12.7). The "verified" definitions of §12.7, the
  unmergeable fail-closed rule (orchestrator interpretation of H21) and keeping the label
  `er-cluster-v1` are approved (H24 B1-B5).
- Q5 (whether a REJECTED decision blocks a merge): **closed** by the human decision G11-1
  (cannot-link, fail closed, on both paths; label `er-cluster-v2`).
- An `sr1:` researcher keeps unverified asserted ORCIDs in `externalIds` with `orcid` None.
- Output location, file names and identity lineage of clusters and canonical researchers (DP-4).
- Person-record links and the DBLP-PID anchor (X2).

### 12.7 DP-5 option (b): merge on a shared verified identifier (H21, ER-F1)

Code: `scholarchain.er.cluster.SharedIdMerge`, `Clusters.violations`. Human decision H21: records
or clusters that share a **verified** identifier are merged; the existing conflict checks stay
enforced; no merge happens when verified identifiers conflict; the stable-ID formulas are
unchanged. Orchestrator interpretation (conservative, H21): a collision whose merge a check
forbids, or whose shared identifier is not verified, is not merged and the run fails closed.

**Where it runs (`Clusters.run`).** After work clustering (union-find, §12.2), work clusters are
merged (`SharedIdMerge.works`); link rewrites (§12.3) and researcher clustering then run with the
merged work clusters, so the same-work rule sees the merge. After researcher clustering and the
researcher rewrites, researcher clusters are merged (`SharedIdMerge.researchers`). The merge is
not an edge and not a pairwise decision: `match-decisions` and `resolved-decisions` are not
changed by it (tested), and no decision is rewritten because of a merge.

**"Verified", per namespace (from the module's existing rules; approved (H21/H24)):**

| Level | Shared identifier | Verified when | Basis |
|---|---|---|---|
| researcher | `r1:orcid:<iD>` | always: an `r1:` ID is issued only for a cluster with exactly one ORCID and an ACCEPTED `path:exact-id`, `state:verified` edge with `EXACT_SAME_ORCID:<iD>` inside it | §12.4, §10.4 |
| researcher | `sr1:` with an OpenAlex A anchor | **yes, approved (H24 B1).** The anchor is a valid value of the authoritative namespace `openalex-a`, normalized by the exact-ID rule (§4.1), as asserted by a source. An exact SAME in that namespace alone is ACCEPTED with `state:verified` on the exact path (§5.1, §10.4), so the same evidence counts as verified here. Caveat: OpenAlex splits authors (O8), which concerns a DIFFERENT, not a shared value; the human may override this to "not verified", which would turn these collisions into unmergeable failures | §4.1, §5.1, §10.4, H21 names "an OpenAlex A ID" |
| researcher | `sr1:` with an `am1:` mention anchor | cannot collide (a mention is in exactly one cluster); any other anchor kind counts as not verified | §12.4 |
| work | record work ID `w1:doi:`, `w1:arxiv:`, `w1:openalex:` (W) | when **every** record that carries it also carries, in the same namespace, a value whose exact-ID normalization gives this ID through `StableIds.work` (`SharedIdMerge.verifiedWorkId`) | §4.1 |
| work | `w1:dblp:` | **no**: a DBLP record key names one source record, not a work, and is not compared in `er-exact-id-v1` | §4.1 |
| work | `wf1:` | **no**: a hashed fallback, not an identifier | §13.2 |

**K1 overrides "verified" (ER-F1R, review R-ER-F1 MAJOR-1).** At both levels, a shared
identifier whose K1 group key `<ns>:<value>` (`ExactPolicy.groupKeyOf` of the normalized value) is
in `ConflictReport.groupKeys` is **not verified**, whatever the table above says, because a K1
group key makes every pair that shares it a CONFLICT (§5.1). Such a collision is
`UNMERGEABLE_UNVERIFIED_SHARED_ID` followed by `CLUSTER_CONFLICT_GROUP:<key>`, and the run fails
closed. The report is the one `Clusters.run` already receives (from `ConflictGroups.detect` over
the same index); K1 is not computed again. Example (tested): a {A100, O1}, b {A100}, and c {A100,
O2} in another cluster; `openalex:A100` is a K1 key, so {a} and {b} are not merged; the same holds
for a shared DOI that is a K1 key at the work level. Before ER-F1R the only K1 protection was
`Clusters.violations`, which fires only when both members of a forbidden pair are inside the union.

**A CONFLICT decision blocks the merge (ER-F1R; R-ER-F1 Q5, CONFLICT only).** A group is refused
with `UNMERGEABLE_CLUSTER_CONFLICT` followed by `CLUSTER_CONFLICT_DECISION` when a pairwise
decision stored as CONFLICT connects members of two of the clusters being joined. At the work
level this includes an ACCEPTED edge the cluster check refused (it is stored as CONFLICT after the
§12.3 rewrite); at the researcher level the decisions are already rewritten. The causes list the
decision IDs and their two sides.

**A REJECTED decision blocks the merge (`er-cluster-v2`, human decision G11-1, closes Q5).**
Under `er-cluster-v1` a REJECTED decision did not block (Q5 was open). Now a group is refused,
fail closed, when a pairwise decision stored as REJECTED (a probabilistic, LLM, deterministic or
exact-path REJECTED) connects members of two of the clusters being joined, at both levels. It is
reported as for CONFLICT: a `ClusterUnmergeable` with reason codes `UNMERGEABLE_CLUSTER_CONFLICT`,
then any §12.3 codes of `Clusters.violations`, then `CLUSTER_CONFLICT_DECISION` if a CONFLICT
decision also connects them, then `CLUSTER_CONFLICT_REJECTED_DECISION` (the same code as the
union-find refusal, §12.3); the causes list each blocking decision's `md1:` ID and both of its
sides (with any §12.3 causes), sorted and distinct. The REJECTED decision is not rewritten (the merge rewrites no
decision). The clusters stay apart, so the collision check fails the run with the existing
`*_UNMERGEABLE:` diagnostic (tested: researcher and work level, the `resolveClusters` failure, and
controls in which an UNRESOLVED decision or no decision lets the merge happen).

A resolvedWorkId collision is always also a record work ID collision (a representative is a
record work ID of a member of its cluster), so the work level merges on record work IDs only.

**Merge rule `er-cluster-v2:merge-shared-verified-id`** (`er-cluster-v1:merge-shared-verified-id`
before Phase 11).

- Work level: clusters whose members carry one verified record work ID are joined transitively
  into components (through several shared IDs); each component is merged or refused **as a
  whole** (no partial merge).
- Researcher level: clusters issued one `researcherId` by the unchanged formula
  (`CanonicalResearchers.idOf`, shared with `researcher`) form one group.
- The merged cluster must pass `Clusters.violations`, the §12.3 checks over the union: at most one
  value per single-valued authoritative namespace, the same-work (co-author) rule, and the K1
  rule. Each input cluster passed these checks pair by pair, so checking the union is the same as
  checking every pair across the input clusters.
- IDs come from the formulas applied to the merged membership: an `r1:` or OpenAlex `sr1:` group
  keeps its ID (one ORCID or OpenAlex value at most, verified edges stay inside); a work cluster
  gets the §13.2 representative.
- **Provenance.** Each merge is a `ClusterMerge` in `ClusterResult.merges`: `rule`, `sharedIds`
  (each `namespace` and `id`; namespaces `r1:orcid`, `sr1:openalex`, `w1:doi`, `w1:arxiv`,
  `w1:openalex`), `clusters` (first member of each joined cluster), `mergedCluster` (its first
  member) and `size`. `cluster-report.json` lists them per level under `merges`, and the run
  manifest adds `policyVersions.cluster-merge` = `er-cluster-v2:merge-shared-verified-id` (11
  entries without adjudication).
- **Determinism.** Groups, components and merges are ordered by sorted IDs and cluster indices of
  the sorted clusters; the result does not depend on input order, and a rerun gives byte-identical
  outputs (tested with shuffles and two output roots).

**Unmergeable (fail closed).** A refused group is a `ClusterUnmergeable` in
`ClusterResult.unmergeable` (`sharedIds`, `clusters`, `reasonCodes`, `causes`), listed under
`unmergeable` per level in the cluster report (also inside the collision diagnostic's
`clusterReport`). Reason codes: `UNMERGEABLE_CLUSTER_CONFLICT` followed by the §12.3 codes and
the decision codes (`CLUSTER_CONFLICT_DECISION`, and `CLUSTER_CONFLICT_REJECTED_DECISION` since
G11-1, see above), or `UNMERGEABLE_UNVERIFIED_SHARED_ID` (with `CLUSTER_CONFLICT_GROUP:<key>` for
a K1 key). The `sharedIds` namespace of an unverified researcher collision is `r1:orcid` or
`sr1:openalex` when the anchor kind is one of those (for example a K1 key), else the anchor kind. The clusters stay
apart, so the existing collision check (§13.1 step 4) fails the run: exit 1, the existing
diagnostic file, no run directory. Prefixes: `RESEARCHER_ID_COLLISION_UNMERGEABLE:`,
`RESOLVED_WORK_ID_COLLISION_UNMERGEABLE:`, `RECORD_WORK_ID_COLLISION_UNMERGEABLE:`. **Explicit
check (ER-F1R NIT-4):** `resolveClusters` also fails closed on a non-empty `unmergeable` at either
level (`ResolveRun.unmergeableMessage`, message part `CLUSTER_UNMERGEABLE: <w> work and <r>
researcher shared-ID collisions are unmergeable`), so fail-closed does not rely on the collision
check alone. The orchestrator reports such a run to the human as a blocker.

**The decision-level F9 check sees merged work clusters (ER-F1R NIT-5).** `ResolveRun` runs the
decision-level F9 check (§13.4) with `cr.works`, which is the work `ClusterResult` **after** the
merge. A work link decision whose two sides were joined only by a merge is therefore checked
against the merged cluster.

**Versions (bookkeeping).** Phase 11: the label is now `er-cluster-v2` (G11-1, cannot-link; §1);
no real run has been recorded under `er-cluster-v2` yet. History: the cluster label stayed
`er-cluster-v1` through ER-F2, approved (H24 B3). Before ER-F2 no
successful real run had been recorded under it (every earlier real run failed on a collision,
§13.6). ER-F2 run h1 (`run1:5a1e3c00-0000-4000-8000-0000000000e1`, scratchpad only) is the first
successful real run under it: its manifest records `cluster` `er-cluster-v1` and `cluster-merge`
`er-cluster-v1:merge-shared-verified-id` (`ER-F2-report-and-verification.md`). The label is
kept, approved (H24 B3), the same reasoning as O9 for `er-v1`. No core contract or record schema changed; `CanonicalResearcher`
has no field for a merge, so the merge provenance lives in the cluster report and the manifest.

**Limits.**

- A merged mention that no applied edge reaches has no linking decision: its authorship has no
  `matchDecisionId` and confidence 1.0, like a singleton (§13.3; tested).
- Researcher merges do not iterate: the merged group keeps its ID, so no new collision can arise
  from it; any collision that remains is caught by the collision check and fails the run.
- A DOI held only in a record's `doi` field and not in its `workId` does not trigger a merge
  (§13.2 limit).
- The verified definitions and the fail-closed reading are approved (H24 B1-B5). Real-data behaviour was
  measured in ER-F2 (run h1, `ER-F2-report-and-verification.md`): the one `r1:orcid` collision
  merged (`r1:orcid:0000-0001-6885-5185`, 2 clusters into 6 mentions) and the five `w1:doi`
  collisions merged; 0 unmergeable. The cluster stage changed 125 ACCEPTED researcher decisions to
  CONFLICT.

## 13. ER-C2: resolved works, authorships, the F9 check, runner integration

Code: `scholarchain.er.resolve.ResolvedWorks`, `Authorships`, `ReferenceCheck`, `ClusterReport`;
`ResolveRun.resolveClusters`. No core contract changed: `AuthorshipRecord`, `CanonicalResearcher`,
`MatchDecision` and `StableIds.authorship` of core v1 are used as they are.

### 13.1 Cluster stage order and the conflict rules (summary)

`ResolveRun.resolveClusters` runs, after `Pipeline.decideAll` (unchanged), in this order (review
R-ER-C2-2 NIT-A):

1. `Clusters.run` (§12: work clusters, then link rewrites, then researcher clusters);
2. decision-level F9 (`ReferenceCheck.decisionErrors`) on `match-decisions` and
   `resolved-decisions`;
3. `CanonicalResearchers.buildAll`, then `ResolvedWorks.build`;
4. the collision check: researcherId (DP-5), resolvedWorkId (O13 P3) and record work ID (O14 Q1)
   collisions, reported together in one diagnostic. Since H21 (§12.7) every mergeable collision is
   already merged inside step 1, so a collision here is unmergeable and fails the run with the
   `*_UNMERGEABLE:` prefixes;
5. `Authorships.build`;
6. the core validator on every resolved decision;
7. record-level F9 (`ReferenceCheck.all`).

Any failure fails the run (exit 1) and writes no run directory.

Rewrites of ACCEPTED pairwise decisions in the cluster stage (each keeps `md1:`, `policyVersion`,
sides, features, `runId` and `decidedAt`; X3: each ends with exactly one `state:candidate`):

| Cause | Outcome | Rule entry | First reason code | Listed in |
|---|---|---|---|---|
| the edge's merge breaks a §12.3 rule, including the G11-1 cannot-link rule (then `CLUSTER_CONFLICT_REJECTED_DECISION` follows) | CONFLICT | `er-cluster-v2:cluster-conflict` | `CLUSTER_CONFLICT` | `ClusterResult.refused` |
| a DB-M1 decision cites a refused work link (O11 Q5) | UNRESOLVED | `er-cluster-v2:link-refused` | `CLUSTER_LINK_REFUSED` | researcher `ClusterResult.linkRefused` |
| a DB-M1 decision cites a work link with a side outside the work universe, so never cluster-checked (O12, N-MINOR-1) | UNRESOLVED | `er-cluster-v2:link-unchecked` | `CLUSTER_LINK_UNCHECKED` | researcher `ClusterResult.linkUnchecked` |

REJECTED decisions are never rewritten by the cluster stage (G11-1, §12.3).

Link-refused takes precedence over link-unchecked when a decision cites both. Copies of one
`decisionId` whose content differs are reduced to one (smallest canonical JSON) and listed in
`ClusterRun.differingCopies` and the cluster report (N-NIT-5).

**X3 states.** Only ACCEPTED decisions are edges; `state:verified` edges are ordered first
(§12.2); `r1:` needs a verified exact ORCID edge inside the cluster (§12.4); every cluster rewrite
sets `state:candidate`.

**ID rules.** `sr1:`/`r1:` exactly as §12.4 (formula unchanged). A `researcherId` still issued to
two or more clusters after the §12.7 merge (unmergeable) fails the run; the runner then writes the
diagnostic
`<output root>/derived/entity-resolution/_collisions-run=<label>.json` (canonical JSON: the
collision count, each colliding ID with its anchor, every cluster's first mention, size, up to 20
mention IDs and external IDs, and for each pair of clusters the decisions between them or
`NO_DECISION_BETWEEN_CLUSTERS`; plus the cluster report of the failed run) and no run directory.
`au1:` is `StableIds.authorship(workId, mentionId, researcherId)` (CONTRACTS.md:304).

### 13.2 Resolved works (`er-resolved-works-v1`; core `ResolvedWork` v1 since D4-6)

Originally an entity-resolution-owned record (DP-4 evidence). **D4-6 (Phase 6, E1):** promoted to
core `ResolvedWork` v1 with the same field set, wire format and meaning (CONTRACTS.md §5.12);
`scholarchain.er.resolve.ResolvedWork` is now an alias of the core record, so `resolved-works` is
written through the core codec, and the bytes are unchanged (tested against the pre-D4-6 field
set, and on the real run h3, §13.6).
For each work cluster, the representative work ID is chosen from the members' `WorkRecord.workId`
values (each already chosen by Hadoop with the `w1:` default precedence) by the `w1:` precedence
`doi > arxiv > dblp > openalex` (CONTRACTS.md:296, `StableIds.preferredWorkNamespaces`), then a
`wf1:` fallback, ties broken by the smallest ID in byte-wise UTF-8 order. DOIs carried only in a
record's `doi` field and not in its `workId` are not considered (documented limit).

`resolved-works/resolved-works.jsonl.gz`, one canonical JSON line per `sw1:`, sorted by
`sourceWorkId`, schema version 1:

| Field | Meaning |
|---|---|
| `sourceWorkId` | the `sw1:` |
| `schemaVersion` | 1 |
| `recordWorkId` | the `workId` of that source's `WorkRecord` |
| `resolvedWorkId` | the cluster representative (`w1:` or `wf1:`) |
| `clusterSourceWorkIds` | every `sw1:` of the cluster, sorted |
| `matchDecisionIds` | `md1:` of every ACCEPTED work decision with both sides in the cluster, sorted |
| `policyVersion` | `er-resolved-works-v1` |
| `runId` | the ER run |

`ResolvedWorks.errors` checks this schema; since D4-6 `ResolvedWorks.build` also applies the core
`ResolvedWork` validator (`ResolvedWorks.coreErrors`, full ID syntax; CONTRACTS.md §7.2), and a
record failing either fails the run.

### 13.3 Authorships (`AuthorshipRecord` v1, `er-authorship-v1`)

One record per (resolved work, mention, researcher); every mention is in one researcher, so one
per mention whose source work is in the work universe. The mention's `sw1:` is
`Views.mention(...).sourceWorkId` (§12.5 caveat); a mention without one gets no authorship and is
counted as `mentionsWithoutWork` in the cluster report.

- `workId`: the `resolvedWorkId` of the mention's `sw1:`; `position`: the mention's position;
- `matchDecisionId`: the decision that linked the mention, the first applied researcher edge in
  edge order with the mention as a side (applied edges span the cluster); None for a singleton,
  and None for a mention that joined its researcher only through a §12.7 merge (no applied edge
  reaches it; ER-F1R NIT-6);
- `confidence`: that decision's confidence; 1.0 for a singleton (it resolves to itself) and for a
  mention without a linking decision after a §12.7 merge;
- provenance: `SCHOLARCHAIN`, the ER run, `sourceRecordIds` = the `am1:`, the `sw1:` and the
  linking `md1:`; `upstreamSnapshots` = the mention's snapshots, sorted by source type and then
  snapshot (NIT-4); `policyVersion`
  `er-authorship-v1`. Each record passes the core validator.

### 13.4 The F9 check (`ReferenceCheck`; H11, human-gate F9, review 06 O8)

Run on every output before writing; any error fails the run.

Stricter after review R-ER-C2 (interim O13 P4):

- **Decisions (MAJOR-1).** Before anything is written, and for each of `match-decisions` and
  `resolved-decisions` separately: every `md1:` a decision cites in provenance (other than its own
  ID) must be a decision of that file, and must concern the decision: one side of the cited
  decision must be among the works of the decision's source side and the other among the works of
  its target side. The works of a mention side are its `sw1:` (`Views.mention`, in the universe or
  not) and every member of that `sw1:`'s work cluster; any other side stands for itself and its
  work cluster. Any error fails the run (`F9 decision reference errors`). The work clusters are
  those **after** the §12.7 merge (`cr.works`; ER-F1R NIT-5), so a work cluster joined by a merge
  counts as one cluster here.
- **Authorships (MINOR-1).** Rejected when its researcher is not a researcher of this run, its
  mention is not a member of its researcher, it does not cite exactly one `sw1:`, that `sw1:` is
  not the mention's own source work (`Authorships.sourceWorkOf`; review R-ER-C2-2 MINOR-B, O14),
  that `sw1:` is not a resolved work of the run, its `workId` is not the `resolvedWorkId` of that
  `sw1:` (which also covers a work ID that is not produced in the run; the separate scan over all
  resolved works is removed, NIT-D), its `matchDecisionId` is not ACCEPTED or does not have the
  mention itself as a side, or a cited `md1:` (`matchDecisionId` or provenance) is not a decision
  of this run or does not have the mention itself as a side.
- A canonical researcher is rejected when a cited `md1:` does not concern one of its mentions.
- A resolved work is rejected when a cited `md1:` does not concern a work of its cluster.
- A duplicate `authorshipId` fails the run (NIT-3); it is not dropped.

**Work-ID collisions (MAJOR-3, O13 P3; H21).** Since H21, work clusters sharing a verified record
work ID are merged first (§12.7). A `resolvedWorkId` still issued to two or more work clusters
(unmergeable) fails the run with `RESOLVED_WORK_ID_COLLISION_UNMERGEABLE:` (before H21:
`RESOLVED_WORK_ID_COLLISION (DP-5 pending)`). The collision diagnostic then holds a `workCollisions` part: the count, and per
colliding ID every cluster's first `sw1:`, size, up to 20 `sw1:` IDs, record work IDs and the
`md1:` IDs inside it. Researcher and work collisions are checked together, after the resolved
works are built and before authorships, so one diagnostic reports both.

**Record work ID collisions (O14 Q1; H21).** A record work ID (`recordWorkId`) still carried by
members of two or more work clusters after the §12.7 merge (an unverified ID such as `w1:dblp:`
or `wf1:`, or a merge a check forbids) fails the run with `RECORD_WORK_ID_COLLISION_UNMERGEABLE:`,
even when the clusters' representatives differ (`ResolvedWorks.recordCollisionsOf`). The same
diagnostic holds a `recordWorkCollisions` part: the count, and per colliding record work ID every
cluster's first `sw1:`, size, up to 20 `sw1:` IDs, its resolvedWorkId, the `sw1:` IDs that carry
the record work ID (`carriedBy`) and the `md1:` IDs inside it. When two clusters carry the same
record work ID and it is also both representatives, both the resolvedWorkId and the record work ID
collision are reported. Final handling folds into DP-5 and DP-4.

**The collision diagnostic file (MINOR-2).** Written to a temporary file in the same directory and
renamed over `_collisions-run=<label>.json` in one move. It adds `runId`, `hadoopRunId`,
`policyVersion`, `policyDigest` and `codeVersion`. Counts the failed stage never computed
(`authorships`, `mentionsWithoutWork` in its `clusterReport`) are null, not 0. A rerun of the same
failing run writes identical bytes. A later successful run of the same run label removes the
diagnostic **before** its run directory is published (review R-ER-C2-2 MINOR-A, O14): the removal
runs inside the write step, just before the rename, so a failure to remove it deletes the
temporary directory, publishes nothing and exits 1. A diagnostic therefore never sits beside a
successful run directory of its label. A failure to write the diagnostic keeps the collision
message (`…; diagnostic not written: …`). Leftover temporary diagnostics of the label
(`_tmp-collisions-run=<label>-*.json`, for example after a crash between creation and the move)
are removed before a diagnostic is written and before a run directory is published (NIT-E).

### 13.5 Run outputs (`er-layout-v1`, D4-2; formerly the O5 interim layout)

All under `<output root>/derived/entity-resolution/run=<label>/` (core `ResolutionLayout`,
`er-layout-v1`, D4-2), written to one temporary directory and renamed in one move (§11.2); every
JSON Lines directory has `_SUCCESS`, and `_RUN_COMPLETE.json` (D4-4, §11.2) is written last and
lists every other file:

| Path | Content |
|---|---|
| `match-decisions/part-00000.jsonl.gz` | pairwise decisions **before** the cluster stage (as ER-B2) |
| `resolved-decisions/part-00000.jsonl.gz` | the same decisions after the cluster rewrites (§13.1). **Decided (D4-1, CONTRACTS.md §6.5):** Phase 6 reads `canonical-researchers`, `authorships` and `resolved-works`, not this file |
| `canonical-researchers/part-00000.jsonl.gz` | `CanonicalResearcher` v1, sorted by `researcherId` |
| `resolved-works/resolved-works.jsonl.gz` | §13.2 |
| `authorships/part-00000.jsonl.gz` | `AuthorshipRecord` v1, sorted by `authorshipId` |
| `cluster-report.json` | per level: `clusters`, `entities`, `singletons`, `sizeHistogram`, `largestCluster`, `applied`, `redundant`, `refused`, `refusedByReason` (counts per reason code), `outsideUniverse` (count and IDs, O12), `linkRefused`, `linkUnchecked`, `merges` and `unmergeable` (§12.7, ER-F1; ER-F1R NIT-6); `differingDecisionCopies`; `outcomeChanges` (pairwise to final, for example `ACCEPTED->CONFLICT`); counts of researchers, resolved works, authorships and `mentionsWithoutWork` |
| `conflict-groups.json`, `coverage.json`, `summary.json`, `run-manifest.json` | as §11.2 (summary counts the pairwise decisions) |
| `_RUN_COMPLETE.json` | the run completion marker (D4-4), §11.2 |

The manifest adds `policyVersions` `cluster`, `resolved-works` and `authorship`, and one
`output.<name>` parameter per output path; `codeVersion` was `scholarchain-entity-resolution/er-c2`
at ER-C2, `er-d2` at §14.7 (R-ER-D2b-2 NIT-D), and is now `er-e1` (E1). The marker is not an
`output.<name>` parameter: it is written after the manifest, which it lists.
Two runs of one input into different output roots are byte-identical except `run-manifest.json`
(`arg.output-root`, `startedAt`) and the manifest's entry in `_RUN_COMPLETE.json` (tested on the
synthetic tree).

### 13.6 Real run (HP5 run A, scratchpad only)

Runs `p5-er-run-e` and `p5-er-run-f` (same arguments as §11.3) both exit 1 with a DP-5 collision
(one `r1:orcid:` ID issued to two clusters of three mentions each, no decision between them); the
two diagnostics are byte-identical. No run directory was written by those runs. Counts are in the
ER-C2 agent report. **Superseded (ER-F2):** after the DP-5 merge (H21, §12.7), ER-F2 runs h1 and
h2 (same arguments, scratchpad only) exit 0 and write the outputs of §13.5: 58,578 decisions,
2,105 canonical researchers (6,178 mentions), 1,421 source works in 542 canonical work clusters
(`ER-F2-report-and-verification.md`).

**Run h3 (Phase 6 work order E1, scratchpad only).** Same arguments and run ID as h1, no
adjudication flags, on the regenerated Hadoop tree `p6/hadoop-run-r` (work order P6-0): exit 0,
58,578 decisions. Every part file, `resolved-works.jsonl.gz`, every `_SUCCESS`, `summary.json`,
`coverage.json`, `conflict-groups.json` and `cluster-report.json` is byte-identical to h1;
`run-manifest.json` differs only in `codeVersion` (`er-d2` to `er-e1`), `startedAt`,
`arg.curated-root`, `arg.output-root` and the input URI prefixes; `_RUN_COMPLETE.json` is new and
verifies against the folder. Details in the E1 agent report.

ER-C2R diagnostic run `p5-er-run-g` (same arguments, scratchpad only) also exits 1. Besides the
same researcher collision (1 ID, 2 clusters), it reports 5 resolvedWorkId collisions over 10 work
clusters. In each, a 2-member cluster and a singleton carry the same `w1:doi:` record work ID with
no accepted link between them. Details are in the ER-C2R agent report.

### 13.7 Open points (DP-4, DP-5)

- DP-4: `resolved-works` and `resolved-decisions` are ER-owned files, not core records; their
  names, the `part-00000` naming (P5) and the absence of a run-level completion marker (P4).
  **Decided at G6-0:** D4-2 (`er-layout-v1`, names kept), D4-4 (the marker, §11.2) and D4-6
  (`resolved-works` is core `ResolvedWork` v1, §13.2); `resolved-decisions` stays an ER file that
  Phase 6 does not read (D4-1).
- DP-5: decided by H21 (§12.7). The real-run collisions of §13.6 (one `r1:orcid`, five
  `w1:doi`) were recorded before the merge existed. Measured in ER-F2 (run h1,
  `ER-F2-report-and-verification.md`): all six merge (1 researcher, 5 work), 0 unmergeable.
- The authorship `confidence` of a clustered mention is the linking edge's confidence, not a
  cluster-level probability.

## 14. ER-D1: LLM adjudication request, prompt, response schema and mapping (offline)

Package `scholarchain.er.adjudication`. No model is called: no AWS SDK, no HTTP client, no new
dependency. The adjudicators, cache, budgets, settings and `ResolveRun` wiring are ER-D2; nothing
here is wired into the runner, and `Pipeline.decideAll`, `Clusters.run` and every ID formula are
unchanged.

### 14.1 Eligibility (O8 binding, pure predicate)

`Adjudication.ineligibility(d)` returns why a decision may not be sent, or None. A decision is
sendable only when all hold: outcome UNRESOLVED; `rulesFired` contains `path:probabilistic`; no
`modelVersion` (never resent after adjudication); reason codes contain `LLM_ELIGIBLE`; and no
`SCORE_LLM_BAND_CAPPED`, `SCORE_ACCEPT_CAPPED` or `AUTHORITATIVE_DIFFERENT*` code, no
`EXACT_DIFFERENT_<NS>` code of an authoritative namespace, and no `exactId.<ns>` feature of an
authoritative namespace equal to -1 (DIFFERENT; `Adjudication.authoritativeViolation`).
**Authoritative namespaces only (O16):** a supporting namespace (`repo-url`) at -1 does not block
sending; an unknown namespace key or label fails closed and counts as a violation. CONFLICT,
ACCEPTED and REJECTED are final and never sendable. Soft-capped pairs that stay `LLM_ELIGIBLE`
(`NAME_ONLY_EVIDENCE`, `GENERIC_OR_SHORT_WORK_EVIDENCE`) are sendable, pending the human policy
review (R-ER-B1-2 questions 2 and 3). `buildRequest` refuses a non-sendable decision, and a
template whose version or sha256 differs from `PromptTemplate.load()` (R-ER-D1-3 NIT-G), so it
accepts only the template `adjudicate` accepts.

### 14.2 Request and prompt `er-adjudication-prompt-v1`

`Adjudication.buildRequest(candidate, decision, left, right, template)` takes the policy-permitted
evidence of each side as `SideEvidence` (plain text, supplied by the caller; ER-D2 fills it from
the views of §8.2). Field names, sorted:

| Field | Value |
|---|---|
| `left.name`, `right.name` | name text |
| `left.title`, `right.title` | title text |
| `left.year`, `right.year` | year (number) |
| `left.venue`, `right.venue` | venue text |
| `left.coauthors`, `right.coauthors` | array of coauthor names |
| `left.affiliations`, `right.affiliations` | array of affiliation texts |
| `identifier.<ns>` | `SAME`, `DIFFERENT` or `MISSING`, from the decision's `exactId.<ns>` feature (§4.3) |
| `feature.<name>` | every other `er-features-v1` value of the decision |

Absent or blank evidence is omitted. Feature values of `-0.0` are written as `0.0`.

**Limits `er-adjudication-limits-v1` (`AdjudicationLimits`, R-ER-D1 MINOR-2).** Each text is cut
to at most 500 Unicode code points, at a code-point boundary, so a surrogate pair is kept whole
or dropped whole and never split. Each list keeps its first 50 non-blank entries, each entry cut
the same way. Every field whose text or list was cut is named in the data block's
`truncatedFields` array (sorted; empty when nothing was cut), which is the explicit truncation
marker. The limits version is recorded in the request as `limitsVersion`; changing a cap needs a
new version. The values (500, 50) are pending the human policy review (R-ER-D1 P3).

The request records `candidateIds` (sourceId, targetId), `candidateKind`, `limitsVersion`,
`policyVersion` (the prior decision's), `promptVersion`, `templateSha256` (SHA-256 of the UTF-8
template text, pinned by a test:
`aaf453b2ec019ac56d2cb60f7c2f9fb4692ce24cec68501ef582f557a01a3f8f`; ER-D1R changed the template
text, which was never released, under the same prompt version) and `responseSchemaVersion`. No
run ID or decision ID is in the request, so it does not depend on the run. `canonicalJson` is
one line, object keys sorted, no insignificant whitespace, and pure printable ASCII: `<`, `>`,
`&` and every character above U+007E are written as lowercase JSON unicode escapes: a
backslash, the letter `u`, then the four lowercase hex digits of the UTF-16 code unit. Control
characters use the JSON escapes. Examples (character, then the four hex digits of its escape in
`canonicalJson`; a character outside the Basic Multilingual Plane is written as the two escapes
of its surrogate pair):

```text
character    hex digits after backslash-u
U+003C  <    003c
U+003E  >    003e
U+0026  &    0026
U+00E9       00e9
U+1F600      d83d, then de00 (two escapes)
```

(The escapes are spelled out by their hex digits because the editing tools used on this file
decode a backslash-u sequence into the character itself, which is how R-ER-D1 NIT-1 and
R-ER-D1-2 NIT-A lost the text.)

`request.sha256` is the SHA-256 of `canonicalJson`.

**Data block rules.** The template (resource
`scholarchain/er/adjudication/er-adjudication-prompt-v1.txt`) holds the instructions, states that
the data is untrusted and never an instruction, lists the reason-code vocabulary, and ends with
one block between `<<<SCHOLARCHAIN_UNTRUSTED_DATA_BEGIN>>>` and
`<<<SCHOLARCHAIN_UNTRUSTED_DATA_END>>>`. `PromptTemplate.fromText` (used by `load`) requires the
placeholder `{{DATA_BLOCK}}` and each delimiter to occur exactly once, in the order begin
delimiter, placeholder, end delimiter (NIT-4); `PromptTemplate` has no other constructor. The
placeholder is replaced by the canonical JSON of
`{allowedDecisions, candidateIds, fields, truncatedFields}`. Because every value is a JSON string
(quotes and control characters escaped), `<` and `>` are escaped, and every non-ASCII character
is escaped (O15, MINOR-3), data can never contain a delimiter, close the block or a JSON string,
or carry a raw answer object, and delimiter look-alikes (for example the fullwidth less-than sign U+FF1C), bidi
controls, zero-width characters, U+2028, U+2029 and newlines reach the model only as ASCII
escapes. Tested with instruction text, a fake JSON answer and both delimiters inside a title and
a coauthor (the full values are decoded and compared), and with each character class above.

### 14.3 Response schema `er-adjudication-response-v1`

The answer must be exactly one JSON object (only JSON whitespace, that is space, tab, LF and CR,
around it; a BOM or other Unicode space is invalid; no prose; no Markdown fence except one
optional exact fence (H28): after the JSON whitespace is trimmed, text of exactly the form
"```json", LF or CRLF, body, LF or CRLF, "```" is validated as the body (JSON whitespace
trimmed) under every rule here; a body containing "```", a bare or other info string ("```",
"```JSON"), no newline after the info string, an unclosed fence, a second fence, prose inside or
outside the fence and tilde fences are invalid; the raw text, including the fence, is what is
stored and hashed; at most 16384
UTF-16 code units, checked first, before the whitespace is trimmed (NIT-D); no unpaired
surrogate) with exactly these keys and no others.

**Duplicate keys (R-ER-D1 MAJOR-1).** A duplicate object key at **any depth** is invalid. Keys
are compared after decoding every JSON escape, so `"decision"` and a key spelled with `\u`
escapes for the same letters are the same key, and an escaped quote inside a key is part of the
key. The check (`AdjudicationResponse.duplicateKey`) scans text that `ujson` has already parsed;
a scan failure counts as a duplicate (fail closed). Whitespace around the colon does not matter.
`confidence` must be finite: `NaN`, `Infinity` and `1e999` are invalid; `-0` is read as `0.0`.
Model text echoed in an error message is clipped to 200 code points (NIT-3).

| Key | Rule |
|---|---|
| `decision` | `ACCEPT`, `REJECT` or `ABSTAIN` (case-sensitive) |
| `candidateIds` | array of exactly two strings whose set equals the request pair (either order); a fabricated, third, repeated or other-pair ID is invalid |
| `citedFields` | non-empty array of distinct strings, each a field name of the request |
| `confidence` | JSON number in [0, 1] |
| `reasonCodes` | non-empty array of distinct codes from the closed vocabulary below |

`AdjudicationResponse` is a plain class with a private constructor and no `apply`, `copy` or
`fromProduct` (NIT-5; a compile-error test pins this), so it can only be constructed by
`validate`, which lists every violation. A validated response records `rawSha256` (SHA-256 of the
raw answer's UTF-8 bytes) and `requestSha256` (the request it was validated against). A
documentation copy of the schema is the resource
`scholarchain/er/adjudication/er-adjudication-response-v1.schema.json`; a test keeps its keys,
enums, `minItems`, `maxItems`, `uniqueItems`, and the confidence `minimum` and `maximum` equal to
the validator's constants. The validator is binding: the pair and field-name checks need the
request and are not expressible in the static schema.

**Reason-code vocabulary (closed):** `NAME_CONSISTENT`, `NAME_INCONSISTENT`, `COAUTHORS_SHARED`,
`COAUTHORS_DISJOINT`, `AFFILIATION_CONSISTENT`, `AFFILIATION_INCONSISTENT`, `TITLE_CONSISTENT`,
`TITLE_INCONSISTENT`, `VENUE_CONSISTENT`, `VENUE_INCONSISTENT`, `YEARS_CONSISTENT`,
`YEARS_INCONSISTENT`, `IDENTIFIER_CONSISTENT`, `IDENTIFIER_INCONSISTENT`, `EVIDENCE_TOO_WEAK`,
`EVIDENCE_CONTRADICTORY`. None collides with a pipeline or mapping code (tested).

### 14.4 Mapping to v1 outcomes (O1) `er-adjudication-map-v2`

`Adjudication.toDecision(candidate, prior, request, response, modelId, ctx)`:

- ACCEPT → ACCEPTED (`LLM_ACCEPT`), REJECT → REJECTED (`LLM_REJECT`), ABSTAIN → UNRESOLVED
  (`LLM_ABSTAIN`), except the G11-2 rule below (`AdjudicationVocabulary.mapping`).
- **Weak ACCEPT is an abstain (`er-adjudication-map-v2`, human decision G11-2 as amended by
  G11-7, review R-P11-1C MINOR-1), fail closed.** An ACCEPT whose response reason codes include
  any code of `AdjudicationVocabulary.WeakEvidenceCodes` maps to **UNRESOLVED** with
  `LLM_ABSTAIN` then `LLM_ACCEPT_WEAK_EVIDENCE` (instead of `LLM_ACCEPT`), so it is no cluster
  edge; the pair keeps the abstain outcome (it is not resent: it is already adjudicated). The
  included codes, the eight vocabulary codes that state insufficient or contradictory evidence:
  `NAME_INCONSISTENT`, `AFFILIATION_INCONSISTENT`, `TITLE_INCONSISTENT`, `VENUE_INCONSISTENT`,
  `YEARS_INCONSISTENT`, `IDENTIFIER_INCONSISTENT` (each says the evidence of that field
  contradicts a match), `EVIDENCE_TOO_WEAK` (insufficient) and `EVIDENCE_CONTRADICTORY`
  (contradictory). Not included: the seven supporting codes (`*_CONSISTENT`, `COAUTHORS_SHARED`)
  and the one neutral code `COAUTHORS_DISJOINT`. **G11-7:** disjoint co-author histories do not by
  themselves show different people (a researcher's coauthors change across institutions and
  years), so an ACCEPT whose only weak-looking code is `COAUTHORS_DISJOINT` stays ACCEPTED
  (`LLM_ACCEPT`, the code stays recorded); an ACCEPT with `COAUTHORS_DISJOINT` plus any of the
  eight weak codes still abstains. (Before G11-7, within the unreleased v2, `COAUTHORS_DISJOINT`
  was the ninth weak code.) A test checks that the weak, supporting and neutral lists partition
  the vocabulary, so a new code must be classified. REJECT and ABSTAIN are not
  changed by these codes. The response codes, the confidence and `responseDecision` `ACCEPT` stay
  recorded in the decision and its provenance (§14.5); the summary counts the pair as
  `abstained`. `ProvenanceStore` verification (O18 P3, N5) uses the same mapping. Under
  `er-adjudication-map-v1` every ACCEPT was ACCEPTED. Limit: `TITLE_INCONSISTENT` and
  `VENUE_INCONSISTENT` are common for one researcher's different papers, so a real model's ACCEPT
  may often carry them; the rule then routes those pairs to abstain (fail-closed direction, not
  measured: no live model is run).
- `rulesFired`: `path:llm-adjudicated`, `er-adjudication-map-v2`, then `state:candidate` (X3: an
  LLM outcome is never verified).
- `modelVersion` = `<model-id>@<prompt-version>`; the model ID must match
  `[A-Za-z0-9][A-Za-z0-9._:/-]*`.
- `confidence` = the response confidence: **model-reported and uncalibrated**, not a probability.
- `reasonCodes`: the `LLM_*` code, the response's codes, then the prior's codes except
  `LLM_ELIGIBLE` (so caps such as `NAME_ONLY_EVIDENCE` stay visible).
- `features` and the provenance evidence are the prior's; `policyVersion` is the prior's, so the
  `md1:` ID is the prior's and the LLM decision replaces the pair's UNRESOLVED decision.
- Checks, in this order, each failure a Left (R-ER-D1 MINOR-1, NIT-5; R-ER-D1-2 MINOR-A, NIT-B;
  H16 Q2):
  1. the model ID;
  2. **O8 routing integrity (§10.5, H16 Q2):** a prior that violates an authoritative-ID
     restriction (`Adjudication.authoritativeViolation`: any `AUTHORITATIVE_DIFFERENT*` reason
     code, an `EXACT_DIFFERENT_<NS>` code, or an `exactId.<ns>` feature equal to -1, for
     authoritative namespaces only, with an unknown namespace failing closed, O16) gives a Left
     prefixed
     `LLM_ROUTING_INTEGRITY_ERROR` for **every** answer, ACCEPT, REJECT and ABSTAIN. Such a pair
     must never have been sent, so an answer on it is a routing or integrity error, never a
     persistable decision. This holds for directly built priors (`LLM_ELIGIBLE` plus the code)
     and for the pipeline shape `SCORE_LLM_BAND_CAPPED` with `AUTHORITATIVE_DIFFERENT*`;
  3. every other ineligibility of the prior (`baseIneligibility`: final outcome including
     CONFLICT, not on `path:probabilistic`, already adjudicated, not `LLM_ELIGIBLE`,
     `SCORE_LLM_BAND_CAPPED` or `SCORE_ACCEPT_CAPPED`);
  4. `ctx.runId` equal to the prior's `runId`, and the candidate's `leftId` and `rightId` equal
     to the prior's `sourceId` and `targetId` (MINOR-A), and the candidate's `candidateId` among
     the prior's `provenance.sourceRecordIds` (R-ER-D1-3 NIT-F);
  5. the request against the loaded template and the candidate (NIT-B): `promptVersion` and
     `templateSha256` equal to `PromptTemplate.load()`, `candidateKind` equal to the
     candidate's, `responseSchemaVersion` and `limitsVersion` equal to the current versions;
  6. the request against the prior (pair, policy version);
  7. the response against the request (`requestSha256` equal to the request's hash, the pair,
     every cited field a request field name);
  8. after the record is built: its `decisionId` equals the prior's `decisionId` (O15 P1).
- The code `LLM_O8_REFUSED` and the rule `er-adjudication-map-v1:o8-refused` are **retired**
  (H16 Q2 supersedes O15 P2): no decision carries them (`AdjudicationVocabulary.Retired`,
  tested). The mapping writes only `LLM_ACCEPT`, `LLM_REJECT`, `LLM_ABSTAIN` and (G11-2, with
  `LLM_ABSTAIN`) `LLM_ACCEPT_WEAK_EVIDENCE`.
- The record is built by `ExactDecisions.buildRecord` and validated again by the core
  `MatchDecision` validator after `modelVersion` is set. An LLM ACCEPTED still passes the ER-C
  cluster-conflict check when ER-D2 wires it into the run.

### 14.5 Provenance of an LLM decision (R-ER-D1 MINOR-5, O15)

`Adjudication.adjudicate` returns an `AdjudicatedDecision`: the `MatchDecision` and an
`AdjudicationProvenance` with `promptVersion`, `templateSha256`, `responseSchemaVersion`,
`limitsVersion`, `mappingVersion`, `requestSha256` (SHA-256 of the canonical request),
`responseSha256` (SHA-256 of the raw answer), `modelVersion`, and the prior's context:
`priorDecisionId`, `priorDecision`, `priorConfidence`, `priorRulesFired`, `priorReasonCodes` and
`priorPolicyVersion`. `toDecision` is `adjudicate` without the provenance.

The core `MatchDecision` v1 contract has no field that can hold these hashes or the prior's
rules and confidence: `modelVersion` holds `<model-id>@<prompt-version>`, the provenance
`sourceRecordIds` must be source record IDs, and putting hashes into `rulesFired` or
`reasonCodes` would misuse fields that name rules and reasons. The core record is therefore
unchanged (no core change, O15), the prior's reason codes stay in the record's `reasonCodes`
(§14.4), and the provenance value is for an ER-owned sidecar that ER-D2 writes beside each LLM
decision, keyed by `decisionId`. Under O15 P1, exactly one decision per `md1:` may be persisted in
a run; ER-D2 enforces this.

Tests: `AdjudicationSuite` (65 tests; R-ER-D1-4 NIT-I).

**R-ER-D1-4 NITs (ER-D2a).** NIT-H: a work-pair (`WORK_WORK`) fixture with a supporting
`repo-url` DIFFERENT is sendable and adjudicates; adding an authoritative DOI DIFFERENT makes it
unsendable. NIT-J: the `adjudicate` scaladoc lists the NIT-F check. NIT-K: `buildRequest` also
refuses a candidate whose `candidateId` is not in the decision's `provenance.sourceRecordIds`.
NIT-L: `authoritativeOrUnknownKey` and `authoritativeOrUnknownLabel` look at every namespace with
the key or label and treat any authoritative match as a violation, so they no longer depend on
uniqueness; a test also pins that keys and labels are unique.

### 14.6 ER-D2a: adjudicators, cache, provenance sidecar and bounds (offline)

File `adjudication/AdjudicationRun.scala`. No live implementation, no network, no new dependency;
nothing is wired into `ResolveRun` (ER-D2b).

**Adjudicators.** `Adjudicator.call(request, prompt)` returns the raw response text or an
`AdjudicatorFailure` (`CacheMiss`, `Disabled`, `Fault(detail)`). It never validates or maps;
`AdjudicationRunner` passes every response through `AdjudicationResponse.validate` and
`Adjudication.adjudicate`. `billable` adjudicators spend the budget.

Every adjudicator declares an `AdjudicatorKind` (`Live`, `Fake`, `Replay`, `Disabled`; labels
`live`, `fake`, `replay`, `disabled`). Only a `Live` adjudicator reads or writes the cache
(R-ER-D2a MINOR-2, O17 Q1). The kind is the implementation's claim, not an authenticity
guarantee.

- `FakeAdjudicator(modelId, script)`: billable, kind `Fake` (`mode=fake` and tests);
  `script(request, attempt)` gives the raw answer; `calls` counts every call. Its answers are
  never recorded in the cache, so they can never be replayed as model output.
- `ReplayAdjudicator(modelId, cache)`: not billable, kind `Replay`; replays the stored VALID `live`
  response, a miss is `CacheMiss` (never a call); a store fault is `Fault` (the run fails closed).
- `DisabledAdjudicator(modelId)`: not billable, kind `Disabled`; always `Disabled`.
- A later live implementation is one more billable `Adjudicator` of kind `Live` (after DP-3).
  Until then only a test double has kind `Live`.

**Fallback codes.** `Adjudication.keepUnresolved(prior, code)` is pure: it keeps a sendable
prior's decision unchanged (same `md1:`, O15 P1; no `modelVersion`; `LLM_ELIGIBLE` stays, so a
later run, which derives a fresh prior, may still adjudicate the pair, O17 Q2), appends one code,
and runs the core validator. A decision that carries any fallback code is not sendable within the
run: `baseIneligibility` treats every fallback code like a never-sendable code (R-ER-D2a MINOR-3,
O17 Q2), so a kept decision cannot be adjudicated again in the same run. Codes
(`AdjudicationVocabulary.FallbackCodes`): `LLM_CACHE_MISS` (replay miss), `LLM_DISABLED`
(disabled mode), `LLM_BUDGET_EXHAUSTED` (no budget for the call or its retry),
`LLM_INVALID_OUTPUT` (invalid after one retry). An unknown code or a non-sendable prior is a Left.

**Cache key** (`AdjudicationCache.key`, encoding `er-adjudication-cache-key-v1`): the lowercase
hex SHA-256 of the UTF-8 bytes of the line `er-adjudication-cache-key-v1`, then, for the
canonical request JSON (§14.2), the prompt version, the model ID and the policy version, in that
order, `<UTF-8 byte length>:<value>` followed by a line feed. The length prefix makes the
encoding unambiguous. A test shows the key changes with each of the four inputs.

**Sealed JSON Lines store** (shared by the cache and the provenance sidecar). Under a given
directory: `<name>-entries-<sha256>.jsonl`, content-addressed by the SHA-256 of its bytes, and
`<name>-manifest.json` = canonical `{entries, entriesFile, entriesSha256, format}`. Reading checks
the manifest first (R-ER-D2a N2): exactly these four keys, the canonical form plus a final line
feed, `entriesSha256` as 64 lowercase hex characters and `entries` as a non-negative integer, all
before the entries file name is used in a path. Every line is
the canonical JSON (§14.2: sorted keys, pure ASCII) of one entry with `entrySha256`, the SHA-256
of the entry's canonical JSON without that key. Lines are sorted and distinct, so the bytes do not
depend on insertion order (tested). Writes go to a temporary file in the same directory and are
moved atomically; the manifest is moved last. Reading checks the format, that the manifest names
a content-addressed file, the file hash, the final newline, the order, the count, every entry's
key set, canonical form and hash; an entries file without a manifest also fails. Any mismatch is
a Left (fail closed). Writers only add entries; a superseded entries file stays on disk and only
the one the manifest names is read. The hashes detect corruption and naive tampering;
they are not an authenticity guarantee (anyone who can write the directory can rewrite all
hashes).

**Single writer and the lock (R-ER-D2a MAJOR-1, O17).** One writer per store directory. Every
read-modify-write (`AdjudicationCache.record`, `ProvenanceStore.persist`, and so
`persistThenVerify`) runs inside `SealedJsonlStore.update`, which holds the exclusive lock file
`<name>.lock` (`cache.lock`, `provenance.lock`; `lockFile` on each store) in the store directory.
The lock is created atomically (`CREATE_NEW`). If it already exists, the write fails closed with a
manual-recovery message and the store is not touched; the lock is **never broken automatically**.
The lock is released in `finally`, after success and after failure; a lock that cannot be deleted
is reported as a Left. Readers do not take the lock (writes are atomic moves, manifest last).
**Token-owned lock (ER-D2b, R-ER-D2a-2 NIT-1):** the lock file holds a random token written by the
writer that created it; release deletes it only while it still holds that token, otherwise the
release is a Left and the lock stays for manual recovery. A writer that created the lock but could
not write its token removes it; a writer never touches a lock it did not create.
**NIT-2:** `AdjudicationRunner.run` with a live adjudicator and a cache fails before the first
billable call when the cache lock exists.

**Manual recovery** (only the operator, never code):

1. A leftover lock (a writer crashed while holding it): make sure no writer runs on the
   directory; check that the store reads (`entries` is a Right); then delete `<name>.lock` by hand.
   If the store does not read **and has a manifest** (R-ER-D2a-2 NIT-6): **preserve every file**
   (do not move, delete or rewrite the manifest or any entries file, because the manifest may name
   committed provenance), leave the lock in place, and escalate to the human. Only a store that
   does not read **and has no manifest** is the next case.
2. A first-write crash (R-ER-D2a N4): the entries file was moved but the manifest was not, so the
   directory holds `<name>-entries-<sha>.jsonl` and no manifest, and every read fails closed
   ("entries file without a manifest"). The store had no committed entries, so the recovery is:
   with no writer running, move the stray entries files (and any `.<name>-*.tmp` file) out of the
   directory for inspection, and delete the lock if present. The provenance entries of such a
   crash were never verified, so no `WritePermit` was issued for them.
3. A later crash between the two moves leaves the old manifest valid; the new, unreferenced
   entries file is ignored (only the file the manifest names is read).

**Known limits (documented, not fixed; R-ER-D2a N3, N6, N7).**

- N3: no fsync. A power loss after an atomic move may lose the latest write, or leave a state
  that fails closed on read; recovery as above.
- N6: a `WritePermit` is not bound to a store directory or a run. ER-D2b must use the permit
  only with the store and run that issued it.
- N7: a manifest rollback (an older, internally consistent manifest and entries file put back)
  passes the read checks; the hashes are no authenticity guarantee.

**Cache store** `er-adjudication-cache-v2` (bumped from v1 for `adjudicatorKind`; nothing was
released), entry keys: `adjudicatorKind` (always `live`: `record` refuses any other kind and
writes nothing), `cacheKey`, `errors` (validator errors,
empty when valid), `modelId`, `policyVersion`, `promptVersion`, `rawResponse`, `requestSha256`,
`responseSha256`, `status` (`VALID` or `INVALID`), `entrySha256`. `record` validates the raw
answer against the request itself, so the status is never the caller's claim. Invalid answers
are stored as `INVALID` and never replayed. A second, different `VALID` answer for one key is
refused; an identical one is idempotent. `lookupValid` replays only the single `VALID` entry of
the key, after checking its request hash, model, prompt and policy versions and response hash,
and validating it again; more than one `VALID` entry, a `VALID` entry that is not `live`, or a
`VALID` entry that fails validation (for example a fully resealed INVALID entry), is a Left.

**Provenance sidecar** `er-adjudication-provenance-v3` (H16 Q3, O15 MINOR-5; v2 and v3 are the
ER-D2b and ER-D2bR bumps below), entry keys:
`schemaVersion`, `decisionId`, the 14 `AdjudicationProvenance` fields of §14.5
(`priorDecision` as the outcome name, `priorConfidence` as a number), the v2 and v3 additions,
and `entrySha256`.
`ProvenanceStore.persist` refuses a second entry for a `decisionId` (O15 P1). `verify(decision,
expected)` requires exactly one entry for the decision's ID, equal to `expected`, and a decision
that matches it: decision ID equal to `priorDecisionId`, `modelVersion`, `policyVersion`, the
`path:llm-adjudicated` rule, the current mapping, response-schema and limits versions, and the
template sha256 and prompt version of `PromptTemplate.load()` (**superseded** by R-ER-D2b NIT-9:
the template of the configured `promptVersion`; see §14.7). It also checks (R-ER-D2a N5) that
`modelVersion` ends in `@<promptVersion>`, and that the decision's reason codes are what the
mapping can write: the one LLM code of its outcome, every prior code except `LLM_ELIGIBLE`, and
otherwise only response-vocabulary codes, never `LLM_ELIGIBLE`. **API for ER-D2b:**
`persistThenVerify(adjudicated)` persists, verifies, and only then returns a `WritePermit`
(private constructor) holding the decision; the ER-D2b writer must take a `WritePermit`, so a
decision whose provenance cannot be persisted and verified cannot be written. (**Superseded** in
part by R-ER-D2b MINOR-1: ResolveRun uses the batch form `persistAllThenVerify`, one locked
update per run; see §14.7. The single form remains as a wrapper.)

**Bounds** (`AdjudicationRunner.run(items, adjudicator, budget, cache, template, ctx)`):

- Items are processed in `decisionId` order, so budget exhaustion is reproducible; a duplicate
  `decisionId` is a Left (O15 P1).
- Only sendable items (`Adjudication.ineligibility` is None) are adjudicated; the others are
  returned as `NotSent` and never reach an adjudicator.
- Only a `Live` adjudicator uses the optional cache: it first consults it (a `VALID` hit costs no
  budget and is counted in `cacheHits`), and every live response is recorded in it. A `Fake`
  adjudicator never reads or writes the cache (O17 Q1).
- `AdjudicationBudget(maxCalls, maxInputTokens, maxOutputTokens, maxConcurrency)`: values
  non-negative, concurrency at least 1. `BudgetGuard` starts a call only when one more call, the
  prompt's input estimate, a reserved worst-case output (`TokenEstimate.ReservedOutputPerCall` =
  12288, a 16384-unit answer at 3 bytes per unit) and one more in-flight call all fit; the actual
  output estimate is charged on return, capped at the reservation (an overlong answer is invalid
  anyway). A `CacheMiss` or `Disabled` result from a billable adjudicator sent nothing, so
  `BudgetGuard.cancel` refunds its call, input estimate and slot (R-ER-D2a MINOR-5). A run that
  ends with a slot still held is a Left. `BudgetGuard` is **single-threaded** and not safe for
  concurrent use; the runner is sequential, so the concurrency bound is checked but the peak is 1.
- Budget exhaustion is **sticky** (O17 Q4): after the first budget refusal (of a first call or a
  retry), every remaining sendable pair of a billable adjudicator is `LLM_BUDGET_EXHAUSTED`,
  without a cache lookup or a call, even if a later, smaller prompt would fit.
- Tokens are estimated as `ceil(UTF-8 bytes / 4)` (`er-token-estimate-v1`), because no tokenizer
  is available.
- An invalid response gets at most one retry (which also needs budget), then
  `LLM_INVALID_OUTPUT`. An invalid response from a non-billable adjudicator (a stored answer) is
  a Left.
- A fault, a request that cannot be built, or a mapping Left (for example
  `LLM_ROUTING_INTEGRITY_ERROR`) is a Left for the whole run.
- `AdjudicationSummary` is a pure counter type (items, sendable, notSendable, cacheHits,
  replayed, calls, retries, invalidResponses, accepted, rejected, abstained, cacheMiss, disabled,
  budgetExhausted, invalidOutput, inputTokens, outputTokens, peakConcurrency) with a sorted-key
  `toJson`, for ER-D2b's run manifest. `replayed` counts answers served by a `Replay` adjudicator
  (R-ER-D2a MINOR-1). **Invariant** (`invariantErrors`, checked at the end of every run; a
  violation is a Left): items = sendable + notSendable; sendable = accepted + rejected + abstained
  + cacheMiss + disabled + budgetExhausted + invalidOutput; cacheHits + replayed + calls -
  invalidResponses = accepted + rejected + abstained; retries is at most invalidResponses and at
  most calls.

Tests: `AdjudicatorSuite` (35 ER-D2a tests plus 18 ER-D2aR tests).

**ER-D2b changes to this section.** The provenance sidecar is now `er-adjudication-provenance-v2`
(nothing was released): it adds `adjudicatorKind`, `responseDecision` and `responseReasonCodes`
(O18 P1, P3). `verify` checks that the decision's outcome is the mapping of `responseDecision`,
that every response reason code is on the decision, and that the decision's other codes are only
the LLM code, the prior's codes (without `LLM_ELIGIBLE`) and the response's own codes (no longer
the whole response vocabulary). `persistThenVerify` refuses every `adjudicatorKind` except `live`
and `replay` (a Replay adjudicator serves only VALID `live` cache entries) before it persists
anything. `AdjudicationCache.record` is `private[adjudication]` (NIT-3); tests record through the
test-only `CacheSeed`. `AdjudicationRunner.run` rejects an adjudicator whose `billable` flag does
not match its kind (Live and Fake billable, Replay and Disabled not; NIT-4).

**ER-D2bR changes to this section (R-ER-D2b, O19).**

- The provenance sidecar is now `er-adjudication-provenance-v3` (nothing was released): every
  entry adds `runId`, the ER run that produced the decision (MINOR-3, O19 Q3). `verify` checks
  that it equals the decision's `runId`.
- **Batch API (MINOR-1, O19):** `ProvenanceStore.persistAllThenVerify(adjudicated,
  promptVersion)` checks every `adjudicatorKind` (O18 P1), persists every entry in **one** locked
  `update` (one read, one new entries file), reads the store once, verifies every entry against
  its decision, and only then issues the `WritePermit`s. All or nothing: any failure is a Left
  and no permit is issued (H16 Q3). An empty batch writes nothing. `persist` and
  `persistThenVerify` are the one-element forms. `persist` stays strict (O19 Q2): a stored
  `decisionId`, or one repeated in the batch, fails the whole batch and nothing is written.
- `verify` loads the template of the configured prompt version, not the default (NIT-9).
- Token-owned lock release is tested: a lock whose token was replaced during an update is not
  removed, and the update is a Left (NIT-8).
- **Known limit (NIT-2, documented, not fixed):** the `AdjudicatorKind` is self-declared by the
  implementation and the `Adjudicator` trait is open, so code could construct an adjudicator that
  claims `Live`. No custom adjudicator is reachable from the command line: `ResolveRun` builds only
  `DisabledAdjudicator` or `ReplayAdjudicator` from the settings (O18 P1), and `adjudicateItems`,
  which takes any adjudicator, is `private[er]`.

### 14.7 ER-D2b: adjudication settings and the ResolveRun wiring (offline)

**Settings `er-adjudication-settings-v1`** (interim O3 until DP-1; O18 P1). `AdjudicationSettings`
loads a strict flat file: one `key = value` per line, blank lines and `#` comment lines ignored,
no quoting, includes, substitutions or nesting. Keys, **all required, no defaults**: `mode`,
`model-id`, `region`, `prompt-version`, `max-calls`, `max-input-tokens`, `max-output-tokens`,
`max-concurrency`, `cache-dir`, `provenance-dir`. Rules, in this order (every error names keys
only, never a value):

0. **Key syntax first (R-ER-D2b MINOR-2):** every line that is not blank or a comment must be
   `key = value` with a key name matching `[a-z][a-z0-9-]*`. Any other line, for example a pasted
   base64 secret ending in `=`, or a key with spaces, capitals or non-ASCII characters, is
   reported **by its line number only**, never its text. The later errors name only keys that
   passed this rule. Every error starts with `er-adjudication-settings-v1: ` (NIT-9).
1. **Credential rule:** a key name that contains, case-insensitively, `secret`, `token`, `key`,
   `password` or `credential` is rejected, unless it is exactly `max-input-tokens` or
   `max-output-tokens` (the documented budget keys). There is no other exemption (`model-id`
   contains none of the words).
2. An unknown key is rejected. 3. A duplicate key is rejected. 4. A missing key is rejected.
5. A value that still holds a placeholder (`<...>`) is rejected.
6. Values: `mode` is `disabled` or `replay` only (O18 P1: `fake` is a test adjudicator, never a run
   mode, and there is no live mode before DP-3); `model-id` matches `[A-Za-z0-9][A-Za-z0-9._:/-]*`;
   `region` matches `[a-z]{2}(-[a-z]+)+-[0-9]+`; `prompt-version` names a loadable template; the
   budgets are non-negative integers and `max-concurrency` is at least 1; `cache-dir` and
   `provenance-dir` are absolute paths, and neither equals nor lies inside the other (NIT-4).

**Directories (R-ER-D2b NIT-4).** With settings, the curated root, the output root, `cache-dir`
and `provenance-dir` must be pairwise distinct and not nested: a usage error (exit 2) from the
command line, a run failure (exit 1) from `ResolveRun.run`. The check is lexical on normalized
absolute paths; symbolic links are not resolved.

The committed example `src/main/resources/scholarchain/er/adjudication/adjudication.example.conf`
holds placeholders only; a test shows it fails only on its placeholders and loads once they are
replaced.

**Wiring order** (`ResolveRun`, optional seventh argument `--adjudication-settings=<path>`; an
invalid settings file is a usage error, exit 2):

1. load and validate the input; `decideAll` (unchanged);
2. **only with settings:** every sendable decision (`Adjudication.isSendable`) becomes an item
   with its `mc1:` candidate and plain-text side evidence (name, title, year, co-author names);
   `AdjudicationRunner` runs the items with `DisabledAdjudicator` (mode `disabled`) or
   `ReplayAdjudicator` over the cache directory (mode `replay`; Live-only entries);
   The cache manifest hash is taken before the replay and must be unchanged after it, otherwise
   the run fails (NIT-3: replay reads without the lock);
3. **persist, verify, write (H16 Q3; MINOR-1):** all adjudicated decisions of the run go to one
   `ProvenanceStore.persistAllThenVerify` call, so a run writes the provenance store **once**;
   only a permit's decision enters `match-decisions`. A persist or verify failure fails the run
   (exit 1) before anything is written, so nothing is published (the O5 write is atomic);
4. the permitted or kept (`LLM_DISABLED`, `LLM_CACHE_MISS`, ...) decision replaces the prior **by
   `md1:`**; exactly one decision per `md1:` (O15 P1): a duplicate, or an ID that is not the
   prior's, fails the run. `notSendable` and `items` in the summary count the full decision set
   (NIT-5). **Final permit check (NIT-1):** `ResolveRun.permitCheck` fails the run if any
   `path:llm-adjudicated` decision in `match-decisions` is not exactly the decision of one of the
   stage's permits; it runs at the end of the stage and again just before the writer;
5. the existing validation, cluster stage, conflict check, F9 and write, unchanged: an LLM
   ACCEPTED decision is checked by the cluster-conflict rules like any other ACCEPTED decision
   (a test shows an LLM ACCEPT that would merge two ORCIDs rewritten to CONFLICT in
   `resolved-decisions`).

Without settings no stage runs and every output is byte-identical to a run before ER-D2b, apart
from the manifest `codeVersion`, `scholarchain-entity-resolution/er-d2` at ER-D2b (NIT-7; now
`er-e1`, Phase 6 work order E1, which also adds `_RUN_COMPLETE.json`, §11.2), and apart
from any diagnostic that embeds `CodeVersion` (for example the DP-5 collision diagnostic of
§13.6), which also changes with it (R-ER-D2b-2 NIT-D). `CodeVersion` is the one hand-maintained
literal in `ResolveRun`; §11 and §13 name the values current when they were written (`er-b2`,
`er-c2`), and the current value is `er-d2`.

**LLM rows in `resolved-decisions` (R-ER-D2b-2 NIT-E).** The permit check (NIT-1) applies to
`match-decisions` only. The `path:llm-adjudicated` rows in `resolved-decisions` are **derived**:
they are the permitted `match-decisions` rows after the cluster rewrites of §13.1 (for example an
LLM ACCEPTED rewritten to CONFLICT), and they are **not** permit-checked themselves. Their
authority is the permitted `match-decisions` row with the same `md1:`.

**Leftover provenance entries (R-ER-D2b MINOR-3, O19 Q3).** The provenance entries are persisted
before the cluster stage. Entries can therefore remain in the store after a failed run: after a
verify failure that follows the persist, or after a later failure (the cluster stage, a DP-5
collision, F9, the write). They stay (append-only; O19 Q2: `persist` stays strict), and no
post-publication status is written. They are identified by their `runId`: an entry belongs to a
published decision only if its `runId` names a run whose published `match-decisions` holds a
decision with the entry's `decisionId`; any other entry is a leftover of a failed run. A rerun
of the same run ID into the same provenance directory fails on the `md1:` (O15 P1): use a fresh
provenance directory or escalate. A failure while persisting (for example, a `decisionId` already
stored, or repeated in the batch) writes no entry at all, because the batch is one update.

**Retention (O20 Q3).** Superseded provenance entries files grow linearly with the number of runs
into one provenance directory. **Nothing is deleted automatically**: no ER code deletes, compacts
or rewrites an entries file. Archival is a human decision (data-affecting, `docs/agents.md` §5);
the recommended practice is one provenance directory per evaluation cycle, archived whole with the
runs that cite it, and never pruned while any published run's `runId` is cited by its entries.

**Manifest fields** (only when the stage ran). `policyVersions` adds `adjudication-prompt`,
`adjudication-response-schema`, `adjudication-mapping`, `adjudication-limits`,
`adjudication-cache`, `adjudication-cache-key` (the key encoding `er-adjudication-cache-key-v1`,
NIT-7), `adjudication-provenance`, `adjudication-token-estimate` and `adjudication-settings`. `parameters` adds `adjudication.settings-version`,
`adjudication.settings-path`, `adjudication.mode`, `adjudication.model-id`,
`adjudication.region`, `adjudication.prompt-version`, `adjudication.template-sha256`, the four
`adjudication.max-*` budgets, `adjudication.write-permits`, `adjudication.summary` (the canonical
`AdjudicationSummary` JSON) and the store inputs `adjudication.input.cache-dir`,
`adjudication.input.cache-manifest-sha256` (before the stage), `adjudication.input.provenance-dir`
and `adjudication.input.provenance-manifest-sha256` (after the stage), each hash `absent` when the
store has no manifest. The stores are recorded in `parameters`, not in the core `inputs` list:
`RunInput` holds dataset snapshots and feeds `provenance.sourceRecordIds` through
`StableIds.datasetSnapshot`, and a store is not a dataset snapshot (no core change, H2).

**O18 summary.** P1: no non-Live adjudicated decision reaches a ResolveRun output (mode
`disabled|replay` only; provenance records `adjudicatorKind`; permits only for `live` and
`replay`). P2: sticky exhaustion kept. P3: provenance stores the response decision and codes, and
`verify` checks them.

Tests: `AdjudicationWiringSuite` (ER-D2b, and the ER-D2bR repairs of R-ER-D2b).

**ER-E1 carry-overs (R-ER-D2b-2, O20).** NIT-A: credential-like and unknown keys are reported by
line number only; the unknown-key error lists the fixed known keys. NIT-F: `adjudicationVersions`
records the configured prompt version, and `PromptTemplate.load` refuses any version not matching
`er-adjudication-prompt-v[0-9]{1,6}` before the resource lookup. NIT-B: a store-level test of the
repeated-`decisionId` branch, and a run-level test that a refused persist publishes nothing; a
run-level post-persist verify failure is not reachable without a fault injection seam (see the
ER-E1 report). NIT-C (optional, in-memory checks before the persist): not done.

### 14.8 ER-G1: the Bedrock adjudicator, targeted adjudication and evaluation compatibility (PROPOSED)

Authority: H23 (targeted LLM evaluation, L1, approved in principle) and DP3-B (Anthropic Java SDK
2.75.0 with `anthropic-java-bedrock`). Everything here is **offline**: no test or tool builds an
SDK client from the environment or calls an endpoint. The live run is a separate human approval,
executed by the human. Every rule below is PROPOSED, pending the human.

**`BedrockAdjudicator`** (`adjudication/BedrockAdjudicator.scala`): kind `Live`, billable. It
sends exactly the rendered canonical prompt (§14.2) and returns the raw text; the runner applies
the cache-before-use, budget guard, strict validator, one retry and provenance unchanged (§14.6).

- **Seam (R-DP3B2 NOTE-3).** The network sits behind `MessagesTransport.send(modelId, maxTokens,
  prompt)`, returning a `TransportReply(text, stopReason, inputTokens, outputTokens)`. Tests inject
  scripted transports. The production `SdkMessagesTransport` is built only by
  `BedrockAdjudicator.live(settings)`, which refuses every mode except `live` before it builds
  anything, and which only `ResolveRun` calls.
- **Client.** `AnthropicOkHttpClient.builder().backend(backend).maxRetries(0).build()`, where
  the backend is `BedrockBackend.builder().awsCredentialsProvider(
  DefaultCredentialsProvider.builder().build()).region(Region.of(<settings region>)).build()`
  (`com.anthropic.bedrock.backends.BedrockBackend`, the Bedrock InvokeModel backend).
  Using `BedrockBackend` instead of DP3-B's `BedrockMantleBackend` is a deviation from DP3-B,
  ratified by the human in H29.
  The AWS SDK resolves the standard credential chain at run time; no credential is read in code,
  logged or cached, and `fromEnv` is never called. **Bearer token (ER-J2, H29).** In mode `live`,
  `BedrockAdjudicator.live` refuses to build the client when `AWS_BEARER_TOKEN_BEDROCK` is set
  and non-empty, telling the operator to unset it. The check (`bearerTokenRefusal`) is pure over
  an injected environment map, tests only the variable's presence and never puts its value in
  a message, and runs after the mode check and before any client is built, so before any
  attempt-journal write or send. Unset or empty passes. In the 2.75.0 jar (`javap -c -p`),
  `BedrockBackend$Builder` reads that variable only in `fromEnv(AwsCredentialsProvider)` and only
  when the provider argument is null. `build()` refuses a builder that holds both a provider and
  an API key. At request time `authorizeRequest` signs with the provider when one is set, and uses
  `Bearer <apiKey>` only when no provider is set. So on this code path the variable is ignored;
  the refusal is defence in depth. `maxRetries(0)`: the SDK never retries; a
  test builds the client on an inert stub backend and pins `options().maxRetries() == 0` (ER-G2
  NIT-3). Transport level: in the 2.75.0 jar, the constructor of
  `com.anthropic.client.okhttp.OkHttpClient` builds its `okhttp3.OkHttpClient.Builder` with
  `retryOnConnectionFailure(false)` unconditionally (`javap -c`: `iconst_0` then
  `invokevirtual okhttp3/OkHttpClient$Builder.retryOnConnectionFailure:(Z)`), so OkHttp does not
  silently retry a failed connection either.
- **Request.** `MessageCreateParams.builder().model(<model-id>).maxTokens(12288)
  .addUserMessage(<prompt>).build()`. `max_tokens` is the API's required field, set to the guard's
  per-call output reservation (`TokenEstimate.ReservedOutputPerCall`). No system prompt,
  temperature, top_p, top_k or other parameter (a test pins their absence). The model ID comes
  from the settings only.
- **Response.** The text of the content blocks, kept only when every block is a text block;
  otherwise, or when there is no block, the empty string. The validator rejects such text, a
  refusal (`stop_reason` `refusal`) or prose, so the existing rule applies: one retry, then
  `LLM_INVALID_OUTPUT`. A transport or API exception is a `Fault`; the run fails closed (no
  retry beyond §14.6). The fault message names only the exception class, never service text.
- **Usage.** The service-reported input and output tokens are summed, with the calls, faults,
  refusals and empty responses, into the manifest parameter `adjudication.live-usage`. The guard
  keeps its own deterministic estimate (`er-token-estimate-v1`) in `adjudication.summary`.

**Settings rules (supersede §14.7 rule 6 for `mode`).** `mode` is `disabled`, `replay`, `live` or
`fake`.

- `live`: every key is still required; `max-calls` is at most **40** (the L1 cap) and
  `max-concurrency` at most **2**. The credential, unknown-key, duplicate and placeholder rules
  apply unchanged. `model-id` must not start with `fake-`.
- `fake`: an offline, deterministic adjudicator that answers a valid ABSTAIN for every request
  (`FakeAdjudicator.abstainScript`: confidence 0, `EVIDENCE_TOO_WEAK`, citing the first request
  field). Its `model-id` must start with `fake-`, so each fake decision names itself in
  `modelVersion`. **This narrows O18 P1:** a fake answer gets a write permit only in a run whose
  settings mode is `fake` (`persistAllThenVerify(…, fakeRun = true)`), and such a run records
  `adjudication.mode = fake` in its manifest. EvaluateRun never evaluates a fake run (below).
- Live wiring: in `live` only, the runner gets the cache (`cache-dir`), consults it before each
  call and records every live answer under the lock. Because the live run writes the cache, the
  NIT-3 unchanged-manifest check applies to replay only; a live run records the cache manifest
  sha256 before (`adjudication.input.cache-manifest-sha256`) and after
  (`adjudication.output.cache-manifest-sha256`). The stage refuses an adjudicator whose kind does
  not match the mode.

**Targeted adjudication (L1).** `ResolveRun … --adjudication-settings=<path>
--adjudicate-only=<path>` (eighth argument, only after the settings flag; usage error otherwise).
The list holds `mc1:<64 lowercase hex>` lines, LF-terminated, strictly ascending (sorted, no
duplicates), at least one; a path with a `labels` segment (raw, absolute or real) is refused, and
a malformed line is reported by its number only. Only sendable decisions whose candidate is listed
become items. Every other decision is left **exactly as built**: never offered, so it gets no
fallback code. Every listed ID must name the candidate of a sendable decision, otherwise the run
fails (exit 1). The manifest records `adjudication.input.adjudicate-only` (URI),
`adjudication.input.adjudicate-only-sha256`, `adjudication.adjudicate-only.listed` and
`adjudication.adjudicate-only.sent`.

**`QueueLlmBandList`** (`tools/QueueLlmBandList.scala`, read-only).

- Usage: `QueueLlmBandList <strata.jsonl> <resolution run dir> <hadoop run> <output file>`.
- It selects by queue membership, never by labels: the queue items whose `primary` stratum is
  `researcher|llm-eligible` or `work|llm-eligible`, and whose decision in the run's
  `resolved-decisions` is sendable.
- It prints the strata sha256, the run's part sha256s and the counts.
- The output is refused when it has a `labels` segment (`QueueRun.safeOutput`) or already exists.
- Exit codes: 0 written, 1 input, 2 usage, 3 output.

**ER-G2 run rules (review R-ER-G1, interim HQ1-HQ3; PROPOSED).**

- **HQ1, a new run ID.** A targeted run has its own `run1:` ID and names its base run with the
  ninth argument `--base-run=<base run dir>` (only after `--adjudicate-only`; usage error
  otherwise). ResolveRun reads the base run (`QueueRun.readResolution`: its manifest must list the
  Hadoop run; every part file is hashed) and refuses a base run with the same run ID. The manifest
  records `adjudication.base-run` = `ResolveRun.baseRunRecord`: the canonical JSON
  `{"resolvedDecisionsSha256":{<part>:<sha256>},"runId":<base run ID>}`.
- **HQ2.** Settings `mode = live` requires `--adjudicate-only` and `--base-run` (usage, exit 2).
- **HQ3, a cumulative cap (ER-G3: counts the attempt journal).** Before a live run builds its
  client, it counts the live calls already recorded in its configured directories: the largest of
  the cache entries with `adjudicatorKind` `live` (one per call that returned a response, retries
  included), the provenance entries with `adjudicatorKind` `live` (one per adjudicated decision),
  and the lines of the **attempt journal** (one per send). It refuses to start when recorded +
  `max-calls` exceeds 40, and records the count as `adjudication.live-calls-recorded-before`.
  **Reset:** only a fresh `cache-dir` and `provenance-dir`; the human records the new directories
  and the reason in the gate record. Deleting or editing entries or journal lines is not a reset.
- **ER-G3 (MINOR-C, H24 HQ-A): the attempt journal** `<provenance-dir>/attempt-journal.jsonl`
  (`adjudication/AttemptJournal.scala`). Before each live request leaves (first send and the one
  retry), the runner appends one canonical JSON line and forces it to disk:
  `{"attempt":<1|2>,"decisionId":"md1:…","journal":"er-attempt-journal-v1","sentAt":"<ISO-8601 UTC>"}`.
  No prompt text, response text or credential is written. A journal failure sends nothing and
  fails the run. So a faulted call, and every send of a run that later fails or crashes, is
  counted. Every append and every count holds the provenance store's writer lock
  (`provenance.lock`, `CREATE_NEW`, never broken); a held lock, an unreadable journal or a
  malformed line fails closed, and the cap then refuses the run. Only `live` adjudicators journal
  (replay, fake and disabled send nothing). Tests: `AdjudicationWiringSuite` "ER-G3 journal: …".
  **The local cap is a safeguard, not a spending guarantee**: the journal counts sends, not what
  Bedrock billed; the gate record below is the authority on usage and cost.

**Evaluation compatibility `er-eval-compat-v3`** (`eval/Compatibility.scala`; ER-G3, H24 HQ-B;
v2 below is extended, v1 is replaced). Conditions 1-5 below are v2's, with two hardenings:
MINOR-A, a run whose `adjudication.model-id` or any decision's `modelVersion` starts with `fake-`
(any letter case) is refused whatever its mode says; NIT-3, a targeted LLM-path decision may differ
from its relabelled prior only in the fields `Adjudication.toDecision` writes (`decision`,
`rulesFired`, `reasonCodes`, `confidence`, `modelVersion`), so a change to any other field
(features, provenance, decidedAt, IDs) is refused. Then (HQ-B) the **deterministic
recomputation**, performed whenever the adjudicated run has entity outputs (every real
`ResolveRun` output) or a change is not explained by condition 5:

1. the curated root the run manifest records (`arg.curated-root`, equal in both runs by condition
   2) must still give the recorded `inputs` (`ResolveRun.runInputs`) and load without errors;
2. the pre-cluster `match-decisions` of both runs pair one to one; each base decision is relabelled
   for the new run ID (condition 5); every untargeted one must be byte-identical, and every
   targeted one that differs must be an LLM adjudication within the `toDecision` fields or a
   fallback;
3. the expected cluster-stage input is the relabelled base decisions with only the targeted pairs
   replaced by the adjudicated run's;
4. `ResolveRun.resolveClusters` (the same code and policy as the run) runs on it with the
   adjudicated run's run ID and `arg.decided-at`;
5. the adjudicated run's `resolved-decisions`, canonical researchers, resolved works and
   authorships must equal the recomputation exactly (canonical JSON lines);
6. any exception is a refusal.

Changed final decisions are then reported in three classes: **LLM-adjudicated** (targeted, LLM
path, not rewritten by the cluster stage), **fallback** (targeted, `keepUnresolved`, reported
UNRESOLVED) and **cluster-caused** (every other change the recomputation explains: an untargeted
pair, or a targeted pair the cluster stage rewrote). Cluster-caused decisions get the evaluation
path `cluster-rewritten` (`Evaluation.ClusterRewrittenPath`, in `byPath` and `byKindPath`), never
`llm-adjudicated`. Anything the recomputation does not explain (an untargeted pre-cluster change,
a dropped, added or duplicated decision, a different policy, inputs or parameters, a resolved or
entity record other than the recomputed one) is refused as before. A synthetic run without entity
outputs whose changes are all LLM adjudications or fallbacks keeps the v2 result (no
recomputation, recorded as `recomputation.performed` false).

**ER-G4 repairs (R-ER-G3; the rule name stays `er-eval-compat-v3`).**

- **MAJOR-1, base reproduction.** Before step 2, the recomputation reruns
  `ResolveRun.resolveClusters` on the **base** run's `match-decisions`, with the base run ID and the
  base `arg.decided-at`. The result must equal the sealed base `resolved-decisions`, the base
  canonical researchers, resolved works and authorships, and the base `cluster-report.json`,
  exactly. Otherwise the run is refused with `base run not reproducible by current code`
  (`Compatibility.BaseNotReproducible`). A hand-edited base `match-decisions` file, which no sealed
  hash binds, or a cluster-stage code change between the two runs is therefore never credited as
  cluster-caused. The record states `recomputation.baseRunReproduced`.
- **MINOR-1, trigger and cluster report.** The recomputation is triggered by the outputs the
  adjudicated run's manifest declares (`Compatibility.ClusterStageOutputs`:
  `output.match-decisions`, `output.canonical-researchers`, `output.resolved-works`,
  `output.authorships`, `output.cluster-report`). **ER-I1 (R-ER-G3-2 MINOR-N1):** it is also
  triggered when any of those files is present in the adjudicated run directory at the path
  ResolveRun writes, declared or not (`Compatibility.hasClusterOutputFiles`), so stripping the
  declarations from the manifests cannot skip the base reproduction (tested). Once triggered,
  every one of them must be declared at the path ResolveRun writes and must be readable, so a
  declared output that is missing is a refusal. Step 5 also compares `cluster-report.json` to the
  report built from the recomputation (`ClusterReport.json`, as ResolveRun builds it). The
  comparison is exact: the recomputation runs under the run's own run ID, so the run-ID-derived
  fields of the report (`md1:` IDs under `outsideUniverse` and `differingDecisionCopies`) are
  already in that run's frame, and nothing is set aside. The record states
  `recomputation.clusterReportEqualRecomputation`.
- **Real-data timing (HP5 run A, offline).** `CompatibilityHarness --reproduce` reproduced the h1
  base run and the ER-G2 fake adjudicated run, each from its own `match-decisions`, in about 30 s
  and 25 s of wall time. Each figure includes the curated index load and one cluster-stage run. The
  full v3 check, which needs the sealed queue, was not timed in ER-G4.

**Which stable IDs can change (v3).** `md1:` IDs change with the run ID only (relabelled, as in
v2). `am1:`, `sw1:`, `mc1:` and record work IDs never change. A canonical researcher ID
(`sr1:`, from the smallest anchor of the cluster's members, or `r1:orcid:` for a verified ORCID),
a resolved work ID, and an authorship's researcher reference can change when a targeted decision
merges or splits clusters; such an ID changes only as the recomputation produces it. The record in
`inputs.compatibility` adds (additive fields only): `clusterCaused` (count, decision IDs,
`reportedAs` `cluster-rewritten`), and `recomputation` (`performed`, the curated root and
decidedAt used, `targetedPreClusterChanges`, the two equality flags, and `stableIdsDiffering`:
every researcher, resolved-work and authorship ID present in only one of the two runs, with the
change and the reason, and the statement that every other stable ID is identical, with its count).
No Phase 6 output schema changes. Tests: `AdjudicationWiringSuite` "ER-G3 HQ-B: …" (real
`ResolveRun` runs, replay of a live-kind cache entry, model `test-model-v0`), `EvaluateRunSuite`
"ER-G3 MINOR-A", "ER-G3 NIT-3", "ER-G3 NIT-1", and the v2 cases unchanged in behaviour.

**v2 conditions (kept in v3):**
`EvaluateRun … --base-run <sealed base run dir> --adjudicate-only <list>`: both flags or neither
(usage, exit 2). Without them nothing changes: the run must be the sealed run. With them, the
run is refused (exit 1) unless every condition below holds:

1. the base run is the sealed run (its run ID and part sha256s equal the sealed `inputs`);
2. the adjudicated run has its **own** run ID, and its `adjudication.base-run` equals
   `baseRunRecord` of the base run; it has the same parent runs and dataset inputs, and the same
   policy versions and parameters once the `adjudication*` entries, `arg.run-id` and
   `arg.output-root` are set aside;
3. its `adjudication.mode` is `live` or `replay` (`fake` and `disabled` are never a result), and
   the list's sha256 equals its `adjudication.input.adjudicate-only-sha256`;
4. (HQ4) the list equals exactly the `QueueLlmBandList` selection recomputed from the sealed
   items (`candidateId`, `primary`; `strata.jsonl` is sha256-checked against the sealed manifest)
   and the base run's decisions. A hand-modified list is refused even when the manifest records
   its sha256;
5. decisions pair one to one by `(sourceId, targetId, policyVersion)`, the inputs of the `md1:`
   formula other than the run ID. Each base decision is relabelled for the new run: **only** the
   run-ID-derived fields change, namely `decisionId` (`md1:` hashes the run ID, so every `md1:` ID
   differs and is recomputed by `StableIds.matchDecision` for the new run), `runId`,
   `provenance.runId`, `provenance.snapshot` (the run label), and the `md1:` IDs cited in
   `provenance.sourceRecordIds` (the list is then sorted again, as built). A base ID that is not
   the formula's for its run is not relabelled and must not change. The relabelled `md1:` set must
   equal the adjudicated run's. Every untargeted decision is byte-identical (JSON encoding) to its
   relabelled base decision. Every targeted decision that differs either carries
   `path:llm-adjudicated`, or (MINOR-1) is exactly `keepUnresolved` of the sendable relabelled
   prior with one of `LLM_INVALID_OUTPUT`, `LLM_BUDGET_EXHAUSTED`, `LLM_CACHE_MISS` appended to
   `reasonCodes`, nothing else changed. Any other change is refused. A decision is targeted when
   it cites a listed `mc1:` ID, or, when it cites none, when its pair is the pair of a sealed item
   whose candidate is listed (§15.1 join).

Stable entity IDs (`am1:`, `sw1:`, `mc1:`, researcher, authorship and resolved-work IDs) contain
no run ID and are unchanged. Under v2, condition 5 refused an LLM ACCEPT whose cluster rewrite
changes another pair in `resolved-decisions`; v3 accepts it only through the recomputation above
(H24 HQ-B). The record goes to
`evaluation.json` `inputs.compatibility`: the rule, the base run and its sha256s, the adjudicated
run ID, the set-aside decision fields and parameters, the number of relabelled `md1:` IDs, the
mode, the model ID, the list sha256, `listEqualsRecomputedSelection`, and the listed, changed,
LLM-adjudicated and unchanged counts. Fallbacks are recorded apart, with their count and their
`(decisionId, code)` pairs, `reportedAs` UNRESOLVED: they are not LLM-adjudicated, and the
evaluation scores them as the UNRESOLVED decisions they are. The label gate runs first, so empty
labels still exit 4.

**Offline proof (ER-G1, scratchpad only; HP5 run A, base run h1, t360 queue).**

- `QueueLlmBandList` listed **17** items: 360 queue items, 17 with an LLM-eligible primary, 0 not
  sendable, 0 without a unique decision. The list sha256 is
  `4c36d83c7993f182856c0e53c3c2932a461bd7eaef04764c4011d98168c124f4`.
- `ResolveRun` in `mode = fake` with `--adjudicate-only`, same run ID, decidedAt and policy as h1:
  17 sent (`calls` 17, `abstained` 17, `write-permits` 17).
- The 58561 untouched decisions of `match-decisions` and of `resolved-decisions` are
  byte-identical to h1. Authorships, canonical researchers, resolved works, conflict groups,
  cluster report and coverage are identical files. Only `summary.json` differs, by the 17
  `path:llm-adjudicated` rows.
- `EvaluateRun` with an empty labels directory exits 4.
- The guard's input estimate was 12432 tokens for the 17 prompts.

**Offline proof (ER-G2, scratchpad only; same inputs, new run ID `…0000000000e2`).**

- `ResolveRun` in `mode = fake` with `--adjudicate-only` (the same 17-item list, sha256
  `4c36d83c…c124f4`) and `--base-run=<h1>`: 58578 decisions; the manifest records
  `adjudication.base-run` with h1's run ID and its `resolved-decisions` sha256
  `f41af6f3…201d092`; 17 listed, 17 sent, 17 write permits.
- Canonical researcher IDs (2105), authorship IDs (6178) and resolved-work IDs (1421) are
  identical to h1's.
- `EvaluateRun … --base-run <h1> --adjudicate-only <list>` with an empty labels directory exits 4.
- `CompatibilityHarness` (test scope): the fake run as built is refused (`adjudication.mode
  'fake' is never evaluated`). A SYNTHETIC copy whose manifest says `replay` passes: 58578
  `md1:` IDs relabelled, the list equals the recomputed selection (17), 17 changed and
  LLM-adjudicated, 0 fallbacks, 58561 unchanged. The copy is never a result.
- **ER-G3 (MINOR-A, NIT-1):** that replay-relabelled copy of a `fake` run is now refused (its
  `fake-` model ID). `CompatibilityHarness` now refuses a copy path with a `labels` segment (any
  case), inside the repository, or existing, and makes the copy with `synthesize`: mode `replay`,
  the model ID and every `fake-` `modelVersion` replaced by `synthetic-copy-not-a-model` (still
  SYNTHETIC, never a result). The ER-G2 real-data harness run was **not** repeated in ER-G3 (no
  run outside `entityResolution/test` was in its budget); the automated pass-path evidence is the
  real-`ResolveRun` test "ER-G3 HQ-B: a targeted ACCEPT whose cluster rewrite changes another
  pair passes (v3)", a replay of a live-kind cache entry with model `test-model-v0`.

**Prepared live command (not run; the human runs it after approval).** Copy
`src/main/resources/scholarchain/er/adjudication/adjudication-live.example.conf` outside the
repository and replace every placeholder:

- `model-id`: a Bedrock model ID with the `anthropic.` prefix, or an inference-profile ID.
- `max-calls`: at most 40.
- `max-output-tokens`: at least `max-calls` × 12288, because every call reserves 12288 output
  tokens.
- `max-concurrency`: 1 or 2.
- `cache-dir` and `provenance-dir`: fresh absolute directories (the cumulative cap counts what
  they already hold; record them in the gate record).

In the shell that runs the command, unset AWS_BEARER_TOKEN_BEDROCK (`unset
AWS_BEARER_TOKEN_BEDROCK`). A live run refuses to build the client while it is set and non-empty
(ER-J2, H29).

Then:

```text
sbt "entityResolution/runMain scholarchain.er.ResolveRun <HP5 run A curated root> \
  run1:5a1e3c00-0000-4000-8000-000000000005 <fresh output root> \
  <new run1: ID, not h1's and not …0000000000e2> 2026-11-16T00:00:00Z er-v1 \
  --adjudication-settings=<filled live settings file> --adjudicate-only=<t360 LLM-band list> \
  --base-run=<h1 run dir: …/derived/entity-resolution/run=run-5a1e3c00-0000-4000-8000-0000000000e1>"
```

decidedAt and policy are h1's; the run ID is new (HQ1), so only the run-ID-derived fields of the
untouched decisions change, and `er-eval-compat-v3` relabels them (and recomputes the cluster
stage, so a cluster-caused change is accepted only when the recomputation explains it). The list
is the `QueueLlmBandList` output above. With the stated 17 items, at most 34 calls (one retry
each) are needed, so `max-calls` 34 to 40 passes the cumulative cap on fresh directories. The HP5
run A curated root must still be at the path both runs record (`arg.curated-root`). Then evaluate
with `EvaluateRun … --resolution-run <live run dir> --base-run <h1 run dir> --adjudicate-only
<list>`.

**Gate record for the live run (ER-G3, H24 HQ-A; the human fills it in after the run).** The
local cap and the attempt journal are a safeguard, **not a spending guarantee**: they count sends
on this machine, not what AWS billed. The authority on usage and cost is AWS, read by the human:

1. Run window: the start and end times (UTC) of the `ResolveRun` command, the model ID and the
   Region from the filled settings file, and the fresh `cache-dir` and `provenance-dir`.
   Confirm that you unset AWS_BEARER_TOKEN_BEDROCK in the shell that ran the command (ER-J2,
   H29). Record only that it was unset, never a value.
2. CloudWatch, namespace `AWS/Bedrock`, dimension `ModelId` = the model ID (or the
   inference-profile ID), in that Region, over the run window, statistic Sum, period covering the
   window: `Invocations`, `InputTokenCount`, `OutputTokenCount`. For example (read-only; run by
   the human with their own read-only profile):

   ```text
   aws cloudwatch get-metric-statistics --region <Region> --namespace AWS/Bedrock \
     --metric-name Invocations --dimensions Name=ModelId,Value=<model ID> \
     --start-time <window start UTC> --end-time <window end UTC> --period 3600 --statistics Sum
   ```

   and the same with `--metric-name InputTokenCount` and `--metric-name OutputTokenCount`.
3. The journal count: the number of lines of `<provenance-dir>/attempt-journal.jsonl` (for
   example `wc -l`), the run manifest's `adjudication.live-calls-recorded-before`,
   `adjudication.summary` (calls, retries) and `adjudication.live-usage`.
4. A check: `Invocations` should equal the journal count; any difference is recorded and
   explained (a send journaled but never received by Bedrock, or an invocation outside this
   run in the same window).
5. The cost, from AWS Billing or Cost Explorer (service Amazon Bedrock, the run's date), once it
   appears (it can take up to a day), with the date it was read.

## 15. ER-E1: review queue `er-review-queue-v1` and labeling protocol

Code: `scholarchain.er.review` (`ReviewQueue`, `Evidence`, `Csv`, `QueueRun`). Protocol:
`src/test/resources/gold-set/queue/LABELING.md`. Tests: `ReviewQueueSuite` with synthetic fixtures
under `src/test/scala/scholarchain/er/review/synthetic/`. **No label exists, and no real queue is
committed.** The real queue (HP5 run A, resolution run h1) was generated in ER-F2 at target 300
and regenerated in ER-F3 at target 360; both live outside Git in a private directory the human
chose (§15.4, H22). The repository records only their sha256 values (§15.8).

### 15.1 Inputs and determinism

The generator reads one curated index (`CuratedIndex.load(root, hadoopRun)`: candidates and the
bibliography) and the final decisions of one resolution run (`<run dir>/resolved-decisions/`, which
must hold `_SUCCESS`; §13.5). It never reads a label. The output depends only on these inputs:
candidates are sorted by ID, decisions by `md1:`, and sampling, item order and the split use sha256
only.

Checks before anything is written (all exit 1, §15.6):

- **Run manifest:** the resolution run's `run-manifest.json` must be readable and must list
  `--hadoop-run` in `parentRunIds`. Every part file it names (`output.resolved-decisions`) must
  exist, and at least one `resolved-decisions/*.jsonl.gz` part file must exist. Each part file is
  read once; the same bytes are parsed and hashed (sha256, recorded in the sealed manifest).
- **Join:** a decision joins the candidate whose `mc1:` ID its provenance cites, when it cites one;
  otherwise the candidate with its `(sourceId, targetId)` pair, in either order. Two decisions for
  one candidate are refused, never dropped.
- **Coverage (O22 Q2):** zero candidates is refused (an empty or wrong `--curated-root`), and so
  are decisions of which none joins. The join rate (joined candidates over candidates) must be at
  least `MinJoinRate` = 0.9 (interim, O22 Q3, pending the human).

### 15.2 Strata and quotas (target 360; 300 before ER-F3)

Each candidate gets exactly one primary stratum: its hard-case stratum if it has one (checked in
the order below), else `<kind>|<path-outcome>`. Kind: `researcher` (`MENTION_MENTION`,
`MENTION_PERSON_RECORD`) or `work` (`WORK_WORK`). Path-outcome, from the final decision: `conflict`
(CONFLICT); `llm-eligible` (`LLM_ELIGIBLE` reason code or `path:llm-adjudicated`); `exact`
(`path:exact-id`); `deterministic` (`path:deterministic-bibliographic`); otherwise
`probabilistic-accepted`, `probabilistic-rejected` or `unresolved`. A candidate without a decision
is `<kind>|undecided` and can enter only through `fill`.

| Stratum | Quota |
|---|---|
| `hard:surname-initial-different-given` (same surname and first initial, different full given names) | 30 |
| `hard:dblp-suffix-differs` (both DBLP, same base name, different homonym suffix `NNNN`) | 30 |
| `hard:same-name-cross-source` (same folded name, different sources) | 30 |
| `hard:work-title-similar-doi-differs` (token Jaccard of titles >= 0.8, both DOIs present and different) | 30 |
| `researcher|exact`, `deterministic`, `probabilistic-accepted`, `probabilistic-rejected`, `unresolved`, `llm-eligible`, `conflict` | 10, 10, 20, 20, 20, 15, 15 (110) |
| `work|exact`, `deterministic`, `probabilistic-accepted`, `probabilistic-rejected`, `unresolved`, `llm-eligible`, `conflict` | 5, 10, 10, 10, 10, 5, 5 (55) |
| `fill` (remaining candidates in hash order, plus every shortfall) | 75 + shortfalls (15 at target 300) |

Names for the hard-case strata are accent-folded (NFKD, marks removed), lower-cased and stripped of
punctuation; they are used only for stratification. Score band: the decision's `score` feature,
else its confidence, in four bands `[0,0.25)`, `[0.25,0.5)`, `[0.5,0.75)`, `[0.75,1]`. Within a
stratum the picks go round robin over the bands, and in order of
`sha256("er-review-queue-v1" LF candidateId)` within a band (the sampling hash). The queue has
`min(Target, candidates)` items (`Target` = 360). Items are identified and ordered by the item ID, `rq1:` + the first
24 hex of a **separate item hash**, `sha256("er-review-queue-v1/item" LF candidateId)` (review
R-ER-E1 MAJOR-1): ordering by the sampling hash would put the plentiful strata first, while the
item hash is independent of sampling, so the order reveals neither the stratum nor its size.
Quotas are a priori design values, not tuned on any data. Fewer than 200 test items gives a
warning on stderr and in the sealed manifest; the target is not changed by the warning (O21 Q3).

**Target 300 → 360 (H22, ER-F3; approved (H23 HQ1)).** `ReviewQueue.Target` is 360,
and the sealed manifest records it (`target`). Only the `fill` quota changes (`strataFor`: 75 =
360 − 285); the fixed quotas, the strata, the split, the item hash and the sampling hash are
unchanged. **The version string `er-review-queue-v1` is kept, approved (H23 HQ1).** Reason: the sampling
hash, the split hash and the item hash all include `Version`; a new string would draw a new
sample, new splits and new item IDs, and the 300-item queue would not survive. Kept, the quota
picks are identical at both targets (they depend only on the quotas and the sampling hash), and
fill takes the next-lowest leftover sampling hashes, so the 300-item queue is a subset of the
360-item queue with identical item IDs, splits, sampling reasons, primary strata, bands and
evidence rows. Consequence: the version string alone no longer identifies the queue size; the
sealed `target` does. `ReviewQueueSuite` checks the subset property on synthetic worlds
(`build(…, target)` and the frozen `LegacySelection` at 300), and ER-F3 verified it on the real
queue (all 300 items present and identical; the 60 added items are all `fill`).

**Weighting cells (ER-E2aR2, review R-ER-E2a-2 MAJOR-1, H20 Q1 option (a)).** The sealed
manifest records `cells`. A cell is a (primary stratum, band) pair, for **every** classified
candidate: the primary stratum is the candidate's hard-case stratum when it has one, else
`<kind>|<path-outcome>`, or `<kind>|undecided` without a decision; the band is its decision's
score band, or `none` without a decision. Candidates of groups without a quota (in the current
design only the `<kind>|undecided` groups) and of hard-case strata are included. Every candidate
is in exactly one cell, and the `available` counts sum to `candidates`.

- `members` = `available` = the cell's candidates; `sampled` = every queue item in the cell,
  whether a quota or `fill` picked it. There is no single `fill` cell any more.
- **Justification.** Within each (primary stratum, band) cell, the quota picks are that cell's
  lowest-sampling-hash prefix (round robin over bands, hash order within a band), and the fill
  picks are the next-lowest leftovers of that cell below fill's global hash cutoff. Together they
  are the cell's lowest-hash prefix. So, under the hash-as-random assumption, every member of a
  cell had the same chance of selection. (The earlier single fill cell was not an
  equal-probability cell: a leftover's chance depended on its own cell's quota cutoff.)
- A cell of band `none` has no eligible decision and is **NOT EVALUABLE** (H20 Q2, §16.4).
- The per-stratum `strata` counts stay as before and are **descriptive only**: a quota stratum's
  `available` there is its whole membership, which overlaps fill's. They are never weights.

Each item's sampling reason (`stratum`: a quota stratum or `fill`), primary stratum (`primary`)
and band (`band`) are written to `sealed/strata.jsonl` only; fill items keep the reason `fill`
and carry their own primary stratum and band. Neither the item ID nor the queue order depends on
the stratum or band (the R-ER-E1 MAJOR-1 fix is unchanged). The change touches no queue item ID,
item order, selection, quota, `Target`, stratum or split; `ReviewQueueSuite` checks this against
a frozen copy of the earlier selection code (`LegacySelection`).

### 15.3 Split

`sha256("er-review-queue-v1/split" LF candidateId)`, first 8 hex digits as an integer, mod 100:
below 30 is `dev`, else `test` (about 30/70). It is computed at generation from the candidate ID
alone and never from labels. It lives only in `sealed/strata.jsonl` (per item) and as counts in
`sealed/queue-manifest.json`; no row and no template carries it (O21 Q2). ER-E2 recomputes it from
the candidate ID and checks it against `sealed/strata.jsonl`. At 360 items about 250 are `test`
(the real t360 queue has 249; the t300 queue had 209);
the parent order needs at least 200 non-UNSURE test labels for metrics, and ER-E2 reports
per-stratum sample figures and design-weighted estimates by sampling cell (§16.4), never raw
pooled ones as a population figure (O21 Q4, H19 Q1).

### 15.4 Blinding and evidence

A row (`queue.jsonl` object, one `queue.csv` line) holds, in this order: `itemId`, `queueVersion`,
`kind`, `candidateKind`, and per side (`left`, `right`): `entityId`, `entityType` (`mention`,
`work`, `person-record`), `source`, `sourceRecordIds`, `namesAsWritten`, `urls`
(`https://dblp.org/rec/<key>`, `https://doi.org/<doi>` with the DOI percent-encoded,
`https://openalex.org/<W|A id>`, `https://orcid.org/<iD>`, `https://arxiv.org/abs/<id>`), `title`,
`year`, `venue`, `coauthors`, `affiliations`, `identifiers` (`<namespace>:<value>`),
`mentionWork` (`sw1:`), `mentionPosition` (1-based) and `mentionTeamSize` (the authorship's
`authorCount` where present, else the team's, else the number of authors). Work sides list the
work's authors in `namesAsWritten`, with `coauthors`, `affiliations` and the mention fields empty.
The CSV header is the four scalar keys, then `left.<key>` and `right.<key>`.

**No score, outcome, path, state, confidence, rule, reason code, feature, band, stratum, split or
candidate ID** appears in a row or in the CSV header (tested by a key scan and a value scan).
`candidateId` and `candidateSourceRecordIds` were removed from the rows (review R-ER-E1-2
MINOR-A, O22 Q1): with the published formulas, the candidate ID lets anyone recompute the split
and the sampling hash. They go only to `sealed/strata.jsonl`. **Residual risk:** each side's
`entityId` stays visible, and the `mc1:` formula over the two sides is public in core, so a
determined labeler could still recompute the candidate ID and from it the split. The protocol
forbids this (`LABELING.md` §4); it is not technically prevented.

**Privacy (H22 P3, H8).** Queue files hold personal data: real names as written, affiliations,
coauthors, and ORCID iDs (`https://orcid.org/` URLs and `orcid:` identifiers) asserted in public
OpenAlex and Crossref metadata. Every generated queue file (`labeler/` and `sealed/`) therefore
lives **outside Git**, in a private directory the human chooses (written here as
`<private queue root>`, one subdirectory per queue). The repository
records only their sha256 values (§15.8) and the non-sensitive documentation (this file,
`LABELING.md`); no queue file is committed, and `gold-set/queue/` in the module holds only
`LABELING.md`. The 300-item ER-F2 queue was first written inside the module (untracked, never
committed; R-ER-F2 F-1) and was moved out unchanged in ER-F3. Only `labeler/` is handed out
(§15.5).

### 15.5 Outputs

Into one output directory (refusals in §15.6), in two subdirectories (O21 Q1):

- `labeler/`, the only files the labeler receives: `queue.jsonl` (one JSON object per line),
  `queue.csv` (UTF-8 without BOM, every field quoted, CRLF, arrays joined with ` | `; a cell that
  starts with `=`, `+`, `-`, `@`, a tab or a CR gets a leading `'`, review R-ER-E1 MINOR-2;
  `queue.jsonl` keeps the value unchanged) and `labels-template.csv` (`itemId, label,
  labelerInitials, labelDate, note`; every column after `itemId` blank; no `split`).
- `sealed/`: `strata.jsonl` (per item: `itemId`, `candidateId`, `candidateSourceRecordIds`,
  `split`, `stratum` (sampling reason), `primary` (primary stratum), `band`; `primary` and `band`
  name the weighting cell, ER-E2aR2) and `queue-manifest.json` (fields: `queueVersion`, `target`,
  `devPercent`, `sampling`, `itemOrder` and `split` rules, `inputs` with `hadoopRun`,
  `resolutionRunId` and `resolvedDecisionsSha256` keyed by the part path relative to the run
  directory, `candidates`, `joined`, `minJoinRate`, `items`, `splitCounts`, `warnings`,
  per-stratum `name`, `quota`, `available` and `sampled` (descriptive), `cellDefinition`, `cells`
  with per-cell `stratum` (the primary stratum), `band`, `members`, `available` and `sampled`
  (§15.2), and `files` with
  the sha256 of every other output file). No absolute path is recorded.
- **Hand-out step (H19 Q4):** `queue-manifest.json` is not itself hashed inside `sealed/`. When
  the human hands out `labeler/`, the human computes the sha256 of `sealed/queue-manifest.json`
  and records it outside the sealed directory (for example in the phase evidence under
  `docs/agent-runs/`). No tool writes that hash into any file under `sealed/`. `EvaluateRun`
  requires it as `--queue-manifest-sha256` (§16.5).

The files are written into a temporary directory `.<output name>.tmp-*` beside the output, and
moved into place with one atomic rename, which replaces an empty output directory without deleting
it first. A run that is killed before the rename can leave that temporary directory, which may
hold `labeler/` and `sealed/` files; nothing deletes it automatically. The human removes it (it
contains no label) before handing out a queue.

### 15.6 Runner `scholarchain.er.review.QueueRun`

`--curated-root <dir> --hadoop-run <run> --resolution-run <run dir> --output <dir>`. Exit codes:

- **0:** the queue was written.
- **1:** an input could not be read or does not fit: curated index errors; a resolution run without
  a readable `run-manifest.json`, whose `parentRunIds` lack `--hadoop-run`, without
  `resolved-decisions/_SUCCESS`, with a named part file missing or no part file at all, or with an
  unreadable decision line; two decisions for one candidate; zero candidates; decisions present
  but none joined; a join rate below 0.9 (§15.1); or a write failure (the temporary directory is
  removed).
- **2:** usage (a missing, unknown or repeated flag).
- **3:** the output is refused, before any input is read (R-ER-E1-3 NIT 1: the existing-output
  check now runs in `QueueRun.checkOutput`, before the curated index and the run are read): the
  raw path, its absolute normalized form or its real path is not printable ASCII (NIT 3); the raw
  path, the absolute normalized path, or the real path (the
  nearest existing ancestor with symbolic links resolved, joined with the rest) has a `labels`
  segment in any letter case; the real path cannot be resolved; or the output exists and is not an
  empty directory. The check creates nothing, and every write uses the checked, normalized path.

### 15.7 Protocol summary (`LABELING.md`)

**The protocol is final: rules A1–A11 were approved by the human (H24, 2026-11-19).** Outcomes
MATCH, NON_MATCH, UNSURE (A1), defined for researcher identity (same natural person as author)
and work identity; an UNSURE without a note refuses the label set (A2). Preprint versus published
version (A5): same work when the author team and contribution are the same, different work when
the published paper is substantially different (extended journal versions are NON_MATCH);
otherwise UNSURE; no `preprint-rule-proposed` note is required. Different ORCID iDs are not
conclusive (duplicate ORCID records exist; A3), and a DBLP homonym suffix alone does not decide a
label (it is DBLP's own disambiguation; A4). The labeler receives and opens only `labeler/`, never
`sealed/` (A9). Before labeling, the human records the sha256 of the queue's
`sealed/queue-manifest.json` in the gate record (A8, H19 Q4). The label manifest format
`{"files": {"<name>.csv": "<sha256>"}}` is final (A7). The evaluation report states the threats to
validity (A10: a single labeler, blinding by protocol only, a labeler who has read reports
describing the strata) and the work-cell limitation (A11: 1 to 5 items per work cell, so work
per-path intervals are very wide). Allowed evidence: the item and the linked public pages,
never `sealed/` files, pipeline outputs, scores or strata. Record item ID, label, initials, date
and an optional note (required for UNSURE); there is no `split` column. Labels go only into
`gold-set/labels/`, written by the human only. UNSURE is excluded from the metrics and counted;
the split is recomputed from the candidate ID; estimates are per stratum or design-weighted by
sampling cell under stated assumptions (§16.4);
fewer than 200 test items gives a warning.

### 15.8 Real queue sha256 (ER-F3 current, ER-F2 superseded; not labeled; files not in Git)

**The queue files are not in Git** (§15.4, H22 P3). They live in the private directory
`<private queue root>` that the human chooses; only the hashes below are recorded here.

Run provenance (both queues): `QueueRun` (§15.6) over HP5 run A (curated root `p5-real-run-a`,
Hadoop run `run1:5a1e3c00-0000-4000-8000-000000000005`; match-candidates part sha256 values in
`ER-F2-report-and-verification.md`) and resolution run h1
`run1:5a1e3c00-0000-4000-8000-0000000000e1` (`decidedAt` `2026-11-16T00:00:00Z`, policy `er-v1`,
no adjudication settings; `resolved-decisions/part-00000.jsonl.gz` sha256
`f41af6f325e3588302a46a393b640e3b45996dbb072ef15c84ec459fa201d092`). 58 578 candidates, all
joined; queue version `er-review-queue-v1`; no warnings; no NOT EVALUABLE item.

**Current: `hp5-run-a-t360` (ER-F3, target 360).** 360 items: 249 test, 111 dev; 223 researcher,
137 work; 124 `fill` (75 + 49 shortfall). Every t300 item is present with the same item ID, split,
sampling reason, primary stratum, band and evidence row; the 60 added items are all `fill` (40
test, 20 dev; 48 `work|probabilistic-rejected`, 10 `hard:same-name-cross-source`, 2
`hard:surname-initial-different-given`).

- `labeler/queue.jsonl`: `302fca2ac0928dd29b86ced2b54c05478450965b65b78b27d07309c7c8be31c5`
- `labeler/queue.csv`: `e90883312f28d1536525265f01c994cd378a58b6a57f9a8c4a41fdc2de35a1b3`
- `labeler/labels-template.csv`: `663a97bc9b24468328ffb9347fa1a62e5ce40e19ac50b1496337303e4d7aa942`
- `sealed/strata.jsonl`: `fdd38ae8ce3c75ca3517c452a07fbd540c9a9a275bb6f772c32ea348fcdf149f`
- `sealed/queue-manifest.json`: `751429bb960100116dbf62319cdc9daac5b483d0720382a5e309dc90a39187b9`
  (recorded here for reference; the hand-out hash of §15.5 is still recorded by the human)

**Superseded: `hp5-run-a-t300` (ER-F2, target 300), kept for traceability.** 300 items: 209 test,
91 dev; 211 researcher, 89 work. Generated in ER-F2 inside the module (untracked), moved unchanged
to the private directory in ER-F3; the hashes were re-verified after the move.

- `labeler/queue.jsonl`: `2f9295b794743512dc6af52d1526e128855006f1647101acefce5d7d20f39302`
- `labeler/queue.csv`: `ba29b4fa3a4a2870e921e27147a1bed17adb6b0c58f180efc6852756fcc557e6`
- `labeler/labels-template.csv`: `b31c844b8fdb972ae0f17f0b191e546f8578e01eba197e9bd558a4f8b549018f`
- `sealed/strata.jsonl`: `df510adea01453bc1206f8dbdb23a4e0519b3d6433eec3b8c115d9252e217939`
- `sealed/queue-manifest.json`: `b12d7ac5bdcfdf4dce4c271146ec96aea0beda7e7f62e1c1d6660b701397e091`

## 16. ER-E2a: evaluation harness `er-eval-v1` (package `scholarchain.er.eval`)

No label exists yet. A real resolution run and real queues exist since ER-F2 and ER-F3 (run h1,
§13.6, §15.8); the only real-data evaluation so far is `EvaluateRun` with an empty labels
directory, which exits 4 (BLOCKED ON HUMAN LABELING). Every figure the tests compute comes from
SYNTHETIC labels in temporary directories and is never a result. No agent writes a label.

### 16.1 Label reader (`Labels.read`)

- Reads, read-only, every `*.csv` directly in the labels directory with the strict `Csv.parse`. It
  only lists and reads; it never creates, writes, moves or deletes there (tested byte-for-byte and
  by modification time).
- Header `itemId,label,labelerInitials,labelDate,note`; label `MATCH`, `NON_MATCH` or `UNSURE`;
  non-empty initials; a valid `YYYY-MM-DD` date; no item ID twice across files. A template row
  whose label, initials, date and note are all blank counts as `blankRows`, not as a label.
- **Approved (H24, A2):** UNSURE without a note refuses the whole label set (LABELING.md
  section 5).
- **Approved, final (H24, A7; label-manifest format):** `labels-manifest.json` written
  by the human, `{"files": {"<name>.csv": "<sha256>"}}`, freezes the labels. It is required (see
  the next item; R-ER-E2a-3 NIT-C): the set of listed files must equal the set of CSV files, and
  every hash must match; a missing manifest, any difference, or an unreadable manifest is a
  refusal (tamper detection, exit 1).
- **Required for FULL and PARTIAL (H19 Q3, H20 Q3):** every report requires a present and valid
  manifest. Without one, or with an invalid or mismatched one, `EvaluateRun` fails closed with
  exit 1 and writes nothing, with or without `--partial`. The earlier UNVERIFIED partial path is
  removed. The manifest format is approved (H24 A7).

### 16.2 Join and split

- `sealed/strata.jsonl` must match its sha256 in `queue-manifest.json`, and `queueVersion` must be
  `er-review-queue-v1`. For every item, the split and the item ID are recomputed from the candidate
  ID with `ReviewQueue.splitOf` and `itemIdOf` (NIT-10); any difference is a refusal. The strata
  `sampled` counts must equal the items per stratum, with `available >= sampled`.
- A label whose item ID is not in the sealed queue is a refusal.
- The resolution run must have the sealed `resolutionRunId` and exactly the sealed part sha256s.
- First (H19 Q4), the sha256 of `queue-manifest.json` must equal `--queue-manifest-sha256`; this
  is checked before anything else in the sealed directory is read, and the manifest is parsed from
  the same bytes. The sealed `cells` must fit `strata.jsonl` (per cell, `sampled` equals its
  items and `available >= sampled`; every item's cell listed once) and partition `candidates`.
- Decisions join items by a candidate ID cited in `provenance.sourceRecordIds`; otherwise by the
  pair, when the item has exactly two candidate source record IDs (either orientation). Two
  decisions for one candidate are a refusal. **Pair-fallback risk (resume 2):** the sealed
  manifest records no decision ID, so there is no stronger join key. A pair that names more than
  one sealed candidate is refused (`pair fallback is ambiguous`), never credited to several items.
- **ER-E2aR MINOR-3:** the pair fallback runs only for a decision that cites no `mc1:` ID at all.
  A decision that cites only unsealed `mc1:` IDs belongs to an unsampled candidate and joins
  nothing. A decision that cites more than one sealed candidate is a refusal. A cited join is
  checked against the item's pair (either orientation) when the item records exactly two source
  record IDs; a different pair is a refusal.
- **What remains undetectable (open risk for real data):** (1) a decision that cites no `mc1:`
  ID and whose pair names a different sealed candidate than the one it was decided for; (2) a
  cited join for an item whose candidate source record IDs are not exactly two, because its pair
  cannot be checked. **Checked on the first real run (ER-F3, run h1 and the t360 queue; read-only
  count over the gz outputs and `sealed/strata.jsonl`):** of 58,578 decisions in
  `resolved-decisions` (and of 58,578 in `match-decisions`), **0** cite no `mc1:` ID, so the pair
  fallback never runs and case (1) cannot occur; 360 cite a sealed candidate and 0 cite more than
  one. **0** of the 360 t360 items (and 0 of the 300 t300 items) have a number of candidate source
  record IDs other than two, so case (2) cannot occur. On this run the risk does not apply. It
  stays open for other runs (for example decisions written by a future adjudication path), where
  the counts must be repeated.
- **Generator join and harness join differ (R-ER-E2a-2 NIT-1).** The generator
  (`ReviewQueue.join`) joins a decision by the first candidate ID its provenance cites, else by the
  pair, over all candidates. The harness (`joinDecisions`, above) is stricter: it falls back to the
  pair only when no `mc1:` ID is cited, refuses multi-citation and mispaired citations, and sees
  only sealed candidates. The difference runs **both ways** (R-ER-E2a-3 NIT-A): (1) a decision
  the generator joined can be missing in the harness (a refused or unjoined decision); (2) the
  harness can join a decision the generator did not, for example a decision that cites an
  unsealed `mc1:` ID first and a sealed one second (the generator takes the first cited ID,
  `ReviewQueue.join`; the harness takes the first sealed one, `joinDecisions`). In case (1) the
  effect is an **exclusion** (the label counts under `testLabelsWithoutDecision`, and the cell's
  m_c falls) or a refusal. In case (2), when no other decision joined the item in the generator,
  the generator classified it undecided (band `none`, NOT EVALUABLE), so the harness excludes it
  (counted under `testLabelsInNotEvaluableCells`, NIT-B); when another decision did, the harness
  sees two decisions for one candidate and refuses. Either way the result is an exclusion or a
  refusal, not a mis-weighted row (reviewer's analysis, R-ER-E2a-3; no dedicated test). The
  generator join is unchanged.

### 16.3 Refusal rule

`gate`: FULL when at least 200 non-UNSURE test labels join; PARTIAL only with `--partial` and at
least one; otherwise BLOCKED. BLOCKED prints, and writes nothing:

`BLOCKED ON HUMAN LABELING: labels total=<n> dev=<n> test=<n> MATCH=<n> NON_MATCH=<n> UNSURE=<n> blankRows=<n> qualifying-test(non-UNSURE)=<n> required=200`

The gate runs before the resolution run is read, as an early refusal. **After the join (H19 Q2,
ER-E2aR MINOR-1)** the minimum is applied again, before anything is written: FULL requires at
least `Evaluation.MinTestRows` = 200 evaluated test rows (test split, non-UNSURE, with a matching
eligible decision, in an evaluable cell). Excluded labels are counted apart (NIT-B,
R-ER-E2a-3; §16.4): labels of evaluable cells without a decision under
`testLabelsWithoutDecision`, and labels of NOT EVALUABLE cells (band `none`), with or without a
decision, under `testLabelsInNotEvaluableCells`. Fewer rows give BLOCKED (exit 4, the message adds
`evaluated-test-rows=<n> required-rows=200`) or, with `--partial`, PARTIAL. The value 200 lives
in that one constant, which cites README.md:464 and README.md:1230; it is not lowered (a 168-pair
exception is unverified, H19). FULL and PARTIAL both require a verified label manifest (§16.1,
H19 Q3, H20 Q3). A PARTIAL report says PARTIAL in `evaluation.json` (`status`) and on top of `evaluation.md`, and is
not a result.

### 16.4 Estimators

Metrics use the **test split only**; dev labels, UNSURE test labels and test items without a
decision are excluded and counted (`exclusions`). **NIT-B (R-ER-E2a-3):** labeled, non-UNSURE
test items of NOT EVALUABLE cells are counted apart, in `testLabelsInNotEvaluableCells`, whether
or not the harness found a decision for them; `testLabelsWithoutDecision` counts only items of
evaluable cells. Per row: outcome (ACCEPTED, REJECTED,
UNRESOLVED, CONFLICT), label (MATCH, NON_MATCH), weight.

- Confusion matrix: 4 outcomes by 2 labels (counts).
- Precision = ACCEPTED and MATCH over ACCEPTED. Recall = ACCEPTED and MATCH over all MATCH:
  UNRESOLVED and CONFLICT are non-accepts, and are reported as `abstentions`. F1 = 2PR/(P+R).
- Coverage = (ACCEPTED + REJECTED) over all rows. Unresolved rate = UNRESOLVED over all rows.
- **Estimator (ER-E2aR2, H20 Q1 option (a)).** Each evaluated test row r lies in one weighting
  cell c = (primary stratum, band) (§15.2, sealed `cells`; the row's cell is its sealed `primary`
  and `band`, also for a fill item). Its weight is w_c = available_c / m_c, where m_c is the
  number of rows actually used in c: test split, labeled, non-UNSURE, with an eligible decision.
  For a rate, W = sum of w over the denominator rows and K = that over the numerator rows; p =
  K/W. Effective sample size (Kish) n_eff = W^2 / sum(w^2). Interval: Wilson 95% (z = 1.959964)
  at (p, n_eff). With every weight 1 this is exactly the Wilson interval at (k/n, n).
  **Justification:** within a cell the quota and fill picks together are the cell's lowest
  sampling-hash prefix (§15.2), so every member had the same chance of selection under the
  hash-as-random assumption, and available_c / m_c is that cell's inverse sampling fraction among
  the rows used.
- **NOT EVALUABLE cells (H20 Q2):** a cell whose members have no eligible decision (band `none`:
  the `<kind>|undecided` cells, and any hard-case stratum's undecided members) can never produce
  a row. The report lists them in their own section (`notEvaluableCells`: `cells`, each with its
  population and sampled count; `population`; `sampled`). They are excluded from W, from every
  weighted figure and from `coveredPopulation`, and are never counted as covered or uncovered.
- **Uncovered cells:** an evaluable cell with available_c > 0 and m_c = 0 has no row to represent
  it. The report lists every such cell with its population (`uncoveredCells`: `cells`,
  `population`, `coveredPopulation`). `coveredPopulation` counts only covered, evaluable cells
  (MINOR-1). **The weighted figures exclude uncovered and NOT EVALUABLE cells**: they describe the
  covered, evaluable population only. No cell is dropped silently.
- **What the weighted figures are:** a design-weighted estimate under the stated assumptions,
  **not an unbiased population estimate**. Assumptions (**PROPOSED, PENDING HUMAN DECISION**):
  (1) labels, and test-split membership, are missing at random within each cell; (2) the
  sampling-hash order stands in for random selection; (3) Kish n_eff with Wilson is an
  approximation, so **intervals are approximate**; (4) uncovered and NOT EVALUABLE cells are
  excluded. The JSON `notes.weighted` (`Evaluation.WeightedNote`) states the same.
- **Known-population check (H20 Q1).** `KnownPopulationSuite` (SYNTHETIC) builds a population
  with the real generator (dense and sparse bands, undecided candidates), gives every cell a
  constant SYNTHETIC match rate that differs across cells, and checks that the weighted precision
  and recall equal the population values over the covered, evaluable cells, while the unweighted
  pooled values differ.
- Every group is reported twice: `sample` (every weight 1; raw sample figures, **not a population
  estimate**) and `weighted`. In a `weighted` block the confusion counts and `abstentions` stay
  unweighted row counts (`countsNote`, NIT 1). Groups: pooled, per stratum (sample), per kind
  (researcher, work), per path (exact-id, deterministic-bibliographic, probabilistic,
  llm-adjudicated, unknown) and per kind and path. Kind comes from the stratum prefix (or `sw1:`
  on both sides); path from `rulesFired`, in the order llm-adjudicated, exact-id,
  deterministic-bibliographic, probabilistic (`path:probabilistic`). **MINOR-4:** a decision with
  none of these rules is reported under `unknown` (rule R1 is violated), never as probabilistic.

### 16.5 Runner `scholarchain.er.eval.EvaluateRun`

`--sealed <dir> --queue-manifest-sha256 <64 lowercase hex> --labels <dir> --resolution-run <dir>
--output <dir> [--partial]`. `--queue-manifest-sha256` is the hash the human recorded at
hand-out (§15.5, H19 Q4). Writes `evaluation.json` and `evaluation.md` through a temporary
directory beside the output and one atomic rename. Exit codes:

- **0:** FULL report written (at least 200 evaluated test rows after the join, and a verified
  label manifest).
- **1:** an input refusal: a `queue-manifest.json` whose sha256 differs from
  `--queue-manifest-sha256` (checked first); the sealed queue, labels, label manifest, join or
  run; no valid label manifest, with or without `--partial` (H19 Q3, H20 Q3); or a write
  failure.
- **2:** usage (missing, unknown or repeated flag; `--queue-manifest-sha256` not 64 lowercase
  hex).
- **3:** output refused, before any input is read: `QueueRun.checkOutput` (section 15.6), or the
  output lies inside the labels directory (by absolute or real path), whatever its name.
- **4:** BLOCKED ON HUMAN LABELING, before the join (labels) or after it (evaluated rows);
  nothing is written.
- **5:** PARTIAL report written (`--partial` only).

### 16.6 Leakage-guard method

`LeakageGuardSuite`, two scans, each with a positive control so that it cannot pass vacuously:

1. Source scan: every main source outside `scholarchain/er/eval/` (scoring, cluster, decision,
   adjudication, resolve, review and the rest) must not contain `scholarchain.er.eval`, `er.eval.`,
   `scholarchain/er/eval`, `gold-set/labels`, `labels-manifest`, `LabelSet`, `Labels.read`,
   `EvaluateRun` or `Evaluation.`.
2. Compiled scan: every main `.class` file outside `scholarchain/er/eval/` (from the class
   directory or the jar) must not contain the bytes `scholarchain/er/eval`. A JVM class that
   references any eval class or member has that internal name in its constant pool, so this
   catches used references the source scan would miss (for example a relative `import eval.*`
   inside package `scholarchain.er`). TASTy
   files are not scanned, because they store names in parts; the `.class` scan covers the same
   references.

Labels therefore exist only on the evaluation path. The scan is a test, so it runs in every
`sbt check`.

These scans cover parent deliverable 4 bullets 1-3. Bullet 4 (policy rationale; any tuning only
on the dev split, and only with a new policy version) is procedural, not scanned: no threshold or
policy value is changed by the harness, and any future tuning must name the dev split and a new
policy version in its work order (NIT 5, R-ER-E2a).

### 16.7 ER-E2b: threshold sensitivity (`thresholdSensitivity`, `Analyses.sensitivity`)

- **Dev split only.** Dev rows are built by `Evaluation.rowsFor(..., "dev")` with the same
  exclusions and the same cell weighting (w_c = available_c / m_c, m_c over dev rows only), and
  feed only this section. Test rows never enter it; `AnalysesSuite` (SYNTHETIC) changes a
  test-split label and checks that the section is unchanged (with a dev-label positive control).
- **Grid** (`Analyses.grid`): accept in {0.5, 0.6, 0.7, 0.8, 0.9, 0.95, 0.99} by reject in
  {0.05, 0.1, 0.2, 0.3, 0.4, 0.5}, reject <= accept, the same pair for both kinds (42 points),
  plus the frozen policy's own pair per kind when it is not on the grid. `er-v1` (0.95, 0.2 for
  both kinds) is on the grid; its point has `frozenPolicy: true`.
- **Recomputation** (`Analyses.recompute`): only `path:probabilistic` decisions are re-thresholded,
  from the stored score (`confidence`), with `ScoringPolicy.outcome` (the same boundary
  convention). An `INSUFFICIENT_EVIDENCE` decision stays UNRESOLVED. A decision carrying a cap
  reason (`SCORE_ACCEPT_CAPPED`, `SCORE_LLM_BAND_CAPPED`, the split and DOI-version caveats,
  `NAME_ONLY_EVIDENCE`, `GENERIC_OR_SHORT_WORK_EVIDENCE`) is never ACCEPTED. **Exact-ID,
  deterministic-bibliographic, conflict, LLM-adjudicated and unknown-path decisions are not
  re-thresholded**; they keep their stored outcome. **Conflict (R-ER-E2b MAJOR-1)** means any
  decision the cluster stage rewrote (`Analyses.clusterRewritten`): stored as CONFLICT, carrying
  `ClusterPolicy.ConflictRule`, or carrying an `ORIGINAL_SCORE:` reason code. `Clusters.rewrite`
  keeps the `path:probabilistic` entry of a refused edge but sets `confidence` to 1.0, so
  re-thresholding it would count it as ACCEPTED at every point. **Limit:** the pipeline drops cap
  reasons from a REJECTED decision, so a stored REJECTED that a grid point would accept may have
  been capped; such rows are counted per point (`capUnknownAccepts`) and reported as ACCEPTED.
  **Limit (R-ER-E2b question 1):** recomputed outcomes are not run through the cluster check
  again, so an accept that a grid point newly creates could have been refused by the cluster
  stage; the figures at such a point may overstate accepts.
- Per point: `metrics` (`sample` and `weighted`: precision, recall, F1, coverage, unresolved rate,
  Wilson 95% at the Kish n_eff), `changedFromStored`, `capUnknownAccepts`. Section fields:
  `devRows`, `probabilisticDevRows`, `otherPolicyVersionRows`, `frozenNotReproduced` (dev rows
  whose recomputed outcome at the frozen point differs from the stored one; expected 0), and
  `devAtStoredOutcomes` (the dev figures at the stored outcomes; equal to the frozen point when
  `frozenNotReproduced` is 0).
- With no dev row: `computed: false` and a plain reason; no figure. Report only: no policy value,
  threshold or scoring code changes. Choosing a threshold from this section would be tuning on
  the dev split and needs a new policy version (§16.6).

### 16.8 ER-E2b: error analysis (`errorAnalysis`, `Analyses.errors`)

- Test split (the reported split), frozen policy (the stored outcomes). Per kind (researcher,
  work): false positives (ACCEPTED, NON_MATCH) and false negatives (MATCH, not ACCEPTED, so
  UNRESOLVED and CONFLICT count, as in recall), in item-ID order, at most 10 each
  (`ErrorListCap`), each with item ID, stratum, path, outcome, score, reason codes, decision ID,
  policy version, candidate source record IDs and decision provenance source record IDs. `score`
  is the stored `confidence`; when an `ORIGINAL_SCORE:` code is present (a cluster-rewritten
  decision, whose stored score is 1.0), the item also has `originalScore`, the score before the
  rewrite (R-ER-E2b NIT-3).
- Each list has `total`, `listed` and `note`: `fewer than 10 available: <n>` when fewer exist,
  else `the first 10 of <n>, by item ID`. With no test row: `computed: false`.

### 16.9 ER-E2b: recall caveat (`recallCaveat`, constant text)

Every recall figure is **candidate-level**: over sampled candidates that blocking generated. The
blocking loss is reported apart, as constant text from `docs/agent-runs/phase-05/
HP5-report-and-verification.md` ("Blocking and recall bound"), not computed over Hadoop outputs:
NOT_EMITTED pairs, the upper bound on recall lost to blocking in oversize blocks, are
MENTION_MENTION 39,271 of 42,424 and WORK_WORK 62,327 of 63,356 pairs implied in oversize blocks.
Pairs never generated cannot be measured by this gold set; same-person pairs split across level-1
refine groups are a further, unmeasured loss (HP5).

### 16.10 ER-E2b: threats to validity (`threatsToValidity`, fixed section)

1. **Cohort bias:** all 18 oversize mention blocks are East Asian surname-plus-initial keys (HP5;
   R-DS1 F2).
2. **A single labeler:** no inter-annotator agreement; labeler error is not estimated.
3. **DBLP-suffix circularity:** a label that copies DBLP's homonym suffix grades the pipeline
   against DBLP, not the evidence (LABELING.md A4, approved H24).
4. **Labeler blinding (H24 A10, key `labelerBlinding`):** a single labeler; blinding is by protocol
   only; the labeler has read reports that describe the strata.
5. **Work-cell size (H24 A11, key `workCellSize`):** work cells hold 1 to 5 items, so work per-path
   intervals are very wide and indicative only.
6. **Unverified title-search hits:** the 12 OpenAlex title-search works are unverified first hits
   (DS1).
7. **LLM path (key `llmPathNotExercised`):** ran live once, bounded and targeted (H30, H31), only the
   17-item LLM band of the t360 base run, one model and prompt version; its rows are indicative only.
8. **PROPOSED estimator assumptions** (§16.4).
9. **Gold-set size:** 200 evaluated test rows are required (README.md:464, :1230); the 168-pair
   exception is unverified (H19, H20) and not applied.

ER-G4 (MINOR-3, R-ER-G3) brought the fixed constant (`Analyses.Threats`, emitted by
`Evaluation.scala` as `threatsToValidity`) in line with this list: the PROPOSED wording for the
DBLP-suffix point is gone, and A10 and A11 are keys of their own. `AnalysesSuite` pins the keys and
the A4, A10 and A11 wording.
