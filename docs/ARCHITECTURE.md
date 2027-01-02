# Architecture

This document describes subsystem boundaries, data sources, caches, and threading rules. Update it in the same PR when one of these contracts changes. For product features, see [README](../README.md).

## Architecture overview

Design tokens, icons, and documentation have separate project-data pipelines. Editor features use project services for discovery and cached data; stateless CSS unit helpers stay in the editor layer. Installed packages are authoritative for API availability and source changes. Remote docs only enrich local data.

```mermaid
flowchart LR
    Editor["WebStorm editor"]

    subgraph TokenFeatures["Design token features"]
        TokenCompletion["Token completion"]
        TokenInspection["Unknown-token inspection"]
        TokenHover["Token hover"]
    end

    subgraph UnitFeatures["CSS unit helpers"]
        RemInlay["rem → px inlay hints"]
    end

    subgraph IconFeatures["Icon features"]
        IconCompletion["Icon completion"]
        IconHover["Icon hover"]
    end

    subgraph Services["Project services"]
        TokenNames["Token-name service"]
        TokenResolution["Token resolution service"]
        IconCatalog["Icon catalog service"]
        IconRenderer["SVG preview renderer"]
        DocsIndex["Version-aware docs index"]
    end

    subgraph Sources["Data sources"]
        Packages["Installed Taiga UI packages"]
        ProjectStyles["Project CSS / Less / SCSS"]
        LocalIcons["@taiga-ui/icons / tds-icons"]
        IconCdn["T-Bank CDN fallback"]
        OfficialDocs["taiga-ui.dev llms-full.txt"]
        DocsDiskCache["Last successful docs snapshot"]
    end

    Editor --> TokenCompletion
    Editor --> TokenInspection
    Editor --> TokenHover
    Editor --> RemInlay
    Editor --> IconCompletion
    Editor --> IconHover

    TokenCompletion --> TokenNames
    TokenInspection --> TokenNames
    TokenCompletion --> TokenResolution
    TokenHover --> TokenResolution

    TokenNames --> Packages
    TokenNames --> ProjectStyles
    TokenResolution --> Packages
    TokenResolution --> ProjectStyles

    IconCompletion --> IconCatalog
    IconHover --> IconCatalog
    IconCatalog --> LocalIcons
    IconCatalog --> IconCdn
    IconCatalog --> IconRenderer

    DocsIndex --> Packages
    DocsIndex --> OfficialDocs
    DocsIndex --> DocsDiskCache
```

## Content modules

The plugin distribution uses Plugin Model v2 with a required base content module, an optional IDE module,
and an optional native MCP module. The base compiles the existing shared core and the file-local rem and
HTML event features without JavaScript, AngularJS, CSS or MCP Server on its compile classpath. Language
registrations use platform extension points and language IDs; they do not activate language plugins.
The IDE module owns the indexed and technology-dependent registrations. Native MCP depends on the IDE and base
modules and preserves all 24 descriptors and the plugin ID.

Source selections are disjoint. Kotlin friend paths are limited to our modules, including root integration
tests. The ZIP verifier checks module ownership and forbidden technology class references in the base.
CI exercises WebStorm with AngularJS disabled and uses the platform test product on the same WebStorm runtime
for JavaScript, CSS and JSON (which may be essential to an IDE product). Each run requires the selected plugin to
be disabled, base HTML completion in Dumb Mode and the IDE and MCP actions to be absent. This is a simulated
missing-technology runtime, not Focus EAP acceptance.

## Shared developer intelligence

The plugin and standalone CLI compile the same sources under `core/src/main/kotlin` and ship the same
versioned documentation from `core/src/main/resources`. Package discovery, API matching, catalog storage,
icon catalogs and migration inspection run with JVM dependencies. IDE adapters provide the cache path,
active source, PSI and write confirmations. CLI reads use local data and refresh on explicit request.
See [ADR 001](adr/001-developer-intelligence.md) and the [implementation status](developer-intelligence-plan.md).

The WebStorm MCP skill bundles the CLI libraries and launchers. At startup, the installer records the IDE's Java executable and stages all bundled skills.

- The installer synchronizes plugin-owned skills in the shared `~/.agents/skills` location without network or npm access.
- Agents that read the shared directory discover the bundle there. The installer uses symbolic links for Claude Code profiles, when supported by the file system and permissions.
- The installer preserves unmarked directories and external links. It can adopt the exact WebStorm skill from the signed 0.11.0 release by content, excluding the machine-local Java path.
- The launchers resolve their runtime from the installed skill directory.

All five agent skills share [optional local learning](../skills/taiga-ui/references/learning.md).
The agent runs the installed Python helper outside the IDE. Its SQLite state lives outside the managed skills and
workspace, keyed by canonical app directory and installed major. The IDE never starts a model or installs Python packages.
Only explicit training uses Google Harness² with synthetic cases. Stored question IDs cannot modify skill instructions,
tool permissions or installed API evidence.

## Project Doctor

The **Doctor** tab loads an on-demand package report for the active file, with the IDE project root as the fallback.
It uses the existing package locator, including its installed package scope rules, and reads versions from installed
manifests in the background. It compares packages published together from the Taiga UI monorepo (including addons, i18n and testing) against installed
`core` (or another package from that family when `core` is unavailable). Independently versioned packages appear in
the report without participating in the comparison. The tab supports explicit reload after dependency changes.

Documentation major-version detection and CLI package validation use the same release-family list as Doctor. The report reuses the active package scope for design-token source discovery, icon source selection, and documentation
major-version detection. It also displays the application-wide Taiga UI network policy and bundled snapshot availability. Source status checks run off the EDT. They use package metadata, icon directories, the
in-memory documentation index, and metadata for its disk cache file (regular, nonempty, and at most 4 MiB). This status does not establish that the content parses successfully. They do not load catalogs, parse cached documentation, or make network requests.

**Analyze App** resolves the active application's directory using Nx project markers, Angular workspace project roots,
or the nearest npm package boundary. It passes that directory and a temporary profile containing the existing Taiga UI
inspections to WebStorm's batch inspection runner. WebStorm owns background analysis, cancellation, the results view,
and quick fixes. The temporary profile leaves the user's inspection profile unchanged.

