import unittest
from unittest.mock import Mock

from release_state import advance, choose, minor
from retry_release_build import run


class ReleasePlanTest(unittest.TestCase):
    def test_automatic_version_bumps_minor_not_patch(self):
        self.assertEqual(minor('v0.14.2'), '0.15.0')
        for invalid in ('v0.14.2-beta', '0.14.2', 'v0.014.0'):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                minor(invalid)

    def test_choose_latest_verified_candidate_without_releasing_old_or_failed_commits(self):
        runs = [
            dict(id=80, head_sha='older', conclusion='success'),
            dict(id=91, head_sha='newest', conclusion='success'),
            dict(id=95, head_sha='newest', conclusion='failure'),
            dict(id=82, head_sha='other', conclusion='success'),
            dict(id=99, head_sha='running', conclusion=None),
        ]
        self.assertEqual(choose(['running', 'newest', 'older'], runs), 'older')
        self.assertIsNone(choose(['running', 'newest'], runs))
        self.assertIsNone(choose([], runs))

    def test_recovery_never_replays_an_attempted_upload(self):
        self.assertEqual(advance('ready'), 'upload')
        with self.assertRaisesRegex(ValueError, 'unknown'):
            advance('attempted')
        self.assertEqual(advance('attempted', confirmed=True), 'finalize')
        self.assertEqual(advance('accepted'), 'finalize')
        with self.assertRaisesRegex(ValueError, 'No previous'):
            advance('ready', confirmed=True)


class ReleaseBuildRetryTest(unittest.TestCase):
    command = ['./gradlew', 'check']
    maven_error = (
        "Could not GET 'https://repo.maven.apache.org/maven2/group/artifact/version/artifact.pom'. "
        'Received status code 429 from server: Too Many Requests\nBUILD FAILED'
    )

    def test_retry_recovers(self):
        execute = Mock(side_effect=[(1, self.maven_error), (0, 'BUILD SUCCESSFUL')])
        sleep = Mock()
        self.assertEqual(run(self.command, execute, sleep), 0)
        sleep.assert_called_once_with(20)

    def test_exhaustion_preserves_failure(self):
        execute = Mock(side_effect=[(1, self.maven_error)] * 2 + [(4, self.maven_error)])
        sleep = Mock()
        self.assertEqual(run(self.command, execute, sleep), 4)
        self.assertEqual([call.args[0] for call in sleep.call_args_list], [20, 60])

    def test_does_not_retry_non_maven_or_permanent_failures(self):
        for output in (
            'There were failing tests\nBUILD FAILED',
            self.maven_error + '\nCompilation failed',
            self.maven_error.replace('429', '403'),
            self.maven_error.replace('repo.maven.apache.org', 'plugins.jetbrains.com'),
            self.maven_error.replace('BUILD FAILED', ''),
        ):
            with self.subTest(output=output):
                execute = Mock(return_value=(1, output))
                sleep = Mock()
                self.assertEqual(run(self.command, execute, sleep), 1)
                execute.assert_called_once_with(self.command)
                sleep.assert_not_called()

    def test_does_not_swallow_signal(self):
        sleep = Mock()
        self.assertEqual(run(self.command, Mock(return_value=(-15, self.maven_error)), sleep), 143)
        sleep.assert_not_called()


if __name__ == '__main__':
    unittest.main()
