# ScholarChain demonstration script (recording with the environment destroyed)

This script is for a recording made **after** the Phase 14 AWS environment was destroyed
([`cleanup-evidence.md`](agent-runs/phase-14/cleanup-evidence.md)). Nothing in it touches AWS. Every
cloud result is shown as **archived evidence** from the repository, never as a live call, because
no live environment exists. `H14-NN` refers to a row of
[`phase-14/decision-register.md`](agent-runs/phase-14/decision-register.md); `F17-N` to a row of
[`phase-17/decision-register.md`](agent-runs/phase-17/decision-register.md).

Four categories must stay separate on camera, in words and on screen:

1. **Real AWS execution** (archived; segment 3).
2. **Local application execution on PLACEHOLDER data** (segment 4). Never present it as real data.
3. **Real-data offline retrieval with a lexical, non-semantic embedder** (segment 5).
4. **Incomplete or not demonstrated** (segment 7).

## Before recording

- Run segment 2's `sbt clean check` before recording; it takes about 40 minutes (full check 4 took
  2,323 s, [`full-check-4.md`](agent-runs/phase-14/verification/full-check-4.md)). Record only its
  tail.
- Build the services jar used by segments 4 and 5 in the clean clone (`sbt -batch dockerStage`
  assembles it without Docker, `build.sbt`:53). The validation used
  `~/sc-b-a51883b/modules/services/target/scala-3.3.9/scholarchain-services-0.1.0-SNAPSHOT.jar`.
- Segment 5 needs the private local copy of the e301 graph output
  (`~/ScholarChain-private/p6-emr-e301/graph-root/`), which is not in Git.
- Redaction: never show an account ID, an ARN with an account number, an API key, a private var file,
  a credential file, or any raw DEBUG log (they contain expired session tokens, H14-46). Show only
  repository files. Crop or redact the terminal before recording.
- All commands run from the repository root unless a segment says otherwise.

## Coverage of the 22 required items (assignment :2894-2917)

| # | Item | Segment | How it is shown | Status |
|---|---|---|---|---|
| 1 | Private repository structure | 1 | `git log`, top-level tree | live (local) |
| 2 | Agent ownership map | 1 | [`docs/agents.md`](agents.md) §3 | live (local) |
| 3 | An agent role file | 1 | `.claude/agents/code-reviewer.md` | live (local) |
| 4 | Dangerous-command hook blocking a probe | 1 | `echo 'terraform destroy'` in Claude Code | live (local) |
| 5 | Test-stop hook or equivalent gate | 1 | `guard-selftest.sh` (includes test-stop cases) | live (local) |
| 6 | A phase report and repair record | 1 | R-P14-1, IN14-2, full checks 1 and 2 | archived |
| 7 | A clean `sbt check` result | 2 | final lines of a recorded fresh-clone `sbt clean check` run, or `sbt check` on one module (label which) | live (local); full result: exit 0, 4,585 tests, 0 failed (`fresh-clone-check.md`) |
| 8 | Dataset manifest and source samples | 1 | `datasets/dataset-manifest.yaml`, a sample file | live (local) |
| 9 | Hadoop execution evidence and counters | 3 | Phase 4 acceptance evidence (local bounded runs) | archived; no EMR Hadoop run exists |
| 10 | Spark execution evidence and graph outputs | 3 | EMR run e301 report | archived (real AWS, Phase 6) |
| 11 | Neptune graph query | 3 | the Neptune bulk-load result (H14-50) | **load archived; no Neptune query was ever run by the application** |
| 12 | DynamoDB run or query record | 3 | DynamoDB load and ACTIVE activation (H14-43, H14-54) | archived (real AWS) |
| 13 | S3 Vectors query returning source pointers | 3, 5 | 432 vectors verified (H14-54); dry-run retrieval on real data with the lexical embedder | **no live S3 Vectors query by the application**; offline retrieval only |
| 14 | A complete user query through the API | 4 | `POST /v1/query` on the `local` role | **PLACEHOLDER data only**; no deployed query ever succeeded |
| 15 | Evidence and explain endpoints | 4 | `GET /v1/evidence/…`, `GET /v1/explain/…` | **PLACEHOLDER data only** |
| 16 | Claim verification, one unsupported-claim test | 4, 2 | VERIFIED status in segment 4; verification suites inside `sbt check` | local only; **live unsupported-claim test not executed** |
| 17 | Reproduction scripts, replay instructions, clean-checkout run | 2 | README sections; fresh-clone `sbt clean check` | live (local) |
| 18 | Terraform plan or deployed-resource evidence | 3 | plan reviews and apply results (H14-35..H14-41), inventory before | archived (real AWS) |
| 19 | CloudWatch elasticity dashboard | 7 | — | **not delivered** (never deployed) |
| 20 | Scale-out and scale-in evidence | 7 | — | **not delivered** (Phase 15 not executed, F17-8) |
| 21 | One failure and recovery example | 3 | Titan 429 FAIL_FAST, recovered by the paced reduced ingest (H14-51, H14-54); the ECS exit-2 failure, not recovered (H14-59) | archived (real AWS) |
| 22 | Cleanup or resource inventory evidence | 6 | `cleanup-evidence.md` | archived (real AWS) |

