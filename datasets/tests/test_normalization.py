"""Dataset-validator conformance to core CONTRACTS.md section 2 for the ``orcid`` and ``doi`` rows
(work order DS2: review R12 MINOR-1 and MINOR-2, review R12b NIT-A and NIT-B).

Every identifier below is synthetic (``0000-0000-0001-1NN?`` iDs with valid check characters,
``10.5555/...`` DOIs). No test touches the network.
"""

from __future__ import annotations

import json
import re
import sys
import unittest
from pathlib import Path

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))

import support  # noqa: E402
import make_phase4_fixtures as gen  # noqa: E402
import make_synthetic_samples as mss  # noqa: E402
import parsers  # noqa: E402

SAMPLES = support.DATASETS_DIR / "samples"
GOOD_X = "0000-0000-0001-119X"  # synthetic, check character X
GOOD_X_COMPACT = "000000000001119X"
GOOD_DIGIT = gen.orcid(120)  # 0000-0000-0001-1202
BAD_CHECK = "0000-0000-0001-1010"  # check character should be 8


def crossref(doi: str, orcid=None) -> parsers.ParseResult:
    author = {"given": "Synthetic", "family": "Author"}
    if orcid is not None:
        author["ORCID"] = orcid
    line = json.dumps({"DOI": doi, "title": ["Synthetic"], "author": [author]})
    return parsers.parse_crossref_bytes(line.encode("utf-8") + b"\n")


def openalex(doi_url, orcid=None) -> parsers.ParseResult:
    author = {"id": "https://openalex.org/A9999000000001", "display_name": "Synthetic Author", "orcid": orcid}
    obj = {"id": "https://openalex.org/W9999000000001", "doi": doi_url, "title": "Synthetic", "authorships": [{"author_position": "first", "author": author}]}
    return parsers.parse_openalex_bytes(json.dumps(obj).encode("utf-8") + b"\n")


def dblp(orcid: str, ee: str = "https://doi.org/10.5555/scholarchain-synthetic-ds2") -> parsers.ParseResult:
    xml = (
        '<?xml version="1.0" encoding="UTF-8"?>\n<dblp>\n<article mdate="2026-11-01" key="journals/synthds2/A1">'
        f'<author orcid="{orcid}">Synthetic Author</author><title>Synthetic.</title><year>2024</year><ee>{ee}</ee></article>\n</dblp>\n'
    )
    return parsers.parse_dblp_bytes(xml.encode("utf-8"))


def orcid_record(path: str, doi: str = "10.5555/scholarchain-synthetic-ds2", root=None) -> parsers.ParseResult:
    root = path if root is None else root
    xml = (
        f'<scholarchain-fixture {mss.NS_DECL}>\n<record:record path="/{root}">\n'
        f"  <common:orcid-identifier>\n    <common:path>{path}</common:path>\n  </common:orcid-identifier>\n"
        "  <activities:activities-summary><activities:works><activities:group><common:external-ids><common:external-id>"
        f"<common:external-id-type>doi</common:external-id-type><common:external-id-value>{doi}</common:external-id-value>"
        "</common:external-id></common:external-ids></activities:group></activities:works></activities:activities-summary>\n"
        "</record:record>\n</scholarchain-fixture>\n"
    )
    return parsers.parse_orcid_bytes(xml.encode("utf-8"))


def only(res: parsers.ParseResult) -> dict:
    assert res.problems == [], res.problems
    assert len(res.records) == 1, res.records
    return res.records[0]


class OrcidRuleTest(unittest.TestCase):
    """Each step of the core section 2 ``orcid`` rule (R12-MINOR-1)."""

    def test_strips_one_leading_prefix_case_insensitively(self):
        for prefix in ("https://orcid.org/", "http://orcid.org/", "orcid.org/", "HTTPS://ORCID.ORG/", "Http://Orcid.Org/", "ORCID.org/"):
            self.assertEqual(parsers.normalize_orcid(prefix + GOOD_X), GOOD_X, prefix)
        self.assertEqual(parsers.normalize_orcid(GOOD_X), GOOD_X, "no prefix")
        self.assertIsNone(parsers.normalize_orcid("https://orcid.org/https://orcid.org/" + GOOD_X), "only one prefix is stripped")
        self.assertIsNone(parsers.normalize_orcid("https://www.orcid.org/" + GOOD_X), "not a section 2 prefix")
        self.assertIsNone(parsers.normalize_orcid("orcid:" + GOOD_X), "not a section 2 prefix")

    def test_upper_cases_the_check_character(self):
        self.assertEqual(parsers.normalize_orcid(GOOD_X.lower()), GOOD_X)
        self.assertEqual(parsers.normalize_orcid("https://orcid.org/" + GOOD_X.lower()), GOOD_X)
        self.assertIsNone(parsers.normalize_orcid("0000-0000-0001-193x"), "x is still the wrong check character")

    def test_accepts_the_compact_form_and_renders_hyphenated(self):
        self.assertEqual(parsers.normalize_orcid(GOOD_X_COMPACT), GOOD_X)
        self.assertEqual(parsers.normalize_orcid(GOOD_X_COMPACT.lower()), GOOD_X)
        self.assertEqual(parsers.normalize_orcid("https://orcid.org/" + GOOD_X_COMPACT), GOOD_X)
        self.assertEqual(parsers.normalize_orcid(GOOD_DIGIT.replace("-", "")), GOOD_DIGIT)
        self.assertIsNone(parsers.normalize_orcid(BAD_CHECK.replace("-", "")), "compact form with a wrong check character")
        for bad in ("00000000000111 9X", "0000000000011-19X", "000000000001119", "000000000001119XX", "0000-00000001-119X", "0000-0000-0001-119X-"):
            self.assertIsNone(parsers.normalize_orcid(bad), bad)

    def test_verifies_the_mod_11_2_check_character(self):
        self.assertIsNone(parsers.normalize_orcid(BAD_CHECK))
        self.assertEqual(parsers.normalize_orcid("0000-0000-0001-1018"), "0000-0000-0001-1018")
        self.assertEqual(parsers.orcid_check_digit("000000000001119"), "X")

    def test_rejects_non_strings_and_non_ascii_digits(self):
        for bad in (None, 16, b"000000000001119X", "", "٠٠٠٠-0000-0001-119X", "0000-0000-0001-119Х"):
            self.assertIsNone(parsers.normalize_orcid(bad), repr(bad))

    def test_idempotent(self):
        for raw in (GOOD_X.lower(), GOOD_X_COMPACT, "https://orcid.org/" + GOOD_DIGIT):
            once = parsers.normalize_orcid(raw)
            self.assertEqual(parsers.normalize_orcid(once), once, raw)

    def test_ds1_name_is_the_same_rule(self):
        self.assertEqual(parsers.normalize_bare_orcid(GOOD_X_COMPACT), GOOD_X)
        self.assertEqual(parsers.normalize_bare_orcid("orcid.org/" + GOOD_X.lower()), GOOD_X)


