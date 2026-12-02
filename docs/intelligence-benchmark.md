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
