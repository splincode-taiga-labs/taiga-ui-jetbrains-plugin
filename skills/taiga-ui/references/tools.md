# Find and verify Taiga UI APIs

| Purpose                 | CLI                                            | JetBrains MCP                     |
| ----------------------- | ---------------------------------------------- | --------------------------------- |
| Detect app version      | `taiga --project APP inspect-project --json`   | `taiga_ui_inspect_project`        |
| Get generation guidance | `taiga --project APP context --json`           | `taiga_ui_get_generation_context` |
| Find a component        | `taiga --project APP search input-number`      | `taiga_ui_search_api`             |
| Read API and examples   | `taiga --project APP api SECTION_ID`           | `taiga_ui_read_api`               |
| Read an example         | `taiga --project APP examples SECTION_ID`      | `taiga_ui_get_examples`           |
| Find tokens             | `taiga --project APP tokens search background` | `taiga_ui_search_tokens`          |
| Find icons              | `taiga --project APP icons search arrow`       | `taiga_ui_search_icons`           |

For MCP, use a project-relative `source` inside the target app. Select the returned section ID for ambiguous results. Consult `taiga_ui_api_at` or installed declarations to confirm source bindings. Use the IDE Token Explorer or `taiga_ui_resolve_token` for effective project overrides. If tools or data are unavailable, check installed declarations, local documentation and existing usages. Report any API or version that you cannot verify.

## Shared evidence rules

Keep credentials, project contents and feedback local. Only use authorized commands. Reuse evidence for the same connection, target, source, environment and installed dependency revisions. Invalidate changed inputs. Check actual package versions and re-exports, including aliases. Mark partial or unknown evidence explicitly. Never invent a selector, import or binding.

For known components, batch up to ten names in one `taiga_ui_get_examples` call. Request compact output when advertised. Follow references within that response only, keeping export uncertainty. Use a focused lookup for unresolved names. Skip broad context unless needed. With compact context the generic guides are omitted. Request the full response only for those guides. Without MCP use trusted local declarations and the offline CLI.
