# Work order R12: code-reviewer, review of DS1 (ORCID fixture corrections, R4-MINOR-4) and HX1 (Hadoop test alignment)

**Read-only.** Owner: code-reviewer. **Budget: 45 minutes, hard.** At 40 minutes, stop and write the report with whatever is checked (partial coverage table). Dispatched after the orchestrator's `sbt -batch check` passed (hash in `DS1-report-and-verification.md`). No editing agent runs.

Inputs: `decision-register.md` ("D1 decisions", item 5), `decision-package-D1.md` ("ORCID fixture conflict"), `work-order-DS1-dataset-engineer.md`, `work-order-HX1-hadoop-engineer.md`, `DS1-report-and-verification.md`, CONTRACTS.md §2 (the `orcid` and `doi` rules), `review-R4-code-reviewer.md` (MINOR-4).

Scope: `datasets/samples/orcid/phase4/**`, `datasets/samples/openalex/phase4/malformed/**`, `datasets/samples/crossref/phase4/malformed/**`, `datasets/samples/crossref/malformed/**`, `datasets/dataset-manifest.yaml`, `datasets/scripts/{parsers.py,make_phase4_fixtures.py,make_synthetic_samples.py}`, `datasets/tests/test_phase4_fixtures.py`, `datasets/schemas/{phase4-fixtures.md,orcid.md,crossref.md,openalex.md}`, and the two Hadoop tests `SourceNormalizerSuite.scala`, `SourcePipelineSuite.scala`.

Check:
1. No fixture lists as malformed a value that core §2 accepts (lower-case `x`, `doi:` prefix); every malformed record has exactly one real defect under core §2; the non-canonical fixture is valid after normalization.
2. The `parsers.py` normalization steps match core §2 exactly (no broader or narrower stripping or casing).
3. R4-MINOR-4: the new OpenAlex and Crossref records have only an invalid author ORCID; the Hadoop tests assert the keep-the-work path.
4. HX1: every changed assertion is explained by the new records; nothing else weakened (in particular the gzip determinism change).
5. Fixtures synthetic and labelled; manifest and sidecars consistent; the generators reproduce the committed bytes.

Output: verdict APPROVE / REQUEST-CHANGES / BLOCKED-ON; findings with `file:line` and owner; coverage table; the `docs/agents.md` §7 contract.
