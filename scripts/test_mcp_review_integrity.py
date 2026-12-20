import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from review_integrity import observe


@unittest.skipUnless(sys.platform == "linux", "inotify requires Linux")
class ReviewIntegrityTest(unittest.TestCase):
    def setUp(self):
        self.fixture = tempfile.TemporaryDirectory()
        self.addCleanup(self.fixture.cleanup)
        self.root = Path(self.fixture.name)
        (self.root / ".git").mkdir()
        (self.root / ".git/index").write_bytes(b"index")
        (self.root / ".idea").mkdir()
        (self.root / "source.ts").write_text("original")
        (self.root / ".gitignore").write_text("ignored.ts\n")

    def test_passive_read_does_not_count_as_mutation(self):
        report = observe(self.root, lambda: (self.root / "source.ts").read_text())
        self.assertEqual(report["status"], "no-protected-mutations-observed")
        self.assertTrue(report["observationComplete"])

    def test_transient_shell_write_even_when_final_snapshot_matches(self):
        def write_then_remove():
            subprocess.run(
                ["sh", "-c", "printf fixture > ignored.ts && rm ignored.ts"],
                cwd=self.root, check=True,
            )

        report = observe(self.root, write_then_remove)
        self.assertEqual(report["status"], "mutation-observed")
        self.assertGreater(report["filesystemEvents"]["workspace"], 0)
        self.assertEqual(report["finalDifferences"]["workspace"], 0)

    def test_index_restore_and_ide_metadata_are_separate(self):
        def change():
            index = self.root / ".git/index"
            index.write_bytes(b"changed")
            index.write_bytes(b"index")
            (self.root / ".idea/workspace.xml").write_text("metadata")

        report = observe(self.root, change)
        self.assertEqual(report["status"], "mutation-observed")
        self.assertEqual(report["filesystemEvents"]["workspace"], 0)
        self.assertGreater(report["filesystemEvents"]["gitIndex"], 0)
        self.assertEqual(report["finalDifferences"]["gitIndex"], 0)
        self.assertEqual(report["finalDifferences"]["ideMetadata"], 1)

    def test_ide_metadata_alone_is_reported_without_source_failure(self):
        report = observe(self.root, lambda: (self.root / ".idea/workspace.xml").write_text("metadata"))
        self.assertEqual(report["status"], "no-protected-mutations-observed")
        self.assertGreater(report["filesystemEvents"]["ideMetadata"], 0)

    def test_cancellation_retains_mutation_evidence(self):
        def cancel():
            path = self.root / "source.ts"
            path.write_text("changed")
            path.write_text("original")
            raise KeyboardInterrupt

        report = observe(self.root, cancel)
        self.assertTrue(report["canceled"])
        self.assertEqual(report["status"], "mutation-observed")
        self.assertEqual(report["finalDifferences"]["workspace"], 0)

    def test_live_git_mutation_is_not_confused_with_index(self):
        report = observe(self.root, lambda: (self.root / ".git/HEAD").write_text("ref"))
        self.assertEqual(report["status"], "mutation-observed")
        self.assertEqual(report["finalDifferences"]["gitMetadata"], 1)
        self.assertEqual(report["finalDifferences"]["gitIndex"], 0)

    def test_removing_watched_directory_does_not_claim_complete_coverage(self):
        directory = self.root / "subdirectory"
        directory.mkdir()
        report = observe(self.root, directory.rmdir)
        self.assertFalse(report["observationComplete"])
        self.assertEqual(report["status"], "mutation-observed")

    def test_canceled_passive_review_does_not_lose_clean_observation(self):
        def cancel():
            raise KeyboardInterrupt

        report = observe(self.root, cancel)
        self.assertTrue(report["canceled"])
        self.assertTrue(report["observationComplete"])
        self.assertEqual(report["status"], "no-protected-mutations-observed")
