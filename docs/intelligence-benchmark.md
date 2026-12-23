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

### Headless WebStorm measurements

The Build job records two scenarios in its summary and uploads the raw microsecond samples as `validation-timings`. Each scenario records the first request in an initialized test project and 12 repeats in the same process. The IDE, JVM and OS caches may already be warm. The nearest-rank p95 is the slowest of these 12 repeats. Treat it as a signal to rerun on a stable host. CI checks the workload and report, with no wall-clock threshold.

- **Editor** measures WebStorm highlighting for eight Select controls with missing option values using Angular 17.3.0 declaration fixtures and Taiga UI 4.93.0 metadata. A same-length text change and document commit precede each sample. The timer includes the other active inspections. All eight Select warnings must remain visible.
- **Doctor** measures the in-process MCP app call with offline access, a synthetic 5.18.0 package, 12 HTML templates and 12 TypeScript files. The app scan must return exactly the 12 expected duplicate event modifiers and complete coverage. This includes tool dispatch and excludes network transport.

To compare two revisions with the same fixture, run the following command on each using the same machine and JDK. Copy the first report directory outside the checkout before switching revisions.

```bash
./gradlew test -PvalidationBenchmark --tests '*testBenchmarkSelectHighlighting' --tests '*testBenchmarkDoctorApp'
python3 scripts/validation_benchmark.py build/reports/validation
```

Pass `--baseline /path/to/first-report` to the Python command on the second run. Percentages are relative to the first report. Positive values mean slower execution. The script checks fixture, environment and work counts. Bump the fixture number when changing the measured workload. Keep CI and local comparisons separate. Live WebStorm acceptance and connected MCP timings remain separate release checks.

### Pull request comparison and Angular load test

The **WebStorm performance** workflow runs a focused Gradle test selection twice on the same Linux runner, first on main and then on the PR merge commit. For PRs targeting main, the baseline is the exact base commit of the event. Other PRs use main at checkout. The summary records both revisions. Download `validation-comparison` for both sets of samples. Compare this pair separately from the full Build job. The runner's filesystem cache can favor the second process. The Performance gate below checks repeat measurements.

The workflow generates 1,000 standalone Angular components with Taiga UI buttons and external templates, then compiles them with strict Angular template checking. Both WebStorm projects use the same generated input and installed packages. The load test measures five consecutive offline Doctor calls per sample. Each feature has 200 components and 400 source files. Every sample must cover all 2,000 files and report the 40 seeded duplicate event modifiers in the expected templates. A separate untimed root scan must stop at 500 files and report partial coverage. Installation, generation, compilation and project setup are outside the measured interval.

To reproduce on Linux with two clean checkouts, run from the candidate root. The script stages a temporary test class in each checkout and removes it on exit. Use a baseline that includes the validation benchmark helper from #229.

```bash
npm ci --prefix test-fixtures/angular-ui-validation
bash scripts/compare-validation.sh ../main
```

The report and both revisions are under `build/comparison`. To regenerate the table from the downloaded artifact, run `python3 scripts/validation_benchmark.py candidate --baseline main --load-test` with the paths to its two directories.

### Angular template worker

