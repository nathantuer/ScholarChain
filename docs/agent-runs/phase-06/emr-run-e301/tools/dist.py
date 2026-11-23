import sys, glob, statistics as st, pyarrow.parquet as pq, pyarrow.dataset as ds
g = sys.argv[1] + "/graph"; lab = sys.argv[2]
def tab(rel):
    fs = sorted(glob.glob(f"{g}/{rel}/run={lab}/*.parquet"))
    return pq.ParquetDataset(fs).read() if fs else None
def q(v):
    v = sorted(x for x in v if x is not None); n = len(v)
    if not n: return "n=0"
    p = lambda f: v[min(n - 1, int(f * n))]
    return f"n={n} min={v[0]} p50={p(.5)} p90={p(.9)} p99={p(.99)} max={v[-1]} mean={round(sum(v)/n, 3)}"
for w in ["w1985-2015", "w2016-2020", "w2021-2026", "w1985-2026", "w2015-2026"]:
    t = tab(f"metrics/type=researcher-collaboration/window={w}")
    if t is None: print(w, "missing"); continue
    if w == "w1985-2015": print("columns", t.column_names)
    print("==", w)
    for c in ["publicationCount", "distinctCoauthorCount", "totalCoauthorOccurrences", "averageCoauthorsPerPaper", "maximumCoauthorsOnOnePaper", "weightedDegree", "coreness", "bridgeScore"]:
        if c in t.column_names: print("  ", c, q(t.column(c).to_pylist()))
t = tab("metrics/type=path-length/window=w1985-2026")
if t is not None:
    print("path-length columns", t.column_names); print(t.slice(0, 3).to_pylist())
