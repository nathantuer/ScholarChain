import sys, gzip, glob, json
def load(d, rid):
    rows = []
    for f in sorted(glob.glob(d + "/reports/unresolved-mentions/*.jsonl.gz")):
        rows += gzip.open(f, "rt").read().replace(rid, "<run>").splitlines()
    return sorted(rows)
a = load(sys.argv[1], sys.argv[2]); b = load(sys.argv[3], sys.argv[4])
print("unresolved rows", len(a), len(b), "equal", a == b)
ca = json.load(open(sys.argv[1] + "/reports/counters.json"))["counters"]; cb = json.load(open(sys.argv[3] + "/reports/counters.json"))["counters"]
print("counters", len(ca), len(cb), "differing", sum(1 for k in set(ca) | set(cb) if ca.get(k) != cb.get(k)))
