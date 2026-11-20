"""Phase 5 evaluation set (work order DS1): manifest checks, privacy, download ledger, cohort rule.

No test uses the network (support.forbid_network); the committed files are only read.
"""

from __future__ import annotations

import json
import re
import sys
import unittest
import urllib.parse
from pathlib import Path
from unittest import mock

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))

import support  # noqa: E402
import dslib  # noqa: E402
import fetch_phase5_eval as fpe  # noqa: E402
import parsers  # noqa: E402
import validate_manifest as vm  # noqa: E402

EVAL = support.DATASETS_DIR / "eval" / "phase5"
MANIFEST = support.DATASETS_DIR / "dataset-manifest.yaml"


def _validate(root: Path, manifest: dict) -> list:
    return vm.validate(manifest, root).errors


class CommittedEvalSetTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.manifest = support.load_manifest(MANIFEST)
        cls.entry = cls.manifest["evaluation_sets"]["phase5-eval"]

    def test_real_set_validates_and_stays_within_limits(self):
        rep = vm.validate(self.manifest, support.DATASETS_DIR)
        self.assertEqual([e for e in rep.errors if "evaluation_sets" in e or "eval/" in e], [])
        total = sum(p.stat().st_size for p in EVAL.rglob("*") if p.is_file())
        self.assertLessEqual(total, 10_000_000)
        self.assertLessEqual(total, self.entry["limits"]["total_bytes"])

    def test_placement_avoids_sample_directories(self):
        # Hadoop and contract tests walk datasets/samples/ (BlockingSuite, HX6TitleSuite,
        # OrcidNormalizerSuite, tests DatasetArtefacts): no evaluation file may live there.
        for f in self.entry["files"] + self.entry["aux_files"]:
            self.assertTrue(f["path"].startswith("eval/phase5/"), f["path"])
        self.assertEqual([p for p in (support.DATASETS_DIR / "samples").rglob("*phase5*")], [])

    def test_dblp_file_is_dump_format_selection_only(self):
        data = (support.DATASETS_DIR / self.entry["files"][0]["path"]).read_bytes()
        text = data.decode("iso-8859-1")
        self.assertRegex(text, r'^<\?xml version="1.0" encoding="ISO-8859-1"\?>\s*<!DOCTYPE dblp SYSTEM "dblp.dtd">\n<dblp>\n')
        self.assertTrue(text.endswith("\n</dblp>\n"))
        parsed = parsers.parse_dblp_bytes(data)
        self.assertEqual(parsed.problems, [])
        self.assertGreaterEqual(len(parsed.records), 400)
        self.assertLessEqual(len(parsed.records), 800)
        # selection only: everything between records is the one-newline separator
        body = text[text.index("<dblp>\n") + len("<dblp>\n") : text.rindex("\n</dblp>")]
        rest = parsers.DBLP_RECORD_RE.sub("", body)
        self.assertEqual(set(rest), {"\n"} if rest else set())
        self.assertNotIn(" pid=", text)  # bulk format: no person-page attributes (X1)

    def test_cohort_recorded_with_forty_groups(self):
        side = json.loads((EVAL / "dblp" / "dblp-phase5-eval.real.xml.provenance.json").read_text(encoding="utf-8"))
        cohort = side["selection"]["cohort"]
        self.assertEqual(cohort["rule"], fpe.COHORT_RULE)
        kinds = [g["kind"] for g in cohort["groups"]]
        self.assertEqual(kinds.count("ambiguous"), 20)
        self.assertEqual(kinds.count("distinctive"), 20)
        for g in cohort["groups"]:
            if g["kind"] == "ambiguous":
                self.assertGreaterEqual(g["suffixed_author_strings"], 2)

    def test_no_email_and_no_orcid_record_requests(self):
        for p in EVAL.rglob("*"):
            if p.is_file():
                self.assertIsNone(dslib._EMAIL_RE.search(p.read_bytes().decode("iso-8859-1")), str(p))
        ledger = json.loads((EVAL / "download-ledger.json").read_text(encoding="utf-8"))
        hosts = set()
        for r in ledger["requests"]:
            u = urllib.parse.urlsplit(r["url"])
            hosts.add(u.hostname)
            keys = {k.lower() for k, _ in urllib.parse.parse_qsl(u.query)}
            self.assertFalse(keys & {"mailto", "email", "api_key", "apikey", "key", "token"}, r["url"])
        self.assertEqual(hosts, {"dblp.org", "api.openalex.org", "api.crossref.org"})
        self.assertNotIn("orcid.org", hosts)

    def test_ledger_total_within_cap(self):
        ledger = json.loads((EVAL / "download-ledger.json").read_text(encoding="utf-8"))
        total = sum(r["bytes_received"] for r in ledger["requests"])
        self.assertEqual(total, ledger["total_bytes_received"])
        self.assertLessEqual(total, 100_000_000)

    def test_coverage_matches_files(self):
        doc = json.loads((EVAL / "coverage.json").read_text(encoding="utf-8"))
        self.assertEqual(doc["coverage"], fpe.compute_coverage(EVAL))


