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

## Project Doctor

The **Doctor** tab loads an on-demand package report for the active file, with the IDE project root as the fallback.
It uses the existing package locator, including its installed package scope rules, and reads versions from installed
manifests in the background. It compares common packages that share the Taiga UI release version against installed
`core` (or another package from that family when `core` is unavailable). Independently versioned packages appear in
the report without participating in the comparison. The tab supports explicit reload after dependency changes.

The report reuses the active package scope for design-token source discovery, icon source selection, and documentation
major-version detection. It also displays the application-wide Taiga UI network policy and bundled snapshot availability. Source status checks run off the EDT. They use package metadata, icon directories, the
in-memory documentation index, and the presence of its disk cache file. They do not load catalogs, parse cached
documentation, or make network requests.

**Analyze App** resolves the active application's directory using Nx project markers, Angular workspace project roots,
or the nearest npm package boundary. It passes that directory and a temporary profile containing the existing Taiga UI
inspections to WebStorm's batch inspection runner. WebStorm owns background analysis, cancellation, the results view,
and quick fixes. The temporary profile leaves the user's inspection profile unchanged.

The Project view migration action resolves the nearest Angular or Nx CLI workspace above the selected folder and
shows the workspace root before running the official v4 to v5 update. Nx resolves through the installed package's `bin` mapping and runs with the selected Node executable. The project service serializes migrations and
runs the local CLI in the background. Nx generates and executes its migration plan in separate steps.
The Run window streams CLI output and the IDE refreshes files after the process finishes or is cancelled.
The saved-plan action resolves the same workspace, requires the Taiga UI v5 migration in its existing
`migrations.json`, and previews every entry. It rechecks the full file after confirmation and runs the plan through
Nx without regenerating it or relying on the initially installed Taiga UI major.

The optional WebStorm MCP toolset uses the same project directory rules, plan readers, confirmation dialogs, project
migration lock, and CLI process. Inspection returns commands for a new migration or ordered entries for a saved
plan, with a revision derived from the workspace and file contents. Execution checks the revision before
confirmation and reloads the plan before launching the CLI. The MCP response includes a bounded tail of CLI output.

The Doctor migration analysis uses the same application scope and native results view with a temporary profile for Taiga UI 5.
It adds inspections for the schematics' exact TODO marker and static legacy imports. PSI distinguishes comments and
imports from string literals, and the stylesheet inspection also recognizes the line marker that the schematics emit in
plain CSS. Existing deprecated-token and wrong-package inspections provide their usual fixes from local package data.
The migration inspections link to the official guide and report locations for manual review.

## WebStorm MCP

The optional MCP adapters use the Project Doctor, versioned documentation, installed-API resolver, token resolver,
exact color matching, icon catalog, and release feed from the IDE workflows. Tools accept explicit project-relative
paths so an agent's app selection is independent of the active editor. MCP source validation rejects dependencies and
symbolic links. Expensive filesystem work and result assembly run in the background, and source-level API lookup uses
a smart read action over committed PSI.

An optional MCP tools provider uses JetBrains reflection to preserve the existing protocol names and tool descriptors.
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
catalog and SVG previews, and the GitHub release feed. **Cache first** is the default: background work reads
local sources and existing caches, and an explicit API documentation reload can request a fresh snapshot.
**Online** allows automatic requests. **Offline only** also blocks explicit refreshes.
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
The release cache tracks the last successful nonempty response independently of the retry interval. MCP release lookup
reports freshness for the selected major without requiring a network request.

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

The installed-package scanner starts from the nearest `node_modules/@taiga-ui` scope for the source file. It resolves installed Taiga UI packages and follows style imports to preserve package precedence and override behavior.

When `@taiga-ui/proprietary` is installed, the value-resolution graph keeps its reachability rules: declarations in unrelated Taiga UI package files do not become active merely because they exist somewhere under `node_modules`.

The broader token-name catalog used by completion and inspection is separate and may scan additional public style roots for known names without changing effective-value semantics.

### Project stylesheet graph

Project stylesheet discovery starts from the current source file and configured style entrypoints, then follows local CSS/Less/SCSS imports.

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

The docs snapshot therefore filters parsed entities against packages installed in the resolved local package scope and excludes entities introduced after the locally installed Taiga UI version. Angular template cards intersect documented inputs/outputs with the installed Angular-resolved API; remote descriptions may enrich matching properties but cannot add missing bindings or replace installed types. Matching inherited and exposed host-directive members can also obtain descriptions from their locally captured declaring owner. Markdown table parsing treats pipes inside backtick-delimited types as union operators, including escaped generator variants, and discards punctuation-only description artifacts.

MCP example lookup uses the same version-filtered catalog. It returns documented snippets and, for a source file,
separately reports documented exports confirmed by IDE import resolution in that file's context. Generation guidance
uses the selected app's documentation major. The explicit v4-to-v5 guide reads the target major through the same
cache and network policy while retaining the app's installed version in the response.

### Loading and cache lifecycle

Documentation network access, package discovery, disk cache IO, and parsing run off the EDT.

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

The API tab reuses the Doctor's bounded workspace discovery on open and Reload. If it finds multiple supported installation scopes, the tab offers **Auto (current file)** and entries labeled with the installed version and relative project path. Selecting a project pins its package resolution context for the API tab. Reload discovers projects again and refreshes the selected documentation. If the selected project is no longer available, the tab returns to Auto.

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

The bounded action-context stamp check acquire…6020 tokens truncated…from built-in snapshots on a fresh offline installation. Choose **Cache first**, **Online**, or **Offline only** in **Settings | Tools | Taiga UI**.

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
- **Network access** controls the plugin's requests for documentation, CDN icons, and release information. **Cache first** allows manual documentation refreshes. **Online** allows automatic requests. **Offline only** uses installed, bundled, and cached data.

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
