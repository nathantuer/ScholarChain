#!/usr/bin/env python3
"""Validate datasets/dataset-manifest.yaml and the samples it lists (owner: dataset-engineer).

Checks (each failure is printed as one ERROR line; exit 1 if any, 0 if none, 2 if the manifest
cannot be read, for example when PyYAML is missing):

  * top level: manifest_version (positive int), owner, s3_raw_prefix_template, datasets, candidates
  * dataset keys are shared-contract S1 source keys; source_type matches S1; selected entries
    are exactly the Phase 3 selection; every README "Dataset manifest" field is present
  * facts (license, snapshot, size.expected, size.observed, integrity.checksum, schema_version)
    carry status verified | pending_verification | unresolved, with the evidence each requires
    (verified: value, https evidence_url, checked_on; pending_verification: plan;
    unresolved: value null and reason)
  * raw_prefix equals the S3 template for the source and keeps the {raw_bucket} placeholder; no
    string anywhere names a literal s3:// bucket
  * every URL in the manifest is https; identifier_fields use S2 namespaces
  * samples: listed files exist under datasets/samples/<source_key>/, SHA-256 and byte counts
    match, per-file (256 KiB) and per-source (1 MiB) limits hold, every file in a sample
    directory is listed, labels match kinds (synthetic/malformed in file names), valid samples
    parse with zero problems and the recorded record count, every valid record has its
    source-record-ID field (S4), malformed fixtures produce exactly the expected problems
  * candidates (not selected) have selected: false, a reason, and an S1 key or null
  * snapshot labels (shared contract S3a): every dataset has snapshot_labels mapping each
    publisher release to a label; every label matches ^[A-Za-z0-9][A-Za-z0-9._-]*$, is not
    'unresolved', and follows its kind's rule (release-date: ISO date; release-name: lower-case
    slug; rolling and api: <kind>-<retrieval date>); an unpinned dataset keeps snapshot.value
    null; every real sample records a non-null label that is in the mapping and in its sidecar
  * evidence (review 01 M7): every fact with status verified, at any depth, names evidence
    records under evidence/<source_key>/ whose url equals the fact's evidence_url, whose
    retrieved_on equals checked_on, with a 2xx status, a byte size and SHA-256, and a verbatim
    excerpt of at most 300 characters; every evidence file is referenced by some fact
  * one license wording per source (N3): the dataset license, every real sample's license and
    its sidecar license name are the same string, and equal fetch_sample.LICENSES
  * retrieval: a full_command's --url is listed in full_urls (L3); a fetch_sample.py sample
    command names --out (L4); retrieval_policy records the full-retrieval staging decision (M5)
  * human_inspected (optional): only on a fact whose status is verified; exactly the keys
    inspected_on (a date, not in the future) and reference (a worksheet reference or a non-empty list of
    them, docs/agent-runs/phase-NN/<file>.md#row-<id>); every reference names an existing table
    row of that file, resolved against the repository root, whose status cell starts with **H
    (human-inspected). A row labelled A only or unsupported is rejected
  * fixture sets (Phase 4, P4-4): fixture_sets names only known sets, each with its generator,
    schema note, synthetic: true and a "not real" statement; a sample with fixture_set lives under
    samples/<source>/<set>/, is synthetic or malformed, and its sidecar records the set, the
    generator, the seed, a SYNTHETIC notice and expected counts equal to the manifest's
  * candidates may carry verified facts (for example identifier formats of an unselected
    source); their evidence is checked like a dataset's, under evidence/<candidate source_key>/

Usage: validate_manifest.py [--manifest PATH] [--datasets-root PATH] [--quiet]
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from pathlib import Path
from typing import Any, Optional

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import dslib  # noqa: E402
from dslib import DatasetError  # noqa: E402
import fetch_sample  # noqa: E402
import make_evidence  # noqa: E402
import parsers  # noqa: E402

REQUIRED_DATASET_FIELDS = (
    "name",
    "purpose",
    "selected",
    "source_type",
    "official_source",
    "documentation_urls",
    "license",
    "snapshot",
    "snapshot_labels",
    "retrieval",
    "format",
    "size",
    "raw_prefix",
    "integrity",
    "schema_version",
    "schema_note",
    "subset_rule",
    "incremental_update",
    "linkage_fields",
    "identifier_fields",
    "privacy",
    "limitations",
    "validation_commands",
    "owning_agent",
    "samples",
)
REQUIRED_CANDIDATE_FIELDS = ("name", "selected", "source_key", "official_source", "reason")
_URL_ARG_RE = re.compile(r"--url\s+(\S+)")
_SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
SAMPLE_KINDS = ("real", "synthetic", "malformed")
_HTTP_RE = re.compile(r"\bhttp://", re.IGNORECASE)
_S3_RE = re.compile(r"s3://([^\s/'\"]*)")
_HI_REF_RE = re.compile(r"^(docs/agent-runs/phase-[0-9]{2}/[A-Za-z0-9._-]+\.md)#row-([A-Za-z0-9]+)$")
HUMAN_INSPECTED_KEYS = frozenset({"inspected_on", "reference"})  # not "on": YAML 1.1 reads a bare on as true
HUMAN_INSPECTED_STATUS_PREFIX = "**H"
# Fixture sets (Phase 4, P4-4): name -> generator script, relative to datasets/.
FIXTURE_SETS = {"phase4": "scripts/make_phase4_fixtures.py"}


class Report:
    def __init__(self) -> None:
        self.errors: list[str] = []
        self.notes: list[str] = []
        self.evidence_refs: set[Path] = set()

    def err(self, where: str, msg: str) -> None:
        self.errors.append(f"{where}: {msg}")

    def note(self, msg: str) -> None:
        self.notes.append(msg)


def _walk_strings(obj: Any, path: str = ""):
    if isinstance(obj, dict):
        for k, v in obj.items():
            yield from _walk_strings(v, f"{path}.{k}" if path else str(k))
    elif isinstance(obj, list):
        for i, v in enumerate(obj):
            yield from _walk_strings(v, f"{path}[{i}]")
    elif isinstance(obj, str):
        yield path, obj


def check_fact(fact: Any, where: str, rep: Report) -> None:
    if not isinstance(fact, dict):
        rep.err(where, "must be a mapping with value and status")
        return
    status = fact.get("status")
    if status not in dslib.FACT_STATUSES:
        rep.err(where, f"status must be one of {', '.join(dslib.FACT_STATUSES)}, got {status!r}")
        return
    if "value" not in fact:
        rep.err(where, "missing value (use null when unknown)")
    value = fact.get("value")
    if status == "verified":
        if value is None:
            rep.err(where, "verified fact must have a value")
        url = fact.get("evidence_url")
        if not isinstance(url, str) or not url.startswith("https://"):
            rep.err(where, "verified fact needs an https evidence_url")
        try:
            dslib.check_date(fact.get("checked_on"), "checked_on")
        except DatasetError as exc:
            rep.err(where, f"verified fact needs checked_on: {exc}")
    elif status == "pending_verification":
        if not isinstance(fact.get("plan"), str) or not fact["plan"].strip():
            rep.err(where, "pending_verification fact needs a plan")
    elif status == "unresolved":
        if value is not None:
            rep.err(where, "unresolved fact must have value null (never guess)")
        if not isinstance(fact.get("reason"), str) or not fact["reason"].strip():
            rep.err(where, "unresolved fact needs a reason")


def _nonempty_str(entry: dict, key: str, where: str, rep: Report) -> None:
    v = entry.get(key)
    if not isinstance(v, str) or not v.strip():
        rep.err(f"{where}.{key}", "must be a non-empty string")


def _nonempty_list(entry: dict, key: str, where: str, rep: Report) -> None:
    v = entry.get(key)
    if not isinstance(v, list) or not v:
        rep.err(f"{where}.{key}", "must be a non-empty list")


def _walk_dicts(obj: Any, path: str):
    if isinstance(obj, dict):
        yield path, obj
        for k, v in obj.items():
            yield from _walk_dicts(v, f"{path}.{k}")
    elif isinstance(obj, list):
        for i, v in enumerate(obj):
            yield from _walk_dicts(v, f"{path}[{i}]")


def check_evidence_record(rel: str, key: str, fact: dict, where: str, root: Path, rep: Report) -> None:
    """One evidence reference of a verified fact (M7)."""
    if not isinstance(rel, str) or not rel.startswith(f"evidence/{key}/") or not rel.endswith(".json"):
        rep.err(where, f"evidence must be a path evidence/{key}/<id>.json, got {rel!r}")
        return
    path = (root / rel).resolve()
    ev_dir = (root / "evidence" / key).resolve()
    if path.parent != ev_dir or not path.is_file():
        rep.err(where, f"evidence record not found: {rel}")
        return
    rep.evidence_refs.add(path)
    try:
        ev = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as exc:
        rep.err(where, f"evidence record {rel} unreadable: {exc}")
        return
    if not isinstance(ev, dict):
        rep.err(where, f"evidence record {rel} must be a JSON object")
        return
    w = f"{where} -> {rel}"
    if ev.get("evidence_version") != make_evidence.EVIDENCE_VERSION:
        rep.err(w, f"evidence_version must be {make_evidence.EVIDENCE_VERSION}")
    if ev.get("source_key") != key or ev.get("id") != path.stem:
        rep.err(w, f"source_key and id must be {key!r} and {path.stem!r}")
    if ev.get("url") != fact.get("evidence_url"):
        rep.err(w, f"evidence url {ev.get('url')!r} differs from the fact's evidence_url {fact.get('evidence_url')!r}")
    if ev.get("retrieved_on") != fact.get("checked_on"):
        rep.err(w, f"evidence retrieved_on {ev.get('retrieved_on')!r} differs from the fact's checked_on {fact.get('checked_on')!r}")
    status = ev.get("http_status")
    if not isinstance(status, int) or isinstance(status, bool) or not 200 <= status <= 299:
        rep.err(w, f"http_status must be a 2xx integer, got {status!r}")
    method = ev.get("method")
    digest_key = {"GET": "body", "HEAD": "headers"}.get(method)
    if digest_key is None:
        rep.err(w, f"method must be GET or HEAD, got {method!r}")
    else:
        digest = ev.get(digest_key)
        ok = (
            isinstance(digest, dict)
            and isinstance(digest.get("bytes"), int)
            and digest["bytes"] >= (1 if method == "GET" else 0)
            and isinstance(digest.get("sha256"), str)
            and bool(_SHA256_RE.fullmatch(digest["sha256"]))
        )
        if not ok:
            rep.err(w, f"{digest_key} must record bytes and a lower-case hex sha256 of what curl received")
    excerpt = ev.get("excerpt")
    if not isinstance(excerpt, str) or not excerpt.strip():
        rep.err(w, "excerpt must be a non-empty verbatim string")
    elif len(excerpt) > make_evidence.MAX_EXCERPT_CHARS:
        rep.err(w, f"excerpt is {len(excerpt)} characters, above {make_evidence.MAX_EXCERPT_CHARS} (no full copies of third-party pages)")
    try:
        dslib.check_date(ev.get("retrieved_on"), "retrieved_on")
    except DatasetError as exc:
        rep.err(w, str(exc))


def check_verified_evidence(key: str, entry: dict, root: Path, rep: Report, where_prefix: Optional[str] = None) -> None:
    """Every fact with status verified, at any depth of the entry, references evidence (M7)."""
    for where, d in _walk_dicts(entry, where_prefix or f"datasets.{key}"):
        if d.get("status") != "verified":
            continue
        refs = d.get("evidence")
        if isinstance(refs, str):
            refs = [refs]
        if not isinstance(refs, list) or not refs:
            rep.err(where, "verified fact needs evidence: a list of evidence/<source_key>/<id>.json records (M7)")
            continue
        for rel in refs:
            check_evidence_record(rel, key, d, where, root, rep)


def check_unreferenced_evidence(root: Path, rep: Report) -> None:
    ev_root = root / "evidence"
    if not ev_root.is_dir():
        return
    n = 0
    for p in sorted(ev_root.rglob("*")):
        if p.is_file():
            n += 1
            if p.resolve() not in rep.evidence_refs:
                rep.err("evidence", f"evidence file is not referenced by any verified fact: {p.relative_to(root)}")
    rep.note(f"evidence/: {n} files, {len(rep.evidence_refs)} referenced")


def check_snapshot_labels(key: str, entry: dict, rep: Report) -> set[str]:
    """S3a mapping from publisher releases to labels. Returns the set of labels."""
    where = f"datasets.{key}.snapshot_labels"
    labels: set[str] = set()
    sl = entry.get("snapshot_labels")
    if not isinstance(sl, dict) or not isinstance(sl.get("releases"), list) or not sl["releases"]:
        rep.err(where, "must be a mapping with a non-empty releases list (shared contract S3a)")
        return labels
    pinned = []
    for i, r in enumerate(sl["releases"]):
        w = f"{where}.releases[{i}]"
        if not isinstance(r, dict):
            rep.err(w, "must be a mapping")
            continue
        if not isinstance(r.get("publisher_release"), str) or not r["publisher_release"].strip():
            rep.err(w, "publisher_release must name the publisher's release (or the rolling or API retrieval)")
        kind, label = r.get("label_kind"), r.get("label")
        date = r.get("retrieval_date") if kind in ("rolling", "api") else None
        problem = dslib.label_rule_problem(kind, label, date)
        if problem:
            rep.err(w, problem)
            continue
        if label in labels:
            rep.err(w, f"duplicate label {label!r}")
        labels.add(label)
        if not isinstance(r.get("pinned"), bool):
            rep.err(w, "pinned must be true or false")
        elif r["pinned"]:
            pinned.append(label)
    snap = entry.get("snapshot")
    if isinstance(snap, dict):
        value = snap.get("value")
        if value is None:
            if pinned:
                rep.err(f"datasets.{key}.snapshot", f"a release is pinned ({', '.join(pinned)}) but snapshot.value is null")
        else:
            problem = dslib.snapshot_label_problem(value)
            if problem:
                rep.err(f"datasets.{key}.snapshot", problem)
            elif value not in pinned:
                rep.err(f"datasets.{key}.snapshot", f"snapshot.value {value!r} must be the label of a pinned release in snapshot_labels")
    return labels


def check_sample_snapshot(s: dict, meta: Optional[dict], labels: set[str], w: str, rep: Report) -> None:
    """A committed real sample's own label is never null (S3a)."""
    snap = s.get("snapshot")
    if not isinstance(snap, dict):
        rep.err(w, "real sample needs snapshot: {label, label_kind}")
        return
    kind, label = snap.get("label_kind"), snap.get("label")
    problem = dslib.label_rule_problem(kind, label, s.get("retrieval_date"))
    if problem:
        rep.err(f"{w}.snapshot", problem)
        return
    if label not in labels:
        rep.err(f"{w}.snapshot", f"label {label!r} is not in the dataset's snapshot_labels")
    if meta is not None:
        side = meta.get("snapshot")
        if not isinstance(side, dict) or side.get("label") != label or side.get("label_kind") != kind:
            rep.err(f"{w}.snapshot", f"sidecar snapshot label differs from the manifest ({side!r})")


