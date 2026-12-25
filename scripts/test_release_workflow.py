"""Exercise the final publication check without GitHub or Marketplace credentials."""
import os
from pathlib import Path
import subprocess
import tempfile
from textwrap import dedent
import unittest


WORKFLOW = (Path(__file__).resolve().parents[1] / '.github/workflows/release.yml').read_text()


class ReleaseWorkflowTest(unittest.TestCase):
    def test_recovery_has_no_optional_label_dependency(self):
        self.assertNotIn('release-label.yml', WORKFLOW)
        self.assertIn('    release:\n        needs: plan\n', WORKFLOW)
        self.assertIn('    publish:\n        needs: [plan, release]\n', WORKFLOW)
        self.assertIn('outcome: ${{ steps.upload.outcome }}', WORKFLOW)

    def test_publication_requires_all_results(self):
        guard = WORKFLOW.split('\n    publication:\n', 1)[1]
        self.assertIn('!cancelled()', guard)
        self.assertIn("needs.plan.outputs.publish == 'true'", guard)
        self.assertIn("needs.plan.outputs.version != ''", guard)
        script = dedent(guard.split('run: |\n', 1)[1])
        with tempfile.TemporaryDirectory() as directory:
            summary = Path(directory) / 'summary'
            env = dict(os.environ, VERSION='0.19.0', GITHUB_STEP_SUMMARY=str(summary),
                       VERIFY='success', PUBLISH='success', UPLOAD='success')
            for key in ('VERIFY', 'PUBLISH', 'UPLOAD'):
                for value in ('skipped', 'failure', 'cancelled', ''):
                    with self.subTest(key=key, value=value):
                        result = subprocess.run(['bash', '-eu', '-c', script], env={**env, key: value},
                                                capture_output=True, text=True)
                        self.assertEqual(result.returncode, 1)
                        self.assertIn('::error::v0.19.0 incomplete', result.stdout)
            self.assertFalse(summary.exists())
            subprocess.run(['bash', '-eu', '-c', script], env=env, check=True)
            self.assertIn('accepted by Marketplace', summary.read_text())
