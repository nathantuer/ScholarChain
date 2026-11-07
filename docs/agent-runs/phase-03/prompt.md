# Phase 3 work order (verbatim, as given by the human on 2026-11-05)

# ScholarChain — Phase 3 Execution

You are the ScholarChain orchestrator operating inside `/Users/nathan.t/ScholarChain`.

We have completed Phase 2. The accepted implementation commit is `d1a7b54`, the acceptance-documentation commit is `7207c1e`, and both have been pushed to `origin/main`. The working tree was clean and synchronized after pushing.

**Objective: Complete Phase 3 tonight, as far as the existing permissions, evidence, and human acceptance gates permit.** Work autonomously through routine implementation, testing, repairs, and independent review. Do not stop after producing a plan. Implement the phase.

## 1. Read the authoritative instructions first

Read the actual repository files before taking action:

- `CLAUDE.md`
- `docs/agents.md`
- `README.md`, especially the complete Phase 3 section, required stable-ID principles, contracts, dataset requirements, and execution workflow
- `.claude/settings.json`
- Relevant `.claude/agents/` definitions
- `build.sbt` and `project/`
- Phase 2 acceptance and verification records

The README and ratified constitutional files are authoritative. This prompt does not override them.

If any instruction below conflicts with those files, follow the higher-priority existing rule, document the conflict, and continue with compliant work.

Confirm the starting Git branch, HEAD, and working-tree status using permitted read-only commands.

## 2. Maintain strict safety and ownership boundaries

- Never stage, commit, push, reset, clean, discard, or rewrite Git history.
- Do not use `--dangerously-skip-permissions`.
- Do not weaken hooks, change permissions, or bypass guards.
- Do not modify constitutional files without a separate human-ratification process.
- Do not access paid cloud resources, provision infrastructure, or make expensive API calls.
- Do not download a full scholarly corpus.
- Do not invent dataset licenses, snapshots, checksums, source identifiers, or research results.
- Do not fabricate test outcomes or claim that a command ran when it did not.
- Do not allow implementation agents to approve their own work.
- Keep all changes within approved ownership boundaries.

If a guard blocks a command, document the block and use only an authorized alternative. Do not disguise or split commands to evade security controls.

## 3. Establish Phase 3 evidence records

Create `docs/agent-runs/phase-03/` and maintain the records required by the existing project workflow.

At minimum, preserve:

- `prompt.md`
- Delegated work orders
- Agent reports
- Verification evidence
- Independent review reports
- Repair records where needed
- `human-gate.md`
- Final phase summary

Maintain a concise progress ledger so that work can resume after context compaction or session interruption.

Do not claim Phase 3 is accepted before the human explicitly accepts it.

## 4. Delegate two independent workstreams

Use the actual specialized agents:

**A. dataset-engineer**

Own the dataset manifest, bounded dataset scripts, representative samples, and schema documentation within the approved dataset ownership boundary.

**B. domain-engineer**

Own the Scala domain contracts, stable identifiers, validation, configuration, serialization, and applicable contract tests within the approved domain ownership boundary.

Dispatch separate, detailed work orders. Parallel execution is encouraged only where the existing agent system permits it and file ownership does not overlap.

Agree on a minimal shared contract interface before dependent implementation. Do not let either agent silently modify the other's files.

## 5. Dataset-engineer requirements

Implement the complete Phase 3 dataset work order from the README.

Create:

- `datasets/dataset-manifest.yaml`
- Appropriate scripts under `datasets/scripts/`
- Small representative samples under `datasets/samples/`
- Schema notes under `datasets/schemas/`

For DBLP and each actually selected enrichment dataset, document:

- Source and authoritative URL
- License and permitted usage
- Snapshot/version/date
- Format and size estimate
- Intended S3 prefix conventions
- Checksums, where genuinely available
- Reproducible bounded-subset selection
- Schema and linkage keys
- Update method
- Known limitations
- Privacy considerations
- Validation commands

Do not invent metadata. Distinguish verified facts, pending verification, and planned configuration. If a license or snapshot cannot be verified, record it as unresolved rather than guessing.

Dataset scripts must:

- Be idempotent
- Have explicit size or record limits
- Avoid full-corpus downloads by default
- Never silently access large external datasets
- Validate their inputs
- Produce deterministic bounded samples where possible
- Handle missing or malformed records clearly
- Include useful help or usage instructions

Samples must be legally distributable and small enough for Git. Synthetic examples must be clearly labeled synthetic.

Run actual validation commands and report their results.

## 6. Domain-engineer requirements

Implement the complete Phase 3 domain work order from the README.

Create immutable Scala domain records for:

- WorkRecord
- AuthorMention
- CanonicalResearcher
- AuthorshipRecord
- PublicationTeam
- CoauthorPairCandidate
- CoauthorEdge
- ResearcherMetrics
- Venue
- Institution
- Topic
- Provenance
- MatchDecision
- GraphNode
- GraphEdge
- EvidenceItem
- EvidenceBundle
- QueryPlan
- AnswerClaim
- AnswerResponse

