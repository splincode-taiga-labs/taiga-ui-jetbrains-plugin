# Review Angular templates

Save the application first. Template checks support Node.js 22.22.3 or later in the 22 line, 24.15.0 or later in the 24 line, and Node.js 26.x.

- In WebStorm, select a local Node.js executable under **Settings | Languages & Frameworks | JavaScript Runtime**. On macOS with nvm, select the full path printed by `node -p "process.execPath"` in a terminal running the desired version. Both Project View and MCP use this interpreter even when the GUI cannot find Node.js on its PATH.
- If the configured file is missing or lacks execute permission, the plugin uses the first Node.js executable in an absolute directory among the first 128 entries of the IDE process PATH. The CLI uses its own PATH.
- A missing or failed launcher returns `node_unavailable`. An unsupported version returns `unsupported_node` with the detected version. Both mean the scan is incomplete. Select a supported runtime and repeat the check.
- An unreadable, malformed, non-object or symlinked workspace package manifest returns `unavailable_workspace`. Installed package manifests must also be real files; package directory links inside the workspace remain supported. Correct the saved package.json and repeat; the scanner does not guess the workspace boundary or propose edits.

The adapter ships with Angular compiler 22 and TypeScript 6. The TypeScript parser locates component metadata and follows exported declarations. Angular parses the actual template with its escaped-string mode for inline literals. This avoids separate parsers for Java and WebStorm. The application's own strict build remains the authority for syntax and type checking, especially on older Angular versions.

## WebMCP export evidence

CLI and MCP template reports include `webmcpExports` when the selected app has a supported `@taiga-ui-labs/webmcp` read helper. This list contains known public function names present in both declarations and JavaScript. For example, check for `tuiWebMcpMultiSelectionTool` before generating a MultiSelect integration. Verify its arguments against the installed declarations. Application tool names and browser registration require separate runtime evidence.

## Run and interpret

- CLI and CI run `taiga --offline --project apps/store templates --json --limit 50`. Exit 0 means no findings within supported checks, 1 means findings and 4 means incomplete. Preserve findings on exit 4. Other nonzero exits indicate command or environment errors.
- In WebStorm select a saved app directory in Project View and use **Taiga UI → Review Angular Templates**. Review the diagnostics and file diffs. Cancel to leave all documents unchanged. **Apply Changes** groups the proposed edits into one Undo operation. Save and run the review again after applying.
- For JetBrains MCP call `taiga_ui_inspect_app` with `{"mode":"templates","source":"apps/store","limit":50}`. This mode is read-only. Keep using app mode for Angular PSI, accessible names, icons and styles.

Paths are relative to the selected directory. Ranges are half-open UTF-16 offsets after CRLF normalization, including the TypeScript prefix of inline templates. The default finding limit is 20 on CLI and MCP. Review `partial`, `skipped`, `findings` and `integrations`. The JVM reader rejects malformed finding, gap, or integration fields and rejects edits in incomplete reports before they reach CLI, MCP or template preview. Findings include the public import, symbol, declaration path within its package, version, selector and input aliases. Dynamic imports, missing declarations, parse failures, ambiguous owners and projected content can make analysis incomplete. Run per app. Separately review libraries consumed by multiple apps. A dependency declared nearer the component takes precedence over an ancestor's npm alias, even when it names a package outside Taiga UI. Only direct standalone component imports and literal templates are in scope. Static members of imported namespaces, including non-Taiga Angular dependencies, follow the same scope filtering as named imports. Computed or optional namespace access remains incomplete. Component metadata must explicitly specify literal `standalone: true` or rely on the [Angular 19–22 standalone default](https://angular.dev/guide/components). False, dynamic, or missing metadata on earlier or unresolved Angular versions returns `unverified_component_standalone`. Control ownership checks use Angular's selector matcher, including negative selector clauses and the distinction between property and runtime attribute bindings. Required tree inputs accept static text attributes or property/two-way bindings; DOM attribute, class and style bindings do not supply them. Multi-textfield and table context markers use Angular selector evidence rather than DOM binding names. A statically owned legacy Select wrapper can report a missing new marker even with a text-only label or configured owner; these shapes do not receive automatic edits. Select wrapper edits require a real property or two-way items binding; DOM attribute, class and style bindings leave coverage incomplete. An option DOM value binding does not establish a bound sibling for missing-value checks. Direct value-bound option siblings with additional attributes or nested content, including anchors and labels, establish selection evidence when they match the installed value directive selector; only the existing plain unbound button candidates are reported. Option lists containing direct control-flow blocks or structural templates return `dynamic_option_list`; only independently verified static siblings can supply missing-value findings. Control-flow children and structural templates other than the recognized dropdown template produce `dynamic_dropdown_owner` rather than a clean result, duplicate findings, or edits. Child order does not change this coverage boundary. Ordinary text and non-rendering @let declarations do not change static ownership.

