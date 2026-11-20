"""Test support for the dataset tests: a network-free stub fetcher and temp-tree helpers.

Run the suite with:  python3 -B -m unittest discover -s datasets/tests -v
(-B keeps __pycache__ out of datasets/, which is part of the test-marker hash.)
"""

from __future__ import annotations

import contextlib
import gzip
import io
import os
import shutil
import subprocess
import sys
import tempfile
import urllib.request
from pathlib import Path
from unittest import mock

sys.dont_write_bytecode = True

TESTS_DIR = Path(__file__).resolve().parent
DATASETS_DIR = TESTS_DIR.parent
SCRIPTS_DIR = DATASETS_DIR / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import dslib  # noqa: E402


class NetworkForbidden(AssertionError):
    pass


@contextlib.contextmanager
def forbid_network():
    """Patch urllib (urlopen and every OpenerDirector) so that any real network call fails."""

    def boom(*a, **k):
        raise NetworkForbidden("a test tried to use the network")

    with mock.patch("urllib.request.urlopen", side_effect=boom), mock.patch.object(urllib.request.OpenerDirector, "open", side_effect=boom):
        yield


class StubFetcher(dslib.Fetcher):
    """Serves canned responses. Enforces the same byte caps as UrllibFetcher.get.

    ``etags`` gives the current ETag per URL (default ``"stub-etag"``); ``stream_etags`` lets a
    test make the remote change between HEAD and GET. ``stream`` honours If-Range like a server:
    a resume whose validator differs from the current one raises ``ResumeRejected``.
    """

    def __init__(self, routes: dict, head_lengths: dict | None = None, head_status: int = 200, etags: dict | None = None, stream_etags: dict | None = None):
        self.routes = routes  # url -> (status, body bytes)
        self.head_lengths = head_lengths or {}
        self.head_status = head_status
        self.etags = etags or {}
        self.stream_etags = stream_etags or {}
        self.calls: list[tuple] = []

    def etag(self, url):
        return self.etags.get(url, '"stub-etag"')

    def head(self, url):
        self.calls.append(("HEAD", url))
        n = self.head_lengths.get(url)
        if n is None and url in self.routes:
            n = len(self.routes[url][1])
        headers = {"Last-Modified": "Thu, 01 Jan 2026 00:00:00 GMT"}
        if self.etag(url) is not None:
            headers["ETag"] = self.etag(url)
        if n is not None and n >= 0:
            headers["Content-Length"] = str(n)
        return dslib.HeadResult(self.head_status, headers)

    def get(self, url, max_bytes, byte_range=None, allow_prefix=False):
        self.calls.append(("GET", url, byte_range, max_bytes))
        if url not in self.routes:
            return dslib.GetResult(404, {}, b'{"error":"not found"}')
        status, body = self.routes[url]
        if byte_range is not None:
            lo, hi = byte_range
            if hi - lo + 1 > max_bytes:
                raise AssertionError("range larger than max_bytes")
            return dslib.GetResult(206, {}, body[lo : hi + 1])
        if len(body) > max_bytes:
            if not allow_prefix:
                raise dslib.DatasetError(f"response from {url} exceeds the {max_bytes}-byte limit; refusing it")
            return dslib.GetResult(status, {}, body[:max_bytes], True)
        return dslib.GetResult(status, {}, body)

    def stream(self, url, start, sink, max_bytes, if_range=None, if_match=None):
        self.calls.append(("STREAM", url, start, max_bytes, if_range, if_match))
        status, body = self.routes[url]
        if start == 0 and if_match is not None:
            current = self.stream_etags.get(url, self.etag(url))
            if if_match != current:  # what a server answers with 412 Precondition Failed
                raise dslib.PreconditionFailed(f"{url} changed after the HEAD request (412 Precondition Failed for If-Match {if_match})")
        if start > 0:
            current = self.stream_etags.get(url, self.etag(url))
            if if_range is None:
                raise dslib.DatasetError("a resumed download needs a validator for If-Range")
            if if_range != current:
                raise dslib.ResumeRejected(f"{url} changed since the partial download (If-Range answered 200)")
        chunk = body[start:]
        if len(chunk) > max_bytes:
            raise dslib.DatasetError(f"stream from {url} exceeded the approved {max_bytes} bytes; stopped")
        sink(chunk)
        return dslib.GetResult(206 if start else 200, {}, b"")

    def network_calls(self):
        return list(self.calls)


@contextlib.contextmanager
def temp_datasets_root():
    """A temporary directory that dslib treats as datasets/ (writes are confined to it)."""
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp).resolve() / "datasets"
        root.mkdir()
        with mock.patch.object(dslib, "DATASETS_ROOT", root):
            yield root


def _test_git_env() -> dict:
    env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
    env.update(
        {
            "GIT_CONFIG_GLOBAL": os.devnull,
            "GIT_CONFIG_NOSYSTEM": "1",
            "GIT_AUTHOR_NAME": "Test Human",
            "GIT_AUTHOR_EMAIL": "test@example.invalid",
            "GIT_COMMITTER_NAME": "Test Human",
            "GIT_COMMITTER_EMAIL": "test@example.invalid",
            "GIT_TERMINAL_PROMPT": "0",
        }
    )
    return env


def git(repo: Path, *args: str) -> subprocess.CompletedProcess:
    """Run git in a throwaway test repository (never this repository)."""
    return subprocess.run(
        ["git", "-C", str(repo), "-c", "commit.gpgsign=false", "-c", f"core.hooksPath={os.devnull}", *args],
        check=True,
        capture_output=True,
        env=_test_git_env(),
    )


