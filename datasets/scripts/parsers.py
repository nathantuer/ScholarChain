"""Per-source raw-record parsers used by the sample scripts and the manifest validator.

Each parser returns ``ParseResult(records, problems)``. Every input record either becomes a
parsed record or produces at least one ``Problem``; nothing is skipped silently. Text between
records that is not recognised (for example a truncated or unclosed element) is reported too.

The parsers extract only the raw fields the schema notes name (record ID, identifiers, authors,
title, year). DOI and ORCID values are checked and returned in their core section 2 normal form
(``normalize_doi``, ``normalize_orcid``), and each record lists in ``noncanonical`` the namespaces
whose raw value differed from that form; the rule itself belongs to core (``modules/core``,
domain-engineer), per shared contract S2, and core's ExternalIds remains authoritative. Other
identifiers (record keys, OpenAlex IDs) are returned as written.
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
# DOI_REJECTED_CHARS. DOI_RE checks syntax only; normalize_doi applies the prefix stripping and
# lower-casing of core section 2 before it.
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
    "\u1680"  # OGHAM SPACE MARK (Zs)
    "\u2000-\u200a"  # EN QUAD .. HAIR SPACE (Zs), including FIGURE SPACE U+2007
    "\u2028\u2029"  # LINE SEPARATOR (Zl), PARAGRAPH SEPARATOR (Zp)
    "\u202f"  # NARROW NO-BREAK SPACE (Zs)
    "\u205f"  # MEDIUM MATHEMATICAL SPACE (Zs)
    "\u3000"  # IDEOGRAPHIC SPACE (Zs)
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
    """True for a canonical bare iD (upper-case X; the check character verified)."""
    if not ORCID_BARE_RE.fullmatch(orcid):
        return False
    digits = orcid.replace("-", "")
    return orcid_check_digit(digits[:15]) == digits[15]


# Normalization steps of core section 2 that the dataset parsers apply before the syntax check
# (decision register, "D1 decisions", item 5: core section 2 is normative). The ``doi`` and
# ``orcid`` rules below follow core section 2 (prefix strip, case folding, compact ORCID form);
# core's ExternalIds remains authoritative. A value that core section 2 accepts is listed as
# malformed here only in these stated exceptions (work order DS3, R13b M2):
#   * surrounding whitespace in a field that is read without stripping (JSON fields, the DBLP
#     ``@orcid`` attribute; see "Surrounding whitespace" below): core strips it, the validator
#     rejects it;
#   * an OpenAlex ``doi`` that is not a DOI URL (for example a bare DOI or ``doi:10.…``): the
#     source format defines the field as a DOI URL, so only a DOI URL carrier is accepted there
#     (open point for the human, review R13b);
#   * no Unicode NFC here (as before), so a value whose acceptance depends on NFC can differ.
# A DBLP ``ee`` that is not a DOI URL is not malformed: it is a non-DOI electronic edition and
# yields no DOI.
#
# Non-canonical (the ``noncanonical`` field of every parsed record): the namespaces in which at
# least one raw value differs from its section 2 normal form beyond the carrier the source format
# itself defines. Carriers: a DBLP ``ee`` and an OpenAlex ``doi`` are DOI URLs, and a Crossref
# ``ORCID`` and an OpenAlex ``author.orcid`` are ORCID URLs, so a value that is exactly one
# lower-case carrier prefix (``DOI_URL_CARRIERS``, ``ORCID_URL_CARRIERS``) followed by the normal
# form is canonical. A Crossref ``DOI``, a DBLP ``@orcid``, an ORCID ``common:path`` and an ORCID
# work ``external-id-value`` are compared as written. Surrounding whitespace that a read path strips
# (``java_strip``) makes the value non-canonical in its namespace.
DOI_URL_CARRIERS = ("https://doi.org/", "http://doi.org/", "https://dx.doi.org/", "http://dx.doi.org/")
ORCID_URL_CARRIERS = ("https://orcid.org/", "http://orcid.org/")


def is_canonical_in_carrier(raw: str, normal: str, carriers: tuple) -> bool:
    """True when ``raw`` is one carrier prefix followed by exactly ``normal``."""
    return any(raw == c + normal for c in carriers)


# Surrounding whitespace (work order DS3, R13b M1). Core section 2 applies Java ``String.strip``,
# which removes only Java ``Character.isWhitespace`` characters at the ends; the non-breaking
# spaces U+00A0, U+2007, U+202F and the control U+0085 are not stripped and are then rejected by the
# DOI whitespace rejection set (CONTRACTS.md section 2.0) or fail the ORCID pattern. Python's
# ``str.strip`` also removes those, so it is never used on an identifier. Per read path:
#   * XML element text (DBLP ``ee``, ORCID ``common:path``, ORCID work ``external-id-type`` and
#     ``external-id-value``): ``java_strip``; a stripped value is non-canonical in its namespace;
#   * XML attributes (DBLP ``@orcid``) and JSON string fields (Crossref ``DOI`` and
#     ``author[].ORCID``, OpenAlex ``doi`` and ``author.orcid``): nothing is stripped, so surrounding
#     whitespace of any kind makes the value malformed (stricter than core, stated above).
# JAVA_WHITESPACE lists every BMP character for which Java ``Character.isWhitespace`` is true:
# U+0009-U+000D, U+001C-U+001F, and the Zs, Zl, Zp characters except U+00A0, U+2007, U+202F.
JAVA_WHITESPACE = frozenset(
    "\t\n\x0b\x0c\r\x1c\x1d\x1e\x1f"
    " \u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2008\u2009\u200a"
    "\u2028\u2029\u205f\u3000"
)


def java_strip(value: str) -> str:
    """Java ``String.strip``: remove leading and trailing ``Character.isWhitespace`` characters."""
    start, end = 0, len(value)
    while start < end and value[start] in JAVA_WHITESPACE:
        start += 1
    while end > start and value[end - 1] in JAVA_WHITESPACE:
        end -= 1
    return value[start:end]


# Java ``String.regionMatches(true, ...)`` folds each UTF-16 unit with ``Character.toUpperCase`` and
# then ``Character.toLowerCase``. Against the ASCII prefixes of core section 2 this accepts, besides
# both ASCII cases, U+0131 and U+0130 for ``i`` and U+017F for ``s`` (no prefix contains ``k``, the
# letter U+212A folds to). Matched here exactly (work order DS3, R13b NIT-1).
_JAVA_CI_EXTRA = {"i": "ıİ", "s": "ſ"}


def _java_ci_char_eq(c: str, p: str) -> bool:
    if c == p:
        return True
    if c.isascii():
        return c.lower() == p.lower()
    return c in _JAVA_CI_EXTRA.get(p.lower(), "")


def starts_with_java_ci(value: str, prefix: str) -> bool:
    """``value.regionMatches(true, 0, prefix, 0, prefix.length)`` for an ASCII ``prefix``."""
    return len(value) >= len(prefix) and all(_java_ci_char_eq(c, p) for c, p in zip(value, prefix))


DOI_STRIP_PREFIXES = ("https://doi.org/", "http://doi.org/", "https://dx.doi.org/", "http://dx.doi.org/", "doi:")


def strip_doi_prefix(value: str) -> str:
    """Strip one leading DOI prefix of core section 2 (case-insensitive as Java
    ``regionMatches(true, ...)``); keep the rest as is."""
    for p in DOI_STRIP_PREFIXES:
        if starts_with_java_ci(value, p):
            return value[len(p) :]
    return value


def normalize_doi(value: object) -> Optional[str]:
    """Core section 2 ``doi`` normal form: strip one leading DOI prefix (case-insensitive), then
    lower-case (Python ``str.lower`` is locale-independent, as Java ``toLowerCase(Locale.ROOT)``),
    then check the DOI pattern and the whitespace rejection set. Returns None when invalid.

    Narrower than core in one respect, on purpose: no NFC and no ``String.strip`` here, so a DOI
    with surrounding whitespace stays malformed unless the read path strips it first with
    ``java_strip`` (XML element text only; work orders DS2, DS3)."""
    if not isinstance(value, str):
        return None
    bare = strip_doi_prefix(value).lower()
    return bare if DOI_RE.fullmatch(bare) else None


# Core section 2 ``orcid`` rule (work order DS2, R12-MINOR-1).
ORCID_STRIP_PREFIXES = ("https://orcid.org/", "http://orcid.org/", "orcid.org/")
ORCID_COMPACT_RE = re.compile(r"^[0-9]{15}[0-9X]\Z")


def strip_orcid_prefix(value: str) -> str:
    """Strip one leading ORCID prefix of core section 2 (case-insensitive as Java
    ``regionMatches(true, ...)``); keep the rest as is."""
    for p in ORCID_STRIP_PREFIXES:
        if starts_with_java_ci(value, p):
            return value[len(p) :]
    return value


def normalize_orcid(value: object) -> Optional[str]:
    """Core section 2 ``orcid`` normal form: strip one leading ``https://orcid.org/``,
    ``http://orcid.org/`` or ``orcid.org/`` (case-insensitive), upper-case, accept the hyphenated
    or the 16-character compact form, render hyphenated, and verify the ISO 7064 MOD 11-2 check
    character. Returns the hyphenated iD, or None when invalid.

    Upper-casing is ASCII-only (``x`` to ``X``): every non-ASCII character fails the digit pattern
    either way. No NFC and no ``String.strip`` (as ``normalize_doi``; the read path decides,
    ``java_strip`` for XML element text only)."""
    if not isinstance(value, str):
        return None
    s = strip_orcid_prefix(value)
    if not s.isascii():
        return None
    s = s.upper()
    if ORCID_COMPACT_RE.fullmatch(s):
        s = "-".join((s[0:4], s[4:8], s[8:12], s[12:16]))
    return s if orcid_is_valid(s) else None


def normalize_bare_orcid(value: object) -> Optional[str]:
    """Kept for callers of the DS1 name: the full core section 2 ``orcid`` rule."""
    return normalize_orcid(value)


# Core section 2 rules for the other namespaces (``ExternalIds.normalizeArxiv``,
# ``normalizeOpenAlex``, ``normalizeDblpKey``, ``normalizeDblpPid`` in core's Namespaces.scala).
# Used for ORCID group-level external IDs, where Hadoop checks every core namespace (work order DS5,
# review R16 S6-MINOR-1). As ``normalize_doi``: no NFC and no ``String.strip`` here (the read path
# applies ``java_strip``); core's ExternalIds remains authoritative.
ARXIV_STRIP_PREFIXES = ("https://arxiv.org/abs/", "http://arxiv.org/abs/", "arxiv:")
ARXIV_NEW_RE = re.compile(r"([0-9]{4}\.[0-9]{4,5})(v[0-9]+)?")
ARXIV_OLD_RE = re.compile(r"([a-z]+(?:-[a-z]+)*(?:\.[A-Z]{2})?/[0-9]{7})(v[0-9]+)?")
OPENALEX_ID_RE = re.compile(r"[WAIST][1-9][0-9]*")


def normalize_arxiv(value: object) -> Optional[str]:
    """Core section 2 ``arxiv``: strip one leading ``https://arxiv.org/abs/``,
    ``http://arxiv.org/abs/`` or ``arXiv:`` (Java ``regionMatches(true, ...)``), accept the new form
    ``YYMM.NNNNN`` or the old form ``archive[.XX]/YYMMNNN`` (whole string), and drop a trailing
    version ``vN``. Returns None when invalid."""
    if not isinstance(value, str):
        return None
    s = value
    for p in ARXIV_STRIP_PREFIXES:
        if starts_with_java_ci(s, p):
            s = s[len(p) :]
            break
    m = ARXIV_NEW_RE.fullmatch(s) or ARXIV_OLD_RE.fullmatch(s)
    return m.group(1) if m else None


def normalize_openalex(value: object) -> Optional[str]:
    """Core section 2 ``openalex``: strip one leading ``https://openalex.org/`` (Java
    ``regionMatches(true, ...)``), upper-case the first character (Java
    ``Character.toUpperCase``, one character to one character), then require ``W|A|I|S|T``
    followed by digits without a leading zero. Returns None when invalid."""
    if not isinstance(value, str):
        return None
    s = value
    if starts_with_java_ci(s, "https://openalex.org/"):
        s = s[len("https://openalex.org/") :]
    if s:
        head = s[0].upper()
        s = (head if len(head) == 1 else s[0]) + s[1:]
    return s if OPENALEX_ID_RE.fullmatch(s) else None


def normalize_dblp_key(value: object) -> Optional[str]:
    """Core section 2 ``dblp`` (and ``dblp-pid``, the same rule): case preserved; at least two
    ``/``-separated segments, each non-empty printable ASCII (U+0021-U+007E) without ``/``.
    Returns None when invalid."""
    if not isinstance(value, str):
        return None
    segs = value.split("/")
    ok = len(segs) >= 2 and all(seg and all(0x20 < ord(c) < 0x7F for c in seg) for seg in segs)
    return value if ok else None


# Core namespace key -> core section 2 rule (``ExternalIds.normalize``).
CORE_NAMESPACE_NORMALIZERS = {
    "dblp": normalize_dblp_key,
    "dblp-pid": normalize_dblp_key,
    "doi": normalize_doi,
    "openalex": normalize_openalex,
    "orcid": normalize_orcid,
    "arxiv": normalize_arxiv,
}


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
        noncanonical = []
        for a in el.findall("author"):
            name = _itertext(a).strip()
            if not name:
                result.problems.append(Problem(loc, key, "empty author element"))
            raw_orcid = a.get("orcid")
            orcid = normalize_orcid(raw_orcid) if raw_orcid is not None else None
            if raw_orcid is not None and orcid is None:
                result.problems.append(Problem(loc, key, f"invalid ORCID attribute {raw_orcid!r}"))
            elif orcid is not None and orcid != raw_orcid and "orcid" not in noncanonical:
                noncanonical.append("orcid")
            authors.append({"name": name, "orcid": orcid})
        # ee text: Java String.strip only (java_strip, DS3 M1); a DOI ee with stripped whitespace
        # is non-canonical. An ee that is not a DOI URL after that yields no DOI.
        raw_ees = [_itertext(e) for e in el.findall("ee")]
        ees = [java_strip(e) for e in raw_ees]
        dois = []
        for raw_ee, ee in zip(raw_ees, ees):
            m = DOI_URL_RE.fullmatch(ee)
            if m:
                d = m.group(1).lower()  # core section 2: lower-case (Locale.ROOT)
                dois.append(d)
                canonical_ee = raw_ee == ee and is_canonical_in_carrier(ee, d, DOI_URL_CARRIERS)
                if not canonical_ee and "doi" not in noncanonical:
                    noncanonical.append("doi")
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
                "noncanonical": sorted(noncanonical),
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


def _check_orcid_url(value, loc, rid, problems, what, noncanonical):
    """An author ORCID URL field (Crossref ``ORCID``, OpenAlex ``author.orcid``), normalized by
    core section 2 (``normalize_orcid``). Adds ``orcid`` to ``noncanonical`` when the value is not
    exactly ``https://orcid.org/`` or ``http://orcid.org/`` followed by the normal form."""
    if value is None:
        return None
    if not isinstance(value, str):
        problems.append(Problem(loc, rid, f"{what} must be a string"))
        return None
    normal = normalize_orcid(value)
    if normal is None:
        problems.append(Problem(loc, rid, f"invalid {what} {value!r}"))
        return None
    if not is_canonical_in_carrier(value, normal, ORCID_URL_CARRIERS) and "orcid" not in noncanonical:
        noncanonical.append("orcid")
    return normal


