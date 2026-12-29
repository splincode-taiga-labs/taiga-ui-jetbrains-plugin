import { spawnSync } from 'node:child_process';
import assert from 'node:assert/strict';
import { tmpdir } from 'node:os';
import { dirname, isAbsolute, join } from 'node:path';
import { cpSync, mkdirSync, readFileSync, mkdtempSync, realpathSync, rmSync, writeFileSync } from 'node:fs';
import { before, after, test } from 'node:test';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { build } from 'esbuild';
import { chromium } from 'playwright';
import core from './node_modules/@taiga-ui/core/package.json' with { type: 'json' };
import { v5, optionTemplate } from './select-template.mjs';
import { dialogCompatibilitySource, generatedSelectSource } from './recipes.mjs';

let browser;
let bundle;

before(async () => {
    const artifact = await build({
        plugins: [
            {
                name: 'generated-select',
                setup(builder) {
                    builder.onResolve({ filter: /^generated-select$/ }, () => ({
                        path: 'component.ts',
                        namespace: 'generated',
                    }));
                    builder.onLoad({ filter: /.*/, namespace: 'generated' }, () => ({
                        contents: generatedSelectSource,
                        loader: 'ts',
                        resolveDir: fileURLToPath(new URL('.', import.meta.url)),
                    }));
                },
            },
            {
                name: 'dialog-compatibility-recipe',
                setup(builder) {
                    builder.onResolve({ filter: /^dialog-compatibility-recipe$/ }, () => ({
                        path: 'component.ts',
                        namespace: 'dialog-compatibility',
                    }));
                    builder.onLoad({ filter: /.*/, namespace: 'dialog-compatibility' }, () => ({
                        contents: dialogCompatibilitySource,
                        loader: 'ts',
                        resolveDir: fileURLToPath(new URL('.', import.meta.url)),
                    }));
                },
            },
        ],
        entryPoints: [fileURLToPath(new URL('./browser.ts', import.meta.url))],
        tsconfigRaw: { compilerOptions: { experimentalDecorators: true } },
        bundle: true,
        write: false,
        format: 'iife',
        logLevel: 'error',
    });
    bundle = artifact.outputFiles[0].text;
    browser = await chromium.launch({ args: ['--enable-features=WebMCP'], executablePath: process.env.CHROMIUM_PATH });
});

after(async () => browser?.close());

async function fixture(t, expectedError) {
    const page = await browser.newPage({ offline: true });
    t.after(() => page.close());
    const errors = [];
    page.on('pageerror', (error) => errors.push(error.message));
    t.after(() => {
        if (expectedError) {
            assert.ok(errors.length, 'Expected a page error');
            for (const error of errors) {
                assert.match(error, expectedError);
            }
        } else {
            assert.deepEqual(errors, []);
        }
    });
    const url = 'https://taiga-ui.test/';
    await page.route('**/*', (route) =>
        route.request().url() === url
            ? route.fulfill({
                  contentType: 'text/html',
                  body: '<!doctype html><title>Angular UI validation fixture</title>',
              })
            : route.abort(),
    );
    await page.goto(url);
    await page.addStyleTag({
        content: ':root { --tui-font-offset: 0px; --tui-height-l: 3.5rem; --tui-padding-l: 1rem; } tui-textfield { width: 20rem; }',
    });
    await page.addScriptTag({ content: bundle });
    return page;
}

test('TestBed observes button and host directive attachment, including the loading component', async (t) => {
    const page = await fixture(t);
    const results = await page.evaluate(async () => [
        (await window.mount('button', false)).button(),
        (await window.mount('button', true)).button(),
    ]);
    assert.deepEqual(results, [
        [false, false, false],
        [true, true, true],
    ]);
});

test('a compiled unknown event misses a real directive output', async (t) => {
    const page = await fixture(t);
    const values = await page.evaluate(async () => [
        (await window.mount('output', false)).output(),
        (await window.mount('output', true)).output(),
    ]);
    assert.deepEqual(values, [null, 7]);
});

test('a complete select opens a dropdown and writes the selected value', async (t) => {
    const incomplete = await fixture(t);
    await incomplete.evaluate(() => window.mount('select', false).then(() => null));
    await incomplete.getByLabel('Person').click();
    assert.equal(await incomplete.locator('tui-data-list').count(), 0);

    const complete = await fixture(t);
    const option = complete.locator('tui-data-list').getByText('Ada', { exact: true });
    await complete.evaluate(() => window.mount('select', true).then(() => null));
    await complete.getByLabel('Person').click();
    await option.click({ timeout: 5000 });
    await complete.locator('output').getByText('Ada', { exact: true }).waitFor({ timeout: 5000 });
    await option.waitFor({ state: 'hidden', timeout: 5000 });
});

