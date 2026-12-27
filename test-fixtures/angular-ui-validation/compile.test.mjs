import '@angular/compiler';
import assert from 'node:assert/strict';
import { readFileSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join, relative } from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { NgtscProgram } from '@angular/compiler-cli';
import ts from 'typescript';
import { controls, generatedSelectSource, recipes, selectSource, validateRecipe } from './recipes.mjs';
import { optionTemplate, selectTemplate, v5 } from './select-template.mjs';

const fixture = dirname(fileURLToPath(import.meta.url));
const options = {
    strict: true,
    strictTemplates: true,
    _enableTemplateTypeChecker: true,
    skipLibCheck: true,
    noEmit: true,
    experimentalDecorators: true,
    target: ts.ScriptTarget.ES2022,
    module: ts.ModuleKind.ESNext,
    moduleResolution: ts.ModuleResolutionKind.Bundler,
    types: [],
};

function compile(t, contents, app = fixture) {
    const directory = mkdtempSync(join(app, 'angular-validation-'));
    t.after(() => rmSync(directory, { recursive: true, force: true }));
    const path = join(directory, 'fixture.ts');
    writeFileSync(path, contents);
    const program = new NgtscProgram([path], options, ts.createCompilerHost(options));
    const diagnostics = [
        ...program.getTsOptionDiagnostics(),
        ...program.getNgOptionDiagnostics(),
        ...program.getTsSyntacticDiagnostics(),
        ...program.getTsSemanticDiagnostics(),
        ...program.getNgStructuralDiagnostics(),
        ...program.getNgSemanticDiagnostics(),
    ].filter(({ category }) => category === ts.DiagnosticCategory.Error);

    return {
        directory,
        compiler: program.compiler,
        source: program.getTsProgram().getSourceFile(path),
        checker: program.getTsProgram().getTypeChecker(),
        errors: diagnostics.map(({ code, messageText, file, start, length }) => ({
            location:
                file && start != null
                    ? {
                          file: relative(directory, file.fileName),
                          start,
                          length,
                          ...file.getLineAndCharacterOfPosition(start),
                      }
                    : null,
            code,
            message: ts.flattenDiagnosticMessageText(messageText, '\n'),
        })),
    };
}

function expectError(errors, code, message) {
    assert.equal(errors.length, 1, JSON.stringify(errors));
    assert.equal(errors[0].code, code);
    assert.match(errors[0].message, message);
}

function button(imports, template) {
    return `
        import {Component} from '@angular/core';
        import {TuiButton} from '@taiga-ui/core';
        import {TuiButtonLoading} from '@taiga-ui/kit';
        @Component({imports: [${imports}], template: \`${template}\`})
        export class App {}
    `;
}

test('generated Select uses the installed dropdown selector regardless of template line breaks', () => {
    const wrapper = generatedSelectSource.match(/<tui-data-list-wrapper\b[^>]*>/)?.[0];
    assert.ok(wrapper);
    assert.equal(/\*tuiTextfieldDropdown(?=\s|\/?>)/.test(wrapper), !v5);
    assert.equal(/\snew(?=\s|\/?>)/.test(wrapper), !v5);
    assert.equal(/\*tuiDropdown(?=\s|\/?>)/.test(wrapper), v5);
});

test('v4 loading uses the kit component and the public loading input', (t) => {
    const template = '<button tuiButton [loading]="true">Save</button>';
    expectError(compile(t, button('TuiButton', template)).errors, -998002, /bind to 'loading'/);
    assert.deepEqual(compile(t, button('TuiButton, TuiButtonLoading', template)).errors, []);
});

test('wrong bound input is rejected with all button imports present', (t) => {
    const imports = 'TuiButton, TuiButtonLoading';
    expectError(
        compile(t, button(imports, '<button tuiButton [isLoading]="true">Save</button>')).errors,
        -998002,
        /bind to 'isLoading'/,
    );
    assert.deepEqual(compile(t, button(imports, '<button tuiButton [loading]="true">Save</button>')).errors, []);
});

