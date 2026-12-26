# MCP release acceptance

Tracks [#165](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/issues/165).
Implementation and test availability do not imply a successful connected IDE run.
Record the plugin commit and exact IDE/client versions with each acceptance run.
For managed client recovery, follow the [managed agent re-acceptance runbook](managed-agent-acceptance.md).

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

The standalone CLI matrix exercises both supported launcher types. The Angular UI fixtures use strict Angular
template compilation, installed declaration resolution, TestBed and Chromium. Run
`npm run install:fixtures --prefix test-fixtures` and `npm ci --prefix test-fixtures/angular-ui-validation`,
then install the test browser with `node test-fixtures/angular-ui-validation/node_modules/playwright/cli.js install chromium --only-shell`.
Run `npm test --prefix test-fixtures/angular-ui-validation` with these dependencies already installed. Use
`CHROMIUM_PATH` to select an existing compatible Chromium. The fixtures are synthetic and use Angular 22.2.6,
TypeScript 6.0.3 and Taiga UI 4.69.0, with the repo's existing v5 fixture used for the cross-major control.

Run the Build workflow on the actual release candidate. Do not substitute a previous green build.

## WebStorm 2026.3.1 acceptance with tclaude

Reported setup: plugin 0.11.0, Angular 22.2.6, Nx 23.2.1, TypeScript 6.0.3 and Taiga UI 4.69.0.

| Category                      | Observed evidence                                                                                                                                                  |
| ----------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Plugin defect                 | The Nx installation exposes `dist/bin/nx.js`, while migration inspection in the CLI and both MCP endpoints assumed `bin/nx.js`.                                    |
| Plugin defect                 | The bundled launcher prefixes `--offline`. The CLI interpreted `--version` without a value as a documentation option after that prefix.                            |
| Plugin defect                 | Only `taiga-ui-webstorm-mcp` was found in the user environment. The 0.11.0 extractor selects only that directory even when the archive includes five skills.       |
| Environment or evidence limit | Only one installed Taiga major was exercised. The harness results expose no per-call timings, descriptor sizes, or cold-start network trace.                       |
| Model output                  | The MCP-assisted generation selected the correct Taiga API. The generated component still failed strict Angular compilation because an Angular import was missing. |
| Confirmed capability          | Connected read-only lookups returned generation guidance, package context, API search, documented API and examples for the installed v4 app.                       |
| Pending gates                 | Repeat clean installation and upgrade in WebStorm and recheck all three migration entry points against real Nx 23. See the connected and interactive gates below.  |

### MCP lookup cost

| Context             | Calls | Wall time |
| ------------------- | ----: | --------: |
| Packages only       |    13 |  49.353 s |
| Skills and CLI      |    16 |  47.894 s |
| Skills, CLI and MCP |    33 |  92.596 s |

Each row is one harness session. These totals combine discovery, model work and tool calls. No timing is attributed
to any one layer. The accepted observation is higher call count and time in this MCP session.

`get_generation_context` repeats installed package names and can include up to 4,000 characters each of general
guidance and common mistakes. `read_api` and `get_examples` can overlap on the documented example, but example
export verification and installed binding evidence are separate. Cache discovery per connection and reuse app/API
results within the same dependency context. For a known API, use a targeted example or installed binding first.
For discovery by section ID, compare the existing compact search option at the same query and limit.

For a connected run, use `scripts/benchmark-intelligence.py` with the same app path and MCP source.
If IDE project selection is ambiguous, add `--project-path '<opened IDE project root>'` separately from
`--project` (the CLI app directory). Keep `--source` relative to the opened IDE project.
The benchmark includes the forwarded `projectPath` in its compact serialized request byte and token
estimates, but does not print the request or the path. Measurements exclude the JSON-RPC envelope.
It records descriptor and schema sizes, the cost of one discovery, generation-context bytes per field,
full and compact search response sizes, and the known-API vs discovery workflow. It measures serialized payloads
and tool round trips, independently of model generation. To measure exact repeat lookups in a harness session,
run `python3 scripts/agent_call_profile.py < calls.jsonl` over one sanitized trace in call order. Record
one object per observed call: `tool`, `transport` (`direct`, `router`, `cli`, or `other`),
and `outcome` (`ok`, `failed`, `blocked`, or `unverified`). For routed calls record the effective
tool name, not `execute_tool`. Assign opaque `connection`, `app`, `evidenceRevision`, and `request`
IDs. Only share a request ID for the same effective arguments; change the evidence revision when
a relevant source, its installed dependencies, or the available tool contract changes. Use null
for unknown IDs rather than assuming matches. Partial results are `unverified`, even when the tool
succeeded at the protocol level.

The profiler publishes only counts, without argument values or scope identifiers. Its
`calls`, `taigaCalls`, and `repeatedCalls` feed the matched-trials report. It also reports
successful repeated Taiga lookups across direct and routed calls under the same evidence revision,
separately from retries and generic tool calls. Do not equate exact repeats with safe skips:
the trace does not prove that the agent had the earlier result in context.

Local measurements used UTF-8 compact JSON and excluded protocol envelopes and model context.

| Sample                                                                                  |                                                                Size |
| --------------------------------------------------------------------------------------- | ------------------------------------------------------------------: |
| 24 Taiga descriptors from the signed 0.11.0 plugin, reflected with WebStorm 2025.3.6    |               19,831 bytes, including 14,318 bytes of input schemas |
| Generation context for the public v4.69 fixture                                         | 3,620 bytes, including 3,217 bytes of checklist and common mistakes |
| Full and compact search for `button`, limit 5, in the same fixture                      |                   1,925 and 1,197 bytes, with identical section IDs |
| Four CLI lookups for discovery vs. one lookup for a known section, public v4.93 fixture |                                                 6,200 and 777 bytes |

The local schema measurement used JetBrains reflection outside a connected session. Repeating discovery for
unchanged tool exposure can resend this payload. The compact search omits symbols, selectors and summaries;
use it for section lookup and keep full binding, export and composition checks. Connected round-trip and
repeat-lookup measurements remain pending.

## Connected IDE checks

Follow [local debugging](local-debugging.md#mcp-tools) for sandbox setup and fixtures.
Use the oldest and newest supported WebStorm builds available for testing; consult
`pluginVerifierIdeVersions` in [gradle.properties](../gradle.properties). Record unavailable features as
not supported only after checking that IDE build. A skipped or unsupported case is not a pass.

| Scenario                                 | Required evidence                                                                                       | Result  |
| ---------------------------------------- | ------------------------------------------------------------------------------------------------------- | ------- |
| Direct SSE, full exposure                | 24 descriptors, both app versions, verified button exports                                              | Not run |
| Direct Streamable HTTP, full exposure    | Same assertions with HTTP session                                                                       | Not run |
| Direct read-only exposure                | 19 descriptors; mutation tools absent                                                                   | Not run |
| Router-only exposure where supported     | No direct Taiga descriptors; eight routed smoke tool types succeed                                      | Not run |
| Offline cold start on Linux              | Bundled provenance, zero instrumented plugin HTTP dispatches, network trace                             | Not run |
| Offline warm start                       | Same-major disk cache provenance, zero plugin HTTP dispatches                                           | Not run |
| Clean IDE install and upgrade            | All five skills in the shared directory, profile symlinks, working launchers and preserved user entries | Not run |
| Other supported harnesses and transports | Repeat discovery, invocation and permission checks (including registered stdio)                         | Not run |
| Interactive confirmations and Undo/Redo  | Reject and accept mutations in a disposable app, verify diff, Undo and Redo                             | Not run |
| Connected mixed v4/v5 workspace          | Both apps return correct installed versions, exports and composition evidence                           | Not run |
| JetBrains Air where supported            | Agent reads both app contexts and verified exports through IDE MCP                                      | Not run |
| Optional MCP dependency disabled         | Editor completion, contextual cards, API browser and Doctor usable                                      | Not run |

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

Use `--transport http` for Streamable HTTP. If direct discovery succeeds but the IDE cannot determine the
target project, pass `--project-path '<opened IDE project root>'` (an absolute path on the IDE host).
The audit forwards it only to tools advertising a string `projectPath` and keeps source/directory arguments
project-relative. A target resolution error is reported as `target_project_unresolved` (or
`final_target_project_unresolved` for the final Doctor check), without copying server error text or the local path.
Do not publish raw MCP traces or local IDE logs without reviewing them for sensitive paths.

Use `--migration-directory` to select the workspace for new migration inspection (defaults to `--directory`).
Use `--nx-migration-plan-directory` to select a separate workspace for saved Nx plan inspection (defaults to
`--migration-directory`, then `--directory`, preserving existing invocations).

For a complete Nx audit, prepare two independent workspace roots within the same opened IDE project
before running the audit:

- `--migration-directory nx/fresh`: local Nx CLI, installed Taiga UI CDK v4, no `migrations.json`.
- `--nx-migration-plan-directory nx/saved`: local Nx CLI and an existing valid `migrations.json` containing
  the `@taiga-ui/cdk` `updateToV5` step with a v5 version.

Both paths are project-relative and must resolve to different Nx workspace roots, not merely two folders
in the same Nx workspace. The audit does not generate, remove, archive or execute migration plans.

The audit checks all 19 read-only tool types, records unexposed tools, and never invokes the five mutation tools.
The report contains statuses rather than returned source or migration data.
Exit 0 means all read-only probes passed; exit 1 means a failed check or protocol error; exit 2 means incomplete.
Known migration setup errors are reported as `UNAVAILABLE` with
`new_migration_requires_no_saved_plan`, `saved_nx_migration_plan_missing` or
`saved_nx_migration_plan_missing_taiga_step`. Other tool errors remain failures. Missing setup never counts as PASS.
Uncached icon/release data can also prevent a complete pass. App inspection is incomplete if its report is partial or
no files were inspected; a valid complete report may contain findings. Invalid coverage fields fail the audit.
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

### Dedicated review connection

On a pre-approved, isolated review connection use `--read-only --strict-review --expected-connection NAME` with the smoke runner. Discovery rejects all generic tools, including routers and shell tools, before the first tool call. Use the approved project path where supported. The first inspection checks the selected connection and subsequent inspections must retain its session. Start a fresh run after restarting either client or IDE. A successful smoke cannot enforce permissions on other servers or on host tools. Keep the consumer mounted read-only and use separate host permission controls. Never switch profiles to evade a denial.

The two sandbox smoke components use a real `TuiButton` import. Both smoke passes require the verified public export and an installed `TuiButton` receiver for both `size` (direct input) and `appearance` (host directive). Run the separate workspace audit with the same files at `--line 7 --column 34` for `size` or `--line 7 --column 43` for `appearance`. An unconfirmed button export fails the audit. A directory without a source file or a missing local Nx CLI leaves the affected probe unavailable. For a custom workspace, supply the pre-provisioned migration roots described above.

The sandbox runner enables `--nx-fixtures` on both passes. Run `npm run install:fixtures --prefix test-fixtures` before going offline. The fresh and saved workspaces share a locked installation of Nx and CDK v4. The missing workspace deliberately has no local CLI. The runner checks the generated command arguments, the saved Taiga step and both revisions without running a migration.

In the direct report, expect `fresh` and `saved` to pass. The three negative controls must report the specific expected error for a missing CLI, a missing saved plan and an existing plan blocking a new migration. Router-only runs check the two successful previews and report negative controls as `NOT_RUN` because errors identify the router. Run direct discovery separately to verify these controls.
