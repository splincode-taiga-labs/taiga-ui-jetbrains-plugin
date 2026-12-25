"""Regression coverage for the read-only performance Gradle retry entry points."""
import unittest
from unittest.mock import Mock

from retry_release_build import main, run, TASKS

MAVEN_429 = (
    "Could not GET 'https://repo.maven.apache.org/maven2/org/apache/httpcomponents/httpcore/4.4.16/httpcore-4.4.16.jar'. "
    "Received status code 429 from server: Too Many Requests\nBUILD FAILED in 58s"
)
COMMANDS = {
    '--performance-benchmark': [
        './gradlew', 'test', '-PvalidationBenchmark', '-Djava.net.useSystemProxies=false',
        '--tests', '*testBenchmarkSelectHighlighting', '--tests', '*testBenchmarkDoctorApp',
        '--tests', '*testBenchmarkThousandComponents', '--stacktrace',
    ],
    '--performance-retention': [
        './gradlew', 'test', '--tests', '*testLeak*', '--rerun', '-Djava.net.useSystemProxies=false',
    ],
}


class PerformanceRetryTest(unittest.TestCase):
    def invoke(self, mode, responses):
        execute = Mock(side_effect=responses)
        sleep = Mock()
        result = main([mode], runner=lambda command: run(command, execute, sleep))
        self.assertTrue(all(call.args == (COMMANDS[mode],) for call in execute.call_args_list))
        return result, execute, sleep

    def test_exact_maven_failure_then_success(self):
        for mode in COMMANDS:
            with self.subTest(mode=mode):
                result, execute, sleep = self.invoke(mode, [(1, MAVEN_429), (0, 'BUILD SUCCESSFUL')])
                self.assertEqual(result, 0)
                self.assertEqual(execute.call_count, 2)
                sleep.assert_called_once_with(20)

    def test_exhausted_network_retries_fail_gate(self):
        for mode in COMMANDS:
            with self.subTest(mode=mode):
                result, execute, sleep = self.invoke(mode, [(1, MAVEN_429)] * 2 + [(4, MAVEN_429)])
                self.assertEqual(result, 4)
                self.assertEqual(execute.call_count, 3)
                self.assertEqual([call.args[0] for call in sleep.call_args_list], [20, 60])

    def test_permanent_failures_and_signals_are_not_retried(self):
        for mode in COMMANDS:
            for status, output in (
                (1, 'There were failing tests\nBUILD FAILED'),
                (1, MAVEN_429 + '\nThere were failing tests'),
                (1, MAVEN_429 + '\nCompilation failed'),
                (1, MAVEN_429.replace('429', '403')),
                (1, MAVEN_429.replace('repo.maven.apache.org', 'plugins.jetbrains.com')),
                (-15, MAVEN_429),
            ):
                with self.subTest(mode=mode, status=status, output=output):
                    result, execute, sleep = self.invoke(mode, [(status, output)])
                    self.assertEqual(result, 143 if status == -15 else status)
                    execute.assert_called_once()
                    sleep.assert_not_called()

    def test_release_and_performance_commands_remain_allowlisted(self):
        runner = Mock(return_value=0)
        release = ['./gradlew', *TASKS, '-PpluginVersion=0.20.0', '-PmarketplaceChannel=default']
        self.assertEqual(main(release, runner), 0)
        runner.assert_called_once_with(release)
        runner.reset_mock()
        for command in (
            ['--performance-benchmark', 'publishPlugin'],
            ['--performance-retention', '--tests', '*'],
            ['./gradlew', 'publishPlugin'],
            [*release, 'publishPlugin'],
        ):
            with self.subTest(command=command), self.assertRaises(SystemExit):
                main(command, runner)
        runner.assert_not_called()


if __name__ == '__main__':
    unittest.main()
