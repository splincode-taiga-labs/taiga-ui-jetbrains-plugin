"""Installed binding checks for the two controlled offline MCP fixtures."""

from pathlib import PurePosixPath


def is_button_fixture(source):
    parts = PurePosixPath(source.replace("\\", "/")).parts
    return parts[-2:] in {("taiga-ui-v4", "mcp-smoke.ts"), ("taiga-ui-v5", "mcp-smoke.ts")}


BUTTON_POSITION = {"line": 7, "column": 34}
APPEARANCE_POSITION = {"line": 7, "column": 43}


def check_button_input(binding, version, name):
    if binding.get("installedVersion") != version:
        raise ValueError("Button binding version mismatch")
    if not (binding.get("apiOrigin") == "INSTALLED_DECLARATIONS" and
            binding.get("package") == "@taiga-ui/core" and
            binding.get("kind") == "INPUT" and binding.get("name") == name and
            any(receiver.get("owner") == "TuiButton" and receiver.get("package") == "@taiga-ui/core"
                for receiver in binding.get("receivers", []))):
        raise ValueError(f"Expected an installed TuiButton input named {name}")
