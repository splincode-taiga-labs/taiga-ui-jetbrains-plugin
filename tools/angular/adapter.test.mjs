import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, readFileSync, rmSync, writeFileSync, symlinkSync, cpSync } from 'node:fs';
import { join, dirname, resolve } from 'node:path';
import { tmpdir } from 'node:os';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { scan } from './scan.mjs';
import { capabilities, readControl, checkSelection } from './integrations.mjs';
import { resolver } from './contracts.mjs';
const fixture = fileURLToPath(new URL('../../test-fixtures/angular-ui-validation/', import.meta.url));
const root = process.env.TAIGA_AST_FIXTURE ?? fixture;
const write = (file, text) => {
    mkdirSync(dirname(file), { recursive: true });
    writeFileSync(file, text);
};
const version = JSON.parse(readFileSync(join(root, 'node_modules/@taiga-ui/core/package.json'))).version;
const v4 = version.startsWith('4.');
const field = v4 ? 'tuiTextfield' : 'tuiInput';
const legacy =
    '<tui-textfield><input tuiSelect/><tui-data-list-wrapper *tuiTextfieldDropdown [items]="items" /></tui-textfield>';
function component(template) {
    return `import {Component as C} from '@angular/core';
import {TuiTextfield,TuiDialog,TuiDataList${v4 ? '' : ',TuiInput'}} from '@taiga-ui/core';
import {TuiSelect,TuiComboBox,TuiMultiSelect,TuiTree,TuiDataListWrapper} from '@taiga-ui/kit';
import {TuiTable} from '@taiga-ui/addon-table';
@C({imports:[TuiTextfield,TuiDialog,TuiDataList,TuiSelect,TuiComboBox,TuiMultiSelect,TuiTree,TuiDataListWrapper,TuiTable${v4 ? '' : ',TuiInput'}],${template}})
class Page {}`;
}
function directory(t, base) {
    const dir = mkdtempSync(join(base, 'adapter-'));
    t.after(() => rmSync(dir, { recursive: true, force: true }));
    return dir;
}
test('installed contracts, source offsets, control flow, static failures, cancellation and safe repeat', (t) => {
    const dir = directory(t, root);
    const page = join(dir, 'a.ts');
    const inline = component(
        'template:' +
            JSON.stringify(
                '@if (flag) {<span title="😀">text</span>\n' +
                    legacy.replace('tuiTextfieldDropdown', v4 ? 'tuiTextfieldDropdown' : 'tuiDropdown') +
                    '<tui-tree/>}',
            ),
    );
    write(page, inline);
    write(join(dir, 'b.ts'), component("templateUrl:'./page.html'"));
    const html = `<section><input ${field}/><input tuiComboBox/><select tuiMultiSelect></select><button tuiDialog>Open</button></section>
    <table tuiTable><tbody><tr><td tuiTd>Cell</td></tr></tbody></table>
    @for (node of nodes; track node) {<tui-tree [value]="node"/>}`;
    write(join(dir, 'page.html'), html);
    const result = scan(dir);
    assert.deepEqual(result.skipped, []);
    assert.equal(result.analyzed, 2);
    const ids = result.findings.map((f) => f.id).sort();
    assert.deepEqual(
        ids,
        [
            ...(v4 ? ['TaigaSelectMissingNew'] : []),
            'TaigaTreeRequiredInput',
            'TaigaInputTextfield',
            'TaigaComboBoxTextfield',
            'TaigaMultiSelectTextfield',
            'TaigaDialogTemplate',
            'TaigaTableContext',
        ].sort(),
    );
    const tree = result.findings.find((f) => f.id === 'TaigaTreeRequiredInput');
    assert.equal(inline.slice(tree.start, tree.end), '<tui-tree/>');
    assert.equal(tree.contract.version, version);
    assert.ok(tree.contract.inputs.some((i) => i.alias === 'value' && i.required));
    const input = result.findings.find((f) => f.id === 'TaigaInputTextfield');
    assert.equal(html.slice(input.start, input.end), field);
    assert.equal(readFileSync(page, 'utf8'), inline);
    if (v4) {
        const { edit } = result.findings.find((f) => f.edit);
        write(page, inline.slice(0, edit.offset) + edit.insert + inline.slice(edit.offset));
        assert.ok(!scan(dir).findings.some((f) => f.edit));
    }
    assert.throws(() => scan(dir, 50, AbortSignal.abort()), { name: 'AbortError' });
});
test('partial scopes never create edits', (t) => {
    const dir = directory(t, root);
    const target = "templateUrl:'./shared.html'";
    write(join(dir, 'a.ts'), component(target));
    write(join(dir, 'b.ts'), component(target));
    write(join(dir, 'shared.html'), legacy);
    write(join(dir, 'c.ts'), component("template:'<tui-tree></div>'"));
    write(join(dir, 'd.ts'), component('template:makeTemplate()'));
    write(join(dir, 'e.ts'), component('template:\'<section><input [tuiComboBox]="flag"/></section>\''));
    const report = scan(dir);
    assert.ok(report.partial);
    assert.deepEqual(report.findings, []);
    for (const reason of ['shared_template', 'malformed_template', 'dynamic_template', 'unresolved_control'])
        assert.ok(
            report.skipped.some((s) => s.reason === reason),
            reason,
        );
});
test('missing export and version replacement invalidate evidence on the next scan', (t) => {
    const dir = directory(t, tmpdir());
    const file = join(dir, 'node_modules/@taiga-ui/core');
    const manifest = (v) =>
        write(
            join(file, 'package.json'),
            JSON.stringify({ name: '@taiga-ui/core', version: v, exports: { '.': { types: './index.d.ts' } } }),
        );
    const lookup = () => resolver(dir, dir, new Map()).contracts('@taiga-ui/core', 'Field');
    manifest('4.69.0');
    write(join(file, 'index.d.ts'), 'export declare class Different {}');
    assert.deepEqual(lookup(), []);
    write(
        join(file, 'index.d.ts'),
        'export declare class Field { static ɵdir: x.ɵɵDirectiveDeclaration<Field,"input[abc]",never,{"privateName":{"alias":"publicName";"required":true}}>; }',
    );
    assert.equal(lookup()[0].inputs[0].alias, 'publicName');
    manifest('5.36.0');
    assert.equal(lookup()[0].version, '5.36.0');
});
test('optional helpers follow each consumer, pnpm links, removal and disconnect', async (t) => {
    const dir = directory(t, tmpdir());
    const apps = ['neither', 'playwright', 'webmcp', 'both'].map((n) => join(dir, 'apps', n));
    write(join(dir, 'nx.json'), '{}');
    const [none, pw, web, both] = apps;
    for (const app of apps) write(join(app, 'package.json'), '{"dependencies":{"@taiga-ui-labs/playwright":"*"}}');
    const location = (app, name) => join(app, 'node_modules/@taiga-ui-labs', name);
    for (const name of ['webmcp', 'playwright']) {
        const store = join(dir, 'node_modules/.pnpm', name);
        cpSync(location(fixture, name), store, { recursive: true });
        for (const app of [both, name === 'webmcp' ? web : pw]) {
            const dest = location(app, name);
            mkdirSync(dirname(dest), { recursive: true });
            symlinkSync(store, dest, 'dir');
        }
    }
    assert.deepEqual(
        apps.map((app) => Object.values(capabilities(app)).map(Boolean)),
        [
            [false, false],
            [true, false],
            [false, true],
            [true, true],
        ],
    );
    assert.equal((await checkSelection(none, { host: {}, selected: () => true })).status, 'skipped');
    const { tuiWebMcpReadTool } = await import(
        pathToFileURL(join(location(fixture, 'webmcp'), 'fesm2022/taiga-ui-labs-webmcp.mjs'))
    );
    let calls = 0;
    const tool = tuiWebMcpReadTool({
        name: 'status',
        description: 'status',
        read: () => {
            calls++;
            return { selected: true, secret: 'never return' };
        },
    });
    const bridge = { project: none, connected: true, tool };
    assert.equal((await readControl(none, bridge)).status, 'skipped');
    assert.equal((await readControl(web, bridge)).status, 'skipped');
    assert.equal(calls, 0);
    bridge.project = web;
    assert.deepEqual(await readControl(web, bridge), { status: 'passed', data: { selected: true } });
    bridge.connected = false;
    assert.equal((await readControl(web, bridge)).status, 'skipped');
    assert.equal((await readControl(web, null)).status, 'skipped');
    rmSync(location(web, 'webmcp'));
    assert.equal(capabilities(web).webmcp, null);
    write(join(location(both, 'webmcp'), 'package.json'), '{"name":"@taiga-ui-labs/webmcp","version":"9.0.0"}');
    assert.equal(capabilities(both).webmcp, null);
    assert.equal(calls, 1);
});
