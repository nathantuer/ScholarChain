# R-P9 implementation review (code-reviewer, read-only): verdict REQUEST-CHANGES

Archived by the orchestrator from the reviewer's hand-back (substance verbatim, condensed).

STATUS: COMPLETE. OWNER: code-reviewer. Files modified: none. Commands: none (relied on ledger check:
exit 0, 2,496 passed, inputs-sha256 26635c2b…).

VERDICT: REQUEST-CHANGES. 3 MAJOR, 4 MINOR, 3 NIT, no BLOCKER. The offline default path is sound
(deterministic synthesizer, rendered text, exact rankings, N1/N2/N4/N6/N7, identity abstention,
injection). M1 and M2 affect the model-drafted path (implemented, for later live use); M3 affects the
offline default path.

## MAJOR (all rag-engineer)
- **M1** ProseBinder accepts model prose whose meaning differs from the verified assertions; claim stays VERIFIED with TextSource.Draft (safeguard 2).
  (a) `termsHere` uses `lower.contains(t)` on the whole clause (ClaimVerifier.scala:130); "authors" is a substring of "coauthors", so a "coauthors" clause admits WORK_AUTHOR_COUNT (line 50; termOk line 138): "Alice Archer has 5 coauthors on her maximum-team work <w>" binds 5 to the author count (safeguard 3 confusion in prose).
  (b) per-clause term union lets two metric values bind crosswise ("4 distinct coauthors, and at most 5 coauthors on one paper" passes with C=5, M=4).
  (c) unchecked forms: ordinals ("ranked 2nd"; NumberPattern line 70), number words, negation, comparatives/superlatives, lowercase topic restriction ("on graph mining papers", also S3).
  (d) any number equal to a WORK_YEAR of the claim binds with no term (line 138).
  Tests cover only wrong digit, extra name, wrong window, swapped years, swapped subjects; team-size tests never use prose. Required: keep a draft only when built from template tokens (or longest-match masking, number-to-adjacent-term binding, reject ordinals/number words/negation/comparatives, fixed lowercase vocabulary; or never keep drafts for VERIFIED claims); tests for each case.
- **M2** A model draft can drop the eligibility filter from windowed assertions in a filtered answer; whole-window counts appear with no S3 filter sentence. ClaimVerifier.scala:249-252 (`forall` true on empty list); ClaimRenderer.scala:143-147 (sentences only from the assertion's own filters); Synthesis.scala:387-393 (decoder trusts model filters). RANK_POSITION protected by core rankPositionSupport; per-researcher metric claims not. Required: when `ctx.appliedFilters` is non-empty, require the applied filter on every windowed assertion of a subject in the filtered ranking, or always append the filter sentence from `ctx.appliedFilters`; model-draft test.
- **M3** Silent fallback when the requested metric has no stored value (safeguard 4). "What is the coreness of Zane Zito?" → COAUTHOR_BREADTH metric=CORENESS (QueryPlanner.scala:528-553); `CollaborationMetrics.named` picks `Profile ++ extra` (Stages.scala:433-444); no CORENESS fact when None (Evidence.scala:163); no reason code or note; the other six profile metrics are stated VERIFIED. Same for BRIDGE_RESEARCHERS with no BridgeMetric row (Stages.scala:462-499). T9 test (T9AdversarialSuite.scala:645-650) checks only "never 0". Required: INSUFFICIENT_EVIDENCE plus a fixed "not computed" note (RAG.md:745-750), at most PARTIALLY_SUPPORTED; tests. (Found by reading, not running.)

## MINOR (rag-engineer)
- m1 LLM planner path lacks the D1 protections: `LlmPlanner.decode` never sets `unappliedFilters` (QueryPlanner.scala:866-875); `RuntimeWorkflow.filterFor` keeps only the first filter (RuntimeWorkflow.scala:126-130); model `requiresFilterRestrictedMetric` trusted (QueryPlanner.scala:873); `uninterpretableFilters` grammar-only (692-693). Live-only path.
- m2 Audit omits the LLM planner's model ID, prompt version and token counts (QueryPlanner.scala:829-846; RuntimeWorkflow.scala:515-523; README:1549). Refused questions not audited (RAG.md:871-872).
- m3 Cut listings (neighbourLimit, supporting works) stay VERIFIED with only a note, no BUDGET_EXCEEDED (Stages.scala:942-946, 745-751), contradicting the stated policy (RuntimeWorkflow.scala:336-341; RAG.md:844-845).
- m4 `ResearcherResolver` marks a single link RESOLVED whatever its `identityStatus` (Stages.scala:206-260); confirm or document.

## NIT (rag-engineer)
- n1 `assume(cg.isDefined)` at VerifierSuites.scala:106 could silently skip a test.
- n2 `Prompt.render` sequential placeholder replacement (RuntimeArtifacts.scala:59-60): "{{FACTS}}" in question or data expands inside another block; neutralize `{{`.
- n3 plan parameters `researcherId` / `secondResearcherId` accepted (query-plan-v1.json:44-46; QueryPlanner.scala:744-749) but ignored (RuntimeWorkflow.scala:105-107).

## Gate and obligation checks
1. Ten stages present and wired offline (RuntimeWorkflow.scala:88-306; OfflineRuntime.scala:46-92); provider boundary lazy, nothing in main constructs BedrockConverseTransport, ModelSynthesizer or LlmPlanner; offline default (RuntimeSettings.scala:134). H9-1 met. PASS with findings.
2. Safeguards: exact filtered rankings PASS (deterministic), M2 (model path); FILTER_RESTRICTED_METRIC_UNAVAILABLE PASS; prose verification FAIL (M1); author vs coauthor PASS at assertion level, FAIL in prose (M1a); abstention PASS for identity and no surviving claim, FAIL for missing requested metric (M3).
3. N1 PASS (ClaimVerifier.scala:281); N2 PASS (289-291, 352-372); N4 PASS (297-322); N6 PASS (278-287; Stages.scala:575-592); N7 PASS (Synthesis.scala:342-359; Stages.scala:648-670).
4. Injection: no user text in query text PASS; D2 PASS; mutation refusal before LLM planner; prompts delimit data (n2 residual); closed schemas, JsonSchemaLite, ≤2 retries then verified fallback PASS.
5. Test independence PASS (T9Oracle imports only core IdEncoding and ClaimValues; R9-2 did not touch tests/**; 8 failed before, 78 passed after; no new ignores). Gaps: M1-M3 uncovered.
6. Audit, budgets, offline defaults, credentials, ownership PASS except m2, m3 (ownership check partial, no git access).
7. VERIFIED answers that would be unsupported: M1, M2 (model path), M3 (default path).

Still open (not the reviewer's): N3 (human gate), N5 (domain, post-R-P9 batch), N8 (factory-engineer), M4(a) and H9-2 ratification (human).

NEXT GATE: rag-engineer repairs M1-M3 with tests; orchestrator check; R-P9 follow-up (APPROVE); human gate.
