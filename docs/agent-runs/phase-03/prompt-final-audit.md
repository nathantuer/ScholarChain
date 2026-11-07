# Phase 3 final evidence reconciliation, audit, repair and morning handoff (verbatim, as given by the human on 2026-11-06)

# ScholarChain — Phase 3 Final Evidence Reconciliation, Independent Audit, Repair, and Morning Handoff

You are working in the ScholarChain repository at `~/ScholarChain`.

This is an extended, largely autonomous Phase 3 completion task. The human operator is going to bed and will review your results tomorrow. You should perform as much safe, authorized work as possible without requesting routine confirmations.

**Your objective is to leave Phase 3 technically complete, independently reviewed, thoroughly tested, accurately documented, and ready for human acceptance.**

Do not merely update one worksheet and stop. Follow the full workflow below, including evidence reconciliation, implementation inspection, necessary repairs, regression tests, independent review, documentation, and final readiness assessment.

## 1. Non-negotiable repository rules

Before modifying anything:

1. Read `CLAUDE.md`.
2. Read `docs/agents.md`, especially the agent delegation, verification, and orchestrator requirements.
3. Review the applicable `.claude/agents/` definitions and `.claude/hooks/`.
4. Inspect the current Phase 3 documentation, human gate, review reports, verification reports, contracts, fixtures, tests, and implementation.
5. Inspect the current Git status to understand existing changes.

Respect all existing project guardrails.

**Absolutely prohibited:**

- Do not run `git add`, `git commit`, or `git push`.
- Do not reset, clean, discard, or overwrite existing work.
- Do not rewrite Git history.
- Do not bypass hooks, agent restrictions, or verification requirements.
- Do not disable tests to obtain a passing result.
- Do not download complete DBLP, OpenAlex, Crossref, or ORCID datasets.
- Do not begin Phase 4.
- Do not introduce unrelated features or architectural changes.
- Do not fabricate source evidence, verification results, approvals, or citations.
- Do not mark human acceptance as granted.

You may inspect Git status and diffs without modifying repository history.

The human retains exclusive control over staging, committing, pushing, and final acceptance.

## 2. Existing Phase 3 baseline

Phase 3 has already undergone several implementation, repair, and review rounds.

Previously reported successful verification:

- `sbt -batch check`: 190 Scala tests passed.
- Python dataset tests: 215 passed.
- Manifest validation: successful.
- Four selected datasets, five candidates, and 21 referenced evidence records.
- A previous repair addressed D11, including the distinction between DBLP person-record identity and publication author mentions.
- Existing review and handoff files include:
  - `docs/agent-runs/phase-03/verification-integrated-04.md`
  - `docs/agent-runs/phase-03/repair-03-domain-engineer.md`
  - `docs/agent-runs/phase-03/review-report-04.md`
  - `docs/agent-runs/phase-03/summary.md`
  - `docs/agent-runs/phase-03/human-gate.md`
  - `docs/agent-runs/phase-03/h1-spot-check-worksheet.md`

Treat these as a historical baseline, **not as proof of the current working tree's correctness**.

Reinspect and rerun verification after any necessary changes.

## 3. Reconcile newly verified external evidence

The human has manually visited official sources and inspected the following evidence.

Record these findings accurately, with their exact source URLs, relevant claims, and appropriate verification status.

### DBLP licensing

Official source:

`https://dblp.org/xml/README.txt`

The human inspected the legal text.

Confirmed:

- DBLP metadata is released under CC0 1.0.
- The page also describes an ODC-BY 1.0 alternative.
- The daily XML dump and persistent release information must be distinguished from monthly archived snapshot releases.

### DBLP monthly snapshots

Official source:

`https://drops.dagstuhl.de/entities/collection/10.4230/dblp.xml`

Confirmed:

- The collection provides archived DBLP XML releases.
- The November 2026 release is identified by DOI `10.4230/dblp.xml.2026-11-01`.
- Do not confuse the collection's publication date with an individual snapshot's release date.

### OpenAlex API authentication

Official source:

