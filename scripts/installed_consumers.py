"""Audit explicitly provisioned public consumers using the candidate CLI only."""
import argparse
import hashlib
import json
import os
import subprocess
from pathlib import Path

CASES = {"neither": (False, False), "playwright": (True, False), "webmcp": (False, True),
         "both": (True, True), "removed": (False, False), "sibling-only": (False, False)}
HELPERS = ("playwright", "webmcp")


def snapshot(root):
    if not root.is_dir() or root.resolve() != root:
        raise ValueError("Missing or redirected consumer")

    def raise_error(error):
        raise error

    result = {}
    for folder, dirs, files in os.walk(root, onerror=raise_error):
        dirs[:] = [name for name in dirs if name not in {".git", "node_modules", ".idea"}]
        for name in files + dirs:
            path = Path(folder, name)
            key = path.relative_to(root)
            if path.is_symlink():
                result[key] = ("link", os.readlink(path))
            elif path.is_file():
                with path.open("rb") as stream:
                    result[key] = ("file", hashlib.file_digest(stream, "sha256").digest())
            elif path.is_dir():
                result[key] = ("directory",)
    return result


def audit(cli, root, case):
    app = root / case
    before = snapshot(app)
    try:
        run = subprocess.run([str(cli), "--offline", "--project", str(app), "templates", "--json"],
                             capture_output=True, timeout=90)
        report = json.loads(run.stdout)
        if (run.returncode or report["status"] != "clean" or report["partial"] is not False
                or report["analyzed"] < 1 or report["skipped"] or report["findings"]):
            raise ValueError("Incomplete or unexpected template result")
        versions = report["integrations"]
        for helper, expected in zip(HELPERS, CASES[case]):
            value = versions[helper]
            if expected and (not isinstance(value, str) or not value):
                raise ValueError(f"{helper} unavailable")
            if not expected and value is not None:
                raise ValueError(f"Unexpected {helper} capability")
        return {"case": case, "capabilityCheck": "pass", "analyzed": report["analyzed"],
                "runtime": {name: "unverified" if versions[name] else "skipped" for name in HELPERS}}
    finally:
        if before != snapshot(app):
            raise ValueError("Consumer files changed")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("cli", type=Path)
    parser.add_argument("fixtures", type=Path)
    args = parser.parse_args()
    failed = False
    for case in CASES:
        try:
            print(json.dumps(audit(args.cli.resolve(strict=True), args.fixtures.resolve(strict=True), case)))
        except (OSError, ValueError, KeyError, TypeError, subprocess.TimeoutExpired) as error:
            failed = True
            print(json.dumps({"case": case, "capabilityCheck": "unverified", "reason": type(error).__name__}))
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())
