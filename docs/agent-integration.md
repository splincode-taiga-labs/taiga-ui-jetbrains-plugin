# Standalone Taiga CLI for development and CI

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
