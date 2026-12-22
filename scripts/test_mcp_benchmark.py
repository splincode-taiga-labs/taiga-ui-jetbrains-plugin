import importlib.util
import json
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, patch

from mcp_client import McpToolError

spec = importlib.util.spec_from_file_location("benchmark", Path(__file__).with_name("benchmark-intelligence.py"))
benchmark = importlib.util.module_from_spec(spec)
spec.loader.exec_module(benchmark)


class BenchmarkTest(unittest.TestCase):
    def setUp(self):
        self.session = Mock()
        self.wire = {"structuredContent": {"networkPolicy": "OFFLINE_ONLY"}}
        self.session.send.return_value = self.wire
        self.path = "/fixture/проект with spaces"
        self.source = "apps/demo/app.ts"
        self.tools = {
            "taiga_ui_inspect_project": {"inputSchema": {"properties": {"projectPath": {"type": "string"}}}},
            "taiga_ui_search_api": {"inputSchema": {"properties": {"projectPath": {"type": ["string", "null"]}}}},
            "taiga_ui_get_examples": {"inputSchema": {"properties": {"source": {"type": "string"}}}},
        }

    def test_registry_budgets_are_inclusive_and_missing_is_blocked(self):
        rows = benchmark.audit_matrix({}, {})
        self.assertEqual(24, len(rows))
        for name, row in rows.items():
            self.assertEqual("BLOCKED", row["budget"])
            self.assertIsNone(row["responseBytesMax"])
            for excess, status in [(0, "PASS"), (1, "FAIL")]:
                samples = {name: [(row["responseBudgetBytes"] + excess, 1, None)]}
                self.assertEqual(status, benchmark.audit_matrix({}, samples)[name]["budget"])

    def test_validation_retains_partial_coverage_without_source_text(self):
        args = SimpleNamespace(project=Path("apps/demo"), cache_dir=None)
        report = dict(schemaVersion=1, partial=True, status="incomplete",
                      findings=[{"file": self.path}], coverage={"analyzed": ["."], "skipped": [{"id": "test"}]})
        process = SimpleNamespace(returncode=4, stdout=benchmark.encode(report))
        with patch.object(benchmark.subprocess, "run", return_value=process) as run:
            def cli(operation, query):
                return benchmark.cli_call(args, "taiga", operation, query)
            result = benchmark.measure_validation(cli, 2)
            self.assertEqual(3, run.call_count)
            self.assertEqual("validate", run.call_args.args[0][-1])
            self.assertTrue(result["partial"])
            self.assertEqual(1, result["findings"])
            self.assertEqual(1, result["skipped"])
            self.assertNotIn(self.path, str(result))
            process.returncode = 0
            with self.assertRaises(ValueError):
                cli("validate", None)

    def test_validation_routes_to_the_scoped_app_and_rejects_changed_coverage(self):
        self.tools["taiga_ui_inspect_app"] = self.tools["taiga_ui_inspect_project"]
        self.wire["structuredContent"] = dict(partial=False, inspectedFiles=12, findings=[])

        def ide(operation, query):
            return benchmark.mcp_call(self.session, self.source, operation, query, tools=self.tools,
                                      project_path=self.path, mode="app", limit=50)
        result = benchmark.measure_validation(ide, 1, ide=True)
        self.assertEqual(12, result["inspected_files"])
        self.assertEqual(self.session.send.call_args.args[1], {
            "name": "taiga_ui_inspect_app",
            "arguments": dict(source=self.source, projectPath=self.path, mode="app", limit=50),
        })
        responses = [ide("validate", None)]
        self.wire["structuredContent"] = dict(partial=True, inspectedFiles=12, findings=[])
        responses.append(ide("validate", None))
        with self.assertRaises(ValueError):
            benchmark.measure_validation(Mock(side_effect=responses), 1, ide=True)

    def test_request_measurement_matches_sent_payload(self):
        for operation, query, options, scoped in (
            ("inspect", None, {}, True),
            ("search", "tuiButton", {"compact": True}, True),
            ("examples", "components/button", {}, False),
        ):
            with self.subTest(operation=operation):
                request, output, size = benchmark.mcp_call(
                    self.session, self.source, operation, query,
                    tools=self.tools, project_path=self.path, **options,
                )
                method, payload = self.session.send.call_args.args
                self.assertEqual(method, "tools/call")
                self.assertEqual(payload["arguments"].get("projectPath"), self.path if scoped else None)
                self.assertEqual(payload["arguments"]["source"], self.source)
                self.assertEqual(json.loads(request), payload)
                self.assertEqual(request, benchmark.encode(payload))
                self.assertEqual(output, self.wire["structuredContent"])
                self.assertEqual(size, len(benchmark.encode(self.wire)))
                if options:
                    self.assertTrue(payload["arguments"]["compact"])

    def test_no_path_preserves_request_and_scoped_bytes_are_counted(self):
        def sample(path):
            def transport(operation, query):
                return benchmark.mcp_call(self.session, self.source, operation, query,
                                          tools=self.tools, project_path=path)
            _, row = benchmark.sample(transport, "inspect", SimpleNamespace(
                component="tuiButton", section="components/button", token="background", icon="search",
            ), False, None)
            payload = self.session.send.call_args.args[1]
            self.assertEqual(row["input_bytes"], len(benchmark.encode(payload)) + 1)
            self.assertNotIn(self.path, json.dumps(row))
            return payload, row

        plain, plain_row = sample(None)
        scoped, scoped_row = sample(self.path)
        self.assertEqual(plain["arguments"], {"source": self.source})
        self.assertEqual(scoped["arguments"], {"source": self.source, "projectPath": self.path})
        self.assertEqual(scoped_row["input_bytes"] - plain_row["input_bytes"],
                         len(benchmark.encode(scoped)) - len(benchmark.encode(plain)))

    def test_error_reports_reason_without_project_path(self):
        self.session.send.return_value = {
            "isError": True,
            "content": [{"type": "text", "text": "Unable to determine the target project: " + self.path}],
        }
        with self.assertRaises(McpToolError) as caught:
            benchmark.mcp_call(self.session, self.source, "inspect", None,
                               tools=self.tools, project_path=self.path)
        self.assertEqual(caught.exception.reason, "target_project_unresolved")
        self.assertNotIn(self.path, str(caught.exception))

    def test_main_forwards_project_root_to_all_calls_including_compact_search(self):
        self.session.list_tools.return_value = self.tools
        for name, descriptor in self.tools.items():
            descriptor["name"] = name
        response = {
            "networkPolicy": "OFFLINE_ONLY", "networkRequests": {"documentation": 0},
            "matches": [{"sectionId": "components/button"}],
        }
        argv = ["benchmark", "--project", "apps/demo", "--source", self.source,
                "--endpoint", "http://localhost:1234/mcp", "--transport", "http",
                "--project-path", self.path, "--iterations", "1"]

        def measure(transport, args, skills, tokenizer):
            transport("inspect", None)
            return {}

        def cli_call(args, executable, operation, query):
            self.assertEqual(args.project, Path("apps/demo"))
            return b"", response, 0

        with (patch("sys.argv", argv),
              patch.object(benchmark.shutil, "which", return_value="taiga"),
              patch.object(benchmark, "cli_call", side_effect=cli_call),
              patch.object(benchmark, "connect") as connect,
              patch.object(benchmark, "measure", side_effect=measure),
              patch.object(benchmark, "verify_contract"),
              patch.object(benchmark, "peak_rss", return_value=None),
              patch("builtins.print") as print_result):
            connect.return_value.__enter__.return_value = self.session
            self.session.send.return_value = {"structuredContent": response}
            benchmark.main()
        connect.assert_called_once_with("http://localhost:1234/mcp", transport="http")
        calls = [call.args[1] for call in self.session.send.call_args_list]
        self.assertTrue(any(payload["arguments"].get("compact") for payload in calls))
        for payload in calls:
            if payload["name"] in self.tools:
                self.assertEqual(payload["arguments"]["projectPath"], self.path)
        self.assertNotIn(self.path, print_result.call_args.args[0])