`https://help.openalex.org/api/authentication/`

Confirmed from the page inspected by the human:

- Basic API access without an API key is supported under documented conditions.
- API-key requirements apply to cursor paging beyond the first page.
- The page documents a no-key rate limit of 10 requests per second.

Preserve any nuances and limitations stated by the source.

### OpenAlex snapshot manifest

Official source:

`https://openalex.s3.amazonaws.com/data/jsonl/manifest.json`

The human inspected the manifest.

Observed:

- Manifest date: `2026-10-14`
- Total record count: `586176148`
- Total content length: `755513952946`
- Works record count: `464765485`
- Works content length: `675298563638`

Preserve units exactly. Do not confuse bytes with compressed download sizes.

Do not download the snapshot.

### Crossref REST API

Official source:

`https://www.crossref.org/documentation/retrieve-metadata/rest-api/`

The human inspected the official documentation.

Confirmed:

- Crossref offers a publicly accessible REST API.
- No sign-up is required.
- Results are available in JSON.
- Most metadata is freely reusable.
- Some abstracts may remain subject to publisher or author copyright.

Do not characterize all abstracts as CC0 or unrestricted.

### Crossref 2026 public data file

Official source:

`https://www.crossref.org/blog/2026-public-data-file-now-available/`

The human inspected the official article.

Confirmed:

- Article title: `2026 public data file now available`
- Article publication date: March 17, 2026
- Nearly 180 million metadata records
- 208 GB compressed
- JSON Lines format
- Some abstract reuse restrictions

Important: The article publication date is not automatically the exact snapshot creation date.

### ORCID annual public data file

Official source:

`https://info.orcid.org/what-is-orcid/services/annual-data-files/`

The human inspected the official page.

Confirmed:

- ORCID releases its Public Data File at least annually.
- The file contains publicly available registry information at the time of creation.
- The Public Data File is released under CC0 1.0.
- ORCID also publishes recommended community norms for using the data.

Do not invent a specific release date that the page does not establish.

## 4. Critical new DBLP XML discovery

This section is especially important.

The human manually inspected two official DBLP XML sources that expose a meaningful difference.

### Source A: DBLP bulk XML DTD

`https://dblp.org/xml/dblp.dtd`

The inspected DTD, dated May 10, 2023, declares the following optional attributes for an `author` element:

- `aux`
- `bibtex`
- `orcid`
- `label`
- `type`

It does **not** declare `pid` as an `author` attribute.

The DTD also defines person records with required `key` attributes.

### Source B: DBLP person-page XML export

`https://dblp.org/pid/00/1.xml`

The human inspected a real person-page export for Michael Ley.

Observed examples include:

`<dblpperson name="Michael Ley" pid="00/1" n="32">`

`<person key="homepages/00/1" mdate="2026-08-17">`

`<author pid="00/1">Michael Ley</author>`

Publication records within that export also include author elements carrying `pid` attributes.

The export includes examples of disambiguated names such as `Alexander Weber 0001` and `Peter Luksch 0002`.

### Required interpretation

Do not flatten these observations into a single inaccurate claim.

The evidence establishes:

1. The inspected bulk XML DTD does not declare a PID attribute on author elements.
2. The inspected person-page XML export does contain author PID attributes.
3. DBLP person-record keys can use `homepages/<pid>`.
4. PID-based links may be explicit in some source formats.
5. Name equality and PID equality are different forms of evidence.
6. A shared author name is not, by itself, proof of shared person identity.
7. Disambiguation suffixes and alternate names must not be casually stripped or treated as equivalent.

The evidence does **not** establish that every DBLP author mention has a PID or that no DBLP author mention ever has a PID.

### Required investigation

Review the entire Phase 3 implementation and documentation for assumptions contradicted by this distinction.

In particular, inspect:

- Stable source-record identifiers.
- DBLP person-record identifiers.
- Author mention representation.
- Author-to-person linking logic.
- Match decision fixtures.
- Feature names and descriptions.
- Evidence records and provenance.
- Validators.
- Scala models and contracts.
- Tests and documentation.
- D11 repair assumptions.
- Any statements implying that exact author-name matches prove PID identity.

