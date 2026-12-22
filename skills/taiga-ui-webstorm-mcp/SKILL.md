---
name: taiga-ui-webstorm-mcp
description: Use whenever an Angular or Nx task involves Taiga UI, including adding or fixing components, forms, and dialogs, reviewing templates, checking imports, finding examples, using tokens or icons, and migrating from v4 to v5. Prefer the active project's Taiga tools in WebStorm and fall back to the bundled local lookup.
---

# Taiga UI through WebStorm MCP

Start with the Taiga xUI Community tools on the connected WebStorm MCP server for the target project. When multiple MCP servers are available, select the project's `taiga-webstorm-*` connection or its existing JetBrains MCP connection. Use a separate Taiga UI MCP server only when the user explicitly requests it.

## Start with the target app

- Select a project-relative TypeScript file in the app being changed. In mixed v4/v5 monorepos, repeat discovery for each app.
- Discover the exposed tools by their names below. Prefer direct typed calls when available. If the IDE exposes only `execute_tool`, inspect its advertised schema and pass a command such as `taiga_ui_get_generation_context --source 'apps/demo/app.ts'` plus the opened `projectPath` when supported. For list arguments use quoted JSON, for example `--names '["components/button"]'`. Do not enable hidden or disabled tools or bypass confirmation.
- Discover descriptors once per connection and reuse lookup results for the same app, installed packages and API. Refresh discovery if the connection or exposed tools change.
- Use `taiga_ui_get_generation_context` once per app when you need broad guidance, or `taiga_ui_inspect_project` for diagnostics or source availability. For a known API, start with the targeted example or installed binding.
- For read-only lookup when MCP is unavailable or its results are incomplete, use the [bundled local helper](references/local-lookup.md). Inspect installed declarations and existing code for evidence that remains unavailable. Report limitations and confirm the installed major.

## Check open WebStorm connections

When asked to check WebStorm connections, call `taiga_ui_inspect_project` with `source: "."` through each configured Taiga WebStorm connection exposed to this agent session. With a multiplexed tool, inspect its advertised schema and select the target project for each call. Report the server name, `webStormConnection`, and `webStormSession` for each successful response. Compare the returned connection ID with the intended server when known. Distinct session IDs confirm distinct open projects or windows. If the client omits a connection or a call fails, report that entry as unverified, blocked only on an explicit denial. A local lookup cannot verify an agent's MCP access.

## Build or update UI

1. Reuse verified results for the same connection, app, dependency revision and target. Invalidate affected bindings after source edits and discard app evidence after a dependency or project change. For missing evidence, call `taiga_ui_get_examples` with the same TypeScript `source` and up to ten relevant API names in `names`.
2. Use `taiga_ui_search_api` with a focused query and small limit to discover unknown APIs. Set `compact: true` when you only need a section ID. Call `taiga_ui_read_api` with that ID when inputs or outputs still need documentation.
3. Check `verifiedExports` and `exportVerification` before adding imports. If an export is unconfirmed, inspect installed declarations rather than treating documentation as proof of availability.
4. For an existing binding, call `taiga_ui_api_at` with its file as `source`, 1-based `line` and 1-based UTF-16 `column`. Installed declarations take precedence over documented examples. Read `bindingComparison` when available: `documentedOnly` does not establish an installed binding, and `otherReceivers` lists known directives on the same element. Check unverified bindings before generating code.
5. Follow local project conventions and make the smallest relevant edit. After the final edit, validate the affected scope once. Repeat only checks whose inputs changed. Apply the [Angular UI validation gate](../taiga-ui/references/angular-ui-validation.md).

For forms or input controls, read [Angular forms with Taiga UI](references/angular-forms.md) before choosing a control or editing its bindings.
For dialogs and overlay interactions, read [Dialogs, focus, and accessibility](references/dialogs-and-focus.md).

For styling, use `taiga_ui_search_tokens` (`source`, `query`) and `taiga_ui_resolve_token` (`source`, `name`). Use `taiga_ui_match_color` with an existing stylesheet as `source` and a literal `color` to check exact matches. Do not choose an ambiguous token without checking its semantic purpose. Use `taiga_ui_search_icons` (`source`, `query`) to find available icons.

