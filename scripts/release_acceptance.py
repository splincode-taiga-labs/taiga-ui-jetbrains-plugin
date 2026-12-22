"""Bind mandatory checks from this workflow run to its exact signed distribution."""
import hashlib
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

CHECKS = ('build_verify', 'signature', 'installed', 'angular_recipes', 'learning', 'contracts', 'performance')
REQUIRED = {
    'TemplateChangesTest': {'testSaveFailureRestoresPriorFiles', 'testRollbackFailureIsReported',
                            'testThirdSaveFailureCompensatesBothPriorSaves',
                            'testConcurrentEditAfterFirstSaveIsPreserved',
                            'testCancelledPreviewAndGuardedSecondDocumentLeaveBothFilesUnchanged',
                            'testStaleBatchIsRejectedAndFreshBatchHasOneUndo'},
    'TaigaFolderColorBatchTest': {'testSameTextReplacementAndDeletionInvalidatePreview',
                                  'testExternalDiskEditDoesNotGetOverwritten',
                                  'testFolderColorApprovalAndGlobalUndoAffectAllFilesTogether'},
    'TaigaMigrationCommandTest': {'testCancellingMigrationTerminatesTheRunningProcess', 'testMigrationDeadline',
                                  'testRecursiveNxEntryIsStoppedBeforeSecondExecution',
                                  'testFailureAfterACompletedStepIsPartial'},
    'TaigaMcpDescriptorTest': {'testAllTaigaToolsHaveAnExplicitEffectAndNativeHints'},
    'TaigaMcpAccessTest': {'testDisablingChangesKeepsPreviewAndRejectsCachedMutationTools'},
    'TaigaNetworkAccessTest': {'onlyUserInitiatedRequestsRunInCacheFirstMode'},
    'TaigaOfflineMcpTest': {'testOfflineGenerationResolvesExportsFromBothInstalledTaigaVersions'},
}


def regressions(directory):
    seen = {}
    for path in directory.glob('TEST-*.xml'):
        for case in ET.parse(path).iter('testcase'):
            suite = case.attrib['classname'].split('.')[-1]
            if any(case.find(tag) is not None for tag in ('error', 'failure', 'skipped')):
                if suite in REQUIRED or case.find('skipped') is None:
                    raise ValueError(f'Incomplete test: {suite}.{case.attrib["name"]}')
                continue
            seen.setdefault(suite, set()).add(case.attrib['name'])
    for suite, names in REQUIRED.items():
        if suite not in seen or not names <= seen[suite]:
            raise ValueError(f'Missing regression evidence for {suite}')


def evidence(sha, binary, run):
    if not re.fullmatch('[a-f0-9]{40}', sha) or not re.fullmatch('[0-9]+-[0-9]+', run):
        raise ValueError('Invalid candidate identity')
    with binary.open('rb') as stream:
        digest = hashlib.file_digest(stream, 'sha256').hexdigest()
    return dict(commit=sha, sha256=digest, run=run, checks=dict.fromkeys(CHECKS, 'success'))


def unique(items):
    result = dict(items)
    if len(result) != len(items):
        raise ValueError('Duplicate evidence')
    return result


def verify(raw, expected):
    if json.loads(raw, object_pairs_hook=unique) != expected:
        raise ValueError('Missing, stale or unsuccessful release acceptance')


if __name__ == '__main__':
    action, sha, run, *results = sys.argv[1:]
    if subprocess.check_output(['git', 'rev-parse', 'HEAD'], text=True).strip() != sha:
        raise ValueError('Checkout mismatch')
    binary, = Path('build/distributions').glob('*-signed.zip')
    expected = evidence(sha, binary, run)
    report = Path('build/acceptance.json')
    if action == 'collect':
        regressions(Path('build/acceptance-tests'))
        expected_results = list(expected['checks'].values())
        if results != expected_results:
            raise ValueError('Mandatory workflow step missing or unsuccessful')
        report.write_text(json.dumps(expected, sort_keys=True))
    elif action != 'verify':
        raise ValueError('Unknown action')
    verify(report.read_text(), expected)
