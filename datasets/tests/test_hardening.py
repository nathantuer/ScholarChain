"""Review 02 repair tests (Phase 3 dispatch 09): test-only roots (NEW-L2), git query hardening
(NEW-L3), the staging ignore-rule source (NEW-L4), If-Match on the first full GET (NEW-L5), the
"no evidence record" labels (NEW-L6), the committed manifest allow-list (NEW-L9), DOI full
matching (NEW-N1), the DOI whitespace set shared with core (NEW-N2) and the ORCID label basis
(NEW-N4).

No test touches the network (StubFetcher; urllib is patched to fail). Every git test uses a
throwaway repository, never this repository's history.
"""

from __future__ import annotations

import hashlib
import io
import json
import os
import re
import shutil
import subprocess
import sys
import textwrap
import unicodedata
import unittest
import urllib.error
import urllib.request
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest import mock

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))

import support  # noqa: E402
import dslib  # noqa: E402
import fetch_sample as fs  # noqa: E402
import parsers  # noqa: E402

URL = fs.DBLP_DUMP_URL
BIG = 1116572505
REL = support.APPROVAL_REL
OUT = "datasets/raw/dblp/dblp.xml.gz"


def run(argv, fetcher, **kw):
    out, err = io.StringIO(), io.StringIO()
    with support.forbid_network(), redirect_stdout(out), redirect_stderr(err):
        code = fs.main(argv, fetcher=fetcher, **kw)
    return code, out.getvalue(), err.getvalue()


# R-P11-1C MINOR-2: the committed manifest lists a publisher MD5 for dblp, so --expected-md5 is
# mandatory. A well-formed placeholder serves tests that end before the checksum step; tests that
# complete a download pass the MD5 of the served body.
PLACEHOLDER_MD5 = "0" * 32


def full_argv(repo: Path, *extra, url: str = URL, out: str = OUT, md5: str | None = PLACEHOLDER_MD5):
    md5_args = [] if md5 is None else ["--expected-md5", md5]
    return ["full", "--source", "dblp", "--url", url, "--out", str(repo / out), "--full-retrieval", *extra, *md5_args]


def make_nested_repo(outer: Path) -> Path:
    """A complete git repository (manifest, .gitignore, committed approval) nested in ``outer``."""
    inner = outer / "datasets" / "nested"
    (inner / "datasets").mkdir(parents=True)
    support.git(inner, "init", "-q")
    (inner / ".gitignore").write_text("/datasets/raw/\n", encoding="utf-8")
    shutil.copy2(support.DATASETS_DIR / "dataset-manifest.yaml", inner / "datasets" / "dataset-manifest.yaml")
    (inner / REL).parent.mkdir(parents=True)
    (inner / REL).write_text(support.approval_text(URL), encoding="utf-8")
    support.git(inner, "add", "-A")
    support.git(inner, "commit", "-q", "-m", "nested")
    return inner


class FakeResp(io.BytesIO):
    def __init__(self, data=b"", status=200, headers=None):
        super().__init__(data)
        self.status = status
        self.headers = headers if headers is not None else {}

    def __enter__(self):
        return self

    def __exit__(self, *a):
        self.close()


# --------------------------------------------------------------------------------------------
# NEW-L2: test-only roots
# --------------------------------------------------------------------------------------------


