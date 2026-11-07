"""Per-source raw-record parsers used by the sample scripts and the manifest validator.

Each parser returns ``ParseResult(records, problems)``. Every input record either becomes a
parsed record or produces at least one ``Problem``; nothing is skipped silently. Text between
records that is not recognised (for example a truncated or unclosed element) is reported too.

The parsers extract only the raw fields the schema notes name (record ID, identifiers, authors,
title, year). They do not normalise identifiers: normalisation belongs to core
(``modules/core``, domain-engineer), per shared contract S2.
"""

from __future__ import annotations

import html.entities
import json
import re
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from typing import Optional

sys.dont_write_bytecode = True

# --------------------------------------------------------------------------------------------
# Common result types and identifier syntax checks
# --------------------------------------------------------------------------------------------


@dataclass(frozen=True)
class Problem:
    location: str  # "record 3", "line 7", "offset 120"
    record_id: Optional[str]
    message: str

    def __str__(self) -> str:
        rid = f" [{self.record_id}]" if self.record_id else ""
        return f"{self.location}{rid}: {self.message}"


@dataclass
class ParseResult:
    records: list = field(default_factory=list)
    problems: list = field(default_factory=list)


# DOI syntax: the same rule as core (modules/core/CONTRACTS.md section 2, ExternalIds.normalizeDoi
# in Namespaces.scala): "10." + 4 to 9 ASCII digits, optional dot-separated digit groups
# (sub-registrant form, for example 10.1000.10/x), "/", and a suffix without any character of
# DOI_REJECTED_CHARS. This checks syntax only; it does not normalize (case folding and prefix
# stripping belong to core).
#
# DOI_REJECTED_CHARS is core's DOI whitespace rejection set (CONTRACTS.md section 2,
# Namespaces.scala isDoiRejectedChar; review 02 NEW-N2), written out explicitly instead of
# Python's \s so that both sides reject exactly the same characters:
#   * Java Character.isISOControl: U+0000-U+001F and U+007F-U+009F;
#   * Java Character.isWhitespace: the Unicode space, line and paragraph separators (Zs, Zl,
#     Zp) except U+00A0, U+2007 and U+202F, plus U+0009-U+000D and U+001C-U+001F (controls);
#   * the three non-breaking spaces U+00A0, U+2007 and U+202F.
# Together: every ISO control character and every Zs, Zl and Zp character.
DOI_REJECTED_CHARS = (
    "\x00-\x20"  # ISO controls U+0000-U+001F and SPACE U+0020 (Zs)
    "\x7f-\xa0"  # ISO controls U+007F-U+009F and NO-BREAK SPACE U+00A0 (Zs)
    " "  # OGHAM SPACE MARK (Zs)
    " - "  # EN QUAD .. HAIR SPACE (Zs), including FIGURE SPACE U+2007
    "  "  # LINE SEPARATOR (Zl), PARAGRAPH SEPARATOR (Zp)
    " "  # NARROW NO-BREAK SPACE (Zs)
    " "  # MEDIUM MATHEMATICAL SPACE (Zs)
    "　"  # IDEOGRAPHIC SPACE (Zs)
)
_DOI_BODY = rf"10\.[0-9]{{4,9}}(?:\.[0-9]+)*/[^{DOI_REJECTED_CHARS}]+"
# fullmatch at every call site, and \Z rather than $, so a trailing newline is never accepted
# (review 02 NEW-N1).
DOI_RE = re.compile(rf"^{_DOI_BODY}\Z")
DOI_URL_RE = re.compile(rf"^https?://(?:dx\.)?doi\.org/({_DOI_BODY})\Z", re.IGNORECASE)


def doi_syntax_ok(value: object) -> bool:
    """True if ``value`` is a bare DOI that core's DOI rule accepts (syntax only)."""
    return isinstance(value, str) and bool(DOI_RE.fullmatch(value))



