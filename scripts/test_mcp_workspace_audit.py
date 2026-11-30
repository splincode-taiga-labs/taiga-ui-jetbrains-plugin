import importlib.util
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location("audit", Path(__file__).with_name("audit-mcp-workspace.py"))
audit = importlib.util.module_from_spec(spec)
spec.loader.exec_module(audit)


class Session:
    def __init__(self, results, *, counters=None, mode="OFFLINE_ONLY"):
        self.results = results
        self.counters = counters or [0, 0]
        self.mode = mode
        self.calls = []
        self.doctor_calls = 0

    def initialize(self):
        return {"serverInfo": {"name": "fixture"}}

    def list_tools(self):
        return {audit.PREFIX + name: {} for name in set(self.results) | {"inspect_project", "apply_folder_colors"}}

    def call(self, name, args):
        name = name.removeprefix(audit.PREFIX)
        self.calls.append(name)
        if name == "inspect_project":
            count = self.counters[min(self.doctor_calls, len(self.counters) - 1)]
            self.doctor_calls += 1
            return {"networkPolicy": self.mode, "version": "4.69.0",
                    "networkRequests": {key: count for key in audit.COUNTERS}}
        result = self.results[name]
        if isinstance(result, Exception):
            raise result
        return result


class WorkspaceAuditTest(unittest.TestCase):
    def setUp(self):
        self.cases = audit.probes("app.ts", "style.less", "apps/demo", 1, 1)

    def test_does_not_call_mutation_or_unexposed_tools(self):
        session = Session({"convert_rem": {"css": "20px"}})
        result = audit.audit(session, self.cases, "4.69.0")
        self.assertEqual(session.calls, ["inspect_project", "convert_rem", "inspect_project"])
        self.assertEqual(result["status"], "incomplete")
        self.assertEqual(result["tools"]["convert_rem"]["status"], "PASS")
        self.assertEqual(result["tools"]["apply_folder_colors"]["status"], "NOT_RUN")
        self.assertEqual(result["tools"]["search_icons"]["reason"], "not_exposed")

    def test_no_probes_outside_offline_only(self):
        session = Session({"convert_rem": {"css": "20px"}}, mode="CACHE_FIRST")
        result = audit.audit(session, self.cases, "4.69.0")
        self.assertEqual(result["reason"], "offline_only_required")
        self.assertEqual(result["status"], "failed")
        self.assertEqual(session.calls, ["inspect_project"])

    def test_counter_increase_fails_even_if_lookup_passes(self):
        session = Session({"convert_rem": {"css": "20px"}}, counters=[4, 5])
        result = audit.audit(session, self.cases, "4.69.0")
        self.assertEqual(result["status"], "failed")
        self.assertFalse(result["networkRequestsUnchanged"])

    def test_nonzero_baseline_is_allowed_for_warm_cache(self):
        session = Session({"convert_rem": {"css": "20px"}}, counters=[4, 4])
        result = audit.audit(session, self.cases, "4.69.0")
        self.assertTrue(result["networkRequestsUnchanged"])
        self.assertEqual(result["status"], "incomplete")

    def test_tool_errors_do_not_leak_result_content(self):
        session = Session({"inspect_migration": ValueError("/private/project")})
        result = audit.audit(session, self.cases, "4.69.0")
        self.assertEqual(result["tools"]["inspect_migration"]["status"], "FAIL")
        self.assertNotIn("/private/project", str(result))

    def test_docs_version_mismatch_is_failure(self):
        result = {"installedVersion": "4.69.0", "documentation": {"available": True, "major": 5}, "matches": [1]}
        self.assertEqual(audit.verdict("search_api", result, "4.69.0"), ("FAIL", "documentation_major_mismatch"))

    def test_missing_counters_fail_closed(self):
        with self.assertRaisesRegex(ValueError, "Missing plugin request counters"):
            audit.read_counters({})

    def test_entity_api_requires_binding_comparison(self):
        result = {"installedVersion": "4.69.0", "apiOrigin": "INSTALLED_DECLARATIONS",
                  "name": "TuiButton", "installedBindings": True}
        self.assertEqual(audit.verdict("api_at", result, "4.69.0")[0], "FAIL")
        result["bindingComparison"] = {"status": "compared"}
        self.assertEqual(audit.verdict("api_at", result, "4.69.0")[0], "PASS")

    def test_migration_directory_can_differ_from_app_directory(self):
        cases = audit.probes("app.ts", "style.less", "apps/demo", 1, 1, ".")
        self.assertEqual(cases["preview_folder_colors"]["directory"], "apps/demo")
        self.assertEqual(cases["inspect_migration"]["directory"], ".")

    def test_probe_set_matches_read_only_contract(self):
        self.assertEqual(len(self.cases), 19)
        self.assertFalse(set(self.cases) & audit.MUTATIONS)


if __name__ == "__main__":
    unittest.main()
