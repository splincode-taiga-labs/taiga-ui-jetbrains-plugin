# Debugging the plugin on a real project

Use Gradle's `runIde` to test the current plugin in an isolated WebStorm sandbox. Its settings, caches, and plugins are separate from your normal IDE installation.

## Prerequisites

- JDK 21 as `JAVA_HOME` for Gradle, Detekt and the standalone CLI, plus an installed JDK 25 for the IDE plugin compilation toolchain;
- the repository checked out locally;
- the real project already containing `node_modules/@taiga-ui/design-tokens`;
- an absolute path to that project.

The bundled skills install from the plugin ZIP. Node.js is needed for the pinned npm fixture tests and for running a project's Angular or Nx CLI. Run `npm ci` in this repository before running the root package fixture tests.

## Open a real project in the downloaded sandbox WebStorm

From the plugin repository:

```bash
./gradlew runIde \
  -PdebugProjectPath="/absolute/path/to/your/project"
```

Gradle uses the WebStorm version pinned by `platformVersion` and opens the supplied project in the sandbox IDE.

In the sandbox project, move the pointer over a Taiga UI token name inside `var(...)` and keep it still for about 500 ms. Design-token hover uses its custom Swing popup. Taiga UI selectors and input/output names use the same delay for their contextual cards.

For a keyboard check, place the caret on `tuiButton`, `tui-calendar`, or an input and invoke **Show Taiga UI Card** through Find Action or **Alt+Shift+Q**. Check Tab/Shift+Tab, Enter/Space, API search, Back and Escape. The explicit action also works when mouse-hover documentation is disabled. **View | Quick Documentation** / `Ctrl+Q` (`F1` on the default macOS keymap) separately tests the informational native documentation provider.

Pin an input card, then add another receiving directive, change its component imports, or edit an installed input declaration. Verify that source-changing actions stop working until **Refresh** / **F5**, while navigation remains available. Repeat after Undo/Redo. Check that value/template actions refresh their current value and API, that a renamed binding remains refreshable, and that deleting the original tag cannot redirect an old action to another element.

For card UX regression checks:

Use the pinned real-package fixture and record results in [documentation-acceptance.md](documentation-acceptance.md). It includes inline/external templates, shared inputs, host directives and a missing-import component for native Angular quick fixes.

- Add a missing required input and immediately type an expression without clicking the editor. Verify the caret and focus stay inside the new binding through automatic Refresh, and one Undo removes the insertion.
- Resize and move a pinned card, select a parameter from the vertical Inputs list, then change a related declaration and press F5. Verify the member, Back history, scroll position and popup geometry survive with fresh types.
- Invoke Show Taiga UI Card while indexing and on an unimported selector. Verify progress and the unavailable-target message, then use Angular quick fixes and check the native import intentions offered by WebStorm.
- Open an input with more than 12 finite values, use value search, then invalidate the card. Apply must remain disabled after filtering.
- Verify that the card has no Details disclosure, Browse API footer, View API link or clipboard buttons. Check the code indentation in the Examples tab.
- Hover a binding name: verify its background highlight and the popup pointer, then close the popup and verify the highlight is removed. Repeat at the screen edges and after pinning.
- Check long descriptions/types and multiple receivers in light and dark themes at 100%, 125% and 200% display scaling. All actions must remain reachable with Tab and the card must fit the screen.

After changing plugin code, stop the running sandbox IDE and start `runIde` again. Hot reload is not used for plugin classes or `plugin.xml` extension registrations.

## Run against the locally installed WebStorm

To use a specific local WebStorm build instead of the downloaded platform, pass `localIdePath` as well:

```bash
./gradlew runIde \
  -PlocalIdePath="/Applications/WebStorm.app/Contents" \
  -PdebugProjectPath="/absolute/path/to/your/project"
```

The local IDE build must remain compatible with the plugin's configured `sinceBuild`.

## MCP tools