def check_retrieval_commands(key: str, retr: dict, rep: Report) -> None:
    where = f"datasets.{key}.retrieval"
    urls = retr.get("full_urls") if isinstance(retr.get("full_urls"), list) else []
    fc = retr.get("full_command")
    if isinstance(fc, str) and "fetch_sample.py full" in fc:
        m = _URL_ARG_RE.search(fc)
        if not m or m.group(1) not in urls:
            rep.err(f"{where}.full_command", f"--url {m.group(1) if m else None!r} is not listed in full_urls (L3)")
    for k, v in retr.items():
        if k.startswith("sample_command") and isinstance(v, str) and "fetch_sample.py" in v and "--out" not in v:
            rep.err(f"{where}.{k}", "a fetch_sample.py sample command must name --out (L4)")


def check_dataset(key: str, entry: Any, root: Path, rep: Report, fixture_sets: Optional[dict] = None) -> None:
    where = f"datasets.{key}"
    if key not in dslib.SOURCE_KEYS:
        rep.err(where, f"unknown source key {key!r}; allowed (shared contract S1): {', '.join(dslib.SOURCE_KEYS)}")
        return
    if not isinstance(entry, dict):
        rep.err(where, "must be a mapping")
        return
    for f in REQUIRED_DATASET_FIELDS:
        if f not in entry:
            rep.err(where, f"missing required field {f}")
    if entry.get("selected") is not True:
        rep.err(f"{where}.selected", "entries under datasets must be selected: true (list others under candidates)")
    if entry.get("source_type") != dslib.SOURCE_KEYS[key]:
        rep.err(f"{where}.source_type", f"must be {dslib.SOURCE_KEYS[key]!r} (shared contract S1), got {entry.get('source_type')!r}")
    if entry.get("owning_agent") != "dataset-engineer":
        rep.err(f"{where}.owning_agent", "must be dataset-engineer")
    for f in ("name", "purpose", "subset_rule", "incremental_update", "privacy"):
        if f in entry:
            _nonempty_str(entry, f, where, rep)
    for f in ("documentation_urls", "linkage_fields", "limitations", "validation_commands"):
        if f in entry:
            _nonempty_list(entry, f, where, rep)
    src = entry.get("official_source")
    if "official_source" in entry and (not isinstance(src, str) or not src.startswith("https://")):
        rep.err(f"{where}.official_source", "must be an https URL")

    for fact_path in ("license", "snapshot", "schema_version"):
        if fact_path in entry:
            check_fact(entry[fact_path], f"{where}.{fact_path}", rep)
    size = entry.get("size")
    if "size" in entry:
        if not isinstance(size, dict) or "expected" not in size or "observed" not in size:
            rep.err(f"{where}.size", "must have expected and observed facts")
        else:
            check_fact(size["expected"], f"{where}.size.expected", rep)
            check_fact(size["observed"], f"{where}.size.observed", rep)
    integ = entry.get("integrity")
    if "integrity" in entry:
        if not isinstance(integ, dict) or "checksum" not in integ:
            rep.err(f"{where}.integrity", "must have a checksum fact")
        else:
            check_fact(integ["checksum"], f"{where}.integrity.checksum", rep)
            if not isinstance(integ.get("etag_policy"), str) or not integ["etag_policy"].strip():
                rep.err(f"{where}.integrity.etag_policy", "must describe the ETag / integrity policy")
    fmt = entry.get("format")
    if "format" in entry and (not isinstance(fmt, dict) or not fmt.get("value") or "compression" not in fmt):
        rep.err(f"{where}.format", "must have value and compression")

    expected_prefix = dslib.S3_RAW_PREFIX_TEMPLATE.replace("{source_key}", key)
    prefix = entry.get("raw_prefix")
    if "raw_prefix" in entry:
        if not isinstance(prefix, str) or "{raw_bucket}" not in prefix:
            rep.err(f"{where}.raw_prefix", "must keep the {raw_bucket} placeholder (never a literal bucket name)")
        elif prefix != expected_prefix:
            rep.err(f"{where}.raw_prefix", f"must equal the shared-contract S3 template {expected_prefix!r}, got {prefix!r}")

    retr = entry.get("retrieval")
    if "retrieval" in entry:
        if not isinstance(retr, dict):
            rep.err(f"{where}.retrieval", "must be a mapping")
        else:
            for f in ("script", "sample_command", "full_urls", "approval_required_above_bytes"):
                if f not in retr:
                    rep.err(f"{where}.retrieval", f"missing {f}")
            script = retr.get("script")
            if isinstance(script, str) and not (root / script).is_file():
                rep.err(f"{where}.retrieval.script", f"script not found: {script}")
            if retr.get("approval_required_above_bytes") != dslib.RETRIEVAL_CAP_BYTES:
                rep.err(f"{where}.retrieval.approval_required_above_bytes", f"must be {dslib.RETRIEVAL_CAP_BYTES} (P9)")
            if not isinstance(retr.get("full_urls", []), list):
                rep.err(f"{where}.retrieval.full_urls", "must be a list")
            check_retrieval_commands(key, retr, rep)

    idf = entry.get("identifier_fields")
    if "identifier_fields" in entry:
        if not isinstance(idf, dict) or not idf:
            rep.err(f"{where}.identifier_fields", "must map S2 namespaces to raw fields")
        else:
            for ns in idf:
                if ns not in dslib.IDENTIFIER_NAMESPACES:
                    rep.err(f"{where}.identifier_fields", f"unknown namespace {ns!r} (shared contract S2)")

    note = entry.get("schema_note")
    if isinstance(note, str) and not (root / note).is_file():
        rep.err(f"{where}.schema_note", f"schema note not found: {note}")

    labels = check_snapshot_labels(key, entry, rep) if "snapshot_labels" in entry else set()
    check_verified_evidence(key, entry, root, rep)
    lic = entry.get("license")
    lic_value = lic.get("value") if isinstance(lic, dict) else None
    if key in fetch_sample.LICENSES and lic_value != fetch_sample.LICENSES[key]["name"]:
        rep.err(f"{where}.license", f"value must be the one wording used by fetch_sample.py: {fetch_sample.LICENSES[key]['name']!r} (N3)")

    if "samples" in entry:
        check_samples(key, entry.get("samples"), root, rep, labels, lic_value, fixture_sets)


