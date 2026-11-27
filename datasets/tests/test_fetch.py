"""Retrieval script tests: limits, idempotency, malformed input, refusal of large retrievals,
the P9 approval gate, the git-ignore staging gate, resume validators and redirect checks.

No test touches the network: every test uses StubFetcher, and urllib (urlopen and every
OpenerDirector) is patched to fail if anything reaches it. Approval and staging tests use a
throwaway git repository (support.temp_git_repo), never this repository's history.
"""

from __future__ import annotations

import gzip
import hashlib
import io
import json
import sys
import tempfile
import unittest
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
import validate_manifest as vm  # noqa: E402

DUMP = fs.DBLP_DUMP_URL


def run(argv, fetcher, **kw):
    out, err = io.StringIO(), io.StringIO()
    with support.forbid_network(), redirect_stdout(out), redirect_stderr(err):
        code = fs.main(argv, fetcher=fetcher, **kw)
    return code, out.getvalue(), err.getvalue()


def usage_error(argv):
    out, err = io.StringIO(), io.StringIO()
    with support.forbid_network(), redirect_stdout(out), redirect_stderr(err):
        try:
            fs.main(argv, fetcher=support.StubFetcher({}))
        except SystemExit as exc:
            return exc.code, err.getvalue()
    raise AssertionError(f"expected a usage error for {argv}")


def crossref_body(doi: str, authors: int = 2, extra: dict | None = None) -> bytes:
    msg = {
        "DOI": doi,
        "type": "journal-article",
        "title": [f"Stub {doi}"],
        "author": [{"given": f"G{i}", "family": f"F{i}", "sequence": "first" if i == 0 else "additional"} for i in range(authors)],
        "abstract": "<jats:p>copyrighted?</jats:p>",
        "reference": [{"key": "r1"}],
    }
    if extra:
        msg.update(extra)
    return json.dumps({"status": "ok", "message-type": "work", "message-version": "1.0.0", "message": msg}).encode()


def openalex_body(doi: str, n: int) -> bytes:
    return json.dumps(
        {
            "id": f"https://openalex.org/W{9000 + n}",
            "doi": f"https://doi.org/{doi}",
            "title": "Stub",
            "publication_year": 2020,
            "authorships": [{"author_position": "first", "author": {"id": "https://openalex.org/A1", "display_name": "X", "orcid": None}}],
            "abstract_inverted_index": {"stub": [0]},
        }
    ).encode()


class DblpSampleTest(unittest.TestCase):
    def setUp(self):
        self.dump = support.fake_dblp_dump(60)
        self.fetcher = support.StubFetcher({DUMP: (200, self.dump), fs.DBLP_MD5_URL: (200, b"abc  dblp.xml.gz\n")})

    def args(self, root: Path, *extra):
        return ["dblp", "--out", str(root / "samples/dblp/s.real.xml"), "--retrieval-date", "2026-01-01", *extra]

    def test_record_limit_and_range_request(self):
        with support.temp_datasets_root() as root:
            code, out, err = run(self.args(root, "--max-records", "7", "--select", "all", "--compressed-bytes", "4096"), self.fetcher)
            self.assertEqual(code, 0, err)
            data = (root / "samples/dblp/s.real.xml").read_bytes()
            parsed = parsers.parse_dblp_bytes(data)
            self.assertEqual(parsed.problems, [])
            self.assertEqual(len(parsed.records), 7)
            gets = [c for c in self.fetcher.calls if c[0] == "GET" and c[1] == DUMP]
            self.assertEqual(len(gets), 1)
            self.assertEqual(gets[0][2], (0, 4095))  # only the requested prefix
            side = json.loads((root / "samples/dblp/s.real.xml.provenance.json").read_text())
            self.assertEqual(side["record_count"], 7)
            self.assertEqual(side["sample_sha256"], dslib.sha256_bytes(data))
            self.assertEqual(side["kind"], "real")

    def test_sidecar_snapshot_label_and_license_date(self):
        """M2: the rolling-dump sample's label is rolling-<retrieval date>, never null.
        N3: one license wording, and checked_on comes from the argument or the run date."""
        with support.temp_datasets_root() as root:
            code, out, err = run(self.args(root, "--max-records", "2"), self.fetcher)
            self.assertEqual(code, 0, err)
            side = json.loads((root / "samples/dblp/s.real.xml.provenance.json").read_text())
            self.assertEqual(side["snapshot"]["label"], "rolling-2026-01-01")
            self.assertEqual(side["snapshot"]["label_kind"], "rolling")
            self.assertIsNone(dslib.snapshot_label_problem(side["snapshot"]["label"]))
            self.assertEqual(side["license"]["name"], fs.LICENSES["dblp"]["name"])
            self.assertEqual(side["license"]["checked_on"], "2026-01-01")  # default: the retrieval date
            code, out, err = run(self.args(root, "--max-records", "2", "--force", "--license-checked-on", "2026-02-03"), self.fetcher)
            self.assertEqual(code, 0, err)
            side = json.loads((root / "samples/dblp/s.real.xml.provenance.json").read_text())
            self.assertEqual(side["license"]["checked_on"], "2026-02-03")
            code, out, err = run(self.args(root, "--force", "--license-checked-on", "2026-02-30"), self.fetcher)
            self.assertEqual(code, 1)
            self.assertIn("not a calendar date", err)

    def test_no_hardcoded_checked_on(self):
        src = (support.SCRIPTS_DIR / "fetch_sample.py").read_text(encoding="utf-8")
        self.assertNotRegex(src, r'checked_on\s*=\s*"\d{4}-\d{2}-\d{2}"')

    def test_selection_rule_multi_author_doi(self):
        with support.temp_datasets_root() as root:
            code, out, err = run(self.args(root, "--max-records", "5"), self.fetcher)
            self.assertEqual(code, 0, err)
            parsed = parsers.parse_dblp_bytes((root / "samples/dblp/s.real.xml").read_bytes())
            self.assertEqual(len(parsed.records), 5)
            for r in parsed.records:
                self.assertGreaterEqual(len(r["authors"]), 2)
                self.assertTrue(r["dois"])

    def test_entities_preserved_verbatim(self):
        with support.temp_datasets_root() as root:
            run(self.args(root, "--max-records", "2", "--select", "all"), self.fetcher)
            self.assertIn(b"J&ouml;urnal", (root / "samples/dblp/s.real.xml").read_bytes())

    def test_truncated_prefix_drops_only_the_trailing_record(self):
        with support.temp_datasets_root() as root:
            code, out, err = run(self.args(root, "--max-records", "200", "--select", "all", "--compressed-bytes", "600"), self.fetcher)
            self.assertEqual(code, 0, err)
            self.assertIn("dropped the trailing partial record", out)

    def test_hard_limits_rejected(self):
        with support.temp_datasets_root() as root:
            for flag, value in (("--compressed-bytes", str(1024 * 1024 + 1)), ("--max-records", "201"), ("--max-records", "0")):
                code, out, err = run(self.args(root, flag, value), self.fetcher)
                self.assertEqual(code, 1, (flag, value))
                self.assertIn("must be in 1..", err)
            self.assertEqual(self.fetcher.calls, [])

    def test_idempotent_rerun_is_byte_identical_and_offline(self):
        with support.temp_datasets_root() as root:
            argv = self.args(root, "--max-records", "6")
            self.assertEqual(run(argv, self.fetcher)[0], 0)
            out_path = root / "samples/dblp/s.real.xml"
            first = out_path.read_bytes()
            first_side = (root / "samples/dblp/s.real.xml.provenance.json").read_bytes()
            calls = len(self.fetcher.calls)
            code, out, err = run(argv, self.fetcher)
            self.assertEqual(code, 0)
            self.assertIn("up to date", out)
            self.assertEqual(len(self.fetcher.calls), calls, "rerun must not re-download")
            # forced refetch with the same inputs is byte-identical too
            code, out, err = run(argv + ["--force"], self.fetcher)
            self.assertEqual(code, 0)
            self.assertEqual(out_path.read_bytes(), first)
            self.assertEqual((root / "samples/dblp/s.real.xml.provenance.json").read_bytes(), first_side)
            self.assertIn("unchanged", out)

    def test_changed_parameters_refetch(self):
        with support.temp_datasets_root() as root:
            run(self.args(root, "--max-records", "3"), self.fetcher)
            calls = len(self.fetcher.calls)
            run(self.args(root, "--max-records", "4"), self.fetcher)
            self.assertGreater(len(self.fetcher.calls), calls)

    def test_tampered_output_is_refetched(self):
        with support.temp_datasets_root() as root:
            run(self.args(root, "--max-records", "3"), self.fetcher)
            p = root / "samples/dblp/s.real.xml"
            good = p.read_bytes()
            p.write_bytes(b"tampered")
            calls = len(self.fetcher.calls)
            run(self.args(root, "--max-records", "3"), self.fetcher)
            self.assertGreater(len(self.fetcher.calls), calls)
            self.assertEqual(p.read_bytes(), good)

    def test_refuses_output_outside_datasets(self):
        with support.temp_datasets_root(), tempfile.TemporaryDirectory() as other:
            code, out, err = run(["dblp", "--out", str(Path(other) / "x.xml"), "--retrieval-date", "2026-01-01"], self.fetcher)
            self.assertEqual(code, 1)
            self.assertIn("refusing to write outside", err)
            self.assertEqual(self.fetcher.calls, [])

    def test_not_gzip_is_reported(self):
        f = support.StubFetcher({DUMP: (200, b"<html>challenge</html>" * 100)})
        with support.temp_datasets_root() as root:
            code, out, err = run(self.args(root), f)
        self.assertEqual(code, 1)
        self.assertIn("not gzip", err)

    def test_malformed_record_in_prefix_is_reported_not_skipped(self):
        raw = (
            '<?xml version="1.0" encoding="ISO-8859-1"?>\n<!DOCTYPE dblp SYSTEM "dblp.dtd">\n<dblp>\n'
            '<article mdate="2026-01-01" key="journals/stub/A"><author>A</author><author>B</author><title>T.</title>'
            "<ee>https://doi.org/10.5555/a</ee></article>\n"
            '<article mdate="2026-01-01"><author>No Key</author><title>T.</title></article>\n'
            '<article mdate="2026-01-01" key="journals/stub/C"><author>C</author><author>D</author><title>T.</title>'
            "<ee>https://doi.org/10.5555/c</ee></article>\n</dblp>\n"
        ).encode("iso-8859-1")
        buf = io.BytesIO()
        with gzip.GzipFile(fileobj=buf, mode="wb", mtime=0) as gz:
            gz.write(raw)
        f = support.StubFetcher({DUMP: (200, buf.getvalue())})
        with support.temp_datasets_root() as root:
            code, out, err = run(self.args(root, "--select", "all"), f)
            self.assertEqual(code, 1)
            self.assertIn("missing required attribute key", err)
            side = json.loads((root / "samples/dblp/s.real.xml.provenance.json").read_text())
            self.assertEqual(len(side["selection"]["problems_in_prefix"]), 1)
            self.assertEqual(side["record_ids"], ["journals/stub/A", "journals/stub/C"])


