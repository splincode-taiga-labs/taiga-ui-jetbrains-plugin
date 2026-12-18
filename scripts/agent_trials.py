"""Generate interleaved trial IDs or summarize sanitized, independently scored agent runs."""
import json
import math
import random
import sys
from collections import Counter
from statistics import median

ARMS = ("plain", "skills", "baseline", "candidate")
TASKS = ("select", "tree", "dialog", "forms", "review", "major")
METRICS = ("calls", "taigaCalls", "repeatedCalls", "input", "output", "cacheRead", "cacheWrite", "ms")


def schedule(repeats, seed):
    if not 2 <= repeats <= 100:
        raise ValueError("Expected 2 to 100 repetitions")
    rng = random.Random(seed)
    for repeat in range(repeats):
        for task in rng.sample(TASKS, len(TASKS)):
            for arm in rng.sample(ARMS, len(ARMS)):
                yield {"task": task, "repeat": repeat, "arm": arm}


def summarize(rows):
    groups = {}
    for row in rows:
        key = row["task"], row["repeat"]
        if type(key[1]) is not int or not 0 <= key[1] < 100:
            raise ValueError("Invalid repetition")
        group = groups.setdefault(key, {})
        arm = row["arm"]
        if arm not in ARMS or arm in group or key[0] not in TASKS:
            raise ValueError("Unexpected or duplicate trial")
        if not row["context"] or any(other["context"] != row["context"] for other in group.values()):
            raise ValueError("Mismatched fixture, permissions or model")
        if row["status"] not in ("pass", "fail", "blocked", "unverified") or type(row["firstPass"]) is not bool:
            raise ValueError("Missing verdict")
        if any(type(row[k]) is not int or row[k] < 0 for k in METRICS):
            raise ValueError("Missing or invalid usage")
        if max(row["taigaCalls"], row["repeatedCalls"]) > row["calls"]:
            raise ValueError("Call count exceeds total")
        group[arm] = dict(row, tokens=sum(row[k] for k in ("input", "output", "cacheRead", "cacheWrite")))
    if not groups or any(set(g) != set(ARMS) for g in groups.values()):
        raise ValueError("Incomplete trial block")
    repeats = max(index for _, index in groups) + 1
    if repeats < 2 or len(groups) != len(TASKS) * repeats:
        raise ValueError("Incomplete task matrix")
    for task in TASKS:
        if len({groups[task, i]["plain"]["context"] for i in range(repeats)}) != 1:
            raise ValueError("Context drift between repetitions")
    paired = [g for g in groups.values() if all(g[a]["status"] == "pass" for a in ARMS[2:])]
    report = {"blocks": len(groups), "matchedSuccesses": len(paired)}
    for arm in ARMS:
        runs = [g[arm] for g in groups.values()]
        report[arm] = {
            "outcomes": Counter(r["status"] for r in runs),
            "firstPassRate": sum(r["firstPass"] for r in runs) / len(runs),
            "finalPassRate": sum(r["status"] == "pass" for r in runs) / len(runs),
            "meanPerAttempt": {k: sum(r[k] for r in runs) / len(runs) for k in (*METRICS, "tokens")},
            "matchedMedian": {k: median(g[arm][k] for g in paired) for k in (*METRICS, "tokens")}
            if paired and arm in ARMS[2:] else None,
        }
    report["tasks"] = {}
    for task in TASKS:
        blocks = [groups[task, i] for i in range(repeats)]
        matched = [g for g in blocks if all(g[a]["status"] == "pass" for a in ARMS[2:])]
        details = {"matched": len(matched)}
        for arm in ARMS:
            times = sorted(g[arm]["ms"] for g in blocks)
            details[arm] = {
                "p95MsAllAttempts": times[math.ceil(0.95 * repeats) - 1],
                "outcomes": Counter(g[arm]["status"] for g in blocks),
                "firstPasses": sum(g[arm]["firstPass"] for g in blocks),
            }
        for metric in ("calls", "tokens"):
            baseline = median(g["baseline"][metric] for g in matched) if matched else 0
            details[metric + "Ratio"] = median(g["candidate"][metric] for g in matched) / baseline if baseline else None
        report["tasks"][task] = details
    return report


if __name__ == "__main__":
    if len(sys.argv) == 3:
        for trial in schedule(int(sys.argv[1]), int(sys.argv[2])):
            print(json.dumps(trial))
    else:
        print(json.dumps(summarize(map(json.loads, sys.stdin)), indent=2))
