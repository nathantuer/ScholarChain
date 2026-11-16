"""Manifest validator tests: the real manifest passes and each kind of breakage is rejected."""

from __future__ import annotations

import builtins
import copy
import io
import json
import sys
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest import mock

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))

import support  # noqa: E402
import dslib  # noqa: E402
import validate_manifest as vm  # noqa: E402


def run_validator(*argv: str) -> tuple[int, str, str]:
    out, err = io.StringIO(), io.StringIO()
    with redirect_stdout(out), redirect_stderr(err):
        code = vm.main(list(argv))
    return code, out.getvalue(), err.getvalue()


class RealManifestTest(unittest.TestCase):
    def test_real_manifest_passes(self):
        code, out, err = run_validator("--manifest", str(support.DATASETS_DIR / "dataset-manifest.yaml"))
        self.assertEqual(code, 0, err)
        self.assertIn("manifest OK", out)
        self.assertIn("4 selected datasets", out)

    def test_real_manifest_selection_and_keys(self):
        m = support.load_manifest(support.DATASETS_DIR / "dataset-manifest.yaml")
        self.assertEqual(sorted(m["datasets"]), sorted(dslib.SELECTED_SOURCE_KEYS))
        names = {c["name"] for c in m["candidates"]}
        for expected in ("Semantic Scholar", "arXiv", "OpenCitations", "S2ORC", "Papers with Code"):
            self.assertTrue(any(expected in n for n in names), expected)
        for c in m["candidates"]:
            self.assertIs(c["selected"], False)

    def test_every_fact_has_an_allowed_status(self):
        m = support.load_manifest(support.DATASETS_DIR / "dataset-manifest.yaml")
        for key, e in m["datasets"].items():
            for fact in (e["license"], e["snapshot"], e["size"]["expected"], e["size"]["observed"], e["integrity"]["checksum"], e["schema_version"]):
                self.assertIn(fact["status"], dslib.FACT_STATUSES, key)
                if fact["status"] == "unresolved":
                    self.assertIsNone(fact["value"], key)

    def test_validator_help(self):
        out = io.StringIO()
        with redirect_stdout(out), self.assertRaises(SystemExit) as cm:
            vm.main(["--help"])
        self.assertEqual(cm.exception.code, 0)
        self.assertIn("raw_bucket", out.getvalue())


