#!/usr/bin/env python3
"""Exercise the bundled skill launcher against the built standalone CLI libraries."""

import json
import os
import shutil
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SKILL = ROOT / "skills/taiga-ui-webstorm-mcp"


def main():
    java = shutil.which("java")
    if java is None:
        raise RuntimeError("Java is required")
    with tempfile.TemporaryDirectory(prefix="taiga skill ") as directory:
        skill = Path(directory)
        shutil.copytree(SKILL / "scripts", skill / "scripts")
        runtime = skill / "runtime"
        shutil.copytree(ROOT / "cli/build/install/taiga/lib", runtime / "lib")
        (runtime / "java-path").write_text(f"{java}\n", encoding="utf-8")
        launcher = ([str(skill / "scripts/taiga.cmd")] if os.name == "nt"
                    else ["sh", str(skill / "scripts/taiga")])

        def run(*args, expected=0):
            result = subprocess.run(
                [*launcher, *args], cwd=skill, capture_output=True, text=True, timeout=30
            )
            if result.returncode != expected:
                raise RuntimeError(f"{args}: exit {result.returncode}\n{result.stdout}\n{result.stderr}")
            return result.stdout.strip()

        version = run("--version")
        assert version and run("--offline", "--version") == version
        assert json.loads(run("--version", "--json"))["version"] == version
        assert "Usage: taiga" in run("--help")
        app = skill / "app"
        core = app / "node_modules/@taiga-ui/core"
        core.mkdir(parents=True)
        (core / "package.json").write_text('{"name":"@taiga-ui/core","version":"4.69.0"}', encoding="utf-8")
        validate = ("--offline", "--project", str(app), "validate")
        assert json.loads(run(*validate, "packages", "--json"))["status"] == "clean"
        assert json.loads(run(*validate, "--json", expected=4))["partial"]
        for version in ("4", "5", "5.18.0"):
            result = json.loads(run("--version", version, "--json", "search", "button", "--limit", "1"))
            assert result["documentation"]["major"] == int(version[0])
            assert result["matches"]
        for args in (("search", "--version"), ("search", "--version", "6"),
                     ("--version", "5"), ("--version", "--", "unexpected"),
                     ("--version", "--unknown")):
            result = json.loads(run("--json", *args, expected=2))
            assert result["error"] == "usage"
        print("Bundled launcher argument matrix passed.")


if __name__ == "__main__":
    main()