class DoiRuleTest(unittest.TestCase):
    """The core section 2 ``doi`` rule: one prefix stripped, then lower-cased (R12-MINOR-2)."""

    def test_lower_cases_after_stripping_the_prefix(self):
        for raw in ("10.5555/ABC", "doi:10.5555/ABC", "DOI:10.5555/abc", "https://doi.org/10.5555/AbC", "HTTP://DX.DOI.ORG/10.5555/ABC", "10.5555/abc"):
            self.assertEqual(parsers.normalize_doi(raw), "10.5555/abc", raw)

    def test_invalid_stays_invalid(self):
        for bad in ("11.5555/ABC", "doi:doi:10.5555/ABC", "10.5555/A BC", "10.5555/ABC\n", None, 10):
            self.assertIsNone(parsers.normalize_doi(bad), repr(bad))

    def test_non_ascii_lower_casing_is_locale_independent(self):
        # Locale.ROOT: no Turkish dotless-i mapping; U+0130 lower-cases to i + U+0307 as in Java
        self.assertEqual(parsers.normalize_doi("10.5555/I"), "10.5555/i")
        self.assertEqual(parsers.normalize_doi("10.5555/İ"), "10.5555/i̇")
        self.assertEqual(parsers.normalize_doi("10.5555/ÉTÉ"), "10.5555/été")

    def test_idempotent(self):
        once = parsers.normalize_doi("https://doi.org/10.5555/ABC")
        self.assertEqual(parsers.normalize_doi(once), once)


class ParserNoncanonicalTest(unittest.TestCase):
    """Every place a parser reads an ORCID or a DOI applies the section 2 rule and lists the
    namespace in ``noncanonical`` when the raw value differs from the normal form."""

    def test_crossref_author_orcid_url_with_lower_case_x(self):
        rec = only(crossref("10.5555/scholarchain-synthetic-ds2", "https://orcid.org/" + GOOD_X.lower()))
        self.assertEqual(rec["authors"][0]["orcid"], GOOD_X)
        self.assertEqual(rec["noncanonical"], ["orcid"])

    def test_crossref_author_orcid_compact_bare_and_upper_case_host(self):
        for raw in ("https://orcid.org/" + GOOD_X_COMPACT, GOOD_X, "orcid.org/" + GOOD_X, "HTTPS://ORCID.ORG/" + GOOD_X):
            rec = only(crossref("10.5555/scholarchain-synthetic-ds2", raw))
            self.assertEqual((rec["authors"][0]["orcid"], rec["noncanonical"]), (GOOD_X, ["orcid"]), raw)

    def test_crossref_canonical_values_are_not_flagged(self):
        for raw in ("https://orcid.org/" + GOOD_X, "http://orcid.org/" + GOOD_X):
            rec = only(crossref("10.5555/scholarchain-synthetic-ds2", raw))
            self.assertEqual((rec["authors"][0]["orcid"], rec["noncanonical"]), (GOOD_X, []), raw)

    def test_crossref_invalid_author_orcid_is_still_a_problem(self):
        for raw in ("https://orcid.org/" + BAD_CHECK, "https://orcid.org/0000-0000-0001-193x", "https://example.org/" + GOOD_X):
            res = crossref("10.5555/scholarchain-synthetic-ds2", raw)
            self.assertEqual((res.records, len(res.problems)), ([], 1), raw)
            self.assertIn("invalid author[0].ORCID", res.problems[0].message)

    def test_crossref_upper_case_doi(self):
        rec = only(crossref("10.5555/SCHOLARCHAIN-SYNTHETIC-DS2"))
        self.assertEqual((rec["doi"], rec["noncanonical"]), ("10.5555/scholarchain-synthetic-ds2", ["doi"]))
        self.assertEqual(parsers.source_record_id("crossref", rec), "10.5555/scholarchain-synthetic-ds2")
        rec = only(crossref("doi:10.5555/SCHOLARCHAIN-SYNTHETIC-DS2", "https://orcid.org/" + GOOD_X.lower()))
        self.assertEqual((rec["doi"], rec["noncanonical"]), ("10.5555/scholarchain-synthetic-ds2", ["doi", "orcid"]))
        self.assertEqual(only(crossref("10.5555/scholarchain-synthetic-ds2"))["noncanonical"], [])

    def test_openalex_author_orcid_and_doi(self):
        rec = only(openalex("https://doi.org/10.5555/scholarchain-synthetic-ds2", "https://orcid.org/" + GOOD_X.lower()))
        self.assertEqual((rec["authors"][0]["orcid"], rec["noncanonical"]), (GOOD_X, ["orcid"]))
        rec = only(openalex("https://doi.org/10.5555/SCHOLARCHAIN-SYNTHETIC-DS2", "https://orcid.org/" + GOOD_X_COMPACT))
        self.assertEqual((rec["doi"], rec["authors"][0]["orcid"], rec["noncanonical"]), ("10.5555/scholarchain-synthetic-ds2", GOOD_X, ["doi", "orcid"]))
        rec = only(openalex("https://doi.org/10.5555/scholarchain-synthetic-ds2", "https://orcid.org/" + GOOD_X))
        self.assertEqual(rec["noncanonical"], [])
        res = openalex("https://doi.org/10.5555/scholarchain-synthetic-ds2", "https://orcid.org/" + BAD_CHECK)
        self.assertEqual((res.records, len(res.problems)), ([], 1))

    def test_dblp_orcid_attribute_and_ee_doi(self):
        rec = only(dblp(GOOD_X.lower()))
        self.assertEqual((rec["authors"][0]["orcid"], rec["noncanonical"]), (GOOD_X, ["orcid"]))
        rec = only(dblp(GOOD_X_COMPACT, "https://doi.org/10.5555/SCHOLARCHAIN-SYNTHETIC-DS2"))
        self.assertEqual((rec["authors"][0]["orcid"], rec["dois"], rec["noncanonical"]), (GOOD_X, ["10.5555/scholarchain-synthetic-ds2"], ["doi", "orcid"]))
        self.assertEqual(rec["ee"], ["https://doi.org/10.5555/SCHOLARCHAIN-SYNTHETIC-DS2"], "ee links stay as written")
        self.assertEqual(only(dblp(GOOD_X))["noncanonical"], [])
        res = dblp(BAD_CHECK)
        self.assertEqual((res.records, len(res.problems)), ([], 1))
        self.assertIn("invalid ORCID attribute", res.problems[0].message)

    def test_orcid_record_path_forms(self):
        for raw, flagged in ((GOOD_X, []), (GOOD_X.lower(), ["orcid"]), (GOOD_X_COMPACT, ["orcid"]), ("https://orcid.org/" + GOOD_X, ["orcid"])):
            rec = only(orcid_record(raw))
            self.assertEqual((rec["orcid"], rec["noncanonical"]), (GOOD_X, flagged), raw)
        res = orcid_record(BAD_CHECK)
        self.assertEqual((res.records, len(res.problems)), ([], 1))

    def test_orcid_record_upper_case_work_doi(self):
        rec = only(orcid_record(GOOD_X, "10.5555/SCHOLARCHAIN-SYNTHETIC-DS2"))
        self.assertEqual((rec["dois"], rec["noncanonical"]), (["10.5555/scholarchain-synthetic-ds2"], ["doi"]))
        rec = only(orcid_record(GOOD_X.lower(), "DOI:10.5555/Scholarchain-Synthetic-DS2"))
        self.assertEqual((rec["dois"], rec["noncanonical"]), (["10.5555/scholarchain-synthetic-ds2"], ["doi", "orcid"]))


