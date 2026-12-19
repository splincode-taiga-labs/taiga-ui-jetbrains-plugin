"""Summarize sanitized, ordered tool events from one agent trial; never replay calls."""
import json
import sys
from collections import Counter

TRANSPORTS = {"direct", "router", "cli", "other"}
OUTCOMES = {"ok", "failed", "blocked", "unverified"}
# Reads whose result may be reusable under the same evidence revision.
LOOKUPS = {
    "taiga_ui_api_at",
    "taiga_ui_get_examples",
    "taiga_ui_get_generation_context",
    "taiga_ui_inspect_project",
    "taiga_ui_read_api",
    "taiga_ui_search_api",
}


def profile(events):
    by_transport, by_category, by_outcome = Counter(), Counter(), Counter()
    seen, trusted_lookups = set(), set()
    repeats = reusable = missing = 0

    for index, event in enumerate(events, 1):
        try:
            tool, transport, outcome = (event[k] for k in ("tool", "transport", "outcome"))
            if not isinstance(tool, str) or not tool or transport not in TRANSPORTS or outcome not in OUTCOMES:
                raise ValueError
            # IDs are local to the trial. A disconnected/reopened project needs a fresh connection ID.
            evidence = tuple(event.get(k) for k in ("connection", "app", "evidenceRevision", "request"))
            if any(value is not None and (not isinstance(value, str) or not value) for value in evidence):
                raise ValueError
        except (KeyError, TypeError, ValueError):
            raise ValueError(f"Invalid event at position {index}") from None

        taiga = tool.startswith("taiga_ui_")
        by_category["taiga" if taiga else "other"] += 1
        by_transport[transport] += 1
        by_outcome[outcome] += 1
        if None in evidence:
            missing += 1
            continue

        key = (tool, transport, *evidence)
        repeats += key in seen
        seen.add(key)
        # Compare transport-independent successful lookups, but never promote a blocked or
        # partial report to evidence. Recording and changing revisions is the caller's job.
        lookup = (tool, *evidence)
        if tool in LOOKUPS and outcome == "ok":
            reusable += lookup in trusted_lookups
            trusted_lookups.add(lookup)

    if not by_category:
        raise ValueError("Empty tool trace")
    return {
        "calls": sum(by_category.values()),
        "taigaCalls": by_category["taiga"],
        "repeatedCalls": repeats,
        "repeatedSuccessfulTaigaLookups": reusable,
        "missingIdentityCalls": missing,
        "byTransport": dict(by_transport),
        "byOutcome": dict(by_outcome),
    }


if __name__ == "__main__":
    try:
        print(json.dumps(profile(map(json.loads, sys.stdin)), indent=2))
    except ValueError as error:
        sys.exit(str(error))
