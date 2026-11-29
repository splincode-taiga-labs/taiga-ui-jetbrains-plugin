# Taiga xUI Community Plugin

[![codecov](https://codecov.io/gh/splincode-taiga-labs/taiga-ui-jetbrains-plugin/branch/main/graph/badge.svg)](https://codecov.io/gh/splincode-taiga-labs/taiga-ui-jetbrains-plugin)

<!-- marketplace-description:start -->
<p><strong>Taiga UI tooling for WebStorm and coding agents.</strong></p>
<p>Give Codex or Claude Code examples and verified imports for the Taiga UI version installed in your app. The plugin uses WebStorm's built-in MCP server and ships offline documentation for Taiga UI 4 and 5.</p>
<ul>
    <li>Browse Angular APIs and open documentation cards in the editor.</li>
    <li>Complete and preview design tokens and icons from your project. Replace colors with tokens after reviewing the diff.</li>
    <li>Diagnose package versions, fix imports, and run Angular or Nx migrations with confirmation.</li>
</ul>
<p>Try asking your agent to add a Taiga UI Save button with a loading state. <a href="https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin#mcp-tools-for-coding-agents">Setup, example prompt, and reusable agent instructions</a>.</p>
<p>An independent community project, not affiliated with or endorsed by Taiga UI, Pineopticone, or T-Bank.</p>
<!-- marketplace-description:end -->

[Install from JetBrains Marketplace](https://plugins.jetbrains.com/plugin/34582) ·
[Live demo](https://splincode-taiga-labs.github.io/taiga-ui-jetbrains-plugin/) ·
[User guide](docs/user-guide.md)

## MCP tools for coding agents

### Connect Codex or Claude Code

1. Open your Angular or Nx workspace in WebStorm with the plugin installed.
2. Enable **MCP Server** in WebStorm and use **Auto-Configure** for your client. For manual setup, use **Copy Config**. [JetBrains setup guide](https://www.jetbrains.com/help/webstorm/mcp-server.html)
3. Under **Settings → Tools → Taiga UI**, enable **Expose Taiga UI tools via MCP**. Restart your client from the workspace root.

### Try it in your terminal

Start `codex` or `claude` and paste this prompt. Replace the path with a file in your app.

```text
Add a Taiga UI Save button with a loading state to apps/payroll/src/app/settings.component.ts.
Use Taiga UI tools via WebStorm MCP to check examples and imports, then run the Angular template check.
```

```mermaid
sequenceDiagram
    participant Agent as Codex or Claude Code
    participant IDE as WebStorm MCP
    participant Plugin as Taiga xUI

    Agent->>IDE: Ask for examples for the target file
    IDE->>Plugin: Look up the installed Taiga UI version
    Plugin-->>IDE: Examples and verified exports
    IDE-->>Agent: Return the app-specific results
    Note over Agent: Edit the component and check the template
```

### Save the workflow in your project

Add this rule to your app repository's root `AGENTS.md` for Codex or `CLAUDE.md` for Claude Code.

```markdown
## Taiga UI

Before editing Taiga UI code, use WebStorm MCP. Pass a project-relative TypeScript
file from the target app as `source` to `taiga_ui_get_generation_context` and
`taiga_ui_get_examples`. Check `verifiedExports` before adding imports.
After editing, run the target app's Angular template check or build.
If the Taiga UI tools are unavailable, say so.
```

For both clients, keep the rule in `AGENTS.md` and add `@AGENTS.md` on its own line in `CLAUDE.md`.
Then a prompt as short as **“Add a Taiga UI Save button with a loading state”** can use the same workflow.
[Codex project instructions](https://learn.chatgpt.com/docs/agent-configuration/agents-md) ·
[Claude Code project instructions](https://code.claude.com/docs/en/memory)

### Why the file matters

One WebStorm connection can resolve examples for both versions in the same monorepo.

```mermaid
flowchart TD
    Query["Request Button and ButtonX examples"]
    Query --> Legacy["Source in apps/legacy"]
    Query --> Modern["Source in apps/modern"]
    Legacy --> V4["Taiga UI 4 · TuiButton"]
    Modern --> V5["Taiga UI 5 · TuiButton and TuiButtonX"]
```

In **Offline only** mode, the plugin uses local packages and cached or bundled docs. The AI client manages its own
model connection. [MCP tools and example calls](docs/user-guide.md#mcp-tools-for-coding-agents)

## Settings

Open **Settings → Tools → Taiga UI** to manage previews, network access, and MCP permissions.
[Settings reference and screenshot](docs/user-guide.md#settings)

## Compatibility

WebStorm **2025.3–2026.3.x**, with version-aware tooling for Taiga UI **4 and 5**.

[Architecture](docs/ARCHITECTURE.md) · [Roadmap](docs/roadmap.md) · [Local debugging](docs/local-debugging.md) · [Releasing](docs/releasing.md)
