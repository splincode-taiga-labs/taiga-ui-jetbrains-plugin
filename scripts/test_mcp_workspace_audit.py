import importlib.util
import unittest
from pathlib import Path
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("audit", Path(__file__).with_name("audit-mcp-workspace.py"))
audit = importlib.util.module_from_spec(spec)
spec.loader.exec_module(audit)


class Session:
    def __init__(self, results, *, counters=None, mode="OFFLINE_ONLY", exposed=None):
        self.results = results
        self.counters = counters or [0, 0]
        self.mode = mode
        self.calls = []
        self.doctor_calls = 0
        self.exposed = exposed if exposed is not None else set(results) | {"inspect_project", "apply_folder_colors"}

    def initialize(self):
        return {"serverInfo": {"name": "fixture"}}

    def list_tools(self):
        return {audit.PREFIX + name: {"inputSchema": {"type": "object"}} for name in self.exposed}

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

    def test_strict_zero_baseline_rejects_earlier_dispatches(self):
        session = Session({"convert_rem": {"css": "20px"}}, counters=[4, 4])
        result = audit.audit(session, self.cases, "4.69.0", assert_no_plugin_requests=True)
        self.assertEqual(result["status"], "failed")
        self.assertEqual(result["reason"], "nonzero_startup_network_requests")
        self.assertEqual(session.calls, ["inspect_project"])

    def test_zero_counter_evidence_is_distinct_from_unchanged(self):
        for count in (0, 4):
            with self.subTest(count=count):
                session = Session({"convert_rem": {"css": "20px"}}, counters=[count, count])
                result = audit.audit(session, self.cases, "4.69.0")
                self.assertTrue(result["networkRequestsUnchanged"])
                self.assertEqual(result["networkRequestsZeroSinceStartup"], count == 0)

    def test_strict_zero_baseline_detects_new_dispatches(self):
        session = Session({"convert_rem": {"css": "20px"}}, counters=[0, 1])
        result = audit.audit(session, self.cases, "4.69.0", assert_no_plugin_requests=True)
        self.assertEqual(result["status"], "failed")
        self.assertFalse(result["networkRequestsZeroSinceStartup"])

    def test_strict_full_exposure_requires_all_descriptors(self):
        session = Session({"convert_rem": {"css": "20px"}})
        result = audit.audit(session, self.cases, "4.69.0", exposure="full")
        self.assertEqual(result["reason"], "descriptor_set_mismatch")
        self.assertIn("run_migration", result["missing"])
        self.assertEqual(session.calls, [])

    def test_strict_read_only_exposure_rejects_visible_mutations(self):
        session = Session({}, exposed=set(self.cases) | {"apply_folder_colors"})
        result = audit.audit(session, self.cases, "4.69.0", exposure="read-only")
        self.assertEqual(result["reason"], "descriptor_set_mismatch")
        self.assertEqual(result["unexpected"], ["apply_folder_colors"])
        self.assertEqual(session.calls, [])

    def test_strict_exposure_rejects_unknown_descriptor(self):
        session = Session({}, exposed=set(self.cases) | audit.MUTATIONS | {"unknown"})
        result = audit.audit(session, self.cases, "4.69.0", exposure="full")
        self.assertEqual(result["reason"], "descriptor_set_mismatch")
        self.assertEqual(result["unexpected"], ["unknown"])
        self.assertEqual(session.calls, [])

    def test_strict_exposure_requires_input_schemas(self):
        session = Session({}, exposed=set(self.cases))
        descriptors = session.list_tools()
        descriptors[audit.PREFIX + "convert_rem"] = {}
        session.list_tools = lambda: descriptors
        result = audit.audit(session, self.cases, "4.69.0", exposure="read-only")
        self.assertEqual(result["reason"], "descriptor_schema_missing")
        self.assertEqual(session.calls, [])

    def test_strict_exposure_passes_without_invoking_mutations(self):
        cases = {name: self.cases[name] for name in ("inspect_project", "convert_rem")}
        for mode, mutations in (("read-only", set()), ("full", audit.MUTATIONS)):
            with self.subTest(mode=mode):
                session = Session({"convert_rem": {"css": "20px"}}, exposed=set(cases) | mutations)
                result = audit.audit(session, cases, "4.69.0", exposure=mode, assert_no_plugin_requests=True)
                self.assertEqual(result["status"], "passed")
                self.assertEqual(result["missing"], [])
                self.assertEqual(result["unexpected"], [])
                self.assertTrue(result["networkRequestsZeroSinceStartup"])
                self.assertEqual(session.calls, ["inspect_project", "convert_rem", "inspect_project"])

    def test_tool_errors_do_not_leak_result_content(self):
        session = Session({"inspect_migration": ValueError("/private/project")})
        result = audit.audit(session, self.cases, "4.69.0")
        self.assertEqual(result["tools"]["inspect_migration"]["status"], "FAIL")
        self.assertNotIn("/private/project", str(result))

    def test_explicit_project_path_scopes_all_advertised_calls(self):
        session = Session({"convert_rem": {"css": "20px"}, "inspect_app": {"findings": [], "partial": False}})
        descriptors = session.list_tools()
        for name in ("inspect_project", "inspect_app"):
            descriptors[audit.PREFIX + name]["inputSchema"]["properties"] = {"projectPath": {"type": "string"}}
        session.list_tools = lambda: descriptors
        path = "/test workspace"
        with patch.object(session, "call", wraps=session.call) as calls:
            result = audit.audit(session, self.cases, "4.69.0", project_path=path)
        for name, args in (call.args for call in calls.call_args_list):
            if name == audit.PREFIX + "convert_rem":
                self.assertNotIn("projectPath", args)
            else:
                self.assertEqual(args["projectPath"], path)
        self.assertEqual(session.calls.count("inspect_project"), 2)
        self.assertEqual(result["tools"]["inspect_app"]["status"], "PASS")
        self.assertNotIn(path, str(result))

    def test_target_project_error_is_not_reported_as_missing_counters(self):
        session = Session({"convert_rem": {"css": "20px"}})
        error = audit.McpToolError("taiga_ui_inspect_project", {
            "content": [{"type": "text", "text": "Unable to determine the target project: /private/workspace"}],
        })
        other_error = audit.McpToolError("taiga_ui_inspect_project", {
            "content": [{"type": "text", "text": "Other error in /private/workspace"}],
        })
        doctor = session.call(audit.PREFIX + "inspect_project", {"source": "app.ts"})
        for responses, reason in (
            ([error], "target_project_unresolved"),
            ([doctor, {"css": "20px"}, error], "final_target_project_unresolved"),
            ([other_error], "doctor_or_counters_unavailable"),
            ([doctor, {"css": "20px"}, other_error], "final_doctor_or_counters_unavailable"),
        ):
            with self.subTest(reason=reason), patch.object(session, "call", side_effect=responses):
                result = audit.audit(session, self.cases, "4.69.0")
                self.assertEqual(result["status"], "failed")
                self.assertEqual(result["reason"], reason)
                self.assertNotIn("/private/workspace", str(result))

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