For Select inspections, Angular resolves the component and directive receivers in the current template. When the template lives in another directory, it must share the component's nearest project boundary and resolve the same core and kit package roots. This bounded check avoids attributing one consumer's Select syntax to a shared template across projects. It does not enumerate consumers or follow imports outside the Doctor scope.

The Project view migration action resolves the nearest Angular or Nx CLI workspace above the selected folder and
shows the workspace root before running the official v4 to v5 update. Nx resolves through the installed package's `bin` mapping and runs with the selected Node executable. The project service serializes migrations and
runs the local CLI in the background. Nx generates and executes its migration plan in separate steps.
Both generated and saved plans are read from regular files, bounded to 4 MiB of UTF-8 before parsing, and must contain the Taiga UI v5 migration before execution; installing CDK v5 alone does not establish that the migration ran. Before starting a new migration and after successful CLI execution, the installed CDK manifest must contain the canonical package name and expected major version. An npm alias to a different package does not satisfy either check.
The Run window streams CLI output and the IDE refreshes files after the process finishes or is cancelled. Both native and MCP migration paths save only unsaved documents inside the selected workspace after confirmation. An unsaved migrations.json is rejected before saving any workspace documents; a vetoed or incomplete save blocks CLI execution.
The saved-plan action resolves the same workspace, requires the Taiga UI v5 migration in its existing
`migrations.json`, and previews every entry. It rechecks the full file, workspace manifest, installed Nx and CDK manifests, and resolved CLI entry path and content after confirmation.
It runs the plan through Nx without regenerating it or relying on the initially installed Taiga UI major.
A missing CDK manifest is recorded separately from an installed one; this is a revision check, not a hash of the entire dependency graph.

The optional WebStorm MCP toolset uses the same project directory rules, plan readers, confirmation dialogs, project
migration lock, and CLI process. Inspection returns commands for a new migration or ordered entries for a saved
plan, with a revision derived from the workspace and file contents. New migrations, including the native action, bind the workspace manifest, installed CLI and CDK manifests, and resolved CLI entry path and content. Both new and saved plans bound manifest reads to 1 MiB per file, including the Nx bin lookup. Execution checks the revision before
confirmation and reloads the plan before launching the CLI. The MCP response includes a bounded tail of CLI output.

Before migration, the optional `upgrade` mode of the existing MCP app inspection resolves the selected v4 scope using Doctor and runs the migration profile without the post-migration v5 prerequisite. It skips nested project and package boundaries. Select evidence comes from the same Angular PSI receiver checks as the editor. An optional reference TypeScript file is only used to verify local imports, selectors and the requested target release through the generation checks. Its app is not added to the scan. No release lookup or migration plan is needed. The report separates target evidence, limited pattern coverage and scan truncation.

The Doctor migration analysis uses the same application scope and native results view with a temporary profile for Taiga UI 5.
It adds inspections for the schematics' exact TODO marker and static legacy imports. PSI distinguishes comments and
imports from string literals, and the stylesheet inspection also recognizes the line marker that the schematics emit in
plain CSS. Existing deprecated-token and wrong-package inspections provide their usual fixes from local package data.
The migration inspections link to the official guide and report locations for manual review.

### Migration process lifetime

Each command has a ten minute monotonic deadline. Set the IDE system property `taiga.migration.timeoutMillis` to adjust it between 100 and 3600000 milliseconds. Nx inherits a Node preload that rejects repeated arguments for the same real CLI entry in an ancestor chain. Workers and Node eval, print, and stdin helpers are excluded; the Nx daemon is disabled. A completed step followed by failure yields partial status. Timeouts and cancellation may also leave workspace changes. The runner retains a bounded set of live descendant handles observed during each command, so cleanup also signals known children that outlive the root process. The guard is for accidental recursion and cannot contain arbitrary detached programs or children that escape observation.

## WebStorm MCP

The settings status reader uses an optional application service registered only with the native MCP adapter.
The settings panel and agent profile configuration remain usable without MCP Server; the absent service reports unavailable.

The optional MCP adapters use the Project Doctor, versioned documentation, installed-API resolver, token resolver,
exact color matching, icon catalog, and release feed from the IDE workflows. Tools accept explicit project-relative
paths so an agent's app selection is independent of the active editor. MCP source validation rejects dependencies and
symbolic links. The project root, selected NIO path and resolved VFS path must carry the requesting project's Eel descriptor;
relative inputs are parsed by the checked root's NIO filesystem provider rather than the IDE host's default provider;
VFS lookup uses the platform's NIO-path entry point and rejects a resolved path different from the selected path;
migration inspection reuses the same checked root. A mismatch fails before inspecting workspace contents. This guard does
not establish remote execution or filesystem compatibility. Expensive filesystem work and result assembly run in the background, and source-level API lookup uses
a read action over committed PSI that checks index readiness before scheduling and again inside the read action.
If the selected project is in dumb mode, `api_at`, native app/migration/upgrade inspections and import preview/apply
return an error rather than waiting indefinitely. Import writes recheck readiness under their write command.
Examples remain available, but when indexes are unavailable the response leaves installed exports unconfirmed and
explains why. The saved-template scanner remains independent of IDE index availability.

An optional MCP tools provider uses JetBrains reflection to preserve the existing protocol names and tool descriptors.
Project-dependent calls inherit the requesting MCP context and run in the corresponding project service scope.
Closing the project or cancelling the request cancels that call without cancelling sibling projects. The pure rem
conversion does not require the project scope.
The provider checks the application settings when it builds the exposed list, and its tool wrappers check access again
on every call. This enforces changes from **Apply** for clients that still have a cached list. In read-only mode the
provider omits folder color apply and both migration execution tools. The mutation handlers recheck access after
confirmation and before writing or starting the migration CLI. A CLI process that has already started keeps its normal
lifecycle.

The optional connection action registers the IDE's generated stdio launcher through Codex or Claude Code.
With an explicit local profile directory it adds only the generated entry to that profile without invoking a
client executable. Malformed files are rejected and writes replace the config atomically. Profile paths are
machine-local settings. The selected Claude Code profile can reference the shared skills.
Its name derives from the project path and IDE configuration directory. The launcher reads the active port
from a file published atomically by that IDE profile and validates the publishing process's lifetime before
starting the JetBrains runner. The registered environment still carries the project's path. A user-level file
lock serializes registering connections from separate IDE processes. Claude Code uses local project scope.

