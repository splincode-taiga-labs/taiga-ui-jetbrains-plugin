"""Exercise the final publication check without GitHub or Marketplace credentials."""
import os
from pathlib import Path
import subprocess
import tempfile
from textwrap import dedent
import unittest


WORKFLOW = (Path(__file__).resolve().parents[1] / '.github/workflows/release.yml').read_text()


CLOCK_WORKFLOW = (Path(__file__).resolve().parents[1] / '.github/workflows/release-clock.yml').read_text()
def yaml_block(source, marker):
    lines = source.splitlines()
    for start, line in enumerate(lines):
        if line.strip() != marker:
            continue
        indent = len(line) - len(line.lstrip())
        end = next((index for index in range(start + 1, len(lines))
                    if lines[index].strip() and len(lines[index]) - len(lines[index].lstrip()) <= indent),
                   len(lines))
        return dedent('\n'.join(lines[start + 1:end])) + '\n'
    raise AssertionError(f'Workflow marker not found: {marker}')


PLAN_SCRIPT = yaml_block(yaml_block(WORKFLOW, 'plan:'), 'run: |')
CLOCK_SCRIPT = yaml_block(CLOCK_WORKFLOW, 'run: |')

# Run the actual workflow commands with real GNU date timezone conversion but no network or publication.
COMMANDS = """
date() {
    if [[ "$1" == -d ]]; then
        command date "$@"
    else
        command date -d "$TEST_NOW" "$@"
    fi
}
gh() {
    echo "$*" >> "$TEST_CALLS"
    case "$*" in
        *releases/latest*) echo "$TEST_PUBLISHED" ;;
        *contents/.github/release-date*) printf '%s' "$TEST_CLOCK_DATE" | base64 ;;
        *) ;;
    esac
}
python3() {
    echo "$*" >> "$TEST_CALLS"
    echo 'version=0.20.0' >> "$GITHUB_OUTPUT"
}
"""


class ReleaseWindowTest(unittest.TestCase):
    def execute(self, script, now, event='schedule', daily='true', plan_only='false',
                published='2026-12-24T05:00:00Z', clock_date='2026-12-25'):
        with tempfile.TemporaryDirectory() as directory:
            calls = Path(directory) / 'calls'
            output = Path(directory) / 'output'
            calls.touch()
            output.touch()
            env = dict(os.environ, TEST_NOW=now, TEST_CALLS=str(calls), TEST_PUBLISHED=published,
                       TEST_CLOCK_DATE=clock_date, GITHUB_OUTPUT=str(output), GITHUB_EVENT_NAME=event,
                       GITHUB_REPOSITORY='owner/repo', GITHUB_SHA='a' * 40, DAILY=daily,
                       PUBLISH_ENABLED='true', PLAN_ONLY=plan_only, TZ='Europe/Moscow')
            result = subprocess.run(['bash', '-c', COMMANDS + script], env=env, capture_output=True, text=True)
            return result, calls.read_text(), output.read_text()

    def test_schedule_uses_weekday_crons(self):
        for cron in ('0 3 * * 1-5', '37 3,6 * * 1-5'):
            self.assertIn(f"cron: '{cron}'", WORKFLOW)
        self.assertIn("DAILY: ${{ github.event_name == 'schedule' || inputs.daily }}", WORKFLOW)

    def test_automatic_runs_skip_moscow_weekends_before_api_or_plan(self):
        for now in ('2026-12-25T21:00:00Z', '2026-12-26T03:00:00Z', '2026-12-27T18:00:00Z'):
            for event in ('schedule', 'workflow_dispatch'):
                with self.subTest(now=now, event=event):
                    result, calls, output = self.execute(PLAN_SCRIPT, now, event)
                    self.assertEqual(result.returncode, 0, result.stderr)
                    self.assertEqual(calls, '')
                    self.assertEqual(output, '')

    def test_weekday_release_and_deduplication(self):
        for now in ('2026-12-25T03:00:00Z', '2026-12-28T03:37:00Z'):
            result, calls, output = self.execute(PLAN_SCRIPT, now)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn('scripts/release_state.py plan', calls)
            self.assertIn('publish=true', output)
        result, calls, output = self.execute(PLAN_SCRIPT, '2026-12-25T06:37:00Z',
                                             published='2026-12-24T21:00:00Z')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn('releases/latest', calls)
        self.assertNotIn('scripts/release_state.py plan', calls)
        self.assertEqual(output, '')
        result, calls, output = self.execute(PLAN_SCRIPT, '2026-12-27T21:00:00Z')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(calls, '')
        self.assertEqual(output, '')

    def test_manual_release_and_dry_run_are_available_on_weekends(self):
        for event, plan_only in (('workflow_dispatch', 'false'), ('workflow_dispatch', 'true'),
                                 ('pull_request', '')):
            with self.subTest(event=event, plan_only=plan_only):
                result, calls, output = self.execute(PLAN_SCRIPT, '2026-12-26T03:00:00Z',
                                                     event, 'false', plan_only)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn('scripts/release_state.py plan', calls)
                self.assertNotIn('releases/latest', calls)
                self.assertEqual('publish=true' in output, plan_only == 'false')

    def test_external_clock_dispatches_only_matching_moscow_weekdays(self):
        for now, day in (('2026-12-26T03:00:00Z', '2026-12-26'),
                         ('2026-12-27T03:00:00Z', '2026-12-27')):
            result, calls, _ = self.execute(CLOCK_SCRIPT, now, clock_date=day)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(calls, '')
        for now, day in (('2026-12-25T03:00:00Z', '2026-12-25'),
                         ('2026-12-28T03:00:00Z', '2026-12-28')):
            result, calls, _ = self.execute(CLOCK_SCRIPT, now, clock_date=day)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn('workflow run release.yml --repo owner/repo --ref main -f daily=true -f plan_only=false', calls)
        for now, day in (('2026-12-25T02:59:00Z', '2026-12-25'),
                         ('2026-12-28T03:00:00Z', '2026-12-25')):
            result, calls, _ = self.execute(CLOCK_SCRIPT, now, clock_date=day)
            self.assertNotEqual(result.returncode, 0)
            self.assertNotIn('workflow run', calls)


class ReleaseWorkflowTest(unittest.TestCase):
    def test_extracts_run_block_independent_of_yaml_indentation(self):
        for width in (2, 4):
            with self.subTest(width=width):
                indent = ' ' * width
                workflow = '\n'.join((
                    'jobs:', indent + 'plan:', indent * 2 + 'run: |',
                    indent * 3 + 'if true; then', indent * 3 + '    echo plan',
                    indent * 3 + 'fi', indent + 'publish:', indent * 2 + 'run: echo publish',
                ))
                self.assertEqual(yaml_block(yaml_block(workflow, 'plan:'), 'run: |'),
                                 'if true; then\n    echo plan\nfi\n')

    def test_recovery_has_no_optional_label_dependency(self):
        self.assertNotIn('release-label.yml', WORKFLOW)
        self.assertIn('needs: plan', yaml_block(WORKFLOW, 'release:').splitlines())
        self.assertIn('needs: [plan, release]', yaml_block(WORKFLOW, 'publish:').splitlines())
        self.assertIn('outcome: ${{ steps.upload.outcome }}', WORKFLOW)

    def test_publication_requires_all_results(self):
        guard = yaml_block(WORKFLOW, 'publication:')
        self.assertIn('!cancelled()', guard)
        self.assertIn("needs.plan.outputs.publish == 'true'", guard)
        self.assertIn("needs.plan.outputs.version != ''", guard)
        script = yaml_block(guard, 'run: |')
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
