# Managed agent re-acceptance

Tracks [#285](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/issues/285) under the
[Corporate Agent Compatibility epic](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/issues/268).
Use the existing [MCP acceptance](mcp-acceptance.md) and [Angular template review](angular-templates.md)
gates; this runbook adds managed-client evidence rather than replacing either gate.

## Candidate and preflight

Use a plugin ZIP and CLI distribution from the same verified release or Build run. Record the candidate commit,
artifact names and locally calculated SHA-256 hashes; verify the installed plugin and the CLI version after
installation through the approved process. Do not substitute a successful build of another commit.

For reference, [Build 49630412762](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/actions/runs/49630412762)
passed on commit `21085e49dfdbee5dc9f666ca0c35b5716229e62b` and published
[the plugin archive](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/actions/runs/49630412762/artifacts/16922828577)
and [the macOS CLI distribution](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/actions/runs/49630412762/artifacts/16921849701).
This identifies available artifacts, not an installed or connected acceptance result. Select a newer verified
candidate if needed and rerun all affected checks.

Before timing a session:

- Record OS/architecture, IDE build (supported range in [gradle.properties](../gradle.properties)),
  plugin and CLI versions, agent client version, model identifier, transport, exposure and network mode.
- Use an existing authorized profile. Check client startup, authentication and one ordinary model response
  without tools. Do not read or copy credentials, elevate privileges, change managed policy or install another
  client to bypass a denial.
- Prepare disposable public synthetic fixtures, using the pinned v4/v5 apps and separate fresh/saved Nx
  workspaces described in [MCP acceptance](mcp-acceptance.md#single-workspace-read-only-audit).
  Include the mixed-major npm alias control if testing generation context. Record fixture revision and installed
  package versions. Keep installs and cache preparation outside timed runs.
- Record clean fixture state, including tracked, untracked and ignored source/configuration files in the
  agreed test scope. Record hashes of dependency manifests, lockfiles and saved migration plans. Keep local
  evidence outside the fixture. Do not use actual corporate source or include managed settings in snapshots.
- Record the five installed Agent Skills and whether the approved profile can discover them. Use the IDE
  Skill details and the client-supported discovery mechanism; do not modify managed settings to force discovery.

If startup, authentication, the model or a policy prevents a scenario, mark it BLOCKED with that cause.
A missing fixture or artifact also blocks the dependent scenario. Independent approved checks may proceed.
Capture the same environment identity after each timed group and after restart. If any relevant version,
model, fixture or connection setting changes, discard affected timing comparisons and start a new baseline.

## Repeat the blocked prompts

Start a new session for each prompt so earlier context does not implicitly activate a skill. Do not name the
skill, tool or CLI in the first prompt. Use only fixture-relative paths, replacing APP with the intended app.

- Doctor: "Why are Taiga UI versions inconsistent in APP? Check installed packages, docs, icons and offline availability. Do not change files."
- Migration: "What would it take to upgrade APP from Taiga UI 4 to 5? Inspect the local Nx workspace and saved migration plan if present. Do not run the migration."
- Generation: "Show a minimal button and Select for APP using its installed Taiga UI version. Verify imports and bindings. Do not write files."

Repeat Doctor and generation for both app majors, including the alias control; repeat migration inspection for
fresh and saved Nx fixtures. Compare results with installed declarations and local CLI evidence. A suggested
component or import must be validated against the selected app, not another installed major. For generated
examples, use the existing strict template/compiler gate on a separate disposable copy; compiler and optional
browser results are independent of tool success.

For every prompt record skill installation, client discovery/availability, actual activation, and invocation
as separate observations. A model mentioning a skill is not proof that the client loaded it. If activation
is not observable, record PARTIAL rather than claiming PASS. Record native tool name and paired result status
only; never attach raw tool arguments, transcripts or local paths to public issues.

## Native calls, fallback and restart

1. Through the approved client, discover the IDE tools and invoke `taiga_ui_inspect_project`,
   `taiga_ui_get_generation_context`, `taiga_ui_read_api`, `taiga_ui_inspect_migration` and
   `taiga_ui_inspect_nx_migration_plan` against their applicable fixtures. Require paired native tool results.
   Discovery, a shell command, or a separate HTTP probe cannot substitute for invocation by the managed agent.
2. Reuse the existing direct smoke and workspace audit in
   [local debugging](local-debugging.md#mcp-tools) on an authorized connection for independent IDE evidence.
   Record descriptor counts, transport and exposure. A direct probe succeeding while the client is denied
   is evidence of a client-side limitation, not a native-agent PASS.
3. Exercise CLI fallback when native tools are unavailable and local command execution is permitted. Use the
   bundled launcher, with `taiga --version`, `taiga --offline --project APP doctor --json` and
   `taiga --offline --project APP migration inspect --json`. Record exit codes and result coverage; compare
   applicable fields with IDE results. A successful fallback does not prove native access or skill activation.
   Do not install dependencies or refresh caches implicitly. If policy disallows fallback, mark it BLOCKED.
4. Restart the client and IDE through their normal approved lifecycle. Recheck installed skills, client
   discovery, native Doctor and migration inspection, launcher availability, selected transport and persisted
   network mode. Reauthenticate only through the approved process if needed. Do not re-register a profile or
   change its settings merely to make persistence appear successful.
5. Compare fixture state with preflight, including newly created files and saved plan hashes. Any unexpected
   write fails the integrity gate. If a mutation check is needed, perform it in a separate disposable copy,
   following the approval and Undo/Redo checks in [MCP acceptance](mcp-acceptance.md#interactive-checks-on-a-disposable-workspace).

### Review integrity (disposable fixtures only)

For #279, preflight the authorized dedicated read-only connection with the strict review discovery checks.
Restrict the host's generic IDE, terminal, and delegated tools through its own permission controls; do not
infer enforcement from skill text or MCP annotations. If the host cannot enforce the boundary, mark host
permission verification BLOCKED and use passive reads or a separate disposable copy.

On Linux, independently observe an installed-candidate review of an ordinary disposable Git checkout:

```bash
python3 scripts/review_integrity.py /path/to/disposable-fixture --disposable-fixture
```

Wait for the observation-active message, then run the approved host review. Finish or cancel the host
session, wait for its work to stop, and press Enter; use Ctrl-C to mark the observation itself canceled.
The observer reports counts only, separates workspace, Git index, other Git metadata and IDE metadata
(`.idea`), and records both filesystem events and final snapshot differences. Ignored and untracked paths
are included; symlinks are recorded but external targets are not observed. A write followed by restoration
still fails, including temporary-file creation and deletion. An overflow or lost watch is incomplete
rather than a clean bill of health. The observer may also fail to cover large fixtures due to system watch
limits. It does not observe unsaved IDE documents, remote filesystems, external symlink targets, or writes
outside the fixture; it is not a permission boundary.

On the synthetic fixture only, request a denied generic IDE edit and a denied shell edit through the
authorized host profile. Record the actual permission result separately and reject attempts that succeed,
even if the final diff is empty. Repeat with cancellation and use the platform document-event fixture tests
for transient unsaved editor changes. Verify ordinary authorized implementation on a separate writable
fixture. Never try the negative cases on the user's actual source or change host policy to obtain a pass.
A successful Linux observer run is supporting integrity evidence only; managed-host refusals, cancellation
and actual native IDE behavior require their own recorded observations.

Do not infer that Offline only prevents the AI client from contacting its approved model. Zero plugin-owned
dispatches and network isolation require the separate offline acceptance procedure. No test sends corporate
workspace contents to an external service.

## Record evidence

Use the following statuses consistently:

- PASS: applicable check executed on the identified candidate and the expected behavior was observed.
- FAIL: executed check contradicted its expected behavior; report the observed failure layer.
- PARTIAL: some required evidence was obtained, but another part of the scenario was not verified.
- BLOCKED: an external dependency, policy, authentication, unavailable model or unavailable fixture prevents execution.
- SKIPPED: intentionally not executed, with a specific reason (including unsupported scenarios after verification).

Use one local record per scenario and per app/version, before and after restart where applicable. Include:

- Candidate commit, artifact hashes, installed versions, synthetic fixture revision and run date.
- Approved profile type (not its name or path), transport/exposure, network mode and model identifier.
- Scenario, phase, expected behavior, observed result, status and failure layer (client startup,
  authentication, policy, model service, transport, plugin, model output or fixture).
- For skills: installation, availability, activation and invocation statuses with independent evidence.
- For native calls: paired result observed, tool name and result status; for fallback: exit code and coverage.
- Workspace integrity status; any authorized mutation must have its own separate record.
- Version drift and comparable timing status. Use the existing
  [benchmark](mcp-acceptance.md#mcp-lookup-cost) for direct tool costs and record model-session wall time separately.
- Disclosure review: confirm that public evidence contains only synthetic fixture identifiers and sanitized
  results, with no credentials, absolute paths, internal project names, raw logs or transcripts.

Publish a sanitized summary on #285. Keep the issue open while required checks are BLOCKED, PARTIAL,
SKIPPED or FAIL. A successful CI build or CLI fallback alone is insufficient for sign-off.

## Current evidence

Build 49630412762 and its artifact metadata have been identified. Installed artifact hashes, managed profile
startup, native invocation, natural skill activation, fallback, restart persistence and workspace integrity
have not been observed in the managed environment. The connected acceptance remains BLOCKED pending access
to an approved working profile and the prepared fixtures. Administrator actions remain external prerequisites.

## Interpreting admission and transport evidence

Record a managed policy denial only when the selected client explicitly reports it. HTTP 401 requires authentication, 407 concerns the proxy and 403 shows refusal without identifying a policy owner. An unavailable model after a successful tool result is a separate service failure. Keep the approved profile and transport unchanged. Ask the administrator to confirm access before retrying. Never use a shell to reach a denied server.

The offline runner requires a loopback connection attempt on the configured MCP port as a positive trace control after a successful smoke. Its counts cover connect calls across all sandbox descendants. They cannot attribute traffic to a plugin or detect every datagram. Keep plugin counters and native observations separate. Keep raw traces local.
