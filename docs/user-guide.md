# Taiga xUI Community user guide

## Use Taiga UI with your agent

Install the plugin from [Marketplace](https://plugins.jetbrains.com/plugin/34582) and open your project. The plugin installs all bundled Agent Skills and the WebStorm skill's local lookup tools. Ask your agent for the UI you need.

> Add a Taiga UI Save button with a loading state to the payroll app.

### Connect Codex or Claude Code

If the Taiga tools are already available, no setup is needed. Otherwise:

1. Open **Tools → Taiga UI: Connect WebStorm MCP** (also available in plugin settings).
2. Select your agent.
3. Reopen the agent from the workspace root.

The status below the button shows global skills, saved Taiga connections for the current project, and the WebStorm
MCP server state. Open **Skill details** to view each shared and Claude Code skill's status, path and any symlink target.
If your agent uses a separate configuration directory, choose it under **Advanced agent
profiles**, apply, then use **Connect WebStorm MCP**. Leave the fields blank to use the default setup. After a
successful project tool call the server row confirms that a Taiga tool was called in the current IDE session.

To check several connections from your agent, ask it to use the Taiga WebStorm skill to check all available
Taiga connections and report the WebStorm session returned by each.

Connections are scoped to the current project and WebStorm profile. If the connection action is unavailable,
enable the bundled **MCP Server** plugin and use its [client setup](https://www.jetbrains.com/help/webstorm/mcp-server.html).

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

### Why the file matters

The source file determines which installed Taiga UI version the plugin uses. A single WebStorm connection can serve both v4 and v5 apps.

```mermaid
flowchart TD
    Query["Request Button and ButtonX examples"]
    Query --> Legacy["Source in apps/legacy"]
    Query --> Modern["Source in apps/modern"]
    Legacy --> V4["Taiga UI 4 · TuiButton"]
    Modern --> V5["Taiga UI 5 · TuiButton and TuiButtonX"]
```

In **Offline only** mode, the plugin uses local packages and cached or bundled docs. The AI client manages its own
model connection. [MCP tools and example calls](#mcp-tool-reference)

### Corporate gateway rejects MCP tools with HTTP 403

If your corporate MCP client connects and WebStorm returns the tools in `tools/list`, but the model gateway reports
`Security Guardrail Triggered: Malicious MCP detected` before any invocation, ask the gateway owner to review the
tools. Tool discovery confirms the local IDE connection, not gateway approval.

For a read-only pilot, keep **Expose Taiga UI tools via MCP** enabled, turn off **Allow write operations via MCP**,
and set **Network access** to **Offline only** in **Settings → Tools → Taiga UI**. This mode blocks outbound
requests owned by the plugin. The local WebStorm MCP transport and the client's model connection have their own
settings. Migration commands, when enabled and confirmed, use the Angular or Nx CLI's network configuration.

#### Export descriptors for review

From a checkout of the plugin repository, run the following with Python 3.9 or newer.
Use the local URL from WebStorm's **Copy SSE Config** and the same IDE build, plugin version, and tool
exposure settings intended for the corporate client.

```bash
python3 scripts/export-mcp-descriptors.py 'http://127.0.0.1:<port>/sse' --output taiga-mcp-tools.json
```

The export reads all pages of WebStorm's live `tools/list` and includes `name`, `description`, `inputSchema`,
and `annotations` when supplied. It does not call tools. Share the JSON privately with the gateway owner along
with the IDE and plugin versions and the gateway error reference, if available.

#### Gateway owner actions

1. Confirm the supported admission process and any network restrictions for local read-only tools.
2. Review the descriptors and approve the pilot tools through the official allowlist or attestation process.
   If attestation is required, agree on the contract before changing the plugin.
3. After approval, test with your corporate MCP client in an Angular project. Use the same project-relative app
   file as `source` to call `taiga_ui_inspect_project`, then `taiga_ui_search_api` with `query: "Button"`. Pass the returned
   `sectionId` to `taiga_ui_read_api`. Record the three actual `tool_result` responses, the installed Taiga UI
   version, and the returned API entry.

### MCP tool reference

All supported WebStorm versions expose native MCP read-only, destructive and open-world hints for Taiga tools.

Local diagnostics and previews are marked read-only; release lookup may contact GitHub. Documentation and icon lookup can refresh IDE caches in Online mode, so their hints conservatively describe possible cache writes. This is separate from project write access: only Apply and Run tools can change project files, and they still require confirmation. Annotations are advisory, not authorization or an offline guarantee.

| Area                                  | MCP tools                                                                              |
| ------------------------------------- | -------------------------------------------------------------------------------------- |
| Project Doctor and releases           | `taiga_ui_inspect_project`, `taiga_ui_check_release`                                   |
| API docs and installed bindings       | `taiga_ui_search_api`, `taiga_ui_read_api`, `taiga_ui_api_at`                          |
| Code generation and examples          | `taiga_ui_get_generation_context`, `taiga_ui_get_examples`                             |
| Design tokens and exact color matches | `taiga_ui_search_tokens`, `taiga_ui_resolve_token`, `taiga_ui_match_color`             |
| Folder color replacement              | `taiga_ui_preview_folder_colors`, `taiga_ui_apply_folder_colors`                       |
| Icon catalog and CSS units            | `taiga_ui_search_icons`, `taiga_ui_convert_rem`                                        |
| New Angular or Nx migration           | `taiga_ui_get_migration_guide`, `taiga_ui_inspect_migration`, `taiga_ui_run_migration` |
| Saved Nx migrations                   | `taiga_ui_inspect_nx_migration_plan`, `taiga_ui_run_nx_migration_plan`                 |

For a CSS, Less, or SCSS file, `taiga_ui_preview_deprecated_tokens` lists explicit deprecated-token replacements.
Call `taiga_ui_apply_deprecated_tokens` with the same `source` and returned `revision` to review the exact diff in WebStorm.
Tokens without an explicit replacement are left unchanged.

For a TypeScript file, `taiga_ui_preview_import_fixes` finds single named imports with one verified target package.
`taiga_ui_apply_import_fixes` accepts the same `source` and `revision` and requires IDE diff approval.
Imports that require splitting or merging are left to the existing IDE quick fix.

To make a change, preview it and pass the returned `revision` to the Run or Apply tool with the same directory.
WebStorm shows a confirmation before either action changes the workspace.

The v4-to-v5 migration guide is also available from the built-in v5 snapshot in **Offline only** mode.

For an entity returned by `taiga_ui_api_at`, `bindingComparison` compares published binding names with the selected
installed declaration. `documentedOnly` is not proof that a binding is unavailable on the entire element; `otherReceivers`
lists known matching directives that receive it. If installed metadata or documentation is missing, the result explicitly
reports the comparison as unavailable. Installed declarations remain authoritative for supported bindings and types.
Release lookup reports `freshness` as `fresh`, `stale`, or `unavailable`. A cached version older than six hours
remains usable but cannot confirm the current latest release. Failed refreshes do not reset its freshness.

WebStorm's built-in `get_file_problems` tool also reports enabled Taiga UI inspections, including incorrect imports,
unknown or deprecated design tokens, and invalid event modifiers. See the [MCP sandbox guide](local-debugging.md#mcp-tools)
for sample calls and smoke tests.

## Contextual documentation

Hover a Taiga UI component, directive, pipe, or input/output to see its purpose and relevant API directly in the editor. Input cards show every directive that receives the binding, including inherited declarations and exposed `hostDirectives` aliases, using Angular's selector matching and component import scope. Installed declarations provide cards even when online documentation is unavailable or omits the input. Component and directive cards show parameters immediately; clicking a parameter opens its focused description. Inputs and outputs use vertically stacked rows with compact types, descriptions and known defaults. Empty API tabs are hidden. Pipe cards show their arguments, result, and recalculation behavior when that information is available.

Use **Pin** to keep a card open while editing; **Unpin**, **Close**, or Escape dismiss it when appropriate. Binding cards distinguish the current value from a library default and show required inputs, expanded type aliases, and accepted transform types when available. Literal choices can update an existing static input when its finite string type is confirmed by every receiver of that binding. The edit supports Undo and refuses to overwrite a binding that changed after opening the card. Larger editable sets have value search. Dynamic expressions and documentation-only choices remain informational.

Hovering `iconEnd`, `iconStart`, or another icon input with a static `@tui.*` value shows its SVG preview and a **Choose icon** action directly in the input card. The chooser also fills an existing empty string input, searches the project's existing icon catalog, and replaces the selected literal with undo support. Element cards also offer icon previews. Dynamic expressions remain untouched.

Cards can add a missing required input with an empty expression ready to fill in, or rename a deprecated binding when the installed declaration explicitly identifies a compatible replacement. Both actions support Undo and check that the element has not changed. Adding a required input keeps keyboard focus in the editor so its expression can be entered immediately. Cards link to locally resolved source definitions and official documentation; examples are opened on demand.

Use the Inputs, Outputs and Examples tabs to inspect the installed API. A parameter opens its focused card; Back returns to the previous view. The header links to the official documentation. Code examples use the editor color scheme and flattened single-element examples receive readable indentation. Cards have no Details disclosure or clipboard buttons. Angular quick fixes opens the IDE's context actions at the tracked source target, including available import fixes. Use WebStorm's **Quick Documentation** action or open documentation from the completion list for the native view.

Use **Show Taiga UI Card** from Find Action or the editor context menu, or press **Alt+Shift+Q**, to open the same interactive card at the caret without mouse hover. Use **Tab/Shift+Tab** to reach its actions, **Enter/Space** to activate buttons and links, **Escape** to close it. The explicit action works even when mouse-hover documentation is disabled in IDE settings. Loading and indexing show progress; an unavailable caret target offers Angular quick fixes.

Code changes invalidate the card's source-changing actions, including changes to component imports and installed declarations. A stale card keeps navigation available and offers **Refresh** / **F5** to resolve the current API. Refresh preserves the browsed member, Back navigation, scroll position, and a pinned card's position and size. Successful value and template edits refresh the card automatically; Undo/Redo require refreshing before another edit. If its source target was deleted or renamed outside the card, reopen the card at the caret.

## Browse and search the Taiga UI API

Open **Taiga UI** on the right-hand tool window bar to browse components, directives, pipes and other APIs by category. The search field filters the tree by name, public symbol or selector. Select an entry to see its package and summary, then press **Enter** in the tree or click **Open Documentation**.

When the IDE project contains multiple supported Taiga UI installations, the **API** tab offers a project selector under the search field. Each option shows the installed version and its project path relative to the workspace root. Choose a project to keep browsing its API while editing files elsewhere, or select **Auto (current file)** to follow the editor. Click **Reload** after changing workspace dependencies.

Open the **Taiga UI** tab in Search Everywhere (press **Shift** twice) to search the API for the active file. Search Everywhere and the API tab in Auto use the project root when no file is selected. Taiga UI 4 and 5 documentation is available from built-in snapshots on a fresh offline installation. Choose **Online** (default), **Cache first**, or **Offline only** in **Settings | Tools | Taiga UI**.

## Select and accessible names in Angular templates

See [Review Angular templates](angular-templates.md) for an on-demand scan of a saved app and batch Select fixes.

These inspections use the installed declarations in the component's Angular scope. Select checks and generation support matching stable 4.x or 5.x versions of `@taiga-ui/core` and `@taiga-ui/kit`. The plugin reads the dropdown directive in `TuiTextfield` and the selector of `TuiDataListWrapperComponent` to choose the syntax. It skips missing or conflicting declarations. A compatible new minor or patch release needs no plugin update.

| Tested examples         | Dropdown                                          | Option                                  |
| ----------------------- | ------------------------------------------------- | --------------------------------------- |
| 4.69.0, 4.93.0, 4.112.0 | `*tuiTextfieldDropdown` with `new` on the wrapper | `<button tuiOption new [value]="item">` |
| 5.18.0, 5.36.0          | `*tuiDropdown` without a `new` requirement        | `<button tuiOption [value]="item">`     |

For a template shared across app or package boundaries, the editor and Project Doctor skip Select findings when they cannot establish one installation for both the component and the template. Check each application's own template with its installed dependencies. A skipped warning does not prove that the shared template works in both apps.

The option inspection needs a working sibling with a `[value]` binding. In 5.36.0 Angular marks this input optional, but clicking an unbound option in the tested Select leaves the control unchanged.

### Generate a Select

Open an empty `*.component.ts` file under `src/app`, press **Alt+Enter**, and choose **Generate Taiga UI person Select**. Review the IDE preview before applying. Undo restores the empty file. The standalone example binds an accessible Person field to a reactive form control with Ada and Lin as options. Customize the selector, name and items before integrating it into your app.

The action checks the local imports and declarations for the active application. It needs an application `project.json` or a single application in `angular.json` at the parent of `src`. It skips existing code and unresolved packages. It does not install packages, configure providers or add a root component. The host must already be configured for Taiga UI.

### Accessible names

The editor and Project Doctor check two cases verified in Chromium on the releases above.

- An empty `button[tuiIconButton]` with a static `iconStart="@tui.eye"` needs an action name such as `aria-label="Show password"`.
- An `input[tuiSelect]` in a plain `tui-textfield` needs a name. For example, reference visible text with `aria-labelledby="person-label"` and `<span id="person-label">Person</span>`. The editor defers to the native HTML input label inspection when enabled.

The checks skip potential name sources such as projected content, wrapping labels, IDs, ARIA bindings and extra directives. They do not validate the text or resolve dynamic labels. Choose wording that describes the action or field. No label is generated automatically.

Check the rendered accessibility tree and test keyboard interaction for [buttons](https://www.w3.org/WAI/ARIA/apg/patterns/button/) and [comboboxes](https://www.w3.org/WAI/ARIA/apg/patterns/combobox/). Verify [dialog focus](https://www.w3.org/WAI/ARIA/apg/patterns/dialog-modal/) on open, Tab, Escape and return to the opener at runtime.

## Project Doctor

Open **Taiga UI → Doctor** to see installed packages and their versions for the active file. The tab flags differences
within the Taiga UI release family and shows independently versioned packages in the same list. In a monorepo, open a
file from the application you want to check. Select a package and click **Open package.json** to inspect its installed
manifest. Click **Reload** after installing or updating dependencies.

The Doctor tab also shows which installed packages provide design tokens, the configured icon source, and the
documentation cache status for the active Taiga UI version. Open the corresponding documentation directly from the tab.

Click **Analyze App** to run the Taiga UI inspections for the active application. WebStorm groups wrong-package imports,
unknown or deprecated design tokens, and invalid event modifiers in its inspection results. Select a finding to jump to
the source and use the existing quick fix when one is available.

### Preview a v4 to v5 upgrade

Before running schematics, call `taiga_ui_inspect_app` in WebStorm MCP. Choose an exact stable v5 version. If you have an app with that version installed in the same workspace, pass one of its TypeScript files as `targetSource`.

```json
{
    "source": "apps/store/src/app/product.html",
    "mode": "upgrade",
    "targetVersion": "5.36.0",
    "targetSource": "apps/reference/src/main.ts",
    "limit": 20
}
```

The preview reads local files only. It never installs the target, invokes a CLI or changes a migration plan. Omit `targetSource` if no reference app exists. In that case `targetSelectMetadata` is `unknown`, even when the guide covers v5. The requested version alone does not establish that a release exists.

- `confirmed_change` compares a resolved Select dropdown in an external v4 template with the verified v5 Select bundle. For example, check the change from `*tuiTextfieldDropdown` to `*tuiDropdown` and test selection after migration. Both installations must provide evidence of the syntax change.
- `manual_review` includes legacy imports, wrong-package imports, locally deprecated tokens, exact migration TODOs and Select candidates without verified target declarations. These are not claims of removal in a specific release.

The report always sets `partial` because it covers selected patterns. Check `scanTruncated` separately. The scan inspects at most 500 source files of up to 1 MiB each and returns up to 50 findings. Run it separately for each affected app and shared library with a resolvable local v4 installation. The preview does not infer a shared library's consumers.

### Run and review a migration

To upgrade from Taiga UI 4, right-click a workspace folder in the Project view and select **Taiga UI → Run v4 to v5 Migration**.
Confirm the workspace directory to run the official Angular CLI or Nx migration. Follow the output in the **Run** window.
The workspace must have Taiga UI CDK 4 and its local CLI installed.

If Nx has already generated a plan, use **Taiga UI → Run Existing Nx Migration Plan** to review and run
`migrations.json` for the workspace. Nx runs the entire file. Steps that already ran may run again.

With WebStorm's MCP Server enabled, a connected agent can inspect the saved plan and run it after you confirm in the
IDE. The [MCP tools](#mcp-tools-for-coding-agents) also expose project diagnostics, API lookup, tokens, and icons.

With Taiga UI 5 installed, click **Analyze v4 to v5 Migration** to review the remaining findings. The results
include migration TODOs, remaining `@taiga-ui/legacy` imports, deprecated design tokens, and wrong-package imports.
Select a finding to open the source. The guide is available in the Doctor tab and in the migration inspection descriptions.

Click **Copy Report** in the Doctor tab to copy a Markdown summary of installed packages, version mismatches, and source
status. It contains no local file paths, so it can be shared in an issue or team chat.

## Taiga UI release notifications

WebStorm's **Notifications** tool window shows when a newer stable release is available for the Taiga UI major version
used by your active workspace. Select **View release on GitHub** to see the release notes. Manage these entries under
**Settings → Appearance & Behavior → Notifications → Taiga UI Releases**.

## TypeScript imports

When a named import uses the wrong Taiga UI package, press **Alt+Enter** on the highlighted symbol to move it to the package that exports it. Suggestions use the packages installed for the current file and are available when exactly one package exports the symbol.

## Design tokens

### Token Explorer

Open **Taiga UI → Tokens** and search by token name. Select a result to see its resolved values, color previews,
project overrides, and reference chains. Use the source icon beside a value to open its declaration, or **Copy var()**
to copy a CSS reference. The list follows the active file's Taiga UI scope and marks names that are only known to the
catalog. Use **Reload** after editing styles or installing packages while staying in the same file.

### Check internal token usage

The editor and Doctor flag direct references to installed `--tui-const-*` constants in CSS, Less and SCSS declarations.
The weak warning names the package. Choose a public token by purpose in the Token Explorer. Equal colors can serve different roles.
The inspection skips catalog-only names, deprecated tokens, project overrides and names declared in the same file.
Unknown-token corrections, hover suggestions and completion exclude package constants. Project-owned names remain available.

### Replace a color with a token

Put the caret on a standalone hex, `rgb()`, or `rgba()` value in CSS, Less, or SCSS and press **Alt+Enter**. Choose
**Replace with var(…)** or select a token from the list when several share the color. The action uses the active
project's token values and offers matches that resolve to the same color across Taiga UI themes and platforms.
Internal `--tui-const-*` tokens are excluded from suggestions.

Right-click a folder in the **Project** tree and choose **Taiga UI → Replace Colors with Taiga UI Tokens** to process
CSS, Less, and SCSS files in that folder and its subfolders. Select a file in the preview to inspect its diff and click
**Apply Changes** to update the stylesheets. A single exact match replaces the color. When several tokens match, the
preview shows a CSS comment with the options beside the original color. **Cancel** discards the preview. Undo reverts
all edits from the run together.

### Completion

Inside CSS, Less, and SCSS `var(...)` expressions, typing `--tui-` opens WebStorm's native completion with design-token names from installed Taiga UI packages and project styles.

```css
.button {
    color: var(--tui-text-primary);
}
```

The selected completion item shows a side preview with the effective value, platform/theme variants, and a color swatch when applicable. Deprecated tokens remain discoverable but are visually marked as deprecated.

### Hover preview

Hovering a complete Taiga UI token reference shows its resolved values and sources.

The popup can display:

- effective desktop/mobile and light/dark values;
- color previews;
- project overrides and installed-package values;
- reference chains for tokens that use other `var(...)` values;
- deprecation details and an explicit replacement when the installed token source provides one;
- navigation to the source declaration.

### Unknown-token inspection

Unknown `--tui-*` references are highlighted in CSS, Less, and SCSS.

```css
.demo {
    color: var(--tui-text-primry);
}
```

When a safe match exists, the plugin offers a `Replace with ...` quick fix. Ambiguous or distant names remain warnings without an unsafe automatic replacement.

### Deprecated-token inspection

When an installed or project token declaration is explicitly documented with `@deprecated`, usages are marked as deprecated in CSS, Less, and SCSS. If the metadata names exactly one replacement `--tui-*` token, the plugin offers a `Replace with ...` quick fix.

Replacement names are read from the token source metadata for the installed project version; the plugin does not infer migration targets by fuzzy matching. A project-defined override suppresses package deprecation for the same token name unless the local declaration is itself explicitly deprecated.

### Project overrides

Token completion and value previews include reachable project CSS/Less/SCSS declarations in addition to installed Taiga UI packages.

Project overrides are shown separately from package values so it is clear which value is effectively applied.

## CSS units

### `rem` to `px` inlay hints

CSS, Less, and SCSS declarations with literal `rem` values show their pixel equivalents as unobtrusive editor hints using the browser default root size of `16px`. The same hints are shown for CSS injected into Angular component `styles` template literals.

```css
gap: 1rem;             16px
min-width: 21rem;      336px
```

Angular template style bindings with numeric `rem` literals show the same conversion next to the binding value:

```html
<tui-icon [style.font-size.rem]="1" />
<!-- editor hint: 16px -->
<tui-icon [style.border-width.rem]="0.25" />
<!-- editor hint: 4px -->
```

Dynamic expressions such as `[style.width.rem]="size"` are not evaluated. Multiple `rem` values on the same stylesheet declaration are shown in source order. Inlay hints are visual editor decorations and do not modify the source file.

## Icons

### `@tui.*` completion

Inside JavaScript, TypeScript, HTML, and Angular templates, typing `@tui.` opens native completion with icon names available to the current project.

```ts
const arrow = '@tui.a-arrow-down';
const flag = '@tui.flags.ab';
```

```html
<button iconStart="@tui.fancy.medium.info-circle">Save</button>
<button [iconStart]="'@tui.fancy.medium.info-circle'">Save</button>
```

Nested icon directories become dot-separated names. For example:

```text
@taiga-ui/icons/src/flags/ab.svg
→ @tui.flags.ab
```

### Public and proprietary icons

For public projects, icon names come from the installed `@taiga-ui/icons` package.

When `@taiga-ui/proprietary` is installed, the plugin uses proprietary icons instead:

1. installed `@taiga-ui/tds-icons` when available;
2. otherwise the T-Bank design-token icon catalog as a fallback.

Successful CDN catalogs are cached on disk in the IDE system directory, outside the project.
In **Online**, icon lookup refreshes an expired catalog after 15 minutes; a failed refresh retains the last valid snapshot.
**Cache first** and **Offline only** can search a previously cached catalog without fetching it.
Use **Refresh catalog** in the icon browser to populate or update the cache explicitly in Cache first or Online.
Offline only blocks remote refresh.
Project Doctor reports the CDN disk cache's freshness, icon count and retrieval timestamp without probing the network.
The cache contains catalog metadata, not downloaded SVG previews.

### Check icon names

The editor and Doctor underline a static `@tui.*` name when it is absent from the app's local icon catalog.
For example, `<tui-icon icon="@tui.eyee" />` gets a spelling hint if the installed catalog contains only `@tui.eye`.
Check your custom resolver before changing the name. Press **Alt+Enter** to choose from up to three similar local names in the same icon group.
The fix changes only the name, preserves Angular quotes and supports Undo. If the file or catalog changes, rerun the inspection.

The check requires an unambiguous Angular input on a supported Taiga UI core icon or button directive.
It skips dynamic expressions, asset paths, incomplete local catalogs and CDN-only setups, including cached remote lists.

### Icon preview

Selecting an `@tui.*` completion item shows its SVG preview beside the completion list.

Hovering a complete icon reference shows the same preview after a short delay. The preview is HiDPI-aware and remains sharp on Retina displays.

## Project-aware discovery

Tokens and icons come from the nearest installed packages and reachable project styles. Apps in a monorepo can use different Taiga UI versions without changing plugin settings.

## Settings

Open **Settings → Tools → Taiga UI** to configure the plugin for all projects in the IDE.

![Taiga UI settings in WebStorm, including design token previews, API cards, network access, and MCP controls](../demo/public/screens/plugin-settings.webp)

- **Show completion preview** displays resolved values and color swatches beside the selected design-token suggestion.
- **Show hover popup** displays a token's values and sources when you hover over a `var(--tui-…)` reference.
- **Show API cards on hover** opens API cards over Taiga UI components, directives, pipes, and bindings. **Show Taiga UI Card** opens the card on demand.
- **Expose Taiga UI tools via MCP** controls whether connected clients can use Taiga UI tools.
- **Allow write operations via MCP** controls applying color replacements, deprecated-token and import fixes, and running migrations. Both MCP checkboxes are enabled by default; changes still require confirmation. Turn off write operations to restrict Taiga UI MCP tools to search, diagnostics, and previews.
- **Network access** controls the plugin's requests for documentation, CDN icons, and release information. **Online** is the default and allows automatic requests and release notifications; cached data may still be used. **Cache first** avoids background requests and allows manual documentation refreshes. **Offline only** blocks even explicit plugin network requests. Previously persisted choices are retained. Profiles without a stored network mode, including those that relied on the former Cache first default, now use Online. Select Cache first or Offline only explicitly if you need to avoid automatic requests.

Review requests remain read-only even when write operations are enabled. The [review skill](../skills/taiga-ui-review/SKILL.md) requires read-only tools and checks, but cannot enforce restrictions on the agent's own terminal or other tools. For enforced read-only review, use an agent sandbox and restrict its write-capable tools, including MCP writes.

MCP access changes take effect for new calls after **Apply**. JetBrains MCP caches its tool list, so restart the IDE and reconnect the client if it still shows an old list.

To enable or disable **Taiga xUI Community**, go to **Settings → Plugins → Installed**. The **Open Plugins settings** link opens the Plugins page. Use **Open MCP Server settings** to manage AI client connections and, where available, use **Exposed Tools** to manage individual Taiga UI tools.

## Compatibility

The plugin supports **WebStorm 2026.2 through 2026.3.x** (IntelliJ Platform builds `262.8665.259` through `263.*`).

CI runs JetBrains Plugin Verifier against:

- **WebStorm 2026.2** — the minimum supported IDE;
- **WebStorm 2026.2.3** — a later patch of the previous major version;
- **WebStorm 2026.3** — the latest supported major version, including build `WS-263.7307.202`.

The plugin is built against WebStorm 2026.2 and targets Java 25 bytecode. The standalone CLI still targets Java 21. Compatibility with new IDE major versions is checked by the JetBrains Plugin Verifier before publication.

## Development

[Architecture](ARCHITECTURE.md) · [Roadmap](roadmap.md) · [Local debugging](local-debugging.md) · [Releasing](releasing.md)

## Developer intelligence settings

Open **Settings → Tools → Taiga UI → Documentation cache** to view or reload the active app's API catalog.
**Export Agent Skills** provides the portable skills for manual installation. See [CLI and skill setup](agent-integration.md#install-agent-skills).
