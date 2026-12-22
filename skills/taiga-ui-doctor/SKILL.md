---
name: taiga-ui-doctor
description: Diagnose Taiga UI versions, package mismatches, missing docs, local catalogs, CDN icons, and offline availability in Angular or Nx projects.
---

# Diagnose a Taiga UI project

1. Run `taiga --project APP doctor --json`, open the IDE Doctor tab, or call `taiga_ui_inspect_project`. Select each affected app separately in a mixed workspace.
2. Review installed versions, expected versions, and the reported documentation, token and icon sources. Use `taiga cache status --json` to inspect local caches.
3. Check local options first. Request catalog refresh only in the approved network mode. Use IDE inspections for source-level findings.
4. Report the affected app, evidence and any checks that still require an IDE or a populated cache.

Use local manifests and configuration when tools are unavailable. Keep source code and credentials local.

After resolving the app and installed major, follow [local learning](../taiga-ui/references/learning.md) once per app when permitted. Use recall before deciding. In writable tasks, record confirmed corrections only when authorized. Never train during read-only work.
