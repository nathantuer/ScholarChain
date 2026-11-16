# Phase 4 local-history redaction record (2026-11-15)

**Authorized by the human 2026-11-15** (decision register, "Phase 4 history redaction"). Performed by the orchestrator with git plumbing only: no checkout, no `reset --hard`, no change to the working tree, no push.

## Why

Before the first push of Phase 4, the unpushed checkpoint commit `b58a0e9` held local absolute paths (the macOS username and private temporary directories) in 7 evidence files. The Phase 4 commit `2089a4f` had already redacted them in its own tree, but `b58a0e9` would still have published them. Both commits were unpushed, so both were replaced.

## Hash mapping

| Old commit (not published) | Replacement commit | Tree |
|---|---|---|
| `b58a0e954060c6b10d2cd1b89a3a3749aa9e78fe` (Phase 4 checkpoint) | `4d0db05eb9cf25106a6e80a8f6a92b47769251b8` | `2e4a019f…` → `6087da83…` |
| `2089a4f7ea249a40d6bd721a68e6be09a54d63e2` (Phase 4 accepted) | `31be2588dc622b841a223a440caf98258a1e9a15` | `a0f3a68d5a4063fcc63c73a1abe7610827007251` (unchanged) |

Earlier Phase 4 evidence, `modules/hadoop/HADOOP.md`, and a comment in `HP3CarryOverSuite.scala` refer to `b58a0e9`. Those references are historical and were deliberately left unchanged. **Read `b58a0e9` as `4d0db05`.** The two commits have identical content apart from the redacted lines below. `2089a4f` appears nowhere in the tree.

## What changed

Only `4d0db05` differs in content from the commit it replaces. It changes 7 files and 9 lines (10 occurrences), all under `docs/agent-runs/phase-04/`, and each change only swaps a path for a placeholder:

| File | Lines | Replacement |
|---|---|---|
| `G1-proposal-factory-engineer.md` | 2 | `<tmp-scratch>` |
| `progress-ledger.md` | 1 (line 35) | `<claude-session-dir>` |
| `work-order-G1A-factory-engineer.md` | 1 | `<scratchpad>` |
| `work-order-G1B-build-engineer.md` | 2 | `<scratchpad>`, `<repo-root>` |
| `work-order-G1C-code-reviewer.md` | 1 | `<scratchpad>` |
| `work-order-G1E-code-reviewer.md` | 1 | `<scratchpad>` |
| `work-order-G1R-factory-engineer.md` | 1 | `<scratchpad>` |

The placeholders and replacement rules are the same as in the pre-commit redaction of `2089a4f`. Author, committer, dates and messages of both commits were copied unchanged. The parent is still `0e74d76` (`origin/main`).

## Verification (all passed before `main` was moved)

1. **Final tree identical:** the tree of `31be258` is `a0f3a68…`, the same as `2089a4f`. Every file at the Phase 4 tip is byte-for-byte unchanged, including all code, tests and evidence.
2. **File counts equal:** 615 in both `b58a0e9` and `4d0db05`; 823 in both `2089a4f` and `31be258`.
3. **Checkpoint diff placeholder-only:** `git diff b58a0e9 4d0db05` lists exactly the 7 files above (all mode 100644). A word-level diff shows only path-to-placeholder swaps.
4. **Range equivalent:** `git diff 4d0db05 31be258` is identical to `git diff b58a0e9 2089a4f` outside the 7 files. In `progress-ledger.md` the two differ only at line 35. The 6 G1 files have identical blobs in `4d0db05` and `31be258`.
5. **No personal paths added:**
   - Lines added by `4d0db05` against `0e74d76` containing the username, `claude-501`, `/private/tmp` or `/var/folders`: 0. The old `b58a0e9` had 9.
   - Lines added by `31be258` against `4d0db05`: 0.
   - Commit messages: 0.
   - The scan was binary-safe (`LC_ALL=C grep -a`).
6. **Metadata identical:** the author, committer, dates and message of each replacement match the original byte for byte.
7. **Ref move guarded:** `git update-ref refs/heads/main 31be258… 2089a4f…` (compare-and-swap) exited 0. Afterwards `git status` was clean, and the working tree and the index both matched `HEAD`.
8. **§8.2 check after the move:**
   - Command: `sbt -batch check`, exit 0, 555 s wall.
   - Tests: Python 360, core 384, hadoop 257, tests 34.
   - markTestRun `inputs-sha256=d5fcfe780142372846ae3d78bdd5b5311117d6638250bbd59174637078889755` over 313 files. This is unchanged from the HX8 acceptance hash.

## Backups (kept; delete only with human approval)

- Local branch `backup/phase4-pre-redact` → `2089a4f7ea249a40d6bd721a68e6be09a54d63e2`. It still contains the old paths. **Do not push it**: push `main` only, never `--all`.
- Bundle `~/ScholarChain-backups/scholarchain-phase4-pre-redact-2089a4f.bundle`:
  - Range `0e74d76..2089a4f`. `git bundle verify` printed "is okay".
  - sha256 `d8a515c7a12b199e01689f9868f6ff99a318c3944ffb3805ba4f1e33233bbc05`.
- The old commits also remain in the local reflog.
- **Undo:** `git update-ref refs/heads/main 2089a4f7ea249a40d6bd721a68e6be09a54d63e2 <current main>`. Any commit made on top of `31be258` would also need to be moved.

## Not changed (human decision)

- Already-published history is untouched. `origin/main` (`0e74d76`) has 112 files containing local paths, 97 of them with the username: evidence from Phases 0–3 and two guard hook files. They remain in the current tree as well, by decision. The replacement commits add none.
- Nothing was pushed, force-pushed or deleted.
