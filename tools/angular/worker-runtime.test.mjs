import test from 'node:test';
import assert from 'node:assert/strict';
import {spawnSync} from 'node:child_process';
import {mkdirSync, mkdtempSync, rmSync, symlinkSync, writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';
import {runtimeGap} from './worker.mjs';
import {read} from './packages.mjs';

test('installed Node runtime executes the worker or reports unsupported explicitly', (t) => {
    const root = mkdtempSync(join(tmpdir(), 'taiga-node-runtime-'));
    t.after(() => rmSync(root, {recursive: true, force: true}));
    const pkg = join(root, 'node_modules', '@taiga-ui', 'core');
    mkdirSync(pkg, {recursive: true});
    writeFileSync(
        join(pkg, 'package.json'),
        JSON.stringify({
            name: '@taiga-ui/core',
            version: '5.37.0',
            exports: {'.': {types: './index.d.ts'}},
        }),
    );
    const declaration = join(pkg, 'index.d.ts');
    const standalone =
        'export declare class TuiButton { static ɵcmp: x.ɵɵComponentDeclaration<TuiButton, "button[tuiButton]", never, {}, {}, never, never, true>; }';
    writeFileSync(declaration, standalone);
    writeFileSync(
        join(root, 'app.ts'),
        "import {Component} from '@angular/core'; import {TuiButton} from '@taiga-ui/core'; @Component({standalone: true, imports: [TuiButton], template: '<button tuiButton>Save</button>'}) class App {}",
    );
    const worker = fileURLToPath(new URL('./worker.mjs', import.meta.url));
    const result = spawnSync(process.execPath, [worker, root, '20'], {encoding: 'utf8', timeout: 15000});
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

        // A JSON array can coerce to a version string but is not package metadata.
        const installedManifest = join(pkg, 'package.json');
        const installedMetadata = {name: '@taiga-ui/core', version: '5.37.0', exports: {'.': {types: './index.d.ts'}}};
        for (const version of [['5.37.0'], [['5.37.0']]]) {
            writeFileSync(installedManifest, JSON.stringify({...installedMetadata, version}));
            const invalid = spawnSync(process.execPath, [worker, root, '20'], {encoding: 'utf8', timeout: 15000});
            assert.ifError(invalid.error);
            assert.equal(invalid.status, 0, invalid.stderr);
            const rejected = JSON.parse(invalid.stdout);
            assert.equal(rejected.status, 'incomplete');
            assert.equal(rejected.analyzed, 0);
            assert.ok(rejected.skipped.some(({reason}) => reason === 'ambiguous_version'));
        }
        writeFileSync(installedManifest, JSON.stringify(installedMetadata));

        // A false standalone declaration is not a valid Angular import on any supported Node runtime.
        writeFileSync(declaration, standalone.replace('never, true>', 'never, false>'));
        const legacy = spawnSync(process.execPath, [worker, root, '20'], {encoding: 'utf8', timeout: 15000});
        assert.ifError(legacy.error);
        assert.equal(legacy.status, 0, legacy.stderr);
        const unverified = JSON.parse(legacy.stdout);
        assert.equal(unverified.status, 'incomplete');
        assert.equal(unverified.partial, true);
        assert.equal(unverified.analyzed, 0);
        assert.deepEqual(unverified.findings, []);
        assert.ok(unverified.skipped.some(({reason}) => reason === 'unverified_standalone'));
        writeFileSync(declaration, standalone);

        // A malformed byte in an otherwise valid document must never authorize a clean scan.
        const appFile = join(root, 'app.ts');
        const app =
            "import {Component} from '@angular/core'; import {TuiButton} from '@taiga-ui/core'; @Component({standalone: true, imports: [TuiButton], template: '<button tuiButton>Save</button>'}) class App {}";
        for (const [file, content] of [
            [appFile, app],
            [declaration, standalone],
        ]) {
            writeFileSync(file, Buffer.concat([Buffer.from(content + ' // '), Buffer.from([0xc3, 0x28])]));
            const corrupt = spawnSync(process.execPath, [worker, root, '20'], {encoding: 'utf8', timeout: 15000});
            assert.ifError(corrupt.error);
            assert.equal(corrupt.status, 0, corrupt.stderr);
            const rejected = JSON.parse(corrupt.stdout);
            assert.equal(rejected.status, 'incomplete');
            assert.equal(rejected.partial, true);
            assert.deepEqual(rejected.findings, []);
            writeFileSync(file, content);
        }

        // A temporary invalid package.json must not masquerade as an unavailable Node executable.
        const manifest = join(root, 'package.json');
        writeFileSync(manifest, '{"workspaces":');
        const invalid = spawnSync(process.execPath, [worker, root, '20'], {encoding: 'utf8', timeout: 15000});
        assert.ifError(invalid.error);
        assert.equal(invalid.status, 0, invalid.stderr);
        const incomplete = JSON.parse(invalid.stdout);
        assert.equal(incomplete.status, 'incomplete');
        assert.equal(incomplete.partial, true);
        assert.equal(incomplete.analyzed, 0);
        assert.deepEqual(incomplete.findings, []);
        assert.deepEqual(
            incomplete.skipped.map(({reason}) => reason),
            ['unavailable_workspace'],
        );
        assert.deepEqual(incomplete.integrations, {playwright: null, webmcp: null});

        // JSON can parse successfully without describing a package.
        const invalidShapes = [];
        for (const shape of ['null', 'true', '42', '"package"', '[]']) {
            writeFileSync(manifest, shape);
            const rejected = spawnSync(process.execPath, [worker, root, '20'], {encoding: 'utf8', timeout: 15000});
            assert.ifError(rejected.error);
            assert.equal(rejected.status, 0, rejected.stderr);
            const report = JSON.parse(rejected.stdout);
            invalidShapes.push([report.status, report.analyzed, report.skipped.map(({reason}) => reason)]);
        }
        assert.deepEqual(
            invalidShapes,
            Array.from({length: 5}, () => ['incomplete', 0, ['unavailable_workspace']]),
        );

        // Linked manifests outside the workspace cannot establish its boundary or installed API.
        const outside = mkdtempSync(join(tmpdir(), 'taiga-external-manifest-'));
        t.after(() => rmSync(outside, {recursive: true, force: true}));
        const external = join(outside, 'package.json');
        const packageManifest = join(pkg, 'package.json');
        const metadata = JSON.stringify({
            name: '@taiga-ui/core',
            version: '5.37.0',
            exports: {'.': {types: './index.d.ts'}},
        });
        const linkedReports = [];
        for (const [file, contents] of [
            [manifest, '{}'],
            [packageManifest, metadata],
        ]) {
            writeFileSync(external, contents);
            rmSync(file);
            symlinkSync(external, file);
            const linked = spawnSync(process.execPath, [worker, root, '20'], {encoding: 'utf8', timeout: 15000});
            assert.ifError(linked.error);
            assert.equal(linked.status, 0, linked.stderr);
            const unknown = JSON.parse(linked.stdout);
            linkedReports.push({
                status: unknown.status,
                skipped: unknown.skipped.map(({reason}) => reason),
                findings: unknown.findings,
            });
            rmSync(file);
            writeFileSync(file, contents);
        }

        assert.deepEqual(linkedReports, [
            {status: 'incomplete', skipped: ['unavailable_workspace'], findings: []},
            {status: 'incomplete', skipped: ['unresolved_contract', 'no_supported_templates'], findings: []},
        ]);

        const repaired = spawnSync(process.execPath, [worker, root, '20'], {encoding: 'utf8', timeout: 15000});
        assert.ifError(repaired.error);
        assert.equal(repaired.status, 0, repaired.stderr);
        assert.deepEqual(JSON.parse(repaired.stdout), report);
    }
});

test('bounded saved file reads preserve exact UTF-8 bytes and reject corrupt data', (t) => {
    const root = mkdtempSync(join(tmpdir(), 'taiga-bounded-read-'));
    t.after(() => rmSync(root, {recursive: true, force: true}));
    const file = join(root, 'template.html');
    const text = '\uFEFF<p>😀я</p>';
    const bytes = Buffer.from(text);
    writeFileSync(file, bytes);
    assert.equal(read(file, bytes.length), text);
    assert.throws(() => read(file, bytes.length - 1), /unsupported file/);
    writeFileSync(file, Buffer.from([0xc3, 0x28]));
    assert.throws(() => read(file), TypeError);
    assert.throws(() => read(root));
});