The settings view refreshes installed skill files, saved project connection entries and the local server state
while visible. The checks read the IDE process environment and local configuration files off the EDT. Parsed
registrations are cached until the profile or its configuration files change. Successful project-scoped tools
mark observed access for the current IDE project session. Project inspection reports the connection name and
an ephemeral project-session ID for matching responses to different WebStorm windows.

Catalog documentation describes published APIs for the installed major. Source-position lookup resolves against actual
installed declarations and identifies when a binding's type comes from those declarations. WebStorm supplies file
inspection results through its built-in MCP tool. Taiga UI's bounded app inspection uses the Doctor's application
scope and inspection profiles to return app or migration findings. Folder color replacement uses the same scanner, IDE diff dialog,
and undoable write command as the folder action. The MCP preview binds a revision to the folder and proposed
changes. Apply rescans and compares revisions before showing the diff, then checks the original snapshots before writing.
Deprecated-token cleanup uses the same reference scanner and installed token deprecation metadata as the inspection.
The single-stylesheet preview is revision-bound and requires IDE diff approval, current document and token-index
revisions, and an undoable write command. It does not execute arbitrary inspections or intentions.
Import cleanup shares the WrongTaigaUIImport inspection's installed-export resolution. MCP only edits simple import
package clauses, preserving aliases and type-only syntax; imports requiring a split or merge remain IDE quick fixes.

The IDE's Copy Review Prompt action uses the body of the same bundled `taiga-ui-review` skill exported to agents
and packaged with the CLI. It appends the shared Angular UI validation gate from the same bundle and writes the instructions to the clipboard. Git diff selection and
diagnostic calls run in the agent's workspace through the existing CLI, MCP, or local files.

## Network policy

**Settings | Tools | Taiga UI** controls the plugin-owned outbound requests for documentation, the T-Bank icon
catalog and SVG previews, and the GitHub release feed. **Online** is the default and allows automatic requests.
It does not guarantee a fresh response for every lookup: installed, bundled and cached data remain usable.
In **Cache first**, background work reads local sources and existing caches, and an explicit API documentation
reload can request a fresh snapshot. **Offline only** also blocks explicit refreshes.
An explicitly persisted network mode is retained; settings without a saved mode use the new Online default.
The shared request guard checks the policy at the transport boundary, cancels admitted requests when the mode changes,
and blocks subsequent mirror attempts while requests are disabled. Release polling subscribes to policy changes and
runs only in Online mode. Existing successful cache entries remain usable across policy changes.

Browser links and official Angular/Nx CLI migration processes follow the user's browser and CLI configuration.
JetBrains MCP transport and AI model connectivity are governed by the IDE and connected client.

## Release notifications

A project-scoped background job uses the Project Doctor package report for the active file, with the project root as
the fallback when no local file is selected. The application shares one cached GitHub Releases lookup across
projects. The Notifications tool window shows only the newest stable release in the detected major when it is newer
than the installed version. Each project remembers the latest announcement per major across IDE restarts.
The release cache tracks the last successful nonempty response independently of the retry interval. Successful refreshes
are cached for six hours; unsuccessful refreshes retry after fifteen minutes without making stale versions fresh. Online
notification polling uses the shorter interval when release evidence is stale or unavailable. MCP release lookup reports
freshness for the selected major without requiring a network request.

## Design token subsystem

Token names and token values intentionally have different reachability rules.

Completion and inspection need a broad catalog of known names. Hover and selected-item preview need the stricter reachable declaration graph to determine effective values.

```mermaid
flowchart LR
    Editor["CSS / Less / SCSS"]

    subgraph Entry["Editor layer"]
        Completion["Completion"]
        Inspection["Inspection"]
        Hover["Hover / selected preview"]
    end

    Names["Token-name catalog"]

    subgraph ProjectService["Project token service"]
        PackageCache["Installed-package cache"]
        ProjectCache["Project-styles cache"]
        Resolver["Value resolver"]
    end

    subgraph Discovery["Discovery and indexing"]
        PackageScanner["Installed-package scanner"]
        ProjectScanner["Project stylesheet scanner"]
        ImportGraph["Reachable import graph"]
    end

    Editor --> Completion
    Editor --> Inspection
    Editor --> Hover

    Completion --> Names
    Inspection --> Names
    Names --> PackageCache
    Names --> ProjectCache

    Hover --> Resolver
    Completion --> Resolver

    PackageCache --> PackageScanner
    ProjectCache --> ProjectScanner
    ProjectScanner --> ImportGraph

    PackageScanner --> Resolver
    ImportGraph --> Resolver
```

The broad token-name catalog must not change value-resolution semantics. A token can be known to completion and inspection while still being unreachable for effective-value resolution from the current source context.

### Installed package graph

The installed-package scanner starts from the nearest `node_modules/@taiga-ui` scope for the source file. It resolves installed Taiga UI packages and follows style imports to preserve package precedence and override behavior. Physical package entries must match their canonical installed specifier, even when their directory is a symlink. npm aliases whose manifest name differs from that specifier cannot replace the canonical package or determine the documentation major. Installed package manifests must be regular files containing valid UTF-8 JSON no larger than 1 MiB. Metadata uses top-level name/version fields; style-root discovery considers supported subpath keys in the actual exports object, not nested configuration or explicit null targets. This detects declared export shapes without resolving conditions or individual targets.

The PnP reader accepts at most 32 MiB of UTF-8 metadata from the selected data file or inline loader. An oversized data file does not fall back to the loader.

Yarn PnP paths distinguish physical directories ending in `.zip` from archive boundaries before issuer lookup and extraction. Missing archive paths remain unresolved.

For Yarn PnP ZIP packages, materialization uses the canonical archive path together with its size and modification time
as the archive revision. A symlink retarget to another archive must not reuse extracted bytes, even when both archives
have identical sizes and timestamps. Both the logical archive path and its canonical target participate in invalidation.
The revision is not a content hash and does not detect same-path replacements preserving both size and timestamp.

When `@taiga-ui/proprietary` is installed, the value-resolution graph keeps its reachability rules: declarations in unrelated Taiga UI package files do not become active merely because they exist somewhere under `node_modules`.

