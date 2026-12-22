"""GitHub release checkpoint: the Marketplace upload is never automatically retried."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys

from release_acceptance import evidence, verify

VERSION = re.compile(r'(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)')
TAG_MARKER = 'taiga-release-v1'
STATES = ('ready', 'attempted', 'accepted')


def minor(tag):
    match = VERSION.fullmatch(tag.removeprefix('v'))
    if not tag.startswith('v') or not match:
        raise ValueError('A stable SemVer release tag is required')
    major, value, _ = match.groups()
    return f'{major}.{int(value) + 1}.0'


def choose(history, runs):
    latest = {}
    for run in sorted(runs, key=lambda row: row['id'], reverse=True):
        latest.setdefault(run['head_sha'], run['conclusion'])
    return next((sha for sha in history if latest.get(sha) == 'success'), None)


def run(*args, **kwargs):
    return subprocess.check_output(args, text=True, **kwargs).strip()


def api(endpoint, *args):
    return json.loads(run('gh', 'api', *args, f'repos/{os.environ["GITHUB_REPOSITORY"]}/{endpoint}'))


def output(**items):
    with Path(os.environ['GITHUB_OUTPUT']).open('a') as file:
        for key, value in items.items():
            print(f'{key}={value}', file=file)


def checkout_tag(tag):
    return subprocess.run(['git', 'show-ref', '--verify', '--quiet', f'refs/tags/{tag}']).returncode == 0


def marker(sha, channel, previous):
    return f'{TAG_MARKER} {sha} {channel} {previous}'


def stable_tag():
    release = api('releases/latest')
    tag = release['tag_name']
    if tag.startswith('untagged-'):
        raise ValueError(f'Latest GitHub Release {release["id"]} has no version tag; reconcile it before releasing')
    minor(tag)
    run('git', 'merge-base', '--is-ancestor', tag, 'HEAD')
    return tag


def preview_tag():
    # PR verification needs a numeric build version, not live release metadata.
    # This baseline is never used to publish or recover a release.
    tags = run('git', 'tag', '--merged', 'HEAD', '--sort=-version:refname').splitlines()
    for tag in tags:
        if tag.startswith('v') and VERSION.fullmatch(tag[1:]):
            return tag
    raise ValueError('No numeric version tag is reachable for PR verification')


def plan():
    event = os.environ['GITHUB_EVENT_NAME']
    tip = run('git', 'rev-parse', 'HEAD')
    if event != 'pull_request' and os.environ['GITHUB_REF'] != 'refs/heads/main':
        raise ValueError('Release must run from main')
    previous = preview_tag() if event == 'pull_request' else stable_tag()
    version = os.environ['INPUT_VERSION'].removeprefix('v') or minor(previous)
    channel = os.environ['INPUT_CHANNEL'] if os.environ['INPUT_VERSION'] else 'default'
    if not VERSION.fullmatch(version) or channel not in ('default', 'beta'):
        raise ValueError('Expected a numeric SemVer and a supported channel')
    tag = f'v{version}'
    if event == 'pull_request':
        output(version=version, channel=channel, sha=tip, previous_tag=previous)
        return

    if tag == previous:
        print(f'{tag} is already the stable GitHub Release; nothing to publish.')
        return
    if tuple(map(int, version.split('.'))) < tuple(map(int, previous[1:].split('.'))):
        raise ValueError('Explicit release version must be newer than the latest stable version')

    nearest = run('git', 'describe', '--tags', '--abbrev=0', '--match', 'v[0-9]*')
    if checkout_tag(tag):
        sha = run('git', 'rev-parse', f'{tag}^{{commit}}')
        if run('git', 'for-each-ref', '--format=%(contents:subject)', f'refs/tags/{tag}') != marker(
            sha, channel, previous
        ):
            raise ValueError('Existing tag is not this release transaction; reconcile it before continuing')
        run('git', 'merge-base', '--is-ancestor', sha, tip)
        if nearest != tag:
            raise ValueError('A newer tag blocks this release transaction')
    else:
        if nearest != previous:
            raise ValueError(f'Unfinished release or newer beta {nearest}; reconcile it before continuing')
        history = run('git', 'rev-list', '--first-parent', f'{previous}..{tip}').splitlines()
        if not history:
            print('No commits since the last stable release.')
            return
        runs = api('actions/workflows/build.yml/runs?branch=main&event=push&per_page=100')['workflow_runs']
        sha = choose(history, runs)
        if not sha:
            raise ValueError('No unreleased main commit has a successful Build')
    print(f'Selected {tag} ({channel}) at {sha}')
    output(version=version, channel=channel, sha=sha, previous_tag=previous)


def advance(state, confirmed=False):
    if state == 'ready':
        if confirmed:
            raise ValueError('No previous Marketplace attempt to reconcile')
        return 'upload'
    if state == 'attempted':
        if confirmed:
            return 'finalize'
        raise ValueError('Marketplace upload outcome is unknown; verify the exact version and channel before resuming')
    if state == 'accepted':
        return 'finalize'
    raise ValueError('Unknown release checkpoint')


def digest(path):
    with path.open('rb') as file:
        return 'sha256:' + hashlib.file_digest(file, 'sha256').hexdigest()


def commit_release(publish):
    repo = os.environ['GITHUB_REPOSITORY']
    version, channel, sha, previous = (os.environ[key] for key in ('VERSION', 'CHANNEL', 'SHA', 'PREVIOUS'))
    tag = f'v{version}'
    checkpoint = marker(sha, channel, previous)
    if not VERSION.fullmatch(version) or not re.fullmatch(r'[a-f0-9]{40}', sha) or channel not in ('default', 'beta'):
        raise ValueError('Invalid release transaction')
    signed, = Path('build/distributions').glob('*-signed.zip')
    attempt = f"{os.environ['GITHUB_RUN_ID']}-{os.environ['GITHUB_RUN_ATTEMPT']}"
    if run('git', 'rev-parse', 'HEAD') != sha:
        raise ValueError('Unexpected publication checkout')
    report = Path('build/acceptance.json').read_text()
    verify(report, evidence(sha, signed, attempt))
    run('git', 'fetch', 'origin', 'main', '--tags')
    run('git', 'merge-base', '--is-ancestor', sha, 'origin/main')
    releases = run(
        'gh', 'api', '--paginate', f'repos/{repo}/releases?per_page=100',
        '--jq', f'.[] | select(.tag_name == {json.dumps(tag)}) | @json',
    )
    matches = [json.loads(line) for line in releases.splitlines()]
    if len(matches) > 1:
        raise ValueError('Multiple releases already use this tag')
    release = matches[0] if matches else None
    cli = Path(f'cli/build/distributions/taiga-{version}.zip')
    if not cli.is_file():
        raise ValueError('Missing versioned CLI distribution')
    artifacts = (signed, cli)
    if checkout_tag(tag):
        if run('git', 'rev-parse', f'{tag}^{{commit}}') != sha or run(
            'git', 'for-each-ref', '--format=%(contents:subject)', f'refs/tags/{tag}'
        ) != checkpoint:
            raise ValueError('Existing tag does not match this release transaction')
    else:
        if release:
            raise ValueError('A release already exists without its expected tag')
        run(
            'git', '-c', 'user.name=github-actions[bot]',
            '-c', 'user.email=41898282+github-actions[bot]@users.noreply.github.com',
            'tag', '-a', tag, sha, '-m', checkpoint,
        )
        run('git', 'push', 'origin', f'refs/tags/{tag}')

    notes = Path('release-notes.md').read_text().strip()

    def body(state):
        return f'{notes}\n\n<!-- {checkpoint} {state} -->'

    def edit(state, draft=True):
        args = ['-X', 'PATCH', '-f', f'body={body(state)}', '-F', f'draft={str(draft).lower()}']
        if not draft:
            # GitHub can retain an untagged placeholder even for a draft created
            # with a tag. Associate the exact existing tag in the publish request.
            args.extend(('-f', f'tag_name={tag}'))
        return api(f'releases/{release["id"]}', *args)

    if not release:
        release = api(
            'releases', '-X', 'POST', '-f', f'tag_name={tag}', '-f', f'target_commitish={sha}',
            '-f', f'name={tag}', '-f', f'body={body("ready")}', '-F', 'draft=true',
            '-F', f'prerelease={str(channel == "beta").lower()}',
        )
    if release['prerelease'] != (channel == 'beta'):
        raise ValueError('GitHub release channel does not match the transaction')
    state_match = re.search(
        rf'<!-- {re.escape(checkpoint)} ({"|".join(STATES)}) -->\s*$', release['body'] or ''
    )
    if not state_match:
        raise ValueError('Missing or mismatched release checkpoint')
    state = state_match[1]
    if not release['draft']:
        if state != 'accepted':
            raise ValueError('Published GitHub Release has no Marketplace receipt')
        print(f'{tag} is already published.')
        return
    action = advance(state, os.environ['MARKETPLACE_CONFIRMED'] == 'true')
    if action == 'upload':
        run('gh', 'release', 'upload', tag, *(str(path) for path in artifacts), '--clobber')
        assets = api(f'releases/{release["id"]}/assets')
        expected = {path.name: digest(path) for path in artifacts}
        if {asset['name']: asset.get('digest') for asset in assets} != expected:
            raise ValueError('Uploaded GitHub release assets do not match the local verified archives')
        edit('attempted')
        verify(report, evidence(sha, signed, attempt))
        publish(signed, channel)
    else:
        assets = api(f'releases/{release["id"]}/assets')
        if {asset['name'] for asset in assets if asset.get('state') == 'uploaded'} != {path.name for path in artifacts}:
            raise ValueError('Published Marketplace upload is missing its original GitHub assets')
    edit('accepted')
    finalized = edit('accepted', draft=False)
    if finalized.get('tag_name') != tag:
        raise ValueError(f'GitHub release {release["id"]} did not retain {tag}; repair it without uploading again')
    published = api(f'releases/tags/{tag}')
    if published.get('id') != release['id'] or published.get('draft') is not False or not published.get('published_at'):
        raise ValueError(f'GitHub release {release["id"]} is not publicly associated with {tag}')
    print(f'Published {tag} on GitHub; Marketplace upload accepted (approval may still be pending).')


def marketplace(path, channel):
    token = os.environ.get('PUBLISH_TOKEN')
    if not token or '\n' in token or '\r' in token:
        raise ValueError('Missing or invalid Marketplace publication credential')
    args = [
        'curl', '--silent', '--show-error', '--fail', '--max-time', '600',
        '--output', '/dev/null', '--write-out', '%{http_code}',
        '--header', '@-', '--form-string', 'pluginId=34582',
        '--form', f'file=@{path}', 'https://plugins.jetbrains.com/api/updates/upload',
    ]
    if channel != 'default':
        args.extend(['--form-string', f'channel={channel}'])
    # Do not include credentials in argv, logs, or the API error body.
    result = subprocess.run(args, input=f'Authorization: Bearer {token}\n', text=True, stdout=subprocess.PIPE)
    if result.returncode or not re.fullmatch(r'2\d\d', result.stdout):
        raise ValueError('Marketplace upload was not acknowledged; do not retry without reconciliation')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=('plan', 'publish'))
    try:
        {'plan': plan, 'publish': lambda: commit_release(marketplace)}[parser.parse_args().action]()
    except (ValueError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))
