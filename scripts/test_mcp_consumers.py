import json
import os
import tempfile
import unittest
from pathlib import Path
from subprocess import CompletedProcess
from unittest.mock import patch

from installed_consumers import CASES, HELPERS, audit, snapshot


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

    @unittest.skipIf(os.name == "nt", "Fixture uses a POSIX executable launcher")
    def test_matrix_rejects_directory_changes_from_candidate_cli(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory).resolve()
            app = root / "neither"
            app.mkdir()
            (app / "old-empty").mkdir()
            cli = root / "taiga"
            report = dict(status="clean", partial=False, analyzed=1, skipped=[], findings=[],
                          integrations=dict.fromkeys(HELPERS))
            cli.write_text(
                "#!/usr/bin/env python3\n"
                "from pathlib import Path\n"
                "import sys\n"
                "app = Path(sys.argv[sys.argv.index('--project') + 1])\n"
                "(app / 'old-empty').rename(app / 'new-empty')\n"
                f"print({json.dumps(report)!r})\n"
            )
            cli.chmod(0o755)
            with self.assertRaisesRegex(ValueError, "Consumer files changed"):
                audit(cli, root, "neither")

    def test_snapshot_rejects_incomplete_walk(self):
        with tempfile.TemporaryDirectory() as directory:
            app = Path(directory).resolve() / "consumer"
            app.mkdir()
            self.assertEqual(snapshot(app), {})
            with patch("installed_consumers.os.walk") as walk:
                def inaccessible(root, *, onerror=None):
                    if onerror:
                        onerror(PermissionError("unreadable directory"))
                    return iter(())

                walk.side_effect = inaccessible
                with self.assertRaises(PermissionError):
                    snapshot(app)

    def test_snapshot_rejects_missing_root(self):
        with tempfile.TemporaryDirectory() as directory:
            app = Path(directory).resolve() / "consumer"
            with self.assertRaisesRegex(ValueError, "Missing or redirected consumer"):
                snapshot(app)

    def test_directory_snapshot_tracks_empty_entries_but_ignores_metadata(self):
        with tempfile.TemporaryDirectory() as directory:
            app = Path(directory).resolve()
            original = snapshot(app)
            for excluded in (".git", ".idea", "node_modules"):
                (app / excluded).mkdir()
            self.assertEqual(original, snapshot(app))
            (app / "empty").mkdir()
            self.assertNotEqual(original, snapshot(app))
            (app / "empty").rmdir()
            self.assertEqual(original, snapshot(app))
