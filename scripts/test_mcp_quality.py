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

    def test_reject_contradictory_or_untrusted_data(self):
        for field, value in (("fabricatedApis", 1), ("runtime", 1), ("prompt", "untrusted"), ("repairs", -1)):
            rows = self.trials()
            rows[0]["quality"][field] = value
            with self.assertRaises(ValueError):
                summarize(rows)
