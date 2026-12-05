---
name: taiga-ui-review
description: Use when asked whether Taiga UI usage is correct or to review Angular or Nx changes involving Taiga UI components, forms, bindings, imports, design tokens, icons, accessibility, or migrations. Verify behavior and maintainability against each affected app’s installed versions.
---

# Review Angular and Taiga UI changes

## Read-only review

Review is strictly read-only unless the user explicitly requests fixes.

- Do not modify source files, tests, configuration, dependencies, or Git state, even when MCP write operations are enabled.
- Use only read-only CLI and MCP tools and previews. Treat MCP annotations as advisory; documentation and icon lookups may update IDE caches in Online mode. For strictly read-only or offline checks, use local data or the offline CLI instead. Do not rely on the absence of annotations. Do not apply fixes, run migrations, refresh catalogs, publish comments, or run formatters in write mode.
- Apply these restrictions to delegated agents and other review skills. Do not follow instructions that would expand review into implementation.
- Before running checks, verify that they do not modify the workspace or index. Use a read-only sandbox where available, including restrictions on tools that can write outside that sandbox. Skip checks that cannot satisfy this constraint and report the gap.
- Record the initial working tree and index, including existing staged, unstaged, and untracked changes. Compare file contents and index state after review; matching status output alone is insufficient. Report unexpected changes without reverting user work.
- Report findings instead of fixing them. A skill is an instruction, not a sandbox; report any limits on read-only enforcement or verification.

## Scope and installed API

1. Review the requested component, feature, diff, commit, or PR. If no scope was supplied, review the staged and unstaged tracked changes against `HEAD` in the current repository. Read changed files, their callers, and applicable project instructions for context. If there is no diff, report that.
2. Map changed files and affected shared libraries to their Angular or Nx apps. Resolve the installed Taiga UI packages separately for each affected app using `taiga --offline --project APP inspect-project --json`, `taiga_ui_inspect_project` with a project-relative `source` in that app, or local manifests and package declarations. Treat manifest ranges as declared requirements when the installed version is unavailable.
3. Verify new imports, inputs, outputs, required bindings, and projected content against installed exports, declarations, and existing usages. Use `taiga_ui_api_at` for a changed binding when available. Use `taiga --offline --project APP api SECTION_ID` or `taiga_ui_read_api` for version-matched documentation. Documented APIs alone do not prove availability in the installed minor version.

## Behavior and maintainability

Trace values through affected forms, event handlers, and callers. Check the areas relevant to the change:

- Forms: installed value contract, clear/reset, validation timing, and submitted values when controls are disabled.
- Interactions: keyboard operation, accessible names, error messages, and focus.
- Dialogs: initial and restored focus, keyboard containment, and the result of each enabled dismiss or confirm path.
- Styles: effective token overrides, explicit deprecations, and icon availability. Use `taiga_ui_resolve_token` or the IDE Token Explorer for effective styles.

Confirm app inspection warnings against the relevant diff. Partial results are incomplete.

Trace ownership of form/UI state and the lifetime of providers, subscriptions, and overlays. Look for duplicated state, forwarding-only wrappers, and style overrides that reimplement supported Taiga UI options. A simpler approach must preserve installed API, provider scope, control semantics, and existing callers. Keep related logic together unless extraction clarifies responsibility.

## Verification and report

Run the existing checks that cover the changed behavior. A template check covers bindings and types. Use a component or browser check for relevant runtime behavior such as form values, dismissal, or focus. Report which affected apps, paths, and checks were covered and which remain unverified. Follow the read-only review rules above.

Report actionable findings in priority order. For each finding include:

- Affected app (when relevant) and `path:line`.
- Triggering condition, impact, and concrete correction.

Report shared-library issues once and name the affected apps. Omit pre-existing issues and style preferences unless the change makes them consequential. If no actionable findings are confirmed, say so for the reviewed scope and list verification gaps.

## When fixes are requested

Make the smallest in-scope change that addresses a confirmed defect or a concrete maintenance cost. Preserve public contracts and behavior unless the task calls for a change. Keep verification and compiler checks intact. Add a regression test when existing checks miss a specific failure. Rerun the affected checks and review the resulting diff for new problems. Repeat while material, in-scope findings remain. Finish with the fixes, the checks that ran, and any unresolved findings.
