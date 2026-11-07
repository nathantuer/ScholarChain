"""Shared helpers for ScholarChain dataset scripts (owner: dataset-engineer).

Python 3 standard library only. PyYAML is imported lazily by the code that needs it
(see ``load_yaml``), so that a missing PyYAML is reported clearly instead of as a traceback.

Policy encoded here (P9; work orders Phase 3 dispatch 02 and repair dispatch 05):

* Every retrieval is bounded. ``RETRIEVAL_CAP_BYTES`` (100 MB, decimal) is the hard cap for
  one retrieval. Anything larger, or of unknown size, needs an explicit full-retrieval flag and
  a structured approval record (``p9-approval: v1``) that the human has committed under
  ``docs/agent-runs/`` (``check_approval``). No CLI flag or environment variable can move the
  approval root. A Python function parameter can, but only while the test support has set
  ``_TEST_ROOTS_ENABLED`` (``resolve_roots``); otherwise any other root is refused.
* Scripts write only under ``datasets/``. ``ensure_under_datasets`` resolves symlinks and
  refuses any other destination. A full retrieval also refuses a destination that git does not
  ignore (``check_git_ignored``), because the human has not yet decided where full retrievals go.
* Requests never carry an email address, account, or API key: ``check_request_url`` rejects
  URLs with user info, ``mailto``, ``email``, ``api_key``, ``apikey``, ``key`` or ``token``
  parameters. The Crossref and OpenAlex anonymous pools are used. Every redirect target is
  re-checked (https only, an allowed host) by ``SafeRedirectHandler``.
* A resumed download is guarded by the validator (ETag or Last-Modified) of its first response,
  sent as ``If-Range``; a changed or missing validator restarts the download from byte 0. A
  download from byte 0 sends the strong ETag from HEAD as ``If-Match`` and refuses on 412.
* Every git query runs with ``GIT_HARDENING_ARGS`` (no replace refs, literal pathspecs, no
  attributes or personal excludes file) and without system or global git configuration.
* Output is deterministic: canonical JSON (sorted keys, no timestamps) and atomic writes that
  leave an identical existing file untouched.
"""

from __future__ import annotations

import datetime as _dt
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
import urllib.error
import urllib.parse
import urllib.request
import zlib
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, Mapping, Optional

sys.dont_write_bytecode = True

# --------------------------------------------------------------------------------------------
# Constants
# --------------------------------------------------------------------------------------------

DATASETS_ROOT = Path(__file__).resolve().parents[1]
REPO_ROOT = DATASETS_ROOT.parent
APPROVALS_ROOT = REPO_ROOT / "docs" / "agent-runs"
MANIFEST_PATH = DATASETS_ROOT / "dataset-manifest.yaml"

RETRIEVAL_CAP_BYTES = 100 * 1000 * 1000  # P9: 100 MB per retrieval (decimal, the stricter reading)
SAMPLE_FILE_MAX_BYTES = 256 * 1024  # shared contract S5
SAMPLE_SOURCE_MAX_BYTES = 1024 * 1024  # shared contract S5

# Shared contract S1: manifest key -> core SourceType wire value.
SOURCE_KEYS: Mapping[str, str] = {
    "dblp": "DBLP",
    "openalex": "OPENALEX",
    "orcid": "ORCID",
    "crossref": "CROSSREF",
    "semantic_scholar": "SEMANTIC_SCHOLAR",
    "arxiv": "ARXIV",
    "opencitations": "OPENCITATIONS",
}
SELECTED_SOURCE_KEYS = ("dblp", "openalex", "orcid", "crossref")

# Shared contract S2 namespaces.
IDENTIFIER_NAMESPACES = ("dblp", "dblp-pid", "doi", "openalex", "orcid", "arxiv")

FACT_STATUSES = ("verified", "pending_verification", "unresolved")

S3_RAW_PREFIX_TEMPLATE = "s3://{raw_bucket}/raw/{source_key}/snapshot={snapshot}/"

USER_AGENT = "ScholarChain-dataset-engineer/1 (bounded sample retrieval; no account)"

_FORBIDDEN_QUERY_KEYS = {"mailto", "email", "api_key", "apikey", "key", "token", "access_token"}
_EMAIL_RE = re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")
_DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")

# Hosts that a redirect may lead to (L5). A redirect to the request's own host is also allowed.
REDIRECT_ALLOWED_HOSTS = frozenset({"dblp.org", "api.crossref.org", "api.openalex.org", "openalex.s3.amazonaws.com"})
MAX_REDIRECTS = 5

