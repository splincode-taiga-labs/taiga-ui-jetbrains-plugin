package org.taigaui.designtokens.mcp

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

internal fun taigaSkillDetails(paths: Map<String, Path>): String =
    buildString {
        appendSkillLocation("Shared / Codex", paths.getValue("codex"))
        appendLine()
        appendSkillLocation("Claude Code", paths.getValue("claude-code"))
    }

private fun StringBuilder.appendSkillLocation(
    label: String,
    path: Path,
) {
    append("$label: $path")
    if (Files.isSymbolicLink(path)) {
        val target =
            try {
                path.parent.resolve(Files.readSymbolicLink(path)).normalize()
            } catch (_: IOException) {
                null
            }
        appendLine()
        append("  Symlink target: ${target ?: "Unavailable"}")
    }
}