Static installed-package imports use the same lexical scanner as project styles, so commented or quoted-out imports cannot activate unrelated public token declarations. Installed-package discovery follows `@import` only; project discovery also follows Sass module directives.

The broader token-name catalog used by completion and inspection is separate and may scan additional public style roots for known names without changing effective-value semantics. The standalone token search also excludes property names mentioned only in parenthesized feature or container style queries; the actual declarations inside those rule bodies remain searchable. The standalone declaration parser treats double slashes as line comments only in Less and SCSS, preserving literal slash sequences in CSS custom properties.

### Project stylesheet graph

Project stylesheet discovery starts from the current source file and configured style entrypoints, then follows local CSS/Less/SCSS imports.
Static import discovery ignores block comments and unrelated quoted strings, and also ignores line comments in Less and SCSS. It is not a preprocessor evaluator.
Resolved entrypoints and imports must stay within the workspace by both logical and real path, excluding nested
`node_modules` directories; in-workspace stylesheet aliases remain supported.

Reachable project declarations are indexed as an application layer over installed package declarations.

The project cache is separate from the installed-package cache because these layers have different invalidation rates and resolution semantics.

### Resolution model

Project overrides are evaluated as an application layer before installed package candidates.

The resolver keeps deterministic order only where the source graph proves it. Conflicting candidates remain ambiguous instead of inventing an order.

Recursive `var(...)` references use the same context-aware candidate selection model, with cycle protection and grouped source information preserved for editor presentation.

### Token Explorer

The **Tokens** tab in the Taiga UI tool window uses the completion catalog and its existing resolution snapshot for
the active editor file. It labels catalog-only names explicitly and uses the same value rows and reference-chain
presentation as hover. Explorer values are resolved against the project-level stylesheet graph. Selector-local
declarations at an individual use site remain part of hover resolution only.

The explorer loads a snapshot in the background when shown, when the active file changes, or on explicit reload.
Search filters that snapshot in memory and only the selected token is resolved. The tab cancels outstanding work when
its source changes or it is disposed, and applies UI updates on the EDT.

### Color replacement

The color intention builds a lookup from the effective values of the selected stylesheet's token snapshot in the
background. It compares static hex and RGB channels exactly, including alpha, and requires the same resolved color in
both themes on desktop, iOS, and Android. Selector-local declarations in the edited file exclude affected tokens and
their aliases because those declarations are outside the global stylesheet snapshot. Cached matches are valid only for
the index revision they were built from. IntelliJ's native intention chooser and text command handle the editor update.

Folder replacement builds fresh matches per stylesheet using the same token lookup, including the exclusion of internal
`--tui-const-*` tokens. The cancellable background scan collects CSS PSI ranges from committed documents, resolves
matching colors outside the read action, and builds before/after text from the same edits used by the write command.
The preview displays that snapshot in the IDE diff viewer. On confirmation, one global write command applies the edits
if the project roots, token index, and affected documents still match the scan. Ambiguous matches produce a CSS comment
beside the literal.

### Confirmed batch edits

Template and folder color previews share one global IDE command. Only saved documents with matching identity, revision and contents are eligible. Each save is checked against the backing file. Failure triggers reverse compensation limited to recognized versions. Partial recovery requires manual inspection. External writers can still race the final check and IDE save. This is not a filesystem transaction. Undo and Redo remain IDE document operations.

## Taiga UI documentation subsystem

The documentation subsystem provides a structured, version-aware enrichment index for native IDE documentation and discovery features.

The current source model is:

1. detect the nearest installed Taiga UI package scope for the source file;
2. prefer `@taiga-ui/core` as the project version source and derive the installed major version from local `package.json`;
3. map supported majors to the official documentation source:
   - Taiga UI 4 → `https://taiga-ui.dev/v4/llms-full.txt`;
   - Taiga UI 5 → `https://taiga-ui.dev/llms-full.txt`;
4. parse the import map, entity sections, and agent guidance into an immutable index;
5. expose lookup by public symbol, selector, and documentation section ID where the source provides enough metadata.

Unsupported future majors do not fall back to the current documentation implicitly. A new source mapping must be added deliberately after its compatibility is known.

### Authority and enrichment

Installed project packages are the source of truth for:

- whether a Taiga UI package is installed in the current project context;
- actual public exports and API availability;
- safe import rewrites, inspections, migrations, and other source-changing actions;
- types whenever installed declarations/Angular metadata can provide them.

Official documentation can enrich that local truth with descriptions, examples, API explanations, documentation links, and migration guidance. Remote documentation must never make a missing local API appear available or authorize a destructive/source-changing fix by itself.

The docs snapshot therefore filters parsed entities against packages installed in the resolved local package scope and excludes entities introduced after the installed owning release package version. A release package from a different major does not qualify for the selected documentation source. Independently versioned and package-agnostic entries retain the project reference version. Angular template cards intersect documented inputs/outputs with the installed Angular-resolved API; remote descriptions may enrich matching properties but cannot add missing bindings or replace installed types. Matching inherited and exposed host-directive members can also obtain descriptions from their locally captured declaring owner. Markdown table parsing treats pipes inside backtick-delimited types as union operators, including escaped generator variants, and discards punctuation-only description artifacts. Selector inference requires a complete identifier in an example: a longer tag such as `tui-search-filters` cannot establish `tui-search`.

The Select intention uses the same source-context import probes as MCP, restricted to a fixed list of Angular and Taiga imports. Only empty component files inside an application are eligible. The inspection, intention and upgrade preview share a resolver for matching stable 4.x or 5.x core and kit installations. It reads two bounded declaration files from the resolved package roots. The textfield dropdown directive and wrapper selector must agree. The intention also verifies imports and local selectors and repeats the checks when building the IDE edit. The change carries the expected empty source for conflict detection and Undo. No documentation or network lookup is involved. The Angular compiler and browser fixtures exercise the bundled template. Run `npm run test:releases --prefix test-fixtures/angular-ui-validation` to repeat the checks with temporary installs of the additional releases.

MCP example lookup uses the same version-filtered catalog. It returns documented snippets and, for a source file,
separately reports documented exports confirmed by IDE import resolution in that file's context. Generation guidance
uses the selected app's documentation major. The explicit v4-to-v5 guide reads the target major through the same
cache and network policy while retaining the app's installed version in the response.