class SampleOutRequiredTest(unittest.TestCase):
    """L4: no sample mode has a default --out, so a default run cannot overwrite a committed sample."""

    def test_out_is_required_in_every_sample_mode(self):
        for argv in (["dblp"], ["dblp", "--select", "all"], ["crossref", "--doi", "10.5555/x"], ["openalex", "--doi", "10.5555/x"]):
            code, err = usage_error(argv)
            self.assertEqual(code, 2, argv)
            self.assertIn("--out", err, argv)

    def test_committed_samples_untouched_by_a_run_without_out(self):
        committed = {p: p.read_bytes() for p in (support.DATASETS_DIR / "samples/dblp").glob("*.real.xml*")}
        usage_error(["dblp", "--select", "multi-author-doi"])
        for p, data in committed.items():
            self.assertEqual(p.read_bytes(), data, p)


class ApiSampleTest(unittest.TestCase):
    DOIS = ["10.5555/stub-0002", "10.5555/stub-0001"]

    def fetcher(self, source="crossref", extra_routes=None):
        routes = {}
        for n, d in enumerate(self.DOIS):
            if source == "crossref":
                routes[fs.CROSSREF_WORK_URL + d] = (200, crossref_body(d))
            else:
                routes[fs.OPENALEX_WORK_URL + d] = (200, openalex_body(d, n))
        routes.update(extra_routes or {})
        return support.StubFetcher(routes)

    def argv(self, root, source="crossref", *extra):
        a = [source, "--out", str(root / f"samples/{source}/w.real.jsonl"), "--retrieval-date", "2026-01-01"]
        for d in self.DOIS:
            a += ["--doi", d]
        return a + list(extra)

    def test_crossref_records_sorted_redacted_and_recorded(self):
        f = self.fetcher()
        with support.temp_datasets_root() as root:
            code, out, err = run(self.argv(root), f)
            self.assertEqual(code, 0, err)
            lines = (root / "samples/crossref/w.real.jsonl").read_text().splitlines()
            self.assertEqual([json.loads(line)["DOI"] for line in lines], sorted(self.DOIS))
            for line in lines:
                rec = json.loads(line)
                self.assertNotIn("abstract", rec)
                self.assertNotIn("reference", rec)
            side = json.loads((root / "samples/crossref/w.real.jsonl.provenance.json").read_text())
            self.assertEqual(side["records"][0]["removed_fields"], ["abstract", "reference"])
            self.assertEqual(side["records"][0]["envelope"]["message-version"], "1.0.0")
            self.assertIn("no mailto", side["access"])
            self.assertEqual(side["snapshot"], {"label": "api-2026-01-01", "label_kind": "api", "publisher_release": None, "note": side["snapshot"]["note"]})
            self.assertEqual(side["license"]["name"], fs.LICENSES["crossref"]["name"])
            for call in f.calls:
                self.assertNotIn("mailto", call[1])

    def test_openalex_redaction_and_label(self):
        f = self.fetcher("openalex")
        with support.temp_datasets_root() as root:
            code, out, err = run(self.argv(root, "openalex"), f)
            self.assertEqual(code, 0, err)
            for line in (root / "samples/openalex/w.real.jsonl").read_text().splitlines():
                self.assertNotIn("abstract_inverted_index", json.loads(line))
            side = json.loads((root / "samples/openalex/w.real.jsonl.provenance.json").read_text())
            self.assertEqual(side["snapshot"]["label"], "api-2026-01-01")

    def test_api_idempotent(self):
        f = self.fetcher()
        with support.temp_datasets_root() as root:
            run(self.argv(root), f)
            first = (root / "samples/crossref/w.real.jsonl").read_bytes()
            n = len(f.calls)
            code, out, err = run(self.argv(root), f)
            self.assertIn("up to date", out)
            self.assertEqual(len(f.calls), n)
            run(self.argv(root, "crossref", "--force"), f)
            self.assertEqual((root / "samples/crossref/w.real.jsonl").read_bytes(), first)

    def test_record_limit(self):
        with support.temp_datasets_root() as root:
            code, out, err = run(self.argv(root, "crossref", "--max-records", "1"), self.fetcher())
        self.assertEqual(code, 1)
        self.assertIn("--max-records is 1", err)

    def test_hard_record_limit(self):
        with support.temp_datasets_root() as root:
            code, out, err = run(self.argv(root, "crossref", "--max-records", "26"), self.fetcher())
        self.assertEqual(code, 1)
        self.assertIn("must be in 1..25", err)

    def test_oversized_response_is_refused(self):
        big = crossref_body(self.DOIS[0], extra={"padding": "x" * 5000})
        f = self.fetcher(extra_routes={fs.CROSSREF_WORK_URL + self.DOIS[0]: (200, big)})
        with support.temp_datasets_root() as root:
            code, out, err = run(self.argv(root, "crossref", "--max-record-bytes", "4096"), f)
            self.assertEqual(code, 1)
            self.assertIn("exceeds the 4096-byte limit", err)
            self.assertFalse((root / "samples/crossref/w.real.jsonl").exists())

    def test_sample_file_limit(self):
        big = crossref_body(self.DOIS[0], extra={"padding": "x" * (dslib.SAMPLE_FILE_MAX_BYTES + 10)})
        f = self.fetcher(extra_routes={fs.CROSSREF_WORK_URL + self.DOIS[0]: (200, big)})
        with support.temp_datasets_root() as root:
            code, out, err = run(self.argv(root, "crossref", "--max-record-bytes", str(1024 * 1024)), f)
            self.assertEqual(code, 1)
            self.assertIn("per-file limit", err)

    def test_missing_record_reported_not_skipped(self):
        f = support.StubFetcher({fs.CROSSREF_WORK_URL + self.DOIS[0]: (200, crossref_body(self.DOIS[0]))})
        with support.temp_datasets_root() as root:
            code, out, err = run(self.argv(root), f)
            self.assertEqual(code, 1)
            self.assertIn("MISSING crossref: 10.5555/stub-0001", err)
            side = json.loads((root / "samples/crossref/w.real.jsonl.provenance.json").read_text())
            self.assertEqual([m["doi"] for m in side["missing"]], ["10.5555/stub-0001"])
            code, out, err = run(self.argv(root, "crossref", "--allow-missing", "--force"), f)
            self.assertEqual(code, 0)
            self.assertIn("MISSING", err)

    def test_invalid_json_response_reported(self):
        f = self.fetcher(extra_routes={fs.CROSSREF_WORK_URL + self.DOIS[1]: (200, b"{not json")})
        with support.temp_datasets_root() as root:
            code, out, err = run(self.argv(root), f)
        self.assertEqual(code, 1)
        self.assertIn("MALFORMED crossref: 10.5555/stub-0001", err)

    def test_mismatched_record_reported(self):
        f = self.fetcher(extra_routes={fs.CROSSREF_WORK_URL + self.DOIS[1]: (200, crossref_body("10.5555/other"))})
        with support.temp_datasets_root() as root:
            code, out, err = run(self.argv(root), f)
        self.assertEqual(code, 1)
        self.assertIn("MISMATCH", err)

    def test_malformed_record_content_reported(self):
        body = crossref_body(self.DOIS[1], extra={"author": [{"family": "F", "ORCID": "https://orcid.org/0000-0000-0001-0011"}]})
        f = self.fetcher(extra_routes={fs.CROSSREF_WORK_URL + self.DOIS[1]: (200, body)})
        with support.temp_datasets_root() as root:
            code, out, err = run(self.argv(root), f)
        self.assertEqual(code, 1)
        self.assertIn("invalid author[0].ORCID", err)

    def test_malformed_doi_input_rejected_before_network(self):
        f = self.fetcher()
        with support.temp_datasets_root() as root:
            for bad in ("doi:10.5555/x", "10.123/x", "10.1000./x"):
                code, out, err = run(["crossref", "--doi", bad, "--out", str(root / "samples/crossref/w.real.jsonl")], f)
                self.assertEqual(code, 1, bad)
                self.assertIn("malformed DOI input", err)
        self.assertEqual(f.calls, [])

    def test_upper_case_doi_sidecar_record_ids_validate(self):
        """DS3, R13b M3: the sidecar keeps the raw upper-case DOI, the parser returns the normal
        form, and the validator compares both in normal form."""
        doi = "10.5555/SCHOLARCHAIN-STUB-UPPER"
        f = support.StubFetcher({fs.CROSSREF_WORK_URL + doi: (200, crossref_body(doi))})
        with support.temp_datasets_root() as root:
            code, out, err = run(["crossref", "--doi", doi, "--out", str(root / "samples/crossref/w.real.jsonl"), "--retrieval-date", "2026-01-01"], f)
            self.assertEqual(code, 0, err)
            side = json.loads((root / "samples/crossref/w.real.jsonl.provenance.json").read_text())
            self.assertEqual(side["record_ids"], [doi], "the sidecar lists the raw value as deposited")
            parsed = parsers.parse_crossref_bytes((root / "samples/crossref/w.real.jsonl").read_bytes())
            self.assertEqual([parsers.source_record_id("crossref", r) for r in parsed.records], [doi.lower()])
            self.assertTrue(vm.sidecar_record_ids_agree("crossref", side["record_ids"], parsed.records))
            self.assertFalse(vm.sidecar_record_ids_agree("crossref", ["10.5555/scholarchain-stub-other"], parsed.records))
            self.assertFalse(vm.sidecar_record_ids_agree("crossref", [doi, doi], parsed.records))
            self.assertFalse(vm.sidecar_record_ids_agree("crossref", [], parsed.records))

    def test_sidecar_record_id_normal_form_per_source(self):
        self.assertEqual(vm.normalized_sidecar_record_id("crossref", "DOI:10.5555/X"), "10.5555/x")
        self.assertEqual(vm.normalized_sidecar_record_id("crossref", "not a doi"), "not a doi")
        self.assertEqual(vm.normalized_sidecar_record_id("orcid", "0000-0000-0001-119x"), "0000-0000-0001-119X")
        self.assertEqual(vm.normalized_sidecar_record_id("dblp", "journals/X/Y"), "journals/X/Y", "dblp keys keep their case")
        self.assertEqual(vm.normalized_sidecar_record_id("openalex", "https://openalex.org/W1"), "https://openalex.org/W1")

    def test_sub_registrant_doi_accepted(self):
        """L1: core accepts 10.1000.10/x (CONTRACTS.md section 2); so must the input check."""
        doi = "10.1000.10/stub-sub"
        f = support.StubFetcher({fs.CROSSREF_WORK_URL + doi: (200, crossref_body(doi))})
        with support.temp_datasets_root() as root:
            code, out, err = run(["crossref", "--doi", doi, "--out", str(root / "samples/crossref/w.real.jsonl"), "--retrieval-date", "2026-01-01"], f)
            self.assertEqual(code, 0, err)
            self.assertEqual(json.loads((root / "samples/crossref/w.real.jsonl").read_text())["DOI"], doi)

    def test_dois_from_malformed_dblp_sample_rejected(self):
        f = self.fetcher()
        with support.temp_datasets_root() as root:
            code, out, err = run(
                [
                    "crossref",
                    "--dois-from-dblp",
                    str(support.DATASETS_DIR / "samples/dblp/malformed/dblp.synthetic.malformed.xml"),
                    "--out",
                    str(root / "samples/crossref/w.real.jsonl"),
                ],
                f,
            )
        self.assertEqual(code, 1)
        self.assertIn("malformed records", err)
        self.assertIn("missing required attribute key", err)
        self.assertEqual(f.calls, [])

    def test_dois_from_real_dblp_sample(self):
        dois = fs._dois_from_dblp(str(support.DATASETS_DIR / "samples/dblp/dblp-head-multi-author-doi.real.xml"), 5)
        self.assertEqual(len(dois), 5)
        crossref = {json.loads(line)["DOI"] for line in (support.DATASETS_DIR / "samples/crossref/crossref-works.real.jsonl").read_text().splitlines()}
        self.assertEqual(set(dois), crossref)

    def test_exactly_one_doi_source(self):
        with support.temp_datasets_root() as root:
            code, out, err = run(["crossref", "--out", str(root / "samples/crossref/w.real.jsonl")], self.fetcher())
        self.assertEqual(code, 1)
        self.assertIn("exactly one of --doi", err)