# Shared contract S3a (amendment A1): snapshot labels. No ':' so that a label is a safe S3 key
# segment and Hadoop or Spark partition value. 'unresolved' (any case) is not a label.
SNAPSHOT_LABEL_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]*$")
SNAPSHOT_LABEL_KINDS = ("release-date", "release-name", "rolling", "api")
_SLUG_RE = re.compile(r"^[a-z0-9]+(?:-[a-z0-9]+)*$")


class DatasetError(Exception):
    """A clear, user-facing error. Scripts print it and exit non-zero."""


class ResumeRejected(DatasetError):
    """The server did not honour If-Range (the remote changed); the caller restarts from 0."""


class PreconditionFailed(DatasetError):
    """The server answered 412 to If-Match: the remote changed after HEAD. The caller refuses."""


# --------------------------------------------------------------------------------------------
# Paths and files
# --------------------------------------------------------------------------------------------


def ensure_under_datasets(path: Path | str, root: Path | None = None) -> Path:
    """Resolve ``path`` and refuse it unless it lies inside ``root`` (default ``datasets/``)."""
    base = (root or DATASETS_ROOT).resolve()
    p = Path(path)
    if not p.is_absolute():
        p = Path.cwd() / p
    resolved = p.resolve()
    try:
        resolved.relative_to(base)
    except ValueError:
        raise DatasetError(f"refusing to write outside {base}: {resolved}") from None
    if resolved == base:
        raise DatasetError(f"refusing to write the datasets root itself: {resolved}")
    return resolved


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def write_if_changed(path: Path | str, data: bytes, root: Path | None = None) -> bool:
    """Atomically write ``data`` to ``path`` (under ``datasets/``). Returns True if changed.

    An existing file with identical bytes is left untouched, so reruns are no-ops.
    """
    target = ensure_under_datasets(path, root)
    if target.exists() and target.read_bytes() == data:
        return False
    target.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(prefix=".tmp-", dir=str(target.parent))
    try:
        with os.fdopen(fd, "wb") as fh:
            fh.write(data)
        os.replace(tmp, target)
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)
    return True


def canonical_json(obj: object, indent: Optional[int] = None) -> str:
    """Deterministic JSON: sorted keys, UTF-8 text, no trailing spaces."""
    if indent is None:
        return json.dumps(obj, sort_keys=True, ensure_ascii=False, separators=(",", ":"))
    return json.dumps(obj, sort_keys=True, ensure_ascii=False, indent=indent)


def check_date(value: str, what: str = "date") -> str:
    if not isinstance(value, str) or not _DATE_RE.fullmatch(value):
        raise DatasetError(f"{what} must be YYYY-MM-DD, got {value!r}")
    try:
        _dt.date.fromisoformat(value)
    except ValueError:
        raise DatasetError(f"{what} is not a calendar date: {value!r}") from None
    return value


def today_utc() -> str:
    return _dt.datetime.now(_dt.timezone.utc).date().isoformat()


# --------------------------------------------------------------------------------------------
# Snapshot labels (shared contract S3a)
# --------------------------------------------------------------------------------------------


def snapshot_label_problem(label: object) -> Optional[str]:
    """None if ``label`` is a valid S3a snapshot label, otherwise the reason it is not."""
    if not isinstance(label, str) or not label:
        return f"snapshot label must be a non-empty string, got {label!r}"
    if label.lower() == "unresolved":
        return "'unresolved' is not a snapshot label (S3a); an unpinned release keeps snapshot: null"
    if not SNAPSHOT_LABEL_RE.fullmatch(label):
        return f"snapshot label {label!r} does not match {SNAPSHOT_LABEL_RE.pattern} (S3a: no ':', spaces or '/')"
    return None