### Loading and cache lifecycle

Documentation network access, package discovery, disk cache IO, and parsing run off the EDT. Remote documentation and CDN icon catalogs, including their disk snapshots, reject malformed UTF-8 rather than persist or display replacement characters.

The project-level docs store:

- keeps immutable in-memory indexes keyed by versioned documentation source;
- coalesces concurrent cold loads and concurrent refreshes for the same source;
- uses a same-major bundled snapshot when the disk snapshot is missing or fails parsing;
- persists only successfully parsed remote content as the last-known-good disk snapshot;
- can serve that disk snapshot offline;
- keeps the last usable snapshot when refresh returns empty, malformed, or fails;
- schedules a background refresh after publishing a stale disk snapshot or a bundled snapshot in Online mode;
- uses a generation guard so invalidated work cannot publish stale results;
- supports targeted invalidation per documented Taiga major.

Cache bookkeeping stays behind small synchronized sections; network requests and parsing remain outside cache locks.

### API discovery

The right-hand Taiga UI tool window and the Search Everywhere contributor build the same immutable search catalog from a project-filtered documentation snapshot. By default, both use the active editor file to determine the package scope, including when Search Everywhere is opened from the Project tool window. Without an active local editor, they use the project root.

The API tab reuses the Doctor's bounded workspace discovery on open and Reload. Discovery checks cancellation for each file entry and marks coverage incomplete after 20,000 file entries or an Angular workspace config larger than 1 MiB. A missing Angular workspace manifest or omitted projects map permits filesystem discovery. An unreadable or unparseable manifest, unsupported entry, or explicitly configured root outside the admitted directories marks discovery incomplete. Comments are accepted; Angular JSONC trailing commas unsupported by the current parser remain incomplete. Legacy Nx string project roots are resolved as directories when an Nx workspace marker is present. If it finds multiple supported installation scopes, the tab offers **Auto (current file)** and entries labeled with the installed version and relative project path. Selecting a project pins its package resolution context for the API tab. Reload discovers projects again and refreshes the selected documentation. If the selected project is no longer available, the tab returns to Auto.

A Search Everywhere session captures one scope and launches one background load. A cold query can wait for that load on the search worker and can be canceled. Subsequent queries reuse the in-memory catalog without package discovery or network work.

Search ranks exact public symbols and selectors ahead of title, prefix, substring and fuzzy matches. The tool window groups the results by documented entity kind and only applies tree updates on the EDT. Opening a result uses its versioned documentation URL.

### Contextual documentation cards

Component/directive, binding and TypeScript hover cards use the same reference layout as explicitly opened cards: a neutral kind badge, package metadata and documentation link in the header, labeled code rows and bounded API tabs. API tabs use vertically stacked rows and omit empty categories. Every installed member is present in the list; long types have a bounded summary and a focused member view. The header is the single external documentation entry point. There is no Details disclosure, API-browser footer or clipboard action. Passive pipe hover retains its shorter summary and can expand into complete documentation.

Locally resolved declarations contribute bounded, immutable presentation facts: source location, Angular selector, signal-input types, literal or injected input defaults, and a pipe's transform signature. Purity is shown only when local `@Pipe`/`definePipe` metadata establishes it. The standalone argument of `PipeDeclaration` is never interpreted as purity. Unknown defaults and dynamic expressions remain unknown; no JavaScript is evaluated.

`Angular2ApplicableDirectivesProvider` and `Angular2DeclarationsScope` determine the element's matching directives in its component import scope. `Angular2Directive.inputs/outputs` provide public aliases, inherited members, required flags and exposed host-directive aliases. Each binding records every receiver, including local application directives alongside Taiga; declaration locations refer to the actual declaring field/class. Signal write types and transform parameter types describe accepted template values separately from stored value types. Extraction is bounded to 32 matched directives and 128 API members per directive; incomplete snapshots cannot authorize edits. Installed API snapshots can render immediately without a remote docs index.

Angular template pipes are resolved through host/injected PSI references into installed Taiga packages before documentation enrichment. This covers external and inline templates. Pipe resolution uses incomplete-code candidates, preserving Angular's declaration scope before argument/overload validation, so unfinished bindings can still show the known pipe API. Ordinary pipes and unrelated local symbols remain owned by the IDE. Hover captures the pointer and document generation on EDT, then resolves PSI in a background read action; cancelled or stale candidates cannot publish a card.

Pinned cards retain their immutable documentation snapshot and ignore ordinary editor mouse dismissal. Explicit close, Escape, editor release, and project disposal end their lifetime; unpinning a stale snapshot dismisses it. Native hover suppression is restored while pinned. Pinning introduces no background discovery work.

Source-changing actions carry a context captured in the background read action: the host document stamp, project root generation, a bounded local import graph rooted at the template and its component, installed package roots reached by that graph, and ancestor configuration/lockfile paths. Explicit installed source dependencies can extend that context. Unsaved or uncommitted documents invalidate it only when they belong to these dependencies. A truncated graph retains a conservative project boundary. Checks immediately before and inside each write remain cheap; listeners only record relevant VFS changes and schedule stale-state presentation. Unrelated project edits keep a card usable. Navigation and literal copying remain available while value, required-input, deprecated-binding and icon writes are blocked.

Refresh uses a disposable marker around the opening tag to find the original binding after unrelated edits or an action's rename. It resolves the installed API in a cancellable background read action with committed documents and smart-mode indexes, and re-detects the current installed package context before enrichment. It replaces adapters only after a current result is available. Presentation views and navigation history are rebound to the newly resolved installed subjects and API members; removed members/receivers are dropped instead of retaining an editable stale snapshot. API queries, selected rows, viewport positions and pinned popup geometry survive replacement; failed/deleted targets keep actions blocked. Successful value/template writes trigger this refresh; Undo/Redo invalidate the prior snapshot. Closing the popup or releasing its editor disposes the refresh marker.

**Show API cards on hover** controls automatic cards. Turning it off cancels pending hover work and closes a transient
hover card. Pinned cards and cards opened explicitly remain available.

