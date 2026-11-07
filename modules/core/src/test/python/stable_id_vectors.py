#!/usr/bin/env python3
"""Independent recomputation of ScholarChain hash-v1 stable-ID test vectors.

This script does not import or call any ScholarChain code. It re-implements only the byte
encoding documented in modules/core/CONTRACTS.md section 3.1 with the Python standard library
(hashlib, unicodedata, json), and writes the vectors that StableIdVectorSuite checks against the
Scala implementation:

    python3 -I modules/core/src/test/python/stable_id_vectors.py \
        modules/core/src/test/resources/stable-ids/vectors-v1.json

Inputs are given in already-normalized form (CONTRACTS.md section 2): this script checks the
encoding and the formulas, not the namespace normalizers. All identifiers are synthetic
placeholders (Crossref example prefix 10.5555, ORCID's documented example iD).

Encoding (hash-v1): the domain tag `scholarchain/<code>1` as a string field, then each input:
  string   = 4-byte unsigned big-endian length of the UTF-8 bytes, then the NFC UTF-8 bytes
  integer  = its decimal rendering, as a string field
  optional = 0x00 when absent; 0x01 then the encoded value when present
  list     = 4-byte unsigned big-endian count, then each element as a string field
The ID is `<code>1:` + lowercase hex SHA-256 of the concatenation.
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


def opt(encoded):
    return b"\x00" if encoded is None else b"\x01" + encoded


def many(values):
    return len(values).to_bytes(4, "big") + b"".join(s(v) for v in values)


def hashed(code, *fields):
    data = s("scholarchain/" + code + "1") + b"".join(fields)
    return code + "1:" + hashlib.sha256(data).hexdigest()


def text_hash(text):
    return hashlib.sha256(unicodedata.normalize("NFC", text).encode("utf-8")).hexdigest()


def main(out_path):
    a = "r1:orcid:0000-0002-1825-0097"
    work = "w1:doi:10.5555/12345678"
    run = "run1:3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21"
    runtime_run = "run1:7a0d5e62-1c3b-4f8e-a4d9-2b6c8e1f0a35"
    vectors = []

    def add(kind, inputs, expected):
        vectors.append({"kind": kind, "inputs": inputs, "expected": expected})
        return expected

    b = add("sr1", ["dblp-pid", "00/0001"], hashed("sr", s("dblp-pid"), s("00/0001")))
    add("sr1", ["openalex", "A5000000001"], hashed("sr", s("openalex"), s("A5000000001")))
    # Canonical pair: 'r1:...' sorts before 'sr1:...' byte-wise.
    ce = add(
        "ce1",
        [a, b, 2020, 2025, "graph-policy-1"],
        hashed("ce", s(a), s(b), n(2020), n(2025), s("graph-policy-1")),
    )
    mention = add(
        "am1",
        ["DBLP", "conf/example/CarberryS24", 2],
        hashed("am", s("DBLP"), s("conf/example/CarberryS24"), n(2)),
    )
    add("am1", ["DBLP", "conf/example/CarberryS24", 1],
        hashed("am", s("DBLP"), s("conf/example/CarberryS24"), n(1)))
    add("am1", ["OPENALEX", "W1000000001", 2], hashed("am", s("OPENALEX"), s("W1000000001"), n(2)))
    add("am1", ["CROSSREF", "10.5555/abc.def", 1],
        hashed("am", s("CROSSREF"), s("10.5555/abc.def"), n(1)))
    add("wf1", ["CROSSREF", "10.5555/12345678"], hashed("wf", s("CROSSREF"), s("10.5555/12345678")))
    add("vnf1", ["CROSSREF", "10.5555/12345678"], hashed("vnf", s("CROSSREF"), s("10.5555/12345678")))
    # Kind-consistent inputs (review 02 NEW-N5): an OpenAlex institution ID (I...) for inf1 and an
    # OpenAlex topic ID (T...) for tpf1.
    add("inf1", ["OPENALEX", "I1000000001"], hashed("inf", s("OPENALEX"), s("I1000000001")))
    add("tpf1", ["OPENALEX", "T10001"], hashed("tpf", s("OPENALEX"), s("T10001")))

    abstract = "Synthetic abstract text about coauthorship contracts."
    th = add("text", [abstract], text_hash(abstract))
    # Decomposed input (e + U+0301): hashed as its NFC form.
    add("text", ["Café résumé"], text_hash("Café résumé"))
    chunk = add(
        "ch1",
        [work, "2026-10-01", "WORK_ABSTRACT", 0, th],
        hashed("ch", s(work), s("2026-10-01"), s("WORK_ABSTRACT"), opt(n(0)), s(th)),
    )
    add(
        "ch1",
        [work, "2026-10-01", "WORK_ABSTRACT", None, th],
        hashed("ch", s(work), s("2026-10-01"), s("WORK_ABSTRACT"), opt(None), s(th)),
    )
    add(
        "ge1",
        ["COAUTHORED_WITH", a, b, "graph-policy-1", [ce]],
        hashed("ge", s("COAUTHORED_WITH"), s(a), s(b), s("graph-policy-1"), many([ce])),
    )
    uri = "s3://example-derived-bucket-placeholder/derived/scholarchain/snapshot=run-3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21/coauthor-edges/part-00000.json"
    ev_edge = add(
        "ev1",
        ["COAUTHOR_EDGE", uri, None, None, [a, b]],
        hashed("ev", s("COAUTHOR_EDGE"), s(uri), opt(None), opt(None), opt(many([a, b]))),
    )
    ev_chunk = add(
        "ev1",
        ["TEXT_CHUNK", uri, work, chunk, None],
        hashed("ev", s("TEXT_CHUNK"), s(uri), opt(s(work)), opt(s(chunk)), opt(None)),
    )
    add(
        "md1",
        [mention, b, "er-policy-1", run],
        hashed("md", s(mention), s(b), s("er-policy-1"), s(run)),
    )
    add("au1", [work, mention, b], hashed("au", s(work), s(mention), s(b)))
    question = "Have Josiah Carberry and Alex Sample published together between 2020 and 2025?"
    qp = add("qp1", [runtime_run, question], hashed("qp", s(runtime_run), s(question)))
    evs = sorted({ev_edge, ev_chunk}, key=lambda x: x.encode("utf-8"))
    eb = add("eb1", [qp, evs], hashed("eb", s(qp), many(evs)))
    claim = "Josiah Carberry and Alex Sample coauthored 2 works, in 2023 and 2024."
    add("cl1", [qp, 0, claim], hashed("cl", s(qp), n(0), s(claim)))
    answer = "Yes. They coauthored 2 works in the 2020-2025 window (2023 and 2024)."
    add("an1", [qp, eb, answer], hashed("an", s(qp), s(eb), s(answer)))

    doc = {
        "formulaFamily": "hash-v1",
        "generator": "modules/core/src/test/python/stable_id_vectors.py",
        "note": "Synthetic inputs. Recomputed with Python hashlib, independently of the Scala code.",
        "vectors": vectors,
    }
    with open(out_path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(doc, f, indent=2, ensure_ascii=True)
        f.write("\n")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("usage: stable_id_vectors.py <output vectors-v1.json>")
    main(sys.argv[1])
