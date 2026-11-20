# Phase 5 decision packages (pending human decision)

Each package stops only its own workstream. Implementation continues where it does not depend on the package. None of these is decided. The orchestrator recommends; the human decides.

## DP-1: core configuration contract for entity resolution (domain-engineer; contract sign-off)

**Today** (`CONTRACTS.md` §8, `ScholarChainConfig.scala:52-60, 136-138, 348`):
- Three required keys: `accept-threshold`, `review-threshold` (≤ accept) and `policy-version`.
- There is no LLM band, adjudication model ID, Region, prompt version, budget or per-kind threshold.
- The README example (L2658-2664) has `acceptThreshold`, `rejectThreshold`, `llmBandMin` and `llmBandMax`, and a `models` block with no adjudication model.

**Proposal:** a new `CONTRACTS.md` §8.2 "Entity-resolution configuration (`EntityResolutionConfigLoader`)", following the §8.1 Hadoop precedent.
- **Required keys, no defaults:**
  - `scholarchain.entity-resolution.policy-version`
  - per kind (`researcher`, `work`): `accept-threshold`, `reject-threshold`, `llm-band-min`, `llm-band-max`, with the invariant `reject ≤ band-min ≤ band-max ≤ accept`
  - `adjudication.enabled`
  - `adjudication.model-id`
  - `adjudication.region`
  - `adjudication.prompt-version`
  - `adjudication.max-calls-per-run`
  - `adjudication.max-input-tokens-per-run`
  - `adjudication.max-output-tokens-per-run`
  - `adjudication.max-concurrency`
- **The existing `review-threshold`:** kept for compatibility and documented as an alias of the *lowest* `reject-threshold`, or deprecated. The human chooses.
- **No secrets:** only the credential *source* (a profile name or the default chain), never a key.

**Boundary convention (orchestrator proposal, needs confirmation):**
- score ≥ accept → ACCEPTED;
- score < reject → REJECTED;
- band-min ≤ score < band-max → eligible for the LLM;
- all other scores → UNRESOLVED with no LLM call.

This resolves the README's 0.93 overlap: a score of exactly 0.93 is accepted, not sent to the LLM.

**Interim (O3):** entity resolution keeps these values in its versioned policy definition and in its own settings file. Adopting DP-1 later means the policy reads from the core loader instead; the values do not change.

**Ask:** approve DP-1 for a domain-engineer work order, choose the `review-threshold` option, and confirm the boundary convention.

## DP-2: gold-label shell-write guard gap (factory-engineer; constitutional, needs ratification and a restart)

**Gap:**
- `guard-dangerous.sh:743-745` blocks Write, Edit, MultiEdit and NotebookEdit on `gold-set/labels/` for every identity.
- The Bash section protects constitutional files (`:644-650`) and the test marker, but has no rule for gold-label paths.
- An agent's Bash redirect or `cp` into a labels directory is therefore not blocked by the guard. Settings would still prompt for an unlisted Bash command.

**Proposal:**
- factory-engineer adds a Bash heuristic for non-human identities. It blocks a command that names a `gold-set/labels` path together with a write operator or writer (`>`, `>>`, `tee`, `cp`, `mv`, `rm`, `sed -i`, `touch`, `ln`, `install`, `truncate`, `dd`) and with glob forms that could match the path.
- It adds guard self-test cases: blocked forms and allowed read-only forms (`cat`, `wc`, `shasum`).
- It updates the `docs/agents.md` residual-risk note.
- It is reviewed by code-reviewer. **The human ratifies and restarts the session.**
- Per the Phase 1 observation, the running client may enforce the change before ratification.

**Interim mitigation:**
- No agent work order names a labels path for writing.
- After the human labels, the orchestrator records a sha256 manifest of the label files, and the evaluation checks it.

**Ask:** approve a factory-engineer work order for DP-2. Its result needs your ratification and a session restart; the restart ends this orchestrator session's context.

## DP-3: Bedrock dependency and live-test proposal (build-engineer plus dependency approval; billable AWS action)

