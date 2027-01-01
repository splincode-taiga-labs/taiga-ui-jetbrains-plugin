import {EventEmitter} from 'node:events';
import ts from 'typescript';
import {spawnSync} from 'node:child_process';
import test from 'node:test';
import {runtimeGap} from './worker.mjs';
import assert from 'node:assert/strict';
import {
    mkdtempSync,
    mkdirSync,
    realpathSync,
    readFileSync,
    rmSync,
    writeFileSync,
    symlinkSync,
    cpSync,
    chmodSync,
    readdirSync,
} from 'node:fs';
import {join, dirname} from 'node:path';
import {tmpdir} from 'node:os';
import {fileURLToPath, pathToFileURL} from 'node:url';
import {scan} from './scan.mjs';
import {capabilities, readControl, checkSelection, verifyApplication} from './integrations.mjs';
import {resolver} from './contracts.mjs';
import {entry} from './packages.mjs';
test('worker reports unsupported Node versions without a clean result', () => {
    for (const version of ['22.22.3', '22.23.0', '24.15.0', '24.24.0', '26.0.0', '26.3.1'])
        assert.equal(runtimeGap(version), null);
    for (const version of ['18.20.1', '22.22.2', '23.9.0', '24.14.9', '25.9.0', '27.0.0']) {
        const result = runtimeGap(version);
        assert.equal(result.status, 'incomplete');
        assert.equal(result.partial, true);
        assert.equal(result.skipped[0].reason, 'unsupported_node');
        assert.ok(result.skipped[0].message.includes(version));
        assert.ok(result.skipped[0].message.includes('JavaScript Runtime'));
        assert.ok(result.skipped[0].message.includes('PATH'));
        assert.equal(result.analyzed, 0);
    }
});
const fixture = fileURLToPath(new URL('../../test-fixtures/angular-ui-validation/', import.meta.url));
const root = process.env.TAIGA_AST_FIXTURE ?? fixture;
const write = (file, text) => {
    mkdirSync(dirname(file), {recursive: true});
    writeFileSync(file, text);
};
test('offline button exports come from each installed public entry on cold and warm reads', () => {
    const cache = new Map();
    const workspace = join(fixture, '..');
    for (let pass = 0; pass < 2; pass++) {
        for (const major of [4, 5]) {
            const app = join(workspace, 'taiga-ui-v' + major);
            const api = resolver(app, workspace, cache);
            const pkg = '@taiga-ui/core';
            const [button] = api.contracts(pkg, 'TuiButton');
            assert.equal(button.symbol, 'TuiButton');
            assert.equal(button.version.split('.')[0], String(major));
            assert.ok(button.inputs.some((input) => input.alias === 'size'));
            assert.equal(api.hasValue(pkg, 'TuiButtonX'), major === 5);
            assert.equal(api.hasValue(pkg, 'TuiMissingButton'), false);
        }
    }
});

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
@C({standalone: true, imports:[TuiTextfield,TuiDialog,TuiDataList,TuiSelect,TuiComboBox,TuiMultiSelect,TuiTree,TuiDataListWrapper,TuiTable${v4 ? '' : ',TuiInput'}],${template}})
class Page {}`;
}
function directory(t, base) {
    const dir = mkdtempSync(join(base, 'adapter-'));
    t.after(() => rmSync(dir, {recursive: true, force: true}));
    return dir;
}
test('corrupt external template bytes cannot produce a clean result or authorize sibling edits', (t) => {
    const dir = directory(t, root);
    write(join(dir, 'page.ts'), component("templateUrl:'./page.html'"));
    const html = '<tui-tree [value]="node"></tui-tree>';
    const file = join(dir, 'page.html');
    write(file, html);
    assert.equal(scan(dir).status, 'clean');
    write(file, Buffer.concat([Buffer.from(html + '<!--'), Buffer.from([0xc3, 0x28]), Buffer.from('-->')]));
    write(
        join(dir, 'sibling.ts'),
        component('template:' + JSON.stringify(v4 ? legacy : legacy.replace('tuiTextfieldDropdown', 'tuiDropdown'))),
    );
    const report = scan(dir);
    assert.equal(report.status, 'incomplete');
    assert.ok(report.skipped.some(({reason}) => reason === 'unavailable_source'));
    if (v4) assert.ok(report.findings.some(({id}) => id === 'TaigaSelectMissingNew'));
    assert.ok(report.findings.every(({edit}) => edit === undefined));
});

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
    <table tuiTable><tbody><tr tuiTr><td tuiTd>Cell</td></tr></tbody></table>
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
        const {edit} = result.findings.find((f) => f.edit);
        write(page, inline.slice(0, edit.offset) + edit.insert + inline.slice(edit.offset));
        assert.ok(!scan(dir).findings.some((f) => f.edit));
    }
    assert.throws(() => scan(dir, 50, AbortSignal.abort()), {name: 'AbortError'});
});
test('Select distinguishes the static new marker from attribute bindings', {skip: !v4}, (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'select.ts');
    const source = (marker) => component('template:' + JSON.stringify(legacy.replace('[items]', marker + ' [items]')));
    write(file, source('new'));
    assert.equal(scan(dir).status, 'clean');

    for (const expression of ['true', 'false', 'flag ? true : null']) {
        const text = source('[attr.new]="' + expression + '"');
        write(file, text);
        const report = scan(dir);
        assert.equal(report.status, 'findings');
        assert.equal(report.findings.length, 1);
        const [finding] = report.findings;
        assert.equal(finding.id, 'TaigaSelectMissingNew');
        assert.equal(finding.edit, undefined);
        assert.ok(text.slice(finding.start, finding.end).startsWith('[attr.new]'));
    }

    write(file, source('[attr.new]="flag" custom'));
    const ambiguous = scan(dir);
    assert.equal(ambiguous.status, 'incomplete');
    assert.ok(ambiguous.skipped.some((s) => s.reason === 'dynamic_select_new'));
    assert.deepEqual(ambiguous.findings, []);

    const custom = source('[attr.new]="flag"')
        .replaceAll('TuiTree,TuiDataListWrapper,TuiTable', 'TuiTree,TuiTable')
        .replace('Component as C', 'Component as C, Component')
        .replace('@C(', "@Component({selector:'tui-data-list-wrapper',template:''}) class CustomWrapper {}\n@C(")
        .replace('imports:[', 'imports:[CustomWrapper,');
    write(file, custom);
    const unresolved = scan(dir);
    assert.equal(unresolved.status, 'incomplete');
    assert.deepEqual(unresolved.findings, []);
});

test('legacy Select diagnoses missing new with a normal label but does not expand auto edits', {skip: !v4}, (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'labeled-select.ts');
    const template = (html) => write(file, component('template:' + JSON.stringify(html)));
    for (const html of [
        legacy.replace('<input', '<label tuiLabel>Person</label><input'),
        legacy
            .replace('<tui-textfield>', '<tui-textfield tuiChevron>')
            .replace('<input tuiSelect/>', '<label tuiLabel>Person</label><input tuiSelect [(ngModel)]="person"/>'),
    ]) {
        template(html);
        const result = scan(dir);
        assert.equal(result.status, 'findings');
        assert.equal(result.findings.length, 1);
        assert.equal(result.findings[0].id, 'TaigaSelectMissingNew');
        assert.equal(result.findings[0].edit, undefined);
        template(html.replace('[items]', 'new [items]'));
        assert.equal(scan(dir).status, 'clean');
    }
    template(legacy);
    assert.ok(scan(dir).findings[0].edit);
    template(legacy.replace('<input tuiSelect/>', '<input tuiSelect/><input tuiSelect/>'));
    assert.equal(scan(dir).findings.length, 0);
});

test('v4 explicit dropdown templates report the missing static new marker without an edit', {skip: !v4}, (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'explicit-select.ts');
    const explicit = (marker, templateMarker = 'tuiTextfieldDropdown') =>
        '<tui-textfield><input tuiSelect/><ng-template ' +
        templateMarker +
        '><tui-data-list-wrapper ' +
        marker +
        ' [items]="items" /></ng-template></tui-textfield>';
    for (const marker of ['', '[attr.new]="flag"']) {
        const source = component('template:' + JSON.stringify(explicit(marker)));
        write(file, source);
        const result = scan(dir);
        assert.equal(result.status, 'findings');
        assert.deepEqual(
            result.findings.map(({id}) => id),
            ['TaigaSelectMissingNew'],
        );
        assert.equal(result.findings[0].edit, undefined);
        assert.ok(
            source
                .slice(result.findings[0].start, result.findings[0].end)
                .includes(marker ? '[attr.new]' : 'tuiTextfieldDropdown'),
        );
    }
    write(file, component('template:' + JSON.stringify(explicit('new'))));
    assert.equal(scan(dir).status, 'clean');
    for (const templateMarker of [
        'tuiTextfieldDropdown #ref',
        'tuiTextfieldDropdown let-item',
        '[attr.tuiTextfieldDropdown]="flag"',
    ]) {
        write(file, component('template:' + JSON.stringify(explicit('', templateMarker))));
        const result = scan(dir);
        assert.equal(result.status, 'incomplete');
        assert.deepEqual(result.findings, []);
    }
    write(
        file,
        component(
            'template:' + JSON.stringify(explicit('').replace('</ng-template>', '<div>extra</div></ng-template>')),
        ),
    );
    assert.equal(scan(dir).status, 'incomplete');
    write(
        file,
        component('template:' + JSON.stringify(explicit(''))).replaceAll(
            'TuiTree,TuiDataListWrapper,TuiTable',
            'TuiTree,TuiTable',
        ),
    );
    assert.equal(scan(dir).status, 'incomplete');
    for (const html of [
        explicit('labels'),
        explicit('').replace('<input tuiSelect/>', '<input tuiSelect/><input tuiSelect/>'),
    ]) {
        write(file, component('template:' + JSON.stringify(html)));
        assert.equal(scan(dir).status, 'incomplete');
        assert.deepEqual(scan(dir).findings, []);
    }
});

test('Select never proposes a new marker for a wrapper with only DOM items bindings', {skip: !v4}, (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'select.ts');
    const template = (html) => write(file, component('template:' + JSON.stringify(html)));
    for (const prefix of ['attr.', 'class.', 'style.']) {
        for (const marker of ['', '[attr.new]="flag" ']) {
            template(legacy.replace('[items]', marker + '[' + prefix + 'items]'));
            const report = scan(dir);
            assert.equal(report.status, 'incomplete', prefix + marker);
            assert.ok(report.skipped.some(({reason}) => reason === 'dynamic_select_items'));
            assert.deepEqual(report.findings, []);
        }
    }
    template(legacy);
    const normal = scan(dir);
    assert.deepEqual(
        normal.findings.map(({id}) => id),
        ['TaigaSelectMissingNew'],
    );
    assert.ok(normal.findings[0].edit);
    template(legacy.replace('[items]', 'new [items]'));
    assert.equal(scan(dir).status, 'clean');
});

test('Select never proposes duplicate edits across dynamic dropdown owners', {skip: !v4}, (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'select.ts');
    for (const branch of ['@if (flag) {<input tuiSelect/>}', '@for (i of items; track i) {<input tuiSelect/>}']) {
        write(
            file,
            component('template:' + JSON.stringify(legacy.replace('</tui-textfield>', branch + '</tui-textfield>'))),
        );
        const report = scan(dir);
        assert.equal(report.status, 'incomplete');
        assert.ok(report.skipped.some(({reason}) => reason === 'dynamic_dropdown_owner'));
        assert.deepEqual(report.findings, []);
    }
    write(
        file,
        component(
            'template:' + JSON.stringify(legacy.replace('<input tuiSelect/>', '@if (flag) {<input tuiSelect/>}')),
        ),
    );
    const conditional = scan(dir);
    assert.equal(conditional.status, 'incomplete');
    assert.ok(conditional.skipped.some(({reason}) => reason === 'dynamic_dropdown_owner'));
    assert.deepEqual(conditional.findings, []);
    for (const html of [legacy, legacy.replace('<input tuiSelect/>', '@let available = items; <input tuiSelect/>')]) {
        write(file, component('template:' + JSON.stringify(html)));
        const normal = scan(dir);
        assert.deepEqual(
            normal.findings.map(({id}) => id),
            ['TaigaSelectMissingNew'],
        );
        assert.ok(normal.findings[0].edit);
    }
});

test('ComboBox dynamic dropdown owners cannot duplicate option diagnostics', (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'combo.ts');
    const option = v4 ? 'tuiOption new' : 'tuiOption';
    const dropdown = v4 ? 'tuiTextfieldDropdown' : 'tuiDropdown';
    const normal = `<tui-textfield><input tuiComboBox/><tui-data-list *${dropdown}>
        <button ${option}>Missing</button><button ${option} [value]="item">Item</button></tui-data-list></tui-textfield>`;
    const source = (html) => write(file, component('template:' + JSON.stringify(html)));
    for (const branch of ['@if (flag) {<input tuiComboBox/>}', '@for (i of items; track i) {<input tuiComboBox/>}']) {
        source(normal.replace('</tui-textfield>', branch + '</tui-textfield>'));
        const report = scan(dir);
        assert.equal(report.status, 'incomplete');
        assert.ok(report.skipped.some(({reason}) => reason === 'dynamic_dropdown_owner'));
        assert.deepEqual(report.findings, []);
    }
    source(normal);
    assert.deepEqual(
        scan(dir).findings.map(({id}) => id),
        ['TaigaComboBoxMissingOptionValue'],
    );
});

test('structural dropdown owners remain incomplete regardless of child order', (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'conditional.ts');
    const option = v4 ? 'tuiOption new' : 'tuiOption';
    const dropdown = v4 ? 'tuiTextfieldDropdown' : 'tuiDropdown';
    const combo = `<tui-data-list *${dropdown}>
        <button ${option}>Missing</button><button ${option} [value]="item">Item</button></tui-data-list>`;
    const cases = [
        ['<input tuiComboBox/>', combo, 'TaigaComboBoxMissingOptionValue'],
        ...(v4
            ? [
                  [
                      '<input tuiSelect/>',
                      '<tui-data-list-wrapper *tuiTextfieldDropdown [items]="items"/>',
                      'TaigaSelectMissingNew',
                  ],
              ]
            : []),
    ];
    const source = (html) =>
        write(
            file,
            component('template:' + JSON.stringify(html))
                .replace('@C(', "import {NgIf} from '@angular/common';\n@C(")
                .replace('imports:[', 'imports:[NgIf,'),
        );

    for (const [control, list, expected] of cases) {
        const conditional = control.replace('/>', ' *ngIf="flag"/>');
        for (const children of [
            conditional + list,
            list + conditional,
            control + conditional + list,
            list + control + conditional,
            control + '<ng-container *ngIf="flag">' + list + '</ng-container>',
        ]) {
            source('<tui-textfield>' + children + '</tui-textfield>');
            const report = scan(dir);
            assert.equal(report.status, 'incomplete', children);
            assert.ok(report.skipped.some(({reason}) => reason === 'dynamic_dropdown_owner'));
            assert.deepEqual(report.findings, []);
        }
        source('<tui-textfield>' + control + list + '</tui-textfield>');
        const report = scan(dir);
        assert.equal(report.status, 'findings');
        assert.deepEqual(
            report.findings.map(({id}) => id),
            [expected],
        );
        if (expected === 'TaigaSelectMissingNew') assert.ok(report.findings[0].edit);
    }
});

test('dynamic option lists cannot return clean when option value evidence is incomplete', (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'combo.ts');
    const option = v4 ? 'tuiOption new' : 'tuiOption';
    const dropdown = v4 ? 'tuiTextfieldDropdown' : 'tuiDropdown';
    const missing = `<button ${option}>Missing</button>`;
    const bound = `<button ${option} [value]="item">Item</button>`;
    const source = (children) =>
        write(
            file,
            component(
                'template:' +
                    JSON.stringify(
                        `<tui-textfield><input tuiComboBox/><tui-data-list *${dropdown}>${children}</tui-data-list></tui-textfield>`,
                    ),
            )
                .replace('@C(', "import {NgIf} from '@angular/common';\n@C(")
                .replace('imports:[', 'imports:[NgIf,'),
        );

    for (const dynamic of [
        `@for (item of items; track item) {${bound}}`,
        `@if (flag) {${bound}}`,
        bound.replace('<button ', '<button *ngIf="flag" '),
    ]) {
        for (const children of [missing + dynamic, dynamic + missing, dynamic]) {
            source(children);
            const report = scan(dir);
            assert.equal(report.status, 'incomplete', children);
            assert.equal(report.analyzed, 1);
            assert.ok(report.skipped.some(({reason}) => reason === 'dynamic_option_list'));
            assert.deepEqual(report.findings, []);
        }
        // Keep findings supported by independent static siblings.
        source(missing + bound + dynamic);
        const mixed = scan(dir);
        assert.equal(mixed.status, 'incomplete');
        assert.deepEqual(
            mixed.findings.map(({id}) => id),
            ['TaigaComboBoxMissingOptionValue'],
        );
        assert.ok(mixed.findings.every(({edit}) => edit === undefined));
    }
    source(bound);
    assert.equal(scan(dir).status, 'clean');
    source(missing + bound);
    const staticReport = scan(dir);
    assert.equal(staticReport.status, 'findings');
    assert.deepEqual(
        staticReport.findings.map(({id}) => id),
        ['TaigaComboBoxMissingOptionValue'],
    );
});

test('static ng-container children share selection evidence without hiding dynamic wrappers', (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'combo.ts');
    const option = v4 ? 'tuiOption new' : 'tuiOption';
    const dropdown = v4 ? 'tuiTextfieldDropdown' : 'tuiDropdown';
    const missing = `<button ${option}>Missing</button>`;
    const bound = `<button ${option} [value]="item">Item</button>`;
    const source = (siblings) =>
        write(
            file,
            component(
                'template:' +
                    JSON.stringify(
                        `<tui-textfield><input tuiComboBox/><tui-data-list *${dropdown}>${siblings}</tui-data-list></tui-textfield>`,
                    ),
            )
                .replace('@C(', "import {NgIf} from '@angular/common';\n@C(")
                .replace('imports:[', 'imports:[NgIf,'),
        );
    for (const siblings of [
        missing + `<ng-container>${bound}</ng-container>`,
        bound + `<ng-container><ng-container>${missing}</ng-container></ng-container>`,
        `<ng-container>${missing}${bound}</ng-container>`,
    ]) {
        source(siblings);
        const report = scan(dir);
        assert.equal(report.status, 'findings', siblings);
        assert.deepEqual(
            report.findings.map(({id}) => id),
            ['TaigaComboBoxMissingOptionValue'],
        );
        assert.ok(report.findings.every(({edit}) => edit === undefined));
    }
    source(`<ng-container>${bound}</ng-container><div><span>Heading</span></div>`);
    assert.equal(scan(dir).status, 'clean');
    for (const nested of [
        `<ng-container>@if (flag) {${bound}}</ng-container>`,
        `<ng-container *ngIf="flag">${bound}</ng-container>`,
        `<ng-container #group>${bound}</ng-container>`,
        `<div>${bound}</div>`,
        `<div>@if (flag) {${bound}}</div>`,
    ]) {
        source(missing + nested);
        const report = scan(dir);
        assert.equal(report.status, 'incomplete', nested);
        assert.ok(report.skipped.some(({reason}) => reason === 'dynamic_option_list'));
        assert.deepEqual(report.findings, []);
        source(missing + bound + nested);
        assert.deepEqual(
            scan(dir).findings.map(({id}) => id),
            ['TaigaComboBoxMissingOptionValue'],
        );
    }
    // A child inside an ordinary option is not a nested list.
    source(missing + bound.replace('>Item<', '><span>Item</span><'));
    assert.equal(scan(dir).status, 'findings');
});

