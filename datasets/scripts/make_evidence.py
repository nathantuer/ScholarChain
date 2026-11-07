#!/usr/bin/env python3
"""Build evidence records for verified manifest facts (owner: dataset-engineer). No network.

An evidence record (review 01 M7) shows what a publisher's server sent on a given day, without
committing a copy of the third-party page. It holds the URL, the retrieval date, the HTTP method
and status, the byte size and SHA-256 of the body exactly as curl received it (for a HEAD
request: of the response header block), and a short verbatim excerpt (at most
``MAX_EXCERPT_CHARS`` characters) that supports the fact.

Input is a JSON spec, a list of entries:

  {"source_key": "dblp", "id": "license-cc0", "url": "https://...", "method": "GET",
   "capture_dir": "<dir holding body, headers and meta written by curl>",
   "excerpt_regex": "<Python regex; its first match, DOTALL, is the excerpt>",
   "supports": "<which fact the excerpt supports>"}

``meta`` is curl's ``-w '%{http_code} %{size_download}'`` output. The body is read as bytes and
never executed. Records are written as canonical JSON to
``datasets/evidence/<source_key>/<id>.json``; an unchanged record is not rewritten.

Usage: make_evidence.py --spec SPEC.json --retrieved-on YYYY-MM-DD --tool "curl x.y ..."
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from pathlib import Path
from typing import Optional

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import dslib  # noqa: E402
from dslib import DatasetError  # noqa: E402

EVIDENCE_VERSION = 1
MAX_EXCERPT_CHARS = 300
METHODS = ("GET", "HEAD")
_ID_RE = re.compile(r"^[a-z0-9]+(?:-[a-z0-9]+)*$")


def build_record(
    *,
    source_key: str,
    evidence_id: str,
    url: str,
    method: str,
    http_status: int,
    received: bytes,
    excerpt_regex: str,
    retrieved_on: str,
    tool: str,
    supports: str,
) -> dict:
    """Return the evidence record; raise DatasetError if any input is unusable."""
    if source_key not in dslib.SOURCE_KEYS:
        raise DatasetError(f"unknown source key {source_key!r}")
    if not _ID_RE.fullmatch(evidence_id):
        raise DatasetError(f"evidence id must be a lower-case slug, got {evidence_id!r}")
    dslib.check_request_url(url)
    if method not in METHODS:
        raise DatasetError(f"method must be one of {', '.join(METHODS)}, got {method!r}")
    if not 200 <= http_status <= 299:
        raise DatasetError(f"HTTP status {http_status} is not a success; a failed response is not evidence")
    dslib.check_date(retrieved_on, "retrieved_on")
    try:
        text = received.decode("utf-8", errors="strict") if method == "GET" else received.decode("latin-1")
    except UnicodeDecodeError as exc:
        raise DatasetError(f"{evidence_id}: body is not UTF-8 ({exc}); excerpts are taken from UTF-8 text only") from None
    m = re.search(excerpt_regex, text, re.DOTALL)
    if not m or not m.group(0):
        raise DatasetError(f"{evidence_id}: excerpt pattern {excerpt_regex!r} does not match the received bytes")
    excerpt = m.group(0)
    if len(excerpt) > MAX_EXCERPT_CHARS:
        raise DatasetError(f"{evidence_id}: excerpt is {len(excerpt)} characters, above the {MAX_EXCERPT_CHARS}-character limit")
    rec = {
        "evidence_version": EVIDENCE_VERSION,
        "source_key": source_key,
        "id": evidence_id,
        "url": url,
        "retrieved_on": retrieved_on,
        "method": method,
        "http_status": http_status,
        "retrieval_tool": tool,
        "excerpt": excerpt,
        "supports": supports,
    }
    digest = {"bytes": len(received), "sha256": dslib.sha256_bytes(received)}
    if method == "GET":
        rec["body"] = digest
    else:
        rec["headers"] = digest
    return rec


def evidence_path(root: Path, source_key: str, evidence_id: str) -> Path:
    return root / "evidence" / source_key / f"{evidence_id}.json"


def _read_meta(capture: Path) -> tuple[int, int]:
    parts = (capture / "meta").read_text(encoding="ascii").split()
    if len(parts) != 2 or not all(p.isdigit() for p in parts):
        raise DatasetError(f"{capture}/meta must hold '<http_code> <size_download>', got {parts!r}")
    return int(parts[0]), int(parts[1])


def run(spec_path: Path, retrieved_on: str, tool: str, root: Optional[Path] = None) -> int:
    root = root or dslib.DATASETS_ROOT
    try:
        spec = json.loads(spec_path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as exc:
        raise DatasetError(f"cannot read spec {spec_path}: {exc}") from None
    if not isinstance(spec, list) or not spec:
        raise DatasetError("spec must be a non-empty JSON list")
    for entry in spec:
        capture = Path(entry["capture_dir"])
        status, size = _read_meta(capture)
        method = entry.get("method", "GET")
        received = (capture / ("body" if method == "GET" else "headers")).read_bytes()
        if method == "GET" and len(received) != size:
            raise DatasetError(f"{entry['id']}: body is {len(received)} bytes but curl reported {size}")
        rec = build_record(
            source_key=entry["source_key"],
            evidence_id=entry["id"],
            url=entry["url"],
            method=method,
            http_status=status,
            received=received,
            excerpt_regex=entry["excerpt_regex"],
            retrieved_on=retrieved_on,
            tool=tool,
            supports=entry["supports"],
        )
        out = evidence_path(root, rec["source_key"], rec["id"])
        changed = dslib.write_if_changed(out, (dslib.canonical_json(rec, indent=2) + "\n").encode("utf-8"), root)
        print(f"{'written' if changed else 'unchanged'}: {out} ({len(rec['excerpt'])}-character excerpt)")
    return 0


def main(argv: Optional[list[str]] = None) -> int:
    ap = argparse.ArgumentParser(prog="make_evidence.py", description=__doc__.split("\n\n")[0], epilog=__doc__.split("\n\n", 1)[1], formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--spec", required=True)
    ap.add_argument("--retrieved-on", required=True, help="YYYY-MM-DD of the curl retrieval")
    ap.add_argument("--tool", required=True, help="curl version and options used")
    args = ap.parse_args(argv)
    try:
        return run(Path(args.spec), args.retrieved_on, args.tool)
    except (DatasetError, KeyError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
