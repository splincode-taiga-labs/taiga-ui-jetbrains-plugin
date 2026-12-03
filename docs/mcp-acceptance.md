# MCP release acceptance

Tracks [#165](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/issues/165).
Implementation and test availability do not imply a successful connected IDE run.
Record the plugin commit and exact IDE/client versions with each acceptance run.

## Automated checks

The Build workflow runs Kotlin style, Gradle tests, packaging, Plugin Verifier and Python runner tests.

| Area                                                    | Automated evidence                                                                                                    |
| ------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------- |
| Offline network modes and mode changes                  | `TaigaNetworkAccessTest`, `TaigaDocsRepositoryTest`                                                                   |
| Documentation provenance and mixed installed versions   | `TaigaOfflineMcpTest`, `TaigaDiscoveryToolsetTest`                                                                    |
| Installed exports, local icons, tokens, release cache   | `TaigaOfflineMcpTest`, `TaigaDiscoveryToolsetTest`, `TaigaReleaseFeedTest`                                            |
| Hidden tools and cached invocation permissions          | `TaigaMcpAccessTest`                                                                                                  |
| Preview, approval, Undo/Redo and stale multi-file plans | `TaigaDiscoveryToolsetTest`, `TaigaDeprecatedTokenToolsetTest`, `TaigaImportToolsetTest`, `TaigaFolderColorBatchTest` |
| Migration revisions and execution results               | `TaigaDiscoveryToolsetTest`, `TaigaNxMigrationToolsetTest`                                                            |
| Client protocol, router adapter and offline runner      | `python3 -m unittest discover -s scripts -p 'test_mcp_*.py'`                                                          |

The CDN-only icon workflow is covered by `CdnIconCatalogCacheTest` and `CdnIconOfflineAcceptanceTest`.
These tests use isolated temporary caches and a fake fetcher; they do not verify reachability of the real CDN.

Run the Build workflow on the actual release candidate. Do not substitute a previous green build.

## Connected IDE checks

Follow [local debugging](local-debugging.md#mcp-tools) for sandbox setup and fixtures.
Use the oldest and newest supported WebStorm builds available for testing; consult
`pluginVerifierIdeVersions` in [gradle.properties](../gradle.properties). Record unavailable features as
not supported only after checking that IDE build. A skipped or unsupported case is not a pass.

| Scenario                              | Required evidence                                                           | Result  |
| ------------------------------------- | --------------------------------------------------------------------------- | ------- |
| Direct SSE, full exposure             | 24 descriptors, both app versions, verified button exports                  | Not run |
| Direct Streamable HTTP, full exposure | Same assertions with HTTP session                                           | Not run |
| Direct read-only exposure             | 19 descriptors; mutation tools absent                                       | Not run |
| Router-only exposure where supported  | No direct Taiga descriptors; eight routed smoke tool types succeed          | Not run |
| Offline cold start on Linux           | Bundled provenance, zero instrumented plugin HTTP dispatches, network trace | Not run |
| Offline warm start                    | Same-major disk cache provenance, zero plugin HTTP dispatches               | Not run |
| JetBrains Air where supported         | Agent reads both app contexts and verified exports through IDE MCP          | Not run |
| Optional MCP dependency disabled      | Editor completion, contextual cards, API browser and Doctor usable          | Not run |

Repeat relevant checks for each IDE build and record the actual result rather than overwriting the matrix
with a single aggregate pass. For an isolated run, use a fresh IDE process and cache appropriate to the case.
The network trace records the entire launched process tree; the Project Doctor counters attribute dispatches
at the four instrumented HTTP call sites. Neither is an unrestricted audit of future uninstrumented code.

## Single-workspace read-only audit

For an existing application with only one Taiga UI major, use the local WebStorm MCP URL and set the plugin to
**Offline only** first. Select an existing TypeScript source with a resolvable Taiga binding and an existing stylesheet.
The line and column point to that binding.

```bash
python3 scripts/audit-mcp-workspace.py '<local MCP URL>' \
    --source apps/demo/src/app.ts \
    --stylesheet apps/demo/src/styles.less \
    --directory apps/demo \
    --line 10 --column 20 --expected-version 4.69.0
```

Use `--transport http` for Streamable HTTP and `--migration-directory .` when the Nx workspace root differs from
the app directory. The audit checks all 19 read-only tool types, records unexposed tools,
and never invokes the five mutation tools. The report contains statuses rather than returned source or migration data.
Exit 0 means all read-only probes passed; exit 1 means a failed check or protocol error; exit 2 means incomplete.
A missing saved Nx plan or uncached icon/release data can prevent a complete pass.
Use `--exposure full` to require all 24 descriptors, or `--exposure read-only` to require exactly the
19 read-only descriptors and reject visible mutation tools. Both modes also require input schemas and reject
unexpected Taiga descriptors before invoking any tool. The default `--exposure any` permits partial discovery.

The audit requires valid request counters and compares them before and after the run. A nonzero unchanged baseline
is valid for a warm cache. For a fresh IDE process in Offline only mode, add `--assert-no-plugin-requests` to
reject any nonzero baseline and require zero instrumented dispatches throughout the audit. The JSON report
separates `networkRequestsUnchanged` from `networkRequestsZeroSinceStartup`.
Zero counters alone do not prove cold-start cache provenance, network isolation or an external client's authorization
or routing. Use only the IDE's authorized local connection; run gateway-specific checks through that gateway.

## Interactive checks on a disposable workspace

- [ ] Use actual source bindings to exercise `taiga_ui_api_at` and compare with installed declarations.
- [ ] Inspect app findings, read documented API, resolve tokens and check exact color matches through MCP.
- [ ] Preview each cleanup; decline the IDE prompt and verify unchanged files.
- [ ] Approve each cleanup, check the exact diff and undo it using the IDE.
- [ ] Change source or installed exports after preview and verify stale revisions are rejected.
- [ ] Inspect official Angular/Nx migrations and a saved Nx plan. Decline once; approve only in a disposable pre-provisioned workspace.
- [ ] In a CDN-only proprietary app, explicitly refresh the icon catalog in Cache first, switch to Offline only, restart the IDE, and verify cached names through MCP and Project Doctor without increasing request counters.
- [ ] Check manual documentation refresh, icon previews and background release checks in Offline only.
- [ ] Change network policy during a refresh; verify no subsequent requests start and local sources remain available.

Do not approve a source-changing tool in a real project merely to complete this checklist.
Do not mark the epic complete or describe all transports/clients as verified until the outstanding checks have
recorded evidence. For supported limitations, document the affected IDE/client and scenario.

## Record a run

- Plugin commit:
- IDE build:
- Client and version:
- Transport and exposure:
- Network mode and cache origin:
- Smoke JSON and network report (local paths):
- Interactive checks:
- Result and limitations:
