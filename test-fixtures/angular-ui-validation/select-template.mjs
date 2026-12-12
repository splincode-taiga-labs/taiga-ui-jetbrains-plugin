export function selectTemplate({ dropdown = true, includeNew = true } = {}) {
    const options = dropdown
        ? `<tui-data-list-wrapper *tuiTextfieldDropdown${includeNew ? ' new' : ''} [items]="items" />`
        : '';

    return field(options);
}

function field(options) {
    return `<tui-root><tui-textfield tuiChevron>
            <input tuiSelect aria-label="Person" [formControl]="person" />
            ${options}
        </tui-textfield><output>{{ person.value }}</output></tui-root>`;
}

export function optionTemplate(includeValue) {
    return field(`<tui-data-list *tuiTextfieldDropdown>
            <button tuiOption new${includeValue ? ' [value]="items[0]"' : ''}>Ada</button>
            <button tuiOption new [value]="items[1]">Lin</button>
        </tui-data-list>`);
}
