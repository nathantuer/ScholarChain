"""Sample tests: synthetic generator determinism, parsers on committed samples, cross-source
linkage, malformed fixtures reported record by record, ORCID check digits. Network-free."""

from __future__ import annotations

import io
import json
import sys
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))

import support  # noqa: E402
import dslib  # noqa: E402
import make_synthetic_samples as mss  # noqa: E402
import parsers  # noqa: E402

SAMPLES = support.DATASETS_DIR / "samples"


def tree_bytes(root: Path) -> dict:
    return {str(p.relative_to(root)): p.read_bytes() for p in sorted(root.rglob("*")) if p.is_file()}


class SyntheticGeneratorTest(unittest.TestCase):
    def run_gen(self, out_root: Path, *extra):
        out, err = io.StringIO(), io.StringIO()
        with support.forbid_network(), redirect_stdout(out), redirect_stderr(err):
            code = mss.main(["--out-root", str(out_root), *extra])
        return code, out.getvalue(), err.getvalue()

    def test_two_runs_byte_identical(self):
        with support.temp_datasets_root() as root:
            out_root = root / "samples"
            self.assertEqual(self.run_gen(out_root)[0], 0)
            first = tree_bytes(out_root)
            code, out, err = self.run_gen(out_root)
            self.assertEqual(code, 0)
            self.assertEqual(tree_bytes(out_root), first)
            self.assertNotIn("written:", out)
            self.assertIn("unchanged:", out)

    def test_generator_reproduces_committed_synthetic_files(self):
        with support.temp_datasets_root() as root:
            out_root = root / "samples"
            self.run_gen(out_root)
            generated = tree_bytes(out_root)
        for rel, data in generated.items():
            committed = SAMPLES / rel
            self.assertTrue(committed.is_file(), rel)
            self.assertEqual(committed.read_bytes(), data, f"committed {rel} differs from generator output")

    def test_record_limit(self):
        with support.temp_datasets_root() as root:
            out_root = root / "samples"
            self.assertEqual(self.run_gen(out_root, "--max-records", "2")[0], 0)
            files = list((out_root / "orcid/synthetic").rglob("*.xml"))
            self.assertEqual(len(files), 2)
            code, out, err = self.run_gen(out_root, "--max-records", "51")
            self.assertEqual(code, 1)
            self.assertIn("--max-records must be in 1..50", err)

    def test_refuses_out_root_outside_datasets(self):
        with support.temp_datasets_root():
            code, out, err = self.run_gen(Path("/tmp/scholarchain-not-datasets"))
        self.assertEqual(code, 1)
        self.assertIn("refusing to write outside", err)

    def test_every_synthetic_file_is_labelled(self):
        for p in SAMPLES.rglob("*"):
            if p.is_file() and "synthetic" in p.name and p.suffix in (".xml", ".jsonl"):
                text = p.read_text(encoding="iso-8859-1")
                side = p.with_name(p.name + ".provenance.json")
                labelled_inline = "SYNTHETIC" in text
                labelled_sidecar = side.is_file() and json.loads(side.read_text())["synthetic"] is True
                orcid_side = SAMPLES / "orcid/orcid-synthetic.provenance.json"
                labelled_group = "orcid/synthetic" in str(p) and json.loads(orcid_side.read_text())["synthetic"] is True
                self.assertTrue(labelled_inline or labelled_sidecar or labelled_group, p)

    def test_help(self):
        out = io.StringIO()
        with redirect_stdout(out), self.assertRaises(SystemExit) as cm:
            mss.main(["--help"])
        self.assertEqual(cm.exception.code, 0)
        self.assertIn("SYNTHETIC", out.getvalue())


class OrcidCheckDigitTest(unittest.TestCase):
    def test_synthetic_ids_valid_and_include_x(self):
        ids = [mss.synthetic_orcid(p["n"]) for p in mss.PEOPLE]
        self.assertTrue(all(parsers.orcid_is_valid(i) for i in ids))
        self.assertIn("0000-0000-0001-004X", ids)

    def test_wrong_check_digit_rejected(self):
        good = mss.synthetic_orcid(1)
        bad = good[:-1] + ("0" if good[-1] != "0" else "1")
        self.assertFalse(parsers.orcid_is_valid(bad))
        self.assertFalse(parsers.orcid_is_valid("0000-0000-0001-001"))
        self.assertFalse(parsers.orcid_is_valid("https://orcid.org/" + good))

    def test_every_real_orcid_in_samples_is_valid(self):
        seen = 0
        for line in (SAMPLES / "openalex/openalex-works.real.jsonl").read_text().splitlines():
            for au in json.loads(line)["authorships"]:
                o = au["author"].get("orcid")
                if o:
                    seen += 1
                    self.assertTrue(parsers.orcid_is_valid(o.rsplit("/", 1)[1]), o)
        self.assertGreater(seen, 0)


