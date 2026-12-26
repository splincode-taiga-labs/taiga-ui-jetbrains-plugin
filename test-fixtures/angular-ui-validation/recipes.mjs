import { readFileSync } from 'node:fs';
import { selectTemplate, v5 } from './select-template.mjs';
import core from './node_modules/@taiga-ui/core/package.json' with { type: 'json' };
import angular from './node_modules/@angular/core/package.json' with { type: 'json' };

export const controls = (bad) => `
        import {Component} from '@angular/core';
        import {TuiDialog,TuiTextfield${v5 ? ',TuiInput' : ''}} from '@taiga-ui/core';
        import {TuiComboBox,TuiMultiSelect,TuiTree} from '@taiga-ui/kit';
        import {TuiTable} from '@taiga-ui/addon-table';
        @Component({
            imports:[TuiDialog,TuiTextfield,TuiComboBox,TuiMultiSelect,TuiTree,TuiTable${v5 ? ',TuiInput' : ''}],
            template:\`
                <tui-textfield><input ${v5 ? 'tuiInput' : 'tuiTextfield'} ${bad ? '[badName]="true"' : ''}/></tui-textfield>
                <tui-textfield><input tuiComboBox ${bad ? '[badCity]="true"' : ''}/></tui-textfield>
                <tui-textfield multi><select tuiMultiSelect ${bad ? '[badList]="[]"' : '[items]="[]"'}></select></tui-textfield>
                ${bad ? '<button [tuiDialog]="true">Settings</button>' : '<ng-template [tuiDialog]="true">Settings</ng-template>'}
                <table tuiTable><tbody tuiTbody><tr tuiTr><td tuiTd ${bad ? '[badCell]="true"' : ''}>Ada</td></tr></tbody></table>
                <tui-tree ${bad ? '' : '[value]="1"'}/>
            \`
        }) export class Controls {}
    `;

export function selectSource(template) {
    return `
        import {Component} from '@angular/core';
        import {FormControl, ReactiveFormsModule} from '@angular/forms';
        import {TuiDataList, TuiRoot, TuiTextfield} from '@taiga-ui/core';
        import {TuiChevron, TuiDataListWrapper, TuiSelect} from '@taiga-ui/kit';
        @Component({
            imports: [ReactiveFormsModule, TuiRoot, TuiTextfield, TuiSelect, TuiChevron, TuiDataListWrapper, TuiDataList],
            template: \`${template}\`,
        })
        export class App {
            readonly person = new FormControl<string | null>(null);
            readonly items = ['Ada', 'Lin'];
            readonly flag = true;
        }
    `;
}

const template = readFileSync(
    process.env.TAIGA_SELECT_TEMPLATE ??
        new URL('../../src/main/resources/templates/person-select.ts', import.meta.url),
    'utf8',
);
const legacyDropdown = /\*tuiTextfieldDropdown\s+new(?=\s|\/?>)/g;
if ([...template.matchAll(legacyDropdown)].length !== 1) {
    throw new Error('Expected one legacy Select dropdown marker');
}
export const generatedSelectSource = v5 ? template.replace(legacyDropdown, '*tuiDropdown') : template;
export const dialogCompatibilitySource = readFileSync(
    process.env.TAIGA_DIALOG_COMPAT_TEMPLATE ??
        new URL('../../skills/taiga-ui-webstorm-mcp/references/dialog-focus-compat.ts', import.meta.url),
    'utf8',
);
const families = controls(false);
const basic = `import {Component} from '@angular/core';
import {TuiButton} from '@taiga-ui/core';
@Component({imports:[TuiButton],template:'<button tuiButton>Save</button>'}) export class App {}`;

// Shared public fixture sources. Compilation alone cannot promote a runtime recipe.
export const recipes = new Map(
    [
        ['button', basic, 'button and host directive attachment'],
        ['select', generatedSelectSource, 'generated Select writes'],
        ['forms', selectSource(selectTemplate()), 'complete select opens'],
        ['composition', families, 'named fields and keyboard selection'],
        ['comboBox', families, 'named fields and keyboard selection'],
        ['multiSelect', families, 'MultiSelect requires a multi owner'],
        ['table', families, 'row rendering and tree expansion'],
        ['tree', families, 'row rendering and tree expansion'],
        ['dialog', families, 'dialog opens and closes'],
        ['dialogCompatibility', dialogCompatibilitySource, 'dialog compatibility recipe'],
        ['migration', generatedSelectSource, 'generated Select writes'],
    ].map(([name, source, runtime]) => [
        name,
        { source, runtime, angular: angular.version, taiga: core.version, recommended: false },
    ]),
);

export function validateRecipe(source, check, propose) {
    const seen = new Set();
    let previous;
    for (let attempts = 0; attempts <= 2; attempts++) {
        const errors = check(source);
        if (!Array.isArray(errors)) return { status: 'blocked', attempts };
        if (!errors.length) return { status: 'partial', compilation: 'pass', attempts, source };
        const keys = errors.map(({ code, message }) => JSON.stringify([code, message])).sort();
        if (
            attempts === 2 ||
            seen.has(source) ||
            (previous && (keys.length >= previous.length || keys.some((k) => !previous.includes(k))))
        ) {
            return { status: 'failed', attempts, errors };
        }
        seen.add(source);
        const next = propose?.(source, errors);
        if (typeof next !== 'string' || seen.has(next)) return { status: 'failed', attempts, errors };
        previous = keys;
        source = next;
    }
}
