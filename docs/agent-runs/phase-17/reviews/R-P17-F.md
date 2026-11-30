# Review R-P17-F: final independent review (code-reviewer, read-only), returned about 14:19 CST, 2026-11-30

The orchestrator transcribed the content.

- **Verdict:** REQUEST-CHANGES. Four blocking items: B1-B3 are text edits, and B4 is the human's tag.
- **Commands run:** none (Read, Grep, Glob).
- **Tests:** not run. The reviewer is read-only; §8.2 still applies.

## Part 1: replay and catalog deduction (FACTORY-REPLAY-INSUFFICIENT −2.00, FACTORY-09)

**Agent catalog** (assignment :818): PRESENT, README:137-173.
- All 18 agents appear, plus the orchestrator.
- Every required column is present: name, purpose, paths, tool fence, prerequisites, example instruction, verification command, and report fields.
- The tools match the `tools:` lines, and the paths match docs/agents.md §3. The sbt project names are real.
- Weak spots: code-reviewer has "none" as its verification command, and incident-responder has "none automated". Both are explained.

**"Reproducing the agentic workflow"** (:820-834): PRESENT, README:175-228. All 11 steps map. Step 2 is incomplete (B1) and step 5 is partial (S1).

**Bounded exercise** (:836): PRESENT, README:230-253 (replay of St14-2). There is a gap (S2).

**Version record** (:816): PARTIAL (B1).

**External tools** (:838): PARTIAL (S1).

## Blocking

- **B1.** The version record lacks Scala 3.3.9, the build's sbt 1.13.1, the AWS CLI 2.38.4, and the model configuration (claude-opus-5-5; no `model:` keys). Owner: documentation-engineer.
- **B2.** Stale statements contradict the commit set:
  - releases/ "only .gitkeep": README:363 and :537;
  - incidents "queued": README:443-445, :511 and :562, threat-model:60-62, final-report:453-455;
  - commit.txt "missing": README:490-491 and evidence-index:38-39;
  - re-review "queued": README:546.

  Owners: documentation-engineer and the orchestrator.
- **B3.** `phase-17/verification/fresh-clone-check.md` is missing but linked from six places. Owner: orchestrator.
- **B4.** No final tag. The grader clones at the submitted tag (Student Guide p.1; assignment :3011). Owner: human.

## Should fix

- **S1.** External-tool availability checks: Docker, uvx, `/mcp`, the read-only AWS profile and WebFetch. Also add `/memory`, `/hooks`, `/agents` and `/mcp` to step 5. Owner: documentation-engineer.
- **S2.** Bounded exercise:
  - St14-2 Part 2 needs private data, so a grader's replay will skip it;
  - give the expected selftest result as observed at a51883b;
  - the "0 failures" at 985e03c is unverified;
  - add the `git show` alternative;
  - the archived St14-2 report has no §7 labels.

  Owner: documentation-engineer.
- **S3.** These records imply a prior G-F8 approval: README:437, cleanup-evidence:68, INC-01:141 and :164, release-record:123 and :139, runbook:105. Owners: the respective owners.
- **S4.** INC-01:71 attributes 26 creates to the batch-9 apply (that was the unapplied batch-8 plan b0b5b17a). INC-01:59 does not name the applied plan 65849ca3. Owner: incident-responder.
- **S5.** README:434 and :512-513 say the teardown "overran the 02:15 hard start". Batch 5 started at 01:46, and cleanup was verified at 03:03, within the 03:15 target. Owner: documentation-engineer.
- **S6.** F17-11 omits the missing phase-06 prompt. Owner: orchestrator.

## Part 2: accuracy, passed

- The four categories are kept separate.
- The register numbers match: 5,483; 255,699; 432 and 6/6; the digest; destroy counts 21, 3+5, 19, 16 and 60; 03:03; USD 6-7 provisional; path B 69 units and 5/5.
- 29,300 vs 255,699 is labelled [unverified].
- The incident records, the release record and the cleanup evidence agree, except for S3 and S4.
- No PENDING markers remain. The HUMAN TODOs are only the email, the tag and the video.
- 24 README links were spot-checked and resolve. The only broken target is B3.

## Part 3: security of the new files, clean

- **12-digit numbers:** the only hit is a run-ID tail at data-lineage:26.
- **Not found:** keys, tokens, ARNs with an account, endpoints, and resource IDs.
- **Not an endpoint:** `common.sh:142` contains the service principal `ec2.amazonaws.com`.

## Notes

- **N1.** README:52 says every root except base was destroyed. foundation was outputs-only and emr-run had nothing to destroy.
- **N2.** cleanup-evidence:78 states the snapshot claim as fact; it is an inference.
- **N3.** The St14-2 report has no §7 labels.
- **N4.** No relevant files are changed, so the marker should be unaffected, but §8.2 still applies.

**NEXT GATE:** repairs, then a focused re-check, the orchestrator's `sbt -batch check`, and the human's gate, commit and tag.
