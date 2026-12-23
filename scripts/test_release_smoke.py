import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from zipfile import ZipFile


SCRIPT = Path(__file__).with_name('smoke_distribution.sh').resolve()


class ReleaseSmokeTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.archive = self.root / 'build/distributions/plugin-signed.zip'
        self.archive.parent.mkdir(parents=True)
        with ZipFile(self.archive, 'w') as archive:
            archive.writestr('plugin/lib/plugin.jar', 'fixture')

    def launcher(self, directory, body='exit 42'):
        path = self.root / directory / 'bin/inspect.sh'
        path.parent.mkdir(parents=True)
        path.write_text(body)

    def smoke(self, *args):
        return subprocess.run(
            ['bash', str(SCRIPT), *args], cwd=self.root, capture_output=True, text=True,
            env={**os.environ, 'GRADLE_USER_HOME': str(self.root / 'gradle home')},
        )

    def test_prefers_latest_local_webstorm_without_gradle_cache(self):
        self.launcher('.intellijPlatform/ides/WS-2026.2')
        self.launcher('.intellijPlatform/ides/WS-2026.10', """
            mkdir -p "$3"
            echo 'Review this Taiga UI migration TODO' > "$3/TaigaV5MigrationTodo.xml"
        """)
        result = self.smoke()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn('WS-2026.10', result.stdout)

    def test_gradle_fallback_preserves_launcher_failure(self):
        self.launcher('gradle home/caches/transforms/WebStorm-2026.3')
        result = self.smoke(str(self.archive))
        self.assertEqual(result.returncode, 42)
        self.assertIn('status 42', result.stderr)

    def test_other_ide_is_not_webstorm(self):
        self.launcher('.intellijPlatform/ides/IU-2026.3')
        result = self.smoke()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('WebStorm bin/inspect.sh not found', result.stderr)

    def test_success_without_expected_finding_still_fails(self):
        self.launcher('.intellijPlatform/ides/WS-2026.3', 'exit 0')
        result = self.smoke()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('finding missing', result.stderr)
