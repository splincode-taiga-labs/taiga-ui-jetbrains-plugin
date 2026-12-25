import importlib.util
import io
import json
import unittest
from pathlib import Path
from unittest.mock import patch
from urllib.parse import urlsplit

from mcp_client import DirectProjectSession, McpSession, McpToolError, sse_events

spec = importlib.util.spec_from_file_location("smoke", Path(__file__).with_name("smoke-mcp.py"))
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)


class McpClientTest(unittest.TestCase):
    def test_discovery_does_not_trust_read_only_hints_on_write_tools(self):
        tools = {"taiga_ui_" + name: {"inputSchema": {"type": "object"}}
                 for name in smoke.READ_TOOLS | smoke.CHANGE_TOOLS}
        for name in smoke.CHANGE_TOOLS:
            with self.subTest(name=name):
                tool = tools["taiga_ui_" + name]
                tool["annotations"] = {"readOnlyHint": True}
                with self.assertRaisesRegex(ValueError, "marked read-only"):
                    smoke.check_discovery(tools, False)
                tool["annotations"] = {"readOnlyHint": False}
        smoke.check_discovery(tools, False)

    def test_multiline_sse(self):
        events = sse_events(io.BytesIO(b": heartbeat\nevent: message\ndata: {\ndata: }\n\n"))
        self.assertEqual(list(events), [("message", "{\n}")])

    def test_legacy_sse_validates_matching_response_envelope(self):
        valid = {"jsonrpc": "2.0", "id": 1, "result": {"css": "20px"}}
        for change in ({"jsonrpc": "1.0"}, {"id": True},
                       {"error": {"code": -32603, "message": "private server detail"}},
                       {"result": None}):
            with self.subTest(change=change), patch("mcp_client.http.client.HTTPConnection") as connection:
                response = connection.return_value.getresponse.return_value.__enter__.return_value
                response.status = 202
                session = McpSession(iter([("message", json.dumps({**valid, **change}))]),
                                     urlsplit("http://127.0.0.1/message"))
                with self.assertRaises(ValueError) as failure:
                    session.send("tools/call")
                self.assertNotIn("private server detail", str(failure.exception))

        with patch("mcp_client.http.client.HTTPConnection") as connection:
            response = connection.return_value.getresponse.return_value.__enter__.return_value
            response.status = 202
            events = iter([("message", json.dumps({"jsonrpc": "2.0", "method": "ping", "id": 1})),
                           ("message", json.dumps(valid))])
            session = McpSession(events, urlsplit("http://127.0.0.1/message"))
            self.assertEqual(session.send("tools/call"), valid["result"])

    def test_paginated_discovery(self):
        session = McpSession(None, None)
        pages = [{"tools": [{"name": "one"}], "nextCursor": "next"}, {"tools": [{"name": "two"}]}]
        with patch.object(session, "send", side_effect=pages) as send:
            self.assertEqual(set(session.list_tools()), {"one", "two"})
            send.assert_called_with("tools/list", {"cursor": "next"})

    def test_duplicate_discovery_rejected(self):
        session = McpSession(None, None)
        page = {"tools": [{"name": "one"}, {"name": "one"}]}
        with patch.object(session, "send", return_value=page):
            with self.assertRaisesRegex(ValueError, "duplicate descriptor"):
                session.list_tools()

    def test_structured_result_and_text_fallback(self):
        session = McpSession(None, None)
        expected = {"css": "20px"}
        for result in (
            {"structuredContent": expected},
            {"content": [{"type": "text", "text": '{"css":"20px"}'}]},
        ):
            with patch.object(session, "send", return_value=result):
                self.assertEqual(session.call("tool", {}), expected)

    def test_tool_error_rejected(self):
        session = McpSession(None, None)
        with patch.object(session, "send", return_value={"isError": True}):
            with self.assertRaisesRegex(ValueError, "tool error"):
                session.call("tool", {})

    def test_tool_error_preserves_only_known_diagnostic(self):
        session = McpSession(None, None)
        for message, reason in (
            ("Unable to determine the target project: /private/workspace", "target_project_unresolved"),
            ("Unexpected failure in /private/workspace", "tool_error"),
        ):
            with self.subTest(reason=reason):
                result = {"isError": True, "content": [{"type": "text", "text": message}]}
                with patch.object(session, "send", return_value=result):
                    with self.assertRaises(McpToolError) as caught:
                        session.call("taiga_ui_inspect_project", {})
                self.assertEqual(caught.exception.reason, reason)
                self.assertNotIn("/private/workspace", str(caught.exception))

    def test_migration_setup_diagnostics_are_tool_specific(self):
        for name, message, reason in (
            ("inspect_migration", "This workspace already has a migrations.json file.",
             "new_migration_requires_no_saved_plan"),
            ("inspect_nx_migration_plan", "No existing migrations.json was found in this Nx workspace.",
             "saved_nx_migration_plan_missing"),
            ("inspect_nx_migration_plan", "migrations.json does not contain the Taiga UI v4 to v5 migration.",
             "saved_nx_migration_plan_missing_taiga_step"),
        ):
            result = {"content": [{"type": "text", "text": message + " /private/project"}]}
            with self.subTest(name=name, reason=reason):
                error = McpToolError("taiga_ui_" + name, result)
                self.assertEqual(error.reason, reason)
                self.assertNotIn("/private/project", str(error))
                self.assertEqual(McpToolError("taiga_ui_inspect_app", result).reason, "tool_error")

    def test_direct_project_path_is_optional_and_schema_aware(self):
        session = McpSession(None, None)
        tools = {
            "scoped": {"inputSchema": {"properties": {"projectPath": {"type": "string"}}}},
            "nullable": {"inputSchema": {"properties": {"projectPath": {"type": ["string", "null"]}}}},
            "unscoped": {"inputSchema": {"properties": {"rem": {"type": "string"}}}},
            "unknown": {},
            "wrong_type": {"inputSchema": {"properties": {"projectPath": {"type": "integer"}}}},
            "malformed": {"inputSchema": {"properties": {"projectPath": True}}},
        }
        args = {"source": "app.ts"}
        for path in (None, "/test workspace"):
            for name in tools:
                with self.subTest(path=path, name=name):
                    with patch.object(session, "call") as call:
                        DirectProjectSession(session, tools, path).call(name, args)
                        expected = {**args, "projectPath": path} if path and name in {"scoped", "nullable"} else args
                        call.assert_called_once_with(name, expected)
        self.assertEqual(args, {"source": "app.ts"})

    def test_direct_smoke_uses_path_for_app_and_counter_calls(self):
        session = McpSession(None, None)
        tools = {"taiga_ui_" + name: {"inputSchema": {"properties": {
            "projectPath": {"type": "string"},
        }}} for name in smoke.READ_TOOLS}
        tools["taiga_ui_convert_rem"]["inputSchema"] = {"properties": {"rem": {"type": "string"}}}
        counts = {key: 0 for key in smoke.NETWORK_REQUEST_KEYS}
        path = "/test workspace"

        def call(name, arguments):
            if name == "taiga_ui_convert_rem":
                self.assertEqual(arguments, {"rem": "1.25"})
                return {"css": "20px"}
            self.assertEqual(name, "taiga_ui_inspect_project")
            self.assertEqual(arguments["projectPath"], path)
            return {"networkRequests": counts}

        def app(scoped, source, major, origin):
            smoke.check_network_requests(scoped, source)
            return f"{major}.0.0"

        with (patch.object(session, "initialize", return_value={}),
              patch.object(session, "list_tools", return_value=tools),
              patch.object(session, "call", side_effect=call) as calls,
              patch.object(smoke, "check_nx", return_value={"fresh": "PASS"}) as nx,
              patch.object(smoke, "check_app", side_effect=app)):
            result = smoke.smoke(session, "v4.ts", "v5.ts", "BUNDLED", read_only=True,
                                 assert_no_plugin_requests=True, project_path=path, nx_fixtures=True)
        self.assertEqual(nx.call_count, 2)
        self.assertEqual(result["nxMigrations"], [{"fresh": "PASS"}] * 2)
        self.assertEqual(calls.call_count, 7)
        self.assertEqual(result["status"], "passed")
        self.assertNotIn(path, str(result))

    def test_read_only_discovery(self):
        tools = {"taiga_ui_" + name: {"inputSchema": {}} for name in smoke.READ_TOOLS}
        smoke.check_discovery(tools, True)
        with self.assertRaisesRegex(ValueError, "Discovery mismatch"):
            smoke.check_discovery(tools, False)
        tools["taiga_ui_apply_import_fixes"] = {"inputSchema": {}}
        with self.assertRaisesRegex(ValueError, "Discovery mismatch"):
            smoke.check_discovery(tools, True)

    def test_plugin_request_counters_fail_closed(self):
        session = McpSession(None, None)
        counts = {key: 0 for key in smoke.NETWORK_REQUEST_KEYS}
        with patch.object(session, "call", return_value={"networkRequests": counts}):
            self.assertEqual(smoke.check_network_requests(session, "app.ts"), counts)
        counts["iconPreview"] = 1
        with patch.object(session, "call", return_value={"networkRequests": counts}):
            with self.assertRaisesRegex(ValueError, "dispatch attempts"):
                smoke.check_network_requests(session, "app.ts")
        with patch.object(session, "call", return_value={}):
            with self.assertRaisesRegex(ValueError, "Missing plugin request counters"):
                smoke.check_network_requests(session, "app.ts")

    def test_wrong_major_and_missing_export_fail(self):
        with self.assertRaisesRegex(ValueError, "Wrong documentation major"):
            smoke.check_docs({"documentation": {"major": 5, "origin": "BUNDLED"}}, 4, "BUNDLED")
        with self.assertRaisesRegex(ValueError, "export not verified"):
            smoke.check_export({"status": "available", "verifiedExports": []}, "TuiButton")


