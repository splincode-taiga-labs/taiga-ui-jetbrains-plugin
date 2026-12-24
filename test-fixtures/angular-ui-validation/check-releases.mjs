import { execFileSync } from 'node:child_process';
import { existsSync, copyFileSync, renameSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import manifest from './package.json' with { type: 'json' };

// The original raw upstream gate and its regression evidence remain independent of the app recipe.
const rawDialog = process.argv.includes('--dialog');
const compatibilityDialog = process.argv.includes('--dialog-compatibility');
const testPattern = rawDialog
    ? 'dialog focus returns'
    : compatibilityDialog
        ? 'recipe registry|dialog compatibility recipe'
        : 'recipe registry|dialog compatibility recipe|modern Select|attribute-bound new|installed public exports|option value|generated Select|accessible names|only writes|complete select|MultiSelect requires|installed control families|named fields|row rendering';

// Run via npm so the temporary install uses the caller's npm CLI on all platforms.
const failed = [];
for (const version of ['4.93.0', '4.112.0', '4.113.0', '5.18.0', '5.36.0', '5.37.0']) {
    const cwd = mkdtempSync(join(tmpdir(), 'taiga-controls-'));
    const options = {
        cwd,
        stdio: 'inherit',
        env: {
            ...process.env,
            TAIGA_SCAN_URL: new URL('../../tools/angular/scan.mjs', import.meta.url).href,
            TAIGA_SELECT_TEMPLATE: join(cwd, 'person-select.ts'),
            TAIGA_DIALOG_COMPAT_TEMPLATE: join(cwd, 'dialog-focus-compat.ts'),
        },
    };
    try {
        console.log('Testing Taiga UI', version);
        const devDependencies = { ...manifest.devDependencies };
        for (const name of ['core', 'kit', 'cdk', 'i18n', 'legacy', 'addon-table']) {
            devDependencies[`@taiga-ui/${name}`] = version;
        }
        if (version.startsWith('5.')) {
            delete devDependencies['@taiga-ui/legacy'];
            devDependencies['@taiga-ui/event-plugins'] = '5.2.1';
        }
        writeFileSync(join(cwd, 'package.json'), JSON.stringify({ ...manifest, devDependencies }));
        for (const file of [
            'package-lock.json',
            'browser.ts',
            'select-template.mjs',
            'recipes.mjs',
            'compile.test.mjs',
            'runtime.test.mjs',
        ]) {
            copyFileSync(new URL(file, import.meta.url), join(cwd, file));
        }
        copyFileSync(
            new URL('../../src/main/resources/templates/person-select.ts', import.meta.url),
            join(cwd, 'person-select.ts'),
        );
        copyFileSync(
            new URL('../../skills/taiga-ui-webstorm-mcp/references/dialog-focus-compat.ts', import.meta.url),
            join(cwd, 'dialog-focus-compat.ts'),
        );
        execFileSync(process.execPath, [process.env.npm_execpath, 'install', '--no-audit', '--no-fund'], options);
        // Install the alias in isolation so opposite-major peers cannot replace the app's dependencies.
        const alias = '@taiga-ui/core-previous';
        const opposite = version.startsWith('5.') ? '4.69.0' : '5.37.0';
        const prefix = join(cwd, '.alias');
        execFileSync(process.execPath, [
            process.env.npm_execpath, 'install', '--prefix', prefix, '--ignore-scripts', '--no-audit', '--no-fund',
            alias + '@npm:@taiga-ui/core@' + opposite,
        ], options);
        renameSync(join(prefix, 'node_modules', alias), join(cwd, 'node_modules', alias));
        rmSync(prefix, { recursive: true, force: true });
        writeFileSync(join(cwd, 'angular.json'), '{}');
        execFileSync(process.execPath, ['--test', join(process.cwd(), '../../tools/angular/adapter.test.mjs')], {
            ...options,
            env: { ...options.env, TAIGA_AST_FIXTURE: cwd },
        });
        execFileSync(
            process.execPath,
            [
                '--test',
                '--test-name-pattern=' + testPattern,
                'compile.test.mjs',
                'runtime.test.mjs',
            ],
            options,
        );
    } catch (error) {
        console.error(error);
        failed.push(version);
        if (rawDialog && process.env.TAIGA_COLLECT_REGRESSIONS === '1' &&
            existsSync(join(cwd, 'focus-lost.flag'))) {
            const helper = fileURLToPath(new URL('../../skills/taiga-ui/scripts/learn.py', import.meta.url));
            execFileSync('python3', ['-I', helper, 'collect', version.split('.')[0], '--signature', 'dialog-focus']);
        }
    } finally {
        rmSync(cwd, { recursive: true, force: true });
    }
}
if (failed.length) throw Error('Failed Taiga UI versions: ' + failed.join(', '));
