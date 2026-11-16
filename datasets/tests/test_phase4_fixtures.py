"""Phase 4 synthetic adversarial fixtures (P4-4): determinism, labels, the manifest registration,
and every expected count recomputed independently by parsing the committed files.

No test touches the network. Regeneration writes only into a temporary datasets root.
"""

from __future__ import annotations

import copy
import io
import json
import re
import subprocess
import sys
import unicodedata
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))

import support  # noqa: E402
import dslib  # noqa: E402
import make_phase4_fixtures as gen  # noqa: E402
import parsers  # noqa: E402
import validate_manifest as vm  # noqa: E402

SAMPLES = support.DATASETS_DIR / "samples"
MANIFEST = support.DATASETS_DIR / "dataset-manifest.yaml"
DBLP_MAIN = SAMPLES / "dblp/phase4/dblp-phase4-records.synthetic.xml"
DBLP_GIANT = SAMPLES / "dblp/phase4/dblp-phase4-giant-team.synthetic.xml"
DBLP_COMMON = SAMPLES / "dblp/phase4/dblp-phase4-common-name.synthetic.xml"
DBLP_SPLIT = SAMPLES / "dblp/phase4/dblp-phase4-split-stress.synthetic.xml"
OPENALEX = SAMPLES / "openalex/phase4/openalex-works-phase4.synthetic.jsonl"
CROSSREF = SAMPLES / "crossref/phase4/crossref-works-phase4.synthetic.jsonl"
ORCID_DIR = SAMPLES / "orcid/phase4/synthetic"


def sidecar(path: Path) -> dict:
    return json.loads(Path(str(path) + ".provenance.json").read_text(encoding="utf-8"))


def parse(source: str, path: Path) -> parsers.ParseResult:
    return parsers.PARSERS[source](path.read_bytes())


def by_key(records: list) -> dict:
    out: dict = {}
    for r in records:
        out.setdefault(r["key"], []).append(r)
    return out


def surname_initial(name: str) -> str:
    """CONTRACTS.md section 2.3 surnameInitial, transcribed for the ASCII names of the common-name
    fixture only (no comma form, no fold table). Core's BlockingKeys is authoritative."""
    toks = name.lower().split()
    if len(toks) > 1 and re.fullmatch(r"[0-9]{4}", toks[-1]):
        toks = toks[:-1]
    clean = [re.sub(r"[^a-z0-9]", "", t) for t in toks]
    clean = [t for t in clean if t]
    surname = clean[-1]
    return f"name-surname-initial-v1:{surname} {clean[0][0]}" if len(clean) > 1 else f"name-surname-initial-v1:{surname}"


class GeneratorTest(unittest.TestCase):
    def test_help(self):
        res = subprocess.run([sys.executable, "-I", "-B", str(support.SCRIPTS_DIR / "make_phase4_fixtures.py"), "--help"], capture_output=True, timeout=60)
        self.assertEqual(res.returncode, 0, res.stderr)
        self.assertIn(b"SYNTHETIC", res.stdout)
        self.assertIn(b"--out-root", res.stdout)

    def test_regeneration_is_byte_identical_and_idempotent(self):
        with support.forbid_network(), support.temp_datasets_root() as root:
            first = gen.generate(root / "samples", root)
            self.assertTrue(all(changed for _, changed in first))
            second = gen.generate(root / "samples", root)
            self.assertFalse([p for p, changed in second if changed], "a rerun must change nothing")
            written = sorted(p for p, _ in first)
            self.assertEqual(len(written), 30)  # 16 fixtures, 13 sidecars (the ORCID summaries share one), 1 schema note
            for p in written:
                committed = support.DATASETS_DIR / p.relative_to(root)
                self.assertEqual(p.read_bytes(), committed.read_bytes(), f"{committed} differs from a fresh generation")

    def test_refuses_to_write_outside_datasets(self):
        err = io.StringIO()
        with support.temp_datasets_root(), redirect_stderr(err), redirect_stdout(io.StringIO()):
            code = gen.main(["--out-root", "/tmp/scholarchain-phase4-fixtures"])
        self.assertEqual(code, 1)
        self.assertIn("refusing to write outside", err.getvalue())

    def test_fixed_seed_and_constants(self):
        self.assertEqual(gen.SEED, 20261107)
        self.assertGreaterEqual(gen.GIANT_TEAM_SIZE, 1000)

    def test_every_fixture_fits_the_sample_limits(self):
        totals: dict = {}
        for f in gen.build():
            self.assertLessEqual(len(f.data), dslib.SAMPLE_FILE_MAX_BYTES, f.rel)
            totals[f.source] = totals.get(f.source, 0) + len(f.data)
        for src, n in totals.items():
            self.assertLess(n, dslib.SAMPLE_SOURCE_MAX_BYTES, src)


