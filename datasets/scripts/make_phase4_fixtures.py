#!/usr/bin/env python3
"""Generate the Phase 4 SYNTHETIC adversarial fixtures (owner: dataset-engineer). No network.

Every file written here is synthetic: generated from code with a fixed seed, named *synthetic*,
labelled SYNTHETIC in a comment (XML files; JSON Lines has no comments, so each valid JSON record
names itself synthetic in a title or name), and described by a sidecar that states synthetic: true. Nothing
here is real data, and passing a test on these fixtures is not real-dataset validation (P4-4).

Writes, deterministically (byte-identical on every run; an unchanged file is not rewritten):

  samples/dblp/phase4/dblp-phase4-records.synthetic.xml       every DBLP record type, teams of
        0, 1, 2, 3, 4, 10 and 50, homonym suffixes, NFC/NFD/entity/Latin-1 name forms, DTD
        entities, inline title markup, several and absent ee/DOI links, duplicate keys,
        duplicate DOIs, an ORCID on two names, www person records (homepages/zz/...)
  samples/dblp/phase4/dblp-phase4-giant-team.synthetic.xml    one team of 1,000 authors
        between two small records
  samples/dblp/phase4/dblp-phase4-common-name.synthetic.xml   60 records whose authors share
        one surname-plus-initial blocking key (and one title prefix)
  samples/dblp/phase4/dblp-phase4-split-stress.synthetic.xml  ~215 KB of records of varied
        length for input-split boundary tests; the sidecar lists every record's byte offsets
  samples/dblp/phase4/malformed/dblp-phase4.synthetic.malformed.xml
  samples/openalex/phase4/openalex-works-phase4.synthetic.jsonl (+ malformed/)
  samples/crossref/phase4/crossref-works-phase4.synthetic.jsonl (+ malformed/)
  samples/orcid/phase4/synthetic/<last3>/<iD>-summary.synthetic.xml (+ malformed/)
  and a .provenance.json sidecar for each (one shared sidecar for the ORCID summaries), with the
  exact expected counts that the Hadoop tests assert.
  schemas/phase4-fixtures.md   the fixture description, generated from the same model.

Every fixture fits the sample limits (256 KiB per file, 1 MiB per source), so all are committed;
none is generated only at test time. --out-root (under datasets/) regenerates everything
elsewhere, for example into a temporary datasets root in the tests.

Synthetic identifiers: DOIs 10.5555/scholarchain-synthetic-p4-NNNN; ORCID iDs 0000-0000-0001-1NN?
(valid check characters, ISNI range; see the manifest's synthetic_identifier_risk); OpenAlex IDs
W/A/I99990000000NNN and T999900NN; Semantic Scholar-style values CorpusId:9999999990NN and
40-character hexadecimal paper IDs. Any of them may collide with a real identifier. They must
never be resolved, sent to an API or published as real identifiers.

Exit 0 on success, 1 on a refusal.
"""

from __future__ import annotations

import argparse
import os
import random
import sys
from dataclasses import dataclass, field
from pathlib import Path
from typing import Optional

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import dslib  # noqa: E402
from dslib import DatasetError  # noqa: E402
import make_synthetic_samples as mss  # noqa: E402
import parsers  # noqa: E402

GENERATOR = "datasets/scripts/make_phase4_fixtures.py"
GENERATOR_VERSION = 2  # 2: DS1 changed the malformed and non-canonical bytes (R12b NIT-A)
FIXTURE_SET = "phase4"
SEED = 20261107
NOTICE = mss.SYNTHETIC_NOTICE
LICENSE = "synthetic content created for ScholarChain; contains no third-party records"
DOI_PREFIX = "10.5555/scholarchain-synthetic-p4-"
GIANT_TEAM_SIZE = 1000
COMMON_NAME_RECORDS = 60
COMMON_NAME_KEY = "name-surname-initial-v1:placeholder a"
COMMON_TITLE_KEY = "title-prefix3-v1:synthetic common name"
SPLIT_SIZES = (1024, 4096, 16384, 65536)
SPLIT_STRESS_RECORDS = 140
SCHEMA_NOTE = "schemas/phase4-fixtures.md"


def doi(n: int) -> str:
    return f"{DOI_PREFIX}{n:04d}"


def orcid(n: int) -> str:
    """Synthetic ORCID iD 0000-0000-0001-xxxx (n in 100..199 for Phase 4)."""
    if not 100 <= n <= 199:
        raise ValueError("Phase 4 synthetic ORCID numbers are 100..199")
    return mss.synthetic_orcid(n)


def oa(letter: str, n: int) -> str:
    return f"https://openalex.org/{letter}{99990000000000 + n}"


def s2_corpus(n: int) -> str:
    """Semantic Scholar-style CorpusId (format from the evidenced documentation; value synthetic)."""
    return f"CorpusId:{999999999000 + n}"


def s2_sha(n: int) -> str:
    """Semantic Scholar-style 40-character hexadecimal paper ID (value synthetic)."""
    return f"{'f' * 32}{n:08x}"


# --------------------------------------------------------------------------------------------
# DBLP model and rendering
# --------------------------------------------------------------------------------------------


@dataclass
class DRec:
    rtype: str
    key: str
    authors: list = field(default_factory=list)  # (raw XML text, orcid or None)
    title: Optional[str] = None  # raw XML (entities and markup allowed)
    year: Optional[str] = None
    ees: list = field(default_factory=list)
    editors: list = field(default_factory=list)
    extra: list = field(default_factory=list)  # (tag, raw XML text), written after the title
    mdate: str = "2026-11-01"
    note: str = ""  # what the record stresses (sidecar and schema note only)

    def render(self) -> str:
        lines = [f'<{self.rtype} mdate="{self.mdate}" key="{self.key}">']
        for name, oid in self.authors:
            lines.append(f'<author orcid="{oid}">{name}</author>' if oid else f"<author>{name}</author>")
        for name in self.editors:
            lines.append(f"<editor>{name}</editor>")
        if self.title is not None:
            lines.append(f"<title>{self.title}</title>")
        for tag, text in self.extra:
            lines.append(f"<{tag}>{text}</{tag}>")
        if self.year is not None:
            lines.append(f"<year>{self.year}</year>")
        for ee in self.ees:
            lines.append(f"<ee>{ee}</ee>")
        lines.append(f"</{self.rtype}>")
        return "\n".join(lines)

    def is_publication(self) -> bool:
        return self.rtype != "www"

    def raw_dois(self) -> list:
        out = []
        for ee in self.ees:
            m = parsers.DOI_URL_RE.fullmatch(ee)
            if m:
                out.append(m.group(1))
        return out


DBLP_HEADER = '<?xml version="1.0" encoding="ISO-8859-1"?>\n<!DOCTYPE dblp SYSTEM "dblp.dtd">\n'


def render_dblp(records: list, purpose: str) -> tuple[bytes, list]:
    """Return the file bytes and, per record, (start, end) byte offsets (end exclusive)."""
    head = DBLP_HEADER + f"<!-- {NOTICE}. Generator: {GENERATOR} v{GENERATOR_VERSION}, seed {SEED}. {purpose} -->\n<dblp>\n"
    data = bytearray(head.encode("iso-8859-1"))
    offsets = []
    for r in records:
        chunk = r.render().encode("iso-8859-1")
        offsets.append((len(data), len(data) + len(chunk)))
        data += chunk + b"\n"
    data += b"</dblp>\n"
    return bytes(data), offsets


