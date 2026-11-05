# Work order to build-engineer, dispatch 01 (verbatim)

Dispatched by the orchestrator on 2026-11-03. The README block in this order is identical to README.md lines 998-1040 (see `prompt.md` §2) and is not repeated here; the dispatch text quoted it in full at the position marked `[README 998-1040 quoted verbatim]`.

```text
WORK ORDER — Phase 2 (ScholarChain), from the orchestrator. Base commit 158b4a6, clean tree.

Read CLAUDE.md, docs/agents.md (especially §3, §3.1, §3.2, §3.3, §8 and §8.1), and README.md lines 986-1049 (the Phase 2 work order and gate). The README work order is authoritative; it is reproduced here verbatim:

[README 998-1040 quoted verbatim]

HUMAN DECISIONS AND ORCHESTRATOR CONSTRAINTS FOR THIS RUN

1. Human decision P6 (binding): include `tests/**` as a separate sbt project (suggested id `tests`, base directory `tests/`), integrated into `check`, with only AWS-free contract tests executed locally. AWS-requiring tests must be excluded from `check` by a mechanism that needs no source file from you (for example a test-framework tag excluded by name in testOptions, or a separate configuration). Document the exclusion mechanism in your report so test-engineer can follow it later. test-engineer owns every file under `tests/**`: you define the project in build.sbt only and you must NOT create any file under `tests/**`. Per CLAUDE.md, cross-module tests may depend on any module, so `tests` may dependOn all seven modules; nothing may depend on `tests`.

2. Project ids and directories: core -> modules/core, hadoop -> modules/hadoop, entityResolution -> modules/entity-resolution, sparkAnalytics -> modules/spark, storage -> modules/storage, rag -> modules/rag, services -> modules/services. Internal dependsOn must follow the CLAUDE.md "Module boundaries" table exactly (core: none; hadoop/entity-resolution/spark/storage: core; rag: core, storage; services: core, rag, storage). Batch modules never depend on runtime modules. If a fact forces a deviation, stop and report BLOCKED-ON rather than deviate.

3. Ownership: write only your owned paths (build.sbt, project/* top level, .scalafmt.conf, .gitignore, root compose files, docker/**). Do NOT create files or directories under modules/**, tests/**, datasets/**, prompts/**, infra/**, scripts/**, experiments/**, load-tests/**, releases/**, reports/**, docs/**. Instead, in your report, list the exact empty source roots and top-level directories the skeleton needs (for example modules/core/src/main/scala, modules/core/src/test/scala, ...) grouped by owning agent per docs/agents.md §3, so the orchestrator can route placeholder (`.gitkeep`) creation to each owner. sbt must work whether or not those directories exist yet.

4. Version ledger (§3.2): every dependency, plugin, Scala and sbt version literal lives in project/Versions.scala, project/plugins.sbt, or project/build.properties, and nowhere else (build.sbt references Versions.*). Use exact versions you have verified resolve (sbt will resolve them from Maven Central / the sbt plugin repositories; that network resolution is authorised for this build). Prefer recent stable releases you can confirm resolve; do not guess — if a version fails to resolve, pick one that does and say so. Keep version literals in a form that dependency-updater's guard masking (`N.N[.N...][-qualifier]`) can edit.

5. markTestRun: implement in project/*.scala (your path). It must write .claude/.last-test-run exactly in the docs/agents.md §8.1 v1 format (three lines: format=scholarchain-test-marker/v1, timestamp=<ISO-8601 UTC>, inputs-sha256=<64 lowercase hex>), with inputs-sha256 computed byte-identically to the Stop hook. The hook's reference implementation is in .claude/hooks/verify-tests-ran.sh (read-only for you; see is_relevant, collect_relevant_all, sha256_file, sha256_stdin and the hash block): `git ls-files -co --exclude-standard`, existing files only, relevance filter, LC_ALL=C (byte-order) sort, one line `<sha256>  <path>\n` per file, sha256 of the concatenation. Match the hook's is_relevant rules exactly, including exclusions. It must run only after all tests (all modules plus the tests project) passed — use an alias sequence that aborts on first failure, or explicit task dependencies. It must never write the marker on failure. Write atomically (temp file + rename) if practical. Do not write .claude/.last-test-run yourself by any other means (guard and deny rules forbid it); only the sbt task may.

6. After `sbt check` passes, independently verify the marker: recompute inputs-sha256 with a shell pipeline equivalent to the hook (e.g. using git ls-files, a relevance filter, LC_ALL=C sort, shasum -a 256) and show that it equals the marker value. Paste both values.

7. .gitignore must include `.claude/.last-test-run` and `.claude/settings.local.json` (docs/agents.md §3.3), `.env*`, sbt/IDE build output (target/, .bsp/, .bloop/, .metals/, .idea/, project/target/, project/project/), and anything else conventional. Do not ignore anything under modules/**, tests/**, datasets/**, prompts/** that would hide source.

8. Packaging: packageJobs should build deployable job artifacts for the batch modules (hadoop, sparkAnalytics, and entityResolution if appropriate) with Provided Hadoop/Spark excluded. dockerLocal should build local images for the runtime service(s) from docker/** (non-root user, pinned Java runtime image by exact tag and, if you can verify it, digest; percentage-based memory via -XX:MaxRAMPercentage or equivalent). Docker is NOT installed on this machine, so dockerLocal cannot be executed here; define it, keep it local-only (no registry push, no cloud endpoint), and report it as unverified. Do not add a compose file unless justified; if you do not add one, say why.

9. Environment input surface: prefer none. If any environment variable affects build behaviour, it must be named, defaulted, and listed in your report (and in a comment in build.sbt).

10. No application logic: no Scala source files anywhere under modules/** or tests/**. Code in project/*.scala is build code only.

11. Timing evidence for Phase 1 carry-over MED-6: record wall-clock time of (a) the first `sbt Test/compile` (cold dependency resolution), (b) the first `sbt check`, (c) a second `sbt check` with no changes (warm). Use `time` or `date +%s` around each. Report all three values. The Stop hook bounds `sbt check` at 840 s.

12. Run, in order: `sbt Test/compile`, then `sbt check`, then `sbt check` again. Also run `sbt fmt` (or confirm `scalafmtCheckAll`/`scalafmtSbtCheck` pass inside check). Paste exact commands, exit statuses and the relevant tail of output. If something you cannot fix within your owned paths blocks a pass, report BLOCKED-ON with the owner.

13. Do not commit, push, deploy, or touch any cloud service. Do not work around any hook or permission block; report it. Note: the PostToolUse formatter hook runs `sbt -batch scalafmtSbt` after each *.sbt edit once .scalafmt.conf exists, which can be slow; that is expected.

Report using the exact report contract in your role file, and additionally include: the complete version ledger (every literal and its file), the module dependency graph (as produced by sbt, e.g. `sbt projects` plus each project's internal dependencies), the environment input surface, packaging choices, the exact `check` / `fmt` / `packageJobs` / `dockerLocal` alias definitions, the test-exclusion mechanism for AWS-requiring tests, the placeholder directory list grouped by owner (item 3), the marker verification (item 6), the timings (item 11), and every Scala 3 / Hadoop / Spark compatibility risk.
```