## Review or clean up a design system

- Treat requests to check whether Taiga UI usage is correct as read-only reviews of the requested scope. Use `taiga-ui-review` when available. Otherwise, apply the Angular UI validation gate without writing to the project, check for duplicated state and unnecessary wrappers, and report findings with their impact and verification gaps.
- When the user requests changes, fix confirmed issues with the smallest behavior-preserving edit. Rerun relevant checks and review the resulting diff before finishing. Repeat while material issues within the scope remain.
- Call `taiga_ui_inspect_app` with the target app's `source` and `mode: "app"`. If the report is partial, do not claim the entire app is clean.
- Inspect relevant files and use the project's existing checks to confirm findings.
- When requested to fix deprecated tokens in a stylesheet, use `taiga_ui_preview_deprecated_tokens` with `source`. Review the replacements before calling `taiga_ui_apply_deprecated_tokens` with the same source and returned revision. Respect IDE approval.
- When requested to fix incorrect imports in a TypeScript file, call `taiga_ui_preview_import_fixes`, then `taiga_ui_apply_import_fixes` with the same `source` and returned revision after review. Complex imports may still need the IDE quick fix.
- When requested to replace colors in bulk, call `taiga_ui_preview_folder_colors` with `directory`. Show the proposed changes before calling `taiga_ui_apply_folder_colors` with the same directory and returned revision. The IDE requires approval. Do not bypass it or apply a stale preview.

## Migrate from v4 to v5

1. Read `taiga_ui_get_migration_guide` for the app's `source`. This intentionally uses the v5 guide even for a v4 app.
   When the target release is known, call `taiga_ui_inspect_app` with `mode: "upgrade"`, the v4 `source` and exact `targetVersion`. Pass `targetSource` only for an existing local TypeScript reference app. Report verified changes separately from manual review and unknown metadata. Repeat for affected shared libraries. A partial preview never establishes upgrade safety.
2. For a new migration, call `taiga_ui_inspect_migration` with the workspace `directory`. For a saved Nx plan, call `taiga_ui_inspect_nx_migration_plan` instead. Do not regenerate an existing plan or rerun already applied steps without reviewing the implications.
3. After reviewing the plan with the user, call the corresponding `taiga_ui_run_migration` or `taiga_ui_run_nx_migration_plan` with the same directory and returned revision. Respect the IDE's confirmation and any read-only restriction.
4. Inspect the installed versions again, then call `taiga_ui_inspect_app` with `mode: "migration"` for the upgraded app. Apply the Angular UI validation gate and report unresolved findings or partial results.

## Offline and permissions

Offline only uses installed packages, cached CDN icon metadata and cached or bundled documentation. A documentation major is not proof of minor-version compatibility. Missing sources, unconfirmed exports and partial findings must be reported explicitly.

For CDN-only projects, inspect `sources.cdnIconCache` in Project Doctor when icon lookup is unavailable. The user can populate the cache via Refresh catalog in the icon browser under Cache first or Online. Never switch the network mode automatically. For an offline acceptance run, check `networkPolicy` and compare `networkRequests` before and after read-only calls. Missing counters or changed counts do not establish a successful offline run.

The plugin's network policy does not control the AI model or Angular/Nx package installation. Do not bypass IDE permissions, corporate network restrictions, or user confirmation. Do not send workspace content to external documentation services.

For known components, batch names in one `taiga_ui_get_examples` call. When the descriptor supports `compact`, request it for overlapping names. Follow a `reference` to the earlier result with the same `sectionId` in this response. Reuse its export verification, including uncertainty. A missing reference target requires a focused lookup. Never promote documented selectors to installed binding evidence.

After resolving the app and installed major, follow [local learning](../taiga-ui/references/learning.md) once per app when permitted. Use recall before deciding. In writable tasks, record confirmed corrections only when authorized. Never train during read-only work.