**State:**
- There is no AWS or Anthropic SDK in `project/Versions.scala`.
- Test runs blank `AWS_BEARER_TOKEN_BEDROCK` and the other credentials (`build.sbt:101-118`).
- `RequiresAws` tests have no run path; adding one needs a human-approved work order (`build.sbt:84-87`).
- entity-resolution-engineer is L1 ("no cloud").

**Dependency choice:**
- **(a) The Anthropic Java SDK with its Bedrock backend.**
  - It is the SDK that Anthropic's guidance recommends.
  - Caveat from the SDK guidance: current SDK releases send API version `2026-10-21`, which Bedrock accepts only for Claude 4.7 and later. **Claude Haiku 4.5 is earlier**, so the SDK would have to be pinned below that release.
- **(b) AWS SDK for Java v2 `bedrockruntime` (Converse or InvokeModel).**
  - No Anthropic SDK version constraint.
  - The request and response JSON are written by hand.

The orchestrator leans to (a) pinned, or to (b) if the pin is impractical. A build-engineer work order would compare the two; the human approves the entry. Either way, the Bedrock client is a thin implementation of entity resolution's `Adjudicator` interface. Everything else uses the fake and replay implementations, which ER-D builds now with no dependency.

**Live-test proposal (needs explicit approval of action and budget):**
- **Model:** Claude Haiku 4.5 on Amazon Bedrock. The playground worked in `us-east-2`; programmatic access is unverified.
  - The exact Bedrock model ID or inference-profile ID must be read from the Bedrock console (model catalog, Claude Haiku 4.5) and recorded in the settings file.
  - Whether `us-east-2` needs a cross-Region `us.` inference profile is **unverified**.
  - The model ID is configuration and is never hard-coded.
- **Region:** `us-east-2`, from configuration.
- **Execution owner:**
  - The human runs one prepared command from their own terminal, with their AWS profile.
  - Alternatively, an experiment-engineer run under a recorded approval (L2).
  - entity-resolution-engineer does not run it (L1).
- **Scope:**
  - Step 1: 3 smoke calls on synthetic inputs.
  - Step 2: the real LLM band only, capped at **≤ 300 calls**, **≤ 600,000 input tokens** and **≤ 120,000 output tokens**, enforced in code by the budget guard.
  - Concurrency 2.
- **Estimated cost:**
  - At Anthropic first-party Haiku 4.5 rates ($1 / $5 per MTok): ≤ $0.60 input + ≤ $0.60 output ≈ **≤ $1.20** at the caps.
  - Amazon Bedrock pricing is set by AWS and must be checked on the Bedrock pricing page before approval. It is expected to be the same order of magnitude.
- **Verification:**
  - Every response passes the strict schema validator; invalid responses are counted.
  - The cache is written before use.
  - A second run replays from the cache with zero live calls.
  - Token totals are taken from the response usage fields.
  - The run manifest records model ID, Region, prompt version, policy version, call count, tokens and estimated cost.
  - Raw responses are kept under the run directory, and only cache entries are committed (subject to review).
- **Also needed from the human:** Bedrock model access is enabled for the account. Credentials stay on the human's side; no agent reads them.

**Ask:**
1. Approve a build-engineer work order for the SDK entry (option a or b).
2. Separately and later, approve the live run, its budget and the execution owner.

## DP-4: core layout contract for entity-resolution outputs read by Phase 6 (domain-engineer; contract sign-off)

**Today:** `CuratedLayout.RecordTypes.All` has no `match-decisions`, `canonical-researchers`, `resolved-works` or `authorships` (`CuratedLayout.scala:87-104`). `CLAUDE.md` requires stages to exchange data through files described by core contracts.

**Proposal:**
- Add curated record types and partitioning for:
  - `match-decisions` (`MatchDecision` v1);
  - `canonical-researchers` (`CanonicalResearcher` v1);
  - `authorships` (`AuthorshipRecord` v1);
  - a resolved-work mapping, if domain-engineer finds a v1 record that fits.
- If none fits, a new record needs sign-off. H2 says do not add one merely for convenience. The orchestrator recommends deciding this after ER-C shows what is needed.
- Until then, outputs go to the entity-resolution-owned run directory (O5), and Phase 6 waits.

**Ask:** none yet. This package will be completed after ER-C, with concrete evidence.