test('v4 modern Select needs new on the retained dropdown to select a value at runtime', { skip: v5 }, async (t) => {
    const expectedError = /Class constructor [^ ]*TuiSelectOption[^ ]* cannot be invoked without 'new'/;
    const broken = await fixture(t, expectedError);
    await broken.evaluate(() => window.mount('select', true, false).then(() => null));
    const error = broken.waitForEvent('pageerror', { timeout: 5000 });
    await broken.getByLabel('Person').click();
    assert.match((await error).message, expectedError);
    assert.equal(await broken.locator('output').textContent(), '');

    const fixed = await fixture(t);
    await fixed.evaluate(() => window.mount('select', true, true).then(() => null));
    await fixed.getByLabel('Person').click();
    const option = fixed.locator('tui-data-list').getByText('Ada', { exact: true });
    await option.click({ timeout: 5000 });
    await fixed.locator('output').getByText('Ada', { exact: true }).waitFor({ timeout: 5000 });
    await option.waitFor({ state: 'hidden', timeout: 5000 });
});

test('v4 explicit Select dropdown template also requires the static new marker', {skip: v5}, async (t) => {
    const expectedError = /Class constructor [^ ]*TuiSelectOption[^ ]* cannot be invoked without 'new'/;
    const broken = await fixture(t, expectedError);
    await broken.evaluate(() => window.mount('select-explicit', true, false).then(() => null));
    const error = broken.waitForEvent('pageerror', {timeout: 5000});
    await broken.getByLabel('Person').click();
    assert.match((await error).message, expectedError);
    assert.equal(await broken.locator('output').textContent(), '');

    const fixed = await fixture(t);
    await fixed.evaluate(() => window.mount('select-explicit', true, true).then(() => null));
    await fixed.getByLabel('Person').click();
    await fixed.locator('tui-data-list').getByText('Ada', {exact: true}).click({timeout: 5000});
    await fixed.locator('output').getByText('Ada', {exact: true}).waitFor({timeout: 5000});
});

test('v4 attribute-bound new does not activate modern Select options', { skip: v5 }, async (t) => {
    const expectedError = /Class constructor [^ ]*TuiSelectOption[^ ]* cannot be invoked without 'new'/;
    for (const flag of [true, false]) {
        const page = await fixture(t, expectedError);
        await page.evaluate((flag) => window.mount('select', true, true, flag).then(() => null), flag);
        const error = page.waitForEvent('pageerror', { timeout: 5000 });
        await page.getByLabel('Person').click();
        assert.match((await error).message, expectedError);
        assert.equal(await page.locator('output').textContent(), '');
    }
});

test('mutating a signal value in place does not invalidate its computed consumer', async (t) => {
    const page = await fixture(t);
    await page.evaluate(() => window.mount('signal', false).then(() => null));
    await page.getByRole('button', { name: 'Add' }).click();
    assert.equal(await page.locator('output').textContent(), '0');

    await page.evaluate(() => window.mount('signal', true).then(() => null));
    await page.getByRole('button', { name: 'Add' }).click();
    await page.locator('output').getByText('1', { exact: true }).waitFor({ timeout: 5000 });
});

test('takeUntilDestroyed needs an injection context or an explicit DestroyRef', async (t) => {
    const page = await fixture(t);
    await assert.rejects(
        page.evaluate(async () => (await window.mount('lifetime', false)).lifecycle(false)),
        /NG0203/,
    );
    await page.evaluate(async () => (await window.mount('lifetime', true)).lifecycle(true));
});

test('destroying a component tears down the bound RxJS subscription', async (t) => {
    const page = await fixture(t);
    const results = await page.evaluate(async () => [
        (await window.mount('lifetime', false)).teardown(),
        (await window.mount('lifetime', true)).teardown(),
    ]);
    assert.deepEqual(results, [
        { delivered: 3, teardowns: 0 },
        { delivered: 1, teardowns: 1 },
    ]);
});

