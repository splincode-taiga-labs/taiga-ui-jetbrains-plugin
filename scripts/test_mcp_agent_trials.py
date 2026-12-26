import unittest

from agent_trials import ARMS, COUNTS, FLAGS, METRICS, schedule, summarize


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

    def test_quality_gate_counts_failed_attempts(self):
        rows = []
        for trial in schedule(5, 42):
            usage = dict.fromkeys(METRICS, 1)
            if trial["arm"] != "candidate":
                usage.update(input=2, output=2, cacheRead=2, cacheWrite=2)
            rows.append(dict(trial, context=trial["task"], firstPass=True, status="pass",
                             quality={**dict.fromkeys(COUNTS, 0), **dict.fromkeys(FLAGS, True)}, **usage))

        # One failed candidate out of 30 is still above the 95% compile target.
        # Baseline also fails runtime in the same block, so there is no paired regression.
        candidate = next(row for row in rows if row["arm"] == "candidate")
        baseline = next(row for row in rows if row["task"] == candidate["task"]
                        and row["repeat"] == candidate["repeat"] and row["arm"] == "baseline")
        candidate.update(status="fail", firstPass=False)
        candidate["quality"].update(compiled=False, runtime=False)
        baseline.update(status="fail", firstPass=False)
        baseline["quality"]["runtime"] = False
        control = summarize(rows, expected_repeats=5)["quality"]
        self.assertEqual(control["status"], "PASS")
        self.assertGreaterEqual(control["candidate"]["rates"]["compiled"], .95)

        with self.subTest("fabricated API"):
            candidate["quality"]["fabricatedApis"] = 1
            result = summarize(rows, expected_repeats=5)["quality"]
            self.assertEqual(result["status"], "FAIL")
            self.assertFalse(result["checks"]["fabricatedApis"])
            self.assertTrue(all(value for key, value in result["checks"].items() if key != "fabricatedApis"))
            self.assertEqual(result["candidate"]["totals"]["fabricatedApis"], 1)

        # A second failure violates the no-increase requirement independently
        # of compilation, runtime and token savings.
        with self.subTest("increased failures"):
            candidate["quality"]["fabricatedApis"] = 0
            second = next(row for row in rows if row["arm"] == "candidate" and row is not candidate)
            second.update(status="fail", firstPass=False)
            second["quality"]["wrongBindings"] = 1
            result = summarize(rows, expected_repeats=5)["quality"]
            self.assertEqual(result["status"], "FAIL")
            self.assertFalse(result["checks"]["failureRate"])
            self.assertFalse(result["checks"]["taskFailureRate"])
            self.assertTrue(all(value for key, value in result["checks"].items()
                                if key not in ("failureRate", "taskFailureRate")))

    def test_missing_provider_usage_blocks_token_savings(self):
        rows = [dict(trial, context=trial["task"], firstPass=True, status="pass",
                     quality={**dict.fromkeys(COUNTS, 0), **dict.fromkeys(FLAGS, True)},
                     **dict.fromkeys(METRICS, 1)) for trial in schedule(5, 42)]
        for row in rows:
            row.update(input=1 if row["arm"] == "candidate" else 2,
                       output=1 if row["arm"] == "candidate" else 2, cacheRead=0, cacheWrite=0)
        control = summarize(rows)
        self.assertEqual(control["quality"]["status"], "PASS")
        self.assertEqual(control["tasks"]["select"]["tokensRatio"], .5)
        for arm in ("baseline", "candidate"):
            with self.subTest(arm=arm):
                incomplete = [dict(row, input=0, output=0) if row["arm"] == arm
                              and row["task"] == "select" and row["repeat"] == 0 else row for row in rows]
                result = summarize(incomplete)
                self.assertEqual(result["quality"]["status"], "BLOCKED")
                self.assertIsNone(result["tasks"]["select"]["tokensRatio"])
                self.assertIsNone(result["tasks"]["select"]["tokensRatio95CI"])
                self.assertEqual(result["tasks"]["select"]["callsRatio"], 1)
                self.assertEqual(result["tasks"]["tree"]["tokensRatio"], .5)
        no_candidate_usage = [dict(row, input=0, output=0) if row["arm"] == "candidate" else row for row in rows]
        result = summarize(no_candidate_usage)
        self.assertEqual(result["quality"]["status"], "BLOCKED")
        self.assertIsNone(result["tasks"]["select"]["tokensRatio"])

        # Failed attempts count toward the total cost, even though excluded from paired success ratios.
        failed = [dict(row, status="fail", firstPass=False) if row["task"] == "select"
                  and row["repeat"] == 0 and row["arm"] in ("baseline", "candidate") else row for row in rows]
        self.assertEqual(summarize(failed)["quality"]["status"], "PASS")
        missing_failure = [dict(row, input=0, output=0) if row["status"] == "fail"
                           and row["arm"] == "candidate" else row for row in failed]
        result = summarize(missing_failure)
        self.assertEqual(result["quality"]["status"], "BLOCKED")
        self.assertEqual(result["tasks"]["select"]["tokensRatio"], .5)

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
