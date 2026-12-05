---
name: taiga-ui-review
description: Review Angular or Nx diffs and pull requests that touch Taiga UI components, forms, bindings, imports, design tokens, icons, accessibility, or v4-to-v5 migrations. Use installed package evidence for each affected app and report actionable regressions.
---

# Review Angular and Taiga UI changes

1. Review the requested diff, commit, or PR. If no scope was supplied, review the staged and unstaged tracked changes against `HEAD` in the current repository. Read changed files, their callers, and applicable project instructions for context. If there is no diff, report that.
2. Map changed files and affected shared libraries to their Angular or Nx apps. Resolve the installed Taiga UI packages separately for each affected app using `taiga --offline --project APP inspect-project --json`, `taiga_ui_inspect_project` with a project-relative `source` in that app, or local manifests and package declarations. Treat manifest ranges as declared requirements when the installed version is unavailable.
3. Verify new imports, inputs, outputs, required bindings, and projected content against installed exports, declarations, and existing usages. Use `taiga_ui_api_at` for a changed binding when available. Use `taiga --offline --project APP api SECTION_ID` or `taiga_ui_read_api` for version-matched documentation. Documented APIs alone do not prove availability in the installed minor version.
4. Check for behavior regressions in the touched code. Trace values through affected forms, event handlers, and callers. For changed form fields, verify the installed control's value contract, clear and reset behavior, when validation appears, and which values are submitted when fields are disabled. Check keyboard operation, accessible names, error messages, and focus for changed interactions. For changed styling, verify effective token overrides, explicit deprecations, and icon availability. Use `taiga_ui_resolve_token` or the IDE Token Explorer for effective styles. Confirm app inspection warnings in the relevant diff and treat partial results as incomplete.
5. Run relevant existing local tests and Angular template checks when available. Report missing evidence or checks separately. Keep the review read-only for source and repository state. Apply fixes, run migrations, refresh catalogs, or publish comments only when separately requested.

Report actionable findings in priority order. For each, cite the affected app when relevant, `path:line`, the triggering condition, its impact, and a concrete correction. Report shared-library issues once and name the affected apps. Omit pre-existing issues and style preferences unless the change makes them consequential. If no actionable findings are confirmed, say so and list any verification gaps.
