import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

import release_state
from release_state import advance, choose, minor
from retry_release_build import run


class ReleasePlanTest(unittest.TestCase):
    def test_automatic_version_bumps_minor_not_patch(self):
        self.assertEqual(minor('v0.14.2'), '0.15.0')
        for invalid in ('v0.14.2-beta', '0.14.2', 'v0.014.0'):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                minor(invalid)

    def test_pr_plan_ignores_placeholder_release_and_uses_reachable_version_tag(self):
        head = 'a' * 40
        tags = 'v9.0.0-beta\nuntagged-example\nv0.16.0\nv0.15.0'
        with patch.dict(os.environ, {'GITHUB_EVENT_NAME': 'pull_request', 'INPUT_VERSION': ''}), \
                patch.object(release_state, 'run', side_effect=[head, tags]) as git, \
                patch.object(release_state, 'api', return_value={'id': 42, 'tag_name': 'untagged-example'}) as api, \
                patch.object(release_state, 'output') as output:
            release_state.plan()
        git.assert_called_with('git', 'tag', '--merged', 'HEAD', '--sort=-version:refname')
        api.assert_not_called()
        output.assert_called_once_with(version='0.17.0', channel='default', sha=head, previous_tag='v0.16.0')

    def test_live_plans_still_reject_a_placeholder_release(self):
        for event in ('schedule', 'workflow_dispatch'):
            with self.subTest(event=event), \
                    patch.dict(os.environ, {'GITHUB_EVENT_NAME': event, 'GITHUB_REF': 'refs/heads/main'}), \
                    patch.object(release_state, 'run', return_value='a' * 40), \
                    patch.object(release_state, 'api', return_value={'id': 42, 'tag_name': 'untagged-example'}), \
                    patch.object(release_state, 'output') as output:
                with self.assertRaisesRegex(ValueError, 'Latest GitHub Release 42 has no version tag'):
                    release_state.plan()
                output.assert_not_called()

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

    def test_unmanaged_public_release_blocks_new_version(self):
        latest = dict(id=42, tag_name='v0.18.0', body='manual release', assets=[])
        with patch.dict(os.environ, {'GITHUB_EVENT_NAME': 'schedule', 'GITHUB_REF': 'refs/heads/main'}), \
                patch.object(release_state, 'run', return_value='a' * 40), \
                patch.object(release_state, 'api', return_value=latest), \
                patch.object(release_state, 'output') as output:
            with self.assertRaisesRegex(ValueError, 'no Marketplace acceptance receipt'):
                release_state.plan()
            output.assert_not_called()

    def test_receipt_without_public_approval_blocks_next_release(self):
        sha = 'a' * 40
        latest = dict(tag_name='v0.18.0', assets=[{'name': 'signed.zip'}],
                      body=f'notes\n\n<!-- {release_state.marker(sha, "default", "v0.17.0")} accepted -->')
        with patch.object(release_state, 'run', return_value=sha), \
                patch.object(release_state, 'marketplace_listed', return_value=False) as readback:
            with self.assertRaisesRegex(ValueError, 'not publicly approved'):
                release_state.require_receipt(latest)
            readback.assert_called_once_with('0.18.0', approved=True)
            readback.return_value = True
            release_state.require_receipt(latest)

    def test_recovery_plan_uses_existing_green_tag_and_explicit_confirmation(self):
        sha = 'a' * 40
        latest = dict(id=42, tag_name='v0.18.0', draft=False, prerelease=False, body='manual', assets=[])
        env = dict(INPUT_VERSION='0.18.0', PLAN_ONLY='false', MARKETPLACE_CONFIRMED='false',
                   MARKETPLACE_ABSENT_CONFIRMED='false')
        with patch.dict(os.environ, env), \
                patch.object(release_state, 'run', side_effect=[sha, 'v0.17.0'] * 2), \
                patch.object(release_state, 'api', return_value={'workflow_runs': [dict(id=1, head_sha=sha, conclusion='success')]}), \
                patch.object(release_state, 'output') as output:
            with self.assertRaisesRegex(ValueError, 'including pending'):
                release_state.repair_plan(latest, 'v0.18.0')
            output.assert_not_called()
            os.environ['MARKETPLACE_ABSENT_CONFIRMED'] = 'true'
            release_state.repair_plan(latest, 'v0.18.0')
            output.assert_called_once_with(version='0.18.0', channel='default', sha=sha, previous_tag='v0.17.0')

    def test_marketplace_readback_detects_existing_version(self):
        with patch.object(release_state, 'run', return_value='[{"version":"0.18.0"}]'):
            self.assertTrue(release_state.marketplace_listed('0.18.0'))
            self.assertFalse(release_state.marketplace_listed('0.19.0'))
            self.assertFalse(release_state.marketplace_listed('0.18.0', approved=True))
        with patch.object(release_state, 'run', return_value='[{"version":"0.18.0","approve":true,"listed":true,"hidden":false,"channel":""}]'):
            self.assertTrue(release_state.marketplace_listed('0.18.0', approved=True))
        with patch.object(release_state, 'run', return_value='{}'):
            with self.assertRaisesRegex(ValueError, 'Unexpected Marketplace'):
                release_state.marketplace_listed('0.18.0')

    def test_recovery_never_replays_an_attempted_upload(self):
        self.assertEqual(advance('ready'), 'upload')
        with self.assertRaisesRegex(ValueError, 'unknown'):
            advance('attempted')
        self.assertEqual(advance('attempted', confirmed=True), 'finalize')
        self.assertEqual(advance('accepted'), 'finalize')
        with self.assertRaisesRegex(ValueError, 'No previous'):
            advance('ready', confirmed=True)


