import sys, json, os, hashlib, gzip, glob, re
root = sys.argv[1]; lab = sys.argv[2]; g = os.path.join(root, "graph")
m = json.load(open(os.path.join(g, f"run={lab}", "_RUN_COMPLETE.json")))
bad = 0; recs = 0
for f in m["files"]:
    p = os.path.join(g, f["path"])
    if not os.path.isfile(p): print("MISSING", f["path"]); bad += 1; continue
    b = open(p, "rb").read()
    if len(b) != f["bytes"] or hashlib.sha256(b).hexdigest() != f["sha256"]:
        print("MISMATCH", f["path"]); bad += 1
    recs += f["records"] or 0
listed = {f["path"] for f in m["files"]}
ondisk = set()
for dp, dn, fn in os.walk(g):
    for n in fn:
        if n.endswith(".crc"): continue
        ondisk.add(os.path.relpath(os.path.join(dp, n), g))
extra = sorted(ondisk - listed)
print("marker files", len(m["files"]), "verified bad", bad, "records(sum)", recs)
print("on-disk not in marker:", len(extra), extra[:8])
print("parents", m["parentRunIds"]); print("policies", m["policyVersions"])
