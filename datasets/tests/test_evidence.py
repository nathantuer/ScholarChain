"""Evidence builder (review 01 M7) and DOI syntax (review 01 L1) tests. Network-free."""

from __future__ import annotations

import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))

import support  # noqa: E402
import dslib  # noqa: E402
import make_evidence as me  # noqa: E402
import parsers  # noqa: E402

BODY = b"header\nThe metadata is released under the CC0 1.0 Public Domain Dedication license.\nfooter\n"


def record(**kw):
    args = dict(
        source_key="dblp",
        evidence_id="license-cc0",
        url="https://dblp.org/xml/README.txt",
        method="GET",
        http_status=200,
        received=BODY,
        excerpt_regex=r"The metadata.*?license\.",
        retrieved_on="2026-11-05",
        tool="curl test",
        supports="datasets.dblp.license",
    )
    args.update(kw)
    return me.build_record(**args)


class BuildRecordTest(unittest.TestCase):
    def test_record_holds_size_hash_and_verbatim_excerpt(self):
        rec = record()
        self.assertEqual(rec["body"], {"bytes": len(BODY), "sha256": dslib.sha256_bytes(BODY)})
        self.assertEqual(rec["excerpt"], "The metadata is released under the CC0 1.0 Public Domain Dedication license.")
        self.assertIn(rec["excerpt"], BODY.decode())
        self.assertEqual((rec["url"], rec["http_status"], rec["retrieved_on"]), ("https://dblp.org/xml/README.txt", 200, "2026-11-05"))

    def test_head_record_hashes_the_header_block(self):
        headers = b"HTTP/2 200 \r\ncontent-length: 1116572505\r\netag: \"x\"\r\n\r\n"
        rec = record(method="HEAD", received=headers, excerpt_regex=r"content-length: \d+")
        self.assertNotIn("body", rec)
        self.assertEqual(rec["headers"]["sha256"], dslib.sha256_bytes(headers))
        self.assertEqual(rec["excerpt"], "content-length: 1116572505")

    def test_refusals(self):
        cases = [
            (dict(excerpt_regex="not in the body"), "does not match"),
            (dict(received=b"x" * 400, excerpt_regex=r"x+"), "above the 300-character limit"),
            (dict(http_status=403), "not a success"),
            (dict(url="http://dblp.org/xml/README.txt"), "only https"),
            (dict(source_key="dblp2"), "unknown source key"),
            (dict(evidence_id="Bad_Id"), "lower-case slug"),
            (dict(method="POST"), "method must be"),
            (dict(retrieved_on="2026-11-31"), "not a calendar date"),
            (dict(received=b"\xff\xfe"), "body is not UTF-8"),
        ]
        for kw, needle in cases:
            with self.assertRaises(dslib.DatasetError, msg=kw) as cm:
                record(**kw)
            self.assertIn(needle, str(cm.exception), kw)

    def test_run_writes_canonical_json_and_is_idempotent(self):
        with support.temp_datasets_root() as root, tempfile.TemporaryDirectory() as cap:
            capture = Path(cap) / "c"
            capture.mkdir()
            (capture / "body").write_bytes(BODY)
            (capture / "meta").write_text(f"200 {len(BODY)}\n")
            spec = Path(cap) / "spec.json"
            spec.write_text(json.dumps([{"source_key": "dblp", "id": "license-cc0", "url": "https://dblp.org/xml/README.txt", "capture_dir": str(capture), "excerpt_regex": r"The metadata.*?license\.", "supports": "x"}]))
            out = io.StringIO()
            with redirect_stdout(out):
                self.assertEqual(me.run(spec, "2026-11-05", "curl test", root), 0)
            p = root / "evidence/dblp/license-cc0.json"
            first = p.read_bytes()
            self.assertEqual(json.loads(first)["id"], "license-cc0")
            with redirect_stdout(out):
                me.run(spec, "2026-11-05", "curl test", root)
            self.assertEqual(p.read_bytes(), first)
            self.assertIn("unchanged:", out.getvalue())
            (capture / "meta").write_text("200 1\n")  # curl's reported size disagrees with the body
            with self.assertRaises(dslib.DatasetError):
                me.run(spec, "2026-11-05", "curl test", root)

    def test_cli_help_and_error(self):
        out = io.StringIO()
        with redirect_stdout(out), self.assertRaises(SystemExit) as cm:
            me.main(["--help"])
        self.assertEqual(cm.exception.code, 0)
        err = io.StringIO()
        with redirect_stderr(err):
            self.assertEqual(me.main(["--spec", "/nonexistent/spec.json", "--retrieved-on", "2026-11-05", "--tool", "t"]), 1)
        self.assertIn("cannot read spec", err.getvalue())


class CommittedEvidenceTest(unittest.TestCase):
    def test_committed_records_are_small_and_complete(self):
        files = sorted((support.DATASETS_DIR / "evidence").rglob("*.json"))
        self.assertGreater(len(files), 0)
        for p in files:
            rec = json.loads(p.read_text(encoding="utf-8"))
            self.assertLessEqual(len(rec["excerpt"]), me.MAX_EXCERPT_CHARS, p)
            self.assertLess(p.stat().st_size, 4096, f"{p} looks like a page copy")
            self.assertEqual(rec["source_key"], p.parent.name)
            self.assertEqual(rec["id"], p.stem)
            self.assertTrue(200 <= rec["http_status"] < 300)
            self.assertIn("body" if rec["method"] == "GET" else "headers", rec)


class DoiSyntaxTest(unittest.TestCase):
    """L1: the dataset DOI check matches core (CONTRACTS.md section 2, Namespaces.scala)."""

    def test_accepts_core_forms(self):
        for doi in ("10.1000/x", "10.1000.10/x", "10.1000.10.2/abc(1)", "10.123456789/x", "10.1007/978-0-387-31439-6_283", "10.5555/ABC"):
            self.assertTrue(parsers.doi_syntax_ok(doi), doi)

    def test_rejects_non_core_forms(self):
        for doi in ("10.123/x", "10.1234567890/x", "10.1000./x", "10.1000.a/x", "10.1000/", "10.1000/a b", "10.1000/a\tb", "10.1000/a\x00", "10.1000/a\x85", "11.1000/x", "doi:10.1000/x", "https://doi.org/10.1000/x", "10.١٢٣٤/x", None):
            self.assertFalse(parsers.doi_syntax_ok(doi), repr(doi))

    def test_doi_url_in_dblp_ee_uses_the_same_rule(self):
        self.assertEqual(parsers.DOI_URL_RE.match("https://doi.org/10.1000.10/x").group(1), "10.1000.10/x")
        self.assertIsNone(parsers.DOI_URL_RE.match("https://doi.org/10.123/x"))

    def test_crossref_record_with_sub_registrant_doi_parses(self):
        r = parsers.parse_crossref_bytes(b'{"DOI": "10.1000.10/x", "author": []}\n')
        self.assertEqual(r.problems, [])
        self.assertEqual(r.records[0]["doi"], "10.1000.10/x")


if __name__ == "__main__":
    unittest.main()