The `TaigaUI.ShowDocumentationCard` action opens the same interactive Swing card at the caret, independently of mouse-hover settings, without the hover delay. It is available in Find Action and the editor context menu with Alt+Shift+Q. Explicit cards request focus on the first action; all buttons and links support Enter, links support Space, focus traversal stays within the card, Escape closes it, and F5 refreshes. Allowed values use a compact informational summary; a confirmed editable static binding exposes a native value selector and Apply button. Larger editable sets expose case-insensitive search. Selecting or filtering values never changes source code, and stale-context write blocking survives selection changes. Code blocks use the bundled HTML/TypeScript lexer and active editor color scheme without allocating editors or parsing PSI. Flattened single-element examples are reflowed for presentation while the immutable original remains intact; nested markup and preformatted/raw text examples are left as supplied. Binding summaries retain accepted types, defaults, required/deprecated warnings, and relevant stored types and transforms. No clipboard controls or Details disclosure are rendered. Header Pin/Close use compact IDE icon buttons. Hover uses a transient background range highlight and a scaled pointer aligned to the source range; pinning removes the pointer, and dismissal removes the highlight. Explicit requests show a cancellable loading/indexing popup and an unavailable-target state. Refresh shows progress inside the existing card. Automatic refresh after required-input insertion does not request card focus and explicitly returns focus to the host editor. Icon preview loading and guarded chooser writes live in `TaigaDocumentationIcons`. `TaigaDocumentationCardEditors` owns and disposes binding/tag adapters for the captured action context; `TaigaDocumentationStatusPopup` owns the temporary loading/unavailable popup. The hover controller owns installed-card lifetime and request validity. Native Quick Documentation remains an informational HTML surface. Description expansion operates only on immutable presentation text. Import assistance delegates to the platform ShowIntentionActions action at the tracked host offset, allowing native Angular intentions to own import candidates and component/module scope updates; it performs no independent package discovery or import rewrite.

Input value actions require an existing static input, a complete finite string union resolved from installed declarations, and an unchanged binding. Documentation-only values never authorize source edits. Binding snapshots and their locally resolved input declarations are captured under the resolver's background read action (bounded to 32 existing attributes per entity card); an editor adapter tracks the attribute with a disposable range marker, checks its exact text inside one named write command, and commits the document. Unrelated edits can move the marker; changed bindings, tag names, and Taiga selector names are rejected. Dynamic expressions are never evaluated or replaced. Local type alias resolution is bounded and uses existing PSI references. Native input symbols also project complete typed field declarations to their public binding names, covering ordinary fields and aliases; this projection never evaluates initializers.

For shared bindings, editable literal choices are the intersection of complete finite types from all receivers; any unknown receiver type disables writes. Required-input actions insert an empty binding on the existing opening tag and place the caret inside it. Deprecated-input renaming requires explicit local `@deprecated` replacement guidance, the replacement's public Angular alias, equal accepted types, and agreement from every receiver. It changes only the attribute name, preserving dynamic expressions. Both actions verify the bounded opening-tag snapshot through disposable range markers inside one named write command and support Undo. Read-only documents, duplicate bindings, stale tags, and two-way deprecated bindings are rejected. Injected template locations are mapped back to host offsets; source edits require exact host-text matches.

The full-API browser searches immutable inputs/outputs by name, type and description without PSI, package discovery or network work on keystrokes. Member/owner navigation maintains popup history and restores search queries; native list keys, Enter, Ctrl/Cmd+F and Alt+Left support keyboard exploration. Focused member navigation and declaring-source links preserve the captured receiver context. The legacy search view remains an internal presentation mode; the card exposes no Browse API or View API entry point. Navigation preserves existing editor adapters until their context changes, and explicit dismissal disposes markers and history.

The documentation UI may consume the existing icon catalog and renderer through an editor-level adapter. It introduces no independent icon discovery or source precedence. SVG loading/rendering runs separately on IO workers, so documentation can appear before a preview is ready. Late results are applied only to the still-current card and document.

The icon chooser replaces only an already-present, complete static `@tui.*` literal or an empty string literal, in one undoable write command. It checks the document generation and original literal before writing, including zero-length ranges inside empty quotes. Empty values offer choosing without an invented preview. Dynamic bindings are never evaluated or overwritten by the chooser.

The explicit loading/unavailable status popup captures a disposable host-document range marker for its initial caret target. Angular quick fixes uses that tracked position even if the caret moves or preceding text changes. Closing/replacing the status popup or releasing the editor disposes the marker; a deleted target cannot dispatch native intentions at a neighboring element.

Refresh captures its original target marker before launching resolution, then reads the marker position and document generation inside the committed smart-mode background read action. Typing while indexing/loading therefore produces a fresh snapshot of that target. Publishing still rechecks the captured document/API context and request identity. Native completion uses Angular's installed directive metadata from the completion symbol's PSI contexts, including pointer-based lookup items without a linked PSI element and offline API; ordinary types and pipes retain the existing PSI fallback.

The bounded action-context stamp check acquires a read lock for its PSI/document state access. This also applies to callbacks queued with Swing `invokeLater`, which do not inherit an IntelliJ read/write-intent lock. The check performs no discovery, parsing or filesystem scanning.

## CSS unit helpers

CSS unit helpers are intentionally stateless editor features. They do not participate in token discovery, project graphs, caches, or package resolution.

The `rem` inlay feature uses a dumb-aware stylesheet/HTML provider that reads file-local text and a separate embedded JavaScript provider that retains Angular host PSI and injection handling. Both share the same conversion, presentation and project cache. The file-local provider belongs to the required base content module; the embedded JavaScript provider belongs to the optional IDE module.

The `rem` inlay feature:

- runs for standalone CSS, Less, and SCSS files and for stylesheet PSI injected into JavaScript/TypeScript hosts such as Angular component `styles` template literals;
- uses one CSS-language registration for CSS dialects, avoiding duplicate hints in Less/SCSS where those languages inherit from CSS;
- maps injected stylesheet offsets back to the host editor before placing inlays;
- recognizes literal `rem` dimensions in stylesheet source text;
- converts literals with the fixed browser-default assumption `1rem = 16px`;
- ignores matching text inside comments and strings;
- groups multiple `rem` values from the same declaration line into one hint;
- renders through IntelliJ's declarative inlay-hints API after the declaration semicolon, using text-without-background presentation and without changing file contents.

Future local unit conversions should stay in this subsystem unless they require project-specific configuration or discovery.

