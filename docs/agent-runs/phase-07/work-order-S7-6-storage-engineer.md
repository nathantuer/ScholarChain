# Work order S7-6: storage-engineer, record human decision H7-4 in STORAGE.md (documentation only)

Budget: 20 minutes. Edit `modules/storage/STORAGE.md` only, with the Edit tool. No code, test or
configuration change; no sbt run is needed (Markdown under `modules/` other than the §8.1 rule-2 list
is not a relevant file). No AWS calls, no Terraform, no Git writes. Report with the
`docs/agents.md` §7 contract.

Human decision H7-4 (2026-11-23), verbatim: "Approve the existing strict failure behavior for
malformed or unresolved mentions. Do not change the loader's implementation merely to adopt
skip-and-report behavior. Document the distinction from Phase 6's tolerated integrity violations."

1. In §4.2 (around lines 888-897) and §15.2 (around lines 1947-1953), replace "open human decision"
   wording with: decided by the human (H7-4, 2026-11-23): strict failure is the approved policy;
   skip-and-report is not adopted.
2. State the distinction plainly: Phase 6 *tolerates* `MENTION_WITHOUT_WORK` and
   `MENTION_WITHOUT_RESEARCHER` (it records them as integrity violations and still completes the
   graph run, because the graph's researcher-level outputs stay valid), whereas the entity-link
   load is *strict*: any mention without exactly one `RESOLVES_TO` edge, or otherwise malformed,
   fails the whole load with `VALIDATION_FAILED` (`MENTION_WITHOUT_RESOLVES_TO` and the other
   reasons) before any write, so the runtime lookup table is never partial. Operators check the
   Phase 6 violation counters before running `load-entity-links`; a run with such violations needs
   an upstream fix (or a new human decision) before its entity links can be loaded.
3. Change nothing else. Keep Markdown out of Bash command text.

Report the exact lines changed.
