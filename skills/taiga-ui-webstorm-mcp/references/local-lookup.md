# Local lookup

Run the adjacent launcher yourself when a permitted MCP call cannot supply a read-only result. Resolve the launcher relative to this skill's directory and keep the working directory in the Angular repository.

- Use `sh /path/to/this-skill/scripts/taiga` on macOS and Linux, or invoke `scripts/taiga.cmd` from the installed skill on Windows.
- Append `--project apps/payments inspect-project --json` to identify the installed Taiga UI version. Replace `apps/payments` with the target app, or use `.` for a single-app workspace.
- Append `--project apps/payments search input-number` to find APIs. Read a match with `--project apps/payments api SECTION_ID` and look up examples with `--project apps/payments examples SECTION_ID`.

The launcher uses the IDE's Java runtime and the packaged offline catalogs. If these files are unavailable, inspect installed declarations and existing usages. Use the connected IDE for PSI, effective styles, and approved writes. Follow the environment's tool restrictions.