class EvalValidatorMutationTest(unittest.TestCase):
    def _run(self, mutate) -> list:
        with support.copied_datasets_tree() as root:
            m = support.load_manifest(root / "dataset-manifest.yaml")
            mutate(root, m)
            return _validate(root, m)

    def test_unlisted_file_rejected(self):
        errs = self._run(lambda r, m: (r / "eval" / "phase5" / "extra.json").write_text("{}"))
        self.assertTrue(any("not listed" in e for e in errs), errs)

    def test_tampered_file_rejected(self):
        def mut(r, m):
            p = r / "eval" / "phase5" / "coverage.json"
            p.write_bytes(p.read_bytes() + b" ")

        errs = self._run(mut)
        self.assertTrue(any("sha256 or bytes mismatch" in e for e in errs), errs)

    def test_email_in_file_rejected(self):
        def mut(r, m):
            m["evaluation_sets"]["phase5-eval"]["aux_files"][1]["path"] = "eval/phase5/coverage.json"
            p = r / "eval" / "phase5" / "coverage.json"
            p.write_text('{"x": "someone@example.org"}')
            m["evaluation_sets"]["phase5-eval"]["aux_files"][1]["sha256"] = dslib.sha256_file(p)
            m["evaluation_sets"]["phase5-eval"]["aux_files"][1]["bytes"] = p.stat().st_size

        errs = self._run(mut)
        self.assertTrue(any("e-mail" in e for e in errs), errs)

    def test_limit_above_ten_mb_rejected_and_small_limit_enforced(self):
        def mut(r, m):
            m["evaluation_sets"]["phase5-eval"]["limits"]["total_bytes"] = 20_000_000

        errs = self._run(mut)
        self.assertTrue(any("limits.total_bytes" in e for e in errs), errs)

        def mut2(r, m):
            m["evaluation_sets"]["phase5-eval"]["limits"] = {"total_bytes": 1_000_000, "file_bytes": 1_000_000}

        errs = self._run(mut2)
        self.assertTrue(any("per-file limit" in e for e in errs), errs)
        self.assertTrue(any("totals" in e for e in errs), errs)

    def test_file_outside_root_and_wrong_record_count_rejected(self):
        def mut(r, m):
            files = m["evaluation_sets"]["phase5-eval"]["files"]
            files[0]["record_count"] = 1
            files[1]["path"] = "samples/openalex/openalex-works.real.jsonl"

        errs = self._run(mut)
        self.assertTrue(any("record_count" in e for e in errs), errs)
        self.assertTrue(any("must live under eval/phase5/" in e for e in errs), errs)


def _record(i: int, authors: list) -> str:
    a = "".join(f"<author>{n}</author>" for n in authors)
    return f'<article mdate="2026-01-01" key="journals/x/R{i:04d}">{a}<title>T {i}.</title><year>2020</year></article>'


class CohortRuleTest(unittest.TestCase):
    def test_group_key(self):
        self.assertEqual(fpe.group_key("Wei Wang 0001"), ("Wei Wang 0001", "wang w", True))
        self.assertEqual(fpe.group_key("Andreas Brandst&auml;dt"), ("Andreas Brandstädt", "brandstadt a", False))

    def test_selection_is_deterministic_and_round_robin(self):
        chunks = []
        names = ["Wei Wang 0001", "Wei Wang 0002", "Wen Wang", "Ada Lovelace"]
        for i in range(30):
            chunks.append((i * 100, f"journals/x/R{i:04d}", "article", _record(i, [names[i % 3]] + (["Ada Lovelace"] if i < 7 else []))))
        a = fpe.select_cohort(chunks)
        b = fpe.select_cohort(list(chunks))
        self.assertEqual(a, b)
        offsets, report = a
        groups = {g["group"]: g for g in report["groups"]}
        self.assertEqual(groups["wang w"]["kind"], "ambiguous")
        self.assertEqual(groups["wang w"]["records_selected"], 18)
        self.assertEqual(groups["lovelace a"]["kind"], "distinctive")
        self.assertEqual(groups["lovelace a"]["records_selected"], 7)
        self.assertEqual(offsets, sorted(offsets))

    def test_email_redaction(self):
        found: list = []
        out = fpe.redact_emails({"a": ["x y@z.org w"], "b": 1}, "$", found)
        self.assertEqual(out, {"a": ["x " + fpe.EMAIL_REDACTION + " w"], "b": 1})
        self.assertEqual(found, ["$.a[0]"])


class LedgerAndNetworkTest(unittest.TestCase):
    def test_ledger_refuses_above_cap_before_any_request(self):
        with support.temp_datasets_root() as root, support.forbid_network():
            led = fpe.Ledger(root / "ledger.json")
            led.entries = [{"bytes_received": 99_000_000}]
            http = fpe.Http(led, 1.0, "t")
            with self.assertRaises(dslib.DatasetError):
                http.request("https://api.openalex.org/works", 2_000_000)
            self.assertEqual(len(led.entries), 1)

    def test_delay_below_one_second_refused(self):
        with support.forbid_network():
            self.assertEqual(fpe.main(["coverage", "--delay", "0.1"]), 1)

    def test_request_headers_are_generic(self):
        seen = {}

        class Resp:
            status = 200
            headers = {}

            def __enter__(self):
                return self

            def __exit__(self, *a):
                return False

            def read(self, n):
                return b""

        def fake_open(req, timeout=None):
            seen["ua"] = req.get_header("User-agent")
            seen["url"] = req.full_url
            seen["headers"] = dict(req.header_items())
            return Resp()

        with support.temp_datasets_root() as root, support.forbid_network():
            led = fpe.Ledger(root / "ledger.json")
            http = fpe.Http(led, 1.0, "t")
            with mock.patch.object(http.opener, "open", side_effect=fake_open):
                http.request("https://api.crossref.org/works?filter=doi:10.1/x", 1000)
        self.assertEqual(seen["ua"], "ScholarChain-dataset-sampler/1.0")
        self.assertFalse(re.search(r"mailto|@", json.dumps(seen["headers"]) + seen["url"]))
        self.assertEqual(len(led.entries), 1)


if __name__ == "__main__":
    unittest.main()
