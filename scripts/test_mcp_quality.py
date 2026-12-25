import unittest

from agent_trials import COUNTS, FLAGS, METRICS, schedule, summarize


class QualityTest(unittest.TestCase):
    def trials(self, repeats=5):
        return [dict(row, context=row["task"], firstPass=True, status="pass",
                     quality=dict(dict.fromkeys(COUNTS, 0), **dict.fromkeys(FLAGS, True)),
                     **dict.fromkeys(METRICS, 1 if row["arm"] == "candidate" else 2))
                for row in schedule(repeats, 19)]

    def test_require_complete_trials_and_count_failed_attempts(self):
        self.assertEqual(summarize(self.trials(4))["quality"]["status"], "BLOCKED")
        rows = self.trials()
        self.assertEqual(summarize(rows)["quality"]["status"], "PASS")
        candidate = next(r for r in rows if r["arm"] == "candidate")
        candidate.update(status="fail", firstPass=False)
        candidate["quality"].update(runtime=False, repairs=2, wrongBindings=1)
        result = summarize(rows)["quality"]
        self.assertEqual(result["status"], "FAIL")
        self.assertEqual(result["candidate"]["totals"]["repairs"], 2)
        candidate.update(status="blocked")
        self.assertEqual(summarize(rows)["quality"]["status"], "BLOCKED")

    def test_improvement_on_one_task_cannot_hide_regression_on_another(self):
        rows = self.trials()
        # The baseline fails a Tree binding; the candidate fixes it but
        # introduces a wrong binding in Select. Both still compile/run,
        # since those controls alone do not prove the requested behavior.
        for task, arm in (("tree", "baseline"), ("select", "candidate")):
            row = next(r for r in rows if r["task"] == task and r["arm"] == arm)
            row.update(status="fail", firstPass=False)
            row["quality"]["wrongBindings"] = 1

        result = summarize(rows)["quality"]
        self.assertEqual(result["status"], "FAIL")
        self.assertTrue(result["checks"]["failureRate"])
        self.assertFalse(result["checks"]["taskFailureRate"])
        self.assertEqual(result["taskFailures"]["select"], {"baseline": 0, "candidate": 1})
        self.assertEqual(result["taskFailures"]["tree"], {"baseline": 1, "candidate": 0})
        self.assertTrue(all(value for key, value in result["checks"].items()
                            if key != "taskFailureRate"))

        # Repair Select; the Tree improvement is now a genuine gain.
        select = next(r for r in rows if r["task"] == "select"
                      and r["arm"] == "candidate" and r["status"] == "fail")
        select.update(status="pass", firstPass=True)
        select["quality"]["wrongBindings"] = 0
        self.assertEqual(summarize(rows)["quality"]["status"], "PASS")

    def test_reject_contradictory_or_untrusted_data(self):
        for field, value in (("fabricatedApis", 1), ("runtime", 1), ("prompt", "untrusted"), ("repairs", -1)):
            rows = self.trials()
            rows[0]["quality"][field] = value
            with self.assertRaises(ValueError):
                summarize(rows)
