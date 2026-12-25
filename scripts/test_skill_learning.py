import importlib.util
from contextlib import closing
import json
import os
import re
import sqlite3
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "skills/taiga-ui/scripts/learn.py"


class LearningTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.home = Path(tmp.name)
        self.app = self.home / "private-app"
        self.app.mkdir()
        self.cli = self.home / "model"

    def invoke(self, *args, cwd=None, fail=False, verdict=None):
        result = subprocess.run(
            [sys.executable, "-I", str(SCRIPT), *args], cwd=cwd or self.app, input=verdict, capture_output=True, text=True,
            env=dict(os.environ, HOME=str(self.home), USERPROFILE=str(self.home), TAIGA_LEARNING_CLI=str(self.cli)),
        )
        if fail:
            self.assertNotEqual(result.returncode, 0)
            return
        self.assertEqual(result.returncode, 0, result.stderr)
        return json.loads(result.stdout)

    def test_regression_evidence_and_rollback(self):
        args = ("5", "--signature", "missing-export")
        self.invoke("collect", *args)
        self.invoke("collect", *args)
        self.assertEqual(self.invoke("inspect", "5"), [
            dict(signature="missing-export", source="compiler", stage="candidate", occurrences=2)])
        self.assertEqual(self.invoke("inspect", "4"), [])
        self.assertEqual(self.invoke("recall", "5"), [])
        good = dict(original=False, replay=False, corrected=True, positiveControl=True, negativeControl=True)
        for key in good:
            self.invoke("evaluate", *args, verdict=json.dumps(dict(good, **{key: not good[key]})), fail=True)
        self.invoke("evaluate", *args, verdict=json.dumps(dict(good, raw="untrusted")), fail=True)
        self.invoke("evaluate", *args, verdict=json.dumps(good))
        self.assertEqual(len(self.invoke("recall", "5")), 1)
        self.invoke("rollback", *args)
        self.assertEqual(self.invoke("recall", "5"), [])
        self.invoke("forget", "5")
        self.assertEqual(self.invoke("inspect", "5"), [])

    def test_isolation_and_reset(self):
        self.assertEqual(self.invoke("recall", "4"), [])
        self.assertFalse((self.home / ".taiga-ui-learning").exists())
        self.assertTrue(self.invoke("feedback", "4", "exports")["stored"])
        self.assertFalse(self.invoke("feedback", "4", "exports")["stored"])
        self.assertEqual(len(self.invoke("recall", "4")), 1)
        self.assertEqual(self.invoke("recall", "4", cwd=self.home), [])
        self.assertEqual(self.invoke("recall", "5"), [])
        self.invoke("feedback", "5", "versions")
        self.invoke("forget", "4")
        self.assertEqual(self.invoke("recall", "4"), [])
        self.assertEqual(len(self.invoke("recall", "5")), 1)
        self.assertEqual(list(self.app.iterdir()), [])
        self.invoke("feedback", "4", "private text", fail=True)

    def test_promoted_question_skips_repeated_training_without_provider(self):
        self.invoke("feedback", "4", "exports")
        database = next((self.home / ".taiga-ui-learning").glob("*.sqlite3"))
        with closing(sqlite3.connect(database)) as db, db:
            db.execute("UPDATE lessons SET variant=1 WHERE major=4 AND topic='exports'")
        before = database.read_bytes()
        self.assertIn("barrel", self.invoke("recall", "4")[0])
        self.assertFalse(self.cli.exists())
        self.assertEqual(self.invoke("feedback", "4", "exports", "--train"), {"stored": False})
        self.assertEqual(database.read_bytes(), before)
        self.assertIn("barrel", self.invoke("recall", "4")[0])

        # An unrelated topic, major or checkout is not already promoted.
        self.invoke("feedback", "4", "bindings", "--train", fail=True)
        self.invoke("feedback", "5", "exports", "--train", fail=True)
        self.invoke("feedback", "4", "exports", "--train", cwd=self.home, fail=True)

        self.invoke("forget", "4")
        self.invoke("feedback", "4", "exports", "--train", fail=True)

    def test_progressive_disclosure(self):
        skills = SCRIPT.parents[2]
        for path in skills.glob("*/SKILL.md"):
            self.assertLess(path.stat().st_size, 5500)
            self.assertIn("[shared evidence rules]", path.read_text())
        for path in skills.rglob("*.md"):
            for target in re.findall(r"\]\(([^):]+\.md)\)", path.read_text()):
                self.assertTrue((path.parent / target).is_file(), (path, target))

    def test_all_skills_link_the_installed_guide(self):
        for skill in SCRIPT.parents[2].glob("*/SKILL.md"):
            body = skill.read_text(encoding="utf-8")
            link = body.split("[local learning](")[1].split(")")[0]
            self.assertEqual((skill.parent / link).resolve(), SCRIPT.parents[1] / "references/learning.md")

    @unittest.skipUnless(os.name == "posix" and importlib.util.find_spec("harness2"), "optional Google Harness²")
    def test_real_recursion_with_synthetic_cli(self):
        self.cli.write_text("""#!/usr/bin/env python3
import json, sys
data = json.load(sys.stdin)
assert 'private-app' not in str(data)
if 'questions' in data:
    assert data['observations']
    print(json.dumps({'index': 1}))
else:
    hit = data['example'].startswith('Use kit.Y') and 'barrel' in data['check']
    if 'selector' in data['check']:
        hit = True  # catches the defect but also flags both controls
    print(json.dumps({'violation': hit}))
""")
        self.cli.chmod(0o700)
        self.invoke("feedback", "4", "exports")
        self.assertTrue(self.invoke("feedback", "4", "exports", "--train")["stored"])
        self.assertIn("barrel", self.invoke("recall", "4")[0])
        self.assertFalse(self.invoke("feedback", "4", "bindings", "--train")["promoted"])
        self.assertEqual(len(self.invoke("recall", "4")), 1)
        self.assertFalse(self.invoke("feedback", "4", "versions", "--train")["promoted"])
        self.assertFalse(self.invoke("feedback", "4", "exports")["stored"])
        self.assertIn("barrel", self.invoke("recall", "4")[0])
        self.cli.write_text("#!/bin/sh\nexit 1\n")
        self.assertEqual(self.invoke("feedback", "4", "exports", "--train"), {"stored": False})
        self.invoke("feedback", "4", "bindings", "--train", fail=True)
        self.assertEqual(len(self.invoke("recall", "4")), 1)


if __name__ == "__main__":
    unittest.main()
