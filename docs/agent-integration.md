# Taiga UI for coding agents

For WebStorm users, [connect Codex or Claude Code to WebStorm MCP](user-guide.md#connect-codex-or-claude-code). The plugin installs the `taiga-ui-webstorm-mcp` skill globally in the background when `npx` and network access are available.

## Install the CLI

The CLI is for standalone terminal and CI use. Select the Angular app with `--project`. Repeat for apps on different versions of Taiga UI.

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

For additional skills, copy the desired directories (`taiga-ui`, `taiga-ui-migration`, `taiga-ui-doctor`, or `taiga-ui-review`) from the CLI ZIP or [repository](../skills). In WebStorm, **Settings → Tools → Taiga UI → Export Agent Skills** provides the bundled files for offline transfer.

- Codex reads project skills in `.agents/skills/`. [Codex skills](https://developers.openai.com/codex/skills/)
- Claude Code reads project skills in `.claude/skills/`. [Claude Code skills](https://code.claude.com/docs/en/skills)
- JetBrains Air uses its selected agent's shell, skill directories and enabled MCP connections. [Air in IDEs](https://www.jetbrains.com/help/air/air-in-ides-overview.html)
- Other compatible clients can use the same directories. [Agent Skills specification](https://agentskills.io/specification)

For IDE integration, [enable WebStorm MCP](user-guide.md#connect-codex-or-claude-code). Set `compact: true` on `taiga_ui_search_api` when section IDs and packages suffice. Use the IDE for PSI analysis, effective styles, and approved mutations.

### Review Angular and Taiga UI changes

In WebStorm, select **Tools → Taiga UI: Copy Review Prompt** or search for the action in **Find Action**. Paste the prompt into an AI agent opened in the same repository. The clipboard contains the review instructions. The agent reads the diff in its own workspace.

With `taiga-ui-review` installed, ask your agent to use it and specify a diff, commit, or PR. The workflow defaults to staged and unstaged tracked changes. It checks each affected app's installed API and reports findings with file locations and any verification gaps. It uses local declarations when the CLI or MCP is unavailable.

To use instructions without installing skills, add this snippet to the project `AGENTS.md` or `CLAUDE.md` with its owner's approval.

```markdown
For Taiga UI changes, identify the installed version in the target app.
Use the local taiga CLI, enabled IDE tools, or installed declarations.
Read the API and an example, verify imports and bindings, and run the app's checks.
```