class CommittedSamplesTest(unittest.TestCase):
    def parse(self, source, rel):
        return parsers.PARSERS[source]((SAMPLES / rel).read_bytes())

    def test_valid_samples_parse_cleanly_with_source_ids(self):
        cases = [
            ("dblp", "dblp/dblp-head.real.xml", 40),
            ("dblp", "dblp/dblp-head-multi-author-doi.real.xml", 25),
            ("dblp", "dblp/dblp-persons.synthetic.xml", 4),
            ("crossref", "crossref/crossref-works.real.jsonl", 5),
            ("openalex", "openalex/openalex-works.real.jsonl", 5),
        ]
        for source, rel, n in cases:
            r = self.parse(source, rel)
            self.assertEqual(r.problems, [], rel)
            self.assertEqual(len(r.records), n, rel)
            for rec in r.records:
                self.assertTrue(parsers.source_record_id(source, rec), rel)
        orcid_files = sorted((SAMPLES / "orcid/synthetic").rglob("*.xml"))
        self.assertEqual(len(orcid_files), 4)
        for p in orcid_files:
            r = parsers.parse_orcid_bytes(p.read_bytes())
            self.assertEqual(r.problems, [], p)
            self.assertEqual(len(r.records), 1)
            self.assertTrue(p.name.startswith(r.records[0]["orcid"]))
            self.assertEqual(p.parent.name, r.records[0]["orcid"][-3:])

    def test_shared_doi_across_dblp_crossref_openalex(self):
        dblp = {d.lower() for rec in self.parse("dblp", "dblp/dblp-head-multi-author-doi.real.xml").records for d in rec["dois"]}
        crossref = {r["doi"].lower() for r in self.parse("crossref", "crossref/crossref-works.real.jsonl").records}
        openalex = {r["doi"].lower() for r in self.parse("openalex", "openalex/openalex-works.real.jsonl").records}
        shared = dblp & crossref & openalex
        self.assertGreaterEqual(len(shared), 1)
        self.assertEqual(crossref, openalex)

    def test_multi_author_works_present(self):
        recs = self.parse("crossref", "crossref/crossref-works.real.jsonl").records
        self.assertTrue(all(len(r["authors"]) >= 2 for r in recs))
        self.assertTrue(any(len(r["authors"]) >= 4 for r in recs))

    def test_dblp_quirks_present_in_real_sample(self):
        raw = (SAMPLES / "dblp/dblp-head.real.xml").read_bytes()
        self.assertRegex(raw, rb"&[a-z]+uml;|&[a-z]acute;")
        names = [a["name"] for r in self.parse("dblp", "dblp/dblp-head.real.xml").records for a in r["authors"]]
        self.assertTrue(any(n[-4:].isdigit() and n[-5] == " " for n in names), "homonym suffix expected")

    def test_synthetic_linkage_orcid_to_dblp(self):
        persons = self.parse("dblp", "dblp/dblp-persons.synthetic.xml").records
        pids = [r["pid"] for r in persons if r["type"] == "www"]
        self.assertEqual(len(pids), 3)
        article = [r for r in persons if r["type"] == "article"][0]
        orcid_dois = set()
        for p in (SAMPLES / "orcid/synthetic").rglob("*.xml"):
            orcid_dois.update(parsers.parse_orcid_bytes(p.read_bytes()).records[0]["dois"])
        self.assertIn(article["dois"][0], orcid_dois)
        self.assertTrue(article["dois"][0].startswith(mss.DOI_PREFIX))

    def test_sizes_within_limits(self):
        for source in dslib.SELECTED_SOURCE_KEYS:
            total = 0
            for p in (SAMPLES / source).rglob("*"):
                if p.is_file():
                    self.assertLessEqual(p.stat().st_size, dslib.SAMPLE_FILE_MAX_BYTES, p)
                    total += p.stat().st_size
            self.assertLessEqual(total, dslib.SAMPLE_SOURCE_MAX_BYTES, source)

    def test_real_samples_have_redactions_recorded(self):
        for rel, field in (("crossref/crossref-works.real.jsonl", "abstract"), ("openalex/openalex-works.real.jsonl", "abstract_inverted_index")):
            for line in (SAMPLES / rel).read_text().splitlines():
                self.assertNotIn(f'"{field}"', line)
            side = json.loads((SAMPLES / (rel + ".provenance.json")).read_text())
            self.assertEqual(side["missing"], [])
            self.assertEqual(len(side["records"]), 5)
            for r in side["records"]:
                self.assertTrue(r["url"].startswith("https://"))
                self.assertEqual(len(r["response_sha256"]), 64)