def _load_sidecar(path: Path, where: str, rep: Report) -> Optional[dict]:
    try:
        meta = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        rep.err(where, f"provenance sidecar unreadable: {exc}")
        return None
    if not isinstance(meta, dict):
        rep.err(where, "provenance sidecar must be a JSON object")
        return None
    return meta


def check_fixture_sets(manifest: dict, root: Path, rep: Report) -> dict:
    """Top-level fixture_sets: name -> {generator, schema_note, synthetic: true, statement}."""
    sets = manifest.get("fixture_sets", {})
    if not isinstance(sets, dict):
        rep.err("fixture_sets", "must be a mapping of fixture-set names")
        return {}
    for name, fs in sets.items():
        w = f"fixture_sets.{name}"
        if name not in FIXTURE_SETS:
            rep.err(w, f"unknown fixture set {name!r}; known: {', '.join(FIXTURE_SETS)}")
            continue
        if not isinstance(fs, dict):
            rep.err(w, "must be a mapping")
            continue
        if fs.get("synthetic") is not True:
            rep.err(w, "a fixture set must state synthetic: true (P4-4)")
        for f in ("generator", "schema_note"):
            v = fs.get(f)
            if not isinstance(v, str) or not (root / v).is_file():
                rep.err(w, f"{f} not found: {v!r}")
        if fs.get("generator") != FIXTURE_SETS[name]:
            rep.err(w, f"generator must be {FIXTURE_SETS[name]!r}")
        if not isinstance(fs.get("statement"), str) or "not real" not in fs["statement"]:
            rep.err(w, "statement must say that the fixtures are not real data")
    return sets