class ReleaseTransactionTest(unittest.TestCase):
    def test_lost_marketplace_response_never_reuploads_and_can_be_reconciled(self):
        with tempfile.TemporaryDirectory() as folder:
            with patch.dict(os.environ, {
                'GITHUB_REPOSITORY': 'owner/name',
                'GITHUB_RUN_ID': '17', 'GITHUB_RUN_ATTEMPT': '2',
                'VERSION': '0.16.0',
                'CHANNEL': 'default',
                'SHA': 'a' * 40,
                'PREVIOUS': 'v0.15.0',
                'MARKETPLACE_CONFIRMED': 'false',
            }):
                old = Path.cwd()
                os.chdir(folder)
                try:
                    self.simulate_transaction()
                finally:
                    os.chdir(old)

    def simulate_transaction(self):
        signed = Path('build/distributions/taiga-0.16.0-signed.zip')
        cli = Path('cli/build/distributions/taiga-0.16.0.zip')
        for artifact in (signed, cli):
            artifact.parent.mkdir(parents=True, exist_ok=True)
            artifact.write_bytes(artifact.name.encode())
        Path('release-notes.md').write_text('Test release notes')
        checkpoint = release_state.marker('a' * 40, 'default', 'v0.15.0')
        release = dict(id=1, tag_name='v0.16.0', prerelease=False, draft=True, body=f'<!-- {checkpoint} ready -->')
        assets = [dict(name=path.name, digest=release_state.digest(path), state='uploaded') for path in (signed, cli)]

        def command(*args):
            if args[:2] == ('gh', 'api'):
                return json.dumps(release)
            if args[:2] == ('git', 'rev-parse'):
                return 'a' * 40
            if args[:2] == ('git', 'for-each-ref'):
                return checkpoint
            return ''

        def api(endpoint, *args):
            if endpoint.endswith('/assets'):
                return assets
            if endpoint == 'releases/tags/v0.16.0':
                self.assertIs(release['draft'], False)
                self.assertEqual(release['tag_name'], 'v0.16.0')
                return release
            release['body'] = next(arg.removeprefix('body=') for arg in args if arg.startswith('body='))
            release['draft'] = 'draft=true' in args
            if not release['draft']:
                release['tag_name'] = next(
                    (arg.removeprefix('tag_name=') for arg in args if arg.startswith('tag_name=')),
                    'untagged-example',
                )
                release['published_at'] = '2026-12-21T07:26:22Z'
            return release

        upload = Mock(side_effect=ValueError('lost response'))
        with patch.object(release_state, 'run', side_effect=command) as command_mock, \
                patch.object(release_state, 'api', side_effect=api), \
                patch.object(release_state, 'checkout_tag', return_value=True):
            report = Path('build/acceptance.json')
            with self.assertRaises(FileNotFoundError):
                release_state.commit_release(upload)
            report.write_text(json.dumps(release_state.evidence('a' * 40, signed, '17-1')))
            with self.assertRaisesRegex(ValueError, 'stale'):
                release_state.commit_release(upload)
            upload.assert_not_called()
            self.assertFalse(any(c.args[:2] == ('git', 'fetch') for c in command_mock.call_args_list))
            report.write_text(json.dumps(release_state.evidence('a' * 40, signed, '17-2')))
            with self.assertRaisesRegex(ValueError, 'lost response'):
                release_state.commit_release(upload)
            self.assertTrue(release['draft'])
            self.assertIn('attempted -->', release['body'])
            with self.assertRaisesRegex(ValueError, 'outcome is unknown'):
                release_state.commit_release(upload)
            with patch.dict(os.environ, {'MARKETPLACE_CONFIRMED': 'true'}):
                release_state.commit_release(upload)
            self.assertFalse(release['draft'])
            self.assertEqual(release['tag_name'], 'v0.16.0')
            self.assertIn('accepted -->', release['body'])
            release_state.commit_release(upload)
            upload.assert_called_once_with(signed, 'default')
            self.assertEqual(sum(call.args[:3] == ('gh', 'release', 'upload')
                                 for call in command_mock.call_args_list), 1)