def label_rule_problem(kind: object, label: object, date: Optional[str]) -> Optional[str]:
    """Check one label against the S3a mapping rule of its kind.

    ``release-date``: the ISO date of a dated release. ``release-name``: a lower-case slug of a
    release name without a date. ``rolling`` and ``api``: ``<kind>-<retrieval date>``, where
    ``date`` is the retrieval date.
    """
    base = snapshot_label_problem(label)
    if base:
        return base
    assert isinstance(label, str)
    if kind not in SNAPSHOT_LABEL_KINDS:
        return f"label kind must be one of {', '.join(SNAPSHOT_LABEL_KINDS)}, got {kind!r}"
    if kind in ("rolling", "api"):
        if not isinstance(date, str):
            return f"a {kind} label needs its retrieval date"
        if label != f"{kind}-{date}":
            return f"a {kind} label must be '{kind}-<retrieval date>' ('{kind}-{date}'), got {label!r}"
    elif kind == "release-date":
        try:
            check_date(label, "release-date label")
        except DatasetError as exc:
            return str(exc)
    elif not _SLUG_RE.fullmatch(label):
        return f"a release-name label must be a lower-case slug (a-z, 0-9, '-'), got {label!r}"
    return None


# --------------------------------------------------------------------------------------------
# YAML
# --------------------------------------------------------------------------------------------


def _yaml_module():
    try:
        import yaml  # type: ignore
    except ImportError:
        raise DatasetError(
            "PyYAML is required to read the dataset manifest but is not installed in this "
            f"interpreter ({sys.executable}). It is not project-pinned and must not be "
            "pip-installed by an agent; use an interpreter that provides PyYAML 6.x."
        ) from None
    return yaml


def load_yaml_text(text: str, where: str):
    """Parse YAML text (for example a committed manifest read with ``git show``)."""
    yaml = _yaml_module()
    try:
        return yaml.safe_load(text)
    except yaml.YAMLError as exc:
        raise DatasetError(f"manifest is not valid YAML: {where}: {exc}") from None


def load_yaml(path: Path):
    """Load YAML with PyYAML, failing clearly when PyYAML is missing."""
    try:
        import yaml  # type: ignore
    except ImportError:
        raise DatasetError(
            "PyYAML is required to read the dataset manifest but is not installed in this "
            f"interpreter ({sys.executable}). It is not project-pinned and must not be "
            "pip-installed by an agent; use an interpreter that provides PyYAML 6.x."
        ) from None
    try:
        with open(path, "r", encoding="utf-8") as fh:
            return yaml.safe_load(fh)
    except FileNotFoundError:
        raise DatasetError(f"manifest not found: {path}") from None
    except yaml.YAMLError as exc:
        raise DatasetError(f"manifest is not valid YAML: {path}: {exc}") from None


# --------------------------------------------------------------------------------------------
# Git (read-only queries)
# --------------------------------------------------------------------------------------------


# Review 02 NEW-L2. The Python parameters ``repo_root`` and ``approvals_root`` of
# ``check_approval``, ``check_git_ignored``, ``check_size_policy``, ``fetch_sample.run_full`` and
# ``fetch_sample.main`` exist so the tests can use a throwaway git repository. Outside the tests
# they must name this repository and its docs/agent-runs/, or the call is refused. Only the test
# support code (datasets/tests/support.py, ``temp_git_repo``) switches this flag on, by patching
# the module attribute for the duration of one test. No CLI flag, environment variable or
# configuration file reads or sets it.
_TEST_ROOTS_ENABLED = False


def resolve_roots(repo_root: Path | None = None, approvals_root: Path | None = None) -> tuple[Path, Path]:
    """Return (repository root, approvals root), refusing test-only roots outside the tests."""
    real_repo = REPO_ROOT.resolve()
    real_approvals = (REPO_ROOT / "docs" / "agent-runs").resolve()
    repo = Path(repo_root).resolve() if repo_root is not None else real_repo
    approvals = Path(approvals_root).resolve() if approvals_root is not None else (repo / "docs" / "agent-runs").resolve()
    if not _TEST_ROOTS_ENABLED:
        if repo != real_repo:
            raise DatasetError(
                f"repo_root {repo} is not this repository ({real_repo}); another repository root is "
                "a test-only setting and is refused outside the dataset tests"
            )
        if approvals != real_approvals:
            raise DatasetError(
                f"approvals_root {approvals} is not {real_approvals}; another approvals root is a "
                "test-only setting and is refused outside the dataset tests"
            )
    return repo, approvals


