package org.taigaui.designtokens.icons

import java.nio.file.Path

internal fun interface IconCatalogClock {
    fun nowMillis(): Long
}

internal data class IconCatalogCacheLookup(
    val catalog: IconCatalog,
    val isFresh: Boolean,
)

internal class IconCatalogCache(
    private val clock: IconCatalogClock = IconCatalogClock(System::currentTimeMillis),
) {
    private val lock = Any()
    private val entries = linkedMapOf<Path, Entry>()
    private val generations = linkedMapOf<Path, Long>()

    val scopeRoots: Set<Path>
        get() = synchronized(lock) { entries.keys.toSet() }

    fun lookup(scopeRoot: Path): IconCatalogCacheLookup? {
        val normalizedScope = scopeRoot.normalized()

        return synchronized(lock) {
            entries[normalizedScope]?.let { entry ->
                IconCatalogCacheLookup(
                    catalog = entry.catalog,
                    isFresh = entry.expiresAtMillis?.let { expiresAt -> clock.nowMillis() < expiresAt } ?: true,
                )
            }
        }
    }

    fun generation(scopeRoot: Path): Long =
        synchronized(lock) {
            generations[scopeRoot.normalized()] ?: 0L
        }

    fun publish(
        scopeRoot: Path,
        generation: Long,
        result: IconCatalogLoadResult,
    ): Boolean {
        val normalizedScope = scopeRoot.normalized()

        return synchronized(lock) {
            if ((generations[normalizedScope] ?: 0L) != generation) {
                false
            } else {
                val retainedCatalog =
                    entries[normalizedScope]
                        ?.takeIf { entry ->
                            result.cachePolicy == IconCatalogCachePolicy.REMOTE_RETRY &&
                                result.catalog.names.isEmpty() &&
                                entry.hasSuccessfulRemoteCatalog
                        }?.catalog

                entries[normalizedScope] =
                    Entry(
                        catalog = retainedCatalog ?: result.catalog,
                        expiresAtMillis =
                            result.expiresAtMillis
                                ?: result.cachePolicy.maxAge
                                    ?.toMillis()
                                    ?.let { maxAgeMillis -> clock.nowMillis() + maxAgeMillis },
                        hasSuccessfulRemoteCatalog =
                            result.cachePolicy == IconCatalogCachePolicy.REMOTE_SUCCESS ||
                                (
                                    result.cachePolicy == IconCatalogCachePolicy.REMOTE_RETRY &&
                                        result.catalog.names.isNotEmpty()
                                ) ||
                                retainedCatalog != null,
                    )
                true
            }
        }
    }

    fun invalidate(scopeRoot: Path): Boolean {
        val normalizedScope = scopeRoot.normalized()

        return synchronized(lock) {
            val removed = entries.remove(normalizedScope) != null

            generations[normalizedScope] = (generations[normalizedScope] ?: 0L) + 1L
            removed
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            generations.clear()
        }
    }

    private data class Entry(
        val catalog: IconCatalog,
        val expiresAtMillis: Long?,
        val hasSuccessfulRemoteCatalog: Boolean,
    )
}

private fun Path.normalized(): Path = toAbsolutePath().normalize()
