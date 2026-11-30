#!/usr/bin/env python3
"""Export Taiga UI descriptors from a local WebStorm MCP server."""

import argparse
import http.client
import json
from contextlib import closing
from pathlib import Path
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


def list_descriptors(events, post_address):
    def send(method, params=None, request_id=None):
        request = {"jsonrpc": "2.0", "method": method}
        if params is not None:
            request["params"] = params
        if request_id is not None:
            request["id"] = request_id

        with closing(http.client.HTTPConnection(post_address.hostname, post_address.port, timeout=15)) as connection:
            connection.request(
                "POST", request_path(post_address), json.dumps(request), {"Content-Type": "application/json"}
            )
            with connection.getresponse() as response:
                if not 200 <= response.status < 300:
                    raise ValueError(f"{method} returned HTTP {response.status}.")

        if request_id is None:
            return None
        for event, data in events:
            if event == "message" and data:
                message = json.loads(data)
                if message.get("id") == request_id:
                    if "result" not in message:
                        raise ValueError(f"{method} returned a JSON-RPC error.")
                    return message["result"]
        raise ValueError(f"The MCP stream closed before the {method} response.")

    send(
        "initialize",
        {
            "protocolVersion": "2025-03-26",
            "capabilities": {},
            "clientInfo": {"name": "taiga-mcp-descriptor-export", "version": "1.0"},
        },
        request_id=1,
    )
    send("notifications/initialized")

    tools = {}
    cursors = set()
    params = {}
    while True:
        page = send("tools/list", params, request_id=2 + len(cursors))
        for tool in page["tools"]:
            name = tool["name"]
            if not name.startswith("taiga_ui_"):
                continue
            if name in tools:
                raise ValueError(f"Received duplicate descriptor {name!r}.")
            tools[name] = {"name": name, "inputSchema": tool["inputSchema"]}
            for field in ("description", "annotations"):
                if field in tool:
                    tools[name][field] = tool[field]

        cursor = page.get("nextCursor")
        if cursor is None:
            break
        if cursor in cursors:
            raise ValueError("WebStorm returned a repeated tools/list cursor.")
        cursors.add(cursor)
        params = {"cursor": cursor}

    if not tools:
        raise ValueError("No Taiga UI tools were listed. Check MCP exposure in WebStorm.")
    return {"tools": [tools[name] for name in sorted(tools)]}


def export_descriptors(endpoint):
    address = urlsplit(endpoint)
    if (
        address.scheme != "http"
        or address.hostname not in {"localhost", "127.0.0.1", "::1"}
        or address.username is not None
        or address.fragment
    ):
        raise ValueError("Use the local SSE URL from WebStorm's MCP settings.")

    with closing(http.client.HTTPConnection(address.hostname, address.port, timeout=15)) as connection:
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
            return list_descriptors(events, post_address)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("endpoint", help="Local SSE URL copied from WebStorm")
    parser.add_argument("--output", type=Path, required=True, help="Destination JSON file")
    args = parser.parse_args()

    try:
        descriptors = export_descriptors(args.endpoint)
        args.output.write_text(json.dumps(descriptors, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    except (OSError, ValueError, KeyError, http.client.HTTPException) as error:
        parser.exit(1, f"MCP export failed: {error}\n")


if __name__ == "__main__":
    main()
