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


def verify_validation(workspace, run):
    """Check the actual packaged launcher after a dependency changes in just one application."""
    def install(app, package, version):
        root = workspace / app / "node_modules/@taiga-ui" / package
        root.mkdir(parents=True, exist_ok=True)
        (root / "package.json").write_text(json.dumps({
            "name": f"@taiga-ui/{package}", "version": version,
        }), encoding="utf-8")

    def snapshot():
        return {file.relative_to(workspace): file.read_bytes()
                for file in workspace.rglob("*") if file.is_file()}

    def validate(*args, expected):
        before = snapshot()
        output = run("--offline", "--project", str(workspace), "validate", *args, "--json", expected=expected)
        assert before == snapshot(), "Validation changed the workspace"
        report = json.loads(output)
        assert report["schemaVersion"] == 1
        assert report["partial"] is (expected == 4)
        assert report["status"] == {0: "clean", 1: "findings", 4: "incomplete"}[expected]
        assert set(report["coverage"]["analyzed"]) == {"legacy", "modern"}
        return report

    for app, version in (("legacy", "4.112.0"), ("modern", "5.36.0")):
        for package in ("core", "kit"):
            install(app, package, version)
        (workspace / app / "package.json").write_text(json.dumps({"name": app}), encoding="utf-8")
        (workspace / app / "app.html").write_text('<button tuiIconButton iconStart="@tui.eye"></button>', encoding="utf-8")

    assert not validate("packages", expected=0)["findings"]
    install("modern", "kit", "5.35.0")
    findings = validate("packages", expected=1)["findings"]
    assert len(findings) == 1 and findings[0]["scope"] == "modern"
    assert findings[0]["installed"] == "5.35.0" and findings[0]["expected"] == "5.36.0"
    full = validate(expected=4)
    assert full["findings"] == findings
    skipped = {item["id"] for item in full["coverage"]["skipped"]}
    assert {"TaigaSelectMissingNew", "TaigaSelectMissingOptionValue", "TaigaSelectName",
            "TaigaIconButtonName", "UnknownTaigaUIIcon", "InternalTaigaUIDesignToken"} <= skipped
    install("modern", "kit", "5.36.0")
    assert not validate("packages", expected=0)["findings"]
    print("Offline mixed-app validation passed: exits 0/1/4/0, retained finding, unchanged workspace.")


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
        verify_validation(skill / "workspace", run)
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
