# ADR 001 — Developer intelligence across IDE, MCP and CLI

Status: accepted.

The plugin already provides version-aware documentation, package discovery and search scoring used by WebStorm and MCP. It also supplies bundled v4/v5 snapshots and a persistent CDN icon cache. PSI, project write approvals and effective stylesheet resolution depend on the IDE.

## Decision

Compile shared Kotlin sources and documentation resources into both the plugin and standalone CLI. Preserve the Kotlin packages, existing IDE caches and test coverage boundaries. The IDE supplies project services and PSI. MCP keeps its descriptors and permission checks. Compact search is opt-in. Descriptor notifications depend on the supported IDE and client API.

Use Gradle's Application distribution with Java 21 and bundled launchers for POSIX and Windows. The standalone build is independent of the WebStorm distribution. Reads use installed packages, disk caches and bundled snapshots. Users explicitly refresh CLI catalogs with `cache update`. A validated update replaces the previous file atomically. A filesystem without atomic replacement keeps the last snapshot.

Portable Agent Skills are distributed as directories and exported as a ZIP from the IDE. Users install them in their selected clients. Installed packages remain authoritative for bindings and project changes. Teams can use the CLI and the local skill documents in environments where IDE MCP is unavailable.