class LabelTest(unittest.TestCase):
    def test_names_content_and_sidecars_say_synthetic(self):
        sides = gen.sidecars(gen.build())
        for f in gen.build():
            self.assertIn("synthetic", Path(f.rel).name, f.rel)
            self.assertIn(f"/{gen.FIXTURE_SET}/", "/" + f.rel)
            if f.rel.endswith(".xml"):
                self.assertIn(b"SYNTHETIC", f.data[:400], f.rel)
            meta = json.loads(sides[f.sidecar_rel])
            self.assertIs(meta["synthetic"], True)
            self.assertEqual((meta["fixture_set"], meta["seed"], meta["network"]), ("phase4", gen.SEED, "none"))
            self.assertTrue(meta["notice"].startswith("SYNTHETIC"))
            self.assertIn("never evidence that a real dataset", meta["not_real_data"])

    def test_every_valid_json_record_names_itself_synthetic(self):
        for path in (OPENALEX, CROSSREF):
            for line in path.read_text(encoding="utf-8").splitlines():
                self.assertIn("Synthetic", line, path.name)


class ManifestRegistrationTest(unittest.TestCase):
    def test_manifest_entries_equal_the_generator(self):
        m = support.load_manifest(MANIFEST)
        for src, entries in gen.manifest_entries().items():
            listed = {s["path"]: s for s in m["datasets"][src]["samples"] if s.get("fixture_set") == "phase4"}
            self.assertEqual(sorted(listed), sorted(e["path"] for e in entries), src)
            for e in entries:
                for k, v in e.items():
                    self.assertEqual(listed[e["path"]][k], v, f"{e['path']} {k}")
        self.assertEqual(m["fixture_sets"]["phase4"]["generator"], "scripts/make_phase4_fixtures.py")
        self.assertEqual(m["fixture_sets"]["phase4"]["seed"], gen.SEED)

    def test_schema_note_is_the_generated_one(self):
        self.assertEqual((support.DATASETS_DIR / gen.SCHEMA_NOTE).read_bytes(), gen.schema_note(gen.build()))

    def mutate(self, mutate_manifest=None, mutate_tree=None) -> str:
        with support.copied_datasets_tree() as root:
            path = root / "dataset-manifest.yaml"
            m = copy.deepcopy(support.load_manifest(path))
            if mutate_manifest:
                mutate_manifest(m)
            support.dump_yaml(m, path)
            if mutate_tree:
                mutate_tree(root)
            out, err = io.StringIO(), io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                code = vm.main(["--manifest", str(path), "--datasets-root", str(root)])
        self.assertEqual(code, 1, out.getvalue())
        return err.getvalue()

    def _sample(self, m, path):
        return next(s for s in m["datasets"]["dblp"]["samples"] if s["path"] == path)

    def test_undeclared_fixture_set_is_refused(self):
        err = self.mutate(lambda m: m.pop("fixture_sets"))
        self.assertIn("is not declared under fixture_sets", err)

    def test_fixture_set_must_be_synthetic_and_not_real(self):
        def mut(m):
            m["fixture_sets"]["phase4"]["synthetic"] = False
            m["fixture_sets"]["phase4"]["statement"] = "fixtures"

        err = self.mutate(mut)
        self.assertIn("must state synthetic: true", err)
        self.assertIn("not real data", err)

    def test_real_sample_cannot_join_a_fixture_set(self):
        err = self.mutate(lambda m: self._sample(m, "samples/dblp/dblp-head.real.xml").update(fixture_set="phase4"))
        self.assertIn("must be synthetic or malformed, never real", err)

    def test_sidecar_expected_count_must_match(self):
        rel = "samples/dblp/phase4/dblp-phase4-giant-team.synthetic.xml.provenance.json"

        def tree(root):
            p = root / rel
            meta = json.loads(p.read_text(encoding="utf-8"))
            meta["expected"]["record_count"] = 4
            p.write_text(json.dumps(meta), encoding="utf-8")

        def mut(m):
            s = self._sample(m, "samples/dblp/phase4/dblp-phase4-giant-team.synthetic.xml")
            s["provenance_sha256"] = None  # the tree mutation changes the sidecar bytes as well

        err = self.mutate(mut, tree)
        self.assertIn("expects 4 records, the manifest entries that use it list 3", err)

    def test_tampered_fixture_is_refused(self):
        def tree(root):
            p = root / "samples/dblp/phase4/dblp-phase4-common-name.synthetic.xml"
            p.write_bytes(p.read_bytes().replace(b"Alex Placeholder", b"Alex Placeholdr", 1))

        err = self.mutate(None, tree)
        self.assertIn("sha256 mismatch", err)