URL = DUMP
BIG = 1116572505
# R-P11-1C MINOR-2: the committed manifest lists a publisher MD5 for dblp, so every dblp full
# retrieval passes --expected-md5. Tests that end before the checksum step use this
# well-formed placeholder; tests that complete a download pass the MD5 of the served body.
PLACEHOLDER_MD5 = "0" * 32


def md5_args(md5):
    return [] if md5 is None else ["--expected-md5", md5]


class ApprovalRecordTest(unittest.TestCase):
    """F1 (human decision D2): the approval is a dedicated file docs/agent-runs/approvals/p9-*.md,
    committed by the approver, whose whole content is exactly the p9-approval: v2 format. Every
    Phase 3 protection is kept (tracked, unmodified, read from HEAD, exact URL, max-bytes, a real
    date that is not in the future, hardened git). Each test uses a throwaway git repository."""

    REL = support.APPROVAL_REL

    def check(self, repo, rel=REL, url=URL, size=BIG):
        return dslib.check_approval(rel, url, size, repo_root=repo)

    def assertRefused(self, repo, needle, rel=REL, url=URL, size=BIG):
        with self.assertRaises(dslib.DatasetError) as cm:
            self.check(repo, rel, url, size)
        self.assertIn(needle, str(cm.exception))

    def refused_content(self, text, needle):
        with support.temp_git_repo() as repo:
            support.commit_bytes(repo, self.REL, text if isinstance(text, bytes) else text.encode("utf-8"))
            self.assertRefused(repo, needle)

    # -- the valid record ---------------------------------------------------------------------

    def test_valid_record_is_accepted(self):
        with support.temp_git_repo() as repo:
            support.commit_file(repo, self.REL, support.approval_text(URL))
            appr = self.check(repo)
        self.assertEqual((appr.url, appr.max_bytes, appr.approved_by, appr.approved_on), (URL, 2_000_000_000, "Test Human", "2026-01-02"))
        self.assertEqual(appr.path.name, "p9-test-dump.md")

    def test_exact_text_of_the_format(self):
        self.assertEqual(
            support.approval_text(URL),
            f"p9-approval: v2\nurl: {URL}\nmax-bytes: 2000000000\napproved-by: Test Human\napproved-on: 2026-01-02\n",
        )
        self.assertEqual(dslib.parse_approval_text(support.approval_text(URL), "x")["url"], URL)

    # -- records quoted elsewhere never count -------------------------------------------------

    def test_record_quoted_in_another_file_is_refused(self):
        text = support.approval_text(URL)
        for rel in (
            "docs/agent-runs/phase-99/approval.md",  # the Phase 3 location
            "docs/agent-runs/approvals/notes.md",  # not p9-*.md
            "docs/agent-runs/approvals/P9-upper.md",  # not a lower-case slug
            "docs/agent-runs/approvals/p9-.md",
            "docs/agent-runs/approvals/sub/p9-nested.md",  # not directly in approvals/
            "docs/agent-runs/approvals/p9-x.md.txt",
            "datasets/p9-x.md",
        ):
            with support.temp_git_repo() as repo:
                support.commit_file(repo, rel, text)
                self.assertRefused(repo, "must be a file p9-<slug>.md directly inside", rel=rel)

    def test_record_embedded_in_an_approval_file_is_refused(self):
        quoted = support.approval_text(URL, fenced=True)  # the Phase 3 fenced form, inside p9-*.md
        self.refused_content(quoted, "lines, not 5")
        self.refused_content("Quoted from the work order:\n" + support.approval_text(URL), "lines, not 5")

    # -- extra content and exact layout --------------------------------------------------------

    def test_extra_content_is_refused(self):
        good = support.approval_text(URL)
        cases = [
            ("# P9 approval\n" + good, "lines, not 5"),
            (good + "note: approved in the meeting\n", "lines, not 5"),
            (good + "\n", "exactly one line feed"),
            (good.rstrip("\n"), "exactly one line feed"),
            (good + f"url: {URL}\n", "lines, not 5"),  # a duplicate field is extra content
            (good.replace("approved-by: Test Human", "approved-by: Test Human "), "without surrounding whitespace"),
            (good.replace("url: ", "url:  "), "without surrounding whitespace"),
            (good.replace("\n", "\r\n"), "carriage return"),
            (b"\xef\xbb\xbf" + good.encode(), "byte order mark"),
            (good.encode("utf-16"), "not UTF-8"),
            (b"p9-approval: v2\nurl: " + URL.encode() + b"\nmax-bytes: 1\napproved-by: \xff\napproved-on: 2026-01-02\n", "not UTF-8"),
            (good.replace("approved-by: Test Human", "approved-by: Test\tHuman"), "printable"),
            ("<!-- comment -->\n" + good, "lines, not 5"),
        ]
        for text, needle in cases:
            with self.subTest(text=text[:40]):
                self.refused_content(text, needle)

    def test_reordered_fields_are_refused(self):
        lines = support.approval_lines(URL)
        orders = [(1, 0, 2, 3, 4), (0, 1, 2, 4, 3), (4, 3, 2, 1, 0), (0, 2, 1, 3, 4)]
        for order in orders:
            with self.subTest(order=order):
                self.refused_content("\n".join(lines[i] for i in order) + "\n", "fixed field order")

    # -- every previous negative case ----------------------------------------------------------

    def test_old_v1_and_substring_forms_are_refused(self):
        token = "APPROVED"
        forms = [
            (f"Human approval: {token} full retrieval of {URL} on 2026-01-01\n", "lines, not 5"),
            (f"NOT {token}: {URL}.md5\n", "lines, not 5"),
            (f"NOT p9-approval: v1\nNOT url: {URL}\nNOT max-bytes: 1\nNOT approved-by: x\nNOT approved-on: 2026-01-01\n", "line 1 must start with 'p9-approval: '"),
            ("- " + support.approval_text(URL).rstrip("\n").replace("\n", "\n- ") + "\n", "line 1 must start with 'p9-approval: '"),
            (support.approval_text(URL, version="v1"), "expected 'v2'"),
            (support.approval_text(URL, version="v1", fenced=True), "lines, not 5"),
        ]
        for text, needle in forms:
            with self.subTest(text=text[:40]):
                self.refused_content(text, needle)

    def test_url_must_match_exactly_not_as_substring_or_prefix(self):
        for approved, requested in ((URL + ".md5", URL), (URL, URL + ".md5"), (URL + "?x=1", URL), ("https://dblp.org/xml/", URL)):
            with support.temp_git_repo() as repo:
                support.commit_file(repo, self.REL, support.approval_text(approved))
                self.assertRefused(repo, "not exactly the request URL", url=requested)

    def test_unusable_urls_are_refused(self):
        for bad in ("http://dblp.org/xml/dblp.xml.gz", "https://dblp.org/x y.gz", "https://u:p@dblp.org/x.gz", "https://dblp.org/x.gz?mailto=a"):
            with self.subTest(url=bad):
                self.refused_content(support.approval_text(bad), "approval record")

    def test_untracked_file_is_refused(self):
        with support.temp_git_repo() as repo:
            p = repo / self.REL
            p.parent.mkdir(parents=True)
            p.write_text(support.approval_text(URL), encoding="utf-8")
            self.assertRefused(repo, "is not tracked by git")

    def test_staged_but_uncommitted_file_is_refused(self):
        with support.temp_git_repo() as repo:
            p = repo / self.REL
            p.parent.mkdir(parents=True)
            p.write_text(support.approval_text(URL), encoding="utf-8")
            support.git(repo, "add", "--", self.REL)
            self.assertRefused(repo, "differs from HEAD")

    def test_modified_tracked_file_is_refused(self):
        with support.temp_git_repo() as repo:
            p = support.commit_file(repo, self.REL, support.approval_text("https://example.org/other.gz"))
            p.write_text(support.approval_text(URL), encoding="utf-8")  # an agent edits it to approve URL
            self.assertRefused(repo, "differs from HEAD")

    def test_size_above_max_bytes_is_refused(self):
        with support.temp_git_repo() as repo:
            support.commit_file(repo, self.REL, support.approval_text(URL, max_bytes=BIG - 1))
            self.assertRefused(repo, "above the approved max-bytes")
            self.assertEqual(self.check(repo, size=BIG - 1).max_bytes, BIG - 1)  # equal is allowed

    def test_each_missing_field_is_refused(self):
        for field in dslib.APPROVAL_FIELDS:
            with self.subTest(field=field):
                self.refused_content(support.approval_text(URL, drop=field), "lines, not 5")

    def test_bad_field_values_are_refused(self):
        cases = [
            (support.approval_text(URL, version="v3"), "expected 'v2'"),
            (support.approval_text(URL).replace("max-bytes: 2000000000", "max-bytes: 2 GB"), "expected a positive integer"),
            (support.approval_text(URL).replace("max-bytes: 2000000000", "max-bytes: 0"), "expected a positive integer"),
            (support.approval_text(URL).replace("max-bytes: 2000000000", "max-bytes: 02000"), "expected a positive integer"),
            (support.approval_text(URL, on="2026-13-01"), "approved-on"),
            (support.approval_text(URL, on="2026-1-02"), "approved-on"),
            (support.approval_text(URL, on="2999-01-01"), "dated in the future"),
            (support.approval_text(URL, by="x" * 101), "longer than 100"),
        ]
        for text, needle in cases:
            with self.subTest(needle=needle):
                self.refused_content(text, needle)

    def test_missing_approval_and_missing_file(self):
        with support.temp_git_repo() as repo:
            with self.assertRaises(dslib.DatasetError) as cm:
                dslib.check_approval(None, URL, BIG, repo_root=repo)
            self.assertIn("p9-approval: v2", str(cm.exception))
            self.assertIn("docs/agent-runs/approvals/p9-<slug>.md", str(cm.exception))
            self.assertRefused(repo, "approval record not found")

    def test_cli_has_no_approvals_root_option(self):
        code, err = usage_error(["full", "--source", "dblp", "--url", URL, "--out", "x", "--approvals-root", "/tmp"])
        self.assertEqual(code, 2)
        self.assertIn("unrecognized arguments: --approvals-root", err)
        full = fs.build_parser()._subparsers._group_actions[0].choices["full"]
        self.assertFalse([a for a in full._actions if "root" in " ".join(a.option_strings)])

    def test_default_root_is_this_repositorys_approvals_directory(self):
        self.assertEqual(dslib.APPROVALS_ROOT, dslib.REPO_ROOT / "docs" / "agent-runs" / "approvals")
        with tempfile.TemporaryDirectory() as tmp:
            other = Path(tmp) / "p9-a.md"
            other.write_text(support.approval_text(URL), encoding="utf-8")
            with self.assertRaises(dslib.DatasetError) as cm:
                dslib.check_approval(str(other), URL, BIG)
        self.assertIn("must be a file p9-<slug>.md directly inside", str(cm.exception))

    # -- new F1 rules: approver versus committer, immutability, single use, file type ----------

    def test_approver_must_be_the_author_of_the_adding_commit(self):
        with support.temp_git_repo() as repo:
            support.commit_file(repo, self.REL, support.approval_text(URL, by="Test Human"), author="An Agent")
            self.assertRefused(repo, "has git author 'An Agent'")
        with support.temp_git_repo() as repo:
            support.commit_file(repo, self.REL, support.approval_text(URL, by="Somebody Else"))
            self.assertRefused(repo, "the approver must commit the approval")

    def test_record_changed_after_it_was_added_is_refused(self):
        with support.temp_git_repo() as repo:
            support.commit_file(repo, self.REL, support.approval_text(URL, max_bytes=10))
            support.commit_file(repo, self.REL, support.approval_text(URL))  # raised in a second commit
            self.assertRefused(repo, "was changed after it was added (2 commits")

    def test_single_use_one_url_one_record(self):
        with support.temp_git_repo() as repo:
            support.commit_file(repo, self.REL, support.approval_text(URL))
            support.commit_file(repo, "docs/agent-runs/approvals/p9-second.md", support.approval_text(URL, max_bytes=5))
            self.assertRefused(repo, "authorised by more than one approval record")
            self.assertRefused(repo, "authorised by more than one approval record", rel="docs/agent-runs/approvals/p9-second.md")
        with support.temp_git_repo() as repo:  # another URL, or a malformed sibling, does not interfere
            support.commit_file(repo, self.REL, support.approval_text(URL))
            support.commit_file(repo, "docs/agent-runs/approvals/p9-other.md", support.approval_text("https://example.org/other.gz"))
            support.commit_file(repo, "docs/agent-runs/approvals/p9-broken.md", "# not an approval\n" + support.approval_text(URL))
            self.assertEqual(self.check(repo).url, URL)
            self.assertEqual(self.check(repo).url, URL)  # presenting the same record again (resume) is allowed

    def test_symbolic_link_and_executable_file_are_refused(self):
        with support.temp_git_repo() as repo:
            support.commit_file(repo, "docs/agent-runs/phase-99/real.md", support.approval_text(URL))
            link = repo / "docs/agent-runs/approvals/p9-link.md"
            link.parent.mkdir(parents=True)
            link.symlink_to("../phase-99/real.md")
            support.git(repo, "add", "--", "docs/agent-runs/approvals/p9-link.md")
            support.git(repo, "commit", "-q", "-m", "link")
            self.assertRefused(repo, "must not be a symbolic link", rel="docs/agent-runs/approvals/p9-link.md")
        with support.temp_git_repo() as repo:
            p = repo / self.REL
            p.parent.mkdir(parents=True)
            p.write_text(support.approval_text(URL), encoding="utf-8")
            p.chmod(0o755)
            support.git(repo, "add", "--", self.REL)
            support.git(repo, "commit", "-q", "-m", "exec")
            self.assertRefused(repo, "regular, non-executable file")

    def test_symlinked_approvals_directory_is_refused(self):
        with support.temp_git_repo() as repo:
            support.commit_file(repo, "docs/agent-runs/phase-99/p9-test-dump.md", support.approval_text(URL))
            (repo / "docs/agent-runs/approvals").symlink_to("phase-99")
            self.assertRefused(repo, "the approvals directory must be docs/agent-runs/approvals")


