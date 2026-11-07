# Repair work order: dataset-engineer, Phase 3 dispatch 05

**Owner:** dataset-engineer. **Scope:** `datasets/**` only. **Input:** `docs/agent-runs/phase-03/review-report-01.md` (code-reviewer, REQUEST-CHANGES), and the shared contract amendments A1 (S3a, snapshot labels) and A2 (normalized source record IDs) in `docs/agent-runs/phase-03/shared-contract.md`. Read both, and the code they cite, before changing anything. domain-engineer repairs `modules/core/**` in parallel against the same amendments. All P9 and size rules from your first work order still apply.

## Required repairs

1. **H1, approval gate.**
   - Remove the `--approvals-root` CLI option. Inject the approval root only through a Python function parameter in tests. No CLI flag or environment variable may move it.
   - Replace the substring check with a structured, exact-match record. An approval file under `docs/agent-runs/` holds these lines, each exactly once, in a fenced block or as plain lines:
     - `p9-approval: v1`
     - `url: <exact URL>`
     - `max-bytes: <integer>`
     - `approved-by: <name>`
     - `approved-on: <YYYY-MM-DD>`
   - The `url` value must equal the request URL exactly (not a substring), and the remote size must be at most `max-bytes`.
   - The approval file must be tracked in git and unmodified against `HEAD`: check with `git ls-files --error-unmatch <file>` and `git diff --quiet HEAD -- <file>`. Only a file the human has committed counts, because agents never commit.
   - Make every failed check refuse with a clear message.
   - Add tests that refuse:
     - the old substring forms, including "NOT <token>" and a URL that is a prefix of a longer one;
     - an untracked file;
     - a modified tracked file;
     - a size above `max-bytes`;
     - a missing field.
   - The tests must use a temporary git repository, not this repository's history.
   - Single-use approvals stay a human question; do not implement them.
2. **M2, snapshot labels (A1).** Record a label for every dataset and every committed real sample, following S3a: `api-<date>` for single-record API samples, and `rolling-<date>` for the DBLP head range read. In the manifest, record the mapping from the publisher's release name to the label. A release that is still unpinned keeps `snapshot: null`, with status `unresolved`. A committed sample's own label is never null. Teach the validator the S3a pattern and test it.
3. **M1, schema notes (A2).** For each source, name the raw field and the normalized form that core stores, citing core's `modules/core/CONTRACTS.md` §2. Do not redefine the normalizer. In particular, `schemas/openalex.md:49` must say that the bare ID is stored, not the URL form.
4. **M5, staging.** Until the human decides where approved full retrievals go:
   - full mode must refuse to write unless its destination is already git-ignored (`git check-ignore -q <dest>` succeeds). Today it is not, so full mode fails closed with a message pointing to the open human decision;
   - do not add any `.gitignore` rule; that file is build-engineer's;
   - record the decision as open in the manifest.
5. **M6, resume safety.** Store the ETag or Last-Modified value of the first response with the `.part` file. Resume only with `If-Range` (or an equivalent validator check). Restart from zero when the validator differs or is missing. Test the changed-remote case with the stub fetcher.
6. **M7, evidence.** For each fact marked `verified`, keep an evidence record under `datasets/evidence/<source_key>/`. Use YAML or JSON with:
   - the URL;
   - the retrieval date;
   - the HTTP status;
   - the byte size and SHA-256 of the body exactly as `curl` received it;
   - a short verbatim excerpt (at most about 300 characters) that supports the fact.

   Each verified fact in the manifest references its evidence record. Do not commit full copies of third-party pages. Re-fetch the pages with size-checked `curl`. Any fact for which you cannot obtain such evidence must be downgraded to `pending_verification` or `unresolved`. The validator checks that every verified fact has an existing evidence record. Do not use WebFetch output as evidence, because it is processed text, not the bytes the server sent.
7. **L1:** make the DOI syntax in `parsers.py` match core's rule (CONTRACTS.md §2, `Namespaces.scala`), and test the sub-registrant form.
8. **L2:** make the privacy text accurate for what the samples actually contain (raw affiliation strings and real ORCIDs in the OpenAlex and Crossref samples). Do not change the samples; minimization is a human decision.
9. **L3:** make the documented OpenAlex full-retrieval command consistent with `full_urls`, or remove it.
10. **L4:** require `--out` explicitly in sample modes, or make the default path depend on `--select`, so that a default run never overwrites a different committed sample. Test it.
11. **L5:** re-check every redirect target (https only, and an allowed host) or disable redirects. Test it.
12. **L9 (data side):** in `schemas/dblp.md`, document where a DBLP person PID can come from: the person records (`homepages/…`), linked by the exact name string including any disambiguation suffix. State that a publication mention carries no PID.
13. **N3:** use one license wording for DBLP everywhere. Take `checked_on` from an argument or the run date, never a hardcoded literal.
14. **N6:** document the ISNI-range risk of the synthetic ORCID iDs in the manifest. Change the iDs only if you find a documented range that is reserved for testing.

## Verification

Rerun the validator, the full unittest suite (`python3 -B -m unittest discover -s datasets/tests -v`) and every idempotency rerun you changed. Paste exact outputs and counts. Then run `sbt -batch check` once. domain-engineer may be running sbt: if you hit "Address already in use", "server is already booting" or "inputs changed", wait and rerun once, and report it. The orchestrator reruns everything itself (§8.2). Do not stage, commit or push.

## Report

Use the report contract (`docs/agents.md` §7), with one line per finding ID: fixed, or not fixed with the reason. Include a list of every external request you made.
