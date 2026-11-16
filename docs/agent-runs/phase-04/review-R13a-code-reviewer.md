# Review R13-a (code-reviewer, read-only): CD2 (2026-11-13)

**Verdict: REQUEST-CHANGES (text only).** 0 BLOCKER, 0 MAJOR, 1 MINOR, 1 NIT. Inside budget. No files written; no commands run.

Every R11, R11b-1 and R11b-2 item is fixed with a revert-sensitive test; the relaxation matches the D1 text; `ExactIdentifierOccurrence` rules unchanged (by reading); no ID formula, frozen example, negative, `field-sets.json` or vectors change (by file-time order and the orchestrator's HEAD comparison); §5.6, §5.8, §7.1, §9 true; `RecordTypes.All` order not depended on.

| ID | Owner | Finding |
|---|---|---|
| R13a-MINOR-1 | domain-engineer | `PersonRecord.scala:12-15` scaladoc still says claimed external IDs are in a work namespace and are each emitted as an `ExactIdentifierOccurrence`, contradicting `Validation.scala:1629-1632` and CONTRACTS.md:888-891. A producer following it (HP1) would emit occurrences the validator rejects. Text fix. |
| R13a-NIT-1 | domain-engineer | Claimed `openalex` I/S/T IDs also validate now; CONTRACTS.md:889 and §11.11 (:1765) name only `A`. Say "openalex with a letter other than W"; optionally test an `I` case. |

Disposition: routed to a short domain-engineer text fix (CD3) together with any R13-b findings for core; HP1's work order already states the rule explicitly (non-work claimed IDs never become occurrences).
