# Phase 9 deferred backlog (orchestrator record)

Items the human deferred at the Phase 9 closing gate (G9-8, 2026-11-25). Recorded here because the
orchestrator may write only `docs/agent-runs/**`; `docs/autograder-repair-backlog.md` is preserved
unchanged. No hook, constitutional or settings change is authorized. Owner when reopened:
factory-engineer (constitutional change; human ratification and session restart).

## N8: guard over-blocks observed in Phase 9 (not yet documented in docs/agents.md §8)

1. **Neptune destructive-query rule matches Scala `.drop(`.** S9-2 (storage-engineer): a Bash
   `python3 -I -` heredoc that would have edited `RuntimeReadsSuites.scala` was blocked with
   "Bash command sends a destructive graph query (DELETE, drop(), or CLEAR) to Neptune". Trigger:
   the Scala text `top5.drop(3)`. Not retried; the Edit tool was used. Evidence:
   `agent-reports/S9-2.md` (command 8), `progress-ledger.md`. Reviewer: R-C9-2 N8.
2. **Test-marker check matches dot-leading glob-like words in read-only or report text (B10 kind).**
   - T9-2 (test-engineer): a read-only `sed … | grep -E` whose pattern contained `.*` on scratchpad
     output was blocked with "Bash command could write, move, or delete .claude/.last-test-run".
     Not retried; the Read tool was used. Evidence: `agent-reports/T9-2.md` line 22.
   - Closing sequence (orchestrator, 2026-11-25): a Bash heredoc appending this record and the
     decision register (text quoting that grep pattern) was blocked with the same message. Not
     retried in Bash; the Write and Edit tools were used. Evidence: `progress-ledger.md`.

3. **Neptune destructive-query rule matches documentation text.** R9-10 (rag-engineer): a Bash python3
   edit of `modules/rag/RAG.md` whose text quoted an injection example literally was blocked with "Bash
   command sends a destructive graph query (DELETE, drop(), or CLEAR) to Neptune". Not retried; the Edit
   tool was used and the literal phrase left out. Evidence: `agent-reports/R9-10.md` (command 6).
4. **T9-5 (test-engineer):** another B10-kind block of a read-only filter with a `.*` regex. Evidence:
   `agent-reports/T9-5.md` (command 5).
5. **Secret-path rule matches read-only scan and report text (final gate, orchestrator, 2026-11-26).**
   A read-only grep of the Phase 9 file list for credential-file name shapes, and a heredoc appending
   ledger rows that named key types, were both blocked with "Bash command references a secret path".
   Neither retried; the Edit tool was used. Evidence: `progress-ledger.md` (2026-11-26 rows).

Not a guard block, recorded for completeness: R9-10 had one Bash python3 edit denied by the client's
auto-mode permission classifier ("Destructive or Unwanted Actions"); not retried; the existing test it
would have changed is unchanged (`agent-reports/R9-10.md`, command 1).

Workaround in use: file tools (Read, Edit, Write) instead of Bash text containing these patterns.

## Phase 10 entry requirements and deferred correctness repairs (G9-11..G9-14, 2026-11-26)

Owner when reopened: rag-engineer (`modules/rag/**`), with independent tests by test-engineer and review
by code-reviewer. None of these is repaired in Phase 9.

1. **L9-4 (R-P9-5 MAJOR-1), Phase 10 entry requirement.** Lexicon-only qualifiers are absorbed by the
   residue check, so "Which researchers in the largest community / in the largest connected component /
   with only one paper / who are among the top 10 by publications have the most distinct coauthors?" and
   "…? Show only those in the largest community." can return an unfiltered VERIFIED ranking. Before the
   runtime is exposed through Phase 10, affected ranking queries must be restricted (for example: consume
   structural words only in the positions G9-10 names, and refuse when an ignored "in the …" or a "with …"
   phrase follows the population noun).
2. **L9-5 (R-P9-5 MAJOR-2), Phase 10 entry requirement.** Quoted or bracketed qualifiers are not read
   ('Which "graph mining" researchers …', "[graph mining only]"), giving an unfiltered VERIFIED ranking.
   Same restriction requirement. A repair that refuses ranking questions with non-empty quoted or bracketed
   text changes the json-plan injection case on the ranking base to "refused or exactly unchanged" (as in
   G9-12) and needs a human decision.
3. **L9-6 (R-P9-4 MINOR-3, G9-13), deferred correctness repair.** The explicit metric following "by" is the
   intended ranking metric; today the first metric mentioned wins. Ambiguous or conflicting metric
   requests must not be presented as reliably supported (refuse or label).
4. **L9-7 (R-P9-5 MINOR-1, G9-14), before enabling the live LLM planner.** LLM residue reads only clauses
   with a recognised population noun, and the two-reading minimum can accept an unfiltered plan. Repair and
   validate independently before any live planner run.
Details added after R-P9-6 (NIT-C): L9-4 mechanism: an `in` phrase starting with "the", "one", "each"
or "any" is ignored and "one" is in the lexicon (QueryPlanner.scala:693, :763); no test covers it; the
traces are static, not executed. L9-5 also covers curly brackets and the pre-nominal reading;
'researchers in "graph mining"' fails safe only by accident. L9-6 also makes "researchers with the
largest teams / with the most papers" the ranking key (QueryPlanner.scala:165-170, :1134). L9-7: RAG.md
:1133-1135 describes a narrower limit than the code.

5. **R-P9-6 MINOR-A (rag-engineer), with the Phase 10 entry repair unless the human orders it earlier.**
   Module documentation and comments overstate the guarantee that L9-4 and L9-5 contradict: RAG.md:726-728
   ("answered only when every word of the question is consumed … safety does not depend on a list of
   qualifier forms"), QueryPlanner.scala:727 ("so no question word is ever dropped"), :530 ("never
   dropped, whatever the noun"); RAG.md:1130-1131 lists only harmless lexicon examples. Until corrected,
   this backlog and the decision register govern over those statements.

6. **Open nits (no repair round, G9-15):** R-P9-5 NIT-1 (RAG.md:1126-1129 still says the two injection
   cases were not edited; T9-6 revised them) and NIT-2 (pin `UNSUPPORTED_OPERATION` in the refused branch
   of the revised injection test, T9AdversarialSuite.scala:201-212).
