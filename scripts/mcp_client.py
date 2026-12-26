#!/usr/bin/env python3
"""Small synchronous MCP client for local JetBrains SSE and Streamable HTTP servers."""

import http.client
import json
from contextlib import closing, contextmanager
from urllib.parse import urljoin, urlsplit


CHANGE_TOOLS = {
    "apply_folder_colors",
    "apply_deprecated_tokens",
    "apply_import_fixes",
    "run_migration",
    "run_nx_migration_plan",
}


def mislabeled_mutations(tools):
    for name in sorted(CHANGE_TOOLS):
        annotations = tools.get("taiga_ui_" + name, {}).get("annotations")
        if isinstance(annotations, dict) and annotations.get("readOnlyHint") is True:
            yield name


def sse_events(response):
    event = "message"
    data = []
    for raw_line in response:
        line = raw_line.decode("utf-8").rstrip("\r\n")
        if not line:
            if data:
                yield event, "\n".join(data)
            event = "message"
            data.clear()
        elif line.startswith("event:"):
            event = line.removeprefix("event:").removeprefix(" ")
        elif line.startswith("data:"):
            data.append(line.removeprefix("data:").removeprefix(" "))


def request_path(address):
    path = address.path or "/"
    return f"{path}?{address.query}" if address.query else path


def check_admission(status):
    # Only the managed client can establish an explicit policy denial.
    if status == 401:
        raise ValueError("MCP authentication required (HTTP 401). Check the approved client profile.")
    if status == 403:
        raise ValueError("MCP access refused (HTTP 403). Confirm authorization with the administrator.")
    if status == 407:
        raise ValueError("Proxy authentication required (HTTP 407). Check the approved connection.")


class McpToolError(ValueError):
    """Expose a stable diagnostic without copying server messages into reports."""

    def __init__(self, name, result):
        messages = [
            item["text"].lower() for item in (result.get("content") or [])
            if isinstance(item, dict) and item.get("type") == "text" and isinstance(item.get("text"), str)
        ]
        self.reason = "tool_error"
        if any("unable to determine the target project" in message for message in messages):
            self.reason = "target_project_unresolved"
        elif name in {"taiga_ui_inspect_migration", "taiga_ui_inspect_nx_migration_plan"} and any(
            "install the workspace dependencies first. the local nx cli is required." in message for message in messages
        ):
            self.reason = "local_nx_cli_missing"
        elif name == "taiga_ui_inspect_migration" and any(
            "this workspace already has a migrations.json file." in message for message in messages
        ):
            self.reason = "new_migration_requires_no_saved_plan"
        elif name == "taiga_ui_inspect_nx_migration_plan" and any(
            "no existing migrations.json was found in this nx workspace." in message for message in messages
        ):
            self.reason = "saved_nx_migration_plan_missing"
        elif name == "taiga_ui_inspect_nx_migration_plan" and any(
            "migrations.json does not contain the taiga ui v4 to v5 migration." in message for message in messages
        ):
            self.reason = "saved_nx_migration_plan_missing_taiga_step"
        message = f"{name} returned a tool error."
        if self.reason == "target_project_unresolved":
            message += " Unable to determine the target project; check --project-path and the advertised schema."
        super().__init__(message)


def project_arguments(tools, name, arguments, project_path):
    """Pass an explicit IDE project only to tools that advertise a string projectPath."""
    if project_path is not None:
        schema = tools.get(name, {}).get("inputSchema")
        properties = schema.get("properties") if isinstance(schema, dict) else None
        project = properties.get("projectPath") if isinstance(properties, dict) else None
        kind = project.get("type") if isinstance(project, dict) else None
        if kind == "string" or (isinstance(kind, list) and "string" in kind):
            return {**arguments, "projectPath": project_path}
    return arguments


class DirectProjectSession:
    def __init__(self, session, tools, project_path):
        self.session = session
        self.tools = tools
        self.project_path = project_path

    def call(self, name, arguments):
        return self.session.call(name, project_arguments(self.tools, name, arguments, self.project_path))


def response_result(message, request_id, method):
    # IDs generated here are numeric. Python booleans compare equal to 0/1,
    # but JSON-RPC booleans are not numeric request IDs.
    if (not isinstance(message, dict) or message.get("jsonrpc") != "2.0"
            or isinstance(message.get("id"), bool) or message.get("id") != request_id
            or "method" in message or "error" in message
            or not isinstance(message.get("result"), dict)):
        raise ValueError(f"{method} returned an invalid JSON-RPC response or error.")
    return message["result"]


