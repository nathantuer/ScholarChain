# Phase 3 final repair and human gate preparation (verbatim, as given by the human on 2026-11-05)

ScholarChain — Phase 3 Final Repair and Human Gate Preparation

Continue the existing Phase 3 session in ~/ScholarChain. Read CLAUDE.md, docs/agents.md, README Phase 3, docs/agent-runs/phase-03/human-gate.md, summary.md, review-report-03.md, verification-integrated-03.md, and modules/core/CONTRACTS.md before acting.

The human has agreed in principle with the following recommendations. Treat them as proposed decisions to record accurately, not as permission to invent evidence, bypass safeguards, or claim final acceptance.

D1: Proposed stable-ID formulas acceptable subject to checking the complete contract and vectors.
D2: Require a dedicated, strict, exact-format P9 approval file, e.g. docs/agent-runs/approvals/p9-*.md, with whole-file parsing. This is a Phase 4 implementation requirement. Do not create any approval now.
D3: Keep full dataset retrieval disabled until Phase 4; do not enable a staging destination or modify .gitignore now.
D4: Integrate Python dataset tests and manifest validation into sbt check in Phase 4, with a pinned YAML dependency.
D5: Accept colon-free snapshot labels, but defer release pinning to Phase 4.
D6: Accept the documented public bibliographic samples as currently scoped.
D7: Accept the client-enforced 4 MiB bound for undeclared-size read-only source pages, without implying approval for large downloads.
D8: Accept synthetic ORCID IDs for tests only, with the ISNI-range caveat documented.
D9: Ratify Typesafe Config 1.4.9 for HOCON, retaining the EMR compatibility caveat.
D10: Defer factory guard and hook improvements to a Phase 4 preamble, preserving the existing guards.
D11: FIX NOW before Phase 3 acceptance. The frozen match-decision.json claims DBLP PID equality without supporting mention PID or provenance. Route a narrowly scoped repair to domain-engineer, correct the fixture and any needed tests or validation without inventing a source assertion, then independently rerun the required verification and request read-only re-review.
D12: Defer review 03 NITs to Phase 4, preserving a precise follow-up list.

Gate item 6 (H1): NOT YET COMPLETE. Inspect the 21 existing evidence records, and produce a concise human spot-check worksheet for the seven official URLs listed in human-gate.md. Clearly identify each factual assertion and the exact text that must be checked. Do not mark external facts human-verified unless the human actually checks them or supplies the result. Note any conflicting release dates explicitly.

After D11 is repaired, run the manifest validator, the complete Python dataset test suite, and sbt -batch check, without concurrent sbt runs. Record exit codes, test counts, input hashes, and changed-file inventory in a new Phase 3 verification record. Obtain independent read-only review of the repair and any changed acceptance records.

Update human-gate.md and summary.md with the proposed decisions, remaining H1 verification, residual risks, and precise Phase 4 follow-ups. You may mark decisions the human expressly endorsed as agreed in principle, but do not mark the entire Phase 3 gate accepted, do not fill in a human signature, and do not claim that external spot-checks were performed.

Respect all existing constitutional rules, ownership boundaries, safety guards, and agent delegation requirements. Never stage, commit, push, reset, clean, discard, or rewrite Git history. Do not download full corpora, incur cloud costs, or alter shared permissions.

At the end, provide a concise final status: repair results, tests, review verdict, remaining human verification, and exact files requiring human attention. Stop before Git actions or final human acceptance.
