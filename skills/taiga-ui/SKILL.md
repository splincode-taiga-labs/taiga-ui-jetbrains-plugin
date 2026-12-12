---
name: taiga-ui
description: Build, refactor, or review Angular UI with Taiga UI. Use for components, bindings, examples, tokens, icons, and mixed Taiga UI 4 and 5 workspaces.
---

# Build with Taiga UI

If `taiga-ui-webstorm-mcp` is available, follow it for tool selection in the target project.

1. Resolve the installed Taiga UI version in the target application. Repeat for each app in a mixed workspace.
2. Find a suitable component or directive. Read its version-matched API and a relevant example.
3. Check imports and bindings against installed declarations. Follow project conventions and reuse design tokens and icons that the project makes available.
4. For development or refactoring, make the smallest relevant edit. After the last edit and before finishing, run the [Angular UI validation gate](references/angular-ui-validation.md) to verify the result. For review, follow `taiga-ui-review`.

Use the available CLI, enabled IDE tools, or local declarations. Read [tool selection](references/tools.md) when you need command names or a fallback. Keep source files and credentials local.
