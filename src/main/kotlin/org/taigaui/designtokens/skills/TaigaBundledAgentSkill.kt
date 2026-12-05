package org.taigaui.designtokens.skills

import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.zip.ZipInputStream

internal fun unpackTaigaAgentSkill(
    archive: InputStream,
    staging: Path,
    java: Path,
): Path {
    val skill = staging.resolve(SKILL_NAME)
    ZipInputStream(archive).use { zip ->
        generateSequence { zip.nextEntry }
            .filter { !it.isDirectory && it.name.startsWith("$SKILL_NAME/") }
            .forEach { entry ->
                val target = staging.resolve(entry.name).normalize()
                if (!target.startsWith(skill)) throw IOException("Invalid entry in the bundled Taiga UI skill.")
                Files.createDirectories(target.parent)
                Files.copy(zip, target)
            }
    }
    Files.writeString(skill.resolve("runtime/java-path"), "$java\n")
    return skill
}

internal fun copyMissingTaigaAgentSkill(
    source: Path,
    destination: Path,
) {
    if (!Files.notExists(destination, NOFOLLOW_LINKS)) return
    Files.createDirectories(destination.parent)
    val staging = Files.createTempDirectory(destination.parent, ".taiga-skill-")
    try {
        val copy = staging.resolve(SKILL_NAME)
        if (!source.toFile().copyRecursively(copy.toFile())) throw IOException("Could not copy the Taiga UI skill.")
        Files.move(copy, destination)
    } finally {
        staging.toFile().deleteRecursively()
    }
}