if __name__ == "__main__":
    unittest.main()

class ManagedReviewTest(unittest.TestCase):
    def test_strict_review_stops_before_generic_or_taiga_calls(self):
        for name in ("execute_tool", "execute_terminal_command", "create_new_file", "replace_text_in_file"):
            session = McpSession(None, None)
            tools = {"taiga_ui_" + key: {"inputSchema": {}} for key in smoke.READ_TOOLS}
            tools[name] = {"annotations": {"readOnlyHint": True}}
            with (patch.object(session, "initialize", return_value={}),
                  patch.object(session, "list_tools", return_value=tools),
                  patch.object(session, "call") as call):
                with self.assertRaisesRegex(ValueError, "generic tools"):
                    smoke.smoke(session, "a", "b", "BUNDLED", read_only=True, strict_review=True)
                call.assert_not_called()

    def test_session_switch_and_wrong_profile_stop_inspection(self):
        session = McpSession(None, None)
        first = {"webStormConnection": "approved", "webStormSession": "one"}
        for changed in (dict(first, webStormSession="two"), dict(first, webStormConnection="other"), {}):
            pinned = smoke.PinnedSession(session, "approved")
            with patch.object(session, "call", side_effect=[first, changed]):
                self.assertEqual(pinned.call("taiga_ui_inspect_project", {}), first)
                with self.assertRaises(ValueError):
                    pinned.call("taiga_ui_inspect_project", {})
