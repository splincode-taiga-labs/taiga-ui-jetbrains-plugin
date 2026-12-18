"""Read-only checks for the installed Nx sandbox workspaces."""

import re

from mcp_client import McpToolError

NEW = "taiga_ui_inspect_migration"
SAVED = "taiga_ui_inspect_nx_migration_plan"


def check_nx(session, router_only):
    fresh = session.call(NEW, {"directory": "nx/fresh"})
    saved = session.call(SAVED, {"directory": "nx/saved"})
    for result in (fresh, saved):
        if not re.fullmatch("[0-9a-f]{64}", result.get("revision", "")):
            raise ValueError("Missing or invalid Nx migration revision")
    if (fresh.get("cli") != "nx" or
            fresh.get("updateArguments") != ["migrate", "@taiga-ui/cdk@5", "--interactive=false"] or
            fresh.get("runGeneratedPlanArguments") != ["migrate", "--run-migrations=migrations.json"]):
        raise ValueError("Unexpected Nx migration preview")
    if saved.get("steps") != [{"package": "@taiga-ui/cdk", "name": "updateToV5", "version": "5.0.0"}]:
        raise ValueError("Unexpected saved Nx plan")

    report = {"fresh": "PASS", "saved": "PASS"}
    # execute_tool errors identify the router, so only direct calls can verify tool-specific reasons.
    if router_only:
        return {**report, "negativeControls": "NOT_RUN"}
    for tool, directory, reason in (
        (NEW, "nx/missing", "local_nx_cli_missing"),
        (SAVED, "nx/fresh", "saved_nx_migration_plan_missing"),
        (NEW, "nx/saved", "new_migration_requires_no_saved_plan"),
    ):
        try:
            session.call(tool, {"directory": directory})
        except McpToolError as error:
            if error.reason != reason:
                raise
            report[reason] = "UNAVAILABLE"
        else:
            raise ValueError(f"{tool} unexpectedly succeeded in {directory}")
    return report
