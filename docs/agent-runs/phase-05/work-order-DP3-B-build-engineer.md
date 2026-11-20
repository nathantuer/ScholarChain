# Work order DP3-B: build-engineer, Bedrock client dependency entry (DP-3, offline only)

**Authority.**
- **H23** approves, in principle, the targeted LLM evaluation (L1) and the preparation of the DP-3 implementation with offline tests.
- **No AWS calls. No paid service is enabled.**
- Resolving the library from Maven Central is a dependency download. The orchestrator reads H23's "prepare the DP-3 implementation" as covering this one dependency entry; the human may override.

Owner: build-engineer, the only editing agent running.

## Decision basis (orchestrator, from the Claude API reference)

- **Option (a): the official Anthropic Java SDK** (`com.anthropic:anthropic-java`) with its Amazon Bedrock backend. Scala uses the Java SDK. Do not hand-build requests with the AWS SDK; the official SDK exists.
- **Version constraint.** Anthropic Java SDK releases **3.0.0 and later** send API version `2026-10-21`. Amazon Bedrock accepts that version only for Claude 4.7 and later models. The model the human tested is **Claude Haiku 4.5**, so pin the SDK, and any separate Bedrock artifact (`anthropic-java-bedrock`), to the **newest release below 3.0.0**. Record the reason beside the pin.
  - This also works for newer models, so the model stays configuration-only.
- **Backend class.** Prefer the Mantle backend (`com.anthropic.bedrock.backends.BedrockMantleBackend`) if the pinned release provides it; otherwise use the legacy `BedrockBackend`. Determine this by inspecting the resolved jar (`jar tf`), not by guessing. Report which one exists and its exact package.

## Items

1. Add the dependency to the single version ledger (`project/Versions.scala`), with exact versions, and wire it **only into the `entityResolution` module**.
   - Batch modules must not depend on runtime modules. This is an external library, so the module graph stays acyclic and unchanged in shape.
   - Add only what the Bedrock backend needs. Report every transitive artifact that is new to the build: names, versions and licenses where known.
2. Keep the AWS isolation of tests intact (`build.sbt:84-118`, credentials blanked in forked tests). **No test may reach the network.**
3. Update `verifyBuildPolicy` and any pin checks that enumerate dependencies (it reports "13 pinned dependencies").
4. **Validation.** Run `sbt -batch "entityResolution/compile" "entityResolution/test"` once, logging to `<scratchpad>/dp3b-test.log`. Do NOT run the full check.

## Rules

- **No AWS calls, no credentials, no network apart from Maven dependency resolution, no paid services.**
- **Writes:** only `build.sbt`, `project/*`, with the Edit or Write tools.
- **Budget: 30 minutes, hard.** Run `date` at the start and the end.
- **Guard blocks:** report them verbatim and never retry.
- **Off limits:** staging or committing; changes to `.claude/**`; `pkill`; `timeout`.
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 contract, plus:
- the exact coordinates and versions;
- the backend class found, and its package;
- the new transitive artifacts;
- the `verifyBuildPolicy` change;
- the test result line.
