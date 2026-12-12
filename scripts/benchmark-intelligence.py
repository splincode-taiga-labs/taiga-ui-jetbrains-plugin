#!/usr/bin/env python3
"""Measure Taiga UI offline context retrieval with the CLI and an optional IDE MCP session."""

import argparse
import json
import math
import os
import platform
import shutil
import subprocess
from pathlib import Path
from time import perf_counter

from mcp_client import McpToolError, connect, project_arguments

ROOT = Path(__file__).resolve().parents[1]
SKILL_FILES = [
    ROOT / "skills/taiga-ui/SKILL.md",
    ROOT / "skills/taiga-ui/references/tools.md",
    ROOT / "skills/taiga-ui/references/angular-ui-validation.md",
]
TOOLS = {
    "search": "search_api",
    "api": "read_api",
    "examples": "get_examples",
    "inspect": "inspect_project",
    "tokens": "search_tokens",
    "icons": "search_icons",
    "context": "get_generation_context",
}
CLI_WORDS = {"inspect": ["inspect-project"], "tokens": ["tokens", "search"], "icons": ["icons", "search"]}


def encode(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":")).encode()


def cli_call(args, executable, operation, query):
    words = CLI_WORDS.get(operation, [operation]) + ([query] if query else [])
    command = [executable, "--offline", "--json", "--project", str(args.project)]
    if args.cache_dir:
        command.extend(("--cache-dir", str(args.cache_dir)))
    result = subprocess.run(command + words, capture_output=True, timeout=30, check=False)
    if result.returncode:
        raise ValueError(f"{operation} exited with {result.returncode}: {result.stderr.decode(errors='replace')}")
    return encode(words), json.loads(result.stdout), len(result.stdout)


def mcp_call(session, source, operation, query, *, tools=None, project_path=None, **options):
    arguments = {"source": source, **options}
    if operation in {"search", "tokens", "icons"}:
        arguments["query"] = query
    elif operation == "api":
        arguments["sectionId"] = query
    elif operation == "examples":
        arguments["names"] = [query]
    name = "taiga_ui_" + TOOLS[operation]
    request = {"name": name, "arguments": project_arguments(tools or {}, name, arguments, project_path)}
    wire = session.send("tools/call", request)
    if wire.get("isError"):
        raise McpToolError(name, wire)
    output = wire.get("structuredContent") or json.loads(wire["content"][0]["text"])
    return encode(request), output, len(encode(wire))


def query_for(operation, args):
    return {"search": args.component, "api": args.section, "examples": args.section,
            "tokens": args.token, "icons": args.icon}.get(operation)


def sample(transport, scenario, args, skills, tokenizer):
    start = perf_counter()
    context = b"\n".join(file.read_bytes() for file in SKILL_FILES) if skills else b""
    calls = []

    def call(operation, query=None):
        request, output, size = transport(operation, query)
        calls.append((request, encode(output), size))
        return output

    if scenario == "generation_workflow":
        call("context")
        section = call("search", args.component)["matches"][0]["sectionId"]
        call("api", section)
        call("examples", section)
    elif scenario == "known_api":
        call("examples", args.section)
    else:
        call(scenario, query_for(scenario, args))
    elapsed = (perf_counter() - start) * 1000
    inputs = b"\n".join((context, *(value[0] for value in calls)))
    results = b"\n".join(value[1] for value in calls)
    tokens = None
    if tokenizer:
        tokens = {name: len(tokenizer.encode_ordinary(text.decode())) for name, text in
                  (("input", inputs), ("result", results))}
    return elapsed, {
        "input_bytes": len(inputs),
        "skill_bytes": len(context),
        "result_bytes": len(results),
        "response_bytes": sum(value[2] for value in calls),
        "calls": len(calls),
        "estimated_tokens": tokens,
    }


def percentile(values, probability):
    return round(sorted(values)[math.ceil(len(values) * probability) - 1], 3)


def measure(transport, args, skills, tokenizer):
    rows = {}
    for scenario in (*TOOLS, "generation_workflow", "known_api"):
        first, data = sample(transport, scenario, args, skills, tokenizer)
        repeats = [sample(transport, scenario, args, skills, tokenizer)[0] for _ in range(args.iterations)]
        rows[scenario] = dict(data, first_ms=round(first, 3), p50_ms=percentile(repeats, .5),
                              p95_ms=percentile(repeats, .95))
    return rows


