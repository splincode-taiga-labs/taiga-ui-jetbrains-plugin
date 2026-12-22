## Build or update UI

1. Reuse verified results for the same connection, app, dependency revision and target. Invalidate affected bindings after source edits and discard app evidence after a dependency or project change. For missing evidence, call `taiga_ui_get_examples` with the same TypeScript `source` and up to ten relevant API names in `names`.
2. Use `taiga_ui_search_api` with a focused query and small limit to discover unknown APIs. Set `compact: true` when you only need a section ID. Call `taiga_ui_read_api` with that ID when inputs or outputs still need documentation.
3. Check `verifiedExports` and `exportVerification` before adding imports. If an export is unconfirmed, inspect installed declarations rather than treating documentation as proof of availability.
4. For an existing binding, call `taiga_ui_api_at` with its file as `source`, 1-based `line` and 1-based UTF-16 `column`. Installed declarations take precedence over documented examples. Read `bindingComparison` when available: `documentedOnly` does not establish an installed binding, and `otherReceivers` lists known directives on the same element. Check unverified bindings before generating code.
5. Follow local project conventions and make the smallest relevant edit. After the final edit, validate the affected scope once. Repeat only checks whose inputs changed. Apply the [Angular UI validation gate](../../taiga-ui/references/angular-ui-validation.md).

For forms or input controls, read [Angular forms with Taiga UI](angular-forms.md) before choosing a control or editing its bindings.
For dialogs and overlay interactions, read [Dialogs, focus, and accessibility](dialogs-and-focus.md).

For styling, use `taiga_ui_search_tokens` (`source`, `query`) and `taiga_ui_resolve_token` (`source`, `name`). Use `taiga_ui_match_color` with an existing stylesheet as `source` and a literal `color` to check exact matches. Do not choose an ambiguous token without checking its semantic purpose. Use `taiga_ui_search_icons` (`source`, `query`) to find available icons.
