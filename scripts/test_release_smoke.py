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

    def smoke(self, *args, version=""):
        return subprocess.run(
            ['bash', str(SCRIPT), *args], cwd=self.root, capture_output=True, text=True,
            env={**os.environ, 'WEBSTORM_VERSION': version, 'GRADLE_USER_HOME': str(self.root / 'gradle home')},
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

    def test_pinned_version_runs_the_requested_ide_with_unsigned_zip(self):
        self.launcher('.intellijPlatform/ides/WS-2026.3')
        self.launcher('.intellijPlatform/ides/WS-2026.2', """
            plugins=${JAVA_TOOL_OPTIONS#*-Didea.plugins.path=}
            test -f "${plugins%% *}/plugin/lib/plugin.jar" || exit 43
            mkdir -p "$3"
            echo 'Review this Taiga UI migration TODO' > "$3/TaigaV5MigrationTodo.xml"
        """)
        unsigned = self.archive.rename(self.archive.with_name('plugin.zip'))
        result = self.smoke(str(unsigned), version='2026.2')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn('WS-2026.2/', result.stdout)

    def test_missing_pinned_version_never_uses_another_ide(self):
        self.launcher('.intellijPlatform/ides/WS-2026.3', 'exit 0')
        result = self.smoke(version='2026.2')
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('Missing WebStorm launcher', result.stderr)