def check_fixture_set_samples(key: str, samples: list, root: Path, rep: Report, fixture_sets: dict) -> None:
    """Phase 4 fixtures (fixture_set: phase4): declared set, sidecar labels and expected counts."""
    shared: dict = {}
    for i, s in enumerate(samples):
        if not isinstance(s, dict) or "fixture_set" not in s:
            continue
        w = f"datasets.{key}.samples[{i}]"
        name = s["fixture_set"]
        if name not in fixture_sets:
            rep.err(w, f"fixture_set {name!r} is not declared under fixture_sets")
            continue
        if s.get("kind") not in ("synthetic", "malformed"):
            rep.err(w, "a fixture-set sample must be synthetic or malformed, never real")
            continue
        if not str(s.get("path", "")).startswith(f"samples/{key}/{name}/"):
            rep.err(w, f"a {name} fixture must live under samples/{key}/{name}/")
        prov = s.get("provenance")
        if not isinstance(prov, str) or not (root / prov).is_file():
            continue  # reported by check_samples
        try:
            meta = json.loads((root / prov).read_text(encoding="utf-8"))
        except (OSError, ValueError):
            continue  # reported by check_samples
        if not isinstance(meta, dict):
            continue
        if meta.get("fixture_set") != name or meta.get("generator") != "datasets/" + FIXTURE_SETS[name] or not isinstance(meta.get("seed"), int):
            rep.err(w, f"sidecar must record fixture_set {name!r}, the generator datasets/{FIXTURE_SETS[name]} and an integer seed")
        if not str(meta.get("notice", "")).startswith("SYNTHETIC"):
            rep.err(w, "sidecar notice must say SYNTHETIC")
        if s.get("kind") == "malformed":
            if meta.get("expected_problem_count") != s.get("expected_problem_count"):
                rep.err(w, "sidecar expected_problem_count differs from the manifest")
        else:
            exp = meta.get("expected")
            if not isinstance(exp, dict) or not isinstance(exp.get("record_count"), int):
                rep.err(w, "sidecar must hold expected.record_count")
                continue
            entry = shared.setdefault(prov, [exp["record_count"], 0, w])
            entry[1] += s.get("record_count") if isinstance(s.get("record_count"), int) else 0
    for prov, (expected, listed, w) in shared.items():
        if expected != listed:
            rep.err(w, f"sidecar {prov} expects {expected} records, the manifest entries that use it list {listed}")


def normalized_sidecar_record_id(key: str, value: Any) -> str:
    """A sidecar ``record_ids`` entry in the form ``parsers.source_record_id`` returns (work order
    DS3, R13b M3). Real-sample sidecars list the raw values as the source wrote them (for example a
    Crossref ``DOI`` with upper-case letters), while the parsers return the core section 2 normal
    form for ``crossref`` (rule ``doi``) and ``orcid`` (rule ``orcid``). Both sides are compared in
    normal form; a value that does not normalize is compared as written, so it can never match."""
    text = str(value)
    normal = {"crossref": parsers.normalize_doi, "orcid": parsers.normalize_orcid}.get(key)
    if normal is None or not isinstance(value, str):
        return text
    return normal(value) or text


def sidecar_record_ids_agree(key: str, record_ids: Any, records: list) -> bool:
    """True when the sidecar ``record_ids`` and the parsed records name the same IDs (as multisets),
    both in normal form."""
    side = sorted(normalized_sidecar_record_id(key, x) for x in (record_ids or []))
    parsed = sorted(normalized_sidecar_record_id(key, parsers.source_record_id(key, r)) for r in records)
    return side == parsed