| Family                          | Static evidence                                                                                         | Runtime or manual checks                                                                             |
| ------------------------------- | ------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------- |
| Input, ComboBox and MultiSelect | Installed field directive and enclosing textfield, multi mode, plain option values with a bound sibling | Keyboard choice, accessible name, overlay and model update                                           |
| Select                          | Matching wrapper and dropdown declarations, missing option value                                        | Open and select a real item. Only a proven legacy wrapper missing the bare new marker can be edited. |
| Dialog                          | A dialog marker on a host incompatible with the installed template selector                             | Trigger, content, closing and focus return                                                           |
| Table                           | Body, row and cell directive context in a local table                                                   | Projected rows, actual rendering and sorting                                                         |
| Tree                            | Required input aliases on nested tree elements                                                          | Expansion, recursive content and lazy children                                                       |

## Batch edits

Review the preview before applying. The diagnostic range marks the problematic directive. Use `edit.offset` for the insertion, which can be on a different element. For example, the `tuiInputChip` diagnostic can propose adding `multi` to its enclosing `<tui-textfield>` when the installed declarations expose both textfield variants and the chip directive. The owner must be bare and contain just the supported input. Custom directives, additional controls and native selects do not receive this edit.

The IDE verifies the original content and applies approved file changes together. Cancel leaves the batch unchanged. If any target document contains a guarded range, the entire batch is rejected before the first write. One Undo restores the batch. CLI and MCP only report the proposed edits. An incomplete scan suppresses all proposals.

## Optional browser evidence

Use the CLI distribution's `angular/integrations.mjs` from an authorized application test. Resolve the real app directory first. Pass only a dedicated test page and the expected state of a known fixture. Cancelling a Playwright selection closes that page. Cancelling a WebMCP read stops waiting and leaves the page with its owner. The caller controls navigation, authentication and test data.

```js
import {verifyApplication} from './angular/integrations.mjs';

const result = await verifyApplication(appDirectory, {
    report, // parsed templates JSON from this consumer
    compiler, // 'passed', 'failed' or 'skipped' from its actual build
    selection: {
        host: page.locator('tui-textfield').first(),
        kind: 'select', // or 'comboBox'
        label: 'Ada',
        selected: async () => (await page.locator('output').textContent()) === 'Ada',
    },
    bridge, // optional explicit connection
    signal,
});
```

Omit selection and bridge by default. An installed `@taiga-ui-labs/playwright` 1.x with matching public helpers and a local compatible `@playwright/test` is needed for interaction. For a live WebMCP read, supply a host-owned object with the canonical app path in `project`, a live `connected` boolean and an explicitly authorized `tool` from `tuiWebMcpReadTool`. The app needs `@taiga-ui-labs/webmcp` 0.1.x through 0.8.x with that public export. A reachable endpoint alone never enables it. The adapter accepts exactly one text content block containing a JSON object, with no tool error. Ambiguous or non-text results fail; only boolean selected, disabled and expanded states are returned. The five-second read deadline stops waiting and cannot revoke a host operation already started.

For native browser evidence, register a snapshot with Angular in the component that owns the control. Use a dedicated test page. This example uses Angular 22.2.6, WebMCP 0.7.0 and Playwright 1.65.2.

```ts
import {declareExperimentalWebMcpTool} from '@angular/core';
import {tuiWebMcpReadTool} from '@taiga-ui-labs/webmcp';

// In the component constructor, with person bound to the Select
void declareExperimentalWebMcpTool(
    tuiWebMcpReadTool({
        name: 'readSelection',
        description: 'Check the fixture selection',
        read: () => ({selected: this.person.value === 'Ada'}),
    }),
);
```

Launch the test Chromium with `--enable-features=WebMCP` on a secure origin. After Angular mounts, pass this bridge to `verifyApplication` in place of a direct tool. The Taiga Playwright helper is optional for this read.

```js
const bridge = {
    project: appDirectory, // canonical path
    connected: true,
    page,
    url: 'https://taiga-ui.test/', // authorized fixture URL
    name: 'readSelection',
};
```

The adapter lists main-frame tools on the supplied page, checks the exact name, read-only annotation and empty input schema (an empty properties object and absent or empty required array), then calls the tool with `{}`. A missing or incompatible registration fails the requested read. Navigation or replacement of the page WebMCP connection invalidates the result. A passed read can contain `selected: false`. Assert the expected value separately. Only use trusted fixtures because a page controls its own annotations.

Discovery parses the local function declarations and named exports in both the type definitions and the JavaScript entry point with the bundled TypeScript parser. Re-exported modules and other unrecognized packaging shapes stay disabled. Discovery never imports either helper.

Pass the complete templates JSON to `verifyApplication`. A clean report requires at least one analyzed template and no skipped entries. Truncated or inconsistent coverage metadata is rejected before optional tools run.

