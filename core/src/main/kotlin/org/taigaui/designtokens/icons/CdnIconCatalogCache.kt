package org.taigaui.designtokens.icons

import kotlinx.serialization.json.Json
import org.taigaui.designtokens.core.replaceCatalogAtomically
import org.taigaui.designtokens.settings.TaigaNetworkAccess
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Instant

internal data class CdnIconSnapshot(
    val catalog: IconCatalog,
    val fetchedAt: Instant,
    val persisted: Boolean = true,
) {
    val expiresAtMillis: Long
        get() = fetchedAt.toEpochMilli() + requireNotNull(IconCatalogCachePolicy.REMOTE_SUCCESS.maxAge).toMillis()

    fun isFresh(now: Instant): Boolean = !fetchedAt.isAfter(now) && now.toEpochMilli() < expiresAtMillis
}

internal class CdnIconCatalogCache(
    private val root: Path,
) {
    private val file = root.resolve("cdn-v1.json")

    fun read(): CdnIconSnapshot? =
        runCatching {
            if (!Files.isRegularFile(file) || Files.size(file) !in 1..MAX_BYTES) return null
            val modified = Files.getLastModifiedTime(file).toInstant()
            val bytes = Files.newInputStream(file).use { it.readNBytes(MAX_BYTES.toInt() + 1) }
            val entries = parse(bytes.decodeToString())
            entries.takeIf { it.isNotEmpty() }?.let { CdnIconSnapshot(IconCatalog(it), modified) }
        }.getOrNull()

    fun write(
        content: String,
        fetchedAt: Instant,
    ): CdnIconSnapshot? {
        val entries = parse(content)
        if (entries.isEmpty()) return null
        val snapshot = CdnIconSnapshot(IconCatalog(entries), fetchedAt)

        return runCatching {
            Files.createDirectories(root)
            val temporary = Files.createTempFile(root, "cdn-", ".tmp")
            try {
                Files.writeString(temporary, content)
                Files.setLastModifiedTime(temporary, FileTime.from(fetchedAt))
                replaceCatalogAtomically(temporary, file)
            } finally {
                Files.deleteIfExists(temporary)
            }
            snapshot
        }.getOrElse { snapshot.copy(persisted = false) }
    }

    private fun parse(content: String): List<IconCatalogEntry> =
        if (content.toByteArray().size.toLong() > MAX_BYTES) {
            emptyList()
        } else {
            runCatching {
                Json.parseToJsonElement(content)
                TbankIconCatalogParser.parseEntries(content)
            }.getOrDefault(emptyList())
        }

    private companion object {
        const val MAX_BYTES = 8L * 1024 * 1024
    }
}

internal class CdnIconCatalogRepository(
    private val network: TaigaNetworkAccess,
    private val fetcher: IconCatalogFetcher,
    private val cache: CdnIconCatalogCache,
    private val explicitFetcher: IconCatalogFetcher = fetcher,
    private val now: () -> Instant = Instant::now,
) {
    @Synchronized
    fun load(explicit: Boolean = false): IconCatalogLoadResult {
        val cached = cache.read()
        val shouldRefresh = explicit || cached?.isFresh(now()) != true
        val updated = if (shouldRefresh) update(explicit) else null
        val snapshot = updated ?: cached

        return if (snapshot?.isFresh(now()) == true) {
            snapshot.freshResult()
        } else {
            IconCatalogLoadResult(
                catalog = snapshot?.catalog ?: IconCatalog(emptyList()),
                cachePolicy = IconCatalogCachePolicy.REMOTE_RETRY,
            )
        }
    }

    @Synchronized
    fun update(explicit: Boolean): CdnIconSnapshot? {
        if (!network.allowsRequest(explicit)) return null
        val selectedFetcher = if (explicit) explicitFetcher else fetcher
        return runCatching(selectedFetcher::fetch).getOrNull()?.let { cache.write(it, now()) }
    }

    private fun CdnIconSnapshot.freshResult() =
        IconCatalogLoadResult(
            catalog = catalog,
            cachePolicy = IconCatalogCachePolicy.REMOTE_SUCCESS,
            expiresAtMillis = expiresAtMillis,
        )
}
