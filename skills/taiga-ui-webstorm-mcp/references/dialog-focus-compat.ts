import {Component, DestroyRef, inject, Input, signal} from '@angular/core';
import {TuiDialog} from '@taiga-ui/core';

// A single-dialog application example for deployments with reproduced focus loss.
// Install inside the application's existing TuiRoot. Do not modify the portal DOM.
@Component({
    selector: 'app-dialog-focus-compat',
    imports: [TuiDialog],
    template: `
        <button
            #opener
            type="button"
            (click)="show(opener)"
        >
            Open settings
        </button>
        <ng-template
            [tuiDialog]="open()"
            [tuiDialogOptions]="{label: 'Settings'}"
            (tuiDialogChange)="setOpen($event)"
        >
            <section [id]="contentId">
                <button
                    type="button"
                    (click)="setOpen(false)"
                >
                    Done
                </button>
            </section>
        </ng-template>
    `,
})
export class DialogFocusCompatibilityExample {
    // The application supplies a unique DOM id per instance.
    protected readonly open = signal(false);
    @Input({required: true}) contentId!: string;

    private opener?: HTMLButtonElement;
    private stop?: () => void;

    constructor() {
        inject(DestroyRef).onDestroy(() => this.stop?.());
    }

    protected show(opener: HTMLButtonElement): void {
        this.stop?.();
        this.opener = opener;
        this.open.set(true);
    }

    protected setOpen(open: boolean): void {
        if (!open && this.open() && this.opener) {
            const opener = this.opener;
            const content = opener.ownerDocument.getElementById(this.contentId);

            this.stop?.();
            this.stop = restoreFocusAfterClose(opener, content, () => {
                this.stop = undefined;
            });
            this.opener = undefined;
        }

        this.open.set(open);
    }
}

function restoreFocusAfterClose(
    opener: HTMLButtonElement,
    content: HTMLElement | null,
    onStop: () => void,
): (() => void) | undefined {
    const document = opener.ownerDocument;
    const root = opener.closest('tui-root');
    const Observer = document.defaultView?.MutationObserver;
    const dialog = content?.closest('[role="dialog"]') ?? content;

    if (!root || !Observer) {
        return undefined;
    }

    let pending = true;
    const observer = new Observer(check);

    function stop(): void {
        if (pending) {
            pending = false;
            observer.disconnect();
            onStop();
        }
    }

    function check(): void {
        if (!pending) {
            return;
        }

        if (!opener.isConnected || !root?.isConnected) {
            stop();
            return;
        }

        if (dialog?.isConnected) {
            return;
        }

        // The example owns one modal. Do not interfere with a different modal.
        if (root.querySelector('[role="dialog"]')) {
            stop();
            return;
        }

        if (opener.closest('[inert]')) {
            return;
        }

        stop();

        // Preserve native restoration or an intentional focus move by the app.
        if (
            document.activeElement === document.body &&
            !opener.disabled &&
            opener.getClientRects().length
        ) {
            opener.focus({preventScroll: true});
        }
    }

    observer.observe(root, {
        attributes: true,
        attributeFilter: ['inert'],
        childList: true,
        subtree: true,
    });
    queueMicrotask(check);

    return stop;
}
