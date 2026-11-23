import sys, json, glob, re, os
L = (sys.argv[1], "run-5a1e3c00-0000-4000-8000-0000000000fb", "run1:5a1e3c00-0000-4000-8000-0000000000fb")
E = (sys.argv[2], "run-5a1e3c00-0000-4000-8000-00000000e301", "run1:5a1e3c00-0000-4000-8000-00000000e301")
ROOTS = [r"file://[^\"]*?/graph-run-5", r"s3a?://scholarchain-emr-run-[0-9a-f]+/output/graph", r"file:///[^\"]*?/graph-root"]
def norm(s, lab, rid):
    s = s.replace(rid, "<run>").replace(lab, "<label>")
    for r in ROOTS: s = re.sub(r, "<root>", s)
    s = re.sub(r"file://[^\"]*?/(hadoop-run-r|er-run-h3)", r"<in>/\1", s)
    s = re.sub(r"s3a?://scholarchain-emr-run-[0-9a-f]+/input/(hadoop|er)", r"<in>/\1", s)
    return s
def flat(o, p=""):
    if isinstance(o, dict):
        for k, v in o.items(): yield from flat(v, f"{p}.{k}")
    elif isinstance(o, list):
        for i, v in enumerate(o): yield from flat(v, f"{p}[{i}]")
    else: yield p, o
for rel in ["load-manifests/type=dynamodb/window=all/run={l}/load-manifest.json","load-manifests/type=neptune/window=all/run={l}/load-manifest.json","load-manifests/type=s3-vectors/window=all/run={l}/load-manifest.json","load-manifests/type=s3/window=all/run={l}/load-manifest.json","run={l}/run-manifest.json"]:
    a = json.loads(norm(open(f"{L[0]}/graph/"+rel.format(l=L[1])).read(), L[1], L[2]))
    b = json.loads(norm(open(f"{E[0]}/graph/"+rel.format(l=E[1])).read(), E[1], E[2]))
    fa, fb = dict(flat(a)), dict(flat(b))
    d = [(k, fa.get(k), fb.get(k)) for k in sorted(set(fa)|set(fb)) if fa.get(k) != fb.get(k)]
    kinds = {}
    for k, x, y in d:
        kk = re.sub(r"\[\d+\]", "[]", k); kinds.setdefault(kk, []).append((x, y))
    print("==", rel.split('/')[0], rel.split('/')[1], "differing leaves:", len(d))
    for kk, v in kinds.items():
        print("  ", kk, "n=", len(v), "e.g.", str(v[0])[:240])
        if kk.endswith(".bytes"):
            import collections
            print("     all byte deltas (emr - local) -> files:", dict(collections.Counter(y - x for x, y in v)))
    print("   file count local/emr:", len(a.get("files", [])) if isinstance(a, dict) else "-", len(b.get("files", [])) if isinstance(b, dict) else "-")
