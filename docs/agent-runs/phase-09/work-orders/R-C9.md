# Work order R-C9 (code-reviewer, read-only): Phase 9 contract review of D9-1 and S9-1

Phase 9, step 3 (decision register: S1). Wall-clock budget: 30 minutes. Read-only: you write
nothing; return your review as your report.

## Scope

The uncommitted changes in `modules/core/**` (D9-1) and `modules/storage/**` (S9-1). Reports:
`docs/agent-runs/phase-09/agent-reports/D9-1.md`, `.../S9-1.md`. Work orders:
`docs/agent-runs/phase-09/work-orders/D9-1.md`, `.../S9-1.md`. Decisions:
`docs/agent-runs/phase-09/decision-register.md`. Requirements: README lines 43-80, 1484-1575,
2350-2386, 2426-2462. Contracts: `modules/core/CONTRACTS.md` §5.14, §5.15, §5.17, §6, §7.3, §9.1,
§11.14; `modules/storage/STORAGE.md` §3.6, §17.

The goal is to catch contract errors before R9 (rag) builds on them. Focus on whether the contracts
can support the ten README stages and the four human-retained safeguards:

1. **Exact filtered rankings**: is a filtered ranking always computed over the complete eligible
   set, never a filtered global top-K? Is incompleteness impossible to present as a ranking? Are
   ties and the cap handled deterministically?
2. **Relationship-level verification**: can a verifier check subject, predicate, value, object,
   window, scope and evidence binding from `ClaimAssertion` plus `EvidenceItem`? Is any predicate
   ambiguous, or missing for a README-required claim (identity, title, coauthor count, team size,
   path hop, community, bridge score, time window, numbers)? Is the canonical value rendering
   unambiguous?
3. **Author vs coauthor**: are M_r (`MAXIMUM_COAUTHORS_ON_ONE_PAPER`) and the work author count kept
   distinct end to end (core predicate, storage `WorkAuthorCountRow.authorCount`, Phase 6
   definitions in `modules/spark/SPARK.md`)? Check SPARK.md's actual definitions of M_r, A_r and
   team size and report any mismatch.
4. **Abstention**: can an abstaining answer be expressed and validated, with reason codes, and can
   no unsupported answer pass validation as VERIFIED?
5. **H9-2**: exactly four VerificationStatus values; validators consistent.
6. **S3 conditions**: eligibility filter separate from metric scope; FILTER_RESTRICTED unusable.
7. **§9.1 deviation** (D9-1 report, ASSUMPTIONS): v1 `AnswerClaim`/`AnswerResponse` gained three
   fields in place with reader defaults, against the approved §9.1 policy. The orchestrator's
   work-order wording caused it. Assess the consequence and recommend either keeping it (for
   human ratification) or a concrete conforming alternative (for example: same v1 records with the
   three keys required on read, no defaults, since no durable v1 data exists; or v2 types).
8. Security: user text only as parameters; every new Cypher template constant, bounded, runId-
   filtered; no Scan; audit keys.
9. Tests: do tests exercise every new rule and the safeguards above? Any test that would pass on
   wrong behaviour?

Do not review unrelated accepted contracts or the autograder backlog.

## Report

Verdict APPROVE, REQUEST-CHANGES or BLOCKED-ON, with findings ranked by severity (BLOCKER, MAJOR,
MINOR, NIT), each with `file:line` evidence and the owning agent (domain-engineer or
storage-engineer). Use the §7 report fields with plain `LABEL:` fields, `OWNER: code-reviewer`,
and state that you modified no files.