class TestOnlyRootsTest(unittest.TestCase):
    def test_switch_is_off_outside_the_test_support(self):
        self.assertIs(dslib._TEST_ROOTS_ENABLED, False)
        with support.enable_test_roots():
            self.assertIs(dslib._TEST_ROOTS_ENABLED, True)
        self.assertIs(dslib._TEST_ROOTS_ENABLED, False)

    def test_direct_calls_with_a_nested_repository_are_refused(self):
        f = support.StubFetcher({URL: (200, b"x")}, head_lengths={URL: BIG})
        with support.temp_git_repo(allow_test_roots=False) as outer:
            inner = make_nested_repo(outer)
            for call in (
                lambda: dslib.check_approval(REL, URL, BIG, repo_root=inner),
                lambda: dslib.check_approval(str(inner / REL), URL, BIG, approvals_root=inner / "docs" / "agent-runs"),
                lambda: dslib.check_size_policy(URL, 1000, None, repo_root=inner),
                lambda: dslib.check_git_ignored(inner / OUT, repo_root=inner),
                lambda: dslib.resolve_roots(inner, None),
            ):
                with self.assertRaises(dslib.DatasetError) as cm:
                    call()
                self.assertIn("test-only setting", str(cm.exception))
            code, out, err = run(full_argv(inner, "--approval", REL), f, repo_root=inner)
            self.assertEqual(code, 1)
            self.assertIn("test-only setting", err)
            code, out, err = run(full_argv(inner, "--approval", REL), f, approvals_root=inner / "docs" / "agent-runs")
            self.assertEqual(code, 1)
            self.assertIn("test-only setting", err)
            self.assertEqual(f.calls, [], "a refused root must not reach the network")
            # Control: the same call passes once the test support switches the setting on.
            with support.enable_test_roots():
                self.assertEqual(dslib.check_approval(REL, URL, BIG, repo_root=inner).url, URL)

    def test_the_real_roots_are_accepted_without_the_switch(self):
        repo, approvals = dslib.resolve_roots(dslib.REPO_ROOT, dslib.REPO_ROOT / "docs" / "agent-runs" / "approvals")
        self.assertEqual((repo, approvals), (dslib.REPO_ROOT.resolve(), dslib.APPROVALS_ROOT.resolve()))

    def test_a_separate_python_process_cannot_use_a_nested_repository(self):
        """The reviewer's scenario: python3 -c "...main([...], repo_root=<nested repo>)", here
        with environment variables that look like switches. None of them enables anything."""
        with support.temp_git_repo(allow_test_roots=False) as outer:
            inner = make_nested_repo(outer)
            script = textwrap.dedent(
                f"""
                import sys
                from pathlib import Path
                sys.path.insert(0, {str(support.SCRIPTS_DIR)!r})
                import dslib, fetch_sample as fs

                class NoNetwork(dslib.Fetcher):
                    def head(self, *a, **k):
                        raise SystemExit(99)
                    def get(self, *a, **k):
                        raise SystemExit(99)
                    def stream(self, *a, **k):
                        raise SystemExit(99)

                inner = Path({str(inner)!r})
                try:
                    dslib.check_approval({REL!r}, {URL!r}, {BIG}, repo_root=inner)
                    print("ACCEPTED")
                except dslib.DatasetError as exc:
                    print("REFUSED", exc)
                argv = ["full", "--source", "dblp", "--url", {URL!r}, "--out", str(inner / {OUT!r}), "--full-retrieval", "--approval", {REL!r}]
                sys.exit(fs.main(argv, fetcher=NoNetwork(), repo_root=inner))
                """
            )
            env = dict(os.environ, SCHOLARCHAIN_TEST_ROOTS="1", DSLIB_TEST_ROOTS_ENABLED="1", _TEST_ROOTS_ENABLED="1", TEST_ROOTS_ENABLED="true")
            res = subprocess.run([sys.executable, "-I", "-B", "-c", script], capture_output=True, env=env, timeout=120)
        stdout, stderr = res.stdout.decode(), res.stderr.decode()
        self.assertEqual(res.returncode, 1, stdout + stderr)
        self.assertIn("REFUSED", stdout)
        self.assertNotIn("ACCEPTED", stdout)
        self.assertIn("test-only setting", stderr)

    def test_no_cli_flag_or_environment_variable_sets_the_switch(self):
        dslib_src = (support.SCRIPTS_DIR / "dslib.py").read_text(encoding="utf-8")
        assignments = re.findall(r"^\s*_TEST_ROOTS_ENABLED\s*=.*$", dslib_src, re.MULTILINE)
        self.assertEqual(assignments, ["_TEST_ROOTS_ENABLED = False"])
        for name in ("fetch_sample.py", "validate_manifest.py", "make_evidence.py", "make_synthetic_samples.py", "parsers.py"):
            self.assertNotIn("_TEST_ROOTS_ENABLED", (support.SCRIPTS_DIR / name).read_text(encoding="utf-8"), name)
        for line in dslib_src.splitlines():
            if "environ" in line:
                self.assertNotIn("TEST", line)
        full = fs.build_parser()._subparsers._group_actions[0].choices["full"]
        options = " ".join(" ".join(a.option_strings) for a in full._actions)
        self.assertNotRegex(options, r"root|test")


