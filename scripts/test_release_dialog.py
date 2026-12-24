from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
WORKFLOWS = ROOT / '.github/workflows'
FIXTURE = ROOT / 'test-fixtures/angular-ui-validation'


class DialogAcceptanceTest(unittest.TestCase):
    def test_release_keeps_compatibility_recipe_required(self):
        release = (WORKFLOWS / 'release.yml').read_text()
        recipes = release.split('id: angular_recipes', 1)[1].split('- name:', 1)[0]
        self.assertIn('npm run test:releases\n', recipes)
        self.assertNotIn('continue-on-error', recipes)
        self.assertIn('steps.angular_recipes.outcome', release)
        matrix = (FIXTURE / 'check-releases.mjs').read_text()
        default_pattern = matrix.split('const testPattern =', 1)[1].split(';', 1)[0].split(':')[-1]
        self.assertIn('dialog compatibility recipe', default_pattern)
        self.assertNotIn('dialog focus returns', default_pattern)

    def test_only_the_upstream_probe_moves_out_of_build_and_release(self):
        title = 'dialog focus returns to its trigger'
        runtime = (FIXTURE / 'runtime.test.mjs').read_text()
        self.assertIn(f"test('{title}'", runtime)
        for workflow in ('build', 'release'):
            source = (WORKFLOWS / f'{workflow}.yml').read_text()
            self.assertIn(f'--test-skip-pattern="^{title}$" compile.test.mjs runtime.test.mjs', source)
            self.assertNotIn('npm run test:releases -- --dialog', source)
        upstream = (WORKFLOWS / 'upstream-dialog.yml').read_text()
        self.assertIn(f'--test-name-pattern="^{title}$" runtime.test.mjs', upstream)
        self.assertIn('npm run test:releases -- --dialog', upstream)
        self.assertIn('fail-fast: false', upstream)
        self.assertNotIn('continue-on-error', upstream)
        self.assertNotIn('pull_request', upstream)
