package org.taigaui.designtokens.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.taigaui.designtokens.settings.TaigaNetworkAccess
import org.taigaui.designtokens.settings.TaigaNetworkMode
import java.nio.file.Files
import java.time.Instant

class CdnIconCatalogCacheTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `cached names survive restart and offline lookup without fetching`() {
        val root = temporaryFolder.newFolder().toPath()
        var mode = TaigaNetworkMode.ONLINE
        var calls = 0
        var now = Instant.parse("2026-01-01T00:00:00Z")
        val network = TaigaNetworkAccess { mode }
        val fetcher =
            IconCatalogFetcher {
                calls++
                CONTENT
            }
        val online = CdnIconCatalogRepository(network, fetcher, CdnIconCatalogCache(root)) { now }
        assertEquals(NAMES, online.load().catalog.names)
        assertEquals(1, calls)

        mode = TaigaNetworkMode.OFFLINE_ONLY
        now = now.plusSeconds(3600)
        val offline = CdnIconCatalogRepository(network, fetcher, CdnIconCatalogCache(root)) { now }
        assertEquals(NAMES, offline.load().catalog.names)
        assertEquals(1, calls)
        assertEquals(IconCatalogCachePolicy.REMOTE_RETRY, offline.load().cachePolicy)

        mode = TaigaNetworkMode.CACHE_FIRST
        assertEquals(NAMES, offline.load().catalog.names)
        assertEquals(1, calls)
    }

    @Test
    fun `fresh snapshot retains its original expiry and failed refresh keeps last good catalog`() {
        val cache = CdnIconCatalogCache(temporaryFolder.newFolder().toPath())
        val fetchedAt = Instant.parse("2026-01-01T00:00:00Z")
        val snapshot = requireNotNull(cache.write(CONTENT, fetchedAt))
        var now = fetchedAt.plusSeconds(60)
        var calls = 0
        val repository =
            CdnIconCatalogRepository(
                TaigaNetworkAccess { TaigaNetworkMode.ONLINE },
                IconCatalogFetcher {
                    calls++
                    "{}"
                },
                cache,
            ) { now }
        assertEquals(snapshot.expiresAtMillis, repository.load().expiresAtMillis)
        assertEquals(0, calls)

        now = fetchedAt.plusSeconds(901)
        val stale = repository.load()
        assertEquals(NAMES, stale.catalog.names)
        assertEquals(IconCatalogCachePolicy.REMOTE_RETRY, stale.cachePolicy)
        assertEquals(1, calls)
        assertEquals(fetchedAt, cache.read()?.fetchedAt)
    }

    @Test
    fun `corrupt disk catalog cannot become an available snapshot`() {
        val root = temporaryFolder.newFolder().toPath()
        val cache = CdnIconCatalogCache(root)
        assertNull(cache.write("{}", Instant.now()))
        Files.writeString(root.resolve("cdn-v1.json"), "broken")
        assertNull(cache.read())
        val offline =
            CdnIconCatalogRepository(
                TaigaNetworkAccess { TaigaNetworkMode.OFFLINE_ONLY },
                IconCatalogFetcher { error("Offline fetch") },
                cache,
            )
        val names = offline.load().catalog.names
        assertTrue(names.isEmpty())
    }

    @Test
    fun `explicit refresh is allowed in cache first but not offline only`() {
        var mode = TaigaNetworkMode.CACHE_FIRST
        var calls = 0
        val repository =
            CdnIconCatalogRepository(
                TaigaNetworkAccess { mode },
                IconCatalogFetcher { error("Unexpected automatic fetch") },
                CdnIconCatalogCache(temporaryFolder.newFolder().toPath()),
                explicitFetcher =
                    IconCatalogFetcher {
                        calls++
                        CONTENT
                    },
            )

        val names = repository.load().catalog.names
        assertTrue(names.isEmpty())
        assertEquals(NAMES, repository.load(explicit = true).catalog.names)
        assertEquals(1, calls)
        mode = TaigaNetworkMode.OFFLINE_ONLY
        assertEquals(NAMES, repository.load(explicit = true).catalog.names)
        assertEquals(1, calls)
    }

    private companion object {
        const val CONTENT = """{"icons":{"fancy/medium":["info-circle"]}}"""
        val NAMES = listOf("@tui.fancy.medium.info-circle")
    }
}
