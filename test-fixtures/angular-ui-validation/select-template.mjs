export function selectTemplate({ dropdown = true, includeNew = true } = {}) {
    const options = dropdown
        ? `<tui-data-list-wrapper *tuiTextfieldDropdown${includeNew ? ' new' : ''} [items]="items" />`
        : '';

    return `<tui-root><tui-textfield tuiChevron>
            <input tuiSelect aria-label="Person" [formControl]="person" />
            ${options}
        </tui-textfield><output>{{ person.value }}</output></tui-root>`;
}
