# Taiga xUI Community

<!-- marketplace-description:start -->
<p><strong>Taiga UI tooling for WebStorm.</strong> See resolved colors for design tokens, preview <code>@tui.*</code> icons, and browse Angular API cards as you code.</p>
<p>Replace hard-coded colors with tokens, get rem-to-px hints and event completion, and check package versions with Project Doctor. Run Angular or Nx migrations from the project menu.</p>
<p>Through WebStorm MCP, Codex and Claude Code get examples and verified imports for the Taiga UI version installed in your app. Offline documentation is bundled for v4 and v5. <a href="https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin#mcp-tools-for-coding-agents">MCP quick start</a></p>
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

## MCP tools for coding agents

[Connect Codex or Claude Code](docs/user-guide.md#connect-codex-or-claude-code) to WebStorm MCP, then install the [optional Agent Skill](skills/taiga-ui-webstorm-mcp/SKILL.md) from your Angular project:

```bash
npx skills add splincode-taiga-labs/taiga-ui-jetbrains-plugin
```

The skill guides API lookup, design-system review and migrations. Installation requires access to npm and GitHub;
for restricted networks, copy the skill into your client's skill directory using an approved local source.

Ask your agent:

> Add a Taiga UI Save button with a loading state.

Alternatively, save this rule in your Angular repo's `AGENTS.md` or `CLAUDE.md` instead of installing the skill.

```markdown
For Taiga UI changes, use WebStorm MCP with a TypeScript file from the target app.
Get version-matched examples, check verified imports and installed bindings, and run the Angular template check.
```

For both clients, keep the rule in `AGENTS.md` and add `@AGENTS.md` to `CLAUDE.md`.

```mermaid
flowchart TD
    Agent["Codex or Claude Code"] --> MCP["WebStorm MCP · target app file"]
    MCP --> V4["Taiga UI 4 · TuiButton"]
    MCP --> V5["Taiga UI 5 · TuiButton and TuiButtonX"]
```

**Offline:** bundled v4/v5 documentation, installed declarations, local tokens and previously cached CDN icon names.
Use Offline only in plugin settings to block plugin-owned external requests; the AI client has its own connectivity.
See the [acceptance guide](docs/mcp-acceptance.md) to verify a connected IDE.

WebStorm **2025.3–2026.3.x** · [Configuration](docs/user-guide.md#settings) · [Development](docs/ARCHITECTURE.md)