def _crossref_check(obj, loc, problems):
    doi = obj.get("DOI")
    if not isinstance(doi, str) or not doi:
        problems.append(Problem(loc, None, "missing required field DOI"))
        return None
    raw_doi, doi = doi, normalize_doi(doi)  # core section 2: one leading prefix stripped, lower-cased
    if doi is None:
        problems.append(Problem(loc, raw_doi, f"malformed DOI {raw_doi!r} (must start with '10.' after one leading prefix is stripped)"))
        return None
    noncanonical = ["doi"] if doi != raw_doi else []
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
        orcid = _check_orcid_url(a.get("ORCID"), loc, doi, problems, f"author[{i}].ORCID", noncanonical)
        parsed_authors.append(
            {"given": a.get("given"), "family": a.get("family"), "name": a.get("name"), "orcid": orcid, "sequence": a.get("sequence")}
        )
    title = obj.get("title")
    if title is not None and not isinstance(title, list):
        problems.append(Problem(loc, doi, "title must be a list of strings"))
    return {"doi": doi, "noncanonical": sorted(noncanonical), "type": obj.get("type"), "authors": parsed_authors, "title": (title or [None])[0] if isinstance(title, list) else None}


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
    noncanonical = []
    if doi_url is not None:
        m = DOI_URL_RE.fullmatch(doi_url) if isinstance(doi_url, str) else None
        if not m:
            problems.append(Problem(loc, wid, f"malformed doi {doi_url!r}"))
        else:
            doi = m.group(1).lower()  # core section 2: lower-case (Locale.ROOT)
            if not is_canonical_in_carrier(doi_url, doi, DOI_URL_CARRIERS):
                noncanonical.append("doi")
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
        orcid = _check_orcid_url(a.get("orcid"), loc, wid, problems, f"authorships[{i}].author.orcid", noncanonical)
        authors.append({"id": aid, "display_name": a.get("display_name"), "orcid": orcid, "position": au.get("author_position")})
    return {"id": wid, "doi": doi, "noncanonical": sorted(noncanonical), "authors": authors, "title": obj.get("title"), "year": obj.get("publication_year")}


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

