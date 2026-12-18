"""Read-only smoke adapter for the JetBrains execute_tool router."""

import json
import shlex

ROUTER = "execute_tool"
SMOKE_TOOLS = {
    "taiga_ui_convert_rem": {"rem"},
    "taiga_ui_inspect_project": {"source"},
    "taiga_ui_get_generation_context": {"source"},
    "taiga_ui_search_api": {"source", "query"},
    "taiga_ui_api_at": {"source", "line", "column"},
    "taiga_ui_get_examples": {"source", "names"},
    "taiga_ui_search_icons": {"source", "query"},
    "taiga_ui_check_release": {"source"},
    "taiga_ui_inspect_migration": {"directory"},
    "taiga_ui_inspect_nx_migration_plan": {"directory"},
    "taiga_ui_get_migration_guide": {"source"},
}


def check_router_discovery(tools):
    direct = sorted(name for name in tools if name.startswith("taiga_ui_"))
    if direct:
        raise ValueError(f"Expected router-only exposure, but direct Taiga tools remain: {direct}")
    schema = tools.get(ROUTER, {}).get("inputSchema", {})
    command = schema.get("properties", {}).get("command", {})
    if command.get("type") != "string" or "command" not in schema.get("required", []):
        raise ValueError("JetBrains execute_tool with a required string command was not discovered.")
    return schema.get("properties", {})


def router_command(name, arguments):
    if name not in SMOKE_TOOLS or set(arguments) != SMOKE_TOOLS[name]:
        raise ValueError("Router smoke permits only known read-only Taiga calls with explicit arguments.")
    tokens = [name]
    for key, value in arguments.items():
        if key in {"line", "column"}:
            if type(value) is not int or value < 1:
                raise ValueError("Expected a positive source position")
            serialized = str(value)
        elif isinstance(value, str):
            serialized = value
        elif isinstance(value, list) and all(isinstance(item, str) for item in value):
            serialized = json.dumps(value, ensure_ascii=False, separators=(",", ":"))
        else:
            raise ValueError(f"Unsupported router smoke argument: {key}")
        # Keep the command within the documented quoted-value subset, not shell syntax.
        if not serialized or serialized.startswith("-") or "'" in serialized or any(ord(ch) < 32 for ch in serialized):
            raise ValueError(f"Unsupported router smoke value: {key}")
        tokens.extend([f"--{key}", shlex.quote(serialized)])
    return " ".join(tokens)


class RouterSmokeSession:
    def __init__(self, session, properties, project_path=None):
        self.session = session
        self.project_path = project_path
        if project_path is not None and properties.get("projectPath", {}).get("type") != "string":
            raise ValueError("Router does not advertise a string projectPath argument.")
        self.called = set()

    def call(self, name, arguments):
        payload = {"command": router_command(name, arguments)}
        if self.project_path is not None:
            payload["projectPath"] = self.project_path
        result = self.session.call(ROUTER, payload)
        self.called.add(name)
        return result