class BrokenManifestTest(unittest.TestCase):
    """Each test copies the datasets tree, breaks one thing, and expects a specific error."""

    def mutate_and_validate(self, mutate, expect_substring: str, mutate_tree=None):
        with support.copied_datasets_tree() as root:
            path = root / "dataset-manifest.yaml"
            m = support.load_manifest(path)
            m = copy.deepcopy(m)
            mutate(m)
            support.dump_yaml(m, path)
            if mutate_tree:
                mutate_tree(root)
            code, out, err = run_validator("--manifest", str(path), "--datasets-root", str(root))
        self.assertEqual(code, 1, f"expected rejection; stdout={out} stderr={err}")
        self.assertIn(expect_substring, err)
        return err

    def test_copied_tree_passes_unchanged(self):
        with support.copied_datasets_tree() as root:
            code, out, err = run_validator("--manifest", str(root / "dataset-manifest.yaml"), "--datasets-root", str(root))
        self.assertEqual(code, 0, err)

    def test_missing_required_field(self):
        self.mutate_and_validate(lambda m: m["datasets"]["dblp"].pop("privacy"), "missing required field privacy")

    def test_missing_linkage_fields(self):
        self.mutate_and_validate(lambda m: m["datasets"]["crossref"].pop("linkage_fields"), "missing required field linkage_fields")

    def test_bad_status(self):
        def mut(m):
            m["datasets"]["openalex"]["license"]["status"] = "probably"

        self.mutate_and_validate(mut, "status must be one of verified, pending_verification, unresolved")

    def test_unresolved_with_value_is_rejected(self):
        def mut(m):
            m["datasets"]["orcid"]["size"]["expected"]["value"] = 123

        self.mutate_and_validate(mut, "unresolved fact must have value null")

    def test_verified_without_evidence_is_rejected(self):
        def mut(m):
            del m["datasets"]["dblp"]["license"]["evidence_url"]

        self.mutate_and_validate(mut, "verified fact needs an https evidence_url")

    def test_pending_without_plan_is_rejected(self):
        def mut(m):
            del m["datasets"]["crossref"]["integrity"]["checksum"]["plan"]

        self.mutate_and_validate(mut, "pending_verification fact needs a plan")

    def test_literal_bucket_in_prefix(self):
        def mut(m):
            m["datasets"]["dblp"]["raw_prefix"] = "s3://scholarchain-raw/raw/dblp/snapshot={snapshot}/"

        err = self.mutate_and_validate(mut, "{raw_bucket} placeholder")
        self.assertIn("literal S3 bucket", err)

    def test_literal_bucket_anywhere(self):
        def mut(m):
            m["datasets"]["openalex"]["retrieval"]["notes"] = "copy from s3://some-bucket/data"

        self.mutate_and_validate(mut, "literal S3 bucket 's3://some-bucket'")

    def test_prefix_must_match_template(self):
        def mut(m):
            m["datasets"]["dblp"]["raw_prefix"] = "s3://{raw_bucket}/raw/dblp/{snapshot}/"

        self.mutate_and_validate(mut, "must equal the shared-contract S3 template")

    def test_http_url(self):
        def mut(m):
            m["datasets"]["dblp"]["documentation_urls"].append("http://dblp.org/xml/README.txt")

        self.mutate_and_validate(mut, "URLs must be https")

    def test_http_official_source(self):
        def mut(m):
            m["datasets"]["crossref"]["official_source"] = "http://www.crossref.org/"

        self.mutate_and_validate(mut, "official_source: must be an https URL")

    def test_checksum_mismatch_of_sample_bytes(self):
        def tree(root: Path):
            p = root / "samples/crossref/crossref-works.real.jsonl"
            p.write_bytes(p.read_bytes().replace(b"Shen", b"Shan", 1))

        self.mutate_and_validate(lambda m: None, "sha256 mismatch for samples/crossref/crossref-works.real.jsonl", tree)

    def test_checksum_mismatch_in_manifest(self):
        def mut(m):
            m["datasets"]["dblp"]["samples"][0]["sha256"] = "0" * 64

        self.mutate_and_validate(mut, "sha256 mismatch")

    def test_unknown_source_key(self):
        def mut(m):
            m["datasets"]["semanticscholar"] = copy.deepcopy(m["datasets"]["crossref"])

        self.mutate_and_validate(mut, "unknown source key 'semanticscholar'")

    def test_unselected_s1_key_under_datasets(self):
        def mut(m):
            e = copy.deepcopy(m["datasets"]["crossref"])
            e["source_type"] = "ARXIV"
            m["datasets"]["arxiv"] = e

        self.mutate_and_validate(mut, "not selected in Phase 3")

    def test_wrong_source_type(self):
        def mut(m):
            m["datasets"]["orcid"]["source_type"] = "Orcid"

        self.mutate_and_validate(mut, "must be 'ORCID' (shared contract S1)")

    def test_candidate_with_unknown_key(self):
        def mut(m):
            m["candidates"][0]["source_key"] = "s2"

        self.mutate_and_validate(mut, "unknown source key 's2'")

    def test_unknown_identifier_namespace(self):
        def mut(m):
            m["datasets"]["openalex"]["identifier_fields"]["mag"] = "ids.mag"

        self.mutate_and_validate(mut, "unknown namespace 'mag'")

    def test_missing_sample_file(self):
        self.mutate_and_validate(
            lambda m: None, "sample file not found", lambda root: (root / "samples/openalex/openalex-works.real.jsonl").unlink()
        )

    def test_unlisted_sample_file(self):
        self.mutate_and_validate(
            lambda m: None, "is not listed in the manifest", lambda root: (root / "samples/dblp/extra.real.xml").write_text("x")
        )

    def test_synthetic_label_required(self):
        def tree(root: Path):
            (root / "samples/dblp/dblp-persons.synthetic.xml").rename(root / "samples/dblp/dblp-persons.xml")

        def mut(m):
            for s in m["datasets"]["dblp"]["samples"]:
                if s["path"].endswith("dblp-persons.synthetic.xml"):
                    s["path"] = "samples/dblp/dblp-persons.xml"

        self.mutate_and_validate(mut, "must contain 'synthetic'", tree)

    def test_malformed_record_in_valid_sample(self):
        def tree(root: Path):
            p = root / "samples/crossref/crossref-works.real.jsonl"
            p.write_bytes(p.read_bytes() + b'{"title": ["no DOI"]}\n')

        err = self.mutate_and_validate(lambda m: None, "missing required field DOI", tree)
        self.assertIn("sha256 mismatch", err)

    def test_per_file_size_limit(self):
        def tree(root: Path):
            (root / "samples/dblp/malformed/dblp.synthetic.malformed.xml").write_bytes(b" " * (dslib.SAMPLE_FILE_MAX_BYTES + 1))

        self.mutate_and_validate(lambda m: None, "per-file limit", tree)

    def test_real_sample_needs_verified_license(self):
        def mut(m):
            m["datasets"]["openalex"]["samples"][0]["license"] = {"value": None, "status": "unresolved", "reason": "x"}

        self.mutate_and_validate(mut, "only under a verified license")

    def test_malformed_fixture_expected_count(self):
        def mut(m):
            for s in m["datasets"]["orcid"]["samples"]:
                if s["kind"] == "malformed":
                    s["expected_problem_count"] = 4

        self.mutate_and_validate(mut, "manifest expects 4")

    def test_manifest_version_required(self):
        self.mutate_and_validate(lambda m: m.pop("manifest_version"), "manifest_version: must be a positive integer")

    # --- M2: snapshot labels (shared contract S3a) -------------------------------------------

    def release(self, m, key, label):
        return next(r for r in m["datasets"][key]["snapshot_labels"]["releases"] if r["label"] == label)

    def test_label_with_colon_is_rejected(self):
        def mut(m):
            self.release(m, "openalex", "2026-10-14")["label"] = "run1:2026-10-14"

        self.mutate_and_validate(mut, "(S3a: no ':', spaces or '/')")

    def test_label_with_space_or_release_name_is_rejected(self):
        def mut(m):
            self.release(m, "orcid", "orcid-public-data-file-2026")["label"] = "ORCID Public Data File 2026"

        self.mutate_and_validate(mut, "does not match")

    def test_unresolved_is_not_a_label(self):
        def mut(m):
            self.release(m, "crossref", "2026-public-data-file")["label"] = "Unresolved"

        self.mutate_and_validate(mut, "'unresolved' is not a snapshot label")

    def test_release_name_label_must_be_a_slug(self):
        def mut(m):
            self.release(m, "orcid", "orcid-public-data-file-2026")["label"] = "ORCID_2026"

        self.mutate_and_validate(mut, "lower-case slug")

    def test_release_date_label_must_be_a_date(self):
        def mut(m):
            self.release(m, "openalex", "2026-10-14")["label"] = "2026-10-32"

        self.mutate_and_validate(mut, "not a calendar date")

    def test_api_label_must_carry_the_retrieval_date(self):
        def mut(m):
            self.release(m, "crossref", "api-2026-11-05")["retrieval_date"] = "2026-11-06"

        self.mutate_and_validate(mut, "'api-<retrieval date>'")

    def test_real_sample_label_is_never_null(self):
        def mut(m):
            m["datasets"]["openalex"]["samples"][0]["snapshot"] = {"label": None, "label_kind": "api"}

        self.mutate_and_validate(mut, "snapshot label must be a non-empty string")

    def test_real_sample_old_unresolved_snapshot_is_rejected(self):
        def mut(m):
            m["datasets"]["crossref"]["samples"][0]["snapshot"] = {"value": None, "status": "unresolved", "reason": "live API"}

        self.mutate_and_validate(mut, "snapshot label must be a non-empty string")

    def test_real_sample_label_must_be_in_the_mapping(self):
        def mut(m):
            m["datasets"]["crossref"]["samples"][0]["snapshot"] = {"label": "api-2026-11-05", "label_kind": "api"}
            m["datasets"]["crossref"]["snapshot_labels"]["releases"] = [
                r for r in m["datasets"]["crossref"]["snapshot_labels"]["releases"] if r["label"] != "api-2026-11-05"
            ]

        self.mutate_and_validate(mut, "is not in the dataset's snapshot_labels")

    def test_sidecar_label_must_match(self):
        def tree(root: Path):
            p = root / "samples/crossref/crossref-works.real.jsonl.provenance.json"
            p.write_text(p.read_text().replace('"label": "api-2026-11-05"', '"label": "api-2026-11-04"'))

        self.mutate_and_validate(lambda m: None, "sidecar snapshot label differs", tree)

    def test_unpinned_dataset_keeps_null_and_pinned_needs_value(self):
        def pinned_without_value(m):
            self.release(m, "openalex", "2026-10-14")["pinned"] = True

        self.mutate_and_validate(pinned_without_value, "but snapshot.value is null")

        def value_without_pin(m):
            m["datasets"]["openalex"]["snapshot"] = {"value": "2026-10-14", "status": "verified", "evidence_url": "https://openalex.s3.amazonaws.com/RELEASE_NOTES.txt", "checked_on": "2026-11-05", "evidence": ["evidence/openalex/latest-release.json"]}

        self.mutate_and_validate(value_without_pin, "must be the label of a pinned release")

    def test_snapshot_labels_required(self):
        self.mutate_and_validate(lambda m: m["datasets"]["dblp"].pop("snapshot_labels"), "missing required field snapshot_labels")

    # --- M7: evidence for verified facts ------------------------------------------------------

    def test_verified_fact_without_evidence_is_rejected(self):
        self.mutate_and_validate(lambda m: m["datasets"]["crossref"]["size"]["expected"].pop("evidence"), "verified fact needs evidence")

    def test_nested_verified_fact_without_evidence_is_rejected(self):
        self.mutate_and_validate(lambda m: m["datasets"]["dblp"]["snapshot"]["latest_release_observed"].pop("evidence"), "datasets.dblp.snapshot.latest_release_observed: verified fact needs evidence")

    def test_missing_evidence_file_is_rejected(self):
        self.mutate_and_validate(lambda m: None, "evidence record not found: evidence/dblp/publisher-md5.json", lambda root: (root / "evidence/dblp/publisher-md5.json").unlink())

    def test_evidence_of_another_source_is_rejected(self):
        def mut(m):
            m["datasets"]["dblp"]["integrity"]["checksum"]["evidence"] = ["evidence/openalex/license-cc0.json"]

        self.mutate_and_validate(mut, "evidence must be a path evidence/dblp/<id>.json")

    def test_evidence_url_must_match_the_fact(self):
        def mut(m):
            m["datasets"]["dblp"]["integrity"]["checksum"]["evidence"] = ["evidence/dblp/license-cc0.json"]

        self.mutate_and_validate(mut, "differs from the fact's evidence_url")

    def test_evidence_date_must_match_checked_on(self):
        def mut(m):
            m["datasets"]["openalex"]["license"]["checked_on"] = "2026-11-04"

        self.mutate_and_validate(mut, "differs from the fact's checked_on")

    def edit_evidence(self, rel, change):
        def tree(root: Path):
            p = root / rel
            rec = json.loads(p.read_text())
            change(rec)
            p.write_text(json.dumps(rec))

        return tree

    def test_long_excerpt_is_rejected(self):
        tree = self.edit_evidence("evidence/crossref/size-208-gb.json", lambda r: r.update(excerpt="x" * 301))
        self.mutate_and_validate(lambda m: None, "above 300 (no full copies", tree)

    def test_failed_status_and_bad_digest_are_rejected(self):
        tree = self.edit_evidence("evidence/crossref/size-208-gb.json", lambda r: r.update(http_status=403))
        self.mutate_and_validate(lambda m: None, "http_status must be a 2xx integer", tree)
        tree = self.edit_evidence("evidence/crossref/size-208-gb.json", lambda r: r["body"].update(sha256="abc"))
        self.mutate_and_validate(lambda m: None, "must record bytes and a lower-case hex sha256", tree)

    def test_unreferenced_evidence_file_is_rejected(self):
        def tree(root: Path):
            (root / "evidence/dblp/extra.json").write_text("{}")

        self.mutate_and_validate(lambda m: None, "not referenced by any verified fact: evidence/dblp/extra.json", tree)

    # --- N3, L3, L4, M5 -----------------------------------------------------------------------

    def test_one_license_wording_per_source(self):
        def mut(m):
            m["datasets"]["dblp"]["samples"][0]["license"] = dict(m["datasets"]["dblp"]["samples"][0]["license"], value="CC0 1.0")

        self.mutate_and_validate(mut, "must equal the dataset license value")

        def dataset_wording(m):
            m["datasets"]["dblp"]["license"]["value"] = "CC0 1.0 (secondary: ODC-BY 1.0)"

        self.mutate_and_validate(dataset_wording, "one wording used by fetch_sample.py")

    def test_sidecar_license_wording_must_match(self):
        def tree(root: Path):
            p = root / "samples/openalex/openalex-works.real.jsonl.provenance.json"
            p.write_text(p.read_text().replace('"name": "CC0 1.0 Universal"', '"name": "CC0"'))

        self.mutate_and_validate(lambda m: None, "sidecar license name must equal", tree)

    def test_full_command_url_must_be_in_full_urls(self):
        def mut(m):
            m["datasets"]["openalex"]["retrieval"]["full_command"] = "python3 -B datasets/scripts/fetch_sample.py full --source openalex --url https://openalex.s3.amazonaws.com/data/jsonl/works/part_0000.gz --out x --full-retrieval"

        self.mutate_and_validate(mut, "is not listed in full_urls (L3)")

    def test_sample_command_must_name_out(self):
        def mut(m):
            m["datasets"]["crossref"]["retrieval"]["sample_command"] = "python3 -B datasets/scripts/fetch_sample.py crossref --dois-from-dblp x"

        self.mutate_and_validate(mut, "must name --out (L4)")

    def test_staging_decision_must_be_recorded(self):
        self.mutate_and_validate(lambda m: m["retrieval_policy"].pop("full_retrieval_staging"), "must record the staging decision")