# ORCID claimed-work external IDs (work order DS4; human decision HP1-3: Hadoop's rule is the
# reference, modules/hadoop/HADOOP.md "ORCID normalizer" and NonCanonicalIds in
# modules/hadoop/.../common/Identifiers.scala). Only the group-level ``common:external-id``
# elements directly under each ``activities:group``'s own ``common:external-ids`` are read; the
# ORCID 3.0 group IDs are the union of its summaries' IDs, so the per-summary copies inside
# ``work:work-summary`` (and any other depth) are never read, checked or flagged. Path relative to
# the ``record:record`` element. As Hadoop (``first`` per step, review R16 S6-NIT-1), only the first
# ``activities:activities-summary``, its first ``activities:works`` and, in each group, the first
# ``common:external-ids`` are read (``orcid_group_external_ids``); every ``activities:group`` of that
# ``works`` and every ``common:external-id`` of that ``external-ids`` are read.
ORCID_GROUP_EXTERNAL_ID_PATH = "activities:activities-summary/activities:works/activities:group/common:external-ids/common:external-id"


def orcid_group_external_ids(record: ET.Element) -> list:
    """The group-level ``common:external-id`` elements Hadoop reads (``ORCID_GROUP_EXTERNAL_ID_PATH``
    with the first container at each single-element step), in document order."""
    out: list = []
    summary = record.find("activities:activities-summary", ORCID_NS)
    works = summary.find("activities:works", ORCID_NS) if summary is not None else None
    if works is None:
        return out
    for g in works.findall("activities:group", ORCID_NS):
        ids = g.find("common:external-ids", ORCID_NS)
        if ids is not None:
            out.extend(ids.findall("common:external-id", ORCID_NS))
    return out