## Icon subsystem

Icon completion and icon hover share one catalog service and one SVG renderer.
The UnknownTaigaUIIcon inspection reuses this service and its per-scope invalidation. It can populate a cold cache
from the local SVG scanner on a background thread. Only nonempty, fully scanned local trees without symbolic links
provide negative evidence. Inspection never calls the CDN or loads SVG previews.

Public and proprietary catalogs are mutually exclusive. The CDN is only a proprietary fallback when local `tds-icons` is unavailable.

```mermaid
flowchart LR
    Editor["JS / TS / HTML / Angular"]
    Completion["Icon completion"]
    Hover["Icon hover"]
    Catalog["Icon catalog service"]

    Public["@taiga-ui/icons"]
    Proprietary["@taiga-ui/tds-icons"]
    Cdn["T-Bank CDN"]

    Renderer["SVG renderer"]
    Preview["64×64 HiDPI preview"]

    Editor --> Completion
    Editor --> Hover

    Completion --> Catalog
    Hover --> Catalog

    Catalog -->|"public project"| Public
    Catalog -->|"proprietary + local"| Proprietary
    Catalog -->|"proprietary fallback"| Cdn

    Catalog --> Renderer
    Renderer --> Preview
```

Current source precedence is part of the product contract:

1. public project → installed `@taiga-ui/icons`;
2. proprietary project with installed `@taiga-ui/tds-icons` → local proprietary icons;
3. proprietary project without local `tds-icons` → T-Bank CDN fallback.

For proprietary CDN requests, the plugin tries `cdn.tbank.ru` first, then `cdn.tbank-online.com`, then `cdn.t-bank-app.ru`. This order applies to both `data.json` catalog loading and individual SVG previews. Unavailable, unsuccessful, or invalid catalog responses and unreadable SVGs trigger the next CDN; unrelated remote URLs are never rewritten. CDN catalog names are read only from direct strings in arrays under the top-level `icons` object. Nested metadata and non-string members are not icon names. Icon SVG previews read at most 1 MiB of UTF-8 data from any local or remote source; an oversized source is treated as unreadable. Local icon discovery and public-project resolution are unchanged.

The icon subsystem is independent from the token-resolution graph.

### Visual icon browser

The Tools → Taiga UI: Browse Icons action opens a project-aware Swing dialog. It resolves the current editor file (or the project root), then consumes an immutable `IconCatalog` snapshot through `IconCompletionService.catalogFor()`. The browser does not scan icon directories or fetch CDN data itself: it reuses the completion cache, freshness/invalidation rules, and public/proprietary precedence.

Cold catalog loads notify the dialog through a weak refresh callback; package discovery and loading happen on an IO dispatcher. The dialog renders only the visible grid cells, with a small parallelism limit, using the shared `IconSvgPreviewRenderer` implementation; remote SVG access and SVG conversion stay off EDT. Render jobs are canceled when the viewport, search, or dialog lifetime changes. Copy and editor insert actions operate only on selected names from the active catalog.

## TypeScript import inspection

The local TypeScript inspection checks named imports from Taiga UI package root entry points. It discovers visible package roots in the editor file's ancestor `node_modules` directories, keeping the nearest installation of each package. It delegates module and symbol resolution to WebStorm, including package exports and declaration re-exports. An alternative must resolve inside the expected installed package. Inspections with multiple viable alternatives or without a reliable resolution stay silent.

Resolution runs during the IDE's inspection pass. The quick fix edits the import through the IDE's quick-fix write command and verifies that the source and package-resolution context still match the inspected snapshot before writing.

## Background loading and caching

Completion and inspection must not perform expensive discovery on the UI path.

Token and icon services follow the same cold-cache pattern: return an already usable snapshot when possible, warm missing data in the background, and restart the editor feature only if its context is still valid.

```mermaid
sequenceDiagram
    actor User
    participant Feature as Editor feature
    participant Cache as Cached project service
    participant Background as Background worker
    participant Sources as Data sources
    participant Lookup as WebStorm lookup / daemon

    User->>Feature: Request completion or inspection
    Feature->>Cache: Request current snapshot

    alt Snapshot is ready
        Cache-->>Feature: Current data
    else Cache is cold or invalidated
        Cache-->>Feature: Last usable data or empty result
        Cache->>Background: Warm in background
        Background->>Sources: Scan / build graph / fetch if needed
        Sources-->>Background: Fresh data
        Background->>Cache: Publish fresh snapshot
        Cache->>Feature: Restart if editor context still matches
    end

    Feature->>Lookup: Update native editor UI
    Lookup-->>User: Suggestions or fresh highlighting
```

### Cache and threading rules

- Cache monitors protect cache bookkeeping only.
- Expensive graph construction, filesystem scanning, PSI extraction, network requests, SVG loading, and rendering stay outside synchronized sections.
- Cold completion warming and selected-item resolution run off the UI thread.
- Token completion may reuse a stale-but-valid name snapshot while a refresh is in progress.
- Unknown-token inspection requires a fresh strict snapshot before reporting warnings.
- Rebuilds are lazy after invalidation.
- Concurrent cache misses for the same logical source should be coalesced rather than performing duplicate work.

### Performance diagnostics

Performance diagnostics are an opt-in, telemetry-free cross-cutting helper. They are disabled by default and do not change cache, resolution, or icon-source behavior.

When the `taiga.design.tokens.performanceDiagnostics` JVM system property is enabled, the plugin records call counts and elapsed time for package scanning, project graph building, PSI extraction, index composition, value resolution, and icon catalog loading. Measurements stay in process and are also written to the IDE log for before/after comparisons.

The diagnostics package contains no token or icon domain state. Token, PSI, project, and icon code may report measurements to it without introducing dependencies between the token and icon subsystems.

## Package boundaries

```text
org.taigaui.designtokens
├── diagnostics    opt-in telemetry-free performance measurements shared by independent subsystems
├── index          immutable declaration/index contracts
├── packageinfo    installed package discovery and style scanning
├── resolution     var() parsing, candidate selection, recursive resolution, and grouping
├── psi            IntelliJ CSS/SCSS/Less PSI adapter
├── project        package/project graph orchestration, caches, invalidation, and resolution entry point
├── completion     token completion, strict inspection names, native lookup integration, and selected-item preview
├── units          stateless CSS unit parsing, conversion, injected-style mapping, and declarative inlay presentation
├── icons          @tui.* completion, local/remote catalogs, SVG preview rendering, and icon hover
├── imports        TypeScript package inspection and PSI import quick fix
└── documentation  token-reference scanning, hover controller, Swing model, and Swing popup
```

