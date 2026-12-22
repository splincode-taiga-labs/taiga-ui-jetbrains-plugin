## Behavior and maintainability

Trace values through affected forms, event handlers, and callers. Check the areas relevant to the change:

- Forms: installed value contract, clear/reset, validation timing, and submitted values when controls are disabled.
- Interactions: keyboard operation, accessible names, error messages, and focus.
- Dialogs: initial and restored focus, keyboard containment, and the result of each enabled dismiss or confirm path.
- Styles: effective token overrides, explicit deprecations, and icon availability. Use `taiga_ui_resolve_token` or the IDE Token Explorer for effective styles.

When read-only execution is available, run `taiga --offline --project APP validate --json` per affected app. Inspect `findings` and `coverage.skipped` even on exit 4. Use `taiga_ui_inspect_app` in app mode for rules requiring Angular PSI. Deduplicate CLI, Doctor and compiler reports by consumer app, rule or cause, and location or package. Keep the strongest evidence and report unverified checks.

Confirm app inspection warnings against the relevant diff. Partial results are incomplete.

Trace ownership of form/UI state and the lifetime of providers, subscriptions, and overlays. Look for duplicated state, forwarding-only wrappers, and style overrides that reimplement supported Taiga UI options. A simpler approach must preserve installed API, provider scope, control semantics, and existing callers. Keep related logic together unless extraction clarifies responsibility.

## Saved Angular templates and optional browser checks

For each affected app run `taiga --offline --project APP templates --json` or call `taiga_ui_inspect_app` with the app directory and mode `templates`. Preserve findings on incomplete exit 4. Include source ranges and public import evidence. Preview proposed edits only. Rerun the same checks after independently authorized changes. Report the strict compiler outcome separately.

Treat each integration as unavailable unless its own installed version is reported for this app. Never install a missing helper or probe an endpoint. Only when explicitly authorized in an isolated application test, use the existing Playwright setup with the installed helper or the application's explicitly connected WebMCP read tool. Keep review read-only. Do not navigate, inject scripts or mutate a live app during review. Report compiler, Playwright and WebMCP outcomes separately as passed, failed or skipped, with missing evidence identified.
