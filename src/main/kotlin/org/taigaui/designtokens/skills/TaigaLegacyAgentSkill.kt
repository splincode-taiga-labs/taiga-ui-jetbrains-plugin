package org.taigaui.designtokens.skills

import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat

// Unmarked WebStorm skill shipped in the signed 0.11.0 plugin, excluding its machine-local Java path.
private const val LEGACY_WEBSTORM_SKILL = "1c9eb09e8a8ed0123ad72417254e3b915e8fb8871dc61ea34ecdd7218100cbd8"

internal fun isLegacyWebStormSkill(path: Path): Boolean {
    val javaPath = path.resolve("runtime/java-path")
    if (path.fileName.toString() != "taiga-ui-webstorm-mcp" ||
        !Files.isDirectory(path, NOFOLLOW_LINKS) ||
        !Files.isRegularFile(javaPath, NOFOLLOW_LINKS)
    ) {
        return false
    }

    val entries =
        skillEntries(path)
            .filterNot { path.resolve(it) == javaPath || Files.isDirectory(path.resolve(it), NOFOLLOW_LINKS) }
            .associateBy { it.joinToString("/") }
            .toSortedMap()
    return entries.values.all { Files.isRegularFile(path.resolve(it), NOFOLLOW_LINKS) } &&
        legacySkillFingerprint(path, entries) == LEGACY_WEBSTORM_SKILL
}

private fun legacySkillFingerprint(
    path: Path,
    entries: Map<String, Path>,
): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val fileDigest = MessageDigest.getInstance("SHA-256")
    for ((name, relative) in entries) {
        DigestInputStream(Files.newInputStream(path.resolve(relative)), fileDigest).use {
            it.transferTo(OutputStream.nullOutputStream())
        }
        digest.update(name.toByteArray())
        digest.update(0)
        digest.update(fileDigest.digest())
    }
    return HexFormat.of().formatHex(digest.digest())
}
