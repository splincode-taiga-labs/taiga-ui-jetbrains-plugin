package org.taigaui.designtokens.releases

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.taigaui.designtokens.core.replaceCatalogAtomically
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

internal data class TaigaCachedReleases(
    val releases: Map<Int, TaigaReleaseVersion>,
    val retrievedAt: Instant,
)

internal class TaigaReleaseCache(
    private val root: Path,
) {
    private val file = root.resolve("stable-releases.json")

    fun read(): TaigaCachedReleases? =
        runCatching {
            val content = Files.newInputStream(file).use { it.readNBytes(MAX_BYTES + 1) }
            if (content.size > MAX_BYTES) return@runCatching null
            val json = JsonParser.parseString(content.toString(Charsets.UTF_8)).asJsonObject
            if (json.get("schema").asInt != 1) return@runCatching null
            val retrieved = Instant.parse(json.get("retrievedAt").asString)
            if (retrieved.isAfter(Instant.now())) return@runCatching null
            val releases =
                json.getAsJsonObject("releases").entrySet().associate { (major, tag) ->
                    val version = requireNotNull(TaigaReleaseVersion.parse(tag.asString))
                    require(version.stable && version.tag == tag.asString && version.major == major.toInt())
                    version.major to version
                }
            TaigaCachedReleases(releases, retrieved)
                .takeIf { releases.isNotEmpty() }
        }.getOrNull()

    fun write(
        releases: Map<Int, TaigaReleaseVersion>,
        retrievedAt: Instant,
    ): Boolean =
        runCatching {
            if (releases.isEmpty()) return@runCatching false
            val json =
                JsonObject().apply {
                    addProperty("schema", 1)
                    addProperty("retrievedAt", retrievedAt.toString())
                    add(
                        "releases",
                        JsonObject().apply {
                            releases.forEach { (major, version) -> addProperty(major.toString(), version.tag) }
                        },
                    )
                }
            Files.createDirectories(root)
            val temporary = Files.createTempFile(root, "stable-releases", ".tmp")
            try {
                Files.writeString(temporary, json.toString())
                replaceCatalogAtomically(temporary, file)
            } finally {
                Files.deleteIfExists(temporary)
            }
            true
        }.getOrDefault(false)

    private companion object {
        const val MAX_BYTES = 64 * 1024
    }
}