test('option diagnostics require real Angular value binding evidence', (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'combo.ts');
    const option = v4 ? 'tuiOption new' : 'tuiOption';
    const dropdown = v4 ? 'tuiTextfieldDropdown' : 'tuiDropdown';
    const template = (binding, siblings = '') =>
        write(
            file,
            component(
                'template:' +
                    JSON.stringify(
                        `<tui-textfield><input tuiComboBox/><tui-data-list *${dropdown}>
            <button ${option}>Missing</button><button ${option} ${binding}="item">Item</button>${siblings}</tui-data-list></tui-textfield>`,
                    ),
            ),
        );
    for (const prefix of ['attr.', 'class.', 'style.']) {
        template('[' + prefix + 'value]');
        const report = scan(dir);
        assert.equal(report.status, 'incomplete', prefix);
        assert.ok(report.skipped.some(({reason}) => reason === 'dynamic_option_value'));
        assert.deepEqual(report.findings, []);
    }
    template('[value]');
    const normal = scan(dir);
    assert.deepEqual(
        normal.findings.map(({id}) => id),
        ['TaigaComboBoxMissingOptionValue'],
    );
    template('[attr.value]', `<button ${option} [value]="item">Real</button>`);
    const mixed = scan(dir);
    assert.equal(mixed.status, 'incomplete');
    assert.deepEqual(
        mixed.findings.map(({id}) => id),
        ['TaigaComboBoxMissingOptionValue'],
    );
    assert.ok(mixed.findings.every((f) => !f.edit));
});

test('decorated value-bound option siblings still establish selection evidence', (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'combo.ts');
    const option = v4 ? 'tuiOption new' : 'tuiOption';
    const dropdown = v4 ? 'tuiTextfieldDropdown' : 'tuiDropdown';
    const source = (siblings) =>
        write(
            file,
            component(
                'template:' +
                    JSON.stringify(
                        `<tui-textfield><input tuiComboBox/><tui-data-list *${dropdown}>
            <button ${option}>Missing</button>${siblings}</tui-data-list></tui-textfield>`,
                    ),
            ),
        );
    for (const extra of ['[disabled]="false"', 'id="selected-item"', 'class="item"']) {
        source(`<button ${option} [value]="item" ${extra}>Item</button>`);
        const report = scan(dir);
        assert.equal(report.status, 'findings', extra);
        assert.deepEqual(
            report.findings.map(({id}) => id),
            ['TaigaComboBoxMissingOptionValue'],
        );
    }
    for (const prefix of ['attr.', 'class.', 'style.']) {
        source(`<button ${option} [${prefix}value]="item" [disabled]="false">Item</button>`);
        const report = scan(dir);
        assert.equal(report.status, 'incomplete', prefix);
        assert.ok(report.skipped.some(({reason}) => reason === 'dynamic_option_value'));
        assert.deepEqual(report.findings, []);
    }
    // A configured action is still outside the direct selectable sibling proof.
    source(`<button ${option} [value]="item" (click)="action()">Action</button>`);
    assert.deepEqual(scan(dir).findings, []);
});

test('value-bound anchor and label options establish direct selection evidence', (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'combo.ts');
    const option = v4 ? 'tuiOption new' : 'tuiOption';
    const dropdown = v4 ? 'tuiTextfieldDropdown' : 'tuiDropdown';
    const missing = `<button ${option}>Missing</button>`;
    const source = (siblings) =>
        write(
            file,
            component(
                'template:' +
                    JSON.stringify(
                        `<tui-textfield><input tuiComboBox/><tui-data-list *${dropdown}>${siblings}</tui-data-list></tui-textfield>`,
                    ),
            ),
        );
    for (const tag of ['a', 'label']) {
        const bound = `<${tag} ${option} [value]="item">Item</${tag}>`;
        source(bound);
        assert.equal(scan(dir).status, 'clean', tag);
        for (const siblings of [bound + missing, missing + bound]) {
            source(siblings);
            const report = scan(dir);
            assert.equal(report.status, 'findings', tag);
            assert.deepEqual(
                report.findings.map(({id}) => id),
                ['TaigaComboBoxMissingOptionValue'],
            );
        }
        source(missing + bound.replace('[value]', '[attr.value]'));
        const dom = scan(dir);
        assert.equal(dom.status, 'incomplete', tag);
        assert.ok(dom.skipped.some(({reason}) => reason === 'dynamic_option_value'));
        assert.deepEqual(dom.findings, []);
        source(missing + bound.replace('>Item', ' (click)="action()">Item'));
        assert.deepEqual(scan(dir).findings, []);
    }
});

test('static option values establish direct selection evidence', (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'combo.ts');
    const option = v4 ? 'tuiOption new' : 'tuiOption';
    const dropdown = v4 ? 'tuiTextfieldDropdown' : 'tuiDropdown';
    const missing = `<button ${option}>Missing</button>`;
    const source = (siblings) =>
        write(
            file,
            component(
                'template:' +
                    JSON.stringify(
                        `<tui-textfield><input tuiComboBox/><tui-data-list *${dropdown}>${siblings}</tui-data-list></tui-textfield>`,
                    ),
            ),
        );
    for (const tag of ['button', 'a', 'label']) {
        const bound = `<${tag} ${option} value="item">Item</${tag}>`;
        source(bound);
        assert.equal(scan(dir).status, 'clean', tag);
        source(missing + bound);
        assert.deepEqual(
            scan(dir).findings.map(({id}) => id),
            ['TaigaComboBoxMissingOptionValue'],
            tag,
        );
        source(missing + bound.replace('value="item"', '[attr.value]="item"'));
        assert.deepEqual(scan(dir).findings, []);
        source(missing + bound.replace('>Item', ' (click)="action()">Item'));
        assert.deepEqual(scan(dir).findings, []);
    }
});

test('direct value-bound options with rich content establish selection evidence', (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'combo.ts');
    const option = v4 ? 'tuiOption new' : 'tuiOption';
    const dropdown = v4 ? 'tuiTextfieldDropdown' : 'tuiDropdown';
    const missing = `<button ${option}>Missing</button>`;
    const source = (siblings) =>
        write(
            file,
            component(
                'template:' +
                    JSON.stringify(
                        `<tui-textfield><input tuiComboBox/><tui-data-list *${dropdown}>${siblings}</tui-data-list></tui-textfield>`,
                    ),
            ),
        );
    for (const tag of ['button', 'a', 'label']) {
        const bound = `<${tag} ${option} [value]="item"><span>Item</span></${tag}>`;
        source(bound);
        assert.equal(scan(dir).status, 'clean', tag);
        source(missing + bound);
        const report = scan(dir);
        assert.equal(report.status, 'findings', tag);
        assert.deepEqual(
            report.findings.map(({id}) => id),
            ['TaigaComboBoxMissingOptionValue'],
        );
        source(missing + bound.replace('[value]', '[attr.value]'));
        const dom = scan(dir);
        assert.equal(dom.status, 'incomplete', tag);
        assert.ok(dom.skipped.some(({reason}) => reason === 'dynamic_option_value'));
        assert.deepEqual(dom.findings, []);
        source(missing + bound.replace('><span>', ' (click)="action()"><span>'));
        assert.deepEqual(scan(dir).findings, []);
        source(`<button ${option}><span>Custom</span></button>` + bound);
        assert.deepEqual(scan(dir).findings, []);
    }
});

test('installed v4 Textfield selector exclusions follow Angular binding semantics', {skip: !v4}, (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'card.ts');
    const template = (marker) =>
        write(file, component('template:' + JSON.stringify('<section><input tuiTextfield ' + marker + '/></section>')));

    for (const marker of ['tuiInputCard', 'tuiInputExpire', 'tuiInputCVC', '[tuiInputCard]="card"']) {
        template(marker);
        const result = scan(dir);
        assert.equal(result.status, 'incomplete', marker);
        assert.deepEqual(result.findings, [], marker);
        assert.ok(
            result.skipped.some((s) => s.reason === 'unresolved_control'),
            marker,
        );
    }

    // A runtime attribute binding does not match the Angular directive selector.
    for (const marker of ['', '[attr.tuiInputCard]="card"']) {
        template(marker);
        const result = scan(dir);
        assert.equal(result.status, 'findings', marker);
        assert.deepEqual(
            result.findings.map((f) => f.id),
            ['TaigaInputTextfield'],
        );
        assert.deepEqual(result.skipped, []);
    }

    write(
        file,
        component(
            'template:' +
                JSON.stringify(
                    '<tui-textfield><input tuiTextfield tuiInputCard/></tui-textfield><section><input tuiTextfield/></section>',
                ),
        ),
    );
    const mixed = scan(dir);
    assert.equal(mixed.status, 'incomplete');
    assert.deepEqual(
        mixed.findings.map((f) => f.id),
        ['TaigaInputTextfield'],
    );
    assert.ok(mixed.skipped.some((s) => s.reason === 'unresolved_control'));
});