Determine whether the current implementation correctly distinguishes:

- A DBLP person entity.
- A DBLP person record.
- A publication author mention.
- A PID explicitly supplied by a source.
- A name-based candidate match.
- A verified identity match.

If the current Phase 3 scope does not include parsing person-page exports, do not silently expand the ingestion scope. Instead, ensure that the contracts and documentation distinguish supported formats and do not make universal claims about all DBLP XML.

## 5. Decide whether another repair is necessary

Do not automatically rewrite code just because new evidence exists.

First, perform an impact assessment.

Classify each finding as:

- No change needed.
- Documentation correction.
- Fixture correction.
- Validation improvement.
- Test improvement.
- Necessary implementation repair.
- Deferred to a later phase.

If a repair is justified and within Phase 3 scope:

1. Make the smallest coherent change.
2. Preserve existing contracts wherever possible.
3. Explain any contract change.
4. Add regression coverage.
5. Avoid weakening existing protections.
6. Preserve stable ID determinism.
7. Ensure frozen fixtures remain internally consistent.
8. Update all directly affected documentation.

Do not manufacture a PID-equality feature when the underlying source does not provide PID evidence.

If a DBLP PID is explicitly present in a supported input format, it may be represented as source-backed identity evidence, but only with a clear provenance trail.

Do not conflate an explicit PID with a PID inferred from an exact name match.

## 6. Delegate independent review where supported

Use the existing approved agent workflow from `docs/agents.md`.

Where supported, delegate focused tasks to the appropriate existing agents, such as:

- Domain and data-model review.
- External evidence and provenance audit.
- Stable identifier contract audit.
- Security and validation review.
- Regression test coverage review.
- Independent final reviewer.

Follow the established orchestrator rules.

The orchestrator must independently rerun the required verification after delegated work, including `sbt -batch check` where applicable.

Do not let a repairing agent be the sole authority that declares its own repair correct.

If delegation is unavailable, perform the checks directly and document that limitation.

## 7. Perform a complete Phase 3 consistency audit

Inspect the Phase 3 deliverables as a whole.

Check for:

- Contradictory dataset metadata.
- Unsupported license assertions.
- Confusion between announcement dates and snapshot dates.
- Confusion between API access and bulk-download permissions.
- Incorrect source format assumptions.
- Incorrect or missing provenance.
- Misleading identity-match evidence.
- Inconsistent stable identifiers.
- Broken cross-references.
- Outdated fixture descriptions.
- Duplicate or conflicting documentation.
- Placeholder values represented as facts.
- Tests that assert unsupported real-world behavior.
- Validation logic that accepts impossible evidence combinations.
- Unnecessary scope expansion.
- Missing human-gate disclosures.
- Stale review findings that should now be resolved or reclassified.

Verify that the selected dataset manifests, evidence records, frozen fixtures, Scala contracts, and tests agree with one another.

Pay particular attention to D11 and any later changes derived from it.

## 8. Run full verification

After completing any repairs, run the appropriate complete verification suite.

At minimum, where applicable:

- `sbt -batch check`
- The full Python dataset test suite
- Dataset manifest validation
- Frozen fixture validation
- Stable ID regression tests
- Any new DBLP identity-format regression tests
- Relevant documentation or evidence consistency checks

Use the actual repository commands and documented test workflow.

Report:

- Exact commands.
- Exit codes.
- Test counts.
- Failures, if any.
- Fixes made.
- Remaining limitations.

If tests fail, investigate and repair in-scope problems before stopping.

Do not claim a pass without actually running the command.

## 9. Update Phase 3 documentation

Update the appropriate existing documents, especially:

- `docs/agent-runs/phase-03/h1-spot-check-worksheet.md`
- `docs/agent-runs/phase-03/human-gate.md`
- `docs/agent-runs/phase-03/summary.md`

Also update any affected evidence records, implementation documentation, contracts, fixtures, or tests.

Preserve the historical review reports rather than rewriting past conclusions as though they were always correct.