class RealManifestContentTest(unittest.TestCase):
    """Facts of the repaired manifest that the review asked for."""

    def setUp(self):
        self.m = support.load_manifest(support.DATASETS_DIR / "dataset-manifest.yaml")

    def test_every_committed_real_sample_has_an_s3a_label(self):
        for key, e in self.m["datasets"].items():
            for s in e["samples"]:
                if s["kind"] == "real":
                    self.assertIsNone(dslib.snapshot_label_problem(s["snapshot"]["label"]), s["path"])
                    side = json.loads((support.DATASETS_DIR / s["provenance"]).read_text())
                    self.assertEqual(side["snapshot"]["label"], s["snapshot"]["label"])

    def test_unpinned_releases_keep_null_snapshot(self):
        for key, e in self.m["datasets"].items():
            self.assertIsNone(e["snapshot"]["value"], key)
            self.assertEqual(e["snapshot"]["status"], "unresolved", key)
            self.assertFalse(any(r["pinned"] for r in e["snapshot_labels"]["releases"]), key)

    def test_staging_is_an_open_human_decision(self):
        self.assertEqual(self.m["retrieval_policy"]["full_retrieval_staging"]["status"], "open_human_decision")

    def test_no_cli_approval_root_documented(self):
        self.assertIn("No CLI flag or environment variable moves the approval root", self.m["retrieval_policy"]["approval_record"])

    def test_synthetic_orcid_risk_documented(self):
        self.assertIn("ISNI", self.m["datasets"]["orcid"]["synthetic_identifier_risk"])

    def test_privacy_text_matches_the_samples(self):
        """L2: the privacy text states what the real samples actually keep."""
        oa = [json.loads(line) for line in (support.DATASETS_DIR / "samples/openalex/openalex-works.real.jsonl").read_text().splitlines()]
        orcids = sum(1 for w in oa for a in w["authorships"] if a["author"].get("orcid"))
        raw_aff = sum(len(a.get("raw_affiliation_strings") or []) for w in oa for a in w["authorships"])
        text = " ".join(self.m["datasets"]["openalex"]["privacy"].split())
        self.assertIn(f"{orcids} real ORCID iDs", text)
        self.assertIn(f"{raw_aff} raw affiliation strings", text)
        self.assertIn("NOT minimized", text)
        cr = [json.loads(line) for line in (support.DATASETS_DIR / "samples/crossref/crossref-works.real.jsonl").read_text().splitlines()]
        self.assertEqual(sum(1 for w in cr for a in w.get("author", []) if a.get("ORCID")), 0)
        self.assertIn("no author carries an ORCID", " ".join(self.m["datasets"]["crossref"]["privacy"].split()))

    def test_openalex_schema_note_stores_the_bare_id(self):
        """M1: schemas/openalex.md says core stores the bare W... ID, not the URL form."""
        note = (support.DATASETS_DIR / "schemas/openalex.md").read_text(encoding="utf-8")
        row = next(line for line in note.splitlines() if line.startswith("| `sourceRecordIds`"))
        self.assertIn("bare ID", row)
        self.assertIn("CONTRACTS.md §2", row)
        for name in ("dblp", "crossref", "orcid", "openalex"):
            text = (support.DATASETS_DIR / f"schemas/{name}.md").read_text(encoding="utf-8")
            self.assertIn("Stored form in core (CONTRACTS.md §2)", text, name)

    def test_dblp_schema_note_documents_pid_source(self):
        """L9, scoped by the H1 audit (worksheet rows 7-10): the no-PID rule holds for the bulk XML only,
        and name equality is candidate name evidence, never an identity link."""
        note = (support.DATASETS_DIR / "schemas/dblp.md").read_text(encoding="utf-8")
        start = note.index("### Where a DBLP person PID comes from")
        section = note[start : note.index("\n## ", start)]
        # The rule is scoped to the bulk XML and backed by the DTD's attribute list and its own date.
        self.assertIn("scoped to the bulk XML", section)
        self.assertIn("**In the bulk XML, a publication mention carries no PID.**", section)
        self.assertIn('"Date of this DTD file: May 10, 2023"', section)
        self.assertIn("declares the `author` attributes `aux`, `bibtex`, `orcid`, `label` and `type`, all optional, and no `pid`", section)
        self.assertIn("evidence/dblp/dtd-author-attributes.json", section)
        self.assertIn("test_bulk_author_pid_is_never_emitted_as_a_pid", section)
        # In the bulk XML a PID is read only from a person record key under homepages/.
        self.assertIn("**In the bulk XML, a PID is read only from a person record's key.**", section)
        self.assertIn("`homepages/`", section)
        # The person-page export carries author/@pid and is named as out of scope.
        self.assertIn("**Out of scope: the person-page export.**", section)
        self.assertIn("https://dblp.org/pid/<pid>.xml", section)
        self.assertIn("Phase 3 does not parse it.", section)
        # Name equality is candidate evidence, not an identity link.
        self.assertIn("**Name-string equality is candidate name evidence, not an identity link.**", section)
        self.assertIn("It is not PID evidence", section)
        self.assertIn("suffixes are never stripped", section)
        # The superseded, unscoped claims are gone from the whole note.
        for old in ("The link is the exact name string", "linked by the exact name string", "A publication mention carries no PID"):
            self.assertNotIn(old, note, old)
        self.assertNotRegex(note, r"(?m)^- \*\*A publication mention carries no PID")