Each unavailable or omitted integration is skipped independently. If the Playwright helper's inspected runtime or declaration entry, version, or public peer import entry changes after loading (including a peer shared with another consumer), the interaction is skipped with `helper_changed` rather than using Node's cached code. Start a fresh test process after replacing the dependency. A change during interaction also discards its evidence. This does not fingerprint all transitive modules. WebMCP rechecks the inspected runtime and declaration entries before native dispatch and after a read; replacing either entry during the operation invalidates the evidence even without a version bump. Keep failed, incomplete and skipped outcomes separate. Never infer browser success from static checks. Agent review must stay read-only. After separately authorized edits, run the same commands and the project's compiler and authorized tests again.

### Installed consumer capability matrix

Run `python3 scripts/installed_consumers.py /absolute/path/to/taiga /path/to/public-fixtures` with Python 3.11+ and the installed candidate. Prepare six isolated clean apps under the fixture root named `neither`, `playwright`, `webmcp`, `both`, `removed` and `sibling-only`. The last two require a previously removed pair and packages only in a sibling respectively. Prepare those states independently. Each app must have a supported template.

The runner requests offline template reports only. It checks final consumer file contents, symlink targets and directory entries excluding Git, IDE metadata and dependencies. Missing or redirected consumer roots and incomplete filesystem walks fail the check. It cannot establish transient write safety. Capability detection is separate from strict compilation and browser execution. Run the existing authorized interaction controls separately and retain skipped outcomes.

### Compare the candidate with the browser fixture

Set `TAIGA_CANDIDATE_CLI` to an absolute executable from the installed distribution and run `node --test --test-name-pattern="installed Playwright helper" test-fixtures/angular-ui-validation/runtime.test.mjs` with the repository fixtures already provisioned. The test compares the installed CLI reports with the source worker, including the same app before and after helper removal. It then uses the candidate's bundled `angular/integrations.mjs` and actual CLI report for interaction; a missing adapter fails the test. Without this variable both parts run from source. Browser helpers come from the public fixture. Run strict compilation and dialog focus separately.

## Reproduce

Run `npm ci --prefix tools/angular --ignore-scripts`, install the repository fixtures, then run `node --test tools/angular/adapter.test.mjs tools/angular/webmcp-result.test.mjs`. The default fixture uses Taiga UI 4.69.0. The optional `npm run test:releases --prefix test-fixtures/angular-ui-validation` exercises 4.93.0, 4.112.0, 4.113.0, 5.18.0, 5.36.0 and 5.37.0. It covers compiler failures, keyboard selection, table rows and tree expansion. In a previous upstream dialog test on Angular 22.2.6 and Chromium 158, focus returned to the trigger on all four tested 4.x versions including the default fixture. The three 5.x versions failed this check. Do not treat a successful field test as dialog acceptance. The version list is test data. Detection uses installed declarations. Run `node test-fixtures/angular-ui-validation/generate-load.mjs` and `node tools/angular/benchmark.mjs` for the cold 1,000-component scan. The existing required performance job compares WebStorm highlighting and Doctor against main separately.

### Scope of a clean report

Schema 1 adds `coverage.scope` and `coverage.excluded` to describe the static check. Older workers can omit them. Consumers must tolerate additive exclusion identifiers (including `psi`) without changing schema version. A clean result covers supported standalone composition only. An `unverified_standalone` skip means an imported selector-bearing declaration (possibly nested in a tuple) lacks confirmed literal standalone metadata; no edits are supplied for incomplete reports. An `unavailable_directory` skip identifies an inaccessible or concurrently removed directory. Restore access or repeat the scan after filesystem changes; findings from readable directories remain available, but edits are suppressed. Keep strict compilation, PSI, accessibility, icons and runtime checks separate. Severity is left to the consumer. Native Review Angular Templates always displays the scope and separate checks, including on clean or incomplete reports. Its findings and skipped import evidence display the same file and half-open ranges as CLI and MCP. A skipped `missing_exports` with `verification: "unconfirmed"` identifies unresolved named imports from supported entry points in the component imports array, up to the report limit, using the TypeScript file, package specifier, original symbol and half-open UTF-16 range after LF normalization. Check the installed public entry and compiler before concluding that a symbol is absent.

## Executable recipe candidates

The public validation fixture loads `recipes.mjs` from the exact installed Angular and Taiga UI packages. The registry reuses the control family fixture, generated Select, forms and composition sources. The migration case covers the Select dropdown change only. It does not execute a workspace migration. Each entry names a separate interaction check. A compile pass remains partial and cannot promote an example. The basic dialog fixture checks opening and closing. Only the bundled compatibility recipe checks focus restoration after Done and Escape. For applications pinned to an affected release, the separately tested [opt-in single-dialog application example](../skills/taiga-ui-webstorm-mcp/references/dialog-focus-compat.ts) is loaded from the actual bundled skill source for both compilation and browser interaction. Run `npm run test:releases --prefix test-fixtures/angular-ui-validation -- --dialog-compatibility` to test that recipe separately. Release runs the regular matrix, including this recipe, before publication.

The fixture validator accepts an in-memory proposal callback and recompiles only that fixture. It stops after two edits, a cycle, a new diagnostic or no reduction in errors. Source positions use zero-based lines and UTF-16 columns. It never writes a consumer project or executes a suggested command.
