import sys, glob, json, pyarrow.parquet as pq
def rows(root, run):
    out = []
    for f in sorted(glob.glob(f"{root}/graph/semantic-summaries/type=work/window=w1985-2026/run={run}/*.parquet")):
        pf = pq.ParquetFile(f); cols = {}
        for name in pf.schema_arrow.names:
            cols[name] = pf.read(columns=[name]).column(0).to_pylist()  # fail loudly if unreadable
        for i in range(pf.metadata.num_rows):
            out.append({k: v[i] for k, v in cols.items()})
    return out
a = rows(sys.argv[1], sys.argv[2]); b = rows(sys.argv[3], sys.argv[4])
print("rows", len(a), len(b), "columns", len(a[0]) if a else 0)
ka = {r["subjectId"]: r for r in a}; kb = {r["subjectId"]: r for r in b}
for k in sorted(set(ka) | set(kb)):
    ra, rb = ka.get(k, {}), kb.get(k, {})
    for f in sorted(set(ra) | set(rb)):
        if ra.get(f) != rb.get(f):
            print(k, "FIELD", f); print("  local:", json.dumps(ra.get(f), default=str)[:300]); print("  emr  :", json.dumps(rb.get(f), default=str)[:300])