WORKSHEET = "docs/agent-runs/phase-03/h1-spot-check-worksheet.md"

# The manifest facts the human inspected, and the worksheet rows (status H) that record it.
EXPECTED_HUMAN_INSPECTED = {
    "datasets.dblp.license": {"1a", "1b"},
    "datasets.dblp.snapshot.latest_release_observed": {"2"},
    "datasets.dblp.format.bulk_author_attributes": {"7"},
    "datasets.dblp.format.bulk_person_key": {"7"},
    "datasets.dblp.schema_version.dtd_own_date": {"7"},
    "datasets.openalex.api_access": {"3a", "3b", "3c"},
    "datasets.openalex.size.expected": {"4"},
    "datasets.orcid.license": {"6"},
    "datasets.crossref.snapshot.latest_release_observed": {"5c", "5d"},
    "datasets.crossref.api_access": {"B3"},
    "datasets.crossref.size.expected": {"5a", "5b"},
}
# H rows with no manifest fact to annotate: 1c and 5e are new observations recorded only as prose;
# 8 and 10 describe the person-page export, which is out of Phase 3 scope (schemas/dblp.md).
H_ROWS_WITHOUT_A_FACT = {"1c", "5e", "8", "10"}


def _ref(row: str) -> str:
    return f"{WORKSHEET}#row-{row}"


