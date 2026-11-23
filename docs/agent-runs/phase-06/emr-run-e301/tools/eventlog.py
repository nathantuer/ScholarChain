import sys, json, glob, subprocess, collections
d = sys.argv[1]
ev = collections.Counter(); execs = {}; jobs = 0; tasks = 0; failed_tasks = 0; stages_done = 0; stage_fail = 0
hosts = {}; parts = collections.Counter(); props = {}; app = {}; maxres = 0; driver_res = []
for f in sorted(glob.glob(d + "/events_*")):
    out = subprocess.run(["zstd", "-dc", f], capture_output=True, check=True).stdout.decode()
    for line in out.splitlines():
        e = json.loads(line); t = e["Event"]; ev[t] += 1
        if t == "SparkListenerExecutorAdded": execs[e["Executor ID"]] = (e["Executor Info"]["Host"][:6] + "…", e["Executor Info"]["Total Cores"]); hosts[e["Executor ID"]] = e["Executor Info"]["Host"]
        elif t == "SparkListenerJobStart": jobs += 1
        elif t == "SparkListenerTaskEnd":
            tasks += 1
            if e["Task End Reason"]["Reason"] != "Success": failed_tasks += 1
        elif t == "SparkListenerStageCompleted":
            si = e["Stage Info"]; stages_done += 1; parts[si["Number of Tasks"]] += 1
            if si.get("Failure Reason"): stage_fail += 1
        elif t == "SparkListenerEnvironmentUpdate":
            sp = e["Spark Properties"]
            props["driver.host.redacted"] = (sp.get("spark.driver.host") or "")[:6] + "…"; hosts["driver"] = sp.get("spark.driver.host")
            for k in ["spark.master","spark.submit.deployMode","spark.executor.instances","spark.executor.cores","spark.executor.memory","spark.driver.memory","spark.sql.shuffle.partitions","spark.dynamicAllocation.enabled","spark.eventLog.dir","spark.app.name"]:
                props[k] = sp.get(k)
        elif t == "SparkListenerApplicationStart": app["start"] = e["Timestamp"]; app["name"] = e["App Name"]
        elif t == "SparkListenerApplicationEnd": app["end"] = e["Timestamp"]
print("events", dict(ev.most_common(12)))
print("app", app.get("name"), "duration_s", (app.get("end", 0) - app.get("start", 0)) / 1000)
print("executors", len([k for k in execs if k != "driver"]), {k: v for k, v in execs.items()})
print("jobs", jobs, "stages completed", stages_done, "stage failures", stage_fail, "tasks", tasks, "failed tasks", failed_tasks)
print("tasks-per-stage histogram", sorted(parts.items()))
print("props", json.dumps(props))
print("executor hosts differ from spark.driver.host:", {k: v != hosts.get("driver") for k, v in hosts.items() if k != "driver"})