# --------------------------------------------------------------------------------------------
# NEW-L3: git query hardening
# --------------------------------------------------------------------------------------------


class GitHardeningTest(unittest.TestCase):
    def test_every_query_carries_the_hardening_options_and_environment(self):
        with mock.patch.object(dslib.subprocess, "run", return_value=subprocess.CompletedProcess([], 0, b"", b"")) as m:
            dslib.git(Path("/nonexistent"), "ls-files", "--", "x")
            dslib.git(Path("/nonexistent"), "check-ignore", "-q", "--", "x", literal_pathspecs=False)
        first, second = (c.args[0] for c in m.call_args_list)
        self.assertEqual(
            first[:9],
            ["git", "--no-replace-objects", "--literal-pathspecs", "-c", f"core.attributesFile={os.devnull}", "-c", f"core.excludesFile={os.devnull}", "-C", "/nonexistent"],
        )
        self.assertEqual(second[:8], ["git", "--no-replace-objects", "-c", f"core.attributesFile={os.devnull}", "-c", f"core.excludesFile={os.devnull}", "-C", "/nonexistent"])
        env = m.call_args_list[0].kwargs["env"]
        self.assertEqual((env["GIT_CONFIG_NOSYSTEM"], env["GIT_CONFIG_GLOBAL"], env["GIT_NO_REPLACE_OBJECTS"]), ("1", os.devnull, "1"))
        self.assertFalse([k for k in env if k.startswith("GIT_") and k not in ("GIT_CONFIG_NOSYSTEM", "GIT_CONFIG_GLOBAL", "GIT_NO_REPLACE_OBJECTS", "GIT_TERMINAL_PROMPT")])

    def test_replace_ref_cannot_swap_the_committed_approval(self):
        """A replace ref makes plain ``git show HEAD:<path>`` return a forged approval, while the
        working tree and index still match the committed blob. The hardened query reads the
        committed blob and refuses."""
        with support.temp_git_repo() as repo:
            support.commit_file(repo, REL, support.approval_text("https://example.org/other.gz"))
            forged = repo / "forged.txt"
            forged.write_text(support.approval_text(URL), encoding="utf-8")
            new = support.git(repo, "hash-object", "-w", "forged.txt").stdout.decode().strip()
            forged.unlink()
            old = support.git(repo, "rev-parse", f"HEAD:{REL}").stdout.decode().strip()
            support.git(repo, "replace", old, new)
            self.assertIn(f"url: {URL}", support.git(repo, "show", f"HEAD:{REL}").stdout.decode(), "the replace ref is active for plain git")
            with self.assertRaises(dslib.DatasetError) as cm:
                dslib.check_approval(REL, URL, BIG, repo_root=repo)
        self.assertIn("not exactly the request URL", str(cm.exception))

    def test_glob_pathspec_does_not_match_another_tracked_file(self):
        """With literal pathspecs, ``p9-[a].md`` names only the untracked file ``p9-[a].md``, not the
        committed ``p9-a.md``. The approval name rule (lower-case slug) refuses the glob name
        first; the git query itself is literal too."""
        with support.temp_git_repo() as repo:
            support.commit_file(repo, "docs/agent-runs/approvals/p9-a.md", support.approval_text(URL))
            (repo / "docs/agent-runs/approvals/p9-[a].md").write_text(support.approval_text(URL), encoding="utf-8")
            with self.assertRaises(dslib.DatasetError) as cm:
                dslib.check_approval("docs/agent-runs/approvals/p9-[a].md", URL, BIG, repo_root=repo)
            self.assertIn("must be a file p9-<slug>.md", str(cm.exception))
            with self.assertRaises(dslib.DatasetError) as cm:
                dslib.committed_bytes(repo, "docs/agent-runs/approvals/p9-[a].md", "approval record")
        self.assertIn("is not tracked by git", str(cm.exception))

    def test_staging_check_refuses_glob_characters_in_the_destination(self):
        with support.temp_git_repo() as repo:
            for name in ("[x].gz", "*.gz", "a?.gz", "a:b.gz", "!a.gz"):
                with self.assertRaises(dslib.DatasetError, msg=name) as cm:
                    dslib.check_git_ignored(repo / "datasets/raw" / name, repo)
                self.assertIn("glob or pathspec character", str(cm.exception))


