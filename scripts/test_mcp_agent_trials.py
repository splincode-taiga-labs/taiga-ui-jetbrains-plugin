import unittest

from agent_trials import ARMS, METRICS, schedule, summarize


class AgentTrialsTest(unittest.TestCase):
    def test_matched_success_and_failed_attempt_usage(self):
        rows = [dict(trial, context="same", firstPass=False, status="pass", **dict.fromkeys(METRICS, 1))
                for trial in schedule(2, 19)]
        self.assertEqual(len(rows), 48)
        self.assertEqual({row["arm"] for row in rows[:4]}, set(ARMS))
        failed = next(row for row in rows if row["arm"] == "candidate")
        failed.update(status="blocked", calls=13)
        result = summarize(rows)
        self.assertEqual(result["matchedSuccesses"], 11)
        self.assertEqual(result["candidate"]["meanPerAttempt"]["calls"], 2)
        self.assertEqual(result["candidate"]["matchedMedian"]["calls"], 1)
        for invalid in [rows[:-1], rows + rows[:1], [dict(rows[0], context="other"), *rows[1:]]]:
            with self.assertRaises(ValueError):
                summarize(invalid)