class HumanInspectedRealManifestTest(unittest.TestCase):
    """The human_inspected annotations of the real manifest (Phase 3 dispatch 18)."""

    def setUp(self):
        self.m = support.load_manifest(support.DATASETS_DIR / "dataset-manifest.yaml")
        self.annotated = {}
        for where, d in vm._walk_dicts(self.m, "manifest"):
            if "human_inspected" in d:
                refs = d["human_inspected"]["reference"]
                self.annotated[where[len("manifest."):]] = (d, [refs] if isinstance(refs, str) else refs)
        self.rows = vm.worksheet_row_statuses(dslib.REPO_ROOT / WORKSHEET)

    def test_real_annotations_validate(self):
        rep = vm.validate(self.m, support.DATASETS_DIR.resolve())
        hi_errors = [e for e in rep.errors if "human_inspected" in e]
        self.assertEqual(hi_errors, [])
        self.assertIn(f"human_inspected: {len(EXPECTED_HUMAN_INSPECTED)} annotated facts", rep.notes)

    def test_annotations_are_on_exactly_the_expected_facts(self):
        got = {path: {r.rsplit("#row-", 1)[1] for r in refs} for path, (_, refs) in self.annotated.items()}
        self.assertEqual(got, EXPECTED_HUMAN_INSPECTED)
        for path, (d, refs) in self.annotated.items():
            self.assertEqual(d["status"], "verified", path)
            self.assertEqual(d["human_inspected"]["inspected_on"], "2026-11-06", path)
            for r in refs:
                self.assertTrue(r.startswith(WORKSHEET + "#row-"), r)

    def test_annotations_cover_every_h_row_that_has_a_fact(self):
        h_rows = {row for row, status in self.rows.items() if status.startswith("**H")}
        self.assertEqual(h_rows, {"1a", "1b", "1c", "2", "3a", "3b", "3c", "4", "5a", "5b", "5c", "5d", "5e", "6", "7", "8", "10", "B3"})
        referenced = set().union(*EXPECTED_HUMAN_INSPECTED.values())
        self.assertEqual(referenced, h_rows - H_ROWS_WITHOUT_A_FACT)
        for row in referenced:
            self.assertTrue(self.rows[row].startswith("**H"), row)

    def test_agent_only_and_unsupported_rows_are_never_referenced(self):
        self.assertEqual(self.rows["B1"], "**A only**")
        self.assertEqual(self.rows["B2"], "**A only**")
        self.assertFalse(self.rows["9"].startswith("**H"))
        all_refs = {r for _, refs in self.annotated.values() for r in refs}
        for row in ("B1", "B2", "9"):
            self.assertNotIn(_ref(row), all_refs, row)

    def test_b1_and_b2_facts_carry_no_annotation(self):
        openalex_license = self.m["datasets"]["openalex"]["license"]
        crossref_license = self.m["datasets"]["crossref"]["license"]
        # B1: OpenAlex LICENSE.txt; B2: Crossref retrieve-metadata license table. Both are agent-verified only.
        self.assertEqual(openalex_license["evidence_url"], "https://openalex.s3.amazonaws.com/LICENSE.txt")
        self.assertEqual(crossref_license["evidence_url"], "https://www.crossref.org/documentation/retrieve-metadata/")
        self.assertEqual(openalex_license["status"], "verified")
        self.assertEqual(crossref_license["status"], "verified")
        self.assertNotIn("human_inspected", openalex_license)
        self.assertNotIn("human_inspected", crossref_license)
        for path, (d, _) in self.annotated.items():
            self.assertNotIn(d.get("evidence_url"), (openalex_license["evidence_url"], crossref_license["evidence_url"]), path)