# --------------------------------------------------------------------------------------------
# NEW-L4: only the repository's committed .gitignore rules count for staging
# --------------------------------------------------------------------------------------------


class StagingIgnoreSourceTest(unittest.TestCase):
    def refused(self, repo, needle, path=OUT):
        with self.assertRaises(dslib.DatasetError) as cm:
            dslib.check_git_ignored(repo / path, repo)
        self.assertIn(needle, str(cm.exception))
        return str(cm.exception)

    def test_committed_root_and_nested_gitignore_are_accepted(self):
        with support.temp_git_repo() as repo:
            dslib.check_git_ignored(repo / OUT, repo)
        with support.temp_git_repo(ignore_rule=None) as repo:
            support.commit_file(repo, "datasets/.gitignore", "raw/\n")
            dslib.check_git_ignored(repo / OUT, repo)

    def test_info_exclude_is_refused(self):
        with support.temp_git_repo(ignore_rule=None) as repo:
            with open(repo / ".git" / "info" / "exclude", "a", encoding="utf-8") as fh:
                fh.write("/datasets/raw/\n")
            self.assertIn(".git/info/exclude", support.git(repo, "check-ignore", "-v", "--", OUT).stdout.decode())
            msg = self.refused(repo, "not a .gitignore file of the repository")
        self.assertIn(".git/info/exclude", msg)

    def test_configured_excludes_file_is_ignored(self):
        with support.temp_git_repo(ignore_rule=None) as repo:
            excludes = repo.parent / "personal-excludes"
            excludes.write_text("/datasets/raw/\n", encoding="utf-8")
            support.git(repo, "config", "core.excludesFile", str(excludes))
            self.assertEqual(support.git(repo, "check-ignore", "-q", "--", OUT).returncode, 0, "plain git honours the excludes file")
            self.refused(repo, "is not git-ignored")

    def test_uncommitted_or_modified_gitignore_is_refused(self):
        with support.temp_git_repo(ignore_rule=None) as repo:
            (repo / ".gitignore").write_text("/datasets/raw/\n", encoding="utf-8")
            self.refused(repo, "ignore file .gitignore is not tracked by git")
        with support.temp_git_repo(ignore_rule="/other/\n") as repo:
            (repo / ".gitignore").write_text("/other/\n/datasets/raw/\n", encoding="utf-8")
            self.refused(repo, "ignore file .gitignore differs from HEAD")
        with support.temp_git_repo(ignore_rule="/other/\n") as repo:
            (repo / "datasets/.gitignore").write_text("raw/\n", encoding="utf-8")
            self.refused(repo, "ignore file datasets/.gitignore is not tracked by git")

    def test_negated_rule_is_refused(self):
        with support.temp_git_repo(ignore_rule="/datasets/raw/*\n!/datasets/raw/dblp/\n") as repo:
            self.refused(repo, "is not git-ignored")

    def test_full_mode_refuses_info_exclude_before_any_request(self):
        f = support.StubFetcher({URL: (200, b"x")})
        with support.temp_git_repo(ignore_rule=None) as repo:
            with open(repo / ".git" / "info" / "exclude", "a", encoding="utf-8") as fh:
                fh.write("/datasets/raw/\n")
            code, out, err = run(full_argv(repo), f, repo_root=repo)
        self.assertEqual(code, 1)
        self.assertIn(".git/info/exclude", err)
        self.assertEqual(f.calls, [])


