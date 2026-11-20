# Review R-ER-D2b (code-reviewer, read-only, offline scope), 2026-11-17

**Verdict: REQUEST-CHANGES.** 0 BLOCKER, 0 MAJOR, 3 MINOR, 9 NIT. This is an AI verdict, not human acceptance. The reviewer ran nothing and relied on the orchestrator's check (exit 0, ER 431, `37ec15df…5dafc6`).

## What holds

- **H16 Q3** (persist and verify before the write) holds by construction (`ResolveRun.scala:370-385`; `AdjudicationRun.scala:507-518`).
- **O15 P1** holds (`ResolveRun.scala:386-400`).
- **O18 P1/P3** hold.
- **No-settings path:** structurally unchanged.
- **Wiring order:** correct.
- **LLM ACCEPTs** go through the unchanged cluster check, with a realistic rewrite test.
- **Credential key names** cannot be bypassed, because the key list is fixed.
- **Manifest:** complete and deterministic.
- **NIT-1..7** resolved; **CacheSeed** is test-only.
- **Scope:** clean.

## Findings (owner: entity-resolution-engineer)

- **MINOR-1: provenance writes grow quadratically.**
  - Each `persistThenVerify` reads, re-hashes and rewrites the whole store, and leaves the superseded entries file on disk.
  - The reviewer's estimate, not measured, at the 5,288 band: about 14 GB of leftover files and about 28 million re-hashes.
  - Fix: persist all entries in one `update`, verify each one, then issue the permits.
- **MINOR-2: a settings error can echo a secret.**
  - The "key" is any text before `=`, and the unknown-key and credential-like-key errors print it. A pasted base64 secret ending in `=` is printed to stderr (`AdjudicationSettings.scala:85-101`).
  - Fix: key names must match `[a-z][a-z0-9-]*`; any other line is reported by line number only.
- **MINOR-3: leftover provenance entries, and untested failure paths.**
  - Entries persisted before a later failure (a later item, verify, the cluster stage, DP-5) stay in the store and cannot be told apart.
  - Two cases are untested: a verify failure after a successful persist, and a failure on item k after items 1 to k-1 were persisted.

### NIT

1. The writer does not take the `WritePermit` type, and there is no final check that every `path:llm-adjudicated` decision has a permit.
2. The adjudicator kind is self-declared and the trait is open. The command line cannot reach this.
3. The cache manifest hash is taken before replay, and replay reads without the lock.
4. Directory checks are lexical only: no nesting or overlap checks.
5. `notSendable` is always 0.
6. Two stale `provenance-v1` references.
7. `CodeVersion` is still `er-c2`, and the cache-key encoding version is not in `policyVersions`.
8. Untested: the token-mismatch lock release, and the unreachable duplicate and unknown md1 branches.
9. The `max-calls` error lacks the version prefix, and `verify` loads the default template.

## Policy questions for the human

Interim answers are in O19.

- **Q1:** are the stores acceptable as manifest `parameters` rather than core `RunInput`s? The reviewer judges this an acceptable, documented deviation.
- **Q2:** should `persist` accept an entry identical to one already stored (an idempotent rerun)?
- **Q3:** should provenance entries record the run ID and whether they were published?