# Review 02 NEW-L3 and NEW-L4. Every git query ignores replace refs (a replace ref could make
# ``git show HEAD:<path>`` return other content than the committed blob), treats pathspecs
# literally (a glob such as ``[a].md`` must not match ``a.md``), and ignores any attributes file
# and personal excludes file from the configuration. The system and global configuration files
# are not read at all (GIT_CONFIG_NOSYSTEM, GIT_CONFIG_GLOBAL in ``_git_env``).
# ``git check-ignore`` refuses every pathspec magic, including ``--literal-pathspecs`` ("pathspec
# magic not supported by this command: 'literal'"), so it runs without that one option, and
# ``check_git_ignored`` refuses any path that contains a glob or magic character instead.
GIT_HARDENING_ARGS = (
    "--no-replace-objects",
    "--literal-pathspecs",
    "-c",
    f"core.attributesFile={os.devnull}",
    "-c",
    f"core.excludesFile={os.devnull}",
)


def _git_env() -> dict:
    """Environment for git subprocesses: no GIT_* overrides (GIT_DIR, GIT_INDEX_FILE, ...), no
    system or global configuration, no replace refs."""
    env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
    env["GIT_TERMINAL_PROMPT"] = "0"
    env["GIT_CONFIG_NOSYSTEM"] = "1"
    env["GIT_CONFIG_GLOBAL"] = os.devnull
    env["GIT_NO_REPLACE_OBJECTS"] = "1"
    return env


def git(repo_root: Path, *args: str, literal_pathspecs: bool = True) -> subprocess.CompletedProcess:
    """Run a read-only git query in ``repo_root``. Never raises on a non-zero exit."""
    hardening = [a for a in GIT_HARDENING_ARGS if literal_pathspecs or a != "--literal-pathspecs"]
    try:
        return subprocess.run(
            ["git", *hardening, "-C", str(repo_root), *args],
            capture_output=True,
            env=_git_env(),
            timeout=60,
        )
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise DatasetError(f"cannot run git in {repo_root}: {exc}") from None


def committed_text(repo: Path, rel: str, what: str) -> str:
    """The content of ``rel`` at HEAD, only if it is tracked and unmodified against HEAD."""
    if git(repo, "ls-files", "--error-unmatch", "--", rel).returncode != 0:
        raise DatasetError(f"{what} {rel} is not tracked by git; only a record the human has committed counts")
    if git(repo, "diff", "--quiet", "HEAD", "--", rel).returncode != 0:
        raise DatasetError(f"{what} {rel} differs from HEAD (modified, staged or not committed); only the committed record counts")
    shown = git(repo, "show", f"HEAD:{rel}")
    if shown.returncode != 0:
        raise DatasetError(f"{what} {rel} is not in HEAD")
    return shown.stdout.decode("utf-8", errors="replace")


# ``git check-ignore -v`` prints "<source>:<line>:<pattern><TAB><path>".
_PATHSPEC_SPECIAL_RE = re.compile(r"[*?\[\]\\:!]")
_CHECK_IGNORE_V_RE = re.compile(r"(?P<source>.+?):(?P<line>[0-9]+):(?P<pattern>[^\t]*)\t(?P<path>.*)")

_STAGING_REFUSAL = (
    "so a large file could be committed by accident and would be hashed by every test-marker "
    "check. Where approved full retrievals go is an open human decision (manifest "
    "retrieval_policy.full_retrieval_staging); this script adds no ignore rule (.gitignore "
    "belongs to build-engineer)."
)


def check_git_ignored(path: Path, repo_root: Path | None = None) -> None:
    """Refuse unless a committed ``.gitignore`` of the repository ignores ``path``.

    1. ``git check-ignore -q`` succeeds (with the hardening of ``git``: no personal excludes
       file, no global configuration).
    2. ``git check-ignore -v`` names the matching rule. Its source must be a ``.gitignore`` file
       inside the working tree (not ``.git/info/exclude`` or any other file under ``.git/``,
       not an absolute path), tracked and unmodified against HEAD, and the pattern must not be a
       negation (review 02 NEW-L4). ``-v`` reads ignore rules, not file contents.
    """
    root, _ = resolve_roots(repo_root, None)
    try:
        rel = path.resolve().relative_to(root)
    except ValueError:
        raise DatasetError(f"{path} is not inside the repository {root}") from None
    if _PATHSPEC_SPECIAL_RE.search(rel.as_posix()):
        raise DatasetError(f"full retrieval refused: the destination {rel} contains a glob or pathspec character (* ? [ ] \\ : !)")
    res = git(root, "check-ignore", "-q", "--", rel.as_posix(), literal_pathspecs=False)
    if res.returncode != 0:
        raise DatasetError(f"full retrieval refused: the destination {rel} is not git-ignored, {_STAGING_REFUSAL}")
    verbose = git(root, "check-ignore", "-v", "--", rel.as_posix(), literal_pathspecs=False)
    lines = verbose.stdout.decode("utf-8", errors="replace").splitlines()
    m = _CHECK_IGNORE_V_RE.fullmatch(lines[0]) if verbose.returncode == 0 and len(lines) == 1 else None
    if m is None:
        raise DatasetError(f"full retrieval refused: cannot tell which ignore rule matches {rel} (git check-ignore -v gave no single rule)")
    source, pattern = m.group("source"), m.group("pattern")
    src = Path(source)
    if (
        src.is_absolute()
        or source.startswith('"')
        or src.name != ".gitignore"
        or ".git" in src.parts
        or ".." in src.parts
    ):
        raise DatasetError(
            f"full retrieval refused: {rel} is ignored only by {source}:{m.group('line')} ({pattern!r}), "
            f"which is not a .gitignore file of the repository (for example .git/info/exclude); {_STAGING_REFUSAL}"
        )
    if pattern.startswith("!"):
        raise DatasetError(f"full retrieval refused: the rule matching {rel} is a negation ({source}: {pattern!r})")
    try:
        committed_text(root, src.as_posix(), "ignore file")
    except DatasetError as exc:
        raise DatasetError(f"full retrieval refused: {rel} is ignored by {source}, but {exc}; {_STAGING_REFUSAL}") from None