test('number validation rejects NaN, infinities and out-of-range values and accepts both boundaries', async (t) => {
    const page = await fixture(t);
    const results = await page.evaluate(async () => [
        (await window.mount('numbers', false)).numbers(),
        (await window.mount('numbers', true)).numbers(),
    ]);
    assert.deepEqual(results, [
        [true, false, false, false, true, true, false],
        [false, false, false, false, true, true, false],
    ]);
});

test('Select only writes the clicked option when its value receiver is attached', async (t) => {
    for (const includeValue of [false, true]) {
        const page = await fixture(t);
        await page.evaluate((value) => window.mount('option', value).then(() => null), includeValue);
        await page.getByLabel('Person').click();
        const list = page.locator('tui-data-list');
        await list.getByText('Ada', { exact: true }).click({ timeout: 5000 });
        const output = page.locator('output');
        if (includeValue) {
            await output.getByText('Ada', { exact: true }).waitFor({ timeout: 5000 });
        } else {
            assert.equal(await output.textContent(), '');
            await list.getByText('Lin', { exact: true }).click({ timeout: 5000 });
            await output.getByText('Lin', { exact: true }).waitFor({ timeout: 5000 });
        }
    }
});

test(`Taiga UI ${core.version} icon actions and Select need accessible names in Chromium`, async (t) => {
    for (const correct of [false, true]) {
        const page = await fixture(t);
        await page.evaluate((named) => window.mount('accessible', named).then(() => null), correct);
        const button = page.locator('button[tuiIconButton][iconStart]');
        const select = page.locator('input[tuiSelect]');
        const name = { name: correct ? 'Person' : '', exact: true };
        const field = page.getByRole('textbox', name).or(page.getByRole('combobox', name));
        assert.equal(await select.and(field).count(), 1);
        assert.equal(
            await button.and(page.getByRole('button', { name: correct ? 'Show' : '', exact: true })).count(),
            1,
        );
    }
});

test('generated Select writes the chosen person', async (t) => {
    const page = await fixture(t);
    await page.evaluate(() => window.mountPerson());
    await page.getByLabel('Person').click({ timeout: 5000 });
    await page.locator('tui-data-list').getByText('Ada', { exact: true }).click({ timeout: 5000 });
    await page.locator('output').getByText('Ada', { exact: true }).waitFor({ timeout: 5000 });
});