test('a scoped clean composition report does not override strict template errors', async (t) => {
    const { scan } = await import(
        process.env.TAIGA_SCAN_URL ?? new URL('../../tools/angular/scan.mjs', import.meta.url)
    );
    const imports = 'TuiButton, TuiButtonLoading';
    const invalid = compile(t, button(imports, '<button tuiButton [isLoading]="true">Save</button>'));
    expectError(invalid.errors, -998002, /bind to 'isLoading'/);
    const valid = compile(t, button(imports, '<button tuiButton [loading]="true">Save</button>'));
    assert.deepEqual(valid.errors, []);
    for (const result of [invalid, valid]) {
        const report = scan(result.directory);
        assert.equal(report.status, 'clean');
        assert.equal(report.analyzed, 1);
        assert.ok(report.coverage.excluded.includes('strict_compilation'));
        assert.ok(report.coverage.excluded.includes('psi'));
        assert.deepEqual(report.skipped, []);
    }
});

test('an unimported static directive still passes strict template compilation', (t) => {
    const template = '<button tuiButton>Save</button>';
    assert.deepEqual(compile(t, button('', template)).errors, []);
    assert.deepEqual(compile(t, button('TuiButton', template)).errors, []);
});

function output(event, handler, parameter = '') {
    return `
        import {Component, Directive, output} from '@angular/core';
        @Directive({selector: '[emitsValue]'})
        class EmitsValue { readonly saved = output<number>(); }
        @Component({imports: [EmitsValue], template: '<button emitsValue (${event})="handle(${handler})"></button>'})
        export class App { handle(${parameter}): void {} }
    `;
}

test('unknown output can compile as a DOM event with an ignored or broad payload', (t) => {
    for (const [handler, parameter] of [
        ['', ''],
        ['$event', 'value: unknown'],
        ['$event', 'value: Event'],
    ]) {
        assert.deepEqual(compile(t, output('typo', handler, parameter)).errors, []);
    }
    expectError(compile(t, output('typo', '$event', 'value: number')).errors, 2345, /Event.*number/);
    assert.deepEqual(compile(t, output('saved', '$event', 'value: number')).errors, []);
});

test('modern Select with a structural directive compiles but retains incomplete dropdown ownership', async (t) => {
    const { scan } = await import(
        process.env.TAIGA_SCAN_URL ?? new URL('../../tools/angular/scan.mjs', import.meta.url)
    );
    const template = selectTemplate({ includeNew: false }).replace('<input tuiSelect', '<input *ngIf="flag" tuiSelect');
    const source = selectSource(template)
        .replace(
            "import {Component} from '@angular/core';",
            "import {Component} from '@angular/core'; import {NgIf} from '@angular/common';",
        )
        .replace('imports: [', 'imports: [NgIf,');
    const result = compile(t, source);
    assert.deepEqual(result.errors, []);

    const report = scan(result.directory);
    assert.equal(report.analyzed, 1);
    assert.equal(report.status, 'incomplete');
    assert.ok(report.skipped.some(({ reason }) => reason === 'dynamic_dropdown_owner'));
    assert.deepEqual(report.findings, []);
});

test('modern Select resolves the installed dropdown and wrapper', (t) => {
    for (const includeNew of v5 ? [false] : [false, true]) {
        const template = selectTemplate({ includeNew });
        const result = compile(t, selectSource(template));
        assert.deepEqual(result.errors, [], `includeNew=${includeNew}`);

        // Both templates resolve the same wrapper. The static attribute switches its runtime option mode.
        const app = result.source.statements.find(ts.isClassDeclaration);
        const directives = result.compiler.getTemplateTypeChecker().getUsedDirectives(app);
        const selectors = new Map(directives.map(({ ref, selector }) => [ref.node.name.text, selector]));
        assert.equal(selectors.get('TuiSelectDirective'), 'input[tuiSelect]');
        if (v5) {
            assert.equal(selectors.get('TuiDropdownContent'), 'ng-template[tuiDropdown]');
        } else {
            assert.equal(selectors.get('TuiTextfieldDropdownDirective'), 'ng-template[tuiTextfieldDropdown]');
        }
        assert.equal(
            selectors.get('TuiDataListWrapperComponent'),
            v5
                ? 'tui-data-list-wrapper:not([labels])'
                : 'tui-data-list-wrapper:not([labels]), tui-data-list-wrapper:not([labels])[new]',
        );
        assert.equal(selectors.has('TuiDataListGroupWrapperComponent'), false);
    }
});

