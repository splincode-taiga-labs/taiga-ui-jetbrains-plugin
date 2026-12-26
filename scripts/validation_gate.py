"""Require a material regression of the same metric in two opposite-order comparisons."""
import argparse
from pathlib import Path

from validation_benchmark import load, summary

# Minimum additional milliseconds for repeat p50 wall time and mean process CPU time.
FLOORS = {"editor": (50, 200), "doctor": (10, 20), "angular-1000": (1000, 2000)}


def regressions(directory):
    candidate, baseline = directory / "candidate", directory / "main"
    summary(candidate, baseline, load_test=True)  # Reject partial or incompatible reports.
    hits = {}
    metadata = {}
    for scenario, (wall_floor, cpu_floor) in FLOORS.items():
        meta, times, usage = load(candidate, scenario)
        metadata[scenario] = meta
        _, old_times, old_usage = load(baseline, scenario)
        for metric, old, new, percent, floor in (
            ("p50", old_times[1] / 1000, times[1] / 1000, 30, wall_floor),
            ("mean CPU", old_usage[1], usage[1], 40, cpu_floor),
        ):
            if new - old >= floor and new * 100 >= old * (100 + percent):
                hits[f"{scenario} {metric}"] = f"{old:.2f} → {new:.2f} ms"
    return hits, metadata


def evaluate(directory, confirm=False):
    first, first_metadata = regressions(directory)
    if not first:
        return "pass", "No material regression."
    if not confirm:
        return "retry", "Repeat in reverse order."
    second, second_metadata = regressions(directory / "confirmation")
    if first_metadata != second_metadata:
        raise ValueError("Incompatible confirmation fixture or environment")
    common = sorted(first.keys() & second.keys())
    if not common:
        return "pass", "Initial regression did not repeat in reverse order."
    details = [f"- {key} (main → PR) {first[key]}, then {second[key]}" for key in common]
    return "fail", "Confirmed regressions\n\n" + "\n".join(details)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--confirm", action="store_true")
    args = parser.parse_args()
    verdict, explanation = evaluate(args.directory, args.confirm)
    (args.directory / "verdict.txt").write_text(verdict + "\n", encoding="utf-8")
    print(f"\n**Performance gate ({verdict})**\n\n{explanation}")
