#!/usr/bin/env python3
"""Export Taiga UI descriptors from a local WebStorm MCP server."""

import argparse
import http.client
import json
from pathlib import Path

from mcp_client import connect


def export_descriptors(endpoint, transport="sse"):
    with connect(endpoint, transport=transport) as session:
        session.initialize()
        tools = session.list_tools()
        descriptors = [
            {field: tool[field] for field in ("name", "inputSchema", "description", "annotations") if field in tool}
            for name, tool in sorted(tools.items())
            if name.startswith("taiga_ui_")
        ]
        if not descriptors:
            raise ValueError("No Taiga UI tools were listed. Check MCP exposure in WebStorm.")
        return {"tools": descriptors}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("endpoint", help="Local MCP URL copied from WebStorm")
    parser.add_argument("--output", type=Path, required=True, help="Destination JSON file")
    parser.add_argument("--transport", choices=["sse", "http"], default="sse")
    args = parser.parse_args()

    try:
        descriptors = export_descriptors(args.endpoint, args.transport)
        args.output.write_text(json.dumps(descriptors, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    except (OSError, ValueError, KeyError, http.client.HTTPException) as error:
        parser.exit(1, f"MCP export failed: {error}\n")


if __name__ == "__main__":
    main()
