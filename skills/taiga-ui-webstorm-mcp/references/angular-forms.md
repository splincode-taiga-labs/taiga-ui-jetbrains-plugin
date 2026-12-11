# Build Angular forms with Taiga UI

## Pick the control for the installed version

- Identify the app's Angular and Taiga UI versions and follow its form conventions. Extend its existing form model. Prefer typed reactive forms for a new nontrivial form when the project has no established pattern.
- Read a version-matched example and verify the actual export, selector, and template scope. Check the full composition, including the textfield container, input directive, options or projected content, and any required providers. A template can compile with a static attribute that matches no directive.
- For modern Select, preserve selector-driving static attributes from the version-matched example on the same element. In Taiga UI 4.69.0, `<tui-data-list-wrapper *tuiTextfieldDropdown new [items]="items" />` needs `new` to select the modern option composition. Omitting it can pass strict compilation but fail when opening the dropdown. Do not add `new` to other versions unless their installed contract calls for it. Open the list, select an item, and verify the form value changes without runtime errors.
- Confirm the value emitted by the installed control before choosing the form type. For example, the standard `InputNumber` uses `number | null`, and a clear or empty field is different from zero. Treat `nonNullable` as a reset policy and verify runtime behavior when the user clears the control.

## Own form state in the form model

- Keep value, validators, and disabled state in the Angular form model. Avoid mirroring the same field in component state or attaching multiple form bindings to one control. Use a built-in Taiga UI control's forms integration when available.
- Map form values into the request DTO at submission. Include disabled values only when the API requires them. For enabled reactive groups, `.value` excludes disabled children, while `getRawValue()` includes them. Preserve meaningful empty, zero, and false values.
- Reuse the app's error-display and submission conventions. Verify when errors appear after interaction or submission, and what happens while validation or submission is pending. When a custom value accessor is necessary, exercise model-to-view updates, user changes, blur or equivalent interaction, and disabled-state propagation.

## Verify usable interaction

- Give each field an accessible name using the label composition for the installed version. Check tab order and keyboard operation, including opening, selecting, clearing, and dismissing where applicable. Verify that focus remains usable after dismissal or validation errors. Connect error messages to the field so they can be understood without relying on color.
- In a form, give auxiliary buttons an explicit `type="button"` and route submission through the form's existing submit handler. Reuse public Taiga UI tokens for presentation and verify styling in the affected theme or state.
- Run the app's template check and the smallest behavior check that covers the changed contract. For a numeric field, exercise empty, zero, valid entry, clear or reset, and disabled behavior as relevant, then verify the submitted DTO. Report checks you could not run.