class FullRetrievalTest(unittest.TestCase):
    REL = support.APPROVAL_REL

    def argv(self, repo, *extra, out="datasets/raw/dblp/dblp.xml.gz", md5=PLACEHOLDER_MD5):
        return [
            "full",
            "--source",
            "dblp",
            "--url",
            URL,
            "--out",
            str(repo / out),
            *extra,
            *md5_args(md5),
        ]

    def run_full(self, repo, fetcher, *extra, **kw):
        return run(self.argv(repo, *extra, **kw), fetcher, repo_root=repo)

    def test_refused_without_explicit_flag(self):
        f = support.StubFetcher({URL: (200, b"x")})
        with support.temp_git_repo() as repo:
            code, out, err = self.run_full(repo, f)
        self.assertEqual(code, 1)
        self.assertIn("pass --full-retrieval explicitly", err)
        self.assertEqual(f.calls, [])

    def test_destination_not_git_ignored_fails_closed_before_network(self):
        """M5: without an ignore rule for the destination, full mode refuses to write."""
        f = support.StubFetcher({URL: (200, b"x")})
        with support.temp_git_repo(ignore_rule=None) as repo:
            code, out, err = self.run_full(repo, f, "--full-retrieval")
            self.assertFalse((repo / "datasets/raw").exists())
        self.assertEqual(code, 1)
        self.assertIn("is not git-ignored", err)
        self.assertIn("open human decision", err)
        self.assertEqual(f.calls, [])

    def test_partly_ignored_destination_is_refused(self):
        f = support.StubFetcher({URL: (200, b"x")})
        with support.temp_git_repo(ignore_rule="*.part\n") as repo:
            code, out, err = self.run_full(repo, f, "--full-retrieval")
        self.assertEqual(code, 1)
        self.assertIn("is not git-ignored", err)
        self.assertEqual(f.calls, [])

    def test_this_repository_fails_closed_today(self):
        """No datasets/ path is ignored in this repository, so full mode refuses (no network)."""
        f = support.StubFetcher({URL: (200, b"x")})
        out_path = support.DATASETS_DIR / "raw" / "dblp" / "dblp.xml.gz"
        argv = ["full", "--source", "dblp", "--url", URL, "--out", str(out_path), "--full-retrieval"]
        code, out, err = run(argv, f)
        self.assertEqual(code, 1)
        # Refused by the first gate that applies: the manifest is not committed yet (NEW-L9), or,
        # once it is, no datasets/ path is git-ignored (M5).
        self.assertRegex(err, r"manifest datasets/dataset-manifest.yaml (is not tracked by git|differs from HEAD)|is not git-ignored")
        self.assertEqual(f.calls, [])
        self.assertFalse(out_path.exists())

    def test_refused_above_cap_without_approval(self):
        f = support.StubFetcher({URL: (200, b"x")}, head_lengths={URL: BIG})
        with support.temp_git_repo() as repo:
            code, out, err = self.run_full(repo, f, "--full-retrieval")
        self.assertEqual(code, 1)
        self.assertIn("above the 100000000-byte cap", err)
        self.assertEqual([c[0] for c in f.calls], ["HEAD"], "no GET may follow a refused size check")

    def test_refused_unknown_size_without_approval(self):
        f = support.StubFetcher({URL: (200, b"x")}, head_lengths={URL: -1})
        with support.temp_git_repo() as repo:
            code, out, err = self.run_full(repo, f, "--full-retrieval")
        self.assertEqual(code, 1)
        self.assertIn("of unknown size", err)
        self.assertIn("needs a recorded human approval", err)

    def test_refused_with_uncommitted_approval(self):
        f = support.StubFetcher({URL: (200, b"x")}, head_lengths={URL: BIG})
        with support.temp_git_repo() as repo:
            p = repo / self.REL
            p.parent.mkdir(parents=True)
            p.write_text(support.approval_text(URL), encoding="utf-8")
            code, out, err = self.run_full(repo, f, "--full-retrieval", "--approval", self.REL)
        self.assertEqual(code, 1)
        self.assertIn("is not tracked by git", err)
        self.assertEqual([c[0] for c in f.calls], ["HEAD"])

    def test_refused_url_not_in_manifest(self):
        f = support.StubFetcher({})
        with support.temp_git_repo() as repo:
            argv = self.argv(repo, "--full-retrieval")
            argv[argv.index(URL)] = "https://example.org/big.gz"
            code, out, err = run(argv, f, repo_root=repo)
        self.assertEqual(code, 1)
        self.assertIn("not listed in the committed manifest", err)

    def test_refused_under_samples(self):
        f = support.StubFetcher({URL: (200, b"x")})
        with support.temp_git_repo() as repo:
            code, out, err = self.run_full(repo, f, "--full-retrieval", out="datasets/samples/dblp/full.xml.gz")
        self.assertEqual(code, 1)
        self.assertIn("must not be written under datasets/samples/", err)

    def test_committed_approval_passes_the_size_gate(self):
        # HEAD reports the real dump size; the stub serves a short body, so the script gets past
        # the approval gate, streams, and then reports the incomplete download (no silent success).
        f = support.StubFetcher({URL: (200, b"short")}, head_lengths={URL: BIG})
        with support.temp_git_repo() as repo:
            support.commit_file(repo, self.REL, support.approval_text(URL))
            code, out, err = self.run_full(repo, f, "--full-retrieval", "--approval", self.REL)
        self.assertEqual(code, 1)
        self.assertIn("proceeding under committed approval p9-test-dump.md", out)
        self.assertIn("incomplete download", err)

    def test_unknown_size_streams_at_most_max_bytes(self):
        body = b"z" * 5000
        f = support.StubFetcher({URL: (200, body)}, head_lengths={URL: -1})
        with support.temp_git_repo() as repo:
            support.commit_file(repo, self.REL, support.approval_text(URL, max_bytes=4000))
            code, out, err = self.run_full(repo, f, "--full-retrieval", "--approval", self.REL)
        self.assertEqual(code, 1)
        self.assertIn("exceeded the approved 4000 bytes", err)
        self.assertEqual([c for c in f.calls if c[0] == "STREAM"][0][3], 4000)

    def test_retrieval_within_cap_checksums_and_reruns_offline(self):
        body = b"0123456789" * 1000
        f = support.StubFetcher({URL: (200, body)})
        with support.temp_git_repo() as repo:
            code, out, err = self.run_full(repo, f, "--full-retrieval", md5=hashlib.md5(body).hexdigest())
            self.assertEqual(code, 0, err)
            out_file = repo / "datasets/raw/dblp/dblp.xml.gz"
            self.assertEqual(out_file.read_bytes(), body)
            self.assertEqual((repo / "datasets/raw/dblp/dblp.xml.gz.sha256").read_text(), f"{hashlib.sha256(body).hexdigest()}  dblp.xml.gz\n")
            self.assertFalse((repo / "datasets/raw/dblp/dblp.xml.gz.part.validator.json").exists())
            n = len(f.calls)
            code, out, err = self.run_full(repo, f, "--full-retrieval", md5=hashlib.md5(body).hexdigest())
            self.assertEqual(code, 0)
            self.assertIn("up to date", out)
            self.assertEqual([c[0] for c in f.calls[n:]], ["HEAD"])

    def test_md5_mismatch_keeps_part(self):
        body = b"abc" * 100
        f = support.StubFetcher({URL: (200, body)})
        with support.temp_git_repo() as repo:
            code, out, err = self.run_full(repo, f, "--full-retrieval", md5="0" * 32)
            self.assertEqual(code, 1)
            self.assertIn("MD5 mismatch", err)
            self.assertTrue((repo / "datasets/raw/dblp/dblp.xml.gz.part").exists())
            self.assertFalse((repo / "datasets/raw/dblp/dblp.xml.gz").exists())

    def test_size_policy_within_cap(self):
        decision, appr = dslib.check_size_policy(URL, 1000, None)
        self.assertIn("within", decision)
        self.assertIsNone(appr)
        with self.assertRaises(dslib.DatasetError):
            dslib.check_size_policy(URL, dslib.RETRIEVAL_CAP_BYTES + 1, None)


