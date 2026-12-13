"""Summarize WebStorm test fixtures and compare equivalent runs."""
import argparse
import json
import math
from pathlib import Path


def load(directory, scenario):
    report = json.loads((directory / f"{scenario}.json").read_text(encoding="utf-8"))
    first = report.pop("firstUs")
    repeats = report.pop("repeatsUs")
    if report["scenario"] != scenario or len(repeats) != 12:
        raise ValueError(f"Unexpected benchmark or sample count for {scenario}")
    if any(type(value) is not int or value <= 0 for value in [first, *repeats]):
        raise ValueError(f"Invalid duration for {scenario}")
    cpu = report.pop("cpuUs")
    heap = report.pop("heapBytes")
    rss = report.pop("rssBytes")
    for samples, minimum in [(cpu, 0), (heap, 1), (rss, 1)]:
        expected = 0 if samples is rss and report["os"] != "Linux" else 13
        if len(samples) != expected or any(type(v) is not int or v < minimum for v in samples):
            raise ValueError(f"Invalid resource samples for {scenario}")
    resources = (cpu[0] / 1000, sum(cpu[1:]) / 12000, sum(cpu[1:]) / sum(repeats),
                 max(heap) / 2**20, max(rss) / 2**20 if rss else None)
    ordered = sorted(repeats)
    return report, (first, *(ordered[math.ceil(p * len(ordered)) - 1] for p in (.5, .95))), resources


def format_metric(value, base=None):
    if value is None:
        return "n/a"
    cell = f"{value:.3f}"
    if base is None:
        return cell
    if base == 0:
        return f"{cell} (base 0)"
    return f"{cell} ({(value / base - 1):+.1%})"


def summary(current, baseline=None, load_test=False):
    rows = ["## WebStorm validation timings", "",
            "| Scenario | Taiga UI | Files | Findings | First ms | Repeat p50 ms | Repeat p95 ms |",
            "| --- | --- | ---: | ---: | ---: | ---: | ---: |"]
    resources = ["", "### WebStorm test JVM", "",
                 "| Scenario | First CPU ms | Repeat mean CPU ms | Repeat CPU cores | Heap MiB | RSS MiB |",
                 "| --- | ---: | ---: | ---: | ---: | ---: |"]
    scenarios = ["editor", "doctor"]
    if load_test:
        scenarios.append("angular-1000")
    if baseline:
        rows[1:1] = ["", "Candidate values with percentage change from main. Positive values mean more time or resources."]
    environment = None
    for scenario in scenarios:
        meta, times, usage = load(current, scenario)
        current_env = tuple(meta[key] for key in ("ide", "java", "os", "arch", "processors"))
        if environment is not None and current_env != environment:
            raise ValueError(f"Inconsistent environment for {scenario}")
        environment = current_env
        if scenario == "angular-1000" and (meta["files"], meta["findings"]) != (2000, 40):
            raise ValueError("Unexpected Angular load coverage")
        old_times = [None] * len(times)
        old_usage = [None] * len(usage)
        if baseline:
            previous, old_times, old_usage = load(baseline, scenario)
            if meta != previous:
                raise ValueError(f"Incompatible fixture or environment for {scenario}")
        cells = [format_metric(new / 1000, old / 1000 if old else None) for new, old in zip(times, old_times)]
        metrics = [format_metric(new, old) for new, old in zip(usage, old_usage)]
        resources.append(f"| {scenario} | " + " | ".join(metrics) + " |")
        rows.append(f"| {scenario} | {meta['taiga']} | {meta['files']} | {meta['findings']} | "
                    + " | ".join(cells) + " |")
    rows.extend(resources)
    rows.extend(["", "CPU cores = total repeat CPU time / total repeat wall time. "
                 "Heap and RSS show the largest post-call snapshots across 13 samples.", "",
                 f"{meta['ide']}, Java {meta['java']}, {meta['os']} {meta['arch']}. "
                 "One first request and 12 repeats per scenario. The p95 is the slowest repeat."])
    return "\n".join(rows)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("current", type=Path)
    parser.add_argument("--baseline", type=Path)
    parser.add_argument("--load-test", action="store_true")
    args = parser.parse_args()
    print(summary(args.current, args.baseline, args.load_test))