DOI_DS3 = "10.5555/scholarchain-synthetic-ds3"
# Characters core never strips (not Java Character.isWhitespace) but Python's str.strip does.
NOT_STRIPPED = {"NBSP U+00A0": "\u00a0", "FIGURE SPACE U+2007": "\u2007", "NARROW NBSP U+202F": "\u202f", "NEL U+0085": "\u0085"}
# Java Character.isWhitespace characters that are legal in XML 1.0 text.
STRIPPED = {"space": " ", "tab": "\t", "line feed": "\n", "EM SPACE U+2003": "\u2003", "IDEOGRAPHIC SPACE U+3000": "\u3000"}


class SurroundingWhitespaceTest(unittest.TestCase):
    """Work order DS3, R13b M1 and NIT-2: read paths strip only Java ``Character.isWhitespace``
    (``java_strip``, XML element text) or nothing (attributes, JSON strings), as core's
    ``String.strip`` plus the section 2.0 rejection set; a stripped value is non-canonical."""

    def test_java_strip_matches_java_is_whitespace(self):
        for name, ch in STRIPPED.items():
            self.assertEqual(parsers.java_strip(ch + "x" + ch + ch), "x", name)
        for name, ch in NOT_STRIPPED.items():
            self.assertEqual(parsers.java_strip(ch + "x" + ch), ch + "x" + ch, name)
            self.assertNotEqual((ch + "x" + ch).strip(), ch + "x" + ch, f"{name}: Python str.strip would remove it")
        for ch in "\x1c\x1d\x1e\x1f\u1680\u2000\u2006\u2008\u200a\u2028\u2029\u205f":
            self.assertEqual(parsers.java_strip(ch + "x"), "x", hex(ord(ch)))
        for ch in "\u200b\u180e\ufeff\x00\x7f":  # not Java whitespace
            self.assertEqual(parsers.java_strip(ch + "x"), ch + "x", hex(ord(ch)))
        self.assertEqual(parsers.java_strip(" \t "), "")

    def test_orcid_path_ascii_whitespace_is_stripped_and_noncanonical(self):
        for name, ch in STRIPPED.items():
            rec = only(orcid_record(ch + GOOD_X + ch, root=GOOD_X))
            self.assertEqual((rec["orcid"], rec["noncanonical"]), (GOOD_X, ["orcid"]), name)
        self.assertEqual(parsers.source_record_id("orcid", only(orcid_record(" " + GOOD_X + " ", root=GOOD_X))), GOOD_X)

    def test_orcid_path_with_nbsp_class_character_is_rejected(self):
        for name, ch in NOT_STRIPPED.items():
            for raw in (ch + GOOD_X, GOOD_X + ch, " " + GOOD_X + ch + " "):
                res = orcid_record(raw, root=GOOD_X)
                self.assertEqual((res.records, len(res.problems)), ([], 1), f"{name} {raw!r}")
                self.assertIn("invalid ORCID iD", res.problems[0].message)

    def test_orcid_work_doi_ascii_whitespace_is_stripped_and_noncanonical(self):
        for name, ch in STRIPPED.items():
            rec = only(orcid_record(GOOD_X, ch + DOI_DS3 + ch))
            self.assertEqual((rec["dois"], rec["noncanonical"]), ([DOI_DS3], ["doi"]), name)
        self.assertEqual(only(orcid_record(GOOD_X, DOI_DS3))["noncanonical"], [])

    def test_orcid_work_doi_with_nbsp_class_character_is_rejected(self):
        for name, ch in NOT_STRIPPED.items():
            for raw in (ch + DOI_DS3, DOI_DS3 + ch, " " + DOI_DS3 + ch + "\n"):
                res = orcid_record(GOOD_X, raw)
                self.assertEqual((res.records, len(res.problems)), ([], 1), f"{name} {raw!r}")
                self.assertIn("malformed work DOI", res.problems[0].message)
                self.assertIsNone(parsers.normalize_doi(parsers.java_strip(raw)), name)

    def test_dblp_ee_ascii_whitespace_is_stripped_and_noncanonical(self):
        url = "https://doi.org/" + DOI_DS3
        for name, ch in STRIPPED.items():
            rec = only(dblp(GOOD_X, ch + url + ch))
            self.assertEqual((rec["dois"], rec["noncanonical"], rec["ee"]), ([DOI_DS3], ["doi"], [url]), name)
        self.assertEqual(only(dblp(GOOD_X, url))["noncanonical"], [])

    def test_dblp_ee_with_nbsp_class_character_yields_no_doi(self):
        url = "https://doi.org/" + DOI_DS3
        for name, ch in NOT_STRIPPED.items():
            for raw in (ch + url, url + ch, " " + url + ch + " "):
                rec = only(dblp(GOOD_X, raw))  # a non-DOI ee is not a defect of the record
                self.assertEqual((rec["dois"], rec["noncanonical"]), ([], []), f"{name} {raw!r}")
                self.assertEqual(rec["ee"], [parsers.java_strip(raw)], "the ee keeps the unstripped character")

    def test_dblp_orcid_attribute_is_not_stripped(self):
        res = dblp(" " + GOOD_X)
        self.assertEqual((res.records, len(res.problems)), ([], 1))
        self.assertIn("invalid ORCID attribute", res.problems[0].message)
        for name, ch in NOT_STRIPPED.items():
            res = dblp(GOOD_X + ch)
            self.assertEqual((res.records, len(res.problems)), ([], 1), name)

    def test_json_fields_are_not_stripped(self):
        for ch in list(STRIPPED.values()) + list(NOT_STRIPPED.values()):
            for res in (
                crossref(DOI_DS3 + ch),
                crossref(ch + DOI_DS3),
                crossref(DOI_DS3, "https://orcid.org/" + GOOD_X + ch),
                openalex("https://doi.org/" + DOI_DS3 + ch),
                openalex(ch + "https://doi.org/" + DOI_DS3),
                openalex("https://doi.org/" + DOI_DS3, ch + "https://orcid.org/" + GOOD_X),
            ):
                self.assertEqual((res.records, len(res.problems)), ([], 1), repr(ch))

    def test_doi_url_carriers_are_canonical_in_dblp_ee_and_openalex_doi(self):
        for carrier in parsers.DOI_URL_CARRIERS:
            rec = only(dblp(GOOD_X, carrier + DOI_DS3))
            self.assertEqual((rec["dois"], rec["noncanonical"]), ([DOI_DS3], []), carrier)
            rec = only(openalex(carrier + DOI_DS3))
            self.assertEqual((rec["doi"], rec["noncanonical"]), (DOI_DS3, []), carrier)
        for carrier in ("HTTP://DOI.ORG/", "http://DX.doi.org/", "Https://doi.org/"):
            self.assertEqual(only(dblp(GOOD_X, carrier + DOI_DS3))["noncanonical"], ["doi"], carrier)
            self.assertEqual(only(openalex(carrier + DOI_DS3))["noncanonical"], ["doi"], carrier)


