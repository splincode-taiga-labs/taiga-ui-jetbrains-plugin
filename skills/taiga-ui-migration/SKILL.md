---
name: taiga-ui-migration
description: Inspect or plan a Taiga UI 4 to 5 migration in Angular or Nx, review saved Nx plans, and verify an upgraded application.
---

# Inspect a Taiga UI migration

1. Identify each affected application and its installed packages. Resolve its Angular or Nx workspace.
2. Preview the plan with `taiga --project APP migration inspect --json` or `taiga_ui_inspect_migration`. Use `taiga_ui_inspect_nx_migration_plan` for a saved Nx plan when using the IDE.
3. Confirm the scope before running changes. Respect IDE confirmations and recheck the plan after dependency changes.
4. Review migration TODOs, deprecated tokens and legacy imports. Apply the [Angular UI validation gate](../taiga-ui/references/angular-ui-validation.md) to upgraded applications and report remaining findings.

When tools are unavailable, read local manifests, workspace configuration and the saved `migrations.json`, along with the locally available official guide.

Read [shared evidence rules](../taiga-ui/references/tools.md) once per task. Use [local learning](../taiga-ui/references/learning.md) only when authorized. Review permits isolated recall only.

On timeout, partial completion or cancellation, inspect the diff and saved plan. Never automatically rerun a migration.
