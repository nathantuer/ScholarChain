# Work order R-P8-2: code-reviewer, re-review after repairs (plus T8 and I8-1)

Budget: 50 minutes. Read-only. Inputs: your review `docs/agent-runs/phase-08/review-R-P8.md`; the
repair reports summarized in `progress-ledger.md` ("Review and repair round") and the work orders
`work-order-repair-01-storage-engineer.md`, `work-order-repair-02-rag-engineer.md`; STORAGE.md
§16.0 items 18-23; RAG.md §12 and §12.1.

1. For every R-P8 finding (MAJOR-1, MAJOR-2, MINOR-1..6, NIT-1..10): RESOLVED / PARTIAL / OPEN
   with file:line evidence. For MAJOR-2, judge whether the remaining memory behaviour (planner takes
   the whole corpus; in-memory fakes in the dry run; 95.8 MB parts because unit lines carry the
   document text) still blocks H8-1 ("scale beyond the current corpus without architectural
   changes") for the **live** path, or is an acceptable documented limit of the local dry run.
2. Review the new code: `modules/storage/.../embedding/ManifestReading.scala`,
   `repo/CountingKeyValueTable.scala`, the rewritten `EmbeddingIngestRunner.scala`,
   `EmbeddingRepairSuite.scala`; `modules/rag/.../cli/LiveWiring.scala`,
   `rag-ingest.example.conf`, `live/LiveSuites.scala`, `LiveWiringSuite.scala`, the changed rag
   sources. Check the live wiring: refusals intact, no secret in config or logs, clients built only
   with the named profile and Region, SDK retries off, no code path calls AWS in tests, live suites
   bounded and tagged `RequiresAws`.
3. Review T8 (`tests/src/test/scala/scholarchain/tests/semantic/**`) for meaningful assertions on
   gates G1, G2, G3, G5, idempotency, resume and prompt-injection handling.
4. Review I8-1 Terraform: `infra/terraform/storage-it/{embedding.tf,vectors.tf,variables.tf,outputs.tf}`
   and README §11: index settings equal `IndexSchemas` (non-filterable keys, 1,024, cosine,
   float32); IAM least privilege (no `*`, no create/delete, Bedrock limited to the Titan model ARN,
   the retrieval role's extra `GetItem`); validation rules; the cost table's labels (assumption vs
   verified); stop conditions and teardown. Also `docs/agent-runs/phase-08/aws-integration-plan.md`
   for consistency.
5. Any new BLOCKER or MAJOR.

Verdict APPROVE / REQUEST-CHANGES with ranked findings, file:line evidence, owner. Return the
review as your report.