# Java Character.isWhitespace, spelled out from the Java SE API (R14-NIT-1): U+0009-U+000D,
# U+001C-U+001F, and the SPACE_SEPARATOR, LINE_SEPARATOR, PARAGRAPH_SEPARATOR characters except the
# non-breaking U+00A0, U+2007, U+202F. 25 characters in the BMP (none outside it).
JAVA_IS_WHITESPACE_25 = (
    [chr(c) for c in range(0x09, 0x0E)]
    + [chr(c) for c in range(0x1C, 0x20)]
    + [" ", "\u1680"]
    + [chr(c) for c in range(0x2000, 0x2007)]
    + [chr(c) for c in range(0x2008, 0x200B)]
    + ["\u2028", "\u2029", "\u205f", "\u3000"]
)


class JavaWhitespaceSetTest(unittest.TestCase):
    """R14-NIT-1: ``JAVA_WHITESPACE`` and ``java_strip`` against the full 25-character set."""

    def test_set_is_exactly_the_25_java_whitespace_characters(self):
        self.assertEqual(len(JAVA_IS_WHITESPACE_25), 25)
        self.assertEqual(len(set(JAVA_IS_WHITESPACE_25)), 25)
        self.assertEqual(parsers.JAVA_WHITESPACE, frozenset(JAVA_IS_WHITESPACE_25))

    def test_java_strip_removes_each_of_the_25_at_both_ends(self):
        for ch in JAVA_IS_WHITESPACE_25:
            self.assertEqual(parsers.java_strip(ch + "x" + ch), "x", hex(ord(ch)))
            self.assertEqual(parsers.java_strip(ch * 3 + "x y" + ch * 2), "x y", hex(ord(ch)))
            self.assertEqual(parsers.java_strip("x" + ch + "y"), "x" + ch + "y", f"{hex(ord(ch))}: inner characters stay")
        everything = "".join(JAVA_IS_WHITESPACE_25)
        self.assertEqual(parsers.java_strip(everything + DOI_DS3 + everything[::-1]), DOI_DS3)
        self.assertEqual(parsers.java_strip(everything), "")

    def test_no_other_bmp_character_is_stripped(self):
        """Every BMP code point outside the 25 stays, including the Python-only strip characters
        (U+00A0, U+2007, U+202F, U+0085, U+180E, U+200B, U+FEFF)."""
        java = set(JAVA_IS_WHITESPACE_25)
        for cp in range(0x10000):
            ch = chr(cp)
            if ch not in java:
                self.assertEqual(parsers.java_strip(ch + "x" + ch), ch + "x" + ch, hex(cp))

    def test_unicode_categories_agree_with_the_spelled_out_set(self):
        """Cross-check of the spelled-out list against Python's Unicode database (Zs, Zl, Zp minus
        the three non-breaking spaces, plus the two control ranges)."""
        import unicodedata

        derived = {chr(c) for c in range(0x10000) if (unicodedata.category(chr(c)) in ("Zs", "Zl", "Zp") and c not in (0x00A0, 0x2007, 0x202F)) or 0x09 <= c <= 0x0D or 0x1C <= c <= 0x1F}
        self.assertEqual(derived, set(JAVA_IS_WHITESPACE_25))


