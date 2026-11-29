# Phase 14: human-reported prerequisite evidence

Recorded by the orchestrator on 2026-11-28 (about 22:35 CST) from the human's message. **Everything
below is human-reported. The orchestrator did not observe any of it.** None of it is live AWS
validation.

## Reported

| Item | Reported value | Orchestrator observation |
|---|---|---|
| Phase 13 closure commit | `985e03ca867842c0152436ea7ac64e7b302a5c64`, pushed | Observed (read-only `git rev-parse`): HEAD = origin/main = `985e03c…` in `~/ScholarChain`; only `docs/autograder-repair-backlog.md` untracked |
| Docker | Docker Desktop 4.100.1 running; client, engine, Buildx, `hello-world` verified on amd64 | Not observed |
| Fresh checkout | `~/ScholarChain-phase14-validation` at `985e03c…`, clean tree | Not observed |
| Python | First run failed: no PyYAML under Python 3.14.2. PATH changed to Anaconda Python 3.13.5 with PyYAML 6.0.2; nothing installed, no source change | Not observed |
| `sbt -batch check` in the fresh checkout | Succeeded about 22:30 CST, 2026-11-28 | Not observed |
| Test counts | 4,500 Scala passed; 387 Python passed; 0 failures, 0 errors; 8 expected gated tests ignored; 36/36 API benchmark matches | Not observed. The Scala, ignored and Python counts match the orchestrator's §8.2 run (verification/full-check.md, Phase 13) |

## Evidence still needed to substantiate the report

Each item is a read-only command in the fresh checkout. Paste the output, or save it, and the
orchestrator records it here. **Do not rerun the full check.**

1. `git -C ~/ScholarChain-phase14-validation rev-parse HEAD` and `git -C ~/ScholarChain-phase14-validation status --porcelain`.
   Expect `985e03c…` and empty output.
2. The `markTestRun` line from that run's output, which reports `inputs-sha256`, or
   `cat ~/ScholarChain-phase14-validation/.claude/.last-test-run`. **Expected value:**
   `d00504ac77c3db806eac3bb34ee696f3188aed9755e8bbf7f272de5d60416ea2`. Between the §8.2 run and
   `985e03c`, only `docs/agent-runs/phase-13/**` changed, and that path is not relevant under §8.1.
   A matching hash proves the clone tested the same inputs. A different hash needs an explanation
   before packaging.
3. The exit status, and the final summary lines of the sbt output: per-module totals and `[success]`.
4. `python3 --version; python3 -c 'import yaml; print(yaml.__version__)'; which python3`.
5. `docker version --format '{{.Server.Version}} {{.Server.Arch}}'; docker buildx version`.
6. The non-sbt gates of the definition of done, which were not run:
   `scripts/check.sh --skip-sbt`. It is short and covers agent files, hook and script syntax, the
   manifest schema, and Terraform fmt and validate. It needs `terraform` 1.17.0 and Terraform
   Registry access.