Open the project in sandbox WebStorm. Enable the bundled **MCP Server** plugin, then turn on the server in
**Settings | AI | MCP Server**. Auto-configure a detected client such as Codex or JetBrains Air when your IDE
build offers it. For any compatible MCP client, copy the HTTP, SSE, or stdio configuration shown by the IDE
and select a transport the client supports. Restart the client after changing its configuration. See the
[JetBrains MCP Server guide](https://www.jetbrains.com/help/webstorm/mcp-server.html).

Call `tools/list` from the client. On builds with **Exposed Tools**, confirm that the Taiga UI tools are enabled.
If a tool is marked **Router-only** on a build that supports routing, use the JetBrains router and repeat a tool call
through it. Direct discovery requires enabling the tool for direct exposure. Pass a source path relative to the
opened project, picking a file from the intended app in a mixed monorepo.

| Tool                                 | Example arguments                                            |
| ------------------------------------ | ------------------------------------------------------------ |
| `taiga_ui_inspect_project`           | `{"source":"."}`                                             |
| `taiga_ui_inspect_app`               | `{"source":"src/app.html","mode":"migration"}`               |
| `taiga_ui_search_api`                | `{"source":"src/app.html","query":"tuiButton"}`              |
| `taiga_ui_read_api`                  | `{"source":"src/app.html","sectionId":"components/button"}`  |
| `taiga_ui_api_at`                    | `{"source":"src/app.html","line":1,"column":9}`              |
| `taiga_ui_get_generation_context`    | `{"source":"src/app.ts"}`                                    |
| `taiga_ui_get_examples`              | `{"source":"src/app.ts","names":["tuiButton","Calendar"]}`   |
| `taiga_ui_get_migration_guide`       | `{"source":"src/app.ts"}`                                    |
| `taiga_ui_search_tokens`             | `{"source":"src/styles.css","query":"background"}`           |
| `taiga_ui_resolve_token`             | `{"source":"src/styles.css","name":"--tui-background-base"}` |
| `taiga_ui_match_color`               | `{"source":"src/styles.css","color":"#fff"}`                 |
| `taiga_ui_preview_folder_colors`     | `{"directory":"src"}`                                        |
| `taiga_ui_apply_folder_colors`       | `{"directory":"src","revision":"<preview revision>"}`        |
| `taiga_ui_search_icons`              | `{"source":"src/app.html","query":"search"}`                 |
| `taiga_ui_convert_rem`               | `{"rem":"1.25"}`                                             |
| `taiga_ui_check_release`             | `{"source":"."}`                                             |
| `taiga_ui_inspect_migration`         | `{"directory":"."}`                                          |
| `taiga_ui_run_migration`             | `{"directory":".","revision":"<inspection revision>"}`       |
| `taiga_ui_inspect_nx_migration_plan` | `{"directory":"."}`                                          |
| `taiga_ui_run_nx_migration_plan`     | `{"directory":".","revision":"<plan revision>"}`             |

Use paths and token names from a disposable test workspace. Compare the version and source information with Project
Doctor, token values with Token Explorer, and a binding with Quick Documentation. WebStorm's built-in
`get_file_problems` reports IDE inspection findings for individual files. The Doctor's **Analyze App** and
**Analyze v4 to v5 Migration** actions run the existing batch inspections over the selected app in WebStorm.
`taiga_ui_inspect_app` uses the same inspection sets and returns project-relative findings. A bounded result reports
`partial: true` if it skips files larger than 1 MiB or reaches the file or finding limit.

For each matched documentation entry, `taiga_ui_get_examples` includes `exportVerification.status` and
`exportVerification.unconfirmedSymbols`. The existing `verifiedExports` array lists confirmed symbol and package pairs.

| Status                 | Meaning                                              |
| ---------------------- | ---------------------------------------------------- |
| `verified`             | WebStorm confirmed every documented symbol.          |
| `partial`              | WebStorm confirmed some documented symbols.          |
| `unconfirmed`          | WebStorm could not confirm any documented symbol.    |
| `source_file_required` | Retry with a file from the target app.               |
| `no_candidates`        | The entry has no symbol and package pairs to verify. |

For folder cleanup, pass the preview's revision to the apply tool, review the IDE diff, and confirm. Check cancellation,
stale revision rejection, and IDE Undo in the disposable workspace. Import fixes, deprecated token replacement and
folder color replacement reject an approved batch before writing if a target document contains a guarded range. For migration, inspect the workspace before
requesting execution and decline the first confirmation. Use a separate disposable workspace with pre-provisioned
Angular/Nx dependencies for a successful run. The CLI uses its own registry and network configuration.

### Automated connected-client smoke check (SSE)

Start the sandbox with both installed v4 and v5 fixture apps in one opened workspace. Enable direct MCP tool
exposure and select **Offline only**. Use a fresh documentation cache for the bundled check, and block outbound
network separately while allowing loopback. With the SSE endpoint copied from the IDE, run:

```bash
python3 scripts/smoke-mcp.py '<local SSE URL>' \
  --v4-source path/to/v4/app.ts --v5-source path/to/v5/app.ts
```

The script lists all 24 Taiga UI tools (19 in read-only mode), checks installed majors, API search, verified button
exports, the migration guide, release freshness and rem conversion. It repeats the read-only calls in the same
session. Use `--origin DISK_CACHE` for a pre-populated disk cache or `--read-only` after disabling MCP project changes.
The script does not call any mutation tool. It does not start the IDE, prove zero outbound attempts, or verify
router-only exposure or other transports. Record the IDE build and the printed server information with the result.
CI tests the Python client logic without starting an IDE; run this connected check separately.

### Streamable HTTP transport

For IDE builds offering **Copy HTTP Stream Config**, use its local URL and explicitly select `--transport http`.
For example, after configuring the sandbox:

```bash
python3 scripts/run-mcp-sandbox.py '<HTTP Stream URL>' --transport http
```

The same flag is supported by the descriptor exporter, standalone smoke runner and Linux offline runner.
For a directly exposed tool that cannot resolve the target project, add
`--project-path '<opened IDE project root>'` to `scripts/smoke-mcp.py`, `scripts/audit-mcp-workspace.py`,
or `scripts/benchmark-intelligence.py` (separate from its CLI `--project` app directory).
The sandbox runner supplies its known fixture root in both direct and router modes.
Use the absolute project root as opened by WebStorm, not the app subdirectory or source file.
The runners forward it only when the direct tool advertises a string `projectPath`. Without the option,
calls are unchanged. Router-only project selection remains separate. Published smoke/audit results do not
include the explicit path or raw tool error text; inspect local logs and traces before sharing them.

SSE remains the default. The small test client supports the negotiated 2025 request/response protocol,
JSON and per-request SSE responses, and optional HTTP session IDs. It does not implement unsolicited server
requests, asynchronous GET streams, resume, or newer stateless protocol revisions.
Both transports require a matching JSON-RPC 2.0 response with an object result and no error;
server requests are not mistaken for responses on SSE streams.
The Python tests exercise a local protocol fixture; verify actual IDE compatibility separately.

### Router-only exposure

On IDE builds that offer **Router-only** in **Settings | AI | MCP Server | Exposed Tools**, enable the Taiga tools
and mark them router-only rather than disabling them. Keep the JetBrains `execute_tool` router exposed.
For external smoke clients (SSE or Streamable HTTP), set **Enable router-only mode for** to **All agents**
under **Exposed Tools** and apply the settings. With **ACP agents only** (the observed default on WebStorm 2026.3.1),
external clients can still discover the Taiga tools directly even when each is marked Router-only.
Reconnect the external client and check discovery before running the smoke. Restore the previous scope after testing.
The [WebStorm MCP guide](https://www.jetbrains.com/help/webstorm/mcp-server.html#universal-tools) documents
the router's `command` and `projectPath` arguments.

```bash
python3 scripts/run-mcp-sandbox.py '<HTTP Stream URL>' --transport http --router-only
```

The same mode works with the standalone smoke and Linux offline runners. For standalone smoke, pass
`--project-path` with the opened project root if needed. The sandbox runner supplies its fixture root.
The check requires `execute_tool` with a compatible advertised schema and no directly listed Taiga tools.
It routes the same eight read-only tool types and records their names in the JSON report. It never falls back
to direct calls or runs mutation commands. This verifies invocation of the tested subset, not discovery
of all hidden descriptors or hidden mutation permissions. Run the direct read-only discovery check separately.

For JetBrains Air, connect the IDE through its MCP settings or use its IDE-provided server when available.
In the agent session, ask it to read generation context for the v4 and v5 fixtures, then find the button
examples and report installed versions and verified exports. If only the router is exposed, ask it to
use the advertised `execute_tool` schema. Record the actual Air version, IDE build, transport and results.
Do not treat the Python protocol fixture as evidence that Air itself was tested.

### Start and stop the sandbox automatically

For repeatable local E2E runs on macOS or Linux, install the pinned v4/v5 fixtures once:

```bash
npm run install:fixtures --prefix test-fixtures
./gradlew runIde -PdebugProjectPath="$PWD/test-fixtures"
```

In this sandbox (not your normal IDE), trust the fixture workspace, finish the initial setup, enable MCP
with a dedicated local port, enable direct Taiga tool exposure, select **Offline only**, copy the SSE URL,
and close the sandbox. The runner reuses these settings; it does not modify JetBrains configuration files.

```bash
python3 scripts/run-mcp-sandbox.py '<sandbox SSE URL>'
```

The runner opens the same fixture workspace, waits for MCP discovery, runs the smoke check against the
checked-in TypeScript source files, saves logs and the JSON result under `build/reports/mcp-smoke/run-*`,
and stops the launched process group even if the smoke check fails. The endpoint must be unused before launch.
Use `--local-ide-path` to select a compatible installed IDE, `--read-only` for a configured read-only sandbox,
or `--origin DISK_CACHE` for provisioned docs. Use a fresh sandbox cache for the bundled check.
Startup and smoke timeouts can be set independently. Gradle and IDE dependencies must already be cached
for a fully disconnected run; network isolation must be configured separately.
CI covers the runner logic without launching a graphical IDE. The actual connected run is a separate local check.

### Run with external networking disabled (Linux)

After configuring the sandbox and provisioning Gradle, IDE and npm dependencies as above, close the sandbox.
On Linux with user/network namespaces enabled and `iproute2` and `strace` installed, run:

```bash
python3 scripts/run-mcp-offline.py '<sandbox SSE URL>'
```

The wrapper creates a private network namespace with only the loopback interface enabled, checks that there is no
default route, and runs the same sandbox smoke check with Gradle's `--offline` flag. Local MCP and local GUI sockets remain usable; external IP
networking is unavailable. Use a local display (for example Xvfb); a remote display or license service may not work.
No host firewall rules are changed. The wrapper fails if the namespace cannot be created rather than silently
running with networking enabled.

Inspect `build/reports/mcp-offline/run-*/network.json` and `connect.trace` for attempted non-loopback IPv4/IPv6
connections and explicitly addressed sends, including failed `connect`, `sendto`, `sendmsg` and `sendmmsg` calls.
The JSON report counts connects and send destinations separately; an addressed datagram attempt does not
prove the datagram reached its destination. Add `--strict-ip-attempts` to fail on either kind of non-loopback
attempt (`--strict-connects` retains its existing connect-only behavior). This trace includes Gradle, WebStorm
and their child processes, not only Taiga UI. A nonzero count is not by itself evidence that the plugin
attempted a network request. The trace does not capture packets or attribute calls to individual plugins.
String payloads are abbreviated; keep raw traces local because they can include local socket paths.

The offline runner also requires zero plugin HTTP dispatch attempts since IDE startup. Project Doctor's MCP result
contains process-wide `networkRequests` counters for documentation, icon catalog, SVG preview and release HTTP
entry points. They count attempted dispatches, including failures, not individual redirects or successful responses.
They contain no URLs, project paths or payloads and are not transmitted as telemetry. A fresh IDE process is
required for the zero-counter check; use `--assert-no-plugin-requests` with the ordinary sandbox runner to opt in.
The counters cover the instrumented plugin HTTP entry points, not all third-party or IDE networking.

CI tests the isolation checks and trace parser, not a real isolated WebStorm launch.

### Verify code generation with a connected MCP client

1. Open a disposable workspace with Taiga UI 4 and 5 installed in separate apps. Set **Network access** to
   **Offline only** and connect the client through **Settings | AI | MCP Server**. Confirm both generation tools
   are exposed.
2. From the client call `taiga_ui_get_generation_context` and `taiga_ui_get_examples` for each app's TypeScript file.
   Request `["components/button", "components/button-x"]` and compare the installed and documentation majors.
   Both apps should confirm `TuiButton` from `@taiga-ui/core`. The v5 app should also confirm `TuiButtonX`.
3. Generate a small standalone component in each app from those results. Use `TuiButton` in both apps and
   `TuiButtonX` only in v5. Run each app's Angular build or template type check.
4. Repeat the example request with the app directory as `source`. Check that the button example stays available
   and its verification status is `source_file_required`. Record the MCP client, its version, and the IDE build.

### Offline smoke check

1. Start a fresh IDE sandbox with local Taiga UI packages for v4 and v5, and select **Offline only** in
   **Settings | Tools | Taiga UI**. Block external network access while keeping the local MCP connection available.
2. With an empty IDE disk cache, start the IDE and connect a generic MCP client. List the tools and call the examples
   above against the corresponding fixtures. Confirm API search and read report `BUNDLED` with the app's own major
   and an upstream revision. Use `taiga_ui_api_at` to check installed declarations for a real binding. Request the
   v4-to-v5 guide from the v4 app and confirm that its documentation major is 5.
3. Repeat with a valid and then stale same-major disk cache. Check that the response reports `DISK_CACHE`, exposes
   freshness, and uses the disk cache over the bundled version. Check an invalid cache falls back to the bundle.
4. Reload the API tab and a contextual card, open the icon browser, call the release tool, and inspect outbound
   connections. Confirm no access attempts to the Taiga UI documentation host, the T-Bank CDNs, or GitHub Releases.
5. In a sandbox with network available, start a refresh in **Online**, switch to **Offline only**, then repeat
   the lookups. Check that cached/local results remain available and the plugin stops initiating requests.
6. Record the IDE build, client and version, transport, router support, and the result for each case. Repeat on
   the oldest and newest supported IDE builds. Disable the optional **MCP Server** plugin and confirm the Taiga UI
   editor, API browser and Doctor still work.

**Online** is the default. It allows automatic documentation downloads, uncached CDN icons and previews,
and GitHub release polling and notifications. It can still serve cached or bundled data. An already loaded
documentation index does not automatically recheck its age on every lookup; use the API tab's **Reload**
or an explicit card refresh when necessary. **Cache first** uses local data for automatic operations, including MCP
calls, and permits explicit documentation refreshes. **Offline only** uses cached or bundled data even when the
user clicks Reload. Cached release and remote icon data are available within the running IDE session when previously
fetched. Missing remote-only data appears as unavailable. The network policy governs the plugin's data access.
An AI client may still require an online model connection, and an external documentation link opens in the browser.

For the default and persistence smoke, use a fresh IDE profile without a saved network mode. Confirm that
Online is selected; apply Cache first or Offline only, reopen Settings, and restart the IDE to verify that the
chosen mode is retained. A profile relying on the old implicit Cache first default has no persisted mode to retain.

### Update bundled documentation

The v4 and v5 snapshots are generated documentation published by the Apache-2.0-licensed
[Taiga UI project](https://github.com/taiga-family/taiga-ui). Keep the license and attribution alongside the archives.
During release preparation, verify that the upstream GitHub Pages revision has the expected majors at
`v4/llms-full.txt` and `llms-full.txt`, then run:

```bash
python3 scripts/update-docs-snapshots.py <gh-pages-commit-sha> --retrieved <yyyy-mm-dd>
./gradlew test --tests '*TaigaDocsRepositoryTest'
```

Review the manifest and commit the archives with it. Plugin builds use the checked-in bytes. A snapshot identifies a
documentation major and deployment revision. Use installed declarations to verify bindings for a specific minor version.

## Verify the Nx migration MCP tools

Use a disposable Nx workspace with its local CLI installed and a saved `migrations.json` containing
`@taiga-ui/cdk`'s `updateToV5` migration. The Run tool applies the full saved plan, including migrations from
other packages. A previously applied step may run again.

1. Open the workspace in the sandbox WebStorm. In **Settings | AI | MCP Server**, enable the server and use the
   Codex auto-configuration option or the configuration snippet for your MCP client.
2. In the connected client, list tools and call `taiga_ui_inspect_nx_migration_plan` with `{"directory":"."}`.
   Check the workspace and plan paths, step order, and returned `revision`. A preview should leave the workspace clean.
3. Call `taiga_ui_run_nx_migration_plan` with the same directory and revision. Decline the prompt in WebStorm and
   check that the tool returns `cancelled` and the workspace stays clean.
4. In the disposable workspace, make the same call and approve the plan. Check the structured result, CLI output,
   and installed CDK version. Repeat the inspect/run sequence with a change to `migrations.json` between calls and
   verify that the stale revision is rejected before Nx starts.
5. Disable the **MCP Server** plugin and restart the sandbox. Verify the Taiga UI folder menu and Doctor still load.
   Repeat the smoke check on the oldest and newest supported WebStorm builds.

## Attach a debugger

Start the sandbox JVM in debug mode:

```bash
./gradlew runIde --debug-jvm \
  -PdebugProjectPath="/absolute/path/to/your/project"
```

Gradle waits for a debugger on `localhost:5005` before WebStorm starts.

In the WebStorm instance where the plugin repository is open:

1. Open **Run | Edit Configurations**.
2. Add **Remote JVM Debug**.
3. Use host `localhost` and port `5005`.
4. Start that configuration.

Useful breakpoint locations:

```text
DesignTokenHoverPopupListener.mouseMoved
DesignTokenHoverPopupController.mouseMoved
DesignTokenHoverPopupController.handleRequest
DesignTokenHoverPopupController.showPopup
DesignTokenReferenceAtOffsetFinder.find
DesignTokenIndexService.resolveToken
DesignTokenValueResolver.resolve
DesignTokenHoverPopupModel.create
DesignTokenHoverPopupPanel.<init>
```

## Inspect sandbox logs

The sandbox log is normally written under:

```text
build/idea-sandbox/*/log/idea.log
```

To find the exact current file:

```bash
find build/idea-sandbox -name idea.log -print
```

Watch it while reproducing a problem:

```bash
tail -f build/idea-sandbox/*/log/idea.log
```

`DesignTokenIndexService` writes package-index build failures to this log.

## Collect performance diagnostics

Performance diagnostics are disabled by default and never send data outside the IDE process. Enable them for a sandbox run with a JVM system property:

```bash
JAVA_TOOL_OPTIONS="-Dtaiga.design.tokens.performanceDiagnostics=true" \
./gradlew runIde \
  -PdebugProjectPath="/absolute/path/to/your/project"
```

The plugin writes one `Taiga UI performance` log entry for each measured operation. Current metrics cover:

```text
package-scan
project-graph-build
psi-extraction
index-composition
value-resolution
icon-catalog-load
```

Use the same user action before and after an optimization and compare operation counts and durations in `idea.log`. The representative Angular/Nx test fixture contains 40 imported stylesheets so future invalidation and declaration-cache changes can be compared against a stable workload.

## Reset the sandbox

When cached IDE state or an old plugin installation interferes with reproduction, stop the sandbox and remove its generated state:

```bash
rm -rf build/idea-sandbox
./gradlew runIde \
  -PdebugProjectPath="/absolute/path/to/your/project"
```

The real project itself is not deleted. Only the isolated IDE settings, system caches, logs, and installed sandbox plugins are recreated.

## Verify the installed package that will be indexed

The resolver searches upward from the opened source file for the nearest package at:

```text
node_modules/@taiga-ui/design-tokens/package.json
```

For monorepos, open and test a source file under the workspace whose nearest `node_modules` contains the expected package version. Different physical package roots receive separate cached indexes; npm or pnpm aliases pointing to the same real package reuse one index.

### Release information and notifications

Project Doctor's **Check for updates** reads the latest stable release in the installed major. In **Cache first** the explicit action may contact GitHub; **Offline only** reads persisted release data and never sends requests. The explicit check still respects the selected network policy. **Online** also checks in the background. The last successful release snapshot is shared across projects and stored on disk; failed requests do not renew its timestamp. The Doctor displays freshness and a release link, not an automatic package upgrade. MCP `taiga_ui_check_release` keeps its existing cache-only behavior in Cache first and Offline only.

In Online mode, fresh newer releases can produce an IDE balloon in the **Taiga UI Releases** notification group. Notification preferences remain configurable in the IDE. Deduplication is per project and major. Stale data never triggers an automatic notification. A different major or prerelease does not count as a same-major update. No general announcement feed is introduced.
