import {Component} from '@angular/core';
import {FormControl, ReactiveFormsModule} from '@angular/forms';
import {TuiTextfield} from '@taiga-ui/core';
import {TuiChevron, TuiDataListWrapper, TuiSelect} from '@taiga-ui/kit';

@Component({
    selector: 'app-person-select',
    standalone: true,
    imports: [
        ReactiveFormsModule,
        TuiTextfield,
        TuiSelect,
        TuiChevron,
        TuiDataListWrapper,
    ],
    template: `
        <tui-textfield tuiChevron>
            <input
                tuiSelect
                aria-label="Person"
                [formControl]="person"
            />
            <tui-data-list-wrapper
                *tuiTextfieldDropdown
                new
                [items]="items"
            />
        </tui-textfield>
    `,
})
export class PersonSelectComponent {
    readonly person = new FormControl<string | null>(null);
    readonly items = ['Ada', 'Lin'];
}
