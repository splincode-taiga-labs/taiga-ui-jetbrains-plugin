import unittest

from agent_call_profile import profile


def event(**changes):
    return dict(
        {
            "tool": "taiga_ui_get_examples",
            "transport": "direct",
            "outcome": "ok",
            "connection": "conn-a",
            "app": "app-a",
            "evidenceRevision": "rev-a",
            "request": "request-a",
        },
        **changes,
    )


class CallProfileTest(unittest.TestCase):
    def test_only_exact_same_transport_attempts_are_raw_repeats(self):
        result = profile([event(outcome="failed"), event(), event(transport="router"), event()])
        self.assertEqual(result["calls"], 4)
        self.assertEqual(result["taigaCalls"], 4)
        self.assertEqual(result["repeatedCalls"], 2)
        self.assertEqual(result["repeatedSuccessfulTaigaLookups"], 2)
        self.assertEqual(result["byTransport"], {"direct": 3, "router": 1})
        self.assertEqual(result["byOutcome"], {"failed": 1, "ok": 3})

    def test_scope_and_revision_changes_are_not_repeats(self):
        result = profile([
            event(), event(connection="conn-b"), event(app="app-b"),
            event(evidenceRevision="rev-b"), event(request="request-b")
        ])
        self.assertEqual(result["repeatedCalls"], 0)
        self.assertEqual(result["repeatedSuccessfulTaigaLookups"], 0)

    def test_unverified_lookups_generic_tools_and_missing_identity_do_not_claim_reuse(self):
        result = profile([
            event(outcome="unverified"), event(outcome="blocked"), event(),
            event(request=None), event(request=None),
            event(tool="read_file", transport="other"), event(tool="read_file", transport="other")
        ])
        self.assertEqual(result["taigaCalls"], 5)
        self.assertEqual(result["missingIdentityCalls"], 2)
        self.assertEqual(result["repeatedCalls"], 3)
        self.assertEqual(result["repeatedSuccessfulTaigaLookups"], 0)
        self.assertNotIn("request-a", str(result))
        self.assertNotIn("read_file", str(result))

    def test_invalid_or_empty_input_is_not_a_zero_cost_run(self):
        for events in [[], [event(transport="unknown")], [event(evidenceRevision="")], [[]]]:
            with self.assertRaises(ValueError):
                profile(events)
