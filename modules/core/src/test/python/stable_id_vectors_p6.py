#!/usr/bin/env python3
"""Independent vectors for the Phase 6 stable-ID proposals (pe1, ss1).

Status: PROPOSED, PENDING INDEPENDENT REVIEW (G6-0) (modules/core/CONTRACTS.md section 3.5).
vectors-v1.json and vectors-p4-proposed.json are not touched.

Like stable_id_vectors.py, this script does not import or call any ScholarChain code. It
re-implements the hash-v1 byte encoding of CONTRACTS.md section 3.1 with the Python standard
library only (hashlib, unicodedata, json) and writes the vectors that StableIdVectorSuite checks
against the Scala implementation:

    python3 -I modules/core/src/test/python/stable_id_vectors_p6.py \
        modules/core/src/test/resources/stable-ids/vectors-p6-proposed.json

Formulas (section 3.5; repaired after review R-C1C2, rulings O3 F2, F3, F9, F12):
  pe1 = H(scholarchain/pe1; windowStartYear, windowEndYear, policyVersion, maxHops,
          sourceResearcherId, targetResearcherId, status wire, list(researcherIds in path order))
  ss1 = H(scholarchain/ss1; subjectType wire, subjectId, windowStartYear, windowEndYear,
          templateVersion, textHash, list(sorted distinct evidenceIds)),
        textHash = sha256(UTF-8(NFC(full text))) in lowercase hex

ss1 vector inputs carry the raw summary text, not its hash: the Scala side hashes the text with
IdEncoding.textHash, so these vectors also check Scala's text hash (F12). The "text" vectors check
the text hash alone, including a decomposed (NFD) input. Evidence ID lists are sometimes given
unsorted or with a duplicate; the formula sorts them by their UTF-8 bytes (after NFC) and drops
duplicates.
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


def many(values):
    return len(values).to_bytes(4, "big") + b"".join(s(v) for v in values)


def hashed(code, *fields):
    data = s("scholarchain/" + code + "1") + b"".join(fields)
    return code + "1:" + hashlib.sha256(data).hexdigest()


def text_hash(text):
    return hashlib.sha256(unicodedata.normalize("NFC", text).encode("utf-8")).hexdigest()


def sorted_distinct(values):
    nfc = set(unicodedata.normalize("NFC", v) for v in values)
    return sorted(nfc, key=lambda v: v.encode("utf-8"))


def main(out_path):
    a = "r1:orcid:0000-0002-1825-0097"
    b = hashed("sr", s("dblp-pid"), s("00/0001"))
    c = hashed("sr", s("openalex"), s("A1000000001"))
    policy = "graph-policy-1"
    vectors = []

    def add(kind, inputs, expected):
        vectors.append({"kind": kind, "inputs": inputs, "expected": expected})
        return expected

    def pe(start, end, pv, h, src, tgt, status, path):
        return hashed("pe", n(start), n(end), s(pv), n(h), s(src), s(tgt), s(status), many(path))

    def add_pe(start, end, pv, h, src, tgt, status, path):
        return add("pe1", [start, end, pv, h, src, tgt, status, path],
                   pe(start, end, pv, h, src, tgt, status, path))

    found = add_pe(2020, 2025, policy, 6, a, b, "FOUND", [a, b])
    # The reversed path is different evidence.
    add_pe(2020, 2025, policy, 6, b, a, "FOUND", [b, a])
    add_pe(2020, 2025, policy, 6, a, c, "FOUND", [a, b, c])
    add_pe(2020, 2025, policy, 6, a, c, "NO_PATH_DIFFERENT_COMPONENT", [])
    add_pe(2020, 2025, policy, 6, a, a, "SAME_RESEARCHER", [a])
    add_pe(1985, 2026, policy, 6, a, b, "FOUND", [a, b])
    # NOT_FOUND_WITHIN_H for H = 3 and for H = 6 are different evidence (F2).
    add_pe(2020, 2025, policy, 3, a, c, "NOT_FOUND_WITHIN_H", [])
    add_pe(2020, 2025, policy, 6, a, c, "NOT_FOUND_WITHIN_H", [])

    template = "researcher-summary-template-v1"
    text = "Josiah Carberry has 3 works and 2 distinct coauthors in w2020-2025."
    # Synthetic evidence IDs: the two ev1 IDs of the core frozen samples (Samples.evidenceIds).
    ev_a = "ev1:1b4029b1657bb6a3f69892627f2adc1cbfdc609a50a7188c0f0453633452f2df"
    ev_b = "ev1:b51ca6e4c416e150aa60e35aa4605e2dca3dec6c056d07859ab04f73c80fa016"

    def ss(subject_type, subject, start, end, tv, raw_text, evidence):
        return hashed("ss", s(subject_type), s(subject), n(start), n(end), s(tv),
                      s(text_hash(raw_text)), many(sorted_distinct(evidence)))

    def add_ss(subject_type, subject, start, end, tv, raw_text, evidence):
        return add("ss1", [subject_type, subject, start, end, tv, raw_text, evidence],
                   ss(subject_type, subject, start, end, tv, raw_text, evidence))

    # The frozen sample (Phase6Samples.semanticSummary), evidence given unsorted.
    add_ss("RESEARCHER", a, 2020, 2025, template, text, [ev_b, ev_a])
    add_ss("RESEARCHER", a, 2020, 2025, template, text, [ev_a])
    add_ss("COMMUNITY", a, 2020, 2025, template, text, [ev_a, ev_b])
    add_ss("PATH", found, 2020, 2025, "path-summary-template-v1", text, [found])
    add_ss("RESEARCHER", a, 2016, 2020, template, text, [ev_a, ev_b, ev_a])
    # Decomposed input text: hashed after NFC, like the composed text.
    add_ss("RESEARCHER", a, 2020, 2025, template, "Café summary text.", [ev_a])

    # The text hash alone (F12): hashlib over UTF-8(NFC(text)).
    for raw in [text, "Café summary text.", "Café summary text."]:
        add("text", [raw], text_hash(raw))

    doc = {
        "formulaFamily": "hash-v1",
        "status": "proposed, pending independent review (G6-0)",
        "generator": "modules/core/src/test/python/stable_id_vectors_p6.py",
        "note": "Synthetic inputs. Recomputed with Python hashlib, independently of the Scala "
                "code. Regenerated after review R-C1C2 (pe1 maxHops; ss1 raw text and "
                "evidenceIds; text-hash vectors).",
        "vectors": vectors,
    }
    with open(out_path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(doc, f, indent=2, ensure_ascii=True)
        f.write("\n")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("usage: stable_id_vectors_p6.py <output vectors-p6-proposed.json>")
    main(sys.argv[1])