test('installed Playwright helper distinguishes a broken Select from a working one', async (t) => {
    const candidate = process.env.TAIGA_CANDIDATE_CLI;
    assert.ok(!candidate || isAbsolute(candidate), 'TAIGA_CANDIDATE_CLI must point to an absolute installed executable');
    const launcher = candidate && realpathSync(candidate);
    const adapter = launcher
        ? pathToFileURL(join(dirname(launcher), '../angular/integrations.mjs'))
        : new URL('../../tools/angular/integrations.mjs', import.meta.url);
    const { verifyApplication } = await import(adapter);
    const { scan } = await import('../../tools/angular/scan.mjs');
    const root = mkdtempSync(join(tmpdir(), 'taiga-agent-'));
    t.after(() => rmSync(root, { recursive: true, force: true }));
    writeFileSync(join(root, 'nx.json'), '{}');
    const install = (dir, name) =>
        cpSync(new URL('./node_modules/' + name, import.meta.url), join(dir, 'node_modules', name), { recursive: true });
    for (const name of ['@taiga-ui', '@angular/core', '@playwright/test', 'playwright', 'playwright-core']) {
        install(root, name);
    }
    const compareCandidate = (app, report, expectedExit, scenario) => {
        if (!launcher) return report;
        const run = spawnSync(launcher, ['--offline', '--project', app, 'templates', '--json'], {
            encoding: 'utf8',
            timeout: 90000,
        });
        assert.ifError(run.error);
        assert.equal(run.status, expectedExit, scenario);
        const installed = JSON.parse(run.stdout);
        const expected = JSON.parse(JSON.stringify(report));
        for (const key of ['status', 'analyzed', 'partial', 'skipped', 'integrations', 'findings']) {
            assert.deepEqual(installed[key], expected[key], scenario + ': ' + key);
        }
        return installed;
    };
    for (const [scenario, pw, web, good] of [
        ['neither', false, false, true],
        ['playwright', true, false, true],
        ['webmcp', false, true, true],
        ['both', true, true, true],
        ['sibling-only', false, false, true],
        ['removed', false, false, true],
        ['broken', true, true, false],
    ]) {
        const app = join(root, scenario);
        mkdirSync(app);
        if (pw) install(app, '@taiga-ui-labs/playwright');
        if (web) install(app, '@taiga-ui-labs/webmcp');
        const source = `import {Component} from '@angular/core';
            import {TuiRoot,TuiDataList,TuiTextfield} from '@taiga-ui/core';
            import {TuiSelect} from '@taiga-ui/kit';
            @Component({imports:[TuiRoot,TuiDataList,TuiTextfield,TuiSelect],template:${JSON.stringify(optionTemplate(good))}})
            class Example {}`;
        const path = app + '/example.ts';
        writeFileSync(path, source);
        if (scenario === 'removed') {
            for (const helper of ['playwright', 'webmcp']) install(app, '@taiga-ui-labs/' + helper);
            const installed = compareCandidate(app, scan(app), 0, 'before removal');
            assert.ok(Object.values(installed.integrations).every(Boolean));
            rmSync(join(app, 'node_modules', '@taiga-ui-labs'), { recursive: true });
        }
        const report = compareCandidate(app, scan(app), good ? 0 : 1, scenario);
        assert.deepEqual([Boolean(report.integrations.playwright), Boolean(report.integrations.webmcp)], [pw, web]);
        assert.equal(report.status, good ? 'clean' : 'findings', JSON.stringify(report.skipped));
        await assert.rejects(verifyApplication(app, { report: { ...report, partial: undefined } }), /template report/);
        await assert.rejects(verifyApplication(app, { report: { ...report, status: 'incomplete' } }), /template report/);
        const page = await fixture(t);
        page.setDefaultTimeout(5000);
        await page.evaluate(([value, expose]) => window.mount('option', value, true, undefined, expose).then(() => null), [good, web]);
        const selected = async () => (await page.locator('output').textContent()) === 'Ada';
        const bridge = {
            project: app,
            connected: true,
            page,
            url: page.url(),
            name: 'readSelection',
        };
        await assert.rejects(verifyApplication(app, { report, bridge, signal: AbortSignal.abort() }), { name: 'AbortError' });
        const result = await verifyApplication(app, {
            report,
            bridge,
            selection: {
                host: page.locator('tui-textfield'),
                label: 'Ada',
                selected: async () => {
                    if (good) await page.locator('output').getByText('Ada', { exact: true }).waitFor();
                    return selected();
                },
            },
        });
        assert.equal(result.templates.status, good ? 'passed' : 'failed');
        assert.equal(result.playwright.status, pw ? (good ? 'passed' : 'failed') : 'skipped', scenario);
        assert.equal(result.compiler, 'skipped');
        assert.deepEqual(result.webmcp, web ? { status: 'passed', data: { selected: pw && good } } : { status: 'skipped' });
        assert.equal(await selected(), pw && good);
        if (scenario === 'playwright') {
            // Reuse the installed helper's peer: loading a second @playwright/test copy
            // in this process fails before the selection callback can run.
            await page.evaluate(() => window.mount('option', true).then(() => null));
            let observed = false;
            let reload;
            const stale = await verifyApplication(app, {
                report,
                selection: {
                    host: page.locator('tui-textfield'),
                    label: 'Ada',
                    selected: async () => {
                        await page.locator('output').getByText('Ada', { exact: true }).waitFor();
                        observed = await selected();
                        reload = page.reload();
                        await reload;
                        return observed;
                    },
                },
            });
            assert.ok(observed, 'Read the selected model before navigation');
            assert.ok(reload, 'Started reloading after reading the model');
            assert.deepEqual(stale.playwright, { status: 'skipped', reason: 'page_changed' });
            // Invalidation ends evidence collection before the navigation settles.
            await reload;
        }
        if (web) {
            await page.evaluate(() => window.mount('button', true).then(() => null));
            assert.equal((await page.webmcp.tools()).some(({ name }) => name === bridge.name), false);
            const stale = await verifyApplication(app, { report, bridge });
            assert.equal(stale.webmcp.status, 'failed');
        }
        assert.equal(scan(app).status, report.status);
        assert.equal(readFileSync(path, 'utf8'), source);
    }
});