ORCID_BARE_RE = re.compile(r"^\d{4}-\d{4}-\d{4}-\d{3}[\dX]$")
ORCID_URL_RE = re.compile(r"^https?://orcid\.org/(\d{4}-\d{4}-\d{4}-\d{3}[\dX])$")
OPENALEX_WORK_RE = re.compile(r"^https://openalex\.org/W\d+$")
OPENALEX_AUTHOR_RE = re.compile(r"^https://openalex\.org/A\d+$")
DBLP_KEY_RE = re.compile(r"^[A-Za-z0-9_\-]+(?:/[A-Za-z0-9_\-+.']+)+$")
DBLP_PID_KEY_RE = re.compile(r"^homepages/[0-9a-z]+/[0-9A-Za-z\-]+$")
DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
YEAR_RE = re.compile(r"^\d{4}$")


def orcid_check_digit(base15: str) -> str:
    """ISO 7064 MOD 11-2 check character for the first 15 digits of an ORCID iD."""
    total = 0
    for ch in base15:
        total = (total + int(ch)) * 2
    result = (12 - total % 11) % 11
    return "X" if result == 10 else str(result)


def orcid_is_valid(orcid: str) -> bool:
    if not ORCID_BARE_RE.fullmatch(orcid):
        return False
    digits = orcid.replace("-", "")
    return orcid_check_digit(digits[:15]) == digits[15]


# --------------------------------------------------------------------------------------------
# XML record splitting (DBLP and ORCID)
# --------------------------------------------------------------------------------------------

_XML_BUILTIN_ENTITIES = {"amp", "lt", "gt", "quot", "apos"}
_ENTITY_RE = re.compile(r"&([A-Za-z][A-Za-z0-9]*);")


def resolve_html_entities(chunk: str) -> tuple[str, list[str]]:
    """Replace named entities from the HTML/ISO-8859-1 set (as declared by dblp.dtd) by
    numeric references. Returns the text and the list of undefined entity names."""
    undefined: list[str] = []

    def repl(m: re.Match) -> str:
        name = m.group(1)
        if name in _XML_BUILTIN_ENTITIES:
            return m.group(0)
        cp = html.entities.name2codepoint.get(name)
        if cp is None:
            undefined.append(name)
            return m.group(0)
        return f"&#{cp};"

    return _ENTITY_RE.sub(repl, chunk), undefined


def _split_records(text: str, record_re: re.Pattern, allowed_filler: re.Pattern):
    """Yield (offset, chunk) for every record match and (offset, leftover) for unknown text."""
    pos = 0
    out = []
    for m in record_re.finditer(text):
        gap = text[pos : m.start()]
        leftover = allowed_filler.sub("", gap)
        if leftover.strip():
            out.append(("leftover", pos, leftover.strip()))
        out.append(("record", m.start(), m.group(0)))
        pos = m.end()
    gap = text[pos:]
    leftover = allowed_filler.sub("", gap)
    if leftover.strip():
        out.append(("leftover", pos, leftover.strip()))
    return out


def _itertext(el: ET.Element) -> str:
    return "".join(el.itertext())


def decode_xml_bytes(data: bytes) -> str:
    """Decode by the XML declaration's encoding (DBLP declares ISO-8859-1); default UTF-8."""
    head = data[:200].decode("ascii", errors="replace")
    m = re.search(r'encoding="([A-Za-z0-9_\-]+)"', head)
    enc = m.group(1) if m else "utf-8"
    return data.decode(enc)


# --------------------------------------------------------------------------------------------
# DBLP
# --------------------------------------------------------------------------------------------

DBLP_RECORD_TYPES = (
    "article",
    "inproceedings",
    "proceedings",
    "book",
    "incollection",
    "phdthesis",
    "mastersthesis",
    "www",
    "data",
)
DBLP_RECORD_RE = re.compile(
    r"<(" + "|".join(DBLP_RECORD_TYPES) + r")\b[^>]*>.*?</\1>", re.DOTALL
)
DBLP_FILLER_RE = re.compile(
    r"<\?xml[^>]*\?>|<!DOCTYPE[^>]*>|<!--.*?-->|</?dblp>", re.DOTALL
)