def check_samples(key: str, samples: Any, root: Path, rep: Report, labels: set[str] = frozenset(), license_value: Any = None, fixture_sets: Optional[dict] = None) -> None:
    fixture_sets = fixture_sets or {}
    where = f"datasets.{key}.samples"
    if not isinstance(samples, list) or not samples:
        rep.err(where, "must be a non-empty list")
        return
    sample_dir = (root / "samples" / key).resolve()
    listed: set[Path] = set()
    kinds_seen = set()
    for i, s in enumerate(samples):
        w = f"{where}[{i}]"
        if not isinstance(s, dict):
            rep.err(w, "must be a mapping")
            continue
        for f in ("path", "kind", "sha256", "bytes", "provenance", "provenance_sha256"):
            if f not in s:
                rep.err(w, f"missing {f}")
        kind = s.get("kind")
        if kind not in SAMPLE_KINDS:
            rep.err(w, f"kind must be one of {', '.join(SAMPLE_KINDS)}, got {kind!r}")
            continue
        kinds_seen.add(kind)
        rel = s.get("path")
        if not isinstance(rel, str):
            continue
        path = (root / rel).resolve()
        if sample_dir not in path.parents:
            rep.err(w, f"sample must live under samples/{key}/: {rel}")
            continue
        name = path.name
        if kind == "real" and ("synthetic" in name or "malformed" in name):
            rep.err(w, "a real sample must not be named synthetic or malformed")
        if kind in ("synthetic", "malformed") and "synthetic" not in name:
            rep.err(w, f"{kind} sample file name must contain 'synthetic' (S5): {name}")
        if kind == "malformed" and ("malformed" not in name or path.parent.name != "malformed"):
            rep.err(w, f"malformed fixture must be named *malformed* and live in a malformed/ directory: {rel}")
        if kind != "malformed" and "malformed" in path.parts:
            rep.err(w, "a valid sample must not live in a malformed/ directory")
        if not path.is_file():
            rep.err(w, f"sample file not found: {rel}")
            continue
        listed.add(path)
        data = path.read_bytes()
        if dslib.sha256_bytes(data) != s.get("sha256"):
            rep.err(w, f"sha256 mismatch for {rel}: manifest {s.get('sha256')}, file {dslib.sha256_bytes(data)}")
        if len(data) != s.get("bytes"):
            rep.err(w, f"byte count mismatch for {rel}: manifest {s.get('bytes')}, file {len(data)}")
        if len(data) > dslib.SAMPLE_FILE_MAX_BYTES:
            rep.err(w, f"{rel} is {len(data)} bytes, above the {dslib.SAMPLE_FILE_MAX_BYTES}-byte per-file limit")

        # provenance sidecar
        prov_rel = s.get("provenance")
        meta = None
        if isinstance(prov_rel, str):
            prov = (root / prov_rel).resolve()
            if sample_dir not in prov.parents or not prov.is_file():
                rep.err(w, f"provenance sidecar not found under samples/{key}/: {prov_rel}")
            else:
                listed.add(prov)
                if dslib.sha256_file(prov) != s.get("provenance_sha256"):
                    rep.err(w, f"provenance_sha256 mismatch for {prov_rel}")
                meta = _load_sidecar(prov, w, rep)
        if meta is not None:
            if meta.get("kind") != kind:
                rep.err(w, f"sidecar kind {meta.get('kind')!r} differs from manifest kind {kind!r}")
            if meta.get("source_key") != key:
                rep.err(w, f"sidecar source_key {meta.get('source_key')!r} differs from {key!r}")
            if kind == "real" and meta.get("sample_sha256") != s.get("sha256"):
                rep.err(w, "sidecar sample_sha256 differs from the manifest sha256")
            if kind != "real":
                files = {f.get("path"): f.get("sha256") for f in meta.get("files", []) if isinstance(f, dict)}
                rel_to_samples = os.path.relpath(path, root / "samples")
                if files.get(rel_to_samples) != s.get("sha256"):
                    rep.err(w, f"synthetic sidecar does not list {rel_to_samples} with the manifest sha256")
                if meta.get("synthetic") is not True:
                    rep.err(w, "synthetic sidecar must state synthetic: true")

        if kind == "real":
            for f in ("retrieval_date", "source_urls", "license", "snapshot"):
                if f not in s:
                    rep.err(w, f"real sample missing {f}")
            try:
                dslib.check_date(s.get("retrieval_date"), "retrieval_date")
            except DatasetError as exc:
                rep.err(w, str(exc))
            urls = s.get("source_urls")
            if not isinstance(urls, list) or not urls or not all(isinstance(u, str) and u.startswith("https://") for u in urls):
                rep.err(w, "source_urls must be a non-empty list of https URLs")
            if isinstance(s.get("license"), dict):
                check_fact(s["license"], f"{w}.license", rep)
                if s["license"].get("status") != "verified":
                    rep.err(w, "a real sample is committed only under a verified license")
                if s["license"].get("value") != license_value:
                    rep.err(f"{w}.license", "value must equal the dataset license value (one wording per source, N3)")
                side_lic = meta.get("license") if meta is not None else None
                if meta is not None and (not isinstance(side_lic, dict) or side_lic.get("name") != license_value):
                    rep.err(f"{w}.license", "sidecar license name must equal the dataset license value (N3)")
                if meta is not None and isinstance(side_lic, dict) and side_lic.get("checked_on") != s["license"].get("checked_on"):
                    rep.err(f"{w}.license", "sidecar license checked_on differs from the manifest")
            check_sample_snapshot(s, meta, labels, w, rep)
            if meta is not None and meta.get("retrieval_date") != s.get("retrieval_date"):
                rep.err(w, "retrieval_date differs from the sidecar")

        # content
        parsed = parsers.PARSERS[key](data)
        if kind == "malformed":
            expected = s.get("expected_problem_count")
            if parsed.records:
                rep.err(w, f"malformed fixture parsed {len(parsed.records)} valid record(s); every record must be invalid")
            if not isinstance(expected, int) or len(parsed.problems) != expected:
                rep.err(w, f"malformed fixture produced {len(parsed.problems)} problem(s), manifest expects {expected!r}")
        else:
            for p in parsed.problems:
                rep.err(w, f"{rel}: {p}")
            if s.get("record_count") != len(parsed.records):
                rep.err(w, f"record_count {s.get('record_count')!r} differs from parsed records {len(parsed.records)}")
            for r in parsed.records:
                if not parsers.source_record_id(key, r):
                    rep.err(w, f"a record in {rel} lacks its source-record-ID field (S4)")
            if meta is not None and kind == "real":
                record_ids = meta.get("record_ids")
                # type-checked before the comparison (review R16 S6-NIT-3): str() of a non-string
                # entry must never be able to agree with a parsed ID
                if not isinstance(record_ids, list) or not all(isinstance(x, str) for x in record_ids):
                    rep.err(w, "sidecar record_ids must be a list of strings")
                elif not sidecar_record_ids_agree(key, record_ids, parsed.records):
                    rep.err(w, "sidecar record_ids differ from the sample's records")

    check_fixture_set_samples(key, samples, root, rep, fixture_sets)

    if "real" not in kinds_seen and "synthetic" not in kinds_seen:
        rep.err(where, "needs at least one valid (real or synthetic) sample")
    if "malformed" not in kinds_seen:
        rep.err(where, "needs at least one malformed fixture (kept in a separate file)")

    if sample_dir.is_dir():
        total = 0
        for p in sorted(sample_dir.rglob("*")):
            if p.is_file():
                total += p.stat().st_size
                if p.resolve() not in listed:
                    rep.err(where, f"file in samples/{key}/ is not listed in the manifest: {p.relative_to(root)}")
        if total > dslib.SAMPLE_SOURCE_MAX_BYTES:
            rep.err(where, f"samples/{key}/ totals {total} bytes, above the {dslib.SAMPLE_SOURCE_MAX_BYTES}-byte per-source limit")
        rep.note(f"samples/{key}/: {len(listed)} listed files, {total} bytes")