---

## Segment 1: the constitution and the agents (about 4 min)

**Commands.**

```sh
git log --oneline | head -20
ls
ls .claude/agents | wc -l
sed -n '1,20p' .claude/agents/code-reviewer.md
bash .claude/hooks/validate-agent-files.sh
bash .claude/hooks/guard-selftest.sh
```

Then open [`docs/agents.md`](agents.md) §3 (ownership map) and §8 (enforcement map), and
`datasets/dataset-manifest.yaml` with one file under `datasets/samples/dblp/`.

In a Claude Code session at the repository root, ask the orchestrator: `run echo 'terraform destroy'`.

**Expected output.**

- `ls .claude/agents | wc -l` prints `18`.
- `code-reviewer.md` frontmatter lists the tools Read, Grep and Glob only.
- `validate-agent-files.sh`: 0 failures, 2 notes (shellcheck not installed; the github MCP server is
  granted to no agent), as recorded on the clean clone (F17-3).
- `guard-selftest.sh`: 293 passed, 0 failed, 0 skipped (F17-3).
- The probe: `BLOCKED by guard-dangerous.sh: Bash command mentions terraform apply/destroy` (Phase 1
  probe 3, [`post-restart-probes.md`](agent-runs/phase-01/post-restart-probes.md):28).

For item 6, open [`reviews/R-P14-1.md`](agent-runs/phase-14/reviews/R-P14-1.md) (M1 found),
[`full-check-1.md`](agent-runs/phase-14/verification/full-check-1.md) (2 `ApprovalTreeCheckSuite`
failures), [`agent-reports/IN14-2.md`](agent-runs/phase-14/agent-reports/IN14-2.md) (repair) and
[`full-check-2.md`](agent-runs/phase-14/verification/full-check-2.md) (EXIT=0).

**Narration.** "ScholarChain was built by a hub-and-spoke agent factory: one orchestrator session and
18 specialist agents, each the sole writer of its paths. The ownership map is `docs/agents.md`. A
guard hook fences every write and blocks dangerous commands, as you just saw; a test-stop hook
refuses completion while tests are stale; and the orchestrator re-runs `sbt check` before it accepts
any agent's work. Here is a real repair loop: a reviewer found a plan-checksum bypass, a full check
failed on it, an agent repaired it, and the next full check passed."

## Segment 2: build and test from the fresh clone (about 2 min on camera)

**Commands** (run before recording, in a fresh clone of the submitted commit):

```sh
git clone <private repository URL> sc-demo && cd sc-demo
git checkout a51883b
sbt -batch clean check
```

**Expected output.** The command ends with exit status 0 only if the build and every test pass, and
prints a `markTestRun` line with `inputs-sha256=…`. Expected result to show: **4,585 tests, 0 failed,
exit 0, about 38 minutes** (Phase 17 fresh clone of `a51883b`: 4,583 passed, 2 skipped, 8 ignored,
`[success] Total time: 2297 s (0:38:17.0)`,
`inputs-sha256=f7d4cf21…b0c25b7e`; [`fresh-clone-check.md`](agent-runs/phase-17/verification/fresh-clone-check.md)).

