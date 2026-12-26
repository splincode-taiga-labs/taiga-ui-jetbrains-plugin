import json
import threading
import unittest
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from mcp_client import connect


@contextmanager
def server_fixture(stream=False, bad_id=False, deny=None, response_patch=None):
    requests = []

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def respond(self, status, body=b"", content_type="application/json", session=None):
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(body)))
            if session:
                self.send_header("Mcp-Session-Id", session)
            self.end_headers()
            self.wfile.write(body)

        def do_POST(self):
            request = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            method = request["method"]
            requests.append((method, dict(self.headers.items()), request))
            if deny:
                self.respond(deny, b"private server detail")
                return
            if method == "notifications/initialized":
                self.respond(202)
                return
            if method == "initialize":
                result = {"protocolVersion": "2025-06-18", "serverInfo": {"name": "fixture"}}
            elif method == "tools/list":
                result = {"tools": [{"name": "taiga_ui_convert_rem", "inputSchema": {}}]}
            else:
                result = {"structuredContent": {"css": "20px"}}
            message = json.dumps({"jsonrpc": "2.0", "id": -1 if bad_id else request["id"],
                                  "result": result, **(response_patch or {})})
            if stream:
                body = ("event: message\ndata: " + message + "\n\n").encode()
                self.respond(200, body, "text/event-stream", "fixture-session" if method == "initialize" else None)
            else:
                self.respond(200, message.encode(), session="fixture-session" if method == "initialize" else None)

        def do_DELETE(self):
            requests.append(("DELETE", dict(self.headers.items()), None))
            self.respond(204)

    with ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server:
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield f"http://127.0.0.1:{server.server_port}/mcp", requests
        finally:
            server.shutdown()
            thread.join(timeout=5)


class StreamableHttpTest(unittest.TestCase):
    def test_admission_failure_never_changes_transport_or_echoes_response(self):
        for status, reason in [(401, "authentication"), (403, "access refused"), (407, "Proxy")]:
            with server_fixture(deny=status) as (endpoint, requests):
                with self.assertRaisesRegex(ValueError, reason) as failure:
                    with connect(endpoint, transport="http") as session:
                        session.initialize()
                self.assertNotIn("private", str(failure.exception))
                self.assertEqual([r[0] for r in requests], ["initialize"])

    def test_json_and_event_stream_sessions(self):
        for stream in (False, True):
            with self.subTest(stream=stream), server_fixture(stream=stream) as (endpoint, requests):
                with connect(endpoint, transport="http") as session:
                    info = session.initialize()
                    self.assertEqual(info["protocolVersion"], "2025-06-18")
                    self.assertIn("taiga_ui_convert_rem", session.list_tools())
                    self.assertEqual(session.call("taiga_ui_convert_rem", {"rem": "1.25"}), {"css": "20px"})
                self.assertEqual([method for method, _, _ in requests],
                                 ["initialize", "notifications/initialized", "tools/list", "tools/call", "DELETE"])
                for _, headers, _ in requests[1:]:
                    headers = {key.lower(): value for key, value in headers.items()}
                    self.assertEqual(headers["mcp-session-id"], "fixture-session")
                    self.assertEqual(headers["mcp-protocol-version"], "2025-06-18")
                self.assertEqual(requests[2][2]["id"], 2)

    def test_bad_response_id_fails(self):
        with server_fixture(bad_id=True) as (endpoint, _):
            with self.assertRaisesRegex(ValueError, "invalid JSON-RPC"):
                with connect(endpoint, transport="http") as session:
                    session.initialize()

    def test_malformed_success_envelopes_are_not_accepted(self):
        for stream in (False, True):
            for patch in ({"jsonrpc": "1.0"}, {"id": True}, {"result": None},
                          {"method": "ping"}, {"error": {"code": -32603, "message": "private server detail"}}):
                with self.subTest(stream=stream, patch=patch), server_fixture(
                        stream=stream, response_patch=patch) as (endpoint, requests):
                    with self.assertRaises(ValueError) as failure:
                        with connect(endpoint, transport="http") as session:
                            session.initialize()
                    self.assertNotIn("private server detail", str(failure.exception))
                    self.assertEqual([r[0] for r in requests], ["initialize", "DELETE"])

    def test_rejects_nonlocal_endpoint(self):
        with self.assertRaisesRegex(ValueError, "local MCP URL"):
            with connect("http://example.com/mcp", transport="http"):
                self.fail("Unexpected connection")


if __name__ == "__main__":
    unittest.main()
