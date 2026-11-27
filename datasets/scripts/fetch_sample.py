#!/usr/bin/env python3
"""Bounded sample retrieval for ScholarChain datasets (owner: dataset-engineer).

Modes (one per selected source, plus a gated full-retrieval mode):

  dblp      Read the first --compressed-bytes of the DBLP XML dump with an HTTP Range request
            (default 65536 bytes, hard maximum 1 MiB), decompress that prefix, and keep the first
            --max-records complete records that match --select. The dump itself is never
            downloaded. Records are copied verbatim (entities preserved).
  crossref  Fetch single works from the anonymous Crossref REST API (/works/{doi}). No mailto,
            no token. Abstracts and reference lists are removed (abstracts may be copyrighted;
            Crossref licensing section), and every removal is recorded in the sidecar.
  openalex  Fetch single works from the anonymous OpenAlex API (/works/doi:{doi}). No API key.
            abstract_inverted_index is removed and the removal recorded (conservative reuse
            choice; OpenAlex states CC0 for its records).
  full      Retrieve a full artifact listed in retrieval.full_urls of the committed manifest
            (git show HEAD:datasets/dataset-manifest.yaml; the manifest must be tracked and
            unmodified, and there is no --manifest option). Needs --full-retrieval, a
            destination that a committed .gitignore of the repository already ignores (where
            approved full retrievals go is an open human decision, so today this fails
            closed), a HEAD size
            check, and, above 100 MB or for an unknown size, --approval naming a file
            docs/agent-runs/approvals/p9-<slug>.md, committed by the approver and never
            changed, whose whole content is exactly the five lines 'p9-approval: v2',
            'url: <exact URL>', 'max-bytes: <integer>', 'approved-by: <name>' and
            'approved-on: <YYYY-MM-DD>' (P9; human decision D2). Resumable only under the stored ETag or
            Last-Modified validator (If-Range); a download from byte 0 sends the strong ETag
            of HEAD as If-Match and refuses on 412; checksummed (SHA-256 and MD5); never under
            datasets/samples/. --expected-md5 is mandatory when the committed manifest lists a
            publisher MD5 for the source (integrity.checksum; dblp today), and a missing or
            mismatching value fails before the file is renamed into place.

The sample modes require --out, so that a run never overwrites a different committed sample.

ORCID has no retrieval mode: ORCID records are personal profiles, so ScholarChain commits only
synthetic ORCID samples (see make_synthetic_samples.py).

Every mode writes only under datasets/, writes a <output>.provenance.json sidecar, is
idempotent (an output whose sidecar records the same parameters and whose SHA-256 matches is not
fetched again), and prints every malformed or missing record. Exit codes: 0 success, 1 a record
problem or refusal, 2 usage error.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import sys
import urllib.parse
from pathlib import Path
from typing import Optional

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import dslib  # noqa: E402
from dslib import DatasetError  # noqa: E402
import parsers  # noqa: E402

DBLP_DUMP_URL = "https://dblp.org/xml/dblp.xml.gz"
DBLP_MD5_URL = "https://dblp.org/xml/dblp.xml.gz.md5"
CROSSREF_WORK_URL = "https://api.crossref.org/works/"
OPENALEX_WORK_URL = "https://api.openalex.org/works/doi:"

LIMITS = {
    # name: (default, hard maximum)
    "dblp_compressed_bytes": (65536, 1024 * 1024),
    "dblp_max_records": (20, 200),
    "dblp_max_output": (16 * 1024 * 1024, 16 * 1024 * 1024),
    "api_max_records": (5, 25),
    "api_max_record_bytes": (256 * 1024, 1024 * 1024),
}

# One license wording per source (N3). The manifest's license values must equal these strings
# (validate_manifest.py checks it), and each names the evidence records (M7) that support it.
LICENSES = {
    "dblp": {
        "name": "CC0 1.0 Public Domain Dedication (secondary license: ODC-BY 1.0)",
        "evidence_url": "https://dblp.org/xml/README.txt",
        "evidence": ["evidence/dblp/license-cc0.json", "evidence/dblp/license-odc-by-secondary.json"],
    },
    "crossref": {
        "name": (
            "Bibliographic metadata, including references: facts, not subject to copyright; "
            "Crossref-generated data: CC0; abstracts: copyright held by the publisher or author"
        ),
        "evidence_url": "https://www.crossref.org/documentation/retrieve-metadata/",
        "evidence": ["evidence/crossref/license-table.json"],
    },
    "openalex": {
        "name": "CC0 1.0 Universal",
        "evidence_url": "https://openalex.s3.amazonaws.com/LICENSE.txt",
        "evidence": ["evidence/openalex/license-cc0.json"],
    },
}

CROSSREF_REDACT = ("abstract", "reference")
OPENALEX_REDACT = ("abstract_inverted_index",)


def _bounded_int(value: Optional[int], name: str) -> int:
    default, hard_max = LIMITS[name]
    v = default if value is None else value
    if v <= 0 or v > hard_max:
        raise DatasetError(f"--{name.split('_', 1)[1].replace('_', '-')} must be in 1..{hard_max}, got {v}")
    return v


def _sidecar_path(out: Path) -> Path:
    return out.with_name(out.name + ".provenance.json")


def _up_to_date(out: Path, params: dict) -> bool:
    side = _sidecar_path(out)
    if not (out.is_file() and side.is_file()):
        return False
    try:
        meta = json.loads(side.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return False
    return meta.get("parameters") == params and meta.get("sample_sha256") == dslib.sha256_file(out)


def _license_record(source: str, checked_on: str) -> dict:
    lic = LICENSES[source]
    return {
        "name": lic["name"],
        "status": "verified",
        "checked_on": checked_on,
        "evidence_url": lic["evidence_url"],
        "evidence": list(lic["evidence"]),
    }


def _dates(args) -> tuple[str, str]:
    """(retrieval date, license checked-on date). checked_on defaults to the retrieval date."""
    date = dslib.check_date(args.retrieval_date or dslib.today_utc(), "--retrieval-date")
    checked = dslib.check_date(args.license_checked_on or date, "--license-checked-on")
    return date, checked


def _write_outputs(out: Path, data: bytes, sidecar: dict) -> None:
    if len(data) > dslib.SAMPLE_FILE_MAX_BYTES:
        raise DatasetError(
            f"sample would be {len(data)} bytes, above the {dslib.SAMPLE_FILE_MAX_BYTES}-byte per-file limit (S5); "
            "lower --max-records"
        )
    sidecar = dict(sidecar)
    sidecar["sample_sha256"] = dslib.sha256_bytes(data)
    sidecar["sample_bytes"] = len(data)
    sidecar["sample_file"] = out.name
    changed = dslib.write_if_changed(out, data)
    side_bytes = (dslib.canonical_json(sidecar, indent=2) + "\n").encode("utf-8")
    changed_side = dslib.write_if_changed(_sidecar_path(out), side_bytes)
    state = "written" if (changed or changed_side) else "unchanged"
    print(f"{state}: {out} ({len(data)} bytes, sha256 {sidecar['sample_sha256']})")


def _report_problems(problems, label: str) -> None:
    for p in problems:
        print(f"PROBLEM {label}: {p}", file=sys.stderr)


# --------------------------------------------------------------------------------------------
# DBLP
# --------------------------------------------------------------------------------------------


def _dblp_select(record: dict, rule: str) -> bool:
    if rule == "all":
        return True
    if rule == "multi-author-doi":
        return len(record["authors"]) >= 2 and bool(record["dois"])
    raise DatasetError(f"unknown --select rule {rule!r}")


def run_dblp(args, fetcher: dslib.Fetcher) -> int:
    url = dslib.check_request_url(args.url)
    cbytes = _bounded_int(args.compressed_bytes, "dblp_compressed_bytes")
    nmax = _bounded_int(args.max_records, "dblp_max_records")
    date, checked_on = _dates(args)
    out = dslib.ensure_under_datasets(args.out)
    params = {"mode": "dblp", "url": url, "compressed_bytes": cbytes, "max_records": nmax, "select": args.select, "retrieval_date": date}
    if not args.force and _up_to_date(out, params):
        print(f"up to date (checksum matches, no network): {out}")
        return 0

    head = fetcher.head(url)
    if head.status != 200:
        raise DatasetError(f"HEAD {url} returned status {head.status}")
    total = head.content_length()
    print(f"HEAD {url}: content-length {total}, etag {head.header('etag')}, last-modified {head.header('last-modified')}")
    print(f"retrieving only bytes 0-{cbytes - 1} ({cbytes} bytes, below the {dslib.RETRIEVAL_CAP_BYTES}-byte cap)")
    res = fetcher.get(url, max_bytes=cbytes, byte_range=(0, cbytes - 1), allow_prefix=True)
    if res.status not in (200, 206):
        raise DatasetError(f"GET {url} returned status {res.status}")
    if len(res.body) > cbytes:
        raise DatasetError("fetcher returned more bytes than requested")
    if not dslib.is_gzip(res.body):
        raise DatasetError(f"{url} prefix is not gzip data")
    xml = dslib.gunzip_prefix(res.body, LIMITS["dblp_max_output"][0])
    try:
        text = parsers.decode_xml_bytes(xml)
    except (LookupError, UnicodeDecodeError) as exc:
        raise DatasetError(f"cannot decode the DBLP prefix: {exc}") from None
    header_m = re.match(r"(<\?xml[^>]*\?>\s*<!DOCTYPE[^>]*>)", text)
    if not header_m:
        raise DatasetError("DBLP prefix does not start with an XML declaration and DOCTYPE")
    encoding_m = re.search(r'encoding="([^"]+)"', header_m.group(1))
    encoding = encoding_m.group(1) if encoding_m else "utf-8"
    parsed = parsers.parse_dblp_text(text)

    # The prefix ends inside a record by construction; that one trailing fragment is expected.
    problems = list(parsed.problems)
    trailing = None
    last_record_offset = max((r["offset"] for r in parsed.records), default=-1)
    if (
        problems
        and problems[-1].location.startswith("offset ")
        and problems[-1].message.startswith("unparsed content")
        and int(problems[-1].location.split()[1]) > last_record_offset
    ):
        trailing = problems.pop()
    if trailing is not None:
        print(f"note: dropped the trailing partial record at {trailing.location} (prefix truncated by design)")
    _report_problems(problems, "dblp prefix")

    chunks = parsers.DBLP_RECORD_RE.finditer(text)
    raw_by_offset = {m.start(): m.group(0) for m in chunks}
    selected = []
    for rec in parsed.records:
        if _dblp_select(rec, args.select):
            selected.append(rec)
        if len(selected) >= nmax:
            break
    if not selected:
        raise DatasetError("no record in the prefix matches the selection rule")
    raw_chunks = [raw_by_offset[rec["offset"]] for rec in selected]
    body = header_m.group(1) + "\n<dblp>\n" + "\n".join(raw_chunks) + "\n</dblp>\n"
    data = body.encode(encoding)

    md5_line = None
    md5_res = fetcher.get(DBLP_MD5_URL, max_bytes=1024) if url == DBLP_DUMP_URL else None
    if md5_res is not None and md5_res.status == 200:
        md5_line = md5_res.body.decode("ascii", errors="replace").strip()

    sidecar = {
        "kind": "real",
        "source_key": "dblp",
        "license": _license_record("dblp", checked_on),
        "retrieval_date": date,
        "parameters": params,
        "request": {"method": "GET", "url": url, "range": f"bytes=0-{cbytes - 1}", "status": res.status, "bytes_received": len(res.body)},
        "source_artifact": {
            "url": url,
            "content_length": total,
            "etag": head.header("etag"),
            "last_modified": head.header("last-modified"),
            "publisher_md5_line": md5_line,
            "publisher_md5_url": DBLP_MD5_URL if md5_line else None,
            "prefix_sha256": dslib.sha256_bytes(res.body),
        },
        "snapshot": {
            "label": f"rolling-{date}",
            "label_kind": "rolling",
            "publisher_release": None,
            "note": "shared contract S3a: the rolling dblp.xml.gz has no release identity; the version read is identified by etag, last_modified and the publisher MD5 in source_artifact",
        },
        "selection": {
            "rule": args.select,
            "description": "first max_records complete records in dump order, within the first compressed_bytes of the gzip stream, that satisfy the rule",
            "records_in_prefix": len(parsed.records),
            "problems_in_prefix": [str(p) for p in problems],
        },
        "transformations": ["records copied verbatim; only the <dblp> wrapper, XML declaration and DOCTYPE are re-emitted"],
        "record_ids": [rec["key"] for rec in selected],
        "record_count": len(selected),
    }
    _write_outputs(out, data, sidecar)
    return 1 if problems else 0


# --------------------------------------------------------------------------------------------
# Crossref and OpenAlex single-record APIs
# --------------------------------------------------------------------------------------------


def _dois_from_dblp(path: str, limit: int) -> list[str]:
    p = Path(path)
    if not p.is_file():
        raise DatasetError(f"--dois-from-dblp file not found: {p}")
    parsed = parsers.parse_dblp_bytes(p.read_bytes())
    if parsed.problems:
        _report_problems(parsed.problems, str(p))
        raise DatasetError(f"{p} has malformed records; fix the DBLP sample first")
    dois: list[str] = []
    for rec in parsed.records:
        if len(rec["authors"]) >= 2:
            for d in rec["dois"]:
                if d not in dois:
                    dois.append(d)
                    break
        if len(dois) >= limit:
            break
    return dois


def _collect_dois(args, limit: int) -> list[str]:
    if bool(args.doi) == bool(args.dois_from_dblp):
        raise DatasetError("give exactly one of --doi (repeatable) or --dois-from-dblp")
    dois = list(args.doi) if args.doi else _dois_from_dblp(args.dois_from_dblp, limit)
    if len(dois) > limit:
        raise DatasetError(f"{len(dois)} DOIs requested; --max-records is {limit}")
    bad = [d for d in dois if not parsers.doi_syntax_ok(d)]
    if bad:
        raise DatasetError("malformed DOI input (must be 10.<registrant>/<suffix>, core rule): " + ", ".join(repr(b) for b in bad))
    return dois


def _api_url(base: str, doi: str) -> str:
    return base + urllib.parse.quote(doi, safe="/:;()._-")


def run_api(args, fetcher: dslib.Fetcher, source: str) -> int:
    nmax = _bounded_int(args.max_records, "api_max_records")
    rbytes = _bounded_int(args.max_record_bytes, "api_max_record_bytes")
    date, checked_on = _dates(args)
    out = dslib.ensure_under_datasets(args.out)
    dois = _collect_dois(args, nmax)
    base = CROSSREF_WORK_URL if source == "crossref" else OPENALEX_WORK_URL
    params = {"mode": source, "dois": dois, "max_records": nmax, "max_record_bytes": rbytes, "retrieval_date": date}
    if not args.force and _up_to_date(out, params):
        print(f"up to date (checksum matches, no network): {out}")
        return 0

    lines: list[tuple[str, str]] = []
    per_record = []
    missing = []
    for doi in dois:
        url = dslib.check_request_url(_api_url(base, doi))
        res = fetcher.get(url, max_bytes=rbytes)
        if res.status != 200:
            missing.append({"doi": doi, "url": url, "status": res.status})
            print(f"MISSING {source}: {doi}: {url} returned status {res.status}", file=sys.stderr)
            continue
        try:
            payload = json.loads(res.body.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as exc:
            missing.append({"doi": doi, "url": url, "status": res.status, "error": f"invalid JSON: {exc}"})
            print(f"MALFORMED {source}: {doi}: invalid JSON response", file=sys.stderr)
            continue
        if source == "crossref":
            if not isinstance(payload, dict) or payload.get("status") != "ok" or not isinstance(payload.get("message"), dict):
                missing.append({"doi": doi, "url": url, "status": res.status, "error": "unexpected envelope"})
                print(f"MALFORMED {source}: {doi}: unexpected response envelope", file=sys.stderr)
                continue
            record = payload["message"]
            envelope = {k: payload.get(k) for k in ("message-type", "message-version")}
            redact = CROSSREF_REDACT
            rid = record.get("DOI")
            same = isinstance(rid, str) and rid.lower() == doi.lower()
        else:
            record = payload
            envelope = None
            redact = OPENALEX_REDACT
            rid = record.get("id") if isinstance(record, dict) else None
            same = isinstance(record, dict) and str(record.get("doi", "")).lower() == ("https://doi.org/" + doi).lower()
        if not same:
            missing.append({"doi": doi, "url": url, "status": res.status, "error": f"response identifies a different record: {rid!r}"})
            print(f"MISMATCH {source}: {doi}: response is for {rid!r}", file=sys.stderr)
            continue
        removed = sorted(k for k in redact if k in record)
        for k in removed:
            del record[k]
        line = dslib.canonical_json(record)
        check = (parsers.parse_crossref_bytes if source == "crossref" else parsers.parse_openalex_bytes)(line.encode("utf-8"))
        if check.problems:
            _report_problems(check.problems, f"{source} {doi}")
            missing.append({"doi": doi, "url": url, "status": res.status, "error": "; ".join(map(str, check.problems))})
            continue
        lines.append((doi.lower(), line))
        per_record.append(
            {
                "doi": doi,
                "record_id": rid,
                "url": url,
                "status": res.status,
                "response_bytes": len(res.body),
                "response_sha256": dslib.sha256_bytes(res.body),
                "removed_fields": removed,
            }
            | ({"envelope": envelope} if envelope else {})
        )
    if not lines:
        raise DatasetError(f"no {source} record retrieved; nothing written")
    lines.sort()
    per_record.sort(key=lambda r: r["doi"].lower())
    data = ("\n".join(line for _, line in lines) + "\n").encode("utf-8")
    sidecar = {
        "kind": "real",
        "source_key": source,
        "license": _license_record(source, checked_on),
        "retrieval_date": date,
        "parameters": params,
        "access": "anonymous public API: no account, no API key, no mailto/polite-pool parameter",
        "snapshot": {
            "label": f"api-{date}",
            "label_kind": "api",
            "publisher_release": None,
            "note": "shared contract S3a: single-record retrievals from the live REST API, which names no release",
        },
        "records": per_record,
        "missing": missing,
        "record_ids": [r["record_id"] for r in per_record],
        "record_count": len(per_record),
        "transformations": [
            "response body parsed and re-serialised as canonical JSON (sorted keys) on one line",
            f"fields removed when present: {', '.join(redact)}",
            "lines sorted by lower-cased DOI",
        ]
        + (["Crossref: the REST API envelope (status, message-type, message-version) is dropped; each line is the message object"] if source == "crossref" else []),
    }
    _write_outputs(out, data, sidecar)
    if missing and not args.allow_missing:
        print(f"{len(missing)} requested record(s) missing or malformed; see stderr (use --allow-missing to accept)", file=sys.stderr)
        return 1
    return 0


# --------------------------------------------------------------------------------------------
# Full retrieval (gated)
# --------------------------------------------------------------------------------------------


# Review 02 NEW-L9: full mode takes its URL allow-list only from the committed manifest of the
# repository, never from a path given on the command line or from an uncommitted edit.
MANIFEST_REL = "datasets/dataset-manifest.yaml"


def _manifest_full_urls(repo: Path, source: str) -> list[str]:
    """``retrieval.full_urls`` of ``source`` from ``git show HEAD:datasets/dataset-manifest.yaml``,
    refused unless the manifest is tracked and unmodified against HEAD."""
    text = dslib.committed_text(repo, MANIFEST_REL, "manifest")
    manifest = dslib.load_yaml_text(text, MANIFEST_REL)
    try:
        urls = manifest["datasets"][source]["retrieval"]["full_urls"]
    except (KeyError, TypeError):
        raise DatasetError(f"committed manifest {MANIFEST_REL} lists no retrieval.full_urls for {source!r}") from None
    if not isinstance(urls, list):
        raise DatasetError(f"manifest retrieval.full_urls for {source!r} must be a list")
    return [u for u in urls if isinstance(u, str)]


MD5_HEX_RE = re.compile(r"[0-9a-fA-F]{32}")


def _manifest_publisher_md5(repo: Path, source: str) -> Optional[str]:
    """The publisher MD5 that ``integrity.checksum.value`` of ``source`` lists in the committed
    manifest (``"md5 <32 hex>"``), or None when it lists none (R-P11-1C MINOR-2)."""
    text = dslib.committed_text(repo, MANIFEST_REL, "manifest")
    manifest = dslib.load_yaml_text(text, MANIFEST_REL)
    try:
        value = manifest["datasets"][source]["integrity"]["checksum"]["value"]
    except (KeyError, TypeError):
        return None
    if not isinstance(value, str):
        return None
    parts = value.split()
    if len(parts) == 2 and parts[0].lower() == "md5" and MD5_HEX_RE.fullmatch(parts[1]):
        return parts[1].lower()
    return None


def _required_md5(args, repo: Path) -> Optional[str]:
    """R-P11-1C MINOR-2: ``--expected-md5`` is mandatory for a source whose committed manifest
    lists a publisher MD5, and must be 32 hexadecimal digits whenever it is given. The manifest
    value is evidence of an earlier rolling version only, so the operator re-reads the
    publisher's MD5 file at retrieval time and passes it; it is not compared with the manifest."""
    given = args.expected_md5
    if given is not None and not MD5_HEX_RE.fullmatch(given):
        raise DatasetError(f"--expected-md5 must be 32 hexadecimal digits, got {given!r}")
    listed = _manifest_publisher_md5(repo, args.source)
    if listed is not None and given is None:
        raise DatasetError(
            f"full retrieval of {args.source!r} refused: the committed manifest lists a publisher MD5 "
            f"(integrity.checksum), so --expected-md5 is mandatory; re-read the publisher's MD5 file "
            f"at retrieval time and pass it"
        )
    return given.lower() if given is not None else None