class ResumeValidatorTest(unittest.TestCase):
    """M6: a resume is safe only under the validator of the first response (If-Range)."""

    OLD = b"A" * 10000
    NEW = b"B" * 10000

    def interrupted(self, repo, validator='"v1"', with_record=True, content_length=10000):
        part = repo / "datasets/raw/dblp/dblp.xml.gz.part"
        part.parent.mkdir(parents=True, exist_ok=True)
        part.write_bytes(self.OLD[:4000])
        if with_record:
            rec = {"url": URL, "validator": validator, "etag": validator, "last_modified": None, "content_length": content_length}
            (repo / "datasets/raw/dblp/dblp.xml.gz.part.validator.json").write_text(json.dumps(rec), encoding="utf-8")
        return part

    def go(self, repo, f, md5=PLACEHOLDER_MD5):
        argv = ["full", "--source", "dblp", "--url", URL, "--out", str(repo / "datasets/raw/dblp/dblp.xml.gz"), "--full-retrieval", *md5_args(md5)]
        return run(argv, f, repo_root=repo)

    def streams(self, f):
        return [c for c in f.calls if c[0] == "STREAM"]

    def test_unchanged_remote_resumes_with_if_range(self):
        f = support.StubFetcher({URL: (200, self.OLD)}, etags={URL: '"v1"'})
        with support.temp_git_repo() as repo:
            self.interrupted(repo)
            code, out, err = self.go(repo, f, md5=hashlib.md5(self.OLD).hexdigest())
            self.assertEqual(code, 0, err)
            self.assertIn('resuming', out)
            self.assertEqual(self.streams(f), [("STREAM", URL, 4000, 6000, '"v1"', None)])
            self.assertEqual((repo / "datasets/raw/dblp/dblp.xml.gz").read_bytes(), self.OLD)

    def test_changed_remote_restarts_from_zero(self):
        """The stub's remote changed (new ETag and content): no splice of old and new bytes."""
        f = support.StubFetcher({URL: (200, self.NEW)}, etags={URL: '"v2"'})
        with support.temp_git_repo() as repo:
            self.interrupted(repo, validator='"v1"')
            code, out, err = self.go(repo, f, md5=hashlib.md5(self.NEW).hexdigest())
            self.assertEqual(code, 0, err)
            self.assertIn("the remote changed", out)
            self.assertEqual(self.streams(f), [("STREAM", URL, 0, 10000, None, '"v2"')])
            self.assertEqual((repo / "datasets/raw/dblp/dblp.xml.gz").read_bytes(), self.NEW)

    def test_change_between_head_and_get_is_caught_by_if_range(self):
        """The resume is rejected (If-Range), and the restart from 0 sends If-Match with the HEAD
        ETag, which the changed remote answers with 412: refused, not recorded under the old
        validator (NEW-L5)."""
        f = support.StubFetcher({URL: (200, self.NEW)}, etags={URL: '"v1"'}, stream_etags={URL: '"v2"'})
        with support.temp_git_repo() as repo:
            self.interrupted(repo, validator='"v1"')
            code, out, err = self.go(repo, f)
            self.assertEqual(code, 1)
            self.assertIn("If-Range answered 200", out)
            self.assertIn("412 Precondition Failed", err)
            self.assertEqual([(c[2], c[5]) for c in self.streams(f)], [(4000, None), (0, '"v1"')])
            self.assertFalse((repo / "datasets/raw/dblp/dblp.xml.gz").exists())
            self.assertFalse((repo / "datasets/raw/dblp/dblp.xml.gz.sha256").exists())

    def test_missing_validator_record_restarts_from_zero(self):
        f = support.StubFetcher({URL: (200, self.OLD)}, etags={URL: '"v1"'})
        with support.temp_git_repo() as repo:
            self.interrupted(repo, with_record=False)
            code, out, err = self.go(repo, f, md5=hashlib.md5(self.OLD).hexdigest())
            self.assertEqual(code, 0, err)
            self.assertIn("no stored validator", out)
            self.assertEqual([c[2] for c in self.streams(f)], [0])

    def test_remote_without_validator_restarts_from_zero(self):
        f = support.StubFetcher({URL: (200, self.OLD)}, etags={URL: None})
        with support.temp_git_repo() as repo:
            self.interrupted(repo, validator=None)
            code, out, err = self.go(repo, f, md5=hashlib.md5(self.OLD).hexdigest())
            self.assertEqual(code, 0, err)
            self.assertIn("restarting", out)
            self.assertEqual([c[2] for c in self.streams(f)], [0])

    def test_size_change_restarts_from_zero(self):
        f = support.StubFetcher({URL: (200, self.OLD)}, etags={URL: '"v1"'})
        with support.temp_git_repo() as repo:
            self.interrupted(repo, content_length=9999)
            code, out, err = self.go(repo, f, md5=hashlib.md5(self.OLD).hexdigest())
            self.assertEqual(code, 0, err)
            self.assertEqual([c[2] for c in self.streams(f)], [0])

    def test_first_download_stores_the_validator(self):
        f = support.StubFetcher({URL: (200, b"short")}, head_lengths={URL: 50}, etags={URL: '"v9"'})
        with support.temp_git_repo() as repo:
            code, out, err = self.go(repo, f)
            self.assertEqual(code, 1)  # incomplete: 5 of 50 bytes
            rec = json.loads((repo / "datasets/raw/dblp/dblp.xml.gz.part.validator.json").read_text())
        self.assertEqual((rec["url"], rec["validator"], rec["content_length"]), (URL, '"v9"', 50))

    def test_weak_etag_falls_back_to_last_modified(self):
        self.assertEqual(dslib.resume_validator('W/"x"', "Thu, 01 Jan 2026 00:00:00 GMT"), "Thu, 01 Jan 2026 00:00:00 GMT")
        self.assertEqual(dslib.resume_validator('"x"', "date"), '"x"')
        self.assertIsNone(dslib.resume_validator('W/"x"', None))


