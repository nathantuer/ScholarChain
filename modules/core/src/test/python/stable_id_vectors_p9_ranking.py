#!/usr/bin/env python3
"""Independent literal vector for one RANKING evidence item (Phase 9, work order D9-4).

Authority: human closing decision G9-3 (N3), Phase 9 decision register, 2026-11-25: the RANKING
content-addressed sourceUri is approved as an input to the existing ev1 formula. No new stable-ID
formula, no new ID kind, no change to any existing ID (modules/core/CONTRACTS.md section 5.17).

Like stable_id_vectors.py, this script does not import or call any ScholarChain code. It uses the
Python standard library only (hashlib, json, unicodedata) and writes the vector file that
Phase9RankingSuite checks against the Scala implementation:

    python3 -I modules/core/src/test/python/stable_id_vectors_p9_ranking.py \
        modules/core/src/test/resources/contracts/v1/ranking-record.json \
        modules/core/src/test/resources/stable-ids/vectors-p9-ranking.json

Steps (CONTRACTS.md section 5.17):
  payload       = canonical line JSON of the frozen ranking-record.json sample: every object's keys
                  sorted, no insignificant whitespace, no line terminator, non-ASCII not escaped.
                  The sample is pure ASCII with integer numbers only, so Python's json.dumps and
                  uPickle 4.4.3 (Json.canonicalLine) agree on it; the script refuses any other input.
  payloadSha256 = sha256(UTF-8(payload)), lowercase hex
  sourceUri     = "urn:scholarchain:ranking:sha256:" + payloadSha256
  evidenceId    = ev1 (hash-v1, CONTRACTS.md section 3.1) of
                  (RANKING, sourceUri, absent workId, absent chunkId, absent graphPath)

Self-check: the script first recomputes every ev1 vector in vectors-v1.json with the same encoding
and exits non-zero if any differs. vectors-v1.json, vectors-p4-proposed.json and
vectors-p6-proposed.json are read or left alone, never written.
"""

import hashlib
import json
import os
import sys
import unicodedata

URI_PREFIX = "urn:scholarchain:ranking:sha256:"


def s(value):
    b = unicodedata.normalize("NFC", value).encode("utf-8")
    return len(b).to_bytes(4, "big") + b


def opt(encoded):
    return b"\x00" if encoded is None else b"\x01" + encoded


def many(values):
    return len(values).to_bytes(4, "big") + b"".join(s(v) for v in values)


def hashed(code, *fields):
    data = s("scholarchain/" + code + "1") + b"".join(fields)
    return code + "1:" + hashlib.sha256(data).hexdigest()


def ev(evidence_type, uri, work, chunk, path):
    return hashed("ev", s(evidence_type), s(uri),
                  opt(None if work is None else s(work)),
                  opt(None if chunk is None else s(chunk)),
                  opt(None if path is None else many(path)))


def check_plain(value, where="$"):
    """Refuses inputs on which Python and uPickle renderings could differ."""
    if isinstance(value, dict):
        for k, v in value.items():
            check_plain(k, where + ".<key>")
            check_plain(v, where + "." + k)
    elif isinstance(value, list):
        for i, v in enumerate(value):
            check_plain(v, f"{where}[{i}]")
    elif isinstance(value, bool) or value is None:
        pass
    elif isinstance(value, int):
        pass
    elif isinstance(value, str):
        if not all(0x20 <= ord(c) < 0x7F for c in value):
            raise SystemExit(f"non-printable-ASCII text at {where}; extend the script first")
    else:
        raise SystemExit(f"unsupported JSON value at {where}: {type(value).__name__}")


def main(sample_path, out_path):
    v1_path = os.path.join(os.path.dirname(out_path), "vectors-v1.json")
    with open(v1_path, encoding="utf-8") as f:
        v1 = json.load(f)
    checked = 0
    for vec in v1["vectors"]:
        if vec["kind"] == "ev1":
            got = ev(*vec["inputs"])
            if got != vec["expected"]:
                print(f"self-check failed: {got} != {vec['expected']}", file=sys.stderr)
                return 1
            checked += 1
    if checked == 0:
        print("self-check failed: no ev1 vector in vectors-v1.json", file=sys.stderr)
        return 1

    with open(sample_path, encoding="utf-8") as f:
        record = json.load(f)
    check_plain(record)
    payload = json.dumps(record, sort_keys=True, separators=(",", ":"), ensure_ascii=False)
    digest = hashlib.sha256(payload.encode("utf-8")).hexdigest()
    uri = URI_PREFIX + digest
    evidence_id = ev("RANKING", uri, None, None, None)

    doc = {
        "formulaFamily": "hash-v1",
        "status": "approved by the human (G9-3, 2026-11-25); no new formula, existing ev1",
        "generator": "modules/core/src/test/python/stable_id_vectors_p9_ranking.py",
        "note": "Payload recomputed with Python json from the frozen sample "
                "contracts/v1/ranking-record.json; SHA-256 and ev1 with Python hashlib, "
                "independently of the Scala code.",
        "rankingEvidence": {
            "payloadSource": "contracts/v1/ranking-record.json",
            "payload": payload,
            "payloadSha256": digest,
            "sourceUri": uri,
            "evidenceId": evidence_id,
        },
        "vectors": [
            {"kind": "ev1", "inputs": ["RANKING", uri, None, None, None], "expected": evidence_id}
        ],
    }
    with open(out_path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(doc, f, indent=2, ensure_ascii=True)
        f.write("\n")
    print("payloadSha256:", digest)
    print("sourceUri:", uri)
    print("evidenceId:", evidence_id)
    return 0


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit("usage: stable_id_vectors_p9_ranking.py <ranking-record.json> <output json>")
    sys.exit(main(sys.argv[1], sys.argv[2]))