def _read_validator_record(path: Path) -> Optional[dict]:
    try:
        meta = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    return meta if isinstance(meta, dict) else None


def run_full(args, fetcher: dslib.Fetcher, approvals_root: Path | None = None, repo_root: Path | None = None) -> int:
    """Gated full retrieval. ``approvals_root`` and ``repo_root`` exist for tests only, and
    ``dslib.resolve_roots`` refuses them outside the tests (review 02 NEW-L2)."""
    repo, _ = dslib.resolve_roots(repo_root, approvals_root)
    if not args.full_retrieval:
        raise DatasetError("full retrieval refused: pass --full-retrieval explicitly (and --approval when above 100 MB or of unknown size)")
    if args.source not in dslib.SELECTED_SOURCE_KEYS:
        raise DatasetError(f"unknown or unselected source {args.source!r}")
    url = dslib.check_request_url(args.url)
    allowed = _manifest_full_urls(repo, args.source)
    if url not in allowed:
        raise DatasetError(f"{url} is not listed in the committed manifest's retrieval.full_urls for {args.source}")
    out = dslib.ensure_under_datasets(args.out)
    samples_root = (dslib.DATASETS_ROOT / "samples").resolve()
    if out == samples_root or samples_root in out.parents:
        raise DatasetError("full retrievals must not be written under datasets/samples/ (samples are small and committed)")
    checksum_file = out.with_name(out.name + ".sha256")
    part = out.with_name(out.name + ".part")
    validator_file = out.with_name(out.name + ".part.validator.json")
    for p in (out, part, checksum_file, validator_file):
        dslib.ensure_under_datasets(p)
        dslib.check_git_ignored(p, repo_root)  # M5: fail closed before any network request
    expected_md5 = _required_md5(args, repo)  # MINOR-2: before any network request

    head = fetcher.head(url)
    if head.status != 200:
        raise DatasetError(f"HEAD {url} returned status {head.status}")
    size = head.content_length()
    decision, appr = dslib.check_size_policy(url, size, args.approval, approvals_root=approvals_root, repo_root=repo_root)
    print(decision)
    if out.is_file() and checksum_file.is_file():
        recorded = checksum_file.read_text(encoding="utf-8").split()[0]
        if size is not None and out.stat().st_size == size and dslib.sha256_file(out) == recorded:
            print(f"up to date (size and sha256 match, no download): {out}")
            return 0
    cap = size if size is not None else (appr.max_bytes if appr else 0)
    if cap <= 0:
        raise DatasetError("size unknown and no approved max-bytes; refusing")

    head_validator = dslib.resume_validator(head.header("etag"), head.header("last-modified"))
    etag = head.header("etag")
    # NEW-L5: a download from byte 0 sends the strong ETag of HEAD as If-Match, so a change
    # between HEAD and GET is refused (412) instead of recording the HEAD validator for new bytes.
    strong_etag = etag if etag and not etag.startswith("W/") else None
    current = {"url": url, "validator": head_validator, "etag": head.header("etag"), "last_modified": head.header("last-modified"), "content_length": size}

    def restart(reason: str) -> None:
        print(f"restarting {part} from byte 0: {reason}")
        part.parent.mkdir(parents=True, exist_ok=True)
        with open(part, "wb"):
            pass
        dslib.write_if_changed(validator_file, (dslib.canonical_json(current, indent=2) + "\n").encode("utf-8"))

    start = part.stat().st_size if part.is_file() else 0
    if start:
        stored = _read_validator_record(validator_file)
        if stored is None:
            restart("no stored validator for the partial file")
            start = 0
        elif stored.get("url") != url or not stored.get("validator"):
            restart("the stored validator is missing or names another URL")
            start = 0
        elif stored.get("validator") != head_validator or stored.get("content_length") != size:
            restart(f"the remote changed (validator {stored.get('validator')!r} -> {head_validator!r}, size {stored.get('content_length')} -> {size})")
            start = 0
        elif size is not None and start > size:
            restart("the partial file is larger than the remote artifact")
            start = 0
    else:
        restart("new download")
    if start:
        print(f"resuming {part} at byte {start} with If-Range {head_validator}")
    if size is None or start < size:
        try:
            with open(part, "ab") as fh:
                if start:
                    fetcher.stream(url, start, fh.write, cap - start, if_range=head_validator)
                else:
                    fetcher.stream(url, 0, fh.write, cap, if_match=strong_etag)
        except dslib.ResumeRejected as exc:
            restart(str(exc))
            with open(part, "ab") as fh:
                fetcher.stream(url, 0, fh.write, cap, if_match=strong_etag)
    got = part.stat().st_size
    if size is not None and got != size:
        raise DatasetError(f"incomplete download: {got} of {size} bytes in {part}; rerun to resume")
    sha = dslib.sha256_file(part)
    md5 = hashlib.md5()
    with open(part, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            md5.update(chunk)
    if expected_md5 is not None and md5.hexdigest() != expected_md5:
        raise DatasetError(f"MD5 mismatch for {part}: got {md5.hexdigest()}, publisher says {expected_md5}; file kept as .part")
    os.replace(part, out)
    if validator_file.exists():
        os.unlink(validator_file)
    dslib.write_if_changed(checksum_file, f"{sha}  {out.name}\n".encode("ascii"))
    print(f"retrieved {out} ({got} bytes) sha256 {sha} md5 {md5.hexdigest()}")
    return 0


# --------------------------------------------------------------------------------------------
# CLI
# --------------------------------------------------------------------------------------------


def build_parser() -> argparse.ArgumentParser:
    ap = argparse.ArgumentParser(
        prog="fetch_sample.py",
        description=__doc__.split("\n\n")[0],
        epilog="Run '<mode> --help' for each mode. Network is used only by dblp, crossref, openalex and full.",
    )
    sub = ap.add_subparsers(dest="mode", required=True)

    d = sub.add_parser("dblp", help="bounded head-of-dump DBLP sample (HTTP Range)")
    d.add_argument("--url", default=DBLP_DUMP_URL)
    d.add_argument("--compressed-bytes", type=int, help="bytes of the gzip prefix to read (default 65536, max 1048576)")
    d.add_argument("--max-records", type=int, help="records to keep (default 20, max 200)")
    d.add_argument("--select", choices=["multi-author-doi", "all"], default="multi-author-doi")
    d.add_argument("--out", required=True, help="output file under datasets/ (required, so a run never overwrites another sample)")
    d.add_argument("--retrieval-date", help="YYYY-MM-DD recorded in the sidecar (default: today, UTC)")
    d.add_argument("--license-checked-on", help="YYYY-MM-DD the license evidence was checked (default: the retrieval date)")
    d.add_argument("--force", action="store_true", help="refetch even when the output is up to date")

    for name in ("crossref", "openalex"):
        p = sub.add_parser(name, help=f"single-work {name} records by DOI (anonymous API)")
        p.add_argument("--doi", action="append", help="DOI to fetch (repeatable)")
        p.add_argument("--dois-from-dblp", help="take DOIs of multi-author records from this DBLP sample")
        p.add_argument("--max-records", type=int, help="records to fetch (default 5, max 25)")
        p.add_argument("--max-record-bytes", type=int, help="byte cap per response (default 262144, max 1048576); larger responses are refused")
        p.add_argument("--out", required=True, help="output file under datasets/ (required, so a run never overwrites another sample)")
        p.add_argument("--retrieval-date", help="YYYY-MM-DD recorded in the sidecar (default: today, UTC)")
        p.add_argument("--license-checked-on", help="YYYY-MM-DD the license evidence was checked (default: the retrieval date)")
        p.add_argument("--allow-missing", action="store_true", help="exit 0 even if some DOIs were not found (still reported)")
        p.add_argument("--force", action="store_true")

    f = sub.add_parser("full", help="gated full retrieval of a manifest-listed artifact (P9)")
    f.add_argument("--source", required=True)
    f.add_argument("--url", required=True, help="must be listed in the manifest's retrieval.full_urls")
    f.add_argument("--out", required=True, help="git-ignored destination under datasets/ (not datasets/samples/)")
    f.add_argument("--full-retrieval", action="store_true", help="required: confirms a full retrieval is intended")
    f.add_argument(
        "--approval",
        help="committed docs/agent-runs/approvals/p9-<slug>.md whose whole content is exactly: p9-approval: v2, url, max-bytes, approved-by, approved-on (needed above 100 MB or for an unknown size)",
    )
    f.add_argument(
        "--expected-md5",
        help="publisher MD5 (32 hex digits) verified before the file is renamed into place; mandatory when the committed manifest lists a publisher MD5 for the source (integrity.checksum, for example dblp)",
    )
    # No --manifest option (review 02 NEW-L9): the allow-list is the committed manifest.
    return ap


def main(
    argv: Optional[list[str]] = None,
    fetcher: Optional[dslib.Fetcher] = None,
    *,
    approvals_root: Path | None = None,
    repo_root: Path | None = None,
) -> int:
    """CLI entry point. ``approvals_root`` and ``repo_root`` are for tests only (no CLI flag);
    any other value than this repository is refused outside the tests (review 02 NEW-L2)."""
    ap = build_parser()
    args = ap.parse_args(argv)
    fetcher = fetcher or dslib.UrllibFetcher()
    try:
        dslib.resolve_roots(repo_root, approvals_root)
        if args.mode == "dblp":
            return run_dblp(args, fetcher)
        if args.mode in ("crossref", "openalex"):
            return run_api(args, fetcher, args.mode)
        if args.mode == "full":
            return run_full(args, fetcher, approvals_root=approvals_root, repo_root=repo_root)
    except DatasetError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    ap.error(f"unknown mode {args.mode}")
    return 2


if __name__ == "__main__":
    sys.exit(main())
