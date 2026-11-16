# reject-v1 compatibility findings (R2-MINOR-2), orchestrator, read-only (2026-11-08)

Question from the human: was `reject-v1` part of an accepted or externally consumed contract before B2 changed its code set?

## Evidence

| Check | Command or source | Result |
|---|---|---|
| First appearance in history | `git grep -n "reject-v1" $(git rev-list --all)` | Only in `b58a0e9` (11 hits), the local Phase 4 checkpoint "work in progress, **not phase acceptance**". Not in `bc936e0`/`0e74d76` (Phase 3) or `d1a7b54`/`7207c1e` (Phase 2). |
| Published | `git log origin/main` | `origin/main` ends at `0e74d76`; `b58a0e9` was never pushed. |
| Accepted by a gate | decision register, ledger | No phase or gate decision accepts the reject format. G2 approved core contracts (P4-a to P4-l); the reject format is hadoop-owned (README:334) and appears in G2 only as condition G2-5(a) (retention docs), approved today. Phase 4 is not accepted. |
| Core contract | `modules/core/CONTRACTS.md` | No `reject-v1` schema; only the G2-5(a) mention of `rejects/` (line 1224). No frozen JSON in `contracts/v1/`. |
| Consumers in code | grep for `reject-v`, `RejectRecord`, `rejects/` across `modules`, `tests`, `datasets`, `project` | Only `modules/hadoop` (writer, and `PipelineSuite` reading its own output). Nothing in spark, entity-resolution, storage, rag, services, `tests/**` or the Python suite. |
| Persisted data | AWS never used; no EMR script exists | Only local sample runs in the scratchpad (B, B2). No reject output exists in S3 or anywhere durable. |
| What changed | `b58a0e9:Common.scala` vs working tree | Added `SNAPSHOT_CONFLICT`; retired `MALFORMED_MDATE` and `INVALID_ORCID` (now `field-diagnostic-v1` / `UnsupportedIdentifier`). Field set unchanged. |

## Conclusion

`reject-v1` was **never released, accepted or relied upon**. Its only prior state is an unaccepted, unpushed WIP checkpoint, and its only reader is the module that writes it. Per the human's rule, **retain `reject-v1`** and document this evidence; no `reject-v2`.

Recommended freeze rule (for hadoop-engineer to record in `HADOOP.md`): `reject-v1`'s code set is final as of Phase 4 acceptance; any later change to codes or fields is a new label (`reject-v2`), with `v1` kept readable.

Caveat: if `b58a0e9` is pushed as is, its history shows the earlier code set under the same label. The `HADOOP.md` note covers that.

Version not changed by this check. No file outside `docs/agent-runs/**` was written.
