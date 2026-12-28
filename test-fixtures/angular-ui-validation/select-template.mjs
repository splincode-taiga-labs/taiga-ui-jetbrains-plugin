import core from './node_modules/@taiga-ui/core/package.json' with { type: 'json' };

export const v5 = core.version.startsWith('5.');
const dropdownDirective = v5 ? '*tuiDropdown' : '*tuiTextfieldDropdown';
const option = v5 ? 'tuiOption' : 'tuiOption new';

export function selectTemplate({ dropdown = true, includeNew = true, explicit = false } = {}) {
    const marker = includeNew && !v5 ? ' new' : '';
    const options = !dropdown
        ? ''
        : explicit
          ? `<ng-template ${dropdownDirective.slice(1)}><tui-data-list-wrapper${marker} [items]="items" /></ng-template>`
          : `<tui-data-list-wrapper ${dropdownDirective}${marker} [items]="items" />`;

    return field(options);
}

function field(options) {
    return `<tui-root><tui-textfield tuiChevron>
            <input tuiSelect aria-label="Person" [formControl]="person" />
            ${options}
        </tui-textfield><output>{{ person.value }}</output></tui-root>`;
}

export function optionTemplate(includeValue) {
    return field(`<tui-data-list ${dropdownDirective}>
            <button ${option}${includeValue ? ' [value]="items[0]"' : ''}>Ada</button>
            <button ${option} [value]="items[1]">Lin</button>
        </tui-data-list>`);
}