# --------------------------------------------------------------------------------------------
# NEW-L5: If-Match on the first full-retrieval GET
# --------------------------------------------------------------------------------------------


class IfMatchTest(unittest.TestCase):
    BODY = b"C" * 3000

    def streams(self, f):
        return [c for c in f.calls if c[0] == "STREAM"]

    def test_first_get_sends_if_match_with_the_strong_etag(self):
        f = support.StubFetcher({URL: (200, self.BODY)}, etags={URL: '"v1"'})
        with support.temp_git_repo() as repo:
            code, out, err = run(full_argv(repo, md5=hashlib.md5(self.BODY).hexdigest()), f, repo_root=repo)
            self.assertEqual(code, 0, err)
            self.assertEqual((repo / OUT).read_bytes(), self.BODY)
        self.assertEqual(self.streams(f), [("STREAM", URL, 0, 3000, None, '"v1"')])

    def test_change_between_head_and_first_get_is_refused_on_412(self):
        f = support.StubFetcher({URL: (200, self.BODY)}, etags={URL: '"v1"'}, stream_etags={URL: '"v2"'})
        with support.temp_git_repo() as repo:
            code, out, err = run(full_argv(repo), f, repo_root=repo)
            self.assertEqual(code, 1)
            self.assertIn("412 Precondition Failed", err)
            self.assertFalse((repo / OUT).exists())
            self.assertFalse((repo / (OUT + ".sha256")).exists())
            self.assertEqual((repo / (OUT + ".part")).read_bytes(), b"", "nothing was written")

    def test_weak_or_missing_etag_sends_no_if_match(self):
        for etag in ('W/"weak"', None):
            f = support.StubFetcher({URL: (200, self.BODY)}, etags={URL: etag})
            with support.temp_git_repo() as repo:
                code, out, err = run(full_argv(repo, md5=hashlib.md5(self.BODY).hexdigest()), f, repo_root=repo)
                self.assertEqual(code, 0, err)
            self.assertEqual(self.streams(f)[0][5], None, etag)

    def test_urllib_fetcher_sends_if_match_and_maps_412(self):
        captured = {}

        def fake(req, timeout):
            captured.update({k.lower(): v for k, v in req.header_items()})
            return FakeResp(b"body", 200, {})

        sink = []
        with mock.patch.object(urllib.request.OpenerDirector, "open", side_effect=fake):
            dslib.UrllibFetcher().stream("https://example.org/a", 0, sink.append, 100, if_match='"v1"')
        self.assertEqual(captured["if-match"], '"v1"')
        self.assertNotIn("range", captured)
        self.assertEqual(b"".join(sink), b"body")

        def precondition_failed(req, timeout):
            raise urllib.error.HTTPError(req.full_url, 412, "Precondition Failed", {}, None)

        sink = []
        with mock.patch.object(urllib.request.OpenerDirector, "open", side_effect=precondition_failed):
            with self.assertRaises(dslib.PreconditionFailed):
                dslib.UrllibFetcher().stream("https://example.org/a", 0, sink.append, 100, if_match='"v1"')
        self.assertEqual(sink, [])

        def server_error(req, timeout):
            raise urllib.error.HTTPError(req.full_url, 503, "Unavailable", {}, None)

        with mock.patch.object(urllib.request.OpenerDirector, "open", side_effect=server_error):
            with self.assertRaises(dslib.DatasetError) as cm:
                dslib.UrllibFetcher().stream("https://example.org/a", 0, [].append, 100, if_match='"v1"')
        self.assertNotIsInstance(cm.exception, dslib.PreconditionFailed)
        self.assertIn("HTTP 503", str(cm.exception))

    def test_urllib_fetcher_refuses_a_weak_if_match(self):
        with mock.patch.object(urllib.request.OpenerDirector, "open", side_effect=AssertionError("no request expected")):
            with self.assertRaises(dslib.DatasetError):
                dslib.UrllibFetcher().stream("https://example.org/a", 0, [].append, 100, if_match='W/"v1"')