class PublisherMd5MandatoryTest(unittest.TestCase):
    """R-P11-1C MINOR-2: for a full retrieval of a source whose committed manifest lists a
    publisher MD5 (integrity.checksum "md5 <hex>"; dblp), --expected-md5 is mandatory. A missing
    or malformed value is refused before any network request, and a mismatching value fails
    before the file is renamed into place. Sources without a listed MD5 keep it optional."""

    OUT = "datasets/raw/dblp/dblp.xml.gz"
    BODY = b"publisher bytes " * 64
    OPENALEX_URL = "https://openalex.s3.amazonaws.com/data/jsonl/manifest.json"
    MANIFEST = "datasets/dataset-manifest.yaml"
    LISTED = 'value: "md5 d60b639854632d9839a840226b705e51"'

    def argv(self, repo, *extra, source="dblp", url=URL, out=OUT):
        return ["full", "--source", source, "--url", url, "--out", str(repo / out), "--full-retrieval", *extra]

    def nothing_written(self, repo, out=OUT):
        for suffix in ("", ".part", ".sha256", ".part.validator.json"):
            self.assertFalse((repo / (out + suffix)).exists(), out + suffix)

    def test_manifest_lists_the_dblp_publisher_md5(self):
        with support.temp_git_repo() as repo:
            self.assertEqual(fs._manifest_publisher_md5(repo, "dblp"), "d60b639854632d9839a840226b705e51")
            for source in ("crossref", "openalex", "orcid"):
                self.assertIsNone(fs._manifest_publisher_md5(repo, source), source)

    def test_missing_expected_md5_is_refused_before_any_request(self):
        f = support.StubFetcher({URL: (200, self.BODY)})
        with support.temp_git_repo() as repo:
            code, out, err = run(self.argv(repo), f, repo_root=repo)
            self.assertEqual(code, 1)
            self.assertIn("--expected-md5 is mandatory", err)
            self.assertIn("lists a publisher MD5", err)
            self.nothing_written(repo)
        self.assertEqual(f.calls, [], "no HEAD or GET may precede the refusal")

    def test_missing_expected_md5_is_refused_even_with_an_approval(self):
        f = support.StubFetcher({URL: (200, self.BODY)}, head_lengths={URL: BIG})
        with support.temp_git_repo() as repo:
            support.commit_file(repo, support.APPROVAL_REL, support.approval_text(URL))
            code, out, err = run(self.argv(repo, "--approval", support.APPROVAL_REL), f, repo_root=repo)
            self.assertEqual(code, 1)
            self.assertIn("--expected-md5 is mandatory", err)
            self.nothing_written(repo)
        self.assertEqual(f.calls, [])

    def test_malformed_expected_md5_is_refused_before_any_request(self):
        good = hashlib.md5(self.BODY).hexdigest()
        for bad in ("", good[:31], good + "0", "g" * 32, "md5 " + good, " " + good, good[:16] + "-" + good[17:]):
            with self.subTest(bad=bad):
                f = support.StubFetcher({URL: (200, self.BODY)})
                with support.temp_git_repo() as repo:
                    code, out, err = run(self.argv(repo, "--expected-md5", bad), f, repo_root=repo)
                    self.assertEqual(code, 1)
                    self.assertIn("--expected-md5 must be 32 hexadecimal digits", err)
                    self.nothing_written(repo)
                self.assertEqual(f.calls, [])

    def test_mismatch_fails_before_rename_and_records_no_checksum(self):
        f = support.StubFetcher({URL: (200, self.BODY)})
        wrong = hashlib.md5(self.BODY + b"x").hexdigest()
        with support.temp_git_repo() as repo:
            code, out, err = run(self.argv(repo, "--expected-md5", wrong), f, repo_root=repo)
            self.assertEqual(code, 1)
            self.assertIn("MD5 mismatch", err)
            self.assertIn(wrong, err)
            self.assertEqual((repo / (self.OUT + ".part")).read_bytes(), self.BODY, "file kept as .part")
            self.assertFalse((repo / self.OUT).exists(), "never renamed into place")
            self.assertFalse((repo / (self.OUT + ".sha256")).exists())
            self.assertNotIn("retrieved", out)

    def test_matching_md5_in_either_case_is_accepted(self):
        good = hashlib.md5(self.BODY).hexdigest()
        for given in (good, good.upper()):
            with self.subTest(given=given):
                f = support.StubFetcher({URL: (200, self.BODY)})
                with support.temp_git_repo() as repo:
                    code, out, err = run(self.argv(repo, "--expected-md5", given), f, repo_root=repo)
                    self.assertEqual(code, 0, err)
                    self.assertEqual((repo / self.OUT).read_bytes(), self.BODY)
                    self.assertIn(f"md5 {good}", out)

    def test_source_without_a_listed_md5_keeps_it_optional(self):
        out_rel = "datasets/raw/openalex/manifest.json"
        f = support.StubFetcher({self.OPENALEX_URL: (200, b"{}")})
        with support.temp_git_repo() as repo:
            code, out, err = run(self.argv(repo, source="openalex", url=self.OPENALEX_URL, out=out_rel), f, repo_root=repo)
            self.assertEqual(code, 0, err)
            self.assertEqual((repo / out_rel).read_bytes(), b"{}")

    def test_the_requirement_follows_the_committed_manifest(self):
        """Control: with the MD5 removed from the committed manifest (a human edit in practice),
        dblp no longer requires --expected-md5; an uncommitted removal is refused as before."""
        f = support.StubFetcher({URL: (200, self.BODY)})
        with support.temp_git_repo() as repo:
            m = repo / self.MANIFEST
            text = m.read_text(encoding="utf-8")
            self.assertEqual(text.count(self.LISTED), 1)
            m.write_text(text.replace(self.LISTED, "value: null"), encoding="utf-8")
            code, out, err = run(self.argv(repo), f, repo_root=repo)
            self.assertEqual(code, 1)
            self.assertIn("differs from HEAD", err)
            self.assertEqual(f.calls, [])
            support.git(repo, "add", "--", self.MANIFEST)
            support.git(repo, "commit", "-q", "-m", "no publisher md5")
            code, out, err = run(self.argv(repo), f, repo_root=repo)
            self.assertEqual(code, 0, err)
            self.assertEqual((repo / self.OUT).read_bytes(), self.BODY)

    def test_help_states_the_requirement(self):
        full = fs.build_parser()._subparsers._group_actions[0].choices["full"]
        action = [a for a in full._actions if "--expected-md5" in a.option_strings][0]
        self.assertIn("mandatory when the committed manifest lists a publisher MD5", action.help)