test('labeled Select reports a missing legacy option marker without proposing an automatic edit', async (t) => {
    const { scan } = await import(
        process.env.TAIGA_SCAN_URL ?? new URL('../../tools/angular/scan.mjs', import.meta.url)
    );
    for (const includeNew of v5 ? [false] : [false, true]) {
        const template = selectTemplate({ includeNew }).replace(
            '<input tuiSelect',
            '<label tuiLabel>Person</label><input tuiSelect',
        );
        const result = compile(t, selectSource(template));
        assert.deepEqual(result.errors, []);
        const report = scan(result.directory);
        assert.equal(report.status, v5 || includeNew ? 'clean' : 'findings');
        assert.deepEqual(report.findings.map(({ id }) => id), v5 || includeNew ? [] : ['TaigaSelectMissingNew']);
        assert.ok(report.findings.every(({ edit }) => edit === undefined));
    }
});

test('attribute-bound new compiles without proving the static Select option mode', { skip: v5 }, (t) => {
    for (const expression of ['true', 'false', 'flag ? true : null']) {
        const template = selectTemplate().replace(' new ', ' [attr.new]="' + expression + '" ');
        assert.deepEqual(compile(t, selectSource(template)).errors, []);
    }
});

test('the legacy Select export still compiles and carries a deprecation', (t) => {
    for (const [name, entry, deprecated] of [
        ['TuiSelectModule', '@taiga-ui/legacy', true],
        ['TuiSelect', '@taiga-ui/kit', false],
    ]) {
        const { checker, errors, source } = compile(t, `import {${name}} from '${entry}'; export {${name}};`);
        assert.deepEqual(errors, []);
        const imported = source.statements[0].importClause.namedBindings.elements[0].name;
        const symbol = checker.getAliasedSymbol(checker.getSymbolAtLocation(imported));
        assert.equal(
            symbol.getJsDocTags().some(({ name }) => name === 'deprecated'),
            deprecated,
        );
    }
});

test('the v5 core input export is unavailable in the v4 package', (t) => {
    const source = "import {TuiInput} from '@taiga-ui/core'; export {TuiInput};";
    assert.deepEqual(compile(t, source, join(fixture, '../taiga-ui-v5')).errors, []);
    expectError(compile(t, source).errors, 2724, /no exported member named 'TuiInput'/);
});

test('the dialog result generic is inherited from the installed popover service', (t) => {
    const dialog = (type) => `
        import {TuiDialogService} from '@taiga-ui/core';
        import {Observable} from 'rxjs';
        declare const dialog: TuiDialogService;
        export const result: Observable<number> = dialog.open<${type}>('Ada');
    `;
    expectError(compile(t, dialog('string')).errors, 2322, /string.*number/);
    assert.deepEqual(compile(t, dialog('number')).errors, []);
});

test('strict templates miss an option value when its selector does not match', (t) => {
    for (const includeValue of [false, true]) {
        const { compiler, errors, source } = compile(t, selectSource(optionTemplate(includeValue)));
        assert.deepEqual(errors, []);
        const app = source.statements.find(ts.isClassDeclaration);
        const checker = compiler.getTemplateTypeChecker();
        const root = checker.getTemplate(app)[0];
        const field = root.children.find((node) => node.name === 'tui-textfield');
        const list = field.children.find((node) => node.tagName === 'tui-data-list').children[0];
        const buttons = list.children.filter((node) => node.name === 'button');
        assert.equal(buttons.length, 2);
        for (const [index, button] of buttons.entries()) {
            const directives = checker.getDirectivesOfNode(app, button);
            assert.ok(directives.some(({ ref }) => ref.node.name.text === (v5 ? 'TuiOption' : 'TuiOptionNew')));
            const receiver = directives.find(({ ref }) => ref.node.name.text === 'TuiOptionWithValue');
            assert.equal(Boolean(receiver), includeValue || index === 1);
            if (receiver) {
                assert.equal(receiver.inputs.getByBindingPropertyName('value')[0].required, !v5);
            }
        }
    }
});