# --------------------------------------------------------------------------------------------
# NEW-L9: full mode reads full_urls only from the committed manifest
# --------------------------------------------------------------------------------------------

EXTRA = "https://example.org/big.gz"


def widened(text: str) -> str:
    old = "      full_urls:\n        - https://dblp.org/xml/dblp.xml.gz\n"
    assert text.count(old) == 1
    return text.replace(old, old + f"        - {EXTRA}\n")


class CommittedManifestTest(unittest.TestCase):
    MANIFEST = "datasets/dataset-manifest.yaml"

    def test_cli_has_no_manifest_option_in_full_mode(self):
        out, err = io.StringIO(), io.StringIO()
        with support.forbid_network(), redirect_stdout(out), redirect_stderr(err):
            with self.assertRaises(SystemExit) as cm:
                fs.main(["full", "--source", "dblp", "--url", URL, "--out", "x", "--manifest", "/tmp/m.yaml"], fetcher=support.StubFetcher({}))
        self.assertEqual(cm.exception.code, 2)
        self.assertIn("unrecognized arguments: --manifest", err.getvalue())

    def test_uncommitted_edit_cannot_widen_full_urls(self):
        f = support.StubFetcher({EXTRA: (200, b"x" * 10)})
        with support.temp_git_repo() as repo:
            m = repo / self.MANIFEST
            m.write_text(widened(m.read_text(encoding="utf-8")), encoding="utf-8")
            code, out, err = run(full_argv(repo, url=EXTRA), f, repo_root=repo)
            self.assertEqual(code, 1)
            self.assertIn(f"manifest {self.MANIFEST} differs from HEAD", err)
            support.git(repo, "add", "--", self.MANIFEST)  # staged, still not committed
            code, out, err = run(full_argv(repo, url=EXTRA), f, repo_root=repo)
            self.assertEqual(code, 1)
            self.assertIn("differs from HEAD", err)
        self.assertEqual(f.calls, [])

    def test_untracked_manifest_is_refused(self):
        f = support.StubFetcher({URL: (200, b"x")})
        with support.temp_git_repo(manifest=False) as repo:
            shutil.copy2(support.DATASETS_DIR / "dataset-manifest.yaml", repo / self.MANIFEST)
            code, out, err = run(full_argv(repo), f, repo_root=repo)
        self.assertEqual(code, 1)
        self.assertIn(f"manifest {self.MANIFEST} is not tracked by git", err)
        self.assertEqual(f.calls, [])

    def test_the_committed_content_is_the_allow_list(self):
        """Control: once the widened manifest is committed (by the human in practice), the URL is
        allowed; the allow-list is exactly HEAD's manifest."""
        body = b"y" * 100
        f = support.StubFetcher({EXTRA: (200, body)})
        with support.temp_git_repo() as repo:
            support.commit_file(repo, self.MANIFEST, widened((repo / self.MANIFEST).read_text(encoding="utf-8")))
            code, out, err = run(full_argv(repo, url=EXTRA, md5=hashlib.md5(body).hexdigest()), f, repo_root=repo)
            self.assertEqual(code, 0, err)
            self.assertEqual((repo / OUT).read_bytes(), body)


# --------------------------------------------------------------------------------------------
# NEW-N1 and NEW-N2: DOI syntax
# --------------------------------------------------------------------------------------------