def parse_dblp_text(text: str) -> ParseResult:
    result = ParseResult()
    index = 0
    for kind, offset, chunk in _split_records(text, DBLP_RECORD_RE, DBLP_FILLER_RE):
        if kind == "leftover":
            snippet = chunk[:80].replace("\n", " ")
            result.problems.append(
                Problem(f"offset {offset}", None, f"unparsed content (truncated or unknown element): {snippet!r}")
            )
            continue
        index += 1
        loc = f"record {index}"
        resolved, undefined = resolve_html_entities(chunk)
        key_guess = re.search(r'\bkey="([^"]*)"', chunk)
        rid = key_guess.group(1) if key_guess else None
        if undefined:
            result.problems.append(Problem(loc, rid, "undefined entity: " + ", ".join(f"&{u};" for u in undefined)))
            continue
        try:
            el = ET.fromstring(resolved)
        except ET.ParseError as exc:
            result.problems.append(Problem(loc, rid, f"XML parse error: {exc}"))
            continue
        problems_before = len(result.problems)
        key = el.get("key")
        if not key:
            result.problems.append(Problem(loc, None, "missing required attribute key"))
        elif not DBLP_KEY_RE.fullmatch(key):
            result.problems.append(Problem(loc, key, f"malformed DBLP key {key!r}"))
        mdate = el.get("mdate")
        if mdate is not None and not DATE_RE.fullmatch(mdate):
            result.problems.append(Problem(loc, key, f"malformed mdate {mdate!r}"))
        year_el = el.find("year")
        year = year_el.text.strip() if year_el is not None and year_el.text else None
        if year is not None and not YEAR_RE.fullmatch(year):
            result.problems.append(Problem(loc, key, f"malformed year {year!r}"))
        authors = []
        for a in el.findall("author"):
            name = _itertext(a).strip()
            if not name:
                result.problems.append(Problem(loc, key, "empty author element"))
            orcid = a.get("orcid")
            if orcid is not None and not orcid_is_valid(orcid):
                result.problems.append(Problem(loc, key, f"invalid ORCID attribute {orcid!r}"))
            authors.append({"name": name, "orcid": orcid})
        ees = [(_itertext(e).strip()) for e in el.findall("ee")]
        dois = []
        for ee in ees:
            m = DOI_URL_RE.fullmatch(ee)
            if m:
                dois.append(m.group(1))
        title_el = el.find("title")
        title = _itertext(title_el).strip() if title_el is not None else None
        if el.tag != "www" and not title:
            result.problems.append(Problem(loc, key, "missing title"))
        if el.tag == "www" and key and key.startswith("homepages/") and not DBLP_PID_KEY_RE.fullmatch(key):
            result.problems.append(Problem(loc, key, f"malformed person PID key {key!r}"))
        if len(result.problems) > problems_before:
            continue
        result.records.append(
            {
                "type": el.tag,
                "offset": offset,
                "key": key,
                "mdate": mdate,
                "authors": authors,
                "title": title,
                "year": year,
                "ee": ees,
                "dois": dois,
                "pid": key[len("homepages/") :] if el.tag == "www" and key.startswith("homepages/") else None,
            }
        )
    return result


def parse_dblp_bytes(data: bytes) -> ParseResult:
    try:
        text = decode_xml_bytes(data)
    except (LookupError, UnicodeDecodeError) as exc:
        return ParseResult(problems=[Problem("file", None, f"cannot decode XML: {exc}")])
    return parse_dblp_text(text)


# --------------------------------------------------------------------------------------------
# JSON Lines (Crossref, OpenAlex)
# --------------------------------------------------------------------------------------------


def _parse_jsonl(data: bytes, check) -> ParseResult:
    result = ParseResult()
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError as exc:
        return ParseResult(problems=[Problem("file", None, f"not UTF-8: {exc}")])
    for lineno, line in enumerate(text.split("\n"), start=1):
        if not line.strip():
            continue
        loc = f"line {lineno}"
        try:
            obj = json.loads(line)
        except json.JSONDecodeError as exc:
            result.problems.append(Problem(loc, None, f"invalid JSON: {exc.msg}"))
            continue
        if not isinstance(obj, dict):
            result.problems.append(Problem(loc, None, f"expected a JSON object, got {type(obj).__name__}"))
            continue
        before = len(result.problems)
        rec = check(obj, loc, result.problems)
        if len(result.problems) == before and rec is not None:
            result.records.append(rec)
        elif len(result.problems) == before:
            result.problems.append(Problem(loc, None, "record rejected"))
    return result


