import json
import tempfile
import unittest
from pathlib import Path
from subprocess import CompletedProcess
from unittest.mock import patch

from installed_consumers import CASES, HELPERS, audit


class ConsumerTest(unittest.TestCase):
    def test_matrix_requires_real_coverage_and_no_writes(self):
        with tempfile.TemporaryDirectory() as directory, patch("installed_consumers.subprocess.run") as run:
            root = Path(directory).resolve()
            for case, flags in CASES.items():
                (root / case).mkdir()
                report = dict(status="clean", partial=False, analyzed=1, skipped=[], findings=[],
                              integrations={k: "1.0.0" if flag else None for k, flag in zip(HELPERS, flags)})
                run.return_value = CompletedProcess([], 0, json.dumps(report))
                result = audit("taiga", root, case)
                self.assertEqual(list(result["runtime"].values()),
                                 ["unverified" if flag else "skipped" for flag in flags])
                self.assertEqual(run.call_args.args[0], ["taiga", "--offline", "--project", str(root / case),
                                                        "templates", "--json"])
            for change in (dict(analyzed=0), dict(partial=True), dict(integrations=dict(playwright="1", webmcp=None))):
                run.return_value = CompletedProcess([], 0, json.dumps(dict(report, **change)))
                with self.assertRaises(ValueError):
                    audit("taiga", root, "sibling-only")

            def mutate(*args, **kwargs):
                (root / "neither" / "app.ts").write_text("unexpected")
                return CompletedProcess([], 0, json.dumps(report))

            run.side_effect = mutate
            with self.assertRaisesRegex(ValueError, "files changed"):
                audit("taiga", root, "neither")
