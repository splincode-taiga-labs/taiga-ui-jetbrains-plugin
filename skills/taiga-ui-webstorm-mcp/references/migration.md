## Migrate from v4 to v5

1. Read `taiga_ui_get_migration_guide` for the app's `source`. This intentionally uses the v5 guide even for a v4 app.
   When the target release is known, call `taiga_ui_inspect_app` with `mode: "upgrade"`, the v4 `source` and exact `targetVersion`. Pass `targetSource` only for an existing local TypeScript reference app. Report verified changes separately from manual review and unknown metadata. Repeat for affected shared libraries. A partial preview never establishes upgrade safety.
2. For a new migration, call `taiga_ui_inspect_migration` with the workspace `directory`. For a saved Nx plan, call `taiga_ui_inspect_nx_migration_plan` instead. Do not regenerate an existing plan or rerun already applied steps without reviewing the implications.
3. After reviewing the plan with the user, call the corresponding `taiga_ui_run_migration` or `taiga_ui_run_nx_migration_plan` with the same directory and returned revision. Respect the IDE's confirmation and any read-only restriction.
4. Inspect the installed versions again, then call `taiga_ui_inspect_app` with `mode: "migration"` for the upgraded app. Apply the Angular UI validation gate and report unresolved findings or partial results.