def check_candidate(i: int, c: Any, rep: Report, root: Optional[Path] = None) -> None:
    where = f"candidates[{i}]"
    if not isinstance(c, dict):
        rep.err(where, "must be a mapping")
        return
    for f in REQUIRED_CANDIDATE_FIELDS:
        if f not in c:
            rep.err(where, f"missing {f}")
    if c.get("selected") is not False:
        rep.err(f"{where}.selected", "candidates must be selected: false")
    sk = c.get("source_key")
    if sk is not None and sk not in dslib.SOURCE_KEYS:
        rep.err(f"{where}.source_key", f"unknown source key {sk!r} (S1); use null for a source without an S1 key")
    if sk in dslib.SELECTED_SOURCE_KEYS:
        rep.err(f"{where}.source_key", f"{sk!r} is a selected source")
    _nonempty_str(c, "reason", where, rep)
    for w, d in _walk_dicts(c, where):
        if w != where and d.get("status") in dslib.FACT_STATUSES:
            check_fact(d, w, rep)
    if root is not None:
        if sk is None:
            if any(d.get("status") == "verified" for _, d in _walk_dicts(c, where)):
                rep.err(where, "a verified fact on a candidate needs an S1 source_key for its evidence directory")
        else:
            check_verified_evidence(sk, c, root, rep, where)


def worksheet_row_statuses(path: Path) -> dict[str, str]:
    """Map row id (first cell) to status cell (sixth cell) of every 7-column Markdown table row."""
    rows: dict[str, str] = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        if not line.startswith("| ") or line.startswith("|---"):
            continue
        cells = [c.strip() for c in line.strip().strip("|").split("|")]
        if len(cells) == 7 and cells[0] != "#":
            rows[cells[0]] = cells[5]
    return rows


def check_human_inspected(manifest: Any, repo_root: Path, rep: Report) -> None:
    """The optional human_inspected annotation (Phase 3 dispatch 18): only on facts the human inspected."""
    repo = repo_root.resolve()
    allowed_dir = (repo / "docs" / "agent-runs").resolve()
    cache: dict[Path, Optional[dict[str, str]]] = {}
    count = 0
    for where, d in _walk_dicts(manifest, "manifest"):
        if "human_inspected" not in d:
            continue
        count += 1
        w = f"{where[len('manifest.'):]}.human_inspected"
        if d.get("status") not in dslib.FACT_STATUSES:
            rep.err(w, "may annotate only a fact (a mapping with value and status)")
        elif d.get("status") != "verified":
            rep.err(w, f"may annotate only a verified fact, not one with status {d.get('status')!r}")
        hi = d["human_inspected"]
        if not isinstance(hi, dict) or set(hi) != HUMAN_INSPECTED_KEYS:
            rep.err(w, "must be a mapping with exactly the keys inspected_on and reference")
            continue
        try:
            on = dslib.check_date(hi.get("inspected_on"), "human_inspected.inspected_on")
            if on > dslib.today_utc():
                rep.err(w, f"inspected_on {on!r} is in the future")
        except DatasetError as exc:
            rep.err(w, str(exc))
        refs = hi.get("reference")
        if isinstance(refs, str):
            refs = [refs]
        if not isinstance(refs, list) or not refs or not all(isinstance(r, str) for r in refs) or len(set(refs)) != len(refs):
            rep.err(w, "reference must be a worksheet reference or a non-empty list of distinct ones")
            continue
        for ref in refs:
            m = _HI_REF_RE.fullmatch(ref)
            if not m:
                rep.err(w, f"reference {ref!r} must look like docs/agent-runs/phase-NN/<file>.md#row-<id>")
                continue
            path = (repo / m.group(1)).resolve()
            if allowed_dir not in path.parents or not path.is_file():
                rep.err(w, f"reference {ref!r}: worksheet not found under docs/agent-runs/")
                continue
            if path not in cache:
                try:
                    cache[path] = worksheet_row_statuses(path)
                except (OSError, UnicodeDecodeError) as exc:
                    rep.err(w, f"reference {ref!r}: worksheet unreadable: {exc}")
                    cache[path] = None
            rows = cache[path]
            if rows is None:
                continue
            status = rows.get(m.group(2))
            if status is None:
                rep.err(w, f"reference {ref!r}: row {m.group(2)!r} not found in the worksheet")
            elif not status.startswith(HUMAN_INSPECTED_STATUS_PREFIX):
                rep.err(w, f"reference {ref!r}: row {m.group(2)!r} is not human-inspected (status {status!r})")
    rep.note(f"human_inspected: {count} annotated facts")