def orcid_xml(activities_inner: str, path: str = GOOD_X) -> parsers.ParseResult:
    """One ORCID record with the given ``activities:activities-summary`` content."""
    xml = (
        f'<scholarchain-fixture {mss.NS_DECL}>\n<record:record path="/{path}">\n'
        f"  <common:orcid-identifier>\n    <common:path>{path}</common:path>\n  </common:orcid-identifier>\n"
        f"  <activities:activities-summary>{activities_inner}</activities:activities-summary>\n"
        "</record:record>\n</scholarchain-fixture>\n"
    )
    return parsers.parse_orcid_bytes(xml.encode("utf-8"))


def ext_id(t: str, v: str) -> str:
    return f"<common:external-id><common:external-id-type>{t}</common:external-id-type><common:external-id-value>{v}</common:external-id-value></common:external-id>"


def group(group_ids: str = "", summary_ids: str = "") -> str:
    summary = f"<common:external-ids>{summary_ids}</common:external-ids>" if summary_ids else ""
    return (
        f"<activities:group><common:external-ids>{group_ids}</common:external-ids>"
        f"<work:work-summary put-code=\"1\"><work:title><common:title>Synthetic</common:title></work:title>{summary}</work:work-summary></activities:group>"
    )


def works(*groups: str) -> str:
    return "<activities:works>" + "".join(groups) + "</activities:works>"


class OrcidExternalIdRuleTest(unittest.TestCase):
    """Work order DS4 (human decision HP1-3, Hadoop's rule is the reference): only group-level
    external IDs are read, and the type is stripped and matched case-insensitively."""

    def test_group_level_doi_is_read(self):
        rec = only(orcid_xml(works(group(ext_id("doi", DOI_DS3)))))
        self.assertEqual((rec["dois"], rec["noncanonical"]), ([DOI_DS3], []))

    def test_doi_only_inside_a_work_summary_is_not_read(self):
        rec = only(orcid_xml(works(group(ext_id("arxiv", "2601.99927"), ext_id("doi", DOI_DS3)))))
        self.assertEqual((rec["dois"], rec["noncanonical"]), ([], []))

    def test_noncanonical_summary_doi_is_not_flagged(self):
        rec = only(orcid_xml(works(group(ext_id("doi", DOI_DS3), ext_id("doi", "doi:" + DOI_DS3.upper())))))
        self.assertEqual((rec["dois"], rec["noncanonical"]), ([DOI_DS3], []))

    def test_malformed_summary_doi_is_not_a_problem(self):
        rec = only(orcid_xml(works(group(ext_id("doi", DOI_DS3), ext_id("doi", "not-a-doi")))))
        self.assertEqual(rec["dois"], [DOI_DS3])

    def test_malformed_group_level_doi_is_still_a_problem(self):
        res = orcid_xml(works(group(ext_id("DOI", "not-a-doi"))))
        self.assertEqual((res.records, len(res.problems)), ([], 1))
        self.assertIn("malformed work DOI", res.problems[0].message)

    def test_noncanonical_group_level_doi_is_still_flagged(self):
        rec = only(orcid_xml(works(group(ext_id("Doi", "doi:" + DOI_DS3)))))
        self.assertEqual((rec["dois"], rec["noncanonical"]), ([DOI_DS3], ["doi"]))

    def test_external_ids_at_other_depths_are_not_read(self):
        stray = f"<common:external-ids>{ext_id('doi', 'not-a-doi')}</common:external-ids>"
        for inner in (
            stray + works(group(ext_id("doi", DOI_DS3))),  # directly under activities-summary
            works(group(ext_id("doi", DOI_DS3))).replace("<activities:works>", "<activities:works>" + stray),  # directly under works
            works(group(ext_id("doi", DOI_DS3))).replace("<activities:group>", "<activities:group>" + ext_id("doi", "not-a-doi")),  # bare, not under external-ids
        ):
            rec = only(orcid_xml(inner))
            self.assertEqual(rec["dois"], [DOI_DS3], inner)

    def test_type_is_matched_case_insensitively_after_java_strip(self):
        for t in ("doi", "DOI", "Doi", "dOi", " DOI ", "\tdoi\n", "\u3000Doi\u2003"):
            rec = only(orcid_xml(works(group(ext_id(t, DOI_DS3)))))
            self.assertEqual(rec["dois"], [DOI_DS3], repr(t))
            self.assertTrue(parsers.orcid_external_id_type_is_doi(t), repr(t))

    def test_other_types_and_look_alikes_are_not_doi(self):
        # U+0130 and U+0131 do not lower-case to i under Java toLowerCase(Locale.ROOT) or Python
        # str.lower; U+00A0 is not stripped; doi-like words are other types.
        for t in ("doİ", "doı", "DOİ", "\xa0doi", "doi\xa0", "dois", "d oi", "", None, "arxiv", "other-id"):
            self.assertFalse(parsers.orcid_external_id_type_is_doi(t), repr(t))
        rec = only(orcid_xml(works(group(ext_id("doı", "not-a-doi")))))
        self.assertEqual(rec["dois"], [])

    def test_several_groups_each_read_at_group_level(self):
        rec = only(orcid_xml(works(group(ext_id("DOI", DOI_DS3)), group(ext_id("arxiv", "2601.99927"), ext_id("doi", "10.5555/scholarchain-synthetic-ds4")))))
        self.assertEqual(rec["dois"], [DOI_DS3])


