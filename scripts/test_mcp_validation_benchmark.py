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
        report = dict(scenario=scenario, fixture=1, files=1, findings=8, taiga="4.93.0",
                      ide="WS", java="21", os="Linux", arch="x86_64", firstUs=5000,
                      repeatsUs=list(range(12000, 0, -1000)))
        (directory / f"{scenario}.json").write_text(json.dumps(report | changes), encoding="utf-8")

    def test_first_is_separate_and_repeats_use_nearest_rank(self):
        self.assertIn("2.500 (-50.0%) | 6.000 (+0.0%) | 12.000 (+0.0%)", summary(self.root, self.before))

    def test_incomplete_or_incomparable_work_is_rejected(self):
        for changes in [dict(files=2), dict(ide="different"), dict(findings=0), dict(fixture=2),
                        dict(repeatsUs=[10]), dict(firstUs=-1)]:
            with self.subTest(changes=changes), self.assertRaises(ValueError):
                self.write(self.root, "doctor", **changes)
                summary(self.root, self.before)
