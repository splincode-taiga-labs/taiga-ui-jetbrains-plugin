## Angular UI validation gate

Use this workflow for development, migration, refactoring, and review. Work from the affected application, including each consumer of a shared component when installed versions differ.

1. **Installed contract.** Resolve the installed Angular and Taiga UI packages from the app. Follow the actual package entry point and public exports to the declarations. Check the selector, input and output aliases and types, required inputs, and deprecations. Follow inherited metadata and host directives, including which bindings the host exposes. Use same-version examples for context and installed metadata for the contract.
2. **Composition.** Check the consuming component's standalone imports or NgModule scope, selector matches on the actual element, providers, projected templates, forms integration and overlay parts. Trace every relevant binding to its actual receiver. A TypeScript import alone leaves the template scope unchanged.
3. **Compilation and attachment.** Run the app's existing TypeScript and strict Angular template checks, or record the options and checks available. Verify the matched directive through Angular template symbols, or verify its instance in a component test. An unknown static attribute can compile with no directive attached. An event binding can compile as a DOM event, especially when its handler ignores the payload or accepts a broad type. Check the actual receiver and payload type. Record any schemas or suppressed diagnostics that weaken the check.
4. **Runtime.** Use existing component or browser tests to exercise the relevant interaction and observable outcome. For example, open and select from the actual dropdown, assert the emitted value, or check loading and focus transitions. Confirm failures with a counterexample and, where possible, a working control. Compilation establishes only the checks actually enabled.

Local package metadata, declarations, project sources, and the project's existing commands are enough to use this workflow. CLI and MCP can supply evidence when available. For read-only review, run only checks that preserve the project and its Git state. Keep generated output in an authorized disposable location or skip the check. Report the app, versions, commands or evidence, and which of composition, compilation, directive attachment, and runtime remain unverified.

## WebMCP changes

For a WebMCP task, check `integrations.webmcp` in the affected app's `templates --json` report or `taiga_ui_inspect_app` templates mode. Verify the specific helper in the installed public declarations. The reported version confirms support for the read helper only. Check Angular registration in the owning injector and trace the snapshot to the same state as the control.

Use only an authorized isolated browser test. Check the exact tool name and schema through `page.webmcp.tools()`, compare the read result with the visible state, and verify cleanup when the owning component or route is destroyed. Report missing native evidence separately. A direct tool call, DOM assertion or installed version alone cannot establish browser registration.

## Before finishing

After the last Angular edit, run `taiga --offline --project APP validate --json` for each affected app when available. Read findings even on a nonzero exit. Exit 4 or partial coverage leaves checks open. Use `taiga_ui_inspect_app` in app mode for Angular PSI when connected. Record unavailable checks explicitly. Package alignment alone cannot verify a template.

Run the affected app's existing strict Angular build and relevant interaction tests within the task's permissions. Fix regressions introduced by your changes and rerun affected checks. Report commands, outcomes and remaining gaps before calling the work verified. During read-only review, preserve the workspace and report defects without edits.

Record the app, installed version and evidence for each changed import or receiver. Separate static findings, strict compiler results and interaction outcomes. Mark a required check as blocked, failed or skipped when appropriate. Only claim verification when all required checks passed on the final revision.

## Bounded repair

Capture the affected compiler diagnostics by code, path, line and column. Fix only confirmed causes within the authorized scope. Revalidate after each change, at most twice. Stop on repeated diagnostics, new regressions or no decrease in failures. Never change expectations to obtain a pass. Report failed for remaining errors, blocked for unavailable checks, partial for incomplete coverage and verified only for checks that ran successfully.
