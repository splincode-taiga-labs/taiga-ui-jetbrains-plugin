import '@angular/compiler';
import {
    Component,
    computed,
    Directive,
    DestroyRef,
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
import { TuiButton, TuiRoot, TuiTextfield, TuiWithAppearance } from '@taiga-ui/core';
import { provideEventPlugins } from '@taiga-ui/event-plugins';
import { TuiButtonLoading, TuiChevron, TuiDataListWrapper, TuiSelect } from '@taiga-ui/kit';
import { Observable, Subject } from 'rxjs';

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

async function mount(scenario: 'button' | 'output' | 'select' | 'signal' | 'lifetime' | 'numbers', correct: boolean) {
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
    const dropdown = correct ? '<tui-data-list-wrapper *tuiTextfieldDropdown new [items]="items" />' : '';
    const templates = {
        button,
        output: `<button emitsValue (${correct ? 'saved' : 'typo'})="value = $event">Save</button>`,
        select: `<tui-root><tui-textfield tuiChevron>
            <input tuiSelect aria-label="Person" [formControl]="person" />
            ${dropdown}
        </tui-textfield><output>{{ person.value }}</output></tui-root>`,
        signal: '<button (click)="add()">Add</button><output>{{ count() }}</output>',
        lifetime: '',
        numbers: '',
    };

    class Fixture {
        readonly destroyRef = inject(DestroyRef);
        readonly person = new FormControl<string | null>(null);
        readonly items = ['Ada', 'Lin'];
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
                button: correct ? [TuiButton, TuiButtonLoading] : [],
                output: [EmitsValue],
                select: [ReactiveFormsModule, TuiRoot, TuiTextfield, TuiSelect, TuiChevron, TuiDataListWrapper],
                signal: [],
                lifetime: [],
                numbers: [],
            }[scenario],
            template: templates[scenario],
        })(Fixture) ?? Fixture;

    TestBed.configureTestingModule({ providers: [provideEventPlugins()] });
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

Object.assign(window, { mount });