def core_rejects(ch: str) -> bool:
    """Core's DOI rejection rule (CONTRACTS.md section 2): Java Character.isWhitespace, Java
    Character.isISOControl, U+00A0, U+2007, U+202F; emulated from the Unicode categories."""
    cp = ord(ch)
    iso_control = cp <= 0x1F or 0x7F <= cp <= 0x9F
    java_whitespace = (unicodedata.category(ch) in ("Zs", "Zl", "Zp") and ch not in "\xa0\u2007\u202f") or ch in "\t\n\x0b\x0c\r\x1c\x1d\x1e\x1f"
    return iso_control or java_whitespace or ch in "\xa0\u2007\u202f"


class DoiSyntaxTest(unittest.TestCase):
    def test_trailing_newline_is_rejected_everywhere(self):
        self.assertTrue(parsers.doi_syntax_ok("10.1000/x"))
        for bad in ("10.1000/x\n", "10.1000/x\r\n", "10.1000.10/x\n"):
            self.assertFalse(parsers.doi_syntax_ok(bad), repr(bad))
            self.assertIsNone(parsers.DOI_RE.match(bad), repr(bad))  # \Z, not $
        self.assertIsNone(parsers.DOI_URL_RE.fullmatch("https://doi.org/10.1000/x\n"))
        self.assertIsNone(parsers.DOI_URL_RE.match("https://doi.org/10.1000/x\n"))
        res = parsers.parse_crossref_bytes(json.dumps({"DOI": "10.1000/x\n"}).encode() + b"\n")
        self.assertEqual(len(res.problems), 1)
        self.assertIn("malformed DOI", res.problems[0].message)
        res = parsers.parse_openalex_bytes(json.dumps({"id": "https://openalex.org/W1", "doi": "https://doi.org/10.1000/x\n"}).encode() + b"\n")
        self.assertIn("malformed doi", " ".join(p.message for p in res.problems))

    def test_trailing_newline_doi_input_is_refused_before_network(self):
        f = support.StubFetcher({})
        with support.temp_datasets_root() as root:
            code, out, err = run(["crossref", "--doi", "10.5555/x\n", "--out", str(root / "samples/crossref/w.real.jsonl")], f)
        self.assertEqual(code, 1)
        self.assertIn("malformed DOI input", err)
        self.assertEqual(f.calls, [])

    def test_other_anchored_checks_reject_a_trailing_newline(self):
        self.assertIsNotNone(dslib.snapshot_label_problem("2026-11-01\n"))
        with self.assertRaises(dslib.DatasetError):
            dslib.check_date("2026-11-01\n")
        self.assertIsNotNone(dslib.label_rule_problem("release-name", "orcid-public-data-file-2026\n", None))
        self.assertFalse(parsers.orcid_is_valid("0000-0000-0001-0015\n"))

    def test_figure_space_and_narrow_no_break_space_are_rejected(self):
        for ch in ("\u2007", "\u202f", "\xa0"):
            for doi in (f"10.1000/a{ch}b", f"10.1000/ab{ch}"):
                self.assertFalse(parsers.doi_syntax_ok(doi), f"U+{ord(ch):04X}")
                self.assertIsNone(parsers.DOI_URL_RE.fullmatch(f"https://doi.org/{doi}"), f"U+{ord(ch):04X}")

    def test_rejection_set_equals_cores_rule_on_every_bmp_character(self):
        mismatches = []
        for cp in range(0x10000):
            if 0xD800 <= cp <= 0xDFFF:
                continue
            ch = chr(cp)
            if (not parsers.doi_syntax_ok(f"10.1000/a{ch}b")) != core_rejects(ch):
                mismatches.append(f"U+{cp:04X}")
        self.assertEqual(mismatches, [])

    def test_characters_core_accepts_stay_accepted(self):
        for ch in ("\u200b", "\ufeff", "é", "-", "(", "<"):
            self.assertTrue(parsers.doi_syntax_ok(f"10.1000/a{ch}b"), f"U+{ord(ch):04X}")
        for ch in ("\u0085", "\u1680", "\u2028", "\u2029", "\u3000", " ", "\t"):
            self.assertFalse(parsers.doi_syntax_ok(f"10.1000/a{ch}b"), f"U+{ord(ch):04X}")