Dependencies point inward:

- `completion` consumes the project-level token service;
- `documentation` contains both the independent Taiga docs enrichment pipeline and token-hover UI that consumes the token service;
- `project` orchestrates `packageinfo`, `index`, `resolution`, and `psi`;
- `resolution` depends on immutable contracts from `index`;
- `psi` adapts IntelliJ Platform syntax trees into index declarations;
- `units` stays independent from project-data services and contains only local editor transformations;
- `icons` does not depend on the token-resolution graph;
- `diagnostics` contains no domain state and can be used by independent subsystems without coupling them together.

## Architectural rules

When extending the plugin:

- keep token, icon, and remote documentation domain models separate;
- keep installed package metadata authoritative over remote documentation for API availability and source-changing actions;
- prefer immutable indexes/snapshots at service boundaries;
- keep IntelliJ UI integration at the outer layer;
- keep stateless local editor transformations out of project-data services;
- keep expensive work off EDT;
- preserve the distinction between broad token-name discovery and strict effective-value resolution;
- prefer precise invalidation over global refreshes;
- do not introduce a generic abstraction unless at least two concrete subsystems clearly benefit from it;
- preserve current resolution semantics and icon source precedence unless a product change explicitly requires otherwise.

## Related documents

- [`roadmap.md`](roadmap.md) — implementation roadmap and remaining production work;
- [`local-debugging.md`](local-debugging.md) — local sandbox, debugger, logs, and real-project testing.

## On-demand Angular template analysis

Project View and MCP share the trusted-project template scanner in the IDE module. For remote projects with no configured interpreter, Eel launches Node from the target PATH and stages the worker under the target home. An unverifiable configured interpreter stops the scan. Remote findings are read-only and never enter the Project View edit plan. Local projects use the WebStorm interpreter manager and reject non-local interpreters. If the local file is absent or not executable, the resolver checks only absolute directories among the first 128 entries of the IDE process PATH and stops at the first executable. The CLI uses its process PATH. The plugin never sources shell profiles or installs Node.js. The worker checks its version before importing the compiler. An unsupported runtime, failed launch or unusable worker report yields incomplete coverage with configuration guidance.

The CLI templates command, Project View review and the templates mode of the existing MCP inspection share one invocation of the same Node worker per request. Editor highlighting and package validation never start it automatically. Gradle stages the locked TypeScript parser and Angular compiler in the build directory with lifecycle scripts disabled and packages their notices. Node runs the bundled files from a temporary directory. The worker reads saved TypeScript, external templates and installed declarations as strict UTF-8, preserving the BOM for source offsets. Package manifest JSON alone strips one leading UTF-8 BOM, consistent with Node package loading. Manifest JSON must be an object. Manifest-file symlinks are rejected; resolved package directory links inside the workspace remain supported. Public entry verification supports literal relative export paths only; URL escapes, queries, fragments and backslashes leave the entry unverified. Bounded descriptor reads reject files whose observed length changes during reading. It ignores project compiler plugins, application JavaScript and tsconfig execution. The caller drains worker stdout through a 1 MiB report limit (plus one byte to detect overflow), rejects invalid UTF-8, cancels or times out the worker, and removes the temporary files.

The Angular compiler handles escaped strings, structural directives and block syntax. Named imports and static namespace members such as `core.TuiButton` use the same installed public export table. TypeScript resolves public re-exports and standalone tuples. A selector-bearing declaration must explicitly carry literal true for Angular standalone metadata; a non-standalone or unverified declaration, including one nested in a tuple, makes the template incomplete. Only local declaration files within the resolved packages are admitted. Resolution lasts for one scan, with at most six package sets, 3,500 declarations and 16 million declaration characters per set. Scans stop at 5,000 directory entries, 32 levels, 1 MiB per source, 32 million source characters, 50 findings or a 60-second subprocess deadline. A verified standalone component without an imports field has an empty import scope; native-only templates do not suppress findings from supported Taiga templates. Taiga markers without imports remain incomplete, including escaped inline strings. Unknown component projection is incomplete even when Taiga controls are nested under native elements or control-flow blocks. Dropdown composition requires a static owner; dynamic control-flow children cannot authorize duplicate findings or insertions. A chip's verified textfield owner may be reached through bare ng-container nodes; structural or decorated containers remain incomplete, and wrapped chips never authorize a multi insertion. Incomplete results suppress batch edits. Each proposed insertion has an independent file offset so an input diagnostic can target its enclosing tag. The preview checks the directive and insertion anchor and rejects overlaps before writing. The IDE verifies saved content hashes and rechecks every document and the VFS revision before one global undoable command.

The optional browser helpers ship with the CLI. Detection reads package metadata and public exports independently for each consumer. Flat helper and Playwright peer exports follow the first ESM condition (import or default); earlier unfamiliar runtime conditions are unverified. Only an explicit consumer test can import the Playwright helper or provide a connected WebMCP read tool. An authorized test can also supply a dedicated Playwright page, exact URL and read tool name. Native discovery and invocation stay inside that test and never run during template scans. Direct and native reads only accept a single typed text block with a JSON object and no tool error as snapshot evidence. Explicit Playwright interaction checks compare the inspected runtime and type entry contents and version, and the peer selected public ESM entry content and identity (including a peer shared between consumers), before using cached modules and after asynchronous steps. An invalidated helper or peer yields skipped evidence until a fresh process is used. This checks public entries, not the entire transitive dependency graph. Neither adapter registers a server, launches a browser, installs packages or discovers a remote endpoint. See the [usage and coverage matrix](angular-templates.md).

### Imported package identity

The template worker resolves declared npm aliases in the component workspace before building its per-scan TypeScript program. The installed manifest must identify the canonical package. Importing two specifiers for that package in one component is inconclusive. Contract metadata describes declaration-level output aliases, generic parameters, projection slots, deprecation tags and exposed host mappings. A null mapping means unknown. This does not prove runtime attachment or full type correctness.
