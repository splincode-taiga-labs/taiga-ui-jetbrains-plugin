import argparse
import importlib.util
import tempfile
import unittest
from pathlib import Path
from unittest.mock import MagicMock, patch

spec = importlib.util.spec_from_file_location("sandbox", Path(__file__).with_name("run-mcp-sandbox.py"))
sandbox = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sandbox)


class SandboxRunnerTest(unittest.TestCase):
    def test_endpoint_requires_explicit_loopback_port(self):
        self.assertEqual(sandbox.endpoint_address("http://127.0.0.1:64321/sse"), ("127.0.0.1", 64321))
        for url in ("http://example.com:64321/sse", "http://localhost/sse", "https://localhost:64321/sse"):
            with self.assertRaises(ValueError):
                sandbox.endpoint_address(url)

    def test_commands_use_fixture_root_and_sources(self):
        command = sandbox.ide_command(Path("/ide"))
        self.assertIn(f"-PdebugProjectPath={sandbox.FIXTURES}", command)
        self.assertIn("-PlocalIdePath=/ide", command)
        self.assertNotIn("--offline", command)
        self.assertIn("--offline", sandbox.ide_command(None, offline=True))
        smoke = sandbox.smoke_command("http://localhost:64321/sse", "DISK_CACHE", True)
        for source in sandbox.SOURCES:
            self.assertIn(source, smoke)
        self.assertIn("--nx-fixtures", smoke)
        self.assertIn("DISK_CACHE", smoke)
        self.assertIn("--read-only", smoke)
        self.assertEqual(smoke[smoke.index("--project-path") + 1], str(sandbox.FIXTURES))
        self.assertNotIn("--router-only", smoke)
        http = sandbox.smoke_command("http://localhost:64321/mcp", "BUNDLED", False, transport="http")
        self.assertEqual(http[http.index("--transport") + 1], "http")
        self.assertEqual(http[http.index("--project-path") + 1], str(sandbox.FIXTURES))
        self.assertNotIn("--router-only", http)
        routed = sandbox.smoke_command("http://localhost:64321/mcp", "BUNDLED", False, router_only=True)
        self.assertIn("--router-only", routed)
        self.assertEqual(routed[routed.index("--project-path") + 1], str(sandbox.FIXTURES))
        self.assertIn("--assert-no-plugin-requests", sandbox.smoke_command("http://localhost:64321/sse", "BUNDLED", False, True))

    def test_refuses_occupied_port_before_launch(self):
        args = argparse.Namespace(endpoint="http://localhost:64321/sse")
        with patch.object(sandbox, "port_open", return_value=True):
            with patch.object(sandbox.subprocess, "Popen") as start:
                with self.assertRaisesRegex(ValueError, "already in use"):
                    sandbox.run(args, Path("."))
                start.assert_not_called()

    def test_exited_sandbox_fails_readiness(self):
        process = MagicMock(returncode=1)
        process.poll.return_value = 1
        with self.assertRaisesRegex(ValueError, "exited before"):
            sandbox.wait_for_server(process, "http://localhost:64321/sse", float("inf"))

    def test_success_writes_report_and_stops_sandbox(self):
        args = argparse.Namespace(
            endpoint="http://localhost:64321/sse",
            local_ide_path=None,
            gradle_offline=False,
            transport="sse",
            router_only=False,
            assert_no_plugin_requests=False,
            origin="BUNDLED",
            read_only=False,
            startup_timeout=10,
            smoke_timeout=10,
        )
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = Path(tmp)
            with (
                patch.object(sandbox, "port_open", return_value=False),
                patch.object(sandbox, "ensure_fixture_packages"),
                patch.object(sandbox, "wait_for_server"),
                patch.object(sandbox, "stop_process_group") as stop,
                patch.object(sandbox.subprocess, "Popen") as start,
                patch.object(sandbox.subprocess, "run") as smoke,
            ):
                smoke.return_value = MagicMock(returncode=0, stdout='{"status":"passed"}', stderr="")
                self.assertEqual(sandbox.run(args, report_dir), {"status": "passed"})
                self.assertTrue((report_dir / "result.json").is_file())
                stop.assert_called_once_with(start.return_value)
                self.assertTrue(start.call_args.kwargs["start_new_session"])

    def test_failed_smoke_stops_sandbox_and_preserves_logs(self):
        args = argparse.Namespace(
            endpoint="http://localhost:64321/sse",
            local_ide_path=None,
            gradle_offline=False,
            transport="sse",
            router_only=False,
            assert_no_plugin_requests=False,
            origin="BUNDLED",
            read_only=False,
            startup_timeout=10,
            smoke_timeout=10,
        )
        with tempfile.TemporaryDirectory() as tmp:
            report_dir = Path(tmp)
            with (
                patch.object(sandbox, "port_open", return_value=False),
                patch.object(sandbox, "ensure_fixture_packages"),
                patch.object(sandbox, "wait_for_server"),
                patch.object(sandbox, "stop_process_group") as stop,
                patch.object(sandbox.subprocess, "Popen") as start,
                patch.object(sandbox.subprocess, "run") as smoke,
            ):
                smoke.return_value = MagicMock(returncode=1, stdout="", stderr="wrong major")
                with self.assertRaisesRegex(ValueError, "wrong major"):
                    sandbox.run(args, report_dir)
                self.assertEqual((report_dir / "smoke.stderr").read_text(), "wrong major")
                self.assertFalse((report_dir / "result.json").exists())
                stop.assert_called_once_with(start.return_value)


if __name__ == "__main__":
    unittest.main()
