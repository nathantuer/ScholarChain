# Final working-tree `sbt -batch check` (Phase 17; docs/agents.md §8.2)

The orchestrator ran this check and observed the output itself. The private log is `~/ScholarChain-private/final-tree-check.log`, outside the repository.

## What was checked

- **Tree:** `~/ScholarChain` at HEAD `a51883b2acb37ae7a82009784fcd64ba13aee22d`, plus the uncommitted Phase 14-17 documentation and records. This is the final commit set, minus the human's own edits (email, and the commit D records).
- **No relevant files changed:** the marker hash stayed `f7d4cf21…b0c25b7e` over 803 relevant files, the same as at commit a51883b.
  - The uncommitted changes are Markdown, plus text and `.sh` files under `docs/**`. None of these is a relevant input under §8.1.
  - The agents that edited files during this check (DOC-R2, DOC-R3) changed only Markdown, and `markTestRun` reported no input change.

## Run

- **Command:** `cd ~/ScholarChain && sbt -batch check`
- **Start:** 2026-11-30T20:22:43Z (14:22:43 CST). **End:** 2026-11-30T21:01:07Z (15:01:07 CST).
- **sbt total:** `[success] Total time: 2285 s (0:38:05.0)`.
- **Exit status: 0.** `[error]` lines in the log: 0.
- **Build policy:** `verifyBuildPolicy` OK.
- **Dataset Python tests:** `OK: Ran 387 Python tests (exit 0)`.

### Scala test totals

| Total | Failed | Errors | Passed | Skipped | Ignored |
|---|---|---|---|---|---|
| 257 | 0 | 0 | 257 | 0 | 0 |
| 598 | 0 | 0 | 598 | 0 | 0 |
| 693 | 0 | 0 | 693 | 0 | 0 |
| 687 | 0 | 0 | 685 | 2 | 4 |
| 430 | 0 | 0 | 430 | 0 | 3 |
| 152 | 0 | 0 | 152 | 0 | 1 |
| 154 | 0 | 0 | 154 | 0 | 0 |
| 1,614 | 0 | 0 | 1,614 | 0 | 0 |
| **4,585** | **0** | **0** | **4,583** | **2** | **8** |

### Test marker

```text
[info] markTestRun: wrote .claude/.last-test-run (inputs-sha256=f7d4cf2131b2584d8391128f945552fa75a003705fe5a6ce14802b7cb0c25b7e over 803 relevant files)
```

## Conclusion

The working tree passes `sbt check` with the same inputs and the same totals as the fresh-clone check of a51883b (`fresh-clone-check.md`). Under §8.2, this check lets the orchestrator accept the Phase 17 agent reports:
- DOC-F, DOC-R, DOC-R2 and DOC-R3 (documentation-engineer);
- IR-F and IR-R (incident-responder);
- DE-F, DE-F follow-up and DE-R (deploy-engineer);
- the read-only reviews F17-A, F17-B, R-P17-F, R-P17-F2 and R-P17-F3 (code-reviewer).
