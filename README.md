# Taiga xUI Community

<!-- marketplace-description:start -->
<p><strong>Taiga UI for WebStorm, Codex, and Claude Code.</strong> Get examples and verified imports for the version installed in your app via WebStorm MCP, with offline documentation for Taiga UI 4 and 5.</p>
<p>Browse Angular API cards, preview design tokens and icons, and run Angular or Nx migrations. <a href="https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin#mcp-tools-for-coding-agents">Quick start</a></p>
<p>An independent community project, not affiliated with or endorsed by Taiga UI, Pineopticone, or T-Bank.</p>
<!-- marketplace-description:end -->

[Install](https://plugins.jetbrains.com/plugin/34582) ·
[Live demo](https://splincode-taiga-labs.github.io/taiga-ui-jetbrains-plugin/) ·
[User guide](docs/user-guide.md)

## MCP tools for coding agents

Start with a short prompt after you [connect Codex or Claude Code](docs/user-guide.md#connect-codex-or-claude-code).

> Add a Taiga UI Save button with a loading state.

Save this rule in your Angular repo's `AGENTS.md` or `CLAUDE.md`.

```markdown
For Taiga UI changes, use WebStorm MCP with a TypeScript file from the target app.
Get version-matched examples, check verified imports, and run the Angular template check.
```

For both clients, keep the rule in `AGENTS.md` and add `@AGENTS.md` to `CLAUDE.md`.

```mermaid
flowchart TD
    Agent["Codex or Claude Code"] --> MCP["WebStorm MCP · target app file"]
    MCP --> V4["Taiga UI 4 · TuiButton"]
    MCP --> V5["Taiga UI 5 · TuiButton and TuiButtonX"]
```

## In WebStorm

| Angular API card                                                                                                          | Taiga UI settings                                                                                                          |
| ------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------- |
| [![Angular API card for TuiButton](demo/public/screens/angular-api-card.webp)](demo/public/screens/angular-api-card.webp) | [![Taiga UI network and MCP settings](demo/public/screens/plugin-settings.webp)](demo/public/screens/plugin-settings.webp) |

WebStorm **2025.3–2026.3.x** · [Configuration](docs/user-guide.md#settings) · [Development](docs/ARCHITECTURE.md)
