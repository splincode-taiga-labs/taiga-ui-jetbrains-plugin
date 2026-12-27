# Standalone Taiga CLI for development and CI

See [Angular template review](angular-templates.md) for the shared CLI, WebStorm and MCP checks and optional browser evidence.

Use the standalone CLI for local development and CI, with or without WebStorm. For IDE setup, see the [user guide](user-guide.md#use-taiga-ui-with-your-agent).

Select the Angular app with `--project`. Repeat for each affected app in a mixed-version workspace.

## Install the CLI

Install Java 21. Unzip the `taiga-<version>.zip` asset from [GitHub Releases](https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/releases) and add its `bin` directory to PATH. On Windows use `taiga.bat`. From a checkout run `./gradlew -p cli installDist` (or `gradlew.bat -p cli installDist`) and use `cli/build/install/taiga/bin`.

```bash
taiga --version
taiga --offline --project apps/payments inspect-project --json
taiga --project apps/payments search input-number --limit 5
taiga --project apps/payments api components/button --json
taiga --project apps/payments examples dialog
taiga --project apps/payments doctor
taiga --project apps/payments migration inspect
```

Reads are local. Use `--version 4` or `--version 5` to browse the full versioned catalog, or an exact release such as `5.18.0` to filter by the published introduction version. Without an override, documentation uses the app's installed packages and release. Source binding types come from installed declarations or IDE commands such as `taiga_ui_api_at`. Token search reports installed declarations. IDE tools can resolve effective project styles.

`taiga cache update` refreshes documentation. Append `icons` or `all` to refresh CDN data. `taiga cache status --json` inspects both catalogs. `taiga --offline icons search arrow --cdn` uses the saved CDN cache. Set `--cache-dir` or `TAIGA_CACHE_DIR` to select an existing cache. Point at the IDE's `taiga-ui-companion` system subdirectory to reuse its catalog files.

| Exit code | Meaning                                   |
| --------- | ----------------------------------------- |
| 0         | Success                                   |
| 1         | Match, data or migration plan unavailable |
| 2         | Invalid input                             |
| 3         | Local I/O failed                          |
| 4         | Refresh blocked or incomplete             |

## Validate before completing a change

Run `taiga --offline --project apps/payments validate --json` for the full report. Schema 1 returns `status`, `partial`, `findings` and `coverage`. Each confirmed `TaigaPackageVersionMismatch` gives a scope, package, installed and expected releases, severity and reference package. Paths use forward slashes relative to the selected directory. A hoisted dependency outside that directory has a scope and package name only.

The CLI compares the installed release family against `@taiga-ui/core` using Project Doctor's alignment rule. It reads local node_modules manifests, including hoisted packages. Select an app directory, or inspect multiple manifest roots together. Missing core, absent declared release packages, invalid metadata, unsupported majors and bounded discovery gaps produce incomplete results. Discovery uses Doctor's limits of six levels, 2,000 directories, 20,000 file entries, 200 candidates and 1 MiB per Angular workspace config. Pure Yarn PnP installations require independent verification.

The full report currently returns 4 because `TaigaSelectMissingNew`, `TaigaSelectMissingOptionValue`, `TaigaIconButtonName`, `TaigaSelectName` and `UnknownTaigaUIIcon` require Angular PSI. The internal token advisory also needs the IDE’s effective style index. Inspect `coverage.skipped` even when findings exist. Run `taiga_ui_inspect_app` in app mode inside WebStorm for these inspections. A partial MCP response still leaves coverage open.

| Validation exit | Meaning                                                                         |
| --------------- | ------------------------------------------------------------------------------- |
| 0               | All requested checks completed without findings                                 |
| 1               | Confirmed findings with complete requested coverage                             |
| 2               | Invalid argument or project directory                                           |
| 3               | Local I/O or access failure                                                     |
| 4               | Incomplete coverage, including cooperative cancellation. Findings are retained. |

For a required CI check, request only package alignment, then run the repository's Angular build with strict templates and interaction tests. Substitute the actual application and scripts. Configure the job as a required check to enforce it independently of agent instructions.

```bash
set -e
taiga --offline --project apps/payments validate packages --json
npm run build -- payments
npm run test:ci -- payments
```

Package-only success covers dependency alignment. Keep separate evidence for template compilation, directive attachment and runtime behavior. The validator never invokes project scripts.

## Install Agent Skills

WebStorm installs all bundled skills offline in `~/.agents/skills` for compatible agents. Claude Code profile entries link to the shared directory when symlinks are available. The installer updates plugin-owned skills and upgrades the unmodified WebStorm skill from the signed 0.11.0 release and preserves other unmarked entries. **Skill details** shows which entries are plugin-managed, linked, existing or missing. For other agent-specific locations, install skills globally from a checkout (Node.js and npm required):

```bash
npx --yes skills@latest add ./skills --global --all
```

Omit `--global` for a project-local installation. The default installation uses symlinks where supported; keep the skill source available if your installer links to it. You can also import the skill directories from the CLI ZIP or use **Settings → Tools → Taiga UI → Export Agent Skills** in WebStorm.

See the [Agent Skills specification](https://agentskills.io/specification) for the portable format.

For IDE integration, [enable WebStorm MCP](user-guide.md#connect-codex-or-claude-code). Use `compact: true` on `taiga_ui_search_api` to return a shorter search result. Use the IDE for PSI analysis, effective styles, and approved mutations.

### Review Angular and Taiga UI changes

In WebStorm, select **Tools → Taiga UI: Copy Review Prompt** or search for the action in **Find Action**. Paste the prompt into an AI agent opened in the same repository. The prompt includes the shared Angular UI validation gate. The agent reads the diff in its own workspace.

With `taiga-ui-review` installed, ask your agent to use it and specify a diff, commit, or PR. The workflow defaults to staged and unstaged tracked changes. See the [review skill](../skills/taiga-ui-review/SKILL.md) for the checks, local fallbacks, and report format.

To use instructions without installing skills, add this snippet to the project `AGENTS.md` or `CLAUDE.md` with its owner's approval.

```markdown
For Taiga UI changes, identify the installed version in the target app.
Use the local taiga CLI, enabled IDE tools, or installed declarations.
Read the API and an example, verify imports and bindings, and run the app's checks.
```

### Compact example lookup

When the descriptor offers `compact`, pass `true` to `taiga_ui_get_examples` for several names in one source file. Resolve a `reference` by reading the first result with that `sectionId`. It carries the example, documented selectors, verified exports and remaining uncertainty. A documented selector cannot prove a binding or an attached directive. Use the actual receiver for that check. Omit the flag for standalone results with documentation links.
