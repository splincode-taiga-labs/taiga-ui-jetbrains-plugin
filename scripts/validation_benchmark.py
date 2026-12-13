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
    ordered = sorted(repeats)
    return report, (first, *(ordered[math.ceil(p * len(ordered)) - 1] for p in (.5, .95)))


def summary(current, baseline=None):
    rows = ["## WebStorm validation timings", "",
            "| Scenario | Taiga UI | Files | Findings | First ms | Repeat p50 ms | Repeat p95 ms |",
            "| --- | --- | ---: | ---: | ---: | ---: | ---: |"]
    for scenario in ("editor", "doctor"):
        meta, times = load(current, scenario)
        cells = [f"{t / 1000:.3f}" for t in times]
        if baseline:
            previous, old_times = load(baseline, scenario)
            if meta != previous:
                raise ValueError(f"Incompatible fixture or environment for {scenario}")
            cells = [f"{cell} ({(new / old - 1):+.1%})"
                     for cell, new, old in zip(cells, times, old_times)]
        rows.append(f"| {scenario} | {meta['taiga']} | {meta['files']} | {meta['findings']} | "
                    + " | ".join(cells) + " |")
    rows.extend(["", f"{meta['ide']}, Java {meta['java']}, {meta['os']} {meta['arch']}. "
                 "One first request and 12 repeats per scenario. The p95 is the slowest repeat."])
    return "\n".join(rows)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("current", type=Path)
    parser.add_argument("--baseline", type=Path)
    args = parser.parse_args()
    print(summary(args.current, args.baseline))