def orcid_root_path_xml(root_attr: str, path: str = GOOD_X) -> parsers.ParseResult:
    """One ORCID record whose ``record:record`` ``path`` attribute is exactly ``root_attr``."""
    xml = (
        f'<scholarchain-fixture {mss.NS_DECL}>\n<record:record path="{root_attr}">\n'
        f"  <common:orcid-identifier>\n    <common:path>{path}</common:path>\n  </common:orcid-identifier>\n"
        "</record:record>\n</scholarchain-fixture>\n"
    )
    return parsers.parse_orcid_bytes(xml.encode("utf-8"))


class OrcidEveryCoreNamespaceTest(unittest.TestCase):
    """Work order DS5, review R16 S6-MINOR-1: as Hadoop (``OrcidNormalizer``, ``ExternalIds.normalize``
    per core namespace), a group-level external ID in any core namespace whose value differs from
    its core section 2 normal form is non-canonical in that namespace. An invalid value outside
    ``doi`` is no problem (Hadoop keeps it as INVALID_FOR_NAMESPACE); an invalid ``doi`` still is."""

    def flagged(self, t: str, v: str) -> list:
        return only(orcid_xml(works(group(ext_id(t, v)))))["noncanonical"]

    def test_arxiv_prefixed_value_is_noncanonical(self):
        for v in ("arXiv:2601.99927", "ARXIV:2601.99927", "https://arxiv.org/abs/2601.99927", "arxıv:2601.99927", "2601.99927v2", " 2601.99927"):
            self.assertEqual(self.flagged("arxiv", v), ["arxiv"], repr(v))
        self.assertEqual(self.flagged("arXiv", "arXiv:hep-th/9901001v3"), ["arxiv"], "type matched case-insensitively")

    def test_canonical_values_are_not_flagged(self):
        for t, v in (("arxiv", "2601.99927"), ("arxiv", "hep-th/9901001"), ("openalex", "W99990000000004"), ("orcid", GOOD_X), ("dblp", "conf/synthp4/Rec1"), ("dblp-pid", "99/9999-1")):
            self.assertEqual(self.flagged(t, v), [], (t, v))

    def test_other_core_namespaces_are_flagged_in_their_own_namespace(self):
        cases = (
            ("openalex", "w99990000000004", "openalex"),
            ("OpenAlex", "https://openalex.org/W99990000000004", "openalex"),
            ("orcid", GOOD_X.replace("X", "x"), "orcid"),
            ("orcid", "https://orcid.org/" + GOOD_X, "orcid"),
            ("orcid", GOOD_X_COMPACT, "orcid"),
            ("dblp", " conf/synthp4/Rec1 ", "dblp"),
            ("dblp-pid", "99/9999-1\n", "dblp-pid"),
        )
        for t, v, ns in cases:
            self.assertEqual(self.flagged(t, v), [ns], (t, v))

    def test_invalid_value_outside_doi_is_not_a_problem(self):
        for t, v in (("arxiv", "not-arxiv"), ("arxiv", "2601.999"), ("openalex", "W012"), ("openalex", "X1"), ("orcid", "0000-0000-0001-1010"), ("dblp", "noslash"), ("dblp-pid", "a//b")):
            res = orcid_xml(works(group(ext_id(t, v))))
            self.assertEqual(res.problems, [], (t, v))
            self.assertEqual((len(res.records), res.records[0]["noncanonical"], res.records[0]["dois"]), (1, [], []), (t, v))

    def test_several_namespaces_are_listed_once_each_and_sorted(self):
        rec = only(orcid_xml(works(group(ext_id("arxiv", "arXiv:2601.99927") + ext_id("doi", "doi:" + DOI_DS3)), group(ext_id("arxiv", "arXiv:2601.99928") + ext_id("openalex", "w1")))))
        self.assertEqual((rec["dois"], rec["noncanonical"]), ([DOI_DS3], ["arxiv", "doi", "openalex"]))

    def test_summary_level_noncanonical_arxiv_is_not_flagged(self):
        rec = only(orcid_xml(works(group(ext_id("arxiv", "2601.99927"), ext_id("arxiv", "arXiv:2601.99927")))))
        self.assertEqual(rec["noncanonical"], [])

    def test_unsupported_types_are_ignored(self):
        for t in ("other-id", "pmc", "arxiv-id", "dblp pid", "openalex-w"):
            self.assertEqual(self.flagged(t, "arXiv:2601.99927"), [], t)

    def test_core_rules_per_namespace(self):
        self.assertEqual(parsers.normalize_arxiv("arXiv:hep-th/9901001v3"), "hep-th/9901001")
        self.assertEqual(parsers.normalize_arxiv("math.GT/0309136"), "math.GT/0309136")
        self.assertEqual(parsers.normalize_arxiv("http://ARXIV.ORG/abs/2601.9992"), "2601.9992")
        for bad in ("2601.999", "2601.99927\n", "arXiv:arXiv:2601.99927", "HEP-TH/9901001", "2601.99927v", None, 2601.99927):
            self.assertIsNone(parsers.normalize_arxiv(bad), repr(bad))
        self.assertEqual(parsers.normalize_openalex("w1"), "W1")
        self.assertEqual(parsers.normalize_openalex("HTTPS://OPENALEX.ORG/a12"), "A12")
        self.assertEqual(parsers.normalize_openalex("ſ1"), "S1", "Java Character.toUpperCase(U+017F) is S")
        for bad in ("W01", "X1", "W", "", "W1 ", "ß1", None):
            self.assertIsNone(parsers.normalize_openalex(bad), repr(bad))
        self.assertEqual(parsers.normalize_dblp_key("conf/X/Y"), "conf/X/Y")
        for bad in ("a", "a/", "/a", "a//b", "a /b", "a/é", None):
            self.assertIsNone(parsers.normalize_dblp_key(bad), repr(bad))
        self.assertEqual(set(parsers.CORE_NAMESPACE_NORMALIZERS), {"dblp", "dblp-pid", "doi", "openalex", "orcid", "arxiv"})


