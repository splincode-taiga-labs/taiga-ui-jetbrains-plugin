package org.taigaui.designtokens.documentation

import org.taigaui.designtokens.core.replaceCatalogAtomically
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.time.Duration
import java.time.Instant

internal enum class TaigaDocsCacheStatus {
    IN_MEMORY,
    ON_DISK,
    NOT_CACHED,
}

internal class TaigaDocsCache(
    private val cacheRoot: Path,
    private val moveFile: (Path, Path) -> Path = ::replaceCatalogAtomically,
) {
    fun hasContent(source: TaigaDocsSource): Boolean =
        runCatching {
            val attributes = Files.readAttributes(cacheFile(source), BasicFileAttributes::class.java)

            attributes.isRegularFile && attributes.size() in 1..TAIGA_DOCS_MAX_BYTES.toLong()
        }.getOrDefault(false)

    fun read(source: TaigaDocsSource): String? {
        val path = cacheFile(source)

        return runCatching {
            path
                .takeIf(Files::isRegularFile)
                ?.let { file ->
                    Files.newInputStream(file).use { stream ->
                        val bytes = stream.readNBytes(TAIGA_DOCS_MAX_BYTES + 1)
                        bytes.takeIf { it.size <= TAIGA_DOCS_MAX_BYTES }?.let {
                            it.decodeToString(
                                throwOnInvalidSequence = true,
                            )
                        }
                    }
                }?.takeIf(String::isNotBlank)
        }.getOrNull()
    }

    fun write(
        source: TaigaDocsSource,
        content: String,
    ): Boolean {
        if (content.isBlank() || content.toByteArray(StandardCharsets.UTF_8).size > TAIGA_DOCS_MAX_BYTES) {
            return false
        }

        return runCatching {
            Files.createDirectories(cacheRoot)
            val target = cacheFile(source)
            val temporary = Files.createTempFile(cacheRoot, source.cacheKey, ".tmp")

            try {
                Files.writeString(temporary, content, StandardCharsets.UTF_8)
                moveFile(temporary, target)
            } finally {
                Files.deleteIfExists(temporary)
            }
            true
        }.getOrDefault(false)
    }

    fun isFresh(
        source: TaigaDocsSource,
        maxAge: Duration,
    ): Boolean {
        val now = Instant.now()

        return modifiedAt(source)?.let { modified -> !modified.isAfter(now) && modified.isAfter(now.minus(maxAge)) } ==
            true
    }

    fun modifiedAt(source: TaigaDocsSource): Instant? =
        runCatching { Files.getLastModifiedTime(cacheFile(source)).toInstant() }.getOrNull()

    fun invalidate(source: TaigaDocsSource): Boolean =
        runCatching { Files.deleteIfExists(cacheFile(source)) }.getOrDefault(false)

    private fun cacheFile(source: TaigaDocsSource): Path = cacheRoot.resolve("${source.cacheKey}-llms-full.txt")
}

internal const val TAIGA_DOCS_MAX_BYTES = 4 * 1024 * 1024