# --------------------------------------------------------------------------------------------
# Network: bounded fetcher (replaceable by a stub in tests)
# --------------------------------------------------------------------------------------------


def check_request_url(url: str) -> str:
    """Reject anything but plain https URLs without credentials or contact parameters."""
    parsed = urllib.parse.urlsplit(url)
    if parsed.scheme != "https":
        raise DatasetError(f"only https URLs are allowed: {url}")
    if parsed.username or parsed.password or "@" in parsed.netloc:
        raise DatasetError(f"URL must not carry user info: {url}")
    for key, _ in urllib.parse.parse_qsl(parsed.query, keep_blank_values=True):
        if key.lower() in _FORBIDDEN_QUERY_KEYS:
            raise DatasetError(f"URL must not carry an account, email or key parameter ({key}): {url}")
    if _EMAIL_RE.search(urllib.parse.unquote(url)):
        raise DatasetError(f"URL must not contain an email address: {url}")
    return url


def check_redirect(from_url: str, to_url: str) -> str:
    """A redirect target must pass ``check_request_url`` and stay on an allowed host."""
    try:
        check_request_url(to_url)
    except DatasetError as exc:
        raise DatasetError(f"refusing redirect from {from_url} to {to_url}: {exc}") from None
    to_host = (urllib.parse.urlsplit(to_url).hostname or "").lower()
    from_host = (urllib.parse.urlsplit(from_url).hostname or "").lower()
    if to_host != from_host and to_host not in REDIRECT_ALLOWED_HOSTS:
        raise DatasetError(
            f"refusing redirect from {from_url} to {to_url}: host {to_host!r} is neither the "
            f"request host nor one of {', '.join(sorted(REDIRECT_ALLOWED_HOSTS))}"
        )
    return to_url


class SafeRedirectHandler(urllib.request.HTTPRedirectHandler):
    """Re-checks every redirect target (L5) and follows at most ``MAX_REDIRECTS``."""

    max_redirections = MAX_REDIRECTS
    max_repeats = 2

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        target = urllib.parse.urljoin(req.full_url, newurl)
        check_redirect(req.full_url, target)
        return super().redirect_request(req, fp, code, msg, headers, target)


def build_opener() -> urllib.request.OpenerDirector:
    return urllib.request.build_opener(SafeRedirectHandler)


@dataclass
class HeadResult:
    status: int
    headers: Mapping[str, str]

    def content_length(self) -> Optional[int]:
        raw = self.header("content-length")
        if raw is None:
            return None
        try:
            n = int(raw)
        except ValueError:
            return None
        return n if n >= 0 else None

    def header(self, name: str) -> Optional[str]:
        for k, v in self.headers.items():
            if k.lower() == name.lower():
                return v
        return None


@dataclass
class GetResult:
    status: int
    headers: Mapping[str, str]
    body: bytes
    truncated: bool = False  # True only when the caller allowed a prefix read and hit the cap


def resume_validator(etag: Optional[str], last_modified: Optional[str]) -> Optional[str]:
    """The value to send as If-Range: a strong ETag, else Last-Modified, else None.

    A weak ETag (``W/...``) cannot be used with If-Range (RFC 9110 13.1.5).
    """
    if etag and not etag.startswith("W/"):
        return etag
    if last_modified:
        return last_modified
    return None


