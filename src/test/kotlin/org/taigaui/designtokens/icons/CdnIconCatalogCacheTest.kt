package org.taigaui.designtokens.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `invalid UTF-8 disk catalog is not usable even with valid icon entries`() {
        val root = temporaryFolder.newFolder().toPath()
        val bytes =
            """{"icons":{"flags":["ab"]},"metadata":"""".toByteArray() +
                byteArrayOf(0xc3.toByte(), 0x28) + """"}""".toByteArray()
        Files.write(root.resolve("cdn-v1.json"), bytes)

        assertNull(CdnIconCatalogCache(root).read())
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

    @Test
    fun `oversized catalogs are rejected without replacing the last good snapshot`() {
        val root = temporaryFolder.newFolder().toPath()
        val cache = CdnIconCatalogCache(root)
        val fetchedAt = Instant.parse("2026-01-01T00:00:00Z")
        val oversized = CONTENT + " ".repeat(8 * 1024 * 1024)

        assertEquals(NAMES, cache.write(CONTENT, fetchedAt)?.catalog?.names)
        assertNull(cache.write(oversized, fetchedAt.plusSeconds(1)))
        assertEquals(NAMES, cache.read()?.catalog?.names)
        assertEquals(fetchedAt, cache.read()?.fetchedAt)

        Files.writeString(root.resolve("cdn-v1.json"), oversized)
        assertNull(cache.read())
    }

    @Test
    fun `failed disk persistence still returns the downloaded catalog`() {
        val root = temporaryFolder.newFile().toPath()
        val cache = CdnIconCatalogCache(root)
        val fetchedAt = Instant.parse("2026-01-01T00:00:00Z")
        val snapshot = requireNotNull(cache.write(CONTENT, fetchedAt))

        assertEquals(NAMES, snapshot.catalog.names)
        assertEquals(fetchedAt, snapshot.fetchedAt)
        assertNull(cache.read())
        assertTrue(Files.isRegularFile(root))
    }

    @Test
    fun `snapshot freshness rejects future timestamps and expires at the exact boundary`() {
        val cache = CdnIconCatalogCache(temporaryFolder.newFolder().toPath())
        val fetchedAt = Instant.parse("2026-01-01T00:00:00Z")
        val snapshot = requireNotNull(cache.write(CONTENT, fetchedAt))

        assertFalse(snapshot.isFresh(fetchedAt.minusMillis(1)))
        assertTrue(snapshot.isFresh(fetchedAt))
        assertTrue(snapshot.isFresh(fetchedAt.plusMillis(899_999)))
        assertFalse(snapshot.isFresh(fetchedAt.plusMillis(900_000)))
    }

    @Test
    fun `nested metadata catalog cannot replace a last known good snapshot`() {
        val root = temporaryFolder.newFolder().toPath()
        val cache = CdnIconCatalogCache(root)
        val fetchedAt = Instant.parse("2026-01-01T00:00:00Z")
        var now = fetchedAt.plusSeconds(901)
        cache.write(CONTENT, fetchedAt)
        val repository =
            CdnIconCatalogRepository(
                TaigaNetworkAccess { TaigaNetworkMode.ONLINE },
                IconCatalogFetcher { """{"metadata":{"icons":{"flags":["bogus"]}}}""" },
                cache,
            ) { now }

        val result = repository.load()
        assertEquals(NAMES, result.catalog.names)
        assertEquals(IconCatalogCachePolicy.REMOTE_RETRY, result.cachePolicy)
        assertEquals(fetchedAt, cache.read()?.fetchedAt)
        now = now.plusSeconds(1)
        assertEquals(NAMES, repository.load().catalog.names)
    }

    @Test
    fun `catalog groups expose only direct string members from the top level icons object`() {
        val cache = CdnIconCatalogCache(temporaryFolder.newFolder().toPath())
        val content =
            """
            {
              "metadata": {"icons": {"flags": ["bogus"]}},
              "icons": {
                "flags": [null, 1, true, {"label":"bogus"}, ["nested"], "valid"],
                "unsupported": {"inner": ["bogus"]},
                "escaped": ["arrow\u002dleft"]
              }
            }
            """.trimIndent()

        assertEquals(
            listOf("@tui.escaped.arrow-left", "@tui.flags.valid"),
            cache.write(content, Instant.now())?.catalog?.names,
        )
        assertEquals(listOf("@tui.escaped.arrow-left", "@tui.flags.valid"), cache.read()?.catalog?.names)
    }

    private companion object {
        const val CONTENT = """{"icons":{"fancy/medium":["info-circle"]}}"""
        val NAMES = listOf("@tui.fancy.medium.info-circle")
    }
}