class DblpCountsTest(unittest.TestCase):
    """Recompute every DBLP expectation from the committed bytes with parsers.py."""

    def check_counts(self, path: Path):
        exp = sidecar(path)["expected"]
        data = path.read_bytes()
        res = parse("dblp", path)
        self.assertEqual(res.problems, [])
        recs = res.records
        self.assertEqual(len(recs), exp["record_count"])
        types: dict = {}
        for r in recs:
            types[r["type"]] = types.get(r["type"], 0) + 1
        self.assertEqual(types, exp["records_by_type"])
        pubs = [r for r in recs if r["type"] != "www"]
        hist: dict = {}
        for r in pubs:
            hist[str(len(r["authors"]))] = hist.get(str(len(r["authors"])), 0) + 1
        self.assertEqual(hist, exp["team_size_histogram"])
        self.assertEqual(sum(len(r["authors"]) for r in pubs), exp["author_mentions_total"])
        self.assertEqual(sum(len(r["authors"]) * (len(r["authors"]) - 1) // 2 for r in pubs), exp["pair_count_total"])
        self.assertEqual(sum(len(r["dois"]) for r in recs), exp["doi_links_total"])
        self.assertEqual(len({d.lower() for r in recs for d in r["dois"]}), exp["distinct_dois_lowercased"])
        keys = by_key(recs)
        self.assertEqual(sorted(k for k, v in keys.items() if len(v) > 1), sorted(g["key"] for g in exp["duplicate_key_groups"]))
        # Per record: key, type, authors, DOIs and byte offsets (decoded text offsets equal byte
        # offsets in ISO-8859-1).
        self.assertEqual(len(exp["records"]), len(recs))
        for row, r in zip(exp["records"], recs):
            # the sidecar lists DOIs as written; the parser returns the core section 2 normal form
            # (lower case) and lists "doi" as non-canonical exactly when the two differ (R12-MINOR-2)
            normal = [d.lower() for d in row["dois"]]
            self.assertEqual((row["key"], row["type"], normal, row["start"]), (r["key"], r["type"], r["dois"], r["offset"]))
            self.assertEqual("doi" in r["noncanonical"], normal != row["dois"], row["key"])
            if r["type"] != "www":
                self.assertEqual(row["authors"], len(r["authors"]))
            chunk = data[row["start"] : row["end"]]
            self.assertTrue(chunk.startswith(f"<{r['type']} ".encode()), row)
            self.assertTrue(chunk.endswith(f"</{r['type']}>".encode()), row)
        return exp, recs

    def test_main_fixture(self):
        exp, recs = self.check_counts(DBLP_MAIN)
        self.assertEqual(set(exp["records_by_type"]), set(parsers.DBLP_RECORD_TYPES), "every selected record type")
        for size in (0, 1, 2, 3, 4, 10, 50):
            self.assertIn(str(size), exp["team_size_histogram"], size)
        keys = by_key(recs)
        # duplicate keys: one identical pair, one conflicting pair
        self.assertEqual(len(keys["journals/synthp4/DupExact24"]), 2)
        a, b = keys["journals/synthp4/DupConflict24"]
        self.assertNotEqual((a["title"], len(a["authors"])), (b["title"], len(b["authors"])))
        # duplicate DOI on two keys (case variants)
        # (the parser returns both in the normal form; only the upper-case one is non-canonical)
        dup_a, dup_b = keys["journals/synthp4/DupDoiA24"][0], keys["conf/synthp4/DupDoiB24"][0]
        self.assertEqual(dup_a["dois"][0], dup_b["dois"][0])
        self.assertNotEqual(dup_a["ee"], dup_b["ee"], "the raw ee links differ in case")
        self.assertEqual((dup_a["noncanonical"], dup_b["noncanonical"]), ([], ["doi"]))
        # several and absent ee/DOI
        self.assertEqual(len(keys["books/synthp4/coll/Team04"][0]["ee"]), 5)
        self.assertEqual(len(keys["books/synthp4/coll/Team04"][0]["dois"]), 2)
        self.assertEqual(keys["journals/synthp4/Team01"][0]["ee"], [])
        # Unicode: entity and Latin-1 decode equal; NFD differs until NFC
        ent = keys["books/synthp4/Book24"][0]["authors"][0]["name"]
        lat = keys["phd/synthp4/Thesis24"][0]["authors"][0]["name"]
        nfd = keys["ms/synthp4/Masters24"][0]["authors"][0]["name"]
        self.assertEqual(ent, lat)
        self.assertNotEqual(nfd, ent)
        self.assertEqual(unicodedata.normalize("NFC", nfd), ent)
        self.assertEqual(ent, "Jürgen Synthetic-Umlaut")
        self.assertIn("ł", keys["data/synthp4/Dataset24"][0]["authors"][1]["name"])
        # inline markup: the element text keeps the words, the tags are gone
        self.assertEqual(keys["journals/synthp4/Markup24"][0]["title"], "On H2O, Synthetic x2 & Graphs.")
        # homonym suffixes next to the unsuffixed name
        names = {a["name"] for r in recs for a in r["authors"]}
        self.assertTrue({"Synthetic Homonym", "Synthetic Homonym 0001", "Synthetic Homonym 0002"} <= names)
        # one ORCID on two names
        conflict = gen.orcid(gen.CONFLICT_ORCID)
        self.assertEqual({a["name"] for r in recs for a in r["authors"] if a["orcid"] == conflict}, {"Synthetic Conflict-One", "Synthetic Conflict-Two"})
        # www person records under homepages/zz/
        pids = sorted(r["pid"] for r in recs if r["pid"])
        self.assertEqual(pids, ["zz/9100001", "zz/9100002", "zz/9100003", "zz/9100004", "zz/9100005"])
        self.assertEqual(exp["pair_count_total"], 1292)

    def test_giant_team(self):
        exp, recs = self.check_counts(DBLP_GIANT)
        giant = by_key(recs)["journals/synthp4giant/Giant24"][0]
        self.assertGreaterEqual(len(giant["authors"]), 1000)
        self.assertEqual(len({a["name"] for a in giant["authors"]}), len(giant["authors"]), "distinct names")
        self.assertEqual(exp["pair_count_total"], 1 + 499500 + 3)

    def test_common_name_cluster(self):
        exp, recs = self.check_counts(DBLP_COMMON)
        c = exp["common_name_cluster"]
        keys = [surname_initial(r["authors"][0]["name"]) for r in recs]
        self.assertEqual(keys.count(c["block_key"]), c["mentions"])
        self.assertEqual(c["mentions"], 60)
        coauthor_keys = {surname_initial(r["authors"][1]["name"]) for r in recs}
        self.assertEqual(len(coauthor_keys), 60, "the coauthors do not form a block")
        raw: dict = {}
        for r in recs:
            raw[r["authors"][0]["name"]] = raw.get(r["authors"][0]["name"], 0) + 1
        self.assertEqual(raw, c["raw_name_variants"])
        self.assertTrue(all(r["title"].startswith("Synthetic Common Name ") for r in recs))

    def test_split_stress(self):
        exp, recs = self.check_counts(DBLP_SPLIT)
        offsets = [(row["start"], row["end"]) for row in exp["records"]]
        for size, n in exp["split_straddling_records"].items():
            self.assertEqual(gen.straddles(offsets, int(size)), n)
        self.assertGreater(exp["split_straddling_records"]["4096"], 10)
        self.assertGreater(DBLP_SPLIT.stat().st_size, 4 * 65536 // 2)
        text = DBLP_SPLIT.read_bytes()
        self.assertIn(b"&lt;/article&gt;", text)
        # the escaped end tag never ends a record early
        self.assertEqual(text.count(b"</article>"), exp["records_by_type"]["article"])
        self.assertEqual(exp["max_team_size"], 150)


class MalformedTest(unittest.TestCase):
    def test_each_malformed_fixture_yields_one_problem_per_case_and_no_record(self):
        seen = 0
        for f in gen.build():
            if f.kind != "malformed":
                continue
            seen += 1
            path = SAMPLES / f.rel
            meta = sidecar(path)
            res = parse(f.source, path)
            self.assertEqual(res.records, [], f.rel)
            self.assertEqual(len(res.problems), meta["expected_problem_count"], f.rel)
            self.assertEqual(len(meta["cases"]), meta["expected_problem_count"], f.rel)
        self.assertEqual(seen, 4, "one malformed fixture per source")


ORCID_MALFORMED = SAMPLES / "orcid/phase4/malformed/orcid-records-phase4.synthetic.malformed.xml"
ORCID_NONCANONICAL = SAMPLES / gen.NONCANONICAL_REL
LOWER_X_ID = re.compile(r"[0-9]{4}-[0-9]{4}-[0-9]{4}-[0-9]{3}x")


class OrcidNormalizationFixtureTest(unittest.TestCase):
    """D1 item 5: core CONTRACTS.md section 2 is normative. A lower-case x check character and a
    doi:-prefixed DOI are valid after normalization and are never listed as malformed."""

    def test_malformed_fixture_has_no_case_that_is_valid_after_normalization(self):
        text = ORCID_MALFORMED.read_text(encoding="utf-8")
        for m in LOWER_X_ID.finditer(text):
            self.assertIsNone(parsers.normalize_bare_orcid(m.group(0)), f"{m.group(0)} is valid after upper-casing")
        values = re.findall(r"<common:external-id-value>([^<]*)</common:external-id-value>", text)
        self.assertTrue(values)
        for v in values:
            self.assertFalse(parsers.doi_syntax_ok(parsers.strip_doi_prefix(v)), f"{v} is a valid DOI after normalization")
        self.assertNotIn("0000-0000-0001-004x", text)
        self.assertNotIn("doi:10.", text)
        cases = sidecar(ORCID_MALFORMED)["cases"]
        self.assertNotIn("lower-case x check character", cases)
        self.assertNotIn("prefixed work DOI", cases)

    def test_each_malformed_orcid_record_has_exactly_one_listed_defect(self):
        meta = sidecar(ORCID_MALFORMED)
        res = parse("orcid", ORCID_MALFORMED)
        self.assertEqual(res.records, [])
        records = [p.location for p in res.problems]
        self.assertEqual(records, [f"record {i}" for i in range(1, len(meta["cases"]) + 1)], "one problem per record, in order")
        self.assertEqual(len(set(meta["cases"])), len(meta["cases"]), "every case names a distinct defect")
        self.assertEqual(meta["expected_problem_count"], 6)
        # each record, parsed alone, gives exactly one problem
        body = ORCID_MALFORMED.read_text(encoding="utf-8")
        chunks = re.findall(r"<record:record\b.*?</record:record>", body, re.DOTALL)
        self.assertEqual(len(chunks), len(meta["cases"]))
        for chunk, case in zip(chunks, meta["cases"]):
            one = parsers.parse_orcid_text(f"<scholarchain-fixture {gen.mss.NS_DECL}>\n{chunk}\n</scholarchain-fixture>")
            self.assertEqual((len(one.records), len(one.problems)), (0, 1), case)

    def test_noncanonical_cases_are_present_and_valid_after_normalization(self):
        text = ORCID_NONCANONICAL.read_text(encoding="utf-8")
        self.assertIn("SYNTHETIC", text[:400])
        self.assertIn("0000-0000-0001-119x", text)
        self.assertIn(f"doi:{gen.doi(925)}", text)
        res = parse("orcid", ORCID_NONCANONICAL)
        self.assertEqual(res.problems, [])
        got = {r["orcid"]: (r["dois"], r["noncanonical"]) for r in res.records}
        self.assertEqual(got, {"0000-0000-0001-119X": ([gen.doi(26)], ["orcid"]), gen.orcid(120): ([gen.doi(925)], ["doi"])})
        meta = sidecar(ORCID_NONCANONICAL)
        self.assertIs(meta["synthetic"], True)
        self.assertEqual(meta["kind"], "synthetic")
        self.assertEqual(meta["expected"]["record_count"], 2)
        self.assertEqual(sorted(meta["record_ids"]), sorted(got))
        for r in meta["expected"]["records"]:
            self.assertIn("valid after normalization", r["stresses"])
            self.assertIn("non-canonical", r["stresses"])
            self.assertEqual(got[r["orcid"]], (r["dois"], r["noncanonical"]))
        note = (support.DATASETS_DIR / gen.SCHEMA_NOTE).read_text(encoding="utf-8")
        self.assertIn("valid after normalization; Hadoop counts each as non-canonical", note)

    def test_external_id_rule_fixture_matches_the_hadoop_rule_and_differs_from_the_earlier_rule(self):
        """DS4 (HP1-3): the fixture parses as its sidecar states under the group-level,
        case-insensitive rule, and the earlier rule (any depth, case-sensitive type) disagrees on
        every record, as the sidecar records."""
        path = SAMPLES / gen.EXTERNAL_ID_RULE_REL
        text = path.read_text(encoding="utf-8")
        self.assertIn("SYNTHETIC", text[:400])
        self.assertIn(f"<common:external-id-value>doi:{gen.doi(927)}</common:external-id-value>", text)
        self.assertIn("<common:external-id-type>DOI</common:external-id-type>", text)
        self.assertIn("<common:external-id-type>Doi</common:external-id-type>", text)
        res = parse("orcid", path)
        self.assertEqual(res.problems, [])
        got = {r["orcid"]: (r["dois"], r["noncanonical"]) for r in res.records}
        self.assertEqual(got, {gen.orcid(121): ([], []), gen.orcid(122): ([gen.doi(928), gen.doi(929)], [])})
        meta = sidecar(path)
        self.assertIs(meta["synthetic"], True)
        self.assertEqual(meta["kind"], "synthetic")
        self.assertEqual(meta["expected"]["record_count"], 2)
        self.assertEqual(meta["record_ids"], sorted(got))
        # the earlier validator rule, reproduced here only to show the disagreement
        records = parsers.ORCID_RECORD_RE.findall(text)
        self.assertEqual(len(records), 2)
        import xml.etree.ElementTree as ET

        for chunk, row in zip(records, meta["expected"]["records"]):
            self.assertEqual(got[row["orcid"]], (row["dois"], row["noncanonical"]))
            el = ET.fromstring(chunk)
            old_dois, old_nc = [], []
            for ext in el.iterfind(".//common:external-id", parsers.ORCID_NS):
                t = ext.find("common:external-id-type", parsers.ORCID_NS)
                v = ext.find("common:external-id-value", parsers.ORCID_NS)
                if parsers.java_strip(t.text or "") == "doi":
                    raw = v.text or ""
                    old_dois.append(parsers.normalize_doi(parsers.java_strip(raw)))
                    if old_dois[-1] != raw and "doi" not in old_nc:
                        old_nc.append("doi")
            self.assertEqual((sorted(old_dois), old_nc), (row["earlier_validator_rule"]["dois"], row["earlier_validator_rule"]["noncanonical"]), row["orcid"])
            self.assertNotEqual((sorted(old_dois), old_nc), (row["dois"], row["noncanonical"]), f"{row['orcid']}: the rules must disagree here")
        self.assertEqual(meta["expected"]["records"][0]["summary_only_dois"], [f"doi:{gen.doi(927)}"])
        note = (support.DATASETS_DIR / gen.SCHEMA_NOTE).read_text(encoding="utf-8")
        self.assertIn(f"## ORCID external-ID read rule (group level, case-insensitive type): `samples/{gen.EXTERNAL_ID_RULE_REL}`", note)

    def test_external_id_rule_numbers_are_distinct(self):
        used = {gen.CONFLICT_ORCID, 102, 103, 104, gen.LOWER_X_ORCID, gen.PREFIXED_DOI_ORCID, 191, 192, 193}
        self.assertEqual({gen.SUMMARY_ONLY_DOI_ORCID, gen.UPPER_TYPE_ORCID} & used, set())
        number = re.compile(r"scholarchain-synthetic-p4-([0-9]{4})")
        rule = set(number.findall((SAMPLES / gen.EXTERNAL_ID_RULE_REL).read_text(encoding="utf-8")))
        self.assertEqual(rule, {"0927", "0928", "0929"})
        for other in (ORCID_MALFORMED, ORCID_NONCANONICAL, *sorted(ORCID_DIR.rglob("*.xml"))):
            self.assertEqual(rule & set(number.findall(other.read_text(encoding="utf-8"))), set(), other)

    def test_canonical_records_report_no_noncanonical_namespace(self):
        for p in sorted(ORCID_DIR.rglob("*-summary.synthetic.xml")):
            self.assertEqual(parse("orcid", p).records[0]["noncanonical"], [], p)

    def test_parser_normalization_steps(self):
        self.assertEqual(parsers.normalize_bare_orcid("0000-0000-0001-119x"), "0000-0000-0001-119X")
        self.assertEqual(parsers.normalize_bare_orcid("0000-0000-0001-119X"), "0000-0000-0001-119X")
        self.assertIsNone(parsers.normalize_bare_orcid("0000-0000-0001-193x"))
        self.assertIsNone(parsers.normalize_bare_orcid("0000-0000-0001-1010"))
        self.assertIsNone(parsers.normalize_bare_orcid(None))
        self.assertFalse(parsers.orcid_is_valid("0000-0000-0001-119x"), "orcid_is_valid stays canonical-only")
        for raw in ("doi:10.5555/x", "DOI:10.5555/x", "https://doi.org/10.5555/x", "http://dx.doi.org/10.5555/x"):
            self.assertEqual(parsers.strip_doi_prefix(raw), "10.5555/x", raw)
        self.assertEqual(parsers.strip_doi_prefix("doi:doi:10.5555/x"), "doi:10.5555/x", "only one prefix is stripped")
        self.assertEqual(parsers.strip_doi_prefix("10.5555/x"), "10.5555/x")
        cr = parsers.parse_crossref_bytes(b'{"DOI": "doi:10.5555/scholarchain-synthetic-p4-0999", "title": ["Synthetic"], "author": [{"family": "Synthetic"}]}\n')
        self.assertEqual(([r["doi"] for r in cr.records], cr.problems), (["10.5555/scholarchain-synthetic-p4-0999"], []))


class OnlyInvalidOrcidFixtureTest(unittest.TestCase):
    """R4-MINOR-4: each malformed OpenAlex and Crossref fixture has one complete record whose only
    defect is an invalid author ORCID (a job keeps the work and reports the ORCID)."""

    def check(self, source, rel, required):
        path = SAMPLES / rel
        meta = sidecar(path)
        last_case = meta["cases"][-1]
        self.assertIn("only defect", last_case)
        line = path.read_text(encoding="utf-8").splitlines()[-1]
        rec = json.loads(line)
        for k in required:
            self.assertTrue(rec.get(k), f"{rel}: {k} must be present so the ORCID is the only defect")
        res = parse(source, path)
        last = [p for p in res.problems if p.location == f"line {len(meta['cases'])}"]
        self.assertEqual(len(last), 1)
        self.assertIn(".orcid", last[0].message.lower())
        self.assertIn("invalid", last[0].message)
        return rec

    def test_openalex(self):
        rec = self.check("openalex", "openalex/phase4/malformed/openalex-works-phase4.synthetic.malformed.jsonl", ("id", "doi", "title", "display_name", "publication_year", "authorships"))
        a = rec["authorships"][0]
        self.assertTrue(a["author"]["display_name"] and a["raw_author_name"] and a["author"]["id"])
        self.assertFalse(parsers.orcid_is_valid(a["author"]["orcid"].rsplit("/", 1)[1]))

    def test_crossref(self):
        rec = self.check("crossref", "crossref/phase4/malformed/crossref-works-phase4.synthetic.malformed.jsonl", ("DOI", "title", "type", "author", "issued"))
        a = rec["author"][0]
        self.assertTrue(a["family"] and a["given"])
        self.assertTrue(parsers.doi_syntax_ok(rec["DOI"]))
        self.assertFalse(parsers.orcid_is_valid(a["ORCID"].rsplit("/", 1)[1]))


class ExternalSourcesTest(unittest.TestCase):
    def setUp(self):
        self.oa = [json.loads(l) for l in OPENALEX.read_text(encoding="utf-8").splitlines()]
        self.cr = [json.loads(l) for l in CROSSREF.read_text(encoding="utf-8").splitlines()]
        self.orcid_files = sorted(ORCID_DIR.rglob("*-summary.synthetic.xml"))
        self.dblp = parse("dblp", DBLP_MAIN).records

    def test_parse_counts(self):
        for path, src in ((OPENALEX, "openalex"), (CROSSREF, "crossref")):
            res = parse(src, path)
            self.assertEqual(res.problems, [])
            self.assertEqual(len(res.records), sidecar(path)["expected"]["record_count"])
        side = json.loads((SAMPLES / "orcid/phase4/orcid-phase4.synthetic.provenance.json").read_text(encoding="utf-8"))
        ids = []
        for p in self.orcid_files:
            res = parse("orcid", p)
            self.assertEqual((len(res.records), res.problems), (1, []), p)
            ids.append(res.records[0]["orcid"])
        self.assertEqual(sorted(ids), sorted(side["record_ids"]))
        self.assertEqual(len(ids), side["expected"]["record_count"])

    def test_shared_dois_and_conflicting_titles(self):
        shared = gen.doi(3)
        self.assertIn(shared, {d for r in self.dblp for d in r["dois"]})
        self.assertIn(f"https://doi.org/{shared}", {r["doi"] for r in self.oa})
        self.assertIn(shared, {r["DOI"] for r in self.cr})
        orcid_dois = {d for p in self.orcid_files for d in parse("orcid", p).records[0]["dois"]}
        self.assertIn(shared, orcid_dois)
        conflict = gen.doi(2)
        titles = {r["title"].rstrip(".") for r in self.dblp if conflict in r["dois"]}
        titles |= {r["title"] for r in self.oa if r["doi"] == f"https://doi.org/{conflict}"}
        titles |= {r["title"][0] for r in self.cr if r["DOI"] == conflict}
        self.assertEqual(len(titles), 3, "the same DOI with three different titles")
        oa_dup = [r for r in self.oa if r["doi"] and r["doi"].lower().endswith(gen.doi(20))]
        self.assertEqual(len(oa_dup), 2)
        cr_dup = [r for r in self.cr if r["DOI"].lower() == gen.doi(22)]
        self.assertEqual(len(cr_dup), 2)

    def test_one_orcid_on_two_names_in_every_source(self):
        oid = gen.orcid(gen.CONFLICT_ORCID)
        oa_names = {a["author"]["display_name"] for r in self.oa for a in r["authorships"] if a["author"]["orcid"] == f"https://orcid.org/{oid}"}
        cr_names = {f"{a['given']} {a['family']}" for r in self.cr for a in r["author"] if a.get("ORCID") == f"https://orcid.org/{oid}"}
        self.assertEqual(oa_names, {"Synthetic Conflict-One", "Synthetic Conflict-Two"})
        self.assertEqual(cr_names, {"Synthetic Conflict-One", "Synthetic Conflict-Two"})

    def test_affiliations_topics_and_synthetic_abstracts_only(self):
        self.assertTrue(any(a["institutions"] and a["raw_affiliation_strings"] for r in self.oa for a in r["authorships"]))
        self.assertTrue(any(r["topics"] for r in self.oa))
        self.assertTrue(any(a["affiliation"] for r in self.cr for a in r["author"]))
        self.assertTrue(all(r["subject"] for r in self.cr))
        n = 0
        for r in self.oa:
            idx = r["abstract_inverted_index"]
            if idx:
                n += 1
                words = [""] * (1 + max(p for ps in idx.values() for p in ps))
                for w, ps in idx.items():
                    for p in ps:
                        words[p] = w
                self.assertTrue(" ".join(words).startswith("SYNTHETIC ABSTRACT"), r["id"])
        for r in self.cr:
            if "abstract" in r:
                n += 1
                self.assertTrue(r["abstract"].startswith("<jats:p>SYNTHETIC ABSTRACT"), r["DOI"])
        self.assertEqual(n, 6)

    def test_unsupported_and_semantic_scholar_style_identifiers(self):
        corpus = re.compile(r"^CorpusId:[0-9]+$")
        oa_ids = {k: v for r in self.oa for k, v in r["ids"].items()}
        self.assertRegex(oa_ids["semantic_scholar_style"], corpus)
        for k in ("mag", "pmid", "pmcid", "scholarchain_unknown_namespace"):
            self.assertIn(k, oa_ids)
        alt = [a for r in self.cr for a in r.get("alternative-id", [])]
        self.assertTrue(any(corpus.fullmatch(a) for a in alt))
        rel_types = {x["id-type"] for r in self.cr for v in r.get("relation", {}).values() for x in v}
        self.assertEqual(rel_types, {"arxiv", "uri"})
        xml = b"".join(p.read_bytes() for p in self.orcid_files)
        for t in (b"other-id", b"pmc", b"arxiv", b"scholarchain-unknown-type"):
            self.assertIn(b"<common:external-id-type>" + t + b"</common:external-id-type>", xml)
        self.assertRegex(xml.decode(), r"<common:external-id-value>CorpusId:[0-9]+</common:external-id-value>")
        self.assertRegex(gen.s2_sha(1), r"^[0-9a-f]{40}$")

    def test_nfd_name_in_orcid(self):
        recs = [parse("orcid", p).records[0] for p in self.orcid_files]
        nfd = [r for r in recs if r["given_names"] and unicodedata.normalize("NFC", r["given_names"]) != r["given_names"]]
        self.assertEqual(len(nfd), 1)
        self.assertEqual(unicodedata.normalize("NFC", nfd[0]["given_names"]), "Jürgen")



class SemanticScholarCandidateTest(unittest.TestCase):
    """P4-3: documentation-only evidence on the Semantic Scholar identifier namespace."""

    def candidate(self, m):
        return next(c for c in m["candidates"] if c["source_key"] == "semantic_scholar")

    def test_candidate_stays_unselected_and_records_its_evidence_status(self):
        m = support.load_manifest(MANIFEST)
        c = self.candidate(m)
        self.assertIs(c["selected"], False)
        self.assertNotIn("semantic_scholar", m["datasets"])
        self.assertTrue((support.DATASETS_DIR / c["schema_note"]).is_file())
        fact = c["identifier_formats"]
        self.assertIn(fact["status"], dslib.FACT_STATUSES)
        if fact["status"] != "verified":
            self.assertIn("Agent verification unavailable", fact["plan"])
            self.assertFalse((support.DATASETS_DIR / "evidence" / "semantic_scholar").exists())
        note = (support.DATASETS_DIR / c["schema_note"]).read_text(encoding="utf-8")
        for form in ("CorpusId:<id>", "DOI:<doi>", "ARXIV:<id>", "MAG:<id>", "ACL:<id>", "PMID:<id>", "PMCID:<id>", "URL:<url>"):
            self.assertIn(form, note)
        self.assertIn("agent verification unavailable", note.lower())

    def mutate(self, mutate) -> str:
        with support.copied_datasets_tree() as root:
            path = root / "dataset-manifest.yaml"
            m = copy.deepcopy(support.load_manifest(path))
            mutate(m)
            support.dump_yaml(m, path)
            out, err = io.StringIO(), io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                code = vm.main(["--manifest", str(path), "--datasets-root", str(root)])
        self.assertEqual(code, 1, out.getvalue())
        return err.getvalue()

    def test_verified_candidate_fact_needs_evidence_under_its_source_key(self):
        def mut(m):
            self.candidate(m)["identifier_formats"] = {
                "value": "x",
                "status": "verified",
                "evidence_url": "https://api.semanticscholar.org/graph/v1/swagger.json",
                "checked_on": "2026-11-07",
                "evidence": ["evidence/semantic_scholar/paper-id-formats.json"],
            }

        self.assertIn("evidence record not found: evidence/semantic_scholar/paper-id-formats.json", self.mutate(mut))

    def test_pending_candidate_fact_needs_a_plan(self):
        self.assertIn("pending_verification fact needs a plan", self.mutate(lambda m: self.candidate(m)["identifier_formats"].pop("plan")))

    def test_verified_fact_on_a_candidate_without_source_key_is_refused(self):
        def mut(m):
            c = next(c for c in m["candidates"] if c["source_key"] is None)
            c["fact"] = {"value": "x", "status": "verified", "evidence_url": "https://example.org/", "checked_on": "2026-11-07", "evidence": []}

        self.assertIn("needs an S1 source_key", self.mutate(mut))


if __name__ == "__main__":
    unittest.main()
