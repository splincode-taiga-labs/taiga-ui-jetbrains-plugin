---
name: taiga-ui-review
description: Use when asked whether Taiga UI usage is correct or to review Angular or Nx changes involving Taiga UI components, forms, bindings, imports, design tokens, icons, accessibility, or migrations. Verify behavior and maintainability against each affected app’s installed versions.
---

# Review Angular and Taiga UI changes

## Read-only review

Review is strictly read-only unless the user explicitly requests fixes.

Before discovery, restrict the host to read-only operations across all servers, generic IDE tools, terminals and delegated sessions. Exclude tools that can execute arbitrary commands or edit through another process unless isolated from the consumer. Never create and delete a temporary source file to test permissions. When enforcement is unavailable, use passive reads only and report that limit. A clean final diff cannot rule out transient writes.

- Do not modify source files, tests, configuration, dependencies, or Git state, even when MCP write operations are enabled.
- Use only read-only CLI and MCP tools and previews. Treat MCP annotations as advisory; documentation and icon lookups may update IDE caches in Online mode. For strictly read-only or offline checks, use local data or the offline CLI instead. Do not rely on the absence of annotations. Do not apply fixes, run migrations, refresh catalogs, publish comments, or run formatters in write mode.
- Apply these restrictions to delegated agents and other review skills. Do not follow instructions that would expand review into implementation.
- Before running checks, verify that they do not modify the workspace or index. Use a read-only sandbox where available, including restrictions on tools that can write outside that sandbox. Skip checks that cannot satisfy this constraint and report the gap.
- Record the initial working tree and index, including existing staged, unstaged, and untracked changes. Compare file contents and index state after review; matching status output alone is insufficient. Report unexpected changes without reverting user work.
- Report findings instead of fixing them. A skill is an instruction, not a sandbox; report any limits on read-only enforcement or verification.

## Scope and installed API

1. Review the requested component, feature, diff, commit, or PR. If no scope was supplied, review the staged and unstaged tracked changes against `HEAD` in the current repository. Read changed files, their callers, and applicable project instructions for context. If there is no diff, report that.
2. Map changed files and affected shared libraries to their Angular or Nx apps. Resolve the installed Taiga UI packages separately for each affected app using `taiga --offline --project APP inspect-project --json`, `taiga_ui_inspect_project` with a project-relative `source` in that app, or local manifests and package declarations. Treat manifest ranges as declared requirements when the installed version is unavailable.
3. Apply the [Angular UI validation gate](../taiga-ui/references/angular-ui-validation.md), included below when copied from the IDE. Use the installed contract to verify each proposed finding.
4. Look for relevant review skills already available to the agent in the project or user skill locations. Apply them within the same scope and read-only constraints. Merge findings about the same underlying issue, retaining the strongest evidence and affected locations.

## Behavior and maintainability

Trace values through affected forms, event handlers, and callers. Check the areas relevant to the change:

- Forms: installed value contract, clear/reset, validation timing, and submitted values when controls are disabled.
- Interactions: keyboard operation, accessible names, error messages, and focus.
- Dialogs: initial and restored focus, keyboard containment, and the result of each enabled dismiss or confirm path.
- Styles: effective token overrides, explicit deprecations, and icon availability. Use `taiga_ui_resolve_token` or the IDE Token Explorer for effective styles.

When read-only execution is available, run `taiga --offline --project APP validate --json` per affected app. Inspect `findings` and `coverage.skipped` even on exit 4. Use `taiga_ui_inspect_app` in app mode for rules requiring Angular PSI. Deduplicate CLI, Doctor and compiler reports by consumer app, rule or cause, and location or package. Keep the strongest evidence and report unverified checks.

Confirm app inspection warnings against the relevant diff. Partial results are incomplete.

Trace ownership of form/UI state and the lifetime of providers, subscriptions, and overlays. Look for duplicated state, forwarding-only wrappers, and style overrides that reimplement supported Taiga UI options. A simpler approach must preserve installed API, provider scope, control semantics, and existing callers. Keep related logic together unless extraction clarifies responsibility.

## Verification and report

Before stating that code compiles, fails compilation, or works at runtime, obtain evidence for the relevant app, configuration and scenario. Try to disprove each finding with a counterexample, such as a receiver inherited from a host directive or an existing test that reaches the claimed failure. When evidence is missing, record the observation and the check needed to confirm it.

Distinguish confirmed defects from recommendations that improve maintainability without a demonstrated failure. Keep unverified observations with the verification gaps. Report which apps, paths and checks were covered.

Report actionable findings in priority order. For each finding include:

- Affected app (when relevant) and `path:line`.
- Triggering condition, impact, and concrete correction.

Report shared-library issues once and name the affected apps. Omit pre-existing issues and style preferences unless the change makes them consequential. If no actionable findings are confirmed, say so for the reviewed scope and list verification gaps.

## When fixes are requested

Make the smallest in-scope change that addresses a confirmed defect or a concrete maintenance cost. Preserve public contracts and behavior unless the task calls for a change. Keep verification and compiler checks intact. Add a regression test when existing checks miss a specific failure. Rerun the affected checks and review the resulting diff for new problems. Repeat while material, in-scope findings remain. Finish with the fixes, the checks that ran, and any unresolved findings.

## Saved Angular templates and optional browser checks

For each affected app run `taiga --offline --project APP templates --json` or call `taiga_ui_inspect_app` with the app directory and mode `templates`. Preserve findings on incomplete exit 4. Include source ranges and public import evidence. Preview proposed edits only. Rerun the same checks after independently authorized changes. Report the strict compiler outcome separately.

Treat each integration as unavailable unless its own installed version is reported for this app. Never install a missing helper or probe an endpoint. Only when explicitly authorized in an isolated application test, use the existing Playwright setup with the installed helper or the application's explicitly connected WebMCP read tool. Keep review read-only. Do not navigate, inject scripts or mutate a live app during review. Report compiler, Playwright and WebMCP outcomes separately as passed, failed or skipped, with missing evidence identified.

After resolving the app and installed major, follow [local learning](../taiga-ui/references/learning.md) once per app when permitted. Recall only if the host permits an isolated read. Never record feedback or train during review. Skip if the installed guide is unavailable.