@contextlib.contextmanager
def enable_test_roots(enabled: bool = True):
    """Switch dslib's test-only root setting (review 02 NEW-L2) for the duration of a block.

    This module attribute is the only way to enable it; no CLI flag or environment variable
    does. It is restored when the block ends."""
    with mock.patch.object(dslib, "_TEST_ROOTS_ENABLED", enabled):
        yield


@contextlib.contextmanager
def temp_git_repo(ignore_rule: str | None = "/datasets/raw/\n", manifest: bool = True, allow_test_roots: bool = True):
    """A throwaway git repository with datasets/ and docs/agent-runs/; dslib's datasets root
    points into it. ``ignore_rule`` is the .gitignore content (None for no .gitignore).
    ``manifest`` commits a copy of this repository's datasets/dataset-manifest.yaml (full mode
    reads its allow-list from the committed manifest). ``allow_test_roots`` switches dslib's
    test-only root setting on, so the repository may be passed as ``repo_root``."""
    with tempfile.TemporaryDirectory() as tmp:
        repo = Path(tmp).resolve() / "repo"
        (repo / "datasets").mkdir(parents=True)
        (repo / "docs" / "agent-runs").mkdir(parents=True)
        git(repo, "init", "-q")
        (repo / "README").write_text("throwaway test repository\n", encoding="utf-8")
        if ignore_rule is not None:
            (repo / ".gitignore").write_text(ignore_rule, encoding="utf-8")
        if manifest:
            shutil.copy2(DATASETS_DIR / "dataset-manifest.yaml", repo / "datasets" / "dataset-manifest.yaml")
        git(repo, "add", "-A")
        git(repo, "commit", "-q", "-m", "init")
        with mock.patch.object(dslib, "DATASETS_ROOT", repo / "datasets"), enable_test_roots(allow_test_roots):
            yield repo


def commit_file(repo: Path, rel: str, text: str, author: str | None = None) -> Path:
    """Write ``text`` (no newline translation) and commit it; ``author`` overrides the git author
    name (default Test Human)."""
    p = repo / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_bytes(text.encode("utf-8"))
    git(repo, "add", "--", rel)
    extra = ["--author", f"{author} <other@example.invalid>"] if author else []
    git(repo, "commit", "-q", *extra, "-m", f"add {rel}")
    return p


APPROVAL_REL = "docs/agent-runs/approvals/p9-test-dump.md"


def approval_lines(url: str, max_bytes: int = 2_000_000_000, by: str = "Test Human", on: str = "2026-01-02", version: str = "v2") -> list[str]:
    return [f"p9-approval: {version}", f"url: {url}", f"max-bytes: {max_bytes}", f"approved-by: {by}", f"approved-on: {on}"]


def approval_text(url: str, max_bytes: int = 2_000_000_000, by: str = "Test Human", on: str = "2026-01-02", fenced: bool = False, drop: str | None = None, extra: str = "", version: str = "v2") -> str:
    """A P9 approval record. By default the exact whole-file format (five lines, nothing else).
    ``fenced`` wraps it in a Markdown heading and code fence (the Phase 3 style, now refused);
    ``drop`` removes one field; ``extra`` appends text after the record."""
    lines = [l for l in approval_lines(url, max_bytes, by, on, version) if drop is None or not l.startswith(drop + ":")]
    body = "\n".join(lines) + "\n"
    if fenced:
        body = "# P9 approval\n\nRecorded by the human.\n\n```text\n" + body + "```\n"
    return body + extra


def commit_bytes(repo: Path, rel: str, data: bytes) -> Path:
    p = repo / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_bytes(data)
    git(repo, "add", "--", rel)
    git(repo, "commit", "-q", "-m", f"add {rel}")
    return p


@contextlib.contextmanager
def copied_datasets_tree():
    """Copy manifest, scripts, schemas, samples, evidence and evaluation sets to a temp dir for
    mutation tests."""
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp).resolve() / "datasets"
        root.mkdir()
        shutil.copy2(DATASETS_DIR / "dataset-manifest.yaml", root / "dataset-manifest.yaml")
        for d in ("scripts", "schemas", "samples", "evidence", "eval"):
            shutil.copytree(DATASETS_DIR / d, root / d, ignore=shutil.ignore_patterns("__pycache__"))
        yield root


def fake_dblp_dump(n_records: int = 30) -> bytes:
    """A small gzip 'dump' in DBLP layout. Records alternate single- and multi-author."""
    parts = ['<?xml version="1.0" encoding="ISO-8859-1"?>\n<!DOCTYPE dblp SYSTEM "dblp.dtd">\n<dblp>\n']
    for i in range(n_records):
        authors = "".join(f"<author>Stub Person {i}-{j}</author>\n" for j in range(1 + (i % 3)))
        ee = f"<ee>https://doi.org/10.5555/stub-{i:04d}</ee>\n" if i % 2 == 0 else ""
        parts.append(
            f'<article mdate="2026-01-01" key="journals/stub/S{i:04d}">\n{authors}'
            f"<title>Stub J&ouml;urnal Record {i}.</title>\n<year>2020</year>\n{ee}</article>\n"
        )
    parts.append("</dblp>\n")
    raw = "".join(parts).encode("iso-8859-1")
    buf = io.BytesIO()
    with gzip.GzipFile(fileobj=buf, mode="wb", mtime=0) as gz:
        gz.write(raw)
    return buf.getvalue()


def load_manifest(path: Path):
    return dslib.load_yaml(path)


def dump_yaml(obj, path: Path) -> None:
    import yaml  # PyYAML is required for the manifest tests, as for the validator

    path.write_text(yaml.safe_dump(obj, sort_keys=False, allow_unicode=True), encoding="utf-8")
