---
name: taiga-ui
description: Build, refactor, or review Angular UI with Taiga UI. Use for components, bindings, examples, tokens, icons, and mixed Taiga UI 4 and 5 workspaces.
---

# Build with Taiga UI

If `taiga-ui-webstorm-mcp` is available, follow it for tool selection in the target project.

1. Route review requests to `taiga-ui-review` before using tools. Otherwise select the target app and resolve its installed packages once per dependency revision.
2. Before editing, look up the requested APIs together. Read a matching composition example and confirm each public import in `verifiedExports` or the installed entry point. Follow aliases and re-exports. If a symbol such as `TuiTreeItemComponent` is missing, omit it. If evidence is unavailable, report the gap and avoid guessing.
3. Match bindings to actual receivers, including exposed host directives. Check static markers such as v4 Select's bare `new` before assuming an attribute binding is equivalent.
4. Make the smallest relevant edit. After the last edit and before finishing, run the [Angular UI validation gate](references/angular-ui-validation.md). For answer-only code, use an authorized disposable fixture or label the example unverified.

Read [tool selection](references/tools.md) for command names or a fallback. Keep source files and credentials local.

After resolving the app and installed major, follow [local learning](references/learning.md) once per app when permitted. Use recall before deciding. In writable tasks, record confirmed corrections only when authorized. Never train during read-only work.