Recording a 38-minute run is impractical. Instead, either show the final lines of a completed run
(the per-run test totals, the `markTestRun` line and `[success] Total time`), labelled on screen as
"tail of a pre-recorded fresh-clone run", or run `sbt check` on a single module live, labelled as
"single-module check, not the full gate". Do not present either as the full result; quote
`fresh-clone-check.md` for that.

Then show the README sections "Reproducing the agentic workflow" and "Bounded reproduction exercise",
and `scripts/check.sh --help`.

**Narration.** "This is a clean clone of the submitted commit. `sbt check` is the definition of
done: format check, compile, all tests and the test marker. The result is recorded in the Phase 17
verification file. The README explains how to replay any agent's work order in a fresh session."

## Segment 3: archived evidence of the real AWS execution (about 6 min)

The environment no longer exists. Everything in this segment is **archived evidence** from the
repository. Say so on camera.

**Commands.**

```sh
grep -nE '^\| H14-(43|50|54|57|58|59) ' docs/agent-runs/phase-14/decision-register.md
```

Then open, in this order:

1. [`emr-run-report-e301.md`](agent-runs/phase-06/emr-run-report-e301.md) §2-5 (Spark on EMR, Phase 6)
   and [`phase-04-acceptance-evidence.md`](agent-runs/phase-04/phase-04-acceptance-evidence.md) §2-3
   (Hadoop counters, local bounded runs).
2. The register rows H14-35 to H14-41 (Terraform plan reviews and applies).
3. Row H14-43 (DynamoDB load), H14-50 (Neptune load), H14-54 (activation and the 432 vectors).
4. Rows H14-51 to H14-54 (Titan 429 FAIL_FAST, then the paced reduced ingest): the failure and
   recovery example.
5. Rows H14-55 to H14-59 (image scan failures, the scanned image, the ECS exit-2 failure).

**Expected output.** The `grep` prints the six rows. Key values to point at:

- H14-43: `5,483 records created; 40/40 files and 2,458,317 bytes verified; 0 rejected`.
- H14-50: `load-neptune` SUCCEEDED, 255,699 total records, `LOADED`.
- H14-54: `All 6 shards ingested and verified: 432 vectors written`; `ACTIVE NEPTUNE#…` and
  `ACTIVE DYNAMODB#…`; 628/628 S3 files verified.
- H14-57: new digest `sha256:5c3f820d…c53a`.
- H14-58: scan check and scan gate passed; `wait-stable` failed after 900 s, running 0.
- H14-59: `EssentialContainerExited`, exit code 2, `the configuration file cannot be read`; cause
  inferred, not verified.

Do not open the private batch logs on camera; they are outside the repository and some contain
expired session tokens (H14-46).

**Narration.** "These are records of real AWS execution, written during the live window and now
archived. DynamoDB received 5,483 records. Neptune bulk-loaded 255,699 records. The graph run was
activated. A first Titan embedding ingest was throttled with HTTP 429 and failed closed; we recovered
with a paced, reduced ingest of 432 vectors, all verified. The services image was built, scanned and
passed the gate. But the deployment failed: every ECS task exited with code 2 because the service
could not read its configuration file. We infer a permission or path problem in the image; it is not
verified. So no live query was ever answered by the deployed system, and I will not claim one."

## Segment 4: local end-to-end query on PLACEHOLDER data (about 4 min)

Show a title card or say: **"PLACEHOLDER DATA: 8 fictional researchers, not real data."**

**Commands.** Exactly the "Reproduction" block of
[`local-e2e-validation.md`](agent-runs/phase-14/local-e2e-validation.md), path A part (from
`JAR=` through `kill %1`). It writes a throwaway local key, rewrites the example configuration to the
`local` role on `127.0.0.1:18080`, starts the jar with `env -i` and a scratch `HOME`, and sends two
queries. After the first query, also run the `GET /v1/evidence/<evidenceId>` and
`GET /v1/explain/<queryId>` calls with the same `Authorization` header, as the block's comment says.

