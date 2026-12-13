import json
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from validation_benchmark import summary


class ValidationBenchmarkTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.before = self.root / "before"
        self.before.mkdir()
        for directory, first in [(self.before, 5000), (self.root, 2500)]:
            for scenario in ("editor", "doctor"):
                self.write(directory, scenario, firstUs=first)

    def write(self, directory, scenario, **changes):
        report = dict(scenario=scenario, fixture=2, files=1, findings=8, taiga="4.93.0",
                      ide="WS", java="21", os="Linux", arch="x86_64", firstUs=5000,
                      processors=4, cpuUs=[5000] + [13000] * 12,
                      heapBytes=[2**20] * 12 + [2**21], rssBytes=[2**22] * 13,
                      repeatsUs=list(range(12000, 0, -1000)))
        (directory / f"{scenario}.json").write_text(json.dumps(report | changes), encoding="utf-8")

    def test_first_is_separate_and_repeats_use_nearest_rank(self):
        self.assertIn("2.500 (-50.0%) | 6.000 (+0.0%) | 12.000 (+0.0%)", summary(self.root, self.before))

    def test_incomplete_or_incomparable_work_is_rejected(self):
        for changes in [dict(files=2), dict(ide="different"), dict(findings=0), dict(fixture=3),
                        dict(repeatsUs=[10]), dict(firstUs=-1)]:
            with self.subTest(changes=changes), self.assertRaises(ValueError):
                self.write(self.root, "doctor", **changes)
                summary(self.root, self.before)

    def test_load_comparison_requires_both_complete_runs(self):
        self.write(self.root, "angular-1000", files=2000, findings=40)
        with self.assertRaises(FileNotFoundError):
            summary(self.root, self.before, load_test=True)
        self.write(self.before, "angular-1000", files=2000, findings=40)
        self.assertIn("angular-1000 | 4.93.0 | 2000 | 40", summary(self.root, self.before, load_test=True))
        for directory in (self.root, self.before):
            self.write(directory, "angular-1000", files=500, findings=10)
        with self.assertRaisesRegex(ValueError, "coverage"):
            summary(self.root, self.before, load_test=True)

    def test_usage_is_time_weighted_and_memory_includes_the_first_call(self):
        self.write(self.before, "editor", cpuUs=[0] * 13, heapBytes=[2**22] + [2**20] * 12)
        result = summary(self.root, self.before)
        self.assertIn("5.000 (base 0) | 13.000 (base 0) | 2.000 (base 0) | 2.000 (-50.0%)", result)

    def test_invalid_or_incompatible_resource_samples_are_rejected(self):
        for changes in [dict(cpuUs=[-1] * 13), dict(heapBytes=[100]), dict(rssBytes=[]), dict(processors=8)]:
            with self.subTest(changes=changes), self.assertRaises(ValueError):
                self.write(self.root, "doctor", **changes)
                summary(self.root, self.before)

    def test_unavailable_rss_is_not_reported_as_zero(self):
        for scenario in ("editor", "doctor"):
            self.write(self.root, scenario, os="Mac OS X", rssBytes=[])
        self.assertIn("| n/a |", summary(self.root))