def orcid_external_id_namespace(type_text: Optional[str]) -> Optional[str]:
    """The core namespace key an ORCID ``common:external-id-type`` names, or None: the text with
    Java ``String.strip`` applied (``java_strip``), lower-cased as Hadoop's
    ``toLowerCase(Locale.ROOT)`` followed by ``Namespace.fromKey`` (``DOI`` and `` Doi `` are
    ``doi``, ``arXiv`` is ``arxiv``). Python ``str.lower`` agrees with Java's root-locale
    lower-casing on every string whose lower-case form is a core key: U+0130 lower-cases to ``i``
    plus U+0307 in both, U+0131 and U+017F stay as they are in both, and no key contains ``k``
    (U+212A)."""
    key = java_strip(type_text or "").lower()
    return key if key in CORE_NAMESPACE_NORMALIZERS else None


def orcid_external_id_type_is_doi(type_text: Optional[str]) -> bool:
    """True when an ORCID ``common:external-id-type`` names the core ``doi`` namespace
    (``orcid_external_id_namespace``)."""
    return orcid_external_id_namespace(type_text) == "doi"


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
        # common:path text: Java String.strip only (java_strip, DS3 M1); stripped whitespace makes
        # the iD non-canonical. NBSP-class characters stay and fail the iD pattern, as in core.
        raw_path = path_el.text if path_el is not None and path_el.text else None
        path = java_strip(raw_path) if raw_path is not None else None
        # exactly one leading "/" is removed, as Hadoop's stripPrefix("/") (review R16 S6-NIT-2)
        root_attr = el.get("path") or ""
        root_path = (root_attr[1:] if root_attr.startswith("/") else root_attr) or None
        canonical = normalize_orcid(path)  # core section 2: prefix strip, upper-case, compact form
        if not path:
            result.problems.append(Problem(loc, root_path, "missing common:orcid-identifier/common:path"))
        elif canonical is None:
            result.problems.append(Problem(loc, path, f"invalid ORCID iD {path!r} (format or ISO 7064 MOD 11-2 check digit, after core section 2 normalization)"))
        elif root_path and (normalize_orcid(root_path) or root_path) != canonical:
            result.problems.append(Problem(loc, path, f"record path {root_path!r} disagrees with orcid-identifier {path!r}"))
        noncanonical = []
        if canonical is not None and canonical != raw_path:
            noncanonical.append("orcid")
        given = el.find("person:person/person:name/personal-details:given-names", ORCID_NS)
        family = el.find("person:person/person:name/personal-details:family-name", ORCID_NS)
        dois = []
        for ext in orcid_group_external_ids(el):
            t = ext.find("common:external-id-type", ORCID_NS)
            v = ext.find("common:external-id-value", ORCID_NS)
            raw_val = (v.text or "") if v is not None else ""
            # external-id text: Java String.strip only (java_strip, DS3 M1); a stripped value is
            # non-canonical, and NBSP-class characters stay and are rejected (section 2.0).
            val = java_strip(raw_val)
            if not val:
                continue  # a blank or missing value is skipped, as Hadoop does (S6-MINOR-2)
            ns = orcid_external_id_namespace(t.text if t is not None else None)
            if ns is None:
                continue  # not a core namespace: Hadoop keeps it as UNSUPPORTED_NAMESPACE
            normal = CORE_NAMESPACE_NORMALIZERS[ns](val)
            if normal is None:
                if ns == "doi":
                    result.problems.append(Problem(loc, path, f"malformed work DOI {raw_val!r}"))
                # other namespaces: Hadoop keeps the value as INVALID_FOR_NAMESPACE, no reject
                continue
            if ns == "doi":
                dois.append(normal)
            if normal != raw_val and ns not in noncanonical:
                noncanonical.append(ns)  # every core namespace, as Hadoop (S6-MINOR-1)
        orgs = sorted(
            {(o.text or "").strip() for o in el.iterfind(".//employment:employment-summary/common:organization/common:name", ORCID_NS)}
        )
        if len(result.problems) > before:
            continue
        result.records.append(
            {
                "orcid": canonical,
                # namespaces whose raw value was valid only after core section 2 normalization
                # (Hadoop counts these as non-canonical); empty for canonical records
                "noncanonical": sorted(noncanonical),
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