class MalformedFixturesTest(unittest.TestCase):
    CASES = {
        "dblp": ("dblp/malformed/dblp.synthetic.malformed.xml", ["missing required attribute key", "undefined entity", "malformed year", "invalid ORCID attribute", "unparsed content"]),
        "crossref": ("crossref/malformed/crossref-works.synthetic.malformed.jsonl", ["invalid JSON", "expected a JSON object", "missing required field DOI", "malformed DOI", "invalid author[0].ORCID"]),
        "openalex": ("openalex/malformed/openalex-works.synthetic.malformed.jsonl", ["missing required field id", "malformed OpenAlex work id", "malformed doi", "author.id malformed", "author.orcid"]),
        "orcid": ("orcid/malformed/orcid-records.synthetic.malformed.xml", ["check digit", "missing common:orcid-identifier/common:path", "disagrees with orcid-identifier", "malformed work DOI", "XML parse error"]),
    }

    def test_each_malformed_record_reported_in_order(self):
        for source, (rel, expected) in self.CASES.items():
            r = parsers.PARSERS[source]((SAMPLES / rel).read_bytes())
            self.assertEqual(r.records, [], rel)
            self.assertEqual(len(r.problems), len(expected), [str(p) for p in r.problems])
            for problem, needle in zip(r.problems, expected):
                self.assertIn(needle, str(problem), rel)

    def test_malformed_files_are_separate(self):
        for p in SAMPLES.rglob("*"):
            if p.is_file() and "malformed" in p.name:
                self.assertEqual(p.parent.name, "malformed", p)
                self.assertIn("synthetic", p.name, p)

    def test_mixed_valid_and_invalid_lines_keep_valid_and_report_invalid(self):
        good = (SAMPLES / "crossref/crossref-works.real.jsonl").read_text().splitlines()[0]
        data = (good + "\n{bad json\n" + good + "\n").encode()
        r = parsers.parse_crossref_bytes(data)
        self.assertEqual(len(r.records), 2)
        self.assertEqual(len(r.problems), 1)
        self.assertEqual(r.problems[0].location, "line 2")

    def test_non_utf8_reported(self):
        r = parsers.parse_openalex_bytes(b"\xff\xfe{}")
        self.assertEqual(len(r.problems), 1)
        self.assertIn("not UTF-8", str(r.problems[0]))


class BulkAuthorPidTest(unittest.TestCase):
    """Audit 05 finding 8: dblp.dtd (own date 2023-05-10) declares no author/@pid. In bulk input
    such an attribute is undeclared; the parser must never emit it as a PID. A PID comes only from
    the key of a www record under homepages/. A DTD person element is not parsed and is reported,
    never turned into a PID. All names and keys here are synthetic."""

    BULK = (
        b'<?xml version="1.0" encoding="ISO-8859-1"?>\n<!DOCTYPE dblp SYSTEM "dblp.dtd">\n<dblp>\n'
        b'<article key="journals/synthetic/Pid1" mdate="2026-01-01"><author pid="zz/9000101">Synthetic Author 0001</author>'
        b'<author pid="zz/9000102" orcid="0000-0000-0001-0015">Synthetic Author</author><title>Synthetic.</title><year>2020</year></article>\n'
        b'<www key="homepages/zz/9000103" mdate="2026-01-01"><author pid="zz/9000104">Synthetic Person 0002</author><title>Home Page</title></www>\n'
        b'<person key="homepages/zz/9000105" mdate="2026-01-01"><author pid="zz/9000105">Synthetic Person 0003</author></person>\n'
        b"</dblp>\n"
    )
    ATTRIBUTE_PIDS = ("zz/9000101", "zz/9000102", "zz/9000104", "zz/9000105")

    def test_bulk_author_pid_is_never_emitted_as_a_pid(self):
        r = parsers.parse_dblp_bytes(self.BULK)
        by_key = {rec["key"]: rec for rec in r.records}
        self.assertEqual(sorted(by_key), ["homepages/zz/9000103", "journals/synthetic/Pid1"])
        article = by_key["journals/synthetic/Pid1"]
        self.assertIsNone(article["pid"])
        for a in article["authors"] + by_key["homepages/zz/9000103"]["authors"]:
            self.assertEqual(set(a), {"name", "orcid"}, "an author mention exposes only its name and @orcid")
        self.assertEqual([a["name"] for a in article["authors"]], ["Synthetic Author 0001", "Synthetic Author"])
        self.assertEqual(article["authors"][1]["orcid"], "0000-0000-0001-0015")
        self.assertEqual(by_key["homepages/zz/9000103"]["pid"], "zz/9000103", "the PID comes from www/@key, not author/@pid")
        emitted = json.dumps(r.records)
        for pid in self.ATTRIBUTE_PIDS:
            self.assertNotIn(pid, emitted, f"author/@pid {pid} leaked into a parsed record")
        self.assertEqual(len(r.problems), 1)
        self.assertIn("unparsed content", r.problems[0].message)
        self.assertIn("<person", r.problems[0].message)

    def test_committed_dblp_samples_have_no_author_pid(self):
        for rel in ("dblp/dblp-head.real.xml", "dblp/dblp-head-multi-author-doi.real.xml", "dblp/dblp-persons.synthetic.xml"):
            raw = (SAMPLES / rel).read_bytes()
            self.assertNotRegex(raw, rb"<author\b[^>]*\bpid=", rel)


if __name__ == "__main__":
    unittest.main()
