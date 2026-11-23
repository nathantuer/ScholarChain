# Common rules for the Phase 7 storage work orders

Every Phase 7 work order includes these rules.

## Sources

- README.md :1350-1433 (Phase 7 work order and gate), :640-668 (research graph model), :2295-2327
  (S3 Vectors design), :2328-2349 (optional OpenSearch), :1434 onward (Phase 8, out of scope).
- `docs/agent-runs/phase-07/decision-register.md` (B-25 budget, P7-0 authorization, O1-O7).
- `modules/spark/SPARK.md` §8k (export: Neptune CSV, load manifests) and §8l (Phase 7 notes:
  `s3a://` to `s3://`, AuthorMention and `RESOLVES_TO`, vector metadata size).
- `modules/core`: `model/Records.scala` (`GraphNode`, `GraphEdge`, `CoauthorEdge`,
  `EvidenceBundle`, `RunManifest`), `model/GraphRecords.scala` (`ResearcherMetricsV2`,
  `SemanticSummary`, `LoadManifest`, `LoadFile`), `model/GraphContracts.scala` (`NeptuneCsv`),
  `layout/Phase6Layouts.scala`, `layout/RunCompletion.scala`, `ids/StableIds.scala`,
  `modules/core/CONTRACTS.md`.
- `modules/storage/STORAGE.md` (the storage design, created by work order S7-0).

## Engineering rules

- **Ports and adapters.** Loaders and the runtime depend on ports (Scala traits). Each AWS adapter
  implements a port on top of the AWS SDK for Java 2.x client interface. Every port has an
  in-memory fake that models the store's documented semantics (conditional-check failure,
  duplicate keys, throttling, partial batch failure), used by the tests.
- **Core is the source of truth.** Reuse core records, codecs and stable IDs. Never invent
  researcher, work or edge IDs. A new stable ID formula or a change to a core record is
  BLOCKED-ON domain-engineer (and needs the human's sign-off).
- **Idempotency.** Every load is keyed by stable IDs and the run ID. Reloading the same run gives
  the same store state, with no duplicates. Test it.
- **Validation before write.** Invalid input is rejected with a recorded reason (a rejected-record
  report), never silently dropped and never written.
- **Retries.** Retry only transient errors (throttling, 5xx, timeouts), with bounded exponential
  backoff and jitter; the bounds are configuration. Never retry a validation failure or a
  conditional-check failure. The sleep function is injectable so tests do not wait.
- **No long text in vector metadata.** Long text stays in ordinary S3; metadata holds a reference
  and a hash.
- **URIs.** Phase 6 stores `s3a://` URIs (SPARK.md §8l). Convert to `s3://` (same bucket and key)
  at the SDK boundary, in one tested function.
- **Determinism.** Sorted outputs, byte-wise UTF-8 order for ties, canonical JSON from core.
- **Provenance.** Every stored item carries its run ID and the evidence or source IDs it derives
  from.

## Tests

- Hand-checkable fixtures with literal expected values. Every failure path and every counter has
  a test that triggers it.
- Tests that need AWS carry `munit.Tag("RequiresAws")` (excluded by `sbt check` in every project).
  They are never run in Phase 7 without a separate human approval (B-25).
- No test reads real AWS, the network, `~/.aws`, or private paths.

## Validation (every order that changes code)

- Check with `ps` that no other sbt JVM is running before each sbt run.
- Run `sbt -batch "storage/scalafmt; storage/Test/scalafmt"` once at the end.
- Run `sbt -batch "storage/test" > <scratchpad>/<wo>-test.log 2>&1; echo "sbt exit=$?"`, at most 3
  times. Report the pass and fail counts from the log.
- No full check; the orchestrator runs `sbt -batch check`.

## Limits

- **Writes:** only your owned paths (`docs/agents.md` §3). Anything else is BLOCKED-ON its owner,
  with evidence.
- **No AWS calls of any kind**, no AWS CLI, no Terraform plan, apply or destroy. AWS documentation
  only through the aws-docs tools, where your role has them.
- **No paid LLM or embedding calls.** No Phase 8 work.
- **No Git writes.** Read-only Git commands only.
- **Never open** `gold-set/labels/`, `.env*`, credential files or Terraform state.
- **Guard blocks:** report verbatim; never retry or rephrase them. Keep Markdown out of Bash
  command text; write files with the Write and Edit tools (known over-block B10).
- **Budget:** stated in each work order. At the budget, stop and return a partial report.
- **Report:** the report contract in `docs/agents.md` §7.
