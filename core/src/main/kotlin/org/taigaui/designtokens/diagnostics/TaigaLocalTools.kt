package org.taigaui.designtokens.diagnostics

import java.io.File
import java.nio.file.Files
import java.nio.file.Path

internal fun availableTaigaCli(path: String?): Boolean {
    val windows = File.separatorChar == '\\'
    val executables = if (windows) listOf("taiga.exe", "taiga.bat", "taiga.cmd") else listOf("taiga")
    return path
        .orEmpty()
        .split(File.pathSeparatorChar)
        .asSequence()
        .filter(String::isNotBlank)
        .mapNotNull { runCatching { Path.of(it) }.getOrNull() }
        .filter(Path::isAbsolute)
        .any { directory ->
            executables.any { name ->
                val file = directory.resolve(name)
                Files.isRegularFile(file) && (windows || Files.isExecutable(file))
            }
        }
}

internal fun installedTaigaSkills(root: Path): List<String> {
    val directories = listOf(root.resolve(".agents/skills"), root.resolve(".claude/skills"))
    return listOf("taiga-ui", "taiga-ui-migration", "taiga-ui-doctor", "taiga-ui-review").filter { name ->
        directories.any { Files.isRegularFile(it.resolve(name).resolve("SKILL.md")) }
    }
}
