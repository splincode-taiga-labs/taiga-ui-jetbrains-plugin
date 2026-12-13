# Developer intelligence benchmark

```bash
npm run install:fixtures --prefix test-fixtures
./gradlew -p cli installDist
python3 scripts/benchmark-intelligence.py --project test-fixtures/taiga-ui-v5
```

For MCP, open the repository in a WebStorm sandbox with the plugin enabled and set the Taiga UI network policy to **Offline only**. Pass the local server URL with `--endpoint` and the matching target path relative to the IDE project with `--source`. Use `--transport http` for streamable HTTP.

The script measures API search, API reads, examples, tokens, icons, package inspection and guidance. The generation scenario makes four calls. The skill variant also reads the skill and its tool reference. It makes no model calls. First and repeat CLI requests start separate JVM processes, with filesystem caches warming during the run. MCP reports connection initialization separately and reuses a session. The report includes first-request timing, repeat p50/p95, request counts, JSON and skill sizes, and peak CLI child RSS on Linux or macOS. Optional token counts use the selected tiktoken encoding.

In MCP mode the script compares shared API, examples, search and generation fields with the CLI and records the change in plugin-owned request counters. Design-token values and source verification remain IDE-specific.

Run the shared core directly with `./gradlew -p cli benchmarkCore`. This measures filesystem-backed calls without JSON serialization in an existing JVM.

## Validation and release checks

Use the same checkout, machine and app for both plugin builds. Record the IDE, plugin, JDK, Angular and installed Taiga UI versions. The following command measures only validation. Omit the endpoint and source for CLI-only runs.

```bash
python3 scripts/benchmark-intelligence.py --validation --iterations 12 \
  --project test-fixtures/taiga-ui-v5 --source test-fixtures/taiga-ui-v5 \
  --endpoint http://localhost:64342/mcp --transport http
```

Replace the example endpoint with the local WebStorm MCP URL. Use **Offline only**. The first call can already benefit from OS caches. Each CLI sample starts a JVM. IDE calls reuse the session after the offline policy check. The app scan requests up to 50 findings. Compare timings only for equivalent file counts, scope, findings and coverage. The script rejects changes to these counts within a run. It records counts without copying finding messages or source paths. An incomplete report remains incomplete even if it has no findings.

For a packaged smoke test, run `python3 scripts/test_skill_launcher.py` after `./gradlew -p cli installDist`. It checks a mixed workspace with synthetic 4.112.0 and 5.36.0 manifests. The modern kit changes to 5.35.0 and back. The expected exits are 0 (aligned), 1 (mismatch), 4 (full report retains the mismatch with skipped IDE checks) and 0 (aligned again). Each call compares the list and bytes of all workspace files before and after validation.

### Development snapshot on 2026-12-13

Linux x86_64, OpenJDK 21.0.13.1. The repository fixtures used nested npm installs. Each row has one first request and 12 repeats. Values are milliseconds. The two Linux CLI artifacts contained identical application JAR entries, so these rows show run-to-run variation only. Both reported one analyzed scope, zero findings, six skipped checks and exit 4. The launcher's mixed-app check above also passed locally with the second artifact.

| CLI artifact                                                                                                                      | Taiga UI | First | Repeat p50 | Repeat p95 |
| --------------------------------------------------------------------------------------------------------------------------------- | -------- | ----: | ---------: | ---------: |
| [#224 Linux CLI](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/actions/runs/49089392792)                      | 4.93.0   |   729 |        701 |        785 |
| Same build                                                                                                                        | 5.18.0   |   680 |        720 |        793 |
| [#225 Linux CLI job](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/actions/runs/49108585692/job/151062863789) | 4.93.0   |   738 |        703 |        774 |
| Same build                                                                                                                        | 5.18.0   |   743 |        733 |        759 |

The linked #225 CLI job passed independently of a Kotlin style failure in the plugin job in that run. These figures measure package validation and JVM startup. They cannot establish editor or app-analysis performance.

### Outstanding release evidence

- Run the app comparison above on representative v4 and v5 applications with the same shared library. Check that the plugin network request counters remain unchanged. Record truncated scans separately.
- With MCP disabled, measure WebStorm highlighting after the first open and repeated edits. Check an unrelated edit, dependency replacement, cancellation, project close, generation preview and Undo. Keep the fixture size and edit sequence identical between the baseline and candidate.
- Record the actual release candidate's Build and Plugin Verifier links in [#214](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/issues/214). Track connected-client interoperability separately in [#165](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/issues/165).