test('dynamic rows, cells and unresolved dialogs make the scan incomplete', (t) => {
    const dir = directory(t, root);
    const table = '<table tuiTable><tbody tuiTbody><tr [tuiTr]="row"><td [tuiTd]="col">Ada</td></tr></tbody></table>';
    write(join(dir, 'table.ts'), component('template:' + JSON.stringify(table)));
    write(join(dir, 'dialog.ts'), component("template:'<button tuiDialog>Open</button>'").replaceAll('TuiDialog,', ''));
    const result = scan(dir);
    assert.deepEqual(result.findings, []);
    assert.equal(result.status, 'incomplete');
    assert.deepEqual(result.skipped.map((s) => s.reason).sort(), ['dynamic_table', 'dynamic_table', 'unknown_dialog']);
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
test('unreadable directories preserve sibling findings and suppress edits until readable', (t) => {
    const dir = directory(t, root);
    const locked = join(dir, 'unreadable');
    const template = (html) => component('template:' + JSON.stringify(html));
    write(join(dir, 'visible.ts'), template(v4 ? legacy : '<tui-tree/>'));
    write(join(locked, 'hidden.ts'), template('<tui-textfield><input ' + field + '/></tui-textfield>'));
    const complete = scan(dir);
    assert.equal(complete.status, 'findings');
    assert.equal(complete.analyzed, 2);
    if (v4) assert.ok(complete.findings.some((f) => f.edit));

    chmodSync(locked, 0o000);
    try {
        try {
            readdirSync(locked);
            t.skip('Filesystem does not enforce directory read permissions for this user');
            return;
        } catch (error) {
            assert.ok(['EACCES', 'EPERM'].includes(error.code));
        }
        const worker = fileURLToPath(new URL('./worker.mjs', import.meta.url));
        const result = spawnSync(process.execPath, [worker, dir, '50'], {encoding: 'utf8', timeout: 15000});
        assert.ifError(result.error);
        assert.equal(result.status, 0, result.stderr);
        const report = JSON.parse(result.stdout);
        assert.deepEqual(report, scan(dir));
        assert.equal(report.status, 'incomplete');
        assert.equal(report.analyzed, 1);
        assert.deepEqual(report.skipped, [{file: 'unreadable', reason: 'unavailable_directory'}]);
        assert.deepEqual(
            report.findings,
            complete.findings.map(({edit, ...finding}) => finding),
        );
    } finally {
        chmodSync(locked, 0o700);
    }
    assert.deepEqual(scan(dir), complete);
});

test('type-only re-exports cannot supply runtime directives or authorize edits', (t) => {
    const dir = directory(t, tmpdir());
    const pack = join(dir, 'node_modules/@taiga-ui/core');
    write(
        join(pack, 'package.json'),
        JSON.stringify({
            name: '@taiga-ui/core',
            version: '4.69.0',
            exports: {'.': {types: './index.d.ts'}},
        }),
    );
    write(
        join(pack, 'field.d.ts'),
        'export declare class TuiInput { static ɵdir: x.ɵɵDirectiveDeclaration<TuiInput,"input[tuiInput]",never,{}, {}, never, never,true>; }',
    );
    write(
        join(dir, 'example.ts'),
        `import {Component} from '@angular/core';
        import {TuiInput} from '@taiga-ui/core';
        @Component({standalone: true, imports: [TuiInput], template: '<section><input tuiInput/></section>'})
        class Page {}`,
    );
    const index = join(pack, 'index.d.ts');
    write(index, "export {TuiInput} from './field';");
    assert.deepEqual(
        scan(dir).findings.map((f) => f.id),
        ['TaigaInputTextfield'],
    );
    write(index, "export * from './field';");
    assert.deepEqual(
        scan(dir).findings.map((f) => f.id),
        ['TaigaInputTextfield'],
    );
    for (const spec of ['type {TuiInput}', '{type TuiInput}', 'type *']) {
        write(index, 'export ' + spec + " from './field';");
        const result = scan(dir);
        assert.equal(result.status, 'incomplete');
        assert.deepEqual(result.findings, []);
        assert.ok(result.skipped.some((s) => s.reason === 'missing_exports'));
    }
});

test('missing export and version replacement invalidate evidence on the next scan', (t) => {
    const dir = directory(t, tmpdir());
    const file = join(dir, 'node_modules/@taiga-ui/core');
    const manifest = (v) =>
        write(
            join(file, 'package.json'),
            JSON.stringify({name: '@taiga-ui/core', version: v, exports: {'.': {types: './index.d.ts'}}}),
        );
    const lookup = () => resolver(dir, dir, new Map()).contracts('@taiga-ui/core', 'Field');
    manifest('4.69.0');
    const alias = file + '-previous';
    write(
        join(alias, 'package.json'),
        JSON.stringify({name: '@taiga-ui/core', version: '5.36.0', typings: './index.d.ts'}),
    );
    write(
        join(alias, 'index.d.ts'),
        'export declare class Field { static ɵdir: x.ɵɵDirectiveDeclaration<Field,"[alias]",never,{}, {}, never, never,true>; }',
    );
    write(join(file, 'index.d.ts'), 'export declare class Different {}');
    assert.deepEqual(lookup(), []);
    write(
        join(file, 'index.d.ts'),
        'export declare class Field { static ɵdir: x.ɵɵDirectiveDeclaration<Field,"input[abc]",never,{"privateName":{"alias":"publicName";"required":true}}, {}, never, never,true>; }',
    );
    assert.equal(lookup()[0].inputs[0].alias, 'publicName');
    manifest('5.36.0');
    assert.equal(lookup()[0].version, '5.36.0');
    rmSync(file, {recursive: true});
    assert.deepEqual(lookup(), []);
});
test('Playwright cancellation interrupts a pending selection without reading the model', async (t) => {
    const dir = directory(t, tmpdir());
    const peer = 'node_modules/@playwright/test';
    cpSync(join(fixture, peer), join(dir, peer), {recursive: true});
    const pack = join(dir, 'node_modules/@taiga-ui-labs/playwright');
    write(
        join(pack, 'package.json'),
        JSON.stringify({
            name: '@taiga-ui-labs/playwright',
            version: '1.2.0',
            exports: {'.': {types: './index.d.ts', default: './index.mjs'}},
        }),
    );
    write(
        join(pack, 'index.d.ts'),
        'export declare function tuiSelect(): void; export declare function tuiComboBox(): void;',
    );
    write(
        join(pack, 'index.mjs'),
        'function tuiSelect(host) { return host; } function tuiComboBox() {} export {tuiSelect, tuiComboBox};',
    );
    const controller = new AbortController();
    const started = Promise.withResolvers();
    const pending = Promise.withResolvers();
    let closes = 0;
    let reads = 0;
    const host = {
        page: () => ({close: async () => ++closes}),
        selectOption: () => {
            started.resolve();
            return pending.promise;
        },
    };
    const result = checkSelection(dir, {host, label: 'Ada', selected: () => ++reads, signal: controller.signal});
    await Promise.race([started.promise, result]);
    controller.abort();
    await assert.rejects(Promise.race([result, new Promise((resolve) => setImmediate(resolve))]), {
        name: 'AbortError',
    });
    pending.resolve();
    await new Promise((resolve) => setImmediate(resolve));
    assert.equal(closes, 1);
    assert.equal(reads, 0);
});

test('Playwright page invalidation interrupts a pending selection without reading the model', async (t) => {
    const dir = directory(t, tmpdir());
    const peer = 'node_modules/@playwright/test';
    cpSync(join(fixture, peer), join(dir, peer), {recursive: true});
    const pack = join(dir, 'node_modules/@taiga-ui-labs/playwright');
    write(
        join(pack, 'package.json'),
        JSON.stringify({
            name: '@taiga-ui-labs/playwright',
            version: '1.2.0',
            exports: {'.': {types: './index.d.ts', default: './index.mjs'}},
        }),
    );
    write(
        join(pack, 'index.d.ts'),
        'export declare function tuiSelect(): void; export declare function tuiComboBox(): void;',
    );
    write(
        join(pack, 'index.mjs'),
        'function tuiSelect(host) { return host; } function tuiComboBox() {} export {tuiSelect, tuiComboBox};',
    );
    for (const event of ['framenavigated', 'close', 'crash']) {
        const started = Promise.withResolvers();
        const pending = Promise.withResolvers();
        const frame = {};
        const page = Object.assign(new EventEmitter(), {mainFrame: () => frame, isClosed: () => false});
        let reads = 0;
        const result = checkSelection(dir, {
            host: {
                page: () => page,
                selectOption: () => {
                    started.resolve();
                    return pending.promise;
                },
            },
            label: 'Ada',
            selected: () => ++reads,
        });
        await Promise.race([started.promise, result]);
        page.emit(event, frame);
        const observed = await Promise.race([result, new Promise((resolve) => setImmediate(resolve))]);
        pending.resolve();
        await result;
        assert.deepEqual(observed, {status: 'skipped', reason: 'page_changed'});
        assert.equal(reads, 0);
        assert.equal(page.eventNames().length, 0);
    }
});

test('Playwright evidence never reuses a replaced helper or validates a removed installation', async (t) => {
    const install = () => {
        const dir = directory(t, tmpdir());
        const peer = 'node_modules/@playwright/test';
        cpSync(join(fixture, peer), join(dir, peer), {recursive: true});
        const pack = join(dir, 'node_modules/@taiga-ui-labs/playwright');
        write(
            join(pack, 'package.json'),
            JSON.stringify({
                name: '@taiga-ui-labs/playwright',
                version: '1.2.0',
                exports: {'.': {types: './index.d.ts', default: './index.mjs'}},
            }),
        );
        write(
            join(pack, 'index.d.ts'),
            'export declare function tuiSelect(): void; export declare function tuiComboBox(): void;',
        );
        write(
            join(pack, 'index.mjs'),
            'export function tuiSelect(host) { return host; } export function tuiComboBox() {}',
        );
        return {dir, pack};
    };
    const {dir, pack} = install();
    let actions = 0;
    let reads = 0;
    const selection = {
        host: {selectOption: async () => ++actions},
        label: 'Ada',
        selected: () => {
            reads++;
            return true;
        },
    };
    for (let i = 0; i < 2; i++) {
        assert.equal((await checkSelection(dir, selection)).status, 'passed');
    }
    assert.equal(actions, 2);
    assert.equal(reads, 2);

    // Replacing a public entry at the same path/version does not invalidate Node's import cache.
    write(
        join(pack, 'index.mjs'),
        'export function tuiSelect() { throw Error("replacement"); } export function tuiComboBox() {}',
    );
    assert.equal(capabilities(dir).playwright, '1.2.0');
    assert.deepEqual(await checkSelection(dir, selection), {status: 'skipped', reason: 'helper_changed'});
    assert.equal(actions, 2);
    assert.equal(reads, 2);

    const peerChanged = install();
    assert.equal((await checkSelection(peerChanged.dir, selection)).status, 'passed');
    const peerManifest = join(peerChanged.dir, 'node_modules/@playwright/test/package.json');
    const peer = JSON.parse(readFileSync(peerManifest));
    write(peerManifest, JSON.stringify({...peer, version: '1.99.0'}));
    assert.equal(capabilities(peerChanged.dir).playwright, '1.2.0');
    assert.deepEqual(await checkSelection(peerChanged.dir, selection), {status: 'skipped', reason: 'helper_changed'});
    assert.equal(actions, 3);
    assert.equal(reads, 3);

    const other = install();
    const started = Promise.withResolvers();
    const pending = Promise.withResolvers();
    const result = checkSelection(other.dir, {
        ...selection,
        host: {
            selectOption: () => {
                started.resolve();
                return pending.promise;
            },
        },
    });
    await Promise.race([started.promise, result]);
    rmSync(other.pack, {recursive: true});
    pending.resolve();
    assert.deepEqual(await result, {status: 'skipped', reason: 'helper_changed'});
    assert.equal(reads, 3);

    for (const remove of [false, true]) {
        const installation = install();
        const entered = Promise.withResolvers();
        const action = Promise.withResolvers();
        const result = checkSelection(installation.dir, {
            ...selection,
            host: {
                selectOption: () => {
                    entered.resolve();
                    return action.promise;
                },
            },
        });
        await Promise.race([entered.promise, result]);
        if (remove) rmSync(installation.pack, {recursive: true});
        action.reject(Error('Selection failed'));
        assert.deepEqual(
            await result,
            remove ? {status: 'skipped', reason: 'helper_changed'} : {scenario: 'select', status: 'failed'},
        );
        assert.equal(reads, 3);
    }
});

test('Playwright rejects replaced public peer and declaration entries despite cached ESM', async (t) => {
    const install = () => {
        const dir = directory(t, tmpdir());
        write(join(dir, 'angular.json'), '{}');
        const peer = join(dir, 'node_modules/@playwright/test');
        cpSync(join(fixture, 'node_modules/@playwright/test'), peer, {recursive: true});
        const peerEntry = join(peer, JSON.parse(readFileSync(join(peer, 'package.json'))).exports['.'].import);
        write(peerEntry, 'export function expect() { return true; }');
        const consumer = (name) => {
            const app = join(dir, name);
            const pack = join(app, 'node_modules/@taiga-ui-labs/playwright');
            write(
                join(pack, 'package.json'),
                JSON.stringify({
                    name: '@taiga-ui-labs/playwright',
                    version: '1.2.0',
                    exports: {'.': {types: './index.d.ts', default: './index.mjs'}},
                }),
            );
            write(
                join(pack, 'index.d.ts'),
                'export declare function tuiSelect(): void; export declare function tuiComboBox(): void;',
            );
            write(
                join(pack, 'index.mjs'),
                "import {expect} from '@playwright/test'; export function tuiSelect(host) { if (!expect()) throw Error('replaced peer'); return host; } export function tuiComboBox() {}",
            );
            return {app, types: join(pack, 'index.d.ts')};
        };
        return {peerEntry, consumer};
    };
    for (const kind of ['same-helper', 'other-helper', 'pending-declarations', 'pending-peer']) {
        await t.test(kind, async () => {
            const {peerEntry, consumer} = install();
            const first = consumer('first');
            let actions = 0;
            let reads = 0;
            const selection = {
                host: {selectOption: async () => ++actions},
                label: 'Ada',
                selected: () => {
                    reads++;
                    return true;
                },
            };
            assert.equal((await checkSelection(first.app, selection)).status, 'passed');
            assert.equal((await checkSelection(first.app, selection)).status, 'passed');
            if (kind.startsWith('pending')) {
                const started = Promise.withResolvers();
                const pending = Promise.withResolvers();
                const operation = checkSelection(first.app, {
                    ...selection,
                    host: {
                        selectOption: () => {
                            started.resolve();
                            return pending.promise;
                        },
                    },
                });
                await Promise.race([started.promise, operation]);
                if (kind === 'pending-declarations') {
                    write(
                        first.types,
                        'export declare function tuiSelect(): null; export declare function tuiComboBox(): null;',
                    );
                } else {
                    write(peerEntry, 'export function expect() { return false; }');
                }
                pending.resolve();
                assert.deepEqual(await operation, {status: 'skipped', reason: 'helper_changed'});
            } else {
                write(peerEntry, 'export function expect() { return false; }');
                const app = kind === 'same-helper' ? first.app : consumer('second').app;
                assert.equal(capabilities(app).playwright, '1.2.0');
                assert.deepEqual(await checkSelection(app, selection), {status: 'skipped', reason: 'helper_changed'});
                assert.equal(actions, 2);
            }
            assert.equal(reads, 2);
        });
    }
});

test('Playwright rejects a replaced peer selected by the earlier default condition', async (t) => {
    const app = directory(t, tmpdir());
    const peer = join(app, 'node_modules/@playwright/test');
    cpSync(join(fixture, 'node_modules/@playwright/test'), peer, {recursive: true});
    const manifestFile = join(peer, 'package.json');
    const manifest = JSON.parse(readFileSync(manifestFile));
    const {types, import: imported, require: required} = manifest.exports['.'];
    const selectedEntry = './selected.mjs';
    write(join(peer, selectedEntry), 'export function expect() { return true; }');
    write(
        manifestFile,
        JSON.stringify({
            ...manifest,
            exports: {...manifest.exports, '.': {types, default: selectedEntry, import: imported, require: required}},
        }),
    );
    const name = '@playwright/test';
    const resolved = spawnSync(
        process.execPath,
        ['--input-type=module', '-e', 'console.log(import.meta.resolve(' + JSON.stringify(name) + '))'],
        {cwd: app, encoding: 'utf8'},
    );
    assert.equal(resolved.status, 0, resolved.stderr);
    assert.equal(resolved.stdout.trim(), pathToFileURL(join(peer, selectedEntry)).href);

    const pack = join(app, 'node_modules/@taiga-ui-labs/playwright');
    write(
        join(pack, 'package.json'),
        JSON.stringify({
            name: '@taiga-ui-labs/playwright',
            version: '1.2.0',
            exports: {'.': {types: './index.d.ts', default: './index.mjs'}},
        }),
    );
    write(
        join(pack, 'index.d.ts'),
        'export declare function tuiSelect(): void; export declare function tuiComboBox(): void;',
    );
    write(
        join(pack, 'index.mjs'),
        "import {expect} from '@playwright/test'; export function tuiSelect(host) { if (!expect()) throw Error('replaced peer'); return host; } export function tuiComboBox() {}",
    );
    let actions = 0;
    let reads = 0;
    const selection = {
        host: {selectOption: async () => ++actions},
        label: 'Ada',
        selected: () => {
            reads++;
            return true;
        },
    };
    assert.equal(capabilities(app).playwright, '1.2.0');
    assert.equal((await checkSelection(app, selection)).status, 'passed');
    assert.equal((await checkSelection(app, selection)).status, 'passed');

    // Node still uses the cached selected entry, not the later import path.
    write(join(peer, selectedEntry), 'export function expect() { return false; }');
    assert.deepEqual(await checkSelection(app, selection), {status: 'skipped', reason: 'helper_changed'});
    assert.equal(actions, 2);
    assert.equal(reads, 2);

    // An unfamiliar earlier condition cannot prove the actual runtime entry.
    write(
        manifestFile,
        JSON.stringify({
            ...manifest,
            exports: {...manifest.exports, '.': {types, node: selectedEntry, import: imported}},
        }),
    );
    assert.equal(capabilities(app).playwright, null);
    assert.deepEqual(await checkSelection(app, selection), {status: 'skipped'});
    assert.equal(actions, 2);
    assert.equal(reads, 2);
});

test('optional helpers follow each consumer, pnpm links, removal and disconnect', async (t) => {
    const dir = directory(t, tmpdir());
    const apps = ['neither', 'playwright', 'webmcp', 'both'].map((n) => join(dir, 'apps', n));
    write(join(dir, 'nx.json'), '{}');
    const [none, pw, web, both] = apps;
    cpSync(join(fixture, 'node_modules/@playwright/test'), join(dir, 'node_modules/@playwright/test'), {
        recursive: true,
    });
    for (const app of apps) write(join(app, 'package.json'), '{"dependencies":{"@taiga-ui-labs/playwright":"*"}}');
    const location = (app, name) => join(app, 'node_modules/@taiga-ui-labs', name);
    for (const name of ['webmcp', 'playwright']) {
        const store = join(dir, 'node_modules/.pnpm', name);
        cpSync(location(fixture, name), store, {recursive: true});
        for (const app of [both, name === 'webmcp' ? web : pw]) {
            const dest = location(app, name);
            mkdirSync(dirname(dest), {recursive: true});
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
    assert.equal((await checkSelection(none, {host: {}, selected: () => true})).status, 'skipped');
    const {tuiWebMcpReadTool} = await import(
        pathToFileURL(join(location(fixture, 'webmcp'), 'fesm2022/taiga-ui-labs-webmcp.mjs'))
    );
    let calls = 0;
    const tool = tuiWebMcpReadTool({
        name: 'status',
        description: 'status',
        read: () => {
            calls++;
            return {selected: true, secret: 'never return'};
        },
    });
    const bridge = {project: none, connected: true, tool};
    assert.equal((await readControl(none, bridge)).status, 'skipped');
    assert.equal((await readControl(web, bridge)).status, 'skipped');
    assert.equal(calls, 0);
    bridge.project = web;
    assert.deepEqual(await readControl(web, bridge), {status: 'passed', data: {selected: true}});
    const pending = readControl(web, bridge);
    bridge.connected = false;
    assert.equal((await pending).status, 'skipped');
    assert.equal((await readControl(web, bridge)).status, 'skipped');
    assert.equal((await readControl(web, null)).status, 'skipped');
    for (const app of apps) {
        const result = await verifyApplication(app, {
            report: scan(app),
            compiler: 'failed',
        });
        assert.equal(result.templates.status, 'incomplete');
        assert.equal(result.compiler, 'failed');
        assert.equal(result.playwright.status, 'skipped');
        assert.equal(result.webmcp.status, 'skipped');
    }
    await assert.rejects(checkSelection(pw, {host: {}, selected: () => true, signal: AbortSignal.abort()}), {
        name: 'AbortError',
    });
    rmSync(location(web, 'webmcp'));
    assert.equal(capabilities(web).webmcp, null);
    write(join(location(both, 'webmcp'), 'package.json'), '{"name":"@taiga-ui-labs/webmcp","version":"9.0.0"}');
    assert.equal(capabilities(both).webmcp, null);
    assert.equal(calls, 2);
});

test('external package manifest cannot authorize an installed WebMCP read', async (t) => {
    const app = directory(t, tmpdir());
    const outside = directory(t, tmpdir());
    const name = '@taiga-ui-labs/webmcp';
    const source = join(fixture, 'node_modules', name);
    const target = join(app, 'node_modules', name);
    cpSync(source, target, {recursive: true});
    const manifest = join(target, 'package.json');
    const metadata = readFileSync(manifest, 'utf8');
    const external = join(outside, 'package.json');
    const version = JSON.parse(metadata).version;
    const {tuiWebMcpReadTool} = await import(pathToFileURL(join(source, JSON.parse(metadata).exports['.'].default)));
    let calls = 0;
    const tool = tuiWebMcpReadTool({
        name: 'status',
        description: 'Read selection',
        read: () => {
            calls++;
            return {selected: true};
        },
    });
    const bridge = {project: app, connected: true, tool};
    assert.equal(scan(app).integrations.webmcp, version);
    assert.deepEqual(await readControl(app, bridge), {status: 'passed', data: {selected: true}});
    write(external, metadata);
    rmSync(manifest);
    symlinkSync(external, manifest);
    const linked = {version: scan(app).integrations.webmcp, outcome: await readControl(app, bridge), calls};
    assert.deepEqual(linked, {version: null, outcome: {status: 'skipped'}, calls: 1});
    rmSync(manifest);
    write(manifest, metadata);
    assert.equal(scan(app).integrations.webmcp, version);
    assert.deepEqual(await readControl(app, bridge), {status: 'passed', data: {selected: true}});
    assert.equal(calls, 2);
});

test('non-object workspace manifests cannot authorize an installed WebMCP read', async (t) => {
    const app = directory(t, tmpdir());
    const name = '@taiga-ui-labs/webmcp';
    const source = join(fixture, 'node_modules', name);
    cpSync(source, join(app, 'node_modules', name), {recursive: true});
    const pkg = JSON.parse(readFileSync(join(source, 'package.json'), 'utf8'));
    const {tuiWebMcpReadTool} = await import(pathToFileURL(join(source, pkg.exports['.'].default)));
    let calls = 0;
    const tool = tuiWebMcpReadTool({
        name: 'status',
        description: 'Read selection',
        read: () => {
            calls++;
            return {selected: true};
        },
    });
    const bridge = {project: app, connected: true, tool};
    const manifest = join(app, 'package.json');
    write(manifest, '{}');
    assert.equal(capabilities(app).webmcp, pkg.version);
    assert.deepEqual(await readControl(app, bridge), {status: 'passed', data: {selected: true}});
    const outcomes = [];
    for (const shape of ['true', '42', '"package"', '[]']) {
        write(manifest, shape);
        outcomes.push([capabilities(app).webmcp, (await readControl(app, bridge)).status]);
    }
    assert.deepEqual(
        outcomes,
        Array.from({length: 4}, () => [null, 'skipped']),
    );
    assert.equal(calls, 1);
    write(manifest, '{}');
    assert.deepEqual(await readControl(app, bridge), {status: 'passed', data: {selected: true}});
    assert.equal(calls, 2);
});

test('installed WebMCP requires a string version before authorizing a read', async (t) => {
    const app = directory(t, tmpdir());
    const name = '@taiga-ui-labs/webmcp';
    const source = join(fixture, 'node_modules', name);
    const target = join(app, 'node_modules', name);
    cpSync(source, target, {recursive: true});
    const manifest = join(target, 'package.json');
    const pkg = JSON.parse(readFileSync(manifest, 'utf8'));
    const {tuiWebMcpReadTool} = await import(pathToFileURL(join(source, pkg.exports['.'].default)));
    let calls = 0;
    const tool = tuiWebMcpReadTool({
        name: 'status',
        description: 'Read selection',
        read: () => {
            calls++;
            return {selected: true};
        },
    });
    const bridge = {project: app, connected: true, tool};
    assert.equal(capabilities(app).webmcp, pkg.version);
    assert.deepEqual(await readControl(app, bridge), {status: 'passed', data: {selected: true}});
    const outcomes = [];
    for (const version of [[pkg.version], [[pkg.version]], {version: pkg.version}, null]) {
        write(manifest, JSON.stringify({...pkg, version}));
        outcomes.push([capabilities(app).webmcp, (await readControl(app, bridge)).status]);
    }
    assert.deepEqual(
        outcomes,
        Array.from({length: 4}, () => [null, 'skipped']),
    );
    assert.equal(calls, 1);
    write(manifest, JSON.stringify(pkg));
    assert.deepEqual(await readControl(app, bridge), {status: 'passed', data: {selected: true}});
    assert.equal(calls, 2);
});

test('invalid declaration export targets cannot produce a clean Angular scan', (t) => {
    const dir = directory(t, root);
    const pack = join(dir, 'node_modules/@taiga-ui/core');
    cpSync(join(root, 'node_modules/@taiga-ui/core'), pack, {recursive: true});
    const manifest = join(pack, 'package.json');
    const pkg = JSON.parse(readFileSync(manifest, 'utf8'));
    const spec = pkg.exports['.'];
    write(
        join(dir, 'button.ts'),
        `import {Component} from '@angular/core';
import {TuiButton} from '@taiga-ui/core';
@Component({standalone: true, imports:[TuiButton], template:'<button tuiButton>Save</button>'})
class Page {}`,
    );
    assert.equal(scan(dir).status, 'clean');
    const encoded = './%2e/' + spec.types.slice(2);
    write(join(pack, encoded), readFileSync(join(pack, spec.types)));
    const outcomes = [];
    for (const types of [spec.types.slice(2), '././' + spec.types.slice(2), encoded]) {
        write(manifest, JSON.stringify({...pkg, exports: {...pkg.exports, '.': {...spec, types}}}));
        const report = scan(dir);
        outcomes.push([report.status, report.analyzed]);
    }
    assert.deepEqual(outcomes, [
        ['incomplete', 0],
        ['incomplete', 0],
        ['incomplete', 0],
    ]);
    write(manifest, JSON.stringify(pkg));
    assert.equal(scan(dir).status, 'clean');
});

test('invalid public export targets cannot authorize WebMCP reads', async (t) => {
    const app = directory(t, tmpdir());
    const name = '@taiga-ui-labs/webmcp';
    const source = join(fixture, 'node_modules', name);
    const target = join(app, 'node_modules', name);
    cpSync(source, target, {recursive: true});
    const manifest = join(target, 'package.json');
    const pkg = JSON.parse(readFileSync(manifest, 'utf8'));
    const spec = pkg.exports['.'];
    const {tuiWebMcpReadTool} = await import(pathToFileURL(join(source, spec.default)));
    let calls = 0;
    const tool = tuiWebMcpReadTool({
        name: 'status',
        description: 'Read selection',
        read: () => {
            calls++;
            return {selected: true};
        },
    });
    const bridge = {project: app, connected: true, tool};
    const resolvePublic = (kind) =>
        spawnSync(
            process.execPath,
            [
                ...(kind === 'types' ? ['--conditions=types'] : []),
                '--input-type=module',
                '-e',
                'console.log(import.meta.resolve(' + JSON.stringify(name) + '))',
            ],
            {cwd: app, encoding: 'utf8'},
        );
    assert.equal(entry({path: target, pkg: {typings: spec.types.slice(2)}}, 'types'), join(target, spec.types));
    assert.equal(resolvePublic('default').status, 0);
    assert.equal(resolvePublic('types').status, 0);
    assert.deepEqual(await readControl(app, bridge), {status: 'passed', data: {selected: true}});
    const outcomes = [];
    for (const kind of ['default', 'types']) {
        for (const value of [
            spec[kind].slice(2),
            join(target, spec[kind]),
            '././' + spec[kind].slice(2),
            './unused/../' + spec[kind].slice(2),
        ]) {
            write(manifest, JSON.stringify({...pkg, exports: {...pkg.exports, '.': {...spec, [kind]: value}}}));
            assert.match(resolvePublic(kind).stderr, /ERR_INVALID_PACKAGE_TARGET/, value);
            outcomes.push([capabilities(app).webmcp, (await readControl(app, bridge)).status]);
        }
    }
    assert.deepEqual(
        outcomes,
        Array.from({length: 8}, () => [null, 'skipped']),
    );
    assert.equal(calls, 1);
    write(manifest, JSON.stringify(pkg));
    assert.deepEqual(await readControl(app, bridge), {status: 'passed', data: {selected: true}});
    assert.equal(calls, 2);
});

test('URL export targets must not authorize reads from a different literal file', async (t) => {
    const app = directory(t, tmpdir());
    const name = '@taiga-ui-labs/webmcp';
    const source = join(fixture, 'node_modules', name);
    const target = join(app, 'node_modules', name);
    cpSync(source, target, {recursive: true});
    const manifest = join(target, 'package.json');
    const pkg = JSON.parse(readFileSync(manifest, 'utf8'));
    const spec = pkg.exports['.'];
    const {tuiWebMcpReadTool} = await import(pathToFileURL(join(source, spec.default)));
    let calls = 0;
    const tool = tuiWebMcpReadTool({
        name: 'status',
        description: 'Read selection',
        read: () => {
            calls++;
            return {selected: true};
        },
    });
    const bridge = {project: app, connected: true, tool};
    assert.deepEqual(await readControl(app, bridge), {status: 'passed', data: {selected: true}});
    const outcomes = [];
    for (const kind of ['default', 'types']) {
        // The literal file exists, but Node treats the export target as a URL.
        const value = './%2e/' + spec[kind].slice(2);
        write(join(target, value), readFileSync(join(target, spec[kind])));
        write(manifest, JSON.stringify({...pkg, exports: {...pkg.exports, '.': {...spec, [kind]: value}}}));
        const resolved = spawnSync(
            process.execPath,
            [
                ...(kind === 'types' ? ['--conditions=types'] : []),
                '--input-type=module',
                '-e',
                'console.log(import.meta.resolve(' + JSON.stringify(name) + '))',
            ],
            {cwd: app, encoding: 'utf8'},
        );
        assert.match(resolved.stderr, /ERR_INVALID_PACKAGE_TARGET/);
        outcomes.push([capabilities(app).webmcp, (await readControl(app, bridge)).status]);
    }
    assert.deepEqual(outcomes, [
        [null, 'skipped'],
        [null, 'skipped'],
    ]);
    assert.equal(calls, 1);
    write(manifest, JSON.stringify(pkg));
    assert.deepEqual(await readControl(app, bridge), {status: 'passed', data: {selected: true}});
    assert.equal(calls, 2);
});

test('a trailing slash on a public file target cannot authorize WebMCP reads', async (t) => {
    const app = directory(t, tmpdir());
    const name = '@taiga-ui-labs/webmcp';
    const source = join(fixture, 'node_modules', name);
    const target = join(app, 'node_modules', name);
    cpSync(source, target, {recursive: true});
    const manifest = join(target, 'package.json');
    const pkg = JSON.parse(readFileSync(manifest, 'utf8'));
    const spec = pkg.exports['.'];
    const {tuiWebMcpReadTool} = await import(pathToFileURL(join(source, spec.default)));
    let calls = 0;
    const tool = tuiWebMcpReadTool({
        name: 'status',
        description: 'Read selection',
        read: () => {
            calls++;
            return {selected: true};
        },
    });
    const bridge = {project: app, connected: true, tool};
    const passed = {status: 'passed', data: {selected: true}};
    assert.deepEqual(await readControl(app, bridge), passed);
    write(manifest, JSON.stringify({...pkg, exports: {...pkg.exports, '.': {...spec, default: spec.default + '/'}}}));
    const node = spawnSync(
        process.execPath,
        ['--input-type=module', '-e', 'await import(' + JSON.stringify(name) + ')'],
        {cwd: app, encoding: 'utf8'},
    );
    assert.match(node.stderr, /ERR_UNSUPPORTED_DIR_IMPORT/);
    assert.deepEqual([capabilities(app).webmcp, await readControl(app, bridge), calls], [null, {status: 'skipped'}, 1]);
    write(manifest, JSON.stringify({...pkg, exports: {...pkg.exports, '.': {...spec, types: spec.types + '/'}}}));
    assert.deepEqual([capabilities(app).webmcp, await readControl(app, bridge), calls], [null, {status: 'skipped'}, 1]);
    write(manifest, JSON.stringify(pkg));
    assert.deepEqual(await readControl(app, bridge), passed);
    assert.equal(calls, 2);
});

test('browser helper discovery respects ordered runtime export conditions', async (t) => {
    const app = directory(t, tmpdir());
    const name = '@taiga-ui-labs/webmcp';
    const source = join(fixture, 'node_modules', name);
    const target = join(app, 'node_modules', name);
    cpSync(source, target, {recursive: true});
    const manifestFile = join(target, 'package.json');
    const manifest = JSON.parse(readFileSync(manifestFile, 'utf8'));
    const {types, default: runtime} = manifest.exports['.'];
    const alternate = './different.mjs';
    write(join(target, alternate), 'export const unrelated = true;');
    const {tuiWebMcpReadTool} = await import(pathToFileURL(join(source, runtime)));
    let calls = 0;
    const tool = tuiWebMcpReadTool({
        name: 'status',
        description: 'Read selection',
        read: () => {
            calls++;
            return {selected: true};
        },
    });
    const bridge = {project: app, connected: true, tool};
    const passed = {status: 'passed', data: {selected: true}};
    const resolvePublic = () => {
        const result = spawnSync(
            process.execPath,
            ['--input-type=module', '-e', 'console.log(import.meta.resolve(' + JSON.stringify(name) + '))'],
            {cwd: app, encoding: 'utf8'},
        );
        assert.equal(result.status, 0, result.stderr);
        return result.stdout.trim();
    };
    const outcomes = [];
    for (const [conditions, expectedPath] of [
        [{types, import: alternate, default: runtime}, alternate],
        [{types, node: alternate, default: runtime}, alternate],
        [{types, default: runtime, import: alternate}, runtime],
        [{types, import: runtime, default: alternate}, runtime],
    ]) {
        write(manifestFile, JSON.stringify({...manifest, exports: {...manifest.exports, '.': conditions}}));
        assert.equal(resolvePublic(), pathToFileURL(join(target, expectedPath)).href);
        outcomes.push([capabilities(app).webmcp, await readControl(app, bridge)]);
    }
    assert.deepEqual(outcomes, [
        [null, {status: 'skipped'}],
        [null, {status: 'skipped'}],
        [manifest.version, passed],
        [manifest.version, passed],
    ]);
    assert.equal(calls, 2);
    write(manifestFile, JSON.stringify(manifest));
    assert.deepEqual(await readControl(app, bridge), passed);
    assert.equal(calls, 3);
});

test('Playwright capability follows the selected ESM export', (t) => {
    const app = directory(t, tmpdir());
    const name = '@taiga-ui-labs/playwright';
    const target = join(app, 'node_modules', name);
    cpSync(join(fixture, 'node_modules', name), target, {recursive: true});
    cpSync(join(fixture, 'node_modules/@playwright/test'), join(app, 'node_modules/@playwright/test'), {
        recursive: true,
    });
    const manifestFile = join(target, 'package.json');
    const manifest = JSON.parse(readFileSync(manifestFile, 'utf8'));
    const {types, default: runtime} = manifest.exports['.'];
    const alternate = './different.mjs';
    write(join(target, alternate), 'export const unrelated = true;');
    assert.equal(capabilities(app).playwright, manifest.version);
    const outcomes = [];
    for (const conditions of [
        {types, import: alternate, default: runtime},
        {types, default: runtime, import: alternate},
        {types, require: alternate, import: runtime, default: alternate},
    ]) {
        write(manifestFile, JSON.stringify({...manifest, exports: {...manifest.exports, '.': conditions}}));
        outcomes.push(capabilities(app).playwright);
    }
    assert.deepEqual(outcomes, [null, manifest.version, manifest.version]);
});

test('published WebMCP versions retain discovery and authorized read compatibility', async (t) => {
    for (const [name, version] of [
        ['webmcp-legacy', '0.1.1'],
        ['webmcp-v05', '0.5.0'],
        ['webmcp-v06', '0.6.0'],
        ['@taiga-ui-labs/webmcp', '0.7.0'],
        ['webmcp-v08', '0.8.0'],
        ['webmcp-v09', '0.9.0'],
    ]) {
        const app = directory(t, tmpdir());
        const source = join(fixture, 'node_modules', name);
        const target = join(app, 'node_modules/@taiga-ui-labs/webmcp');
        cpSync(source, target, {recursive: true});
        const report = scan(app);
        assert.equal(report.integrations.webmcp, version);
        assert.ok(report.webmcpExports.includes('tuiWebMcpReadTool'));
        const manifest = JSON.parse(readFileSync(join(source, 'package.json'), 'utf8'));
        const {tuiWebMcpReadTool} = await import(pathToFileURL(join(source, manifest.exports['.'].default)));
        const tool = tuiWebMcpReadTool({
            name: 'status',
            description: 'Read selection',
            read: () => ({selected: true, internal: 'not returned'}),
        });
        assert.deepEqual(await readControl(app, {project: app, connected: true, tool}), {
            status: 'passed',
            data: {selected: true},
        });
        assert.deepEqual(await readControl(app, {project: app, connected: false, tool}), {status: 'skipped'});
        write(join(target, 'package.json'), JSON.stringify({...manifest, version: '0.10.0'}));
        assert.equal(capabilities(app).webmcp, null);
        assert.deepEqual(await readControl(app, {project: app, connected: true, tool}), {status: 'skipped'});
    }
});

test('template inspection lists only WebMCP helpers exported by both public entries', (t) => {
    const app = directory(t, tmpdir());
    const pack = 'node_modules/@taiga-ui-labs/webmcp';
    const target = join(app, pack);
    assert.equal(scan(app).webmcpExports, undefined);
    cpSync(join(fixture, pack), target, {recursive: true});
    assert.deepEqual(scan(app).webmcpExports, [
        'tuiWebMcpFilterTool',
        'tuiWebMcpMultiSelectionTool',
        'tuiWebMcpPaginationTool',
        'tuiWebMcpReadTool',
        'tuiWebMcpSelectionTool',
        'tuiWebMcpSortTool',
        'tuiWebMcpTextResult',
    ]);
    const entry = JSON.parse(readFileSync(join(target, 'package.json'), 'utf8')).exports['.'];
    write(
        join(target, entry.types),
        `
        export declare function tuiWebMcpReadTool(): void;
        export declare function tuiWebMcpSortTool(): void;
        export declare function tuiWebMcpInternal(): void;
    `,
    );
    write(
        join(target, entry.default),
        `
        throw Error('discovery must never load this module');
        function snapshot() {}
        export {snapshot as tuiWebMcpReadTool};
        export function tuiWebMcpFilterTool() {}
        export function tuiWebMcpInternal() {}
    `,
    );
    assert.deepEqual(scan(app).webmcpExports, ['tuiWebMcpReadTool']);
    rmSync(target, {recursive: true});
    assert.equal(scan(app).webmcpExports, undefined);
});

for (const [name, version] of [
    ['webmcp', '0.7.0'],
    ['playwright', '1.2.0'],
]) {
    for (const misplaced of [true, false]) {
        test(`${name}: ${misplaced ? 'misconfigured default' : 'declaration-only runtime'} cannot establish helper capabilities`, async (t) => {
            const app = directory(t, tmpdir());
            const worker = fileURLToPath(new URL('./worker.mjs', import.meta.url));
            const report = () => {
                const result = spawnSync(process.execPath, [worker, app, '50'], {encoding: 'utf8', timeout: 15000});
                assert.ifError(result.error);
                assert.equal(result.status, 0, result.stderr);
                return JSON.parse(result.stdout);
            };
            const peer = 'node_modules/@playwright/test';
            cpSync(join(fixture, peer), join(app, peer), {recursive: true});
            const pack = 'node_modules/@taiga-ui-labs/' + name;
            const target = join(app, pack);
            cpSync(join(fixture, pack), target, {recursive: true});
            const manifestFile = join(target, 'package.json');
            const manifestText = readFileSync(manifestFile, 'utf8');
            const manifest = JSON.parse(manifestText);
            const entry = manifest.exports['.'];
            const runtime = join(target, entry.default);
            const original = readFileSync(runtime, 'utf8');
            assert.equal(report().integrations[name], version);

            if (misplaced) {
                write(
                    manifestFile,
                    JSON.stringify({
                        ...manifest,
                        exports: {...manifest.exports, '.': {...entry, default: entry.types}},
                    }),
                );
            } else {
                const declarations =
                    name === 'webmcp'
                        ? 'declare function read(): void; export {read as tuiWebMcpReadTool};'
                        : 'export declare function tuiSelect(): void; export declare function tuiComboBox(): void;';
                write(runtime, declarations);
                const syntax = spawnSync(process.execPath, ['--check', runtime], {encoding: 'utf8'});
                assert.notEqual(syntax.status, 0);
            }
            const invalid = report();
            assert.equal(invalid.integrations[name], null);
            if (name === 'webmcp') {
                assert.equal(invalid.webmcpExports, undefined);
                let calls = 0;
                const result = await readControl(app, {
                    project: app,
                    connected: true,
                    tool: {annotations: {readOnlyHint: true}, execute: () => ++calls},
                });
                assert.deepEqual(result, {status: 'skipped'});
                assert.equal(calls, 0);
            }
            write(manifestFile, manifestText);
            write(runtime, original);
            assert.equal(report().integrations[name], version);
        });
    }
}

test('discovery ignores commented, renamed and type-only helper exports without running the module', (t) => {
    const dir = directory(t, tmpdir());
    const app = join(dir, 'consumer');
    write(join(app, 'nx.json'), '{}');
    const install = (root) => {
        const path = join(root, 'node_modules/@taiga-ui-labs/webmcp');
        write(
            join(path, 'package.json'),
            JSON.stringify({
                name: '@taiga-ui-labs/webmcp',
                version: '0.1.1',
                exports: {'.': {types: './index.d.ts', default: './index.mjs'}},
            }),
        );
        write(join(path, 'index.d.ts'), 'export declare function tuiWebMcpReadTool(): void;');
        write(join(path, 'index.mjs'), 'throw Error(); function tuiWebMcpReadTool() {} export {tuiWebMcpReadTool};');
        return path;
    };
    install(dir);
    assert.equal(capabilities(app).webmcp, null);
    const pack = install(app);
    assert.equal(capabilities(app).webmcp, '0.1.1');
    const runtime = join(pack, 'index.mjs');
    write(runtime, '// export { tuiWebMcpReadTool }');
    assert.equal(capabilities(app).webmcp, null);
    write(runtime, 'function tuiWebMcpReadTool() {} export {tuiWebMcpReadTool as other};');
    assert.equal(capabilities(app).webmcp, null);
    write(runtime, 'function read() {} export {read as tuiWebMcpReadTool};');
    assert.equal(capabilities(app).webmcp, '0.1.1');
    write(join(pack, 'index.d.ts'), 'type Read = string; export {type Read as tuiWebMcpReadTool};');
    assert.equal(capabilities(app).webmcp, null);
});

test('valid controls, dynamic ownership and option templates follow installed directives', (t) => {
    const dir = directory(t, root);
    const option = v4 ? 'tuiOption new' : 'tuiOption';
    const dropdown = v4 ? 'tuiTextfieldDropdown' : 'tuiDropdown';
    const valid = `<tui-textfield><input ${field}/></tui-textfield>
       <tui-textfield multi><select tuiMultiSelect></select></tui-textfield>
       <tui-textfield><input tuiComboBox/><tui-data-list *${dropdown}>
       <button ${option}>Missing</button><button ${option} [value]="item">Item</button></tui-data-list></tui-textfield>
       <table tuiTable><tbody tuiTbody><tr tuiTr><td tuiTd>Cell</td></tr></tbody></table>
       <tui-tree-item><tui-tree [value]="node"/></tui-tree-item>`;
    write(join(dir, 'controls.ts'), component('template:' + JSON.stringify(valid)));
    const dynamic = `<section><input [${field}]="field"/><select [tuiMultiSelect]="list"></select></section>
        <app-slot><input tuiComboBox/></app-slot><ng-template [tuiDialog]="open">Dialog</ng-template>`;
    write(join(dir, 'dynamic.ts'), component('template:' + JSON.stringify(dynamic)));
    const result = scan(dir);
    assert.deepEqual(
        result.findings.map((f) => f.id),
        ['TaigaComboBoxMissingOptionValue'],
    );
    assert.ok(result.partial);
    assert.ok(result.skipped.some((s) => s.reason === 'projection'));
});

test('Taiga controls nested beneath an unknown projection retain incomplete coverage', (t) => {
    const dir = directory(t, root);
    const page = join(dir, 'projected.ts');
    const template = (html) => write(page, component('template:' + JSON.stringify(html)));
    template('<app-slot><div><section>Plain content</section></div></app-slot>');
    assert.equal(scan(dir).status, 'clean');

    for (const html of [
        '<app-slot><div><tui-tree/></div></app-slot>',
        '<app-slot><div>@if (visible) {<section><input tuiComboBox/></section>}</div></app-slot>',
    ]) {
        template(html);
        const result = scan(dir);
        assert.equal(result.analyzed, 1);
        assert.equal(result.status, 'incomplete');
        assert.ok(result.skipped.some((s) => s.reason === 'projection'));
        assert.deepEqual(result.findings, []);
    }

    // Unknown projection must not suppress valid evidence outside it, but
    // incomplete coverage must suppress every proposed edit.
    const direct = v4 ? legacy : '<tui-tree/>';
    template(direct);
    const complete = scan(dir);
    assert.equal(complete.status, 'findings');
    if (v4) assert.ok(complete.findings.some((f) => f.edit));

    template('<app-slot><div><tui-tree/></div></app-slot>' + direct);
    const mixed = scan(dir);
    assert.equal(mixed.status, 'incomplete');
    assert.deepEqual(
        mixed.findings.map((f) => f.id),
        [v4 ? 'TaigaSelectMissingNew' : 'TaigaTreeRequiredInput'],
    );
    assert.ok(mixed.findings.every((f) => f.edit === undefined));
});

test('native WebMCP only invokes an authorized read on the original page', async () => {
    const url = 'https://taiga-ui.test/';
    const name = 'readSelection';
    const read = {
        name,
        annotations: {readOnly: true},
        inputSchema: {type: 'object', properties: {}, additionalProperties: false},
    };
    const frame = {};
    let calls = 0;
    const page = Object.assign(new EventEmitter(), {
        url: () => url,
        isClosed: () => false,
        mainFrame: () => frame,
        webmcp: {
            tools: async () => [read],
            callTool: async () => {
                calls++;
                throw Error('unexpected write');
            },
        },
    });
    const project = realpathSync(fixture);
    const bridge = {project, connected: true, page, url, name};
    assert.deepEqual(await readControl(project, {...bridge, url: url + 'other'}), {status: 'skipped'});
    for (const tools of [
        [],
        [read, read],
        [{...read, name: 'other'}],
        [{...read, annotations: {readOnly: false}}],
        [{...read, inputSchema: {...read.inputSchema, properties: {id: {type: 'string'}}}}],
    ]) {
        page.webmcp.tools = async () => tools;
        assert.deepEqual(await readControl(project, bridge), {status: 'failed'});
    }
    const discovery = Promise.withResolvers();
    page.webmcp.tools = () => discovery.promise;
    const controller = new AbortController();
    const pending = readControl(project, bridge, controller.signal);
    controller.abort();
    await assert.rejects(pending, {name: 'AbortError'});
    discovery.resolve([read]);
    await discovery.promise;
    page.webmcp.tools = async () => [read];
    const reload = readControl(project, bridge);
    page.emit('framenavigated', frame);
    assert.deepEqual(await reload, {status: 'skipped'});
    assert.equal(calls, 0);
    assert.equal(page.listenerCount('framenavigated'), 0);
});

test('native WebMCP discards rejected calls from a replaced page', async () => {
    const project = realpathSync(fixture);
    const url = 'https://taiga-ui.test/';
    const name = 'readSelection';
    const frame = {};
    const descriptor = {
        name,
        annotations: {readOnly: true},
        inputSchema: {type: 'object', properties: {}, additionalProperties: false},
    };
    let started = Promise.withResolvers();
    let response = Promise.withResolvers();
    const page = Object.assign(new EventEmitter(), {
        url: () => url,
        isClosed: () => false,
        mainFrame: () => frame,
        webmcp: {
            tools: async () => [descriptor],
            callTool: () => {
                started.resolve();
                return response.promise;
            },
        },
    });
    const bridge = {project, connected: true, page, url, name};
    const pending = readControl(project, bridge);
    await started.promise;
    page.emit('framenavigated', frame);
    response.reject(Error('Execution context destroyed'));
    assert.deepEqual(await pending, {status: 'skipped'});
    assert.equal(page.listenerCount('framenavigated'), 0);

    started = Promise.withResolvers();
    response = Promise.withResolvers();
    const current = readControl(project, bridge);
    await started.promise;
    response.reject(Error('Current tool failed'));
    assert.deepEqual(await current, {status: 'failed'});
    assert.equal(page.listenerCount('framenavigated'), 0);
});

test('WebMCP discards evidence after a consumer switch or compatible package replacement', async (t) => {
    const dir = directory(t, tmpdir());
    const pack = 'node_modules/@taiga-ui-labs/webmcp';
    const target = join(dir, pack);
    cpSync(join(fixture, pack), target, {recursive: true});
    const manifest = join(target, 'package.json');
    const pkg = JSON.parse(readFileSync(manifest, 'utf8'));
    let finish;
    const tool = {
        annotations: {readOnlyHint: true},
        execute: () =>
            new Promise((resolve) => {
                finish = () => resolve({content: [{type: 'text', text: '{"selected":true}'}]});
            }),
    };
    const bridge = {project: dir, connected: true, tool};
    const switched = readControl(dir, bridge);
    bridge.project = fixture;
    finish();
    assert.deepEqual(await switched, {status: 'skipped'});
    bridge.project = dir;
    const upgraded = readControl(dir, bridge);
    write(manifest, JSON.stringify({...pkg, version: '0.1.99'}));
    finish();
    assert.deepEqual(await upgraded, {status: 'skipped'});
    const controller = new AbortController();
    const cancelled = readControl(dir, bridge, controller.signal);
    controller.abort();
    await assert.rejects(cancelled, {name: 'AbortError'});
    finish();
});

for (const kind of ['default', 'types']) {
    test(`WebMCP discards pending read after same-version ${kind} entry replacement`, async (t) => {
        const dir = directory(t, tmpdir());
        const pack = 'node_modules/@taiga-ui-labs/webmcp';
        const target = join(dir, pack);
        cpSync(join(fixture, pack), target, {recursive: true});
        const pkg = JSON.parse(readFileSync(join(target, 'package.json'), 'utf8'));
        const pending = Promise.withResolvers();
        const result = {content: [{type: 'text', text: '{"selected":true}'}]};
        const tool = {annotations: {readOnlyHint: true}, execute: () => pending.promise};
        const bridge = {project: dir, connected: true, tool};
        const read = readControl(dir, bridge);
        const file = join(target, pkg.exports['.'][kind]);
        const original = readFileSync(file, 'utf8');
        write(
            file,
            kind === 'default'
                ? 'export function tuiWebMcpReadTool() { return null; }'
                : 'export declare function tuiWebMcpReadTool(): null;',
        );
        assert.equal(capabilities(dir).webmcp, pkg.version);
        pending.resolve(result);
        assert.deepEqual(await read, {status: 'skipped'});
        write(file, original);
        assert.deepEqual(await readControl(dir, bridge), {status: 'passed', data: {selected: true}});
    });
}

test('native WebMCP never dispatches after a same-version entry replacement during discovery', async (t) => {
    const project = directory(t, tmpdir());
    const pack = 'node_modules/@taiga-ui-labs/webmcp';
    const target = join(project, pack);
    cpSync(join(fixture, pack), target, {recursive: true});
    const pkg = JSON.parse(readFileSync(join(target, 'package.json'), 'utf8'));
    const entry = join(target, pkg.exports['.'].default);
    const original = readFileSync(entry, 'utf8');
    const discovery = Promise.withResolvers();
    const url = 'https://taiga-ui.test/';
    const name = 'readSelection';
    const frame = {};
    let calls = 0;
    const page = Object.assign(new EventEmitter(), {
        url: () => url,
        isClosed: () => false,
        mainFrame: () => frame,
        webmcp: {
            tools: () => discovery.promise,
            callTool: async () => {
                calls++;
                return {content: [{type: 'text', text: '{"selected":true}'}]};
            },
        },
    });
    const bridge = {project, connected: true, page, url, name};
    const pending = readControl(project, bridge);
    write(entry, 'export function tuiWebMcpReadTool() { return null; }');
    assert.equal(capabilities(project).webmcp, pkg.version);
    discovery.resolve([
        {
            name,
            annotations: {readOnly: true},
            inputSchema: {type: 'object', properties: {}, additionalProperties: false},
        },
    ]);
    assert.deepEqual(await pending, {status: 'skipped'});
    assert.equal(calls, 0);
    assert.equal(page.listenerCount('framenavigated'), 0);
    write(entry, original);
    assert.deepEqual(await readControl(project, bridge), {status: 'passed', data: {selected: true}});
    assert.equal(calls, 1);
});

test('workspace boundaries and sibling packages never authorize fixes', (t) => {
    const dir = directory(t, root);
    for (const [app, version] of [
        ['four', '4.69.0'],
        ['five', '5.36.0'],
    ]) {
        write(join(dir, app, 'project.json'), '{}');
        write(
            join(dir, app, 'node_modules/@taiga-ui/core/package.json'),
            JSON.stringify({name: '@taiga-ui/core', version}),
        );
        write(join(dir, app, 'page.ts'), component("templateUrl:'../shared/view.html'"));
    }
    write(join(dir, 'shared/project.json'), '{}');
    write(join(dir, 'shared/view.html'), legacy);
    const result = scan(dir);
    assert.equal(result.skipped.filter((s) => s.reason === 'ambiguous_owner').length, 2);
    assert.deepEqual(result.findings, []);
});

test('multi edits target the bare chip owner and preserve the diagnostic range', async (t) => {
    const dir = directory(t, root);
    const chip = '<input tuiInputChip [formControl]="people"/>';
    const html = '<tui-textfield>' + chip + '</tui-textfield>';
    const source = (meta) => component(meta).replaceAll('TuiComboBox,', 'TuiInputChip,TuiComboBox,');
    const page = join(dir, 'page.ts');
    const external = join(dir, 'chips.html');
    write(page, source('template:' + JSON.stringify('😀\n' + html + html)));
    write(join(dir, 'other.ts'), source("templateUrl:'./chips.html'"));
    write(external, html);
    const report = scan(dir);
    assert.deepEqual(report.skipped, []);
    assert.equal(report.findings.length, 3);
    const before = await verifyApplication(dir, {report});
    assert.equal(before.templates.status, 'failed');
    assert.equal(readFileSync(external, 'utf8'), html);
    for (const f of report.findings.reverse()) {
        const file = join(dir, f.file);
        const text = readFileSync(file, 'utf8');
        assert.equal(text.slice(f.start, f.end), 'tuiInputChip');
        assert.equal(f.id, 'TaigaMultiSelectMulti');
        const {offset, insert} = f.edit;
        assert.equal(insert, ' multi');
        assert.equal(text.slice(offset - 14, offset + 1), '<tui-textfield>');
        write(file, text.slice(0, offset) + insert + text.slice(offset));
    }
    const corrected = scan(dir);
    assert.equal(corrected.status, 'clean');
    const after = await verifyApplication(dir, {report: corrected});
    assert.equal(after.templates.status, 'passed');
    assert.equal(after.compiler, 'skipped');
    for (const invalid of [{analyzed: 0}, {analyzed: -1}, {skipped: [{}]}, {status: undefined}]) {
        await assert.rejects(verifyApplication(dir, {report: {...corrected, ...invalid}}), /template report/);
    }
    write(
        external,
        [
            html.replace('<tui-textfield>', '<tui-textfield #host>'),
            html.replace(chip, chip + chip),
            html.replace(chip, '<select tuiMultiSelect></select>'),
            html.replace('tuiInputChip', 'tuiInputChip custom'),
            html.replace(chip, '@if (show) {' + chip + '}'),
        ].join(''),
    );
    const unsafe = scan(dir);
    assert.ok(unsafe.findings.length >= 5);
    assert.ok(unsafe.findings.every((f) => !f.edit));
});

test('chip ownership crosses only bare ng-container elements', (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'page.ts');
    const chip = '<input tuiInputChip [formControl]="people"/>';
    const page = (html) =>
        write(
            file,
            component('template:' + JSON.stringify(html)).replaceAll('TuiComboBox,', 'TuiInputChip,TuiComboBox,'),
        );
    for (const wrapper of [
        chip,
        '<ng-container>' + chip + '</ng-container>',
        '<ng-container><ng-container>' + chip + '</ng-container></ng-container>',
    ]) {
        page('<tui-textfield>' + wrapper + '</tui-textfield>');
        const invalid = scan(dir);
        assert.equal(invalid.status, 'findings');
        assert.equal(invalid.findings[0].id, 'TaigaMultiSelectMulti');
        assert.equal(Boolean(invalid.findings[0].edit), wrapper === chip);
        page('<tui-textfield multi>' + wrapper + '</tui-textfield>');
        assert.equal(scan(dir).status, 'clean');
    }
    for (const wrapper of [
        '<ng-container>' + chip + '</ng-container>',
        '<ng-container><ng-container>' + chip + '</ng-container></ng-container>',
    ]) {
        page('<div>' + wrapper + '</div>');
        const invalid = scan(dir);
        assert.equal(invalid.status, 'findings');
        assert.equal(invalid.findings[0].id, 'TaigaMultiSelectTextfield');
        assert.equal(invalid.findings[0].edit, undefined);
    }
    for (const wrapper of [
        '<ng-container #host>' + chip + '</ng-container>',
        '<ng-container *ngIf="visible">' + chip + '</ng-container>',
    ]) {
        page('<tui-textfield>' + wrapper + '</tui-textfield>');
        const dynamic = scan(dir);
        assert.equal(dynamic.status, 'incomplete');
        assert.ok(dynamic.skipped.some(({reason}) => ['unknown_owner', 'projection'].includes(reason)));
        assert.deepEqual(dynamic.findings, []);
    }
});

test('DOM attribute, class and style bindings do not satisfy required Angular inputs or multi markers', (t) => {
    const dir = directory(t, root);
    const page = join(dir, 'page.ts');
    const template = (html) =>
        write(
            page,
            component('template:' + JSON.stringify(html)).replaceAll('TuiComboBox,', 'TuiInputChip,TuiComboBox,'),
        );
    for (const binding of ['[attr.value]="node"', '[class.value]="active"', '[style.value]="node"']) {
        template(`<tui-tree ${binding}/>`);
        const report = scan(dir);
        assert.equal(report.status, 'findings', binding);
        assert.deepEqual(
            report.findings.map(({id}) => id),
            ['TaigaTreeRequiredInput'],
        );
    }
    for (const binding of ['value="root"', '[value]="node"', '[(value)]="node"']) {
        template(`<tui-tree ${binding}/>`);
        assert.equal(scan(dir).status, 'clean', binding);
    }
    const chip = '<input tuiInputChip [formControl]="people"/>';
    for (const binding of ['[attr.multi]="true"', '[class.multi]="true"', '[style.multi]="true"']) {
        template(`<tui-textfield ${binding}>${chip}</tui-textfield>`);
        const report = scan(dir);
        assert.deepEqual(
            report.findings.map(({id}) => id),
            ['TaigaMultiSelectMulti'],
            binding,
        );
        assert.ok(report.findings.every((f) => !f.edit));
    }
    for (const binding of ['multi', '[multi]="true"']) {
        template(`<tui-textfield ${binding}>${chip}</tui-textfield>`);
        assert.equal(scan(dir).status, 'clean', binding);
    }
});

test('table context uses Angular selector markers instead of DOM attribute bindings', (t) => {
    const dir = directory(t, root);
    const page = join(dir, 'page.ts');
    const template = (html) => write(page, component('template:' + JSON.stringify(html)));
    const valid = `<table tuiTable><tbody tuiTbody><tr tuiTr><td tuiTd *tuiCell="'name'">Cell</td></tr></tbody></table>`;
    template(valid);
    assert.equal(scan(dir).status, 'clean');
    template(valid.replace('tuiTable', '[attr.tuiTable]="true"'));
    const table = scan(dir);
    assert.equal(table.status, 'incomplete');
    assert.ok(table.skipped.some(({reason}) => reason === 'unknown_table'));
    for (const marker of ['tuiTbody', 'tuiTr']) {
        template(valid.replace(marker, `[attr.${marker}]="true"`));
        const report = scan(dir);
        assert.ok(
            report.findings.some(({id}) => id === 'TaigaTableContext'),
            marker,
        );
        assert.ok(report.findings.every((f) => !f.edit));
    }
});

test('table rows verify body context through bare ng-container', (t) => {
    const dir = directory(t, root);
    const page = join(dir, 'page.ts');
    const template = (html) => {
        write(page, component('template:' + JSON.stringify(html)));
        return scan(dir);
    };
    const table = (body, row = '<tr tuiTr><td tuiTd>Cell</td></tr>') =>
        `<table tuiTable><tbody${body ? ' ' + body : ''}><ng-container>${row}</ng-container></tbody></table>`;
    assert.equal(template(table('tuiTbody')).status, 'clean');
    const cell = template(
        table('tuiTbody', `<tr><ng-container><td tuiTd *tuiCell="'name'">Cell</td></ng-container></tr>`),
    );
    assert.ok(cell.findings.some(({id}) => id === 'TaigaTableContext'));
    for (const body of ['', '[attr.tuiTbody]="true"']) {
        const report = template(table(body));
        assert.ok(
            report.findings.some(({id}) => id === 'TaigaTableContext'),
            body,
        );
        assert.ok(report.findings.every((finding) => !finding.edit));
    }
});

test('static table cells do not require a dynamic tuiTr row', (t) => {
    const dir = directory(t, root);
    for (const row of [
        '<tr><td tuiTd>Cell</td><th tuiTd>Sticky</th></tr>',
        '<tr><ng-container><td tuiTd>Cell</td></ng-container></tr>',
        '@for (item of items; track item) {<tr><td tuiTd>{{item}}</td></tr>}',
    ]) {
        write(
            join(dir, 'page.ts'),
            component('template:' + JSON.stringify(`<table tuiTable><tbody tuiTbody>${row}</tbody></table>`)),
        );
        assert.equal(scan(dir).status, 'clean', row);
    }
    write(
        join(dir, 'page.ts'),
        component(
            'template:' +
                JSON.stringify(
                    '<table tuiTable><tbody tuiTbody><tr [attr.tuiTr]="true"><td tuiTd>Cell</td></tr></tbody></table>',
                ),
        ),
    );
    const decorated = scan(dir);
    assert.deepEqual(decorated.findings, []);
    assert.equal(decorated.status, 'incomplete');
});

test('template table cells require a verified tuiTr row', (t) => {
    const dir = directory(t, root);
    const page = join(dir, 'page.ts');
    for (const cell of [
        `<td tuiTd *tuiCell="'name'">Cell</td>`,
        '<ng-template tuiCell="name"><td tuiTd>Cell</td></ng-template>',
        `<ng-template [tuiCell]="'name'"><td tuiTd>Cell</td></ng-template>`,
    ]) {
        const template = (marker = '') => {
            const source = component(
                'template:' +
                    JSON.stringify(`<table tuiTable><tbody tuiTbody><tr${marker}>${cell}</tr></tbody></table>`),
            );
            write(page, source);
            return {source, report: scan(dir)};
        };
        assert.equal(template(' tuiTr').report.status, 'clean', cell);
        for (const marker of ['', ' [attr.tuiTr]="true"']) {
            const {source, report} = template(marker);
            assert.equal(report.status, marker ? 'incomplete' : 'findings', cell);
            assert.equal(report.findings.length, 1, cell);
            const [finding] = report.findings;
            assert.equal(finding.id, 'TaigaTableContext');
            assert.equal(finding.contract.symbol, 'TuiTableCell');
            assert.ok(source.slice(finding.start, finding.end).includes('tuiCell'));
            assert.equal(finding.edit, undefined);
        }
    }
    const manual =
        '<table tuiTable><tbody tuiTbody><tr><ng-template tuiCell="name" #cell><td tuiTd>Cell</td></ng-template><ng-container [ngTemplateOutlet]="cell"/></tr></tbody></table>';
    write(
        page,
        `import {NgTemplateOutlet} from '@angular/common';\n${component('template:' + JSON.stringify(manual)).replace('imports:[', 'imports:[NgTemplateOutlet,')}`,
    );
    const referenced = scan(dir);
    assert.deepEqual(referenced.findings, []);
    assert.equal(referenced.status, 'incomplete');
});

test('body rows require a body context even in the table, head or foot', (t) => {
    const dir = directory(t, root);
    const page = join(dir, 'page.ts');
    const row = '<tr tuiTr><td tuiTd>Cell</td></tr>';
    const template = (content) => {
        const source = component('template:' + JSON.stringify(`<table tuiTable>${content}</table>`));
        write(page, source);
        return {source, report: scan(dir)};
    };
    assert.equal(template(`<tbody tuiTbody>${row}</tbody>`).report.status, 'clean');
    assert.equal(template('<thead><tr tuiThGroup><th tuiTh>Header</th></tr></thead>').report.status, 'clean');
    for (const content of [
        row,
        `<thead>${row}</thead>`,
        `<tfoot>${row}</tfoot>`,
        `<thead><ng-container>${row}</ng-container></thead>`,
    ]) {
        const {source, report} = template(content);
        assert.equal(report.status, 'findings', content);
        assert.equal(report.findings.length, 1, content);
        const [finding] = report.findings;
        assert.equal(finding.id, 'TaigaTableContext');
        assert.equal(source.slice(finding.start, finding.end), 'tuiTr');
        assert.equal(finding.edit, undefined);
    }
});

test('expanded table body is valid only with the installed body host directive', {skip: v4}, (t) => {
    const dir = directory(t, root);
    const page = join(dir, 'page.ts');
    const template = (html) => {
        write(page, component('template:' + JSON.stringify(html)));
        return scan(dir);
    };
    const expanded = '<table tuiTable><tbody tuiTableExpand><tr tuiTr><td tuiTd>Cell</td></tr></tbody></table>';
    const rejected = expanded.replace('tuiTableExpand', '[attr.tuiTableExpand]="true"');
    assert.equal(template(expanded).status, 'clean');
    assert.ok(template(rejected).findings.some(({id}) => id === 'TaigaTableContext'));
});

test('namespace decorators keep exact offsets alongside named imports', (t) => {
    const dir = directory(t, root);
    const named = component('template:\'<tui-tree [value]="node"/>\'');
    const namespace = component('template:' + JSON.stringify('😀\n<tui-tree/>'))
        .replace('{Component as C}', '* as ng')
        .replace('@C(', '@ng.Component(');
    write(join(dir, 'named.ts'), named);
    write(join(dir, 'namespace.ts'), namespace);
    write(join(dir, 'unrelated.ts'), namespace.replace('@angular/core', 'other'));
    const result = scan(dir);
    assert.deepEqual(result.skipped, []);
    assert.equal(result.analyzed, 2);
    assert.equal(result.findings.length, 1);
    const [finding] = result.findings;
    assert.equal(finding.file, 'namespace.ts');
    assert.equal(namespace.slice(finding.start, finding.end), '<tui-tree/>');
});

test('unconfirmed named import points to the original symbol even with an external template', (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'page.ts');
    const source = component("templateUrl:'./page.html'").replace('TuiTree,', 'TuiTreeItemComponent as TuiTree,');
    write(join(dir, 'page.html'), '<div></div>');
    write(file, source);
    const report = scan(dir);
    assert.equal(report.status, 'incomplete');
    const gap = report.skipped.find((item) => item.reason === 'missing_exports');
    assert.equal(gap.file, 'page.ts');
    assert.equal(gap.specifier, '@taiga-ui/kit');
    assert.equal(gap.verification, 'unconfirmed');
    assert.equal(source.slice(gap.start, gap.end), 'TuiTreeItemComponent');
    write(file, source.replace('TuiTreeItemComponent as TuiTree', 'TuiTree as Tree').replace('TuiTree,', 'Tree,'));
    const valid = scan(dir);
    assert.equal(valid.status, 'clean');
    assert.equal(valid.coverage.scope, 'standalone_template_composition');
    assert.ok(valid.coverage.excluded.includes('strict_compilation'));
});

test('mixed scopes report unknown values outside the known directive families', (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'consumer.ts');
    const source = component("template:'<div></div>'")
        .replace('import {TuiTextfield', 'import {TuiImaginary as Fake, NotAnExport, type Unused, TuiTextfield')
        .replace('imports:[', 'imports:[Fake, NotAnExport, ');
    write(file, source);
    const report = scan(dir);
    assert.equal(report.status, 'incomplete');
    const missing = report.skipped.filter(({reason}) => reason === 'missing_exports');
    assert.deepEqual(
        missing.map(({start, end}) => source.slice(start, end)),
        ['TuiImaginary', 'NotAnExport'],
    );
    assert.equal(scan(dir, 1).skipped.length, 1);
    write(file, source.replace('imports:[Fake, NotAnExport, ', 'imports:['));
    assert.equal(scan(dir).status, 'clean');
});

test('standalone namespace members require installed public exports', (t) => {
    for (const app of [fixture, join(fixture, '../taiga-ui-v5')]) {
        const dir = directory(t, app);
        const page = join(dir, 'button.ts');
        const source = (expr, clause = '* as core') => `import {Component} from '@angular/core';
import ${clause} from '@taiga-ui/core';
@Component({standalone: true, imports: [${expr}], template: '<button tuiButton>Save</button>'})
class Page {}`;
        write(page, source('core.TuiButton'));
        const result = scan(dir);
        assert.deepEqual(result.skipped, []);
        assert.equal(result.analyzed, 1);

        const missing = source('core.TuiButton, core.TuiMissingButton');
        write(page, missing);
        const [gap] = scan(dir).skipped;
        assert.equal(gap.reason, 'missing_exports');
        assert.equal(gap.verification, 'unconfirmed');
        assert.equal(missing.slice(gap.start, gap.end), 'TuiMissingButton');

        for (const invalid of [
            source('core.TuiButton', 'type * as core'),
            source('core.TuiButton', '{TuiButton as core}'),
            source('core.TuiButton, core'),
            source('core[key]'),
            source('core?.TuiButton'),
            source('local.TuiButton'),
        ]) {
            write(page, invalid);
            assert.equal(scan(dir).skipped[0].reason, 'dynamic_scope');
        }
    }
});

test('static non-Taiga namespace members retain the installed Taiga template scope', (t) => {
    const dir = directory(t, root);
    const page = join(dir, 'consumer.ts');
    const template = '<div [ngClass]="classes"><tui-tree/></div>';
    const source = (clause, dependency, html = template) => `import {Component} from '@angular/core';
import ${clause} from '@angular/common';
import {TuiTree} from '@taiga-ui/kit';
@Component({standalone: true, imports:[${dependency}, TuiTree],template:${JSON.stringify(html)}})
class Page { classes = {active: true}; node = 'root'; }`;

    // A namespace member and the corresponding direct named import identify the same
    // external dependency. Neither contributes a Taiga contract.
    for (const [clause, dependency] of [
        ['{NgClass}', 'NgClass'],
        ['* as common', 'common.NgClass'],
    ]) {
        const broken = source(clause, dependency);
        write(page, broken);
        const report = scan(dir);
        assert.equal(report.status, 'findings');
        assert.equal(report.analyzed, 1);
        assert.deepEqual(report.skipped, []);
        const [finding] = report.findings;
        assert.equal(report.findings.length, 1);
        assert.equal(finding.id, 'TaigaTreeRequiredInput');
        assert.equal(finding.contract.version, version);
        assert.equal(broken.slice(finding.start, finding.end), '<tui-tree/>');

        write(page, source(clause, dependency, template.replace('<tui-tree/>', '<tui-tree [value]="node"/>')));
        assert.equal(scan(dir).status, 'clean');
    }

    // Dynamic expressions, type-only namespaces and non-namespace values do not prove scope.
    for (const [clause, dependency] of [
        ['* as common', 'common[key]'],
        ['* as common', 'common?.NgClass'],
        ['* as common', 'common'],
        ['type * as common', 'common.NgClass'],
        ['{NgClass as common}', 'common.NgClass'],
    ]) {
        write(page, source(clause, dependency));
        const report = scan(dir);
        assert.equal(report.status, 'incomplete');
        assert.equal(report.analyzed, 0);
        assert.equal(report.skipped[0].reason, 'dynamic_scope');
    }
});

test('unverified standalone identifiers cannot be hidden by verified imports', (t) => {
    const dir = directory(t, root);
    const file = join(dir, 'consumer.ts');
    const source = component("template:'<div></div>'")
        .replace('import {TuiTextfield', 'import {type TuiTextfield as TypesOnly, TuiTextfield')
        .replace('imports:[', 'imports:[TypesOnly, Undeclared, ');
    write(file, source);
    const report = scan(dir);
    assert.equal(report.status, 'incomplete');
    assert.equal(report.analyzed, 0);
    assert.deepEqual(report.findings, []);
    const gaps = report.skipped.filter(({reason}) => reason === 'unconfirmed_scope_import');
    assert.deepEqual(
        gaps.map(({start, end}) => source.slice(start, end)),
        ['TypesOnly', 'Undeclared'],
    );
    assert.ok(gaps.every(({verification}) => verification === 'unconfirmed'));

    // A type-only import used solely as a type doesn't invalidate this scan.
    write(file, source.replace('imports:[TypesOnly, Undeclared, ', 'imports:[') + '\ntype Alias = TypesOnly;');
    assert.equal(scan(dir).status, 'clean');
});

test('only standalone tuple declarations can contribute directive contracts', (t) => {
    const dir = directory(t, tmpdir());
    const pkg = '@taiga-ui/core';
    const pack = join(dir, 'node_modules', pkg);
    write(join(pack, 'package.json'), JSON.stringify({name: pkg, version: '4.69.0', typings: './index.d.ts'}));
    write(
        join(pack, 'field.d.ts'),
        'export declare class Field { static ɵdir: x.ɵɵDirectiveDeclaration<Field,"input[tuiInput]",never,{}, {}, never, never,true>; }',
    );
    write(
        join(pack, 'index.d.ts'),
        `import {Field} from './field';
export declare const TuiInputOptions: {field: typeof Field};
export declare const TuiInputFactory: () => typeof Field;
export declare const TuiInputs: readonly [field: typeof Field, nested: readonly [typeof Field]];
export {TuiInputs as TuiInputAlias};`,
    );
    const api = resolver(dir, dir, new Map());
    for (const name of ['TuiInputOptions', 'TuiInputFactory']) {
        assert.equal(api.hasValue(pkg, name), true);
        assert.deepEqual(api.contracts(pkg, name), [], name);
        const source = `import {Component} from '@angular/core';
import {${name}} from '${pkg}';
@Component({standalone: true, imports: [${name}], template: '<section><input tuiInput/></section>'})
class Page {}`;
        write(join(dir, 'consumer.ts'), source);
        const report = scan(dir);
        assert.equal(report.status, 'incomplete');
        assert.deepEqual(report.findings, []);
        const gap = report.skipped.find(({reason}) => reason === 'missing_exports');
        assert.equal(source.slice(gap.start, gap.end), name);
    }
    assert.deepEqual(
        api.contracts(pkg, 'TuiInputAlias').map(({symbol}) => symbol),
        ['Field'],
    );
});

test('non-standalone imports cannot establish a supported standalone template scope', (t) => {
    const dir = directory(t, tmpdir());
    const pkg = '@taiga-ui/core';
    const pack = join(dir, 'node_modules', pkg);
    write(join(pack, 'package.json'), JSON.stringify({name: pkg, version: '4.69.0', typings: './index.d.ts'}));
    const declaration = (standalone, other = true) => `export declare class TuiInput {
 static ɵdir: x.ɵɵDirectiveDeclaration<TuiInput,"input[tuiInput]",never,{}, {}, never, never${standalone}>;
}
export declare class TuiOther {
 static ɵcmp: x.ɵɵComponentDeclaration<TuiOther,"tui-other",never,{}, {}, never, never,${other}>;
}
export declare const TuiMixed: readonly [typeof TuiOther, readonly [typeof TuiInput]];`;
    const source = (name) => `import {Component} from '@angular/core';
import {${name}} from '${pkg}';
@Component({standalone: true, imports: [${name}], template: '<section><input tuiInput/></section>'})
class Page {}`;
    for (const name of ['TuiInput', 'TuiMixed']) {
        write(join(dir, 'consumer.ts'), source(name));
        for (const standalone of [',false', '', ',boolean']) {
            write(join(pack, 'index.d.ts'), declaration(standalone));
            const report = scan(dir);
            assert.equal(report.status, 'incomplete', name + standalone);
            assert.deepEqual(report.findings, []);
            assert.ok(report.skipped.some(({reason}) => reason === 'unverified_standalone'));
        }
        write(join(pack, 'index.d.ts'), declaration(',true'));
        const report = scan(dir);
        assert.equal(report.status, 'findings');
        assert.deepEqual(
            report.findings.map((finding) => finding.id),
            ['TaigaInputTextfield'],
        );
    }
    write(join(pack, 'index.d.ts'), declaration(',true', false));
    assert.equal(scan(dir).status, 'incomplete');
    assert.ok(scan(dir).skipped.some(({reason}) => reason === 'unverified_standalone'));
});

test('consumer standalone scope requires explicit true or a verified Angular standalone default', (t) => {
    const dir = directory(t, tmpdir());
    const pkg = '@taiga-ui/core';
    const pack = join(dir, 'node_modules', pkg);
    write(join(pack, 'package.json'), JSON.stringify({name: pkg, version: '4.69.0', typings: './index.d.ts'}));
    write(
        join(pack, 'index.d.ts'),
        'export declare class TuiInput { static ɵdir: x.ɵɵDirectiveDeclaration<TuiInput,"input[tuiInput]",never,{}, {}, never, never,true>; }',
    );
    const manifest = join(dir, 'node_modules/@angular/core/package.json');
    const source = (metadata, template) => `import {Component} from '@angular/core';
import {TuiInput} from '${pkg}';
const standalone = false;
@Component({${metadata}imports: [TuiInput], template: '${template}'})
class Page {}`;
    for (const [version, metadata, allowed] of [
        ['22.2.6', '', true],
        ['19.0.0', '', true],
        ['18.2.14', '', false],
        ['17.3.12', '', false],
        [null, '', false],
        ['22.2.6', 'standalone: false,', false],
        ['22.2.6', 'standalone,', false],
        ['22.2.6', 'standalone: standalone,', false],
        ['22.2.6', 'standalone: true,', true],
        ['18.2.14', 'standalone: true,', true],
        [null, 'standalone: true,', true],
    ]) {
        if (version) write(manifest, JSON.stringify({name: '@angular/core', version}));
        else rmSync(dirname(manifest), {recursive: true, force: true});
        write(join(dir, 'consumer.ts'), source(metadata, '<div></div>'));
        const report = scan(dir);
        assert.equal(report.status, allowed ? 'clean' : 'incomplete', `${version} ${metadata}`);
        assert.equal(report.analyzed, allowed ? 1 : 0);
        if (!allowed) {
            assert.ok(report.skipped.some(({reason}) => reason === 'unverified_component_standalone'));
            write(join(dir, 'consumer.ts'), source(metadata, '<section><input tuiInput/></section>'));
            assert.deepEqual(scan(dir).findings, []);
        }
    }
});

test('ordinary standalone components without imports do not invalidate Taiga findings', (t) => {
    const dir = directory(t, tmpdir());
    const pkg = '@taiga-ui/core';
    const pack = join(dir, 'node_modules', pkg);
    write(join(pack, 'package.json'), JSON.stringify({name: pkg, version: '4.69.0', typings: './index.d.ts'}));
    write(
        join(pack, 'index.d.ts'),
        'export declare class TuiInput { static ɵdir: x.ɵɵDirectiveDeclaration<TuiInput,"input[tuiInput]",never,{}, {}, never, never,true>; }',
    );
    write(
        join(dir, 'consumer.ts'),
        `import {Component} from '@angular/core';
import {TuiInput} from '${pkg}';
@Component({standalone: true, imports: [TuiInput], template: '<section><input tuiInput/></section>'})
class Page {}`,
    );
    const manifest = join(dir, 'node_modules/@angular/core/package.json');
    const plain = join(dir, 'plain.ts');
    for (const [version, metadata, allowed] of [
        ['22.2.6', '', true],
        ['19.0.0', '', true],
        ['18.2.14', 'standalone: true,', true],
        ['18.2.14', '', false],
        ['22.2.6', 'standalone: false,', false],
        ['22.2.6', 'imports: undefined,', false],
        ['22.2.6', 'imports,', false],
        ['22.2.6', '...metadata,', false],
    ]) {
        write(manifest, JSON.stringify({name: '@angular/core', version}));
        write(
            plain,
            `import {Component} from '@angular/core';
@Component({${metadata}template: '<p>Hello</p>'}) class Plain {}`,
        );
        const report = scan(dir);
        assert.equal(report.status, allowed ? 'findings' : 'incomplete', `${version} ${metadata}`);
        assert.equal(report.analyzed, 1);
        assert.equal(report.skipped.length === 0, allowed);
        assert.equal(report.findings[0].id, 'TaigaInputTextfield');
    }

    write(manifest, JSON.stringify({name: '@angular/core', version: '22.2.6'}));
    for (const metadata of ['', 'imports: [],']) {
        for (const template of ['<input tuiInput/>', String.raw`<input tui\u0049nput/>`]) {
            write(
                plain,
                `import {Component} from '@angular/core';
@Component({${metadata}template: '${template}'}) class Plain {}`,
            );
            const report = scan(dir);
            assert.equal(report.status, 'incomplete', `${metadata} ${template}`);
            assert.ok(report.skipped.some(({reason}) => reason === 'unknown_imports'));
            assert.ok(report.findings.every(({edit}) => edit === undefined));
        }
    }
});

test('declared npm alias selects the imported major and preserves Angular metadata', (t) => {
    const dir = directory(t, tmpdir());
    write(join(dir, 'package.json'), JSON.stringify({dependencies: {'previous-core': 'npm:@taiga-ui/core@4.69.0'}}));
    for (const [name, version] of [
        ['previous-core', '4.69.0'],
        ['@taiga-ui/core', '5.37.0'],
    ]) {
        const pack = join(dir, 'node_modules', name);
        write(join(pack, 'package.json'), JSON.stringify({name: '@taiga-ui/core', version, typings: './index.d.ts'}));
        write(
            join(pack, 'index.d.ts'),
            `/** @deprecated */
export declare class TuiInput<T> {
 static ɵdir: x.ɵɵDirectiveDeclaration<TuiInput,"input[tuiInput]",never,{},{"changed":"change"},never,["*"],true,[{directive:typeof i.TuiHost;inputs:{"size":"fieldSize"};outputs:{}}]>;
}`,
        );
    }
    const source = `import {Component} from '@angular/core';
import {TuiInput} from 'previous-core';
@Component({standalone: true, imports:[TuiInput],template:'<section><input tuiInput/></section>'}) class Page {}`;
    write(join(dir, 'app.ts'), source);
    const {contract} = scan(dir).findings[0];
    assert.equal(contract.version, '4.69.0');
    assert.deepEqual(contract.metadata.outputs, [{name: 'changed', alias: 'change'}]);
    assert.deepEqual(contract.metadata.projection, ['*']);
    assert.equal(contract.metadata.hostDirectives[0].inputs[0].alias, 'fieldSize');
    assert.equal(contract.metadata.deprecated, true);
    assert.deepEqual(contract.metadata.typeParameters, ['T']);
    write(
        join(dir, 'app.ts'),
        "import {TuiInput as Other} from '@taiga-ui/core';" + source.replace('[TuiInput]', '[TuiInput,Other]'),
    );
    assert.ok(scan(dir).skipped.some((s) => s.reason === 'ambiguous_version'));
});

test('nearest ordinary package declarations shadow workspace Taiga aliases', (t) => {
    const dir = directory(t, root);
    const alias = 'shared-ui';
    const workspacePack = join(dir, 'node_modules', alias);
    cpSync(join(root, 'node_modules/@taiga-ui/kit'), workspacePack, {recursive: true});
    write(join(dir, 'package.json'), JSON.stringify({dependencies: {[alias]: 'npm:@taiga-ui/kit@' + version}}));

    const app = join(dir, 'app');
    const localPack = join(app, 'node_modules', alias);
    const common = join(root, 'node_modules/@angular/common');
    const commonVersion = JSON.parse(readFileSync(join(common, 'package.json'))).version;
    cpSync(common, localPack, {recursive: true});
    const manifest = join(app, 'package.json');
    const page = `import {Component} from '@angular/core';
import {NgClass} from 'shared-ui';
import {TuiTree} from '@taiga-ui/kit';
@Component({standalone: true, imports:[NgClass,TuiTree],template:'<tui-tree/>'})
class Page {}`;
    write(join(app, 'page.ts'), page);

    const sibling = join(dir, 'sibling');
    write(
        join(sibling, 'page.ts'),
        page.replace("import {NgClass} from 'shared-ui';", '').replace('@taiga-ui/kit', alias).replace('NgClass,', ''),
    );
    const resolvedPackage = (cwd) => {
        const node = spawnSync(process.execPath, ['-p', "require('shared-ui/package.json').name"], {
            cwd,
            encoding: 'utf8',
        });
        assert.equal(node.status, 0, node.stderr);
        return node.stdout.trim();
    };
    assert.equal(resolvedPackage(app), '@angular/common');
    assert.equal(resolvedPackage(sibling), '@taiga-ui/kit');

    const siblingReport = scan(sibling);
    assert.equal(siblingReport.status, 'findings');
    assert.equal(siblingReport.findings[0].contract.version, version);

    const local = {[alias]: 'npm:@angular/common@' + commonVersion};
    for (const metadata of [
        {dependencies: local},
        {devDependencies: local},
        {optionalDependencies: local},
        {dependencies: {[alias]: 'npm:@taiga-ui/kit@' + version}, optionalDependencies: local},
    ]) {
        write(manifest, JSON.stringify(metadata));
        const report = scan(app);
        assert.equal(report.status, 'findings', JSON.stringify(metadata));
        assert.deepEqual(report.skipped, []);
        assert.equal(report.findings.length, 1);
        assert.equal(report.findings[0].id, 'TaigaTreeRequiredInput');
        assert.equal(report.findings[0].contract.version, version);
        const {start, end} = report.findings[0];
        assert.equal(page.slice(start, end), '<tui-tree/>');
    }
});

test('UTF-8 BOM in package manifests preserves installed alias diagnostics and source offsets', (t) => {
    const dir = directory(t, root);
    const appManifest = join(dir, 'package.json');
    const pack = join(dir, 'node_modules', 'previous-kit');
    const manifest = join(pack, 'package.json');
    cpSync(join(root, 'node_modules/@taiga-ui/kit'), pack, {recursive: true});
    const app = JSON.stringify({dependencies: {'previous-kit': 'npm:@taiga-ui/kit@' + version}});
    const installed = readFileSync(manifest, 'utf8');
    const page =
        '\uFEFF' +
        `import {Component} from '@angular/core';
import {TuiTree} from 'previous-kit';
@Component({standalone: true, imports: [TuiTree], template: '<tui-tree/>'})
class Page {}`;
    write(join(dir, 'page.ts'), page);
    write(appManifest, app);
    const baseline = scan(dir);
    assert.equal(baseline.status, 'findings');
    const tree = baseline.findings.find(({id}) => id === 'TaigaTreeRequiredInput');
    assert.ok(tree);
    assert.equal(page.slice(tree.start, tree.end), '<tui-tree/>');

    for (const [appBom, installedBom] of [
        [true, false],
        [false, true],
        [true, true],
    ]) {
        write(appManifest, (appBom ? '\uFEFF' : '') + app);
        write(manifest, (installedBom ? '\uFEFF' : '') + installed);
        assert.deepEqual(scan(dir), baseline);
    }
    write(appManifest, '\uFEFF\uFEFF' + app);
    assert.equal(scan(dir).status, 'incomplete');
    write(appManifest, '\uFEFF' + app);
    write(manifest, Buffer.concat([Buffer.from('\uFEFF' + installed), Buffer.from([0xc3, 0x28])]));
    assert.equal(scan(dir).status, 'incomplete');
});

test('escaped Angular import and decorator identifiers cannot hide template diagnostics', (t) => {
    const dir = directory(t, root);
    write(join(dir, 'clean.ts'), component("template:'<div></div>'"));
    // An unrelated malformed source with escapes stays outside the scoped scan.
    write(join(dir, 'unrelated.ts'), String.raw`import {x} from './other\u002ejs'; const broken =`);
    write(join(dir, 'unrelated-core.ts'), String.raw`import {Injectable} from '@angular/\x63ore'; const broken =`);
    write(join(dir, 'type-only.ts'), String.raw`import type {\u0043omponent} from '@angular/core'; const broken =`);
    const ordinary = component("template:'<tui-tree/>'");
    for (const encoded of [
        ordinary.replace('@angular/core', String.raw`@angular/\x63ore`),
        ordinary.replace('Component as C', String.raw`\u0043omponent as C`),
        ordinary.replace('import {Component as C}', 'import * as ng').replace('@C(', String.raw`@ng.\u0043omponent(`),
        ordinary.replace('@angular/core', '@angular/\\\ncore'),
    ]) {
        write(join(dir, 'bad.ts'), encoded);
        const result = scan(dir);
        assert.equal(result.analyzed, 2);
        assert.equal(result.partial, false);
        assert.ok(result.findings.some(({id, file}) => id === 'TaigaTreeRequiredInput' && file === 'bad.ts'));
    }
});

test('a shadowed types export cannot prove a standalone directive', (t) => {
    const app = directory(t, tmpdir());
    const name = '@taiga-ui/core';
    const pack = join(app, 'node_modules', name);
    const manifest = join(pack, 'package.json');
    const types = './index.d.ts';
    const alternate = './alternate.d.ts';
    write(
        join(pack, types),
        'export declare class TuiButton { static ɵcmp: x.ɵɵComponentDeclaration<TuiButton, "button[tuiButton]", never, {}, {}, never, never, true>; }',
    );
    write(join(pack, alternate), 'export declare const another: boolean;');
    write(
        join(app, 'app.ts'),
        "import {Component} from '@angular/core'; import {TuiButton} from '@taiga-ui/core'; @Component({standalone: true, imports: [TuiButton], template: '<button tuiButton>Save</button>'}) class App {}",
    );
    const setConditions = (conditions) =>
        write(manifest, JSON.stringify({name, version: '5.37.0', exports: {'.': conditions}}));
    setConditions({types, default: alternate});
    assert.equal(scan(app).status, 'clean');
    setConditions({default: alternate, types});
    const resolution = ts.resolveModuleName(
        name,
        join(app, 'app.ts'),
        {module: ts.ModuleKind.ESNext, moduleResolution: ts.ModuleResolutionKind.Bundler},
        ts.sys,
    );
    assert.equal(resolution.resolvedModule?.resolvedFileName, join(pack, alternate));
    const report = scan(app);
    assert.equal(report.status, 'incomplete');
    assert.equal(report.analyzed, 0);
});

test('a shadowed types export cannot authorize WebMCP reads', async (t) => {
    const app = directory(t, tmpdir());
    const name = '@taiga-ui-labs/webmcp';
    const source = join(fixture, 'node_modules', name);
    const target = join(app, 'node_modules', name);
    cpSync(source, target, {recursive: true});
    const manifest = join(target, 'package.json');
    const pkg = JSON.parse(readFileSync(manifest, 'utf8'));
    const {types, default: runtime} = pkg.exports['.'];
    const alternate = runtime.replace(/\.mjs$/, '.d.mts');
    write(join(target, alternate), 'export declare const unrelated: boolean;');
    const {tuiWebMcpReadTool} = await import(pathToFileURL(join(source, runtime)));
    let calls = 0;
    const tool = tuiWebMcpReadTool({
        name: 'status',
        description: 'Read selection',
        read: () => {
            calls++;
            return {selected: true};
        },
    });
    const bridge = {project: app, connected: true, tool};
    assert.deepEqual(await readControl(app, bridge), {status: 'passed', data: {selected: true}});
    write(manifest, JSON.stringify({...pkg, exports: {...pkg.exports, '.': {default: runtime, types}}}));
    const resolution = ts.resolveModuleName(
        name,
        join(app, 'app.ts'),
        {module: ts.ModuleKind.ESNext, moduleResolution: ts.ModuleResolutionKind.Bundler},
        ts.sys,
    );
    assert.equal(resolution.resolvedModule?.resolvedFileName, join(target, alternate));
    assert.equal(capabilities(app).webmcp, null);
    assert.deepEqual(await readControl(app, bridge), {status: 'skipped'});
    assert.equal(calls, 1);
});

test('duplicate runtime function exports cannot establish WebMCP capability', async (t) => {
    const app = directory(t, tmpdir());
    const name = '@taiga-ui-labs/webmcp';
    const source = join(fixture, 'node_modules', name);
    const target = join(app, 'node_modules', name);
    cpSync(source, target, {recursive: true});
    const manifest = JSON.parse(readFileSync(join(target, 'package.json'), 'utf8'));
    const runtime = join(target, manifest.exports['.'].default);
    const original = readFileSync(runtime, 'utf8');
    const {tuiWebMcpReadTool} = await import(pathToFileURL(join(source, manifest.exports['.'].default)));
    let calls = 0;
    const tool = tuiWebMcpReadTool({
        name: 'status',
        description: 'Read selection',
        read: () => {
            calls++;
            return {selected: true};
        },
    });
    const bridge = {project: app, connected: true, tool};
    assert.equal(capabilities(app).webmcp, manifest.version);
    assert.deepEqual(await readControl(app, bridge), {status: 'passed', data: {selected: true}});
    const outcomes = [];
    for (const invalid of [
        'export function tuiWebMcpReadTool() {}\nexport {tuiWebMcpReadTool};',
        'function first() {}\nfunction second() {}\nexport {first as tuiWebMcpReadTool, second as tuiWebMcpReadTool};',
    ]) {
        write(runtime, invalid);
        const syntax = spawnSync(process.execPath, ['--check', runtime], {encoding: 'utf8'});
        assert.notEqual(syntax.status, 0);
        assert.match(syntax.stderr, /Duplicate export/);
        outcomes.push([capabilities(app).webmcp, await readControl(app, bridge)]);
    }
    assert.deepEqual(outcomes, [
        [null, {status: 'skipped'}],
        [null, {status: 'skipped'}],
    ]);
    assert.equal(calls, 1);
    write(runtime, original);
    assert.equal(capabilities(app).webmcp, manifest.version);
});