test('value-bound anchors and labels attach the installed option directive', async (t) => {
    const { scan } = await import(
        process.env.TAIGA_SCAN_URL ?? new URL('../../tools/angular/scan.mjs', import.meta.url)
    );
    for (const tag of ['a', 'label']) {
        const html = optionTemplate(false).replace(/<button([^>]+)>Lin<\/button>/, `<${tag}$1>Lin</${tag}>`);
        const result = compile(t, selectSource(html));
        assert.deepEqual(result.errors, []);
        const app = result.source.statements.find(ts.isClassDeclaration);
        const checker = result.compiler.getTemplateTypeChecker();
        const root = checker.getTemplate(app)[0];
        const field = root.children.find((node) => node.name === 'tui-textfield');
        const list = field.children.find((node) => node.tagName === 'tui-data-list').children[0];
        const bound = list.children.find((node) => node.name === tag);
        const directives = checker.getDirectivesOfNode(app, bound);
        assert.ok(directives.some(({ ref }) => ref.node.name.text === 'TuiOptionWithValue'), tag);
        const report = scan(result.directory);
        assert.equal(report.status, 'findings');
        assert.deepEqual(report.findings.map(({ id }) => id), ['TaigaSelectMissingOptionValue']);
    }
});

test('two consumers of the same option template resolve their own installed input contract', (t) => {
    const shared = mkdtempSync(join(fixture, 'shared-options-'));
    t.after(() => rmSync(shared, { recursive: true, force: true }));
    const template = join(shared, 'options.html');
    writeFileSync(template, '<button tuiOption new [value]="item">Ada</button>');
    for (const [app, option, required] of [
        [fixture, 'TuiOptionNew', true],
        [join(fixture, '../taiga-ui-v5'), 'TuiOption', false],
    ]) {
        const url = relative(app, template).replaceAll('\\', '/');
        const { compiler, errors, source } = compile(
            t,
            `
            import {Component} from '@angular/core';
            import {TuiDataList} from '@taiga-ui/core';
            @Component({imports: [TuiDataList], templateUrl: '../${url}'})
            export class Consumer { readonly item = 'Ada'; }
            `,
            app,
        );
        assert.deepEqual(errors, []);
        const component = source.statements.find(ts.isClassDeclaration);
        const checker = compiler.getTemplateTypeChecker();
        const [button] = checker.getTemplate(component);
        const directives = checker.getDirectivesOfNode(component, button);
        assert.ok(directives.some(({ ref }) => ref.node.name.text === option));
        const receiver = directives.find(({ ref }) => ref.node.name.text === 'TuiOptionWithValue');
        const [value] = receiver.inputs.getByBindingPropertyName('value');
        assert.equal(value.required, required);
    }
});

test('generated Select compiles against the installed exports', (t) => {
    const generated = recipes.get('select').source;
    const result = compile(t, generated);
    assert.deepEqual(result.errors, []);
    const app = result.source.statements.find(ts.isClassDeclaration);
    const directives = result.compiler.getTemplateTypeChecker().getUsedDirectives(app);
    const selectors = new Map(directives.map(({ ref, selector }) => [ref.node.name.text, selector]));
    assert.equal(
        selectors.get(v5 ? 'TuiDropdownContent' : 'TuiTextfieldDropdownDirective'),
        v5 ? 'ng-template[tuiDropdown]' : 'ng-template[tuiTextfieldDropdown]',
    );
});

test('installed control families compile with valid inputs and reject missing bindings', (t) => {
    const sample = controls;
    assert.deepEqual(compile(t, sample(false)).errors, []);
    const broken = compile(t, sample(true)).errors;
    for (const key of ['badName', 'badCity', 'badList', 'tuiDialog', 'badCell', 'value']) {
        assert.ok(
            broken.some((e) => e.message.includes(key)),
            JSON.stringify(broken),
        );
    }
});

test('installed public exports distinguish a Tree alias from a fabricated component', (t) => {
    const valid = "import {TuiTree as Tree} from '@taiga-ui/kit'; export {Tree};";
    assert.deepEqual(compile(t, valid).errors, []);
    const invalid = valid.replace('TuiTree', 'TuiTreeItemComponent');
    const errors = compile(t, invalid).errors;
    assert.ok(
        errors.some(
            ({ code, message }) => [2305, 2724].includes(code) && String(message).includes('TuiTreeItemComponent'),
        ),
    );
});

