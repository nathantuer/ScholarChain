#!/usr/bin/env python3
"""Independent vectors for the Phase 4 stable-ID proposals (sw1, mp1, mc1).

Status: PROPOSED, AWAITING HUMAN SIGN-OFF (modules/core/CONTRACTS.md section 10.2). These formulas
are not accepted; the accepted hash-v1 vectors stay in vectors-v1.json, which this script does not
touch.

Like stable_id_vectors.py, this script does not import or call any ScholarChain code. It
re-implements the hash-v1 byte encoding of CONTRACTS.md section 3.1 with the Python standard
library only (hashlib, unicodedata, json) and writes the vectors that StableIdVectorSuite checks
against the Scala implementation:

    python3 -I modules/core/src/test/python/stable_id_vectors_p4.py \
        modules/core/src/test/resources/stable-ids/vectors-p4-proposed.json

Inputs are synthetic placeholders, already in normalized form. Formulas (section 3.5):
  sw1 = H(scholarchain/sw1; sourceType wire, normalized source record ID)
  mp1 = H(scholarchain/mp1; mention A, mention B), (A, B) in canonical (byte-wise UTF-8) order
  mc1 = H(scholarchain/mc1; candidate kind wire, left ID, right ID, feature-set version), with
        (left, right) in canonical order for the symmetric kinds MENTION_MENTION and WORK_WORK
"""

import hashlib
import json
import sys
import unicodedata


def s(value):
    b = unicodedata.normalize("NFC", value).encode("utf-8")
    return len(b).to_bytes(4, "big") + b


def n(value):
    return s(str(value))


def hashed(code, *fields):
    data = s("scholarchain/" + code + "1") + b"".join(fields)
    return code + "1:" + hashlib.sha256(data).hexdigest()


def canonical(x, y):
    bx = unicodedata.normalize("NFC", x).encode("utf-8")
    by = unicodedata.normalize("NFC", y).encode("utf-8")
    if bx == by:
        raise ValueError("self-pair")
    return (x, y) if bx < by else (y, x)


SYMMETRIC = {"MENTION_MENTION", "WORK_WORK"}


def main(out_path):
    dblp_key = "conf/example/CarberryS24"
    vectors = []

    def add(kind, inputs, expected):
        vectors.append({"kind": kind, "inputs": inputs, "expected": expected})
        return expected

    # Author mentions of the frozen DBLP sample work and of a synthetic OpenAlex work (am1 is an
    # accepted formula; recomputed here only to build mp1 and mc1 inputs).
    m1 = hashed("am", s("DBLP"), s(dblp_key), n(1))
    m2 = hashed("am", s("DBLP"), s(dblp_key), n(2))
    m3 = hashed("am", s("DBLP"), s(dblp_key), n(3))
    oa2 = hashed("am", s("OPENALEX"), s("W1000000001"), n(2))

    sw_dblp = add("sw1", ["DBLP", dblp_key], hashed("sw", s("DBLP"), s(dblp_key)))
    sw_crossref = add(
        "sw1", ["CROSSREF", "10.5555/12345678"], hashed("sw", s("CROSSREF"), s("10.5555/12345678"))
    )
    add("sw1", ["OPENALEX", "W1000000001"], hashed("sw", s("OPENALEX"), s("W1000000001")))

    def mp(x, y):
        a, b = canonical(x, y)
        return hashed("mp", s(a), s(b))

    add("mp1", [m1, m2], mp(m1, m2))
    # Reversed input order gives the same ID.
    add("mp1", [m2, m1], mp(m1, m2))
    add("mp1", [m1, m3], mp(m1, m3))
    add("mp1", [m2, m3], mp(m2, m3))

    def mc(kind, left, right, version):
        if kind in SYMMETRIC:
            left, right = canonical(left, right)
        return hashed("mc", s(kind), s(left), s(right), s(version))

    fs = "example-feature-set-1"
    add("mc1", ["MENTION_MENTION", m2, oa2, fs], mc("MENTION_MENTION", m2, oa2, fs))
    add("mc1", ["MENTION_MENTION", oa2, m2, fs], mc("MENTION_MENTION", oa2, m2, fs))
    add("mc1", ["WORK_WORK", sw_dblp, sw_crossref, fs], mc("WORK_WORK", sw_dblp, sw_crossref, fs))
    add(
        "mc1",
        ["MENTION_PERSON_RECORD", m2, "src1:dblp:homepages/00/0001", fs],
        mc("MENTION_PERSON_RECORD", m2, "src1:dblp:homepages/00/0001", fs),
    )
    add(
        "mc1",
        ["MENTION_MENTION", m2, oa2, "example-feature-set-2"],
        mc("MENTION_MENTION", m2, oa2, "example-feature-set-2"),
    )

    doc = {
        "formulaFamily": "hash-v1",
        "status": "proposed, awaiting human sign-off",
        "generator": "modules/core/src/test/python/stable_id_vectors_p4.py",
        "note": "Synthetic inputs. Recomputed with Python hashlib, independently of the Scala code.",
        "vectors": vectors,
    }
    with open(out_path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(doc, f, indent=2, ensure_ascii=True)
        f.write("\n")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("usage: stable_id_vectors_p4.py <output vectors-p4-proposed.json>")
    main(sys.argv[1])