class HumanInspectedBrokenTest(unittest.TestCase):
    """Each test breaks one human_inspected annotation in a copied tree and expects a specific error."""

    mutate_and_validate = BrokenManifestTest.mutate_and_validate

    @staticmethod
    def _hi(m):
        return m["datasets"]["dblp"]["license"]["human_inspected"]

    def test_unchanged_copy_passes(self):
        with support.copied_datasets_tree() as root:
            code, out, err = run_validator("--manifest", str(root / "dataset-manifest.yaml"), "--datasets-root", str(root))
        self.assertEqual(code, 0, err)
        self.assertIn(f"note: human_inspected: {len(EXPECTED_HUMAN_INSPECTED)} annotated facts", out)

    def test_missing_inspected_on_is_rejected(self):
        self.mutate_and_validate(lambda m: self._hi(m).pop("inspected_on"), "datasets.dblp.license.human_inspected: must be a mapping with exactly the keys inspected_on and reference")

    def test_bare_on_key_is_rejected(self):
        def mut(m):
            hi = self._hi(m)
            hi["on"] = hi.pop("inspected_on")

        self.mutate_and_validate(mut, "must be a mapping with exactly the keys inspected_on and reference")

    def test_malformed_inspected_on_is_rejected(self):
        for bad, msg in (("06/11/2026", "must be YYYY-MM-DD, got '06/11/2026'"), ("2026-13-45", "is not a calendar date: '2026-13-45'"), (None, "must be YYYY-MM-DD, got None")):
            with self.subTest(bad=bad):
                self.mutate_and_validate(lambda m, bad=bad: self._hi(m).__setitem__("inspected_on", bad), f"human_inspected.inspected_on {msg}")

    def test_future_inspected_on_is_rejected(self):
        self.mutate_and_validate(lambda m: self._hi(m).__setitem__("inspected_on", "2999-01-01"), "inspected_on '2999-01-01' is in the future")

    def test_missing_reference_is_rejected(self):
        self.mutate_and_validate(lambda m: self._hi(m).pop("reference"), "datasets.dblp.license.human_inspected: must be a mapping with exactly the keys inspected_on and reference")

    def test_empty_reference_list_is_rejected(self):
        self.mutate_and_validate(lambda m: self._hi(m).__setitem__("reference", []), "reference must be a worksheet reference or a non-empty list of distinct ones")

    def test_duplicate_reference_is_rejected(self):
        self.mutate_and_validate(lambda m: self._hi(m).__setitem__("reference", [_ref("1a"), _ref("1a")]), "non-empty list of distinct ones")

    def test_malformed_reference_is_rejected(self):
        self.mutate_and_validate(lambda m: self._hi(m).__setitem__("reference", [f"{WORKSHEET}:row-1a"]), "must look like docs/agent-runs/phase-NN/<file>.md#row-<id>")

    def test_reference_to_missing_worksheet_is_rejected(self):
        ref = "docs/agent-runs/phase-03/no-such-worksheet.md#row-1a"
        self.mutate_and_validate(lambda m: self._hi(m).__setitem__("reference", [ref]), f"reference {ref!r}: worksheet not found under docs/agent-runs/")

    def test_reference_to_missing_row_is_rejected(self):
        self.mutate_and_validate(lambda m: self._hi(m).__setitem__("reference", [_ref("99")]), "row '99' not found in the worksheet")

    def test_reference_to_agent_only_row_is_rejected(self):
        def mut(m):
            m["datasets"]["openalex"]["license"]["human_inspected"] = {"inspected_on": "2026-11-06", "reference": [_ref("B1")]}

        self.mutate_and_validate(mut, "row 'B1' is not human-inspected (status '**A only**')")

    def test_reference_to_unsupported_row_is_rejected(self):
        self.mutate_and_validate(lambda m: self._hi(m).__setitem__("reference", [_ref("9")]), "row '9' is not human-inspected")

    def test_annotation_on_a_non_verified_fact_is_rejected(self):
        def mut(m):
            fact = m["datasets"]["crossref"]["integrity"]["checksum"]
            self.assertEqual(fact["status"], "pending_verification")
            fact["human_inspected"] = {"inspected_on": "2026-11-06", "reference": [_ref("5a")]}

        self.mutate_and_validate(mut, "datasets.crossref.integrity.checksum.human_inspected: may annotate only a verified fact, not one with status 'pending_verification'")

    def test_annotation_on_an_unresolved_fact_is_rejected(self):
        def mut(m):
            fact = m["datasets"]["orcid"]["size"]["expected"]
            self.assertEqual(fact["status"], "unresolved")
            fact["human_inspected"] = {"inspected_on": "2026-11-06", "reference": [_ref("6")]}

        self.mutate_and_validate(mut, "may annotate only a verified fact, not one with status 'unresolved'")

    def test_annotation_on_a_non_fact_is_rejected(self):
        def mut(m):
            m["datasets"]["dblp"]["retrieval"]["human_inspected"] = {"inspected_on": "2026-11-06", "reference": [_ref("7")]}

        self.mutate_and_validate(mut, "datasets.dblp.retrieval.human_inspected: may annotate only a fact")