class Fetcher:
    """Interface. ``UrllibFetcher`` talks to the network; tests use a stub."""

    def head(self, url: str) -> HeadResult:  # pragma: no cover - interface
        raise NotImplementedError

    def get(
        self,
        url: str,
        max_bytes: int,
        byte_range: Optional[tuple[int, int]] = None,
        allow_prefix: bool = False,
    ) -> GetResult:  # pragma: no cover - interface
        raise NotImplementedError

    def stream(
        self,
        url: str,
        start: int,
        sink: Callable[[bytes], None],
        max_bytes: int,
        if_range: Optional[str] = None,
        if_match: Optional[str] = None,
    ) -> GetResult:  # pragma: no cover - interface
        """Stream ``url`` from byte ``start``. With ``start > 0`` the request carries ``Range``
        and ``If-Range: <if_range>``; a full (200) answer means the remote changed, and the
        fetcher raises ``ResumeRejected`` before writing anything. With ``start == 0`` and
        ``if_match`` (a strong ETag from HEAD) the request carries ``If-Match``; a 412 answer
        means the remote changed after HEAD, and the fetcher raises ``PreconditionFailed``
        (review 02 NEW-L5)."""
        raise NotImplementedError


class UrllibFetcher(Fetcher):
    """Bounded HTTPS fetcher on urllib. Never sends credentials or contact details."""

    def __init__(self, timeout: float = 30.0, opener: Optional[urllib.request.OpenerDirector] = None) -> None:
        self.timeout = timeout
        self.opener = opener or build_opener()
        self.log: list[dict] = []

    def _request(self, url: str, method: str, extra: Optional[dict] = None) -> urllib.request.Request:
        check_request_url(url)
        headers = {"User-Agent": USER_AGENT, "Accept-Encoding": "identity"}
        if extra:
            headers.update(extra)
        return urllib.request.Request(url, method=method, headers=headers)

    def _open(self, req: urllib.request.Request):
        return self.opener.open(req, timeout=self.timeout)

    def head(self, url: str) -> HeadResult:
        req = self._request(url, "HEAD")
        try:
            with self._open(req) as resp:
                res = HeadResult(resp.status, dict(resp.headers.items()))
        except urllib.error.HTTPError as exc:
            res = HeadResult(exc.code, dict(exc.headers.items()) if exc.headers else {})
        self.log.append({"method": "HEAD", "url": url, "status": res.status, "content_length": res.content_length()})
        return res

    def get(self, url, max_bytes, byte_range=None, allow_prefix=False):
        if max_bytes <= 0 or max_bytes > RETRIEVAL_CAP_BYTES:
            raise DatasetError(f"max_bytes must be in 1..{RETRIEVAL_CAP_BYTES}, got {max_bytes}")
        extra = {}
        if byte_range is not None:
            lo, hi = byte_range
            if hi - lo + 1 > max_bytes:
                raise DatasetError("requested byte range exceeds max_bytes")
            extra["Range"] = f"bytes={lo}-{hi}"
        req = self._request(url, "GET", extra)
        try:
            resp = self._open(req)
        except urllib.error.HTTPError as exc:
            body = exc.read(4096) if exc.fp else b""
            self.log.append({"method": "GET", "url": url, "status": exc.code, "bytes": len(body)})
            return GetResult(exc.code, dict(exc.headers.items()) if exc.headers else {}, body)
        with resp:
            buf = resp.read(max_bytes + 1)
            truncated = False
            if len(buf) > max_bytes:
                if not allow_prefix:
                    self.log.append({"method": "GET", "url": url, "status": resp.status, "bytes": len(buf), "refused": True})
                    raise DatasetError(
                        f"response from {url} exceeds the {max_bytes}-byte limit; refusing it "
                        "(raise the limit within the hard maximum, or use a smaller request)"
                    )
                buf = buf[:max_bytes]
                truncated = True
            res = GetResult(resp.status, dict(resp.headers.items()), buf, truncated)
        self.log.append({"method": "GET", "url": url, "status": res.status, "bytes": len(res.body)})
        return res

    def stream(self, url, start, sink, max_bytes, if_range=None, if_match=None):
        extra = None
        if start > 0:
            if not if_range:
                raise DatasetError("a resumed download needs a validator for If-Range")
            extra = {"Range": f"bytes={start}-", "If-Range": if_range}
        elif if_match:
            if if_match.startswith("W/"):
                raise DatasetError("If-Match needs a strong ETag, not a weak one")
            extra = {"If-Match": if_match}
        req = self._request(url, "GET", extra)
        total = 0
        try:
            resp = self._open(req)
        except urllib.error.HTTPError as exc:
            self.log.append({"method": "GET-STREAM", "url": url, "status": exc.code, "bytes": 0, "start": start})
            if exc.code == 412:
                raise PreconditionFailed(
                    f"{url} changed after the HEAD request (412 Precondition Failed for If-Match "
                    f"{if_match}); nothing was written; rerun to start again from a fresh HEAD"
                ) from None
            raise DatasetError(f"GET {url} returned HTTP {exc.code}") from None
        with resp:
            if start > 0:
                if resp.status == 200:
                    raise ResumeRejected(f"{url} changed since the partial download (If-Range answered 200)")
                content_range = resp.headers.get("Content-Range", "")
                if resp.status != 206 or not content_range.startswith(f"bytes {start}-"):
                    raise DatasetError(
                        f"server did not honour the resume range for {url} (status {resp.status}, "
                        f"Content-Range {content_range!r})"
                    )
            while True:
                chunk = resp.read(1 << 20)
                if not chunk:
                    break
                total += len(chunk)
                if total > max_bytes:
                    raise DatasetError(f"stream from {url} exceeded the approved {max_bytes} bytes; stopped")
                sink(chunk)
            status, headers = resp.status, dict(resp.headers.items())
        self.log.append({"method": "GET-STREAM", "url": url, "status": status, "bytes": total, "start": start})
        return GetResult(status, headers, b"")