Implement the required enums for source type, match outcome, evidence type, collaboration metric, query operation, and verification status.

Follow the README's stable-ID principles exactly:

- Work IDs use a namespace and authoritative source ID where available.
- Researcher IDs use validated canonical external identifiers or versioned ScholarChain identities.
- Coauthor-edge IDs depend on canonical ordered researcher IDs, graph window, and policy version.
- Chunk/profile IDs incorporate entity, source version, document type, ordinal where needed, and text hash.
- Graph-edge IDs incorporate edge type, canonical endpoints, policy version, and source evidence.
- Run IDs are timestamp-independent unique identifiers recorded in immutable run manifests.

Document exact formulas, encodings, normalization rules, versioning, collision assumptions, and determinism guarantees.

Define undirected coauthor-pair canonicalization once and test it thoroughly.

Implement validation rejecting:

- Missing provenance
- Invalid confidence ranges
- Unsupported schema versions
- Malformed stable IDs
- Invalid undirected pair ordering
- Start year greater than end year

Add sensible additional validation for required fields, invalid identifiers, and inconsistent records, without silently changing the README's contract.

## 7. Configuration and serialization

Implement a versioned configuration loader using the configuration format and libraries compatible with the existing build.

Support documented environment-variable overrides with explicit precedence.

Do not hardcode deployment-specific:

- Bucket names
- Endpoints
- Thresholds
- Model IDs
- AWS account IDs
- Graph windows
- Bridge-algorithm parameters

Include safe local defaults only where justified, clear validation errors, and no embedded secrets.

Use the existing JSON library and build dependencies unless a change is genuinely necessary and authorized.

Freeze representative versioned JSON wire examples in contract tests. Ensure producers and consumers can depend on stable field names, nullability rules, and serialization behavior.

## 8. Testing requirements

Implement meaningful automated tests, not placeholders.

Cover at minimum:

- Domain record validation
- Provenance requirements
- Stable-ID determinism
- Stable-ID versioning
- Pair canonicalization and reversed input order
- Self-pair and duplicate-pair behavior where applicable
- Invalid year windows
- Confidence boundaries
- Unsupported schema versions
- JSON serialization and deserialization
- Frozen JSON contract examples
- Configuration defaults and precedence
- Invalid configuration
- Dataset-manifest validation
- Bounded sample-generation behavior
- Idempotency and malformed-input handling

Use the repository's existing testing conventions.

Run the required project checks, including `sbt -batch check`, after implementation and after repairs.

Under `docs/agents.md` §8.2, the orchestrator must independently run and verify `sbt -batch check` for completed delegated tasks, rather than relying solely on agent-reported success.

Record exact test counts, failures, skipped tests, command exit codes, and relevant logs. If tests fail, investigate and repair them before requesting acceptance.

Do not confuse successful compilation with successful execution of substantive tests.

## 9. Integration and independent review

After both agents finish:

1. Check ownership boundaries and changed-file inventories.
2. Verify schema and dataset samples agree.
3. Verify every required record has provenance.
4. Run all required tests independently.
5. Validate the manifest and bounded scripts.
6. Check stable-ID and JSON compatibility.
7. Request an independent code-reviewer assessment.

The reviewer must not modify production code.

Require the reviewer to inspect correctness, missing tests, provenance, deterministic IDs, schema compatibility, dataset metadata, privacy and licensing, script safety, and Phase 3 acceptance criteria.

Route actionable findings to the correct implementation owner. Re-run checks and request independent re-review after repairs.

Do not treat an APPROVE verdict as proof that unexecuted tests passed.

## 10. Efficiency and time management

We want to finish Phase 3 tonight.

- Begin implementation promptly after reading the instructions.
- Run independent agents in parallel where permitted.
- Avoid repeated status-only messages.
- Avoid unnecessary rewrites of working code.
- Batch related read-only inspections and test commands where safe.
- Preserve concise evidence instead of enormous redundant transcripts.
- Keep changes tightly scoped to Phase 3.
- Do not begin Phase 4.
- Do not sacrifice correctness or safety to meet the time goal.

Continue autonomously through implementation, integration, testing, and reviewer-directed repairs. Stop only for an actual human decision, authorization requirement, or blocker that cannot be resolved within existing permissions.

## 11. Final deliverables and human gate

At the end, provide:

1. Exact files created and modified.
2. Dataset sources and unresolved metadata.
3. Domain records and schema versions.
4. Stable-ID formulas.
5. Pair canonicalization rule.
6. Configuration precedence.
7. Representative serialized JSON contracts.
8. Dataset validation and bounded-script evidence.
9. Test commands and actual results.
10. Independent review verdict and remaining findings.
11. Known risks and unresolved questions.
12. Explicit human acceptance checklist.

Leave all changes uncommitted and unpushed.

If every gate passes, report **READY FOR HUMAN PHASE 3 ACCEPTANCE**, not "accepted."

Start now by reading the authoritative repository files, then dispatch the dataset-engineer and domain-engineer with complete work orders. Continue executing until the human gate or a genuine blocker is reached.