class McpSession:
    def __init__(self, events, post_address, timeout=60):
        self.events = events
        self.post_address = post_address
        self.request_id = 0
        self.timeout = timeout

    def send(self, method, params=None, notification=False):
        request = {"jsonrpc": "2.0", "method": method}
        if params is not None:
            request["params"] = params
        if not notification:
            self.request_id += 1
            request["id"] = self.request_id

        with closing(http.client.HTTPConnection(self.post_address.hostname, self.post_address.port, timeout=self.timeout)) as conn:
            conn.request("POST", request_path(self.post_address), json.dumps(request), {"Content-Type": "application/json"})
            with conn.getresponse() as response:
                check_admission(response.status)
                if not 200 <= response.status < 300:
                    raise ValueError(f"{method} returned HTTP {response.status}.")

        if notification:
            return None
        for event, data in self.events:
            if event == "message" and data:
                message = json.loads(data)
                if isinstance(message, dict) and message.get("id") == self.request_id and "method" not in message:
                    return response_result(message, self.request_id, method)
        raise ValueError(f"The MCP stream closed before the {method} response.")

    def initialize(self):
        result = self.send(
            "initialize",
            {
                "protocolVersion": "2025-03-26",
                "capabilities": {},
                "clientInfo": {"name": "taiga-mcp-check", "version": "1.0"},
            },
        )
        self.send("notifications/initialized", notification=True)
        return result

    def list_tools(self):
        tools = {}
        cursors = set()
        params = {}
        while True:
            page = self.send("tools/list", params)
            for tool in page["tools"]:
                name = tool["name"]
                if name in tools:
                    raise ValueError(f"Received duplicate descriptor {name!r}.")
                tools[name] = tool

            cursor = page.get("nextCursor")
            if cursor is None:
                return tools
            if cursor in cursors:
                raise ValueError("WebStorm returned a repeated tools/list cursor.")
            cursors.add(cursor)
            params = {"cursor": cursor}

    def call(self, name, arguments):
        result = self.send("tools/call", {"name": name, "arguments": arguments})
        if result.get("isError"):
            raise McpToolError(name, result)
        structured = result.get("structuredContent")
        if not isinstance(structured, dict):
            # Older transports may serialize the structured result as a text content item.
            items = result.get("content", [])
            if len(items) != 1 or items[0].get("type") != "text":
                raise ValueError(f"{name} did not return a structured object.")
            structured = json.loads(items[0]["text"])
        if not isinstance(structured, dict):
            raise ValueError(f"{name} did not return a structured object.")
        return structured


class StreamableHttpSession(McpSession):
    """Synchronous request/response subset of the 2025 MCP HTTP transport."""

    def __init__(self, address, timeout=60):
        super().__init__(None, address, timeout)
        self.session_id = None
        self.protocol_version = None

    def headers(self):
        headers = {"Accept": "application/json, text/event-stream", "Content-Type": "application/json"}
        if self.session_id is not None:
            headers["Mcp-Session-Id"] = self.session_id
        if self.protocol_version is not None:
            headers["MCP-Protocol-Version"] = self.protocol_version
        return headers

    def send(self, method, params=None, notification=False):
        request = {"jsonrpc": "2.0", "method": method}
        if params is not None:
            request["params"] = params
        if not notification:
            self.request_id += 1
            request["id"] = self.request_id

        address = self.post_address
        with closing(http.client.HTTPConnection(address.hostname, address.port, timeout=self.timeout)) as conn:
            conn.request("POST", request_path(address), json.dumps(request), self.headers())
            with conn.getresponse() as response:
                check_admission(response.status)
                if notification and response.status == 202:
                    return None
                if response.status != 200 or notification:
                    raise ValueError(f"{method} returned unexpected HTTP {response.status}.")
                if method == "initialize":
                    self.session_id = response.getheader("Mcp-Session-Id")

                content_type = response.headers.get_content_type()
                if content_type == "application/json":
                    message = json.load(response)
                elif content_type == "text/event-stream":
                    message = self.read_response(sse_events(response))
                else:
                    raise ValueError(f"{method} returned an unsupported content type.")

                result = response_result(message, self.request_id, method)
                if method == "initialize":
                    version = result.get("protocolVersion")
                    if version not in {"2025-03-26", "2025-06-18", "2025-11-25"}:
                        raise ValueError(f"Unsupported negotiated MCP protocol version: {version!r}.")
                    self.protocol_version = version
                return result

    def read_response(self, events):
        for event, data in events:
            if event == "message" and data:
                message = json.loads(data)
                if isinstance(message, dict) and message.get("id") == self.request_id and "method" not in message:
                    return message
        raise ValueError("The HTTP event stream closed before the JSON-RPC response.")

    def close(self):
        if self.session_id is None:
            return
        address = self.post_address
        with closing(http.client.HTTPConnection(address.hostname, address.port, timeout=self.timeout)) as conn:
            conn.request("DELETE", request_path(address), headers=self.headers())
            with conn.getresponse() as response:
                if response.status not in {200, 202, 204, 404, 405}:
                    raise ValueError(f"Session termination returned HTTP {response.status}.")


@contextmanager
def connect(endpoint, timeout=60, transport="sse"):
    address = urlsplit(endpoint)
    if (
        address.scheme != "http"
        or address.hostname not in {"localhost", "127.0.0.1", "::1"}
        or address.username is not None
        or address.fragment
    ):
        raise ValueError("Use the local MCP URL from WebStorm's MCP settings.")

    if transport == "http":
        session = StreamableHttpSession(address, timeout)
        try:
            yield session
        except BaseException:
            # Preserve the original protocol or transport error if cleanup also fails.
            try:
                session.close()
            except (OSError, ValueError, http.client.HTTPException):
                pass
            raise
        else:
            session.close()
        return
    if transport != "sse":
        raise ValueError("Unsupported MCP transport.")

    with closing(http.client.HTTPConnection(address.hostname, address.port, timeout=timeout)) as connection:
        connection.request("GET", request_path(address), headers={"Accept": "text/event-stream"})
        with connection.getresponse() as response:
            check_admission(response.status)
            if response.status != 200 or response.headers.get_content_type() != "text/event-stream":
                raise ValueError(f"Expected an MCP event stream from WebStorm (HTTP {response.status}).")
            events = sse_events(response)
            target = next((data for event, data in events if event == "endpoint"), None)
            if not target:
                raise ValueError("WebStorm did not provide an MCP message endpoint.")
            post_address = urlsplit(urljoin(endpoint, target))
            if (post_address.scheme, post_address.netloc) != (address.scheme, address.netloc):
                raise ValueError("The MCP message endpoint must use the same origin as the event stream.")
            yield McpSession(events, post_address, timeout)
