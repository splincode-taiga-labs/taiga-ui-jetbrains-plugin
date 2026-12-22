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

    def test_partial_matrix_and_context_drift_cannot_claim_savings(self):
        rows = [dict(trial, context=trial["task"], firstPass=True, status="pass", **dict.fromkeys(METRICS, 0))
                for trial in schedule(2, 1)]
        with self.assertRaises(ValueError):
            summarize(rows[4:])
        with self.assertRaises(ValueError):
            summarize([dict(r, context="other") if r["repeat"] else r for r in rows])
        for row in rows:
            if row["task"] == "tree":
                row.update(calls=2 if row["arm"] == "candidate" else 4, ms=50 + row["repeat"])
        result = summarize(rows)["tasks"]
        self.assertIsNone(result["select"]["tokensRatio"])
        self.assertEqual(result["tree"]["callsRatio"], 0.5)
        self.assertEqual(result["tree"]["candidate"]["p95MsAllAttempts"], 51)
        self.assertEqual(result["tree"]["candidate"]["medianMsAllAttempts"], 50.5)
        self.assertEqual(result["tree"]["candidate"]["medianAbsoluteDeviationMs"], .5)

    def test_explicit_schedule_size_rejects_an_entire_missing_final_round(self):
        rows = [dict(trial, context=trial["task"], firstPass=True, status="pass", **dict.fromkeys(METRICS, 1))
                for trial in schedule(3, 13)]
        self.assertEqual(summarize(rows, expected_repeats=3)["blocks"], 18)
        with self.assertRaisesRegex(ValueError, "Expected 3 repetitions, received 2"):
            summarize(rows[:-24], expected_repeats=3)

    def test_uncertainty_preserves_matched_pairs_and_excludes_blocked_runs_from_cost_ratio(self):
        rows = [dict(trial, context=trial["task"], firstPass=False, status="pass", **dict.fromkeys(METRICS, 0))
                for trial in schedule(11, 13)]
        for row in rows:
            if row["task"] == "tree":
                repeat = row["repeat"] + 1
                if row["arm"] == "candidate":
                    row.update(calls=repeat, status="blocked" if repeat == 11 else "pass")
                else:
                    row.update(calls=2 * repeat)
        tree = summarize(rows)["tasks"]["tree"]
        self.assertEqual(tree["matched"], 10)
        self.assertEqual(tree["callsRatio95CI"], [0.5, 0.5])
        self.assertIsNone(tree["tokensRatio95CI"])
        self.assertEqual(tree["candidate"]["outcomes"]["blocked"], 1)
        low, high = tree["candidate"]["finalPassRate95CI"]
        self.assertLess(low, 10 / 11)
        self.assertGreater(high, 10 / 11)
        self.assertIsNone(summarize([r for r in rows if r["repeat"] < 2])["tasks"]["tree"]["callsRatio95CI"])
