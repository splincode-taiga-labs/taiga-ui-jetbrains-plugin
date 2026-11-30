#!/usr/bin/env python3
"""Small synchronous MCP client for a local JetBrains SSE server."""

import http.client
import json
from contextlib import closing, contextmanager
from urllib.parse import urljoin, urlsplit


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
                if not 200 <= response.status < 300:
                    raise ValueError(f"{method} returned HTTP {response.status}.")

        if notification:
            return None
        for event, data in self.events:
            if event == "message" and data:
                message = json.loads(data)
                if message.get("id") == self.request_id:
                    if "result" not in message:
                        raise ValueError(f"{method} returned a JSON-RPC error.")
                    return message["result"]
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
            raise ValueError(f"{name} returned a tool error.")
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


@contextmanager
def connect(endpoint, timeout=60):
    address = urlsplit(endpoint)
    if (
        address.scheme != "http"
        or address.hostname not in {"localhost", "127.0.0.1", "::1"}
        or address.username is not None
        or address.fragment
    ):
        raise ValueError("Use the local SSE URL from WebStorm's MCP settings.")

    with closing(http.client.HTTPConnection(address.hostname, address.port, timeout=timeout)) as connection:
        connection.request("GET", request_path(address), headers={"Accept": "text/event-stream"})
        with connection.getresponse() as response:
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
