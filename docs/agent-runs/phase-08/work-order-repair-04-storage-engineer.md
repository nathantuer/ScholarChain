# Work order repair-04: storage-engineer, R-P8-2 storage findings (pre-AWS-window hardening)

Budget: 45 minutes. Write `modules/storage/**` only; common rules apply. No AWS, no Git writes.
Read `docs/agent-runs/phase-08/review-R-P8-2.md`.

1. **N-MINOR-1 (store side):** an AWS SDK credential-provider failure (for example
   `SdkClientException` whose cause or message comes from the credential provider chain: expired
   SSO token, missing profile, unable to load credentials) maps to an `Authorization`-class
   `StoreError` (fatal: `FAIL_FAST`, batch released, no dead letter), not Validation. Keep genuine
   I/O and timeouts transient. Detect by exception type where the SDK exposes one, else by a
   bounded, documented message check; never echo the message. Tests.
2. **N-MINOR-6:** strengthen the store-side fatal test: AccessDenied on `PutVectors` → reason
   `STORE_FATAL:<code>`, step `fatal = true`, `deadLettered = false`, batch released, and a later
   attempt with a working store completes it.
3. **N-MINOR-2 (storage side):** document in STORAGE.md §16.0 the scaling procedure (shards as
   separate ingest runs bound to the same index, `maxUnitsPerRun`, `unitsPerPart`) and the known
   limit that `SLOT_KEY_CHANGED` checks only the newest earlier manifest. No new code required.
4. **N-NIT-1, N-NIT-6:** make the resident-parts measure meaningful (or drop that assertion and keep
   the units check); count every S3 PUT the runner issues (including 412 already-present and
   retried PUTs) in the cost line, or label it clearly as "created objects".

Validation: `storage/testOnly` on touched suites, formatting, one `storage/test`, and
`rag/Test/compile; tests/Test/compile`. List any public signature change for rag.
