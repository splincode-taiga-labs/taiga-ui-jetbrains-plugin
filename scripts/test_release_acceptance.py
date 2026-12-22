import json
import tempfile
import unittest
from pathlib import Path

from release_acceptance import REQUIRED, evidence, regressions, verify


class AcceptanceTest(unittest.TestCase):
    def test_exact_identity(self):
        with tempfile.TemporaryDirectory() as tmp:
            binary = Path(tmp, 'candidate.zip')
            binary.write_bytes(b'candidate')
            report = evidence('a'*40, binary, '1-1')
            raw = json.dumps(report)
            verify(raw, report)
            for field in report:
                with self.assertRaises(ValueError):
                    verify(json.dumps({k: v for k, v in report.items() if k != field}), report)
            for bad in ['{', 'null', '[]', '{"run":"1","run":"1"}', raw.replace('1-1', '1-2'),
                        raw.replace('a'*40, 'b'*40)]:
                with self.assertRaises(ValueError):
                    verify(bad, report)
            for step in report['checks']:
                for status in ('failure', 'blocked', 'skipped', None):
                    checks = dict(report['checks'])
                    checks[step] = status
                    with self.assertRaises(ValueError):
                        verify(json.dumps(dict(report, checks=checks)), report)
            binary.write_bytes(b'other')
            with self.assertRaises(ValueError):
                verify(raw, evidence('a'*40, binary, '1-1'))

    def test_required_methods(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            with self.assertRaises(ValueError):
                regressions(root)
            cases = ''.join(f'<testcase classname="{suite}" name="{name}"></testcase>'
                            for suite, names in REQUIRED.items() for name in names or {'test'})
            xml = root / 'TEST-public.xml'
            xml.write_text(f'<testsuite>{cases}</testsuite>')
            regressions(root)
            xml.write_text(xml.read_text().replace('</testcase>', '<skipped/></testcase>', 1))
            with self.assertRaises(ValueError):
                regressions(root)
