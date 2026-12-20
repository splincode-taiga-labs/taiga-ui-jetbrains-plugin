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
NETWORK_SYSCALL = re.compile(r"^(?:\d+\s+)?(connect|sendto|sendmsg|sendmmsg)\(")
IP_FAMILY = re.compile(r"\bsa_family=AF_INET6?\b")
IP_ADDRESS = re.compile(r'inet_addr\("([^"]+)"\)|inet_pton\(AF_INET6, "([^"]+)"')


def external_attempts(trace, *, require_loopback=False, expected_port=None):
    """Count attempted IP destinations, including unconnected datagram sends."""
    observed = False
    connections = {}
    sends = {}
    for line in trace:
        syscall = NETWORK_SYSCALL.search(line)
        if syscall is None:
            continue
        addresses = list(IP_ADDRESS.finditer(line))
        if len(addresses) != len(IP_FAMILY.findall(line)):
            raise ValueError("Cannot decode an IP destination in the strace report.")
        is_connect = syscall.group(1) == "connect"
        # A connected send has no destination in this syscall. Its peer is
        # observed by connect instead. A sendmmsg can name several peers.
        for match in addresses:
            address = ipaddress.ip_address(match.group(1) or match.group(2))
            if isinstance(address, ipaddress.IPv6Address) and address.ipv4_mapped:
                address = address.ipv4_mapped
            if address.is_loopback:
                if is_connect:
                    port = PORT.search(line)
                    if expected_port is None or (port and int(port.group(1)) == expected_port):
                        observed = True
            else:
                destinations = connections if is_connect else sends
                key = str(address)
                destinations[key] = destinations.get(key, 0) + 1
    if require_loopback and not observed:
        raise ValueError("No matching loopback IP connect observed during MCP smoke. Trace coverage is unverified.")
    return connections, sends


def external_connections(trace, *, require_loopback=False, expected_port=None):
    """Backward-compatible summary of attempted IP connects."""
    return external_attempts(trace, require_loopback=require_loopback, expected_port=expected_port)[0]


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
        "strace", "-f", "-qq", "-v", "-s", "0", "-e", "trace=connect,sendto,sendmsg,sendmmsg",
        "-o", str(trace_path), "--", sys.executable,
        str(ROOT / "scripts/run-mcp-sandbox.py"), *sandbox_args,
    ]
    result = subprocess.run(command, cwd=ROOT)
    with trace_path.open(encoding="utf-8", errors="replace") as trace:
        destinations, send_destinations = external_attempts(
            trace, require_loopback=result.returncode == 0, expected_port=urlsplit(sandbox_args[0]).port or 80,
        )
    report = {
        "isolation": "linux-loopback-only",
        "sandboxExitCode": result.returncode,
        "scope": "sandbox-and-descendants",
        "attribution": "unclassified",
        "transportEvidence": "connect-and-addressed-send-syscalls",
        "externalIpConnectAttempts": sum(destinations.values()),
        "destinations": destinations,
        "externalIpSendAttempts": sum(send_destinations.values()),
        "sendDestinations": send_destinations,
    }
    (report_dir / "network.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({k: v for k, v in report.items() if k not in ("destinations", "sendDestinations")}, indent=2))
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
    parser.add_argument("--strict-ip-attempts", action="store_true", help="Fail on any non-loopback IP connect or addressed send attempt")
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
    if args.strict_ip_attempts and (report["externalIpConnectAttempts"] or report["externalIpSendAttempts"]):
        print("Non-loopback IP attempts detected. See network.json and connect.trace.", file=sys.stderr)
        return 1
    if args.strict_connects and report["externalIpConnectAttempts"]:
        print("Non-loopback IP connect attempts detected. See network.json and connect.trace.", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        sys.exit(f"Offline MCP smoke failed: {error}")
