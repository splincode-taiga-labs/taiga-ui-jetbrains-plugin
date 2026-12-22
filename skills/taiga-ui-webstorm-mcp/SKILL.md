---
name: taiga-ui-webstorm-mcp
description: Connect to WebStorm, inspect MCP exposure, or route Taiga UI operations through the active IDE.
---

# Taiga UI through WebStorm MCP

Start with the Taiga xUI Community tools on the connected WebStorm MCP server for the target project. When multiple MCP servers are available, select the project's `taiga-webstorm-*` connection or its existing JetBrains MCP connection. Use a separate Taiga UI MCP server only when the user explicitly requests it.

## Start with the target app

- Select a project-relative TypeScript file in the app being changed. In mixed v4/v5 monorepos, repeat discovery for each app.
- Discover the exposed tools by their names below. Prefer direct typed calls when available. If the IDE exposes only `execute_tool`, inspect its advertised schema and pass a command such as `taiga_ui_get_generation_context --source 'apps/demo/app.ts'` plus the opened `projectPath` when supported. For list arguments use quoted JSON, for example `--names '["components/button"]'`. Do not enable hidden or disabled tools or bypass confirmation.
- Discover descriptors once per connection and reuse lookup results for the same app, installed packages and API. Refresh discovery if the connection or exposed tools change.
- Use `taiga_ui_get_generation_context` once per app when you need broad guidance, or `taiga_ui_inspect_project` for diagnostics or source availability. For a known API, start with the targeted example or installed binding.
- For read-only lookup when MCP is unavailable or its results are incomplete, use the [bundled local helper](references/local-lookup.md). Inspect installed declarations and existing code for evidence that remains unavailable. Report limitations and confirm the installed major.

Load only the relevant reference for [connections](references/connections.md), [generation](references/generation.md), [cleanup](references/cleanup.md), [migration](references/migration.md) or [offline checks](references/offline.md). Respect IDE confirmation, trust and network settings. Never send workspace contents to documentation services.

Read [shared evidence rules](../taiga-ui/references/tools.md) once per task. Use [local learning](../taiga-ui/references/learning.md) only when authorized. Review permits isolated recall only.