# --------------------------------------------------------------------------------------------
# Size policy and approvals (P9)
# --------------------------------------------------------------------------------------------

APPROVAL_FORMAT = "v1"
APPROVAL_FIELDS = ("p9-approval", "url", "max-bytes", "approved-by", "approved-on")
_APPROVAL_LINE_RE = re.compile(r"^(p9-approval|url|max-bytes|approved-by|approved-on): (\S(?:.*\S)?)$")
_MAX_BYTES_RE = re.compile(r"^[1-9][0-9]{0,15}$")


@dataclass(frozen=True)
class Approval:
    path: Path
    url: str
    max_bytes: int
    approved_by: str
    approved_on: str


def parse_approval_text(text: str, where: str) -> dict:
    """Parse the structured P9 approval record (format ``p9-approval: v1``).

    Every field is one line ``<field>: <value>`` at the start of the line (plain or inside a
    fenced block), and each field appears exactly once. Lines that do not start with a field name
    are ignored, so ``NOT p9-approval: v1`` or ``- url: ...`` is not a field.
    """
    found: dict[str, list[str]] = {f: [] for f in APPROVAL_FIELDS}
    for raw in text.splitlines():
        m = _APPROVAL_LINE_RE.fullmatch(raw.rstrip("\r"))
        if m:
            found[m.group(1)].append(m.group(2))
    for f in APPROVAL_FIELDS:
        if not found[f]:
            raise DatasetError(f"approval record {where} is missing the field '{f}: ...' (format p9-approval: v1)")
        if len(found[f]) > 1:
            raise DatasetError(f"approval record {where} has the field '{f}' {len(found[f])} times; it must appear exactly once")
    return {f: v[0] for f, v in found.items()}