test('native WebMCP discards a pending read when the page reloads', async (t) => {
    const { readControl } = await import('../../tools/angular/integrations.mjs');
    const project = realpathSync(fileURLToPath(new URL('.', import.meta.url)));
    const page = await fixture(t);
    await page.evaluate(() => {
        (document.modelContext ?? navigator.modelContext).registerTool({
            name: 'readSelection',
            description: 'Read selection',
            annotations: { readOnlyHint: true },
            inputSchema: { type: 'object', properties: {}, additionalProperties: false },
            execute: async () => {
                document.title = 'started';
                return new Promise(() => {});
            },
        });
    });
    const bridge = { project, connected: true, page, url: page.url(), name: 'readSelection' };
    const pending = readControl(project, bridge);
    await page.waitForFunction(() => document.title === 'started', undefined, { timeout: 2000 });
    await page.reload();
    assert.deepEqual(await pending, { status: 'skipped' });
});

test('native WebMCP discards a pending read when the renderer crashes', async (t) => {
    const { readControl } = await import('../../tools/angular/integrations.mjs');
    const project = realpathSync(fileURLToPath(new URL('.', import.meta.url)));
    const page = await fixture(t);
    await page.evaluate(() => {
        (document.modelContext ?? navigator.modelContext).registerTool({
            name: 'readSelection',
            description: 'Read selection',
            annotations: { readOnlyHint: true },
            inputSchema: { type: 'object', properties: {}, additionalProperties: false },
            execute: async () => {
                document.title = 'started';
                return new Promise(() => {});
            },
        });
    });
    const bridge = { project, connected: true, page, url: page.url(), name: 'readSelection' };
    const pending = readControl(project, bridge);
    await page.waitForFunction(() => document.title === 'started', undefined, { timeout: 2000 });
    const cdp = await page.context().newCDPSession(page);
    const crashed = page.waitForEvent('crash');
    // Page.crash deliberately terminates this dedicated synthetic test page.
    void cdp.send('Page.crash').catch(() => {});
    await crashed;
    assert.deepEqual(await pending, { status: 'skipped' });
});

async function selectFirstOption(page, field) {
    await field.focus();
    await field.press('ArrowDown');
    await page.locator('tui-data-list').waitFor();
    await page.waitForFunction(() => document.querySelector('tui-dropdown')?.getAnimations().length === 0);
    await page.keyboard.press('ArrowDown');
    await page.locator('tui-data-list [role="option"]:focus').waitFor();
    await page.keyboard.press('Enter');
}

test('named fields and keyboard selection update ComboBox and MultiSelect models', async (t) => {
    const page = await fixture(t);
    page.setDefaultTimeout(3500);
    await page.evaluate(() => window.mountControls());
    for (const label of ['Name', 'City', 'People'])
        assert.equal(await page.getByLabel(label, { exact: true }).count(), 1);
    const city = page.getByLabel('City');
    await selectFirstOption(page, city);
    await page
        .locator('#city')
        .getByText(/Paris|Rome/)
        .waitFor();
    await page.locator('tui-data-list').waitFor({ state: 'detached' });
    const people = page.getByLabel('People', { exact: true });
    assert.match(await people.ariaSnapshot(), /(textbox|combobox) "People"/);
    await selectFirstOption(page, people);
    await page.locator('#people').getByText(/Paris|Rome/).waitFor();
    await page.keyboard.press('Escape');
});

test('row rendering and tree expansion', async (t) => {
    const page = await fixture(t);
    page.setDefaultTimeout(3500);
    await page.evaluate(() => window.mountControls());
    assert.equal(await page.getByRole('cell').innerText(), 'Ada');
    const child = page.locator('tui-tree-item tui-tree-item').first();
    const initial = await child.isVisible();
    await page.locator('tui-tree-item button').first().click();
    await child.waitFor({ state: initial ? 'hidden' : 'visible' });
});

test('dialog opens and closes', async (t) => {
    const page = await fixture(t);
    await page.evaluate(() => window.mountControls());
    await page.getByText('Open settings', { exact: true }).click();
    const done = page.getByText('Done', { exact: true });
    await done.click();
    await done.waitFor({ state: 'detached' });
});

