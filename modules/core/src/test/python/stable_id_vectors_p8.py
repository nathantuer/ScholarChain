#!/usr/bin/env python3
"""Independent expected values for the Phase 8 additive enum extensions (D8-1).

Authority: human decision H8-4 (INSTITUTION summary subject type) and orchestrator ruling O3
(DocumentType values for ch1: chunk IDs of every summary subject), Phase 8 decision register.
No formula changes: ss1 and ch1 are exactly as in modules/core/CONTRACTS.md section 3.5 and
section 3.2; only the set of accepted subject types and document types grows.

Like stable_id_vectors.py, this script does not import or call any ScholarChain code. It
re-implements the hash-v1 byte encoding (CONTRACTS.md section 3.1) with the Python standard
library and prints the literal expected IDs that Phase8EnumExtensionSuite asserts:

    python3 -I modules/core/src/test/python/stable_id_vectors_p8.py

It first recomputes two already frozen values (ch1 WORK_ABSTRACT from StableIdSuite and inf1
from vectors-v1.json) as a self-check of the encoding, and exits non-zero if either differs.
"""

import hashlib
import sys
import unicodedata


def s(value):
    b = unicodedata.normalize("NFC", value).encode("utf-8")
    return len(b).to_bytes(4, "big") + b


def n(value):
    return s(str(value))


def opt(encoded):
    return b"\x00" if encoded is None else b"\x01" + encoded


def many(values):
    return len(values).to_bytes(4, "big") + b"".join(s(v) for v in values)


def hashed(code, *fields):
    data = s("scholarchain/" + code + "1") + b"".join(fields)
    return code + "1:" + hashlib.sha256(data).hexdigest()


def text_hash(text):
    return hashlib.sha256(unicodedata.normalize("NFC", text).encode("utf-8")).hexdigest()


def sorted_distinct(values):
    nfc = {unicodedata.normalize("NFC", v) for v in values}
    return sorted(nfc, key=lambda v: v.encode("utf-8"))


def ch(entity, version, doc_type, ordinal, th):
    return hashed("ch", s(entity), s(version), s(doc_type),
                  opt(None if ordinal is None else n(ordinal)), s(th))


def ss(subject_type, subject, start, end, tv, raw_text, evidence):
    return hashed("ss", s(subject_type), s(subject), n(start), n(end), s(tv),
                  s(text_hash(raw_text)), many(sorted_distinct(evidence)))


def main():
    abstract_th = text_hash("Synthetic abstract text about coauthorship contracts.")
    frozen_ch = ch("w1:doi:10.5555/12345678", "2026-10-01", "WORK_ABSTRACT", 0, abstract_th)
    frozen_inf = hashed("inf", s("OPENALEX"), s("I1000000001"))
    checks = [
        (frozen_ch, "ch1:3d9f9c84149189f525a247e2fee10c475e1488920134c3ebeba0cfa0620eafa4"),
        (frozen_inf, "inf1:aab54e760070bfb24d478794d54807e1de0b55062a41bbc67cf0c770a8f92dc0"),
    ]
    for got, want in checks:
        if got != want:
            print(f"self-check failed: {got} != {want}", file=sys.stderr)
            return 1

    inst = "in1:openalex:I1000000001"
    ce = "ce1:0a376fff554688bf70c9bba38916212f0365e6dd9b7e161efbb2e5d6d9979f24"
    ge = "ge1:f678f1b3658d216eb66f165e3588060da4d8ea75722821203a148ac095a964f6"
    text = "Institution summary text."
    tv = "rag-summary-v1"
    print("ss1 INSTITUTION in1:", ss("INSTITUTION", inst, 2020, 2025, tv, text, [ge, ce]))
    print("ss1 INSTITUTION inf1:", ss("INSTITUTION", frozen_inf, 2020, 2025, tv, text, [ge, ce]))
    for dt in ["COMMUNITY_PROFILE", "COLLABORATION_PATH", "TOPIC_SUMMARY", "INSTITUTION_SUMMARY"]:
        print(f"ch1 {dt} ordinal 0:", ch(inst, "2026-10-01", dt, 0, abstract_th))
        print(f"ch1 {dt} no ordinal:", ch(inst, "2026-10-01", dt, None, abstract_th))
    return 0


if __name__ == "__main__":
    sys.exit(main())