def check_approval(
    approval: Optional[str],
    url: str,
    size: Optional[int],
    *,
    approvals_root: Path | None = None,
    repo_root: Path | None = None,
) -> Approval:
    """Accept a P9 approval only if every check passes; otherwise raise ``DatasetError``.

    1. ``approval`` names a file under ``docs/agent-runs/`` (``approvals_root``) of the
       repository (``repo_root``). Both roots are Python parameters for tests only; no CLI flag
       or environment variable moves them, and ``resolve_roots`` refuses any other value unless
       the test support has switched ``_TEST_ROOTS_ENABLED`` on (review 02 NEW-L2).
    2. The file is tracked by git (``git ls-files --error-unmatch``) and unmodified against HEAD
       (``git diff --quiet HEAD --``): only a record the human has committed counts.
    3. The committed content (``git show HEAD:<path>``) is a structured record with each field
       exactly once: ``p9-approval: v1``, ``url: <exact URL>``, ``max-bytes: <integer>``,
       ``approved-by: <name>``, ``approved-on: <YYYY-MM-DD>``.
    4. ``url`` equals the request URL exactly, and the remote ``size`` (when known) is at most
       ``max-bytes``. ``approved-on`` is a real date that is not in the future.
    """
    if not approval:
        raise DatasetError(
            f"retrieval of {url} needs a recorded human approval (P9): pass --approval "
            "docs/agent-runs/<phase>/<file>, a committed record with the lines 'p9-approval: v1', "
            "'url: <exact URL>', 'max-bytes: <integer>', 'approved-by: <name>', 'approved-on: <YYYY-MM-DD>'"
        )
    repo, root = resolve_roots(repo_root, approvals_root)
    p = Path(approval)
    if not p.is_absolute():
        p = repo / p
    p = p.resolve()
    try:
        p.relative_to(root)
    except ValueError:
        raise DatasetError(f"approval record must live under {root}: {p}") from None
    try:
        rel = p.relative_to(repo).as_posix()
    except ValueError:
        raise DatasetError(f"approval record {p} is not inside the repository {repo}") from None
    if not p.is_file():
        raise DatasetError(f"approval record not found: {p}")
    fields = parse_approval_text(committed_text(repo, rel, "approval record"), rel)
    if fields["p9-approval"] != APPROVAL_FORMAT:
        raise DatasetError(f"approval record {rel} has p9-approval {fields['p9-approval']!r}; expected {APPROVAL_FORMAT!r}")
    if fields["url"] != url:
        raise DatasetError(f"approval record {rel} approves {fields['url']!r}, not exactly the request URL {url!r}")
    if not _MAX_BYTES_RE.fullmatch(fields["max-bytes"]):
        raise DatasetError(f"approval record {rel} has max-bytes {fields['max-bytes']!r}; expected a positive integer")
    max_bytes = int(fields["max-bytes"])
    if size is not None and size > max_bytes:
        raise DatasetError(f"remote size {size} bytes of {url} is above the approved max-bytes {max_bytes} ({rel})")
    try:
        check_date(fields["approved-on"], f"approval record {rel} approved-on")
    except DatasetError as exc:
        raise DatasetError(str(exc)) from None
    if fields["approved-on"] > today_utc():
        raise DatasetError(f"approval record {rel} is dated in the future ({fields['approved-on']})")
    return Approval(p, fields["url"], max_bytes, fields["approved-by"], fields["approved-on"])


def check_size_policy(
    url: str,
    content_length: Optional[int],
    approval: Optional[str],
    *,
    approvals_root: Path | None = None,
    repo_root: Path | None = None,
) -> tuple[str, Optional[Approval]]:
    """Return (decision line, approval or None); raise DatasetError when the retrieval is refused."""
    resolve_roots(repo_root, approvals_root)  # NEW-L2: refuse test-only roots on every path
    if content_length is not None and content_length <= RETRIEVAL_CAP_BYTES:
        return f"{url} is {content_length} bytes (within the {RETRIEVAL_CAP_BYTES}-byte cap)", None
    try:
        appr = check_approval(approval, url, content_length, approvals_root=approvals_root, repo_root=repo_root)
    except DatasetError as exc:
        what = "of unknown size" if content_length is None else f"{content_length} bytes, above the {RETRIEVAL_CAP_BYTES}-byte cap (P9)"
        raise DatasetError(f"{url} is {what}. {exc}") from None
    what = "of unknown size" if content_length is None else f"{content_length} bytes (above cap)"
    return (
        f"{url} is {what}; proceeding under committed approval {appr.path.name} "
        f"(max-bytes {appr.max_bytes}, approved by {appr.approved_by} on {appr.approved_on})",
        appr,
    )


# --------------------------------------------------------------------------------------------
# Partial gzip decoding (DBLP head sample)
# --------------------------------------------------------------------------------------------


def gunzip_prefix(data: bytes, max_output: int) -> bytes:
    """Decompress a (possibly truncated) gzip prefix, producing at most ``max_output`` bytes."""
    d = zlib.decompressobj(16 + zlib.MAX_WBITS)
    try:
        out = d.decompress(data, max_output)
    except zlib.error as exc:
        raise DatasetError(f"input is not a valid gzip stream: {exc}") from None
    return out


def is_gzip(data: bytes) -> bool:
    return data[:2] == b"\x1f\x8b"
