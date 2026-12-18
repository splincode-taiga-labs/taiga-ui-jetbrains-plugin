#!/usr/bin/env python3
"""Run read-only smoke checks against a running JetBrains MCP server."""

import argparse
import http.client
import json

from mcp_client import CHANGE_TOOLS, DirectProjectSession, connect, mislabeled_mutations
from mcp_router import RouterSmokeSession, check_router_discovery

READ_TOOLS = {
    "inspect_project",
    "inspect_app",
    "search_api",
    "read_api",
    "api_at",
    "get_generation_context",
    "get_examples",
    "get_migration_guide",
    "search_tokens",
    "resolve_token",
    "match_color",
    "preview_folder_colors",
    "preview_deprecated_tokens",
    "preview_import_fixes",
    "search_icons",
    "convert_rem",
    "check_release",
    "inspect_migration",
    "inspect_nx_migration_plan",
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def check_discovery(tools, read_only):
    expected = {"taiga_ui_" + name for name in READ_TOOLS | (set() if read_only else CHANGE_TOOLS)}
    actual = {name for name in tools if name.startswith("taiga_ui_")}
    require(expected == actual, f"Discovery mismatch: missing {sorted(expected - actual)}, extra {sorted(actual - expected)}")
    for name in mislabeled_mutations(tools):
        raise ValueError(f"{name}: mutation marked read-only")
    for name in expected:
        require(isinstance(tools[name].get("inputSchema"), dict), f"{name}: missing input schema")


class PinnedSession:
    """Check the approved connection on every inspection without exporting identifiers."""

    def __init__(self, session, expected):
        self.session = session
        self.expected = expected
        self.identity = None

    def call(self, name, arguments):
        result = self.session.call(name, arguments)
        if name == "taiga_ui_inspect_project":
            require(result.get("webStormConnection") == self.expected, "Unexpected WebStorm connection")
            current = result.get("webStormSession")
            require(isinstance(current, str) and current.strip(), "Missing IDE session")
            require(self.identity is None or self.identity == current, "IDE session changed during smoke")
            self.identity = current
        return result


def check_docs(result, major, origin):
    docs = result["documentation"]
    require(str(docs["major"]) == str(major), f"Wrong documentation major for v{major}")
    require(docs["origin"] == origin, f"Expected {origin} documentation for v{major}")


def check_export(entry, symbol):
    require(entry["status"] == "available", f"{symbol}: example unavailable")
    require(
        {"symbol": symbol, "package": "@taiga-ui/core"} in entry["verifiedExports"],
        f"{symbol}: export not verified against installed packages. "
        f"{(entry.get('exportVerification') or {}).get('reason', 'Check the source file and installed declarations.')}",
    )


NETWORK_REQUEST_KEYS = {"documentation", "iconCatalog", "iconPreview", "releases"}


def check_network_requests(session, source):
    doctor = session.call("taiga_ui_inspect_project", {"source": source})
    requests = doctor.get("networkRequests")
    require(isinstance(requests, dict) and set(requests) == NETWORK_REQUEST_KEYS, "Missing plugin request counters")
    require(all(type(value) is int and value >= 0 for value in requests.values()), "Invalid plugin request counters")
    require(not any(requests.values()), f"Plugin HTTP dispatch attempts detected: {requests}")
    return requests


BUTTON_POSITION = {"line": 7, "column": 34}
APPEARANCE_POSITION = {"line": 7, "column": 43}


def check_button_input(binding, version, name):
    require(binding.get("installedVersion") == version, "Button binding version mismatch")
    require(binding.get("apiOrigin") == "INSTALLED_DECLARATIONS" and
            binding.get("package") == "@taiga-ui/core" and
            binding.get("kind") == "INPUT" and binding.get("name") == name and
            any(receiver.get("owner") == "TuiButton" and receiver.get("package") == "@taiga-ui/core"
                for receiver in binding.get("receivers", [])),
            f"Expected an installed TuiButton input named {name}")


def check_app(session, source, major, origin):
    def call(name, **arguments):
        return session.call("taiga_ui_" + name, {"source": source, **arguments})

    doctor = call("inspect_project")
    require(doctor["networkPolicy"] == "OFFLINE_ONLY", "Set Taiga UI network access to Offline only")
    version = doctor["version"]
    require(version.split(".")[0] == str(major), f"Expected installed Taiga UI v{major}")

    context = call("get_generation_context")
    require(context["installedVersion"] == version, "Generation context version mismatch")
    check_docs(context, major, origin)
    search = call("search_api", query="tuiButton")
    require(search["installedVersion"] == version and search["matches"], "API search failed")
    check_docs(search, major, origin)
    examples = call("get_examples", names=["components/button", "components/button-x"])
    require(examples["installedVersion"] == version, "Example version mismatch")
    check_docs(examples, major, origin)
    button, button_x = examples["results"]
    check_export(button, "TuiButton")
    if source in {"taiga-ui-v4/mcp-smoke.ts", "taiga-ui-v5/mcp-smoke.ts"}:
        check_button_input(call("api_at", **BUTTON_POSITION), version, "size")
        check_button_input(call("api_at", **APPEARANCE_POSITION), version, "appearance")
    if major == 5:
        check_export(button_x, "TuiButtonX")
    else:
        require(button_x["status"] == "not_found", "v5-only button example leaked into v4")

    icons = call("search_icons", query="search")
    require(icons["networkPolicy"] == "OFFLINE_ONLY", "Icon lookup policy mismatch")
    require(icons["status"] == "available", "Installed icon catalog unavailable")

    release = call("check_release")
    require(release["networkPolicy"] == "OFFLINE_ONLY", "Release lookup policy mismatch")
    require(release["freshness"] in {"fresh", "stale", "unavailable"}, "Missing release freshness")
    if major == 4:
        guide = call("get_migration_guide")
        require(guide["installedVersion"] == version and guide["status"] == "available", "Migration guide unavailable")
        check_docs(guide, 5, origin)
    return version


def smoke(session, v4_source, v5_source, origin, read_only=False, assert_no_plugin_requests=False,
          router_only=False, project_path=None, strict_review=False, expected_connection=None):
    if router_only and read_only:
        raise ValueError("Router-only smoke cannot verify mutation visibility; run read-only discovery separately.")
    if strict_review:
        require(read_only, "Strict review requires read-only exposure")
    info = session.initialize()
    tools = session.list_tools()
    if strict_review:
        require(all(name.startswith("taiga_ui_") for name in tools), "Unapproved generic tools exposed")
    if router_only:
        session = RouterSmokeSession(session, check_router_discovery(tools), project_path)
    else:
        check_discovery(tools, read_only)
        session = DirectProjectSession(session, tools, project_path)
    routed = session
    if expected_connection is not None:
        require(expected_connection.strip(), "Empty connection name")
        session = PinnedSession(session, expected_connection)
        session.call("taiga_ui_inspect_project", {"source": v4_source})
    require(session.call("taiga_ui_convert_rem", {"rem": "1.25"})["css"] == "20px", "rem conversion failed")
    if assert_no_plugin_requests:
        check_network_requests(session, v4_source)
    versions = {}
    for _ in range(2):
        versions["v4"] = check_app(session, v4_source, 4, origin)
        versions["v5"] = check_app(session, v5_source, 5, origin)
    result = {"status": "passed", "serverInfo": info.get("serverInfo"), "versions": versions, "origin": origin,
              "readOnly": read_only, "passes": 2}
    if assert_no_plugin_requests:
        result["networkRequests"] = check_network_requests(session, v5_source)
    result["exposure"] = "router-only" if router_only else "direct"
    if router_only:
        result["routedTools"] = sorted(routed.called)
    if expected_connection is not None:
        result["connectionVerified"] = True
    if strict_review:
        result["exposure"] = "taiga-only-read-only"
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("endpoint", help="Local MCP URL copied from WebStorm")
    parser.add_argument("--v4-source", required=True, help="Project-relative TypeScript file in the v4 app")
    parser.add_argument("--v5-source", required=True, help="Project-relative TypeScript file in the v5 app")
    parser.add_argument("--origin", choices=["BUNDLED", "DISK_CACHE"], default="BUNDLED")
    parser.add_argument("--read-only", action="store_true", help="Expect project-changing tools to be hidden")
    parser.add_argument("--assert-no-plugin-requests", action="store_true", help="Require zero plugin HTTP dispatches since IDE startup")
    parser.add_argument("--transport", choices=["sse", "http"], default="sse")
    parser.add_argument("--router-only", action="store_true", help="Require hidden direct Taiga tools and use execute_tool")
    parser.add_argument("--project-path", help="Opened IDE project path for direct or router calls when advertised")
    parser.add_argument("--strict-review", action="store_true", help="Reject generic tools on a dedicated review connection")
    parser.add_argument("--expected-connection", help="Approved WebStorm connection name for this run")
    args = parser.parse_args()
    try:
        with connect(args.endpoint, transport=args.transport) as session:
            result = smoke(session, args.v4_source, args.v5_source, args.origin, args.read_only,
                           args.assert_no_plugin_requests, args.router_only, args.project_path,
                           args.strict_review, args.expected_connection)
        result["transport"] = args.transport
        print(json.dumps(result, indent=2))
    except (OSError, ValueError, KeyError, TypeError, http.client.HTTPException) as error:
        parser.exit(1, f"MCP smoke failed: {error}\n")


if __name__ == "__main__":
    main()