def verify_contract(cli, mcp, args):
    for operation in ("search", "api", "examples", "context"):
        query = query_for(operation, args)
        expected = cli(operation, query)[1]
        actual = mcp(operation, query)[1]
        if operation == "examples":
            for example in actual["results"]:
                example.pop("verifiedExports", None)
                example.pop("exportVerification", None)
        for result in (actual, expected):
            result.pop("documentation", None)
        if expected != actual:
            raise ValueError(f"CLI and MCP differ for {operation}. Select the same app and snapshot revision.")


def peak_rss():
    if platform.system() not in {"Linux", "Darwin"}:
        return None
    import resource
    rss = resource.getrusage(resource.RUSAGE_CHILDREN).ru_maxrss
    return math.ceil(rss / 1024) if platform.system() == "Darwin" else rss


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    binary = "taiga.bat" if os.name == "nt" else "taiga"
    parser.add_argument("--cli", default=str(ROOT / "cli/build/install/taiga/bin" / binary))
    parser.add_argument("--project", type=Path, required=True)
    parser.add_argument("--cache-dir", type=Path)
    parser.add_argument("--endpoint", help="Local WebStorm MCP URL")
    parser.add_argument("--transport", choices=["http", "sse"], default="sse")
    parser.add_argument("--source", help="Project-relative MCP path matching --project")
    parser.add_argument("--project-path", help="Opened IDE project root for MCP calls, separate from the CLI app")
    parser.add_argument("--iterations", type=int, default=12)
    parser.add_argument("--component", default="tuiButton")
    parser.add_argument("--section", default="components/button")
    parser.add_argument("--token", default="background")
    parser.add_argument("--icon", default="search")
    parser.add_argument("--tokenizer", help="Optional installed tiktoken encoding")
    args = parser.parse_args()
    if args.iterations < 1 or bool(args.endpoint) != bool(args.source):
        parser.error("Use positive iterations and supply both --source and --endpoint for MCP.")
    if args.project_path is not None and not args.endpoint:
        parser.error("--project-path requires --endpoint and --source.")
    executable = shutil.which(args.cli)
    if executable is None:
        parser.error("Build the CLI with ./gradlew -p cli installDist or supply --cli.")
    tokenizer = None
    if args.tokenizer:
        import tiktoken
        tokenizer = tiktoken.get_encoding(args.tokenizer)

    def cli(operation, query):
        return cli_call(args, executable, operation, query)

    report = {
        "platform": platform.platform(),
        "iterations": args.iterations,
        "cli": measure(cli, args, False, tokenizer),
        "skills_cli": measure(cli, args, True, tokenizer),
        "cli_peak_child_rss_kib": peak_rss(),
    }
    if args.endpoint:
        start = perf_counter()
        with connect(args.endpoint, transport=args.transport) as session:
            session.initialize()
            report["mcp_session_init_ms"] = round((perf_counter() - start) * 1000, 3)
            start = perf_counter()
            descriptors = session.list_tools()
            tools = list(descriptors.values())
            taiga = [tool for tool in tools if tool["name"].startswith("taiga_ui_")]
            report["mcp_discovery"] = {
                "ms": round((perf_counter() - start) * 1000, 3),
                "all_tools": len(tools),
                "taiga_tools": len(taiga),
                "descriptor_bytes": len(encode(tools)),
                "taiga_descriptor_bytes": len(encode(taiga)),
                "taiga_input_schema_bytes": sum(len(encode(tool["inputSchema"])) for tool in taiga),
            }

            def mcp(operation, query, **options):
                return mcp_call(session, args.source, operation, query, tools=descriptors,
                                project_path=args.project_path, **options)

            before = mcp("inspect", None)[1]
            if before["networkPolicy"] != "OFFLINE_ONLY":
                raise ValueError("Set the IDE to Offline only before benchmarking.")
            report["mcp"] = measure(mcp, args, False, tokenizer)
            report["skills_mcp"] = measure(mcp, args, True, tokenizer)
            report["mcp_context_field_bytes"] = {key: len(encode(value)) for key, value in mcp("context", None)[1].items()}
            _, full, full_bytes = mcp("search", args.component)
            _, compact, compact_bytes = mcp("search", args.component, compact=True)
            if [item["sectionId"] for item in full["matches"]] != [item["sectionId"] for item in compact["matches"]]:
                raise ValueError("Compact search changed the matching section IDs.")
            report["mcp_search_response_bytes"] = {"full": full_bytes, "compact": compact_bytes}
            verify_contract(cli, mcp, args)
            after = mcp("inspect", None)[1]
            report["mcp_plugin_network_requests"] = {
                name: count - before["networkRequests"][name]
                for name, count in after["networkRequests"].items()
            }
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
