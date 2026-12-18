#!/usr/bin/env python3
"""Launch the configured WebStorm sandbox and run the connected MCP smoke check."""

import argparse
import http.client
import json
import os
import signal
import socket
import subprocess
import sys
import tempfile
import time
from pathlib import Path
from urllib.parse import urlsplit

from mcp_client import connect

ROOT = Path(__file__).resolve().parents[1]
FIXTURES = ROOT / "test-fixtures"
SOURCES = ("taiga-ui-v4/mcp-smoke.ts", "taiga-ui-v5/mcp-smoke.ts")


def endpoint_address(endpoint):
    address = urlsplit(endpoint)
    if (
        address.scheme != "http"
        or address.hostname not in {"localhost", "127.0.0.1", "::1"}
        or address.username is not None
        or address.fragment
        or address.port is None
    ):
        raise ValueError("Use the explicit local MCP URL from the configured sandbox IDE.")
    return address.hostname, address.port


def port_open(host, port):
    try:
        with socket.create_connection((host, port), timeout=1):
            return True
    except OSError:
        return False


def ensure_fixture_packages():
    for workspace in ("fresh", "saved"):
        modules = FIXTURES / "nx" / workspace / "node_modules"
        if not (modules / "nx/package.json").is_file() or not (modules / "@taiga-ui/cdk/package.json").is_file():
            raise ValueError("Install the Nx fixtures with npm run install:fixtures --prefix test-fixtures.")
    for source in SOURCES:
        app = FIXTURES / Path(source).parent
        if not (app / "node_modules/@taiga-ui/core/package.json").is_file():
            raise ValueError("Run npm run install:fixtures --prefix test-fixtures before starting the sandbox.")
        if not (FIXTURES / source).is_file():
            raise ValueError(f"Missing smoke fixture: {source}")


def ide_command(local_ide_path, offline=False):
    command = [str(ROOT / "gradlew"), "--no-daemon", "runIde", f"-PdebugProjectPath={FIXTURES}"]
    if offline:
        command.append("--offline")
    if local_ide_path:
        command.append(f"-PlocalIdePath={local_ide_path}")
    return command


def smoke_command(endpoint, origin, read_only, assert_no_plugin_requests=False, transport="sse", router_only=False):
    command = [
        sys.executable,
        str(ROOT / "scripts/smoke-mcp.py"),
        endpoint,
        "--transport",
        transport,
        "--nx-fixtures",
        "--v4-source",
        SOURCES[0],
        "--v5-source",
        SOURCES[1],
        "--origin",
        origin,
    ]
    if read_only:
        command.append("--read-only")
    if assert_no_plugin_requests:
        command.append("--assert-no-plugin-requests")
    command.extend(["--project-path", str(FIXTURES)])
    if router_only:
        command.append("--router-only")
    return command


def wait_for_server(process, endpoint, deadline, transport="sse", router_only=False):
    host, port = endpoint_address(endpoint)
    last_error = "MCP port is not listening"
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise ValueError(f"Sandbox exited before MCP became ready (exit {process.returncode}).")
        if port_open(host, port):
            try:
                with connect(endpoint, timeout=min(5, max(0.1, deadline - time.monotonic())), transport=transport) as session:
                    session.initialize()
                    expected = "execute_tool" if router_only else "taiga_ui_inspect_project"
                    if expected in session.list_tools():
                        return
                    last_error = "Taiga tools are not exposed"
            except (OSError, ValueError, KeyError, http.client.HTTPException) as error:
                last_error = str(error)
        time.sleep(1)
    raise ValueError(f"Sandbox MCP startup timed out: {last_error}")


def stop_process_group(process):
    # The sandbox and Gradle belong to a dedicated process group, never the user's normal IDE.
    try:
        os.killpg(process.pid, signal.SIGTERM)
    except ProcessLookupError:
        process.wait()
        return
    # Gradle may exit before the IDE child. Give the entire group time to stop.
    deadline = time.monotonic() + 15
    while time.monotonic() < deadline:
        process.poll()
        try:
            os.killpg(process.pid, 0)
        except ProcessLookupError:
            return
        time.sleep(0.2)
    try:
        os.killpg(process.pid, signal.SIGKILL)
    except ProcessLookupError:
        pass
    process.wait(timeout=5)


def run(args, report_dir):
    host, port = endpoint_address(args.endpoint)
    if port_open(host, port):
        raise ValueError("The MCP port is already in use. Close the sandbox or select its dedicated unused port.")
    ensure_fixture_packages()
    with (report_dir / "sandbox.log").open("w", encoding="utf-8") as log:
        process = subprocess.Popen(
            ide_command(args.local_ide_path, args.gradle_offline),
            cwd=ROOT,
            stdout=log,
            stderr=subprocess.STDOUT,
            start_new_session=True,
        )
        try:
            wait_for_server(process, args.endpoint, time.monotonic() + args.startup_timeout, args.transport, args.router_only)
            try:
                result = subprocess.run(
                    smoke_command(args.endpoint, args.origin, args.read_only, args.assert_no_plugin_requests, args.transport, args.router_only),
                    cwd=ROOT,
                    capture_output=True,
                    text=True,
                    timeout=args.smoke_timeout,
                )
            except subprocess.TimeoutExpired as error:
                for name, output in (("smoke.stdout", error.stdout), ("smoke.stderr", error.stderr)):
                    (report_dir / name).write_bytes(output or b"")
                raise
            (report_dir / "smoke.stdout").write_text(result.stdout, encoding="utf-8")
            (report_dir / "smoke.stderr").write_text(result.stderr, encoding="utf-8")
            if result.returncode:
                raise ValueError(f"Connected MCP smoke failed (exit {result.returncode}): {result.stderr.strip()}")
            report = json.loads(result.stdout)
            if report.get("status") != "passed":
                raise ValueError("Smoke runner did not report a passing result.")
            (report_dir / "result.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
            return report
        finally:
            stop_process_group(process)


def positive_seconds(value):
    seconds = int(value)
    if seconds <= 0:
        raise argparse.ArgumentTypeError("Timeout must be positive.")
    return seconds


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("endpoint", help="MCP URL from the previously configured sandbox (not the regular IDE)")
    parser.add_argument("--local-ide-path", type=Path, help="Optional local WebStorm installation")
    parser.add_argument("--origin", choices=["BUNDLED", "DISK_CACHE"], default="BUNDLED")
    parser.add_argument("--read-only", action="store_true")
    parser.add_argument("--assert-no-plugin-requests", action="store_true")
    parser.add_argument("--gradle-offline", action="store_true", help="Use only cached Gradle dependencies")
    parser.add_argument("--startup-timeout", type=positive_seconds, default=600)
    parser.add_argument("--smoke-timeout", type=positive_seconds, default=300)
    parser.add_argument("--transport", choices=["sse", "http"], default="sse")
    parser.add_argument("--router-only", action="store_true")
    args = parser.parse_args()
    if args.router_only and args.read_only:
        parser.error("Run read-only discovery separately from router-only smoke.")
    if os.name != "posix":
        parser.exit(1, "The sandbox runner requires macOS or Linux. Use smoke-mcp.py directly on Windows.\n")
    reports = ROOT / "build/reports/mcp-smoke"
    reports.mkdir(parents=True, exist_ok=True)
    report_dir = Path(tempfile.mkdtemp(prefix="run-", dir=reports))
    print(f"Reports: {report_dir}", file=sys.stderr, flush=True)
    try:
        print(json.dumps(run(args, report_dir), indent=2))
    except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
        parser.exit(1, f"Sandbox smoke failed: {error}\n")


if __name__ == "__main__":
    main()
