package org.taigaui.designtokens.mcp

import org.taigaui.designtokens.skills.bundledTaigaSkillNames
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

internal fun taigaSkillDetails(
    paths: Map<String, Path>,
    names: List<String> = bundledTaigaSkillNames,
): String =
    buildString {
        listOf("codex" to "Shared / Codex", "claude-code" to "Claude Code").forEachIndexed { index, (key, label) ->
            if (index > 0) appendLine()
            append(label)
            names.forEach { name ->
                appendLine()
                val path = paths.getValue(key).resolve(name)
                val status = if (Files.isRegularFile(path.resolve("SKILL.md"))) "installed" else "missing"
                appendSkillLocation("  $name ($status)", path)
            }
        }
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