Generate the same 1,000 components with `node test-fixtures/angular-ui-validation/generate-load.mjs` after installing the [adapter fixtures](angular-templates.md#reproduce). Run `node tools/angular/benchmark.mjs` in each checkout on the same host with the same Node version and lockfiles. Each mode starts a fresh Node process. The first call measures the scan after module imports, not a cold OS file cache. Forty further scans per mode reuse that process, rebuilding the declaration cache each time. The CLI and IDE normally start a new process per request. These samples isolate the parser and do not measure startup, IDE highlighting or end-to-end command latency.

The report compares isolated scans with scans competing against a separate process continuously scanning the identical fixture. The companion must complete a scan before sampling starts and continue completing scans during sampling; it is terminated and reaped afterwards. Repeat the run with `TAIGA_BENCH_CONCURRENT_FIRST=true` to reverse the mode order and reduce filesystem cache and runner drift bias. Every sample checks exactly 1,000 analyzed templates, clean composition output and no skipped work. The seeded duplicate event modifiers belong to the separate Doctor workload.

The report shows nearest-rank p50 and p95 for elapsed time and process CPU across the measured process threads. It excludes CPU and RSS of the companion. Heap and RSS snapshots are post-scan readings; peak RSS uses the measured process lifetime high-water mark before the cancellation checks. Neither metric proves collection. Compare repeated runs before attributing a change to the patch. The WebStorm gate and retention checks remain separate.

### CPU and memory in pull requests

A successful comparison updates one GitHub Actions comment on the PR with both tables, the tested head, a run link and downloadable samples. Fork and Dependabot runs keep the report in the Actions summary and artifact because their tokens can be read-only. Check the linked revision if a newer run is pending or failed.

The comparison uses the candidate's measurement helper for both test JVMs. The script temporarily replaces the clean baseline helper when needed and restores it on exit. Each sample records elapsed time, process CPU time across all threads, used JVM heap and Linux resident memory (RSS). CPU time includes background IDE, JIT and GC work. The repeat CPU figure averages 12 durations. Average active cores divide total repeat CPU time by total repeat wall time. CPU timers can round short calls down to zero. A zero baseline has no percentage delta.

Heap and RSS are the largest readings immediately after the 13 calls. These snapshots can miss transient peaks and include the whole test process. RSS is unavailable outside Linux. Neither metric isolates plugin allocations or proves a leak. Reports include processor count and reject incompatible environments.

### Performance gate

Select **Performance gate** as a required status check in the rules for the main branch to enforce this policy. The job fails on an incomplete comparison, a confirmed slowdown or a failed retention check. The PR comment and artifact are produced independently of the verdict.

A slowdown must meet both the relative and absolute increases below. The first hit triggers another comparison on the same runner, this time candidate first. Only the same metric on the same scenario crossing both thresholds again fails the check. The artifact includes the confirmation samples. First-request time, p95 and memory snapshots remain informational.

| Scenario      | Repeat p50 elapsed time | Repeat mean process CPU time |
| ------------- | ----------------------- | ---------------------------- |
| Editor        | 30% and 50 ms           | 40% and 200 ms               |
| Doctor        | 30% and 10 ms           | 40% and 20 ms                |
| Angular 1,000 | 30% and 1,000 ms        | 40% and 2,000 ms             |

Run `./gradlew test --tests '*testLeak*' --rerun` for the targeted retention checks. These tests keep the owning cache or controller alive while checking weak references after invalidation, replacement, clearing and documentation card closure. A deliberately pinned catalog verifies detection before clearing. A separate disposable reference distinguishes a missing collection cycle from a retained object. These checks cover specific lifecycles. They cannot rule out leaks elsewhere. Explicit collection is confined to tests outside measured samples.

### Release candidate acceptance

Use one revision for Build, Plugin Verifier, CLI packages and the installed plugin. Record the revision, IDE build, OS, JDK, fixture versions and links in [#214](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/issues/214). Report skips and failures separately. A headless WebStorm test cannot establish interactive behavior in an installed IDE.

- Build runs a focused WebStorm test JVM with `-PwithoutMcp`. The Select test checks that MCP Server is unloaded before inspecting a template and changing the dependency. The same run covers upgrade cancellation, offline icon rendering and generation with Undo in a mixed workspace. Run the normal suite afterwards with MCP available.
- The retention suite closes a dedicated WebStorm test project and checks that the token index, icon completion service and hover controller become collectible. It does not measure total process memory or prove that every object in the project was released.
- Run the packaged CLI smoke test above. For CI restricted to dependency alignment use `taiga --offline --json --project . validate packages`. Treat any nonzero exit as requiring attention. Full `validate` reports incomplete coverage when Angular PSI or effective styles are unavailable.

For the installed IDE, disable MCP Server, restart WebStorm and select **Offline only**. Open a mixed Angular workspace. Check the [supported inspections and limitations](user-guide.md#select-and-accessible-names-in-angular-templates) in each app. Run Doctor, cancel a scan and repeat it. Verify that review leaves source files unchanged. Preview Select generation in an empty component, cancel and confirm no edit. Apply it, undo once and compare the file with the original. Close and reopen the project and check the IDE log for disposal errors. Record the observed results separately from [connected-client checks](mcp-acceptance.md).

### Matched agent trials

Generate the run order with `python3 scripts/agent_trials.py 20 42`. Use independent fresh public fixtures and sessions. Keep answers outside agent access. Compare plain, skills only, skills with 0.14 MCP and skills with candidate MCP. Pin model, settings, task, permission policy and initial fixture per block in a shared opaque `context` ID. Independently grade first complete code (`firstPass` boolean) and final code (`status` of pass, fail, blocked or unverified) against compiler and interaction controls.

Append integer counts for `calls`, `taigaCalls`, `repeatedCalls`, uncached `input`, `output`, `cacheRead`, `cacheWrite` and elapsed `ms`. Use disjoint token counts. Missing usage prevents a cost comparison. Feed completed JSON lines into `python3 scripts/agent_trials.py --expected-repeats 20 < trials.jsonl`. Use the same repetition count as the schedule so that an entirely missing final round is rejected. Report per-task results and all attempts alongside paired medians. Do not infer a speedup from synthetic tests.

For the worker use `TAIGA_BENCH_REPEATS=40 node tools/angular/benchmark.mjs` after generating the load fixture. Repetitions are configurable from 12 to 200; short runs are only smoke tests. Cancellation is injected at three actual traversal checkpoints, and the original exception must propagate without further checkpoints or a completed result. The subsequent complete scan checks recovery. The reported duration is from scan start to cancellation, not latency from an external cancellation request. The assertion covers synchronous cooperative checkpoints only; IDE child disposal is verified separately by the platform test.

Each task reports first- and final-pass Wilson 95% intervals, outcome counts, p95 latency across all attempts, and candidate-to-baseline ratios of matched medians. Cost-ratio intervals use 2,000 paired bootstrap resamples: only repetitions in which both variants passed are eligible, and each resample keeps the baseline and candidate together. A null ratio means no successful pair or a zero denominator. The ratio interval is also null with fewer than 10 successful pairs or an undefined bootstrap draw. These intervals describe the sampled tasks under the pinned setup, not model-wide reliability. Keep the same context ID across repetitions of a task.

## Per-tool inventory

[mcp-audit.json](mcp-audit.json) records the source inventory without an IDE. The existing benchmark with an endpoint fills descriptor and input schema UTF-8 bytes and observed successful response sizes, counts and latency. It never calls mutations to populate missing cells. Budgets are provisional limits on serialized responses, not truncation instructions. Null means unmeasured. Estimated tokens require the optional tokenizer. Actual billing requires the independent trial client. Tool groups indicate potential overlap, not interchangeable evidence.

The generation workflow requests context, search, full API and examples even for a known section. Compare known_api separately. Count skill bytes once and descriptor bytes per discovery. Do not equate aggregate benchmark calls with repeated requests from an agent. Use agent_call_profile.py for ordered traces and agent_trials.py with five or more repetitions for matched comparisons.

The WebStorm test helper checks structured payload bytes against the same ceilings for successful synthetic calls. Build logs contain only tool names, count, maximum structured bytes and mean elapsed time. The connected benchmark includes the whole wire envelope, which can include both text and structured representations. These measurements are distinct. Missing fixture calls never count as a measured pass.
