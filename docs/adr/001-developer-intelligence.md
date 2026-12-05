# ADR 001 — Developer intelligence across IDE, MCP and CLI

**Status:** accepted

## Context

The plugin provides version-aware documentation, package discovery and search scoring used by WebStorm and MCP. It also supplies bundled v4/v5 snapshots and a persistent CDN icon cache. PSI, project write approvals and effective stylesheet resolution depend on the IDE.

## Decision

Compile the same Kotlin sources and documentation resources into the plugin and standalone CLI. Keep existing packages, IDE caches, and test coverage boundaries.

The IDE supplies project services and PSI; MCP keeps its descriptors and permission checks. Compact search is opt-in. Descriptor notifications depend on the IDE and client API.

Use Gradle's Application distribution with Java 21 and bundled launchers for POSIX and Windows. The standalone build is independent of the WebStorm distribution. Reads use installed packages, disk caches and bundled snapshots. Users explicitly refresh CLI catalogs with `cache update`. A validated update replaces the previous file atomically. A filesystem without atomic replacement keeps the last snapshot.

Distribute portable Agent Skills as directories and an IDE-exported ZIP.

## Consequences

Installed packages remain authoritative for bindings and project changes. The CLI and local skills work when IDE MCP is unavailable; PSI and approved workspace mutations still require the IDE. See [Architecture](../ARCHITECTURE.md#shared-developer-intelligence) and [CLI setup](../agent-integration.md).
