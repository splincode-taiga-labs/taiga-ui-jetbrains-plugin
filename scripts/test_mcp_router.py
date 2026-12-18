import importlib.util
import shlex
import unittest
from pathlib import Path
from unittest.mock import Mock

from mcp_router import RouterSmokeSession, check_router_discovery, router_command

spec = importlib.util.spec_from_file_location("smoke", Path(__file__).with_name("smoke-mcp.py"))
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)

SCHEMA = {"properties": {"command": {"type": "string"}, "projectPath": {"type": "string"}},
          "required": ["command"], "type": "object"}


class RouterSmokeTest(unittest.TestCase):
    def test_schema_requires_router_and_hidden_direct_tools(self):
        tools = {"execute_tool": {"inputSchema": SCHEMA}}
        self.assertEqual(check_router_discovery(tools), SCHEMA["properties"])
        with self.assertRaisesRegex(ValueError, "not discovered"):
            check_router_discovery({})
        with self.assertRaisesRegex(ValueError, "direct Taiga tools"):
            check_router_discovery({**tools, "taiga_ui_convert_rem": {}})

    def test_command_keeps_list_and_space_in_single_argument(self):
        command = router_command("taiga_ui_get_examples", {
            "source": "apps/my app/app.ts", "names": ["components/button", "components/button-x"],
        })
        self.assertEqual(shlex.split(command), [
            "taiga_ui_get_examples", "--source", "apps/my app/app.ts", "--names",
            '["components/button","components/button-x"]',
        ])

    def test_sandbox_button_coordinates_and_router_types(self):
        for major in (4, 5):
            source = f"taiga-ui-v{major}/mcp-smoke.ts"
            path = Path(__file__).resolve().parents[1] / "test-fixtures" / source
            position = smoke.BUTTON_POSITION
            line = path.read_text(encoding="utf-8").splitlines()[position["line"] - 1]
            self.assertTrue(line[position["column"] - 1:].startswith("size="))
            host = smoke.APPEARANCE_POSITION
            self.assertEqual(host["line"], position["line"])
            self.assertTrue(line[host["column"] - 1:].startswith("appearance="))
            command = router_command("taiga_ui_api_at", {"source": source, **position})
            self.assertEqual(shlex.split(command)[-4:], ["--line", "7", "--column", "34"])
            for invalid in [0, -1, True, "34"]:
                with self.assertRaises(ValueError):
                    router_command("taiga_ui_api_at", {"source": source, "line": 7, "column": invalid})

    def test_button_input_requires_installed_receiver(self):
        binding = {"installedVersion": "5.18.0", "package": "@taiga-ui/core", "kind": "INPUT",
                   "name": "appearance", "apiOrigin": "INSTALLED_DECLARATIONS",
                   "receivers": [{"owner": "TuiButton", "package": "@taiga-ui/core"}]}
        smoke.check_button_input(binding, "5.18.0", "appearance")
        for change in ({"name": "size"}, {"apiOrigin": "DOCUMENTATION"}, {"receivers": []},
                       {"receivers": [{"owner": "TuiLink", "package": "@taiga-ui/core"}]}):
            with self.subTest(change=change), self.assertRaises(ValueError):
                smoke.check_button_input({**binding, **change}, "5.18.0", "appearance")

    def test_rejects_unknown_mutation_and_unsupported_arguments(self):
        for name, args in (
            ("taiga_ui_apply_import_fixes", {"source": "a.ts"}),
            ("taiga_ui_convert_rem", {"rem": "1", "extra": "bad"}),
            ("taiga_ui_inspect_project", {"source": "--other"}),
            ("taiga_ui_inspect_project", {"source": "a'b.ts"}),
        ):
            with self.assertRaises(ValueError):
                router_command(name, args)

    def test_call_uses_router_and_project_path_without_fallback(self):
        session = Mock()
        session.call.return_value = {"css": "20px"}
        adapter = RouterSmokeSession(session, SCHEMA["properties"], "/test workspace")
        self.assertEqual(adapter.call("taiga_ui_convert_rem", {"rem": "1.25"}), {"css": "20px"})
        session.call.assert_called_once_with("execute_tool", {
            "command": "taiga_ui_convert_rem --rem 1.25", "projectPath": "/test workspace",
        })
        self.assertEqual(adapter.called, {"taiga_ui_convert_rem"})
        session.call.side_effect = ValueError("router failure")
        with self.assertRaisesRegex(ValueError, "router failure"):
            adapter.call("taiga_ui_check_release", {"source": "app.ts"})
        self.assertEqual(session.call.call_count, 2)
        self.assertNotIn("taiga_ui_check_release", adapter.called)

    def test_read_only_discovery_is_not_claimed_for_router(self):
        with self.assertRaisesRegex(ValueError, "mutation visibility"):
            smoke.smoke(Mock(), "v4.ts", "v5.ts", "BUNDLED", read_only=True, router_only=True)


if __name__ == "__main__":
    unittest.main()
