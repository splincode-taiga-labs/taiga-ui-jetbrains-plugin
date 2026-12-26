#!/usr/bin/env python3
"""Audit read-only Taiga UI MCP tools in one open WebStorm workspace."""

import argparse
import http.client
import json
from pathlib import PurePosixPath

from mcp_button import APPEARANCE_POSITION, BUTTON_POSITION, check_button_input, is_button_fixture
from mcp_client import CHANGE_TOOLS as MUTATIONS, DirectProjectSession, McpToolError, connect, mislabeled_mutations

PREFIX = "taiga_ui_"
COUNTERS = {"documentation", "iconCatalog", "iconPreview", "releases"}

MIGRATION_SETUP_ERRORS = {
    "inspect_migration": {"new_migration_requires_no_saved_plan", "local_nx_cli_missing"},
    "inspect_nx_migration_plan": {"local_nx_cli_missing", "saved_nx_migration_plan_missing", "saved_nx_migration_plan_missing_taiga_step"},
}


def probes(source, stylesheet, directory, line, column, migration_directory=None, nx_migration_plan_directory=None):
    migration_directory = migration_directory or directory
    nx_migration_plan_directory = nx_migration_plan_directory or migration_directory
    return {
        "inspect_project": {"source": source},
        "get_generation_context": {"source": source},
        "search_api": {"source": source, "query": "tuiButton"},
        "read_api": {"source": source, "sectionId": "components/button"},
        "get_examples": {"source": source, "names": ["components/button"]},
        "api_at": {"source": source, "line": line, "column": column},
        "search_tokens": {"source": source, "query": "text-primary"},
        "resolve_token": {"source": source, "name": "--tui-text-primary"},
        "match_color": {"source": stylesheet, "color": "#ffffff"},
        "search_icons": {"source": source, "query": "search"},
        "convert_rem": {"rem": "1.25"},
        "inspect_app": {"source": source},
        "check_release": {"source": source},
        "preview_folder_colors": {"directory": directory},
        "preview_import_fixes": {"source": source},
        "preview_deprecated_tokens": {"source": stylesheet},
        "get_migration_guide": {"source": source},
        "inspect_migration": {"directory": migration_directory},
        "inspect_nx_migration_plan": {"directory": nx_migration_plan_directory},
    }


def read_counters(doctor):
    counts = doctor.get("networkRequests")
    if not isinstance(counts, dict) or set(counts) != COUNTERS:
        raise ValueError("Missing plugin request counters; update the plugin.")
    if any(type(value) is not int or value < 0 for value in counts.values()):
        raise ValueError("Invalid plugin request counters.")
    return counts


def verdict(name, result, version):
    if result.get("status") in {"unavailable", "not_found"}:
        return "UNAVAILABLE", "data_unavailable"
    if name in {"get_generation_context", "search_api", "read_api", "get_examples", "api_at", "get_migration_guide"}:
        if result.get("installedVersion") != version:
            return "FAIL", "installed_version_mismatch"
    if name in {"get_generation_context", "search_api", "read_api", "get_examples"}:
        docs = result.get("documentation") or {}
        if docs.get("available") is not True:
            return "UNAVAILABLE", "documentation_unavailable"
        if str(docs.get("major")) != version.split(".")[0]:
            return "FAIL", "documentation_major_mismatch"

    if name == "get_examples":
        for item in result.get("results", []):
            if item.get("status") != "available":
                continue
            if {"symbol": "TuiButton", "package": "@taiga-ui/core"} in item.get("verifiedExports", []):
                return "PASS", "checked"
            if (item.get("exportVerification") or {}).get("status") == "source_file_required":
                return "UNAVAILABLE", "source_file_required"
        return "FAIL", "button_export_unconfirmed"

    if name == "inspect_app":
        inspected = result.get("inspectedFiles")
        if (not isinstance(result.get("findings"), list) or type(result.get("partial")) is not bool
                or type(inspected) is not int or inspected < 0):
            return "FAIL", "unexpected_result"
        if result["partial"]:
            return "UNAVAILABLE", "partial_app_inspection"
        if not inspected:
            return "UNAVAILABLE", "no_inspected_files"
        return "PASS", "checked"

    checks = {
        "get_generation_context": lambda: bool(result.get("checklist")) and bool(result.get("commonMistakes")),
        "search_api": lambda: bool(result.get("matches")),
        "read_api": lambda: result.get("status") == "available" and isinstance(result.get("documentedInputs"), list),
        "api_at": lambda: (
            result.get("apiOrigin") == "INSTALLED_DECLARATIONS" and bool(result.get("name")) and
            (result.get("installedBindings") is not True or
             (result.get("bindingComparison") or {}).get("status") in {"compared", "documentation_unavailable"})
        ),
        "search_tokens": lambda: bool(result.get("matches")),
        "resolve_token": lambda: bool(result.get("token")),
        "match_color": lambda: isinstance(result.get("matches"), list) and type(result.get("ambiguous")) is bool,
        "search_icons": lambda: result.get("status") == "available" and result.get("networkPolicy") == "OFFLINE_ONLY",
        "convert_rem": lambda: result.get("css") == "20px",
        "check_release": lambda: result.get("freshness") in {"fresh", "stale"} and result.get("networkPolicy") == "OFFLINE_ONLY",
        "preview_folder_colors": lambda: bool(result.get("revision")),
        "preview_import_fixes": lambda: bool(result.get("revision")),
        "preview_deprecated_tokens": lambda: bool(result.get("revision")),
        "get_migration_guide": lambda: result.get("status") == "available" and bool(result.get("markdown")),
        "inspect_migration": lambda: bool(result.get("revision")),
        "inspect_nx_migration_plan": lambda: bool(result.get("revision")),
    }
    return ("PASS", "checked") if checks[name]() else ("FAIL", "unexpected_result")


