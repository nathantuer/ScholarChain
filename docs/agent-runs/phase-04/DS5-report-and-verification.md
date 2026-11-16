# DS5 (dataset-engineer): R16 validator fixes, report and verification (2026-11-13)

**Agent status:** COMPLETE. 15:14 to 15:28:46 EST (about 15 of 60 min). Work order: `work-order-HX2-DS5-fixes.md` (DS5). Writes only under `datasets/**`; Edit/Write plus a generator rerun (only `phase4-fixtures.md` rewritten). No sample, sidecar or manifest bytes changed; parser output over every ORCID sample identical before and after. No guard blocks.

| Item | Change | Tests |
|---|---|---|
| S6-MINOR-1 | Every group-level external ID whose type is a core namespace is normalized (`normalize_arxiv`, `normalize_openalex`, `normalize_dblp_key`, `CORE_NAMESPACE_NORMALIZERS`); a value differing from its normal form flags that namespace; an invalid value is malformed only for `doi` (Hadoop: INVALID_FOR_NAMESPACE otherwise); other types ignored | `OrcidEveryCoreNamespaceTest` (8) |
| S6-MINOR-2 | Missing, empty or Java-whitespace-only values skipped for any type (as Hadoop) | `OrcidBlankExternalIdTest` (3) |
| S6-NIT-1 | Only the first activities-summary, works and per-group external-ids container read (as Hadoop's `Node.first`) | `OrcidFirstContainerAndPathTest` (5) |
| S6-NIT-2 | Exactly one leading `/` stripped from the record path | 1 test |
| S6-NIT-3 | Sidecar `record_ids` must be a list of strings; end-to-end validator tests of the mismatch errors | `SidecarRecordIdsEndToEndTest` (4) |
| S4-6 | Schema notes name `ScholarChain.NonCanonicalId` / `<SOURCE>:<namespace>` | existing schema-note test; no `NONCANONICAL_ID` left in `datasets/schemas` |

Agent check: `sbt -batch check` exit 0 (437 s): Python 360, core 384, hadoop 197, tests 16; markTestRun `inputs-sha256=0753d6a0bfbdd3b62c8a90bac58f70487b27489362fdb9ef34846689b20a204e over 303 relevant files`.

Follow-ups (agent): HADOOP.md (about lines 913-918) and `Identifiers.scala` (about lines 44-47) still list S6-MINOR-1/2 as open validator differences (hadoop-engineer, HP2 item 0); the non-canonical ORCID sidecar's `normalization_rule` text still says `NONCANONICAL_ID` (left to avoid a sidecar/manifest checksum change; noted in the generator); the new validator paths are unit-tested only, with no shared fixture cross-checking Hadoop.

## Orchestrator verification (§8.2)

- Timer stopped.
- No sbt or java left; no change outside `modules/hadoop`, `modules/core`, `datasets`, `docs/agent-runs`; no `modules/**` file newer than the HX2 report.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-ds5.log 2>&1`: **exit 0** (observed, 15:29:46 to 15:37:20 EST; 443 s). Python 360, hadoop 197, tests 16, core 384. markTestRun `inputs-sha256=0753d6a0bfbdd3b62c8a90bac58f70487b27489362fdb9ef34846689b20a204e over 303 relevant files`, equal to the agent's hash.
- DS5 accepted as verified COMPLETE, pending R17.
