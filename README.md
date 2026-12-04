# Taiga xUI Community

Offline-first developer intelligence for Taiga UI and AI agents.

<!-- marketplace-description:start -->
<p><strong>Taiga UI tooling for WebStorm.</strong> See resolved colors for design tokens, preview <code>@tui.*</code> icons, and browse Angular API cards as you code.</p>
<p>Replace hard-coded colors with tokens, get rem-to-px hints and event completion, and check package versions with Project Doctor. Run Angular or Nx migrations from the project menu.</p>
<p>Use version-matched Taiga UI 4 and 5 APIs and examples in WebStorm. The plugin installs the Taiga UI WebStorm MCP skill for Codex and Claude Code in the background when npx is available. <a href="https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/blob/main/docs/user-guide.md#connect-codex-or-claude-code">Connect your agent</a></p>
<p>An independent community project, not affiliated with or endorsed by Taiga UI, Pineopticone, or T-Bank.</p>
<!-- marketplace-description:end -->

[Install](https://plugins.jetbrains.com/plugin/34582) ·
[Live demo](https://splincode-taiga-labs.github.io/taiga-ui-jetbrains-plugin/) ·
[User guide](docs/user-guide.md)

## In WebStorm

| Design token colors                                                                                                                                  | Icon completion                                                                                                                                 |
| ---------------------------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------- |
| [![Resolved token colors across themes and platforms](demo/public/screens/design-token-preview.webp)](demo/public/screens/design-token-preview.webp) | [![Icon completion with a preview of the selected SVG](demo/public/screens/icon-autocomplete.webp)](demo/public/screens/icon-autocomplete.webp) |

| Angular API card                                                                                                                            | CSS unit hints                                                                                                                         |
| ------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------- |
| [![Taiga UI Button API card with imports and inputs](demo/public/screens/angular-api-card.webp)](demo/public/screens/angular-api-card.webp) | [![Inline rem-to-px hint in an Angular style binding](demo/public/screens/css-unit-hint.webp)](demo/public/screens/css-unit-hint.webp) |

<details>
<summary>More WebStorm screenshots</summary>

| Folder color replacement                                                                                                                                           | Icon hover preview                                                                                                                         |
| ------------------------------------------------------------------------------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------ |
| [![Replace colors with Taiga UI tokens in a project folder](demo/public/screens/folder-color-replacement.webp)](demo/public/screens/folder-color-replacement.webp) | [![SVG preview on hover over an icon reference](demo/public/screens/icon-hover-preview.webp)](demo/public/screens/icon-hover-preview.webp) |

| Fancy icon completion                                                                                                                                   | Event modifiers                                                                                                                                                 |
| ------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| [![Taiga UI fancy icon completion and SVG preview](demo/public/screens/fancy-icon-autocomplete.webp)](demo/public/screens/fancy-icon-autocomplete.webp) | [![Angular event modifier completion with documentation](demo/public/screens/event-plugin-completions.webp)](demo/public/screens/event-plugin-completions.webp) |

| Host binding completion                                                                                                                          | Plugin settings                                                                                                            |
| ------------------------------------------------------------------------------------------------------------------------------------------------ | -------------------------------------------------------------------------------------------------------------------------- |
| [![Longtap event completion in Angular host bindings](demo/public/screens/longtap-completion.webp)](demo/public/screens/longtap-completion.webp) | [![Taiga UI network and MCP settings](demo/public/screens/plugin-settings.webp)](demo/public/screens/plugin-settings.webp) |

</details>

## Coding agents

The plugin installs the `taiga-ui-webstorm-mcp` skill globally for Codex and Claude Code when you open a project and WebStorm can find `npx`. [Connect your agent to WebStorm MCP](docs/user-guide.md#connect-codex-or-claude-code) to use the Taiga UI tools. Use **Tools → Taiga UI: Copy Review Prompt** to start a version-aware Angular code review.

For standalone terminal and CI use, see the [optional CLI](docs/agent-integration.md#install-the-cli).

WebStorm **2025.3–2026.3.x** · [Settings](docs/user-guide.md#settings) · [Architecture](docs/ARCHITECTURE.md)
