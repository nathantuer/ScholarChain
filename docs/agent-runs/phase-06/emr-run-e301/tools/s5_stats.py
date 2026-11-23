import json, sys, glob, os

root = sys.argv[1]
label = sys.argv[2]
run = os.path.join(root, "graph", "run=" + label)
st = json.load(open(os.path.join(run, "reports", "stages.json")))
stages = st["stages"]
tot = {k: sum(s.get(k, 0) for s in stages) for k in ["shuffleReadBytes", "shuffleReadRecords", "shuffleWriteBytes", "shuffleWriteRecords", "durationMs"]}
print("stages", len(stages), "totals", tot)
failed = [s for s in stages if s.get("failureReason")]
print("failed stages", len(failed))
top = sorted(stages, key=lambda s: -s.get("shuffleWriteBytes", 0))[:12]
for s in top:
    print("top-write", s["stageId"], s["name"][:60], "tasks", s.get("numTasks"), "dur", s.get("durationMs"), "sr", s.get("shuffleReadBytes"), s.get("shuffleReadRecords"), "sw", s.get("shuffleWriteBytes"), s.get("shuffleWriteRecords"))
c = json.load(open(os.path.join(run, "reports", "counters.json")))["counters"]
for k in sorted(c):
    print("counter", k, c[k])
m = json.load(open(os.path.join(run, "run-manifest.json")))
for k in sorted(m["parameters"]):
    print("param", k, m["parameters"][k])
mk = json.load(open(os.path.join(run, "_RUN_COMPLETE.json")))
print("marker files", len(mk["files"]))
plans = sorted(os.listdir(os.path.join(run, "reports", "plans")))
print("plans", len(plans))
