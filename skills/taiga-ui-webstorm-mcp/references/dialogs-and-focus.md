# Verify dialogs, focus, and accessibility

- Read the dialog example and API for the installed Taiga UI version. Reuse the app's dialog composition and verify the directive or service, the required providers and root setup, and where the result is handled. Confirm static attributes such as `tuiButton` resolve to directives in the template scope. A successful template build can leave an unmatched attribute as plain HTML.
- Open the actual dialog using the keyboard. Check the rendered dialog's accessible name and its initial focus. Choose a target that fits the content. For example, focus a safe action in a destructive confirmation or a heading in a long dialog. Check `Tab` and `Shift+Tab` wrap inside a modal and that keyboard actions cannot reach the background.
- Exercise the applicable close paths separately: Cancel, `Escape`, the close button, backdrop click, and explicit confirmation. Check each against the installed options and the product's intended dismiss behavior. For an unsaved-changes guard, check both declining and accepting the dismissal. For async submission, verify that a failure leaves the dialog usable and a success produces exactly one result and closes it.
- After closing, verify that focus returns to the opener or moves to a logical successor if the opener was removed. When the dialog contains a select or another overlay, verify that dismissing the inner overlay leaves the dialog open and restores focus within it.
- Use an existing browser or component test with rendered roles, accessible names, keyboard input, and focused-element assertions. A template check verifies compile-time bindings. It cannot establish focus order, dismissal behavior, or accessible names in the rendered UI. If you cannot run an interaction check, report the paths that remain unverified.

## Older Taiga UI 5 dialog focus loss

The unmodified declarative dialog fixture loses focus on close in Taiga UI 5.18.0, 5.36.0 and 5.37.0. This is an upstream failure, not a missing Angular import. Prefer an installed upstream version whose raw interaction test passes. See [the upstream dialog fix](https://github.com/taiga-family/taiga-ui/pull/15595).

If the application is pinned to an affected release and reproduces the failure, the [single-dialog compatibility example](dialog-focus-compat.ts) is an opt-in application pattern. Use it inside the existing `TuiRoot` with a unique `contentId`. It remembers the actual opener, waits for its own modal to detach and the page to stop being inert, and restores focus only when nothing else has received it. It disconnects its observer on successful close, reopen or component destruction. It does not remove `inert`, modify the portal, or use a fixed delay. Do not copy it into working dialogs by default, use it for overlapping or nested modals without further validation, or use it when the application intentionally transfers focus to a different target. If the opener disappears, the application must choose its logical successor.

Test the exact installed version using explicit confirmation and Escape. Keep the unmodified dialog regression separate: the app workaround does not establish that the upstream defect is fixed.

## Check focus restoration with Playwright

Use the application's route and accessible names. This example assumes that `Escape` dismisses the modal and that Cancel is its intended initial focus.

```ts
import { expect, test } from '@playwright/test';

test('restores focus to the dialog opener', async ({ page }) => {
    await page.goto('/settings');

    const opener = page.getByRole('button', { name: 'Edit settings' });
    const dialog = page.getByRole('dialog', { name: 'Settings' });

    await opener.press('Enter');
    await expect(dialog).toBeVisible();
    await expect(dialog.getByRole('button', { name: 'Cancel' })).toBeFocused();

    await page.keyboard.press('Escape');

    await expect(dialog).toBeHidden();
    await expect(opener).toBeFocused();
});
```

Send `Escape` through `page.keyboard` so it reaches the currently focused element. `locator.press()` focuses its target before pressing the key.

## Verify the button directive in Angular

Use the production component fixture and its normal imports. Match the actual opener against `By.directive(TuiButton)` to verify that Angular attached the directive to that button.

```ts
import { By } from '@angular/platform-browser';
import { TuiButton } from '@taiga-ui/core';

fixture.detectChanges();

const opener = fixture.debugElement.query(By.css('[data-testid="edit-settings"]'));
const taigaButtons = fixture.debugElement.queryAll(By.directive(TuiButton));

expect(taigaButtons.map(({ nativeElement }) => nativeElement)).toContain(opener.nativeElement);
```

## Check a select and an unsaved-changes guard together

For a modal that dismisses on `Escape` and asks before discarding changes, test each transition:

1. Change a field, open the select, and press `Escape`. Verify that only the option list closes, the select regains focus, and the edited value remains. No discard confirmation should appear yet.
2. Press `Escape` again and choose to continue editing. Verify that the confirmation closes, the form keeps its edits, and focus returns inside the form.
3. Request dismissal again and confirm discarding. Verify that the dialog closes without a save request, focus returns to the opener, and reopening shows the original values.