def audit(session, cases, expected_version, exposure="any", assert_no_plugin_requests=False, project_path=None):
    info = session.initialize()
    tools = session.list_tools()
    exposed = {name[len(PREFIX):] for name in tools if name.startswith(PREFIX)}
    expected = set(cases) | (set() if exposure == "read-only" else MUTATIONS)
    report = {
        "status": "incomplete",
        "serverInfo": info.get("serverInfo"),
        "expectedExposure": exposure,
        "requireZeroNetworkRequests": assert_no_plugin_requests,
        "exposed": sorted(exposed),
        "missing": sorted(expected - exposed),
        "unexpected": sorted(exposed - expected),
        "tools": {},
    }
    if exposure != "any" and (report["missing"] or report["unexpected"]):
        report["status"] = "failed"
        report["reason"] = "descriptor_set_mismatch"
        return report
    if exposure != "any" and any(
        not isinstance(tools[PREFIX + name].get("inputSchema"), dict) for name in expected
    ):
        report["status"] = "failed"
        report["reason"] = "descriptor_schema_missing"
        return report

    if any(mislabeled_mutations(tools)):
        report["status"] = "failed"
        report["reason"] = "mutation_marked_read_only"
        return report

    session = DirectProjectSession(session, tools, project_path)
    source = cases["inspect_project"]["source"]
    if "inspect_project" not in exposed:
        report["reason"] = "inspect_project_missing"
        return report

    try:
        doctor = session.call(PREFIX + "inspect_project", {"source": source})
        if doctor.get("networkPolicy") != "OFFLINE_ONLY":
            report["status"] = "failed"
            report["reason"] = "offline_only_required"
            return report
        version = doctor.get("version")
        if version != expected_version:
            report["status"] = "failed"
            report["reason"] = "installed_version_mismatch"
            return report
        before = read_counters(doctor)
    except McpToolError as error:
        report["status"] = "failed"
        report["reason"] = (error.reason if error.reason == "target_project_unresolved"
                            else "doctor_or_counters_unavailable")
        return report
    except (ValueError, KeyError, TypeError):
        report["status"] = "failed"
        report["reason"] = "doctor_or_counters_unavailable"
        return report

    report["installedVersion"] = version
    report["networkRequestsBefore"] = before
    if assert_no_plugin_requests and any(before.values()):
        report["status"] = "failed"
        report["reason"] = "nonzero_startup_network_requests"
        return report
    report["tools"]["inspect_project"] = {"status": "PASS", "reason": "offline_policy_and_counters_checked"}
    for name, args in cases.items():
        if name == "inspect_project":
            continue
        if name not in exposed:
            status, reason = "UNAVAILABLE", "not_exposed"
        else:
            try:
                result = session.call(PREFIX + name, args)
                status, reason = verdict(name, result, version)
                if name == "api_at" and status == "PASS" and is_button_fixture(args["source"]):
                    position = {"line": args["line"], "column": args["column"]}
                    if position in (BUTTON_POSITION, APPEARANCE_POSITION):
                        try:
                            check_button_input(result, version, "size" if position == BUTTON_POSITION else "appearance")
                        except ValueError:
                            status, reason = "FAIL", "button_receiver_mismatch"
            except McpToolError as error:
                if error.reason in MIGRATION_SETUP_ERRORS.get(name, set()):
                    status, reason = "UNAVAILABLE", error.reason
                else:
                    status, reason = "FAIL", (error.reason if error.reason == "target_project_unresolved"
                                              else "tool_error_or_invalid_response")
            except (ValueError, KeyError, TypeError, AttributeError):
                status, reason = "FAIL", "tool_error_or_invalid_response"
        report["tools"][name] = {"status": status, "reason": reason}
    for name in sorted(MUTATIONS):
        report["tools"][name] = {"status": "NOT_RUN", "reason": "mutation_excluded" if name in exposed else "not_exposed"}

    try:
        final = session.call(PREFIX + "inspect_project", {"source": source})
        after = read_counters(final)
        report["networkRequestsAfter"] = after
        report["networkRequestsUnchanged"] = before == after
        report["networkRequestsZeroSinceStartup"] = not any(before.values()) and not any(after.values())
        if final.get("networkPolicy") != "OFFLINE_ONLY" or final.get("version") != version or before != after:
            report["status"] = "failed"
            report["reason"] = "policy_version_or_counters_changed"
            return report
    except McpToolError as error:
        report["status"] = "failed"
        report["reason"] = ("final_target_project_unresolved" if error.reason == "target_project_unresolved"
                            else "final_doctor_or_counters_unavailable")
        return report
    except (ValueError, KeyError, TypeError):
        report["status"] = "failed"
        report["reason"] = "final_doctor_or_counters_unavailable"
        return report

    read_statuses = {report["tools"][name]["status"] for name in cases}
    report["status"] = "failed" if "FAIL" in read_statuses else (
        "passed" if read_statuses == {"PASS"} else "incomplete"
    )
    return report


