import test from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { runtimeGap } from './worker.mjs';

test('installed Node runtime executes the worker or reports unsupported explicitly', (t) => {
    const root = mkdtempSync(join(tmpdir(), 'taiga-node-runtime-'));
    t.after(() => rmSync(root, { recursive: true, force: true }));
    const pkg = join(root, 'node_modules', '@taiga-ui', 'core');
    mkdirSync(pkg, { recursive: true });
    writeFileSync(
        join(pkg, 'package.json'),
        JSON.stringify({
            name: '@taiga-ui/core',
            version: '5.37.0',
            exports: { '.': { types: './index.d.ts' } },
        }),
    );
    writeFileSync(
        join(pkg, 'index.d.ts'),
        'export declare class TuiButton { static ɵcmp: x.ɵɵComponentDeclaration<TuiButton, "button[tuiButton]", never, {}>; }',
    );
    writeFileSync(
        join(root, 'app.ts'),
        "import {Component} from '@angular/core'; import {TuiButton} from '@taiga-ui/core'; @Component({imports: [TuiButton], template: '<button tuiButton>Save</button>'}) class App {}",
    );
    const worker = fileURLToPath(new URL('./worker.mjs', import.meta.url));
    const result = spawnSync(process.execPath, [worker, root, '20'], { encoding: 'utf8', timeout: 15000 });
    assert.ifError(result.error);
    assert.equal(result.status, 0, result.stderr);
    const report = JSON.parse(result.stdout);
    const gap = runtimeGap(process.versions.node);
    if (process.env.TAIGA_EXPECT_SUPPORTED !== undefined) {
        assert.equal(gap === null, process.env.TAIGA_EXPECT_SUPPORTED === 'true');
    }
    if (gap) {
        assert.deepEqual(report, gap);
    } else {
        assert.equal(report.status, 'clean');
        assert.equal(report.partial, false);
        assert.equal(report.analyzed, 1);
        assert.deepEqual(report.skipped, []);
        assert.deepEqual(report.findings, []);
    }
});