def _check_orcid_url(value, loc, rid, problems, what):
    if value is None:
        return None
    if not isinstance(value, str):
        problems.append(Problem(loc, rid, f"{what} must be a string"))
        return None
    m = ORCID_URL_RE.fullmatch(value)
    if not m or not orcid_is_valid(m.group(1)):
        problems.append(Problem(loc, rid, f"invalid {what} {value!r}"))
        return None
    return m.group(1)


def _crossref_check(obj, loc, problems):
    doi = obj.get("DOI")
    if not isinstance(doi, str) or not doi:
        problems.append(Problem(loc, None, "missing required field DOI"))
        return None
    if not DOI_RE.fullmatch(doi):
        problems.append(Problem(loc, doi, f"malformed DOI {doi!r} (must start with '10.')"))
        return None
    authors = obj.get("author", [])
    if not isinstance(authors, list):
        problems.append(Problem(loc, doi, "author must be a list"))
        return None
    parsed_authors = []
    for i, a in enumerate(authors):
        if not isinstance(a, dict):
            problems.append(Problem(loc, doi, f"author[{i}] must be an object"))
            continue
        if not (a.get("family") or a.get("name")):
            problems.append(Problem(loc, doi, f"author[{i}] has neither family nor name"))
        orcid = _check_orcid_url(a.get("ORCID"), loc, doi, problems, f"author[{i}].ORCID")
        parsed_authors.append(
            {"given": a.get("given"), "family": a.get("family"), "name": a.get("name"), "orcid": orcid, "sequence": a.get("sequence")}
        )
    title = obj.get("title")
    if title is not None and not isinstance(title, list):
        problems.append(Problem(loc, doi, "title must be a list of strings"))
    return {"doi": doi, "type": obj.get("type"), "authors": parsed_authors, "title": (title or [None])[0] if isinstance(title, list) else None}


def parse_crossref_bytes(data: bytes) -> ParseResult:
    return _parse_jsonl(data, _crossref_check)


def _openalex_check(obj, loc, problems):
    wid = obj.get("id")
    if not isinstance(wid, str) or not wid:
        problems.append(Problem(loc, None, "missing required field id"))
        return None
    if not OPENALEX_WORK_RE.fullmatch(wid):
        problems.append(Problem(loc, wid, f"malformed OpenAlex work id {wid!r}"))
        return None
    doi_url = obj.get("doi")
    doi = None
    if doi_url is not None:
        m = DOI_URL_RE.fullmatch(doi_url) if isinstance(doi_url, str) else None
        if not m:
            problems.append(Problem(loc, wid, f"malformed doi {doi_url!r}"))
        else:
            doi = m.group(1)
    authorships = obj.get("authorships", [])
    if not isinstance(authorships, list):
        problems.append(Problem(loc, wid, "authorships must be a list"))
        return None
    authors = []
    for i, au in enumerate(authorships):
        a = au.get("author") if isinstance(au, dict) else None
        if not isinstance(a, dict):
            problems.append(Problem(loc, wid, f"authorships[{i}].author missing"))
            continue
        aid = a.get("id")
        if aid is not None and not (isinstance(aid, str) and OPENALEX_AUTHOR_RE.fullmatch(aid)):
            problems.append(Problem(loc, wid, f"authorships[{i}].author.id malformed {aid!r}"))
        orcid = _check_orcid_url(a.get("orcid"), loc, wid, problems, f"authorships[{i}].author.orcid")
        authors.append({"id": aid, "display_name": a.get("display_name"), "orcid": orcid, "position": au.get("author_position")})
    return {"id": wid, "doi": doi, "authors": authors, "title": obj.get("title"), "year": obj.get("publication_year")}


def parse_openalex_bytes(data: bytes) -> ParseResult:
    return _parse_jsonl(data, _openalex_check)


# --------------------------------------------------------------------------------------------
# ORCID record XML (3.0 record schema, synthetic samples only)
# --------------------------------------------------------------------------------------------