class OrcidBlankExternalIdTest(unittest.TestCase):
    """Work order DS5, review R16 S6-MINOR-2: a blank or missing group-level external-ID value is
    skipped, as Hadoop does (``raw.strip().isEmpty``), whatever its type."""

    def test_blank_or_missing_doi_value_is_skipped(self):
        missing = "<common:external-id><common:external-id-type>doi</common:external-id-type></common:external-id>"
        for ext in (ext_id("doi", ""), ext_id("DOI", "  "), ext_id("doi", "\t\n\u3000"), missing):
            res = orcid_xml(works(group(ext + ext_id("doi", DOI_DS3))))
            self.assertEqual(res.problems, [], ext)
            self.assertEqual((res.records[0]["dois"], res.records[0]["noncanonical"]), ([DOI_DS3], []), ext)

    def test_blank_value_in_other_namespaces_is_skipped(self):
        for t in ("arxiv", "openalex", "orcid", "dblp", "dblp-pid", "other-id"):
            rec = only(orcid_xml(works(group(ext_id(t, " ")))))
            self.assertEqual((rec["dois"], rec["noncanonical"]), ([], []), t)

    def test_nbsp_value_is_not_blank(self):
        # U+00A0 is not Java whitespace: Hadoop does not skip it, and the DOI rule rejects it
        res = orcid_xml(works(group(ext_id("doi", "\xa0"))))
        self.assertEqual((res.records, len(res.problems)), ([], 1))
        self.assertIn("malformed work DOI", res.problems[0].message)


class OrcidFirstContainerAndPathTest(unittest.TestCase):
    """Work order DS5, review R16 S6-NIT-1 and S6-NIT-2: only the first container at each
    single-element step is read, and exactly one leading ``/`` is removed from the record path,
    as Hadoop (``Node.first``, ``stripPrefix("/")``)."""

    BAD = ext_id("doi", "not-a-doi")

    def test_second_activities_summary_is_not_read(self):
        inner = works(group(ext_id("doi", DOI_DS3))) + "</activities:activities-summary><activities:activities-summary>" + works(group(self.BAD))
        rec = only(orcid_xml(inner))
        self.assertEqual(rec["dois"], [DOI_DS3])

    def test_second_works_is_not_read(self):
        rec = only(orcid_xml(works(group(ext_id("doi", DOI_DS3))) + works(group(self.BAD))))
        self.assertEqual(rec["dois"], [DOI_DS3])

    def test_second_external_ids_in_a_group_is_not_read(self):
        g = f"<activities:group><common:external-ids>{ext_id('doi', DOI_DS3)}</common:external-ids><common:external-ids>{self.BAD}</common:external-ids></activities:group>"
        rec = only(orcid_xml(works(g)))
        self.assertEqual(rec["dois"], [DOI_DS3])

    def test_first_container_is_read_when_it_is_bad(self):
        res = orcid_xml(works(group(self.BAD)) + works(group(ext_id("doi", DOI_DS3))))
        self.assertEqual((res.records, len(res.problems)), ([], 1))

    def test_every_group_and_every_external_id_is_still_read(self):
        rec = only(orcid_xml(works(group(ext_id("doi", DOI_DS3) + ext_id("doi", "10.5555/scholarchain-synthetic-ds5")), group(ext_id("doi", "10.5555/scholarchain-synthetic-ds6")))))
        self.assertEqual(rec["dois"], sorted([DOI_DS3, "10.5555/scholarchain-synthetic-ds5", "10.5555/scholarchain-synthetic-ds6"]))

    def test_exactly_one_leading_slash_is_removed(self):
        for attr in ("/" + GOOD_X, GOOD_X, "/" + GOOD_X_COMPACT, "", "/"):
            res = orcid_root_path_xml(attr)
            self.assertEqual((len(res.records), res.problems), (1, []), repr(attr))
        res = orcid_root_path_xml("//" + GOOD_X)
        self.assertEqual((res.records, len(res.problems)), ([], 1))
        self.assertIn("record path '/" + GOOD_X + "' disagrees", res.problems[0].message)


