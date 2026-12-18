#!/usr/bin/env python3
"""Run the configured MCP sandbox in a Linux loopback-only network namespace."""

import argparse
import ipaddress
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1]
PORT = re.compile(r"\bsin6?_port=htons\((\d+)\)")
CONNECT = re.compile(r"\bconnect\(")
IPV4 = re.compile(r'inet_addr\("([^"]+)"\)')
IPV6 = re.compile(r'inet_pton\(AF_INET6, "([^"]+)"')


def external_connections(trace, *, require_loopback=False, expected_port=None):
    """Summarize attempted non-loopback IP connects, including failed syscalls."""
    observed = False
    destinations = {}
    for line in trace:
        if not CONNECT.search(line):
            continue
        match = IPV6.search(line) or IPV4.search(line)
        if match is None:
            if "sa_family=AF_INET" in line:
                raise ValueError("Cannot decode an IP connect in the strace report.")
            continue
        address = ipaddress.ip_address(match.group(1))
        if isinstance(address, ipaddress.IPv6Address) and address.ipv4_mapped:
            address = address.ipv4_mapped
        if address.is_loopback:
            port = PORT.search(line)
            if expected_port is None or (port and int(port.group(1)) == expected_port):
                observed = True
        else:
            key = str(address)
            destinations[key] = destinations.get(key, 0) + 1
    if require_loopback and not observed:
        raise ValueError("No matching loopback IP connect observed during MCP smoke. Trace coverage is unverified.")
    return destinations


def verify_isolation():
    subprocess.run(["ip", "link", "set", "lo", "up"], check=True)
    links = json.loads(subprocess.check_output(["ip", "-j", "link", "show"], text=True))
    if {link["ifname"] for link in links} != {"lo"} or "UP" not in links[0]["flags"]:
        raise ValueError("Expected a loopback-only network namespace.")
    for family in ("-4", "-6"):
        routes = json.loads(subprocess.check_output(["ip", "-j", family, "route", "show", "default"], text=True))
        if routes:
            raise ValueError("Unexpected default route in the offline namespace.")


def namespace_command(report_dir, sandbox_args):
    return [
        "unshare", "--user", "--map-current-user", "--net", "--",
        sys.executable, str(Path(__file__).resolve()), "--inside",
        str(report_dir), *sandbox_args,
    ]


def inside(report_dir, sandbox_args):
    verify_isolation()
    # Trace the sandbox runner and all descendants. Do not change the host firewall.
    trace_path = report_dir / "connect.trace"
    command = [
        "strace", "-f", "-qq", "-s", "256", "-e", "trace=connect",
        "-o", str(trace_path), "--", sys.executable,
        str(ROOT / "scripts/run-mcp-sandbox.py"), *sandbox_args,
    ]
    result = subprocess.run(command, cwd=ROOT)
    with trace_path.open(encoding="utf-8", errors="replace") as trace:
        destinations = external_connections(
            trace, require_loopback=result.returncode == 0, expected_port=urlsplit(sandbox_args[0]).port or 80,
        )
    report = {
        "isolation": "linux-loopback-only",
        "sandboxExitCode": result.returncode,
        "scope": "sandbox-and-descendants",
        "attribution": "unclassified",
        "transportEvidence": "connect-syscalls-only",
        "externalIpConnectAttempts": sum(destinations.values()),
        "destinations": destinations,
    }
    (report_dir / "network.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({k: v for k, v in report.items() if k != "destinations"}, indent=2))
    return result.returncode


def main():
    if len(sys.argv) > 2 and sys.argv[1] == "--inside":
        # Only reached after unshare; refuse to run the sandbox if isolation is absent.
        return inside(Path(sys.argv[2]), sys.argv[3:])

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("endpoint", help="MCP URL from the configured sandbox")
    parser.add_argument("--local-ide-path", type=Path)
    parser.add_argument("--origin", choices=["BUNDLED", "DISK_CACHE"], default="BUNDLED")
    parser.add_argument("--read-only", action="store_true")
    parser.add_argument("--startup-timeout", type=int, default=600)
    parser.add_argument("--smoke-timeout", type=int, default=300)
    parser.add_argument("--strict-connects", action="store_true", help="Fail on any non-loopback IP connect attempt")
    parser.add_argument("--transport", choices=["sse", "http"], default="sse")
    parser.add_argument("--router-only", action="store_true")
    args = parser.parse_args()
    if args.router_only and args.read_only:
        parser.error("Run read-only discovery separately from router-only smoke.")

    if sys.platform != "linux":
        parser.error("Network namespace isolation requires Linux.")
    for dependency in ("unshare", "ip", "strace"):
        if shutil.which(dependency) is None:
            parser.error(f"Missing required command: {dependency}")
    if min(args.startup_timeout, args.smoke_timeout) <= 0:
        parser.error("Timeouts must be positive.")

    reports = ROOT / "build/reports/mcp-offline"
    reports.mkdir(parents=True, exist_ok=True)
    report_dir = Path(tempfile.mkdtemp(prefix="run-", dir=reports))
    print(f"Network report: {report_dir}", file=sys.stderr, flush=True)
    sandbox_args = [
        args.endpoint, "--transport", args.transport, "--gradle-offline", "--assert-no-plugin-requests", "--origin", args.origin,
        "--startup-timeout", str(args.startup_timeout), "--smoke-timeout", str(args.smoke_timeout),
    ]
    if args.local_ide_path:
        sandbox_args.extend(["--local-ide-path", str(args.local_ide_path.resolve())])
    if args.read_only:
        sandbox_args.append("--read-only")
    if args.router_only:
        sandbox_args.append("--router-only")

    result = subprocess.run(namespace_command(report_dir, sandbox_args), cwd=ROOT)
    if result.returncode:
        return result.returncode
    report = json.loads((report_dir / "network.json").read_text(encoding="utf-8"))
    if args.strict_connects and report["externalIpConnectAttempts"]:
        print("Non-loopback IP connect attempts detected. See network.json and connect.trace.", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        sys.exit(f"Offline MCP smoke failed: {error}")
