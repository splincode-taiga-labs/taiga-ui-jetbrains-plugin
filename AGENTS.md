# Agent guidance

## Before changing code

- Read [Architecture](docs/ARCHITECTURE.md) before changing subsystem boundaries, data sources, caches, invalidation, threading, or package dependencies.
- Read [Roadmap](docs/roadmap.md) for planned features and production hardening.
- Preserve resolution semantics and public/proprietary icon behavior unless the task explicitly changes them.
- Treat the 24 registered `taiga_ui_*` MCP tool names as a stable public contract. Do not rename, remove, or add names without explicit approval; keep the exact-name regression test intact.
- Keep scanning, graph construction, PSI extraction, network access, and rendering off the EDT and outside cache locks.

## Before opening a PR

- Keep [README](README.md) focused on product features; update architecture in the same PR if a boundary or invariant changes.
- Run the relevant tests and `./gradlew check buildPlugin` for production changes.
- Use `npm run format:check` for Markdown and other Prettier-supported files.

See [Local debugging](docs/local-debugging.md) for sandbox and real-project tests.