test('installed public exports resolve TuiButton through the canonical core entry', (t) => {
    const source = "import * as core from '@taiga-ui/core'; export const button = core.TuiButton;";
    const result = compile(t, source);
    assert.deepEqual(result.errors, []);
    const symbol = result.checker.getSymbolAtLocation(result.source.statements[0].moduleSpecifier);
    const entry = symbol.declarations[0].getSourceFile().fileName.replaceAll('\\', '/');
    assert.match(entry, /\/node_modules\/@taiga-ui\/core\//);
});

test('offline MCP button fixtures resolve direct and host inputs through installed declarations', (t) => {
    for (const major of [4, 5]) {
        const app = join(fixture, '../taiga-ui-v' + major);
        const original = readFileSync(join(app, 'mcp-smoke.ts'), 'utf8');
        const namespace = original.replace('{TuiButton}', '* as core').replace('[TuiButton]', '[core.TuiButton]');
        const control = original.replace('imports: [TuiButton]', 'imports: []');

        for (const contents of [original, namespace, control]) {
            const { compiler, errors, source } = compile(t, contents, app);
            assert.deepEqual(errors, []);
            const component = source.statements.find(ts.isClassDeclaration);
            const checker = compiler.getTemplateTypeChecker();
            const [button] = checker.getTemplate(component);
            const directives = checker.getDirectivesOfNode(component, button) ?? [];
            const owners = (name) =>
                directives
                    .filter(({ inputs }) => inputs.getByBindingPropertyName(name)?.length)
                    .map(({ ref }) => ref.node.name.text);
            assert.deepEqual(owners('size'), contents === control ? [] : ['TuiButton']);
            assert.deepEqual(owners('appearance'), contents === control ? [] : ['TuiAppearance']);
        }
    }
});

test('recipe registry compiles each distinct installed source without claiming runtime success', (t) => {
    const checked = new Set();
    for (const recipe of recipes.values()) {
        assert.match(recipe.taiga, /^[45]\./);
        assert.equal(recipe.recommended, false);
        if (checked.has(recipe.source)) continue;
        checked.add(recipe.source);
        assert.deepEqual(compile(t, recipe.source).errors, []);
    }
});

test('recipe registry bounds compiler repair and rejects cycles and unverified checks', (t) => {
    const check = (source) => compile(t, source).errors;
    const valid = recipes.get('button').source;
    const broken = valid.replace('tuiButton>', 'tuiButton [badInput]="true">');
    const result = validateRecipe(broken, check, (source, errors) => {
        assert.equal(errors[0].code, -998002);
        assert.ok(errors[0].location.line >= 0 && errors[0].location.character > 0);
        return source.replace(' [badInput]="true"', '');
    });
    assert.equal(result.compilation, 'pass');
    assert.equal(result.attempts, 1);
    assert.equal(result.status, 'partial');
    const errors = () => [{ code: 1, message: 'unchanged' }];
    assert.equal(validateRecipe(broken, errors, (s) => s).attempts, 0);
    assert.equal(validateRecipe(broken, errors, (s) => s + ' ').status, 'failed');
    assert.equal(validateRecipe(broken, () => null).status, 'blocked');
});

test('strict Angular accepts escaped core import spellings and still validates bindings', (t) => {
    const source = button('TuiButton', '<button tuiButton>Save</button>');
    for (const encoded of [
        source.replace('@angular/core', String.raw`@angular/\x63ore`),
        source.replace('import {Component}', String.raw`import {\u0043omponent}`),
        source.replace('import {Component}', 'import * as ng').replace('@Component(', String.raw`@ng.\u0043omponent(`),
        source.replace('@angular/core', '@angular/\\\ncore'),
    ]) {
        assert.deepEqual(compile(t, encoded).errors, []);
        expectError(
            compile(t, encoded.replace('tuiButton>', 'tuiButton [loading]="true">')).errors,
            -998002,
            /bind to 'loading'/,
        );
    }
});
