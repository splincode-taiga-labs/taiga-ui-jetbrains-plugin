# Developer intelligence: implementation status

See [ADR 001](adr/001-developer-intelligence.md) for the design and [issue #165](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/issues/165) for implementation tracking.

## Implemented

- [x] Share the versioned catalogs, package resolution and search across adapters.
- [x] Implement the standalone CLI and portable skills.
- [x] Add Doctor integration status, mixed-workspace findings and CLI discovery.
- [x] Keep IDE mutations permission-checked and add compact catalog search.
- [x] Document the features in README, Marketplace, Pages and the installation guide.

## Verification remaining

- [ ] Verify CI, coverage baseline and the supported WebStorm verifier matrix.
- [ ] Measure MCP retrieval with a live IDE and verify availability in each supported client.

## Headless capability boundary (Focus readiness)

The standalone JVM CLI is not an MCP server or the JetBrains IDE CLI. It reuses the existing engine without
loading an IDE. The following inventory covers the registered Taiga UI MCP tools, not a proposal for new names
or new CLI commands. Shared capabilities do not imply identical output schemas or verification strength.

### Read-only capabilities with standalone equivalents

- `taiga_ui_inspect_project`: `inspect-project` (installed workspace information without IDE session or connection identity).
- `taiga_ui_search_api`: `search` (versioned catalog; CLI does not have the same compact-search controls).
- `taiga_ui_read_api`: `api` (versioned catalog).
- `taiga_ui_get_examples`: `examples` (documented example; no live PSI export verification).
- `taiga_ui_get_generation_context`: `context` (shared installed package data and catalog; optional compact output).
- `taiga_ui_inspect_app`: `doctor`, `validate` and `templates` (workspace diagnostics, offline validation and shared Node
  worker; not a replacement for the IDE PSI inspection or upgrade/migration impact report).
- `taiga_ui_get_migration_guide`: `migration inspect` includes the bundled upgrade guide, not a separate guide command.
- `taiga_ui_search_tokens`: `tokens search` (installed declarations only, not the IDE's effective stylesheet graph).
- `taiga_ui_search_icons`: `icons search` (installed icons or explicit cached CDN selection).
- `taiga_ui_inspect_migration`: `migration inspect` (new plan preview, no execution).
- `taiga_ui_inspect_nx_migration_plan`: `migration inspect` (saved Nx plan preview, no execution).

### No standalone command

- `taiga_ui_api_at`: live PSI position and symbol verification.
- `taiga_ui_check_release`: release-feed lookup.
- `taiga_ui_resolve_token`, `taiga_ui_match_color`: IDE stylesheet resolution and color matching.
- `taiga_ui_convert_rem`: simple conversion, but not a CLI command.
- `taiga_ui_preview_folder_colors`, `taiga_ui_preview_deprecated_tokens`, `taiga_ui_preview_import_fixes`: IDE document,
  PSI and revision-aware previews.
- `taiga_ui_apply_folder_colors`, `taiga_ui_apply_deprecated_tokens`, `taiga_ui_apply_import_fixes`,
  `taiga_ui_run_migration`, `taiga_ui_run_nx_migration_plan`: IDE-confirmed mutation or process execution;
  these operations are intentionally unavailable in the standalone CLI.

The existing `standalone-cli` CI job builds and tests the distribution without WebStorm and runs the installed
POSIX and Windows launchers. `CliAcceptanceTest` verifies mixed versions, offline catalog retrieval without
network requests, read-only migration plans, and fail-closed validation. General CLI reads are offline by
default; only an explicit cache update may use the network. The template worker requires a supported local
Node.js runtime and reports incomplete results when analysis cannot be performed.

Focus EAP verification, technologies enabled and disabled per project, and the IDE CLI extension API are separate
acceptance criteria in [#398](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/issues/398).
Do not claim Focus runtime compatibility based on standalone CLI tests.