test('dialog compatibility recipe restores focus for Done and Escape', async (t) => {
    const page = await fixture(t);
    page.setDefaultTimeout(3500);
    const errors = [];
    page.on('console', (message) => {
        // The offline fixture intentionally blocks external fonts and icons.
        if (message.type() === 'error' && !message.text().startsWith('Failed to load resource:')) {
            errors.push(message.text());
        }
    });
    t.after(() => assert.deepEqual(errors, []));
    await page.evaluate(() => window.mountDialogCompatibility());
    const trigger = page.getByRole('button', { name: 'Open settings' });
    const button = await trigger.elementHandle();

    for (const [name, close] of [
        ['Done', () => page.getByRole('button', { name: 'Done' }).click()],
        ['Escape', () => page.keyboard.press('Escape')],
    ]) {
        t.diagnostic(name);
        await trigger.press('Enter');
        const dialog = page.getByRole('dialog', { name: 'Settings' });
        await dialog.getByRole('button', { name: 'Done' }).waitFor();
        await page.waitForFunction(() => document.activeElement?.closest('[role=dialog]'));
        await close();
        await dialog.waitFor({ state: 'detached' });
        await page.waitForFunction((node) => document.activeElement === node && !node.closest('[inert]'), button);
    }
});

test('MultiSelect requires a multi owner to render its selected value', async (t) => {
    const page = await fixture(t);
    const template = `<tui-textfield><input tuiInputChip [formControl]="people"/></tui-textfield>`;
    await assert.rejects(page.evaluate((html) => window.mountMulti(html), template), /NG0201/);
    const { scan } = await import(process.env.TAIGA_SCAN_URL ?? '../../tools/angular/scan.mjs');
    const app = mkdtempSync(fileURLToPath(new URL('./multi-example-', import.meta.url)));
    t.after(() => rmSync(app, { recursive: true, force: true }));
    writeFileSync(app + '/multi.ts', `import {Component} from '@angular/core';
        import {TuiTextfield} from '@taiga-ui/core';
        import {TuiInputChip} from '@taiga-ui/kit';
        import {ReactiveFormsModule} from '@angular/forms';
        @Component({imports:[TuiTextfield,TuiInputChip,ReactiveFormsModule],templateUrl:'./multi.html'})
        class Multi {}`);
    writeFileSync(app + '/multi.html', template);
    const report = scan(app);
    assert.equal(report.status, 'findings');
    const { offset, insert } = report.findings[0].edit;
    const fixed = template.slice(0, offset) + insert + template.slice(offset);
    assert.equal(readFileSync(app + '/multi.html', 'utf8'), template);
    await page.evaluate((html) => window.mountMulti(html), fixed);
    await page.locator('tui-textfield').getByText('Ada', { exact: true }).first().waitFor({ timeout: 3500 });
});

test('MultiSelect requires a multi owner even through bare ng-container', async (t) => {
    const page = await fixture(t);
    const template = '<tui-textfield><ng-container><ng-container><input tuiInputChip [formControl]="people"/></ng-container></ng-container></tui-textfield>';
    await assert.rejects(page.evaluate((html) => window.mountMulti(html), template), /NG0201/);

    const { scan } = await import(process.env.TAIGA_SCAN_URL ?? '../../tools/angular/scan.mjs');
    const app = mkdtempSync(fileURLToPath(new URL('./multi-container-', import.meta.url)));
    t.after(() => rmSync(app, {recursive: true, force: true}));
    writeFileSync(app + '/multi.ts', `import {Component} from '@angular/core';
        import {TuiTextfield} from '@taiga-ui/core';
        import {TuiInputChip} from '@taiga-ui/kit';
        import {ReactiveFormsModule} from '@angular/forms';
        @Component({imports:[TuiTextfield,TuiInputChip,ReactiveFormsModule],templateUrl:'./multi.html'})
        class Multi {}`);
    writeFileSync(app + '/multi.html', template);
    const report = scan(app);
    assert.equal(report.status, 'findings');
    assert.equal(report.findings[0].id, 'TaigaMultiSelectMulti');
    assert.equal(report.findings[0].edit, undefined);
    const fixed = template.replace('tui-textfield>', 'tui-textfield multi>');
    writeFileSync(app + '/multi.html', fixed);
    assert.equal(scan(app).status, 'clean');
    await page.evaluate((html) => window.mountMulti(html), fixed);
    await page.locator('tui-textfield').getByText('Ada', {exact: true}).first().waitFor({timeout: 3500});
    const missingOwner = template.replaceAll('tui-textfield', 'div');
    await assert.rejects(page.evaluate((html) => window.mountMulti(html), missingOwner), /NG0201/);
    writeFileSync(app + '/multi.html', missingOwner);
    const missing = scan(app);
    assert.equal(missing.status, 'findings');
    assert.equal(missing.findings[0].id, 'TaigaMultiSelectTextfield');
    assert.equal(missing.findings[0].edit, undefined);
});
