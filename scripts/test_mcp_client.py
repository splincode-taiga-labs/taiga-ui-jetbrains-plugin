import importlib.util
import io
import unittest
from pathlib import Path
from unittest.mock import patch

from mcp_client import McpSession, sse_events

spec = importlib.util.spec_from_file_location("smoke", Path(__file__).with_name("smoke-mcp.py"))
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)


class McpClientTest(unittest.TestCase):
    def test_multiline_sse(self):
        events = sse_events(io.BytesIO(b": heartbeat\nevent: message\ndata: {\ndata: }\n\n"))
        self.assertEqual(list(events), [("message", "{\n}")])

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