ORCID_NS = {
    "record": "http://www.orcid.org/ns/record",
    "common": "http://www.orcid.org/ns/common",
    "person": "http://www.orcid.org/ns/person",
    "personal-details": "http://www.orcid.org/ns/personal-details",
    "activities": "http://www.orcid.org/ns/activities",
    "work": "http://www.orcid.org/ns/work",
    "employment": "http://www.orcid.org/ns/employment",
}
ORCID_RECORD_RE = re.compile(r"<record:record\b.*?</record:record>", re.DOTALL)
ORCID_FILLER_RE = re.compile(r"<\?xml[^>]*\?>|<!--.*?-->|</?scholarchain-fixture[^>]*>", re.DOTALL)
_NS_DECL = " ".join(f'xmlns:{p}="{u}"' for p, u in ORCID_NS.items())


def parse_orcid_text(text: str) -> ParseResult:
    result = ParseResult()
    index = 0
    for kind, offset, chunk in _split_records(text, ORCID_RECORD_RE, ORCID_FILLER_RE):
        if kind == "leftover":
            result.problems.append(Problem(f"offset {offset}", None, f"unparsed content: {chunk[:80]!r}"))
            continue
        index += 1
        loc = f"record {index}"
        # Records inside a fixture file may rely on namespace declarations of a wrapper; add any
        # missing ones so that each record parses on its own.
        head_end = chunk.index(">")
        head = chunk[:head_end]
        extra = " ".join(f'xmlns:{p}="{u}"' for p, u in ORCID_NS.items() if f"xmlns:{p}=" not in head)
        standalone = chunk[: len("<record:record")] + (" " + extra if extra else "") + chunk[len("<record:record") :]
        try:
            el = ET.fromstring(standalone)
        except ET.ParseError as exc:
            result.problems.append(Problem(loc, None, f"XML parse error: {exc}"))
            continue
        before = len(result.problems)
        path_el = el.find("common:orcid-identifier/common:path", ORCID_NS)
        path = path_el.text.strip() if path_el is not None and path_el.text else None
        root_path = (el.get("path") or "").lstrip("/") or None
        if not path:
            result.problems.append(Problem(loc, root_path, "missing common:orcid-identifier/common:path"))
        elif not orcid_is_valid(path):
            result.problems.append(Problem(loc, path, f"invalid ORCID iD {path!r} (format or ISO 7064 MOD 11-2 check digit)"))
        elif root_path and root_path != path:
            result.problems.append(Problem(loc, path, f"record path {root_path!r} disagrees with orcid-identifier {path!r}"))
        given = el.find("person:person/person:name/personal-details:given-names", ORCID_NS)
        family = el.find("person:person/person:name/personal-details:family-name", ORCID_NS)
        dois = []
        for ext in el.iterfind(".//common:external-id", ORCID_NS):
            t = ext.find("common:external-id-type", ORCID_NS)
            v = ext.find("common:external-id-value", ORCID_NS)
            if t is not None and (t.text or "").strip() == "doi":
                val = (v.text or "").strip() if v is not None else ""
                if not DOI_RE.fullmatch(val):
                    result.problems.append(Problem(loc, path, f"malformed work DOI {val!r}"))
                else:
                    dois.append(val)
        orgs = sorted(
            {(o.text or "").strip() for o in el.iterfind(".//employment:employment-summary/common:organization/common:name", ORCID_NS)}
        )
        if len(result.problems) > before:
            continue
        result.records.append(
            {
                "orcid": path,
                "given_names": given.text if given is not None else None,
                "family_name": family.text if family is not None else None,
                "dois": sorted(set(dois)),
                "employers": orgs,
            }
        )
    return result


def parse_orcid_bytes(data: bytes) -> ParseResult:
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError as exc:
        return ParseResult(problems=[Problem("file", None, f"not UTF-8: {exc}")])
    return parse_orcid_text(text)


PARSERS = {
    "dblp": parse_dblp_bytes,
    "crossref": parse_crossref_bytes,
    "openalex": parse_openalex_bytes,
    "orcid": parse_orcid_bytes,
}


def source_record_id(source_key: str, record: dict) -> Optional[str]:
    """The raw value from which Provenance.sourceRecordIds would be taken (shared contract S4)."""
    return {
        "dblp": record.get("key"),
        "crossref": record.get("doi"),
        "openalex": record.get("id"),
        "orcid": record.get("orcid"),
    }.get(source_key)