class ManifestLoadingTest(unittest.TestCase):
    def test_missing_pyyaml_fails_clearly(self):
        real_import = builtins.__import__

        def fake_import(name, *a, **k):
            if name == "yaml":
                raise ImportError("No module named 'yaml'")
            return real_import(name, *a, **k)

        with mock.patch("builtins.__import__", side_effect=fake_import):
            code, out, err = run_validator("--manifest", str(support.DATASETS_DIR / "dataset-manifest.yaml"))
        self.assertEqual(code, 2)
        self.assertIn("PyYAML is required", err)
        self.assertIn("must not be pip-installed", err)

    def test_missing_manifest(self):
        code, out, err = run_validator("--manifest", "/nonexistent/dataset-manifest.yaml")
        self.assertEqual(code, 2)
        self.assertIn("manifest not found", err)

    def test_invalid_yaml(self):
        with support.copied_datasets_tree() as root:
            p = root / "dataset-manifest.yaml"
            p.write_text("datasets: [unclosed\n", encoding="utf-8")
            code, out, err = run_validator("--manifest", str(p), "--datasets-root", str(root))
        self.assertEqual(code, 2)
        self.assertIn("not valid YAML", err)


class SidecarRecordIdsEndToEndTest(unittest.TestCase):
    """Work order DS5, review R16 S6-NIT-3: the validator run on a copied tree reports a real
    sample's sidecar ``record_ids`` that differ from the sample, or that are not a list of strings.
    The sidecar is rewritten and its ``provenance_sha256`` updated, so only this check can fail."""

    SAMPLE = "samples/crossref/crossref-works.real.jsonl"

    def validate_with_record_ids(self, change):
        with support.copied_datasets_tree() as root:
            path = root / "dataset-manifest.yaml"
            m = support.load_manifest(path)
            entry = next(s for s in m["datasets"]["crossref"]["samples"] if s["path"] == self.SAMPLE)
            side_path = root / entry["provenance"]
            side = json.loads(side_path.read_text(encoding="utf-8"))
            side["record_ids"] = change(list(side["record_ids"]))
            side_path.write_text(json.dumps(side, indent=2) + "\n", encoding="utf-8")
            entry["provenance_sha256"] = dslib.sha256_file(side_path)
            support.dump_yaml(m, path)
            return run_validator("--manifest", str(path), "--datasets-root", str(root))

    def test_unchanged_ids_rewritten_still_pass(self):
        code, out, err = self.validate_with_record_ids(lambda ids: ids)
        self.assertEqual(code, 0, err)

    def test_case_variant_of_the_same_ids_passes(self):
        code, out, err = self.validate_with_record_ids(lambda ids: [i.upper() for i in ids])
        self.assertEqual(code, 0, err)

    def test_mismatched_ids_are_reported(self):
        for change in (
            lambda ids: ids[:-1] + ["10.5555/scholarchain-not-in-the-sample"],
            lambda ids: ids[:-1],
            lambda ids: ids + ids[:1],
            lambda ids: [],
        ):
            code, out, err = self.validate_with_record_ids(change)
            self.assertEqual(code, 1, out)
            self.assertIn("sidecar record_ids differ from the sample's records", err)
            self.assertNotIn("provenance_sha256 mismatch", err)

    def test_non_string_ids_are_reported(self):
        for change in (lambda ids: ids[:-1] + [10.5555], lambda ids: ids[:-1] + [None], lambda ids: {"ids": ids}, lambda ids: None, lambda ids: ",".join(ids)):
            code, out, err = self.validate_with_record_ids(change)
            self.assertEqual(code, 1, out)
            self.assertIn("sidecar record_ids must be a list of strings", err)
            self.assertNotIn("sidecar record_ids differ", err)


if __name__ == "__main__":
    unittest.main()
