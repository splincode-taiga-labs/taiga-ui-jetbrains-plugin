import '@angular/compiler';
import { tuiWebMcpReadTool } from '@taiga-ui-labs/webmcp';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import {
    Component,
    computed,
    Directive,
    DestroyRef,
    declareExperimentalWebMcpTool,
    EventEmitter,
    inject,
    Output,
    signal,
    type Type,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { getTestBed, TestBed } from '@angular/core/testing';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { BrowserTestingModule, platformBrowserTesting } from '@angular/platform-browser/testing';
import { By } from '@angular/platform-browser';
import { TuiTable } from '@taiga-ui/addon-table';
import * as core from '@taiga-ui/core';
import { TuiButton, TuiDialog, TuiDataList, TuiRoot, TuiTextfield, TuiWithAppearance } from '@taiga-ui/core';
import { provideEventPlugins } from '@taiga-ui/event-plugins';
import { TuiButtonLoading, TuiChevron, TuiInputChip, TuiComboBox, TuiTree, TuiDataListWrapper, TuiSelect } from '@taiga-ui/kit';
import { PersonSelectComponent } from 'generated-select';
import { DialogFocusCompatibilityExample } from 'dialog-compatibility-recipe';
import { Observable, Subject } from 'rxjs';
import { optionTemplate, selectTemplate } from './select-template.mjs';

getTestBed().initTestEnvironment(BrowserTestingModule, platformBrowserTesting(), {
    errorOnUnknownElements: true,
    errorOnUnknownProperties: true,
});

@Directive({ selector: '[emitsValue]' })
class EmitsValue {
    @Output() readonly saved = new EventEmitter<number>();
}

function validateNumber(value: number, finite: boolean): boolean {
    return (!finite || Number.isFinite(value)) && !(value < 0 || value > 10);
}

async function mount(
    scenario: 'accessible' | 'button' | 'output' | 'select' | 'select-explicit' | 'option' | 'signal' | 'lifetime' | 'numbers',
    correct: boolean,
    includeNew = true,
    attributeNew?: boolean,
    exposeRead = false,
) {
    TestBed.resetTestingModule();
    const updates = new Subject<number>();
    let delivered = 0;
    let teardowns = 0;
    const source = new Observable<number>((subscriber) => {
        const subscription = updates.subscribe(subscriber);
        return () => {
            subscription.unsubscribe();
            teardowns++;
        };
    });
    const button = correct ? '<button tuiButton [loading]="true">Save</button>' : '<button tuiButton>Save</button>';
    const templates = {
        accessible: `
            <button tuiIconButton iconStart="@tui.eye" ${correct ? 'aria-label="Show"' : ''}></button>
            <span id="person-label">Person</span>
            ${selectTemplate().replace('aria-label="Person"', correct ? 'aria-labelledby="person-label"' : '')}
        `,
        button,
        output: `<button emitsValue (${correct ? 'saved' : 'typo'})="value = $event">Save</button>`,
        select:
            attributeNew === undefined
                ? selectTemplate({ dropdown: correct, includeNew })
                : selectTemplate({ dropdown: correct }).replace(' new ', ' [attr.new]="flag ? true : null" '),
        'select-explicit': selectTemplate({dropdown: correct, includeNew, explicit: true}),
        option: optionTemplate(correct),
        signal: '<button (click)="add()">Add</button><output>{{ count() }}</output>',
        lifetime: '',
        numbers: '',
    };

    class Fixture {
        constructor() {
            if (scenario === 'option' && exposeRead) {
                void declareExperimentalWebMcpTool(tuiWebMcpReadTool({
                    name: 'readSelection',
                    description: 'Read the current selection',
                    read: () => ({ selected: this.person.value === 'Ada', privateValue: this.person.value }),
                }));
            }
        }

        readonly destroyRef = inject(DestroyRef);
        readonly person = new FormControl<string | null>(null);
        readonly items = ['Ada', 'Lin'];
        readonly flag = attributeNew;
        readonly selected = signal<string[]>([]);
        readonly count = computed(() => this.selected().length);
        value: unknown;

        add(): void {
            if (correct) {
                this.selected.update((items) => [...items, 'Ada']);
            } else {
                this.selected().push('Ada');
            }
        }
    }

    const component =
        Component({
            imports: {
                accessible: [
                    ReactiveFormsModule,
                    TuiRoot,
                    TuiButton,
                    TuiTextfield,
                    TuiSelect,
                    TuiChevron,
                    TuiDataListWrapper,
                ],
                button: correct ? [TuiButton, TuiButtonLoading] : [],
                output: [EmitsValue],
                select: [ReactiveFormsModule, TuiRoot, TuiTextfield, TuiSelect, TuiChevron, TuiDataListWrapper],
                'select-explicit': [ReactiveFormsModule, TuiRoot, TuiTextfield, TuiSelect, TuiChevron, TuiDataListWrapper],
                option: [ReactiveFormsModule, TuiRoot, TuiTextfield, TuiSelect, TuiChevron, TuiDataList],
                signal: [],
                lifetime: [],
                numbers: [],
            }[scenario],
            template: templates[scenario],
        })(Fixture) ?? Fixture;

    TestBed.configureTestingModule({
        providers: ['provideTaiga' in core ? core.provideTaiga() : provideEventPlugins()],
    });
    const fixture = TestBed.createComponent(component);
    fixture.detectChanges();
    await fixture.whenStable();

    const inScope = (token: Type<unknown>) => Boolean(fixture.debugElement.query(By.directive(token)));
    return {
        button: () => [inScope(TuiButton), inScope(TuiButtonLoading), inScope(TuiWithAppearance)],
        output: () => {
            fixture.debugElement.query(By.directive(EmitsValue)).injector.get(EmitsValue).saved.emit(7);
            return fixture.componentInstance.value ?? null;
        },
        lifecycle: (bind: boolean) => {
            const untilDestroyed = bind
                ? takeUntilDestroyed(fixture.componentInstance.destroyRef)
                : takeUntilDestroyed();
            source.pipe(untilDestroyed).subscribe((value) => (delivered += value));
        },
        teardown: () => {
            const stream = correct ? source.pipe(takeUntilDestroyed(fixture.componentInstance.destroyRef)) : source;
            const subscription = stream.subscribe((value) => (delivered += value));
            updates.next(1);
            fixture.destroy();
            updates.next(2);
            const result = { delivered, teardowns };
            subscription.unsubscribe();
            return result;
        },
        numbers: () => [NaN, Infinity, -Infinity, -1, 0, 10, 11].map((value) => validateNumber(value, correct)),
    };
}

async function mountPerson() {
    @Component({
        imports: [TuiRoot, PersonSelectComponent],
        template: '<tui-root><app-person-select #select /><output>{{ select.person.value }}</output></tui-root>',
    })
    class Host {}
    TestBed.configureTestingModule({
        providers: ['provideTaiga' in core ? core.provideTaiga() : provideEventPlugins()],
    });
    const fixture = TestBed.createComponent(Host);
    fixture.detectChanges();
    await fixture.whenStable();
}

Object.assign(window, { mount, mountPerson });

async function mountControls() {
    TestBed.resetTestingModule();
    const dropdown = 'TuiInput' in core ? '*tuiDropdown' : '*tuiTextfieldDropdown new';
    const host = Component({
        imports: [
            TuiRoot,
            TuiDialog,
            TuiTable,
            TuiTree,
            TuiTextfield,
            ...('TuiInput' in core ? [core.TuiInput] : []),
            TuiComboBox,
            TuiInputChip,
            TuiDataListWrapper,
            ReactiveFormsModule,
        ],
        template: `<tui-root>
            <tui-textfield><input ${'TuiInput' in core ? 'tuiInput' : 'tuiTextfield'} aria-label="Name" [formControl]="name"/></tui-textfield>
            <tui-textfield><input tuiComboBox aria-label="City" [formControl]="city"/>
                <tui-data-list-wrapper ${dropdown} [items]="items"/>
            </tui-textfield>
            <tui-textfield multi><input tuiInputChip aria-label="People" [formControl]="people"/><tui-data-list-wrapper ${dropdown} [items]="items" /></tui-textfield>
            <button type="button" (click)="open.set(true)">Open settings</button>
            <ng-template [tuiDialog]="open()" (tuiDialogChange)="open.set($event)">
                <button type="button" (click)="open.set(false)">Done</button>
            </ng-template>
            <table tuiTable><tbody tuiTbody><tr tuiTr><td tuiTd>Ada</td></tr></tbody></table>
            <tui-tree [tuiTreeController]="false" [map]="map" value="Parent" [childrenHandler]="children"/>
            <output id="city">{{city.value}}</output><output id="people">{{people.value}}</output>
        </tui-root>`,
    })(
        class Controls {
            readonly name = new FormControl('');
            readonly map = new Map();
            readonly children = (value: string) => (value === 'Parent' ? this.items : []);
            readonly city = new FormControl('');
            readonly items = ['Paris', 'Rome'];
            readonly people = new FormControl<string[]>([]);
            readonly open = signal(false);
        },
    );
    TestBed.configureTestingModule({ providers: [provideNoopAnimations(), 'provideTaiga' in core ? core.provideTaiga() : provideEventPlugins()] });
    const fixture = TestBed.createComponent(host);
    fixture.detectChanges();
    await fixture.whenStable();
}
Object.assign(window, { mountControls });

async function mountDialogCompatibility() {
    TestBed.resetTestingModule();
    @Component({
        imports: [TuiRoot, DialogFocusCompatibilityExample],
        template: '<tui-root><app-dialog-focus-compat contentId="settings-content" /></tui-root>',
    })
    class Host {}
    TestBed.configureTestingModule({
        providers: [provideNoopAnimations(), 'provideTaiga' in core ? core.provideTaiga() : provideEventPlugins()],
    });
    const fixture = TestBed.createComponent(Host);
    fixture.detectChanges();
    await fixture.whenStable();
}
Object.assign(window, { mountDialogCompatibility });

async function mountMulti(template: string) {
    TestBed.resetTestingModule();
    const host = Component({
        imports: [TuiRoot, TuiTextfield, TuiInputChip, ReactiveFormsModule],
        template: '<tui-root>' + template + '</tui-root>',
    })(
        class Multi {
            readonly people = new FormControl<string[]>(['Ada']);
        },
    );
    TestBed.configureTestingModule({
        providers: ['provideTaiga' in core ? core.provideTaiga() : provideEventPlugins()],
    });
    const fixture = TestBed.createComponent(host);
    fixture.detectChanges();
    await fixture.whenStable();
}
Object.assign(window, { mountMulti });
