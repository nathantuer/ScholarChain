# Work order repair-05: rag-engineer, R-P8-2 rag findings (pre-AWS-window hardening)

Budget: 45 minutes. Write `modules/rag/**` only; common rules apply. No AWS, Bedrock, Voyage or
network calls; no Git writes. Read `docs/agent-runs/phase-08/review-R-P8-2.md` and storage's
repair-04 report (pasted by the orchestrator).

1. **N-MINOR-1 (rag side):** a Bedrock `SdkClientException` from the credential provider chain is
   FATAL (not IO_ERROR/transient); genuine I/O and timeouts stay transient. Same detection rule as
   storage's repair-04 (shared wording; never echo the message). Tests.
2. **N-MINOR-5:** `build-corpus` (and `dry-run`) persist every unit dropped before planning (Titan
   token guard, `CorpusBuilder` exclusions that drop an existing record) with record or subject IDs
   and reason, as `corpus-rejected.jsonl` beside the manifest (live) or in the dry-run output, and
   reference it from the corpus report. Counts stay.
3. **N-MINOR-2 (rag side):** expose `--shard` on `build-corpus` if the builder supports it cheaply,
   else document the procedure in RAG.md §12; make `unitsPerPart` configurable in `RagIngestConfig`
   (with the storage bound).
4. **N-NIT-2, 3, 4, 7:** honour the configured API timeout in both embedders; `ingest` refuses a
   `--manifest` outside the configured store root (`STORE_ROOT_MISMATCH`); `CorpusCliSuite` passes a
   factory that throws; `LiveSuites` reports the retrieval error code instead of `toOption.get`.

Validation: `rag/testOnly` on touched suites, formatting, one `rag/test`.
