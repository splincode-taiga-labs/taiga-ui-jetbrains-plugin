## Review or clean up a design system

- Treat requests to check whether Taiga UI usage is correct as read-only reviews of the requested scope. Use `taiga-ui-review` when available. Otherwise, apply the Angular UI validation gate without writing to the project, check for duplicated state and unnecessary wrappers, and report findings with their impact and verification gaps.
- When the user requests changes, fix confirmed issues with the smallest behavior-preserving edit. Rerun relevant checks and review the resulting diff before finishing. Stop after two repairs or earlier if diagnostics stop improving.
- Call `taiga_ui_inspect_app` with the target app's `source` and `mode: "app"`. If the report is partial, do not claim the entire app is clean.
- Inspect relevant files and use the project's existing checks to confirm findings.
- When requested to fix deprecated tokens in a stylesheet, use `taiga_ui_preview_deprecated_tokens` with `source`. Review the replacements before calling `taiga_ui_apply_deprecated_tokens` with the same source and returned revision. Respect IDE approval.
- When requested to fix incorrect imports in a TypeScript file, call `taiga_ui_preview_import_fixes`, then `taiga_ui_apply_import_fixes` with the same `source` and returned revision after review. Complex imports may still need the IDE quick fix.
- When requested to replace colors in bulk, call `taiga_ui_preview_folder_colors` with `directory`. Show the proposed changes before calling `taiga_ui_apply_folder_colors` with the same directory and returned revision. The IDE requires approval. Do not bypass it or apply a stale preview.
