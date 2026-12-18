import unittest
from unittest.mock import Mock

from mcp_client import McpToolError
from mcp_nx import NEW, SAVED, check_nx
from mcp_router import RouterSmokeSession


def error(tool, text):
    return McpToolError(tool, {"content": [{"type": "text", "text": text}]})


class NxSmokeTest(unittest.TestCase):
    def setUp(self):
        self.fresh = {"cli": "nx", "revision": "a" * 64,
                      "updateArguments": ["migrate", "@taiga-ui/cdk@5", "--interactive=false"],
                      "runGeneratedPlanArguments": ["migrate", "--run-migrations=migrations.json"]}
        self.saved = {"revision": "b" * 64,
                      "steps": [{"package": "@taiga-ui/cdk", "name": "updateToV5", "version": "5.0.0"}]}
        self.controls = [
            error(NEW, "Install the workspace dependencies first. The local nx CLI is required."),
            error(SAVED, "No existing migrations.json was found in this Nx workspace."),
            error(NEW, "This workspace already has a migrations.json file."),
        ]

    def test_direct_distinguishes_unavailable_from_success(self):
        session = Mock()
        session.call.side_effect = [self.fresh, self.saved, *self.controls]
        self.assertEqual(check_nx(session, False), {
            "fresh": "PASS", "saved": "PASS", "local_nx_cli_missing": "UNAVAILABLE",
            "saved_nx_migration_plan_missing": "UNAVAILABLE", "new_migration_requires_no_saved_plan": "UNAVAILABLE",
        })
        self.assertEqual([call.args for call in session.call.call_args_list], [
            (NEW, {"directory": "nx/fresh"}), (SAVED, {"directory": "nx/saved"}),
            (NEW, {"directory": "nx/missing"}), (SAVED, {"directory": "nx/fresh"}),
            (NEW, {"directory": "nx/saved"}),
        ])

    def test_rejects_bad_evidence_and_unexpected_control_outcomes(self):
        for responses in [
            [self.controls[0]], [{**self.fresh, "cli": "ng"}, self.saved],
            [self.fresh, {**self.saved, "steps": []}], [self.fresh, {**self.saved, "revision": ""}],
            [self.fresh, self.saved, self.fresh], [self.fresh, self.saved, error(NEW, "unexpected")],
        ]:
            session = Mock()
            session.call.side_effect = responses
            with self.subTest(responses=responses), self.assertRaises(ValueError):
                check_nx(session, False)

    def test_router_only_exercises_both_inspections(self):
        session = Mock()
        session.call.side_effect = [self.fresh, self.saved]
        router = RouterSmokeSession(session, {})
        self.assertEqual(check_nx(router, True)["negativeControls"], "NOT_RUN")
        self.assertEqual(router.called, {NEW, SAVED})
