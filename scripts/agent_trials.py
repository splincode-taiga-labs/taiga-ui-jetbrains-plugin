"""Generate interleaved trial IDs or summarize sanitized, independently scored agent runs."""
import argparse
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


def wilson(passes, total):
    """95% Wilson score interval for a task's first or final pass rate."""
    z = 1.959963984540054
    rate = passes / total
    scale = 1 + z * z / total
    center = (rate + z * z / (2 * total)) / scale
    margin = z * math.sqrt((rate * (1 - rate) + z * z / (4 * total)) / total) / scale
    return [max(0.0, center - margin), min(1.0, center + margin)]


def paired_median_ratio(matched, metric):
    if not matched:
        return None, None
    pairs = [(g["baseline"][metric], g["candidate"][metric]) for g in matched]

    def ratio(sample):
        baseline, candidate = map(median, zip(*sample))
        return candidate / baseline if baseline else None

    estimate = ratio(pairs)
    if estimate is None or len(pairs) < 10:
        return estimate, None
    rng = random.Random(280)
    draws = [ratio(rng.choices(pairs, k=len(pairs))) for _ in range(2000)]
    if None in draws:
        return estimate, None
    draws.sort()
    return estimate, [draws[49], draws[1949]]


def summarize(rows, expected_repeats=None):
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
    if expected_repeats is not None and repeats != expected_repeats:
        raise ValueError(f"Expected {expected_repeats} repetitions, received {repeats}")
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
            runs = [g[arm] for g in blocks]
            times = sorted(r["ms"] for r in runs)
            first_passes = sum(r["firstPass"] for r in runs)
            final_passes = sum(r["status"] == "pass" for r in runs)
            details[arm] = {
                "medianMsAllAttempts": median(times),
                "medianAbsoluteDeviationMs": median(abs(t - median(times)) for t in times),
                "p95MsAllAttempts": times[math.ceil(0.95 * repeats) - 1],
                "outcomes": Counter(r["status"] for r in runs),
                "firstPasses": first_passes,
                "firstPassRate95CI": wilson(first_passes, repeats),
                "finalPassRate95CI": wilson(final_passes, repeats),
            }
        for metric in ("calls", "tokens"):
            ratio, interval = paired_median_ratio(matched, metric)
            details[metric + "Ratio"] = ratio
            details[metric + "Ratio95CI"] = interval
        report["tasks"][task] = details
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("schedule", nargs="*", type=int, metavar="N")
    parser.add_argument("--expected-repeats", type=int)
    args = parser.parse_args()
    if args.schedule:
        if len(args.schedule) != 2 or args.expected_repeats is not None:
            parser.error("Use REPEATS SEED to generate the schedule.")
        for trial in schedule(*args.schedule):
            print(json.dumps(trial))
    else:
        print(json.dumps(summarize(map(json.loads, sys.stdin), args.expected_repeats), indent=2))
