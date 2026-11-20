#!/usr/bin/env python3
"""Bounded retrieval of the Phase 5 real evaluation set (owner: dataset-engineer; work order DS1).

Stages, run in this order; each one is idempotent (an output whose sidecar records the same
parameters and whose SHA-256 matches is not fetched again), so an interrupted run resumes at the
first incomplete stage:

  dblp      HEAD the rolling DBLP dump, then ONE HTTP Range request for its first
            --compressed-bytes bytes (hard maximum 45,000,000), sent with If-Match on the strong
            ETag of HEAD. The prefix is decompressed in memory (nothing raw is written to disk),
            the cohort is computed by the documented rule (COHORT_RULE), and the selected records
            are copied VERBATIM, in dump order, under the dump's own XML declaration and DOCTYPE in
            a <dblp> wrapper. No field content, attribute or entity is changed.
  openalex  Works for the DOIs of the DBLP file from the anonymous OpenAlex list API
            (/works?filter=doi:a|b|...), 40 DOIs per request; plus, for the first
            TITLE_SEARCH_MAX cohort records WITHOUT a DOI, the first hit of an OpenAlex title
            search (unverified candidates for work resolution). abstract_inverted_index is removed.
  crossref  Works for the same DOIs from the anonymous Crossref REST API
            (/works?filter=doi:a,doi:b,...), 40 DOIs per request. abstract and reference removed.
  coverage  No network. Identifier-namespace coverage of the three files (coverage.json).

Every request is sequential, separated by --delay seconds (default 1.5), sends the generic
User-Agent USER_AGENT and no account, key, token, mailto or e-mail address, and is recorded in
download-ledger.json (URL, status, bytes received). Before each request the ledger total plus the
request's byte cap must stay within LEDGER_CAP_BYTES (100,000,000), otherwise the script stops.
E-mail-like substrings inside OpenAlex or Crossref values are replaced by EMAIL_REDACTION and
recorded per record (privacy, H8). ORCID person records are never requested; ORCID iDs that the
works themselves carry are kept as identifiers.

Writes only under datasets/eval/phase5/. Exit 0 success, 1 refusal or record problem, 2 usage.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import sys
import time
import unicodedata
import urllib.error
import urllib.parse
import urllib.request
import zlib
from html import unescape
from pathlib import Path
from typing import Optional

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import dslib  # noqa: E402
from dslib import DatasetError  # noqa: E402
import parsers  # noqa: E402

USER_AGENT = "ScholarChain-dataset-sampler/1.0"
EVAL_ROOT_REL = "eval/phase5"
LEDGER_NAME = "download-ledger.json"
LEDGER_CAP_BYTES = 100_000_000  # work order DS1: 100 MB of new downloads in total
DBLP_URL = "https://dblp.org/xml/dblp.xml.gz"
DBLP_MAX_COMPRESSED = 45_000_000
DBLP_MAX_TEXT = 400_000_000
OPENALEX_LIST = "https://api.openalex.org/works"
CROSSREF_LIST = "https://api.crossref.org/works"
BATCH = 40
API_MAX_RESPONSE = 6_000_000
TITLE_SEARCH_MAX = 20
EMAIL_RE = re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")
EMAIL_REDACTION = "[e-mail removed]"

OUT_FILES = {
    "dblp": "dblp/dblp-phase5-eval.real.xml",
    "openalex": "openalex/openalex-works-phase5-eval.real.jsonl",
    "openalex_search": "openalex/openalex-works-phase5-title-search.real.jsonl",
    "crossref": "crossref/crossref-works-phase5-eval.real.jsonl",
    "coverage": "coverage.json",
}

# Cohort rule (version 1). Written here once and copied into the sidecar and the manifest.
COHORT_RULE = {
    "version": "phase5-cohort-v1",
    "universe": "publication records (article, inproceedings, incollection, book, phdthesis, mastersthesis) that parse without problem in the decompressed prefix",
    "name_group": "for every author string: HTML entities decoded, a trailing DBLP homonym suffix ' NNNN' removed, accents removed (NFKD), lower-cased; group key = last token + ' ' + first letter of the first token (surname plus initial)",
    "ambiguous": "groups in which at least 2 distinct author strings carry a DBLP 4-digit homonym suffix; ranked by number of distinct author strings (desc), then records (desc), then key; the first 20 groups",
    "ambiguous_records": "per group at most 18 records: round robin over the group's distinct author strings in code-point order, each string's records in dump order",
    "distinctive": "groups with exactly one distinct author string, no homonym suffix, a name of at least 2 tokens and 6..40 records; ranked by sha256('phase5-cohort-v1:' + key); the first 20 groups",
    "distinctive_records": "per group the first 12 records in dump order",
    "not_used": "no matching outcome, score, DOI presence, venue or year is used to choose groups or records",
}
PUB_TYPES = ("article", "inproceedings", "incollection", "book", "phdthesis", "mastersthesis")
AMBIG_GROUPS, AMBIG_PER_GROUP = 20, 18
DISTINCT_GROUPS, DISTINCT_PER_GROUP, DISTINCT_MIN, DISTINCT_MAX = 20, 12, 6, 40
SUFFIX_RE = re.compile(r"\s+\d{4}$")
AUTHOR_RE = re.compile(r"<author\b[^>]*>(.*?)</author>", re.DOTALL)
TAG_RE = re.compile(r"<[^>]+>")


def eval_root() -> Path:
    return dslib.ensure_under_datasets(dslib.DATASETS_ROOT / EVAL_ROOT_REL)


# --------------------------------------------------------------------------------------------
# Ledger and HTTP
# --------------------------------------------------------------------------------------------


class Ledger:
    def __init__(self, path: Path) -> None:
        self.path = path
        self.entries: list = []
        if path.is_file():
            self.entries = json.loads(path.read_text(encoding="utf-8")).get("requests", [])

    def total(self) -> int:
        return sum(int(e.get("bytes_received", 0)) for e in self.entries)

    def check(self, cap: int) -> None:
        if self.total() + cap > LEDGER_CAP_BYTES:
            raise DatasetError(
                f"download cap: ledger total {self.total()} + this request's cap {cap} exceeds {LEDGER_CAP_BYTES} bytes; "
                "stop and ask the human (work order DS1)"
            )

    def add(self, entry: dict) -> None:
        self.entries.append(entry)
        self.save()

    def save(self) -> None:
        doc = {
            "purpose": "every network request made by fetch_phase5_eval.py (work order DS1), with the bytes received; cap 100,000,000 bytes in total",
            "cap_bytes": LEDGER_CAP_BYTES,
            "total_bytes_received": self.total(),
            "requests": self.entries,
        }
        dslib.write_if_changed(self.path, (dslib.canonical_json(doc, indent=2) + "\n").encode("utf-8"))


class Http:
    def __init__(self, ledger: Ledger, delay: float, stage: str) -> None:
        self.ledger, self.delay, self.stage = ledger, delay, stage
        self.opener = dslib.build_opener()
        self._last = 0.0

    def _wait(self) -> None:
        gap = time.monotonic() - self._last
        if gap < self.delay:
            time.sleep(self.delay - gap)
        self._last = time.monotonic()

    def request(self, url: str, max_bytes: int, method: str = "GET", headers: Optional[dict] = None, sink=None):
        url = dslib.check_request_url(url)
        self.ledger.check(max_bytes)
        self._wait()
        h = {"User-Agent": USER_AGENT, "Accept-Encoding": "identity"}
        h.update(headers or {})
        req = urllib.request.Request(url, method=method, headers=h)
        got = 0
        body = bytearray()
        status = None
        resp_headers: dict = {}
        try:
            with self.opener.open(req, timeout=60) as resp:
                status = resp.status
                resp_headers = {k.lower(): v for k, v in resp.headers.items()}
                if method != "HEAD":
                    while True:
                        chunk = resp.read(min(1 << 20, max_bytes - got + 1))
                        if not chunk:
                            break
                        got += len(chunk)
                        if got > max_bytes:
                            raise DatasetError(f"{url}: response above its {max_bytes}-byte cap; refused")
                        if sink is not None:
                            sink(chunk)
                        else:
                            body += chunk
        except urllib.error.HTTPError as exc:
            status = exc.code
        finally:
            self.ledger.add({"stage": self.stage, "method": method, "url": url, "status": status, "bytes_received": got, "at": dslib.now_utc() if hasattr(dslib, "now_utc") else time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())})
        return status, resp_headers, bytes(body)


# --------------------------------------------------------------------------------------------
# Helpers
# --------------------------------------------------------------------------------------------


def write_with_sidecar(rel: str, data: bytes, sidecar: dict) -> None:
    out = eval_root() / rel
    side = dict(sidecar)
    side["sample_file"] = out.name
    side["sample_bytes"] = len(data)
    side["sample_sha256"] = dslib.sha256_bytes(data)
    dslib.write_if_changed(out, data)
    dslib.write_if_changed(out.with_name(out.name + ".provenance.json"), (dslib.canonical_json(side, indent=2) + "\n").encode("utf-8"))
    print(f"written: {out} ({len(data)} bytes, sha256 {side['sample_sha256']})")


def up_to_date(rel: str, params: dict) -> bool:
    out = eval_root() / rel
    side = out.with_name(out.name + ".provenance.json")
    if not (out.is_file() and side.is_file()):
        return False
    meta = json.loads(side.read_text(encoding="utf-8"))
    return meta.get("parameters") == params and meta.get("sample_sha256") == dslib.sha256_file(out)


def license_record(source: str, checked_on: str) -> dict:
    from fetch_sample import LICENSES  # one wording per source (N3)

    lic = LICENSES[source]
    return {"name": lic["name"], "status": "verified", "checked_on": checked_on, "evidence_url": lic["evidence_url"], "evidence": list(lic["evidence"])}


def group_key(raw: str) -> tuple[str, str, bool]:
    """(full author string, group key, has homonym suffix)."""
    full = " ".join(unescape(TAG_RE.sub("", raw)).split())
    base = SUFFIX_RE.sub("", full)
    folded = "".join(c for c in unicodedata.normalize("NFKD", base) if not unicodedata.combining(c)).lower()
    toks = [t for t in re.split(r"[\s]+", folded) if t]
    if not toks:
        return full, "", False
    return full, f"{toks[-1]} {toks[0][0]}", base != full


def redact_emails(obj, path: str, found: list):
    if isinstance(obj, dict):
        return {k: redact_emails(v, f"{path}.{k}", found) for k, v in obj.items()}
    if isinstance(obj, list):
        return [redact_emails(v, f"{path}[{i}]", found) for i, v in enumerate(obj)]
    if isinstance(obj, str) and EMAIL_RE.search(obj):
        found.append(path)
        return EMAIL_RE.sub(EMAIL_REDACTION, obj)
    return obj


# --------------------------------------------------------------------------------------------
# Stage dblp
# --------------------------------------------------------------------------------------------


def select_cohort(chunks: list) -> tuple[list, dict]:
    """chunks: [(offset, key, type, raw chunk)] that parsed cleanly. Returns (selected offsets in
    dump order, cohort report)."""
    names_by_group: dict = {}
    recs_by_group: dict = {}
    recs_by_name: dict = {}
    suffixed: dict = {}
    for off, _key, _typ, raw in chunks:
        seen_groups = set()
        for m in AUTHOR_RE.finditer(raw):
            full, g, suf = group_key(m.group(1))
            if not g:
                continue
            names_by_group.setdefault(g, set()).add(full)
            recs_by_name.setdefault(full, [])
            if not recs_by_name[full] or recs_by_name[full][-1] != off:
                recs_by_name[full].append(off)
            if suf:
                suffixed.setdefault(g, set()).add(full)
            if g not in seen_groups:
                recs_by_group.setdefault(g, []).append(off)
                seen_groups.add(g)
    ambiguous = sorted(
        (g for g in names_by_group if len(suffixed.get(g, ())) >= 2),
        key=lambda g: (-len(names_by_group[g]), -len(recs_by_group[g]), g),
    )[:AMBIG_GROUPS]
    distinctive = sorted(
        (
            g
            for g, names in names_by_group.items()
            if len(names) == 1
            and not suffixed.get(g)
            and len(next(iter(names)).split()) >= 2
            and DISTINCT_MIN <= len(recs_by_group[g]) <= DISTINCT_MAX
        ),
        key=lambda g: hashlib.sha256(("phase5-cohort-v1:" + g).encode("utf-8")).hexdigest(),
    )[:DISTINCT_GROUPS]
    chosen: set = set()
    report_groups = []
    for g in ambiguous:
        names = sorted(names_by_group[g])
        queues = {n: list(recs_by_name[n]) for n in names}
        picked: list = []
        while len(picked) < AMBIG_PER_GROUP and any(queues.values()):
            for n in names:
                if queues[n] and len(picked) < AMBIG_PER_GROUP:
                    off = queues[n].pop(0)
                    if off not in picked:
                        picked.append(off)
        chosen.update(picked)
        report_groups.append({"group": g, "kind": "ambiguous", "distinct_author_strings": len(names), "suffixed_author_strings": len(suffixed[g]), "records_in_prefix": len(recs_by_group[g]), "records_selected": len(picked)})
    for g in distinctive:
        picked = recs_by_group[g][:DISTINCT_PER_GROUP]
        chosen.update(picked)
        report_groups.append({"group": g, "kind": "distinctive", "author_string": next(iter(names_by_group[g])), "records_in_prefix": len(recs_by_group[g]), "records_selected": len(picked)})
    return sorted(chosen), {"rule": COHORT_RULE, "groups": report_groups, "groups_in_prefix": len(names_by_group)}


def run_dblp(args, ledger: Ledger) -> int:
    cbytes = args.compressed_bytes
    if not 1 <= cbytes <= DBLP_MAX_COMPRESSED:
        raise DatasetError(f"--compressed-bytes must be in 1..{DBLP_MAX_COMPRESSED}")
    params = {"stage": "dblp", "url": DBLP_URL, "compressed_bytes": cbytes, "cohort_rule": COHORT_RULE["version"], "retrieval_date": args.retrieval_date}
    if not args.force and up_to_date(OUT_FILES["dblp"], params):
        print("dblp: up to date (no network)")
        return 0
    http = Http(ledger, args.delay, "dblp")
    status, head, _ = http.request(DBLP_URL, 0, method="HEAD")
    if status != 200:
        raise DatasetError(f"HEAD {DBLP_URL} returned {status}")
    etag, lastmod, total = head.get("etag"), head.get("last-modified"), int(head.get("content-length", "0"))
    print(f"HEAD {DBLP_URL}: content-length {total}, etag {etag}, last-modified {lastmod}")
    dec = zlib.decompressobj(31)
    parts: list = []
    sha = hashlib.sha256()
    state = {"text": 0}

    def sink(chunk: bytes) -> None:
        sha.update(chunk)
        out = dec.decompress(chunk, max(0, DBLP_MAX_TEXT - state["text"]))
        state["text"] += len(out)
        parts.append(out)

    hdrs = {"Range": f"bytes=0-{cbytes - 1}"}
    if etag and not etag.startswith("W/"):
        hdrs["If-Match"] = etag
    status, _, _ = http.request(DBLP_URL, cbytes, headers=hdrs, sink=sink)
    if status != 206:
        raise DatasetError(f"ranged GET returned {status} (expected 206)")
    text = b"".join(parts).decode("iso-8859-1")
    header_m = re.match(r"(<\?xml[^>]*\?>\s*<!DOCTYPE[^>]*>)", text)
    if not header_m:
        raise DatasetError("prefix does not start with an XML declaration and DOCTYPE")
    clean: list = []
    n_all = 0
    for m in parsers.DBLP_RECORD_RE.finditer(text):
        n_all += 1
        if m.group(1) not in PUB_TYPES:
            continue
        chunk = m.group(0)
        res = parsers.parse_dblp_text(chunk)
        if res.problems or len(res.records) != 1 or res.records[0]["noncanonical"]:
            continue
        clean.append((m.start(), res.records[0]["key"], m.group(1), chunk))
    by_off = {c[0]: c for c in clean}
    offsets, report = select_cohort(clean)
    raw = [by_off[o][3] for o in offsets]
    body = header_m.group(1) + "\n<dblp>\n" + "\n".join(raw) + "\n</dblp>\n"
    data = body.encode("iso-8859-1")
    parsed = parsers.parse_dblp_bytes(data)
    if parsed.problems:
        raise DatasetError(f"selected DBLP file has problems: {parsed.problems[:3]}")
    sidecar = {
        "kind": "real",
        "source_key": "dblp",
        "evaluation_set": "phase5-eval",
        "license": license_record("dblp", args.license_checked_on),
        "retrieval_date": args.retrieval_date,
        "parameters": params,
        "access": "anonymous HTTPS; one HEAD and one ranged GET; generic User-Agent; no account",
        "request": {"method": "GET", "url": DBLP_URL, "range": hdrs["Range"], "if_match": hdrs.get("If-Match"), "status": status, "bytes_received": cbytes},
        "source_artifact": {"url": DBLP_URL, "content_length": total, "etag": etag, "last_modified": lastmod, "prefix_sha256": sha.hexdigest(), "decompressed_chars": len(text)},
        "snapshot": {"label": f"rolling-{args.retrieval_date}", "label_kind": "rolling", "publisher_release": None, "note": "shared contract S3a: the rolling dblp.xml.gz has no release identity; the version read is identified by etag and last_modified"},
        "selection": {"records_in_prefix": n_all, "clean_publication_records_in_prefix": len(clean), "cohort": report},
        "transformations": [
            "selection only: the selected records are copied verbatim (bytes of the decompressed dump, entities and attributes unchanged) in dump order",
            "the dump's own XML declaration and DOCTYPE are re-emitted, followed by a <dblp> wrapper, as in the Phase 3 samples",
        ],
        "record_ids": [r["key"] for r in parsed.records],
        "record_count": len(parsed.records),
    }
    write_with_sidecar(OUT_FILES["dblp"], data, sidecar)
    return 0


# --------------------------------------------------------------------------------------------
# Stages openalex and crossref
# --------------------------------------------------------------------------------------------


def dblp_records() -> list:
    p = eval_root() / OUT_FILES["dblp"]
    if not p.is_file():
        raise DatasetError("run the dblp stage first")
    parsed = parsers.parse_dblp_bytes(p.read_bytes())
    if parsed.problems:
        raise DatasetError("the DBLP evaluation file has problems")
    return parsed.records


def dois_of(records: list) -> tuple[list, list]:
    dois, skipped = [], []
    for r in records:
        if r["dois"]:
            d = r["dois"][0]
            if any(c in d for c in "|,&#? ") or not parsers.doi_syntax_ok(d):
                skipped.append(d)
            elif d not in dois:
                dois.append(d)
    return dois, skipped


def run_api(args, ledger: Ledger, source: str) -> int:
    recs = dblp_records()
    dois, skipped = dois_of(recs)
    rel = OUT_FILES[source]
    params = {"stage": source, "dois_sha256": dslib.sha256_bytes("\n".join(dois).encode()), "doi_count": len(dois), "batch": BATCH, "retrieval_date": args.retrieval_date}
    if not args.force and up_to_date(rel, params):
        print(f"{source}: up to date (no network)")
        return 0
    http = Http(ledger, args.delay, source)
    wanted = set(dois)
    got: dict = {}
    requests = []
    for i in range(0, len(dois), BATCH):
        batch = dois[i : i + BATCH]
        if source == "openalex":
            q = urllib.parse.urlencode({"filter": "doi:" + "|".join(batch), "per_page": "100"}, safe=":/|")
            url = f"{OPENALEX_LIST}?{q}"
        else:
            q = urllib.parse.urlencode({"filter": ",".join("doi:" + d for d in batch), "rows": "100"}, safe=":/,")
            url = f"{CROSSREF_LIST}?{q}"
        status, _, body = http.request(url, API_MAX_RESPONSE)
        requests.append({"url": url, "status": status, "bytes_received": len(body), "response_sha256": dslib.sha256_bytes(body), "dois_requested": len(batch)})
        if status != 200:
            print(f"WARNING {source}: {url} returned {status}", file=sys.stderr)
            continue
        payload = json.loads(body.decode("utf-8"))
        items = payload.get("results", []) if source == "openalex" else payload.get("message", {}).get("items", [])
        for it in items:
            if source == "openalex":
                d = parsers.normalize_doi(it.get("doi")) if it.get("doi") else None
            else:
                d = parsers.normalize_doi(it.get("DOI"))
            if d in wanted and d not in got:
                got[d] = it
    lines, per_record = [], []
    redact = ("abstract_inverted_index",) if source == "openalex" else ("abstract", "reference")
    for d in sorted(got):
        rec = got[d]
        removed = sorted(k for k in redact if k in rec)
        for k in removed:
            del rec[k]
        emails: list = []
        rec = redact_emails(rec, "$", emails)
        line = dslib.canonical_json(rec)
        check = (parsers.parse_openalex_bytes if source == "openalex" else parsers.parse_crossref_bytes)(line.encode("utf-8"))
        if check.problems:
            print(f"SKIPPED {source} {d}: {check.problems[0]}", file=sys.stderr)
            continue
        lines.append(line)
        per_record.append({"doi": d, "record_id": rec.get("id") if source == "openalex" else rec.get("DOI"), "removed_fields": removed, "email_redactions": emails})
    data = ("\n".join(lines) + "\n").encode("utf-8")
    sidecar = {
        "kind": "real",
        "source_key": source,
        "evaluation_set": "phase5-eval",
        "license": license_record(source, args.license_checked_on),
        "retrieval_date": args.retrieval_date,
        "parameters": params,
        "access": "anonymous public API: no account, no API key, no mailto/polite-pool parameter, generic User-Agent",
        "query": f"DOIs (first DOI ee of each record) of {OUT_FILES['dblp']}, {BATCH} per request",
        "requests": requests,
        "snapshot": {"label": f"api-{args.retrieval_date}", "label_kind": "api", "publisher_release": None, "note": "shared contract S3a: live API list queries, which name no release"},
        "dois_requested": len(dois),
        "dois_skipped_unsafe_in_filter": skipped,
        "dois_not_returned": sorted(wanted - set(got)),
        "records": per_record,
        "record_ids": [r["record_id"] for r in per_record],
        "record_count": len(per_record),
        "transformations": [
            "each returned work re-serialised as canonical JSON (sorted keys) on one line; lines sorted by lower-cased DOI",
            f"fields removed when present: {', '.join(redact)}",
            f"e-mail-like substrings replaced by '{EMAIL_REDACTION}' (listed per record)",
            "only works whose DOI was requested are kept; the first returned work per DOI",
        ],
    }
    write_with_sidecar(rel, data, sidecar)
    if source == "openalex":
        return run_title_search(args, ledger, http, recs)
    return 0


def run_title_search(args, ledger: Ledger, http: Http, recs: list) -> int:
    rel = OUT_FILES["openalex_search"]
    nodoi = [r for r in recs if not r["dois"] and r["title"] and r["year"]][:TITLE_SEARCH_MAX]
    params = {"stage": "openalex-title-search", "keys": [r["key"] for r in nodoi], "retrieval_date": args.retrieval_date}
    if not args.force and up_to_date(rel, params):
        print("openalex title search: up to date (no network)")
        return 0
    lines, per_record, requests = {}, [], []
    for r in nodoi:
        title = re.sub(r"[^\w\s-]", " ", r["title"])
        title = " ".join(title.split())[:200]
        q = urllib.parse.urlencode({"filter": f"title.search:{title},publication_year:{r['year']}", "per_page": "1"}, safe=":,")
        url = f"{OPENALEX_LIST}?{q}"
        status, _, body = http.request(url, API_MAX_RESPONSE)
        requests.append({"dblp_key": r["key"], "url": url, "status": status, "bytes_received": len(body)})
        if status != 200:
            continue
        res = json.loads(body.decode("utf-8")).get("results", [])
        if not res:
            continue
        rec = res[0]
        removed = sorted(k for k in ("abstract_inverted_index",) if k in rec)
        for k in removed:
            del rec[k]
        emails: list = []
        rec = redact_emails(rec, "$", emails)
        line = dslib.canonical_json(rec)
        if parsers.parse_openalex_bytes(line.encode("utf-8")).problems or rec["id"] in lines:
            continue
        lines[rec["id"]] = line
        per_record.append({"query_dblp_key": r["key"], "record_id": rec["id"], "doi": rec.get("doi"), "removed_fields": removed, "email_redactions": emails, "match_status": "unverified: first hit of a title search, not asserted to be the same work"})
    data = ("\n".join(lines[k] for k in sorted(lines)) + "\n").encode("utf-8")
    per_record.sort(key=lambda x: x["record_id"])
    sidecar = {
        "kind": "real",
        "source_key": "openalex",
        "evaluation_set": "phase5-eval",
        "license": license_record("openalex", args.license_checked_on),
        "retrieval_date": args.retrieval_date,
        "parameters": params,
        "access": "anonymous public API: no account, no API key, no mailto, generic User-Agent",
        "query": f"for the first {TITLE_SEARCH_MAX} records of {OUT_FILES['dblp']} (dump order) without a DOI ee: filter title.search:<title, punctuation removed>,publication_year:<year>, per_page=1",
        "requests": requests,
        "snapshot": {"label": f"api-{args.retrieval_date}", "label_kind": "api", "publisher_release": None, "note": "shared contract S3a: live API list queries, which name no release"},
        "records": per_record,
        "record_ids": [r["record_id"] for r in per_record],
        "record_count": len(per_record),
        "transformations": [
            "first hit re-serialised as canonical JSON (sorted keys) on one line; lines sorted by OpenAlex id; duplicates dropped",
            "fields removed when present: abstract_inverted_index",
            f"e-mail-like substrings replaced by '{EMAIL_REDACTION}' (listed per record)",
        ],
    }
    write_with_sidecar(rel, data, sidecar)
    return 0


# --------------------------------------------------------------------------------------------
# Stage coverage (no network)
# --------------------------------------------------------------------------------------------


def _strings(obj):
    if isinstance(obj, dict):
        for v in obj.values():
            yield from _strings(v)
    elif isinstance(obj, list):
        for v in obj:
            yield from _strings(v)
    elif isinstance(obj, str):
        yield obj


def compute_coverage(root: Path) -> dict:
    out: dict = {}
    dblp = parsers.parse_dblp_bytes((root / OUT_FILES["dblp"]).read_bytes()).records
    out["dblp"] = {
        "records": len(dblp),
        "records_with_doi": sum(1 for r in dblp if r["dois"]),
        "records_with_arxiv_ee": sum(1 for r in dblp if any("arxiv.org/abs/" in e for e in r["ee"])),
        "author_mentions": sum(len(r["authors"]) for r in dblp),
        "author_mentions_with_orcid": sum(1 for r in dblp for a in r["authors"] if a["orcid"]),
        "records_with_dblp_pid": 0,
        "records_with_semantic_scholar_link": sum(1 for r in dblp if any("semanticscholar.org" in e for e in r["ee"])),
        "records_with_other_url_ee": sum(1 for r in dblp if any(not parsers.DOI_URL_RE.fullmatch(e) and "arxiv.org/abs/" not in e for e in r["ee"])),
    }
    for key in ("openalex", "openalex_search"):
        lines = [json.loads(x) for x in (root / OUT_FILES[key]).read_text(encoding="utf-8").splitlines() if x.strip()]
        auths = [a for w in lines for a in w.get("authorships", [])]
        out[key] = {
            "works": len(lines),
            "works_with_doi": sum(1 for w in lines if w.get("doi")),
            "openalex_work_ids": sum(1 for w in lines if str(w.get("id", "")).startswith("https://openalex.org/W")),
            "authorships": len(auths),
            "authorships_with_openalex_author_id": sum(1 for a in auths if (a.get("author") or {}).get("id")),
            "authorships_with_orcid": sum(1 for a in auths if (a.get("author") or {}).get("orcid")),
            "works_with_arxiv": sum(1 for w in lines if any("arxiv.org" in s for s in _strings(w.get("locations", [])))),
            "works_with_repository_location": sum(1 for w in lines if any(((loc.get("source") or {}).get("type") == "repository") for loc in w.get("locations", []) if isinstance(loc, dict))),
            "works_with_semantic_scholar": sum(1 for w in lines if any("semanticscholar" in s.lower() for s in _strings(w))),
            "works_with_mag_id": sum(1 for w in lines if (w.get("ids") or {}).get("mag")),
            "works_with_pmid": sum(1 for w in lines if (w.get("ids") or {}).get("pmid")),
        }
    cr = [json.loads(x) for x in (root / OUT_FILES["crossref"]).read_text(encoding="utf-8").splitlines() if x.strip()]
    cauth = [a for w in cr for a in w.get("author", [])]
    out["crossref"] = {
        "works": len(cr),
        "works_with_doi": sum(1 for w in cr if w.get("DOI")),
        "authors": len(cauth),
        "authors_with_orcid": sum(1 for a in cauth if a.get("ORCID")),
        "works_with_arxiv": sum(1 for w in cr if any("arxiv" in s.lower() for s in _strings(w.get("relation", {})))),
        "works_with_semantic_scholar": sum(1 for w in cr if any("semanticscholar" in s.lower() for s in _strings(w))),
        "works_with_link": sum(1 for w in cr if w.get("link")),
    }
    dd = {d for r in dblp for d in r["dois"][:1]}
    od = {parsers.normalize_doi(w["doi"]) for w in [json.loads(x) for x in (root / OUT_FILES["openalex"]).read_text(encoding="utf-8").splitlines() if x.strip()] if w.get("doi")}
    cd = {parsers.normalize_doi(w["DOI"]) for w in cr}
    out["doi_overlap"] = {"dblp_dois": len(dd), "in_openalex": len(dd & od), "in_crossref": len(dd & cd), "in_all_three": len(dd & od & cd)}
    return out


def run_coverage(args) -> int:
    root = eval_root()
    doc = {"note": "identifier-namespace coverage of the phase5-eval files, computed by fetch_phase5_eval.py coverage (no network)", "coverage": compute_coverage(root)}
    dslib.write_if_changed(root / OUT_FILES["coverage"], (dslib.canonical_json(doc, indent=2) + "\n").encode("utf-8"))
    print(json.dumps(doc["coverage"], indent=1, sort_keys=True))
    return 0


def main(argv: Optional[list[str]] = None) -> int:
    ap = argparse.ArgumentParser(prog="fetch_phase5_eval.py", description=__doc__.split("\n\n")[0])
    ap.add_argument("stage", choices=["dblp", "openalex", "crossref", "coverage"])
    ap.add_argument("--compressed-bytes", type=int, default=36_000_000)
    ap.add_argument("--retrieval-date", default=None)
    ap.add_argument("--license-checked-on", default=None)
    ap.add_argument("--delay", type=float, default=1.5)
    ap.add_argument("--force", action="store_true")
    args = ap.parse_args(argv)
    try:
        args.retrieval_date = dslib.check_date(args.retrieval_date or dslib.today_utc(), "--retrieval-date")
        args.license_checked_on = dslib.check_date(args.license_checked_on or args.retrieval_date, "--license-checked-on")
        if args.delay < 1.0:
            raise DatasetError("--delay must be at least 1.0 second (polite, sequential requests)")
        if args.stage == "coverage":
            return run_coverage(args)
        ledger = Ledger(eval_root() / LEDGER_NAME)
        if args.stage == "dblp":
            return run_dblp(args, ledger)
        return run_api(args, ledger, args.stage)
    except DatasetError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
