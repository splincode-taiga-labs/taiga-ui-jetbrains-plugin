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
4. Read the [review checks](references/review.md) for affected behavior and detailed template checks. Skip this read if included in the IDE prompt. Merge duplicate findings.

## Verification and report

Before stating that code compiles, fails compilation, or works at runtime, obtain evidence for the relevant app, configuration and scenario. Try to disprove each finding with a counterexample, such as a receiver inherited from a host directive or an existing test that reaches the claimed failure. When evidence is missing, record the observation and the check needed to confirm it.

Distinguish confirmed defects from recommendations that improve maintainability without a demonstrated failure. Keep unverified observations with the verification gaps. Report which apps, paths and checks were covered.

Report actionable findings in priority order. For each finding include:

- Affected app (when relevant) and `path:line`.
- Triggering condition, impact, and concrete correction.

Report shared-library issues once and name the affected apps. Omit pre-existing issues and style preferences unless the change makes them consequential. If no actionable findings are confirmed, say so for the reviewed scope and list verification gaps.

## When fixes are requested

Make the smallest in-scope change that addresses a confirmed defect or a concrete maintenance cost. Preserve public contracts and behavior unless the task calls for a change. Keep verification and compiler checks intact. Add a regression test when existing checks miss a specific failure. Rerun the affected checks and review the resulting diff for new problems. Follow the bounded repair policy in the validation gate. Finish with the fixes, the checks that ran, and any unresolved findings.

Read [shared evidence rules](../taiga-ui/references/tools.md) once per task. Use [local learning](../taiga-ui/references/learning.md) only when authorized. Review permits isolated recall only.
