---
name: taiga-ui
description: Build, refactor, or review Angular UI with Taiga UI. Use for WebMCP, components, bindings, examples, tokens, icons, and mixed Taiga UI 4 and 5 workspaces.
---

# Build with Taiga UI

Use the active IDE connection when available. Load the MCP routing skill only for connection or transport problems.

1. Route review requests to `taiga-ui-review` before using tools. Otherwise select the target app and resolve its installed packages once per dependency revision.
2. Before editing, look up the requested APIs together. Read a matching composition example and confirm each public import in `verifiedExports` or the installed entry point. Follow aliases and re-exports. If a symbol such as `TuiTreeItemComponent` is missing, omit it. If evidence is unavailable, report the gap and avoid guessing.
3. Match bindings to actual receivers, including exposed host directives. Check static markers such as v4 Select's bare `new` before assuming an attribute binding is equivalent.
4. Make the smallest relevant edit. After the last edit and before finishing, run the [Angular UI validation gate](references/angular-ui-validation.md). For answer-only code, use an authorized disposable fixture or label the example unverified.

For WebMCP, inspect `webmcpExports` from `taiga_ui_inspect_app` in templates mode or `taiga --offline --project APP templates --json`. Confirm signatures in the app's installed declarations. Keep tool names and authorization in the app. Register tools through the installed Angular API and scope their lifetime to the owning injector. Never infer permission to execute a write from a helper export.

Read [shared evidence rules](references/tools.md) once per task. Use [local learning](references/learning.md) only when authorized. Review permits isolated recall only.