def relative_path(value):
    path = PurePosixPath(value)
    if not value or path.is_absolute() or ".." in path.parts or "\\" in value or ":" in value:
        raise argparse.ArgumentTypeError("Use a project-relative POSIX path.")
    return value


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("endpoint", help="Local MCP URL from WebStorm")
    parser.add_argument("--transport", choices=["sse", "http"], default="sse")
    parser.add_argument("--project-path", help="Opened IDE project path for direct calls when advertised")
    parser.add_argument("--source", required=True, type=relative_path, help="TypeScript source with a Taiga binding")
    parser.add_argument("--stylesheet", required=True, type=relative_path)
    parser.add_argument("--directory", required=True, type=relative_path, help="App directory for folder preview")
    parser.add_argument("--migration-directory", type=relative_path,
                        help="New migration workspace root; also the saved-plan fallback (defaults to --directory)")
    parser.add_argument("--nx-migration-plan-directory", type=relative_path,
                        help="Separate Nx workspace root with a saved Taiga v4 to v5 plan (defaults to --migration-directory or --directory)")
    parser.add_argument("--line", required=True, type=int)
    parser.add_argument("--column", required=True, type=int)
    parser.add_argument("--expected-version", required=True)
    parser.add_argument("--exposure", choices=["any", "full", "read-only"], default="any",
                        help="Require the exact full or read-only descriptor set, or allow partial discovery")
    parser.add_argument("--assert-no-plugin-requests", action="store_true",
                        help="Require zero instrumented plugin HTTP dispatches since IDE startup")
    args = parser.parse_args()
    if args.line < 1 or args.column < 1:
        parser.error("Use 1-based line and UTF-16 column.")
    try:
        with connect(args.endpoint, transport=args.transport) as session:
            cases = probes(args.source, args.stylesheet, args.directory, args.line, args.column,
                           args.migration_directory, args.nx_migration_plan_directory)
            result = audit(session, cases, args.expected_version, args.exposure, args.assert_no_plugin_requests,
                           args.project_path)
        result["transport"] = args.transport
        print(json.dumps(result, indent=2))
        return {"passed": 0, "failed": 1, "incomplete": 2}[result["status"]]
    except (OSError, ValueError, KeyError, TypeError, http.client.HTTPException):
        parser.exit(1, "MCP audit failed: connection or protocol error. Check the local IDE settings.\n")


if __name__ == "__main__":
    raise SystemExit(main())
