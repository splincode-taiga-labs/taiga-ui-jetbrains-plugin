import {
    BindingType,
    createCssSelectorFromNode,
    CssSelector,
    parseTemplate,
    SelectorMatcher,
    TmplAstBoundText,
    TmplAstElement,
    TmplAstLetDeclaration,
    TmplAstTemplate,
    TmplAstText,
} from '@angular/compiler';

const attributes = (n) => [...n.attributes, ...n.inputs];
// Attribute/class/style bindings decorate the DOM; they are not component inputs.
const propertyInput = (a, key) => a?.name === key && [BindingType.Property, BindingType.TwoWay].includes(a.type);
const hasInput = (n, key) => n.attributes.some((a) => a.name === key) || n.inputs.some((a) => propertyInput(a, key));
// Use Angular's selector evidence for directive/component marker presence.
const hasMarker = (n, key) => createCssSelectorFromNode(n).attrs.some((a, i) => i % 2 === 0 && a === key);
const plain = (n, key) => n.attributes.some((a) => a.name === key && a.value === '');
const elements = (n) => n.children.filter((c) => c instanceof TmplAstElement || c instanceof TmplAstTemplate);
const transparentContainer = (n) =>
    n instanceof TmplAstElement &&
    n.name === 'ng-container' &&
    !attributes(n).length &&
    !n.outputs.length &&
    !n.references.length;

const hasTableBodyHost = (contract) =>
    contract?.metadata.hostDirectives?.some((host) => host.directive?.split('.').at(-1) === 'TuiTableTbodyDirective');

const controls = new Map([
    ['tuiInput', 'Input'],
    ['tuiTextfield', 'Input'],
    ['tuiComboBox', 'ComboBox'],
    ['tuiMultiSelect', 'MultiSelect'],
    ['tuiInputChip', 'MultiSelect'],
    ['tuiSelect', 'Select'],
]);

