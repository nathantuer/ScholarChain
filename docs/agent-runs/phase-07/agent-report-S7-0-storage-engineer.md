# Agent report S7-0 (storage-engineer), verbatim

```text
STATUS: BLOCKED-ON
OWNER: storage-engineer
WORK ORDER: S7-0. Write modules/storage/STORAGE.md only: the full Phase 7 storage design (S3, Neptune, DynamoDB, S3 Vectors, OpenSearch exclusion, retry policy, dependencies, test plan, core contract gaps, cost plan, H7-1 options), with current AWS limits captured through the aws-docs tools and cited.

The design is written and covers all 11 required items. It is not COMPLETE because the aws-docs tools were not available in this session, so no AWS limit could be checked against the documentation or cited. Every AWS limit, API behaviour and price in the file is marked `[U]` (unverified, from my own prior knowledge). STORAGE.md §0 says this and §14 lists the 10 facts still to check.

FILES CREATED: <repo>/modules/storage/STORAGE.md
FILES MODIFIED: none
(Scratch scripts, not in the repository: <scratchpad>/summ.py and <scratchpad>/csvstats.py)

COMMANDS RUN:
- Read-only `sed`/`grep`/`ls`/`find`/`head` over README.md, SPARK.md, core sources, CONTRACTS.md, build.sbt, project/Versions.scala, the storage-engineer role file, .mcp.json and .claude/settings.json: exit 0.
- `grep -n 'enum GraphNodeType\|...' model/*.scala | head -70; grep -n 'def \|Prefix\|val .*= "' ids/StableIds.scala | head -90`: **blocked by the guard**. Verbatim: "BLOCKED by guard-dangerous.sh: Bash command could write, move, or delete .claude/.last-test-run. Only the build task markTestRun may update it after tests pass (D4) Route: run the repository test command (sbt check) instead". This is probably known over-block B10 (the `.*` regex word). I did not retry it in Bash and read the files with the Read tool instead.
- `python3 -I .../summ.py <private-backup>/p6-emr-e301/graph-root` (summary of the e301 load manifests): exit 0.
- `python3 -I .../csvstats.py <e301 neptune-csv run folder>`: first try exit 1 (StopIteration on a non-CSV `_SUCCESS` file); fixed the script; rerun exit 0. It prints totals and counts only; no data was copied.
- `which uvx uv`: exit 1, "uvx not found / uv not found".
- `git status --porcelain`: exit 0. Only `?? docs/agent-runs/phase-07/` (already there) and `?? modules/storage/STORAGE.md`.
- No sbt runs, no AWS calls, no Terraform, no Git writes.

TEST RESULTS: not run. The order changes Markdown only, and modules/storage/STORAGE.md is not relevant under docs/agents.md §8.1 rule 3, so no sbt run was needed.

VALIDATION RESULTS:
- Every requested path is under modules/storage/: yes, one file.
- Coverage of the work order:
  - Items 1-11 are in §1-§11 of STORAGE.md.
  - §12 maps the gate (README :1424-1431).
  - §3.9 gives the H7-1 options A-D with e301 sizes and a recommendation (A for Phase 7, C next if needed). It is not decided.
  - §3.10 reports the gaps for DERIVED_FROM, SUPPORTED_BY, DatasetSnapshot and TextChunk.
- AWS limits captured and cited with the aws-docs tools: **not met** (see the blocked-on fields below).
- Facts observed read-only in the e301 outputs, marked `[P6]` in the file:
  - Neptune manifest: 80 files, 10 file sets.
  - 26,300 elements in total; 16,403 COAUTHORED_WITH edges over 5 windows; maximum jointPublicationCount 8; no supportingWorksRef in use.
  - 0 missing edge endpoints.
  - Researcher identity status: CLUSTERED 1,730, SINGLETON 264, SINGLETON_UNDECIDED 111.
  - AuthorMention 6,178 nodes and RESOLVES_TO 6,178 edges (Parquet only).
  - DYNAMODB manifest: 5,483 ResearcherMetricsV2 rows.
  - S3_VECTORS manifest: researcher 2,105, community 186, topic 415, path 50, work 4 summaries, plus 1 text copy.
  - The CSV headers match the core NeptuneCsv headers.

ASSUMPTIONS:
- A "QuerySession" is one runtime request run, keyed by the `run1:` ID that `StableIds.queryPlan` hashes. service-engineer should confirm.
- ResearcherMetricCache sort key is `<graphRunId>#<windowLabel>`. This deliberately differs from the SPARK.md §8k proposal so a new run cannot overwrite the active one; justified in §4.6.
- Neptune holds one graph run per graph. Reloading the same run is fine; a different run needs a reset by the human. Reason: an empty CSV cell cannot clear a value that is already loaded.
- One loader request per manifest file, so the `_SUCCESS` file in each folder is never loaded.
- Fakes live in `src/main` (`scholarchain.storage.testkit`) so that rag, services and `tests/**` can use them.
- New prefixes (semantic-context, reports, logs) use a layout owned by storage, not core.
- Parquet is read with parquet-mr 1.16.0 and hadoop-common 3.4.2, from local copies of the files.

RISKS:
- All `[U]` AWS facts are unverified. These include the S3 Vectors limits (40 KB total and 2 KB filterable metadata, 50 keys, 10 non-filterable keys, 500 vectors per PutVectors, top-K 100, dimension 1-4096), the Neptune loader semantics and IAM action names, the DynamoDB limits, the SDK artifact names `s3vectors` and `neptunedata` at 2.46.8, and every price.
- hadoop-common makes storage, and so rag and services, heavy to build and ship.
- Neptune is reachable only from inside a VPC, so a live test needs a client in the VPC. A cluster left running could cost about $2-4 per day.
- The paper-abstract-v1 index has almost no Phase 6 source (4 work summaries), and topic-institution-summary-v1 has no institution summaries.

MANUAL ACTION REQUIRED:
- Install `uv`/`uvx` (docs/agents.md §9 prerequisite) and approve the aws-docs MCP server on first use. Then rerun S7-0, or a verification-only follow-up, to check §14 V1-V10 and replace the `[U]` marks with citations.
- Decide H7-1.

BLOCKED-ON OWNER: human (installs uv/uvx and approves the aws-docs MCP server). The orchestrator then re-dispatches storage-engineer for the §14 verification.
BLOCKED-ON EVIDENCE:
- This session's tool list held no `mcp__aws-docs__*` tools, although .claude/agents/storage-engineer.md line 4 grants them.
- `which uvx uv` printed "uvx not found / uv not found" (exit 1). `.mcp.json` line 42 defines the `aws-docs` server, which is started via `uvx`.
- docs/agents.md §9 says "Prerequisites the human installs: ... uv/uvx (for aws-api and aws-docs)".

NEXT GATE: §14 verification through the aws-docs tools by storage-engineer, then code-reviewer review of STORAGE.md, then the human decides H7-1. build-engineer can add the §8 dependencies once the SDK artifact names are confirmed.

DOCUMENTATION PAGES USED: none. The aws-docs tools were not available, so no AWS documentation page was read or cited. The pages in STORAGE.md §14 are the pages that still need to be read, not sources.
```

Orchestrator note: private paths in the report were replaced with `<scratchpad>` and
`<private-backup>`. Disposition: decision O8 (`decision-register.md`); facts in
`aws-docs-verification.md`; follow-up work order S7-0R.