def validate(manifest: Any, root: Path, repo_root: Optional[Path] = None) -> Report:
    rep = Report()
    if not isinstance(manifest, dict):
        rep.err("manifest", "top level must be a mapping")
        return rep
    mv = manifest.get("manifest_version")
    if not isinstance(mv, int) or isinstance(mv, bool) or mv < 1:
        rep.err("manifest_version", "must be a positive integer")
    if manifest.get("owner") != "dataset-engineer":
        rep.err("owner", "must be dataset-engineer")
    if manifest.get("s3_raw_prefix_template") != dslib.S3_RAW_PREFIX_TEMPLATE:
        rep.err("s3_raw_prefix_template", f"must be {dslib.S3_RAW_PREFIX_TEMPLATE!r} (shared contract S3)")

    for path, value in _walk_strings(manifest):
        if _HTTP_RE.search(value):
            rep.err(path, f"URLs must be https: {value!r}")
        for m in _S3_RE.finditer(value):
            if not m.group(1).startswith("{raw_bucket}"):
                rep.err(path, f"literal S3 bucket {m.group(0)!r}; use the {{raw_bucket}} placeholder or an https URL")

    fixture_sets = check_fixture_sets(manifest, root, rep)
    datasets = manifest.get("datasets")
    if not isinstance(datasets, dict) or not datasets:
        rep.err("datasets", "must be a non-empty mapping")
    else:
        for key, entry in datasets.items():
            check_dataset(str(key), entry, root, rep, fixture_sets)
        missing = [k for k in dslib.SELECTED_SOURCE_KEYS if k not in datasets]
        if missing:
            rep.err("datasets", f"selected sources missing: {', '.join(missing)}")
        extra = [k for k in datasets if k not in dslib.SELECTED_SOURCE_KEYS and k in dslib.SOURCE_KEYS]
        if extra:
            rep.err("datasets", f"not selected in Phase 3, list under candidates instead: {', '.join(extra)}")
    cands = manifest.get("candidates")
    if not isinstance(cands, list):
        rep.err("candidates", "must be a list")
    else:
        for i, c in enumerate(cands):
            check_candidate(i, c, rep, root)
    policy = manifest.get("retrieval_policy")
    staging = policy.get("full_retrieval_staging") if isinstance(policy, dict) else None
    if not isinstance(staging, dict) or staging.get("status") not in ("open_human_decision", "decided") or not staging.get("rule"):
        rep.err("retrieval_policy.full_retrieval_staging", "must record the staging decision for full retrievals: status open_human_decision or decided, and the rule (M5)")
    check_evaluation_sets(manifest, root, rep)
    check_unreferenced_evidence(root, rep)
    check_human_inspected(manifest, repo_root if repo_root is not None else dslib.REPO_ROOT, rep)
    return rep


# --------------------------------------------------------------------------------------------
# Evaluation sets (work order DS1, Phase 5): real cross-source sets kept OUTSIDE samples/, so that
# the sample limits of shared contract S5 and the Hadoop and contract tests that walk
# datasets/samples/ are unaffected. Limits are the set's own (manifest `limits`).
# --------------------------------------------------------------------------------------------

EVAL_ROOT_RE = re.compile(r"^eval/[a-z0-9]+(?:-[a-z0-9]+)*$")
EVAL_SET_NAME_RE = re.compile(r"^[a-z0-9]+(?:-[a-z0-9]+)*$")
EVAL_MAX_TOTAL_BYTES = 10_000_000  # work order DS1: at most 10 MB committed per evaluation set


_FILE_CACHE: dict = {}


def _eval_file_facts(path: Path, key: Optional[str]) -> dict:
    """sha256, size, e-mail flag and (for a source file) the parse result of one evaluation file,
    cached by (path, size, mtime_ns, source): the manifest tests call validate() many times, and
    the set is about 8 MB. A changed file has a new size or mtime and is read again."""
    st = path.stat()
    ck = (str(path), st.st_size, st.st_mtime_ns, key)
    facts = _FILE_CACHE.get(ck)
    if facts is None:
        data = path.read_bytes()
        text = data.decode("iso-8859-1") if key == "dblp" else data.decode("utf-8", errors="replace")
        facts = {"sha256": dslib.sha256_bytes(data), "bytes": len(data), "email": bool(dslib._EMAIL_RE.search(text))}
        if key is not None:
            facts["parsed"] = parsers.PARSERS[key](data)
        _FILE_CACHE[ck] = facts
    return facts


