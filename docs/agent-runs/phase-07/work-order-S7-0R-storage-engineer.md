# Work order S7-0R: storage-engineer, cite the verified AWS facts in STORAGE.md

Budget: 30 minutes. Write `modules/storage/STORAGE.md` only (Markdown; no sbt). Follow
`docs/agent-runs/phase-07/storage-common-rules.md`. No AWS calls, no Git writes.

Context: your S7-0 report was BLOCKED-ON the aws-docs tools (`uvx` missing). Under decision O8
(`decision-register.md`) the orchestrator read the public AWS documentation and Maven Central with
read-only fetches. The results, with page URLs, are in
`docs/agent-runs/phase-07/aws-docs-verification.md` (sections V1-V10 and Maven). That file is the
source you cite.

1. **§0 and every `[U]`:** replace each `[U]` that the verification file confirms with a citation
   of the form `[V<n>]` (define the tag in §0: "confirmed in `aws-docs-verification.md` §V<n>,
   public AWS documentation read on 2026-11-23 under decision O8, not through the aws-docs tool").
   Keep `[U]` for what the file says is not stated, and say "not stated in the documentation read".
   Rewrite §0 accordingly; keep §14 as the list of facts still `[U]`.
2. **Corrections the verified facts require** (check each against your text):
   - openCypher `LIMIT`/`SKIP` with non-static values are not supported (V5): remove `LIMIT $limit`;
     use fixed literal limits in constant query variants, selected from a validated value.
   - `parameters` is a JSON-encoded string (V4-V5); state how the adapter encodes it (core `Json`).
   - The loader `source` must be `s3://` or HTTPS; `s3a://` is not accepted (V1): this confirms §2.5.
   - Reload semantics (V1, V3): `updateSingleCardinalityProperties = "TRUE"` replaces existing
     single values; edge properties are always single; data loaded before a failure persists; what
     a reload of an existing `~id` does beyond that is not stated, so keep the reload test plan for
     the integration suite.
   - The status values and error codes (V2): align §3.2 with the documented list (for example
     `LOAD_FAILED_BECAUSE_DEPENDENCY_NOT_SATISFIED`; `LOAD_S3_READ_ERROR` described as transient).
   - S3 Vectors (V9): a bucket created after 2026-09-30 is ENHANCED (40 KB filterable, 100 KB total
     metadata), but design the metadata to fit the CLASSIC limits too (2 KB filterable, 40 KB
     total), so the design holds in either mode; filterable string values up to 2 KB; 50 keys;
     10 non-filterable keys per index, fixed at creation; `topK` up to 10,000 with up to 100 results
     per page; vector key length and `PutVectors` overwrite and in-request duplicates are **not
     stated**, so the loader must reject in-run duplicate keys itself and treat cross-run re-puts as
     unverified.
   - DynamoDB (V7): `BatchWriteItem` has no conditions, so every conditional write uses `PutItem` or
     `UpdateItem` (or `TransactWriteItems`); the retryable and non-retryable error lists; a 500 on a
     write is ambiguous (read back or rely on the condition); TTL deletion "within a few days", and
     expired items can still be read until then (readers must check the TTL attribute).
   - S3 (V8): 412 and 409 semantics; key at most 1,024 bytes (validate it).
   - Neptune network (V6): VPC-only unless public endpoints are enabled.
3. **§8 dependencies:** the four SDK artifacts exist at 2.46.8 (Maven section). For Parquet, prefer
   the Hadoop artifacts already in the ledger (`hadoop-client-api` and `hadoop-client-runtime`
   3.4.2) over `hadoop-common`, if parquet-hadoop 1.16.0 can work with them; say which classes
   parquet-mr needs and list the alternative. build-engineer will verify by compiling.
4. **§11 cost plan:** use the V10 prices with their basis (N. Virginia examples; Ohio not shown),
   label estimates, and note the Neptune 30-day free trial (750 hours of db.t3.medium or
   db.t4g.medium for new customers; eligibility of this account unknown). Keep every Neptune step
   last and separately approved.
5. Keep every line at 100 characters or fewer; no trailing whitespace.

Return the report contract (`docs/agents.md` §7), listing every `[U]` you resolved and every one
that remains.