export function inspect(text, inline, scope, report, skip) {
    const tree = parseTemplate(text, 'template', {escapedString: inline, preserveLineEndings: true});
    if (tree.errors?.length) return skip('malformed_template');
    const lookup = (name) => scope.find((c) => c.symbol === name);
    const field = lookup('TuiTextfieldComponent');
    const controlMatchers = new Map();
    function controlContract(node, name) {
        const key = node.name + '[' + name + ']';
        if (!controlMatchers.has(key)) {
            const matcher = new SelectorMatcher();
            for (const contract of scope) {
                if (!contract.selector.includes(key)) continue;
                // Keep the existing supported control family, but match its full
                // selector through Angular, including any :not() restrictions.
                const selectors = CssSelector.parse(contract.selector).filter(
                    (selector) =>
                        selector.element === node.name &&
                        selector.attrs.length === 2 &&
                        selector.attrs[0] === name &&
                        selector.attrs[1] === '' &&
                        !selector.classNames.length,
                );
                matcher.addSelectables(selectors, contract);
            }
            controlMatchers.set(key, matcher);
        }
        let match;
        controlMatchers.get(key).match(createCssSelectorFromNode(node), (_, contract) => {
            match ??= contract;
        });
        return match;
    }
    function multiEdit(owner, node, contract) {
        const tag = '<tui-textfield>';
        const start = owner.startSourceSpan.start.offset;
        if (
            field?.selector !== 'tui-textfield:not([multi])' ||
            lookup('TuiTextfieldMultiComponent')?.selector !== 'tui-textfield[multi]' ||
            contract.symbol !== 'TuiInputChipDirective' ||
            contract.selector !== 'input[tuiInputChip]' ||
            owner.startSourceSpan.end.offset !== start + tag.length ||
            !text.startsWith(tag, start) ||
            text.slice(start + tag.length, node.startSourceSpan.start.offset).trim() ||
            owner.children.length !== 1 ||
            owner.children[0] !== node ||
            node.outputs.length ||
            node.references.length ||
            !attributes(node).every((a) =>
                ['tuiInputChip', 'formControl', 'formControlName', 'aria-label', 'id', 'placeholder'].includes(a.name),
            )
        )
            return;
        return {offset: start + tag.length - 1, insert: ' multi'};
    }

    function explicitSelectDropdown(node, owner) {
        if (
            !(node instanceof TmplAstTemplate) ||
            node.tagName !== 'ng-template' ||
            owner?.name !== 'tui-textfield' ||
            hasMarker(owner, 'multi') ||
            field?.selector !== 'tui-textfield:not([multi])' ||
            lookup('TuiTextfieldDropdownDirective')?.selector !== 'ng-template[tuiTextfieldDropdown]' ||
            lookup('TuiDropdownContent') ||
            node.templateAttrs.length ||
            node.attributes.length !== 1 ||
            !plain(node, 'tuiTextfieldDropdown') ||
            node.inputs.length ||
            node.outputs.length ||
            node.references.length ||
            node.variables.length
        )
            return;
        const wrapper = lookup('TuiDataListWrapperComponent');
        const children = node.children.filter((child) => !(child instanceof TmplAstText && !child.value.trim()));
        const [list] = children;
        const select = elements(owner).filter(
            (child) =>
                child instanceof TmplAstElement &&
                child.name === 'input' &&
                plain(child, 'tuiSelect') &&
                controlContract(child, 'tuiSelect'),
        );
        if (
            wrapper?.selector !== 'tui-data-list-wrapper:not([labels]), tui-data-list-wrapper:not([labels])[new]' ||
            !wrapper.inputs.some((input) => input.alias === 'items') ||
            children.length !== 1 ||
            !(list instanceof TmplAstElement) ||
            list.name !== 'tui-data-list-wrapper' ||
            list.outputs.length ||
            list.references.length ||
            !list.inputs.some((input) => propertyInput(input, 'items')) ||
            attributes(list).length > 2 ||
            !attributes(list).every(
                (attr) =>
                    propertyInput(attr, 'items') ||
                    (attr.name === 'new' && (plain(list, 'new') || attr.type === BindingType.Attribute)),
            ) ||
            select.length !== 1 ||
            !elements(owner).every(
                (child) =>
                    child === node ||
                    child === select[0] ||
                    (child instanceof TmplAstElement &&
                        child.name === 'label' &&
                        child.children.every(
                            (text) => text instanceof TmplAstText || text instanceof TmplAstBoundText,
                        )),
            )
        )
            return;
        return node.attributes[0];
    }

    function dropdown(owner, kind) {
        if (!field || !owner || owner.name !== 'tui-textfield') return;
        const children = elements(owner);
        const legacy = lookup('TuiTextfieldDropdownDirective');
        const modern = lookup('TuiDropdownContent');
        if (Boolean(legacy) === Boolean(modern)) return;
        const dropdownMarker = legacy ? 'tuiTextfieldDropdown' : 'tuiDropdown';
        const template = children.find(
            (n) =>
                (n instanceof TmplAstTemplate &&
                    n.templateAttrs.length === 1 &&
                    n.templateAttrs[0].name === dropdownMarker) ||
                (kind === 'Select' && explicitSelectDropdown(n, owner)),
        );
        // Structural directives, like control-flow blocks, can alter the
        // owner's visible children. Only the known dropdown template itself
        // is part of the proven static shape.
        if (
            owner.children.some(
                (node) =>
                    (node instanceof TmplAstTemplate && node !== template) ||
                    !(
                        node instanceof TmplAstElement ||
                        node instanceof TmplAstTemplate ||
                        node instanceof TmplAstText ||
                        node instanceof TmplAstBoundText ||
                        node instanceof TmplAstLetDeclaration
                    ),
            )
        ) {
            skip('dynamic_dropdown_owner');
            return;
        }
        const explicit = explicitSelectDropdown(template, owner);
        const marker = template?.templateAttrs[0] ?? explicit;
        const list = explicit ? elements(template)[0] : template?.children[0];
        if (!marker || !(list instanceof TmplAstElement)) return;
        const select = children.find((n) => n instanceof TmplAstElement && n.name === 'input' && plain(n, 'tuiSelect'));
        const staticSelectOwner =
            kind === 'Select' &&
            legacy &&
            list.name === 'tui-data-list-wrapper' &&
            select &&
            attributes(select).filter((a) => controls.has(a.name)).length === 1 &&
            children.every(
                (n) =>
                    n === select ||
                    n === template ||
                    (n instanceof TmplAstElement &&
                        n.name === 'label' &&
                        n.children.every((c) => c instanceof TmplAstText || c instanceof TmplAstBoundText)),
            );
        if (children.length !== 2 && !staticSelectOwner) return;
        const wrapper = lookup('TuiDataListWrapperComponent');
        if (
            kind === 'Select' &&
            legacy &&
            list.name === 'tui-data-list-wrapper' &&
            wrapper?.inputs.some((i) => i.alias === 'items') &&
            list.inputs.some((a) => a.name === 'items' && !propertyInput(a, 'items'))
        ) {
            skip('dynamic_select_items');
            return;
        }
        const boundNew = list.inputs.find((a) => a.name === 'new' && a.type === BindingType.Attribute);
        if (
            kind === 'Select' &&
            legacy &&
            list.name === 'tui-data-list-wrapper' &&
            boundNew &&
            !list.attributes.some((a) => a.name === 'new')
        ) {
            if (
                wrapper?.selector !== 'tui-data-list-wrapper:not([labels]), tui-data-list-wrapper:not([labels])[new]' ||
                !wrapper.inputs.some((i) => i.alias === 'items') ||
                attributes(list).length !== 2 ||
                !list.inputs.some((i) => propertyInput(i, 'items')) ||
                list.outputs.length ||
                list.references.length
            ) {
                skip('dynamic_select_new');
                return;
            }
            report(
                'TaigaSelectMissingNew',
                boundNew.sourceSpan,
                'Select requires a static new marker; an attribute binding cannot activate the option mode.',
                wrapper,
            );
            return;
        }
        if (
            staticSelectOwner &&
            wrapper?.selector === 'tui-data-list-wrapper:not([labels]), tui-data-list-wrapper:not([labels])[new]' &&
            wrapper.inputs.some((i) => i.alias === 'items') &&
            attributes(list).length === 1 &&
            propertyInput(list.inputs[0], 'items') &&
            !list.outputs.length &&
            !list.references.length &&
            marker.sourceSpan.toString() === marker.name &&
            (explicit ||
                (text[marker.sourceSpan.start.offset - 1] === '*' &&
                    !text.slice(marker.sourceSpan.end.offset).trimStart().startsWith('=')))
        ) {
            const edit =
                !explicit &&
                children.length === 2 &&
                !attributes(owner).length &&
                !owner.outputs.length &&
                !owner.references.length &&
                !select.outputs.length &&
                !select.references.length &&
                attributes(select).every((a) =>
                    ['tuiSelect', 'formControl', 'formControlName', 'aria-label', 'id', 'placeholder'].includes(a.name),
                )
                    ? {offset: marker.sourceSpan.end.offset, insert: ' new'}
                    : undefined;
            report(
                'TaigaSelectMissingNew',
                marker.sourceSpan,
                'Add new to the Select dropdown wrapper.',
                wrapper,
                edit,
            );
        }
        const valueOption = lookup('TuiOptionWithValue');
        if (list.name !== 'tui-data-list' || !lookup('TuiDataListComponent') || !valueOption) return;
        const option = lookup(legacy ? 'TuiOptionNew' : 'TuiOption');
        const selectors = CssSelector.parse(valueOption.selector);
        const count = legacy ? 2 : 1;
        if (!option) return;
        // A bare ng-container does not create a DOM or component boundary.
        // Other nested lists and control flow are outside the verified sibling set.
        const options = [];
        const inert = (node) =>
            node instanceof TmplAstText || node instanceof TmplAstBoundText || node instanceof TmplAstLetDeclaration;
        const nestedSelection = (nodes) =>
            nodes.some((node) =>
                node instanceof TmplAstElement
                    ? hasMarker(node, 'tuiOption') || nestedSelection(node.children)
                    : !inert(node),
            );
        function collectOptions(nodes) {
            for (const node of nodes) {
                if (transparentContainer(node)) {
                    collectOptions(node.children);
                } else if (node instanceof TmplAstElement) {
                    if (
                        selectors.some((selector) => selector.element === node.name) &&
                        plain(node, 'tuiOption') &&
                        (!legacy || plain(node, 'new')) &&
                        !node.outputs.length
                    ) {
                        options.push(node);
                    } else if (!hasMarker(node, 'tuiOption') && nestedSelection(node.children)) {
                        skip('dynamic_option_list');
                    }
                } else if (!inert(node)) {
                    skip('dynamic_option_list');
                }
            }
        }
        collectOptions(list.children);
        if (options.some((b) => b.inputs.some((i) => i.name === 'value' && !propertyInput(i, 'value'))))
            skip('dynamic_option_value');
        // A static input or property binding establishes the sibling's selection mode,
        // even when unrelated attributes (e.g. disabled) decorate the option.
        const valueMatcher = new SelectorMatcher();
        valueMatcher.addSelectables(selectors, true);
        if (
            !options.some((b) => {
                if (!hasInput(b, 'value')) return false;
                let matches = false;
                valueMatcher.match(createCssSelectorFromNode(b), () => {
                    matches = true;
                });
                return matches;
            })
        )
            return;
        for (const b of options.filter(
            (b) => b.name === 'button' && !elements(b).length && attributes(b).length === count,
        )) {
            report(
                'Taiga' + kind + 'MissingOptionValue',
                b.attributes.find((a) => a.name === 'tuiOption').sourceSpan,
                'Bind the option value to its item.',
                option,
            );
        }
    }

    const projected = (parents) =>
        parents.some(
            (p) =>
                p.name.includes('-') &&
                !transparentContainer(p) &&
                !['tui-root', 'tui-data-list', 'tui-textfield', 'tui-tree', 'tui-tree-item'].includes(p.name),
        );

    function walk(nodes, parents = []) {
        for (const node of nodes) {
            if (node instanceof TmplAstTemplate) {
                if (node.templateAttrs.some((a) => a.name === 'tuiDialog')) skip('dialog_runtime');
                const cell =
                    node.templateAttrs.find((a) => a.name === 'tuiCell') ??
                    (node.tagName === 'ng-template'
                        ? (node.attributes.find((a) => a.name === 'tuiCell') ??
                          node.inputs.find((a) => propertyInput(a, 'tuiCell')))
                        : undefined);
                if (cell) {
                    const contract = lookup('TuiTableCell');
                    const table = parents.findLast((p) => p.name === 'table');
                    const row = parents.findLast((p) => !transparentContainer(p));
                    // Static tuiTd cells render directly; tuiCell templates are rendered by tuiTr.
                    if (projected(parents)) skip('projection');
                    else if (
                        contract?.selector !== 'ng-template[tuiCell]' ||
                        lookup('TuiTableTr')?.selector !== 'tr[tuiTr]' ||
                        !lookup('TuiTableDirective') ||
                        !table ||
                        !hasMarker(table, 'tuiTable') ||
                        row?.name !== 'tr'
                    ) {
                        skip('unknown_table');
                    } else if (!hasMarker(row, 'tuiTr') && node.references.length) {
                        // A referenced template may be rendered by an explicit outlet.
                        skip('dynamic_table');
                    } else if (!hasMarker(row, 'tuiTr')) {
                        report(
                            'TaigaTableContext',
                            cell.sourceSpan,
                            'Use tuiTr to render tuiCell templates.',
                            contract,
                        );
                    }
                }
                if (node.templateAttrs.length || cell || explicitSelectDropdown(node, parents.at(-1)))
                    walk(node.children, parents);
                else skip('projected_template');
                continue;
            }
            if (!(node instanceof TmplAstElement)) {
                for (const key of ['children', 'branches', 'cases', 'groups', 'blocks'])
                    if (Array.isArray(node[key])) walk(node[key], parents);
                for (const key of ['empty', 'placeholder', 'loading', 'error'])
                    if (node[key]?.children) walk(node[key].children, parents);
                continue;
            }
            const parent = parents.at(-1);
            if (projected(parents)) {
                if (node.name.startsWith('tui-') || attributes(node).some((a) => a.name.startsWith('tui')))
                    skip('projection');
                else walk(node.children, [...parents, node]);
                continue;
            }
            for (const attr of attributes(node)) {
                const kind = controls.get(attr.name);
                if (kind && ['input', 'select'].includes(node.name)) {
                    const contract = plain(node, attr.name) && controlContract(node, attr.name);
                    if (!contract) {
                        skip('unresolved_control');
                        continue;
                    }
                    // Chip injection crosses bare ng-container nodes. A structural
                    // ng-container can have no AST attributes despite its microsyntax.
                    const chipOwner =
                        contract.symbol === 'TuiInputChipDirective' &&
                        parent?.name === 'ng-container' &&
                        parents.findLast(
                            (p) =>
                                !transparentContainer(p) || !/^<ng-container\s*>$/.test(p.startSourceSpan.toString()),
                        );
                    const owner = chipOwner?.name === 'tui-textfield' ? chipOwner : parent;
                    if (!owner || owner.name === 'ng-container') {
                        skip('unknown_owner');
                        continue;
                    }
                    if (owner.name !== 'tui-textfield' && !parents.some((p) => p.name === 'tui-textfield')) {
                        report(
                            'Taiga' + kind + 'Textfield',
                            attr.sourceSpan,
                            'Check the missing tui-textfield owner.',
                            contract,
                        );
                    } else if (
                        kind === 'MultiSelect' &&
                        owner.name === 'tui-textfield' &&
                        !hasMarker(owner, 'multi') &&
                        lookup('TuiTextfieldMultiComponent')
                    ) {
                        report(
                            'TaigaMultiSelectMulti',
                            attr.sourceSpan,
                            'Use a multi textfield for this control.',
                            contract,
                            multiEdit(owner, node, contract),
                        );
                    } else if (kind !== 'Input') dropdown(owner, kind);
                }
                if (attr.name === 'tuiDialog' && !plain(node, 'tuiDialog')) {
                    skip('dynamic_dialog');
                    continue;
                }
                if (attr.name === 'tuiDialog') {
                    const dialog = lookup('TuiDialog');
                    if (dialog?.selector !== 'ng-template[tuiDialog]') {
                        skip('unknown_dialog');
                        continue;
                    }
                    report(
                        'TaigaDialogTemplate',
                        attr.sourceSpan,
                        'Declare the dialog content on ng-template or use *tuiDialog.',
                        dialog,
                    );
                }
                if (['tuiTr', 'tuiTd'].includes(attr.name)) {
                    if (!plain(node, attr.name)) {
                        skip('dynamic_table');
                        continue;
                    }
                    const row = attr.name === 'tuiTr';
                    const contract = lookup(row ? 'TuiTableTr' : 'TuiTableTd');
                    const table = parents.findLast((p) => p.name === 'table');
                    const tableParent = parents.findLast((p) => !transparentContainer(p));
                    const body = lookup('TuiTableTbody');
                    const expand = lookup('TuiTableExpand');
                    const expandableBody =
                        tableParent?.name === 'tbody' &&
                        hasMarker(tableParent, 'tuiTableExpand') &&
                        expand?.selector.split(',').some((selector) => selector.trim() === 'tbody[tuiTableExpand]') &&
                        hasTableBodyHost(body) &&
                        hasTableBodyHost(expand);
                    if (!contract || !table || !hasMarker(table, 'tuiTable') || !lookup('TuiTableDirective')) {
                        skip('unknown_table');
                        continue;
                    }
                    if (
                        !contract.selector
                            .split(',')
                            .map((s) => s.trim())
                            .includes(node.name + '[' + attr.name + ']') ||
                        (row &&
                            body &&
                            (['table', 'thead', 'tfoot'].includes(tableParent?.name) ||
                                (tableParent?.name === 'tbody' &&
                                    !hasMarker(tableParent, 'tuiTbody') &&
                                    !expandableBody)))
                    ) {
                        report(
                            'TaigaTableContext',
                            attr.sourceSpan,
                            'Check the tuiTbody, tuiTr and tuiTd context.',
                            contract,
                        );
                    }
                }
            }
            if (node.name === 'tui-tree') {
                const contract = lookup('TuiTreeComponent');
                if (!contract) skip('unknown_tree');
                for (const input of contract?.inputs ?? [])
                    if (input.required && !hasInput(node, input.alias)) {
                        report(
                            'TaigaTreeRequiredInput',
                            node.startSourceSpan,
                            'Bind required tree input ' + input.alias + '.',
                            contract,
                        );
                    }
            }
            walk(node.children, [...parents, node]);
        }
    }
    walk(tree.nodes);
}
