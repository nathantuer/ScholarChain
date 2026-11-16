# Work order D1: domain-engineer, contract text after R2 (text only)

**Status: APPROVED by the human 2026-11-08; dispatched first.** Owner: domain-engineer. Only editing agent. **Wall-clock budget: 30 minutes, hard.** Run `date` at start; at the budget stop and return FAILED or BLOCKED-ON with what is done.

You write only `modules/core/CONTRACTS.md`. No Scala, schema, JSON or test change. File changes through the Edit tool only.

## Tasks

1. **R2-MINOR-1 (approved):** §5.6 (`CONTRACTS.md` about line 679) says `UnsupportedIdentifier` is written by jobs 2 and 3. Add job 1 (DBLP extraction): an invalid `@orcid` on a kept DBLP author is set aside as `UnsupportedIdentifier`, reason `INVALID_FOR_NAMESPACE`, field path `author[i].orcid` (0-based), with DBLP provenance; the publication is kept and `AuthorMention.orcid` is unset (human MINOR-4 decision, 2026-11-08). Check the rest of §5.6 and §6.2 for any other "job 2/3 only" wording and align it. Do not change the record's fields, reasons or schema.
2. **G2-5(a) status (approved today):** the §10.2 P4-e entry (about line 1224) says G2-5(a) is **open**. Mark it done: hadoop-engineer documented `rejects/`, `reports/` and `_work/` in `modules/hadoop/HADOOP.md` ("Hadoop-owned directories"), and the human approved the human-controlled retention policy on 2026-11-08 (no automatic deletion; cleanup only with explicit human authorization).
3. **One sentence, no new contract:** where §6.2 or §11 lists output areas, state that `rejects/`, `reports/` and `_work/` and their formats (`reject-v1`, `field-diagnostic-v1`, the hadoop policies) are hadoop-owned, are not core contracts and are not Spark inputs. Only if such a list exists; otherwise skip and say so.

Out of scope: the other stale "proposed" wording (line 3, §4.4, §9, §11.5/§11.6 headings, Scaladoc). Report where it is, do not change it.

## Validate and report

- `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"` (CONTRACTS.md is a relevant file); report the exit code, counts and `markTestRun` hash.
- `git diff --stat` must show only `modules/core/CONTRACTS.md`.
- Report with the `docs/agents.md` §7 contract. Report any guard block verbatim; do not work around it.