class PublishedReleaseRecoveryTest(unittest.TestCase):
    def test_recovers_public_release_without_retagging_or_duplicate_upload(self):
        with tempfile.TemporaryDirectory() as folder, patch.dict(os.environ, {
                'GITHUB_REPOSITORY': 'owner/name', 'GITHUB_RUN_ID': '17', 'GITHUB_RUN_ATTEMPT': '2',
                'VERSION': '0.18.0', 'CHANNEL': 'default', 'SHA': 'a' * 40, 'PREVIOUS': 'v0.17.0',
                'REPAIR_EXISTING': 'true', 'MARKETPLACE_CONFIRMED': 'false',
                'MARKETPLACE_ABSENT_CONFIRMED': 'false'}):
            old = Path.cwd()
            os.chdir(folder)
            try:
                self.simulate_recovery()
            finally:
                os.chdir(old)

    def simulate_recovery(self):
        signed = Path('build/distributions/taiga-0.18.0-signed.zip')
        cli = Path('cli/build/distributions/taiga-0.18.0.zip')
        for path in (signed, cli):
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(path.name.encode())
        Path('release-notes.md').write_text('Generated notes')
        Path('build/acceptance.json').write_text(json.dumps(release_state.evidence('a' * 40, signed, '17-2')))
        release = dict(id=42, tag_name='v0.18.0', prerelease=False, draft=False,
                       body='Original public notes', published_at='2026-12-23T11:11:40Z')
        assets = []

        def command(*args):
            if args[:2] == ('gh', 'api'):
                return json.dumps(release)
            if args[:2] == ('git', 'rev-parse'):
                return 'a' * 40
            if args[:3] == ('gh', 'release', 'upload'):
                assets[:] = [dict(name=p.name, digest=release_state.digest(p), state='uploaded') for p in (signed, cli)]
            return ''

        def api(endpoint, *args):
            if endpoint.endswith('/assets'):
                return assets
            if args:
                self.assertIn('draft=false', args)
                self.assertIn('tag_name=v0.18.0', args)
                release['body'] = next(arg.removeprefix('body=') for arg in args if arg.startswith('body='))
            return release

        publish = Mock(side_effect=ValueError('lost response'))
        with patch.object(release_state, 'run', side_effect=command) as commands, \
                patch.object(release_state, 'api', side_effect=api), \
                patch.object(release_state, 'checkout_tag', return_value=True), \
                patch.object(release_state, 'marketplace_listed', return_value=False) as listed:
            with self.assertRaisesRegex(ValueError, 'checkpoint'):
                release_state.commit_release(publish)
            publish.assert_not_called()
            self.assertEqual(release['body'], 'Original public notes')
            os.environ['MARKETPLACE_ABSENT_CONFIRMED'] = 'true'
            listed.return_value = True
            with self.assertRaisesRegex(ValueError, 'already lists'):
                release_state.commit_release(publish)
            publish.assert_not_called()
            listed.return_value = False
            with self.assertRaisesRegex(ValueError, 'lost response'):
                release_state.commit_release(publish)
            self.assertIn('attempted -->', release['body'])
            with self.assertRaisesRegex(ValueError, 'outcome is unknown'):
                release_state.commit_release(publish)
            with patch.dict(os.environ, {'MARKETPLACE_CONFIRMED': 'true', 'MARKETPLACE_ABSENT_CONFIRMED': 'false'}):
                release_state.commit_release(publish)
            release_state.commit_release(publish)
            publish.assert_called_once_with(signed, 'default')
            self.assertTrue(release['body'].startswith('Original public notes'))
            self.assertTrue(release['body'].endswith('accepted -->'))
            self.assertFalse(release['draft'])
            self.assertFalse(any(c.args[:2] == ('git', 'push') for c in commands.call_args_list))
            self.assertEqual(sum(c.args[:3] == ('gh', 'release', 'upload') for c in commands.call_args_list), 1)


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