class RecipeTest(unittest.TestCase):
    def test_reference_preserves_verification_and_query_order(self):
        names = ["components/button", "tuiButton"]
        item = dict(query=names[0], sectionId=names[0], status="available", example="button",
                    verifiedExports=[], exportVerification={"status": "unconfirmed"})
        full = {"matched": 2, "results": [item, dict(item, query=names[1])]}
        ref = dict(query=names[1], status="reference", sectionId=names[0])
        compact = {"matched": 2, "results": [dict(item), ref]}

        def compare():
            call = Mock(side_effect=[(None, full, 500), (None, compact, 300)])
            return benchmark.compare_recipes(call, names, None)

        measured = compare()
        self.assertEqual(measured["references"], 1)
        self.assertEqual(measured["matched"], 2)
        self.assertEqual(measured["uniqueSections"], 1)
        self.assertEqual(measured["status"], "available")
        ref["sectionId"] = "missing"
        with self.assertRaisesRegex(ValueError, "Dangling"):
            compare()
        ref["sectionId"] = names[0]
        compact["results"][0]["exportVerification"] = {"status": "verified"}
        with self.assertRaisesRegex(ValueError, "exportVerification"):
            compare()

    def test_repeated_full_recipe_cannot_pass_as_compact(self):
        names = ["components/button", "tuiButton"]
        item = dict(query=names[0], sectionId=names[0], status="available", example="button")
        results = [item, dict(item, query=names[1])]
        payload = {"matched": 2, "results": results}
        call = Mock(side_effect=[(None, payload, 500), (None, payload, 300)])
        with self.assertRaisesRegex(ValueError, "Repeated section"):
            benchmark.compare_recipes(call, names, None)

    def test_match_count_and_unavailable_recipes_are_visible(self):
        names = ["components/button"]
        item = {"query": names[0], "status": "not_found"}
        full = {"matched": 0, "results": [item]}
        compact = {"matched": 1, "results": [item]}
        call = Mock(side_effect=[(None, full, 50), (None, compact, 50)])
        with self.assertRaisesRegex(ValueError, "match count"):
            benchmark.compare_recipes(call, names, None)
        compact["matched"] = 0
        call = Mock(side_effect=[(None, full, 50), (None, compact, 50)])
        result = benchmark.compare_recipes(call, names, None)
        self.assertEqual(result["status"], "unavailable")
        self.assertEqual(result["matched"], 0)

    def test_count_tokens_without_interpreting_example_text_as_special_tokens(self):
        names = ["components/button"]
        item = dict(query=names[0], sectionId=names[0], status="available", example="<|endoftext|>")
        payload = {"matched": 1, "results": [item]}
        call = Mock(side_effect=[(None, payload, 500), (None, payload, 300)])
        tokenizer = Mock()
        tokenizer.encode.side_effect = ValueError("Special token in example")
        tokenizer.encode_ordinary.return_value = [1, 2, 3]
        result = benchmark.compare_recipes(call, names, tokenizer)
        self.assertEqual(result["fullPayloadTokens"], 3)
        self.assertEqual(result["compactPayloadTokens"], 3)


if __name__ == "__main__":
    unittest.main()