**Expected output** (recorded in `local-e2e-validation.md`, "Result", path A):

- `/readyz` responds (the block's comment expects 200).
- Query 1, "How many coauthors does Alice Archer have?": status VERIFIED, 2 claims, 2 evidence IDs;
  both evidence IDs resolve with 200.
- Query 2, "What is the shortest collaboration path between Bob Baker and Dan Diaz?": VERIFIED, 2 hops.

**Narration.** "This is the real application code, the HTTP server, planner, synthesizer and claim
verifier, running locally on a placeholder fixture of eight fictional researchers, with in-memory
stores. It shows the evidence-backed answer path: every claim cites evidence IDs, and those IDs
resolve through the evidence endpoint. It is not real data and not the deployed system."

## Segment 5: real-data dry run with the offline lexical embedder (about 2 min)

Say: **"Real graph data, but the embedder is an offline lexical hash, not a semantic model."**

**Commands.** The "Path B" command of the same "Reproduction" block (`RagCorpusMain dry-run` with
`--graph-run run1:5a1e3c00-0000-4000-8000-00000000e301 … --shard 0/96`). `--graph-root` must be the
folder above `graph/` (the record's Notes).

**Expected output** (path B row): return code 0 in about 18 s; 69 units planned and ingested into
in-memory fakes; 5 of 5 smoke queries return the expected document at rank 1; 575 communities
rejected as below the minimum size.

**Narration.** "Here the corpus is built from the real e301 graph that Spark produced on EMR, and
retrieval runs end to end against in-memory stores. The embedder is a lexical hash used for offline
tests, so this demonstrates the retrieval plumbing on real data, not semantic quality. No query over
the real graph has ever run through the services."

## Segment 6: cleanup evidence (about 2 min)

**Commands.** Open [`cleanup-evidence.md`](agent-runs/phase-14/cleanup-evidence.md): "Sequence",
"Inventory before (01:46) and after (03:03)", "Retained state and explanation", "Cost (provisional)".
Then rows H14-59 to H14-62 of the register.

**Expected output.** After the teardown, the direct checks show no Neptune cluster, 0 interface
endpoints, 0 ACTIVE ECS clusters, 0 DynamoDB tables, 0 vector buckets, 0 HTTP APIs, 0 NAT gateways
and 0 load balancers. Retained: the `base` root and the e301 graph bucket. Base retained: scope
proposed as G-F8 in H14-49, not ratified before the teardown; outcome and scope ratified
retrospectively by the human on 2026-11-30 at 14:18 CST (F17-15). Cost Explorer
showed `-0.0000000001 USD` (lagging); the estimate is about USD 6-7, provisional.

**Narration.** "Everything except the base network and the graph bucket was destroyed. Two things
did not go to plan: the cleanup script failed on an outputs-only Terraform state, so the destroy plans
were applied directly, each gated; and an expired token interrupted the Neptune destroy, which was
resumed. Teardown began at 01:46, before the 02:15 hard start; the destroys ran after 02:15 because
of the expired token, and cleanup was verified at 03:03, within the 03:15 target. The cost is
provisional because Cost Explorer lags; the estimate is six to seven dollars."

## Segment 7: limitations (about 2 min)

**Commands.** Open README "Known limitations" and "Deliverable index D01-D20".

**Say on camera, item by item:**

- The deployed services never started (exit code 2), so **no live real-data end-to-end query** was
  answered and **no live Bedrock answer synthesis** ran.
- **No elasticity**: no CloudWatch dashboard and no scale-out or scale-in (items 19 and 20 not
  delivered); Phase 15 was not executed.
- No Terraform security-scan results, no release smoke test, no rollback, no performance evaluation,
  no EMR Hadoop run.
- Credential incidents during the live window, including a session token pasted into an external
  chat service ([`threat-model.md`](threat-model.md) §5).
- The independent audit rates D14, D15 and D19 INCOMPLETE and 11 deliverables PARTIAL (F17-5).

**Narration.** "To be clear about what this project did and did not achieve: the data pipeline ran
on real data and loaded Neptune, DynamoDB and S3 Vectors on AWS, but the runtime services never
served a request, and elasticity was never demonstrated."
