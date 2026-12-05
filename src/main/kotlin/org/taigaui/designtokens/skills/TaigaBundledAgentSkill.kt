package org.taigaui.designtokens.skills

import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.zip.ZipInputStream

private const val OWNER_FILE = ".taiga-plugin-owner"
private const val OWNER = "org.taigaui.designtokens"

internal val bundledTaigaSkillNames: List<String> by lazy {
    val archive = requireNotNull(TaigaAgentSkillInstaller::class.java.getResourceAsStream("/taiga-agent-skills.zip"))
    archive.use { input ->
        ZipInputStream(input).use { zip ->
            generateSequence { zip.nextEntry }
                .map { it.name.split('/') }
                .filter { it.size == 2 && it[1] == "SKILL.md" }
                .map { it[0] }
                .distinct()
                .sorted()
                .toList()
        }
    }
}

internal fun unpackTaigaAgentSkills(
    archive: InputStream,
    staging: Path,
    java: Path,
): List<Path> {
    ZipInputStream(archive).use { zip ->
        generateSequence { zip.nextEntry }
            .filterNot { it.isDirectory }
            .forEach { entry ->
                val target = staging.resolve(entry.name).normalize()
                if (!target.startsWith(staging) || target == staging) {
                    throw IOException("Invalid entry in the bundled Taiga UI skills.")
                }
                Files.createDirectories(target.parent)
                Files.copy(zip, target)
            }
    }
    val skills =
        Files.list(staging).use { paths ->
            paths.filter { Files.isRegularFile(it.resolve("SKILL.md")) }.sorted().toList()
        }
    if (skills.isEmpty()) throw IOException("No bundled Taiga UI skills found.")
    skills.forEach { skill ->
        val runtime = skill.resolve("runtime")
        if (Files.isDirectory(runtime)) Files.writeString(runtime.resolve("java-path"), "$java\n")
    }
    return skills
}

internal fun isManagedTaigaSkill(path: Path): Boolean {
    val marker = path.resolve(OWNER_FILE)
    return Files.isDirectory(path, NOFOLLOW_LINKS) &&
        Files.isRegularFile(marker, NOFOLLOW_LINKS) &&
        Files.readString(marker) == OWNER
}

internal fun syncTaigaAgentSkill(
    source: Path,
    sharedRoot: Path,
    profileRoots: List<Path>,
) {
    val shared = sharedRoot.resolve(source.fileName)
    syncManagedSkill(source, shared)
    profileRoots.distinct().forEach { root ->
        val destination = root.resolve(source.fileName)
        if (destination.toAbsolutePath().normalize() == shared.toAbsolutePath().normalize()) return@forEach
        if (Files.notExists(destination, NOFOLLOW_LINKS) && isManagedTaigaSkill(shared)) {
            Files.createDirectories(root)
            try {
                Files.createSymbolicLink(destination, shared.toAbsolutePath().normalize())
                return@forEach
            } catch (_: UnsupportedOperationException) {
                // Some file systems do not support symbolic links.
            } catch (_: IOException) {
                // Windows may require additional privileges to create symbolic links.
            }
        }
        syncManagedSkill(source, destination)
    }
}

private fun syncManagedSkill(
    source: Path,
    destination: Path,
) {
    val exists = !Files.notExists(destination, NOFOLLOW_LINKS)
    if (exists && (!isManagedTaigaSkill(destination) || sameSkill(source, destination))) return

    Files.createDirectories(destination.parent)
    val staging = Files.createTempDirectory(destination.parent, ".taiga-skill-")
    val replacement = staging.resolve("replacement")
    val backup = staging.resolve("previous")
    try {
        if (!source.toFile().copyRecursively(replacement.toFile())) throw IOException("Could not stage Taiga UI skill.")
        Files.writeString(replacement.resolve(OWNER_FILE), OWNER)
        replaceSkill(replacement, destination, backup, exists)
    } finally {
        // Keep the previous version recoverable if rollback itself failed.
        if (Files.notExists(backup, NOFOLLOW_LINKS)) deleteSkillTree(staging)
    }
}

private fun replaceSkill(
    replacement: Path,
    destination: Path,
    backup: Path,
    exists: Boolean,
) {
    if (exists) Files.move(destination, backup)
    try {
        Files.move(replacement, destination)
    } catch (error: IOException) {
        if (exists) restoreSkill(backup, destination, error)
        throw error
    }
    deleteSkillTree(backup)
}

private fun restoreSkill(
    backup: Path,
    destination: Path,
    error: IOException,
) {
    try {
        Files.move(backup, destination)
    } catch (restore: IOException) {
        error.addSuppressed(restore)
    }
}

private fun sameSkill(
    source: Path,
    destination: Path,
): Boolean {
    val sourceFiles = skillEntries(source)
    val destinationFiles = skillEntries(destination).filterNot { it.toString() == OWNER_FILE }
    return sourceFiles == destinationFiles &&
        sourceFiles.all { relative ->
            val left = source.resolve(relative)
            val right = destination.resolve(relative)
            if (Files.isDirectory(left, NOFOLLOW_LINKS)) {
                Files.isDirectory(right, NOFOLLOW_LINKS)
            } else {
                Files.isRegularFile(right, NOFOLLOW_LINKS) && Files.mismatch(left, right) == -1L
            }
        }
}

private fun skillEntries(root: Path): List<Path> =
    Files.walk(root).use { paths ->
        paths
            .filter { it != root }
            .map(root::relativize)
            .sorted()
            .toList()
    }

private fun deleteSkillTree(root: Path) {
    if (Files.notExists(root, NOFOLLOW_LINKS)) return
    Files.walk(root).use { paths ->
        paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
    }
}