class SchemaNoteRuleTest(unittest.TestCase):
    """DS3, R13b M2: the carrier and whitespace rule is written where HP1 cites it."""

    def test_each_source_note_states_the_rule(self):
        for name in ("dblp", "crossref", "openalex", "orcid"):
            text = (support.DATASETS_DIR / "schemas" / f"{name}.md").read_text(encoding="utf-8")
            self.assertIn("### Identifier read rules: carriers, whitespace, non-canonical forms", text, name)
            self.assertIn("String.strip", text, name)
        self.assertNotIn("applies the full core §2", (support.DATASETS_DIR / "schemas" / "orcid.md").read_text(encoding="utf-8"))

    def test_orcid_note_states_the_ds4_external_id_rule(self):
        text = (support.DATASETS_DIR / "schemas" / "orcid.md").read_text(encoding="utf-8")
        self.assertIn("#### Which external IDs are read (work order DS4; human decision HP1-3)", text)
        self.assertIn(parsers.ORCID_GROUP_EXTERNAL_ID_PATH, text)
        self.assertIn("matched case-insensitively", text)
        self.assertIn(gen.EXTERNAL_ID_RULE_REL, text)

    def test_generated_fixture_note_states_the_rule_from_the_carrier_constants(self):
        text = (support.DATASETS_DIR / "schemas" / "phase4-fixtures.md").read_text(encoding="utf-8")
        self.assertIn("## Non-canonical rule: URL carriers and whitespace", text)
        for c in parsers.DOI_URL_CARRIERS + parsers.ORCID_URL_CARRIERS:
            self.assertIn(f"`{c}`", text)


class JavaCaseInsensitivePrefixTest(unittest.TestCase):
    """Work order DS3, R13b NIT-1: prefixes fold as Java ``regionMatches(true, ...)`` does."""

    def test_dotless_and_dotted_i_and_long_s_match(self):
        self.assertTrue(parsers.starts_with_java_ci("httpſ://doi.org/", "https://doi.org/"))
        self.assertTrue(parsers.starts_with_java_ci("do\u0131:", "doi:"))
        self.assertTrue(parsers.starts_with_java_ci("DO\u0130:", "doi:"))
        self.assertEqual(parsers.normalize_doi("do\u0131:" + DOI_DS3), DOI_DS3)
        self.assertEqual(parsers.normalize_doi("HTTP\u017f://DOI.ORG/" + DOI_DS3.upper()), DOI_DS3)
        self.assertEqual(parsers.normalize_orcid("https://orc\u0130d.org/" + GOOD_X), GOOD_X)
        self.assertEqual(parsers.normalize_orcid("\u0131" + "https://orcid.org/" + GOOD_X), None)  # only a prefix folds
        self.assertEqual(parsers.normalize_orcid("httpſ://orcid.org/" + GOOD_X), GOOD_X)

    def test_other_look_alikes_do_not_match(self):
        for raw in ("\u217eoi:" + DOI_DS3, "do\u00ec:" + DOI_DS3, "doi\uff1a" + DOI_DS3):
            self.assertIsNone(parsers.normalize_doi(raw), repr(raw))
        self.assertFalse(parsers.starts_with_java_ci("doi", "doi:"))

    def test_url_carrier_regex_folds_the_same_way(self):
        rec = only(openalex("httpſ://doı.org/" + DOI_DS3))
        self.assertEqual((rec["doi"], rec["noncanonical"]), (DOI_DS3, ["doi"]))
        rec = only(dblp(GOOD_X, "https://doİ.org/" + DOI_DS3))
        self.assertEqual((rec["dois"], rec["noncanonical"]), ([DOI_DS3], ["doi"]))


class CommittedSamplesTest(unittest.TestCase):
    """The committed samples: only the intended case variants are non-canonical."""

    def test_only_the_intended_records_are_noncanonical(self):
        flagged = {}
        for source in ("dblp", "crossref", "openalex", "orcid"):
            for p in sorted((SAMPLES / source).rglob("*")):
                if p.is_file() and not p.name.endswith(".json"):
                    for r in parsers.PARSERS[source](p.read_bytes()).records:
                        if r["noncanonical"]:
                            flagged[(p.relative_to(SAMPLES).as_posix(), parsers.source_record_id(source, r))] = r["noncanonical"]
        self.assertEqual(
            flagged,
            {
                ("dblp/phase4/dblp-phase4-records.synthetic.xml", "conf/synthp4/DupDoiB24"): ["doi"],
                ("crossref/phase4/crossref-works-phase4.synthetic.jsonl", gen.doi(22)): ["doi"],
                ("openalex/phase4/openalex-works-phase4.synthetic.jsonl", "https://openalex.org/W99990000000004"): ["doi"],
                (gen.NONCANONICAL_REL, GOOD_X): ["orcid"],
                (gen.NONCANONICAL_REL, GOOD_DIGIT): ["doi"],
            },
        )


class GeneratorVersionAndDoiNumberTest(unittest.TestCase):
    """R12b NIT-A (version 2 after the DS1 byte changes) and NIT-B (distinct DOI numbers)."""

    def test_generator_versions_are_bumped_and_recorded(self):
        self.assertEqual(gen.GENERATOR_VERSION, 2)
        self.assertEqual(mss.GENERATOR_VERSION, 2)
        seen = {gen.GENERATOR: 0, mss.GENERATOR: 0}
        for side in sorted(SAMPLES.rglob("*.provenance.json")):
            meta = json.loads(side.read_text(encoding="utf-8"))
            if meta.get("generator") in seen:
                seen[meta["generator"]] += 1
                self.assertEqual(meta["generator_version"], 2, side)
        self.assertTrue(all(seen.values()), seen)
        for p in (SAMPLES / gen.NONCANONICAL_REL, SAMPLES / "orcid/phase4/malformed/orcid-records-phase4.synthetic.malformed.xml"):
            self.assertIn(f"{gen.GENERATOR} v2", p.read_text(encoding="utf-8"), p)

    def test_malformed_orcid_doi_number_differs_from_the_noncanonical_case(self):
        number = re.compile(r"scholarchain-synthetic-p4-([0-9]{4})")
        malformed = set(number.findall((SAMPLES / "orcid/phase4/malformed/orcid-records-phase4.synthetic.malformed.xml").read_text(encoding="utf-8")))
        valid = set(number.findall((SAMPLES / gen.NONCANONICAL_REL).read_text(encoding="utf-8")))
        self.assertEqual(malformed, {"0926"})
        self.assertIn("0925", valid)
        self.assertEqual(malformed & valid, set())


if __name__ == "__main__":
    unittest.main()
