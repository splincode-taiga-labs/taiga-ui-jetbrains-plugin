# Taiga xUI Community

WebStorm tools and local API lookup for Angular projects using Taiga UI.

<!-- marketplace-description:start -->
<p><strong>Taiga UI tooling for WebStorm.</strong> See resolved colors for design tokens, preview <code>@tui.*</code> icons, and browse Angular API cards as you code.</p>
<p>Replace hard-coded colors with tokens, get rem-to-px hints and event completion, and check package versions with Project Doctor. Run Angular or Nx migrations from the project menu.</p>
<p>Build and review Angular UI with the Taiga UI version installed in your app. Use local tools or connect an agent to WebStorm MCP. <a href="https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/blob/main/docs/user-guide.md#connect-codex-or-claude-code">Agent setup</a></p>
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

## Use Taiga UI with your agent

Install the plugin, open an Angular project, and ask your agent to use Taiga UI. The plugin installs and updates all bundled Agent Skills, including local lookup tools. For an IDE connection, use **Tools → Taiga UI: Connect WebStorm MCP**.

```mermaid
flowchart LR
    Agent[Agent] --> Skill[Agent Skill]
    Skill --> CLI[Local CLI]
    Skill --> MCP[WebStorm MCP]
    CLI --> Packages[Installed packages]
    MCP --> Packages
```

> Add a Taiga UI Save button with a loading state to the payments app.

For review, use **Tools → Taiga UI: Copy Review Prompt**.

Without WebStorm, install the standalone CLI and use `taiga --project apps/payments doctor`.
See the [CLI and skills guide](docs/agent-integration.md) for setup.

WebStorm **2025.3–2026.3.x** · [Settings](docs/user-guide.md#settings) · [Architecture](docs/ARCHITECTURE.md)