def dblp_expected(records: list, offsets: list) -> dict:
    """Exact expected counts, computed from the model (the tests recompute them by parsing)."""
    by_type: dict = {}
    hist: dict = {}
    keys: dict = {}
    doi_keys: dict = {}
    per_record = []
    pairs = mentions = doi_links = 0
    for r, (start, end) in zip(records, offsets):
        by_type[r.rtype] = by_type.get(r.rtype, 0) + 1
        keys.setdefault(r.key, []).append(r)
        n = len(r.authors)
        row = {"key": r.key, "type": r.rtype, "start": start, "end": end}
        if r.is_publication():
            hist[str(n)] = hist.get(str(n), 0) + 1
            pairs += n * (n - 1) // 2
            mentions += n
            row.update({"authors": n, "pairs": n * (n - 1) // 2})
        else:
            row["person_name_elements"] = n
        dois = r.raw_dois()
        doi_links += len(dois)
        for d in dois:
            doi_keys.setdefault(d.lower(), set()).add(r.key)
        row["dois"] = dois
        per_record.append(row)
    dup_groups = []
    for k, rs in keys.items():
        if len(rs) > 1:
            identical = all(x.render() == rs[0].render() for x in rs)
            dup_groups.append({"key": k, "records": len(rs), "identical": identical})
    pubs = [r for r in records if r.is_publication()]
    return {
        "record_count": len(records),
        "records_by_type": dict(sorted(by_type.items())),
        "publication_records": len(pubs),
        "www_records": by_type.get("www", 0),
        "team_size_histogram": dict(sorted(hist.items(), key=lambda kv: int(kv[0]))),
        "max_team_size": max((len(r.authors) for r in pubs), default=0),
        "author_mentions_total": mentions,
        "pair_count_total": pairs,
        "doi_links_total": doi_links,
        "distinct_dois_lowercased": len(doi_keys),
        "dois_on_several_distinct_keys": sorted(d for d, ks in doi_keys.items() if len(ks) > 1),
        "duplicate_key_groups": dup_groups,
        "records": per_record,
    }


def straddles(offsets: list, split: int) -> int:
    return sum(1 for s, e in offsets if s // split != (e - 1) // split)


# Names. Every name is invented for these fixtures.
UMLAUT_ENTITY = "J&uuml;rgen Synthetic-Umlaut"  # DTD entity
UMLAUT_LATIN1 = "Jürgen Synthetic-Umlaut"  # literal ISO-8859-1 byte 0xFC
UMLAUT_NFD = "Ju&#776;rgen Synthetic-Umlaut"  # u + COMBINING DIAERESIS (NFD)
HOMONYM = "Synthetic Homonym"
CONFLICT_ORCID = 101  # one ORCID iD on two different names
MARKUP_TITLE = "On H<sub>2</sub>O, <i>Synthetic</i> x<sup>2</sup> &amp; <tt>Graphs</tt>."
TEAM03_TITLE = "Synthetic Linkage Across Four Sources"


def team(prefix: str, n: int) -> list:
    return [(f"{prefix} Member-{chr(64 + (i // 26) + 1)}{i % 26 + 1:02d}", None) for i in range(n)]


def dblp_main_records() -> list:
    J, C = "journals/synthp4", "conf/synthp4"
    recs = [
        DRec("article", f"{J}/Team00", [], "A Synthetic Record Without Authors.", "2020", [f"https://doi.org/{doi(1)}"], extra=[("journal", "Synth. J. Placeholders")], note="team of 0 (no author element)"),
        DRec("article", f"{J}/Team01", [("Solo Synthetic-Author", None)], "A Synthetic Single-Author Record.", "2021", [], extra=[("journal", "Synth. J. Placeholders")], note="team of 1; no ee"),
        DRec("inproceedings", f"{C}/Team02", [("Synthetic Conflict-One", orcid(CONFLICT_ORCID)), ("Pair Synthetic-Second", None)], "A Synthetic Two-Author Paper.", "2022", [f"https://doi.org/{doi(2)}"], extra=[("booktitle", "SynthConf")], note="team of 2; DOI with conflicting titles in OpenAlex and Crossref; ORCID shared with another name"),
        DRec("inproceedings", f"{C}/Team03", [("Linkage Synthetic-First", orcid(104)), ("Linkage Synthetic-Second", None), ("Linkage Synthetic-Third", None)], TEAM03_TITLE + ".", "2024", [f"https://doi.org/{doi(3)}"], extra=[("booktitle", "SynthConf")], note="team of 3; DOI shared with OpenAlex, Crossref and ORCID (same title)"),
        DRec(
            "incollection",
            "books/synthp4/coll/Team04",
            team("Quad", 4),
            "A Synthetic Chapter With Many Links.",
            "2023",
            [f"https://doi.org/{doi(4)}", f"https://dx.doi.org/{doi(5)}", "https://example.org/synthetic/team04", "https://arxiv.org/abs/2601.99004", "https://hdl.handle.net/99999/synthetic-team04"],
            extra=[("booktitle", "Synthetic Handbook")],
            note="team of 4; five ee links: two DOIs (doi.org and dx.doi.org forms), a plain URL, an arXiv URL and a Handle URL",
        ),
        DRec("article", f"{J}/Team10", team("Ten", 10), "A Synthetic Ten-Author Article.", "2024", [f"https://doi.org/{doi(10)}"], extra=[("journal", "Synth. J. Placeholders")], note="team of 10"),
        DRec("article", f"{J}/Team50", team("Fifty", 50), "A Synthetic Fifty-Author Article.", "2025", [f"https://doi.org/{doi(50)}"], extra=[("journal", "Synth. J. Placeholders")], note="team of 50"),
        DRec("proceedings", f"{C}/2024", [], "Proceedings of the Synthetic Conference 2024.", "2024", [f"https://doi.org/{doi(60)}"], editors=["Editor Synthetic-One", "Editor Synthetic-Two"], extra=[("publisher", "Synthetic Press"), ("isbn", "978-0-00-000000-2")], note="proceedings: 2 editors, 0 authors (editors are not team members)"),
        DRec("book", "books/synthp4/Book24", [(UMLAUT_ENTITY, orcid(103))], "A Synthetic Book.", "2024", [], extra=[("publisher", "Synthetic Press")], note="name with the DTD entity &uuml;"),
        DRec("phdthesis", "phd/synthp4/Thesis24", [(UMLAUT_LATIN1, None)], "A Synthetic Doctoral Thesis.", "2024", [], extra=[("school", "Synthetic University of Example")], note="the same name as a literal ISO-8859-1 byte"),
        DRec("mastersthesis", "ms/synthp4/Masters24", [(UMLAUT_NFD, None)], "A Synthetic Master's Thesis.", "2024", [], extra=[("school", "Synthetic University of Example")], note="the same name in NFD (u + U+0308 as &#776;)"),
        DRec("data", "data/synthp4/Dataset24", [("Ren&eacute;e Synthetic-&Ccedil;edilla", None), ("Pawe&#322; Synthetic-Stroke", None)], "A Synthetic Dataset Record.", "2024", [f"https://doi.org/{doi(12)}"], note="data record; &eacute;, &Ccedil; and a non-Latin-1 character (&#322;)"),
        DRec("article", f"{J}/Markup24", [(HOMONYM, None), (f"{HOMONYM} 0001", None)], MARKUP_TITLE, "2024", [f"https://doi.org/{doi(13)}"], extra=[("journal", "Synth. J. Placeholders")], note="inline title markup (sub, i, sup, tt) and &amp;; an unsuffixed name and its 0001 homonym in one team"),
        DRec("article", f"{J}/Homonym24", [(f"{HOMONYM} 0001", orcid(102)), (f"{HOMONYM} 0002", None), ("Stra&szlig;e Synthetic-Eszett", None)], "Synthetic Homonyms 0001 and 0002.", "2024", [f"https://doi.org/{doi(14)}"], extra=[("journal", "Synth. J. Placeholders")], note="DBLP homonym suffixes 0001 and 0002; &szlig;"),
        DRec("article", f"{J}/OrcidConflict24", [("Synthetic Conflict-Two", orcid(CONFLICT_ORCID)), ("Pair Synthetic-Second", None)], "A Synthetic ORCID Conflict.", "2024", [f"https://doi.org/{doi(15)}"], extra=[("journal", "Synth. J. Placeholders")], note="the ORCID iD of Synthetic Conflict-One on a different name"),
    ]
    exact = DRec("article", f"{J}/DupExact24", [("Duplicate Synthetic-One", None), ("Duplicate Synthetic-Two", None)], "A Synthetic Exact Duplicate.", "2024", [f"https://doi.org/{doi(16)}"], extra=[("journal", "Synth. J. Placeholders")], note="duplicate key, byte-identical record")
    recs += [exact, DRec(**{**exact.__dict__})]
    recs += [
        DRec("article", f"{J}/DupConflict24", [("Conflict Synthetic-One", None), ("Conflict Synthetic-Two", None)], "A Synthetic Key Conflict, First Version.", "2023", [f"https://doi.org/{doi(17)}"], extra=[("journal", "Synth. J. Placeholders")], note="duplicate key, first of two different records"),
        DRec("article", f"{J}/DupConflict24", [("Conflict Synthetic-One", None), ("Conflict Synthetic-Two", None), ("Conflict Synthetic-Three", None)], "A Synthetic Key Conflict, Second Version.", "2024", [f"https://doi.org/{doi(18)}"], mdate="2026-11-02", extra=[("journal", "Synth. J. Placeholders")], note="duplicate key, second record with other content"),
        DRec("article", f"{J}/DupDoiA24", [("Doi Synthetic-Alpha", None)], "A Synthetic Duplicate DOI, Article.", "2024", [f"https://doi.org/{doi(19)}"], extra=[("journal", "Synth. J. Placeholders")], note="DOI also on another key"),
        DRec("inproceedings", f"{C}/DupDoiB24", [("Doi Synthetic-Beta", None)], "A Synthetic Duplicate DOI, Paper.", "2024", [f"https://doi.org/{doi(19).upper()}"], extra=[("booktitle", "SynthConf")], note="the same DOI in upper case on a different key"),
        DRec("www", "homepages/zz/9100001", [(f"{HOMONYM} 0001", orcid(102))], "Home Page", None, [], extra=[("url", f"https://orcid.org/{orcid(102)}")], note="person record of the 0001 homonym"),
        DRec("www", "homepages/zz/9100002", [(f"{HOMONYM} 0002", None)], "Home Page", None, [], note="person record of the 0002 homonym"),
        DRec("www", "homepages/zz/9100003", [(HOMONYM, None)], "Home Page", None, [], note="person record of the unsuffixed name"),
        DRec("www", "homepages/zz/9100004", [(UMLAUT_ENTITY, orcid(103)), ("Juergen Synthetic-Umlaut", None)], "Home Page", None, [], note="person record with two name variants"),
        DRec("www", "homepages/zz/9100005", [("Synthetic Conflict-One", orcid(CONFLICT_ORCID))], "Home Page", None, [], note="person record of Synthetic Conflict-One"),
        DRec("www", "www/synthp4/Project", [], "Synthetic Project Page", None, [], extra=[("url", "https://example.org/synthetic/project")], note="www record that is not a person page"),
    ]
    return recs


def dblp_giant_records() -> list:
    J = "journals/synthp4giant"
    giant = [(f"Giant Synthetic-Member{i:04d}", None) for i in range(1, GIANT_TEAM_SIZE + 1)]
    return [
        DRec("article", f"{J}/Before24", [("Before Synthetic-One", None), ("Before Synthetic-Two", None)], "A Synthetic Record Before the Giant Team.", "2024", [f"https://doi.org/{doi(70)}"], note="team of 2"),
        DRec("article", f"{J}/Giant24", giant, "A Synthetic Giant-Team Article.", "2024", [f"https://doi.org/{doi(71)}"], extra=[("journal", "Synth. J. Placeholders")], note=f"giant team of {GIANT_TEAM_SIZE}"),
        DRec("article", f"{J}/After24", [("After Synthetic-One", None), ("After Synthetic-Two", None), ("After Synthetic-Three", None)], "A Synthetic Record After the Giant Team.", "2024", [f"https://doi.org/{doi(72)}"], note="team of 3"),
    ]


COMMON_NAME_VARIANTS = (["Alex Placeholder"] * 30) + (["Alex Placeholder 0001"] * 10) + (["Alex Placeholder 0002"] * 10) + (["A. Placeholder"] * 5) + (["Alexandra Placeholder"] * 5)


def dblp_common_name_records() -> list:
    rng = random.Random(SEED)
    variants = list(COMMON_NAME_VARIANTS)
    rng.shuffle(variants)
    recs = []
    for i, name in enumerate(variants, start=1):
        recs.append(
            DRec(
                "article",
                f"journals/synthp4cn/CN{i:03d}",
                [(name, None), (f"Cn Synthetic-Coauthor{i:03d}", None)],
                f"Synthetic Common Name Study, Part {i}.",
                str(2000 + i % 20),
                [f"https://doi.org/{doi(100 + i)}"],
                extra=[("journal", "Synth. J. Common Names")],
            )
        )
    return recs


_WORDS = (
    "synthetic graph boundary split record placeholder stress coauthor team bounded deterministic "
    "fixture mapper reducer shuffle partition offset sequence unicode entity markup venue year"
).split()


def dblp_split_records() -> list:
    rng = random.Random(SEED + 1)
    types = ("article", "inproceedings", "incollection", "book", "phdthesis", "mastersthesis", "data", "proceedings")
    recs = []
    for i in range(1, SPLIT_STRESS_RECORDS + 1):
        rtype = types[i % len(types)]
        n_auth = 150 if i == 70 else rng.randint(0 if rtype == "proceedings" else 1, 40)
        if rtype == "proceedings":
            n_auth = 0
        authors = [(f"Stress Synthetic-R{i:03d}A{j:03d}", None) for j in range(1, n_auth + 1)]
        words = " ".join(rng.choice(_WORDS) for _ in range(rng.randint(5, 60)))
        title = f"Split Stress {i}: {words}"
        if i % 10 == 0:
            title += " with escaped markup &lt;/article&gt; &lt;inproceedings key=&quot;x&quot;&gt; and the words article, www and data"
        if i % 7 == 0:
            title += " &uuml;ber &eacute;t&eacute;"
        n_ee = rng.randint(0, 4)
        ees = [f"https://doi.org/{doi(1000 + i * 10 + k)}" for k in range(n_ee)]
        extra = [("note", " ".join(rng.choice(_WORDS) for _ in range(rng.randint(50, 200))))] if i % 5 == 0 else []
        editors = ["Stress Synthetic-Editor"] if rtype == "proceedings" else []
        recs.append(DRec(rtype, f"journals/synthp4split/S{i:03d}", authors, title + ".", str(1990 + i % 35), ees, editors=editors, extra=extra))
    recs.append(DRec("www", "homepages/zz/9100099", [("Stress Synthetic-Person", None)], "Home Page", None, [], note="person record at the end"))
    return recs


DBLP_MALFORMED = [
    ("missing key attribute", '<article mdate="2026-11-01">\n<author>P4 Missing-Key</author>\n<title>No key.</title>\n<year>2024</year>\n</article>'),
    ("undefined entity", '<article mdate="2026-11-01" key="journals/synthp4bad/Entity">\n<author>P4 &notadtdentity; Entity</author>\n<title>Undefined entity.</title>\n<year>2024</year>\n</article>'),
    ("malformed year", '<article mdate="2026-11-01" key="journals/synthp4bad/Year">\n<author>P4 Bad-Year</author>\n<title>Malformed year.</title>\n<year>2O24</year>\n</article>'),
    ("invalid ORCID check character", '<article mdate="2026-11-01" key="journals/synthp4bad/Orcid">\n<author orcid="0000-0000-0001-1010">P4 Bad-Orcid</author>\n<title>Invalid ORCID attribute.</title>\n<year>2024</year>\n</article>'),
    ("empty author element", '<article mdate="2026-11-01" key="journals/synthp4bad/EmptyAuthor">\n<author></author>\n<title>Empty author.</title>\n<year>2024</year>\n</article>'),
    ("unescaped ampersand", '<article mdate="2026-11-01" key="journals/synthp4bad/Amp">\n<author>P4 Bad-Ampersand</author>\n<title>Fish & Chips.</title>\n<year>2024</year>\n</article>'),
    ("mismatched end tag", '<article mdate="2026-11-01" key="journals/synthp4bad/Mismatch">\n<author>P4 Mismatch</author>\n<title>Mismatched tag.</year>\n<year>2024</year>\n</article>'),
    ("malformed key", '<article mdate="2026-11-01" key="journals/synthp4bad/Bad Key">\n<author>P4 Bad-Key</author>\n<title>Space in key.</title>\n<year>2024</year>\n</article>'),
    ("malformed person PID key", '<www mdate="2026-11-01" key="homepages/ZZ/9100098">\n<author>P4 Bad-Pid</author>\n<title>Home Page</title>\n</www>'),
    ("missing title", '<inproceedings mdate="2026-11-01" key="conf/synthp4bad/NoTitle">\n<author>P4 No-Title</author>\n<year>2024</year>\n</inproceedings>'),
    ("unclosed record at end of file (truncated)", '<article mdate="2026-11-01" key="journals/synthp4bad/Truncated">\n<author>P4 Truncated</author>\n<title>Truncated record'),
]


def dblp_malformed_bytes() -> bytes:
    text = DBLP_HEADER + f"<!-- {NOTICE}. MALFORMED FIXTURE (Phase 4): every record below is invalid on purpose. Generator: {GENERATOR} v{GENERATOR_VERSION}. -->\n<dblp>\n"
    text += "\n".join(body for _, body in DBLP_MALFORMED) + "\n</dblp>\n"
    return text.encode("iso-8859-1")


# --------------------------------------------------------------------------------------------
# OpenAlex, Crossref, ORCID models
# --------------------------------------------------------------------------------------------

SYN_ABSTRACTS = {
    1: "SYNTHETIC ABSTRACT one: placeholder words written for ScholarChain tests, not taken from any publication.",
    2: "SYNTHETIC ABSTRACT two: a second placeholder text for the abstract reference path.",
    3: "SYNTHETIC ABSTRACT three: placeholder text with repeated words, repeated words, for position lists.",
}


def inverted_index(text: str) -> dict:
    idx: dict = {}
    for pos, word in enumerate(text.split(" ")):
        idx.setdefault(word, []).append(pos)
    return idx


INSTITUTION = {"id": oa("I", 1), "display_name": "Synthetic University of Example", "country_code": None, "type": "education", "ror": None, "lineage": [oa("I", 1)]}
TOPIC = {"id": "https://openalex.org/T999900001", "display_name": "Synthetic Topic Alpha", "score": 0.9}


def oa_authorship(pos: str, aid: Optional[int], name: str, orc: Optional[str] = None, inst: bool = True) -> dict:
    return {
        "author_position": pos,
        "author": {"id": oa("A", aid) if aid is not None else None, "display_name": name, "orcid": f"https://orcid.org/{orc}" if orc else None},
        "institutions": [INSTITUTION] if inst else [],
        "raw_affiliation_strings": ["Synthetic University of Example, Placeholder City"] if inst else [],
        "raw_author_name": name,
    }


def openalex_records() -> list:
    def work(n, d, title, year, authorships, abstract=None, ids_extra=None, topics=True, note=""):
        rec = {
            "id": oa("W", n),
            "doi": f"https://doi.org/{d}" if d else None,
            "title": title,
            "display_name": title,
            "publication_year": year,
            "type": "article",
            "authorships": authorships,
            "topics": [TOPIC] if topics else [],
            "primary_topic": TOPIC if topics else None,
            "abstract_inverted_index": inverted_index(SYN_ABSTRACTS[abstract]) if abstract else None,
            "ids": {"openalex": oa("W", n), **({"doi": f"https://doi.org/{d}"} if d else {}), **(ids_extra or {})},
        }
        return rec, note

    return [
        work(1, doi(3), TEAM03_TITLE, 2024, [oa_authorship("first", 1, "Linkage Synthetic-First", orcid(104)), oa_authorship("middle", 2, "Linkage Synthetic-Second"), oa_authorship("last", 3, "Linkage Synthetic-Third")], abstract=1, ids_extra={"mag": "999900000001", "pmid": "https://pubmed.ncbi.nlm.nih.gov/999900001"}, note="DOI shared with DBLP Team03, Crossref and ORCID; same title; synthetic abstract; unsupported mag and pmid IDs"),
        work(2, doi(2), "A Different Synthetic Title For The Same DOI", 2022, [oa_authorship("first", 4, "Synthetic Conflict-One", orcid(CONFLICT_ORCID)), oa_authorship("last", 5, "Pair Synthetic-Second", inst=False)], note="DOI of DBLP Team02 with a conflicting title"),
        work(3, doi(20), "Synthetic Duplicate DOI, First OpenAlex Title", 2024, [oa_authorship("first", 6, "Dup Synthetic-Oa")], abstract=2, note="DOI shared with work 4 (duplicate DOI within OpenAlex)"),
        work(4, doi(20).upper(), "Synthetic Duplicate DOI, Second OpenAlex Title", 2024, [oa_authorship("first", 6, "Dup Synthetic-Oa")], note="the same DOI in upper case, other title"),
        work(5, None, "A Synthetic Work Without DOI", 2024, [oa_authorship("first", None, "Raw Synthetic-Author-Only", inst=False)], topics=False, ids_extra={"semantic_scholar_style": s2_corpus(5), "scholarchain_unknown_namespace": "synthetic-unknown-0005"}, note="no DOI; author without an OpenAlex ID; synthetic-only ids keys (not real OpenAlex keys) with a Semantic Scholar-style CorpusId and an unknown namespace"),
        work(6, doi(15), "A Synthetic ORCID Conflict.", 2024, [oa_authorship("first", 7, "Synthetic Conflict-Two", orcid(CONFLICT_ORCID)), oa_authorship("last", 5, "Pair Synthetic-Second", inst=False)], abstract=3, note="the ORCID iD of Synthetic Conflict-One on another name"),
        work(7, doi(4), "A Synthetic Chapter With Many Links", 2023, [oa_authorship("first", 8, "Quad Member-A01")], ids_extra={"pmcid": "https://www.ncbi.nlm.nih.gov/pmc/articles/9999004"}, note="DOI shared with DBLP Team04 (doi.org form); unsupported pmcid"),
    ]


def crossref_records() -> list:
    def author(given, family, seq, orc=None, aff=True):
        a = {"given": given, "family": family, "sequence": seq, "affiliation": [{"name": "Synthetic University of Example"}] if aff else []}
        if orc:
            a["ORCID"] = f"https://orcid.org/{orc}"
            a["authenticated-orcid"] = True
        return a

    def work(d, title, authors, year, abstract=None, extra=None, note=""):
        rec = {
            "DOI": d,
            "type": "proceedings-article",
            "title": [title],
            "author": authors,
            "container-title": ["Synthetic Conference Proceedings"],
            "issued": {"date-parts": [[year]]},
            "subject": ["Synthetic Subject Alpha"],
            "URL": f"https://doi.org/{d}",
        }
        if abstract:
            rec["abstract"] = f"<jats:p>{SYN_ABSTRACTS[abstract]}</jats:p>"
        rec.update(extra or {})
        return rec, note

    return [
        work(doi(3), TEAM03_TITLE, [author("Linkage", "Synthetic-First", "first", orcid(104)), author("Linkage", "Synthetic-Second", "additional"), author("Linkage", "Synthetic-Third", "additional")], 2024, abstract=1, note="DOI shared with DBLP, OpenAlex and ORCID; same title; synthetic JATS abstract"),
        work(doi(2), "A Third Synthetic Title For DOI P4-0002", [author("Synthetic", "Conflict-One", "first", orcid(CONFLICT_ORCID)), author("Pair", "Synthetic-Second", "additional", aff=False)], 2022, note="DOI of DBLP Team02 with a third, conflicting title"),
        work(doi(15), "A Synthetic ORCID Conflict.", [author("Synthetic", "Conflict-Two", "first", orcid(CONFLICT_ORCID))], 2024, abstract=2, note="ORCID of Synthetic Conflict-One on another name"),
        work(doi(21), "A Synthetic Crossref-Only Work", [author("Crossref", "Synthetic-Only", "first")], 2024, extra={"alternative-id": [s2_corpus(21), "synthp4-internal-0021"], "relation": {"has-preprint": [{"id-type": "arxiv", "id": "2601.99021", "asserted-by": "subject"}], "is-supplemented-by": [{"id-type": "uri", "id": "https://example.org/synthetic/supplement-0021", "asserted-by": "subject"}]}}, note="alternative-id with a Semantic Scholar-style CorpusId and a publisher-internal ID; relation with arxiv (supported) and uri (unsupported) id-types"),
        work(doi(22), "Synthetic Crossref Duplicate, Lower Case", [author("Dup", "Synthetic-Cr", "first")], 2024, note="DOI also on the next line in upper case"),
        work(doi(22).upper(), "Synthetic Crossref Duplicate, Upper Case", [author("Dup", "Synthetic-Cr", "first")], 2024, note="the same DOI in upper case (duplicate within Crossref)"),
        work(doi(13), "On H<sub>2</sub>O, <i>Synthetic</i> x<sup>2</sup> &amp; <tt>Graphs</tt>", [author("Synthetic", "Homonym", "first", aff=False)], 2024, abstract=3, note="DOI of DBLP Markup24; title with JATS-style markup and &amp; (same title-norm-v1 value as the DBLP title)"),
    ]


ORCID_EXTRA_NS = {"keyword": "http://www.orcid.org/ns/keyword", "education": "http://www.orcid.org/ns/education"}


@dataclass
class OPerson:
    n: int
    given: str
    family: str
    works: list  # (put-code, title, year, [(type, value)])
    employer: Optional[str] = None
    educator: Optional[str] = None
    keywords: list = field(default_factory=list)
    note: str = ""
    # put-code -> [(type, value)] written inside that work's work:work-summary (an ORCID 3.0
    # per-summary copy); never read by Hadoop or parsers.py (DS4, HP1-3). Empty for every record
    # except the external-ID rule fixture, so the other files are unchanged.
    summary_ids: dict = field(default_factory=dict)


def orcid_people() -> list:
    return [
        OPerson(CONFLICT_ORCID, "Synthetic", "Conflict-One", [(1, "A Synthetic Two-Author Paper", 2022, [("doi", doi(2))]), (2, "A Synthetic ORCID Conflict", 2024, [("doi", doi(15))])], employer="Synthetic University of Example", keywords=["synthetic keyword alpha"], note="the conflict iD: claims both DOIs whose DBLP, OpenAlex and Crossref records carry this iD on two names"),
        OPerson(102, "Synthetic", "Homonym", [(1, "On H2O, Synthetic x2 & Graphs", 2024, [("doi", doi(13))]), (2, "Synthetic Homonyms 0001 and 0002", 2024, [("doi", doi(14))])], employer="Synthetic Institute of Placeholders", note="iD of DBLP 'Synthetic Homonym 0001' (homepages/zz/9100001); the ORCID name has no suffix"),
        OPerson(103, "Jürgen", "Synthetic-Umlaut", [], educator="Synthetic University of Example", keywords=["synthetic keyword beta", "synthetic keyword gamma"], note="given name in NFD (u + U+0308); no works"),
        OPerson(
            104,
            "Linkage",
            "Synthetic-First",
            [(1, TEAM03_TITLE, 2024, [("doi", doi(3)), ("arxiv", "2601.99003"), ("other-id", s2_corpus(3)), ("pmc", "PMC9999003"), ("scholarchain-unknown-type", "synthetic-unknown-0003")])],
            employer="Synthetic University of Example",
            note="work with doi, arxiv (supported), other-id holding a Semantic Scholar-style CorpusId, pmc (unsupported) and an invented type scholarchain-unknown-type (not an ORCID type)",
        ),
    ]


def orcid_record_xml(p: OPerson) -> str:
    oid = orcid(p.n)
    ns = " ".join(f'xmlns:{k}="{v}"' for k, v in {**parsers.ORCID_NS, **ORCID_EXTRA_NS}.items())
    groups = []
    for put, title, year, ext in p.works:
        ids = "".join(
            f"""          <common:external-id>
            <common:external-id-type>{t}</common:external-id-type>
            <common:external-id-value>{v}</common:external-id-value>
            <common:external-id-relationship>self</common:external-id-relationship>
          </common:external-id>
"""
            for t, v in ext
        )
        sids = "".join(
            f"""            <common:external-id>
              <common:external-id-type>{t}</common:external-id-type>
              <common:external-id-value>{v}</common:external-id-value>
              <common:external-id-relationship>self</common:external-id-relationship>
            </common:external-id>
"""
            for t, v in p.summary_ids.get(put, [])
        )
        summary_ext = f"          <common:external-ids>\n{sids}          </common:external-ids>\n" if sids else ""
        groups.append(
            f"""      <activities:group>
        <common:external-ids>
{ids}        </common:external-ids>
        <work:work-summary put-code="{put}" path="/{oid}/work/{put}" visibility="public">
          <work:title>
            <common:title>{title.replace('&', '&amp;')}</common:title>
          </work:title>
{summary_ext}          <work:type>journal-article</work:type>
          <common:publication-date>
            <common:year>{year}</common:year>
          </common:publication-date>
        </work:work-summary>
      </activities:group>
"""
        )
    kw = "".join(
        f'      <keyword:keyword put-code="{i}" visibility="public">\n        <keyword:content>{k}</keyword:content>\n      </keyword:keyword>\n' for i, k in enumerate(p.keywords, 1)
    )
    emp = (
        f"""    <activities:employments path="/{oid}/employments">
      <activities:affiliation-group>
        <employment:employment-summary put-code="1" path="/{oid}/employment/1" visibility="public">
          <common:organization>
            <common:name>{p.employer}</common:name>
          </common:organization>
        </employment:employment-summary>
      </activities:affiliation-group>
    </activities:employments>
"""
        if p.employer
        else ""
    )
    edu = (
        f"""    <activities:educations path="/{oid}/educations">
      <activities:affiliation-group>
        <education:education-summary put-code="1" path="/{oid}/education/1" visibility="public">
          <common:organization>
            <common:name>{p.educator}</common:name>
          </common:organization>
        </education:education-summary>
      </activities:affiliation-group>
    </activities:educations>
"""
        if p.educator
        else ""
    )
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<!-- {NOTICE}. Generator: {GENERATOR} v{GENERATOR_VERSION} (Phase 4 fixture). -->
<record:record path="/{oid}" {ns}>
  <common:orcid-identifier>
    <common:uri>https://orcid.org/{oid}</common:uri>
    <common:path>{oid}</common:path>
    <common:host>orcid.org</common:host>
  </common:orcid-identifier>
  <person:person path="/{oid}/person">
    <person:name visibility="public" path="{oid}">
      <personal-details:given-names>{p.given}</personal-details:given-names>
      <personal-details:family-name>{p.family}</personal-details:family-name>
    </person:name>
    <keyword:keywords path="/{oid}/keywords">
{kw}    </keyword:keywords>
  </person:person>
  <activities:activities-summary path="/{oid}/activities">
{edu}{emp}    <activities:works path="/{oid}/works">
{''.join(groups)}    </activities:works>
  </activities:activities-summary>
</record:record>
"""


# --------------------------------------------------------------------------------------------
# Malformed fixtures for OpenAlex, Crossref and ORCID (one problem per record)
# --------------------------------------------------------------------------------------------

OPENALEX_MALFORMED = [
    ("truncated JSON", '{"id": "' + oa("W", 901) + '", "authorships": ['),
    ("not an object", '["' + oa("W", 902) + '"]'),
    ("missing id", '{"doi": "https://doi.org/' + doi(903) + '", "authorships": []}'),
    ("malformed doi (not 10.)", '{"id": "' + oa("W", 904) + '", "doi": "https://doi.org/11.5555/scholarchain-synthetic-p4-0904", "authorships": []}'),
    ("authorships not a list", '{"id": "' + oa("W", 905) + '", "authorships": "Synthetic Author"}'),
    ("invalid author ORCID check character (a job also sees an author without a name)", '{"id": "' + oa("W", 906) + '", "authorships": [{"author": {"id": "' + oa("A", 906) + '", "orcid": "https://orcid.org/0000-0000-0001-1010"}}]}'),
]

# R4-MINOR-4: one complete work whose ONLY defect is an invalid author ORCID check character, so the
# keep-the-work-and-report-the-ORCID path is shown by a fixture. Appended, so earlier lines keep
# their positions.
_OA_ONLY_ORCID_AUTHOR = oa_authorship("first", 907, "Invalid-Orcid Synthetic-Author")
_OA_ONLY_ORCID_AUTHOR["author"]["orcid"] = "https://orcid.org/0000-0000-0001-1010"
OPENALEX_MALFORMED.append(
    (
        "invalid author ORCID check character (only defect: a complete work that a job keeps)",
        dslib.canonical_json(
            {
                "id": oa("W", 907),
                "doi": f"https://doi.org/{doi(907)}",
                "title": "A Synthetic Work With Only An Invalid Author ORCID",
                "display_name": "A Synthetic Work With Only An Invalid Author ORCID",
                "publication_year": 2024,
                "type": "article",
                "authorships": [_OA_ONLY_ORCID_AUTHOR],
                "topics": [TOPIC],
                "primary_topic": TOPIC,
                "abstract_inverted_index": None,
                "ids": {"openalex": oa("W", 907), "doi": f"https://doi.org/{doi(907)}"},
            }
        ),
    )
)

CROSSREF_MALFORMED = [
    ("truncated JSON", '{"DOI": "' + doi(911) + '", "author": [{"family": "Truncated"'),
    ("missing DOI", '{"type": "journal-article", "title": ["Synthetic Missing DOI"]}'),
    ("DOI with a space", '{"DOI": "10.5555/scholarchain synthetic-p4-0913", "title": ["Synthetic Spaced DOI"]}'),
    ("author not a list", '{"DOI": "' + doi(914) + '", "author": {"family": "Synthetic"}}'),
    ("author without family or name", '{"DOI": "' + doi(915) + '", "author": [{"given": "Only-Given"}]}'),
    ("invalid author ORCID check character (a job also sees a missing title)", '{"DOI": "' + doi(916) + '", "author": [{"family": "Bad", "ORCID": "https://orcid.org/0000-0000-0001-1010"}]}'),
    ("title not a list", '{"DOI": "' + doi(917) + '", "title": "Synthetic String Title"}'),
    (
        "invalid author ORCID check character (only defect: a complete work that a job keeps)",
        dslib.canonical_json(
            {
                "DOI": doi(918),
                "type": "journal-article",
                "title": ["A Synthetic Work With Only An Invalid Author ORCID"],
                "author": [{"given": "Invalid-Orcid", "family": "Synthetic-Author", "sequence": "first", "affiliation": [{"name": "Synthetic University of Example"}], "ORCID": "https://orcid.org/0000-0000-0001-1010", "authenticated-orcid": False}],
                "container-title": ["Synthetic Journal of Placeholders"],
                "issued": {"date-parts": [[2024]]},
                "subject": ["Synthetic Subject Alpha"],
                "URL": f"https://doi.org/{doi(918)}",
            }
        ),
    ),
]


def orcid_malformed_bytes() -> bytes:
    good = orcid(191)
    rec = lambda path_attr, inner: f'<record:record path="/{path_attr}">\n{inner}\n</record:record>'  # noqa: E731
    ident = lambda oid: f"  <common:orcid-identifier>\n    <common:path>{oid}</common:path>\n  </common:orcid-identifier>"  # noqa: E731
    # A lower-case x check character is valid after core section 2 upper-casing (D1 item 5), so the
    # malformed case is an iD whose check character is wrong even after upper-casing: the base of
    # 0000-0000-0001-1931 (check character 1) written with a final lower-case x.
    wrong_x = orcid(193)[:-1] + "x"
    if orcid(193).endswith("X"):
        raise AssertionError("orcid(193) must not end in X")
    work = lambda v: (  # noqa: E731
        "  <activities:activities-summary><activities:works><activities:group><common:external-ids><common:external-id>"
        f"<common:external-id-type>doi</common:external-id-type><common:external-id-value>{v}</common:external-id-value>"
        "</common:external-id></common:external-ids></activities:group></activities:works></activities:activities-summary>"
    )
    cases = [
        ("bad check character", rec("0000-0000-0001-1010", ident("0000-0000-0001-1010"))),
        ("bad check character written as a lower-case x (wrong after upper-casing)", rec(wrong_x, ident(wrong_x))),
        ("missing common:path", rec(good, "  <common:orcid-identifier>\n    <common:uri>https://orcid.org/missing</common:uri>\n  </common:orcid-identifier>")),
        ("record path disagrees with the iD", rec(good, ident(orcid(192)))),
        ("work DOI that fails the DOI pattern after one leading doi: is stripped", rec(good, ident(good) + "\n" + work("doi:11.5555/scholarchain-synthetic-p4-0926"))),
        ("broken XML", rec(good, "  <common:orcid-identifier>\n    <common:path>" + good + "</common:orcid-identifier>")),
    ]
    body = "\n".join(c for _, c in cases)
    text = (
        '<?xml version="1.0" encoding="UTF-8"?>\n'
        f"<!-- {NOTICE}. MALFORMED FIXTURE (Phase 4): every record below is invalid on purpose. Generator: {GENERATOR} v{GENERATOR_VERSION}. -->\n"
        f"<scholarchain-fixture {mss.NS_DECL}>\n{body}\n</scholarchain-fixture>\n"
    )
    return text.encode("utf-8"), [n for n, _ in cases]


# Valid but non-canonical ORCID records (D1 item 5): core CONTRACTS.md section 2 is normative, so a
# lower-case x check character (upper-cased) and a doi:-prefixed work DOI (one leading doi:
# stripped) are valid after normalization. They live in a valid fixture, never in a malformed one;
# Hadoop accepts and normalizes them and counts them as non-canonical (counter group
# ScholarChain.NonCanonicalId, counters ORCID:orcid and ORCID:doi). The NONCANONICAL_ID wording kept
# in this fixture's sidecar text below predates the counter name; the sidecar bytes are unchanged.
NONCANONICAL_REL = "orcid/phase4/noncanonical/orcid-records-phase4.synthetic.noncanonical.xml"
LOWER_X_ORCID = 119  # 0000-0000-0001-119X, written 0000-0000-0001-119x
PREFIXED_DOI_ORCID = 120


def orcid_noncanonical_people() -> list:
    """(person, raw iD as written, raw work DOIs as written, namespaces that are non-canonical)."""
    lower = orcid(LOWER_X_ORCID)
    if not lower.endswith("X"):
        raise AssertionError("the lower-case x case needs an iD whose check character is X")
    return [
        (
            OPerson(LOWER_X_ORCID, "Lowercase", "Synthetic-Checkx", [(1, "A Synthetic Lower-Case Check Character", 2024, [("doi", doi(26))])], employer="Synthetic University of Example", note="iD written with a lower-case x check character everywhere in the record; valid after normalization (core section 2 upper-cases it to " + lower + "); Hadoop counts it as non-canonical"),
            lower[:-1] + "x",
            [doi(26)],
            ["orcid"],
        ),
        (
            OPerson(PREFIXED_DOI_ORCID, "Prefixed", "Synthetic-Doi", [(1, "A Synthetic Prefixed DOI", 2024, [("doi", "doi:" + doi(925))])], employer="Synthetic University of Example", note="work DOI written doi:" + doi(925) + "; valid after normalization (core section 2 strips one leading doi:); Hadoop counts it as non-canonical"),
            orcid(PREFIXED_DOI_ORCID),
            ["doi:" + doi(925)],
            ["doi"],
        ),
    ]


def orcid_noncanonical_bytes() -> bytes:
    bodies = []
    for p, raw_id, _, _ in orcid_noncanonical_people():
        xml = orcid_record_xml(p)
        body = xml.split("\n", 2)[2]  # drop the XML declaration and the per-file comment
        bodies.append(body.replace(orcid(p.n), raw_id).rstrip("\n"))
    text = (
        '<?xml version="1.0" encoding="UTF-8"?>\n'
        f"<!-- {NOTICE}. NON-CANONICAL FIXTURE (Phase 4): every record below is VALID after core section 2 normalization; none is malformed. Generator: {GENERATOR} v{GENERATOR_VERSION}. -->\n"
        "<scholarchain-fixture>\n" + "\n".join(bodies) + "\n</scholarchain-fixture>\n"
    )
    return text.encode("utf-8")


# ORCID external-ID read rule (work order DS4; human decision HP1-3: Hadoop's rule is the
# reference). Each record is valid; it covers a case on which the earlier validator rule (every
# common:external-id at any depth, type matched case-sensitively) and Hadoop's rule (group-level
# common:external-ids only, type stripped and matched case-insensitively) used to disagree. Both
# sides now read the values in "dois" and flag none.
EXTERNAL_ID_RULE_REL = "orcid/phase4/external-id-rule/orcid-records-phase4.synthetic.external-id-rule.xml"
SUMMARY_ONLY_DOI_ORCID = 121
UPPER_TYPE_ORCID = 122


def orcid_external_id_rule_people() -> list:
    """(person, DOIs read by both sides, DOIs present only inside a work:work-summary,
    DOIs the earlier validator rule read, namespaces the earlier validator rule flagged)."""
    summary_only = "doi:" + doi(927)
    return [
        (
            OPerson(
                SUMMARY_ONLY_DOI_ORCID,
                "Summaryonly",
                "Synthetic-Doi",
                [(1, "A Synthetic Work With A Summary-Level DOI", 2024, [("arxiv", "2601.99927")])],
                employer="Synthetic University of Example",
                summary_ids={1: [("doi", summary_only)]},
                note=f"DOI {summary_only} present only inside the work:work-summary (an ORCID 3.0 per-summary copy); the group-level external-ids hold only arxiv 2601.99927. Read by neither side now: no DOI and nothing non-canonical. The earlier validator rule read it at any depth (DOI {doi(927)}, flagged non-canonical doi)",
            ),
            [],
            [summary_only],
            [doi(927)],
            ["doi"],
        ),
        (
            OPerson(
                UPPER_TYPE_ORCID,
                "Uppertype",
                "Synthetic-Doi",
                [(1, "A Synthetic Work With An Upper-Case Type", 2024, [("DOI", doi(928))]), (2, "A Synthetic Work With A Mixed-Case Type", 2024, [("Doi", doi(929))])],
                employer="Synthetic University of Example",
                note=f"group-level external-id types written DOI ({doi(928)}) and Doi ({doi(929)}); read as doi by both sides now (type matched case-insensitively), values canonical. The earlier validator rule matched the type case-sensitively and read neither",
            ),
            [doi(928), doi(929)],
            [],
            [],
            [],
        ),
    ]


def orcid_external_id_rule_bytes() -> bytes:
    bodies = []
    for p, _, _, _, _ in orcid_external_id_rule_people():
        xml = orcid_record_xml(p)
        bodies.append(xml.split("\n", 2)[2].rstrip("\n"))  # drop the XML declaration and the per-file comment
    text = (
        '<?xml version="1.0" encoding="UTF-8"?>\n'
        f"<!-- {NOTICE}. EXTERNAL-ID RULE FIXTURE (Phase 4, work order DS4): every record below is VALID; each covers a case where the earlier validator rule and Hadoop's ORCID external-ID rule disagreed. Generator: {GENERATOR} v{GENERATOR_VERSION}. -->\n"
        "<scholarchain-fixture>\n" + "\n".join(bodies) + "\n</scholarchain-fixture>\n"
    )
    return text.encode("utf-8")


# --------------------------------------------------------------------------------------------
# Assembly
# --------------------------------------------------------------------------------------------


@dataclass
class Fixture:
    source: str
    rel: str  # relative to samples/
    kind: str  # synthetic | malformed
    data: bytes
    sidecar_rel: str
    meta: dict  # sidecar content beyond the common fields
    record_count: Optional[int] = None
    expected_problem_count: Optional[int] = None
    title: str = ""
    stresses: str = ""


def _sidecar(kind: str, source: str, files: list, extra: dict) -> bytes:
    meta = {
        "kind": kind,
        "source_key": source,
        "synthetic": True,
        "fixture_set": FIXTURE_SET,
        "notice": NOTICE,
        "generator": GENERATOR,
        "generator_version": GENERATOR_VERSION,
        "seed": SEED,
        "network": "none",
        "license": LICENSE,
        "files": files,
        "not_real_data": "synthetic coverage; never evidence that a real dataset parses or validates (P4-4)",
    }
    meta.update(extra)
    return (dslib.canonical_json(meta, indent=2) + "\n").encode("utf-8")


def _jsonl(records: list) -> bytes:
    return ("".join(dslib.canonical_json(r) + "\n" for r, _ in records)).encode("utf-8")


def build() -> list:
    """Build every fixture in memory (no I/O). Returns Fixture objects in a fixed order."""
    out: list = []

    def dblp_fixture(name, records, title, stresses, purpose, extra=None):
        data, offsets = render_dblp(records, purpose)
        exp = dblp_expected(records, offsets)
        for row, r in zip(exp["records"], records):
            if r.note:
                row["stresses"] = r.note
        if extra:
            exp.update(extra(offsets))
        rel = f"dblp/phase4/{name}"
        out.append(Fixture("dblp", rel, "synthetic", data, rel + ".provenance.json", {"purpose": purpose, "encoding": "ISO-8859-1", "expected": exp}, exp["record_count"], title=title, stresses=stresses))

    dblp_fixture(
        "dblp-phase4-records.synthetic.xml",
        dblp_main_records(),
        "DBLP record types and adversarial records",
        "all nine record types; teams of 0, 1, 2, 3, 4, 10, 50; homonym suffixes; NFC, NFD, entity and Latin-1 name forms; DTD entities; inline title markup; several and absent ee/DOI; duplicate keys (identical and conflicting); duplicate DOIs (case variants on two keys); one ORCID on two names; www person records",
        "Phase 4 adversarial DBLP records (job 1 and job 6).",
    )
    dblp_fixture(
        "dblp-phase4-giant-team.synthetic.xml",
        dblp_giant_records(),
        "DBLP giant team",
        f"a team of {GIANT_TEAM_SIZE} authors ({GIANT_TEAM_SIZE * (GIANT_TEAM_SIZE - 1) // 2} pairs) between two small records; quadratic pair expansion and oversize-team counters",
        "Phase 4 giant-team fixture.",
    )
    dblp_fixture(
        "dblp-phase4-common-name.synthetic.xml",
        dblp_common_name_records(),
        "DBLP common-name cluster",
        f"{COMMON_NAME_RECORDS} records whose first authors share {COMMON_NAME_KEY} (raw variants with and without homonym suffixes, an initial and a longer given name) and whose titles share {COMMON_TITLE_KEY}; exceeds any block cap below {COMMON_NAME_RECORDS}",
        "Phase 4 common-name cluster fixture.",
        extra=lambda offs: {
            "common_name_cluster": {
                "block_key": COMMON_NAME_KEY,
                "mentions": COMMON_NAME_RECORDS,
                "raw_name_variants": {v: COMMON_NAME_VARIANTS.count(v) for v in sorted(set(COMMON_NAME_VARIANTS))},
                "title_block_key": COMMON_TITLE_KEY,
                "title_block_records": COMMON_NAME_RECORDS,
                "key_basis": "CONTRACTS.md section 2.3 (surnameInitial ignores a trailing four-digit DBLP suffix; titlePrefix with n = 3); the key strings are expectations for core's functions, not computed by core here",
            }
        },
    )
    dblp_fixture(
        "dblp-phase4-split-stress.synthetic.xml",
        dblp_split_records(),
        "DBLP record-boundary (input split) stress",
        "records of varied length (0 to 150 authors, long titles and notes, 0 to 4 ee) in a file of about 215 KB; escaped tags (&lt;/article&gt;) and record-type words in text; set a small split size and every listed straddling record must be read exactly once",
        "Phase 4 record-boundary stress fixture; byte offsets are in the sidecar.",
        extra=lambda offs: {"split_straddling_records": {str(s): straddles(offs, s) for s in SPLIT_SIZES}, "offsets_note": "start and end are byte offsets in the file (end exclusive; start is the '<' of the record's start tag, end follows the '>' of its end tag). A record straddles split size S when start // S != (end - 1) // S."},
    )
    mal = dblp_malformed_bytes()
    rel = "dblp/phase4/malformed/dblp-phase4.synthetic.malformed.xml"
    out.append(Fixture("dblp", rel, "malformed", mal, rel + ".provenance.json", {"purpose": "malformed-input tests (Phase 4); never mixed into a valid sample", "encoding": "ISO-8859-1", "expected_problem_count": len(DBLP_MALFORMED), "cases": [n for n, _ in DBLP_MALFORMED]}, expected_problem_count=len(DBLP_MALFORMED), title="DBLP malformed records", stresses="; ".join(n for n, _ in DBLP_MALFORMED)))

    # OpenAlex
    recs = openalex_records()
    rel = "openalex/phase4/openalex-works-phase4.synthetic.jsonl"
    out.append(Fixture("openalex", rel, "synthetic", _jsonl(recs), rel + ".provenance.json", {"purpose": "Phase 4 OpenAlex works in snapshot JSON Lines form (job 2 and job 3)", "expected": {"record_count": len(recs), "records": [{"line": i, "id": r["id"], "doi": r["doi"], "stresses": n} for i, (r, n) in enumerate(recs, 1)], "abstract_records": sum(1 for r, _ in recs if r["abstract_inverted_index"])}, "abstracts": "every abstract_inverted_index encodes synthetic text that starts with SYNTHETIC ABSTRACT"}, len(recs), title="OpenAlex works", stresses="shared and conflicting DOIs with DBLP; duplicate DOI within OpenAlex; ORCID on two names; institutions, raw affiliations, topics; synthetic abstract_inverted_index; unsupported ids (mag, pmid, pmcid) and synthetic-only ids keys"))
    rel = "openalex/phase4/malformed/openalex-works-phase4.synthetic.malformed.jsonl"
    out.append(Fixture("openalex", rel, "malformed", ("\n".join(b for _, b in OPENALEX_MALFORMED) + "\n").encode("utf-8"), rel + ".provenance.json", {"purpose": "malformed-input tests (Phase 4); never mixed into a valid sample", "expected_problem_count": len(OPENALEX_MALFORMED), "cases": [n for n, _ in OPENALEX_MALFORMED]}, expected_problem_count=len(OPENALEX_MALFORMED), title="OpenAlex malformed works", stresses="; ".join(n for n, _ in OPENALEX_MALFORMED)))

    # Crossref
    recs = crossref_records()
    rel = "crossref/phase4/crossref-works-phase4.synthetic.jsonl"
    out.append(Fixture("crossref", rel, "synthetic", _jsonl(recs), rel + ".provenance.json", {"purpose": "Phase 4 Crossref works in REST message / public data file JSON Lines form (job 2 and job 3)", "expected": {"record_count": len(recs), "records": [{"line": i, "DOI": r["DOI"], "stresses": n} for i, (r, n) in enumerate(recs, 1)], "abstract_records": sum(1 for r, _ in recs if "abstract" in r)}, "abstracts": "every abstract is synthetic JATS text that starts with SYNTHETIC ABSTRACT"}, len(recs), title="Crossref works", stresses="shared and conflicting DOIs and titles; duplicate DOI (case variant) within Crossref; ORCID on two names; affiliations, subjects; synthetic JATS abstracts; alternative-id with a Semantic Scholar-style value; relation id-types arxiv and uri"))
    rel = "crossref/phase4/malformed/crossref-works-phase4.synthetic.malformed.jsonl"
    out.append(Fixture("crossref", rel, "malformed", ("\n".join(b for _, b in CROSSREF_MALFORMED) + "\n").encode("utf-8"), rel + ".provenance.json", {"purpose": "malformed-input tests (Phase 4); never mixed into a valid sample", "expected_problem_count": len(CROSSREF_MALFORMED), "cases": [n for n, _ in CROSSREF_MALFORMED]}, expected_problem_count=len(CROSSREF_MALFORMED), title="Crossref malformed works", stresses="; ".join(n for n, _ in CROSSREF_MALFORMED)))

    # ORCID: one file per record, one shared sidecar
    people = orcid_people()
    files = []
    for p in people:
        oid = orcid(p.n)
        rel = f"orcid/phase4/synthetic/{oid[-3:]}/{oid}-summary.synthetic.xml"
        files.append((rel, orcid_record_xml(p).encode("utf-8"), p))
    side = "orcid/phase4/orcid-phase4.synthetic.provenance.json"
    meta = {
        "purpose": "Phase 4 ORCID record summaries (3.0 layout, one file per iD as in the summaries archive)",
        "expected": {"record_count": len(people), "records": [{"orcid": orcid(p.n), "dois": sorted(v for w in p.works for t, v in w[3] if t == "doi"), "stresses": p.note} for p in people]},
        "record_ids": [orcid(p.n) for p in people],
    }
    for rel, data, p in files:
        out.append(Fixture("orcid", rel, "synthetic", data, side, meta, 1, title="ORCID record summary " + orcid(p.n), stresses=p.note))
    nc = orcid_noncanonical_people()
    nc_meta = {
        "purpose": "Phase 4 ORCID records that are valid only after core CONTRACTS.md section 2 normalization (decision register, D1 decisions, item 5); never malformed",
        "normalization_rule": "core CONTRACTS.md section 2 is normative: orcid upper-cases a final x; doi strips one leading doi: (case-insensitive). Valid after normalization; Hadoop counts each as non-canonical (NONCANONICAL_ID per namespace).",
        "expected": {
            "record_count": len(nc),
            "records": [
                {"orcid": orcid(p.n), "raw_orcid": raw_id, "dois": sorted(parsers.normalize_doi(d) for d in raw_dois), "raw_dois": raw_dois, "noncanonical": ns, "stresses": p.note}
                for p, raw_id, raw_dois, ns in nc
            ],
        },
        "record_ids": [orcid(p.n) for p, _, _, _ in nc],
    }
    out.append(Fixture("orcid", NONCANONICAL_REL, "synthetic", orcid_noncanonical_bytes(), NONCANONICAL_REL + ".provenance.json", nc_meta, len(nc), title="ORCID records valid after normalization (non-canonical)", stresses="; ".join(p.note for p, _, _, _ in nc)))
    er = orcid_external_id_rule_people()
    er_meta = {
        "purpose": "Phase 4 ORCID records on which the earlier validator external-ID rule and Hadoop's rule disagreed (work order DS4; decision register, HP1 review decisions, item 3: Hadoop's rule is the reference); never malformed",
        "read_rule": "only group-level common:external-id elements under activities:activities-summary/activities:works/activities:group/common:external-ids are read; copies inside work:work-summary are not; common:external-id-type is Java String.strip-ed and matched case-insensitively (DOI is doi). Reference: modules/hadoop/HADOOP.md, ORCID normalizer; NonCanonicalIds in Identifiers.scala.",
        "expected": {
            "record_count": len(er),
            "records": [
                {"orcid": orcid(p.n), "dois": read, "noncanonical": [], "summary_only_dois": summary_only, "earlier_validator_rule": {"dois": old_dois, "noncanonical": old_nc}, "stresses": p.note}
                for p, read, summary_only, old_dois, old_nc in er
            ],
        },
        "record_ids": [orcid(p.n) for p, _, _, _, _ in er],
    }
    out.append(Fixture("orcid", EXTERNAL_ID_RULE_REL, "synthetic", orcid_external_id_rule_bytes(), EXTERNAL_ID_RULE_REL + ".provenance.json", er_meta, len(er), title="ORCID external-ID read rule (group level, case-insensitive type)", stresses="; ".join(p.note for p, _, _, _, _ in er)))
    data, cases = orcid_malformed_bytes()
    rel = "orcid/phase4/malformed/orcid-records-phase4.synthetic.malformed.xml"
    out.append(Fixture("orcid", rel, "malformed", data, rel + ".provenance.json", {"purpose": "malformed-input tests (Phase 4); never mixed into a valid sample", "expected_problem_count": len(cases), "cases": cases}, expected_problem_count=len(cases), title="ORCID malformed records", stresses="; ".join(cases)))
    return out


def sidecars(fixtures: list) -> dict:
    """sidecar rel -> bytes (the ORCID summaries share one sidecar)."""
    grouped: dict = {}
    for f in fixtures:
        grouped.setdefault(f.sidecar_rel, []).append(f)
    out = {}
    for rel, fs in grouped.items():
        files = [{"path": f.rel, "sha256": dslib.sha256_bytes(f.data), "bytes": len(f.data)} for f in fs]
        out[rel] = _sidecar(fs[0].kind, fs[0].source, files, fs[0].meta)
    return out


def cross_source_summary() -> list:
    """Rows (doi, dblp keys, openalex ids, crossref DOIs, orcid iDs, titles agree?)."""
    rows = []
    dblp = {}
    for r in dblp_main_records():
        for d in r.raw_dois():
            dblp.setdefault(d.lower(), []).append((r.key, r.title))
    oa_ = {}
    for r, _ in openalex_records():
        if r["doi"]:
            oa_.setdefault(r["doi"][len("https://doi.org/"):].lower(), []).append((r["id"].rsplit("/", 1)[1], r["title"]))
    cr = {}
    for r, _ in crossref_records():
        cr.setdefault(r["DOI"].lower(), []).append((r["DOI"], r["title"][0]))
    oc = {}
    for p in orcid_people():
        for w in p.works:
            for t, v in w[3]:
                if t == "doi":
                    oc.setdefault(v.lower(), []).append(orcid(p.n))
    for d in sorted(set(dblp) | set(oa_) | set(cr) | set(oc)):
        n_sources = sum(1 for m in (dblp, oa_, cr, oc) if d in m)
        if n_sources < 2 and len(oa_.get(d, [])) < 2 and len(cr.get(d, [])) < 2:
            continue
        rows.append((d, dblp.get(d, []), oa_.get(d, []), cr.get(d, []), oc.get(d, [])))
    return rows


def schema_note(fixtures: list) -> bytes:
    L = []
    w = L.append
    w("# Phase 4 synthetic adversarial fixtures")
    w("")
    w(f"Generated by `{GENERATOR}` v{GENERATOR_VERSION} with seed {SEED}; do not edit by hand (rerun the generator). Owner: dataset-engineer.")
    w("")
    w("**Every fixture below is SYNTHETIC.** Each file is named `*synthetic*`; each XML file says SYNTHETIC in a comment, and each valid JSON Lines record says 'Synthetic' in a title or name (JSON Lines has no comments); every sidecar states `synthetic: true`, `fixture_set: phase4` and a SYNTHETIC notice. A test that passes on these files shows behaviour on constructed cases; it is never evidence that a real DBLP, OpenAlex, Crossref or ORCID release parses or validates (P4-4). The real Phase 3 samples remain the only real data in the repository.")
    w("")
    w("All fixtures fit the sample limits (256 KiB per file, 1 MiB per source), so **all are committed**; none is generated only at test time. The tests regenerate every file into a temporary datasets root and compare bytes. Each sidecar holds the machine-readable expected counts (`expected`); the numbers below are the same values.")
    w("")
    w("Synthetic identifiers (never resolve, send to an API or publish them as real): DOIs `10.5555/scholarchain-synthetic-p4-NNNN`; ORCID iDs `0000-0000-0001-1NN?` (valid check characters; the ISNI-range collision risk of `datasets.orcid.synthetic_identifier_risk` applies); OpenAlex `W/A/I99990000000NNN`, `T999900001`; Semantic Scholar-style `CorpusId:9999999990NN` and 40-hex paper IDs (format from `semantic-scholar-identifiers.md`, values invented). arXiv `2601.990NN` and Handle `99999/...` values are invented too.")
    w("")
    w("Counting conventions used by every number here: a **team** is the ordered list of `author` elements of a publication record (every type except `www`); `editor` elements are not team members; `www` records are person or web pages, not publications, and have no team. **Pairs** are n(n-1)/2 per team, summed before any duplicate consolidation. DOIs are counted from `ee` links of the form `https://doi.org/` or `https://dx.doi.org/`; 'distinct' compares lower-cased DOIs (core `normalizeDoi`). Duplicate-key records are counted as separate records; how a job consolidates them is the job's policy.")
    w("")
    for f in fixtures:
        if f.kind == "malformed" or (f.source == "orcid" and f.kind == "synthetic"):
            continue
        exp = f.meta["expected"]
        w(f"## {f.title}: `samples/{f.rel}`")
        w("")
        w(f"Stresses: {f.stresses}.")
        w("")
        w(f"Bytes: {len(f.data)}. Records: **{exp['record_count']}**.")
        if f.source == "dblp":
            w("")
            w("| Count | Value |")
            w("|---|---|")
            w(f"| records by type | {', '.join(f'{k} {v}' for k, v in exp['records_by_type'].items())} |")
            w(f"| publication records (teams) | {exp['publication_records']} |")
            w(f"| www records | {exp['www_records']} |")
            w(f"| team-size histogram (size: records) | {', '.join(f'{k}: {v}' for k, v in exp['team_size_histogram'].items())} |")
            w(f"| largest team | {exp['max_team_size']} |")
            w(f"| author mentions in teams | {exp['author_mentions_total']} |")
            w(f"| candidate pairs, sum of n(n-1)/2 | {exp['pair_count_total']} |")
            w(f"| DOI ee links | {exp['doi_links_total']} |")
            w(f"| distinct DOIs (lower-cased) | {exp['distinct_dois_lowercased']} |")
            w(f"| DOIs on several distinct keys | {', '.join(exp['dois_on_several_distinct_keys']) or 'none'} |")
            dk = ["%s x%d (%s)" % (g["key"], g["records"], "identical" if g["identical"] else "different content") for g in exp["duplicate_key_groups"]]
            w(f"| duplicate-key groups | {'; '.join(dk) or 'none'} |")
            if "split_straddling_records" in exp:
                w(f"| records straddling a split boundary (split size: records) | {', '.join(f'{k}: {v}' for k, v in exp['split_straddling_records'].items())} |")
            if "common_name_cluster" in exp:
                c = exp["common_name_cluster"]
                w(f"| common-name block `{c['block_key']}` | {c['mentions']} mentions, one per record; raw variants: {', '.join(f'{k!r} x{v}' for k, v in c['raw_name_variants'].items())} |")
                w(f"| title block `{c['title_block_key']}` | {c['title_block_records']} records |")
            if len(exp["records"]) <= 40:
                w("")
                w("| # | Type | Key | Authors | Pairs | DOIs | Stresses |")
                w("|---|---|---|---|---|---|---|")
                for i, r in enumerate(exp["records"], 1):
                    a = r.get("authors", f"({r.get('person_name_elements')} names)")
                    w(f"| {i} | {r['type']} | `{r['key']}` | {a} | {r.get('pairs', '-')} | {', '.join(r['dois']) or '-'} | {r.get('stresses', '')} |")
            else:
                w("")
                w("Per-record keys, author counts, pairs, DOIs and byte offsets are listed in the sidecar (`expected.records`).")
        else:
            w("")
            w("| Line | ID | Stresses |")
            w("|---|---|---|")
            for r in exp["records"]:
                w(f"| {r['line']} | `{r.get('id') or r.get('DOI')}` | {r['stresses']} |")
            w(f"\nRecords with a synthetic abstract: {exp['abstract_records']}.")
        w("")
    orc = [f for f in fixtures if f.source == "orcid" and f.kind == "synthetic" and f.rel not in (NONCANONICAL_REL, EXTERNAL_ID_RULE_REL)]
    w(f"## ORCID record summaries: `samples/orcid/phase4/synthetic/*/…-summary.synthetic.xml`")
    w("")
    w(f"One file per iD, as in the summaries archive; shared sidecar `samples/{orc[0].sidecar_rel}`. Records: **{len(orc)}**.")
    w("")
    w("| iD | Work DOIs | Stresses |")
    w("|---|---|---|")
    for r in orc[0].meta["expected"]["records"]:
        w(f"| `{r['orcid']}` | {', '.join(r['dois']) or '-'} | {r['stresses']} |")
    w("")
    ncf = next(f for f in fixtures if f.rel == NONCANONICAL_REL)
    w(f"## ORCID records valid after normalization (non-canonical): `samples/{ncf.rel}`")
    w("")
    w("Core CONTRACTS.md §2 is normative (decision register, D1 decisions, item 5): `orcid` upper-cases a final `x`, and `doi` strips one leading `doi:` (case-insensitive). These records are therefore **valid after normalization; Hadoop counts each as non-canonical** (counter group `ScholarChain.NonCanonicalId`, one counter per `<SOURCE>:<namespace>`, here `ORCID:orcid` and `ORCID:doi`). No fixture lists either form as malformed.")
    w("")
    w(f"Bytes: {len(ncf.data)}. Records: **{ncf.meta['expected']['record_count']}**.")
    w("")
    w("| iD as written | Canonical iD | Work DOIs as written | Canonical DOIs | Non-canonical | Stresses |")
    w("|---|---|---|---|---|---|")
    for r in ncf.meta["expected"]["records"]:
        w(f"| `{r['raw_orcid']}` | `{r['orcid']}` | {', '.join(f'`{d}`' for d in r['raw_dois']) or '-'} | {', '.join(f'`{d}`' for d in r['dois']) or '-'} | {', '.join(r['noncanonical'])} | {r['stresses']} |")
    w("")
    erf = next(f for f in fixtures if f.rel == EXTERNAL_ID_RULE_REL)
    w(f"## ORCID external-ID read rule (group level, case-insensitive type): `samples/{erf.rel}`")
    w("")
    w("Hadoop's ORCID external-ID rule is the reference (decision register, HP1 review decisions, item 3; work order DS4): only the group-level `common:external-id` elements under `activities:activities-summary/activities:works/activities:group/common:external-ids` are read, never the per-summary copies inside `work:work-summary`, and `common:external-id-type` is stripped (Java `String.strip`) and matched case-insensitively (`DOI` is `doi`). `parsers.py` follows it (`ORCID_GROUP_EXTERNAL_ID_PATH`, `orcid_group_external_ids`, `orcid_external_id_namespace`; since work order DS5 also for every core namespace, blank values, the first container and the record path, see `orcid.md`). Each record below is **valid** and covers a case on which the earlier validator rule (every `common:external-id` at any depth, type matched case-sensitively) disagreed with Hadoop. Both sides now read the DOIs listed and flag nothing as non-canonical.")
    w("")
    w(f"Bytes: {len(erf.data)}. Records: **{erf.meta['expected']['record_count']}**.")
    w("")
    w("| iD | DOIs read (both sides) | DOIs only inside `work:work-summary` (not read) | Earlier validator rule: DOIs, non-canonical | Stresses |")
    w("|---|---|---|---|---|")
    for r in erf.meta["expected"]["records"]:
        old = r["earlier_validator_rule"]
        w(f"| `{r['orcid']}` | {', '.join(f'`{d}`' for d in r['dois']) or '-'} | {', '.join(f'`{d}`' for d in r['summary_only_dois']) or '-'} | {', '.join(f'`{d}`' for d in old['dois']) or '-'}; {', '.join(old['noncanonical']) or 'none'} | {r['stresses']} |")
    w("")
    w("## Non-canonical rule: URL carriers and whitespace (work order DS3, R13b M2)")
    w("")
    w("`parsers.py` lists in each parsed record's `noncanonical` field the namespaces in which at least one raw value is valid under core §2 but differs from its normal form beyond the carrier the source format defines (`is_canonical_in_carrier`). The per-source schema notes (`dblp.md`, `crossref.md`, `openalex.md`, `orcid.md`, sections \"Identifier read rules\") state the same rule per field.")
    w("")
    w("| Source field | Namespace | Carrier (canonical as written) | Whitespace |")
    w("|---|---|---|---|")
    doi_carriers = ", ".join(f"`{c}`" for c in parsers.DOI_URL_CARRIERS)
    orcid_carriers = ", ".join(f"`{c}`" for c in parsers.ORCID_URL_CARRIERS)
    w(f"| DBLP `ee` text | doi | exactly one of {doi_carriers}, then the normal form | Java `String.strip` only (`java_strip`) |")
    w("| DBLP `author/@orcid` | orcid | none: the bare hyphenated normal form | not stripped |")
    w("| Crossref `DOI` | doi | none: the bare normal form | not stripped |")
    w(f"| Crossref `author[].ORCID` | orcid | exactly one of {orcid_carriers}, then the normal form | not stripped |")
    w(f"| OpenAlex `doi` | doi | exactly one of {doi_carriers}, then the normal form (required: a value that is not a DOI URL is malformed) | not stripped |")
    w(f"| OpenAlex `authorships[].author.orcid` | orcid | exactly one of {orcid_carriers}, then the normal form | not stripped |")
    w("| ORCID `common:orcid-identifier/common:path` | orcid | none: the bare hyphenated normal form | Java `String.strip` only (`java_strip`) |")
    w("| ORCID work `common:external-id-value` (group-level `common:external-ids` only; type `doi` after `java_strip`, case-insensitive) | doi | none: the bare normal form | Java `String.strip` only (`java_strip`) |")
    w("")
    w("A value is non-canonical when it is not exactly a listed carrier (lower-case) followed by the normal form, or, where the read path strips, when surrounding whitespace was stripped. `java_strip` removes only Java `Character.isWhitespace` characters; U+00A0, U+2007, U+202F and U+0085 are never stripped, so a value that carries one is rejected as core rejects it (CONTRACTS.md §2.0). Exceptions where a value core §2 accepts is malformed here: surrounding whitespace on a path that does not strip, an OpenAlex `doi` that is not a DOI URL (open point for the human, review R13b), and values whose acceptance depends on Unicode NFC (the parsers apply none). A DBLP `ee` that is not a DOI URL yields no DOI and is not malformed. No fixture in this set exercises surrounding whitespace; the unit tests in `datasets/tests/test_normalization.py` do.")
    w("")
    w("## Malformed fixtures (one invalid record per case)")
    w("")
    w("`parsers.py` reports exactly one problem per case and no valid record (checked by the validator); it applies the core §2 normalization steps above first, so every listed case is malformed under core §2. Whether a Hadoop job rejects the whole record or only a field (for example an invalid ORCID attribute or a malformed person key) is the job's policy; the case list lets a test assert either. Each OpenAlex and Crossref fixture ends with one record whose **only** defect is an invalid author ORCID (R4-MINOR-4): `parsers.py` reports that ORCID, while a job that keeps the work and reports the ORCID accepts the record. The earlier invalid-ORCID records of those two fixtures carry a second defect that a job checks (named in the case list) and are kept for the existing tests.")
    w("")
    w("| File | Expected problems | Cases, in file order |")
    w("|---|---|---|")
    for f in fixtures:
        if f.kind == "malformed":
            w(f"| `samples/{f.rel}` | {f.expected_problem_count} | {f.stresses} |")
    w("")
    w("## Cross-source linkage (lower-cased DOIs)")
    w("")
    w("| DOI | DBLP | OpenAlex | Crossref records | ORCID | Raw titles (a final period ignored) |")
    w("|---|---|---|---|---|---|")
    for d, db, o, c, oc in cross_source_summary():
        titles = {t.rstrip(".") for _, t in db + o + c}
        verdict = "one title" if len(titles) <= 1 else f"{len(titles)} different raw titles"
        w(f"| `{d}` | {', '.join(f'`{k}`' for k, _ in db) or '-'} | {', '.join(i for i, _ in o) or '-'} | {len(c) or '-'} | {', '.join(oc) or '-'} | {verdict} |")
    w("")
    w(f"ORCID iD `{orcid(CONFLICT_ORCID)}` appears on two names: 'Synthetic Conflict-One' (DBLP `conf/synthp4/Team02`, `homepages/zz/9100005`, OpenAlex W…0002, Crossref `{doi(2)}`, and the ORCID record) and 'Synthetic Conflict-Two' (DBLP `journals/synthp4/OrcidConflict24`, OpenAlex W…0006, Crossref `{doi(15)}`).")
    w("")
    w("The DBLP title of `journals/synthp4/Markup24` (inline `sub`, `i`, `sup`, `tt` and `&amp;`) and the Crossref title of the same DOI (JATS-style tags as text) are expected to give the same `title-norm-v1` value, `on h2o synthetic x2 graphs` (CONTRACTS.md §2.2, worked by hand; core's `TextNormalization.title` is authoritative). The three forms of 'Jürgen Synthetic-Umlaut' in DBLP (entity `&uuml;`, Latin-1 byte, NFD `u&#776;`) decode to two strings that are equal after NFC.")
    w("")
    w("## Unsupported and unknown identifiers")
    w("")
    w("Expected to be preserved and reported, never silently dropped (P4-3): OpenAlex `ids.mag`, `ids.pmid`, `ids.pmcid`, and the synthetic-only keys `ids.semantic_scholar_style` (`CorpusId:…`) and `ids.scholarchain_unknown_namespace` (these two keys do not occur in real OpenAlex data); Crossref `alternative-id` (`CorpusId:…`, a publisher-internal value) and `relation` id-type `uri`; ORCID external-id types `other-id` (`CorpusId:…`), `pmc` and the invented `scholarchain-unknown-type`; DBLP `ee` links to `example.org` and `hdl.handle.net`. Supported namespaces in the same records: DOI, ORCID, OpenAlex, arXiv (DBLP `ee` `https://arxiv.org/abs/…`, Crossref relation id-type `arxiv`, ORCID type `arxiv`).")
    w("")
    return ("\n".join(L) + "\n").encode("utf-8")


def generate(out_root: Path, schema_root: Optional[Path] = None) -> list:
    """Write every fixture, sidecar and the schema note. Returns [(path, changed)]."""
    root = dslib.ensure_under_datasets(out_root)
    written = []
    fixtures = build()
    for f in fixtures:
        if len(f.data) > dslib.SAMPLE_FILE_MAX_BYTES:
            raise DatasetError(f"{f.rel} would exceed the per-file sample limit ({len(f.data)} bytes)")
        written.append((root / f.rel, dslib.write_if_changed(root / f.rel, f.data)))
    for rel, data in sidecars(fixtures).items():
        written.append((root / rel, dslib.write_if_changed(root / rel, data)))
    if schema_root is not None:
        target = dslib.ensure_under_datasets(schema_root / SCHEMA_NOTE)
        written.append((target, dslib.write_if_changed(target, schema_note(fixtures))))
    return written


def manifest_entries() -> dict:
    """source -> list of manifest sample entries (for pasting into dataset-manifest.yaml)."""
    fixtures = build()
    sides = sidecars(fixtures)
    out: dict = {}
    for f in fixtures:
        e = {"path": f"samples/{f.rel}", "kind": f.kind, "fixture_set": FIXTURE_SET, "sha256": dslib.sha256_bytes(f.data), "bytes": len(f.data)}
        if f.kind == "malformed":
            e["expected_problem_count"] = f.expected_problem_count
        else:
            e["record_count"] = f.record_count
        e["provenance"] = f"samples/{f.sidecar_rel}"
        e["provenance_sha256"] = dslib.sha256_bytes(sides[f.sidecar_rel])
        out.setdefault(f.source, []).append(e)
    return out


def main(argv: Optional[list] = None) -> int:
    ap = argparse.ArgumentParser(prog="make_phase4_fixtures.py", description=__doc__.split("\n\n")[0], epilog=__doc__.split("\n\n", 1)[1], formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out-root", default=str(dslib.DATASETS_ROOT / "samples"), help="samples root under datasets/ (default datasets/samples)")
    ap.add_argument("--schema-root", default=str(dslib.DATASETS_ROOT), help=f"datasets root that receives {SCHEMA_NOTE} (default datasets/)")
    ap.add_argument("--no-schema-note", action="store_true", help=f"do not write {SCHEMA_NOTE}")
    ap.add_argument("--print-manifest-entries", action="store_true", help="print the manifest sample entries as YAML and write nothing")
    args = ap.parse_args(argv)
    try:
        if args.print_manifest_entries:
            import yaml  # PyYAML, as for the manifest

            print(yaml.safe_dump(manifest_entries(), sort_keys=False, allow_unicode=True), end="")
            return 0
        for path, changed in generate(Path(args.out_root), None if args.no_schema_note else Path(args.schema_root)):
            print(f"{'written' if changed else 'unchanged'}: {path}")
    except DatasetError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