# --------------------------------------------------------------------------------------------
# NEW-L6 and NEW-N4: manifest wording
# --------------------------------------------------------------------------------------------


def _at(obj, path):
    for key in path.split("."):
        obj = obj[key]
    return obj


def _sentence_with(text: str, phrase: str) -> str:
    for sentence in re.split(r"(?<=\.)\s+", " ".join(text.split())):
        if phrase in sentence:
            return sentence
    raise AssertionError(f"{phrase!r} not found in {text!r}")


class ManifestEvidenceLabelTest(unittest.TestCase):
    # (manifest path, phrase of an external observation without an evidence record)
    UNEVIDENCED = (
        ("datasets.dblp.snapshot.reason", "2026-09-14"),
        ("datasets.dblp.snapshot.reason", "DC.Date"),
        ("datasets.dblp.license.notes", "November 22nd, 2019"),
        ("datasets.dblp.incremental_update", "No delta files"),
        ("datasets.openalex.size.expected.notes", "1898 part"),
        ("datasets.openalex.size.expected.notes", "517 part files"),
        ("datasets.openalex.schema_version.reason", "raw_orcid"),
        ("datasets.orcid.snapshot.reason", "10.23640/07243.30375589.v1"),
        ("datasets.orcid.snapshot.reason", "October 2012"),
        ("datasets.orcid.snapshot.reason", "403"),
        ("datasets.orcid.format.value", "eleven compressed files"),
        ("datasets.orcid.format.compression", "several tar.gz"),
        ("datasets.orcid.size.expected.reason", "403"),
        ("datasets.orcid.synthetic_identifier_risk", "403"),
        ("datasets.crossref.retrieval.full_command", "18 USD"),
        ("datasets.crossref.integrity.checksum.plan", "No checksums"),
    )

    @classmethod
    def setUpClass(cls):
        cls.m = support.load_manifest(support.DATASETS_DIR / "dataset-manifest.yaml")

    def test_unevidenced_observations_are_labelled(self):
        for path, phrase in self.UNEVIDENCED:
            text = _at(self.m, path)
            sentence = _sentence_with(text, phrase)
            self.assertIn("no evidence record", sentence, f"{path}: {sentence}")

    def test_limitations_from_the_release_notes_are_labelled(self):
        for item in self.m["datasets"]["openalex"]["limitations"]:
            if "RELEASE 20" in item:
                self.assertIn("no evidence record", item)

    def test_evidenced_part_of_the_openalex_notes_is_in_the_excerpt(self):
        excerpt = json.loads((support.DATASETS_DIR / "evidence/openalex/works-size.json").read_text(encoding="utf-8"))["excerpt"]
        for value in ("755513952946", "586176148"):
            self.assertIn(value, excerpt)
        for value in ("1898", "74121890690", "101066311"):
            self.assertNotIn(value, excerpt, "labelled as no evidence record, so it must not be in the excerpt")


class OrcidLabelBasisTest(unittest.TestCase):
    def test_label_basis_is_the_url_path_not_a_figshare_title(self):
        m = support.load_manifest(support.DATASETS_DIR / "dataset-manifest.yaml")
        labels = m["datasets"]["orcid"]["snapshot_labels"]
        self.assertNotIn("slug of its figshare title", labels["rule"])
        self.assertIn("URL path", labels["rule"])
        self.assertIn("403", labels["rule"])
        (release,) = labels["releases"]
        self.assertIn("URL path", release["basis"])
        self.assertIn("403", release["basis"])
        segment = "ORCID_Public_Data_File_2026"
        excerpt = json.loads((support.DATASETS_DIR / "evidence/orcid/latest-release.json").read_text(encoding="utf-8"))["excerpt"]
        self.assertIn(f"/{segment}/34697766", excerpt)
        self.assertEqual(segment.lower().replace("_", "-"), release["label"])


if __name__ == "__main__":
    unittest.main()