def check_evaluation_sets(manifest: dict, root: Path, rep: Report) -> None:
    sets = manifest.get("evaluation_sets")
    if sets is None:
        return
    if not isinstance(sets, dict) or not sets:
        rep.err("evaluation_sets", "must be a non-empty mapping when present")
        return
    datasets = manifest.get("datasets") if isinstance(manifest.get("datasets"), dict) else {}
    for name, entry in sets.items():
        w0 = f"evaluation_sets.{name}"
        if not EVAL_SET_NAME_RE.fullmatch(str(name)) or not isinstance(entry, dict):
            rep.err(w0, "name must be a lower-case slug and the entry a mapping")
            continue
        rel_root = entry.get("root")
        if not isinstance(rel_root, str) or not EVAL_ROOT_RE.fullmatch(rel_root):
            rep.err(w0, f"root must be eval/<slug>, got {rel_root!r}")
            continue
        set_root = (root / rel_root).resolve()
        limits = entry.get("limits") if isinstance(entry.get("limits"), dict) else {}
        total_cap, file_cap = limits.get("total_bytes"), limits.get("file_bytes")
        if not isinstance(total_cap, int) or not 0 < total_cap <= EVAL_MAX_TOTAL_BYTES:
            rep.err(w0, f"limits.total_bytes must be an integer in 1..{EVAL_MAX_TOTAL_BYTES}")
            total_cap = EVAL_MAX_TOTAL_BYTES
        if not isinstance(file_cap, int) or not 0 < file_cap <= total_cap:
            rep.err(w0, "limits.file_bytes must be a positive integer not above limits.total_bytes")
            file_cap = total_cap
        for src, fact in (entry.get("terms_rechecked") or {}).items():
            if src not in datasets:
                rep.err(f"{w0}.terms_rechecked", f"unknown source {src!r}")
                continue
            check_fact(fact, f"{w0}.terms_rechecked.{src}", rep)
            check_verified_evidence(src, {"t": fact}, root, rep, where_prefix=f"{w0}.terms_rechecked.{src}")
        listed: set = set()
        files = entry.get("files")
        if not isinstance(files, list) or not files:
            rep.err(w0, "files must be a non-empty list")
            files = []
        for i, f in enumerate(files):
            w = f"{w0}.files[{i}]"
            if not isinstance(f, dict):
                rep.err(w, "must be a mapping")
                continue
            for k in ("path", "source_key", "kind", "sha256", "bytes", "record_count", "provenance", "provenance_sha256", "retrieval_date", "snapshot", "license"):
                if k not in f:
                    rep.err(w, f"missing {k}")
            key = f.get("source_key")
            if key not in datasets or key not in parsers.PARSERS:
                rep.err(w, f"source_key must be a selected dataset, got {key!r}")
                continue
            if f.get("kind") != "real":
                rep.err(w, "evaluation-set files are real data: kind must be real")
            rel = f.get("path")
            if not isinstance(rel, str) or not rel.startswith(rel_root + "/"):
                rep.err(w, f"file must live under {rel_root}/: {rel!r}")
                continue
            path = (root / rel).resolve()
            if set_root not in path.parents or not path.is_file():
                rep.err(w, f"file not found under {rel_root}/: {rel}")
                continue
            listed.add(path)
            facts = _eval_file_facts(path, key)
            if facts["sha256"] != f.get("sha256"):
                rep.err(w, f"sha256 mismatch for {rel}")
            if facts["bytes"] != f.get("bytes"):
                rep.err(w, f"byte count mismatch for {rel}: manifest {f.get('bytes')}, file {facts['bytes']}")
            if facts["bytes"] > file_cap:
                rep.err(w, f"{rel} is {facts['bytes']} bytes, above the set's {file_cap}-byte per-file limit")
            if facts["email"]:
                rep.err(w, f"{rel} contains an e-mail address (privacy, H8)")
            lic_value = ((datasets.get(key) or {}).get("license") or {}).get("value")
            lic = f.get("license")
            if isinstance(lic, dict):
                check_fact(lic, f"{w}.license", rep)
                if lic.get("status") != "verified" or lic.get("value") != lic_value:
                    rep.err(f"{w}.license", "must be the verified dataset license, same wording (N3)")
            try:
                dslib.check_date(f.get("retrieval_date"), "retrieval_date")
            except DatasetError as exc:
                rep.err(w, str(exc))
            snap = f.get("snapshot") if isinstance(f.get("snapshot"), dict) else {}
            problem = dslib.label_rule_problem(snap.get("label_kind"), snap.get("label"), f.get("retrieval_date"))
            if problem:
                rep.err(f"{w}.snapshot", problem)
            prov_rel = f.get("provenance")
            meta = None
            if isinstance(prov_rel, str) and prov_rel == rel + ".provenance.json":
                prov = (root / prov_rel).resolve()
                if prov.is_file():
                    listed.add(prov)
                    if dslib.sha256_file(prov) != f.get("provenance_sha256"):
                        rep.err(w, f"provenance_sha256 mismatch for {prov_rel}")
                    if dslib._EMAIL_RE.search(prov.read_text(encoding="utf-8")):
                        rep.err(w, f"{prov_rel} contains an e-mail address (privacy, H8)")
                    meta = _load_sidecar(prov, w, rep)
                else:
                    rep.err(w, f"provenance sidecar not found: {prov_rel}")
            else:
                rep.err(w, "provenance must be <path>.provenance.json")
            if meta is not None:
                expect = {"kind": "real", "source_key": key, "evaluation_set": name, "sample_sha256": f.get("sha256"), "retrieval_date": f.get("retrieval_date"), "record_count": f.get("record_count")}
                for k, v in expect.items():
                    if meta.get(k) != v:
                        rep.err(w, f"sidecar {k} {meta.get(k)!r} differs from {v!r}")
                side_lic = meta.get("license") if isinstance(meta.get("license"), dict) else {}
                if side_lic.get("name") != lic_value or (isinstance(lic, dict) and side_lic.get("checked_on") != lic.get("checked_on")):
                    rep.err(w, "sidecar license must name the dataset license with the manifest checked_on")
                side_snap = meta.get("snapshot") if isinstance(meta.get("snapshot"), dict) else {}
                if side_snap.get("label") != snap.get("label") or side_snap.get("label_kind") != snap.get("label_kind"):
                    rep.err(w, "sidecar snapshot differs from the manifest")
            parsed = facts["parsed"]
            for p in parsed.problems[:5]:
                rep.err(w, f"{rel}: {p}")
            if f.get("record_count") != len(parsed.records):
                rep.err(w, f"record_count {f.get('record_count')!r} differs from parsed records {len(parsed.records)}")
            if meta is not None:
                ids = meta.get("record_ids")
                if not isinstance(ids, list) or not all(isinstance(x, str) for x in ids) or not sidecar_record_ids_agree(key, ids, parsed.records):
                    rep.err(w, "sidecar record_ids differ from the file's records")
        for i, a in enumerate(entry.get("aux_files") or []):
            w = f"{w0}.aux_files[{i}]"
            rel = a.get("path") if isinstance(a, dict) else None
            if not isinstance(rel, str) or not rel.startswith(rel_root + "/") or not rel.endswith(".json"):
                rep.err(w, f"aux file must be a .json under {rel_root}/")
                continue
            path = (root / rel).resolve()
            if set_root not in path.parents or not path.is_file():
                rep.err(w, f"aux file not found: {rel}")
                continue
            listed.add(path)
            facts = _eval_file_facts(path, None)
            if facts["sha256"] != a.get("sha256") or facts["bytes"] != a.get("bytes"):
                rep.err(w, f"sha256 or bytes mismatch for {rel}")
            if facts["email"]:
                rep.err(w, f"{rel} contains an e-mail address (privacy, H8)")
        total = 0
        if set_root.is_dir():
            for p in sorted(set_root.rglob("*")):
                if p.is_file():
                    total += p.stat().st_size
                    if p.resolve() not in listed:
                        rep.err(w0, f"file in {rel_root}/ is not listed in the manifest: {p.relative_to(root)}")
        if total > total_cap:
            rep.err(w0, f"{rel_root}/ totals {total} bytes, above the set's {total_cap}-byte limit")
        rep.note(f"{rel_root}/: {len(listed)} listed files, {total} bytes")
    eval_dir = root / "eval"
    if eval_dir.is_dir():
        roots = {(root / e.get("root")).resolve() for e in sets.values() if isinstance(e, dict) and isinstance(e.get("root"), str)}
        for p in sorted(eval_dir.rglob("*")):
            if p.is_file() and not any(r in p.resolve().parents for r in roots):
                rep.err("evaluation_sets", f"file in eval/ belongs to no evaluation set: {p.relative_to(root)}")


def main(argv: Optional[list[str]] = None) -> int:
    ap = argparse.ArgumentParser(prog="validate_manifest.py", description=__doc__.split("\n\n")[0], epilog=__doc__.split("\n\n", 1)[1], formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--manifest", default=str(dslib.MANIFEST_PATH))
    ap.add_argument("--datasets-root", default=str(dslib.DATASETS_ROOT), help="directory that sample and script paths are relative to")
    ap.add_argument("--quiet", action="store_true")
    args = ap.parse_args(argv)
    try:
        manifest = dslib.load_yaml(Path(args.manifest))
    except DatasetError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 2
    rep = validate(manifest, Path(args.datasets_root).resolve())
    if not args.quiet:
        for n in rep.notes:
            print(f"note: {n}")
    for e in rep.errors:
        print(f"ERROR: {e}", file=sys.stderr)
    if rep.errors:
        print(f"manifest INVALID: {len(rep.errors)} error(s): {args.manifest}", file=sys.stderr)
        return 1
    n = len(manifest.get("datasets", {}))
    print(f"manifest OK: {args.manifest} ({n} selected datasets, {len(manifest.get('candidates', []))} candidates)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