class FakeResp(io.BytesIO):
    def __init__(self, data=b"", status=200, headers=None):
        super().__init__(data)
        self.status = status
        self.headers = headers if headers is not None else {"Content-Type": "application/json"}

    def __enter__(self):
        return self

    def __exit__(self, *a):
        self.close()


class UrllibFetcherCapTest(unittest.TestCase):
    """The real fetcher's byte cap and resume headers, exercised with a patched opener (no network)."""

    def patched(self, **kw):
        return mock.patch.object(urllib.request.OpenerDirector, "open", **kw)

    def test_refuses_body_above_cap(self):
        with self.patched(return_value=FakeResp(b"x" * 101)):
            with self.assertRaises(dslib.DatasetError):
                dslib.UrllibFetcher().get("https://example.org/a", max_bytes=100)

    def test_prefix_mode_truncates_at_cap(self):
        with self.patched(return_value=FakeResp(b"x" * 500)):
            res = dslib.UrllibFetcher().get("https://example.org/a", max_bytes=100, allow_prefix=True)
        self.assertEqual(len(res.body), 100)
        self.assertTrue(res.truncated)

    def test_cap_above_p9_rejected(self):
        with self.assertRaises(dslib.DatasetError):
            dslib.UrllibFetcher().get("https://example.org/a", max_bytes=dslib.RETRIEVAL_CAP_BYTES + 1)

    def test_request_headers_carry_no_contact(self):
        captured = {}

        def fake(req, timeout):
            captured["headers"] = dict(req.header_items())
            return FakeResp(b"{}")

        with self.patched(side_effect=fake):
            dslib.UrllibFetcher().get("https://example.org/a", max_bytes=100)
        joined = " ".join(f"{k}: {v}" for k, v in captured["headers"].items())
        self.assertNotRegex(joined, r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")
        self.assertNotIn("Authorization", captured["headers"])

    def test_resume_sends_range_and_if_range(self):
        captured = {}

        def fake(req, timeout):
            captured.update({k.lower(): v for k, v in req.header_items()})
            return FakeResp(b"tail", 206, {"Content-Range": "bytes 10-13/14"})

        sink = []
        with self.patched(side_effect=fake):
            dslib.UrllibFetcher().stream("https://example.org/a", 10, sink.append, 100, if_range='"v1"')
        self.assertEqual(captured["range"], "bytes=10-")
        self.assertEqual(captured["if-range"], '"v1"')
        self.assertEqual(b"".join(sink), b"tail")

    def test_resume_answered_200_raises_resume_rejected_without_writing(self):
        sink = []
        with self.patched(return_value=FakeResp(b"whole new file", 200, {})):
            with self.assertRaises(dslib.ResumeRejected):
                dslib.UrllibFetcher().stream("https://example.org/a", 10, sink.append, 100, if_range='"v1"')
        self.assertEqual(sink, [])

    def test_resume_with_wrong_content_range_refused(self):
        with self.patched(return_value=FakeResp(b"x", 206, {"Content-Range": "bytes 0-0/14"})):
            with self.assertRaises(dslib.DatasetError):
                dslib.UrllibFetcher().stream("https://example.org/a", 10, [].append, 100, if_range='"v1"')

    def test_resume_without_validator_refused_before_request(self):
        with self.patched(side_effect=AssertionError("no request expected")):
            with self.assertRaises(dslib.DatasetError):
                dslib.UrllibFetcher().stream("https://example.org/a", 10, [].append, 100, if_range=None)


class RedirectTest(unittest.TestCase):
    """L5: every redirect target is re-checked (https, request host or an allowed host)."""

    def redirect(self, src, target):
        handler = dslib.SafeRedirectHandler()
        req = urllib.request.Request(src)
        return handler.redirect_request(req, None, 302, "Found", {}, target)

    def test_refuses_http_and_other_hosts_and_contact_parameters(self):
        for target in (
            "http://dblp.org/xml/dblp.xml.gz",
            "https://evil.example/dblp.xml.gz",
            "https://dblp.org.evil.example/x",
            "https://api.crossref.org/works/x?mailto=someone@example.org",
            "ftp://dblp.org/x",
        ):
            with self.assertRaises(dslib.DatasetError, msg=target):
                self.redirect("https://dblp.org/xml/dblp.xml.gz", target)

    def test_allows_same_host_relative_and_allowed_hosts(self):
        self.assertEqual(self.redirect("https://dblp.org/xml/a", "/xml/b").full_url, "https://dblp.org/xml/b")
        self.assertEqual(self.redirect("https://example.org/a", "https://example.org/b").full_url, "https://example.org/b")
        self.assertEqual(self.redirect("https://dblp.org/a", "https://api.openalex.org/works/x").full_url, "https://api.openalex.org/works/x")

    def test_fetcher_uses_the_safe_handler_and_a_redirect_cap(self):
        f = dslib.UrllibFetcher()
        self.assertTrue(any(isinstance(h, dslib.SafeRedirectHandler) for h in f.opener.handlers))
        self.assertFalse(any(type(h) is urllib.request.HTTPRedirectHandler for h in f.opener.handlers))
        self.assertLessEqual(dslib.SafeRedirectHandler.max_redirections, 5)


class UrlAndPathSafetyTest(unittest.TestCase):
    def test_rejects_non_https_and_contact_parameters(self):
        for url in (
            "http://api.crossref.org/works/10.1/x",
            "https://api.crossref.org/works?mailto=someone@example.org",
            "https://api.openalex.org/works?api_key=abc",
            "https://user:pw@example.org/",
            "https://example.org/?q=someone@example.org",
        ):
            with self.assertRaises(dslib.DatasetError, msg=url):
                dslib.check_request_url(url)
        self.assertEqual(dslib.check_request_url("https://api.crossref.org/works/10.1/x"), "https://api.crossref.org/works/10.1/x")

    def test_path_escape_rejected(self):
        with support.temp_datasets_root() as root:
            with self.assertRaises(dslib.DatasetError):
                dslib.ensure_under_datasets(root / ".." / "escape.txt")
            outside = Path(tempfile.mkdtemp())
            try:
                (root / "link").symlink_to(outside, target_is_directory=True)
                with self.assertRaises(dslib.DatasetError):
                    dslib.ensure_under_datasets(root / "link" / "x.txt")
            finally:
                outside.rmdir()
            self.assertEqual(dslib.ensure_under_datasets(root / "a" / "b.txt"), (root / "a" / "b.txt").resolve())

    def test_write_if_changed_is_idempotent(self):
        with support.temp_datasets_root() as root:
            p = root / "x" / "y.txt"
            self.assertTrue(dslib.write_if_changed(p, b"abc"))
            mtime = p.stat().st_mtime_ns
            self.assertFalse(dslib.write_if_changed(p, b"abc"))
            self.assertEqual(p.stat().st_mtime_ns, mtime)


class HelpTest(unittest.TestCase):
    def test_every_mode_has_help(self):
        for argv in (["--help"], ["dblp", "--help"], ["crossref", "--help"], ["openalex", "--help"], ["full", "--help"]):
            out = io.StringIO()
            with redirect_stdout(out), self.assertRaises(SystemExit) as cm:
                fs.main(argv, fetcher=support.StubFetcher({}))
            self.assertEqual(cm.exception.code, 0, argv)
            self.assertIn("usage:", out.getvalue())


if __name__ == "__main__":
    unittest.main()