Create a new dated audit or review report if necessary.

For each external verification claim, record:

- Source URL.
- Exact supported claim.
- Whether the human inspected it.
- Whether it was additionally verified by an agent.
- Any caveat.
- Any implementation impact.

**Do not mark human verification complete for sources the human did not inspect.**

The human has inspected the specific sources listed in sections 3 and 4.

For remaining optional checks, such as OpenAlex's separate license text, you may independently inspect official sources and record the results as agent-verified. Do not relabel them as human-verified.

## 10. Preserve the human acceptance gate

The existing D1–D12 decisions have been discussed and agreed to in principle.

That is not equivalent to final human signoff.

Update the human gate to distinguish:

- Technically completed work.
- Verified external evidence.
- Outstanding evidence caveats.
- Remaining human decisions.
- Stable ID contract approval.
- Final Phase 3 acceptance.

Do not mark D1–D12 finally approved without explicit human confirmation.

Do not mark Phase 3 accepted.

Do not enable full dataset retrieval.

Do not create a Phase 4 implementation plan that silently authorizes execution.

## 11. Independent final review

After repairs and verification, conduct a final independent review of the current working tree.

The reviewer should answer:

1. Are the DBLP identity assumptions now supported by the actual evidence?
2. Are the source-format distinctions accurately documented?
3. Are stable identifiers deterministic and internally consistent?
4. Are fixtures and tests free from fabricated identity evidence?
5. Are dataset metadata and licensing claims properly sourced?
6. Are all Phase 3 deliverables complete?
7. Is the repository technically ready for human acceptance?
8. What exactly remains for the human to decide?
9. Are there any unresolved blockers?
10. Is it safe to proceed to a human-controlled commit after approval?

If a new blocking defect is found, repair it if safely possible and rerun the necessary tests and review.

Avoid endless review loops over stylistic or speculative issues. Distinguish actual blockers from optional improvements.

## 12. Produce a clear morning handoff

Create a concise but thorough final handoff document in:

`docs/agent-runs/phase-03/morning-handoff.md`

Include:

### A. Executive summary
What was accomplished and the current Phase 3 readiness status.

### B. DBLP discovery
What the DTD says, what the person-page export says, and how the project now handles the distinction.

### C. Changes made
Files changed and the reason for each meaningful change.

### D. Verification
Commands, results, exit codes, and test totals.

### E. Independent review
Reviewer conclusions and any outstanding concerns.

### F. Human decisions
The exact remaining approvals required to close Phase 3.

### G. Git handoff
Current Git status and a summary of changed files.

Do not stage or commit anything.

### H. Recommended next step
A short, concrete sequence for the human to review and accept Phase 3, followed by human-controlled Git operations.

## 13. Work autonomously within the approved boundaries

The human will be away for several hours.

Do not stop after the first successful subtask.

Continue through the entire authorized workflow unless:

- A real security boundary blocks you.
- A required permission is unavailable.
- An operation would violate project guardrails.
- A genuinely consequential decision requires human authorization.
- A blocker cannot be resolved safely.

If an external URL cannot be accessed, use the human-provided observations above with clear attribution, mark direct agent verification unavailable, and continue with other tasks.

Do not repeatedly ask for permissions for optional website checks. Skip inaccessible checks and document them.

Do not treat lack of access to an optional website as a reason to abandon implementation review, testing, or documentation.

Do not keep running unnecessary tests indefinitely once the working tree is stable and verification is complete.

## 14. Final terminal response

When finished, give the human a readable summary covering:

1. What you completed.
2. Whether the DBLP discovery required code changes.
3. How many files changed.
4. Exact test results.
5. Whether independent review passed.
6. Whether Phase 3 is technically ready for acceptance.
7. Any remaining blockers.
8. What the human should do tomorrow.

Finish with this explicit statement:

**"No files were staged, committed, or pushed. Phase 3 final acceptance remains with the human operator."**

Proceed now. Follow the project's existing agent workflow and complete as much of this authorized Phase 3 finalization process as possible.
